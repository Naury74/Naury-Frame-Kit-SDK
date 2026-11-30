import AVFoundation
import CoreGraphics
import UIKit
internal import FrameKitCore

/// 편집 상태로 만든 재생·저장용 합성.
struct BuiltComposition: @unchecked Sendable {
    let asset: AVMutableComposition
    let videoComposition: AVMutableVideoComposition
    let audioMix: AVMutableAudioMix
    let size: CGSize
    let duration: Micros
}

enum VideoCompositionBuilder {
    static let maxLongSide = 4096.0
    /// 정지 화면에 쓰는 원본 구간 길이(µs). 다음 프레임이 섞이지 않게 한 프레임보다 훨씬 짧게 잡는다.
    static let freezeSpan: Micros = 1_000

    /// 결과 화면 크기. 첫 클립의 자른 크기(또는 고른 비율)를 짧은 변 상한·긴 변 4096으로 줄이고 짝수로 맞춘다. 키우지 않는다.
    static func canvasSize(_ edit: VideoEdit, sources: [VideoSource], maxShortSide: Int) -> CGSize {
        guard let first = edit.clips.first, sources.indices.contains(first.source) else { return CGSize(width: 2, height: 2) }
        let crop = GeometryMath(source: sources[first.source].uprightSize, geometry: first.effects.geometry).cropPixelSize(first.effects.geometry.crop)
        var base = crop
        if let w = edit.canvas.aspectWidth, let h = edit.canvas.aspectHeight, w > 0, h > 0 {
            let ratio = Double(w) / Double(h)
            base = crop.width / crop.height > ratio ? CGSize(width: crop.height * ratio, height: crop.height)
                : CGSize(width: crop.width, height: crop.width / ratio)
        }
        let scale = min(1, Double(maxShortSide) / min(base.width, base.height), maxLongSide / max(base.width, base.height))
        func even(_ v: Double) -> Double { max(2, (v / 2).rounded() * 2) }
        return CGSize(width: even(base.width * scale), height: even(base.height * scale))
    }

    /// - Parameters:
    ///   - frameRate: 초당 프레임. 저장은 상한, 미리 보기는 30.
    ///   - singleClip: 자르기·회전 도구에서 그 클립만 자르기 없이 보여 줄 때의 클립 위치.
    /// - Parameter overlays: `false`면 요소·워터마크를 빼고 만든다(미리 보기는 화면 위에 따로 그린다). 가리기는 항상 넣는다.
    static func build(_ edit: VideoEdit, sources: [VideoSource], audio: [AudioSource], maxShortSide: Int, frameRate: Int,
                      overlays: Bool = true, singleClip: Int? = nil) throws(EditorError) -> BuiltComposition {
        var edit = edit
        if let index = singleClip, edit.clips.indices.contains(index) {
            var clip = edit.clips[index]
            clip.effects.geometry.crop = .full
            edit.clips = [clip]
            edit.canvas = CanvasState()
            edit.transitions = []
        }
        guard !edit.clips.isEmpty else { throw .logged(.invalidProject, "no clips") }
        let size = canvasSize(edit, sources: sources, maxShortSide: maxShortSide)
        let composition = AVMutableComposition()
        guard let videoTrack = composition.addMutableTrack(withMediaType: .video, preferredTrackID: kCMPersistentTrackID_Invalid) else {
            throw .logged(.unknown, "video track")
        }
        let originalAudio = edit.clips.contains { sources.indices.contains($0.source) && sources[$0.source].hasAudio && !$0.muted && !$0.freezeFrame }
            ? composition.addMutableTrack(withMediaType: .audio, preferredTrackID: kCMPersistentTrackID_Invalid) : nil
        let originalParams = originalAudio.map { AVMutableAudioMixInputParameters(track: $0) }
        let frame = VideoFrameExtras(size: size, transitions: TransitionMath.windows(edit), masks: singleClip == nil ? edit.masks : [],
                                     overlays: overlays ? edit.overlays : [], watermark: overlays ? edit.watermark : nil)
        var instructions: [VideoInstruction] = []
        var cursor: Micros = 0
        do {
            for clip in edit.clips {
                guard sources.indices.contains(clip.source) else { throw EditorError.logged(.invalidProject, "unknown source") }
                let source = sources[clip.source]
                let range = CMTimeRange(start: clip.sourceRange.start.cmTime, duration: clip.sourceRange.duration.cmTime)
                let at = cursor.cmTime
                let out = clip.outputDuration
                if clip.freezeFrame {
                    // 원본의 아주 짧은 구간을 정지 화면 길이로 늘려 그 프레임 하나만 보이게 한다. 원본 안에 머물게 앞으로 당긴다.
                    let span = min(freezeSpan, max(1, source.duration))
                    let start = max(0, min(clip.sourceRange.start, source.duration - span))
                    try videoTrack.insertTimeRange(CMTimeRange(start: start.cmTime, duration: span.cmTime), of: source.videoTrack, at: at)
                    videoTrack.scaleTimeRange(CMTimeRange(start: at, duration: span.cmTime), toDuration: out.cmTime)
                } else {
                    try videoTrack.insertTimeRange(range, of: source.videoTrack, at: at)
                    if clip.speed != 1 {
                        videoTrack.scaleTimeRange(CMTimeRange(start: at, duration: range.duration), toDuration: out.cmTime)
                    }
                }
                if let originalAudio, let audioTrack = source.audioTrack, !clip.muted, !clip.freezeFrame {
                    try originalAudio.insertTimeRange(range, of: audioTrack, at: at)
                    if clip.speed != 1 { originalAudio.scaleTimeRange(CMTimeRange(start: at, duration: range.duration), toDuration: out.cmTime) }
                    originalParams?.setVolume(Float(clip.volume), at: at)
                    // 원본 시간으로 저장한 음소거 구간을 결과 시간으로 바꿔 소리를 끈다.
                    for muted in TimeRangeUs.normalize(clip.mutedRanges) {
                        let s = max(muted.start, clip.sourceRange.start), e = min(muted.end, clip.sourceRange.end)
                        guard e > s else { continue }
                        let os = cursor + Micros((Double(s - clip.sourceRange.start) / clip.speed).rounded())
                        let oe = cursor + Micros((Double(e - clip.sourceRange.start) / clip.speed).rounded())
                        originalParams?.setVolume(0, at: os.cmTime)
                        originalParams?.setVolume(Float(clip.volume), at: oe.cmTime)
                    }
                } else if let originalAudio {
                    originalParams?.setVolume(0, at: at)
                    _ = originalAudio
                }
                let transform = frameTransform(clip: clip, source: source, canvas: size, fill: edit.canvas.fit == .fill)
                let spec = clip.effects.hasColor || clip.effects.adjustments[.fade] != nil ? clip.effects.colorSpec(grainSeed: edit.grainSeed) : nil
                instructions.append(VideoInstruction(timeRange: CMTimeRange(start: at, duration: out.cmTime), trackID: videoTrack.trackID,
                                                     transform: transform, colorSpec: spec, frame: frame))
                cursor += out
            }
        } catch let error as EditorError {
            throw error
        } catch {
            throw .logged(.decodeFailed, "compose: \(error)")
        }
        let duration = cursor
        var params: [AVMutableAudioMixInputParameters] = originalParams.map { [$0] } ?? []
        params += AudioClipMixer.add(edit.audio, sources: audio, duration: duration, to: composition, duckMusic: edit.duckMusic)
        let videoComposition = AVMutableVideoComposition()
        videoComposition.customVideoCompositorClass = FrameKitCompositor.self
        videoComposition.renderSize = size
        videoComposition.frameDuration = CMTime(value: 1, timescale: CMTimeScale(max(1, frameRate)))
        videoComposition.instructions = instructions
        let mix = AVMutableAudioMix()
        mix.inputParameters = params
        return BuiltComposition(asset: composition, videoComposition: videoComposition, audioMix: mix, size: size, duration: duration)
    }

    /// 원본 프레임(y 아래 방향) → 결과 화면 변환: 방향 → 기하(core) → 화면 비율 맞추기·채우기.
    static func frameTransform(clip: VideoClipState, source: VideoSource, canvas: CGSize, fill: Bool) -> CGAffineTransform {
        let math = GeometryMath(source: source.uprightSize, geometry: clip.effects.geometry)
        let crop = math.cropPixelSize(clip.effects.geometry.crop)
        let cropSize = PixelSizeValue(width: max(1, Int(crop.width.rounded())), height: max(1, Int(crop.height.rounded())))
        let geometry = math.sourceToOutput(crop: clip.effects.geometry.crop, output: cropSize)
        let w = CGFloat(cropSize.width), h = CGFloat(cropSize.height)
        let scale = fill ? max(canvas.width / w, canvas.height / h) : min(canvas.width / w, canvas.height / h)
        let place = CGAffineTransform(scaleX: scale, y: scale)
            .concatenating(CGAffineTransform(translationX: (canvas.width - w * scale) / 2, y: (canvas.height - h * scale) / 2))
        return source.orientation.concatenating(geometry).concatenating(place)
    }
}

/// 음악·음성 조각을 합성에 넣고 볼륨·페이드를 정한다. [duckMusic]이면 음성이 나오는 동안 음악을 줄인다(AudioDucking).
enum AudioClipMixer {
    static func add(_ clips: [AudioClipState], sources: [AudioSource], duration: Micros, to composition: AVMutableComposition,
                    duckMusic: Bool = false) -> [AVMutableAudioMixInputParameters] {
        var params: [AVMutableAudioMixInputParameters] = []
        let duck = duckMusic ? AudioDucking.duckRanges(clips, duration: duration) : []
        for clip in clips where sources.indices.contains(clip.source) {
            let segments = clip.segments(videoDuration: duration)
            guard !segments.isEmpty, let track = composition.addMutableTrack(withMediaType: .audio, preferredTrackID: kCMPersistentTrackID_Invalid)
            else { continue }
            for segment in segments {
                try? track.insertTimeRange(CMTimeRange(start: segment.source.start.cmTime, duration: segment.source.duration.cmTime),
                                           of: sources[clip.source].track, at: segment.output.cmTime)
            }
            let p = AVMutableAudioMixInputParameters(track: track)
            let range = clip.outputRange(videoDuration: duration)
            let volume = Float(clip.volume)
            let fadeIn = min(clip.fadeIn, range.duration / 2), fadeOut = min(clip.fadeOut, range.duration / 2)
            let ducked = clip.role == .music ? duck.filter { $0.start < range.end && $0.end > range.start } : []
            if ducked.isEmpty {
                p.setVolume(fadeIn > 0 ? 0 : volume, at: .zero)
                if fadeIn > 0 {
                    p.setVolumeRamp(fromStartVolume: 0, toEndVolume: volume, timeRange: CMTimeRange(start: range.start.cmTime, duration: fadeIn.cmTime))
                }
                if fadeOut > 0 {
                    p.setVolumeRamp(fromStartVolume: volume, toEndVolume: 0,
                                    timeRange: CMTimeRange(start: (range.end - fadeOut).cmTime, duration: fadeOut.cmTime))
                }
            } else {
                rampEnvelope(p, points: envelope(range: range, volume: Double(clip.volume), fadeIn: fadeIn, fadeOut: fadeOut, duck: ducked))
            }
            params.append(p)
        }
        return params
    }

    /// 페이드와 음악 줄이기를 곱한 볼륨 곡선의 꺾이는 지점(결과 시각, 볼륨). 지점 사이는 직선으로 잇는다.
    static func envelope(range: TimeRangeUs, volume: Double, fadeIn: Micros, fadeOut: Micros, duck: [TimeRangeUs]) -> [(Micros, Double)] {
        var times: Set<Micros> = [range.start, range.end, range.start + fadeIn, range.end - fadeOut]
        for (t, _) in AudioDucking.gainPoints(duck) where t > range.start && t < range.end { times.insert(t) }
        return times.sorted().map { t in
            var gain = volume * AudioDucking.gain(at: t, duck)
            if fadeIn > 0 { gain *= min(1, max(0, Double(t - range.start) / Double(fadeIn))) }
            if fadeOut > 0 { gain *= min(1, max(0, Double(range.end - t) / Double(fadeOut))) }
            return (t, gain)
        }
    }

    private static func rampEnvelope(_ p: AVMutableAudioMixInputParameters, points: [(Micros, Double)]) {
        guard let first = points.first else { return }
        p.setVolume(Float(first.1), at: .zero)
        for (a, b) in zip(points, points.dropFirst()) where b.0 > a.0 {
            p.setVolumeRamp(fromStartVolume: Float(a.1), toEndVolume: Float(b.1), timeRange: CMTimeRange(start: a.0.cmTime, duration: (b.0 - a.0).cmTime))
        }
    }
}

/// 크기 상한에 맞출 수 없어 저장하지 않았다. 편집기는 안내만 보이고, 그 밖에는 `unsupportedOperation`으로 바뀐다.
struct VideoSizeUnreachable: Error {
    /// 가장 낮은 화질로 저장할 때의 예상 크기(바이트).
    let minimumBytes: Int64
}

/// 저장에 쓸 크기·초당 프레임·비트레이트.
struct VideoExportPlan: Hashable, Sendable {
    var size: CGSize
    var frameRate: Int
    var duration: Micros
    var hasAudio: Bool
    /// 실제로 쓸 코덱(HEVC가 없으면 H.264).
    var codec: VideoCodec
    /// 영상 비트레이트(bps).
    var bitrate: Int64
    var warnings: [ExportWarning]
    /// 크기 상한에 맞출 수 없으면 가장 낮은 화질의 예상 크기.
    var unreachableBytes: Int64?

    var estimatedBytes: Int64 { VideoBitrateMath.estimateBytes(videoBitrate: bitrate, duration: duration, hasAudio: hasAudio) }
}

/// 영상 저장(H.264·HEVC + AAC MP4).
enum VideoExporter {
    /// 결과 초당 프레임: 클립 원본(속도 반영) 중 가장 높은 값, 상한 [maxFrameRate].
    static func frameRate(_ edit: VideoEdit, sources: [VideoSource], maxFrameRate: Int) -> Int {
        max(1, min(maxFrameRate, edit.clips.filter { sources.indices.contains($0.source) }
            .map { Int((sources[$0.source].frameRate * $0.speed).rounded()) }.max() ?? 30))
    }

    /// 결과에 소리 트랙이 있으면 `true`.
    static func hasAudio(_ edit: VideoEdit, sources: [VideoSource], audio: [AudioSource]) -> Bool {
        edit.clips.contains { sources.indices.contains($0.source) && sources[$0.source].hasAudio && !$0.muted && !$0.freezeFrame }
            || edit.audio.contains { audio.indices.contains($0.source) && !$0.segments(videoDuration: edit.duration).isEmpty }
    }

    /// 설정으로 정한 저장 값. 저장 화면의 예상 크기와 실제 저장이 같은 값을 쓴다.
    static func plan(_ edit: VideoEdit, sources: [VideoSource], audio: [AudioSource], config: VideoExportConfig) -> VideoExportPlan {
        let size = VideoCompositionBuilder.canvasSize(edit, sources: sources, maxShortSide: config.maxShortSide)
        let fps = frameRate(edit, sources: sources, maxFrameRate: config.maxFrameRate)
        let sound = hasAudio(edit, sources: sources, audio: audio)
        var warnings: [ExportWarning] = []
        var codec = config.codec
        if codec == .hevc && !HEVCSupport.canEncode {
            codec = .h264
            warnings.append(.codecFallback)
        }
        let width = Int(size.width), height = Int(size.height)
        var bitrate = VideoBitrateMath.videoBitrate(width: width, height: height, frameRate: fps, quality: config.quality, codec: codec,
                                                    maxBitrate: config.maxVideoBitrate)
        var unreachable: Int64?
        if let maxBytes = config.maxFileSize {
            switch VideoBitrateMath.fitToSize(maxBytes: maxBytes, duration: edit.duration, hasAudio: sound, width: width, height: height,
                                              frameRate: fps, quality: config.quality, codec: codec, maxBitrate: config.maxVideoBitrate) {
            case .fits(let fitted):
                if fitted < bitrate { warnings.append(.qualityReducedForSize) }
                bitrate = fitted
            case .unreachable(let minimum):
                unreachable = minimum
            }
        }
        return VideoExportPlan(size: size, frameRate: fps, duration: edit.duration, hasAudio: sound, codec: codec, bitrate: bitrate,
                               warnings: warnings, unreachableBytes: unreachable)
    }

    /// - Parameter useWriter: `true`면 이전 판과 같은 설정이어도 비트레이트를 정해 쓴다(저장 화면의 예상 크기와 맞추려고).
    /// - Throws: 크기 상한에 맞출 수 없으면 `VideoSizeUnreachable`.
    static func export(_ edit: VideoEdit, sources: [VideoSource], audio: [AudioSource], config: VideoExportConfig, useWriter: Bool = false,
                       progress: @escaping @Sendable (Double?) -> Void) async throws -> EditedMedia {
        let plan = plan(edit, sources: sources, audio: audio, config: config)
        if let minimum = plan.unreachableBytes { throw VideoSizeUnreachable(minimumBytes: minimum) }
        let built = try VideoCompositionBuilder.build(edit, sources: sources, audio: audio, maxShortSide: config.maxShortSide, frameRate: plan.frameRate)
        let legacy = config.isLegacyDefault && !useWriter
        let estimate = legacy ? Int64(Double(built.size.width * built.size.height) * Double(plan.frameRate) * 0.15 + 192_000) / 8 * built.duration / 1_000_000
            : plan.estimatedBytes
        try OutputStore.checkFreeSpace(bytes: estimate + 5_000_000)
        let (slot, partial) = try OutputStore.reserve(extension: "mp4")
        // 임시 폴더에 mp4로 쓴 뒤 옮긴다. 종료로 남으면 다음 시작 때 지운다.
        var output = try OutputStore.temporaryDirectory.appendingPathComponent("export-\(UUID().uuidString).mp4")
        var warnings = plan.warnings
        do {
            if legacy {
                try await runSession(built, to: output, progress: progress)
            } else {
                try await transcode(built, to: output, plan: plan, bitrate: plan.bitrate, progress: progress)
                if let maxBytes = config.maxFileSize, let actual = fileSize(output), actual > maxBytes {
                    // 인코더가 목표를 넘겼다. 넘은 만큼 낮춰 한 번 더 쓴다. 낮은 화질 아래로 내려가야 하면 맞출 수 없다.
                    let floor = min(plan.bitrate, VideoBitrateMath.lowBitrate(width: Int(plan.size.width), height: Int(plan.size.height),
                                                                             frameRate: plan.frameRate, codec: plan.codec, maxBitrate: config.maxVideoBitrate))
                    let lowered = Int64(Double(plan.bitrate) * Double(maxBytes) / Double(actual) * VideoBitrateMath.sizeSafety)
                    try? FileManager.default.removeItem(at: output)
                    guard lowered >= floor else { throw VideoSizeUnreachable(minimumBytes: actual) }
                    output = try OutputStore.temporaryDirectory.appendingPathComponent("export-\(UUID().uuidString).mp4")
                    try await transcode(built, to: output, plan: plan, bitrate: lowered, progress: progress)
                    if let again = fileSize(output), again > maxBytes { throw VideoSizeUnreachable(minimumBytes: again) }
                    if !warnings.contains(.qualityReducedForSize) { warnings.append(.qualityReducedForSize) }
                }
            }
        } catch {
            try? FileManager.default.removeItem(at: output)
            throw error
        }
        // 다 쓴 파일을 다시 열어 영상 트랙과 길이를 확인한다.
        let check = AVURLAsset(url: output)
        guard let track = try? await check.loadTracks(withMediaType: .video).first,
              let natural = try? await track.load(.naturalSize), let length = try? await check.load(.duration), length.seconds > 0 else {
            try? FileManager.default.removeItem(at: output)
            throw EditorError.logged(.encodeFailed, "verify")
        }
        try FileManager.default.moveItemSafely(output, to: partial)
        let final = try OutputStore.publish(partial: partial, to: slot)
        if edit.clips.contains(where: { sources[$0.source].isHDR }) { warnings.append(.hdrConvertedToSDR) }
        if edit.clips.contains(where: { sources[$0.source].frameRate * $0.speed > Double(config.maxFrameRate) + 0.5 }) {
            warnings.append(.frameRateReduced)
        }
        let size = fileSize(final) ?? 0
        return EditedMedia(url: final, mediaType: .video, width: Int(natural.width), height: Int(natural.height), mimeType: "video/mp4",
                           fileSize: size, warnings: warnings, durationMs: Int64(length.seconds * 1000), pageCount: nil, recognizedText: nil,
                           isOriginal: false)
    }

    private static func fileSize(_ url: URL) -> Int64? {
        (try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize).map { Int64($0) }
    }

    /// 이전 판과 같은 저장: 내보내기 세션의 가장 높은 화질.
    private static func runSession(_ built: BuiltComposition, to output: URL, progress: @escaping @Sendable (Double?) -> Void) async throws {
        guard let session = AVAssetExportSession(asset: built.asset, presetName: AVAssetExportPresetHighestQuality) else {
            throw EditorError.logged(.unsupportedOperation, "export session")
        }
        session.outputURL = output
        session.outputFileType = .mp4
        session.videoComposition = built.videoComposition
        session.audioMix = built.audioMix
        session.audioTimePitchAlgorithm = .spectral
        session.shouldOptimizeForNetworkUse = true
        let box = SessionBox(session: session)
        let poll = Task {
            while !Task.isCancelled {
                progress(Double(box.session.progress))
                try? await Task.sleep(nanoseconds: 200_000_000)
            }
        }
        defer { poll.cancel() }
        await withTaskCancellationHandler {
            await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
                box.session.exportAsynchronously { continuation.resume() }
            }
        } onCancel: {
            box.session.cancelExport()
        }
        if Task.isCancelled || session.status == .cancelled { throw CancellationError() }
        guard session.status == .completed else { throw ExportErrors.map(session.error, context: "video export") }
    }

    /// 합성을 읽어 정한 비트레이트·코덱으로 다시 인코딩한다. 소리는 AAC 128kbps.
    private static func transcode(_ built: BuiltComposition, to output: URL, plan: VideoExportPlan, bitrate: Int64,
                                  progress: @escaping @Sendable (Double?) -> Void) async throws {
        let width = Int(built.size.width), height = Int(built.size.height)
        let reader: AVAssetReader
        let writer: AVAssetWriter
        do {
            reader = try AVAssetReader(asset: built.asset)
            writer = try AVAssetWriter(outputURL: output, fileType: .mp4)
        } catch {
            throw EditorError.logged(.outputWriteFailed, "reader/writer: \(error)")
        }
        writer.shouldOptimizeForNetworkUse = true
        let videoOutput = AVAssetReaderVideoCompositionOutput(videoTracks: built.asset.tracks(withMediaType: .video), videoSettings: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
        ])
        videoOutput.videoComposition = built.videoComposition
        videoOutput.alwaysCopiesSampleData = false
        guard reader.canAdd(videoOutput) else { throw EditorError.logged(.encodeFailed, "video output") }
        reader.add(videoOutput)
        var compression: [String: Any] = [
            AVVideoAverageBitRateKey: NSNumber(value: bitrate),
            AVVideoExpectedSourceFrameRateKey: plan.frameRate,
            AVVideoMaxKeyFrameIntervalKey: plan.frameRate * 2,
        ]
        if plan.codec == .h264 { compression[AVVideoProfileLevelKey] = AVVideoProfileLevelH264HighAutoLevel }
        let videoSettings: [String: Any] = [
            AVVideoCodecKey: plan.codec == .hevc ? AVVideoCodecType.hevc : AVVideoCodecType.h264,
            AVVideoWidthKey: width,
            AVVideoHeightKey: height,
            AVVideoCompressionPropertiesKey: compression,
            AVVideoColorPropertiesKey: [
                AVVideoColorPrimariesKey: AVVideoColorPrimaries_ITU_R_709_2,
                AVVideoTransferFunctionKey: AVVideoTransferFunction_ITU_R_709_2,
                AVVideoYCbCrMatrixKey: AVVideoYCbCrMatrix_ITU_R_709_2,
            ],
        ]
        guard writer.canApply(outputSettings: videoSettings, forMediaType: .video) else {
            throw EditorError.logged(.unsupportedOperation, "\(plan.codec.rawValue) \(width)x\(height)")
        }
        let videoInput = AVAssetWriterInput(mediaType: .video, outputSettings: videoSettings)
        videoInput.expectsMediaDataInRealTime = false
        guard writer.canAdd(videoInput) else { throw EditorError.logged(.encodeFailed, "video input") }
        writer.add(videoInput)
        var audioPair: (AVAssetReaderAudioMixOutput, AVAssetWriterInput)?
        let audioTracks = built.asset.tracks(withMediaType: .audio)
        if !audioTracks.isEmpty {
            let audioOutput = AVAssetReaderAudioMixOutput(audioTracks: audioTracks, audioSettings: [
                AVFormatIDKey: kAudioFormatLinearPCM, AVSampleRateKey: 44_100, AVNumberOfChannelsKey: 2,
                AVLinearPCMBitDepthKey: 16, AVLinearPCMIsFloatKey: false, AVLinearPCMIsBigEndianKey: false, AVLinearPCMIsNonInterleaved: false,
            ])
            audioOutput.audioMix = built.audioMix
            audioOutput.audioTimePitchAlgorithm = .spectral
            audioOutput.alwaysCopiesSampleData = false
            let audioInput = AVAssetWriterInput(mediaType: .audio, outputSettings: [
                AVFormatIDKey: kAudioFormatMPEG4AAC, AVSampleRateKey: 44_100, AVNumberOfChannelsKey: 2,
                AVEncoderBitRateKey: Int(VideoBitrateMath.audioBitrate),
            ])
            audioInput.expectsMediaDataInRealTime = false
            if reader.canAdd(audioOutput), writer.canAdd(audioInput) {
                reader.add(audioOutput)
                writer.add(audioInput)
                audioPair = (audioOutput, audioInput)
            }
        }
        guard writer.startWriting() else { throw ExportErrors.map(writer.error, context: "start writing") }
        guard reader.startReading() else {
            writer.cancelWriting()
            throw ExportErrors.map(reader.error, context: "start reading")
        }
        writer.startSession(atSourceTime: .zero)
        let job = TranscodeJob(reader: reader, duration: built.duration, progress: progress)
        await withTaskCancellationHandler {
            await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
                job.run(video: (videoOutput, videoInput), audio: audioPair) { continuation.resume() }
            }
        } onCancel: {
            job.cancel()
        }
        if job.isCancelled || Task.isCancelled {
            writer.cancelWriting()
            throw CancellationError()
        }
        if reader.status == .failed || job.appendFailed {
            reader.cancelReading()
            writer.cancelWriting()
            throw ExportErrors.map(reader.error ?? writer.error, context: "transcode")
        }
        await writer.finishWriting()
        guard writer.status == .completed else { throw ExportErrors.map(writer.error, context: "finish writing") }
    }

    private final class SessionBox: @unchecked Sendable {
        let session: AVAssetExportSession
        init(session: AVAssetExportSession) { self.session = session }
    }

    /// 읽은 표본을 인코더로 넘긴다. 영상·소리 입력마다 따로 받을 준비가 되면 넘기고, 둘 다 끝나면 [done]을 부른다.
    private final class TranscodeJob: @unchecked Sendable {
        private let reader: AVAssetReader
        private let duration: Micros
        private let progress: @Sendable (Double?) -> Void
        private let lock = NSLock()
        private var cancelled = false
        private var failed = false
        private var lastReported = -1.0

        init(reader: AVAssetReader, duration: Micros, progress: @escaping @Sendable (Double?) -> Void) {
            self.reader = reader
            self.duration = duration
            self.progress = progress
        }

        var isCancelled: Bool { lock.withLock { cancelled } }
        var appendFailed: Bool { lock.withLock { failed } }

        func cancel() {
            lock.withLock { cancelled = true }
            reader.cancelReading()
        }

        func run(video: (AVAssetReaderOutput, AVAssetWriterInput), audio: (AVAssetReaderOutput, AVAssetWriterInput)?, done: @escaping @Sendable () -> Void) {
            let group = DispatchGroup()
            pump(video.0, into: video.1, reportsProgress: true, label: "video", group: group)
            if let audio { pump(audio.0, into: audio.1, reportsProgress: false, label: "audio", group: group) }
            group.notify(queue: .global(qos: .userInitiated)) { done() }
        }

        private func pump(_ output: AVAssetReaderOutput, into input: AVAssetWriterInput, reportsProgress: Bool, label: String, group: DispatchGroup) {
            group.enter()
            let queue = DispatchQueue(label: "com.naurylab.framekit.transcode.\(label)")
            let state = PumpState(output: output, input: input, group: group)
            input.requestMediaDataWhenReady(on: queue) { [self] in
                guard !state.finished else { return }
                while state.input.isReadyForMoreMediaData {
                    if isCancelled || reader.status != .reading {
                        state.finish()
                        return
                    }
                    guard let sample = state.output.copyNextSampleBuffer() else {
                        state.finish()
                        return
                    }
                    if reportsProgress, duration > 0 {
                        let fraction = min(1, max(0, CMSampleBufferGetPresentationTimeStamp(sample).seconds * 1_000_000 / Double(duration)))
                        if fraction - lastReported >= 0.01 {
                            lastReported = fraction
                            progress(fraction)
                        }
                    }
                    if !state.input.append(sample) {
                        lock.withLock { failed = true }
                        reader.cancelReading()
                        state.finish()
                        return
                    }
                }
            }
        }

        /// 한 입력의 넘기기 상태. 그 입력의 큐에서만 쓴다.
        private final class PumpState: @unchecked Sendable {
            let output: AVAssetReaderOutput
            let input: AVAssetWriterInput
            private let group: DispatchGroup
            private(set) var finished = false

            init(output: AVAssetReaderOutput, input: AVAssetWriterInput, group: DispatchGroup) {
                self.output = output
                self.input = input
                self.group = group
            }

            func finish() {
                guard !finished else { return }
                finished = true
                input.markAsFinished()
                group.leave()
            }
        }
    }
}

extension FileManager {
    func moveItemSafely(_ from: URL, to: URL) throws(EditorError) {
        do {
            if fileExists(atPath: to.path) { try removeItem(at: to) }
            try moveItem(at: from, to: to)
        } catch {
            throw .logged(.outputWriteFailed, "move: \(error)")
        }
    }
}

/// 타임라인 작은 그림.
final class VideoThumbnailer: @unchecked Sendable {
    private let generators: [AVAssetImageGenerator]
    private let cache = NSCache<NSString, CGImage>()

    init(sources: [VideoSource], height: CGFloat = 160) {
        generators = sources.map { source in
            let generator = AVAssetImageGenerator(asset: source.asset)
            generator.appliesPreferredTrackTransform = true
            generator.maximumSize = CGSize(width: height * 3, height: height)
            generator.requestedTimeToleranceBefore = CMTime(value: 1, timescale: 4)
            generator.requestedTimeToleranceAfter = CMTime(value: 1, timescale: 4)
            return generator
        }
        cache.countLimit = 240
    }

    /// 250ms 단위로 묶은 원본 시각의 그림.
    func image(source: Int, at time: Micros) async -> CGImage? {
        guard generators.indices.contains(source) else { return nil }
        let bucket = time / 250_000 * 250_000
        let key = "\(source)/\(bucket)" as NSString
        if let cached = cache.object(forKey: key) { return cached }
        guard let image = try? await generators[source].frameImage(at: bucket.cmTime) else { return nil }
        cache.setObject(image, forKey: key)
        return image
    }
}
