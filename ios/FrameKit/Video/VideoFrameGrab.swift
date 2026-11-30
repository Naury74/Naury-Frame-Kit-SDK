import AVFoundation
import ImageIO
import UniformTypeIdentifiers

/// 임시 폴더에 저장한 프레임 사진. 영상을 저장할 때 결과 폴더로 옮긴다.
struct GrabbedFrame: Hashable, Sendable {
    let url: URL
    let width: Int
    let height: Int
}

/// 결과와 같은 모양(기하·색·화면 비율·전환·가리기·요소·워터마크)의 한 프레임을 저장 크기로 그린다.
enum VideoFrameGrabber {
    static let jpegQuality = 0.92

    /// 결과 시각 [t]의 프레임을 JPEG로 임시 폴더에 쓴다. 크기는 [config]의 저장 크기다.
    static func grab(_ edit: VideoEdit, sources: [VideoSource], at t: Micros, config: VideoExportConfig) async throws -> GrabbedFrame {
        let fps = VideoExporter.frameRate(edit, sources: sources, maxFrameRate: config.maxFrameRate)
        let built = try VideoCompositionBuilder.build(edit, sources: sources, audio: [], maxShortSide: config.maxShortSide, frameRate: fps)
        let generator = AVAssetImageGenerator(asset: built.asset)
        generator.videoComposition = built.videoComposition
        generator.requestedTimeToleranceBefore = .zero
        generator.requestedTimeToleranceAfter = .zero
        let frame = Micros(1_000_000 / fps)
        let time = min(max(0, t), max(0, built.duration - frame))
        let image = try await generator.frameImage(at: time.cmTime)
        try Task.checkCancellation()
        let url = try OutputStore.temporaryDirectory.appendingPathComponent("frame-\(UUID().uuidString).jpg")
        guard let destination = CGImageDestinationCreateWithURL(url as CFURL, UTType.jpeg.identifier as CFString, 1, nil) else {
            throw EditorError.logged(.outputWriteFailed, "frame destination")
        }
        CGImageDestinationAddImage(destination, image, [kCGImageDestinationLossyCompressionQuality: jpegQuality] as CFDictionary)
        guard CGImageDestinationFinalize(destination) else {
            try? FileManager.default.removeItem(at: url)
            throw EditorError.logged(.encodeFailed, "frame jpeg")
        }
        return GrabbedFrame(url: url, width: image.width, height: image.height)
    }

    /// 임시 사진을 결과 폴더로 옮긴다.
    static func publish(_ frame: GrabbedFrame) throws(EditorError) -> EditedMedia {
        let (slot, partial) = try OutputStore.reserve(extension: "jpg")
        try FileManager.default.moveItemSafely(frame.url, to: partial)
        let final = try OutputStore.publish(partial: partial, to: slot)
        let size = (try? final.resourceValues(forKeys: [.fileSizeKey]).fileSize).map { Int64($0) } ?? 0
        return EditedMedia(url: final, mediaType: .image, width: frame.width, height: frame.height, mimeType: "image/jpeg", fileSize: size,
                           warnings: [], durationMs: nil, pageCount: nil, recognizedText: nil, isOriginal: false)
    }
}
