package com.naury.framekit.core.effect

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * 자동 보정에 쓰는 사진 통계. 픽셀을 [add]로 하나씩 넣거나 [AutoEnhance.statistics]로 한 번에 만든다.
 *
 * 밝기는 표시 값(sRGB) 휘도의 256칸 히스토그램이고, 색은 linear 값의 합이다. 같은 픽셀을 넣으면 어느 플랫폼에서나
 * 같은 값이 나온다.
 */
public class ToneStatistics {
    internal val luma = LongArray(BINS)
    internal var count = 0L
    internal var chromaSum = 0.0
    internal var redSum = 0.0
    internal var greenSum = 0.0
    internal var blueSum = 0.0
    internal var neutralCount = 0L

    /** 픽셀 수. */
    public val pixelCount: Long get() = count

    /**
     * 픽셀 하나를 더한다.
     *
     * @param red 표시 값(sRGB) `0..255`. 범위를 벗어나면 잘라 쓴다.
     * @param green 표시 값 `0..255`.
     * @param blue 표시 값 `0..255`.
     */
    public fun add(red: Int, green: Int, blue: Int) {
        val r = red.coerceIn(0, 255)
        val g = green.coerceIn(0, 255)
        val b = blue.coerceIn(0, 255)
        val y = (LUMA_R * r + LUMA_G * g + LUMA_B * b).toInt().coerceIn(0, BINS - 1)
        luma[y]++
        count++
        chromaSum += (max(r, max(g, b)) - min(r, min(g, b))) / 255.0
        // 색 균형은 너무 어둡거나 하얗게 날아간 곳을 빼고 잰다. 그곳은 색이 없거나 잘려 있어 판단을 흐린다.
        if (y in NEUTRAL_LOW..NEUTRAL_HIGH) {
            redSum += LINEAR[r]
            greenSum += LINEAR[g]
            blueSum += LINEAR[b]
            neutralCount++
        }
    }

    internal companion object {
        const val BINS = 256
        const val LUMA_R = 0.2126
        const val LUMA_G = 0.7152
        const val LUMA_B = 0.0722
        const val NEUTRAL_LOW = 20
        const val NEUTRAL_HIGH = 235
        val LINEAR: DoubleArray = DoubleArray(BINS) { srgbToLinear(it / 255.0) }

        fun srgbToLinear(v: Double): Double = if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)

        fun linearToSrgb(v: Double): Double = if (v <= 0.0031308) v * 12.92 else 1.055 * v.pow(1.0 / 2.4) - 0.055
    }
}

/**
 * 사진 통계로 보정 값을 정하는 한 번 누르기 자동 보정. 결과는 평범한 [Adjustments]이므로 사용자가 슬라이더로 고치고
 * 실행 취소할 수 있다.
 *
 * 노출·대비·밝은 영역·어두운 영역·채도·색온도·색조만 정하고, 나머지 값은 [base]에서 그대로 가져온다. 이미 고르게 찍힌
 * 사진은 거의 바뀌지 않도록 작은 차이는 0으로 둔다. 값은 슬라이더 눈금(`1/100`)에 맞춰 반올림한다.
 */
public object AutoEnhance {

    /**
     * 0xAARRGGBB 픽셀로 통계를 만든다. 알파가 0인 픽셀(배경을 지운 곳 등)은 뺀다.
     *
     * @param argb 보정 전 사진의 픽셀. 크기는 상관없고, 긴 변 256 px 정도면 충분하다.
     */
    public fun statistics(argb: IntArray): ToneStatistics {
        val statistics = ToneStatistics()
        for (pixel in argb) {
            if ((pixel ushr 24) == 0) continue
            statistics.add((pixel shr 16) and 0xFF, (pixel shr 8) and 0xFF, pixel and 0xFF)
        }
        return statistics
    }

    /** 0xAARRGGBB 픽셀로 바로 보정 값을 정한다. 쓸 픽셀이 없으면 [base]를 그대로 돌려준다. */
    public fun adjustments(argb: IntArray, base: Adjustments = Adjustments()): Adjustments = adjustments(statistics(argb), base)

    /**
     * [statistics]에 맞는 보정 값. 픽셀이 하나도 없으면 [base]를 그대로 돌려준다.
     *
     * @param base 보정하지 않는 값(선명도·바래기·비네트·그레인·밝기)을 가져올 현재 보정.
     */
    public fun adjustments(statistics: ToneStatistics, base: Adjustments = Adjustments()): Adjustments {
        if (statistics.count == 0L) return base
        val histogram = statistics.luma
        val total = statistics.count.toDouble()

        // 노출: 가운데 밝기를 중간 회색 쪽으로. 차이를 다 메우지 않고 일부만 옮겨 과하게 밝아지지 않게 한다.
        val median = percentile(histogram, total, 0.5) / 255.0
        val medianLinear = ToneStatistics.srgbToLinear(max(median, MIN_MEDIAN))
        var exposure = ln(TARGET_MEDIAN_LINEAR / medianLinear) / ln(2.0) * EXPOSURE_DAMPING
        exposure = exposure.coerceIn(MIN_EXPOSURE, MAX_EXPOSURE)
        if (abs(exposure) < EXPOSURE_DEADBAND) exposure = 0.0
        val gain = 2.0.pow(exposure)

        // 노출을 반영한 밝기 분포로 나머지를 정한다.
        val shifted = LongArray(ToneStatistics.BINS)
        for (bin in 0 until ToneStatistics.BINS) {
            if (histogram[bin] == 0L) continue
            val y = ToneStatistics.linearToSrgb((ToneStatistics.LINEAR[bin] * gain).coerceAtMost(1.0))
            shifted[(y * 255.0 + 0.5).toInt().coerceIn(0, ToneStatistics.BINS - 1)] += histogram[bin]
        }
        val low = percentile(shifted, total, LOW_PERCENTILE) / 255.0
        val high = percentile(shifted, total, HIGH_PERCENTILE) / 255.0
        val spread = high - low

        // 대비: 밝기 폭이 좁으면(뿌연 사진) 넓힌다. 이미 넓은 사진은 건드리지 않는다.
        var contrast = 0.0
        if (spread in MIN_SPREAD..FLAT_SPREAD) {
            val factor = TARGET_SPREAD / spread
            contrast = ((factor - 1.0) / (factor + 1.0) * CONTRAST_DAMPING).coerceIn(0.0, MAX_CONTRAST)
        }

        // 밝은 곳·어두운 곳이 많이 몰려 있으면 되살린다.
        val clippedHigh = fraction(shifted, total, HIGHLIGHT_BIN, ToneStatistics.BINS - 1)
        val clippedLow = fraction(shifted, total, 0, SHADOW_BIN)
        val highlights = -((clippedHigh - CLIP_ALLOWANCE) * CLIP_GAIN).coerceIn(0.0, MAX_TONE).takeIf { it >= TONE_DEADBAND }.orZero()
        val shadows = ((clippedLow - CLIP_ALLOWANCE) * CLIP_GAIN).coerceIn(0.0, MAX_TONE).takeIf { it >= TONE_DEADBAND }.orZero()

        // 채도: 색이 조금 있으나 옅은 사진만 올린다. 흑백 사진은 그대로 둔다.
        val chroma = statistics.chromaSum / total
        val saturation = if (chroma in GRAY_CHROMA..TARGET_CHROMA) {
            ((TARGET_CHROMA - chroma) / TARGET_CHROMA * SATURATION_GAIN).coerceIn(0.0, MAX_SATURATION).takeIf { it >= TONE_DEADBAND }.orZero()
        } else {
            0.0
        }

        // 색온도·색조: 중간 밝기 평균 색이 회색에서 벗어난 만큼 일부 되돌린다. 흑백에 가까우면 계산하지 않는다.
        var temperature = 0.0
        var tint = 0.0
        if (statistics.neutralCount > 0 && chroma >= GRAY_CHROMA) {
            val r = statistics.redSum / statistics.neutralCount
            val g = statistics.greenSum / statistics.neutralCount
            val b = statistics.blueSum / statistics.neutralCount
            if (r > 0.0 && g > 0.0 && b > 0.0) {
                // ColorEffectSpec의 게인: 빨강 1 + 0.25t, 파랑 1 − 0.25t. 빨강/파랑 비가 1이 되는 t의 일부만 쓴다.
                val q = r / b
                temperature = (TEMPERATURE_INVERSE * (1.0 - q) / (1.0 + q) * BALANCE_DAMPING).coerceIn(-MAX_BALANCE, MAX_BALANCE)
                // 초록 게인 1 − 0.2·tint. 초록이 빨강·파랑 평균보다 많으면 양수(마젠타 쪽)로 옮긴다.
                val greenRatio = g / ((r + b) / 2.0)
                tint = (TINT_INVERSE * (1.0 - 1.0 / greenRatio) * BALANCE_DAMPING).coerceIn(-MAX_BALANCE, MAX_BALANCE)
            }
        }
        if (abs(temperature) < BALANCE_DEADBAND) temperature = 0.0
        if (abs(tint) < BALANCE_DEADBAND) tint = 0.0

        return base.copy(
            exposure = snap(AdjustmentKind.EXPOSURE, exposure),
            contrast = snap(AdjustmentKind.CONTRAST, contrast),
            highlights = snap(AdjustmentKind.HIGHLIGHTS, highlights),
            shadows = snap(AdjustmentKind.SHADOWS, shadows),
            saturation = snap(AdjustmentKind.SATURATION, saturation),
            temperature = snap(AdjustmentKind.TEMPERATURE, temperature),
            tint = snap(AdjustmentKind.TINT, tint),
        )
    }

    // 슬라이더가 보여 주는 정수 눈금에 맞춰, 자동 보정 직후 슬라이더를 움직이지 않아도 값이 어긋나 보이지 않게 한다.
    private fun snap(kind: AdjustmentKind, value: Double): Double {
        val snapped = kind.fromDisplay(kind.toDisplay(value).toFloat())
        return if (snapped == -0.0) 0.0 else snapped
    }

    private fun Double?.orZero(): Double = this ?: 0.0

    private fun percentile(histogram: LongArray, total: Double, p: Double): Double {
        val target = total * p
        var seen = 0L
        for (bin in histogram.indices) {
            seen += histogram[bin]
            if (seen >= target) return bin.toDouble()
        }
        return (histogram.size - 1).toDouble()
    }

    private fun fraction(histogram: LongArray, total: Double, from: Int, to: Int): Double {
        var sum = 0L
        for (bin in from..to) sum += histogram[bin]
        return sum / total
    }

    private const val MIN_MEDIAN = 1.0 / 255.0
    private val TARGET_MEDIAN_LINEAR = ToneStatistics.srgbToLinear(0.47)
    private const val EXPOSURE_DAMPING = 0.6
    private const val MIN_EXPOSURE = -1.0
    private const val MAX_EXPOSURE = 1.5
    private const val EXPOSURE_DEADBAND = 0.15
    private const val TONE_DEADBAND = 0.05
    private const val LOW_PERCENTILE = 0.01
    private const val HIGH_PERCENTILE = 0.99
    private const val MIN_SPREAD = 0.02
    private const val FLAT_SPREAD = 0.7
    private const val TARGET_SPREAD = 0.85
    private const val CONTRAST_DAMPING = 0.7
    private const val MAX_CONTRAST = 0.35
    private const val HIGHLIGHT_BIN = 245
    private const val SHADOW_BIN = 10
    private const val CLIP_ALLOWANCE = 0.03
    private const val CLIP_GAIN = 3.0
    private const val MAX_TONE = 0.5
    private const val GRAY_CHROMA = 0.03
    private const val TARGET_CHROMA = 0.15
    private const val SATURATION_GAIN = 0.35
    private const val MAX_SATURATION = 0.3
    private const val TEMPERATURE_INVERSE = 4.0
    private const val TINT_INVERSE = 5.0
    private const val BALANCE_DAMPING = 0.5
    private const val MAX_BALANCE = 0.4
    private const val BALANCE_DEADBAND = 0.05
}
