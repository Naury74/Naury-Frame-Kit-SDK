import AVFoundation
import CoreImage
import UIKit
internal import FrameKitCore

/// 프레임 하나를 그리는 데 필요한 클립 정보.
final class VideoInstruction: NSObject, AVVideoCompositionInstructionProtocol, @unchecked Sendable {
    let timeRange: CMTimeRange
    let enablePostProcessing = false
    let containsTweening = true
    let requiredSourceTrackIDs: [NSValue]?
    let passthroughTrackID = kCMPersistentTrackID_Invalid
    let trackID: CMPersistentTrackID
    /// 원본 프레임(y 아래 방향) → 결과 화면(y 아래 방향).
    let transform: CGAffineTransform
    let colorSpec: ColorEffectSpec?
    let frame: VideoFrameExtras

    init(timeRange: CMTimeRange, trackID: CMPersistentTrackID, transform: CGAffineTransform, colorSpec: ColorEffectSpec?, frame: VideoFrameExtras) {
        self.timeRange = timeRange
        self.trackID = trackID
        self.requiredSourceTrackIDs = [NSNumber(value: trackID)]
        self.transform = transform
        self.colorSpec = colorSpec
        self.frame = frame
    }
}

/// 모든 프레임에 공통인 정보: 화면 크기, 클립 경계 전환, 시간이 정해진 가리기·요소, 워터마크.
final class VideoFrameExtras: @unchecked Sendable {
    let size: CGSize
    let transitions: [TransitionMath.Window]
    let masks: [TimedMask]
    let overlays: [TimedOverlay]
    let watermark: WatermarkSpec?
    /// 켜진 요소 조합별로 그린 겹침 이미지.
    private var overlayCache: [String: CIImage] = [:]
    private var maskCache: [String: CIImage] = [:]
    private let lock = NSLock()

    init(size: CGSize, transitions: [TransitionMath.Window] = [], masks: [TimedMask], overlays: [TimedOverlay], watermark: WatermarkSpec?) {
        self.size = size
        self.transitions = transitions
        self.masks = masks
        self.overlays = overlays
        self.watermark = watermark?.isValid == true ? watermark : nil
    }

    /// [t]의 전환 색을 [image]에 덮는다. 섞기는 sRGB 값에서 한다.
    func applyFade(_ image: CIImage, at t: Micros) -> CIImage {
        guard let fade = TransitionMath.fade(transitions, at: t), fade.amount > 0 else { return image }
        let keep = CGFloat(1 - fade.amount)
        let bias = fade.kind == .fadeWhite ? CGFloat(fade.amount) : 0
        return image.applyingFilter("CILinearToSRGBToneCurve")
            .applyingFilter("CIColorMatrix", parameters: [
                "inputRVector": CIVector(x: keep, y: 0, z: 0, w: 0),
                "inputGVector": CIVector(x: 0, y: keep, z: 0, w: 0),
                "inputBVector": CIVector(x: 0, y: 0, z: keep, w: 0),
                "inputAVector": CIVector(x: 0, y: 0, z: 0, w: 1),
                "inputBiasVector": CIVector(x: bias, y: bias, z: bias, w: 0),
            ])
            .applyingFilter("CISRGBToneCurveToLinear")
    }

    var isEmpty: Bool { masks.isEmpty && overlays.isEmpty && watermark == nil }

    /// [t]에 켜진 요소와 워터마크를 그린 이미지(CI 좌표).
    func overlayImage(at t: Micros) -> CIImage? {
        let active = overlays.filter { $0.range.contains(t) }
        guard !active.isEmpty || watermark != nil else { return nil }
        // 등장·퇴장 효과가 움직이는 동안은 프레임마다 다시 그리고 저장해 두지 않는다.
        let animating = active.contains { TextAnimationMath.isAnimating($0.animation, start: $0.range.start, end: $0.range.end, at: t) }
        let key = active.map(\.overlay.id).joined(separator: "|")
        if !animating, let cached = lock.withLock({ overlayCache[key] }) { return cached }
        let w = Int(size.width), h = Int(size.height)
        guard let context = BitmapContext.make(width: w, height: h) else { return nil }
        context.translateBy(x: 0, y: CGFloat(h))
        context.scaleBy(x: 1, y: -1)
        let visible = active.map { $0.visible(at: t) }
        let revealed = Dictionary(visible.compactMap { item in item.revealed.map { (item.overlay.id, $0) } }, uniquingKeysWith: { first, _ in first })
        OverlayRenderer.draw(in: context, canvas: size, overlays: visible.map(\.overlay), drawing: [], revealed: revealed)
        if let watermark {
            UIGraphicsPushContext(context)
            WatermarkRenderer.draw(watermark, canvas: size, context: context)
            UIGraphicsPopContext()
        }
        guard let cg = context.makeImage() else { return nil }
        let image = CIImage(cgImage: cg)
        if animating { return image }
        lock.withLock {
            if overlayCache.count > 16 { overlayCache.removeAll() }
            overlayCache[key] = image
        }
        return image
    }

    /// 가리기 모양(흰색이 가릴 부분, CI 좌표).
    func maskShape(_ mask: PrivacyMask) -> CIImage? {
        if let cached = lock.withLock({ maskCache[mask.id] }) { return cached }
        let w = Int(size.width), h = Int(size.height)
        guard let context = CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: 0,
                                      space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue) else { return nil }
        context.translateBy(x: 0, y: CGFloat(h))
        context.scaleBy(x: 1, y: -1)
        context.setFillColor(gray: 1, alpha: 1)
        switch mask.shape {
        case .rectangle(let r): context.fill(rect(r))
        case .ellipse(let r): context.fillEllipse(in: rect(r))
        case .brush: return nil
        }
        guard let cg = context.makeImage() else { return nil }
        let image = CIImage(cgImage: cg)
        lock.withLock { maskCache[mask.id] = image }
        return image
    }

    private func rect(_ r: NRect) -> CGRect {
        CGRect(x: min(r.left, r.right) * size.width, y: min(r.top, r.bottom) * size.height,
               width: abs(r.width) * size.width, height: abs(r.height) * size.height)
    }
}

/// 프레임마다 방향·기하·화면 비율·색·전환·가리기·요소를 적용하는 합성기.
final class FrameKitCompositor: NSObject, AVVideoCompositing, @unchecked Sendable {
    private let queue = DispatchQueue(label: "com.naurylab.framekit.compositor")
    private let context = CIContext(options: [.cacheIntermediates: false])
    private var cancelled = false

    let sourcePixelBufferAttributes: [String: any Sendable]? = [kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA]
    let requiredPixelBufferAttributesForRenderContext: [String: any Sendable] = [kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA]

    func renderContextChanged(_ newRenderContext: AVVideoCompositionRenderContext) {}

    func cancelAllPendingVideoCompositionRequests() {
        queue.sync { cancelled = true }
        queue.async { self.cancelled = false }
    }

    func startRequest(_ request: AVAsynchronousVideoCompositionRequest) {
        queue.async {
            if self.cancelled { request.finishCancelledRequest(); return }
            guard let instruction = request.videoCompositionInstruction as? VideoInstruction,
                  let output = request.renderContext.newPixelBuffer() else {
                request.finish(with: NSError(domain: "FrameKit", code: 1))
                return
            }
            let frame = instruction.frame
            let size = frame.size
            let canvas = CGRect(origin: .zero, size: size)
            var image = CIImage(color: .black).cropped(to: canvas)
            if let buffer = request.sourceFrame(byTrackID: instruction.trackID) {
                let source = CIImage(cvPixelBuffer: buffer)
                let h = source.extent.height
                // 합성 계산은 y 아래 방향이라 들어올 때·나갈 때 위아래를 뒤집는다.
                let toTopDown = CGAffineTransform(a: 1, b: 0, c: 0, d: -1, tx: 0, ty: h)
                let toCI = CGAffineTransform(a: 1, b: 0, c: 0, d: -1, tx: 0, ty: size.height)
                let placed = source.transformed(by: toTopDown.concatenating(instruction.transform).concatenating(toCI))
                image = placed.cropped(to: canvas).composited(over: image)
            }
            if let spec = instruction.colorSpec, let pipeline = ColorPipeline.shared {
                image = pipeline.videoApply(image, spec: spec, width: size.width, height: size.height)
            }
            let t = request.compositionTime.micros
            // 전환은 화면에만, 가리기·요소·워터마크보다 먼저 적용한다.
            image = frame.applyFade(image, at: t).cropped(to: canvas)
            let shortEdge = min(size.width, size.height)
            for timed in frame.masks where timed.range.contains(t) {
                guard let shape = frame.maskShape(timed.mask) else { continue }
                let effect: CIImage
                switch timed.mask.effect {
                case .mosaic(let ratio):
                    let block = max(1, ratio * shortEdge)
                    effect = image.applyingFilter("CIPixellate", parameters: [kCIInputScaleKey: block,
                                                                               kCIInputCenterKey: CIVector(x: 0, y: size.height)])
                case .blur(let ratio):
                    effect = image.clampedToExtent().applyingFilter("CIGaussianBlur", parameters: [kCIInputRadiusKey: max(1, ratio * shortEdge)])
                }
                image = effect.cropped(to: canvas).applyingFilter("CIBlendWithMask", parameters: [
                    kCIInputBackgroundImageKey: image, kCIInputMaskImageKey: shape,
                ])
            }
            if let overlay = frame.overlayImage(at: t) {
                image = overlay.composited(over: image)
            }
            self.context.render(image.cropped(to: canvas), to: output, bounds: canvas, colorSpace: BitmapContext.sRGB)
            request.finish(withComposedVideoFrame: output)
        }
    }
}
