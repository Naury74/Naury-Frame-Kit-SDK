import SwiftUI

/// 틀 비율, 바탕(색·흐림), 여백. 처음 켤 때는 흰 바탕, 여백 없음으로 시작한다.
struct PhotoCanvasPanel: View {
    @ObservedObject var model: EditorModel
    @Environment(\.strings) private var strings
    @Environment(\.editorTheme) private var theme

    var body: some View {
        let canvas = model.displayed.canvas
        VStack(alignment: .leading, spacing: 8) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ChoiceChip(title: strings("photo_canvas_none"), selected: canvas == nil) { model.setCanvas { $0 = nil } }
                    ForEach(Array(PhotoCanvasSpec.presets.enumerated()), id: \.offset) { _, ratio in
                        ChoiceChip(title: ratio.map { "\($0.0):\($0.1)" } ?? strings("photo_canvas_original"),
                                   selected: canvas != nil && canvas?.aspectWidth == ratio?.0 && canvas?.aspectHeight == ratio?.1) {
                            model.setCanvas { current in
                                var next = current ?? PhotoCanvasSpec()
                                next.aspectWidth = ratio?.0
                                next.aspectHeight = ratio?.1
                                current = next
                            }
                        }
                    }
                }
                .padding(.horizontal, 16)
            }
            if let canvas {
                HStack(spacing: 8) {
                    ChoiceChip(title: strings("photo_canvas_color"), selected: canvas.blurStrength == nil) {
                        model.setCanvas { $0?.blurStrength = nil }
                    }
                    ChoiceChip(title: strings("photo_canvas_blur"), selected: canvas.blurStrength != nil) {
                        model.setCanvas { current in
                            let strength = current?.blurStrength ?? PhotoCanvasSpec.defaultBlur
                            current?.blurStrength = strength
                        }
                    }
                }
                .padding(.horizontal, 16)
                if let strength = canvas.blurStrength {
                    ValueSlider(label: strings("photo_canvas_blur_strength"), value: strength * 100,
                                range: PhotoCanvasSpec.blurRange.lowerBound * 100...PhotoCanvasSpec.blurRange.upperBound * 100,
                                format: { "\(Int($0.rounded()))" },
                                onChange: { v in model.setCanvas { $0?.blurStrength = v.rounded() / 100 } })
                } else {
                    ColorPalette(selected: canvas.backgroundARGB) { argb in model.setCanvas { $0?.backgroundARGB = argb } }
                }
                ValueSlider(label: strings("photo_canvas_margin"), value: canvas.margin * 100, range: 0...PhotoCanvasSpec.maxMargin * 100,
                            format: { "\(Int($0.rounded()))" },
                            onChange: { v in model.setCanvas { $0?.margin = v.rounded() / 100 } })
            }
            Text(strings("photo_canvas_help")).scaledFont(13).foregroundStyle(theme.foregroundMuted).padding(.horizontal, 16)
        }
    }
}
