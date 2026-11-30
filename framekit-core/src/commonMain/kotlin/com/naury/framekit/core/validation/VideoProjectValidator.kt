package com.naury.framekit.core.validation

import com.naury.framekit.core.model.MediaType
import com.naury.framekit.core.model.SourceId
import com.naury.framekit.core.model.SourceMetadata
import com.naury.framekit.core.overlay.MaskShape
import com.naury.framekit.core.overlay.TextAnimation
import com.naury.framekit.core.video.ClipTransition
import com.naury.framekit.core.video.FreezeFrames
import com.naury.framekit.core.video.TimeRangeUs
import com.naury.framekit.core.video.Timeline
import com.naury.framekit.core.video.TimelineTimeMapper
import com.naury.framekit.core.video.VideoClip
import com.naury.framekit.core.video.VideoProject

/** 주어진 소스로 [VideoProject]를 재생하고 내보낼 수 있는지 검사한다. */
public object VideoProjectValidator {

    /**
     * @param sources 프로젝트가 참조하는 모든 소스의 메타데이터.
     * @param minClipOutputDurationUs 출력 시간 기준(속도 적용 후) 허용되는 가장 짧은 clip 길이.
     */
    public fun validate(project: VideoProject, sources: Map<SourceId, SourceMetadata>, minClipOutputDurationUs: Long): ValidationResult {
        val issues = mutableListOf<ValidationIssue>()
        val timeline = project.timeline
        if (timeline.videoClips.isEmpty()) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "timeline.videoClips", "At least one clip is required")
        }
        val ids = timeline.videoClips.map { it.id } + timeline.audioClips.map { it.id } +
            timeline.overlays.map { it.overlay.id } + timeline.privacyMasks.map { it.mask.id }
        ids.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.forEach { id ->
            issues += ValidationIssue(ValidationCode.DUPLICATE_ID, "timeline", "Duplicate id $id")
        }
        timeline.videoClips.forEachIndexed { index, clip -> validateClip(clip, "timeline.videoClips[$index]", sources, minClipOutputDurationUs, issues) }
        timeline.audioClips.forEachIndexed { index, audio ->
            val path = "timeline.audioClips[$index]"
            val metadata = sources[audio.source]
            if (metadata == null || !metadata.hasAudio) {
                issues += ValidationIssue(ValidationCode.SOURCE_MISMATCH, "$path.source", "Source has no audio")
            } else {
                validateRange(audio.sourceRange, metadata.durationUs ?: 0L, "$path.sourceRange", issues)
            }
            if (audio.timelineStartUs < 0) issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "$path.timelineStartUs", "Must not be negative")
            if (!audio.volume.isFinite() || audio.volume !in 0.0..VideoClip.MAX_VOLUME) {
                issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "$path.volume", "Expected 0..2")
            }
        }
        validateTransitions(timeline, issues)
        val duration = TimelineTimeMapper.durationUs(timeline)
        (timeline.overlays.map { it.range } + timeline.privacyMasks.map { it.range }).forEachIndexed { index, range ->
            if (range.isEmpty || range.startUs < 0 || range.endExclusiveUs > duration) {
                issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "timeline.timed[$index].range", "Must lie inside the timeline")
            }
        }
        timeline.overlays.forEachIndexed { index, timed ->
            val animation = timed.animation
            val range = TextAnimation.MIN_DURATION_US..TextAnimation.MAX_DURATION_US
            if (animation.enterDurationUs !in range || animation.exitDurationUs !in range) {
                issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "timeline.overlays[$index].animation", "Durations must be in $range µs")
            }
        }
        OverlayValidator.validate(timeline.overlays.map { it.overlay }, emptyList(), issues)
        OverlayValidator.validateWatermark(timeline.watermark, "timeline.watermark", issues)
        OverlayValidator.validatePrivacy(timeline.privacyMasks.map { it.mask }, issues)
        if (timeline.privacyMasks.size > Timeline.MAX_PRIVACY_MASKS) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "timeline.privacyMasks", "At most ${Timeline.MAX_PRIVACY_MASKS} masks")
        }
        timeline.privacyMasks.forEachIndexed { index, timed ->
            if (timed.mask.shape is MaskShape.Brush) {
                issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "timeline.privacyMasks[$index].shape", "Brush masks are image-only")
            }
        }
        return ValidationResult.of(issues)
    }

    private fun validateClip(
        clip: VideoClip,
        path: String,
        sources: Map<SourceId, SourceMetadata>,
        minDurationUs: Long,
        issues: MutableList<ValidationIssue>,
    ) {
        val metadata = sources[clip.source]
        if (metadata == null || metadata.mediaType != MediaType.VIDEO) {
            issues += ValidationIssue(ValidationCode.SOURCE_MISMATCH, "$path.source", "Not a registered video source")
            return
        }
        if (clip.freezeFrame) {
            validateFreeze(clip, metadata.durationUs ?: 0L, path, issues)
        } else {
            validateRange(clip.sourceRange, metadata.durationUs ?: 0L, "$path.sourceRange", issues)
        }
        if (!clip.speed.isFinite() || clip.speed !in VideoClip.MIN_SPEED..VideoClip.MAX_SPEED) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "$path.speed", "Expected 0.25..4")
            return
        }
        if (!clip.volume.isFinite() || clip.volume !in 0.0..VideoClip.MAX_VOLUME) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "$path.volume", "Expected 0..2")
        }
        if (!clip.sourceRange.isEmpty && clip.outputDurationUs < minDurationUs) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "$path.duration", "Clip is shorter than ${minDurationUs}us after speed")
        }
        val geometryIssues = mutableListOf<ValidationIssue>()
        ImageProjectValidator.validateGeometry(clip.effects.geometry, geometryIssues, "$path.geometry")
        if (geometryIssues.isEmpty() && metadata.uprightSize.isValid) {
            ImageProjectValidator.validateCropArea(clip.effects.geometry, metadata.uprightSize, "$path.geometry", geometryIssues)
        }
        issues += geometryIssues
        ImageProjectValidator.validateEffects(clip.effects.adjustments, clip.effects.filter, "$path.", issues)
    }

    // 정지 화면은 프레임 시각만 원본 안에 있으면 되고, 길이는 원본과 상관없다.
    private fun validateFreeze(clip: VideoClip, sourceDurationUs: Long, path: String, issues: MutableList<ValidationIssue>) {
        if (clip.sourceRange.startUs !in 0 until sourceDurationUs) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "$path.sourceRange", "Freeze frame must lie inside the source")
        }
        if (clip.sourceRange.isEmpty || clip.sourceRange.durationUs > FreezeFrames.MAX_DURATION_US) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "$path.duration", "Expected 1..${FreezeFrames.MAX_DURATION_US}us")
        }
        if (clip.speed != 1.0) issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "$path.speed", "Freeze frames play at speed 1")
    }

    private fun validateTransitions(timeline: Timeline, issues: MutableList<ValidationIssue>) {
        val ids = timeline.videoClips.mapTo(mutableSetOf()) { it.id }
        val seen = mutableSetOf<String>()
        timeline.transitions.forEachIndexed { index, transition ->
            val path = "timeline.transitions[$index]"
            if (transition.afterClipId !in ids) issues += ValidationIssue(ValidationCode.UNKNOWN_REFERENCE, "$path.afterClipId", "Unknown clip")
            if (!seen.add(transition.afterClipId)) issues += ValidationIssue(ValidationCode.DUPLICATE_ID, "$path.afterClipId", "One transition per boundary")
            if (transition.durationUs !in ClipTransition.MIN_DURATION_US..ClipTransition.MAX_DURATION_US) {
                issues += ValidationIssue(
                    ValidationCode.OUT_OF_RANGE,
                    "$path.durationUs",
                    "Expected ${ClipTransition.MIN_DURATION_US}..${ClipTransition.MAX_DURATION_US}",
                )
            }
        }
    }

    private fun validateRange(range: TimeRangeUs, sourceDurationUs: Long, path: String, issues: MutableList<ValidationIssue>) {
        if (range.startUs < 0 || range.isEmpty || range.endExclusiveUs > sourceDurationUs) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, path, "Range must be non-empty and inside the source duration")
        }
    }
}
