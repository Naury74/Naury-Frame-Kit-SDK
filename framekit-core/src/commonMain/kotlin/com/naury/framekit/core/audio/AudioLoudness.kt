package com.naury.framekit.core.audio

import com.naury.framekit.core.video.AudioClip
import com.naury.framekit.core.video.AudioPlacement
import com.naury.framekit.core.video.AudioSegment
import com.naury.framekit.core.video.TimeRangeUs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * 소리 원본의 크기 요약. [peaks]의 칸 하나가 원본 [bucketUs] 동안의 가장 큰 진폭이다.
 *
 * @property peaks 칸별 가장 큰 진폭(`0..1`, 1이 0 dBFS). 보기 좋게 키운 값이 아니라 원본 그대로의 크기여야 한다.
 * @property bucketUs 칸 하나의 길이(µs, 1 이상).
 */
public class AudioLevels(public val peaks: FloatArray, public val bucketUs: Long) {
    init {
        require(bucketUs > 0) { "bucketUs must be positive" }
    }

    /** 원본 시간 [sourceTimeUs]의 진폭(`0..1`). 범위를 벗어나면 `0`. */
    public fun peakAt(sourceTimeUs: Long): Float {
        if (sourceTimeUs < 0) return 0f
        val index = sourceTimeUs / bucketUs
        return if (index < peaks.size) peaks[index.toInt()] else 0f
    }
}

/**
 * 소리 조각의 크기.
 *
 * @property levelDb 소리가 나는 칸([AudioLoudness.SILENT_DB] 이상)의 봉우리 진폭 RMS(dBFS).
 * @property peakDb 가장 큰 봉우리(dBFS).
 */
public data class LoudnessMeasure(val levelDb: Double, val peakDb: Double)

/**
 * 음량 맞추기 결과.
 *
 * @property volume 조각에 넣을 볼륨(`0..`[AudioLoudness.MAX_VOLUME], 소수 둘째 자리까지). 지금 볼륨과 상관없이 원본 기준이다.
 * @property limitedByPeak 가장 큰 소리가 [AudioLoudness.PEAK_CEILING_DB]를 넘지 않도록 목표보다 덜 키웠으면 `true`.
 */
public data class LoudnessMatch(val volume: Double, val measure: LoudnessMeasure, val limitedByPeak: Boolean)

/**
 * 음량 맞추기 계산. 조각마다 원본 크기를 재서 [TARGET_DB]가 되는 볼륨을 구한다. 가장 큰 소리가 [PEAK_CEILING_DB]를 넘으면 그만큼 덜 키워
 * 소리가 깨지지 않게 한다.
 */
public object AudioLoudness {
    /** 맞출 크기(dBFS). 소리가 나는 칸의 봉우리 진폭 RMS 기준이다. */
    public const val TARGET_DB: Double = -14.0

    /** 키운 뒤 가장 큰 봉우리가 넘지 않을 크기(dBFS). */
    public const val PEAK_CEILING_DB: Double = -1.0

    /** 이보다 작은 칸(dBFS)은 쉬는 부분으로 보고 크기 계산에서 뺀다. */
    public const val SILENT_DB: Double = -45.0

    /** 볼륨 최대값(원본의 2배, +6 dB). */
    public const val MAX_VOLUME: Double = 2.0

    /**
     * [levels]의 [sourceRanges](원본 시간 µs) 크기를 잰다.
     *
     * @return 소리가 나는 칸이 없으면 `null`.
     */
    public fun measure(levels: AudioLevels, sourceRanges: List<TimeRangeUs>): LoudnessMeasure? {
        val silent = toLinear(SILENT_DB)
        var sum = 0.0
        var count = 0
        var peak = 0f
        sourceRanges.forEach { range ->
            if (range.isEmpty) return@forEach
            val first = (range.startUs.coerceAtLeast(0) / levels.bucketUs).toInt()
            val last = ((range.endExclusiveUs - 1) / levels.bucketUs).coerceAtMost(levels.peaks.size - 1L).toInt()
            for (i in first..last) {
                val value = levels.peaks[i]
                if (value > peak) peak = value
                if (value >= silent) {
                    sum += value.toDouble() * value
                    count++
                }
            }
        }
        if (count == 0) return null
        return LoudnessMeasure(toDb(sqrt(sum / count)), toDb(peak.toDouble()))
    }

    /** [clip]이 길이 [timelineDurationUs]인 결과에서 실제로 쓰는 원본 구간(µs). 반복하면 같은 구간이 한 번만 들어간다. */
    public fun sourceRanges(clip: AudioClip, timelineDurationUs: Long): List<TimeRangeUs> =
        AudioPlacement.segments(clip, timelineDurationUs).filterIsInstance<AudioSegment.Play>().map { it.sourceRange }.distinct()

    /**
     * [clip]을 [TARGET_DB]에 맞추는 볼륨.
     *
     * @param timelineDurationUs 결과 길이(µs). 이 안에서 들리는 부분만 잰다.
     * @return 들리는 부분이 없거나 소리가 거의 없으면 `null`.
     */
    public fun match(clip: AudioClip, levels: AudioLevels, timelineDurationUs: Long): LoudnessMatch? {
        val measure = measure(levels, sourceRanges(clip, timelineDurationUs)) ?: return null
        return match(measure)
    }

    /** [measure]를 [TARGET_DB]에 맞추는 볼륨. */
    public fun match(measure: LoudnessMeasure): LoudnessMatch {
        val wanted = TARGET_DB - measure.levelDb
        val allowed = PEAK_CEILING_DB - measure.peakDb
        val gainDb = minOf(wanted, allowed)
        val volume = (toLinear(gainDb).coerceIn(0.0, MAX_VOLUME) * 100).roundToLong() / 100.0
        return LoudnessMatch(volume, measure, limitedByPeak = allowed < wanted)
    }

    /** 진폭을 dBFS로. 0이면 매우 작은 값. */
    public fun toDb(linear: Double): Double = if (linear <= 0) -120.0 else 20 * log10(linear)

    /** dBFS를 진폭으로. */
    public fun toLinear(db: Double): Double = 10.0.pow(db / 20)
}
