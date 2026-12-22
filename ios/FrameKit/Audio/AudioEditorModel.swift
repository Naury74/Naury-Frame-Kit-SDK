import AVFoundation
import SwiftUI

/// 음성 편집기 상태와 동작.
@MainActor
final class AudioEditorModel: ObservableObject {
    enum Phase: Equatable {
        case awaitingSource, recording, loading, failed(EditorError), ready
    }

    enum RecordTarget: Hashable { case insert, overlay }

    /// 끌기 대상.
    enum DragTarget: Equatable {
        case clipStart(String), clipEnd(String), move(String), rangeStart, rangeEnd
    }

    static let minPiece: Micros = 200_000
    static let defaultRange: Micros = 3_000_000
    static let skip: Micros = 5_000_000
    static let maxVolume = 2.0

    let request: AudioEditorRequest
    let tools: [AudioTool]
    let recorder: VoiceRecorder
    private let onFinish: (FrameKitResult) -> Void
    private var delivered = false
    private var started = false
    /// 마지막으로 적용한 편집을 남기는 곳.
    let session: EditSession?
    /// 세션을 이어 열지 못했을 때 부른다. 없으면 요청 입력으로 처음부터 연다.
    var onRestoreFailed: (() -> Void)?

    @Published private(set) var phase: Phase {
        didSet {
            persistSession()
            if phase == .ready { events.editorOpened() }
        }
    }
    /// 분석용 이벤트.
    let events = EditorEventRecorder(.audio)
    @Published private(set) var sources: [AudioSource] = []
    @Published private(set) var waveforms: [Int: Waveform] = [:]
    @Published private(set) var history = AudioHistory(AudioProjectState()) { didSet { persistSession() } }
    @Published private(set) var draft: AudioProjectState?
    /// 재생 위치(µs). 이것만 그리는 뷰가 따로 본다.
    let playback = PlaybackClock()
    private(set) var position: Micros {
        get { playback.position }
        set { playback.set(position: newValue) }
    }
    @Published private(set) var isPlaying = false
    @Published var selectedClipId: String?
    @Published private(set) var range: TimeRangeUs?
    @Published var recordTarget: RecordTarget?
    @Published private(set) var export: ExportUI? { didSet { events.exportChanged(from: oldValue, to: export) } }
    @Published var showDiscardDialog = false
    @Published var showFilePicker = false
    /// 호스트가 닫기를 요청해 시트를 닫았다. 시트가 내려간 뒤 버리기 확인을 띄운다.
    private var discardAfterSheet = false
    @Published private(set) var notice: String?
    /// [notice] 문구에 넣을 값(줄인 길이 등).
    @Published private(set) var noticeArgument: String?
    @Published private(set) var showCleanup = false
    /// 화면이 준비되면 보일 알림.
    private var pendingNotice: String?
    @Published private(set) var busy = false

    private let player = AVPlayer()
    private let playbackSession = PlaybackAudioSession()
    private var timeObserver: Any?
    private var rebuildTask: Task<Void, Never>?
    private var exportTask: Task<Void, Never>?
    private var noticeTask: Task<Void, Never>?
    private var dragStart: (project: AudioProjectState, range: TimeRangeUs?)?

    init(request: AudioEditorRequest, session: EditSession? = nil, onFinish: @escaping (FrameKitResult) -> Void) {
        self.request = request
        self.session = session
        self.onFinish = onFinish
        var seen = Set<AudioTool>()
        tools = request.config.enabledTools.filter { seen.insert($0).inserted && ($0 != .record || VoiceRecorder.micDeclared) }
        recorder = VoiceRecorder(maxDuration: request.config.maxRecordingDuration)
        phase = session?.storedKind == nil ? Self.initialPhase(request.input) : .loading
        player.actionAtItemEnd = .pause
    }

    private static func initialPhase(_ input: EditorInput) -> Phase {
        switch input {
        case .pick, .pickMultiple: .awaitingSource
        case .capture: .recording
        default: .loading
        }
    }

    // MARK: - 표시 값

    var project: AudioProjectState { draft ?? history.current }
    var duration: Micros { project.duration }
    var selectedClip: AudioClipState? { project.clips.first { $0.id == selectedClipId } }
    var isDirty: Bool { history.isDirty }
    /// 녹음부터 시작해 편집 화면으로 넘어왔다.
    private var freshRecording = false
    /// 저장하지 않고 닫으면 잃는 것이 있다.
    private var hasUnsaved: Bool { isDirty || freshRecording }
    var canUndo: Bool { request.config.allowUndo && history.canUndo && draft == nil && export == nil }
    var canRedo: Bool { request.config.allowRedo && history.canRedo && draft == nil && export == nil }

    var pickLimit: Int {
        if case .pickMultiple(let max) = request.input { return min(max, request.config.maxSourceCount) }
        return 1
    }

    // MARK: - 열기

    func start() {
        // 화면이 다시 나타나도 원본을 다시 열지 않는다.
        guard !started else { return }
        started = true
        OutputStore.removeStalePartials()
        let issues = request.validate()
        guard issues.isEmpty else {
            frameKitLog.error("invalid audio configuration: \(issues.map(\.description).joined(separator: ", "), privacy: .public)")
            finish(.failure(EditorError(code: .invalidConfiguration)))
            return
        }
        if let error = OutputDelivery.check(request.output) {
            finish(.failure(error))
            return
        }
        observePlayer()
        recorder.onLimit = { [weak self] in self?.recordingLimitReached() }
        recorder.onPermissionDenied = { [weak self] in
            // 녹음만 하는 화면이면 할 수 있는 것이 없으므로 끝낸다.
            guard let self, self.phase == .recording else { return }
            self.finish(.failure(.deviceAccessDenied))
        }
        if !restoreSession() { openInput() }
    }

    private func openInput() {
        switch request.input {
        case .capture:
            guard VoiceRecorder.micDeclared else {
                frameKitLog.error("NSMicrophoneUsageDescription is missing in the host Info.plist")
                finish(.failure(EditorError(code: .invalidConfiguration)))
                return
            }
            if MicPermission.state == .denied {
                finish(.failure(.deviceAccessDenied))
                return
            }
        case .file(let url): add([url], at: 0, target: .insert, copy: true, initial: true)
        case .files(let urls):
            if urls.count > request.config.maxSourceCount { pendingNotice = "items_truncated" }
            add(Array(urls.prefix(request.config.maxSourceCount)), at: 0, target: .insert, copy: true, initial: true)
        default: break
        }
    }

    /// 처음 고른 파일. 비어 있으면 닫은 것이다.
    func picked(_ files: PickedFiles) {
        guard !files.urls.isEmpty else { finish(.cancelled); return }
        let limit = request.config.maxSourceCount
        files.urls.dropFirst(limit).forEach { try? FileManager.default.removeItem(at: $0) }
        if files.truncated || files.urls.count > limit { pendingNotice = "items_truncated" }
        add(Array(files.urls.prefix(limit)), at: 0, target: .insert, copy: false, initial: true)
    }

    /// 편집 중 고른 파일을 재생 위치에 끼워 넣는다.
    func importFiles(_ files: PickedFiles) {
        showFilePicker = false
        guard !files.urls.isEmpty else { return }
        let room = max(0, request.config.maxSourceCount - sources.count)
        files.urls.dropFirst(room).forEach { try? FileManager.default.removeItem(at: $0) }
        guard room > 0 else { showNotice("audio_add_failed"); return }
        if files.truncated || files.urls.count > room { showNotice("items_truncated") }
        add(Array(files.urls.prefix(room)), at: position, target: .insert, copy: false, initial: false)
    }

    private func add(_ urls: [URL], at: Micros, target: RecordTarget, copy: Bool, initial: Bool) {
        guard !urls.isEmpty else { return }
        if initial { phase = .loading } else { busy = true }
        Task {
            var opened: [AudioSource] = []
            var failure: EditorError?
            for url in urls {
                // 닫힌 뒤 남은 것은 열지 않는다. 넘겨받은 파일은 SDK가 맡은 임시 파일이라 지운다.
                if delivered {
                    if !copy { try? FileManager.default.removeItem(at: url) }
                    continue
                }
                do {
                    let local = copy ? try await OutputStore.copyToTemporaryInBackground(url, fallbackExtension: "m4a") : url
                    let source: AudioSource
                    do {
                        source = try await AudioSource.open(url: local, name: url.deletingPathExtension().lastPathComponent)
                    } catch {
                        // 넘겨받은 파일도 SDK가 맡은 임시 파일이므로 지운다.
                        try? FileManager.default.removeItem(at: local)
                        throw error
                    }
                    guard source.duration > 0 else { source.close(); throw EditorError.logged(.unsupportedFormat, "empty audio") }
                    opened.append(source)
                } catch {
                    let editorError = (error as? EditorError) ?? .logged(.unsupportedFormat, "audio open: \(error)")
                    failure = editorError.code == .decodeFailed || editorError.code == .invalidSource
                        ? EditorError.logged(.unsupportedFormat, "audio source") : editorError
                }
            }
            busy = false
            // 여는 동안 닫혔으면 연 원본을 닫고 끝낸다.
            if delivered {
                opened.forEach { $0.close() }
                return
            }
            if initial && opened.isEmpty {
                phase = .failed(failure ?? .logged(.unsupportedFormat, "no audio"))
                return
            }
            if failure != nil { showNotice("audio_add_failed") }
            place(opened, at: at, target: target)
            if initial {
                history = AudioHistory(project)
                draft = nil
                position = 0
                phase = .ready
                if let pendingNotice {
                    self.pendingNotice = nil
                    showNotice(pendingNotice)
                }
            }
        }
    }

    // MARK: - 세션

    /// 남은 세션이 있으면 이어 연다. 열기 시작했으면 `true`.
    private func restoreSession() -> Bool {
        guard let session, let state = session.load(AudioSessionState.self), !state.sources.isEmpty else { return false }
        guard let urls = session.restoreFiles(state.sources.map(\.file)) else { session.discard(); return false }
        phase = .loading
        Task {
            var opened: [AudioSource] = []
            do {
                for (url, saved) in zip(urls, state.sources) { opened.append(try await AudioSource.open(url: url, name: saved.name)) }
            } catch {
                opened.forEach { $0.close() }
                urls.dropFirst(opened.count).forEach { try? FileManager.default.removeItem(at: $0) }
                restoreFailed()
                return
            }
            sources = opened
            sources.indices.forEach(loadWaveform)
            history = AudioHistory(current: state.current, baseline: state.baseline)
            draft = nil
            position = 0
            phase = .ready
            showNotice("audio_restored")
        }
        return true
    }

    private func restoreFailed() {
        session?.discard()
        guard onRestoreFailed == nil else { onRestoreFailed?(); return }
        phase = Self.initialPhase(request.input)
        openInput()
    }

    /// 적용한 편집만 남긴다. 고르는 중인 구간·끌기 값은 남기지 않는다.
    private func persistSession() {
        guard let session, phase == .ready, !delivered, !sources.isEmpty else { return }
        var files = Set<String>()
        let saved = session.audioFiles(sources, into: &files)
        session.save(AudioSessionState(sources: saved, current: history.current, baseline: history.baseline), files: files)
    }

    private func place(_ opened: [AudioSource], at: Micros, target: RecordTarget) {
        guard !opened.isEmpty else { return }
        var next = history.current
        var cursor = at
        for source in opened {
            let index = sources.count
            sources.append(source)
            loadWaveform(index)
            let clip = AudioClipState(id: Self.newId(), source: index, sourceRange: TimeRangeUs(start: 0, end: source.duration), timelineStart: cursor,
                                      role: target == .insert ? .voice : .music)
            if target == .insert {
                next = AudioProjectEditing.insert(next, clip, at: cursor, newId: Self.newId)
                cursor += source.duration
            } else {
                next = AudioProjectEditing.overlay(next, clip, at: cursor)
            }
        }
        commit(next)
        if target == .insert { seek(to: min(cursor, max(0, duration - 1))) }
    }

    private func loadWaveform(_ index: Int) {
        let source = sources[index]
        Task { waveforms[index] = await Waveform.extract(source) }
    }

    nonisolated static func newId() -> String { "clip-\(UUID().uuidString.prefix(8))" }

    // MARK: - 녹음

    /// 녹음을 마쳤다. `nil`이면 너무 짧았다.
    func recorded(_ url: URL?) {
        let target = recordTarget ?? .insert
        recordTarget = nil
        guard let url else {
            showNotice("audio_too_short")
            return
        }
        if phase == .recording {
            if !request.config.editAfterRecording {
                phase = .loading
                Task {
                    do {
                        let media = try await OutputDelivery.deliver([AudioExporter.publishRecording(url)], to: request.output)
                        finish(.success(output: media[0], outputs: media))
                    } catch {
                        phase = .failed((error as? EditorError) ?? .logged(.outputWriteFailed, "recording: \(error)"))
                    }
                }
                return
            }
            // 방금 녹음한 것은 편집 기록이 없어도 저장하지 않고 닫으면 잃으므로 닫을 때 묻는다.
            freshRecording = true
            add([url], at: 0, target: .insert, copy: false, initial: true)
        } else {
            add([url], at: position, target: target, copy: false, initial: false)
        }
    }

    private func recordingLimitReached() {
        guard recorder.state != .idle else { return }
        recorded(recorder.finish())
    }

    /// 녹음 중이면 버리고 시트를 닫는다. 여러 번 불러도 된다.
    func closeRecordSheet() {
        guard recordTarget != nil else { return }
        if recorder.state != .idle { recorder.discard() }
        recordTarget = nil
    }

    func openRecordSheet(_ target: RecordTarget) {
        guard tools.contains(.record), export == nil else { return }
        pause()
        clearSelection()
        recordTarget = target
    }

    // MARK: - 재생

    private func observePlayer() {
        guard timeObserver == nil else { return }
        timeObserver = player.addPeriodicTimeObserver(forInterval: CMTime(value: 1, timescale: 30), queue: .main) { [weak self] time in
            MainActor.assumeIsolated {
                guard let self, self.isPlaying else { return }
                self.position = min(self.duration, time.micros)
                if self.player.timeControlStatus == .paused && self.position >= self.duration - 30_000 {
                    self.isPlaying = false
                    self.playbackSession.end()
                    self.position = self.duration
                }
            }
        }
    }

    func togglePlay() { isPlaying ? pause() : play() }

    func play() {
        guard phase == .ready, duration > 0, export == nil else { return }
        if position >= duration - 30_000 { position = 0 }
        rebuildPreview(immediately: true, thenPlay: true)
    }

    func pause() {
        player.pause()
        isPlaying = false
        playbackSession.end()
    }

    func seek(to t: Micros) {
        let clamped = min(max(0, t), duration)
        position = clamped
        player.seek(to: clamped.cmTime, toleranceBefore: .zero, toleranceAfter: .zero)
    }

    func skip(forward: Bool) {
        let playing = isPlaying
        pause()
        seek(to: position + (forward ? Self.skip : -Self.skip))
        if playing { play() }
    }

    /// 편집이 바뀌면 재생 합성을 다시 만든다.
    private func rebuildPreview(immediately: Bool = false, thenPlay: Bool = false) {
        rebuildTask?.cancel()
        let project = project, sources = sources
        rebuildTask = Task {
            if !immediately { try? await Task.sleep(nanoseconds: 120_000_000) }
            guard !Task.isCancelled else { return }
            let (composition, mix) = AudioComposer.build(project, sources: sources)
            let item = AVPlayerItem(asset: composition)
            item.audioMix = mix
            item.forwardPlaybackEndTime = project.duration.cmTime
            player.replaceCurrentItem(with: item)
            await player.seek(to: position.cmTime, toleranceBefore: .zero, toleranceAfter: .zero)
            if thenPlay || isPlaying {
                isPlaying = true
                playbackSession.begin()
                player.play()
            }
        }
    }

    // MARK: - 편집

    private func commit(_ next: AudioProjectState) {
        history.commit(next)
        draft = nil
        afterChange()
    }

    private func afterChange() {
        if let id = selectedClipId, !project.clips.contains(where: { $0.id == id }) { selectedClipId = nil }
        position = min(position, duration)
        rebuildPreview()
    }

    func undo() {
        guard canUndo else { return }
        history.undo()
        clearSelection()
        afterChange()
    }

    func redo() {
        guard canRedo else { return }
        history.redo()
        clearSelection()
        afterChange()
    }

    func clearSelection() {
        selectedClipId = nil
        range = nil
    }

    func selectClip(_ id: String?) {
        range = nil
        if id != nil { showCleanup = false }
        selectedClipId = selectedClipId == id ? nil : id
    }

    /// 재생 위치의 조각(본 줄 먼저).
    private func clipAtPlayhead() -> AudioClipState? {
        let total = duration
        let hits = project.clips.filter { $0.outputRange(videoDuration: total).contains(position) }
        return hits.first { $0.role == .voice } ?? hits.first
    }

    func selectClipAtPlayhead() {
        guard let clip = clipAtPlayhead() else { showNotice("audio_split_unavailable"); return }
        range = nil
        selectedClipId = clip.id
    }

    func splitAtPlayhead() {
        guard let clip = selectedClip ?? clipAtPlayhead() else { showNotice("audio_split_unavailable"); return }
        let next = AudioProjectEditing.split(project, id: clip.id, at: position, newId: Self.newId(), min: Self.minPiece)
        guard next != project else { showNotice("audio_split_unavailable"); return }
        commit(next)
    }

    func deleteSelectedClip() {
        guard let id = selectedClipId else { return }
        commit(AudioProjectEditing.deleteClip(project, id: id))
        selectedClipId = nil
    }

    func toggleLoop() {
        changeSelected { clip in
            clip.loop.toggle()
            if clip.loop { clip.timelineEnd = nil }
        }
    }

    /// 볼륨·페이드. [live]면 손을 뗄 때 `finishGesture`로 한 번에 기록한다.
    func changeSelected(live: Bool = false, _ body: (inout AudioClipState) -> Void) {
        guard let id = selectedClipId, let index = project.clips.firstIndex(where: { $0.id == id }) else { return }
        var next = project
        body(&next.clips[index])
        let length = next.range(of: next.clips[index]).duration
        next.clips[index].volume = min(max(0, next.clips[index].volume), Self.maxVolume)
        next.clips[index].fadeIn = min(max(0, next.clips[index].fadeIn), length / 2)
        next.clips[index].fadeOut = min(max(0, next.clips[index].fadeOut), length / 2)
        if live {
            draft = next
            rebuildPreview()
        } else {
            commit(next)
        }
    }

    func finishGesture() {
        guard let draft else { return }
        commit(draft)
    }

    // MARK: - 음량 맞추기·무음 줄이기

    private func levels(_ source: Int) -> AudioLevels? {
        guard let wave = waveforms[source], !wave.peaks.isEmpty else { return nil }
        return wave.levels
    }

    /// 고른 조각을 목표 크기(AudioLoudness.targetDb)에 맞춘다.
    func matchSelectedLoudness() {
        guard let clip = selectedClip else { return }
        guard let match = levels(clip.source).flatMap({ AudioLoudness.match(clip, levels: $0, duration: duration) }) else {
            showNotice("audio_loudness_unavailable")
            return
        }
        changeSelected { $0.volume = match.volume }
        showNotice("audio_loudness_matched")
    }

    /// 크기를 잴 수 있는 모든 조각을 같은 크기로 맞춘다(실행 취소 한 단계).
    func matchAllLoudness() {
        var next = project
        var matched = false
        for i in next.clips.indices {
            guard let l = levels(next.clips[i].source), let match = AudioLoudness.match(next.clips[i], levels: l, duration: duration) else { continue }
            next.clips[i].volume = match.volume
            matched = true
        }
        guard matched else { showNotice("audio_loudness_unavailable"); return }
        commit(next)
        showCleanup = false
        showNotice("audio_loudness_matched")
    }

    /// 줄일 무음 구간. 들리는 조각의 파형을 아직 다 읽지 못했으면 nil.
    var silences: [TimeRangeUs]? { SilenceTrimming.findSilences(project, levels: levels) }

    /// 긴 무음 구간을 한 번에 줄인다(실행 취소 한 단계).
    func trimSilences() {
        guard let silences else { showNotice("audio_loudness_unavailable"); return }
        guard !silences.isEmpty else { showNotice("audio_silence_none"); return }
        pause()
        commit(SilenceTrimming.removeSilences(project, silences, newId: Self.newId))
        showCleanup = false
        showNotice("audio_silence_trimmed", argument: Self.seconds(SilenceTrimming.removed(silences)))
    }

    func openCleanup() {
        pause()
        clearSelection()
        showCleanup = true
    }

    func closeCleanup() { showCleanup = false }

    static func seconds(_ us: Micros) -> String { String(format: "%.1fs", Double(us) / 1_000_000) }

    // MARK: - 구간

    func beginRange() {
        guard duration > 0 else { return }
        pause()
        selectedClipId = nil
        showCleanup = false
        let length = min(Self.defaultRange, duration)
        let start = min(position, duration - length)
        range = TimeRangeUs(start: start, end: start + length)
    }

    func cancelRange() { range = nil }

    func keepRange() {
        guard let range else { return }
        commit(AudioProjectEditing.keepRange(project, range, newId: Self.newId))
        self.range = nil
        seek(to: 0)
    }

    func deleteRange() {
        guard let range else { return }
        commit(AudioProjectEditing.deleteRange(project, range, newId: Self.newId))
        self.range = nil
        seek(to: range.start)
    }

    // MARK: - 타임라인 끌기

    func beginDrag(_ target: DragTarget) {
        pause()
        dragStart = (project, range)
    }

    /// 끌기 시작부터 [delta]만큼(결과 시간) 옮긴다.
    func drag(_ target: DragTarget, by delta: Micros) {
        guard let start = dragStart else { return }
        let base = start.project
        let total = base.duration
        switch target {
        case .rangeStart, .rangeEnd:
            guard var r = start.range else { return }
            if target == .rangeStart { r.start = min(max(0, r.start + delta), r.end - Self.minPiece) }
            else { r.end = max(min(total, r.end + delta), r.start + Self.minPiece) }
            range = r
            seek(to: target == .rangeStart ? r.start : r.end)
        case .clipStart(let id), .clipEnd(let id), .move(let id):
            guard let index = base.clips.firstIndex(where: { $0.id == id }) else { return }
            let clip = base.clips[index]
            var next = base
            // 본 줄 끝을 늘리면 결과도 길어질 수 있어 원본 길이를 한도로 쓴다.
            let limit = clip.role == .voice ? AudioProjectState.unbounded : total
            switch target {
            case .clipStart:
                let r = clip.outputRange(videoDuration: total)
                next.clips[index] = AudioClipEditing.trimStart(clip, to: r.start + delta, total: total, min: Self.minPiece)
            case .clipEnd:
                let r = clip.outputRange(videoDuration: total)
                next.clips[index] = AudioClipEditing.trimEnd(clip, to: r.end + delta, total: limit, min: Self.minPiece)
            default:
                guard clip.role != .voice else { return }
                next.clips[index] = AudioClipEditing.move(clip, to: clip.timelineStart + delta, total: total)
            }
            if clip.role == .voice { next = AudioProjectEditing.closeGaps(next) }
            draft = next
        }
    }

    func endDrag() {
        dragStart = nil
        guard let draft else { return }
        if draft == history.current { self.draft = nil } else { commit(draft) }
    }

    func scrub(to t: Micros) {
        pause()
        seek(to: t)
    }

    // MARK: - 저장

    func save() {
        guard phase == .ready, export == nil, duration > 0 else { return }
        finishGesture()
        pause()
        let project = history.current, sources = sources, bitrate = request.export.bitrate, target = request.output
        export = .running(nil, 0)
        IdleTimerHold.acquire()
        exportTask = Task {
            defer { IdleTimerHold.release() }
            do {
                let media = try await BackgroundExport.run {
                    try await AudioExporter.export(project, sources: sources, bitrate: bitrate) { fraction in
                        Task { @MainActor in if case .running = self.export { self.export = .running(nil, fraction) } }
                    }
                }
                let delivered = try await OutputDelivery.deliver([media], to: target)
                finish(.success(output: delivered[0], outputs: delivered))
            } catch where error is CancellationError || Task.isCancelled {
                // 취소 중 저장기가 다른 오류로 끝나도 편집기로 돌아간다.
                export = nil
            } catch {
                export = .failed((error as? EditorError) ?? .logged(.unknown, "audio export: \(error)"))
            }
        }
    }

    func cancelExport() {
        guard case .running = export else { return }
        export = .cancelling
        exportTask?.cancel()
    }

    func dismissExportError() { export = nil }

    func retryExport() {
        export = nil
        save()
    }

    // MARK: - 닫기

    /// 뒤로: 녹음 시트 → 구간 → 선택 → 닫기 순.
    func onBack() {
        if recordTarget != nil { closeRecordSheet() }
        else if range != nil { range = nil }
        else if showCleanup { showCleanup = false }
        else if selectedClipId != nil { selectedClipId = nil }
        else { requestClose() }
    }

    func requestClose() {
        if export != nil { cancelExport() } else if hasUnsaved { showDiscardDialog = true } else { finish(.cancelled) }
    }

    func discardAndClose() {
        showDiscardDialog = false
        finish(.cancelled)
    }

    func showNotice(_ key: String, argument: String? = nil) {
        notice = key
        noticeArgument = argument
        noticeTask?.cancel()
        noticeTask = Task {
            try? await Task.sleep(nanoseconds: 3_000_000_000)
            if !Task.isCancelled { notice = nil }
        }
    }

    func finish(_ result: FrameKitResult) {
        guard !delivered else { return }
        delivered = true
        session?.discard()
        events.finished(result, dirty: isDirty)
        rebuildTask?.cancel()
        exportTask?.cancel()
        recorder.cancelPendingStart()
        if recorder.state != .idle { recorder.discard() }
        player.pause()
        player.replaceCurrentItem(with: nil)
        playbackSession.end()
        if let timeObserver { player.removeTimeObserver(timeObserver) }
        sources.forEach { $0.close() }
        onFinish(result)
    }

    func dismissedWithoutResult() { finish(.cancelled) }
}

// MARK: - 호스트 닫기

extension AudioEditorModel: HostCloseTarget {
    private var sheetOpen: Bool { showFilePicker || recordTarget != nil }

    /// 녹음 중에도 `true`다. 닫으면 녹음을 버린다.
    var hostCanDismiss: Bool { !hostCloseBlocked && !sheetOpen && !discardAfterSheet && phase != .loading }

    /// 저장 중이거나 확인 대화상자가 떠 있다. 녹음만 하는 화면에서 녹음 파일을 넘기는 중(`.loading`)도 저장으로 본다.
    var hostCloseBlocked: Bool { delivered || export != nil || showDiscardDialog }

    /// 닫기 단추와 같다. 녹음 중이면 녹음을 멈추고 파일을 지운 뒤 이어서 닫는다.
    func hostRequestClose() {
        guard !hostCloseBlocked, !discardAfterSheet else { return }
        switch phase {
        case .loading: return
        case .awaitingSource: finish(.cancelled)
        case .recording:
            discardRecording()
            finish(.cancelled)
        case .failed(let error): finish(.failure(error))
        case .ready:
            let hadSheet = sheetOpen
            showFilePicker = false
            if recordTarget != nil { closeRecordSheet() }
            discardRecording()
            guard hasUnsaved else { finish(.cancelled); return }
            // 시트가 내려가기 전에 대화상자를 띄우면 보이지 않으므로 기다린다.
            if hadSheet { discardAfterSheet = true } else { showDiscardDialog = true }
        }
    }

    /// 녹음 중이거나 녹음을 시작하는 중이다.
    var hostRecording: Bool { recorder.state != .idle || recorder.starting }

    private func discardRecording() {
        recorder.cancelPendingStart()
        if recorder.state != .idle { recorder.discard() }
    }

    /// 화면의 시트가 내려갔다.
    func sheetDismissed() {
        guard discardAfterSheet else { return }
        discardAfterSheet = false
        if !delivered && export == nil { showDiscardDialog = true }
    }
}
