package com.naury.framekit.ui.design

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.naury.kinetica.ui.SurfaceStyle
import com.naury.kinetica.ui.kSurface

/**
 * FrameKit 화면의 떠 있는 버튼·묶음에 쓰는 공통 표면. 테마(어두움·밝음)에 맞춰 채움과 테두리를 고른다.
 *
 * @param tint 채움 색. `null`이면 테마 기본값. 주요 동작(저장·완료)은 강조색을 넘긴다.
 */
@Composable
public fun Modifier.frameKitGlass(shape: Shape = CircleShape, tint: Color? = null): Modifier {
    val colors = FrameKitTheme.colors
    val dark = colors.isDark
    val surface = SurfaceStyle.Solid(
        color = tint ?: if (dark) Color.White.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.72f),
        contentColor = colors.foreground,
        background = colors.background,
        border = if (dark) Color.White.copy(alpha = 0.32f) else Color.White.copy(alpha = 0.95f),
        borderEnd = if (dark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.08f),
        borderWidth = 0.75.dp,
        elevation = 6.dp,
        sheen = Color.White.copy(alpha = if (dark) 0.10f else 0.35f),
        shadowColor = Color.Black.copy(alpha = 0.25f),
    )
    // kSurface는 자르지 않으므로 눌림 표시가 모양 밖으로 나가지 않게 자른다.
    return this.kSurface(surface, shape).clip(shape)
}
