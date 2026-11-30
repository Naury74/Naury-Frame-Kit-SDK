import CoreText
import Foundation
import UIKit
internal import FrameKitCore

/// 호스트가 더하는 필터·스티커·글꼴·글자 스타일. 편집 결과에는 id만 남으므로 앱 버전이 바뀌어도 id를 유지한다.
public struct EditorCatalog: Sendable, Hashable {
    public var filters: [CustomFilter]
    public var stickers: [CustomSticker]
    public var fonts: [CustomFont]
    /// `false`면 기본 필터를 숨긴다. '원본'은 항상 남는다.
    public var showDefaultFilters: Bool
    /// `false`면 이모지를 숨긴다.
    public var showDefaultStickers: Bool
    /// `false`면 기본 글꼴 중 '기본'만 남긴다.
    public var showDefaultFonts: Bool
    /// 글자 도구 스타일 줄에 더할 호스트 프리셋. 기본 프리셋 뒤에 순서대로 놓인다. 최대 [maxTextStyles]개.
    public var textStyles: [CustomTextStyle]
    /// `false`면 기본 글자 스타일 프리셋을 숨긴다.
    public var showDefaultTextStyles: Bool

    public static let maxItems = 200
    public static let maxFonts = 20
    public static let maxTextStyles = 50

    public init(filters: [CustomFilter] = [], stickers: [CustomSticker] = [], fonts: [CustomFont] = [],
                showDefaultFilters: Bool = true, showDefaultStickers: Bool = true, showDefaultFonts: Bool = true,
                textStyles: [CustomTextStyle] = [], showDefaultTextStyles: Bool = true) {
        self.filters = filters
        self.stickers = stickers
        self.fonts = fonts
        self.showDefaultFilters = showDefaultFilters
        self.showDefaultStickers = showDefaultStickers
        self.showDefaultFonts = showDefaultFonts
        self.textStyles = textStyles
        self.showDefaultTextStyles = showDefaultTextStyles
    }

    /// 글자 도구 스타일 줄의 프리셋. 기본 글꼴을 숨겼으면 기본 프리셋의 글꼴은 '기본'으로 바꾼다.
    var textStylePresets: [TextStylePresetItem] {
        let builtIn: [TextStylePresetItem] = showDefaultTextStyles ? TextStylePresetItem.builtIn.map { preset in
            var preset = preset
            if !showDefaultFonts { preset.style.fontId = "sans" }
            return preset
        } : []
        return builtIn + textStyles.map { TextStylePresetItem(id: $0.id, style: $0.style, label: $0.label) }
    }

    static let builtInFonts = ["sans", "sans-bold", "serif", "serif-bold", "mono", "handwriting"]

    func issues() -> [ConfigurationIssue] {
        var issues: [ConfigurationIssue] = []
        // 영문 소문자·숫자·`_`·`.`·`-` 1~64자.
        func validId(_ id: String) -> Bool {
            (1...64).contains(id.count) && id.unicodeScalars.allSatisfy { ("a"..."z").contains($0) || ("0"..."9").contains($0) || "_.-".unicodeScalars.contains($0) }
        }
        func check(_ ids: [String], labels: [String], reserved: Set<String>, path: String, limit: Int) {
            if ids.count > limit { issues.append(.init(path: path, reason: .outOfRange)) }
            if Set(ids).count != ids.count { issues.append(.init(path: path, reason: .invalidValue)) }
            for (index, id) in ids.enumerated() where !validId(id) || reserved.contains(id) {
                issues.append(.init(path: "\(path)[\(index)].id", reason: .invalidValue))
            }
            for (index, label) in labels.enumerated() where label.trimmingCharacters(in: .whitespaces).isEmpty {
                issues.append(.init(path: "\(path)[\(index)].label", reason: .invalidValue))
            }
        }
        let builtInFilters = Set(FilterCatalog.shared.presets.map(\.id))
        check(filters.map(\.id), labels: filters.map(\.label), reserved: builtInFilters, path: "catalog.filters", limit: Self.maxItems)
        check(stickers.map(\.id), labels: stickers.map(\.label), reserved: [], path: "catalog.stickers", limit: Self.maxItems)
        check(fonts.map(\.id), labels: fonts.map(\.label), reserved: Set(Self.builtInFonts), path: "catalog.fonts", limit: Self.maxFonts)
        for (index, filter) in filters.enumerated() where !filter.isValid {
            issues.append(.init(path: "catalog.filters[\(index)]", reason: .outOfRange))
        }
        check(textStyles.map(\.id), labels: textStyles.map(\.label), reserved: Set(TextStylePresetItem.builtIn.map(\.id)),
              path: "catalog.textStyles", limit: Self.maxTextStyles)
        let fontIds = Set(Self.builtInFonts + fonts.map(\.id))
        for (index, style) in textStyles.enumerated() {
            if !fontIds.contains(style.fontId) { issues.append(.init(path: "catalog.textStyles[\(index)].fontId", reason: .invalidValue)) }
            if !style.isValid { issues.append(.init(path: "catalog.textStyles[\(index)]", reason: .outOfRange)) }
        }
        return issues
    }
}

/// 사용자 정의 필터. 값은 -1...1, 색조는 세 값(빨강·초록·파랑) 각 ±0.2, `fade`는 0...1.
public struct CustomFilter: Sendable, Hashable {
    public var id: String
    public var label: String
    public var temperature: Double
    public var tint: Double
    public var brightness: Double
    public var contrast: Double
    public var saturation: Double
    public var shadowTint: [Double]
    public var highlightTint: [Double]
    public var fade: Double
    /// 1 이상. 같은 id의 모양을 바꾸면 올린다.
    public var version: Int

    public init(id: String, label: String, temperature: Double = 0, tint: Double = 0, brightness: Double = 0, contrast: Double = 0,
                saturation: Double = 0, shadowTint: [Double] = [0, 0, 0], highlightTint: [Double] = [0, 0, 0], fade: Double = 0, version: Int = 1) {
        self.id = id
        self.label = label
        self.temperature = temperature
        self.tint = tint
        self.brightness = brightness
        self.contrast = contrast
        self.saturation = saturation
        self.shadowTint = shadowTint
        self.highlightTint = highlightTint
        self.fade = fade
        self.version = version
    }

    var isValid: Bool {
        let unit = [temperature, tint, brightness, contrast, saturation].allSatisfy { $0.isFinite && (-1...1).contains($0) }
        let tints = [shadowTint, highlightTint].allSatisfy { $0.count == 3 && $0.allSatisfy { $0.isFinite && (-0.2...0.2).contains($0) } }
        return unit && tints && (0...1).contains(fade) && version >= 1
    }

    var preset: FilterPreset {
        FilterPreset(id: id, version: Int32(version), grade: FilterGrade(
            temperature: temperature, tint: tint, brightness: brightness, contrast: contrast, saturation: saturation,
            shadowTint: RgbShift(red: shadowTint[0], green: shadowTint[1], blue: shadowTint[2]),
            highlightTint: RgbShift(red: highlightTint[0], green: highlightTint[1], blue: highlightTint[2]), fade: fade))
    }
}

/// 사용자 정의 글자 스타일 프리셋. 누르면 글꼴·색·정렬·자간·외곽선·그림자·배경이 한 번에 적용되고, 그 뒤에는 평소처럼 고칠 수 있다.
/// 글자 크기·줄바꿈 너비·행간은 바꾸지 않는다. 크기 값은 모두 캔버스 높이 대비 비율이다.
public struct CustomTextStyle: Sendable, Hashable {
    public enum Alignment: String, Sendable, Hashable, CaseIterable { case start, center, end }

    /// 외곽선. `widthRatio`는 0...[CustomTextStyle.maxDecorationRatio].
    public struct Outline: Sendable, Hashable {
        public var color: UInt32
        public var widthRatio: Double
        public init(color: UInt32, widthRatio: Double = 0.006) {
            self.color = color
            self.widthRatio = widthRatio
        }
    }

    /// 그림자. 거리·흐림은 각각 0...[CustomTextStyle.maxDecorationRatio](거리는 절댓값).
    public struct Shadow: Sendable, Hashable {
        public var color: UInt32
        public var offsetXRatio: Double
        public var offsetYRatio: Double
        public var blurRatio: Double
        public init(color: UInt32, offsetXRatio: Double = 0.002, offsetYRatio: Double = 0.003, blurRatio: Double = 0.006) {
            self.color = color
            self.offsetXRatio = offsetXRatio
            self.offsetYRatio = offsetYRatio
            self.blurRatio = blurRatio
        }
    }

    /// 글자 뒤 상자. 여백·모서리는 0...[CustomTextStyle.maxDecorationRatio].
    public struct Background: Sendable, Hashable {
        public var color: UInt32
        public var paddingRatio: Double
        public var cornerRatio: Double
        public init(color: UInt32, paddingRatio: Double = 0.008, cornerRatio: Double = 0.006) {
            self.color = color
            self.paddingRatio = paddingRatio
            self.cornerRatio = cornerRatio
        }
    }

    /// 꾸밈 크기 상한(캔버스 높이 대비).
    public static let maxDecorationRatio = 0.05

    /// 기본 프리셋(`classic`·`outline`·`label`·`caption`·`highlight`·`neon`·`elegant`·`mono`)과 겹치지 않는 id.
    public var id: String
    public var label: String
    /// 기본 글꼴이나 같은 목록의 [EditorCatalog.fonts] id.
    public var fontId: String
    /// ARGB.
    public var color: UInt32
    public var alignment: Alignment
    /// -0.1...0.5.
    public var letterSpacingEm: Double
    public var outline: Outline?
    public var shadow: Shadow?
    public var background: Background?

    public init(id: String, label: String, fontId: String = "sans", color: UInt32 = 0xFFFF_FFFF, alignment: Alignment = .center,
                letterSpacingEm: Double = 0, outline: Outline? = nil, shadow: Shadow? = nil, background: Background? = nil) {
        self.id = id
        self.label = label
        self.fontId = fontId
        self.color = color
        self.alignment = alignment
        self.letterSpacingEm = letterSpacingEm
        self.outline = outline
        self.shadow = shadow
        self.background = background
    }

    var isValid: Bool {
        let range = 0...Self.maxDecorationRatio
        let sizes = [outline?.widthRatio, shadow.map { abs($0.offsetXRatio) }, shadow.map { abs($0.offsetYRatio) }, shadow?.blurRatio,
                     background?.paddingRatio, background?.cornerRatio].compactMap { $0 }
        return sizes.allSatisfy { $0.isFinite && range.contains($0) } && letterSpacingEm.isFinite && (-0.1...0.5).contains(letterSpacingEm)
    }

    var style: TextStyle {
        var style = TextStyle()
        style.fontId = fontId
        style.color = color
        style.alignment = TextAlign(rawValue: alignment.rawValue) ?? .center
        style.letterSpacingEm = letterSpacingEm
        style.stroke = outline.map { TextStyle.Stroke(color: $0.color, widthRatio: $0.widthRatio) }
        style.shadow = shadow.map { TextStyle.Shadow(color: $0.color, offsetXRatio: $0.offsetXRatio, offsetYRatio: $0.offsetYRatio, blurRatio: $0.blurRatio) }
        style.background = background.map { TextStyle.Background(color: $0.color, paddingRatio: $0.paddingRatio, cornerRatio: $0.cornerRatio) }
        return style
    }
}

/// 사용자 정의 스티커. PNG·HEIC·JPEG 파일(앱 번들이나 앱 폴더). 긴 변 512px로 읽는다.
public struct CustomSticker: Sendable, Hashable {
    public var id: String
    public var label: String
    public var file: URL

    public init(id: String, label: String, file: URL) {
        self.id = id
        self.label = label
        self.file = file
    }
}

/// 사용자 정의 글꼴. TTF·OTF 파일. 이 앱 안에서만 등록한다.
public struct CustomFont: Sendable, Hashable {
    public var id: String
    public var label: String
    public var file: URL

    public init(id: String, label: String, file: URL) {
        self.id = id
        self.label = label
        self.file = file
    }
}

/// 목록을 엔진에 등록한다. 읽지 못한 스티커·글꼴은 건너뛰고 로그를 남긴다.
enum CatalogInstaller {
    static func install(_ catalog: EditorCatalog) throws(EditorError) {
        do {
            try FilterCatalog.shared.install(custom: catalog.filters.map(\.preset))
        } catch {
            throw .logged(.invalidConfiguration, "filters: \(error)")
        }
        var stickers: [String: UIImage] = [:]
        for sticker in catalog.stickers {
            guard let image = loadSticker(sticker.file) else {
                frameKitLog.error("sticker \(sticker.id, privacy: .public) could not be read")
                continue
            }
            stickers[StickerPrefix + sticker.id] = image
        }
        StickerAssets.install(stickers, labels: Dictionary(uniqueKeysWithValues: catalog.stickers.map { (StickerPrefix + $0.id, $0.label) }))
        var fonts: [String: String] = [:]
        for font in catalog.fonts {
            guard let name = registerFont(font.file) else {
                frameKitLog.error("font \(font.id, privacy: .public) could not be registered")
                continue
            }
            fonts[font.id] = name
        }
        FontAssets.install(fonts, labels: Dictionary(uniqueKeysWithValues: catalog.fonts.map { ($0.id, $0.label) }))
        FilterLabels.install(Dictionary(uniqueKeysWithValues: catalog.filters.map { ($0.id, $0.label) }))
    }

    static let StickerPrefix = "sticker:"

    private static func loadSticker(_ url: URL) -> UIImage? {
        guard let source = CGImageSourceCreateWithURL(url as CFURL, nil),
              let image = CGImageSourceCreateThumbnailAtIndex(source, 0, [kCGImageSourceCreateThumbnailFromImageAlways: true,
                                                                         kCGImageSourceCreateThumbnailWithTransform: true,
                                                                         kCGImageSourceThumbnailMaxPixelSize: 512] as CFDictionary)
        else { return nil }
        return UIImage(cgImage: image)
    }

    private static func registerFont(_ url: URL) -> String? {
        guard let descriptors = CTFontManagerCreateFontDescriptorsFromURL(url as CFURL) as? [CTFontDescriptor],
              let descriptor = descriptors.first,
              let name = CTFontDescriptorCopyAttribute(descriptor, kCTFontNameAttribute) as? String else { return nil }
        if UIFont(name: name, size: 12) == nil {
            var error: Unmanaged<CFError>?
            guard CTFontManagerRegisterFontsForURL(url as CFURL, .process, &error) else { return nil }
        }
        return name
    }
}

/// 사용자 정의 필터 이름.
enum FilterLabels {
    nonisolated(unsafe) private static var labels: [String: String] = [:]
    private static let lock = NSLock()

    static func install(_ entries: [String: String]) { lock.withLock { labels = entries } }
    static func label(for id: String) -> String? { lock.withLock { labels[id] } }
}
