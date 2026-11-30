import CoreGraphics
import CoreImage
import Foundation
import Testing
@testable import FrameKit

/// [image]의 [x0]..<[x1] 열에서 알파가 0보다 큰 픽셀 수.
private func opaqueCount(_ image: CGImage, x0: Int, x1: Int) -> Int {
    let context = BitmapContext.make(width: image.width, height: image.height)!
    context.draw(image, in: CGRect(x: 0, y: 0, width: image.width, height: image.height))
    let bytes = context.data!.bindMemory(to: UInt8.self, capacity: context.bytesPerRow * image.height)
    var count = 0
    for y in 0..<image.height {
        for x in max(0, x0)..<min(image.width, x1) where bytes[y * context.bytesPerRow + x * 4 + 3] > 0 { count += 1 }
    }
    return count
}

private func renderText(_ overlay: Overlay, canvas: CGSize, revealed: [String: Int] = [:]) -> CGImage {
    let context = BitmapContext.make(width: Int(canvas.width), height: Int(canvas.height))!
    context.translateBy(x: 0, y: canvas.height)
    context.scaleBy(x: 1, y: -1)
    OverlayRenderer.draw(in: context, canvas: canvas, overlays: [overlay], drawing: [], revealed: revealed)
    return context.makeImage()!
}

struct TextAnimationTests {
    private let text = Overlay(id: "t", content: .text("abcd", TextStyle()))

    @Test func effectsUseTheCoreTiming() {
        let fade = TextAnimationState(enter: .fade, exit: .typewriter, enterDuration: 500_000, exitDuration: 1_000_000)
        let start = TextAnimationMath.apply(text, fade, start: 1_000_000, end: 4_000_000, at: 1_250_000)
        #expect(abs(start.overlay.transform.opacity - 0.5) < 1e-9)
        #expect(start.revealed == nil)
        let middle = TextAnimationMath.apply(text, fade, start: 1_000_000, end: 4_000_000, at: 2_000_000)
        #expect(middle.overlay == text && middle.revealed == nil)
        let end = TextAnimationMath.apply(text, fade, start: 1_000_000, end: 4_000_000, at: 3_500_000)
        #expect(end.revealed == 2)
        #expect(TextAnimationMath.isAnimating(fade, start: 1_000_000, end: 4_000_000, at: 3_500_000))
        #expect(!TextAnimationMath.isAnimating(fade, start: 1_000_000, end: 4_000_000, at: 2_000_000))
        #expect(!TextAnimationMath.isAnimating(nil, start: 1_000_000, end: 4_000_000, at: 1_100_000))

        let slide = TextAnimationState(enter: .slideUp)
        let moved = TextAnimationMath.apply(text, slide, start: 0, end: 2_000_000, at: 0).overlay
        #expect(abs(moved.transform.center.y - 0.62) < 1e-9)
    }

    @Test func partlyRevealedTextKeepsItsBox() {
        var style = TextStyle()
        style.alignment = .start
        style.shadow = .init(color: 0x9900_0000, offsetXRatio: 0, offsetYRatio: 0.01, blurRatio: 0.01)
        let overlay = Overlay(id: "t", content: .text("WWWWWWWW", style))
        let canvas = CGSize(width: 400, height: 200)
        let corners = OverlayRenderer.corners(overlay, canvas: canvas)
        let middle = Int((corners[0].x + corners[1].x) / 2)
        let full = renderText(overlay, canvas: canvas)
        let half = renderText(overlay, canvas: canvas, revealed: ["t": 4])
        let none = renderText(overlay, canvas: canvas, revealed: ["t": 0])
        #expect(opaqueCount(half, x0: 0, x1: middle - 4) > 50)
        #expect(opaqueCount(half, x0: middle + 4, x1: 400) == 0)
        #expect(opaqueCount(full, x0: middle + 4, x1: 400) > 50)
        #expect(opaqueCount(none, x0: 0, x1: 400) == 0)
    }

    @Test func compositorRedrawsWhileTheEffectRuns() throws {
        var style = TextStyle()
        style.fontSizeRatio = 0.3
        let big = Overlay(id: "t", content: .text("Hello", style))
        let timed = TimedOverlay(overlay: big, range: TimeRangeUs(start: 0, end: 2_000_000), animation: TextAnimationState(enter: .fade, enterDuration: 1_000_000))
        let extras = VideoFrameExtras(size: CGSize(width: 200, height: 100), masks: [], overlays: [timed], watermark: nil)
        func alphaSum(_ t: Micros) throws -> Int {
            let image = try #require(extras.overlayImage(at: t))
            let cg = try #require(CIContext().createCGImage(image, from: image.extent))
            let context = BitmapContext.make(width: cg.width, height: cg.height)!
            context.draw(cg, in: CGRect(x: 0, y: 0, width: cg.width, height: cg.height))
            let bytes = context.data!.bindMemory(to: UInt8.self, capacity: context.bytesPerRow * cg.height)
            var sum = 0
            for y in 0..<cg.height { for x in 0..<cg.width { sum += Int(bytes[y * context.bytesPerRow + x * 4 + 3]) } }
            return sum
        }
        let early = try alphaSum(250_000), later = try alphaSum(750_000), settled = try alphaSum(1_500_000)
        #expect(early > 0 && early < later && later < settled)
        #expect(try alphaSum(1_600_000) == settled)
    }

    @Test func sessionsWithoutEffectsStillLoad() throws {
        let plain = TimedOverlay(overlay: text, range: TimeRangeUs(start: 0, end: 1_000))
        let data = try JSONEncoder().encode(plain)
        #expect(!(String(data: data, encoding: .utf8) ?? "").contains("animation"))
        #expect(try JSONDecoder().decode(TimedOverlay.self, from: data) == plain)

        var animated = plain
        animated.animation = TextAnimationState(enter: .pop, exit: .fade, enterDuration: 300_000, exitDuration: 700_000)
        let restored = try JSONDecoder().decode(TimedOverlay.self, from: JSONEncoder().encode(animated))
        #expect(restored == animated)

        let unknown = try JSONDecoder().decode(TextAnimationState.self, from: Data(#"{"enter":"spin","exit":"fade","enterDuration":1,"exitDuration":1}"#.utf8))
        #expect(unknown.enter == .none && unknown.exit == .fade)
    }

    @Test func presetsApplyLookButKeepSize() {
        #expect(TextStylePresetItem.builtIn.count == 8)
        var current = TextStyle()
        current.fontSizeRatio = 0.1
        current.maxWidthRatio = 0.5
        current.lineSpacing = 1.4
        for preset in TextStylePresetItem.builtIn {
            let applied = TextStylePresetItem.apply(preset.style, to: current)
            #expect(applied.fontSizeRatio == 0.1 && applied.maxWidthRatio == 0.5 && applied.lineSpacing == 1.4)
            #expect(TextStylePresetItem.matches(preset.style, applied))
            #expect(!TextStylePresetItem.matches(preset.style, current))
        }
        let outline = TextStylePresetItem.builtIn.first { $0.id == "outline" }!
        #expect(outline.style.stroke?.color == 0xFF00_0000 && outline.style.fontId == "sans-bold")
    }

    @Test func catalogTextStylesAreValidated() {
        let brand = CustomTextStyle(id: "brand", label: "Brand", fontId: "serif-bold", color: 0xFF11_2233,
                                    outline: .init(color: 0xFF00_0000), background: .init(color: 0xCCFF_FFFF))
        #expect(EditorCatalog(textStyles: [brand]).issues().isEmpty)
        let paths = Set(EditorCatalog(textStyles: [
            CustomTextStyle(id: "classic", label: "x"),
            CustomTextStyle(id: "f", label: "F", fontId: "missing"),
            CustomTextStyle(id: "big", label: "Big", outline: .init(color: 0, widthRatio: 0.5)),
        ]).issues().map(\.path))
        #expect(paths.contains("catalog.textStyles[0].id"))
        #expect(paths.contains("catalog.textStyles[1].fontId"))
        #expect(paths.contains("catalog.textStyles[2]"))

        let presets = EditorCatalog(showDefaultFonts: false, textStyles: [brand]).textStylePresets
        #expect(presets.last?.id == "brand" && presets.last?.label == "Brand")
        #expect(presets.dropLast().allSatisfy { $0.style.fontId == "sans" })
        #expect(EditorCatalog(textStyles: [brand], showDefaultTextStyles: false).textStylePresets.map(\.id) == ["brand"])
    }

    @Test func motionEntranceMovesIntoTheEnterEffect() {
        let old = MotionOverlay(overlay: text, animation: .pop)
        let moved = old.migrated
        #expect(moved.animation == .none)
        #expect(moved.textAnimation == TextAnimationState(enter: .pop, enterDuration: 450_000))
        let sticker = MotionOverlay(overlay: Overlay(id: "s", content: .sticker(assetId: "emoji:x", widthRatio: 0.2)), animation: .pop)
        #expect(sticker.migrated == sticker)
        // 같은 시각에 이전 움직임과 옮긴 효과의 모습이 같다.
        for ms: Int64 in [0, 100, 225, 400] {
            let before = MotionRenderer.animate(old, timeMs: ms)
            let after = MotionRenderer.animate(moved, timeMs: ms, durationMs: 4000).overlay
            #expect(abs(before.transform.scale - after.transform.scale) < 1e-9)
            #expect(abs(before.transform.opacity - after.transform.opacity) < 1e-9)
        }
    }
}
