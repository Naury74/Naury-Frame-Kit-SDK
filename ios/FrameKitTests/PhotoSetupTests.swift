import CoreGraphics
import Foundation
import ImageIO
import Testing
import UniformTypeIdentifiers
@testable import FrameKit

/// 한 가지 색으로 채운 시험용 PNG.
private func solidSource(width: Int, height: Int, red: CGFloat, green: CGFloat, blue: CGFloat) throws -> URL {
    let context = BitmapContext.make(width: width, height: height)!
    context.setFillColor(CGColor(srgbRed: red, green: green, blue: blue, alpha: 1))
    context.fill(CGRect(x: 0, y: 0, width: width, height: height))
    let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".png")
    let destination = CGImageDestinationCreateWithURL(url as CFURL, UTType.png.identifier as CFString, 1, nil)!
    CGImageDestinationAddImage(destination, context.makeImage()!, nil)
    #expect(CGImageDestinationFinalize(destination))
    return url
}

struct SetupValidationTests {
    @Test func rejectsBadCropAndToolOptions() {
        let config = ImageEditorConfig(
            enabledTools: [.crop, .adjust],
            initialTool: .text,
            crop: CropConfig(aspects: [.fixed(4, 3), .fixed(4, 3)], circleGuide: true, minWidthPx: 20_000),
            toolOptions: ToolOptions(maxTextLength: 0, maxOverlayCount: 500, colorSwatches: [0xFFFF_0000, 0x00FF_0000])
        )
        let paths = Set(ImageEditorRequest(input: .pick, config: config).validate().map(\.path))
        #expect(paths == ["config.initialTool", "config.crop.aspects", "config.crop.circleGuide", "config.crop.minWidthPx",
                          "config.toolOptions.maxTextLength", "config.toolOptions.maxOverlayCount", "config.toolOptions.colorSwatches"])
    }

    @Test func acceptsProfilePhotoSetup() {
        let config = ImageEditorConfig(enabledTools: [.crop, .adjust], initialTool: .crop,
                                       crop: CropConfig(aspects: [.fixed(1, 1)], circleGuide: true, minWidthPx: 400, minHeightPx: 400))
        #expect(ImageEditorRequest(input: .pick, config: config).validate().isEmpty)
    }

    @Test func exportLimitsBelowMinimumAreRejected() {
        let config = ImageEditorConfig(crop: CropConfig(minWidthPx: 800, minHeightPx: 800))
        let paths = ImageEditorRequest(input: .pick, config: config, export: ImageExportConfig(maxWidth: 500)).validate().map(\.path)
        #expect(paths == ["config.crop.minWidthPx"])
    }

    @Test func canvasIsADefaultDraftTool() {
        #expect(ImageTool.defaults.contains(.canvas))
        #expect(ImageTool.canvas.isDraft)
    }
}

@MainActor
struct CropConstraintTests {
    private func model(_ crop: CropConfig) -> EditorModel {
        EditorModel(request: ImageEditorRequest(input: .pick, config: ImageEditorConfig(crop: crop))) { _ in }
    }

    @Test func fixedRatioStartsWithLargestCenteredCrop() throws {
        let geometry = try #require(model(CropConfig(aspects: [.fixed(1, 1)])).startGeometry(PixelSizeValue(width: 400, height: 300)))
        let size = GeometryMath(source: PixelSizeValue(width: 400, height: 300), geometry: geometry).cropPixelSize(geometry.crop)
        #expect(abs(size.width - 300) < 0.5 && abs(size.height - 300) < 0.5)
    }

    @Test func originalInListKeepsFullImage() throws {
        let geometry = try #require(model(CropConfig(aspects: [.original, .fixed(1, 1)])).startGeometry(PixelSizeValue(width: 400, height: 300)))
        #expect(geometry == GeometryState())
    }

    @Test func tooSmallSourceIsRefused() {
        #expect(model(CropConfig(aspects: [.fixed(1, 1)], minWidthPx: 301, minHeightPx: 301)).startGeometry(PixelSizeValue(width: 400, height: 300)) == nil)
        #expect(model(CropConfig(minWidthPx: 400, minHeightPx: 300)).startGeometry(PixelSizeValue(width: 400, height: 300)) != nil)
    }

    @Test func constraintsCheckRatioAndSize() {
        let m = model(CropConfig(aspects: [.fixed(1, 1)], minWidthPx: 100, minHeightPx: 100))
        #expect(!m.meetsCropConstraints(GeometryState(), PixelSizeValue(width: 400, height: 300)))
        var square = GeometryState()
        square.crop = NRect(left: 0, top: 0, right: 0.5, bottom: 2.0 / 3.0)
        #expect(m.meetsCropConstraints(square, PixelSizeValue(width: 400, height: 300)))
        square.crop = NRect(left: 0, top: 0, right: 0.2, bottom: 0.8 / 3.0)
        #expect(!m.meetsCropConstraints(square, PixelSizeValue(width: 400, height: 300)))
    }
}

struct PhotoCanvasTests {
    @Test func squareCanvasExportsLetterboxedPhoto() throws {
        let url = try solidSource(width: 400, height: 300, red: 0, green: 1, blue: 0)
        let source = try SourceImage(url: url, removeOnClose: true)
        defer { source.close() }
        var edit = PhotoEdit(grainSeed: 1)
        edit.canvas = PhotoCanvasSpec(aspectWidth: 1, aspectHeight: 1, backgroundARGB: 0xFFFF_0000)
        let media = try ImageExporter.export(source: source, edit: edit, config: ImageExportConfig(format: .png)) { _ in }
        defer { FrameKitOutputs.delete(media.url) }
        #expect(media.width == 400 && media.height == 400)
        let image = CGImageSourceCreateImageAtIndex(CGImageSourceCreateWithURL(media.url as CFURL, nil)!, 0, nil)!
        let top = pixel(image, x: 200, y: 10), middle = pixel(image, x: 200, y: 200)
        #expect(top.r > 240 && top.g < 20)
        #expect(middle.g > 240 && middle.r < 20)
    }

    @Test func blurredCanvasWithMarginKeepsPhotoInside() throws {
        let url = try solidSource(width: 300, height: 300, red: 0, green: 0, blue: 1)
        let source = try SourceImage(url: url, removeOnClose: true)
        defer { source.close() }
        var edit = PhotoEdit(grainSeed: 1)
        edit.canvas = PhotoCanvasSpec(aspectWidth: 9, aspectHeight: 16, blurStrength: 0.04, margin: 0.1)
        let config = ImageExportConfig(format: .png, maxWidth: 360)
        let media = try ImageExporter.export(source: source, edit: edit, config: config) { _ in }
        defer { FrameKitOutputs.delete(media.url) }
        #expect(media.width == 360 && abs(media.height - 640) <= 1)
        let image = CGImageSourceCreateImageAtIndex(CGImageSourceCreateWithURL(media.url as CFURL, nil)!, 0, nil)!
        // 흐린 바탕도 같은 파랑이라 가장자리까지 파랗다.
        #expect(pixel(image, x: 5, y: 5).b > 200)
        #expect(pixel(image, x: 180, y: 320).b > 240)
    }

    @Test func invalidCanvasIsRejected() throws {
        var edit = PhotoEdit(grainSeed: 1)
        edit.canvas = PhotoCanvasSpec(aspectWidth: 1, aspectHeight: nil)
        #expect(!edit.isValid(uprightSize: PixelSizeValue(width: 100, height: 100)))
        edit.canvas = PhotoCanvasSpec(margin: 0.5)
        #expect(!edit.isValid(uprightSize: PixelSizeValue(width: 100, height: 100)))
    }

    @Test func sessionKeepsCanvasAndReadsOldSessions() throws {
        var edit = PhotoEdit(grainSeed: 3)
        edit.canvas = PhotoCanvasSpec(aspectWidth: 4, aspectHeight: 5, blurStrength: 0.05, margin: 0.1)
        let decoded = try JSONDecoder().decode(PhotoEdit.self, from: JSONEncoder().encode(edit))
        #expect(decoded.canvas == edit.canvas)
        var json = try JSONSerialization.jsonObject(with: JSONEncoder().encode(PhotoEdit(grainSeed: 3))) as! [String: Any]
        json.removeValue(forKey: "canvas")
        let old = try JSONDecoder().decode(PhotoEdit.self, from: JSONSerialization.data(withJSONObject: json))
        #expect(old.canvas == nil)
    }
}

struct AutoEnhanceWiringTests {
    @Test func darkImageGetsPositiveExposureAndKeepsOtherValues() throws {
        let context = BitmapContext.make(width: 64, height: 64)!
        for x in 0..<64 {
            let v = CGFloat(x % 40) / 255
            context.setFillColor(CGColor(srgbRed: v, green: v, blue: v, alpha: 1))
            context.fill(CGRect(x: x, y: 0, width: 1, height: 64))
        }
        var base = PhotoEdit(grainSeed: 1)
        base.adjustments[.vignette] = 0.3
        let values = try #require(EditorModel.autoValues(context.makeImage()!, base: base))
        #expect((values[.exposure] ?? 0) > 0.5)
        #expect(values[.vignette] == 0.3)
    }
}
