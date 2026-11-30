package com.naury.framekit.ui.motion.editor

import com.naury.framekit.core.overlay.ImageOverlay
import com.naury.framekit.core.overlay.TextAnimation
import com.naury.framekit.core.overlay.TextAnimationEffect
import com.naury.framekit.motion.model.MotionOverlay
import com.naury.framekit.motion.model.OverlayAnimation

/**
 * 텍스트의 등장 효과를 [MotionOverlay.textAnimation] 하나로 다룬다.
 *
 * 이전 판에서 텍스트에 고른 등장 움직임([OverlayAnimation.isEntrance])은 같은 곡선·시간의 등장 효과로 옮겨, 텍스트 패널이 등장을 한 곳에서만 보여 주게 한다.
 * 결과가 효과 시간보다 길면 옮겨도 그려지는 모습은 같다.
 */
internal object MotionTextAnimation {

    /** 텍스트 패널의 움직임 줄에 보일 항목. 등장 효과는 등장·퇴장 줄에서 고른다. */
    val textMovements: List<OverlayAnimation> = OverlayAnimation.entries.filter { !it.isEntrance }

    /** 패널에 보일 등장·퇴장 효과. 아직 옮기지 않은 이전 등장 움직임도 등장 효과로 보여 준다. */
    fun view(item: MotionOverlay): TextAnimation = migrated(item).textAnimation

    /** 텍스트의 이전 등장 움직임을 등장 효과로 옮긴다. 텍스트가 아니거나 옮길 것이 없으면 그대로다. */
    fun migrated(item: MotionOverlay): MotionOverlay {
        if (item.overlay !is ImageOverlay.Text || !item.animation.isEntrance || item.textAnimation.enter != TextAnimationEffect.NONE) return item
        // MotionRenderer의 이전 등장 움직임 시간과 같다.
        val (effect, durationUs) = when (item.animation) {
            OverlayAnimation.FADE_IN -> TextAnimationEffect.FADE to 500_000L
            OverlayAnimation.POP -> TextAnimationEffect.POP to 450_000L
            else -> TextAnimationEffect.SLIDE_UP to 500_000L
        }
        return item.copy(animation = OverlayAnimation.NONE, textAnimation = item.textAnimation.copy(enter = effect, enterDurationUs = durationUs))
    }
}
