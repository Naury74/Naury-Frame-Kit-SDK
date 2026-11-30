package com.naury.framekit.core.video

/** 출력 시각에 보이는 원본 프레임. [sourceTimeUs]는 [clip] 원본의 시간(µs)이다. */
public data class FrameReference(val clip: VideoClip, val sourceTimeUs: Long)

/**
 * 정지 화면 클립 계산. 정지 화면은 [VideoClip.freezeFrame]이 `true`인 클립으로, 원본의 프레임 하나를 정한 길이만큼 보여 준다.
 * 클립의 기하·색 편집은 그대로 적용하고 소리는 없다.
 */
public object FreezeFrames {
    public const val DEFAULT_DURATION_US: Long = 2_000_000L
    public const val MAX_DURATION_US: Long = 10_000_000L

    /** 정지 화면 길이 선택지(µs). */
    public val durationPresets: List<Long> = listOf(1_000_000L, 2_000_000L, 3_000_000L, 5_000_000L)

    /**
     * 출력 시각 [timelineUs]에 보이는 프레임. 타임라인 끝이면 마지막 클립의 마지막 프레임이다.
     *
     * @return 타임라인이 비었거나 시간이 음수이면 `null`.
     */
    public fun frameAt(timeline: Timeline, timelineUs: Long): FrameReference? {
        val position = TimelineTimeMapper.locate(timeline, timelineUs) ?: return null
        val clip = position.clip
        val time = if (clip.freezeFrame) clip.sourceRange.startUs else position.sourceTimeUs.coerceIn(clip.sourceRange.startUs, clip.sourceRange.endExclusiveUs - 1)
        return FrameReference(clip, time)
    }

    /**
     * 출력 시각 [timelineUs]의 프레임으로 [durationUs] 길이의 정지 화면을 만들어 그 자리에 넣는다.
     *
     * 클립 가운데면 그 클립을 나눠 사이에 넣고, 나눈 조각이 [minClipOutputUs]보다 짧아지면 가까운 경계에 넣는다.
     * 뒤의 클립은 [durationUs]만큼 뒤로 밀리고, 출력 시간에 붙은 텍스트·가리기·소리는 그대로다.
     *
     * @param durationUs 정지 화면 길이(µs), [minClipOutputUs]..[MAX_DURATION_US].
     * @param freezeId 정지 화면 클립 id.
     * @param splitId 클립을 나눌 때 뒤 조각의 id.
     * @return 새 타임라인. 타임라인이 비었거나 길이가 범위를 벗어나면 `null`.
     */
    public fun insert(timeline: Timeline, timelineUs: Long, durationUs: Long, minClipOutputUs: Long, freezeId: String, splitId: String): Timeline? {
        if (durationUs < minClipOutputUs || durationUs > MAX_DURATION_US) return null
        val position = TimelineTimeMapper.locate(timeline, timelineUs) ?: return null
        val frame = frameAt(timeline, timelineUs) ?: return null
        val source = frame.clip
        val freeze = VideoClip(
            id = freezeId,
            source = source.source,
            sourceRange = TimeRangeUs(frame.sourceTimeUs, frame.sourceTimeUs + durationUs),
            effects = source.effects,
            freezeFrame = true,
        )
        val total = TimelineTimeMapper.durationUs(timeline)
        val offset = timelineUs - position.clipStartUs
        val base: Timeline
        val index: Int
        when {
            timelineUs >= total -> {
                base = timeline
                index = timeline.videoClips.size
            }
            offset < minClipOutputUs -> {
                base = timeline
                index = position.clipIndex
            }
            position.clip.outputDurationUs - offset < minClipOutputUs -> {
                base = timeline
                index = position.clipIndex + 1
            }
            else -> {
                base = TimelineTimeMapper.split(timeline, timelineUs, minClipOutputUs, splitId) ?: return null
                index = position.clipIndex + 1
            }
        }
        val clips = base.videoClips.toMutableList().apply { add(index, freeze) }
        return base.copy(videoClips = clips)
    }
}
