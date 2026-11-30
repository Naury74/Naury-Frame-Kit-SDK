package com.naury.framekit.ui.tool

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.naury.framekit.core.overlay.TextAnimation
import com.naury.framekit.core.overlay.TextAnimationEffect
import com.naury.framekit.ui.R
import com.naury.framekit.ui.component.ChoiceChips
import com.naury.framekit.ui.component.ValueSlider
import java.util.Locale
import kotlin.math.roundToLong

/**
 * 시간이 정해진 텍스트의 등장·퇴장 효과와 효과 시간을 고른다. 효과를 고르면 그 아래에 시간 슬라이더가 나온다.
 *
 * @param animation 지금 효과.
 * @param onChange 바뀐 효과. 시간은 [TextAnimation.MIN_DURATION_US]..[TextAnimation.MAX_DURATION_US] 안, 0.1초 단위다.
 * @param onChangeFinished 시간 슬라이더에서 손을 뗐을 때.
 * @param effects 고를 수 있는 효과. [TextAnimationEffect.NONE]은 늘 맨 앞에 둔다.
 */
@Composable
public fun TextAnimationPanel(
    animation: TextAnimation,
    onChange: (TextAnimation) -> Unit,
    modifier: Modifier = Modifier,
    onChangeFinished: () -> Unit = {},
    effects: List<TextAnimationEffect> = TextAnimationEffect.entries,
) {
    val options = listOf(TextAnimationEffect.NONE) + effects.filter { it != TextAnimationEffect.NONE }
    Column(modifier.fillMaxWidth()) {
        SectionLabel(stringResource(R.string.framekit_text_animation_enter))
        ChoiceChips(options = options, selected = animation.enter, label = { stringResource(it.labelRes()) }, onSelect = { onChange(animation.copy(enter = it)) })
        if (animation.enter != TextAnimationEffect.NONE) {
            DurationSlider(R.string.framekit_text_animation_enter_duration, animation.enterDurationUs, onChangeFinished) { onChange(animation.copy(enterDurationUs = it)) }
        }
        SectionLabel(stringResource(R.string.framekit_text_animation_exit))
        ChoiceChips(options = options, selected = animation.exit, label = { stringResource(it.labelRes()) }, onSelect = { onChange(animation.copy(exit = it)) })
        if (animation.exit != TextAnimationEffect.NONE) {
            DurationSlider(R.string.framekit_text_animation_exit_duration, animation.exitDurationUs, onChangeFinished) { onChange(animation.copy(exitDurationUs = it)) }
        }
    }
}

@Composable
private fun DurationSlider(label: Int, durationUs: Long, onFinished: () -> Unit, onChange: (Long) -> Unit) {
    val min = TextAnimation.MIN_DURATION_US / 1_000_000f
    val max = TextAnimation.MAX_DURATION_US / 1_000_000f
    ValueSlider(
        label = stringResource(label),
        value = (durationUs / 1_000_000f).coerceIn(min, max),
        valueRange = min..max,
        // 0.1초 단위로 맞춰 미리보기와 저장이 같은 값을 쓰게 한다.
        onValueChange = { onChange(((it * 10).roundToLong() * 100_000).coerceIn(TextAnimation.MIN_DURATION_US, TextAnimation.MAX_DURATION_US)) },
        onValueChangeFinished = onFinished,
        formatValue = { String.format(Locale.ROOT, "%.1fs", it) },
        resetValue = TextAnimation.DEFAULT_DURATION_US / 1_000_000f,
    )
}

private fun TextAnimationEffect.labelRes(): Int = when (this) {
    TextAnimationEffect.NONE -> R.string.framekit_text_effect_none
    TextAnimationEffect.FADE -> R.string.framekit_text_effect_fade
    TextAnimationEffect.SLIDE_UP -> R.string.framekit_text_effect_slide_up
    TextAnimationEffect.POP -> R.string.framekit_text_effect_pop
    TextAnimationEffect.TYPEWRITER -> R.string.framekit_text_effect_typewriter
}
