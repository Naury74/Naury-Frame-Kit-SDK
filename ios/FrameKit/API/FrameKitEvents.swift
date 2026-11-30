import Foundation

/// 이벤트를 보낸 편집기.
public enum EditorKind: String, Sendable, CaseIterable {
    case image
    case video
    case motion
    case audio
}

/// 분석용 편집기 이벤트. 사용자 내용(글자·파일 이름·경로)은 담지 않는다.
public struct FrameKitEvent: Sendable, Hashable {
    public enum Kind: String, Sendable, CaseIterable {
        /// 원본을 열어 편집할 수 있게 됐다. 편집기마다 한 번.
        case editorOpened
        case toolOpened
        /// 도구를 적용해 닫았다. 바로 반영되는 도구는 닫을 때 바꾼 내용이 남아 있으면 보낸다.
        case toolApplied
        case exportStarted
        case exportFinished
        case exportFailed
        /// 사용자가 저장을 취소해 편집기로 돌아갔다.
        case exportCancelled
        /// 바꾼 것 없이 닫았다.
        case editorCancelled
        /// 바꾼 편집을 버리고 닫았다.
        case editsDiscarded
    }

    public let kind: Kind
    public let editor: EditorKind
    /// 편집기를 한 번 열 때마다 새로 만드는 임의 값. 같은 실행의 이벤트를 묶는 데 쓴다.
    public let sessionId: String
    /// `toolOpened`·`toolApplied`의 도구 이름(도구 값의 `rawValue`를 소문자로, 예: `crop`). 그 밖에는 `nil`.
    public let toolId: String?
    /// `exportFailed`의 오류 코드. 그 밖에는 `nil`.
    public let errorCode: EditorErrorCode?
    /// `exportFinished`·`exportFailed`·`exportCancelled`에서 저장 시작부터 걸린 시간(밀리초). 그 밖에는 `nil`.
    public let durationMs: Int64?
    /// `exportFinished`의 결과 파일 수. 그 밖에는 `nil`.
    public let outputCount: Int?

    public init(kind: Kind, editor: EditorKind, sessionId: String, toolId: String? = nil, errorCode: EditorErrorCode? = nil,
                durationMs: Int64? = nil, outputCount: Int? = nil) {
        self.kind = kind
        self.editor = editor
        self.sessionId = sessionId
        self.toolId = toolId
        self.errorCode = errorCode
        self.durationMs = durationMs
        self.outputCount = outputCount
    }
}

/// 앱 전체에 하나인 이벤트 받는 곳. 앱 시작 때 한 번 정한다.
///
/// ```swift
/// FrameKitEvents.handler = { event in Analytics.log(event.kind.rawValue, ["tool": event.toolId ?? ""]) }
/// ```
@MainActor
public enum FrameKitEvents {
    /// 주 스레드에서 이벤트 순서대로 부른다. `nil`이면 보내지 않는다. 오래 걸리는 일은 다른 곳으로 넘긴다.
    public static var handler: ((FrameKitEvent) -> Void)?
}

/// 편집기 하나의 이벤트를 만든다. 저장 상태 변화로 저장 이벤트를 판단한다.
@MainActor
final class EditorEventRecorder {
    let editor: EditorKind
    let sessionId = UUID().uuidString.lowercased()
    private var opened = false
    private var exportStart: Date?

    init(_ editor: EditorKind) { self.editor = editor }

    func editorOpened() {
        guard !opened else { return }
        opened = true
        send(.editorOpened)
    }

    func toolOpened(_ id: String) { send(.toolOpened, toolId: id.lowercased()) }
    func toolApplied(_ id: String) { send(.toolApplied, toolId: id.lowercased()) }

    /// 저장 상태가 [old]에서 [new]로 바뀌었다.
    func exportChanged(from old: ExportUI?, to new: ExportUI?) {
        switch (old, new) {
        case (nil, .running?):
            exportStart = Date()
            send(.exportStarted)
        case (.running?, .failed(let error)?), (.cancelling?, .failed(let error)?):
            send(.exportFailed, errorCode: error.code, durationMs: elapsed())
            exportStart = nil
        case (.running?, nil), (.cancelling?, nil):
            send(.exportCancelled, durationMs: elapsed())
            exportStart = nil
        default:
            break
        }
    }

    /// 편집기가 끝났다. 저장 성공이면 `exportFinished`, 닫았으면 바꾼 편집 유무에 따라 닫기 이벤트를 보낸다.
    func finished(_ result: FrameKitResult, dirty: Bool) {
        switch result {
        case .success(_, let outputs):
            if exportStart != nil { send(.exportFinished, durationMs: elapsed(), outputCount: outputs.count) }
            exportStart = nil
        case .cancelled:
            send(dirty ? .editsDiscarded : .editorCancelled)
        case .failure:
            break
        }
    }

    private func elapsed() -> Int64? {
        exportStart.map { Int64((Date().timeIntervalSince($0) * 1000).rounded()) }
    }

    private func send(_ kind: FrameKitEvent.Kind, toolId: String? = nil, errorCode: EditorErrorCode? = nil, durationMs: Int64? = nil,
                      outputCount: Int? = nil) {
        guard let handler = FrameKitEvents.handler else { return }
        handler(FrameKitEvent(kind: kind, editor: editor, sessionId: sessionId, toolId: toolId, errorCode: errorCode,
                              durationMs: durationMs, outputCount: outputCount))
    }
}
