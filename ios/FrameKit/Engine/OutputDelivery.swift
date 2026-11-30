import Foundation
import Photos

/// 결과 폴더에 저장한 파일을 호스트가 고른 곳으로 보낸다.
enum OutputDelivery {
    static let photoUsageKey = "NSPhotoLibraryAddUsageDescription"

    /// 편집기를 열 때 확인한다. 사진 보관함인데 사용 설명이 없으면 iOS가 앱을 끝내므로 미리 막는다.
    static func check(_ target: OutputTarget, infoDictionary: [String: Any]? = Bundle.main.infoDictionary) -> EditorError? {
        guard case .photoLibrary = target, infoDictionary?[photoUsageKey] == nil else { return nil }
        return .logged(.invalidConfiguration, "\(photoUsageKey) is missing in the host Info.plist")
    }

    /// [outputs]를 [target]으로 보낸다. 실패하면 이 호출에서 옮긴 파일을 지우고 던진다.
    static func deliver(_ outputs: [EditedMedia], to target: OutputTarget, date: Date = Date()) async throws(EditorError) -> [EditedMedia] {
        switch target {
        case .appFile:
            return outputs
        case .directory(let directory, let pattern):
            return try moveAll(outputs, into: directory, stem: FileNamePattern.render(pattern, date: date))
        case .photoLibrary(let pattern):
            return try await addToPhotos(outputs, stem: FileNamePattern.render(pattern, date: date))
        }
    }

    static func moveAll(_ outputs: [EditedMedia], into directory: URL, stem: String) throws(EditorError) -> [EditedMedia] {
        let scoped = directory.startAccessingSecurityScopedResource()
        defer { if scoped { directory.stopAccessingSecurityScopedResource() } }
        let fm = FileManager.default
        do {
            try fm.createDirectory(at: directory, withIntermediateDirectories: true)
        } catch {
            throw .logged(OutputStore.readErrorCode(error) == .permissionDenied ? .permissionDenied : .outputWriteFailed, "target dir: \(error)")
        }
        var moved: [EditedMedia] = []
        for media in outputs {
            let ext = media.url.pathExtension
            var n = 0
            var target: URL
            repeat {
                let name = n == 0 ? stem : "\(stem)_\(n)"
                target = directory.appendingPathComponent(ext.isEmpty ? name : "\(name).\(ext)")
                n += 1
            } while fm.fileExists(atPath: target.path)
            do {
                try fm.moveItem(at: media.url, to: target)
            } catch {
                // 옮긴 것은 지워 반쯤 남지 않게 한다. 결과 폴더에 남은 파일도 지운다.
                moved.forEach { try? fm.removeItem(at: $0.url) }
                outputs.forEach { FrameKitOutputs.delete($0.url) }
                let code = OutputStore.readErrorCode(error)
                throw .logged(code == .sourceUnavailable ? .outputWriteFailed : code, "move output: \(error)")
            }
            var copy = media
            copy.url = target
            moved.append(copy)
        }
        return moved
    }

    private static func addToPhotos(_ outputs: [EditedMedia], stem: String) async throws(EditorError) -> [EditedMedia] {
        let status = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
        guard status == .authorized || status == .limited else {
            throw EditorError(code: .permissionDenied, suggestedAction: .openSettings).loggedAgain("photo library \(status.rawValue)")
        }
        var result: [EditedMedia] = []
        for (index, media) in outputs.enumerated() {
            let name = (index == 0 ? stem : "\(stem)_\(index)") + (media.url.pathExtension.isEmpty ? "" : ".\(media.url.pathExtension)")
            let type: PHAssetResourceType = media.mediaType == .video ? .video : .photo
            let url = media.url
            do {
                let identifier = IdentifierBox()
                try await PHPhotoLibrary.shared().performChanges {
                    let options = PHAssetResourceCreationOptions()
                    options.originalFilename = name
                    let request = PHAssetCreationRequest.forAsset()
                    request.addResource(with: type, fileURL: url, options: options)
                    identifier.value = request.placeholderForCreatedAsset?.localIdentifier
                }
                var copy = media
                copy.photoAssetIdentifier = identifier.value
                result.append(copy)
            } catch {
                // 이미 보관함에 더한 것은 추가 전용 권한으로 지울 수 없다. 결과 파일은 남겨 둔다.
                throw .logged(.outputWriteFailed, "photo library add: \(error)")
            }
        }
        return result
    }
}

/// 변경 블록에서 만든 항목 식별자를 꺼낸다. 블록은 한 번, 끝나기 전에 불린다.
private final class IdentifierBox: @unchecked Sendable {
    var value: String?
}

extension EditorError {
    /// 코드와 권장 행동을 정한 오류를 로그에 남긴다.
    func loggedAgain(_ message: String) -> EditorError {
        frameKitLog.error("[\(diagnosticId, privacy: .public)] \(code.rawValue, privacy: .public): \(message, privacy: .public)")
        return self
    }
}
