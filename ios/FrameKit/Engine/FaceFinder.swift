import CoreGraphics
import Foundation
import Vision

/// 사진에서 얼굴을 찾아 가리기 영역으로 바꾼다(Vision, 기기 안에서 처리하고 내려받는 모델이 없다).
enum FaceFinder {
    /// 얼굴 상자를 키우는 비율. 머리카락·이마까지 덮도록 위쪽을 더 키운다.
    static let sideMargin = 0.2
    static let topMargin = 0.35
    static let bottomMargin = 0.15
    /// 자른 영역 안에 남은 부분이 이보다 작으면(상자 넓이 대비) 넣지 않는다.
    static let minVisibleFraction = 0.2

    /// 이 기기에서 얼굴 찾기를 할 수 있는지. 작은 이미지로 한 번 시험해 보고 기억한다.
    static let isSupported: Bool = {
        guard let context = BitmapContext.make(width: 32, height: 32) else { return false }
        context.setFillColor(CGColor(gray: 0.5, alpha: 1))
        context.fill(CGRect(x: 0, y: 0, width: 32, height: 32))
        guard let image = context.makeImage() else { return false }
        do {
            try VNImageRequestHandler(cgImage: image, options: [:]).perform([VNDetectFaceRectanglesRequest()])
            return true
        } catch {
            frameKitLog.info("face detection unavailable: \(error.localizedDescription, privacy: .public)")
            return false
        }
    }()

    /// 업라이트 [image]에서 찾은 얼굴 상자(이미지 기준 0...1, 위가 0).
    /// - Throws: 찾기에 실패하면 `unsupportedOperation`.
    static func faces(in image: CGImage) throws(EditorError) -> [NRect] {
        let request = VNDetectFaceRectanglesRequest()
        do {
            try VNImageRequestHandler(cgImage: image, options: [:]).perform([request])
        } catch {
            throw .logged(.unsupportedOperation, "faces: \(error.localizedDescription)")
        }
        return (request.results ?? []).map { face in
            let box = face.boundingBox
            // Vision은 아래가 0이다.
            return NRect(left: box.minX, top: 1 - box.maxY, right: box.maxX, bottom: 1 - box.minY)
        }
    }

    /// 얼굴 상자를 지금 기하(회전·뒤집기·수평·자르기)를 거친 출력 캔버스 기준 사각형으로 바꾼다. 자른 영역 밖 얼굴은 뺀다.
    ///
    /// - Parameters:
    ///   - faces: 업라이트 원본 기준 0...1 상자.
    ///   - upright: 업라이트 원본 크기(px).
    static func canvasRects(_ faces: [NRect], upright: PixelSizeValue, geometry: GeometryState) -> [NRect] {
        let math = GeometryMath(source: upright, geometry: geometry)
        let crop = math.cropPixelSize(geometry.crop)
        guard crop.width >= 1, crop.height >= 1 else { return [] }
        let output = PixelSizeValue(width: max(1, Int(crop.width.rounded())), height: max(1, Int(crop.height.rounded())))
        let transform = math.sourceToOutput(crop: geometry.crop, output: output)
        let w = Double(upright.width), h = Double(upright.height)
        return faces.compactMap { face in
            let fw = face.width, fh = face.height
            let left = (face.left - fw * sideMargin) * w, right = (face.right + fw * sideMargin) * w
            let top = (face.top - fh * topMargin) * h, bottom = (face.bottom + fh * bottomMargin) * h
            let corners = [CGPoint(x: left, y: top), CGPoint(x: right, y: top), CGPoint(x: right, y: bottom), CGPoint(x: left, y: bottom)]
                .map { $0.applying(transform) }
            let xs = corners.map { Double($0.x) / Double(output.width) }, ys = corners.map { Double($0.y) / Double(output.height) }
            let box = NRect(left: xs.min()!, top: ys.min()!, right: xs.max()!, bottom: ys.max()!)
            let clipped = NRect(left: max(0, box.left), top: max(0, box.top), right: min(1, box.right), bottom: min(1, box.bottom))
            guard clipped.width > 0.005, clipped.height > 0.005,
                  clipped.width * clipped.height >= box.width * box.height * minVisibleFraction else { return nil }
            return clipped
        }
    }
}
