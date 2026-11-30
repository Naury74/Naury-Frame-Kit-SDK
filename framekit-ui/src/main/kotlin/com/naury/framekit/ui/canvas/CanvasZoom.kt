package com.naury.framekit.ui.canvas

import androidx.annotation.RestrictTo
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.naury.framekit.ui.R
import com.naury.framekit.ui.design.FrameKitTheme
import com.naury.kinetica.ui.KButton
import com.naury.kinetica.ui.KButtonSize
import com.naury.kinetica.ui.KTone
import com.naury.kinetica.ui.KVariant
import kotlin.math.min
import kotlin.math.roundToInt

/** 사진·영상 편집 캔버스의 화면 확대 값. 편집 결과에는 영향이 없다. */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
public object CanvasZoom {
    /** 최대 배율. 최소는 1(화면에 맞춘 크기)이다. */
    public const val MAX_ZOOM: Float = 5f

    /** 두 번 탭할 때의 배율. */
    public const val DOUBLE_TAP_ZOOM: Float = 2.5f

    /**
     * 확대 전 좌표의 [target] 사각형이 [size] 영역(둘레 [padding] px 제외)을 채우는 배율. 1..[MAX_ZOOM]이다.
     * 크기가 0인 [target]이면 1이다. 자르기 영역을 줄였을 때 남은 부분을 크게 보여 주는 데 쓴다.
     */
    public fun fitScale(target: Rect, size: Size, padding: Float): Float {
        if (target.width <= 0f || target.height <= 0f) return 1f
        val width = (size.width - 2 * padding).coerceAtLeast(1f)
        val height = (size.height - 2 * padding).coerceAtLeast(1f)
        return min(width / target.width, height / target.height).coerceIn(1f, MAX_ZOOM)
    }

    internal const val ZOOMED_THRESHOLD = 1.01f
}

/**
 * 확대 중일 때 지금 배율을 보여 주고 누르면 맞춘 크기로 돌아가는 버튼. [zoom]이 1배면 그리지 않는다.
 * 두 손가락 제스처를 모르는 사용자도 확대에서 빠져나올 수 있게 한다.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
@Composable
public fun ZoomResetButton(zoom: Float, onReset: () -> Unit, modifier: Modifier = Modifier) {
    if (zoom <= CanvasZoom.ZOOMED_THRESHOLD) return
    val colors = FrameKitTheme.colors
    KButton(
        stringResource(R.string.framekit_zoom_fit, (zoom * 100).roundToInt()),
        onClick = onReset,
        modifier = modifier.padding(8.dp).background(colors.surface.copy(alpha = 0.86f), MaterialTheme.shapes.small),
        variant = KVariant.Text,
        tone = KTone.Neutral,
        size = KButtonSize.Small,
    )
}
