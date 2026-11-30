import CoreGraphics
import Foundation
import UIKit
internal import FrameKitCore

/// 틀. core `PhotoCanvas`와 같다. `blurStrength`가 있으면 흐린 바탕, 없으면 `backgroundARGB` 바탕이다.
struct PhotoCanvasSpec: Hashable, Sendable, Codable {
    /// 둘 다 `nil`이면 사진 비율. 1...100.
    var aspectWidth: Int?
    var aspectHeight: Int?
    var backgroundARGB: UInt32 = 0xFFFF_FFFF
    /// 짧은 변 대비 흐림 반경, 0.01...0.1.
    var blurStrength: Double?
    /// 짧은 변 대비 여백, 0...0.3.
    var margin = 0.0

    static let defaultBlur = 0.04
    static let blurRange = 0.01...0.1
    static let maxMargin = 0.3
    /// 틀 도구의 비율. `nil`은 사진 비율이다.
    static let presets: [(Int, Int)?] = [nil, (1, 1), (4, 5), (9, 16), (16, 9)]

    var isValid: Bool {
        let aspectOK: Bool
        switch (aspectWidth, aspectHeight) {
        case (nil, nil): aspectOK = true
        case (let w?, let h?): aspectOK = (1...100).contains(w) && (1...100).contains(h)
        default: aspectOK = false
        }
        return aspectOK && (0...Self.maxMargin).contains(margin) && (blurStrength.map { Self.blurRange.contains($0) } ?? true)
    }

    var kotlin: PhotoCanvas {
        let background: CanvasBackground = blurStrength.map { CanvasBackgroundBlur(strength: $0) }
            ?? CanvasBackgroundSolid(argb: Int32(bitPattern: backgroundARGB | 0xFF00_0000))
        return PhotoCanvas(aspectWidth: aspectWidth.map { KotlinInt(int: Int32($0)) }, aspectHeight: aspectHeight.map { KotlinInt(int: Int32($0)) },
                           background: background, margin: margin)
    }
}

/// 사진을 틀 바탕 위에 얹는다. 미리 보기와 저장이 같은 함수를 쓴다.
enum PhotoCanvasRenderer {
    /// 틀 배치. 사진 크기는 자르기 영역의 원본 px이다. 틀이 없거나 값이 범위를 벗어나면 `nil`.
    static func layout(uprightSize: PixelSizeValue, edit: PhotoEdit) -> PhotoCanvasLayout? {
        guard let canvas = edit.canvas, canvas.isValid else { return nil }
        let crop = GeometryMath(source: uprightSize, geometry: edit.geometry).cropPixelSize(edit.geometry.crop)
        guard crop.width > 0, crop.height > 0 else { return nil }
        return PhotoCanvasLayout.companion.of(content: Size2D(width: crop.width, height: crop.height), canvas: canvas.kotlin)
    }

    /// 바탕 크기를 한도 안으로 줄인 저장 크기.
    static func outputSize(_ layout: PhotoCanvasLayout, maxPixels: Int, maxWidth: Int?, maxHeight: Int?) throws(EditorError) -> PixelSizeValue {
        do {
            let size = try OutputSizeCalculator.shared.compute(
                cropSize: layout.canvasSize,
                maxPixels: Int64(max(1, maxPixels)),
                maxWidth: maxWidth.map { KotlinInt(int: Int32(clamping: max(1, $0))) },
                maxHeight: maxHeight.map { KotlinInt(int: Int32(clamping: max(1, $0))) }
            )
            return PixelSizeValue(width: Int(size.width), height: Int(size.height))
        } catch {
            throw .logged(.invalidProject, "canvas size: \(error)")
        }
    }

    /// 바탕 [output] 안에서 사진이 놓일 픽셀 영역(y 아래 방향).
    static func contentRect(_ layout: PhotoCanvasLayout, output: PixelSizeValue) -> CGRect {
        let px = layout.contentPixels(output: output.kotlin)
        return CGRect(x: Int(px.get(index: 0)), y: Int(px.get(index: 1)), width: Int(px.get(index: 2)), height: Int(px.get(index: 3)))
    }

    /// 사진 영역. 바탕 기준 0...1.
    static func contentNRect(_ layout: PhotoCanvasLayout) -> NRect { NRect(layout.content) }

    /// 색 보정까지 끝난 사진([colored], 사진 영역 크기)에 가리기·그리기·요소를 그리고 바탕 위에 얹은 뒤, 워터마크를 바탕 전체에 그린다.
    ///
    /// - Parameter background: 바탕 아래를 채울 색(JPEG·PDF). `nil`이면 투명으로 둔다.
    static func frame(colored: CGImage, edit: PhotoEdit, canvas: PhotoCanvasSpec, layout: PhotoCanvasLayout, output: PixelSizeValue,
                      background: UInt32?) throws(EditorError) -> CGImage {
        var layers = edit
        layers.watermark = nil
        let content = try CanvasLayersRenderer.apply(colored, edit: layers)
        var backdrop: CGImage?
        if let strength = canvas.blurStrength {
            // 흐린 바탕에는 텍스트·스티커·그리기를 넣지 않는다. 가리기는 넣어 가린 내용이 바탕으로 보이지 않게 한다.
            var privacyOnly = PhotoEdit(grainSeed: edit.grainSeed)
            privacyOnly.privacyMasks = edit.privacyMasks
            let source = try CanvasLayersRenderer.apply(colored, edit: privacyOnly)
            backdrop = makeBackdrop(source, aspect: layout.canvasSize.width / layout.canvasSize.height, strength: strength)
        }
        try MemoryBudget.check(bytes: output.width * output.height * 4 * 2)
        guard let context = BitmapContext.make(width: output.width, height: output.height) else {
            throw .logged(.insufficientMemory, "canvas context")
        }
        let full = CGRect(x: 0, y: 0, width: output.width, height: output.height)
        if let background {
            context.setFillColor(CGColor.argb(background | 0xFF00_0000))
            context.fill(full)
        }
        context.interpolationQuality = .high
        if let backdrop {
            context.draw(backdrop, in: full)
        } else if canvas.blurStrength == nil {
            context.setFillColor(CGColor.argb(canvas.backgroundARGB | 0xFF00_0000))
            context.fill(full)
        }
        let rect = contentRect(layout, output: output)
        // CG는 아래가 원점이라 위에서 잰 사진 영역을 뒤집어 놓는다.
        context.draw(content, in: CGRect(x: rect.minX, y: CGFloat(output.height) - rect.maxY, width: rect.width, height: rect.height))
        if let watermark = edit.watermark, watermark.isValid {
            context.translateBy(x: 0, y: CGFloat(output.height))
            context.scaleBy(x: 1, y: -1)
            UIGraphicsPushContext(context)
            WatermarkRenderer.draw(watermark, canvas: CGSize(width: output.width, height: output.height), context: context)
            UIGraphicsPopContext()
        }
        guard let result = context.makeImage() else { throw .logged(.insufficientMemory, "canvas makeImage") }
        return result
    }

    /// 사진을 바탕 비율로 가운데 채워 작게 줄이고 흐린 바탕. 해상도와 상관없이 같은 작은 크기라 미리 보기와 저장이 같아 보인다.
    static func makeBackdrop(_ image: CGImage, aspect: Double, strength: Double) -> CGImage? {
        let size = CanvasBackdrop.shared.size(aspect: aspect)
        let w = Int(size.width), h = Int(size.height)
        guard w > 0, h > 0, image.width > 0, image.height > 0, let context = BitmapContext.make(width: w, height: h) else { return nil }
        context.interpolationQuality = .high
        let scale = max(Double(w) / Double(image.width), Double(h) / Double(image.height))
        let dw = Double(image.width) * scale, dh = Double(image.height) * scale
        context.draw(image, in: CGRect(x: (Double(w) - dw) / 2, y: (Double(h) - dh) / 2, width: dw, height: dh))
        guard let data = context.data else { return nil }
        let bytes = data.bindMemory(to: UInt8.self, capacity: context.bytesPerRow * h)
        let row = context.bytesPerRow
        let pixels = KotlinIntArray(size: Int32(w * h))
        for y in 0..<h {
            for x in 0..<w {
                let o = y * row + x * 4
                let argb = UInt32(bytes[o + 3]) << 24 | UInt32(bytes[o]) << 16 | UInt32(bytes[o + 1]) << 8 | UInt32(bytes[o + 2])
                pixels.set(index: Int32(y * w + x), value: Int32(bitPattern: argb))
            }
        }
        CanvasBackdrop.shared.blur(argb: pixels, width: Int32(w), height: Int32(h), strength: strength)
        for y in 0..<h {
            for x in 0..<w {
                let argb = UInt32(bitPattern: pixels.get(index: Int32(y * w + x)))
                let o = y * row + x * 4
                bytes[o] = UInt8((argb >> 16) & 0xFF)
                bytes[o + 1] = UInt8((argb >> 8) & 0xFF)
                bytes[o + 2] = UInt8(argb & 0xFF)
                bytes[o + 3] = UInt8(argb >> 24)
            }
        }
        return context.makeImage()
    }
}

extension PhotoRenderer {
    /// 틀이 있으면 [output](바탕 크기)에 맞춰 사진을 사진 영역 크기로 그리고 바탕 위에 얹는다. 틀이 없으면 `render`와 같다.
    static func renderFramed(image: UprightImage, uprightSize: PixelSizeValue, edit: PhotoEdit, output: PixelSizeValue,
                             background: UInt32?) throws(EditorError) -> CGImage {
        guard let canvas = edit.canvas, let layout = PhotoCanvasRenderer.layout(uprightSize: uprightSize, edit: edit) else {
            return try render(image: image, uprightSize: uprightSize, edit: edit, crop: edit.geometry.crop, output: output,
                              background: background, includeCanvasEffects: true)
        }
        let rect = PhotoCanvasRenderer.contentRect(layout, output: output)
        var colorOnly = edit
        colorOnly.overlays = []; colorOnly.drawing = []; colorOnly.privacyMasks = []; colorOnly.watermark = nil
        let colored = try render(image: image, uprightSize: uprightSize, edit: colorOnly, crop: edit.geometry.crop,
                                 output: PixelSizeValue(width: Int(rect.width), height: Int(rect.height)), background: nil, includeCanvasEffects: true)
        return try PhotoCanvasRenderer.frame(colored: colored, edit: edit, canvas: canvas, layout: layout, output: output, background: background)
    }
}
