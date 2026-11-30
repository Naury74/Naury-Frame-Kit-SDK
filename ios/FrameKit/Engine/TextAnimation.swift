import CoreGraphics
import Foundation
internal import FrameKitCore

/// 텍스트 등장·퇴장 효과 종류. core `TextAnimationEffect`와 같다.
enum TextEffect: String, Hashable, Sendable, Codable, CaseIterable {
    case none, fade, slideUp, pop, typewriter

    /// 모르는 값(다음 판 세션)은 효과 없음으로 읽는다.
    init(from decoder: Decoder) throws {
        self = TextEffect(rawValue: try decoder.singleValueContainer().decode(String.self)) ?? .none
    }

    var kotlin: TextAnimationEffect {
        switch self {
        case .none: .none
        case .fade: .fade
        case .slideUp: .slideUp
        case .pop: .pop
        case .typewriter: .typewriter
        }
    }

    var labelKey: String {
        switch self {
        case .none: "text_effect_none"
        case .fade: "text_effect_fade"
        case .slideUp: "text_effect_slide_up"
        case .pop: "text_effect_pop"
        case .typewriter: "text_effect_typewriter"
        }
    }
}

/// 시간이 정해진 텍스트의 등장·퇴장 효과. 시간은 µs이고 core `TextAnimation`과 같은 범위다.
struct TextAnimationState: Hashable, Sendable, Codable {
    static let minDuration: Int64 = TextAnimation.companion.MIN_DURATION_US
    static let maxDuration: Int64 = TextAnimation.companion.MAX_DURATION_US
    static let defaultDuration: Int64 = TextAnimation.companion.DEFAULT_DURATION_US

    var enter = TextEffect.none
    var exit = TextEffect.none
    var enterDuration = TextAnimationState.defaultDuration
    var exitDuration = TextAnimationState.defaultDuration

    var isNone: Bool { enter == .none && exit == .none }

    var kotlin: TextAnimation {
        TextAnimation(enter: enter.kotlin, exit: exit.kotlin, enterDurationUs: enterDuration, exitDurationUs: exitDuration)
    }
}

/// 등장·퇴장 효과 계산. core `TextAnimations`를 불러 Android와 같은 값을 쓴다.
enum TextAnimationMath {
    /// [start]..<[end](µs) 동안 보이는 [overlay]의 [t] 시각 모습과 보일 글자 수(UTF-16 단위). 모두 보이면 글자 수는 `nil`이다.
    static func apply(_ overlay: Overlay, _ animation: TextAnimationState?, start: Int64, end: Int64, at t: Int64) -> (overlay: Overlay, revealed: Int?) {
        guard let animation, !animation.isNone else { return (overlay, nil) }
        let frame = TextAnimations.shared.frame(animation: animation.kotlin, range: FrameKitCore.TimeRangeUs(startUs: start, endExclusiveUs: end), timeUs: t)
        var result = overlay
        result.transform.center.y += frame.offsetY
        result.transform.scale *= frame.scale
        result.transform.opacity *= frame.opacity
        var revealed: Int?
        if case .text(let text, _) = overlay.content, frame.reveal < 1 {
            let length = Int(TextAnimations.shared.revealedLength(text: text, reveal: frame.reveal))
            if length < (text as NSString).length { revealed = length }
        }
        return (result, revealed)
    }

    /// [t]가 효과 시간 안이면 `true`. 이 동안은 프레임마다 다시 그린다.
    static func isAnimating(_ animation: TextAnimationState?, start: Int64, end: Int64, at t: Int64) -> Bool {
        guard let animation, !animation.isNone else { return false }
        return TextAnimations.shared.isAnimating(animation: animation.kotlin, range: FrameKitCore.TimeRangeUs(startUs: start, endExclusiveUs: end), timeUs: t)
    }
}

/// 텍스트 스타일 프리셋. 내장 프리셋은 core `TextStylePresets`에서 읽는다.
struct TextStylePresetItem: Hashable, Sendable {
    var id: String
    var style: TextStyle
    /// 호스트 프리셋 이름. 내장 프리셋이면 `nil`.
    var label: String?

    /// 내장 프리셋 이름의 문자열 키.
    var labelKey: String { "text_style_\(id)" }

    static let builtIn: [TextStylePresetItem] = TextStylePresets.shared.builtIn.map {
        TextStylePresetItem(id: $0.id, style: TextStyle(kotlin: $0.style), label: nil)
    }

    /// 글꼴·색·정렬·자간·외곽선·그림자·배경을 덮고 크기·줄바꿈 너비·행간은 [current] 값을 남긴다. core `TextStylePresets.apply`와 같다.
    static func apply(_ preset: TextStyle, to current: TextStyle) -> TextStyle {
        var style = preset
        style.fontSizeRatio = current.fontSizeRatio
        style.maxWidthRatio = current.maxWidthRatio
        style.lineSpacing = current.lineSpacing
        return style
    }

    static func matches(_ preset: TextStyle, _ current: TextStyle) -> Bool { apply(preset, to: current) == current }
}

extension TextStyle {
    init(kotlin spec: TextStyleSpec) {
        self.init()
        fontId = spec.fontId
        fontSizeRatio = spec.fontSizeHeightRatio
        color = UInt32(bitPattern: spec.colorArgb)
        alignment = spec.alignment == .start ? .start : spec.alignment == .end ? .end : .center
        letterSpacingEm = spec.letterSpacingEm
        lineSpacing = spec.lineSpacingMultiplier
        maxWidthRatio = spec.maxWidthRatio
        stroke = spec.stroke.map { Stroke(color: UInt32(bitPattern: $0.colorArgb), widthRatio: $0.widthHeightRatio) }
        shadow = spec.shadow.map {
            Shadow(color: UInt32(bitPattern: $0.colorArgb), offsetXRatio: $0.offsetXHeightRatio, offsetYRatio: $0.offsetYHeightRatio, blurRatio: $0.blurHeightRatio)
        }
        background = spec.background.map { Background(color: UInt32(bitPattern: $0.colorArgb), paddingRatio: $0.paddingHeightRatio, cornerRatio: $0.cornerHeightRatio) }
    }
}
