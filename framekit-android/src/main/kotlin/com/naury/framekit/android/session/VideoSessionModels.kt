package com.naury.framekit.android.session

import com.naury.framekit.core.effect.FilterCatalog
import com.naury.framekit.core.effect.FilterSelection
import com.naury.framekit.core.geometry.GeometryEdit
import com.naury.framekit.core.geometry.RectN
import com.naury.framekit.core.model.ProjectId
import com.naury.framekit.core.model.SourceId
import com.naury.framekit.core.video.AudioClip
import com.naury.framekit.core.video.AudioRole
import com.naury.framekit.core.video.CanvasFit
import com.naury.framekit.core.video.ClipTransition
import com.naury.framekit.core.video.TransitionKind
import com.naury.framekit.core.video.TimedOverlay
import com.naury.framekit.core.overlay.TextAnimation
import com.naury.framekit.core.overlay.TextAnimationEffect
import com.naury.framekit.core.video.CanvasSpec
import com.naury.framekit.core.video.ClipEffects
import com.naury.framekit.core.video.TimeRangeUs
import com.naury.framekit.core.video.TimedPrivacyMask
import com.naury.framekit.core.video.Timeline
import com.naury.framekit.core.video.VideoClip
import com.naury.framekit.core.video.VideoProject
import kotlinx.serialization.Serializable

/**
 * 디스크에 저장되는 확정된 영상 편집 내용.
 *
 * [SourceId]는 하나의 registry 안에서만 유효하므로, 클립은 세션 원본 목록에서의 위치로 원본을 가리킨다.
 * 원본 목록의 0번은 세션을 연 영상이고, 그 뒤 원본은 [extraSources]에 다시 열 방법을 둔다. 배경 음악도
 * 같은 방식으로 [audioSources]를 쓴다.
 */
@Serializable
public data class VideoProjectSnapshot(
    val projectId: String,
    val revision: Long,
    val grainSeed: Long,
    val clips: List<VideoClipSnapshot>,
    val privacyMasks: List<TimedMaskSnapshot> = emptyList(),
    val canvasAspectWidth: Int? = null,
    val canvasAspectHeight: Int? = null,
    val canvasFit: String = CanvasFit.FIT.name,
    val extraSources: List<SourceReference> = emptyList(),
    val audioSources: List<SourceReference> = emptyList(),
    val audioClips: List<AudioClipSnapshot> = emptyList(),
    val overlays: List<TimedOverlaySnapshot> = emptyList(),
    val watermark: WatermarkSnapshot? = null,
    val duckMusic: Boolean = false,
    val transitions: List<TransitionSnapshot> = emptyList(),
) {
    /** 이전 판과 바이너리 호환을 위한 생성자. */
    @Deprecated("duckMusic을 받는 생성자를 쓴다.", level = DeprecationLevel.HIDDEN)
    public constructor(
        projectId: String,
        revision: Long,
        grainSeed: Long,
        clips: List<VideoClipSnapshot>,
        privacyMasks: List<TimedMaskSnapshot> = emptyList(),
        canvasAspectWidth: Int? = null,
        canvasAspectHeight: Int? = null,
        canvasFit: String = CanvasFit.FIT.name,
        extraSources: List<SourceReference> = emptyList(),
        audioSources: List<SourceReference> = emptyList(),
        audioClips: List<AudioClipSnapshot> = emptyList(),
        overlays: List<TimedOverlaySnapshot> = emptyList(),
        watermark: WatermarkSnapshot? = null,
    ) : this(
        projectId, revision, grainSeed, clips, privacyMasks, canvasAspectWidth, canvasAspectHeight, canvasFit, extraSources, audioSources, audioClips,
        overlays, watermark, false,
    )

    /** 이전 판과 바이너리 호환을 위한 생성자. */
    @Deprecated("transitions를 받는 생성자를 쓴다.", level = DeprecationLevel.HIDDEN)
    public constructor(
        projectId: String,
        revision: Long,
        grainSeed: Long,
        clips: List<VideoClipSnapshot>,
        privacyMasks: List<TimedMaskSnapshot>,
        canvasAspectWidth: Int?,
        canvasAspectHeight: Int?,
        canvasFit: String,
        extraSources: List<SourceReference>,
        audioSources: List<SourceReference>,
        audioClips: List<AudioClipSnapshot>,
        overlays: List<TimedOverlaySnapshot>,
        watermark: WatermarkSnapshot?,
        duckMusic: Boolean,
    ) : this(
        projectId, revision, grainSeed, clips, privacyMasks, canvasAspectWidth, canvasAspectHeight, canvasFit, extraSources, audioSources, audioClips,
        overlays, watermark, duckMusic, emptyList(),
    )

    /**
     * @param sources 세션 원본 목록 순서대로 새로 등록한 registry 키.
     * @param audio [audioSources] 순서대로 새로 등록한 registry 키.
     * @throws IllegalArgumentException 클립이나 음악이 목록에 없는 원본을 가리킬 때.
     */
    public fun toProject(sources: List<SourceId>, audio: List<SourceId> = emptyList()): VideoProject = VideoProject(
        id = ProjectId(projectId),
        timeline = Timeline(
            videoClips = clips.map { it.toModel(sources) },
            audioClips = audioClips.map { it.toModel(audio) },
            overlays = overlays.map(TimedOverlaySnapshot::toModel),
            privacyMasks = privacyMasks.map(TimedMaskSnapshot::toModel),
            watermark = watermark?.toModel(),
            duckMusic = duckMusic,
            transitions = transitions.mapNotNull(TransitionSnapshot::toModel),
        ),
        canvas = CanvasSpec(canvasAspectWidth, canvasAspectHeight, CanvasFit.entries.firstOrNull { it.name == canvasFit } ?: CanvasFit.FIT),
        grainSeed = grainSeed,
        revision = revision,
    )

    public companion object {
        /**
         * @param sources 세션 원본 목록 순서대로의 registry 키.
         * @param audio 배경 음악 원본 목록 순서대로의 registry 키.
         */
        public fun of(project: VideoProject, sources: List<SourceId>, audio: List<SourceId> = emptyList()): VideoProjectSnapshot = VideoProjectSnapshot(
            projectId = project.id.value,
            revision = project.revision,
            grainSeed = project.grainSeed,
            clips = project.timeline.videoClips.map { VideoClipSnapshot.of(it, sources) },
            privacyMasks = project.timeline.privacyMasks.map(TimedMaskSnapshot::of),
            canvasAspectWidth = project.canvas.aspectWidth,
            canvasAspectHeight = project.canvas.aspectHeight,
            canvasFit = project.canvas.fit.name,
            audioClips = project.timeline.audioClips.map { AudioClipSnapshot.of(it, audio) },
            overlays = project.timeline.overlays.map(TimedOverlaySnapshot::of),
            watermark = project.timeline.watermark?.let(WatermarkSnapshot::of),
            duckMusic = project.timeline.duckMusic,
            transitions = project.timeline.transitions.map(TransitionSnapshot::of),
        )
    }
}

/** 저장 형식의 [VideoClip]. 구간은 원본 시간(µs)이다. */
@Serializable
public data class VideoClipSnapshot(
    val id: String,
    val sourceIndex: Int,
    val startUs: Long,
    val endUs: Long,
    val speed: Double = 1.0,
    val muted: Boolean = false,
    val volume: Double = 1.0,
    val geometry: GeometrySnapshot = GeometrySnapshot(),
    val adjustments: AdjustmentsSnapshot = AdjustmentsSnapshot(),
    val filterPresetId: String = FilterCatalog.ORIGINAL_ID,
    val filterIntensity: Double = 0.0,
    /** 소리를 끈 원본 구간. start, end를 차례로 담는다. */
    val mutedRanges: List<Long> = emptyList(),
    val freezeFrame: Boolean = false,
) {
    /** 이전 판과 바이너리 호환을 위한 생성자. */
    @Deprecated("freezeFrame을 받는 생성자를 쓴다.", level = DeprecationLevel.HIDDEN)
    public constructor(
        id: String,
        sourceIndex: Int,
        startUs: Long,
        endUs: Long,
        speed: Double = 1.0,
        muted: Boolean = false,
        volume: Double = 1.0,
        geometry: GeometrySnapshot = GeometrySnapshot(),
        adjustments: AdjustmentsSnapshot = AdjustmentsSnapshot(),
        filterPresetId: String = FilterCatalog.ORIGINAL_ID,
        filterIntensity: Double = 0.0,
        mutedRanges: List<Long> = emptyList(),
    ) : this(id, sourceIndex, startUs, endUs, speed, muted, volume, geometry, adjustments, filterPresetId, filterIntensity, mutedRanges, false)

    public fun toModel(sources: List<SourceId>): VideoClip {
        require(sourceIndex in sources.indices) { "Unknown clip source" }
        return VideoClip(
            id = id,
            source = sources[sourceIndex],
            sourceRange = TimeRangeUs(startUs, endUs),
            speed = speed,
            effects = ClipEffects(geometry.toModel(), adjustments.toModel(), FilterSelection(filterPresetId, filterIntensity)),
            muted = muted,
            volume = volume,
            mutedRanges = mutedRanges.chunked(2).filter { it.size == 2 }.map { TimeRangeUs(it[0], it[1]) },
            freezeFrame = freezeFrame,
        )
    }

    public companion object {
        public fun of(clip: VideoClip, sources: List<SourceId>): VideoClipSnapshot = VideoClipSnapshot(
            id = clip.id,
            sourceIndex = sources.indexOf(clip.source).also { require(it >= 0) { "Unknown clip source" } },
            startUs = clip.sourceRange.startUs,
            endUs = clip.sourceRange.endExclusiveUs,
            speed = clip.speed,
            muted = clip.muted,
            volume = clip.volume,
            geometry = GeometrySnapshot.of(clip.effects.geometry),
            adjustments = AdjustmentsSnapshot.of(clip.effects.adjustments),
            filterPresetId = clip.effects.filter.presetId,
            filterIntensity = clip.effects.filter.intensity,
            mutedRanges = clip.mutedRanges.flatMap { listOf(it.startUs, it.endExclusiveUs) },
            freezeFrame = clip.freezeFrame,
        )
    }
}

/** 저장 형식의 [GeometryEdit]. [crop]은 left, top, right, bottom 순서다. */
@Serializable
public data class GeometrySnapshot(
    val quarterTurns: Int = 0,
    val straightenDegrees: Double = 0.0,
    val flipX: Boolean = false,
    val flipY: Boolean = false,
    val crop: List<Double> = listOf(0.0, 0.0, 1.0, 1.0),
) {
    public fun toModel(): GeometryEdit = GeometryEdit(
        quarterTurns = quarterTurns,
        straightenDegrees = straightenDegrees,
        flipX = flipX,
        flipY = flipY,
        crop = if (crop.size == 4) RectN(crop[0], crop[1], crop[2], crop[3]) else RectN.Full,
    )

    public companion object {
        public fun of(g: GeometryEdit): GeometrySnapshot =
            GeometrySnapshot(g.quarterTurns, g.straightenDegrees, g.flipX, g.flipY, listOf(g.crop.left, g.crop.top, g.crop.right, g.crop.bottom))
    }
}

/** 저장 형식의 [TimedPrivacyMask]. 구간은 출력 시간(µs)이다. */
@Serializable
public data class TimedMaskSnapshot(val mask: PrivacyMaskSnapshot, val startUs: Long, val endUs: Long) {
    public fun toModel(): TimedPrivacyMask = TimedPrivacyMask(mask.toModel(), TimeRangeUs(startUs, endUs))

    public companion object {
        public fun of(timed: TimedPrivacyMask): TimedMaskSnapshot =
            TimedMaskSnapshot(PrivacyMaskSnapshot.of(timed.mask), timed.range.startUs, timed.range.endExclusiveUs)
    }
}

/** 저장 형식의 [AudioClip]. [sourceIndex]는 오디오 원본(배경 음악·음성) 목록에서의 위치다. */
@Serializable
public data class AudioClipSnapshot(
    val id: String,
    val sourceIndex: Int,
    val startUs: Long,
    val endUs: Long,
    val timelineStartUs: Long,
    val volume: Double = 1.0,
    val loop: Boolean = false,
    val role: AudioRole = AudioRole.MUSIC,
    val timelineEndUs: Long? = null,
    val fadeInUs: Long = 0,
    val fadeOutUs: Long = 0,
    val startOffsetUs: Long = 0,
) {
    public fun toModel(sources: List<SourceId>): AudioClip {
        require(sourceIndex in sources.indices) { "Unknown audio source" }
        return AudioClip(id, sources[sourceIndex], TimeRangeUs(startUs, endUs), timelineStartUs, volume, loop, role, timelineEndUs, fadeInUs, fadeOutUs, startOffsetUs)
    }

    public companion object {
        public fun of(clip: AudioClip, sources: List<SourceId>): AudioClipSnapshot = AudioClipSnapshot(
            id = clip.id,
            sourceIndex = sources.indexOf(clip.source).also { require(it >= 0) { "Unknown audio source" } },
            startUs = clip.sourceRange.startUs,
            endUs = clip.sourceRange.endExclusiveUs,
            timelineStartUs = clip.timelineStartUs,
            volume = clip.volume,
            loop = clip.loop,
            role = clip.role,
            timelineEndUs = clip.timelineEndUs,
            fadeInUs = clip.fadeInUs,
            fadeOutUs = clip.fadeOutUs,
            startOffsetUs = clip.startOffsetUs,
        )
    }
}

/**
 * 저장 형식의 [TimedOverlay]. 구간은 출력 시간(µs)이다.
 *
 * @property animation 등장·퇴장 효과. 효과가 없거나 이전 판 세션이면 `null`이다.
 */
@Serializable
public data class TimedOverlaySnapshot(
    val overlay: OverlaySnapshot,
    val startUs: Long,
    val endUs: Long,
    val animation: TextAnimationSnapshot? = null,
) {
    /** 이전 판과 바이너리 호환을 위한 생성자. */
    @Deprecated("animation을 받는 생성자를 쓴다.", level = DeprecationLevel.HIDDEN)
    public constructor(overlay: OverlaySnapshot, startUs: Long, endUs: Long) : this(overlay, startUs, endUs, null)

    public fun toModel(): TimedOverlay = TimedOverlay(overlay.toModel(), TimeRangeUs(startUs, endUs), animation?.toModel() ?: TextAnimation.NONE)

    public companion object {
        public fun of(timed: TimedOverlay): TimedOverlaySnapshot = TimedOverlaySnapshot(
            OverlaySnapshot.of(timed.overlay),
            timed.range.startUs,
            timed.range.endExclusiveUs,
            timed.animation.takeUnless { it.isNone }?.let(TextAnimationSnapshot::of),
        )
    }
}

/** 저장 형식의 [TextAnimation]. 효과는 이름으로 저장해 모르는 효과는 복원 때 없음으로 읽는다. 시간은 µs다. */
@Serializable
public data class TextAnimationSnapshot(
    val enter: String = TextAnimationEffect.NONE.name,
    val exit: String = TextAnimationEffect.NONE.name,
    val enterDurationUs: Long = TextAnimation.DEFAULT_DURATION_US,
    val exitDurationUs: Long = TextAnimation.DEFAULT_DURATION_US,
) {
    public fun toModel(): TextAnimation = TextAnimation(
        enter = effectOf(enter),
        exit = effectOf(exit),
        enterDurationUs = enterDurationUs.coerceIn(TextAnimation.MIN_DURATION_US, TextAnimation.MAX_DURATION_US),
        exitDurationUs = exitDurationUs.coerceIn(TextAnimation.MIN_DURATION_US, TextAnimation.MAX_DURATION_US),
    )

    public companion object {
        public fun of(animation: TextAnimation): TextAnimationSnapshot =
            TextAnimationSnapshot(animation.enter.name, animation.exit.name, animation.enterDurationUs, animation.exitDurationUs)

        private fun effectOf(name: String): TextAnimationEffect = TextAnimationEffect.entries.firstOrNull { it.name == name } ?: TextAnimationEffect.NONE
    }
}

/** 저장 형식의 [ClipTransition]. [kind]는 이름으로 저장해 모르는 종류는 복원 때 뺀다. */
@Serializable
public data class TransitionSnapshot(val afterClipId: String, val kind: String, val durationUs: Long = ClipTransition.DEFAULT_DURATION_US) {
    public fun toModel(): ClipTransition? =
        TransitionKind.entries.firstOrNull { it.name == kind }?.let { ClipTransition(afterClipId, it, durationUs) }

    public companion object {
        public fun of(transition: ClipTransition): TransitionSnapshot = TransitionSnapshot(transition.afterClipId, transition.kind.name, transition.durationUs)
    }
}
