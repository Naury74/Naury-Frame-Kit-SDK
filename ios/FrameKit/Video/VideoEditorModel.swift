import AVFoundation
import UIKit
import UniformTypeIdentifiers
internal import FrameKitCore

/// 영상 실행 취소 기록. 기준 상태와 비교해 바뀌었는지 판단한다.
struct VideoHistory {
    static let capacity = 50
    private(set) var current: VideoEdit
    private(set) var baseline: VideoEdit
    private var past: [VideoEdit] = []
    private var future: [VideoEdit] = []

    init(_ initial: VideoEdit) {
        current = initial
        baseline = initial
    }

    /// 세션에서 복원한다. 실행 취소 기록은 비어 있다.
    init(current: VideoEdit, baseline: VideoEdit) {
        self.current = current
        self.baseline = baseline
    }

    var canUndo: Bool { !past.isEmpty }
    var canRedo: Bool { !future.isEmpty }
    var isDirty: Bool { !current.sameContent(as: baseline) }

    mutating func commit(_ next: VideoEdit) {
        guard !next.sameContent(as: current) else { return }
        past.append(current)
        if past.count > Self.capacity { past.removeFirst(past.count - Self.capacity) }
        current = next
        future.removeAll()
    }

    mutating func undo() {
        guard let previous = past.popLast() else { return }
        future.append(current)
        current = previous
    }

    mutating func redo() {
        guard let next = future.popLast() else { return }
        past.append(current)
        current = next
    }
}

/// 영상 편집기 상태와 동작.
@MainActor
final class VideoEditorModel: ObservableObject, ColorToolHost {
    enum Phase: Equatable {
        case awaitingSource, loading, failed(EditorError), ready
    }

    /// 이번 판에서 화면이 있는 도구.
    static let implemented = Set(VideoTool.allCases)
    static let defaultItemUs: Micros = 3_000_000
    static let previewShortSide = 720
    static let frameUs: Micros = 33_333

    let request: VideoEditorRequest
    let tools: [VideoTool]
    private let onFinish: (FrameKitResult) -> Void
    private var delivered = false
    /// 결과를 넘겼다.
    var isFinished: Bool { delivered }
    /// 혼합 편집 화면이 결과를 받는다.
    var onExternalFinish: ((FrameKitResult) -> Void)?
    /// 마지막으로 적용한 편집을 남기는 곳.
    let session: EditSession?
    /// 세션을 이어 열지 못했을 때 부른다. 없으면 요청 입력으로 처음부터 연다.
    var onRestoreFailed: (() -> Void)?
    private var started = false

    @Published private(set) var phase: Phase {
        didSet {
            persistSession()
            if phase == .ready { events.editorOpened() }
        }
    }
    /// 분석용 이벤트.
    let events = EditorEventRecorder(.video)
    /// [sources] 앞쪽에서 호스트 입력(`.file`·`.files`)으로 연 원본 수. 다시 편집용 내용은 이 원본만 쓸 때 만든다.
    private var hostSourceCount = 0
    @Published private(set) var sources: [VideoSource] = []
    @Published var audioSources: [AudioSource] = []
    /// 소리 원본 위치별 파형.
    @Published var audioWaves: [Int: Waveform] = [:]
    @Published var history = VideoHistory(VideoEdit(clips: [])) { didSet { persistSession() } }
    @Published var working: VideoEdit?
    @Published private(set) var activeTool: VideoTool?
    @Published private var toolEntry: VideoEdit?
    @Published var selectedClipId: String?
    /// 재생 위치(µs). 이것만 그리는 뷰가 따로 본다.
    let playback = PlaybackClock()
    private(set) var position: Micros {
        get { playback.position }
        set { playback.set(position: newValue) }
    }
    @Published private(set) var isPlaying = false
    let player = AVPlayer()
    private let playbackSession = PlaybackAudioSession()
    @Published private(set) var previewFailed = false
    @Published private(set) var renderSize = CGSize(width: 16, height: 9)
    @Published private(set) var export: ExportUI? { didSet { events.exportChanged(from: oldValue, to: export) } }
    @Published var showDiscardDialog = false
    @Published var showDraftDialog = false
    /// 호스트가 닫기를 요청해 시트를 닫았다. 시트가 내려간 뒤 버리기 확인을 띄운다.
    private var discardAfterSheet = false
    @Published private(set) var notice: String?
    /// 화면이 준비되면 보일 알림.
    private var pendingNotice: String?
    /// 영상 몇 개를 붙이지 못했을 때, 붙인 뒤 보일 알림.
    private var pendingAddNotice: String?
    /// 자동 보정을 계산하는 중이다.
    private var autoRunning = false
    @Published var busy = false
    @Published private(set) var thumbnailer: VideoThumbnailer?
    /// 자르기·회전 도구에서 보여 줄 클립 프레임(똑바로 선 원본).
    @Published private(set) var cropFrame: CGImage?
    @Published private(set) var cropAspect: CropAspect = .free
    @Published var adjustKind: AdjustKind = .brightness
    @Published private(set) var filterThumbnails: [String: CGImage] = [:]
    @Published var showAddPicker = false
    // 요소·가리기·소리 선택
    @Published var selectedOverlayId: String?
    @Published var selectedMaskId: String?
    @Published var selectedAudioId: String?
    @Published var originalSelected = false
    /// 소리를 끌 구간(결과 시간). 있으면 구간 음소거 막대가 보인다.
    @Published var muteSelection: TimeRangeUs?
    @Published var liveStroke: [NPoint]?
    @Published var privacy = PrivacySettings(mode: .rectangle)
    @Published var stickerCategory = 0
    /// 화면 위에 그린 지금 시각의 요소·워터마크(미리 보기 크기).
    @Published var overlayImage: CGImage?
    var overlayKey = ""
    @Published var showMusicPicker = false
    @Published var musicPickerRole = AudioRole.music
    @Published var showRecorder = false
    private var lastWatermark: WatermarkSpec?
    /// 고른 클립 경계(앞 클립 id). 있으면 전환 조작부가 보인다.
    @Published var selectedTransitionAfter: String?
    /// 넣을 정지 화면 길이(µs).
    @Published var freezeLength: Micros = FreezeFrameMath.defaultDuration
    /// 저장하면 영상과 함께 넘길 프레임 사진. 찍은 순서다.
    @Published var grabbedFrames: [GrabbedFrame] = []
    @Published var grabbing = false
    @Published var showSaveSheet = false
    /// 저장 화면에서 고른 짧은 변 상한·화질·HEVC.
    @Published var saveShortSide = 1080
    @Published var saveQuality = VideoQuality.high
    @Published var saveHEVC = false
    /// 다시 시도할 때 쓸 마지막 저장 설정.
    private var lastExport: (config: VideoExportConfig, useWriter: Bool)?

    private var rebuildTask: Task<Void, Never>?
    private var exportTask: Task<Void, Never>?
    private var noticeTask: Task<Void, Never>?
    private var timeObserver: Any?
    private var straightenStart: GeometryState?
    private var cropDragStart: (rect: NRect, handle: CropHandle)?
    @Published private(set) var draggingCrop = false
    private var trimStart: VideoClipState?

    init(request: VideoEditorRequest, session: EditSession? = nil, onFinish: @escaping (FrameKitResult) -> Void) {
        self.request = request
        self.session = session
        self.onFinish = onFinish
        var seen = Set<VideoTool>()
        let locked = request.config.watermark?.locked == true
        tools = request.config.enabledTools.filter { seen.insert($0).inserted && !($0 == .watermark && locked) && Self.implemented.contains($0) }
        switch request.input {
        case .pick, .pickMultiple, .capture: phase = session?.storedKind == nil ? .awaitingSource : .loading
        default: phase = .loading
        }
        player.actionAtItemEnd = .pause
    }

    // MARK: - 표시 값

    var displayed: VideoEdit { working ?? history.current }
    var duration: Micros { displayed.duration }
    var minClip: Micros { Micros(request.config.minClipDuration * 1_000_000) }
    var maxTimeline: Micros { Micros(request.config.maxTimelineDuration * 1_000_000) }
    var selectedIndex: Int? { displayed.clips.firstIndex { $0.id == selectedClipId } ?? (displayed.clips.isEmpty ? nil : 0) }
    var selectedClip: VideoClipState? { selectedIndex.map { displayed.clips[$0] } }
    var selectedSource: VideoSource? { selectedClip.flatMap { sources.indices.contains($0.source) ? sources[$0.source] : nil } }
    var isDirty: Bool { history.isDirty || (working.map { !$0.sameContent(as: history.current) } ?? false) }
    var canUndo: Bool { request.config.allowUndo && history.canUndo && export == nil && working == nil }
    var canRedo: Bool { request.config.allowRedo && history.canRedo && export == nil && working == nil }
    /// 전환은 타임라인에서 고르므로 도구 줄에 없다. 정지 화면을 고르면 구간·속도는 숨긴다.
    var railTools: [VideoTool] {
        let freeze = selectedClip?.freezeFrame == true
        return tools.filter { tool in
            switch tool {
            case .transition: false
            case .trim: request.config.maxClipCount == 1 && !freeze
            case .speed: !freeze
            default: true
            }
        }
    }
    var toolHasChanges: Bool {
        guard activeTool != nil else { return false }
        if activeTool?.isDraft == true {
            guard var working else { return false }
            working.overlays.removeAll { timed in
                if case .text(let text, _) = timed.overlay.content { return text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
                return false
            }
            if let watermark = working.watermark, !watermark.isValid { working.watermark = history.current.watermark }
            return !working.sameContent(as: history.current)
        }
        return toolEntry.map { !$0.sameContent(as: displayed) } ?? false
    }
    var selectedHasAudio: Bool { selectedSource?.hasAudio == true && selectedClip?.freezeFrame != true }

    // MARK: - 열기

    func start() {
        // 화면이 다시 나타나도 원본을 다시 열지 않는다.
        guard !started else { return }
        started = true
        OutputStore.removeStalePartials()
        let issues = request.validate()
        guard issues.isEmpty else {
            frameKitLog.error("invalid video configuration: \(issues.map(\.description).joined(separator: ", "), privacy: .public)")
            finish(.failure(EditorError(code: .invalidConfiguration)))
            return
        }
        if let error = OutputDelivery.check(request.output) {
            finish(.failure(error))
            return
        }
        do {
            try CatalogInstaller.install(request.catalog)
        } catch {
            finish(.failure(error))
            return
        }
        if !restoreSession() { openInput() }
    }

    private func openInput() {
        if let project = request.project?.payload, let edit = project.video {
            let urls: [URL] = switch request.input {
            case .file(let url): [url]
            case .files(let urls): urls
            default: []
            }
            reopen(urls, project: project, edit: edit)
            return
        }
        switch request.input {
        case .file(let url): open([url], append: false, copy: true)
        case .files(let urls):
            if urls.count > request.config.maxClipCount { pendingNotice = "items_truncated" }
            open(Array(urls.prefix(request.config.maxClipCount)), append: false, copy: true)
        case .capture:
            guard Bundle.main.object(forInfoDictionaryKey: "NSCameraUsageDescription") != nil else {
                frameKitLog.error("NSCameraUsageDescription is missing in the host Info.plist")
                finish(.failure(EditorError(code: .invalidConfiguration)))
                return
            }
            // 영상 촬영은 소리도 녹음하므로 마이크 설명이 없으면 시스템이 앱을 끝낸다.
            guard Bundle.main.object(forInfoDictionaryKey: "NSMicrophoneUsageDescription") != nil else {
                frameKitLog.error("NSMicrophoneUsageDescription is missing in the host Info.plist")
                finish(.failure(EditorError(code: .invalidConfiguration)))
                return
            }
            guard UIImagePickerController.isSourceTypeAvailable(.camera) else { finish(.failure(EditorError(code: .cameraUnavailable))); return }
            // 촬영 화면을 띄우기 전에 묻는다. 거절하면 빈 카메라 화면 대신 오류로 끝낸다.
            phase = .loading
            Task {
                let granted = await CameraPermission.request()
                guard !delivered else { return }
                if granted { phase = .awaitingSource } else { finish(.failure(.deviceAccessDenied)) }
            }
        default: break
        }
    }

    var initialPickLimit: Int {
        if case .pickMultiple(let max) = request.input { return min(max, request.config.maxClipCount) }
        return 1
    }

    /// 선택기에서 고른 파일을 복사하기 시작했다. 선택기를 닫고 기다리는 상태로 둔다.
    func pickStarted(append: Bool = false) {
        guard !delivered else { return }
        if append {
            showAddPicker = false
            busy = true
        } else {
            phase = .loading
        }
    }

    /// 선택기·카메라 결과. 비어 있으면 닫은 것이다.
    func picked(_ files: PickedFiles, append: Bool = false) {
        showAddPicker = false
        // 복사하는 동안 닫혔으면 복사본만 지운다.
        guard !delivered else { files.urls.forEach { try? FileManager.default.removeItem(at: $0) }; return }
        guard !files.isEmpty else {
            if append { busy = false } else { finish(.cancelled) }
            return
        }
        guard !files.urls.isEmpty else {
            if append { busy = false; showNotice("add_failed") } else { phase = .failed(files.errors[0]) }
            return
        }
        if !files.errors.isEmpty {
            if append { showNotice("add_failed") } else { pendingNotice = "add_failed" }
        }
        // 선택기·카메라가 이미 임시 폴더에 복사했다.
        open(files.urls, append: append, copy: false)
    }

    private func open(_ urls: [URL], append: Bool, copy: Bool) {
        if append { busy = true } else { phase = .loading }
        let minClip = minClip, maxTimeline = maxTimeline, limit = request.config.maxClipCount
        let existing = append ? displayed : nil
        let baseIndex = sources.count
        Task {
            var opened: [VideoSource] = []
            var failure: EditorError?
            for url in urls {
                do {
                    let local = copy ? try await OutputStore.copyToTemporaryInBackground(url, fallbackExtension: "mov") : url
                    let source: VideoSource
                    do {
                        source = try await VideoSource.open(url: local, removeOnClose: true)
                    } catch {
                        OutputStore.discardTemporary(local)
                        throw error
                    }
                    guard source.duration >= minClip else {
                        source.close()
                        throw EditorError.logged(.invalidSource, "shorter than minimum clip")
                    }
                    guard startGeometry(source.uprightSize) != nil else {
                        source.close()
                        throw EditorError.logged(.sourceTooSmall, "source smaller than the minimum crop")
                    }
                    opened.append(source)
                } catch {
                    failure = (error as? EditorError) ?? .logged(.unknown, "open video: \(error)")
                    if !append { break }
                }
            }
            // 최소 자르기 크기보다 작은 영상은 그 이유를 알린다.
            let failureKey = failure?.code == .sourceTooSmall ? "video_too_small" : "add_failed"
            if let failure, !append || opened.isEmpty {
                opened.forEach { $0.close() }
                if append { busy = false; showNotice(failureKey) } else { phase = .failed(failure) }
                return
            }
            if failure != nil { pendingAddNotice = failureKey }
            var edit = existing ?? VideoEdit(clips: [])
            var used = edit.duration
            var skipped = false
            for (offset, source) in opened.enumerated() {
                let remaining = maxTimeline - used
                guard edit.clips.count < limit, remaining >= minClip else { skipped = true; source.close(); continue }
                let end = min(source.duration, remaining)
                var clip = VideoClipState(id: "clip-\(UUID().uuidString.prefix(8))", source: baseIndex + offset,
                                          sourceRange: TimeRangeUs(start: 0, end: end))
                clip.effects.geometry = startGeometry(source.uprightSize) ?? GeometryState()
                edit.clips.append(clip)
                used += end
            }
            sources += opened
            if !append && copy { hostSourceCount = sources.count }
            thumbnailer = VideoThumbnailer(sources: sources)
            if append {
                busy = false
                history.commit(edit)
                if skipped {
                    showNotice(edit.clips.count >= limit ? "clip_limit" : "timeline_full")
                } else if let key = pendingAddNotice {
                    showNotice(key)
                }
                pendingAddNotice = nil
            } else {
                if let config = request.config.watermark, config.applyOnOpen, config.spec.isValid { edit.watermark = config.spec }
                history = VideoHistory(edit)
                selectedClipId = edit.clips.first?.id
                phase = .ready
                observePlayer()
                if let pendingNotice {
                    self.pendingNotice = nil
                    showNotice(pendingNotice)
                } else if skipped {
                    showNotice(edit.clips.count >= limit ? "clip_limit" : "timeline_full")
                }
            }
            rebuildPreview(immediately: true)
        }
    }

    // MARK: - 세션

    /// 남은 세션이 있으면 이어 연다. 열기 시작했으면 `true`.
    private func restoreSession() -> Bool {
        guard let session, let state = session.load(VideoSessionState.self), !state.current.clips.isEmpty else { return false }
        guard let videoURLs = session.restoreFiles(state.sources) else { session.discard(); return false }
        guard let audioURLs = session.restoreFiles(state.audio.map(\.file)) else {
            videoURLs.forEach { try? FileManager.default.removeItem(at: $0) }
            session.discard()
            return false
        }
        session.restoreImages(ImageStickers.names(in: (state.current.overlays + state.baseline.overlays).map(\.overlay)))
        phase = .loading
        Task {
            var opened: [VideoSource] = []
            var audio: [AudioSource] = []
            do {
                for url in videoURLs { opened.append(try await VideoSource.open(url: url, removeOnClose: true)) }
                for (url, saved) in zip(audioURLs, state.audio) { audio.append(try await AudioSource.open(url: url, name: saved.name)) }
            } catch {
                opened.forEach { $0.close() }
                audio.forEach { $0.close() }
                restoreFailed()
                return
            }
            sources = opened
            audioSources = audio
            thumbnailer = VideoThumbnailer(sources: sources)
            audioSources.indices.forEach(loadWave)
            // 지금 자르기 제약에 맞지 않는 클립이 있으면 이어 열지 않는다.
            let fits = state.current.clips.allSatisfy { clip in
                opened.indices.contains(clip.source) && meetsCropConstraints(clip.effects.geometry, opened[clip.source].uprightSize)
            }
            guard fits else {
                opened.forEach { $0.close() }
                audio.forEach { $0.close() }
                restoreFailed()
                return
            }
            var current = state.current, baseline = state.baseline
            current.pruneTransitions()
            baseline.pruneTransitions()
            history = VideoHistory(current: current, baseline: baseline)
            hostSourceCount = min(state.hostSources ?? 0, sources.count)
            selectedClipId = state.current.clips.first?.id
            phase = .ready
            observePlayer()
            showNotice("session_restored")
            rebuildPreview(immediately: true)
        }
        return true
    }

    private func restoreFailed() {
        session?.discard()
        guard onRestoreFailed == nil else { onRestoreFailed?(); return }
        switch request.input {
        case .pick, .pickMultiple, .capture: phase = .awaitingSource
        default: phase = .loading
        }
        openInput()
    }

    /// 적용한 편집만 남긴다. 도구에서 바꾸는 중인 값은 남기지 않는다.
    private func persistSession() {
        guard let session, phase == .ready, !delivered, !history.current.clips.isEmpty else { return }
        var files = Set<String>()
        let videos = sources.map { source in
            let file = session.name(for: source.url)
            files.insert(file)
            return file
        }
        let audio = session.audioFiles(audioSources, into: &files)
        session.keepImages(ImageStickers.names(in: (history.current.overlays + history.baseline.overlays).map(\.overlay)), into: &files)
        session.save(VideoSessionState(sources: videos, audio: audio, current: history.current, baseline: history.baseline,
                                       hostSources: hostSourceCount), files: files)
    }

    // MARK: - 다시 편집

    /// 호스트 입력을 모두 열고 편집 내용을 놓는다. 원본이 없거나 다르면 실패로 둔다.
    private func reopen(_ urls: [URL], project: ProjectPayload, edit: VideoEdit) {
        phase = .loading
        Task {
            var opened: [VideoSource] = []
            @MainActor func fail(_ error: EditorError) {
                opened.forEach { $0.close() }
                phase = .failed(error)
            }
            guard urls.count == project.inputCount else { return fail(.logged(.sourceUnavailable, "project sources")) }
            for (index, url) in urls.enumerated() {
                do {
                    let local = try await OutputStore.copyToTemporaryInBackground(url, fallbackExtension: "mov")
                    let source: VideoSource
                    do {
                        source = try await VideoSource.open(url: local, removeOnClose: true)
                    } catch {
                        OutputStore.discardTemporary(local)
                        throw error
                    }
                    opened.append(source)
                    guard ProjectPayload.fingerprint(url: source.url, size: source.uprightSize, durationUs: source.duration) == project.sources[index] else {
                        return fail(.logged(.invalidSource, "project source differs"))
                    }
                } catch {
                    return fail((error as? EditorError) ?? .logged(.unknown, "reopen video: \(error)"))
                }
                if delivered { opened.forEach { $0.close() }; return }
            }
            let valid = edit.clips.allSatisfy { clip in
                opened.indices.contains(clip.source) && clip.sourceRange.start >= 0 && clip.sourceRange.end <= opened[clip.source].duration
                    && clip.sourceRange.end > clip.sourceRange.start
            }
            guard valid, edit.audio.isEmpty else { return fail(.logged(.invalidProject, "project clips out of range")) }
            sources = opened
            hostSourceCount = opened.count
            thumbnailer = VideoThumbnailer(sources: sources)
            history = VideoHistory(edit)
            selectedClipId = edit.clips.first?.id
            phase = .ready
            observePlayer()
            rebuildPreview(immediately: true)
        }
    }

    /// 지금 편집의 다시 편집용 내용. 편집기 안에서 더한 영상·음악·녹음을 쓰면 `nil`.
    private func makeProject(_ edit: VideoEdit) -> EditedProject? {
        guard request.input.isFileList, hostSourceCount > 0, edit.audio.isEmpty, edit.clips.allSatisfy({ $0.source < hostSourceCount }) else { return nil }
        let fingerprints = sources.prefix(hostSourceCount).map {
            ProjectPayload.fingerprint(url: $0.url, size: $0.uprightSize, durationUs: $0.duration)
        }
        return try? EditedProject(ProjectPayload(kind: ProjectPayload.videoKind, inputCount: hostSourceCount, sources: Array(fingerprints), video: edit))
    }

    /// 선택기가 넘긴 항목.
    struct ItemBox: @unchecked Sendable { let provider: NSItemProvider }

    nonisolated static func copyToTemporary(_ url: URL) throws(EditorError) -> URL {
        try OutputStore.copyToTemporary(url, fallbackExtension: "mov")
    }

    // MARK: - 재생

    private func observePlayer() {
        guard timeObserver == nil else { return }
        timeObserver = player.addPeriodicTimeObserver(forInterval: CMTime(value: 1, timescale: 30), queue: .main) { [weak self] time in
            MainActor.assumeIsolated {
                guard let self else { return }
                let local = time.micros
                self.position = min(self.duration, self.globalTime(local))
                self.refreshOverlayImage()
                let playing = self.player.timeControlStatus == .playing
                if self.isPlaying != playing { self.isPlaying = playing }
            }
        }
    }

    /// 자르기·회전 도구는 그 클립만 재생하므로 시각을 바꿔 준다.
    private var singleClipStart: Micros? {
        guard let tool = activeTool, tool.isGeometry, let index = selectedIndex else { return nil }
        return displayed.clipStarts[index]
    }

    private func globalTime(_ local: Micros) -> Micros { local + (singleClipStart ?? 0) }
    private func localTime(_ global: Micros) -> Micros { max(0, global - (singleClipStart ?? 0)) }

    func togglePlay() {
        if isPlaying {
            player.pause()
            playbackSession.end()
        } else {
            if position >= duration - Self.frameUs { seek(to: 0) }
            playbackSession.begin()
            player.play()
        }
        isPlaying.toggle()
    }

    func pause() {
        player.pause()
        isPlaying = false
        playbackSession.end()
    }

    func seek(to t: Micros, scrubbing: Bool = false) {
        let clamped = min(max(0, t), max(0, duration - 1))
        position = clamped
        if scrubbing { player.pause(); isPlaying = false; playbackSession.end() }
        player.seek(to: localTime(clamped).cmTime, toleranceBefore: .zero, toleranceAfter: .zero)
    }

    /// 편집이 바뀌면 120ms 뒤 미리 보기를 다시 만든다. 위치는 유지한다.
    func rebuildPreview(immediately: Bool = false) {
        rebuildTask?.cancel()
        let edit = displayed
        let sources = sources, audio = audioSources
        let single = activeTool?.isGeometry == true ? selectedIndex : nil
        rebuildTask = Task {
            if !immediately { try? await Task.sleep(nanoseconds: 120_000_000) }
            guard !Task.isCancelled, !edit.clips.isEmpty else { return }
            do {
                let built = try VideoCompositionBuilder.build(edit, sources: sources, audio: audio, maxShortSide: Self.previewShortSide,
                                                              frameRate: 30, overlays: false, singleClip: single)
                let item = AVPlayerItem(asset: built.asset)
                item.videoComposition = built.videoComposition
                item.audioMix = built.audioMix
                item.audioTimePitchAlgorithm = .spectral
                let wasPlaying = isPlaying
                player.replaceCurrentItem(with: item)
                renderSize = built.size
                previewFailed = false
                refreshOverlayImage(force: true)
                seek(to: position)
                if wasPlaying { player.play() }
            } catch {
                previewFailed = true
            }
        }
    }

    // MARK: - 도구

    func selectTool(_ tool: VideoTool) {
        guard phase == .ready, export == nil, tool != .transition else { return }
        if tool.isDraft || tool == .sticker || tool == .frame { pause() }
        activeTool = tool
        events.toolOpened(tool.rawValue)
        if tool.isDraft { working = history.current } else { toolEntry = history.current }
        if tool == .crop { cropAspect = entryAspect(currentGeometry) }
        if tool == .filter { makeFilterThumbnails() }
        if tool.isGeometry { loadCropFrame() }
        clearSelection()
        if tool == .text { beginText() }
        if tool == .watermark, working?.watermark == nil {
            working?.watermark = lastWatermark ?? request.config.watermark.map { config in
                var spec = config.spec
                if !config.applyOnOpen { spec.text = "" }
                return spec
            } ?? WatermarkSpec(text: "")
        }
        rebuildPreview(immediately: true)
    }

    func applyTool() {
        guard let tool = activeTool else { return }
        events.toolApplied(tool.rawValue)
        if tool.isDraft, var working {
            working.overlays.removeAll { timed in
                if case .text(let text, _) = timed.overlay.content { return text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
                return false
            }
            if let watermark = working.watermark, !watermark.isValid { working.watermark = nil }
            if let watermark = working.watermark { lastWatermark = watermark }
            working.clampTimed()
            history.commit(working)
        }
        closeTool()
    }

    private func closeTool() {
        let wasGeometry = activeTool?.isGeometry == true
        let start = singleClipStart
        working = nil
        activeTool = nil
        toolEntry = nil
        cropFrame = nil
        if wasGeometry, let start { position = min(duration, position + 0 * start) }
        rebuildPreview(immediately: true)
    }

    func discardTool() {
        guard let tool = activeTool else { return }
        if !tool.isDraft, let entry = toolEntry { history.commit(entry) }
        closeTool()
    }

    func onBack() {
        guard activeTool != nil else { requestClose(); return }
        if toolHasChanges { showDraftDialog = true } else { closeTool() }
    }

    func requestClose() {
        if export != nil { cancelExport() } else if isDirty { showDiscardDialog = true } else { finish(.cancelled) }
    }

    func discardAndClose() {
        showDiscardDialog = false
        finish(.cancelled)
    }

    func undo() {
        guard canUndo else { return }
        history.undo()
        ensureSelection()
        rebuildPreview()
    }

    func redo() {
        guard canRedo else { return }
        history.redo()
        ensureSelection()
        rebuildPreview()
    }

    private func ensureSelection() {
        if !displayed.clips.contains(where: { $0.id == selectedClipId }) { selectedClipId = displayed.clips.first?.id }
        if let id = selectedTransitionAfter, !hasBoundary(after: id) { selectedTransitionAfter = nil }
    }

    /// 바로 반영되는 도구는 기록에 남기고, 적용 전 도구는 작업 상태만 바꾼다.
    func change(commit: Bool = true, _ body: (inout VideoEdit) -> Void) {
        var edit = working ?? history.current
        body(&edit)
        if activeTool?.isDraft == true || !commit {
            working = edit
        } else {
            working = nil
            history.commit(edit)
        }
        rebuildPreview()
        refreshOverlayImage(force: true)
    }

    func commitGesture() {
        guard activeTool?.isDraft != true, let working else { return }
        history.commit(working)
        self.working = nil
        rebuildPreview()
    }

    private func changeSelectedClip(commit: Bool = true, _ body: (inout VideoClipState) -> Void) {
        guard let index = selectedIndex else { return }
        change(commit: commit) { edit in body(&edit.clips[index]) }
    }

    // MARK: - 클립

    func selectClip(at t: Micros) {
        if let found = displayed.locate(t) { selectedClipId = displayed.clips[found.index].id }
    }

    func splitAtPlayhead() {
        guard displayed.clips.count < request.config.maxClipCount else { showNotice("clip_limit"); return }
        let id = "clip-\(UUID().uuidString.prefix(8))"
        guard let next = displayed.splitting(at: position, minClip: minClip, newId: id) else { showNotice("split_unavailable"); return }
        change { $0 = next }
        selectedClipId = id
    }

    func moveSelectedClip(by offset: Int) {
        guard let index = selectedIndex else { return }
        let target = index + offset
        guard displayed.clips.indices.contains(target) else { return }
        change { $0.clips.swapAt(index, target) }
        seek(to: displayed.clipStarts[target])
    }

    func deleteSelectedClip() {
        guard let index = selectedIndex, displayed.clips.count > 1 else { return }
        change { edit in
            edit.clips.remove(at: index)
            edit.clampTimed()
            edit.pruneTransitions()
        }
        selectedClipId = displayed.clips[min(index, displayed.clips.count - 1)].id
        seek(to: min(position, duration))
    }

    func requestAddClips() {
        guard displayed.clips.count < request.config.maxClipCount else { showNotice("clip_limit"); return }
        guard maxTimeline - duration >= minClip else { showNotice("timeline_full"); return }
        showAddPicker = true
    }

    // MARK: - 구간

    /// 구간 손잡이를 끈다. 값은 원본 시각.
    func dragTrim(start: Bool, to sourceTime: Micros) {
        guard let index = selectedIndex, !displayed.clips[index].freezeFrame else { return }
        let clip = displayed.clips[index]
        if trimStart == nil { trimStart = clip }
        let others = duration - clip.outputDuration
        let minLen = Micros((Double(minClip) * clip.speed).rounded())
        let maxLen = Micros(Double(maxTimeline - others) * clip.speed)
        let sourceDuration = sources[clip.source].duration
        var range = clip.sourceRange
        if start {
            range.start = min(max(0, sourceTime), range.end - minLen)
            range.start = max(range.start, range.end - maxLen)
        } else {
            range.end = max(min(sourceDuration, sourceTime), range.start + minLen)
            range.end = min(range.end, range.start + maxLen)
        }
        change(commit: false) { $0.clips[index].sourceRange = range }
        let clipStart = displayed.clipStarts[index]
        seek(to: start ? clipStart : clipStart + displayed.clips[index].outputDuration - Self.frameUs, scrubbing: true)
    }

    func endTrim() {
        trimStart = nil
        if activeTool == nil { commitGesture() }
    }

    // MARK: - 속도

    func speedAllowed(_ speed: Double) -> String? {
        guard let clip = selectedClip else { return nil }
        let out = Micros((Double(clip.sourceRange.duration) / speed).rounded())
        if duration - clip.outputDuration + out > maxTimeline { return "speed_too_long" }
        if out < minClip { return "speed_too_short" }
        return nil
    }

    func selectSpeed(_ speed: Double) {
        guard selectedClip?.freezeFrame != true else { return }
        if let problem = speedAllowed(speed) { showNotice(problem); return }
        changeSelectedClip { $0.speed = speed }
        if let index = selectedIndex { seek(to: displayed.clipStarts[index]) }
    }

    // MARK: - 소리

    func setVolume(_ volume: Double, commit: Bool) {
        changeSelectedClip(commit: commit) { clip in
            clip.volume = min(VideoClipState.maxVolume, max(0, volume))
            clip.muted = false
        }
    }

    func toggleMute() {
        changeSelectedClip { $0.muted.toggle() }
    }

    // MARK: - 화면 비율

    func setCanvas(aspect: (Int, Int)?, fit: CanvasFit) {
        change { $0.canvas = CanvasState(aspectWidth: aspect?.0, aspectHeight: aspect?.1, fit: fit) }
    }

    // MARK: - 초기화

    func resetTool() {
        switch activeTool {
        case .trim:
            guard let clip = selectedClip else { return }
            let end = min(sources[clip.source].duration, Micros(Double(maxTimeline - (duration - clip.outputDuration)) * clip.speed))
            changeSelectedClip { $0.sourceRange = TimeRangeUs(start: 0, end: end) }
        case .crop:
            // 자유 비율을 허용하지 않으면 첫 비율로 되돌린다.
            let aspect = cropConfig.allowsFree ? CropAspect.free : (cropConfig.aspects.first ?? .free)
            cropAspect = aspect
            let size = selectedSource?.uprightSize.kotlin
            changeSelectedClip { clip in
                guard let size else { return }
                clip.effects.geometry = GeometryState(GeometryOperations.shared.withAspect(sourceSize: size, geometry: clip.effects.geometry.kotlin,
                                                                                            aspect: aspect.kotlin))
            }
        case .rotate:
            let size = selectedSource?.uprightSize.kotlin
            let aspect = cropConfig.allowsFree ? nil : cropConfig.aspects.first
            changeSelectedClip { clip in
                guard let size, let aspect else { clip.effects.geometry = GeometryState(); return }
                clip.effects.geometry = GeometryState(GeometryOperations.shared.withAspect(sourceSize: size, geometry: GeometryState().kotlin, aspect: aspect.kotlin))
            }
        case .speed: changeSelectedClip { $0.speed = 1 }
        case .adjust: changeSelectedClip { $0.effects.adjustments = [:] }
        case .filter: changeSelectedClip { $0.effects.filterId = "original"; $0.effects.filterIntensity = 0 }
        case .audio: changeSelectedClip { $0.muted = false; $0.volume = 1 }
        case .canvas: change { $0.canvas = CanvasState() }
        case .text: setTextStyle { $0 = TextStyle() }
        case .sticker:
            change { edit in edit.overlays.removeAll { if case .sticker = $0.overlay.content { true } else { false } } }
            showNotice("cleared")
        case .privacy:
            change { $0.masks = [] }
            showNotice("cleared")
        case .watermark: setWatermark { spec in spec = WatermarkSpec(text: spec.text) }
        default: break
        }
    }

    // MARK: - 저장

    /// 저장 단추. 저장 화면이 있으면 그것을 띄우고, 없으면 바로 저장한다.
    func requestSave() {
        guard phase == .ready, export == nil, !displayed.clips.isEmpty else { return }
        guard request.config.saveOptions != nil else { save(); return }
        if let tool = activeTool {
            if tool.isDraft { applyTool() } else if working != nil { showNotice("apply_first"); return } else { closeTool() }
        }
        pause()
        prepareSaveSelection()
        showSaveSheet = true
    }

    /// 호스트 저장 설정으로 바로 저장한다.
    func save() { startExport(config: request.export, useWriter: false) }

    /// 저장 화면에서 고른 값으로 저장한다.
    func saveWithSelection() {
        showSaveSheet = false
        startExport(config: selectedExportConfig, useWriter: true)
    }

    private func startExport(config: VideoExportConfig, useWriter: Bool) {
        guard phase == .ready, export == nil, !displayed.clips.isEmpty else { return }
        if let tool = activeTool {
            if tool.isDraft { applyTool() } else if working != nil { showNotice("apply_first"); return } else { closeTool() }
        }
        pause()
        lastExport = (config, useWriter)
        var edit = history.current
        if let config = request.config.watermark, config.locked { edit.watermark = config.spec }
        let sources = sources, audio = audioSources, target = request.output
        if VideoExporter.plan(edit, sources: sources, audio: audio, config: config).unreachableBytes != nil {
            sizeUnreachable()
            return
        }
        let project = makeProject(history.current)
        export = .running(.encoding, nil)
        IdleTimerHold.acquire()
        exportTask = Task {
            defer { IdleTimerHold.release() }
            do {
                let media = try await VideoExporter.export(edit, sources: sources, audio: audio, config: config, useWriter: useWriter) { fraction in
                    Task { @MainActor in if case .running = self.export { self.export = .running(.encoding, fraction) } }
                }
                var outputs = [media]
                do {
                    for frame in grabbedFrames { outputs.append(try VideoFrameGrabber.publish(frame)) }
                } catch {
                    // 사진 하나라도 옮기지 못하면 이번에 만든 결과를 모두 지운다.
                    outputs.forEach { FrameKitOutputs.delete($0.url) }
                    grabbedFrames.removeFirst(outputs.count - 1)
                    throw error
                }
                grabbedFrames = []
                var delivered = try await OutputDelivery.deliver(outputs, to: target)
                delivered[0].project = project
                finish(.success(output: delivered[0], outputs: delivered))
            } catch is CancellationError {
                export = nil
            } catch is VideoSizeUnreachable {
                export = nil
                sizeUnreachable()
            } catch {
                export = .failed((error as? EditorError) ?? .logged(.unknown, "video export: \(error)"))
            }
        }
    }

    /// 크기 상한에 맞출 수 없다. 편집기에서는 안내만 보이고, 혼합 편집이 저장을 맡았으면 오류로 알린다.
    private func sizeUnreachable() {
        if onExternalFinish != nil {
            export = .failed(.logged(.unsupportedOperation, "size unreachable"))
        } else {
            showNotice("video_size_unreachable")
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
        let last = lastExport ?? (request.export, false)
        startExport(config: last.config, useWriter: last.useWriter)
    }

    // MARK: - 기타

    func showNotice(_ key: String) {
        notice = key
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
        // 저장하지 않고 끝나면 모아 둔 프레임 사진을 지운다.
        if case .success = result {} else { grabbedFrames.forEach { try? FileManager.default.removeItem(at: $0.url) } }
        grabbedFrames = []
        events.finished(result, dirty: isDirty)
        onExternalFinish?(result)
        rebuildTask?.cancel()
        exportTask?.cancel()
        player.pause()
        player.replaceCurrentItem(with: nil)
        playbackSession.end()
        if let timeObserver { player.removeTimeObserver(timeObserver) }
        sources.forEach { $0.close() }
        audioSources.forEach { $0.close() }
        onFinish(result)
    }

    func dismissedWithoutResult() { finish(.cancelled) }
}

// MARK: - 색·기하 도구

extension VideoEditorModel {
    var currentGeometry: GeometryState { selectedClip?.effects.geometry ?? GeometryState() }
    func adjustmentValue(_ kind: AdjustKind) -> Double { selectedClip?.effects.adjustments[kind] ?? 0 }
    var currentFilterId: String { selectedClip?.effects.filterId ?? "original" }
    var currentFilterIntensity: Double { selectedClip?.effects.filterIntensity ?? 0 }
    var catalog: EditorCatalog { request.catalog }

    private var uprightKotlin: PixelSize? { selectedSource?.uprightSize.kotlin }

    func setAspect(_ aspect: CropAspect) {
        // 자유 비율이 없으면 직접 입력도 없으므로 목록 밖 비율은 받지 않는다.
        guard cropConfig.allowsFree || cropConfig.aspects.contains(aspect) else { return }
        cropAspect = aspect
        guard let size = uprightKotlin else { return }
        changeSelectedClip { clip in
            clip.effects.geometry = GeometryState(GeometryOperations.shared.withAspect(sourceSize: size, geometry: clip.effects.geometry.kotlin,
                                                                                        aspect: aspect.kotlin))
        }
    }

    func rotate(clockwise: Bool) {
        guard let size = uprightKotlin, let upright = selectedSource?.uprightSize else { return }
        // 자르기 도구의 고정 비율, 또는 자유 비율을 허용하지 않을 때 돌리기 전 비율을 유지한다.
        var keep: CropAspect?
        if activeTool == .crop, case .fixed = cropAspect { keep = cropAspect }
        if keep == nil, !cropConfig.allowsFree {
            keep = activeTool == .crop ? cropAspect : (cropConfig.aspects.first { matches($0, currentGeometry, upright) } ?? cropConfig.aspects.first)
        }
        changeSelectedClip { clip in
            let ops = GeometryOperations.shared
            var g = clockwise ? ops.rotateClockwise(geometry: clip.effects.geometry.kotlin) : ops.rotateCounterClockwise(geometry: clip.effects.geometry.kotlin)
            if let keep { g = ops.withAspect(sourceSize: size, geometry: g, aspect: keep.kotlin) }
            clip.effects.geometry = GeometryState(g)
        }
    }

    func flip(horizontal: Bool) {
        changeSelectedClip { clip in
            let ops = GeometryOperations.shared
            clip.effects.geometry = GeometryState(horizontal ? ops.flipHorizontal(geometry: clip.effects.geometry.kotlin)
                : ops.flipVertical(geometry: clip.effects.geometry.kotlin))
        }
    }

    func setStraighten(_ degrees: Double) {
        guard let size = uprightKotlin else { return }
        let start = straightenStart ?? currentGeometry
        straightenStart = start
        let minW = Double(cropConfig.minWidthPx), minH = Double(cropConfig.minHeightPx)
        changeSelectedClip { clip in
            let next = GeometryOperations.shared.withStraighten(sourceSize: size, start: start.kotlin, degrees: degrees)
            // 기울이면 자르기가 줄어든다. 최소 크기보다 작아지는 각도에서는 멈춘다.
            let frame = GeometryFrame(sourceSize: size, geometry: next)
            if CropBoundsCalculator.shared.meetsSize(frame: frame, crop: next.crop, minWidthPx: minW, minHeightPx: minH) {
                clip.effects.geometry = GeometryState(next)
            }
        }
    }

    func finishStraighten() { straightenStart = nil }

    func setAdjustment(_ kind: AdjustKind, display: Double) {
        let value = kind.fromDisplay(display)
        changeSelectedClip(commit: false) { $0.effects.adjustments[kind] = value == 0 ? nil : value }
    }

    func setFilterIntensity(display: Double) {
        changeSelectedClip(commit: false) { $0.effects.filterIntensity = min(1, max(0, display / 100)) }
    }

    func selectFilter(_ id: String) {
        changeSelectedClip { clip in
            if id == "original" {
                clip.effects.filterId = id
                clip.effects.filterIntensity = 0
            } else if clip.effects.filterId != id {
                clip.effects.filterId = id
                clip.effects.filterIntensity = 1
            }
        }
    }

    func beginCropDrag(_ handle: CropHandle) {
        cropDragStart = (currentGeometry.crop, handle)
        draggingCrop = true
    }

    func dragCrop(dx: Double, dy: Double) {
        guard let start = cropDragStart, let source = selectedSource else { return }
        let math = GeometryMath(source: source.uprightSize, geometry: currentGeometry)
        let pixelAspect: KotlinDouble? = cropAspect == .free ? nil
            : KotlinDouble(double: CropBoundsCalculator.shared.resolvePixelAspect(frame: math.frame, aspect: cropAspect.kotlin))
        let rect = CropHandleDrag.shared.drag(frame: math.frame, start: start.rect.kotlin, handle: start.handle, dx: dx, dy: dy, pixelAspect: pixelAspect,
                                              minWidthPx: Double(cropConfig.minWidthPx), minHeightPx: Double(cropConfig.minHeightPx))
        changeSelectedClip { $0.effects.geometry.crop = NRect(rect) }
    }

    func endCropDrag() {
        cropDragStart = nil
        draggingCrop = false
    }

    // MARK: 자르기 제약

    private var cropConfig: CropConfig { request.config.crop }

    /// 비율이 [aspect]와 같은지. 자유 비율은 늘 맞는다.
    private func matches(_ aspect: CropAspect, _ geometry: GeometryState, _ upright: PixelSizeValue) -> Bool {
        if aspect == .free { return true }
        let frame = GeometryFrame(sourceSize: upright.kotlin, geometry: geometry.kotlin)
        let target = CropBoundsCalculator.shared.resolvePixelAspect(frame: frame, aspect: aspect.kotlin)
        return abs(frame.pixelAspect(crop: geometry.crop.kotlin) / target - 1) < 1e-3
    }

    /// 새 클립의 처음 기하. 자유 비율이 없고 원본 비율이 맞지 않으면 첫 비율의 가장 큰 가운데 자르기다. 최소 크기를 채우지 못하면 `nil`.
    func startGeometry(_ upright: PixelSizeValue) -> GeometryState? {
        let config = cropConfig
        let start: CropAspect? = config.allowsFree || config.aspects.contains(where: { matches($0, GeometryState(), upright) }) ? nil : config.aspects.first
        let frame = GeometryFrame(sourceSize: upright.kotlin, geometry: GeometryState().kotlin)
        guard CropBoundsCalculator.shared.canFit(frame: frame, aspect: (start ?? .free).kotlin,
                                                  minWidthPx: Double(config.minWidthPx), minHeightPx: Double(config.minHeightPx)) else { return nil }
        guard let start else { return GeometryState() }
        return GeometryState(GeometryOperations.shared.withAspect(sourceSize: upright.kotlin, geometry: GeometryState().kotlin, aspect: start.kotlin))
    }

    func meetsCropConstraints(_ geometry: GeometryState, _ upright: PixelSizeValue) -> Bool {
        let frame = GeometryFrame(sourceSize: upright.kotlin, geometry: geometry.kotlin)
        return (cropConfig.allowsFree || cropConfig.aspects.contains { matches($0, geometry, upright) })
            && CropBoundsCalculator.shared.meetsSize(frame: frame, crop: geometry.crop.kotlin,
                                                     minWidthPx: Double(cropConfig.minWidthPx), minHeightPx: Double(cropConfig.minHeightPx))
    }

    /// 자르기 도구를 열 때 고를 비율.
    private func entryAspect(_ geometry: GeometryState) -> CropAspect {
        if cropConfig.allowsFree { return .free }
        guard let upright = selectedSource?.uprightSize else { return cropConfig.aspects.first ?? .free }
        return cropConfig.aspects.first { matches($0, geometry, upright) } ?? cropConfig.aspects.first ?? .free
    }

    var cropAspectOptions: [CropAspect] { cropConfig.aspects }
    var allowsCustomAspect: Bool { cropConfig.allowsFree }
    var cropMinimumSize: (width: Int, height: Int)? { cropConfig.hasMinimumSize ? (cropConfig.minWidthPx, cropConfig.minHeightPx) : nil }

    // MARK: 자동 보정

    var supportsAutoAdjust: Bool { true }

    /// 선택한 클립의 재생 위치 프레임(위치가 클립 밖이면 첫 프레임)을 자르기·회전대로 그려, 밝기 분포로 노출·대비·밝은/어두운 영역·채도·
    /// 색온도·색조를 정해 실행 취소 한 단계로 넣는다. 다른 보정 값은 그대로 둔다.
    func autoAdjust() {
        guard activeTool == .adjust, working == nil, export == nil, !autoRunning, let clip = selectedClip, let source = selectedSource else { return }
        let found = displayed.locate(position)
        let time = found?.index == selectedIndex ? found?.sourceTime ?? clip.sourceRange.start : clip.sourceRange.start
        let upright = source.uprightSize
        let plain = { var e = PhotoEdit(grainSeed: 0); e.geometry = clip.effects.geometry; return e }()
        let base = { var e = PhotoEdit(grainSeed: 0); e.adjustments = clip.effects.adjustments; return e }()
        let before = history.current
        autoRunning = true
        Task {
            defer { autoRunning = false }
            guard let frame = await source.frame(at: time, maxSide: CGFloat(EditorModel.autoSamplePx * 2)) else { return }
            let values = await Task.detached(priority: .userInitiated) {
                EditorModel.autoValues(preview: frame, upright: upright, plain: plain, base: base)
            }.value
            // 계산하는 사이 도구를 닫거나 다른 편집을 했으면 넣지 않는다.
            guard let values, activeTool == .adjust, working == nil, history.current == before, values != clip.effects.adjustments else { return }
            changeSelectedClip { $0.effects.adjustments = values }
        }
    }

    /// 자르기 화면에 쓸 지금 위치의 클립 프레임.
    private func loadCropFrame() {
        guard let clip = selectedClip, let source = selectedSource, let found = displayed.locate(position) else { return }
        let time = found.index == selectedIndex ? found.sourceTime : clip.sourceRange.start
        Task {
            if let image = await source.frame(at: time, maxSide: 1280) { cropFrame = image.cgImage }
        }
    }

    /// 필터 작은 그림(선택 클립 첫 프레임).
    private func makeFilterThumbnails() {
        guard filterThumbnails.isEmpty, let clip = selectedClip, let source = selectedSource else { return }
        let seed = displayed.grainSeed
        Task {
            guard let upright = await source.frame(at: clip.sourceRange.start, maxSide: 200) else { return }
            let thumbnails = await Task.detached {
                let frame = upright.cgImage
                var result: [String: CGImage] = [:]
                let size = PixelSizeValue(width: frame.width, height: frame.height)
                for id in FilterCatalog.shared.all.map(\.id) {
                    var edit = PhotoEdit(grainSeed: seed)
                    edit.filterId = id
                    edit.filterIntensity = id == "original" ? 0 : 1
                    if let image = try? PhotoRenderer.render(image: UprightImage(cgImage: frame), uprightSize: size, edit: edit, crop: .full,
                                                             output: size, background: nil, includeCanvasEffects: true) {
                        result[id] = image
                    }
                }
                return result
            }.value
            filterThumbnails = thumbnails
        }
    }
}

// MARK: - 호스트 닫기

extension VideoEditorModel: HostCloseTarget {
    /// SDK 시트가 떠 있다.
    var hostSheetOpen: Bool { showAddPicker || showMusicPicker || showRecorder || showSaveSheet }

    var hostCanDismiss: Bool { !hostCloseBlocked && !hostSheetOpen && !discardAfterSheet && phase != .loading }

    /// 저장 중이거나 확인 대화상자가 떠 있다. 이때는 호스트 닫기를 받지 않는다.
    var hostCloseBlocked: Bool { delivered || export != nil || showDiscardDialog || showDraftDialog }

    /// 닫기 단추와 같다. 도구에서 적용 전인 내용도 바꾼 것으로 본다. 녹음 시트는 닫히면서 녹음을 버린다.
    func hostRequestClose() {
        guard !hostCloseBlocked, !discardAfterSheet else { return }
        switch phase {
        case .loading: return
        case .awaitingSource: finish(.cancelled)
        case .failed(let error): finish(.failure(error))
        case .ready:
            let hadSheet = hostSheetOpen
            showAddPicker = false
            showMusicPicker = false
            showRecorder = false
            showSaveSheet = false
            guard isDirty else { finish(.cancelled); return }
            // 시트가 내려가기 전에 대화상자를 띄우면 보이지 않으므로 기다린다.
            if hadSheet { discardAfterSheet = true } else { showDiscardDialog = true }
        }
    }

    /// 화면의 시트가 내려갔다.
    func sheetDismissed() {
        guard discardAfterSheet else { return }
        discardAfterSheet = false
        if !delivered && export == nil { showDiscardDialog = true }
    }
}
