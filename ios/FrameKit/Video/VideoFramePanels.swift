import SwiftUI

/// 초 단위 길이 표시(예: 1.5s).
func formatSeconds(_ t: Micros) -> String { String(format: "%gs", Double(t) / 1_000_000) }

/// 고른 클립 경계의 전환: 종류, 길이, 빼기.
struct ClipTransitionPanel: View {
    @ObservedObject var model: VideoEditorModel
    @Environment(\.strings) private var strings
    @Environment(\.editorTheme) private var theme

    var body: some View {
        let transition = model.selectedTransition
        VStack(alignment: .leading, spacing: 8) {
            Text(strings("transition")).scaledFont(15, weight: .semibold).foregroundStyle(theme.foreground).accessibilityAddTraits(.isHeader)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(ClipTransitionState.Kind.allCases, id: \.self) { kind in
                        ChoiceChip(title: strings(kind.labelKey), selected: transition?.kind == kind) { model.setTransitionKind(kind) }
                    }
                }
            }
            if let transition {
                Text(strings("transition_duration")).scaledFont(13, weight: .medium).foregroundStyle(theme.foregroundMuted)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(ClipTransitionState.durationPresets, id: \.self) { duration in
                            ChoiceChip(title: formatSeconds(duration), selected: transition.duration == duration) {
                                model.setTransitionDuration(duration)
                            }
                        }
                    }
                }
            }
            Text(strings("transition_help")).scaledFont(13).foregroundStyle(theme.foregroundMuted)
            HStack {
                if transition != nil {
                    EditorButton(title: strings("transition_remove"), systemImage: "trash", kind: .tonal) { model.removeTransition() }
                }
                Spacer()
                EditorButton(title: strings("selection_done"), systemImage: "checkmark") { model.clearSelection() }
            }
        }
    }
}

extension ClipTransitionState.Kind {
    var labelKey: String {
        switch self {
        case .fadeBlack: "transition_fade_black"
        case .fadeWhite: "transition_fade_white"
        }
    }
}

/// 프레임 도구: 재생 위치의 프레임을 사진으로 저장하거나 정지 화면으로 넣는다.
struct FramePanel: View {
    @ObservedObject var model: VideoEditorModel
    @Environment(\.strings) private var strings
    @Environment(\.editorTheme) private var theme

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(strings("frame_help")).scaledFont(13).foregroundStyle(theme.foregroundMuted)
            if model.canGrabFrames {
                HStack(spacing: 8) {
                    EditorButton(title: strings("frame_save_photo"), systemImage: "camera", kind: .tonal) { model.grabFrame() }
                        .disabled(model.grabbing)
                    if model.grabbing { ProgressView().tint(theme.accent) }
                }
            }
            let lengths = model.freezeLengths
            if !lengths.isEmpty {
                Text(strings("frame_freeze_length")).scaledFont(13, weight: .medium).foregroundStyle(theme.foregroundMuted)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(lengths, id: \.self) { length in
                            ChoiceChip(title: formatSeconds(length), selected: model.freezeLength == length) { model.freezeLength = length }
                        }
                    }
                }
                EditorButton(title: strings("frame_freeze"), systemImage: "pause.rectangle", kind: .tonal) { model.insertFreezeFrame() }
            }
        }
        .padding(.horizontal, 16)
        .onAppear {
            let lengths = model.freezeLengths
            if !lengths.contains(model.freezeLength), let first = lengths.first { model.freezeLength = first }
        }
    }
}

/// 저장 화면: 해상도·화질·HEVC와 예상 크기.
struct VideoSaveSheet: View {
    @ObservedObject var model: VideoEditorModel
    @Environment(\.strings) private var strings
    @Environment(\.editorTheme) private var theme

    var body: some View {
        let plan = model.selectedExportPlan
        let limit = model.request.export.maxFileSize
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                Text(strings("video_save_title")).scaledFont(20, weight: .bold).foregroundStyle(theme.foreground)
                    .accessibilityAddTraits(.isHeader)
                let resolutions = model.resolutionChoices
                if resolutions.count > 1 {
                    section(strings("video_save_resolution"))
                    HStack(spacing: 8) {
                        ForEach(resolutions, id: \.shortSide) { choice in
                            // 해상도 표기는 언어와 관계없이 같다(Android video_resolution_value).
                            option("\(choice.label)p", selected: model.saveShortSide == choice.shortSide) {
                                model.saveShortSide = choice.shortSide
                            }
                        }
                    }
                }
                let qualities = model.qualityChoices
                if qualities.count > 1 {
                    section(strings("video_save_quality"))
                    HStack(spacing: 8) {
                        ForEach(qualities, id: \.self) { quality in
                            option(strings(quality.labelKey), selected: model.saveQuality == quality) { model.saveQuality = quality }
                        }
                    }
                }
                if model.hevcChoiceAvailable {
                    Toggle(isOn: $model.saveHEVC) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(strings("video_codec_hevc")).scaledFont(15, weight: .medium).foregroundStyle(theme.foreground)
                            Text(strings("video_codec_hevc_help")).scaledFont(13).foregroundStyle(theme.foregroundMuted)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                    .tint(theme.accent)
                    .padding(.top, 4)
                }
                if plan.unreachableBytes != nil, let limit {
                    Label(strings("video_size_unreachable", ByteCountFormatter.string(fromByteCount: limit, countStyle: .file)),
                          systemImage: "exclamationmark.triangle")
                        .scaledFont(13).foregroundStyle(theme.error).fixedSize(horizontal: false, vertical: true)
                } else {
                    Text(strings("video_save_estimate", ByteCountFormatter.string(fromByteCount: plan.estimatedBytes, countStyle: .file)))
                        .scaledFont(14, weight: .medium, monospacedDigit: true).foregroundStyle(theme.foregroundMuted)
                }
                HStack {
                    EditorButton(title: strings("action_cancel"), kind: .tonal) { model.showSaveSheet = false }
                    Spacer()
                    EditorButton(title: strings("action_save"), systemImage: "square.and.arrow.down") { model.saveWithSelection() }
                        .disabled(plan.unreachableBytes != nil)
                }
                .padding(.top, 8)
            }
            .padding(20)
        }
        .background(theme.surface.ignoresSafeArea())
        .sheetSize(.mediumLarge)
        .environment(\.editorTheme, theme)
    }

    private func section(_ title: String) -> some View {
        Text(title).scaledFont(15, weight: .semibold).foregroundStyle(theme.foreground).padding(.top, 4)
    }

    private func option(_ title: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title).scaledFont(15, weight: .semibold).foregroundStyle(theme.foreground).lineLimit(1).minimumScaleFactor(0.8)
                .frame(maxWidth: .infinity, minHeight: 48)
                .background(theme.raised, in: RoundedRectangle(cornerRadius: theme.radius))
                .overlay { RoundedRectangle(cornerRadius: theme.radius).strokeBorder(theme.accent, lineWidth: selected ? 2 : 0) }
                .contentShape(Rectangle())
        }
        .buttonStyle(PressFadeStyle())
        .accessibilityAddTraits(selected ? [.isSelected] : [])
    }
}

extension VideoQuality {
    var labelKey: String { "video_quality_\(rawValue)" }
}
