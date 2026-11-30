import CoreGraphics
import Foundation

extension EditorModel {

    // MARK: - 이미지 스티커

    /// 이미지 스티커를 가운데에 실행 취소 한 단계로 넣고 고른다. 크기는 그림 비율에 맞춰 캔버스 안에 들어오게 정한다.
    func placeImageSticker(_ assetId: String) {
        guard !overlayLimitReached(history.current) else { showOverlayLimit(); return }
        let id = makeId("sticker")
        var edit = history.current
        edit.overlays.append(Overlay(id: id, content: .sticker(assetId: assetId, widthRatio: ImageStickers.widthRatio(for: assetId, canvas: renderedCanvas))))
        history.commit(edit)
        selectedOverlayId = id
        requestRender()
    }

    func showLayerNotice(_ key: String) { showNotice(key) }

    // MARK: - 오려 낸 피사체

    /// 배경을 지운 결과를 스티커로 만들 수 있으면 `true`.
    var canUseCutoutAsSticker: Bool { history.current.cutout != nil && preview != nil && !cutoutBusy && !makingSubjectSticker }

    /// 오려 낸 피사체를 이미지 스티커로 만들어 내 스티커 맨 앞에 넣고, 스티커 도구를 연다. 다른 장으로 옮겨 붙일 수도 있다.
    func useCutoutAsSticker() {
        guard canUseCutoutAsSticker, let preview, let source, let mask = history.current.cutout else { return }
        let geometry = history.current.geometry
        let upright = source.uprightSize
        makingSubjectSticker = true
        Task.detached(priority: .userInitiated) {
            let result = Result { () throws(EditorError) -> String in
                try ImageStickers.store(try Self.subjectImage(preview: preview, mask: mask, upright: upright, geometry: geometry))
            }
            await MainActor.run {
                self.makingSubjectSticker = false
                guard !self.isFinished else { return }
                switch result {
                case .success(let id):
                    self.imageStickerIds.insert(id, at: 0)
                    if self.activeTool != nil { self.applyTool() }
                    self.stickerCategory = 0
                    self.selectTool(.sticker)
                    self.showNotice("cutout_sticker_added")
                case .failure:
                    self.cutoutError = EditorError(code: .unknown)
                }
            }
        }
    }

    /// 피사체만 남긴 그림. 피사체를 감싸는 영역만 자르고, 90° 회전·뒤집기는 사진과 같게, 긴 변은 [ImageStickers.maxLongEdge] 이하로 한다.
    /// - Throws: 피사체가 없으면 `invalidSource`, 메모리가 모자라면 `insufficientMemory`.
    nonisolated static func subjectImage(preview: UprightImage, mask: CutoutMask, upright: PixelSizeValue, geometry: GeometryState) throws(EditorError) -> CGImage {
        guard let bounds = subjectBounds(mask.image) else { throw .logged(.invalidSource, "empty subject") }
        var turned = GeometryState()
        turned.quarterTurns = geometry.quarterTurns
        turned.flipX = geometry.flipX
        turned.flipY = geometry.flipY
        let math = GeometryMath(source: upright, geometry: turned)
        let size = math.bounds
        let output = PixelSizeValue(width: max(1, Int(size.width.rounded())), height: max(1, Int(size.height.rounded())))
        let transform = math.sourceToOutput(crop: .full, output: output)
        let sx = Double(upright.width), sy = Double(upright.height)
        let corners = [CGPoint(x: bounds.left * sx, y: bounds.top * sy), CGPoint(x: bounds.right * sx, y: bounds.bottom * sy)]
            .map { $0.applying(transform) }
        let xs = corners.map { Double($0.x) / Double(output.width) }, ys = corners.map { Double($0.y) / Double(output.height) }
        let crop = NRect(left: max(0, xs.min()!), top: max(0, ys.min()!), right: min(1, xs.max()!), bottom: min(1, ys.max()!))
        guard crop.width > 0, crop.height > 0 else { throw .logged(.invalidSource, "empty subject") }
        turned.crop = crop
        let edge = ImageStickers.maxLongEdge
        let target = try GeometryMath(source: upright, geometry: turned).outputSize(crop: crop, maxPixels: edge * edge, maxWidth: edge, maxHeight: edge)
        var edit = PhotoEdit(grainSeed: 0)
        edit.geometry = turned
        edit.cutout = mask
        return try PhotoRenderer.render(image: preview, uprightSize: upright, edit: edit, crop: crop, output: target, background: nil,
                                        includeCanvasEffects: false, applyColor: false)
    }

    /// 마스크에서 피사체가 있는 영역(0...1, 위가 0). 없으면 `nil`.
    nonisolated static func subjectBounds(_ mask: CGImage, threshold: UInt8 = 24) -> NRect? {
        let w = mask.width, h = mask.height
        guard w > 0, h > 0, let context = CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w,
                                                   space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue),
              let data = context.data else { return nil }
        context.draw(mask, in: CGRect(x: 0, y: 0, width: w, height: h))
        let bytes = data.bindMemory(to: UInt8.self, capacity: w * h)
        var minX = w, minY = h, maxX = -1, maxY = -1
        for y in 0..<h {
            let row = y * w
            for x in 0..<w where bytes[row + x] > threshold {
                minX = min(minX, x); maxX = max(maxX, x)
                minY = min(minY, y); maxY = max(maxY, y)
            }
        }
        guard maxX >= minX, maxY >= minY else { return nil }
        // 그린 비트맵의 첫 줄이 그림의 위다.
        return NRect(left: Double(minX) / Double(w), top: Double(minY) / Double(h), right: Double(maxX + 1) / Double(w), bottom: Double(maxY + 1) / Double(h))
    }

    // MARK: - 얼굴 가리기

    var canFindFaces: Bool { activeTool == .privacy && preview != nil && FaceFinder.isSupported }

    /// 얼굴을 찾아 지금 고른 가리기 방식(사각형, 그 밖은 타원)과 강도로 덮는다. 찾은 얼굴 모두가 실행 취소 한 단계다.
    func findFaces() {
        guard canFindFaces, !findingFaces, working == nil, let preview else { return }
        findingFaces = true
        Task.detached(priority: .userInitiated) {
            let result = Result { () throws(EditorError) -> [NRect] in try FaceFinder.faces(in: preview.cgImage) }
            await MainActor.run {
                self.findingFaces = false
                guard !self.isFinished, self.preview?.cgImage === preview.cgImage else { return }
                switch result {
                case .success(let faces): self.addFaceMasks(faces)
                case .failure: self.showNotice("privacy_faces_failed")
                }
            }
        }
    }

    /// 얼굴 상자(업라이트 원본 기준 0...1)를 가리기 영역으로 넣는다. 넣은 수를 돌려준다.
    @discardableResult
    func addFaceMasks(_ faces: [NRect]) -> Int {
        var edit = history.current
        let rects = FaceFinder.canvasRects(faces, upright: uprightSize, geometry: edit.geometry)
        guard !rects.isEmpty else { showNotice("privacy_no_faces"); return 0 }
        let effect = privacy.effect
        let rectangle = privacy.mode == .rectangle
        edit.privacyMasks += rects.map { rect in
            PrivacyMask(id: makeId("mask"), shape: rectangle ? .rectangle(rect) : .ellipse(rect), effect: effect)
        }
        history.commit(edit)
        requestRender()
        return rects.count
    }
}
