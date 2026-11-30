package com.naury.framekit.core.video

/** 클립 경계 전환의 종류. 겹치지 않는 전환이라 두 클립이 동시에 보이지 않는다. */
public enum class TransitionKind {
    /** 앞 클립이 검은색으로 사라진 뒤 다음 클립이 검은색에서 나타난다. */
    FADE_BLACK,

    /** 앞 클립이 흰색으로 사라진 뒤 다음 클립이 흰색에서 나타난다. */
    FADE_WHITE,
}

/**
 * 클립 [afterClipId]와 그 바로 다음 클립 사이 경계의 전환.
 *
 * 앞 클립 끝의 [durationUs]/2 동안 색으로 사라지고, 다음 클립 처음의 [durationUs]/2 동안 색에서 나타난다. 결과 길이는 바뀌지 않는다.
 * 클립이 짧으면 한쪽 길이는 그 클립 출력 길이의 절반까지 줄어든다. 화면에만 적용하며 소리는 그대로 이어진다.
 * 클립 순서를 바꾸면 전환은 앞 클립을 따라가고, [afterClipId]가 마지막 클립이면 쓰이지 않는다.
 *
 * @property durationUs 전환 전체 길이(µs), [MIN_DURATION_US]..[MAX_DURATION_US].
 */
public data class ClipTransition(
    val afterClipId: String,
    val kind: TransitionKind,
    val durationUs: Long = DEFAULT_DURATION_US,
) {
    public companion object {
        public const val MIN_DURATION_US: Long = 200_000L
        public const val MAX_DURATION_US: Long = 2_000_000L
        public const val DEFAULT_DURATION_US: Long = 1_000_000L

        /** 전환 길이 선택지(µs). */
        public val durationPresets: List<Long> = listOf(500_000L, 1_000_000L, 1_500_000L, 2_000_000L)
    }
}

/**
 * 출력 시각 한 곳의 전환 상태.
 *
 * @property amount 색이 덮는 정도, `0..1`. `1`이면 화면 전체가 [kind]의 색이다.
 */
public data class FadeSample(val kind: TransitionKind, val amount: Float)

/** 실제로 쓰이는 전환 하나. [window]는 출력 시간 `[경계 - 사라짐, 경계 + 나타남)`이다. */
public data class TransitionWindow(val transition: ClipTransition, val boundaryUs: Long, val window: TimeRangeUs)

/** 클립 경계 전환 계산. 미리보기·저장·Android·iOS가 같은 식을 쓴다. */
public object VideoTransitions {

    /**
     * 쓰이는 전환의 출력 구간. 없는 클립이나 마지막 클립 뒤의 전환은 빠지고, 같은 경계에 여러 개면 처음 것만 쓴다.
     */
    public fun windows(timeline: Timeline): List<TransitionWindow> {
        if (timeline.transitions.isEmpty()) return emptyList()
        val clips = timeline.videoClips
        val starts = TimelineTimeMapper.clipStarts(timeline)
        val seen = mutableSetOf<String>()
        return timeline.transitions.mapNotNull { transition ->
            val index = clips.indexOfFirst { it.id == transition.afterClipId }
            if (index < 0 || index >= clips.lastIndex || !seen.add(transition.afterClipId)) return@mapNotNull null
            val half = transition.durationUs.coerceIn(ClipTransition.MIN_DURATION_US, ClipTransition.MAX_DURATION_US) / 2
            val outUs = minOf(half, clips[index].outputDurationUs / 2)
            val inUs = minOf(half, clips[index + 1].outputDurationUs / 2)
            val boundary = starts[index + 1]
            if (outUs <= 0 || inUs <= 0) null else TransitionWindow(transition, boundary, TimeRangeUs(boundary - outUs, boundary + inUs))
        }.sortedBy { it.boundaryUs }
    }

    /** 출력 시각 [timelineUs]의 전환 상태. 전환 구간 밖이면 `null`. 경계 시각에서 [FadeSample.amount]는 `1`이다. */
    public fun fadeAt(timeline: Timeline, timelineUs: Long): FadeSample? = fadeAt(windows(timeline), timelineUs)

    /** [windows]를 미리 구해 둔 경우의 [fadeAt]. 프레임마다 부르는 렌더러가 쓴다. */
    public fun fadeAt(windows: List<TransitionWindow>, timelineUs: Long): FadeSample? {
        val hit = windows.firstOrNull { timelineUs in it.window } ?: return null
        val amount = if (timelineUs < hit.boundaryUs) {
            (timelineUs - hit.window.startUs).toDouble() / (hit.boundaryUs - hit.window.startUs)
        } else {
            1.0 - (timelineUs - hit.boundaryUs).toDouble() / (hit.window.endExclusiveUs - hit.boundaryUs)
        }
        return FadeSample(hit.transition.kind, amount.coerceIn(0.0, 1.0).toFloat())
    }

    /** [afterClipId] 뒤 경계의 전환. 없으면 `null`. */
    public fun after(timeline: Timeline, afterClipId: String): ClipTransition? = timeline.transitions.firstOrNull { it.afterClipId == afterClipId }

    /** [afterClipId] 뒤 경계의 전환을 [transition]으로 바꾼다. `null`이면 뺀다. */
    public fun set(timeline: Timeline, afterClipId: String, transition: ClipTransition?): Timeline {
        val others = timeline.transitions.filterNot { it.afterClipId == afterClipId }
        return timeline.copy(transitions = others + listOfNotNull(transition?.copy(afterClipId = afterClipId)))
    }

    /** 지운 클립을 가리키는 전환을 뺀다. */
    public fun prune(timeline: Timeline): Timeline {
        val ids = timeline.videoClips.mapTo(mutableSetOf()) { it.id }
        val kept = timeline.transitions.filter { it.afterClipId in ids }
        return if (kept.size == timeline.transitions.size) timeline else timeline.copy(transitions = kept)
    }
}
