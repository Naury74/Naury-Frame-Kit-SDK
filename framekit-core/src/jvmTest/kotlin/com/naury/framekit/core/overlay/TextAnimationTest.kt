package com.naury.framekit.core.overlay

import com.google.common.truth.Truth.assertThat
import com.naury.framekit.core.geometry.PointN
import com.naury.framekit.core.video.TimeRangeUs
import com.naury.framekit.core.video.TimedOverlay
import org.junit.Test

class TextAnimationTest {

    private val range = TimeRangeUs(1_000_000, 4_000_000)

    @Test
    fun `no animation and times outside the range give the identity frame`() {
        assertThat(TextAnimations.frame(TextAnimation.NONE, range, 1_000_000)).isEqualTo(TextAnimationFrame.IDENTITY)
        val fade = TextAnimation(enter = TextAnimationEffect.FADE)
        assertThat(TextAnimations.frame(fade, range, 500_000)).isEqualTo(TextAnimationFrame.IDENTITY)
        assertThat(TextAnimations.frame(fade, range, 4_000_000)).isEqualTo(TextAnimationFrame.IDENTITY)
    }

    @Test
    fun `fade in and out are linear over their durations`() {
        val fade = TextAnimation(TextAnimationEffect.FADE, TextAnimationEffect.FADE, 500_000, 1_000_000)
        assertThat(TextAnimations.frame(fade, range, 1_000_000).opacity).isEqualTo(0.0)
        assertThat(TextAnimations.frame(fade, range, 1_250_000).opacity).isWithin(1e-9).of(0.5)
        assertThat(TextAnimations.frame(fade, range, 2_000_000).isIdentity).isTrue()
        assertThat(TextAnimations.frame(fade, range, 3_500_000).opacity).isWithin(1e-9).of(0.5)
        assertThat(TextAnimations.isAnimating(fade, range, 1_400_000)).isTrue()
        assertThat(TextAnimations.isAnimating(fade, range, 2_000_000)).isFalse()
        assertThat(TextAnimations.isAnimating(fade, range, 3_000_000)).isTrue()
    }

    @Test
    fun `slide up enters from below and leaves upward`() {
        val slide = TextAnimation(TextAnimationEffect.SLIDE_UP, TextAnimationEffect.SLIDE_UP)
        val start = TextAnimations.frame(slide, range, range.startUs)
        assertThat(start.offsetY).isWithin(1e-9).of(TextAnimations.SLIDE_DISTANCE)
        val end = TextAnimations.frame(slide, range, range.endExclusiveUs - 1)
        assertThat(end.offsetY).isLessThan(0.0)
        assertThat(end.opacity).isLessThan(0.01)
    }

    @Test
    fun `pop starts small, overshoots and settles`() {
        val pop = TextAnimation(enter = TextAnimationEffect.POP, enterDurationUs = 450_000)
        assertThat(TextAnimations.frame(pop, range, range.startUs).scale).isEqualTo(0.05)
        val peak = (0..450).maxOf { TextAnimations.frame(pop, range, range.startUs + it * 1_000L).scale }
        assertThat(peak).isGreaterThan(1.0)
        assertThat(TextAnimations.frame(pop, range, range.startUs + 450_000).scale).isWithin(1e-9).of(1.0)
        assertThat(TextAnimations.frame(pop, range, range.startUs + 150_000).opacity).isWithin(1e-9).of(1.0)
    }

    @Test
    fun `durations are clamped and shrunk to fit a short range`() {
        val long = TextAnimation(TextAnimationEffect.FADE, TextAnimationEffect.FADE, 9_000_000, 9_000_000)
        assertThat(TextAnimations.durations(long, range)).isEqualTo(1_500_000L to 1_500_000L)
        val short = TextAnimation(TextAnimationEffect.FADE, TextAnimationEffect.NONE, 1, 1)
        assertThat(TextAnimations.durations(short, range)).isEqualTo(TextAnimation.MIN_DURATION_US to 0L)
        val uneven = TextAnimation(TextAnimationEffect.FADE, TextAnimationEffect.POP, 2_000_000, 3_000_000)
        val (enter, exit) = TextAnimations.durations(uneven, range)
        assertThat(enter).isEqualTo(1_200_000)
        assertThat(enter + exit).isEqualTo(range.durationUs)
    }

    @Test
    fun `typewriter reveals code points without splitting surrogate pairs`() {
        assertThat(TextAnimations.revealedLength("abcd", 0.5)).isEqualTo(2)
        assertThat(TextAnimations.revealedLength("abcd", 0.0)).isEqualTo(0)
        assertThat(TextAnimations.revealedLength("abcd", 1.0)).isEqualTo(4)
        // 😀은 UTF-16 두 단위다.
        assertThat(TextAnimations.revealedLength("😀😀", 0.5)).isEqualTo(2)
        assertThat(TextAnimations.revealedLength("a😀b", 0.7)).isEqualTo(3)

        val typed = TimedOverlay(
            ImageOverlay.Text("t", "abcd"),
            range,
            TextAnimation(enter = TextAnimationEffect.TYPEWRITER, enterDurationUs = 1_000_000),
        )
        assertThat(typed.revealedLength(1_500_000)).isEqualTo(2)
        assertThat(typed.revealedLength(2_500_000)).isEqualTo(4)
        assertThat(TimedOverlay(ImageOverlay.Sticker("s", "emoji:x"), range).revealedLength(1_500_000)).isNull()
    }

    @Test
    fun `overlayAt applies the frame to the transform`() {
        val timed = TimedOverlay(
            ImageOverlay.Text("t", "a", transform = OverlayTransform(center = PointN(0.5, 0.5), scale = 2.0, opacity = 0.8)),
            range,
            TextAnimation(enter = TextAnimationEffect.SLIDE_UP, enterDurationUs = 1_000_000),
        )
        val start = timed.overlayAt(range.startUs).transform
        assertThat(start.center.y).isWithin(1e-9).of(0.5 + TextAnimations.SLIDE_DISTANCE)
        assertThat(start.opacity).isEqualTo(0.0)
        assertThat(start.scale).isEqualTo(2.0)
        assertThat(timed.overlayAt(3_000_000)).isEqualTo(timed.overlay)
    }

    @Test
    fun `presets keep size and wrap width and use built-in fonts`() {
        val current = TextStyleSpec(fontSizeHeightRatio = 0.1, maxWidthRatio = 0.5, lineSpacingMultiplier = 1.4)
        TextStylePresets.builtIn.forEach { preset ->
            val applied = TextStylePresets.apply(preset.style, current)
            assertThat(applied.fontSizeHeightRatio).isEqualTo(0.1)
            assertThat(applied.maxWidthRatio).isEqualTo(0.5)
            assertThat(applied.lineSpacingMultiplier).isEqualTo(1.4)
            assertThat(applied.fontId).isIn(FontCatalog.fontIds)
            assertThat(TextStylePresets.matches(preset.style, applied)).isTrue()
            assertThat(TextStylePresets.matches(preset.style, current)).isFalse()
        }
        assertThat(TextStylePresets.builtIn.map { it.id }.toSet()).hasSize(TextStylePresets.builtIn.size)
    }
}
