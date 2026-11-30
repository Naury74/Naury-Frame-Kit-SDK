package com.naury.framekit.core.effect

import com.google.common.collect.Range
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AutoEnhanceTest {

    private fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    // 밝기 폭이 넓고, 따뜻한·차가운·초록·자홍 색이 같은 만큼 섞인 사진. 잘 찍힌 사진으로 본다.
    private fun balanced(): IntArray = IntArray(256 * 64) { index ->
        val y = 30 + (index % 256) * 195 / 255
        val d = 25
        when ((index / 256) % 4) {
            0 -> argb(y + d, y, y - d)
            1 -> argb(y - d, y, y + d)
            2 -> argb(y - d, y + d, y - d)
            else -> argb(y + d, y - d, y + d)
        }
    }

    @Test
    fun `balanced image stays near identity`() {
        val result = AutoEnhance.adjustments(balanced())

        assertThat(result.exposure).isWithin(0.1).of(0.0)
        assertThat(result.contrast).isEqualTo(0.0)
        assertThat(result.saturation).isEqualTo(0.0)
        assertThat(result.temperature).isWithin(0.05).of(0.0)
        assertThat(result.tint).isWithin(0.05).of(0.0)
        assertThat(result.highlights).isWithin(0.05).of(0.0)
        assertThat(result.shadows).isWithin(0.05).of(0.0)
    }

    @Test
    fun `dark image gets positive exposure`() {
        val dark = IntArray(4096) { index -> (index % 60).let { argb(it, it, it + 2) } }

        assertThat(AutoEnhance.adjustments(dark).exposure).isGreaterThan(0.5)
    }

    @Test
    fun `bright image gets negative exposure`() {
        val bright = IntArray(4096) { index -> (215 + index % 40).let { argb(it, it, it) } }

        assertThat(AutoEnhance.adjustments(bright).exposure).isLessThan(0.0)
    }

    @Test
    fun `flat image gets contrast`() {
        // 가운데 회색 근처에만 모인 뿌연 사진.
        val flat = IntArray(4096) { index -> (100 + index % 40).let { argb(it, it, it) } }

        val result = AutoEnhance.adjustments(flat)

        assertThat(result.contrast).isGreaterThan(0.1)
        assertThat(result.contrast).isAtMost(0.35)
    }

    @Test
    fun `warm cast is pulled toward neutral`() {
        val warm = IntArray(4096) { index -> (60 + index % 140).let { argb((it + 40).coerceAtMost(255), it, (it - 40).coerceAtLeast(0)) } }

        assertThat(AutoEnhance.adjustments(warm).temperature).isLessThan(0.0)
    }

    @Test
    fun `gray image keeps saturation and white balance`() {
        val gray = IntArray(4096) { index -> (index % 256).let { argb(it, it, it) } }

        val result = AutoEnhance.adjustments(gray)

        assertThat(result.saturation).isEqualTo(0.0)
        assertThat(result.temperature).isEqualTo(0.0)
        assertThat(result.tint).isEqualTo(0.0)
    }

    @Test
    fun `untouched values come from the base and results sit on slider steps`() {
        val base = Adjustments(sharpness = 0.3, vignette = 0.2, brightness = 0.1)
        val dark = IntArray(4096) { index -> (index % 60).let { argb(it, it, it) } }

        val result = AutoEnhance.adjustments(dark, base)

        assertThat(result.sharpness).isEqualTo(0.3)
        assertThat(result.vignette).isEqualTo(0.2)
        assertThat(result.brightness).isEqualTo(0.1)
        AdjustmentKind.entries.forEach { kind ->
            val value = result[kind]
            assertThat(kind.fromDisplay(kind.toDisplay(value).toFloat())).isWithin(1e-12).of(value)
            assertThat(value).isIn(Range.closed(kind.minimum, kind.maximum))
        }
    }

    @Test
    fun `transparent pixels are ignored and empty input keeps the base`() {
        val base = Adjustments(contrast = 0.2)

        assertThat(AutoEnhance.adjustments(IntArray(100), base)).isEqualTo(base)
        assertThat(AutoEnhance.statistics(IntArray(10) { 0x00FFFFFF }).pixelCount).isEqualTo(0)
    }
}
