import AVFoundation
import CoreGraphics
import Foundation
import Testing
import UIKit
@testable import FrameKit

/// 프레임마다 초록이 4씩 밝아지는 시험 영상(30fps).
private func makeRampVideo(seconds: Double = 2, width: Int = 160, height: Int = 120) async throws -> URL {
    let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".mp4")
    let writer = try AVAssetWriter(outputURL: url, fileType: .mp4)
    let input = AVAssetWriterInput(mediaType: .video, outputSettings: [
        AVVideoCodecKey: AVVideoCodecType.h264, AVVideoWidthKey: width, AVVideoHeightKey: height,
    ])
    let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
        kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA, kCVPixelBufferWidthKey as String: width,
        kCVPixelBufferHeightKey as String: height,
    ])
    writer.add(input)
    writer.startWriting()
    writer.startSession(atSourceTime: .zero)
    for i in 0..<Int(seconds * 30) {
        while !input.isReadyForMoreMediaData { try await Task.sleep(nanoseconds: 5_000_000) }
        var buffer: CVPixelBuffer?
        CVPixelBufferPoolCreatePixelBuffer(nil, adaptor.pixelBufferPool!, &buffer)
        let pb = buffer!
        CVPixelBufferLockBaseAddress(pb, [])
        let row = CVPixelBufferGetBytesPerRow(pb)
        let base = CVPixelBufferGetBaseAddress(pb)!.bindMemory(to: UInt8.self, capacity: row * height)
        for y in 0..<height {
            for x in 0..<width {
                let o = y * row + x * 4
                base[o] = 0; base[o + 1] = UInt8(min(255, i * 4)); base[o + 2] = 0; base[o + 3] = 255
            }
        }
        CVPixelBufferUnlockBaseAddress(pb, [])
        adaptor.append(pb, withPresentationTime: CMTime(value: CMTimeValue(i), timescale: 30))
    }
    input.markAsFinished()
    await writer.finishWriting()
    return url
}

private func frameAt(_ url: URL, _ seconds: Double) async throws -> CGImage {
    let generator = AVAssetImageGenerator(asset: AVURLAsset(url: url))
    generator.requestedTimeToleranceBefore = .zero
    generator.requestedTimeToleranceAfter = .zero
    return try await generator.frameImage(at: CMTime(seconds: seconds, preferredTimescale: 600))
}

private func clip(_ id: String, _ start: Micros, _ end: Micros, speed: Double = 1) -> VideoClipState {
    VideoClipState(id: id, source: 0, sourceRange: TimeRangeUs(start: start, end: end), speed: speed)
}

/// Android core TransitionsAndFreezeTest와 같은 값을 확인한다.
struct VideoTransitionMathTests {
    private let twoClips = VideoEdit(clips: [clip("a", 0, 4_000_000), clip("b", 0, 4_000_000)])

    @Test func fadeDarkensTowardTheBoundaryAndClearsAfterIt() {
        var edit = twoClips
        edit.setTransition(after: "a", ClipTransitionState(afterClipId: "a", kind: .fadeBlack, duration: 1_000_000))
        let windows = TransitionMath.windows(edit)
        #expect(TransitionMath.fade(windows, at: 3_400_000) == nil)
        #expect(TransitionMath.fade(windows, at: 3_500_000)?.amount == 0)
        #expect(TransitionMath.fade(windows, at: 3_750_000)?.amount == 0.5)
        #expect(TransitionMath.fade(windows, at: 4_000_000) == TransitionMath.Fade(kind: .fadeBlack, amount: 1))
        #expect(TransitionMath.fade(windows, at: 4_250_000)?.amount == 0.5)
        #expect(TransitionMath.fade(windows, at: 4_500_000) == nil)
        #expect(edit.duration == 8_000_000)
    }

    @Test func fadeHalvesShrinkToHalfOfAShortClip() {
        let edit = VideoEdit(clips: [clip("a", 0, 4_000_000), clip("b", 0, 600_000)],
                             transitions: [ClipTransitionState(afterClipId: "a", kind: .fadeWhite, duration: 2_000_000)])
        #expect(TransitionMath.windows(edit).map(\.range) == [TimeRangeUs(start: 3_000_000, end: 4_300_000)])
    }

    @Test func transitionsAfterTheLastOrAMissingClipAreNotUsed() {
        var edit = twoClips
        edit.transitions = [ClipTransitionState(afterClipId: "b", kind: .fadeBlack), ClipTransitionState(afterClipId: "x", kind: .fadeBlack)]
        #expect(TransitionMath.windows(edit).isEmpty)
        edit.pruneTransitions()
        #expect(edit.transitions.map(\.afterClipId) == ["b"])
    }

    @Test func splittingAClipMovesItsTransitionToTheSecondPiece() throws {
        var edit = twoClips
        edit.transitions = [ClipTransitionState(afterClipId: "a", kind: .fadeBlack)]
        let split = try #require(edit.splitting(at: 2_000_000, minClip: 100_000, newId: "a2"))
        #expect(split.transitions.map(\.afterClipId) == ["a2"])
        #expect(TransitionMath.windows(split).map(\.boundary) == [4_000_000])
    }

    @Test func freezeFrameGoesBetweenSplitHalvesAndShowsThePlayheadFrame() throws {
        let edit = VideoEdit(clips: [clip("a", 1_000_000, 5_000_000, speed: 2)])
        let inserted = try #require(edit.insertingFreeze(at: 1_000_000, length: 2_000_000, minClip: 100_000, freezeId: "f", splitId: "a2"))
        #expect(inserted.clips.map(\.id) == ["a", "f", "a2"])
        let freeze = inserted.clips[1]
        #expect(freeze.freezeFrame)
        #expect(freeze.sourceRange == TimeRangeUs(start: 3_000_000, end: 5_000_000))
        #expect(freeze.outputDuration == 2_000_000)
        #expect(inserted.duration == 4_000_000)
        #expect(inserted.locate(2_500_000)?.sourceTime == 3_000_000)
    }

    @Test func freezeNearABoundaryGoesToTheBoundaryAndAtTheEndUsesTheLastFrame() throws {
        let near = try #require(twoClips.insertingFreeze(at: 50_000, length: 1_000_000, minClip: 100_000, freezeId: "f", splitId: "s"))
        let end = try #require(twoClips.insertingFreeze(at: 8_000_000, length: 1_000_000, minClip: 100_000, freezeId: "f", splitId: "s"))
        #expect(near.clips.map(\.id) == ["f", "a", "b"])
        #expect(end.clips.last?.sourceRange.start == 3_999_999)
        #expect(twoClips.insertingFreeze(at: 0, length: 50_000, minClip: 100_000, freezeId: "f", splitId: "s") == nil)
    }

    @Test func splittingAFreezeFrameKeepsTheSameFrame() throws {
        let freeze = VideoClipState(id: "f", source: 0, sourceRange: TimeRangeUs(start: 9_000_000, end: 12_000_000), freezeFrame: true)
        let split = try #require(VideoEdit(clips: [freeze]).splitting(at: 1_000_000, minClip: 100_000, newId: "f2"))
        #expect(split.clips.map(\.sourceRange) == [TimeRangeUs(start: 9_000_000, end: 10_000_000), TimeRangeUs(start: 9_000_000, end: 11_000_000)])
    }

    @Test func bitrateFollowsQualityAndCodec() {
        #expect(VideoBitrateMath.videoBitrate(width: 1920, height: 1080, frameRate: 30, quality: .high, codec: .h264) == 8_709_120)
        #expect(VideoBitrateMath.videoBitrate(width: 1920, height: 1080, frameRate: 30, quality: .high, codec: .hevc) == 5_225_472)
        #expect(VideoBitrateMath.videoBitrate(width: 1920, height: 1080, frameRate: 30, quality: .high, codec: .h264, maxBitrate: 2_000_000) == 2_000_000)
        #expect(VideoBitrateMath.videoBitrate(width: 16, height: 16, frameRate: 1, quality: .low, codec: .h264) == VideoBitrateMath.minVideoBitrate)
    }

    @Test func targetSizeLowersTheBitrateUntilTheLowQualityFloor() {
        let duration: Micros = 60_000_000
        func fit(_ bytes: Int64) -> VideoBitrateMath.SizeFit {
            VideoBitrateMath.fitToSize(maxBytes: bytes, duration: duration, hasAudio: true, width: 1280, height: 720, frameRate: 30,
                                       quality: .high, codec: .h264)
        }
        #expect(fit(500_000_000) == .fits(VideoBitrateMath.videoBitrate(width: 1280, height: 720, frameRate: 30, quality: .high, codec: .h264)))
        guard case .fits(let bitrate) = fit(20_000_000) else { Issue.record("not fitted"); return }
        #expect(VideoBitrateMath.estimateBytes(videoBitrate: bitrate, duration: duration, hasAudio: true) <= 20_000_000)
        #expect(bitrate >= VideoBitrateMath.videoBitrate(width: 1280, height: 720, frameRate: 30, quality: .low, codec: .h264))
        guard case .unreachable(let minimum) = fit(5_000_000) else { Issue.record("reachable"); return }
        #expect(minimum > 5_000_000)
    }

    @Test func oldSessionJSONWithoutNewFieldsStillDecodes() throws {
        let edit = VideoEdit(clips: [clip("a", 0, 1_000_000)], transitions: [ClipTransitionState(afterClipId: "a", kind: .fadeWhite)])
        var json = try #require(JSONSerialization.jsonObject(with: JSONEncoder().encode(edit)) as? [String: Any])
        json.removeValue(forKey: "transitions")
        var clips = try #require(json["clips"] as? [[String: Any]])
        clips[0].removeValue(forKey: "freezeFrame")
        clips[0].removeValue(forKey: "mutedRanges")
        json["clips"] = clips
        let decoded = try JSONDecoder().decode(VideoEdit.self, from: JSONSerialization.data(withJSONObject: json))
        #expect(decoded.transitions.isEmpty)
        #expect(decoded.clips.first?.freezeFrame == false)
        #expect(decoded.clips.first?.sourceRange == edit.clips[0].sourceRange)
        var freeze = edit
        freeze.clips[0].freezeFrame = true
        #expect(try JSONDecoder().decode(VideoEdit.self, from: JSONEncoder().encode(freeze)) == freeze)
    }

    @Test func newConfigurationIsValidated() {
        var request = VideoEditorRequest(input: .pick)
        #expect(request.validate().isEmpty)
        request.config.maxFrameGrabs = 21
        request.config.saveOptions = VideoSaveOptions(resolutions: [], qualities: [])
        request.export.maxVideoBitrate = 99_999
        request.export.maxFileSize = 10
        let paths = Set(request.validate().map(\.path))
        #expect(paths == ["config.maxFrameGrabs", "config.saveOptions.resolutions", "config.saveOptions.qualities",
                          "export.maxVideoBitrate", "export.maxFileSize"])
        // 이전 판 생성자도 그대로 쓴다.
        #expect(VideoExportConfig(maxShortSide: 720).isLegacyDefault)
        #expect(VideoEditorConfig(maxClipCount: 3).maxFrameGrabs == 10)
    }
}

struct VideoTransitionExportTests {
    @Test func fadeAndFreezeAppearInTheResult() async throws {
        let source = try await VideoSource.open(url: try await makeRampVideo(), removeOnClose: true)
        defer { source.close() }
        var edit = VideoEdit(clips: [clip("a", 0, 1_000_000), clip("b", 1_000_000, 2_000_000)])
        edit.setTransition(after: "a", ClipTransitionState(afterClipId: "a", kind: .fadeBlack, duration: 600_000))
        edit = try #require(edit.insertingFreeze(at: 1_500_000, length: 1_000_000, minClip: 100_000, freezeId: "f", splitId: "b2"))
        #expect(edit.clips.map(\.id) == ["a", "b", "f", "b2"])
        let media = try await VideoExporter.export(edit, sources: [source], audio: [], config: VideoExportConfig()) { _ in }
        defer { FrameKitOutputs.delete(media.url) }
        #expect(abs((media.durationMs ?? 0) - 3000) < 100)
        let boundary = try await frameAt(media.url, 1.0)
        #expect(pixel(boundary, x: 20, y: 20).g < 25)
        let before = try await frameAt(media.url, 0.3)
        #expect(pixel(before, x: 20, y: 20).g > 30)
        // 정지 화면(원본 1.5초 프레임)은 길이 내내 같고, 원본 1.45초(앞 조각)와 1.55초(뒤 조각) 사이 밝기다. 그 뒤는 다시 흐른다.
        let g = { (image: CGImage) in pixel(image, x: 20, y: 20).g }
        let justBefore = g(try await frameAt(media.url, 1.45))
        let freezeStart = g(try await frameAt(media.url, 1.6))
        let freezeEnd = g(try await frameAt(media.url, 2.4))
        let justAfter = g(try await frameAt(media.url, 2.55))
        let after = g(try await frameAt(media.url, 2.9))
        #expect(freezeStart >= justBefore - 3 && freezeStart <= justAfter + 3, "\(justBefore) \(freezeStart) \(justAfter)")
        #expect(abs(freezeEnd - freezeStart) < 6)
        #expect(after > freezeEnd + 15, "\(freezeEnd) \(after)")
    }

    @Test func whiteFadeCoversTheBoundaryFrame() async throws {
        let source = try await VideoSource.open(url: try await makeTestVideo(), removeOnClose: true)
        defer { source.close() }
        let edit = VideoEdit(clips: [clip("a", 0, 1_000_000), clip("b", 0, 1_000_000)],
                             transitions: [ClipTransitionState(afterClipId: "a", kind: .fadeWhite)])
        let media = try await VideoExporter.export(edit, sources: [source], audio: [], config: VideoExportConfig()) { _ in }
        defer { FrameKitOutputs.delete(media.url) }
        let p = pixel(try await frameAt(media.url, 1.0), x: 20, y: 120)
        #expect(p.r > 230 && p.g > 230 && p.b > 230)
    }

    @Test func writerPathUsesChosenCodecOrFallsBack() async throws {
        let source = try await VideoSource.open(url: try await makeTestVideo(), removeOnClose: true)
        let music = try await AudioSource.open(url: try makeTestAudio(), name: "tone")
        defer { source.close() }
        var edit = VideoEdit(clips: [clip("a", 0, 2_000_000)])
        edit.audio = [AudioClipState(id: "m", source: 0, sourceRange: TimeRangeUs(start: 0, end: music.duration), timelineStart: 0, loop: true)]
        let config = VideoExportConfig(maxShortSide: 240, quality: .standard, codec: .hevc)
        let media = try await VideoExporter.export(edit, sources: [source], audio: [music], config: config) { _ in }
        defer { FrameKitOutputs.delete(media.url) }
        let asset = AVURLAsset(url: media.url)
        let track = try #require(try await asset.loadTracks(withMediaType: .video).first)
        let format = try #require(try await track.load(.formatDescriptions).first)
        let subtype = CMFormatDescriptionGetMediaSubType(format)
        if HEVCSupport.canEncode {
            #expect(subtype == kCMVideoCodecType_HEVC)
            #expect(!media.warnings.contains(.codecFallback))
        } else {
            #expect(subtype == kCMVideoCodecType_H264)
            #expect(media.warnings.contains(.codecFallback))
        }
        #expect(media.width == 320 && media.height == 240)
        #expect(try await !asset.loadTracks(withMediaType: .audio).isEmpty)
        #expect(abs((media.durationMs ?? 0) - 2000) < 100)
    }

    @Test func fileSizeLimitLowersQualityOrRefuses() async throws {
        let source = try await VideoSource.open(url: try await makeTestVideo(), removeOnClose: true)
        defer { source.close() }
        let edit = VideoEdit(clips: [clip("a", 0, 2_000_000)])
        let fitted = try await VideoExporter.export(edit, sources: [source], audio: [], config: VideoExportConfig(maxFileSize: 150_000)) { _ in }
        defer { FrameKitOutputs.delete(fitted.url) }
        #expect(fitted.fileSize <= 150_000)
        #expect(fitted.warnings.contains(.qualityReducedForSize))
        let long = VideoEdit(clips: [clip("a", 0, 2_000_000), clip("b", 0, 2_000_000)])
        #expect(VideoExporter.plan(long, sources: [source], audio: [], config: VideoExportConfig(maxFileSize: 100_000)).unreachableBytes != nil)
        await #expect(throws: VideoSizeUnreachable.self) {
            _ = try await VideoExporter.export(long, sources: [source], audio: [], config: VideoExportConfig(maxFileSize: 100_000)) { _ in }
        }
    }

    @Test func grabbedFrameMatchesTheResult() async throws {
        let source = try await VideoSource.open(url: try await makeTestVideo(), removeOnClose: true)
        defer { source.close() }
        var edit = VideoEdit(clips: [clip("a", 0, 2_000_000)])
        edit.overlays = [TimedOverlay(
            overlay: Overlay(id: "box", content: .shape(.rectangle, widthRatio: 0.2, heightRatio: 0.2, ShapeStyle(color: 0xFFFF_FF00, filled: true)),
                             transform: OverlayTransform(center: NPoint(x: 0.75, y: 0.5))),
            range: TimeRangeUs(start: 0, end: 1_000_000))]
        let frame = try await VideoFrameGrabber.grab(edit, sources: [source], at: 500_000, config: VideoExportConfig(maxShortSide: 120))
        let media = try VideoFrameGrabber.publish(frame)
        defer { FrameKitOutputs.delete(media.url) }
        #expect(media.mediaType == .image && media.mimeType == "image/jpeg")
        #expect(media.width == 160 && media.height == 120)
        let image = try #require(UIImage(contentsOfFile: media.url.path)?.cgImage)
        let p = pixel(image, x: 120, y: 60)
        #expect(p.r > 200 && p.g > 200 && p.b < 90)
    }
}

@MainActor
struct VideoFrameToolTests {
    private func readyModel(_ config: VideoEditorConfig = VideoEditorConfig(), onFinish: @escaping (FrameKitResult) -> Void = { _ in }) async throws
        -> VideoEditorModel {
        let model = VideoEditorModel(request: VideoEditorRequest(input: .file(try await makeTestVideo()), config: config), onFinish: onFinish)
        model.start()
        for _ in 0..<200 where model.phase != .ready { try await Task.sleep(nanoseconds: 20_000_000) }
        #expect(model.phase == .ready)
        return model
    }

    @Test func freezeInsertIsOneUndoStepAndHidesSpeed() async throws {
        let model = try await readyModel()
        defer { model.finish(.cancelled) }
        model.selectTool(.frame)
        model.seek(to: 1_000_000)
        model.freezeLength = 1_000_000
        model.insertFreezeFrame()
        #expect(model.history.current.clips.count == 3)
        #expect(model.selectedClip?.freezeFrame == true)
        #expect(model.duration == 3_000_000)
        model.applyTool()
        #expect(!model.railTools.contains(.speed) && !model.railTools.contains(.transition))
        model.undo()
        #expect(model.history.current.clips.count == 1)
    }

    @Test func transitionFollowsBoundaryAndDropsWithDeletedClip() async throws {
        let model = try await readyModel()
        defer { model.finish(.cancelled) }
        model.seek(to: 1_000_000)
        model.splitAtPlayhead()
        let first = model.displayed.clips[0].id
        model.selectBoundary(after: first)
        model.setTransitionKind(.fadeWhite)
        model.setTransitionDuration(1_500_000)
        #expect(model.displayed.transitions == [ClipTransitionState(afterClipId: first, kind: .fadeWhite, duration: 1_500_000)])
        model.undo()
        #expect(model.displayed.transitions.first?.duration == ClipTransitionState.defaultDuration)
        model.clearSelection()
        model.selectedClipId = first
        model.deleteSelectedClip()
        #expect(model.displayed.transitions.isEmpty)
    }

    @Test func grabbedPhotosFollowTheVideoOrAreDeleted() async throws {
        var result: FrameKitResult?
        let model = try await readyModel { result = $0 }
        model.selectTool(.frame)
        model.seek(to: 500_000)
        model.grabFrame()
        for _ in 0..<1000 where model.grabbedFrames.isEmpty { try await Task.sleep(nanoseconds: 20_000_000) }
        model.seek(to: 1_500_000)
        model.grabFrame()
        for _ in 0..<1000 where model.grabbedFrames.count < 2 { try await Task.sleep(nanoseconds: 20_000_000) }
        #expect(model.grabbedFrames.count == 2)
        model.save()
        for _ in 0..<3000 where result == nil && model.export != nil { try await Task.sleep(nanoseconds: 20_000_000) }
        guard case .success(let output, let outputs) = result else { Issue.record("no result \(String(describing: model.export))"); return }
        defer { outputs.forEach { FrameKitOutputs.delete($0.url) } }
        #expect(outputs.map(\.mediaType) == [.video, .image, .image])
        #expect(outputs.first == output)

        let discarded = try await readyModel(VideoEditorConfig(maxFrameGrabs: 1))
        discarded.grabFrame()
        for _ in 0..<200 where discarded.grabbedFrames.isEmpty { try await Task.sleep(nanoseconds: 20_000_000) }
        let temp = try #require(discarded.grabbedFrames.first?.url)
        discarded.grabFrame()
        #expect(discarded.notice == "frame_photo_limit")
        discarded.finish(.cancelled)
        #expect(!FileManager.default.fileExists(atPath: temp.path))
    }

    @Test func saveSheetCollapsesResolutionsAndEstimates() async throws {
        let options = VideoSaveOptions(resolutions: [144, 240, 480, 720, 1080], qualities: [.low, .high])
        let model = try await readyModel(VideoEditorConfig(saveOptions: options))
        defer { model.finish(.cancelled) }
        // 320x240 원본: 240 이상은 모두 같은 크기다.
        #expect(model.resolutionChoices.map(\.shortSide) == [144, 240])
        model.requestSave()
        #expect(model.showSaveSheet)
        #expect(model.saveShortSide == 240 && model.saveQuality == .high)
        let high = model.selectedExportPlan.estimatedBytes
        model.saveQuality = .low
        #expect(model.selectedExportPlan.estimatedBytes < high)
        model.showSaveSheet = false
    }
}
