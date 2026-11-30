import Foundation

/// 사진 편집 도구.
public enum ImageTool: String, Sendable, CaseIterable {
    /// 자유·비율 고정 자르기.
    case crop
    /// 90° 회전, 좌우·상하 반전, 수평 맞추기(±45°).
    case rotate
    /// 피사체만 남기고 배경을 지운다(기기 안 처리). 이 기기가 지원하지 않으면 도구 목록에서 빠진다.
    case cutout
    /// 12가지 보정.
    case adjust
    /// 필터와 강도.
    case filter
    /// 글자 넣기.
    case text
    /// 이모지와 호스트 스티커.
    case sticker
    /// 펜·마커·형광펜·지우개·도형.
    case draw
    /// 모자이크·흐림으로 가리기.
    case privacy
    /// 워터마크. 호스트 워터마크가 `locked`면 보이지 않는다.
    case watermark
    /// 틀. 사진을 자르지 않고 고른 비율(원본·1:1·4:5·9:16·16:9)의 바탕에 맞춰 넣고, 둘레를 색이나 흐린 사진으로 채운다.
    /// 저장 크기는 바탕 크기가 된다.
    case canvas

    /// 기본 도구 순서.
    public static let defaults: [ImageTool] = [.crop, .rotate, .cutout, .adjust, .filter, .canvas, .text, .sticker, .draw, .privacy, .watermark]

    /// 적용·취소가 있는 도구. 저장 전에 적용해야 한다.
    var isDraft: Bool { self == .crop || self == .rotate || self == .text || self == .watermark || self == .canvas }
}

/// 사진 편집기 동작 설정.
public struct ImageEditorConfig: Sendable, Hashable {
    /// 보여 줄 도구와 순서. 비우면 미리 보기와 저장만 된다. 중복은 무시한다.
    public var enabledTools: [ImageTool]
    /// 실행 취소 단추를 보인다.
    public var allowUndo: Bool
    /// 다시 실행 단추를 보인다. `allowUndo`가 `true`여야 한다.
    public var allowRedo: Bool
    /// 호스트가 정하는 워터마크. `nil`이면 사용자가 워터마크 도구로 직접 넣는다. 여러 장이면 모든 장에 같게 들어간다.
    public var watermark: WatermarkConfig?
    /// 한 번에 편집할 수 있는 사진 수, 1...100. 여러 장 입력과 '사진 추가'를 제한한다.
    public var maxImageCount: Int
    /// 사진을 연 뒤 바로 열 도구. `enabledTools`에 있어야 하고 잠긴 워터마크는 고를 수 없다.
    /// 기기에서 쓸 수 없는 배경 제거면 열지 않는다. 여러 장이면 첫 사진에서 한 번만 연다.
    public var initialTool: ImageTool?
    /// 자르기 비율·원 안내선·최소 크기 제약.
    public var crop: CropConfig
    /// 텍스트 길이, 텍스트·스티커·도형 수, 텍스트·그리기 색 견본.
    public var toolOptions: ToolOptions

    public static let maxImages = 100

    public init(enabledTools: [ImageTool] = ImageTool.defaults, allowUndo: Bool = true, allowRedo: Bool = true,
                watermark: WatermarkConfig? = nil, maxImageCount: Int = 20, initialTool: ImageTool? = nil,
                crop: CropConfig = CropConfig(), toolOptions: ToolOptions = ToolOptions()) {
        self.enabledTools = enabledTools
        self.allowUndo = allowUndo
        self.allowRedo = allowRedo
        self.watermark = watermark
        self.maxImageCount = maxImageCount
        self.initialTool = initialTool
        self.crop = crop
        self.toolOptions = toolOptions
    }
}

/// 자르기 비율.
public enum CropAspect: Sendable, Hashable {
    /// 제약 없음. 목록에 있으면 '직접 입력'도 보인다.
    case free
    /// 90° 회전 뒤, 수평 맞추기 전 원본 비율.
    case original
    /// 고정 가로:세로. 두 값 모두 1...9999.
    case fixed(Int, Int)

    /// 기본 비율 칩 순서.
    public static let presets: [CropAspect] = [.free, .original, .fixed(1, 1), .fixed(4, 3), .fixed(3, 4), .fixed(16, 9), .fixed(9, 16), .fixed(3, 2), .fixed(2, 3)]
}

/// 자르기 제약. 프로필 사진처럼 결과 모양이 정해진 흐름에 쓴다.
///
/// `aspects`에 `.free`가 없으면 결과는 늘 목록의 비율이다. 사진을 열 때 첫 비율의 가장 큰 가운데 자르기로 시작한다
/// (원본 비율이 목록에 있으면 그대로 둔다).
public struct CropConfig: Sendable, Hashable {
    /// 칩에 보일 비율, 순서대로. 1...16개, 중복 불가. 하나뿐이면 칩 줄을 숨긴다.
    public var aspects: [CropAspect]
    /// 자르기 틀 안에 원 안내선을 그린다. 결과는 사각형 그대로이고 원으로 오리는 것은 호스트가 한다. `aspects`가 1:1 하나여야 한다.
    public var circleGuide: Bool
    /// 자르기 영역 최소 너비(원본 px), 0...16384. 원본이 채우지 못하면 `sourceTooSmall`로 끝난다.
    public var minWidthPx: Int
    /// 자르기 영역 최소 높이(원본 px), 0...16384.
    public var minHeightPx: Int

    public init(aspects: [CropAspect] = CropAspect.presets, circleGuide: Bool = false, minWidthPx: Int = 0, minHeightPx: Int = 0) {
        self.aspects = aspects
        self.circleGuide = circleGuide
        self.minWidthPx = minWidthPx
        self.minHeightPx = minHeightPx
    }

    static let maxAspects = 16
    static let maxAspectSide = 9999
    static let maxMinSide = 16384

    var allowsFree: Bool { aspects.contains(.free) }
    var hasMinimumSize: Bool { minWidthPx > 0 || minHeightPx > 0 }

    func issues(path: String) -> [ConfigurationIssue] {
        var issues: [ConfigurationIssue] = []
        if !(1...Self.maxAspects).contains(aspects.count) || Set(aspects).count != aspects.count {
            issues.append(.init(path: "\(path).aspects", reason: .outOfRange))
        }
        for aspect in aspects {
            if case .fixed(let w, let h) = aspect, !(1...Self.maxAspectSide).contains(w) || !(1...Self.maxAspectSide).contains(h) {
                issues.append(.init(path: "\(path).aspects", reason: .outOfRange))
                break
            }
        }
        if circleGuide {
            var square = false
            if aspects.count == 1, case .fixed(let w, let h) = aspects[0] { square = w == h }
            if !square { issues.append(.init(path: "\(path).circleGuide", reason: .requiresOther)) }
        }
        if !(0...Self.maxMinSide).contains(minWidthPx) { issues.append(.init(path: "\(path).minWidthPx", reason: .outOfRange)) }
        if !(0...Self.maxMinSide).contains(minHeightPx) { issues.append(.init(path: "\(path).minHeightPx", reason: .outOfRange)) }
        return issues
    }
}

/// 도구별 한도와 기본값. `nil`이면 SDK 기본 동작이다.
public struct ToolOptions: Sendable, Hashable {
    /// 텍스트 하나의 최대 글자 수, 1...2000. 넘게 입력하면 잘린다.
    public var maxTextLength: Int?
    /// 사진 한 장의 텍스트·스티커·도형 수 합, 1...200. 다 차면 새로 넣지 않고 알린다. 그리기 획·가리기는 세지 않는다.
    public var maxOverlayCount: Int?
    /// 텍스트·그리기 색 견본(0xAARRGGBB, 알파는 무시), 1...24개, 중복 불가. 새 텍스트와 펜은 첫 색으로 시작한다.
    public var colorSwatches: [UInt32]?

    public init(maxTextLength: Int? = nil, maxOverlayCount: Int? = nil, colorSwatches: [UInt32]? = nil) {
        self.maxTextLength = maxTextLength
        self.maxOverlayCount = maxOverlayCount
        self.colorSwatches = colorSwatches
    }

    static let maxTextLimit = 2000
    static let maxOverlayLimit = 200
    static let maxSwatches = 24

    /// 불투명하게 바꾼 견본. 없으면 `nil`.
    var opaqueSwatches: [UInt32]? { colorSwatches?.map { $0 | 0xFF00_0000 } }

    func issues(path: String) -> [ConfigurationIssue] {
        var issues: [ConfigurationIssue] = []
        if let maxTextLength, !(1...Self.maxTextLimit).contains(maxTextLength) { issues.append(.init(path: "\(path).maxTextLength", reason: .outOfRange)) }
        if let maxOverlayCount, !(1...Self.maxOverlayLimit).contains(maxOverlayCount) {
            issues.append(.init(path: "\(path).maxOverlayCount", reason: .outOfRange))
        }
        if let swatches = opaqueSwatches, !(1...Self.maxSwatches).contains(swatches.count) || Set(swatches).count != swatches.count {
            issues.append(.init(path: "\(path).colorSwatches", reason: .outOfRange))
        }
        return issues
    }
}

/// 워터마크 무늬.
public enum WatermarkStyle: String, Sendable, CaseIterable {
    /// 한 곳에 하나.
    case single
    /// 기울여 반복.
    case tile
    /// 대각선으로 크게.
    case diagonal
    /// 위나 아래 띠.
    case band
}

/// 워터마크 위치. `band`는 위·아래만 쓴다.
public enum WatermarkAnchor: String, Sendable, CaseIterable {
    case topStart, topCenter, topEnd, centerStart, center, centerEnd, bottomStart, bottomCenter, bottomEnd
}

/// 호스트가 정하는 워터마크.
public struct WatermarkConfig: Sendable, Hashable {
    /// 한 줄, 1...60자. 비우면 사용자가 입력한다.
    public var text: String
    public var style: WatermarkStyle
    public var anchor: WatermarkAnchor
    /// 짧은 변 대비 글자 크기, 0.015...0.2.
    public var sizeRatio: Double
    /// 0.05...1.
    public var opacity: Double
    /// 글자색(0xAARRGGBB).
    public var colorARGB: UInt32
    /// 반복 무늬의 기울기(도), -90...90.
    public var rotationDegrees: Double
    /// 반복 무늬의 촘촘함, 0.5...2.
    public var density: Double
    /// 글자 뒤 상자.
    public var background: Bool
    /// 편집기를 열 때 바로 넣는다.
    public var applyOnOpen: Bool
    /// 사용자가 바꾸거나 지울 수 없다. `applyOnOpen`이 `true`이고 `text`가 있어야 한다.
    public var locked: Bool
    /// 워터마크 도구에서 고를 수 있는 문구, 최대 8개.
    public var suggestions: [String]

    public init(
        text: String = "",
        style: WatermarkStyle = .single,
        anchor: WatermarkAnchor = .bottomEnd,
        sizeRatio: Double = 0.04,
        opacity: Double = 0.7,
        colorARGB: UInt32 = 0xFFFF_FFFF,
        rotationDegrees: Double = -30,
        density: Double = 1,
        background: Bool = false,
        applyOnOpen: Bool = false,
        locked: Bool = false,
        suggestions: [String] = []
    ) {
        self.text = text
        self.style = style
        self.anchor = anchor
        self.sizeRatio = sizeRatio
        self.opacity = opacity
        self.colorARGB = colorARGB
        self.rotationDegrees = rotationDegrees
        self.density = density
        self.background = background
        self.applyOnOpen = applyOnOpen
        self.locked = locked
        self.suggestions = suggestions
    }

    static let maxSuggestions = 8

    var spec: WatermarkSpec {
        WatermarkSpec(text: text.replacingOccurrences(of: "\n", with: " ").trimmingCharacters(in: .whitespaces),
                      pattern: WatermarkPattern(rawValue: style.rawValue) ?? .single,
                      position: WatermarkPosition(rawValue: anchor.rawValue) ?? .bottomEnd,
                      sizeRatio: sizeRatio, opacity: opacity, color: colorARGB, rotationDegrees: rotationDegrees,
                      density: density, shadow: true, background: background)
    }

    func issues(path: String) -> [ConfigurationIssue] {
        var issues: [ConfigurationIssue] = []
        if text.count > WatermarkSpec.maxTextLength || text.contains("\n") { issues.append(.init(path: "\(path).text", reason: .invalidValue)) }
        if !(0.015...0.2).contains(sizeRatio) { issues.append(.init(path: "\(path).sizeRatio", reason: .outOfRange)) }
        if !(0.05...1).contains(opacity) { issues.append(.init(path: "\(path).opacity", reason: .outOfRange)) }
        if !(-90...90).contains(rotationDegrees) { issues.append(.init(path: "\(path).rotationDegrees", reason: .outOfRange)) }
        if !(0.5...2).contains(density) { issues.append(.init(path: "\(path).density", reason: .outOfRange)) }
        if suggestions.count > Self.maxSuggestions { issues.append(.init(path: "\(path).suggestions", reason: .outOfRange)) }
        if suggestions.contains(where: { $0.trimmingCharacters(in: .whitespaces).isEmpty || $0.count > WatermarkSpec.maxTextLength || $0.contains("\n") }) {
            issues.append(.init(path: "\(path).suggestions", reason: .invalidValue))
        }
        if applyOnOpen && text.trimmingCharacters(in: .whitespaces).isEmpty { issues.append(.init(path: "\(path).text", reason: .requiresOther)) }
        if locked && (!applyOnOpen || text.trimmingCharacters(in: .whitespaces).isEmpty) {
            issues.append(.init(path: "\(path).locked", reason: .requiresOther))
        }
        return issues
    }
}

/// 저장 형식.
public enum ImageFormat: String, Sendable, CaseIterable {
    /// 투명 영역은 `ImageExportConfig.jpegBackground`로 채운다.
    case jpeg
    /// 무손실, 투명 유지. `quality`는 무시한다.
    case png
    /// HEIC(HEVC). 투명 유지.
    case heic
    /// PDF. 쪽마다 JPEG(`quality`)로 넣는다. 설정은 `ImageExportConfig.pdf`.
    case pdf

    public var mimeType: String {
        switch self {
        case .jpeg: "image/jpeg"
        case .png: "image/png"
        case .heic: "image/heic"
        case .pdf: "application/pdf"
        }
    }

    public var fileExtension: String {
        switch self {
        case .jpeg: "jpg"
        case .png: "png"
        case .heic: "heic"
        case .pdf: "pdf"
        }
    }

    var supportsAlpha: Bool { self == .png || self == .heic }
}

/// 원본 메타데이터를 얼마나 옮길지. JPEG·HEIC에만 쓴다. 방향은 항상 '정상'으로, 크기는 결과 크기로 쓰고 원본 썸네일은 버린다.
public enum MetadataPolicy: String, Sendable {
    /// 촬영 시각과 카메라 설정만 옮긴다.
    case safe
    /// 원본 메타데이터를 쓰지 않는다.
    case none
    /// `safe`에 위치(GPS)·일련번호·저작권·렌즈 정보를 더한다.
    case all
}

/// 저장 설정.
public struct ImageExportConfig: Sendable, Hashable {
    public var format: ImageFormat
    /// 0...100. PNG는 무시한다.
    public var quality: Int
    /// 결과 너비 상한(px). `nil`이면 제한 없음. 양수여야 한다.
    public var maxWidth: Int?
    /// 결과 높이 상한(px). `nil`이면 제한 없음. 양수여야 한다.
    public var maxHeight: Int?
    /// 결과 픽셀 수 상한. 1...100,000,000. 자른 크기보다 키우지 않는다.
    public var maxOutputPixels: Int
    public var metadataPolicy: MetadataPolicy
    /// JPEG의 투명 영역을 채울 색(0xAARRGGBB). 알파는 무시한다.
    public var jpegBackgroundARGB: UInt32
    public var pdf: PdfOptions

    public init(
        format: ImageFormat = .jpeg,
        quality: Int = 92,
        maxWidth: Int? = nil,
        maxHeight: Int? = nil,
        maxOutputPixels: Int = 16_000_000,
        metadataPolicy: MetadataPolicy = .safe,
        jpegBackgroundARGB: UInt32 = 0xFF00_0000,
        pdf: PdfOptions = PdfOptions()
    ) {
        self.format = format
        self.quality = quality
        self.maxWidth = maxWidth
        self.maxHeight = maxHeight
        self.maxOutputPixels = maxOutputPixels
        self.metadataPolicy = metadataPolicy
        self.jpegBackgroundARGB = jpegBackgroundARGB
        self.pdf = pdf
    }

    static let maxPixelsLimit = 100_000_000
}

/// PDF 쪽 크기.
public enum PdfPageSizeOption: String, Sendable, CaseIterable {
    /// 쪽을 사진 크기에 맞춘다.
    case fitImage
    case a4, a5, letter, legal
}

/// PDF 쪽 방향. `auto`는 사진이 가로로 길면 가로 쪽을 쓴다.
public enum PdfOrientationOption: String, Sendable, CaseIterable { case auto, portrait, landscape }

/// PDF 저장 설정.
public struct PdfOptions: Sendable, Hashable {
    public var pageSize: PdfPageSizeOption
    public var orientation: PdfOrientationOption
    /// 네 변 여백(mm), 0...50.
    public var marginMm: Double
    /// 쪽 이미지 해상도, 72...600.
    public var dpi: Int
    /// 쪽 바탕색(0xAARRGGBB).
    public var backgroundARGB: UInt32
    /// `true`면 모든 장을 한 PDF로, `false`면 장마다 PDF 하나.
    public var combinePages: Bool
    /// 기기 안에서 글자를 인식해 보이지 않는 글자 레이어를 넣는다(검색·복사 가능).
    public var recognizeText: Bool

    public init(pageSize: PdfPageSizeOption = .a4, orientation: PdfOrientationOption = .auto, marginMm: Double = 10, dpi: Int = 200,
                backgroundARGB: UInt32 = 0xFFFF_FFFF, combinePages: Bool = true, recognizeText: Bool = true) {
        self.pageSize = pageSize
        self.orientation = orientation
        self.marginMm = marginMm
        self.dpi = dpi
        self.backgroundARGB = backgroundARGB
        self.combinePages = combinePages
        self.recognizeText = recognizeText
    }
}
