import SwiftUI

/// 텍스트·스티커·가리기·워터마크 패널과 사진 위 조작층이 쓰는 동작. 사진·영상 편집기가 함께 쓴다.
@MainActor
protocol LayerToolHost: AnyObject, ObservableObject {
    var catalog: EditorCatalog { get }
    var editingText: (text: String, style: TextStyle)? { get }
    func setText(_ text: String)
    func setTextStyle(_ change: (inout TextStyle) -> Void)
    func mutateSelected(_ change: (inout Overlay) -> Void)
    var selectedOverlay: Overlay? { get }
    var selectedOverlayId: String? { get }
    var stickerCategory: Int { get set }
    var customStickerIds: [String] { get }
    func addSticker(_ assetId: String)
    /// 스티커 패널 앞에 보일 이미지 스티커(이 편집기에서 만든 것). 없으면 빈 목록.
    var imageStickerIds: [String] { get }
    /// 이미지 스티커를 그림 비율에 맞는 크기로 넣고 고른다.
    func placeImageSticker(_ assetId: String)
    func showLayerNotice(_ key: String)
    /// 얼굴 찾기 단추를 보일지.
    var canFindFaces: Bool { get }
    var findingFaces: Bool { get }
    func findFaces()
    var privacy: PrivacySettings { get set }
    var privacyModes: [PrivacySettings.Mode] { get }
    var watermarkDraft: WatermarkSpec? { get }
    func setWatermark(_ change: (inout WatermarkSpec) -> Void)
    func removeWatermark()
    var hasCommittedWatermark: Bool { get }
    var watermarkSuggestions: [String] { get }
    // 사진 위 조작
    var renderedCanvas: CGSize { get }
    var liveStroke: [NPoint]? { get }
    var canManipulateOverlays: Bool { get }
    var isDrawingMode: Bool { get }
    var liveStrokeIsShape: Bool { get }
    /// 그리는 중인 획 모양(짧은 변 대비 굵기, 색, 네모 끝).
    var liveStrokeStyle: (widthRatio: Double, color: Color, square: Bool) { get }
    func toggleChrome()
    func selectOverlay(at point: CGPoint)
    func editSelectedText()
    func strokeBegan(_ point: NPoint)
    func strokeMoved(_ point: NPoint)
    func strokeEnded()
    func transformSelected(from start: OverlayTransform, move: CGSize, scale: Double, rotation: Double)
    func commitGesture()
    func deleteSelected()
    func duplicateSelected()
}

extension LayerToolHost {
    var imageStickerIds: [String] { [] }
    var canFindFaces: Bool { false }
    var findingFaces: Bool { false }
    func findFaces() {}

    /// 사진 선택기에서 고른 그림을 줄여 임시 폴더에 남기고 스티커로 넣는다. 읽지 못하면 안내만 띄운다.
    func addImageSticker(from provider: NSItemProvider) {
        let box = ImageStickers.ProviderBox(provider: provider)
        Task { @MainActor in
            guard let id = await Task.detached(priority: .userInitiated, operation: { await ImageStickers.importItem(box) }).value else {
                self.showLayerNotice("sticker_image_failed")
                return
            }
            self.placeImageSticker(id)
        }
    }
}

extension EditorModel: LayerToolHost {
    var privacyModes: [PrivacySettings.Mode] { PrivacySettings.Mode.allCases }
    var hasCommittedWatermark: Bool { history.current.watermark != nil }
    var watermarkSuggestions: [String] { request.config.watermark?.suggestions ?? [] }
    var isDrawingMode: Bool { activeTool == .draw || activeTool == .privacy }
    var liveStrokeIsShape: Bool { (activeTool == .draw && brush.shapes) || (activeTool == .privacy && privacy.mode != .brush) }
    var liveStrokeStyle: (widthRatio: Double, color: Color, square: Bool) {
        if activeTool == .privacy { return (privacy.brushRatio, Color.white.opacity(0.5), false) }
        if brush.kind == .eraser { return (brush.widthRatio, Color.white.opacity(0.35), false) }
        return (brush.widthRatio, Color(argb: brush.color).opacity(brush.opacity * (brush.kind == .highlighter ? 0.4 : 1)), brush.kind == .marker)
    }
    func editSelectedText() { if activeTool == nil { selectTool(.text) } }
}

/// 글자·그리기 색(Android PaletteColors와 같은 순서).
enum Palette {
    static let colors: [(argb: UInt32, key: String)] = [
        (0xFFFF_FFFF, "color_white"), (0xFF00_0000, "color_black"), (0xFF8E_8E93, "color_gray"), (0xFFFF_3B30, "color_red"),
        (0xFFFF_9500, "color_orange"), (0xFFFF_CC00, "color_yellow"), (0xFF34_C759, "color_green"), (0xFF00_C7BE, "color_teal"),
        (0xFF00_7AFF, "color_blue"), (0xFF58_56D6, "color_indigo"), (0xFFAF_52DE, "color_purple"), (0xFFFF_2D55, "color_pink"),
    ]
}

private struct PaletteColorsKey: EnvironmentKey {
    static let defaultValue: [UInt32]? = nil
}

extension EnvironmentValues {
    /// 호스트가 정한 색 견본. `nil`이면 기본 견본이다.
    var paletteColors: [UInt32]? {
        get { self[PaletteColorsKey.self] }
        set { self[PaletteColorsKey.self] = newValue }
    }
}

/// 색 견본 줄. 고른 견본은 테두리와 체크로도 표시한다. 견본은 `paletteColors` 환경 값을 따른다.
/// 마지막 견본은 시스템 색 선택기를 열고, 견본에 없는 색이 선택돼 있으면 그 색을 보여 준다. 고른 색은 선택기를 닫을 때 한 번만 알린다.
struct ColorPalette: View {
    let selected: UInt32
    let onSelect: (UInt32) -> Void
    @State private var picking = false
    @Environment(\.editorTheme) private var theme
    @Environment(\.strings) private var strings
    @Environment(\.paletteColors) private var custom

    /// 기본 견본에 있는 색은 이름으로, 호스트가 더한 색은 번호로 읽는다.
    private var items: [(argb: UInt32, label: String)] {
        guard let custom else { return Palette.colors.map { ($0.argb, strings($0.key)) } }
        return custom.enumerated().map { index, argb in
            let named = Palette.colors.first { $0.argb & 0x00FF_FFFF == argb & 0x00FF_FFFF }
            return (argb, named.map { strings($0.key) } ?? strings("color_swatch", index + 1))
        }
    }

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 2) {
                ForEach(items, id: \.argb) { item in
                    let isSelected = item.argb & 0x00FF_FFFF == selected & 0x00FF_FFFF
                    Button { onSelect(item.argb) } label: {
                        ZStack {
                            Circle().strokeBorder(isSelected ? theme.accent : theme.raised, lineWidth: isSelected ? 2 : 1)
                            Circle().fill(Color(argb: item.argb)).padding(4)
                            if isSelected {
                                Image(systemName: "checkmark").font(.system(size: 13, weight: .bold))
                                    .foregroundStyle(EditorTheme.readableOn(item.argb) == 0xFFFF_FFFF ? Color.white : Color.black)
                            }
                        }
                        .frame(width: 36, height: 36)
                        .frame(width: 48, height: 48)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(PressFadeStyle())
                    .accessibilityLabel(item.label)
                    .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                }
                customSwatch
            }
            .padding(.horizontal, 16)
        }
        // 끄는 동안 편집 기록이 쌓이지 않도록 닫을 때 한 번 넘긴다.
        .background(SystemColorPicker(isPresented: $picking, initial: selected, onPick: onSelect))
    }

    private var customSwatch: some View {
        let custom = !Palette.colors.contains { $0.argb & 0x00FF_FFFF == selected & 0x00FF_FFFF }
        return Button { picking = true } label: {
            ZStack {
                Circle().strokeBorder(custom ? theme.accent : theme.raised, lineWidth: custom ? 2 : 1)
                if custom {
                    Circle().fill(Color(argb: selected)).padding(4)
                    Image(systemName: "checkmark").font(.system(size: 13, weight: .bold))
                        .foregroundStyle(EditorTheme.readableOn(selected) == 0xFFFF_FFFF ? Color.white : Color.black)
                } else {
                    Circle().fill(AngularGradient(colors: [.red, .yellow, .green, .cyan, .blue, .purple, .red], center: .center)).padding(4)
                }
            }
            .frame(width: 36, height: 36)
            .frame(width: 48, height: 48)
            .contentShape(Rectangle())
        }
        .buttonStyle(PressFadeStyle())
        .accessibilityLabel(strings("color_custom"))
        .accessibilityAddTraits(custom ? [.isSelected] : [])
    }
}

/// 시스템 색 선택기를 이 뷰가 있는 화면 위에 띄운다. 닫힐 때 바뀐 색이 있으면 [onPick]을 한 번 부른다. 알파는 [initial]의 값을 그대로 둔다.
private struct SystemColorPicker: UIViewRepresentable {
    @Binding var isPresented: Bool
    let initial: UInt32
    let onPick: (UInt32) -> Void

    func makeUIView(context: Context) -> UIView { UIView(frame: .zero) }

    func updateUIView(_ view: UIView, context: Context) {
        context.coordinator.parent = self
        guard isPresented, context.coordinator.picker == nil else { return }
        // 시트가 이미 떠 있으면 그 위에 띄운다.
        var host = view.window?.rootViewController
        while let next = host?.presentedViewController { host = next }
        guard let host else { DispatchQueue.main.async { isPresented = false }; return }
        let picker = UIColorPickerViewController()
        picker.supportsAlpha = false
        picker.selectedColor = UIColor(Color(argb: initial | 0xFF00_0000))
        picker.delegate = context.coordinator
        picker.presentationController?.delegate = context.coordinator
        context.coordinator.picker = picker
        context.coordinator.pending = nil
        host.present(picker, animated: true)
    }

    func makeCoordinator() -> Coordinator { Coordinator(parent: self) }

    @MainActor
    final class Coordinator: NSObject, UIColorPickerViewControllerDelegate, UIAdaptivePresentationControllerDelegate {
        var parent: SystemColorPicker
        weak var picker: UIColorPickerViewController?
        var pending: UInt32?
        init(parent: SystemColorPicker) { self.parent = parent }

        func colorPickerViewController(_ picker: UIColorPickerViewController, didSelect color: UIColor, continuously: Bool) {
            var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
            color.getRed(&r, green: &g, blue: &b, alpha: &a)
            func byte(_ v: CGFloat) -> UInt32 { UInt32((min(max(v, 0), 1) * 255).rounded()) }
            pending = parent.initial & 0xFF00_0000 | byte(r) << 16 | byte(g) << 8 | byte(b)
        }

        func colorPickerViewControllerDidFinish(_ picker: UIColorPickerViewController) { finish() }

        func presentationControllerDidDismiss(_ presentationController: UIPresentationController) { finish() }

        // 닫기 버튼과 끌어 내리기가 둘 다 알려도 한 번만 처리한다.
        private func finish() {
            guard picker != nil else { return }
            picker = nil
            parent.isPresented = false
            if let pending { parent.onPick(pending) }
            pending = nil
        }
    }
}

/// 이름과 값이 보이는 슬라이더.
struct ValueSlider: View {
    let label: String
    let value: Double
    let range: ClosedRange<Double>
    var step: Double?
    let format: (Double) -> String
    let onChange: (Double) -> Void
    var onFinish: () -> Void = {}
    @Environment(\.editorTheme) private var theme

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack {
                Text(label).scaledFont(14, weight: .medium).foregroundStyle(theme.foregroundMuted)
                Spacer()
                Text(format(value)).scaledFont(13, weight: .semibold, monospacedDigit: true)
                    .foregroundStyle(theme.foreground)
                    .padding(.horizontal, 8).padding(.vertical, 3)
                    .background(theme.raised, in: Capsule())
            }
            Slider(value: Binding(get: { value }, set: { onChange($0) }), in: range) { editing in
                if !editing { onFinish() }
            }
            .tint(theme.accent)
            .frame(minHeight: 44)
            .accessibilityLabel(label)
            .accessibilityValue(format(value))
        }
        .padding(.horizontal, 16)
    }
}

/// 켜고 끄는 칩.
struct ToggleChip: View {
    let title: String
    let isOn: Bool
    let action: () -> Void

    var body: some View {
        ChoiceChip(title: title, selected: isOn, action: action)
            .toggleTrait()
    }
}

private func percent(_ v: Double) -> String { "\(Int((v * 100).rounded()))%" }

// MARK: - 글자

struct TextPanel<Host: LayerToolHost>: View {
    @ObservedObject var model: Host
    @Environment(\.strings) private var strings
    @FocusState private var focused: Bool

    private let fonts = ["sans", "sans-bold", "serif", "serif-bold", "mono", "handwriting"]

    var body: some View {
        if let editing = model.editingText {
            let style = editing.style
            VStack(alignment: .leading, spacing: 8) {
                GrowingTextField(title: strings("text_hint"), text: Binding(get: { editing.text }, set: { model.setText($0) }))
                    .focused($focused)
                    .padding(12)
                    .background(RoundedRectangle(cornerRadius: 10).fill(Color.gray.opacity(0.18)))
                    .padding(.horizontal, 16)
                    .onAppear { focused = editing.text.isEmpty }
                // 프리셋을 먼저 고르고 아래 설정으로 다듬게 한다.
                TextStylePresetRow(presets: model.catalog.textStylePresets, style: style) { preset in
                    model.setTextStyle { $0 = TextStylePresetItem.apply(preset, to: $0) }
                }
                chips((model.catalog.showDefaultFonts ? fonts : ["sans"]) + FontAssets.ids, selected: style.fontId, title: { id in
                    FontAssets.label(for: id) ?? strings(CatalogLabelKeys.font(id))
                }) { id in model.setTextStyle { $0.fontId = id } }
                label("text_color")
                ColorPalette(selected: style.color) { color in model.setTextStyle { $0.color = color } }
                chips(TextAlign.allCases.map(\.rawValue), selected: style.alignment.rawValue, title: { strings(TextAlign(rawValue: $0)?.labelKey ?? $0) }) { raw in
                    model.setTextStyle { $0.alignment = TextAlign(rawValue: raw) ?? .center }
                }
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ToggleChip(title: strings("text_outline"), isOn: style.stroke != nil) {
                            model.setTextStyle { s in
                                s.stroke = s.stroke == nil ? .init(color: contrast(s.color), widthRatio: 0.006) : nil
                            }
                        }
                        ToggleChip(title: strings("text_background"), isOn: style.background != nil) {
                            model.setTextStyle { s in
                                s.background = s.background == nil ? .init(color: contrast(s.color) & 0xCCFF_FFFF) : nil
                            }
                        }
                        ToggleChip(title: strings("text_shadow"), isOn: style.shadow != nil) {
                            model.setTextStyle { s in
                                s.shadow = s.shadow == nil ? .init(color: 0x9900_0000, offsetXRatio: 0.002, offsetYRatio: 0.003, blurRatio: 0.006) : nil
                            }
                        }
                    }
                    .padding(.horizontal, 16)
                }
                if let stroke = style.stroke {
                    label("text_outline_color")
                    ColorPalette(selected: stroke.color) { c in model.setTextStyle { $0.stroke?.color = c } }
                    ValueSlider(label: strings("text_outline_width"), value: stroke.widthRatio / 0.002, range: 1...10,
                                format: { "\(Int($0.rounded()))" }) { v in model.setTextStyle { $0.stroke?.widthRatio = v.rounded() * 0.002 } }
                }
                if let background = style.background {
                    label("text_background_color")
                    ColorPalette(selected: background.color) { c in
                        model.setTextStyle { $0.background?.color = (c & 0x00FF_FFFF) | (background.color & 0xFF00_0000) }
                    }
                    ValueSlider(label: strings("text_background_opacity"), value: Double(background.color >> 24) / 255, range: 0.1...1,
                                format: percent) { v in
                        model.setTextStyle { $0.background?.color = (background.color & 0x00FF_FFFF) | (UInt32((v * 255).rounded()) << 24) }
                    }
                }
                if let shadow = style.shadow {
                    ValueSlider(label: strings("text_shadow_blur"), value: shadow.blurRatio / 0.03, range: 0...1, format: percent) { v in
                        model.setTextStyle { $0.shadow?.blurRatio = v * 0.03 }
                    }
                    ValueSlider(label: strings("text_shadow_opacity"), value: Double(shadow.color >> 24) / 255, range: 0...1, format: percent) { v in
                        model.setTextStyle { $0.shadow?.color = (shadow.color & 0x00FF_FFFF) | (UInt32((v * 255).rounded()) << 24) }
                    }
                }
                ValueSlider(label: strings("text_opacity"), value: model.selectedOverlay?.transform.opacity ?? 1, range: 0.1...1, format: percent) { v in
                    model.mutateSelected { $0.transform.opacity = v }
                }
                ValueSlider(label: strings("text_letter_spacing"), value: style.letterSpacingEm, range: -0.1...0.5,
                            format: { String(format: "%.2f", $0) }) { v in model.setTextStyle { $0.letterSpacingEm = v } }
                ValueSlider(label: strings("text_line_spacing"), value: style.lineSpacing, range: 0.8...2,
                            format: { String(format: "%.1f×", $0) }) { v in model.setTextStyle { $0.lineSpacing = v } }
            }
        }
    }

    private func label(_ key: String) -> some View {
        Text(strings(key)).scaledFont(14, weight: .medium).foregroundStyle(.secondary).padding(.horizontal, 16)
    }

    private func contrast(_ argb: UInt32) -> UInt32 { EditorTheme.readableOn(argb) == 0xFFFF_FFFF ? 0xFFFF_FFFF : 0xFF00_0000 }
}

/// 글자 스타일 프리셋 줄. 지금 모양과 같은 프리셋을 고른 것으로 표시한다.
struct TextStylePresetRow: View {
    let presets: [TextStylePresetItem]
    let style: TextStyle
    let onApply: (TextStyle) -> Void
    @Environment(\.strings) private var strings
    @Environment(\.editorTheme) private var theme
    @Environment(\.haptics) private var haptics
    @Environment(\.displayScale) private var displayScale

    var body: some View {
        if !presets.isEmpty {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 10) {
                    ForEach(presets, id: \.id) { preset in tile(preset) }
                }
                .padding(.horizontal, 16)
            }
        }
    }

    private func tile(_ preset: TextStylePresetItem) -> some View {
        let selected = TextStylePresetItem.matches(preset.style, style)
        let label = preset.label ?? strings(preset.labelKey)
        return Button {
            haptics.selection()
            onApply(preset.style)
        } label: {
            VStack(spacing: 6) {
                ZStack(alignment: .bottomTrailing) {
                    Group {
                        if let image = TextStyleSamples.image(preset.style, side: Self.side, scale: displayScale) {
                            Image(decorative: image, scale: displayScale)
                        }
                    }
                    .frame(width: Self.side, height: Self.side)
                    // 흰 글자 프리셋도 보이도록 화면 밝기와 상관없이 어두운 바탕에 보여 준다.
                    .background(Color(argb: 0xFF48_484A))
                    .clipShape(RoundedRectangle(cornerRadius: theme.radius / 2))
                    .overlay {
                        RoundedRectangle(cornerRadius: theme.radius / 2).strokeBorder(theme.accent, lineWidth: selected ? 2.5 : 0)
                    }
                    if selected {
                        Image(systemName: "checkmark.circle.fill").font(.system(size: 16))
                            .foregroundStyle(theme.onAccent, theme.accent)
                            .offset(x: 4, y: 4)
                    }
                }
                Text(label).scaledFont(11, weight: .medium).lineLimit(1)
                    .foregroundStyle(selected ? theme.foreground : theme.foregroundMuted)
                    .frame(width: Self.side + 4)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(PressFadeStyle())
        .accessibilityLabel(label)
        .accessibilityAddTraits(selected ? [.isSelected, .isButton] : [.isButton])
    }

    static let side: CGFloat = 60
}

/// 프리셋 견본 그림. 저장과 같은 렌더러로 그려 꾸밈 비율이 결과와 같다.
@MainActor
enum TextStyleSamples {
    private static var cache: [String: CGImage] = [:]

    static func image(_ style: TextStyle, side: CGFloat, scale: CGFloat) -> CGImage? {
        let key = "\(style)|\(side)|\(scale)"
        if let cached = cache[key] { return cached }
        let px = side * scale
        // 글자 크기가 견본 크기의 1/3이 되도록 캔버스 높이를 정하고, 가운데 정사각형만 그린다.
        let canvas = CGSize(width: px, height: px / 3 / max(0.01, style.fontSizeRatio))
        guard let context = BitmapContext.make(width: Int(px), height: Int(px)) else { return nil }
        context.translateBy(x: 0, y: px)
        context.scaleBy(x: 1, y: -1)
        context.translateBy(x: 0, y: -(canvas.height - px) / 2)
        let overlay = Overlay(id: "sample", content: .text("Aa", style))
        OverlayRenderer.draw(in: context, canvas: canvas, overlays: [overlay], drawing: [])
        guard let image = context.makeImage() else { return nil }
        if cache.count > 64 { cache.removeAll() }
        cache[key] = image
        return image
    }
}

/// 시간이 정해진 글자의 등장·퇴장 효과와 시간. 효과를 고르면 그 아래에 시간 슬라이더가 나온다.
struct TextAnimationPanel: View {
    let animation: TextAnimationState
    let onChange: (TextAnimationState) -> Void
    @Environment(\.strings) private var strings

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            label("text_animation_enter")
            chips(TextEffect.allCases.map(\.rawValue), selected: animation.enter.rawValue, title: { strings(TextEffect(rawValue: $0)?.labelKey ?? $0) }) { raw in
                var next = animation
                next.enter = TextEffect(rawValue: raw) ?? .none
                onChange(next)
            }
            if animation.enter != .none {
                duration("text_animation_enter_duration", animation.enterDuration) { var next = animation; next.enterDuration = $0; onChange(next) }
            }
            label("text_animation_exit")
            chips(TextEffect.allCases.map(\.rawValue), selected: animation.exit.rawValue, title: { strings(TextEffect(rawValue: $0)?.labelKey ?? $0) }) { raw in
                var next = animation
                next.exit = TextEffect(rawValue: raw) ?? .none
                onChange(next)
            }
            if animation.exit != .none {
                duration("text_animation_exit_duration", animation.exitDuration) { var next = animation; next.exitDuration = $0; onChange(next) }
            }
        }
    }

    private func label(_ key: String) -> some View {
        Text(strings(key)).scaledFont(14, weight: .medium).foregroundStyle(.secondary).padding(.horizontal, 16)
    }

    private func duration(_ key: String, _ us: Int64, onChange: @escaping (Int64) -> Void) -> some View {
        let min = Double(TextAnimationState.minDuration) / 1_000_000, max = Double(TextAnimationState.maxDuration) / 1_000_000
        return ValueSlider(label: strings(key), value: Swift.min(Swift.max(Double(us) / 1_000_000, min), max), range: min...max,
                           format: { String(format: "%.1fs", $0) }) { seconds in
            // 0.1초 단위로 맞춰 미리 보기와 저장이 같은 값을 쓰게 한다.
            let us = Int64((seconds * 10).rounded()) * 100_000
            onChange(Swift.min(Swift.max(us, TextAnimationState.minDuration), TextAnimationState.maxDuration))
        }
    }
}

/// 가로로 스크롤하는 칩 줄.
@MainActor
func chips(_ ids: [String], selected: String, title: @escaping (String) -> String, onSelect: @escaping (String) -> Void) -> some View {
    ScrollView(.horizontal, showsIndicators: false) {
        HStack(spacing: 8) {
            ForEach(ids, id: \.self) { id in
                ChoiceChip(title: title(id), selected: id == selected) { onSelect(id) }
            }
        }
        .padding(.horizontal, 16)
    }
}

// MARK: - 스티커

struct StickerPanel<Host: LayerToolHost>: View {
    @ObservedObject var model: Host
    @Environment(\.strings) private var strings
    @Environment(\.editorTheme) private var theme

    private var groups: [(key: String, items: [String])] {
        var result: [(String, [String])] = []
        let custom = model.customStickerIds
        if !custom.isEmpty { result.append(("sticker_custom", custom)) }
        guard model.catalog.showDefaultStickers else { return result }
        result += EditorModel.emojiGroups.map { ($0.key, $0.emoji.map { EmojiCatalog.prefix + $0 }) }
        return result
    }

    @State private var picking = false

    var body: some View {
        let groups = groups
        let index = min(model.stickerCategory, max(0, groups.count - 1))
        VStack(spacing: 8) {
            imageRow
            chips(groups.indices.map(String.init), selected: String(index), title: { strings(groups[Int($0)!].key) }) {
                model.stickerCategory = Int($0) ?? 0
            }
            if !groups.isEmpty {
                ScrollView {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 52), spacing: 4)], spacing: 4) {
                        ForEach(groups[index].items, id: \.self) { assetId in
                            Button { model.addSticker(assetId) } label: {
                                Group {
                                    if let emoji = EmojiCatalog.emoji(of: assetId) {
                                        Text(emoji).font(.system(size: 28))
                                    } else if let image = StickerAssets.image(for: assetId) {
                                        Image(uiImage: image).resizable().scaledToFit().padding(6)
                                    }
                                }
                                .frame(width: 52, height: 52)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(PressFadeStyle())
                            .accessibilityLabel(EmojiCatalog.emoji(of: assetId) ?? StickerAssets.label(for: assetId) ?? assetId)
                        }
                    }
                    .padding(.horizontal, 12)
                }
                .frame(height: 184)
            }
        }
        .sheet(isPresented: $picking) {
            PhotoPicker(limit: 1) { providers in
                picking = false
                if let provider = providers.first { model.addImageSticker(from: provider) }
            }
            .ignoresSafeArea()
        }
    }

    /// 사진 추가 단추와 이 편집기에서 만든 이미지 스티커.
    private var imageRow: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                Button { picking = true } label: {
                    VStack(spacing: 2) {
                        Image(systemName: "plus").font(.system(size: 20))
                        Text(strings("sticker_add_image")).scaledFont(11).lineLimit(1)
                    }
                    .foregroundStyle(theme.foreground)
                    .frame(width: 64, height: 56)
                    .background(RoundedRectangle(cornerRadius: 10).fill(theme.raised))
                    .contentShape(Rectangle())
                }
                .buttonStyle(PressFadeStyle())
                ForEach(model.imageStickerIds, id: \.self) { assetId in
                    Button { model.placeImageSticker(assetId) } label: {
                        Group {
                            if let image = ImageStickers.image(for: assetId) { Image(uiImage: image).resizable().scaledToFit().padding(4) }
                        }
                        .frame(width: 56, height: 56)
                        .background(RoundedRectangle(cornerRadius: 10).fill(theme.raised))
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(PressFadeStyle())
                    .accessibilityLabel(strings("sticker_image"))
                }
            }
            .padding(.horizontal, 16)
        }
    }
}

// MARK: - 그리기

struct DrawPanel: View {
    @ObservedObject var model: EditorModel
    @Environment(\.strings) private var strings

    var body: some View {
        let brush = model.brush
        VStack(alignment: .leading, spacing: 8) {
            let modes = ["pen", "marker", "highlighter", "shapes", "eraser"]
            let current = brush.shapes ? "shapes" : brush.kind.rawValue
            chips(modes, selected: current, title: { $0 == "shapes" ? strings("draw_shapes") : strings(BrushKind(rawValue: $0)?.labelKey ?? $0) }) { mode in
                if mode == "shapes" {
                    model.brush.shapes = true
                } else {
                    model.brush.shapes = false
                    model.brush.kind = BrushKind(rawValue: mode) ?? .pen
                }
            }
            if brush.shapes {
                chips(ShapeKind.allCases.map(\.rawValue), selected: brush.shape.rawValue, title: { strings(ShapeKind(rawValue: $0)?.labelKey ?? $0) }) { model.brush.shape = ShapeKind(rawValue: $0) ?? .rectangle }
                let fills = brush.shape.isLine ? [ShapeFill.outline, .dashed] : ShapeFill.allCases
                chips(fills.map(\.rawValue), selected: brush.fill.rawValue, title: { strings(ShapeFill(rawValue: $0)?.labelKey ?? $0) }) {
                    model.brush.fill = ShapeFill(rawValue: $0) ?? .outline
                }
                Text(strings("draw_shapes_help")).scaledFont(13).foregroundStyle(.secondary).padding(.horizontal, 16)
            }
            if brush.shapes || brush.kind != .eraser {
                ColorPalette(selected: brush.color) { model.brush.color = $0 }
            }
            if !(brush.shapes && brush.fill == .filled) {
                ValueSlider(label: strings("brush_width"), value: brush.widthDisplay, range: 1...100, format: { "\(Int($0.rounded()))" }) {
                    model.brush.widthRatio = BrushSettings.width(display: $0)
                }
            }
            if brush.shapes || brush.kind != .eraser {
                ValueSlider(label: strings("brush_opacity"), value: brush.opacity, range: 0.1...1, format: percent) { model.brush.opacity = $0 }
            }
        }
    }
}

// MARK: - 가리기

struct PrivacyPanel<Host: LayerToolHost>: View {
    @ObservedObject var model: Host
    @Environment(\.strings) private var strings
    @Environment(\.editorTheme) private var theme

    var body: some View {
        let settings = model.privacy
        VStack(alignment: .leading, spacing: 8) {
            chips(["mosaic", "blur"], selected: settings.mosaic ? "mosaic" : "blur", title: { strings("privacy_\($0)") }) {
                model.privacy.mosaic = $0 == "mosaic"
            }
            chips(model.privacyModes.map(\.rawValue), selected: settings.mode.rawValue, title: { strings(PrivacySettings.Mode(rawValue: $0)?.labelKey ?? $0) }) {
                model.privacy.mode = PrivacySettings.Mode(rawValue: $0) ?? .brush
            }
            ValueSlider(label: strings("privacy_strength"), value: settings.strength * 100, range: 0...100, format: { "\(Int($0.rounded()))" }) {
                model.privacy.strength = $0 / 100
            }
            if settings.mode == .brush {
                ValueSlider(label: strings("privacy_brush_size"), value: settings.brushRatio * 1000, range: 20...150, format: { "\(Int($0.rounded()))" }) {
                    model.privacy.brushRatio = $0 / 1000
                }
            }
            if model.canFindFaces {
                HStack(spacing: 8) {
                    if model.findingFaces {
                        ProgressView().tint(theme.accent)
                        Text(strings("privacy_finding_faces")).scaledFont(14).foregroundStyle(theme.foreground)
                    } else {
                        EditorButton(title: strings("privacy_find_faces"), systemImage: "person.crop.square", kind: .tonal) { model.findFaces() }
                    }
                }
                .padding(.horizontal, 16)
                .accessibilityElement(children: .combine)
            }
            if !settings.mosaic {
                Text(strings("privacy_help")).scaledFont(13).foregroundStyle(theme.foregroundMuted).padding(.horizontal, 16)
            }
        }
    }
}

// MARK: - 워터마크

struct WatermarkPanel<Host: LayerToolHost>: View {
    @ObservedObject var model: Host
    @Environment(\.strings) private var strings
    @Environment(\.editorTheme) private var theme

    var body: some View {
        let spec = model.watermarkDraft ?? WatermarkSpec(text: "")
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                TextField(strings("watermark_hint"), text: Binding(get: { spec.text }, set: { v in model.setWatermark { $0.text = v } }))
                    .padding(12)
                    .background(RoundedRectangle(cornerRadius: 10).fill(Color.gray.opacity(0.18)))
                if model.hasCommittedWatermark {
                    Button(strings("watermark_remove")) { model.removeWatermark() }.foregroundStyle(theme.error)
                }
            }
            .padding(.horizontal, 16)
            if !model.watermarkSuggestions.isEmpty {
                let suggestions = model.watermarkSuggestions
                chips(suggestions, selected: spec.text, title: { $0 }) { v in model.setWatermark { $0.text = v } }
            }
            chips(WatermarkPattern.allCases.map(\.rawValue), selected: spec.pattern.rawValue, title: { strings(WatermarkPattern(rawValue: $0)?.labelKey ?? $0) }) { raw in
                model.setWatermark { $0.pattern = WatermarkPattern(rawValue: raw) ?? .single }
            }
            if spec.pattern == .single || spec.pattern == .band {
                positionGrid(spec)
            }
            if spec.pattern == .tile {
                ValueSlider(label: strings("watermark_angle"), value: spec.rotationDegrees, range: -90...90, format: { "\(Int($0.rounded()))°" }) { v in
                    model.setWatermark { $0.rotationDegrees = v.rounded() }
                }
                ValueSlider(label: strings("watermark_density"), value: spec.density, range: 0.5...2, format: { String(format: "%.1f", $0) }) { v in
                    model.setWatermark { $0.density = v }
                }
            }
            if spec.pattern != .diagonal {
                ValueSlider(label: strings("watermark_size"), value: spec.sizeRatio, range: 0.015...0.12, format: { percent($0 / 0.04) }) { v in
                    model.setWatermark { $0.sizeRatio = v }
                }
            }
            ValueSlider(label: strings("watermark_opacity"), value: spec.opacity, range: 0.05...1, format: percent) { v in
                model.setWatermark { $0.opacity = v }
            }
            ColorPalette(selected: spec.color) { c in model.setWatermark { $0.color = c } }
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    if spec.pattern == .single || spec.pattern == .tile {
                        ToggleChip(title: strings("watermark_box"), isOn: spec.background) { model.setWatermark { $0.background.toggle() } }
                    }
                    ToggleChip(title: strings("watermark_shadow"), isOn: spec.shadow) { model.setWatermark { $0.shadow.toggle() } }
                }
                .padding(.horizontal, 16)
            }
        }
    }

    private func positionGrid(_ spec: WatermarkSpec) -> some View {
        let positions = spec.pattern == .band
            ? [WatermarkPosition.topStart, .topCenter, .topEnd, .bottomStart, .bottomCenter, .bottomEnd]
            : WatermarkPosition.allCases
        return VStack(alignment: .leading, spacing: 4) {
            Text(strings("watermark_position")).scaledFont(14, weight: .medium).foregroundStyle(theme.foregroundMuted)
            LazyVGrid(columns: Array(repeating: GridItem(.fixed(48), spacing: 4), count: 3), spacing: 4) {
                ForEach(positions, id: \.self) { position in
                    let selected = position == spec.position
                    Button { model.setWatermark { $0.position = position } } label: {
                        RoundedRectangle(cornerRadius: 8)
                            .fill(selected ? theme.accent : theme.raised)
                            .frame(width: 44, height: 32)
                            .frame(width: 48, height: 48)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(PressFadeStyle())
                    .accessibilityLabel(strings(position.labelKey))
                    .accessibilityAddTraits(selected ? [.isSelected] : [])
                }
            }
        }
        .padding(.horizontal, 16)
    }
}
