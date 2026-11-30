import Foundation

/// 다시 편집할 수 있게 저장해 두는 편집 내용. 내용은 정하지 않은 문자열이며 [value]를 그대로 저장했다가 `init(value:)`로 되돌린다.
///
/// - 원본 파일은 담지 않는다. 다시 열 때 처음과 같은 원본을 같은 순서로 `input`(`.file`·`.files`, [sourceCount]개)에 넘긴다.
///   원본이 없으면 `sourceUnavailable`, 크기·길이가 다른 파일이면 `invalidSource`로 편집기가 실패한다.
/// - 사진 편집기(한 장·여러 장)와 영상 편집기가 만든다. 입력이 `.file`·`.files`가 아니거나, 편집기 안에서 더한 사진·영상·음악·녹음을
///   쓰면 만들지 않는다. 배경 제거 결과는 담지 않는다(다시 열면 배경 제거 전 모습이다).
/// - 판이 올라가도 이전 판의 값은 읽는다. 이 판이 모르는 항목은 무시하고, 이 판이 읽을 수 없는 새 형식이면 `invalidProject`다.
public struct EditedProject: Sendable, Hashable {
    /// 저장할 값.
    public let value: String
    /// 편집기 종류: `.image` 또는 `.video`.
    public let mediaType: MediaType
    /// 다시 열 때 넘길 원본 수.
    public let sourceCount: Int

    /// 이 판이 쓰는 형식 판.
    public static let formatVersion = ProjectPayload.currentVersion

    /// 저장해 둔 [value]를 읽는다.
    /// - Throws: 읽을 수 없거나 이 판보다 새 형식이면 `invalidProject`.
    public init(value: String) throws(EditorError) {
        let payload = try ProjectPayload.decode(value)
        self.init(value: value, payload: payload)
    }

    init(value: String, payload: ProjectPayload) {
        self.value = value
        mediaType = payload.kind == ProjectPayload.videoKind ? .video : .image
        sourceCount = payload.inputCount
    }

    init(_ payload: ProjectPayload) throws(EditorError) {
        self.init(value: try payload.encoded(), payload: payload)
    }

    var payload: ProjectPayload {
        // init에서 이미 읽었으므로 실패하지 않는다.
        (try? ProjectPayload.decode(value)) ?? ProjectPayload(kind: ProjectPayload.imageKind, inputCount: 0, sources: [])
    }

    /// 요청 입력과 맞는지 확인한다.
    func issues(input: EditorInput, mediaType expected: MediaType) -> [ConfigurationIssue] {
        let count: Int? = switch input {
        case .file: 1
        case .files(let urls): urls.count
        default: nil
        }
        return count == sourceCount && mediaType == expected ? [] : [.init(path: "project", reason: .invalidValue)]
    }
}

/// [EditedProject.value]의 내용(JSON).
struct ProjectPayload: Codable {
    static let currentVersion = 1
    static let imageKind = "image"
    static let videoKind = "video"
    static let format = "framekit.project"

    /// 원본을 알아보는 값. 바이트 수와 방향을 적용한 크기, 영상은 길이(µs).
    struct Fingerprint: Codable, Hashable {
        var bytes: Int64
        var width: Int
        var height: Int
        var durationUs: Int64?
    }

    struct ImagePage: Codable {
        /// 요청 입력에서의 위치.
        var input: Int
        var edit: PhotoEdit
    }

    var format = ProjectPayload.format
    var version = ProjectPayload.currentVersion
    /// 이 값을 읽을 수 있는 가장 낮은 판. 이보다 낮은 판은 읽지 않는다.
    var minReaderVersion = 1
    var kind: String
    /// 다시 열 때 넘길 원본 수.
    var inputCount: Int
    /// 입력 순서대로의 원본 지문.
    var sources: [Fingerprint]
    var pages: [ImagePage]?
    var pageIndex: Int?
    var video: VideoEdit?

    init(kind: String, inputCount: Int, sources: [Fingerprint], pages: [ImagePage]? = nil, pageIndex: Int? = nil, video: VideoEdit? = nil) {
        self.kind = kind
        self.inputCount = inputCount
        self.sources = sources
        self.pages = pages
        self.pageIndex = pageIndex
        self.video = video
    }

    func encoded() throws(EditorError) -> String {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        guard let data = try? encoder.encode(self), let string = String(data: data, encoding: .utf8) else {
            throw .logged(.unknown, "project encode")
        }
        return string
    }

    static func decode(_ value: String) throws(EditorError) -> ProjectPayload {
        struct Header: Decodable {
            var format: String
            var minReaderVersion: Int
        }
        let data = Data(value.utf8)
        guard let header = try? JSONDecoder().decode(Header.self, from: data), header.format == format else {
            throw .logged(.invalidProject, "not a project")
        }
        guard header.minReaderVersion <= currentVersion else { throw .logged(.invalidProject, "project needs reader \(header.minReaderVersion)") }
        guard let payload = try? JSONDecoder().decode(ProjectPayload.self, from: data),
              payload.kind == imageKind || payload.kind == videoKind, payload.sources.count == payload.inputCount, payload.inputCount > 0 else {
            throw .logged(.invalidProject, "project unreadable")
        }
        if payload.kind == imageKind {
            guard let pages = payload.pages, !pages.isEmpty, pages.allSatisfy({ (0..<payload.inputCount).contains($0.input) }) else {
                throw .logged(.invalidProject, "project pages")
            }
        } else {
            guard let video = payload.video, !video.clips.isEmpty, video.clips.allSatisfy({ (0..<payload.inputCount).contains($0.source) }) else {
                throw .logged(.invalidProject, "project clips")
            }
        }
        return payload
    }

    /// 파일 [url]의 지문.
    static func fingerprint(url: URL, size: PixelSizeValue, durationUs: Int64? = nil) -> Fingerprint {
        let bytes = (try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize).map { Int64($0) } ?? -1
        return Fingerprint(bytes: bytes, width: size.width, height: size.height, durationUs: durationUs)
    }
}
