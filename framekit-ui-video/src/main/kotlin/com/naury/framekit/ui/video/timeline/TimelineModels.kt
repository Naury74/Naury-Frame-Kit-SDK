package com.naury.framekit.ui.video.timeline

import com.naury.framekit.core.model.SourceId
import com.naury.framekit.core.video.TimeRangeUs

/** 타임라인에 그릴 클립. 시간은 모두 µs다. [freezeFrame]이면 [sourceRange] 시작 프레임 하나만 보인다. */
internal data class TimelineClip(
    val id: String,
    val source: SourceId,
    val sourceRange: TimeRangeUs,
    val speed: Double,
    val outputStartUs: Long,
    val outputDurationUs: Long,
    val frameAspect: Float,
    val freezeFrame: Boolean = false,
)

/**
 * 클립 경계. [afterClipId] 클립과 다음 클립 사이이며 [boundaryUs]는 출력 시간이다.
 *
 * @property hasTransition 이 경계에 전환이 있으면 `true`.
 * @property window 전환이 덮는 출력 구간. 전환이 없으면 `null`.
 */
internal data class TimelineBoundary(
    val afterClipId: String,
    val boundaryUs: Long,
    val hasTransition: Boolean,
    val selected: Boolean,
    val window: TimeRangeUs? = null,
)

/** 텍스트·스티커·가리기 줄의 항목 종류. */
internal enum class TimelineItemKind { OVERLAY, MASK, MUSIC }

/** 출력 시간 [range] 동안 보이는 텍스트·스티커·마스크. */
internal data class TimelineItem(val kind: TimelineItemKind, val id: String, val range: TimeRangeUs, val selected: Boolean)
