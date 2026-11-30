import Foundation

/// 결과 파일을 둘 곳.
///
/// 파일 이름 형식은 확장자를 뺀 이름이다. `{date}`는 `yyyyMMdd`, `{time}`은 `HHmmss`로 바뀌고 확장자는 SDK가 붙인다.
/// 비어 있거나 100자를 넘거나 `/ \ : * ? " < > |`·제어 문자가 있으면 `invalidConfiguration`이다.
public enum OutputTarget: Sendable, Hashable {
    /// 앱 Application Support/FrameKit/Exports. 기본값.
    case appFile
    /// 사진 보관함에 더한다(추가 전용 권한). 앱 Info.plist에 `NSPhotoLibraryAddUsageDescription`이 없으면 편집기를 열 때
    /// `invalidConfiguration`, 사용자가 거부하면 저장이 `permissionDenied`로 실패한다(편집기는 열린 채 다시 저장할 수 있다).
    /// 사진·영상·GIF만 되고 PDF·소리는 `invalidConfiguration`이다. 결과 `url`은 앱 결과 폴더의 파일 그대로이고,
    /// 보관함 항목은 `EditedMedia.photoAssetIdentifier`로 알려 준다.
    case photoLibrary(fileNamePattern: String = OutputTarget.defaultFileNamePattern)
    /// 호스트가 정한 폴더. 없으면 만든다. 같은 이름이 있으면 `_1`, `_2`를 붙인다. 결과 `url`은 이 폴더 안 파일이다.
    /// 보안 범위 URL이면 옮기는 동안 접근을 연다. 쓸 수 없으면 `permissionDenied`·`outputWriteFailed`.
    case directory(URL, fileNamePattern: String = OutputTarget.defaultFileNamePattern)

    /// 지금 결과 폴더와 같은 이름 형식.
    public static let defaultFileNamePattern = "FrameKit_{date}_{time}"
    /// 파일 이름 형식 최대 길이(글자).
    public static let maxFileNamePatternLength = 100

    var fileNamePattern: String? {
        switch self {
        case .appFile: nil
        case .photoLibrary(let pattern), .directory(_, let pattern): pattern
        }
    }

    /// 설정 오류. [mediaTypes]는 이 편집기가 만들 수 있는 결과 종류다.
    func issues(path: String, mediaTypes: Set<MediaType>) -> [ConfigurationIssue] {
        var issues: [ConfigurationIssue] = []
        if let pattern = fileNamePattern, !FileNamePattern.isValid(pattern) {
            issues.append(.init(path: "\(path).fileNamePattern", reason: .invalidValue))
        }
        switch self {
        case .directory(let url, _) where !url.isFileURL:
            issues.append(.init(path: path, reason: .invalidValue))
        case .photoLibrary where mediaTypes.contains(.document) || mediaTypes.contains(.audio):
            issues.append(.init(path: path, reason: .invalidValue))
        default:
            break
        }
        return issues
    }
}

/// 결과 파일 이름 형식.
enum FileNamePattern {
    private static let forbidden = CharacterSet(charactersIn: "/\\:*?\"<>|").union(.controlCharacters)

    static func isValid(_ pattern: String) -> Bool {
        let trimmed = pattern.trimmingCharacters(in: .whitespaces)
        return !trimmed.isEmpty && pattern.count <= OutputTarget.maxFileNamePatternLength
            && pattern.rangeOfCharacter(from: forbidden) == nil && trimmed != "." && trimmed != ".."
    }

    /// `{date}`·`{time}`을 [date]로 바꾼 이름(확장자 없음).
    static func render(_ pattern: String, date: Date = Date()) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyyMMdd"
        let day = formatter.string(from: date)
        formatter.dateFormat = "HHmmss"
        let time = formatter.string(from: date)
        return pattern.replacingOccurrences(of: "{date}", with: day).replacingOccurrences(of: "{time}", with: time)
    }
}
