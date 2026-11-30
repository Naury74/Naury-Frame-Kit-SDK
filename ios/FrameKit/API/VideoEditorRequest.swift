import Foundation

/// 영상 편집 도구.
public enum VideoTool: String, Sendable, CaseIterable {
    /// 클립 구간 고르기. 타임라인 손잡이로도 할 수 있다.
    case trim
    case crop
    case rotate
    /// 결과 화면 비율과 맞추기·채우기.
    case canvas
    case adjust
    case filter
    /// 0.25~4배.
    case speed
    /// 원본 소리 볼륨·음소거, 음악·녹음 추가.
    case audio
    case text
    case sticker
    /// 시간 범위가 있는 모자이크·흐림(사각형·원).
    case privacy
    case watermark
    /// 클립 경계 전환(검은색·흰색으로 사라졌다 나타나기). 타임라인의 클립 경계 표시를 눌러 고른다. 도구 줄에는 없다.
    case transition
    /// 재생 위치의 프레임을 사진으로 저장하거나 정지 화면으로 넣는다.
    case frame

    public static let defaults: [VideoTool] = allCases

    /// 적용·취소가 있는 도구.
    var isDraft: Bool { [.trim, .crop, .rotate, .speed, .text, .watermark].contains(self) }
    var isGeometry: Bool { self == .crop || self == .rotate }
}

/// 저장 화면에서 고르는 저장 선택지. 고른 값이 `VideoExportConfig`의 `maxShortSide`·`quality`·`codec`을 대신한다.
public struct VideoSaveOptions: Sendable, Hashable {
    /// 짧은 변 상한 선택지(px), 각 144...2160, 비어 있으면 안 된다. 호스트 `maxShortSide`나 편집 결과보다 큰 값은 같은 크기끼리 하나로 합친다.
    public var resolutions: [Int]
    /// 화질 선택지. 비어 있으면 안 된다.
    public var qualities: [VideoQuality]
    /// `true`이고 기기에 HEVC 인코더가 있으면 HEVC 켜기가 보인다.
    public var allowHEVC: Bool

    public init(resolutions: [Int] = [480, 720, 1080], qualities: [VideoQuality] = VideoQuality.allCases, allowHEVC: Bool = true) {
        self.resolutions = resolutions
        self.qualities = qualities
        self.allowHEVC = allowHEVC
    }
}

/// 영상 편집기 동작 설정. 시간은 초 단위다.
public struct VideoEditorConfig: Sendable, Hashable {
    public var enabledTools: [VideoTool]
    public var allowUndo: Bool
    public var allowRedo: Bool
    /// 자르기·속도 뒤 클립 하나의 최소 길이(초), 0.1 이상. 이보다 짧은 원본은 열지 않는다.
    public var minClipDuration: TimeInterval
    /// 결과 전체 최대 길이(초), `minClipDuration`...3600. 더 긴 원본은 앞부분만 쓴다.
    public var maxTimelineDuration: TimeInterval
    /// 클립 수 상한, 1...20. 1이면 클립 추가·나누기가 숨는다.
    public var maxClipCount: Int
    public var watermark: WatermarkConfig?
    /// 저장 전에 해상도·화질을 고르는 화면. `nil`이면 저장을 누르면 바로 저장한다.
    public var saveOptions: VideoSaveOptions?
    /// 프레임 도구로 사진을 저장할 수 있는 수, 0...20. 0이면 사진 저장이 숨는다.
    public var maxFrameGrabs: Int
    /// 자르기 비율·원 안내선·최소 크기 제약. 클립마다 따로 지키며, 최소 크기는 각 클립의 자른 영역(원본 px)이다.
    /// 처음 영상이 최소 크기를 채우지 못하면 `sourceTooSmall`로 끝나고, 나중에 붙이는 영상은 붙이지 않고 알린다.
    /// `export.maxShortSide`가 최소 너비·높이 중 큰 값보다 작으면 검증에 실패한다.
    public var crop: CropConfig

    public static let maxClips = 20
    public static let maxFrameGrabsLimit = 20

    public init(enabledTools: [VideoTool] = VideoTool.defaults, allowUndo: Bool = true, allowRedo: Bool = true,
                minClipDuration: TimeInterval = 1, maxTimelineDuration: TimeInterval = 600, maxClipCount: Int = 10,
                watermark: WatermarkConfig? = nil) {
        self.init(enabledTools: enabledTools, allowUndo: allowUndo, allowRedo: allowRedo, minClipDuration: minClipDuration,
                  maxTimelineDuration: maxTimelineDuration, maxClipCount: maxClipCount, watermark: watermark, saveOptions: nil, maxFrameGrabs: 10)
    }

    public init(enabledTools: [VideoTool] = VideoTool.defaults, allowUndo: Bool = true, allowRedo: Bool = true,
                minClipDuration: TimeInterval = 1, maxTimelineDuration: TimeInterval = 600, maxClipCount: Int = 10,
                watermark: WatermarkConfig? = nil, saveOptions: VideoSaveOptions? = nil, maxFrameGrabs: Int = 10) {
        self.init(enabledTools: enabledTools, allowUndo: allowUndo, allowRedo: allowRedo, minClipDuration: minClipDuration,
                  maxTimelineDuration: maxTimelineDuration, maxClipCount: maxClipCount, watermark: watermark, saveOptions: saveOptions,
                  maxFrameGrabs: maxFrameGrabs, crop: CropConfig())
    }

    public init(enabledTools: [VideoTool] = VideoTool.defaults, allowUndo: Bool = true, allowRedo: Bool = true,
                minClipDuration: TimeInterval = 1, maxTimelineDuration: TimeInterval = 600, maxClipCount: Int = 10,
                watermark: WatermarkConfig? = nil, saveOptions: VideoSaveOptions? = nil, maxFrameGrabs: Int = 10, crop: CropConfig = CropConfig()) {
        self.enabledTools = enabledTools
        self.allowUndo = allowUndo
        self.allowRedo = allowRedo
        self.minClipDuration = minClipDuration
        self.maxTimelineDuration = maxTimelineDuration
        self.maxClipCount = maxClipCount
        self.watermark = watermark
        self.saveOptions = saveOptions
        self.maxFrameGrabs = maxFrameGrabs
        self.crop = crop
    }
}

/// 영상 저장 화질. 화소·프레임당 비트 수로 비트레이트를 정한다(H.264 기준 0.05·0.09·0.14, HEVC는 그 0.6배).
public enum VideoQuality: String, Sendable, CaseIterable {
    /// 작은 파일.
    case low
    /// 크기와 화질의 균형.
    case standard
    /// 높은 화질. 기본값.
    case high
}

/// 영상 저장 코덱.
public enum VideoCodec: String, Sendable, CaseIterable {
    /// H.264(AVC). 모든 기기에서 만들고 재생할 수 있다.
    case h264
    /// H.265(HEVC). 같은 화질에서 파일이 작다. 인코더가 없는 기기에서는 H.264로 저장하고 `codecFallback` 경고를 붙인다.
    case hevc
}

/// 영상 저장 설정. 결과는 H.264(또는 HEVC) + AAC MP4(SDR)다.
public struct VideoExportConfig: Sendable, Hashable {
    /// 짧은 변 상한(px), 144...2160. 원본보다 키우지 않는다. 긴 변은 4096을 넘지 않는다.
    public var maxShortSide: Int
    /// 초당 프레임 상한, 1...60. 넘으면 프레임을 줄이고 `frameRateReduced` 경고를 붙인다.
    public var maxFrameRate: Int
    /// 화질. 기본 `.high`.
    public var quality: VideoQuality
    /// 코덱. 기본 `.h264`.
    public var codec: VideoCodec
    /// 영상 비트레이트 상한(bps), 100 000 이상. `nil`이면 화질대로.
    public var maxVideoBitrate: Int64?
    /// 결과 파일 크기 상한(바이트), 100 000 이상. 넘을 것 같으면 비트레이트를 낮추고 `qualityReducedForSize` 경고를 붙인다.
    /// 낮은 화질로도 넘으면 `unsupportedOperation`으로 실패한다(편집기에서는 안내만 보이고 편집을 이어 간다).
    public var maxFileSize: Int64?

    public init(maxShortSide: Int = 1080, maxFrameRate: Int = 30) {
        self.init(maxShortSide: maxShortSide, maxFrameRate: maxFrameRate, quality: .high, codec: .h264, maxVideoBitrate: nil, maxFileSize: nil)
    }

    public init(maxShortSide: Int = 1080, maxFrameRate: Int = 30, quality: VideoQuality = .high, codec: VideoCodec = .h264,
                maxVideoBitrate: Int64? = nil, maxFileSize: Int64? = nil) {
        self.maxShortSide = maxShortSide
        self.maxFrameRate = maxFrameRate
        self.quality = quality
        self.codec = codec
        self.maxVideoBitrate = maxVideoBitrate
        self.maxFileSize = maxFileSize
    }

    /// 이전 판과 같은 저장(높은 화질·H.264·상한 없음)이면 `true`.
    var isLegacyDefault: Bool { quality == .high && codec == .h264 && maxVideoBitrate == nil && maxFileSize == nil }
}

/// 영상 편집기 요청. `input`은 `.pick`·`.pickMultiple`(영상만 보임), `.file`·`.files`, `.capture`(영상 촬영)를 쓴다.
/// `.capture`는 Info.plist에 `NSCameraUsageDescription`과 `NSMicrophoneUsageDescription`이 모두 있어야 하고, 없으면 `invalidConfiguration`.
public struct VideoEditorRequest: Sendable, Hashable {
    public var input: EditorInput
    public var config: VideoEditorConfig
    public var export: VideoExportConfig
    public var ui: EditorUIConfig
    public var catalog: EditorCatalog
    /// 결과 파일을 둘 곳.
    public var output: OutputTarget
    /// 앞서 받은 편집 내용으로 다시 연다. `input`은 처음과 같은 원본을 같은 순서로 넘기는 `.file`·`.files`여야 한다.
    public var project: EditedProject?

    public init(input: EditorInput, config: VideoEditorConfig = VideoEditorConfig(), export: VideoExportConfig = VideoExportConfig(),
                ui: EditorUIConfig = EditorUIConfig(), catalog: EditorCatalog = EditorCatalog(), output: OutputTarget = .appFile,
                project: EditedProject? = nil) {
        self.input = input
        self.config = config
        self.export = export
        self.ui = ui
        self.catalog = catalog
        self.output = output
        self.project = project
    }

    /// 설정 오류 목록. 비어 있으면 열 수 있다.
    public func validate() -> [ConfigurationIssue] {
        var issues: [ConfigurationIssue] = []
        switch input {
        case .data: issues.append(.init(path: "input", reason: .invalidValue))
        case .pickMultiple(let max) where !(1...FrameKitRequest.maxPickItems).contains(max): issues.append(.init(path: "input", reason: .outOfRange))
        case .files(let urls) where urls.isEmpty || urls.contains(where: { !$0.isFileURL }):
            issues.append(.init(path: "input", reason: .invalidValue))
        case .file(let url) where !url.isFileURL: issues.append(.init(path: "input", reason: .invalidValue))
        default: break
        }
        if config.allowRedo && !config.allowUndo { issues.append(.init(path: "config.allowRedo", reason: .requiresOther)) }
        if !(config.minClipDuration >= 0.1) { issues.append(.init(path: "config.minClipDuration", reason: .outOfRange)) }
        if !(config.minClipDuration...3600).contains(config.maxTimelineDuration) {
            issues.append(.init(path: "config.maxTimelineDuration", reason: .outOfRange))
        }
        if !(1...VideoEditorConfig.maxClips).contains(config.maxClipCount) { issues.append(.init(path: "config.maxClipCount", reason: .outOfRange)) }
        if let watermark = config.watermark { issues += watermark.issues(path: "config.watermark") }
        if !(0...VideoEditorConfig.maxFrameGrabsLimit).contains(config.maxFrameGrabs) {
            issues.append(.init(path: "config.maxFrameGrabs", reason: .outOfRange))
        }
        if let options = config.saveOptions {
            if options.resolutions.isEmpty { issues.append(.init(path: "config.saveOptions.resolutions", reason: .invalidValue)) }
            if options.resolutions.contains(where: { !(144...2160).contains($0) }) {
                issues.append(.init(path: "config.saveOptions.resolutions", reason: .outOfRange))
            }
            if options.qualities.isEmpty { issues.append(.init(path: "config.saveOptions.qualities", reason: .invalidValue)) }
        }
        if !(144...2160).contains(export.maxShortSide) { issues.append(.init(path: "export.maxShortSide", reason: .outOfRange)) }
        issues += config.crop.issues(path: "config.crop")
        // 저장할 때 짧은 변 상한으로 줄이면 최소 자르기 크기를 지킬 수 없다.
        if config.crop.hasMinimumSize && export.maxShortSide < max(config.crop.minWidthPx, config.crop.minHeightPx) {
            issues.append(.init(path: "config.crop.minWidthPx", reason: .requiresOther))
        }
        if !(1...60).contains(export.maxFrameRate) { issues.append(.init(path: "export.maxFrameRate", reason: .outOfRange)) }
        if let bitrate = export.maxVideoBitrate, bitrate < VideoBitrateMath.minVideoBitrate {
            issues.append(.init(path: "export.maxVideoBitrate", reason: .outOfRange))
        }
        if let size = export.maxFileSize, size < 100_000 { issues.append(.init(path: "export.maxFileSize", reason: .outOfRange)) }
        issues += ui.issues(catalog: catalog)
        issues += catalog.issues()
        issues += output.issues(path: "output", mediaTypes: [.video])
        if let project { issues += project.issues(input: input, mediaType: .video) }
        return issues
    }
}
