import Foundation

/// 사진 편집기 요청.
public struct ImageEditorRequest: Sendable, Hashable {
    public var input: EditorInput
    public var config: ImageEditorConfig
    public var export: ImageExportConfig
    public var ui: EditorUIConfig
    public var catalog: EditorCatalog
    /// 결과 파일을 둘 곳.
    public var output: OutputTarget
    /// 앞서 받은 편집 내용으로 다시 연다. `input`은 처음과 같은 원본을 같은 순서로 넘기는 `.file`·`.files`여야 한다.
    public var project: EditedProject?

    public init(
        input: EditorInput,
        config: ImageEditorConfig = ImageEditorConfig(),
        export: ImageExportConfig = ImageExportConfig(),
        ui: EditorUIConfig = EditorUIConfig(),
        catalog: EditorCatalog = EditorCatalog(),
        output: OutputTarget = .appFile,
        project: EditedProject? = nil
    ) {
        self.input = input
        self.config = config
        self.export = export
        self.ui = ui
        self.catalog = catalog
        self.output = output
        self.project = project
    }

    /// 설정 오류 목록. 비어 있으면 편집기를 열 수 있다. 오류가 있으면 편집기는 `invalidConfiguration`으로 끝난다.
    public func validate() -> [ConfigurationIssue] {
        var issues: [ConfigurationIssue] = []
        if case .file(let url) = input, !url.isFileURL { issues.append(.init(path: "input", reason: .invalidValue)) }
        if case .data(let data) = input, data.isEmpty { issues.append(.init(path: "input", reason: .invalidValue)) }
        if !(1...ImageEditorConfig.maxImages).contains(config.maxImageCount) {
            issues.append(.init(path: "config.maxImageCount", reason: .outOfRange))
        }
        if case .pickMultiple(let max) = input, !(1...FrameKitRequest.maxPickItems).contains(max) {
            issues.append(.init(path: "input", reason: .outOfRange))
        }
        if case .files(let urls) = input, urls.isEmpty || urls.contains(where: { !$0.isFileURL }) {
            issues.append(.init(path: "input", reason: .invalidValue))
        }
        if !(0...50).contains(export.pdf.marginMm) { issues.append(.init(path: "export.pdf.marginMm", reason: .outOfRange)) }
        if !(72...600).contains(export.pdf.dpi) { issues.append(.init(path: "export.pdf.dpi", reason: .outOfRange)) }
        if config.allowRedo && !config.allowUndo { issues.append(.init(path: "config.allowRedo", reason: .requiresOther)) }
        if let watermark = config.watermark { issues += watermark.issues(path: "config.watermark") }
        if let tool = config.initialTool, !config.enabledTools.contains(tool) || (tool == .watermark && config.watermark?.locked == true) {
            issues.append(.init(path: "config.initialTool", reason: .invalidValue))
        }
        issues += config.crop.issues(path: "config.crop")
        issues += config.toolOptions.issues(path: "config.toolOptions")
        // 저장 크기 한도가 최소 자르기 크기보다 작으면 그 크기를 지킬 수 없다.
        let crop = config.crop
        if crop.hasMinimumSize && ((export.maxWidth.map { $0 < crop.minWidthPx } ?? false) || (export.maxHeight.map { $0 < crop.minHeightPx } ?? false)
            || export.maxOutputPixels < crop.minWidthPx * crop.minHeightPx) {
            issues.append(.init(path: "config.crop.minWidthPx", reason: .requiresOther))
        }
        issues += catalog.issues()
        if !(0...100).contains(export.quality) { issues.append(.init(path: "export.quality", reason: .outOfRange)) }
        if let w = export.maxWidth, w <= 0 { issues.append(.init(path: "export.maxWidth", reason: .outOfRange)) }
        if let h = export.maxHeight, h <= 0 { issues.append(.init(path: "export.maxHeight", reason: .outOfRange)) }
        if !(1...ImageExportConfig.maxPixelsLimit).contains(export.maxOutputPixels) {
            issues.append(.init(path: "export.maxOutputPixels", reason: .outOfRange))
        }
        issues += ui.issues(catalog: catalog)
        issues += output.issues(path: "output", mediaTypes: [export.format == .pdf ? .document : .image])
        if let project { issues += project.issues(input: input, mediaType: .image) }
        return issues
    }
}

/// 잘못된 설정 하나.
public struct ConfigurationIssue: Sendable, Hashable, CustomStringConvertible {
    public enum Reason: String, Sendable {
        case outOfRange
        case invalidValue
        /// 함께 켜야 하는 다른 설정이 꺼져 있다.
        case requiresOther
    }

    /// 문제 항목 경로. 예: `export.quality`.
    public let path: String
    public let reason: Reason

    public var description: String { "\(path): \(reason.rawValue)" }
}
