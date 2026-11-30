import CoreGraphics
import Foundation
import Testing
@testable import FrameKit

private func waitUntil(_ ready: @MainActor () -> Bool) async throws {
    for _ in 0..<200 where await !ready() { try await Task.sleep(nanoseconds: 20_000_000) }
}

/// 왼쪽 위 [rect](px) 만 흰 회색조 마스크.
private func mask(width: Int, height: Int, rect: CGRect) -> CGImage {
    let context = CGContext(data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width,
                            space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue)!
    context.setFillColor(gray: 1, alpha: 1)
    // CG는 아래가 0이라 위 기준 사각형을 뒤집어 칠한다.
    context.fill(CGRect(x: rect.minX, y: CGFloat(height) - rect.maxY, width: rect.width, height: rect.height))
    return context.makeImage()!
}

@MainActor
struct ImageStickerTests {
    private func near(_ a: Double, _ b: Double) -> Bool { abs(a - b) < 1e-6 }

    @Test func faceRectFollowsRotationAndCrop() throws {
        let face = NRect(left: 0.1, top: 0.1, right: 0.2, bottom: 0.2)
        let upright = PixelSizeValue(width: 100, height: 100)
        // 키운 상자: 좌우 0.02, 위 0.035, 아래 0.015.
        let plain = try #require(FaceFinder.canvasRects([face], upright: upright, geometry: GeometryState()).first)
        #expect(near(plain.left, 0.08) && near(plain.right, 0.22) && near(plain.top, 0.065) && near(plain.bottom, 0.215))

        // 시계 방향 90°: x' = 1 - y, y' = x.
        var turned = GeometryState()
        turned.quarterTurns = 1
        let rotated = try #require(FaceFinder.canvasRects([face], upright: upright, geometry: turned).first)
        #expect(near(rotated.left, 0.785) && near(rotated.right, 0.935) && near(rotated.top, 0.08) && near(rotated.bottom, 0.22))

        // 오른쪽 절반만 남기면 왼쪽 얼굴은 빠지고 오른쪽 얼굴은 자른 영역 기준이 된다.
        var cropped = GeometryState()
        cropped.crop = NRect(left: 0.5, top: 0, right: 1, bottom: 1)
        let right = NRect(left: 0.6, top: 0.4, right: 0.7, bottom: 0.5)
        let rects = FaceFinder.canvasRects([face, right], upright: upright, geometry: cropped)
        #expect(rects.count == 1)
        #expect(near(rects[0].left, 0.16) && near(rects[0].right, 0.44))
    }

    @Test func foundFacesAreOneUndoStep() async throws {
        let model = EditorModel(request: ImageEditorRequest(input: .file(stillFile(0xFF80_8080, width: 80, height: 80)))) { _ in }
        model.start()
        try await waitUntil { model.phase == .ready }
        model.privacy.mode = .rectangle
        let added = model.addFaceMasks([NRect(left: 0.1, top: 0.3, right: 0.3, bottom: 0.5), NRect(left: 0.6, top: 0.3, right: 0.8, bottom: 0.5)])
        #expect(added == 2)
        #expect(model.history.current.privacyMasks.count == 2)
        #expect(model.history.current.privacyMasks.allSatisfy { if case .rectangle = $0.shape { true } else { false } })
        model.undo()
        #expect(model.history.current.privacyMasks.isEmpty)
        #expect(model.addFaceMasks([]) == 0)
        #expect(model.notice == "privacy_no_faces")
        model.finish(.cancelled)
    }

    @Test func imageStickerIdIsValidated() {
        #expect(ImageStickers.name(of: "image:fk-image-ABC-1.png") == "fk-image-ABC-1.png")
        #expect(ImageStickers.name(of: "image:../secret.png") == nil)
        #expect(ImageStickers.name(of: "image:fk-image-a/b.png") == nil)
        #expect(ImageStickers.name(of: "sticker:fk-image-a.png") == nil)
        #expect(ImageStickers.name(of: "image:fk-image-a.gif") == nil)
    }

    @Test func importedImageIsDownsampledAndDrawn() throws {
        let id = try ImageStickers.importFile(stillFile(0xFF00_FF00, width: 3000, height: 1500))
        let image = try #require(StickerAssets.image(for: id))
        #expect(max(image.size.width * image.scale, image.size.height * image.scale) <= CGFloat(ImageStickers.maxLongEdge))
        // 비율은 그대로이고 상자 높이도 그 비율을 따른다.
        let overlay = Overlay(id: "s", content: .sticker(assetId: id, widthRatio: 0.4))
        let box = OverlayRenderer.layout(overlay, canvas: CGSize(width: 1000, height: 1000))
        #expect(abs(box.height - 200) < 1)
    }

    @Test func imageStickerSurvivesSessionRestore() async throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("sessions-\(UUID().uuidString)", isDirectory: true)
        let request = ImageEditorRequest(input: .file(stillFile(0xFFFF_0000)))
        let first = EditorModel(request: request, session: EditSession(slot: "image", input: request.input, root: root)) { _ in }
        first.start()
        try await waitUntil { first.phase == .ready }
        let id = try ImageStickers.store(solid(0xFF00_00FF, width: 40, height: 20))
        first.placeImageSticker(id)
        first.imageStickerIds = [id]
        first.session?.flush()
        // 임시 파일이 지워져도 세션 media에서 되살린다.
        let name = try #require(ImageStickers.name(of: id))
        try FileManager.default.removeItem(at: try #require(ImageStickers.url(name: name)))

        let second = EditorModel(request: request, session: EditSession(slot: "image", input: request.input, root: root)) { _ in }
        second.start()
        try await waitUntil { second.phase == .ready }
        #expect(second.history.current.overlays.contains { $0.content == .sticker(assetId: id, widthRatio: first.history.current.overlays[0].content.widthRatio) })
        #expect(second.imageStickerIds == [id])
        #expect(FileManager.default.fileExists(atPath: try #require(ImageStickers.url(name: name)).path))
        second.finish(.cancelled)
    }

    @Test func subjectStickerKeepsOnlyTheSubject() throws {
        // 200x100 중 왼쪽 위 50x40에만 피사체가 있다.
        let preview = UprightImage(cgImage: solid(0xFFFF_0000, width: 200, height: 100))
        let cutout = CutoutMask(image: mask(width: 200, height: 100, rect: CGRect(x: 0, y: 0, width: 50, height: 40)))
        let bounds = try #require(EditorModel.subjectBounds(cutout.image))
        #expect(near(bounds.left, 0) && near(bounds.top, 0) && near(bounds.right, 0.25) && near(bounds.bottom, 0.4))
        let upright = PixelSizeValue(width: 200, height: 100)
        let image = try EditorModel.subjectImage(preview: preview, mask: cutout, upright: upright, geometry: GeometryState())
        #expect(image.width == 50 && image.height == 40)
        var turned = GeometryState()
        turned.quarterTurns = 1
        let rotated = try EditorModel.subjectImage(preview: preview, mask: cutout, upright: upright, geometry: turned)
        #expect(rotated.width == 40 && rotated.height == 50)
        let empty = CutoutMask(image: mask(width: 10, height: 10, rect: .zero))
        #expect(throws: EditorError.self) { try EditorModel.subjectImage(preview: preview, mask: empty, upright: upright, geometry: GeometryState()) }
    }
}

private extension Overlay.Content {
    var widthRatio: Double {
        if case .sticker(_, let ratio) = self { return ratio }
        return 0
    }
}
