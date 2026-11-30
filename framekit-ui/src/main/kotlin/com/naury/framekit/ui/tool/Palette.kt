package com.naury.framekit.ui.tool

import com.naury.framekit.ui.component.horizontalFadingEdges
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.naury.framekit.ui.component.DialogAction
import com.naury.framekit.ui.component.DialogActionStyle
import com.naury.framekit.ui.component.FrameKitDialog
import com.naury.framekit.ui.design.FrameKitTheme
import com.naury.framekit.ui.R
import com.naury.kinetica.ui.KColorPicker

/** 텍스트와 그리기에 제공하는 색상. */
public val PaletteColors: List<Int> = listOf(
    0xFFFFFFFF, 0xFF000000, 0xFF8E8E93, 0xFFFF3B30, 0xFFFF9500, 0xFFFFCC00,
    0xFF34C759, 0xFF00C7BE, 0xFF007AFF, 0xFF5856D6, 0xFFAF52DE, 0xFFFF2D55,
).map { it.toInt() }

/** [ColorPalette]가 보여 줄 색(0xAARRGGBB). 편집기가 호스트의 색 견본으로 바꿔 제공한다. 기본은 [PaletteColors]. */
public val LocalPaletteColors: ProvidableCompositionLocal<List<Int>> = staticCompositionLocalOf { PaletteColors }

// PaletteColors와 같은 순서의 색 이름. 화면 읽기 프로그램이 번호 대신 색 이름을 읽는다.
private val PaletteNames = listOf(
    R.string.framekit_color_white, R.string.framekit_color_black, R.string.framekit_color_gray,
    R.string.framekit_color_red, R.string.framekit_color_orange, R.string.framekit_color_yellow,
    R.string.framekit_color_green, R.string.framekit_color_teal, R.string.framekit_color_blue,
    R.string.framekit_color_indigo, R.string.framekit_color_purple, R.string.framekit_color_pink,
)

/**
 * 색상 견본 행. 견본은 [LocalPaletteColors]를 따른다. 선택 상태가 색상에만 의존하지 않도록 선택된 견본에 링과 체크를 표시한다.
 * 견본은 36dp로 보이지만 누르는 영역은 48dp다. 마지막 견본은 색을 직접 고르는 창을 열고, 견본에 없는 색이 선택돼 있으면 그 색을 보여 준다.
 * 직접 고른 색은 창에서 완료를 눌렀을 때 한 번만 [onSelect]로 알린다. 알파는 [selected]의 값을 그대로 둔다.
 */
@Composable
public fun ColorPalette(selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val scroll = rememberScrollState()
    Row(
        modifier = modifier.horizontalFadingEdges(scroll).horizontalScroll(scroll).padding(horizontal = 16.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val palette = LocalPaletteColors.current
        palette.forEachIndexed { index, argb ->
            // 기본 견본에 있는 색은 이름으로, 호스트가 더한 색은 번호로 읽는다.
            val description = PaletteNames.getOrNull(PaletteColors.indexOf(argb))?.let { stringResource(it) } ?: stringResource(R.string.framekit_color_swatch, index + 1)
            Swatch(Brush.linearGradient(listOf(Color(argb), Color(argb))), argb == selected, isLight(argb), description) { onSelect(argb) }
        }
        val custom = palette.none { it == selected }
        var picking by rememberSaveable { mutableStateOf(false) }
        Swatch(
            fill = if (custom) Brush.linearGradient(listOf(Color(selected), Color(selected))) else HueBrush,
            isSelected = custom,
            light = isLight(selected),
            description = stringResource(R.string.framekit_color_custom),
        ) { picking = true }
        if (picking) CustomColorDialog(selected, onDone = { picking = false; onSelect(it) }, onDismiss = { picking = false })
    }
}

@Composable
private fun Swatch(fill: Brush, isSelected: Boolean, light: Boolean, description: String, onClick: () -> Unit) {
    val colors = FrameKitTheme.colors
    Box(
        Modifier
            .size(48.dp)
            .semantics { contentDescription = description }
            .selectable(selected = isSelected, role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(36.dp)
                .border(if (isSelected) 2.dp else 1.dp, if (isSelected) colors.accent else colors.raised, CircleShape)
                .padding(4.dp)
                .background(fill, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (isSelected) {
                Icon(Icons.Filled.Check, contentDescription = null, tint = if (light) Color.Black else Color.White, modifier = Modifier.size(16.dp))
            }
        }
    }
}

// 끄는 동안 편집 기록이 쌓이지 않도록 창 안에서만 바꾸고 완료할 때 한 번 넘긴다.
@Composable
private fun CustomColorDialog(initial: Int, onDone: (Int) -> Unit, onDismiss: () -> Unit) {
    var color by remember { mutableStateOf(Color(initial)) }
    FrameKitDialog(
        title = stringResource(R.string.framekit_color_custom),
        actions = listOf(
            DialogAction(stringResource(R.string.framekit_action_done), DialogActionStyle.PRIMARY) { onDone(color.toArgb()) },
            DialogAction(stringResource(R.string.framekit_action_cancel), DialogActionStyle.SECONDARY, onClick = onDismiss),
        ),
        onDismiss = onDismiss,
    ) {
        // 견본 줄이 이미 있으므로 프리셋은 두지 않는다.
        KColorPicker(color, { color = it }, presets = emptyList(), showAlpha = false)
    }
}

private val HueBrush = Brush.sweepGradient(
    listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red),
)

private fun isLight(argb: Int): Boolean {
    val r = (argb shr 16) and 0xFF
    val g = (argb shr 8) and 0xFF
    val b = argb and 0xFF
    return r * 299 + g * 587 + b * 114 > 150_000
}
