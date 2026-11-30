package com.naury.framekit.ui.tool

import com.naury.framekit.core.overlay.PrivacyEffect
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.naury.framekit.ui.component.ChoiceChips
import com.naury.framekit.ui.component.ValueSlider
import com.naury.framekit.ui.design.FrameKitTheme
import com.naury.framekit.ui.R
import com.naury.kinetica.ui.KButton
import com.naury.kinetica.ui.KTone
import com.naury.kinetica.ui.KVariant
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Face
import kotlin.math.roundToInt

@Deprecated("이전 판과의 바이너리 호환용", level = DeprecationLevel.HIDDEN)
@Composable
public fun PrivacyToolPanel(
    settings: PrivacySettings,
    onChange: ((PrivacySettings) -> PrivacySettings) -> Unit,
    modifier: Modifier = Modifier,
    shapes: List<PrivacyShape> = PrivacyShape.entries,
) {
    PrivacyToolPanel(settings, onChange, modifier, shapes, onFindFaces = null)
}

/**
 * 모자이크/블러, 마스크 모양과 강도. 마스크는 캔버스에 한 손가락으로 그린다.
 *
 * @param onFindFaces 사진 속 얼굴마다 지금 설정의 마스크를 놓는다. `null`이면 "얼굴 찾기"를 숨긴다.
 * @param findingFaces 얼굴을 찾는 중이면 `true`. 그동안 "얼굴 찾기"를 누를 수 없다.
 */
@Composable
public fun PrivacyToolPanel(
    settings: PrivacySettings,
    onChange: ((PrivacySettings) -> PrivacySettings) -> Unit,
    modifier: Modifier = Modifier,
    shapes: List<PrivacyShape> = PrivacyShape.entries,
    onFindFaces: (() -> Unit)? = null,
    findingFaces: Boolean = false,
) {
    Column(modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        if (onFindFaces != null) {
            KButton(
                text = stringResource(if (findingFaces) R.string.framekit_privacy_finding_faces else R.string.framekit_privacy_find_faces),
                onClick = { if (!findingFaces) onFindFaces() },
                variant = KVariant.Tonal,
                tone = KTone.Neutral,
                icon = Icons.Filled.Face,
                loading = findingFaces,
                fullWidth = true,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
            )
        }
        ChoiceChips(
            options = listOf(true, false),
            selected = settings.mosaic,
            label = { stringResource(if (it) R.string.framekit_privacy_mosaic else R.string.framekit_privacy_blur) },
            onSelect = { mosaic -> onChange { it.copy(mosaic = mosaic) } },
        )
        ChoiceChips(
            options = shapes,
            selected = settings.shape,
            label = {
                stringResource(
                    when (it) {
                        PrivacyShape.BRUSH -> R.string.framekit_privacy_brush
                        PrivacyShape.RECTANGLE -> R.string.framekit_privacy_rectangle
                        PrivacyShape.ELLIPSE -> R.string.framekit_privacy_ellipse
                    },
                )
            },
            onSelect = { shape -> onChange { it.copy(shape = shape) } },
            modifier = Modifier.padding(top = 8.dp),
        )
        ValueSlider(
            label = stringResource(R.string.framekit_privacy_strength),
            value = (settings.strength * 100).toFloat(),
            valueRange = 0f..100f,
            onValueChange = { value -> onChange { it.copy(strength = value / 100.0) } },
            onValueChangeFinished = {},
            formatValue = { it.roundToInt().toString() },
            resetValue = 40f,
            modifier = Modifier.padding(top = 4.dp),
        )
        if (settings.shape == PrivacyShape.BRUSH) {
            ValueSlider(
                label = stringResource(R.string.framekit_privacy_brush_size),
                value = (settings.brushWidthShortEdgeRatio * 1000).toFloat(),
                valueRange = 20f..150f,
                onValueChange = { value -> onChange { it.copy(brushWidthShortEdgeRatio = value / 1000.0) } },
                onValueChangeFinished = {},
                formatValue = { it.roundToInt().toString() },
                resetValue = 60f,
            )
        }
        if (!settings.mosaic) {
            Text(
                stringResource(R.string.framekit_privacy_help),
                color = FrameKitTheme.colors.foregroundMuted,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
    }
}

/** 가리기 도구의 마스크 종류. */
public enum class PrivacyShape { BRUSH, RECTANGLE, ELLIPSE }

/**
 * 가리기 도구 설정.
 *
 * @property strength `0..1`. 모자이크 블록 크기 또는 블러 반경에 대응한다.
 * @property brushWidthShortEdgeRatio 캔버스 짧은 변 대비 브러시 지름.
 */
public data class PrivacySettings(
    val mosaic: Boolean = true,
    val shape: PrivacyShape = PrivacyShape.BRUSH,
    val strength: Double = 0.4,
    val brushWidthShortEdgeRatio: Double = 0.06,
) {
    public fun effect(): PrivacyEffect = if (mosaic) {
        PrivacyEffect.Mosaic(MIN_BLOCK + strength * (MAX_BLOCK - MIN_BLOCK))
    } else {
        PrivacyEffect.Blur(MIN_BLUR + strength * (MAX_BLUR - MIN_BLUR))
    }

    private companion object {
        const val MIN_BLOCK = 0.01
        const val MAX_BLOCK = 0.08
        const val MIN_BLUR = 0.005
        const val MAX_BLUR = 0.05
    }
}
