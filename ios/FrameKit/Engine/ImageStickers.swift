import CoreGraphics
import Foundation
import ImageIO
import UIKit
import UniformTypeIdentifiers

/// 사용자가 고른 사진·로고와 오려 낸 피사체로 만든 스티커. id는 `image:<파일 이름>`(Android와 같은 형식)이다.
///
/// 파일은 임시 폴더(FrameKit) 안에 두고, 편집 세션은 같은 이름으로 media에 링크해 이어 열 때 되살린다.
/// 이름은 이 형식만 받으므로 id가 임시 폴더 밖을 가리킬 수 없다.
enum ImageStickers {
    static let prefix = "image:"
    /// 저장하는 그림의 긴 변(px). 저장 해상도에서도 충분하고 메모리를 크게 쓰지 않는 크기다.
    static let maxLongEdge = 1280
    /// 새 스티커의 폭(캔버스 너비 대비).
    static let defaultWidthRatio = 0.4

    private static let namePrefix = "fk-image-"
    nonisolated(unsafe) private static let cache: NSCache<NSString, UIImage> = {
        let cache = NSCache<NSString, UIImage>()
        cache.totalCostLimit = 48 * 1024 * 1024
        return cache
    }()

    static func assetId(name: String) -> String { prefix + name }

    /// id의 파일 이름. 이 형식의 id가 아니면 `nil`.
    static func name(of assetId: String) -> String? {
        guard assetId.hasPrefix(prefix) else { return nil }
        let name = String(assetId.dropFirst(prefix.count))
        return isValid(name) ? name : nil
    }

    /// `fk-image-<영숫자·->.png|jpg` 형식이면 `true`.
    static func isValid(_ name: String) -> Bool {
        guard name.hasPrefix(namePrefix), name.count <= 80 else { return false }
        let ext = (name as NSString).pathExtension
        guard ext == "png" || ext == "jpg" else { return false }
        let body = name.dropFirst(namePrefix.count).dropLast(ext.count + 1)
        return !body.isEmpty && body.allSatisfy { $0.isASCII && ($0.isLetter || $0.isNumber || $0 == "-") }
    }

    static func url(name: String) -> URL? {
        guard isValid(name), let dir = try? OutputStore.temporaryDirectory else { return nil }
        return dir.appendingPathComponent(name)
    }

    /// 그릴 그림. 파일이 없거나 읽을 수 없으면 `nil`.
    static func image(for assetId: String) -> UIImage? {
        guard let name = name(of: assetId) else { return nil }
        if let cached = cache.object(forKey: name as NSString) { return cached }
        guard let url = url(name: name), let image = UIImage(contentsOfFile: url.path) else { return nil }
        let cost = Int(image.size.width * image.size.height * image.scale * image.scale * 4)
        cache.setObject(image, forKey: name as NSString, cost: cost)
        return image
    }

    /// 새 스티커 폭(캔버스 너비 대비). 기본 [defaultWidthRatio]이고, 세로로 긴 그림은 높이가 캔버스의 절반을 넘지 않게 줄인다.
    static func widthRatio(for assetId: String, canvas: CGSize) -> Double {
        guard let image = image(for: assetId), image.size.width > 0, image.size.height > 0, canvas.width > 0, canvas.height > 0 else { return defaultWidthRatio }
        let height = defaultWidthRatio * canvas.width * image.size.height / image.size.width
        let limit = canvas.height * 0.5
        return height > limit ? max(0.05, defaultWidthRatio * limit / height) : defaultWidthRatio
    }

    /// 요소 목록에 쓰인 이미지 스티커 파일 이름.
    static func names(in overlays: [Overlay]) -> Set<String> {
        Set(overlays.compactMap { overlay in
            if case .sticker(let assetId, _) = overlay.content { return name(of: assetId) }
            return nil
        })
    }

    /// 그림을 파일로 남기고 id를 돌려준다. 투명한 부분이 있으면 PNG, 아니면 JPEG로 쓴다.
    /// - Throws: 쓸 수 없으면 `outputWriteFailed`.
    static func store(_ image: CGImage) throws(EditorError) -> String {
        let opaque: Bool
        switch image.alphaInfo {
        case .none, .noneSkipFirst, .noneSkipLast: opaque = true
        default: opaque = false
        }
        let name = "\(namePrefix)\(UUID().uuidString).\(opaque ? "jpg" : "png")"
        guard let url = url(name: name),
              let destination = CGImageDestinationCreateWithURL(url as CFURL, (opaque ? UTType.jpeg : UTType.png).identifier as CFString, 1, nil)
        else { throw .logged(.outputWriteFailed, "image sticker destination") }
        CGImageDestinationAddImage(destination, image, opaque ? [kCGImageDestinationLossyCompressionQuality: 0.9] as CFDictionary : nil)
        guard CGImageDestinationFinalize(destination) else {
            try? FileManager.default.removeItem(at: url)
            throw .logged(.outputWriteFailed, "image sticker write")
        }
        return assetId(name: name)
    }

    /// 파일을 방향을 적용해 긴 변 [maxLongEdge] 이하로 줄여 읽는다. 그림이 아니면 `nil`.
    static func downsample(_ url: URL, maxLongEdge: Int = maxLongEdge) -> CGImage? {
        guard let source = CGImageSourceCreateWithURL(url as CFURL, [kCGImageSourceShouldCache: false] as CFDictionary) else { return nil }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: maxLongEdge,
            kCGImageSourceShouldCacheImmediately: true,
        ]
        return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
    }

    /// 파일을 줄여 스티커로 남긴다.
    /// - Throws: 그림을 읽을 수 없으면 `decodeFailed`, 쓸 수 없으면 `outputWriteFailed`.
    static func importFile(_ url: URL) throws(EditorError) -> String {
        guard let image = downsample(url) else { throw .logged(.decodeFailed, "image sticker decode") }
        return try store(image)
    }

    struct ProviderBox: @unchecked Sendable { let provider: NSItemProvider }

    /// 사진 선택기 항목을 스티커로 남긴다. 읽지 못하면 `nil`.
    static func importItem(_ box: ProviderBox) async -> String? {
        await withCheckedContinuation { continuation in
            let provider = box.provider
            guard provider.hasItemConformingToTypeIdentifier(UTType.image.identifier) else {
                continuation.resume(returning: nil)
                return
            }
            // 받은 파일은 이 콜백 안에서만 열 수 있어 여기서 줄여 쓴다.
            provider.loadFileRepresentation(forTypeIdentifier: UTType.image.identifier) { url, _ in
                continuation.resume(returning: url.flatMap { try? importFile($0) })
            }
        }
    }
}
