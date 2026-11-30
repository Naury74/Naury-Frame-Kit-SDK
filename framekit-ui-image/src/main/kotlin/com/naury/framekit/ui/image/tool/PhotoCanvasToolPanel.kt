package com.naury.framekit.ui.image.tool

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.naury.framekit.core.canvas.CanvasBackground
import com.naury.framekit.core.canvas.PhotoCanvas
import com.naury.framekit.ui.component.ChoiceChips
import com.naury.framekit.ui.component.ValueSlider
import com.naury.framekit.ui.design.FrameKitTheme
import com.naury.framekit.ui.image.R
import com.naury.framekit.ui.tool.ColorPalette
import kotlin.math.roundToInt

/** 비율 칩 하나. [on]이 `false`면 틀 없음, [ratio]가 `null`이면 사진 비율이다. */
private data class CanvasChoice(val on: Boolean, val ratio: Pair<Int, Int>?)

/** 틀 비율, 바탕(색·흐림), 여백. 처음 켤 때는 흰 바탕, 여백 없음으로 시작한다. */
@Composable
internal fun PhotoCanvasToolPanel(canvas: PhotoCanvas?, onChange: ((PhotoCanvas?) -> PhotoCanvas?) -> Unit, modifier: Modifier = Modifier) {
    val options = listOf(CanvasChoice(false, null)) + PhotoCanvas.presets.map { CanvasChoice(true, it) }
    val selected = canvas?.let { CanvasChoice(true, it.aspectWidth?.let { w -> it.aspectHeight?.let { h -> w to h } }) } ?: CanvasChoice(false, null)
    val none = stringResource(R.string.framekit_photo_canvas_none)
    val original = stringResource(R.string.framekit_photo_canvas_original)
    Column(modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        ChoiceChips(
            options = options,
            selected = selected,
            label = { choice -> if (!choice.on) none else choice.ratio?.let { "${it.first}:${it.second}" } ?: original },
            onSelect = { choice ->
                onChange { current ->
                    if (!choice.on) null else (current ?: PhotoCanvas()).copy(aspectWidth = choice.ratio?.first, aspectHeight = choice.ratio?.second)
                }
            },
        )
        if (canvas != null) {
            val blur = canvas.background as? CanvasBackground.Blur
            ChoiceChips(
                options = listOf(false, true),
                selected = blur != null,
                label = { stringResource(if (it) R.string.framekit_photo_canvas_blur else R.string.framekit_photo_canvas_color) },
                onSelect = { useBlur ->
                    onChange { current ->
                        current?.copy(background = if (useBlur) CanvasBackground.Blur() else CanvasBackground.Solid(PhotoCanvas.DEFAULT_BACKGROUND_ARGB))
                    }
                },
                modifier = Modifier.padding(top = 8.dp),
            )
            if (blur != null) {
                ValueSlider(
                    label = stringResource(R.string.framekit_photo_canvas_blur_strength),
                    value = (blur.strength * PERCENT).toFloat(),
                    valueRange = (CanvasBackground.Blur.MIN_STRENGTH * PERCENT).toFloat()..(CanvasBackground.Blur.MAX_STRENGTH * PERCENT).toFloat(),
                    onValueChange = { value -> onChange { it?.copy(background = CanvasBackground.Blur(value.roundToInt() / PERCENT)) } },
                    onValueChangeFinished = {},
                    formatValue = { it.roundToInt().toString() },
                    resetValue = (CanvasBackground.Blur.DEFAULT_STRENGTH * PERCENT).toFloat(),
                )
            } else {
                val solid = canvas.background as? CanvasBackground.Solid
                ColorPalette(
                    selected = solid?.argb ?: PhotoCanvas.DEFAULT_BACKGROUND_ARGB,
                    onSelect = { argb -> onChange { it?.copy(background = CanvasBackground.Solid(argb)) } },
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            ValueSlider(
                label = stringResource(R.string.framekit_photo_canvas_margin),
                value = (canvas.margin * PERCENT).toFloat(),
                valueRange = 0f..(PhotoCanvas.MAX_MARGIN * PERCENT).toFloat(),
                onValueChange = { value -> onChange { it?.copy(margin = value.roundToInt() / PERCENT) } },
                onValueChangeFinished = {},
                formatValue = { it.roundToInt().toString() },
            )
        }
        Text(
            stringResource(R.string.framekit_photo_canvas_help),
            color = FrameKitTheme.colors.foregroundMuted,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

// 슬라이더는 짧은 변 대비 비율을 백분율 정수로 보여 준다.
private const val PERCENT = 100.0
