package com.naury.framekit.core.overlay

import com.naury.framekit.core.geometry.PointN
import com.naury.framekit.core.video.TimeRangeUs

/** 텍스트가 나타나거나 사라질 때의 효과. */
public enum class TextAnimationEffect {
    NONE,

    /** 불투명도만 바뀐다. */
    FADE,

    /** 아래에서 올라오며 나타나고, 위로 올라가며 사라진다. 이동 거리는 캔버스 높이의 [TextAnimations.SLIDE_DISTANCE]다. */
    SLIDE_UP,

    /** 작게 시작해 살짝 넘쳤다가 제 크기가 되고, 사라질 때는 거꾸로 줄어든다. */
    POP,

    /** 글자가 앞에서부터 하나씩 나타나고, 사라질 때는 뒤에서부터 지워진다. 텍스트에만 적용된다. */
    TYPEWRITER,
}

/**
 * 시간이 정해진 텍스트의 등장·퇴장 효과.
 *
 * 효과 시간은 오버레이 구간 안에서 쓴다. 두 시간의 합이 구간보다 길면 같은 비율로 줄인다([TextAnimations.frame]).
 *
 * @property enter 나타날 때 효과.
 * @property exit 사라질 때 효과.
 * @property enterDurationUs 나타나는 시간(µs, [MIN_DURATION_US]..[MAX_DURATION_US]). [enter]가 [TextAnimationEffect.NONE]이면 쓰지 않는다.
 * @property exitDurationUs 사라지는 시간(µs, [MIN_DURATION_US]..[MAX_DURATION_US]). [exit]가 [TextAnimationEffect.NONE]이면 쓰지 않는다.
 */
public data class TextAnimation(
    val enter: TextAnimationEffect = TextAnimationEffect.NONE,
    val exit: TextAnimationEffect = TextAnimationEffect.NONE,
    val enterDurationUs: Long = DEFAULT_DURATION_US,
    val exitDurationUs: Long = DEFAULT_DURATION_US,
) {
    /** 등장·퇴장 효과가 모두 없으면 `true`. */
    public val isNone: Boolean get() = enter == TextAnimationEffect.NONE && exit == TextAnimationEffect.NONE

    public companion object {
        public const val DEFAULT_DURATION_US: Long = 500_000
        public const val MIN_DURATION_US: Long = 100_000
        public const val MAX_DURATION_US: Long = 3_000_000

        /** 효과 없음. */
        public val NONE: TextAnimation = TextAnimation()
    }
}

/**
 * 한 순간의 효과 상태. 원래 배치에 곱하거나 더한다.
 *
 * @property opacity 불투명도 배율, `0..1`.
 * @property scale 크기 배율. `0`보다 크다.
 * @property offsetY 중심 세로 이동(캔버스 높이 비율, 아래가 양수).
 * @property reveal 보이는 글자 비율, `0..1`. [TextAnimations.revealedLength]로 글자 수를 구한다.
 */
public data class TextAnimationFrame(
    val opacity: Double = 1.0,
    val scale: Double = 1.0,
    val offsetY: Double = 0.0,
    val reveal: Double = 1.0,
) {
    /** 원래 모습과 같으면 `true`. */
    public val isIdentity: Boolean get() = opacity == 1.0 && scale == 1.0 && offsetY == 0.0 && reveal >= 1.0

    public companion object {
        public val IDENTITY: TextAnimationFrame = TextAnimationFrame()
    }
}

/**
 * 등장·퇴장 효과 계산. 미리보기와 저장, Android와 iOS가 이 계산을 같이 쓴다.
 */
public object TextAnimations {
    /** [TextAnimationEffect.SLIDE_UP]의 이동 거리(캔버스 높이 비율). */
    public const val SLIDE_DISTANCE: Double = 0.12

    private const val MIN_POP_SCALE = 0.05

    /**
     * [range] 동안 보이는 오버레이의 [timeUs] 시각 효과 상태. 구간 밖이거나 효과가 없으면 [TextAnimationFrame.IDENTITY]다.
     *
     * 효과 시간은 [TextAnimation.MIN_DURATION_US]..[TextAnimation.MAX_DURATION_US]로 맞춘 뒤, 합이 구간 길이를 넘으면 같은 비율로 줄인다.
     */
    public fun frame(animation: TextAnimation, range: TimeRangeUs, timeUs: Long): TextAnimationFrame {
        if (animation.isNone || range.isEmpty || timeUs !in range) return TextAnimationFrame.IDENTITY
        val (enterUs, exitUs) = durations(animation, range)
        var opacity = 1.0
        var scale = 1.0
        var offset = 0.0
        var reveal = 1.0
        if (enterUs > 0) {
            val p = clamp((timeUs - range.startUs).toDouble() / enterUs)
            when (animation.enter) {
                TextAnimationEffect.FADE -> opacity *= p
                TextAnimationEffect.SLIDE_UP -> {
                    offset += SLIDE_DISTANCE * (1 - easeOutCubic(p))
                    opacity *= p
                }
                TextAnimationEffect.POP -> {
                    scale *= maxOf(MIN_POP_SCALE, backOut(p))
                    opacity *= clamp(p * 3)
                }
                TextAnimationEffect.TYPEWRITER -> reveal = minOf(reveal, p)
                TextAnimationEffect.NONE -> Unit
            }
        }
        if (exitUs > 0) {
            // 끝 시각은 구간에 들지 않으므로 마지막 프레임은 거의 다 사라진 모습이다.
            val q = clamp((range.endExclusiveUs - timeUs).toDouble() / exitUs)
            when (animation.exit) {
                TextAnimationEffect.FADE -> opacity *= q
                TextAnimationEffect.SLIDE_UP -> {
                    offset -= SLIDE_DISTANCE * (1 - easeOutCubic(q))
                    opacity *= q
                }
                TextAnimationEffect.POP -> {
                    scale *= maxOf(MIN_POP_SCALE, backOut(q))
                    opacity *= clamp(q * 3)
                }
                TextAnimationEffect.TYPEWRITER -> reveal = minOf(reveal, q)
                TextAnimationEffect.NONE -> Unit
            }
        }
        return TextAnimationFrame(opacity, scale, offset, reveal)
    }

    /** [timeUs]가 등장이나 퇴장 효과 시간 안이면 `true`. 이 동안은 프레임마다 다시 그려야 한다. */
    public fun isAnimating(animation: TextAnimation, range: TimeRangeUs, timeUs: Long): Boolean {
        if (animation.isNone || range.isEmpty || timeUs !in range) return false
        val (enterUs, exitUs) = durations(animation, range)
        return timeUs < range.startUs + enterUs || timeUs >= range.endExclusiveUs - exitUs
    }

    /**
     * [frame]의 불투명도·크기·이동을 [overlay] 배치에 적용한다. 글자 수([TextAnimationFrame.reveal])는 그리는 쪽이 맡는다.
     */
    public fun apply(overlay: ImageOverlay, frame: TextAnimationFrame): ImageOverlay {
        if (frame.opacity == 1.0 && frame.scale == 1.0 && frame.offsetY == 0.0) return overlay
        val t = overlay.transform
        return overlay.withTransform(
            t.copy(
                center = PointN(t.center.x, t.center.y + frame.offsetY),
                scale = t.scale * frame.scale,
                opacity = t.opacity * frame.opacity,
            ),
        )
    }

    /**
     * [text]에서 앞에서부터 보일 길이(UTF-16 단위). 유니코드 코드 포인트 수에 [reveal]을 곱해 내림하고, 서로게이트 쌍은 가르지 않는다.
     *
     * @param reveal `0..1`. 범위 밖이면 맞춘다.
     */
    public fun revealedLength(text: String, reveal: Double): Int {
        if (reveal >= 1.0) return text.length
        if (reveal <= 0.0 || text.isEmpty()) return 0
        var codePoints = 0
        var i = 0
        while (i < text.length) {
            i += if (text[i].isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) 2 else 1
            codePoints++
        }
        val visible = (codePoints * reveal).toInt()
        var offset = 0
        repeat(visible) {
            offset += if (text[offset].isHighSurrogate() && offset + 1 < text.length && text[offset + 1].isLowSurrogate()) 2 else 1
        }
        return offset
    }

    /** 실제로 쓰는 등장·퇴장 시간(µs). 효과가 없으면 `0`이다. */
    public fun durations(animation: TextAnimation, range: TimeRangeUs): Pair<Long, Long> {
        val enter = if (animation.enter == TextAnimationEffect.NONE) 0L else animation.enterDurationUs.coerceIn(TextAnimation.MIN_DURATION_US, TextAnimation.MAX_DURATION_US)
        val exit = if (animation.exit == TextAnimationEffect.NONE) 0L else animation.exitDurationUs.coerceIn(TextAnimation.MIN_DURATION_US, TextAnimation.MAX_DURATION_US)
        val total = enter + exit
        val length = range.durationUs
        if (total <= length || total == 0L) return enter to exit
        val fittedEnter = enter * length / total
        return fittedEnter to (length - fittedEnter).coerceAtMost(exit)
    }

    private fun clamp(v: Double): Double = v.coerceIn(0.0, 1.0)

    private fun easeOutCubic(t: Double): Double {
        val x = 1 - t
        return 1 - x * x * x
    }

    // 살짝 넘쳤다 돌아오는 곡선. 0에서 시작해 1에서 끝난다.
    private fun backOut(t: Double): Double {
        val c = 1.70158
        val x = t - 1
        return 1 + (c + 1) * x * x * x + c * x * x
    }
}
