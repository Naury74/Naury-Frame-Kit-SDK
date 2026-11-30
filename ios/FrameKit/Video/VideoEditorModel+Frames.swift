import CoreGraphics
import Foundation

// MARK: - 클립 경계 전환

extension VideoEditorModel {
    /// 타임라인에 클립 경계 표시가 보인다.
    var showsBoundaries: Bool { tools.contains(.transition) && displayed.clips.count > 1 && activeTool == nil && export == nil }

    /// [clipId] 뒤에 다음 클립이 있다.
    func hasBoundary(after clipId: String) -> Bool {
        guard let index = displayed.clips.firstIndex(where: { $0.id == clipId }) else { return false }
        return index < displayed.clips.count - 1
    }

    var selectedTransition: ClipTransitionState? { selectedTransitionAfter.flatMap { displayed.transition(after: $0) } }

    func selectBoundary(after clipId: String) {
        guard hasBoundary(after: clipId) else { return }
        clearSelection()
        selectedTransitionAfter = clipId
    }

    /// 재생 위치에서 가장 가까운 경계를 고른다(손쉬운 사용 동작).
    func selectNearestBoundary() {
        let edit = displayed
        let starts = edit.clipStarts
        guard edit.clips.count > 1 else { return }
        let index = (1..<edit.clips.count).min { abs(starts[$0] - position) < abs(starts[$1] - position) } ?? 1
        selectBoundary(after: edit.clips[index - 1].id)
    }

    /// 고른 경계의 전환 종류를 정한다. 없으면 기본 길이로 만든다.
    func setTransitionKind(_ kind: ClipTransitionState.Kind) {
        guard let id = selectedTransitionAfter else { return }
        change { edit in
            var transition = edit.transition(after: id) ?? ClipTransitionState(afterClipId: id, kind: kind)
            transition.kind = kind
            edit.setTransition(after: id, transition)
        }
    }

    func setTransitionDuration(_ duration: Micros) {
        guard let id = selectedTransitionAfter, var transition = displayed.transition(after: id) else { return }
        transition.duration = min(max(duration, ClipTransitionState.minDuration), ClipTransitionState.maxDuration)
        change { $0.setTransition(after: id, transition) }
    }

    func removeTransition() {
        guard let id = selectedTransitionAfter else { return }
        change { $0.setTransition(after: id, nil) }
    }
}

// MARK: - 프레임 사진·정지 화면

extension VideoEditorModel {
    var canGrabFrames: Bool { request.config.maxFrameGrabs > 0 }

    /// 고를 수 있는 정지 화면 길이. 최소 클립 길이보다 짧은 것은 뺀다.
    var freezeLengths: [Micros] { FreezeFrameMath.durationPresets.filter { $0 >= minClip && $0 <= FreezeFrameMath.maxDuration } }

    /// 재생 위치의 결과 프레임을 저장 크기 JPEG로 모은다. 실행 취소 단계가 아니다.
    func grabFrame() {
        guard canGrabFrames, !grabbing, phase == .ready, export == nil else { return }
        guard grabbedFrames.count < request.config.maxFrameGrabs else { showNotice("frame_photo_limit"); return }
        pause()
        var edit = displayed
        if let config = request.config.watermark, config.locked { edit.watermark = config.spec }
        let sources = sources, config = request.export, t = position
        grabbing = true
        Task {
            defer { grabbing = false }
            do {
                let frame = try await VideoFrameGrabber.grab(edit, sources: sources, at: t, config: config)
                guard !isFinished else { try? FileManager.default.removeItem(at: frame.url); return }
                grabbedFrames.append(frame)
                showNotice("frame_photo_added")
            } catch {
                frameKitLog.error("frame grab failed: \(String(describing: error), privacy: .public)")
                if !isFinished { showNotice("frame_failed") }
            }
        }
    }

    /// 재생 위치에 정지 화면을 넣는다. 클립 수·전체 길이 상한을 지킨다.
    func insertFreezeFrame() {
        guard let length = freezeLengths.contains(freezeLength) ? freezeLength : freezeLengths.first else { return }
        let freezeId = "freeze-\(UUID().uuidString.prefix(8))"
        guard let next = displayed.insertingFreeze(at: position, length: length, minClip: minClip, freezeId: freezeId,
                                                   splitId: "clip-\(UUID().uuidString.prefix(8))") else {
            showNotice("split_unavailable")
            return
        }
        guard next.clips.count <= request.config.maxClipCount else { showNotice("clip_limit"); return }
        guard next.duration <= maxTimeline else { showNotice("timeline_full"); return }
        change { $0 = next }
        selectedClipId = freezeId
        if let index = displayed.clips.firstIndex(where: { $0.id == freezeId }) { seek(to: displayed.clipStarts[index]) }
    }
}

// MARK: - 저장 화면

/// 저장 화면의 해상도 선택지. [shortSide]는 짧은 변 상한, [size]는 그때 결과 크기다.
struct VideoResolutionChoice: Hashable {
    let shortSide: Int
    let size: CGSize

    var label: Int { Int(min(size.width, size.height)) }
}

extension VideoEditorModel {
    /// 같은 결과 크기가 되는 선택지는 하나만 남긴다. 호스트 `maxShortSide`보다 큰 값과 최소 자르기 크기보다 작아지는 값은 뺀다.
    var resolutionChoices: [VideoResolutionChoice] {
        let host = request.export.maxShortSide
        var result: [VideoResolutionChoice] = []
        let crop = request.config.crop
        for side in (request.config.saveOptions?.resolutions ?? []).sorted() where side <= host {
            let size = VideoCompositionBuilder.canvasSize(history.current, sources: sources, maxShortSide: side)
            // 호스트 기본 해상도가 아니면서 최소 자르기 크기보다 작게 줄이는 선택지는 뺀다.
            if side != host && (Int(size.width) < crop.minWidthPx || Int(size.height) < crop.minHeightPx) { continue }
            if !result.contains(where: { $0.size == size }) { result.append(VideoResolutionChoice(shortSide: side, size: size)) }
        }
        if result.isEmpty {
            result = [VideoResolutionChoice(shortSide: host, size: VideoCompositionBuilder.canvasSize(history.current, sources: sources, maxShortSide: host))]
        }
        return result
    }

    var qualityChoices: [VideoQuality] {
        var seen = Set<VideoQuality>()
        return (request.config.saveOptions?.qualities ?? [request.export.quality]).filter { seen.insert($0).inserted }
    }

    /// HEVC 켜기를 보인다: 호스트가 허용하고 기기에 인코더가 있다.
    var hevcChoiceAvailable: Bool { request.config.saveOptions?.allowHEVC == true && HEVCSupport.canEncode }

    /// 저장 화면을 열 때 호스트 저장 설정에 맞춘다.
    func prepareSaveSelection() {
        let choices = resolutionChoices
        let hostSize = VideoCompositionBuilder.canvasSize(history.current, sources: sources, maxShortSide: request.export.maxShortSide)
        saveShortSide = (choices.first { $0.size == hostSize } ?? choices.last)?.shortSide ?? request.export.maxShortSide
        let qualities = qualityChoices
        saveQuality = qualities.contains(request.export.quality) ? request.export.quality : (qualities.last ?? .high)
        saveHEVC = hevcChoiceAvailable && request.export.codec == .hevc
    }

    var selectedExportConfig: VideoExportConfig {
        var config = request.export
        config.maxShortSide = saveShortSide
        config.quality = saveQuality
        config.codec = saveHEVC && hevcChoiceAvailable ? .hevc : .h264
        return config
    }

    /// 고른 값의 저장 계획. 예상 크기와 크기 상한 초과를 보인다.
    var selectedExportPlan: VideoExportPlan {
        VideoExporter.plan(history.current, sources: sources, audio: audioSources, config: selectedExportConfig)
    }
}
