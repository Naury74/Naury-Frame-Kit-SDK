package com.naury.framekit.core.audio

import com.naury.framekit.core.model.SourceId
import com.naury.framekit.core.video.AudioClip
import com.naury.framekit.core.video.TimeRangeUs

/**
 * 무음 구간 줄이기 계산. 결과 시간에서 들리는 모든 조각이 각자의 크기보다 [RELATIVE_DB] 이상 작은 구간이 [MIN_SILENCE_US] 이상
 * 이어지면, 앞뒤로 [MARGIN_US]씩 남기고 가운데를 지운다. 지우는 편집은 [AudioProjectEditing.deleteRange]와 같다(뒤를 당긴다).
 */
public object SilenceTrimming {
    /** 이 길이(µs) 이상 이어진 조용한 구간만 줄인다. */
    public const val MIN_SILENCE_US: Long = 600_000

    /** 조용한 구간 앞뒤로 남기는 길이(µs). */
    public const val MARGIN_US: Long = 150_000

    /** 조각 자신의 크기([LoudnessMeasure.levelDb])보다 이만큼(dB) 작으면 조용하다고 본다. */
    public const val RELATIVE_DB: Double = -26.0

    /** 조용함 기준의 아래 한계(dBFS). 아주 작은 소리로 녹음한 조각도 잡음까지 말소리로 보지 않게 한다. */
    public const val FLOOR_DB: Double = -60.0

    /**
     * 지울 구간(결과 시간 µs)을 시작 순서로 찾는다.
     *
     * @param levelsOf 원본별 크기 요약. 들리는 조각 중 하나라도 `null`이면 판단할 수 없어 `null`을 돌려준다. 요약이 원본 끝까지 닿지 않으면
     *   닿지 않는 부분은 지우지 않는다.
     * @param minSilenceUs 줄일 최소 길이(µs, [marginUs]의 두 배보다 커야 함).
     * @param marginUs 앞뒤로 남길 길이(µs, 0 이상).
     */
    public fun findSilences(
        project: AudioProject,
        levelsOf: (SourceId) -> AudioLevels?,
        minSilenceUs: Long = MIN_SILENCE_US,
        marginUs: Long = MARGIN_US,
    ): List<TimeRangeUs>? {
        require(marginUs >= 0 && minSilenceUs > marginUs * 2) { "minSilenceUs must exceed twice marginUs" }
        val duration = project.durationUs
        if (duration <= 0) return emptyList()
        val audible = project.clips.filter { it.volume > 0 && !project.rangeOf(it).isEmpty }
        val probes = audible.map { clip ->
            val levels = levelsOf(clip.source) ?: return null
            Probe(clip, project.rangeOf(clip), levels, threshold(clip, levels, duration))
        }
        // 들리는 조각이 없으면(모두 볼륨 0) 지울 것도 없다.
        val step = probes.minOfOrNull { it.levels.bucketUs } ?: return emptyList()
        val quiet = mutableListOf<TimeRangeUs>()
        var runStart = -1L
        var t = 0L
        while (t < duration) {
            val end = minOf(t + step, duration)
            val silent = probes.all { it.isQuiet(t, end) }
            if (silent && runStart < 0) runStart = t
            if (!silent && runStart >= 0) {
                quiet += TimeRangeUs(runStart, t)
                runStart = -1
            }
            t = end
        }
        if (runStart >= 0) quiet += TimeRangeUs(runStart, duration)
        return quiet.trim(minSilenceUs, marginUs)
    }

    /** [silences]를 한 번에 지운다. 뒤 구간부터 지워 앞 구간의 위치가 바뀌지 않게 한다. */
    public fun removeSilences(project: AudioProject, silences: List<TimeRangeUs>, newId: () -> String): AudioProject =
        silences.sortedByDescending { it.startUs }.fold(project) { current, range -> AudioProjectEditing.deleteRange(current, range, newId) }

    /** [silences]를 지우면 줄어드는 길이(µs). */
    public fun removedUs(silences: List<TimeRangeUs>): Long = silences.sumOf { it.durationUs }

    private fun List<TimeRangeUs>.trim(minSilenceUs: Long, marginUs: Long): List<TimeRangeUs> =
        filter { it.durationUs >= minSilenceUs }.map { TimeRangeUs(it.startUs + marginUs, it.endExclusiveUs - marginUs) }

    // 조각 크기를 모르면(소리가 거의 없음) 어디서나 조용하다고 본다.
    private fun threshold(clip: AudioClip, levels: AudioLevels, durationUs: Long): Float {
        val measure = AudioLoudness.measure(levels, AudioLoudness.sourceRanges(clip, durationUs)) ?: return Float.MAX_VALUE
        return AudioLoudness.toLinear(maxOf(measure.levelDb + RELATIVE_DB, FLOOR_DB)).toFloat()
    }

    private class Probe(val clip: AudioClip, val range: TimeRangeUs, val levels: AudioLevels, val threshold: Float) {
        // 결과 구간 [startUs, endUs)에서 이 조각이 기준보다 작거나 들리지 않으면 true. 크기 요약이 닿지 않는 원본 위치는 소리가 있다고 본다.
        fun isQuiet(startUs: Long, endUs: Long): Boolean {
            val from = maxOf(startUs, range.startUs)
            val until = minOf(endUs, range.endExclusiveUs)
            if (from >= until) return true
            var time = from
            while (time < until) {
                if (!quietAt(sourceTime(clip, time))) return false
                time += levels.bucketUs
            }
            return quietAt(sourceTime(clip, until - 1))
        }

        private fun quietAt(sourceTimeUs: Long): Boolean = sourceTimeUs / levels.bucketUs < levels.peaks.size && levels.peakAt(sourceTimeUs) < threshold
    }

    /** 결과 시각 [timeUs]에 [clip]이 들려주는 원본 위치(µs). 반복과 첫 재생 위치를 반영한다. */
    internal fun sourceTime(clip: AudioClip, timeUs: Long): Long {
        val length = clip.sourceRange.durationUs.coerceAtLeast(1)
        val elapsed = (timeUs - clip.timelineStartUs).coerceAtLeast(0)
        val first = length - clip.startOffsetUs
        return if (elapsed < first) clip.sourceRange.startUs + clip.startOffsetUs + elapsed else clip.sourceRange.startUs + (elapsed - first) % length
    }
}
