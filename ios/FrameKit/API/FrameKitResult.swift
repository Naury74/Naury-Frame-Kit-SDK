import Foundation

/// 편집기가 돌려주는 결과. 편집기마다 정확히 한 번 전달된다. 경우는 늘지 않는다.
@frozen
public enum FrameKitResult: Sendable {
    /// 저장 성공. [outputs]의 첫 항목이 [output]이다. 사진 여러 장을 따로 저장하면 장마다 하나씩 담긴다.
    case success(output: EditedMedia, outputs: [EditedMedia])
    /// 사용자가 편집기나 사진 선택을 닫았다. 저장 중 취소는 편집기로 돌아가므로 여기에 오지 않는다.
    case cancelled
    /// 열기·저장에 실패했다.
    case failure(EditorError)
}

/// 결과 파일 종류.
public enum MediaType: String, Sendable {
    case image
    /// MP4 영상.
    case video
    /// PDF.
    case document
    /// 움직이는 GIF.
    case animatedImage
    /// AAC M4A 소리. 너비·높이는 0.
    case audio
}

/// 저장하며 원본과 달라진 점.
public enum ExportWarning: String, Sendable {
    /// 글자 인식을 할 수 없어 PDF에 글자 레이어를 넣지 않았다.
    case textRecognitionSkipped
    /// 넓은 색 영역(Display P3 등) 원본을 sRGB로 바꿨다.
    case colorSpaceConvertedToSRGB
    /// HDR 게인 맵을 버리고 SDR로 저장했다.
    case hdrGainMapDropped
    /// HDR 영상을 SDR로 바꿨다.
    case hdrConvertedToSDR
    /// 초당 프레임 상한을 넘어 프레임을 줄였다.
    case frameRateReduced
    /// HEVC 인코더가 없어 H.264로 저장했다.
    case codecFallback
    /// 파일 크기 상한에 맞추려고 영상 비트레이트를 낮췄다.
    case qualityReducedForSize
}

/// 저장된 결과 파일.
public struct EditedMedia: Sendable, Hashable {
    /// 결과 파일 URL. 기본은 앱 Application Support 안이고, `OutputTarget.directory`면 그 폴더 안이다.
    /// 파일은 호스트 앱 소유이며 SDK가 지우지 않는다.
    public internal(set) var url: URL
    public let mediaType: MediaType
    /// 인코딩된 픽셀 너비. PDF는 첫 쪽의 pt 너비.
    public let width: Int
    /// 인코딩된 픽셀 높이. PDF는 첫 쪽의 pt 높이.
    public let height: Int
    /// 예: `image/jpeg`.
    public let mimeType: String
    /// 바이트 단위 파일 크기.
    public let fileSize: Int64
    public let warnings: [ExportWarning]
    /// 영상·움직이는 이미지·소리 한 번 재생 길이(밀리초). 그 밖에는 `nil`.
    public let durationMs: Int64?
    /// PDF 쪽 수. 사진이면 `nil`.
    public let pageCount: Int?
    /// PDF에서 인식한 글자(최대 10만 자). 인식하지 않았으면 `nil`.
    public let recognizedText: String?
    /// 편집하지 않은 원본을 그대로 돌려준 경우 `true`.
    public let isOriginal: Bool
    /// `OutputTarget.photoLibrary`로 사진 보관함에 더한 항목의 `PHAsset.localIdentifier`. 그 밖에는 `nil`.
    public internal(set) var photoAssetIdentifier: String? = nil
    /// 같은 편집을 다시 열 수 있는 편집 내용. 첫 결과(`output`)에만 담는다. 만들 수 없으면 `nil`([EditedProject] 참고).
    public internal(set) var project: EditedProject? = nil
}

extension FrameKitResult {
    /// 성공 결과의 다시 편집용 내용. 없으면 `nil`.
    public var project: EditedProject? {
        if case .success(let output, _) = self { return output.project }
        return nil
    }
}
