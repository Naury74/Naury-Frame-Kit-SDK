package com.naury.framekit.core.audio

import com.naury.framekit.core.video.AudioClip
import com.naury.framekit.core.video.AudioRole
import com.naury.framekit.core.video.TimeRanges
import com.naury.framekit.core.video.TimeRangeUs

/**
 * 음성이 나올 때 음악 줄이기 계산. 음성 조각([AudioRole.VOICE])이 들리는 동안 배경 음악([AudioRole.MUSIC]) 볼륨에
 * [REDUCTION_DB]만큼 곱하고, 음성 앞뒤 [FADE_US] 동안 서서히 줄였다가 되돌린다. 음성 사이가 `2 × FADE_US`보다 짧으면 줄인 채로 둔다.
 * 시간은 모두 결과 시간(µs)이다.
 */
public object AudioDucking {
    /** 음성이 나오는 동안 음악을 줄이는 양(dB). */
    public const val REDUCTION_DB: Double = -12.0

    /** 줄이고 되돌리는 시간(µs). 음성 시작 전에 줄이기 시작하고 음성이 끝난 뒤 되돌린다. */
    public const val FADE_US: Long = 300_000

    /** 줄인 동안의 음악 배율(`0..1`). */
    public val reducedGain: Double get() = AudioLoudness.toLinear(REDUCTION_DB)

    /**
     * 음악을 줄일 구간. 음성이 들리는 구간을 앞뒤로 [FADE_US]만큼 넓혀 합친 것이다.
     *
     * @param durationUs 결과 길이(µs). 볼륨이 0인 음성은 뺀다.
     */
    public fun duckRanges(clips: List<AudioClip>, durationUs: Long): List<TimeRangeUs> = TimeRanges.normalize(
        clips.filter { it.role == AudioRole.VOICE && it.volume > 0 }
            .map { it.outputRange(durationUs) }
            .filter { !it.isEmpty }
            .map { TimeRangeUs(it.startUs - FADE_US, it.endExclusiveUs + FADE_US) },
    )

    /** [duckRanges]의 결과 시각 [timeUs]에서 음악에 곱할 배율(`reducedGain..1`). */
    public fun gainAt(timeUs: Long, duckRanges: List<TimeRangeUs>): Double {
        val range = duckRanges.firstOrNull { timeUs >= it.startUs && timeUs < it.endExclusiveUs } ?: return 1.0
        val edge = minOf(timeUs - range.startUs, range.endExclusiveUs - timeUs).coerceIn(0, FADE_US)
        val weight = edge.toDouble() / FADE_US
        return 1.0 - (1.0 - reducedGain) * weight
    }

    /**
     * 배율이 바뀌는 지점들(시각 µs, 배율). 지점 사이는 직선으로 바뀐다. 볼륨 곡선만 받는 재생기(iOS 등)에 쓴다.
     */
    public fun gainPoints(duckRanges: List<TimeRangeUs>): List<Pair<Long, Double>> = duckRanges.flatMap { range ->
        listOf(
            range.startUs to 1.0,
            range.startUs + FADE_US to reducedGain,
            range.endExclusiveUs - FADE_US to reducedGain,
            range.endExclusiveUs to 1.0,
        )
    }
}
