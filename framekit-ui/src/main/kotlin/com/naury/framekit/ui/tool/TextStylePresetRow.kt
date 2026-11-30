package com.naury.framekit.ui.tool

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.naury.framekit.core.overlay.TextStylePreset
import com.naury.framekit.core.overlay.TextStylePresets
import com.naury.framekit.core.overlay.TextStyleSpec
import com.naury.framekit.ui.R
import com.naury.framekit.ui.catalog.CatalogUi
import com.naury.framekit.ui.catalog.LocalCatalogUi
import com.naury.framekit.ui.component.horizontalFadingEdges
import com.naury.framekit.ui.design.FrameKitTheme
import com.naury.kinetica.ui.KSelectionBadge

/**
 * 텍스트 스타일 프리셋 줄. 누르면 [onStyle]로 프리셋을 한 번에 적용한다. 지금 모양과 같은 프리셋을 고른 것으로 표시한다.
 */
@Composable
internal fun TextStylePresetRow(style: TextStyleSpec, onStyle: ((TextStyleSpec) -> TextStyleSpec) -> Unit) {
    val catalog = LocalCatalogUi.current
    val presets = catalog.textStylePresets
    if (presets.isEmpty()) return
    val colors = FrameKitTheme.colors
    val listState = rememberLazyListState()
    LazyRow(
        state = listState,
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(top = 8.dp).horizontalFadingEdges(listState).selectableGroup(),
    ) {
        items(presets, key = { it.id }) { preset ->
            val selected = TextStylePresets.matches(preset.style, style)
            val label = catalog.textStyleLabel(preset.id) ?: builtInLabel(preset.id)?.let { stringResource(it) } ?: preset.id
            val borderWidth by animateDpAsState(if (selected) 2.5.dp else 0.dp, label = "text-style-border")
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .width(TILE_SIZE)
                    .selectable(selected = selected, role = Role.RadioButton) { onStyle { TextStylePresets.apply(preset.style, it) } },
            ) {
                Box(
                    Modifier
                        .size(TILE_SIZE)
                        .clip(MaterialTheme.shapes.medium)
                        // 흰 글자 프리셋도 보이도록 화면 밝기와 상관없이 어두운 바탕에 보여 준다.
                        .background(SAMPLE_BACKDROP)
                        .then(if (borderWidth > 0.dp) Modifier.border(borderWidth, colors.accent, MaterialTheme.shapes.medium) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    PresetSample(preset, catalog)
                    if (selected) {
                        KSelectionBadge(
                            selected = true,
                            modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).clearAndSetSemantics {},
                            size = 16.dp,
                        )
                    }
                }
                Text(
                    label,
                    color = if (selected) colors.foreground else colors.foregroundMuted,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

/** 프리셋 모양으로 그린 짧은 글자. 꾸밈 크기는 저장 값과 같은 비율(글자 크기 대비)로 줄여 그린다. */
@Composable
private fun PresetSample(preset: TextStylePreset, catalog: CatalogUi) {
    val spec = preset.style
    val density = LocalDensity.current
    val textPx = with(density) { SAMPLE_SIZE.toPx() }
    // 저장 값은 캔버스 높이 비율이라, 글자 크기를 기준으로 캔버스 높이를 되돌려 같은 비율로 맞춘다.
    val unit = textPx / spec.fontSizeHeightRatio.toFloat().coerceAtLeast(0.01f)
    val (family, weight) = fontOf(spec.fontId, catalog)
    val base = TextStyle(
        fontFamily = family,
        fontWeight = weight,
        fontSize = SAMPLE_SIZE,
        letterSpacing = spec.letterSpacingEm.em,
        textAlign = TextAlign.Center,
    )
    val background = spec.background
    val padding = with(density) { ((background?.paddingHeightRatio ?: 0.0) * unit).toFloat().toDp() }
    val corner = with(density) { ((background?.cornerHeightRatio ?: 0.0) * unit).toFloat().toDp() }
    Box(
        Modifier
            .then(if (background != null) Modifier.background(Color(background.colorArgb), RoundedCornerShape(corner)) else Modifier)
            .padding(horizontal = padding.coerceAtLeast(2.dp), vertical = padding),
        contentAlignment = Alignment.Center,
    ) {
        spec.stroke?.let { stroke ->
            Text(
                SAMPLE_TEXT,
                style = base.copy(color = Color(stroke.colorArgb), drawStyle = Stroke(width = (stroke.widthHeightRatio * unit).toFloat())),
                maxLines = 1,
            )
        }
        val shadow = spec.shadow?.let {
            Shadow(Color(it.colorArgb), Offset((it.offsetXHeightRatio * unit).toFloat(), (it.offsetYHeightRatio * unit).toFloat()), (it.blurHeightRatio * unit).toFloat())
        }
        Text(SAMPLE_TEXT, style = base.copy(color = Color(spec.colorArgb), shadow = shadow), maxLines = 1)
    }
}

private fun fontOf(id: String, catalog: CatalogUi): Pair<FontFamily, FontWeight> {
    catalog.typeface(id)?.let { return FontFamily(it) to FontWeight.Normal }
    return when (id) {
        "sans-bold" -> FontFamily.SansSerif to FontWeight.Bold
        "serif" -> FontFamily.Serif to FontWeight.Normal
        "serif-bold" -> FontFamily.Serif to FontWeight.Bold
        "mono" -> FontFamily.Monospace to FontWeight.Normal
        "handwriting" -> FontFamily.Cursive to FontWeight.Normal
        else -> FontFamily.SansSerif to FontWeight.Normal
    }
}

private fun builtInLabel(id: String): Int? = when (id) {
    "classic" -> R.string.framekit_text_style_classic
    "outline" -> R.string.framekit_text_style_outline
    "label" -> R.string.framekit_text_style_label
    "caption" -> R.string.framekit_text_style_caption
    "highlight" -> R.string.framekit_text_style_highlight
    "neon" -> R.string.framekit_text_style_neon
    "elegant" -> R.string.framekit_text_style_elegant
    "mono" -> R.string.framekit_text_style_mono
    else -> null
}

private const val SAMPLE_TEXT = "Aa"
private val SAMPLE_SIZE = 20.sp
private val TILE_SIZE = 60.dp
private val SAMPLE_BACKDROP = Color(0xFF48484A)
