package com.naury.framekit.ui.video.editor

import com.naury.framekit.core.overlay.ImageOverlay
import com.naury.framekit.core.video.TimeRangeUs
import com.naury.framekit.core.video.AudioClip
import com.naury.framekit.android.result.EditorErrorCode
import com.naury.framekit.android.session.SourceReference
import com.naury.framekit.android.source.SourceLocation
import com.naury.framekit.core.effect.AdjustmentKind
import com.naury.framekit.core.geometry.CropAspectRatio
import com.naury.framekit.core.history.HistoryTransaction
import com.naury.framekit.core.model.SourceId
import com.naury.framekit.core.overlay.EmojiCatalog
import com.naury.framekit.core.video.FreezeFrames
import com.naury.framekit.core.video.TimelineTimeMapper
import com.naury.framekit.core.video.VideoClip
import com.naury.framekit.core.video.VideoProject
import com.naury.framekit.ui.component.ExportStageUi
import com.naury.framekit.ui.tool.PrivacySettings
import com.naury.framekit.ui.tool.PrivacyShape
import com.naury.framekit.ui.video.contract.VideoTool
import com.naury.framekit.video.source.AudioSourceInfo
import com.naury.framekit.video.source.VideoSourceInfo

/** 열어 둔 영상 원본. [reference]는 세션에 저장해 프로세스 종료 뒤 다시 열 때 쓴다. */
internal data class LoadedVideo(val info: VideoSourceInfo, val location: SourceLocation, val reference: SourceReference?)

/** 열어 둔 배경 음악 원본. [name]은 화면에 보일 파일 이름이다. */
internal data class LoadedAudio(val info: AudioSourceInfo, val location: SourceLocation, val reference: SourceReference?, val name: String?)

internal sealed interface VideoEditorUiState {
    /** 시스템 picker나 카메라 앱을 기다리는 중. */
    data class AwaitingSource(val mode: VideoSourceMode) : VideoEditorUiState

    data object Loading : VideoEditorUiState

    data class LoadFailed(val code: EditorErrorCode, val canChooseAnother: Boolean) : VideoEditorUiState

    /**
     * @property selectedClipId 클립 단위 도구(구간·자르기·회전·보정·필터·속도·소리)가 고치는 클립.
     * @property busy 클립이나 음악을 불러오는 중이면 `true`.
     * @property selectedAudioId 타임라인에서 고른 배경 음악·음성 조각. 고르면 아래에 그 조각의 동작이 나온다.
     * @property originalSelected 선택한 클립의 원본 소리 줄을 골랐으면 `true`(구간 음소거 등).
     * @property muteSelection 원본 소리에서 끌 구간을 고르는 중이면 그 구간(출력 시간 µs).
     * @property selectedBoundaryId 타임라인에서 고른 클립 경계(앞 클립 id). 고르면 아래에 그 경계의 전환 선택이 나온다.
     * @property showSaveSheet 저장 설정 화면을 띄웠으면 `true`.
     * @property frameGrabs 사진으로 담은 장면 수. 영상을 저장하면 함께 전달된다.
     * @property grabbingFrame 장면을 사진으로 만드는 중이면 `true`.
     * @property freezeDurationUs 정지 화면 넣기에 쓸 길이(µs).
     */
    data class Ready(
        val sources: Map<SourceId, LoadedVideo>,
        val transaction: HistoryTransaction<VideoProject>,
        val selectedClipId: String,
        val music: Map<SourceId, LoadedAudio> = emptyMap(),
        val activeTool: VideoTool? = null,
        val cropAspect: CropAspectRatio = CropAspectRatio.Free,
        val draggingCrop: Boolean = false,
        val adjustKind: AdjustmentKind = AdjustmentKind.BRIGHTNESS,
        val privacy: PrivacySettings = PrivacySettings(shape = PrivacyShape.RECTANGLE),
        val selectedMaskId: String? = null,
        val selectedOverlayId: String? = null,
        val editingTextId: String? = null,
        val stickerCategory: EmojiCatalog.Category? = EmojiCatalog.Category.SMILEYS,
        val export: ExportUiState? = null,
        val showDiscardDialog: Boolean = false,
        val showDraftDialog: Boolean = false,
        val showApplyHint: Boolean = false,
        val notice: VideoNotice? = null,
        val busy: Boolean = false,
        val selectedAudioId: String? = null,
        val originalSelected: Boolean = false,
        val muteSelection: TimeRangeUs? = null,
        val selectedBoundaryId: String? = null,
        val showSaveSheet: Boolean = false,
        val frameGrabs: Int = 0,
        val grabbingFrame: Boolean = false,
        val freezeDurationUs: Long = FreezeFrames.DEFAULT_DURATION_US,
    ) : VideoEditorUiState {
        val displayed: VideoProject get() = transaction.displayed
        val clips: List<VideoClip> get() = displayed.timeline.videoClips

        /** 선택한 클립. 선택이 사라졌으면 첫 클립. */
        val clip: VideoClip get() = clips.firstOrNull { it.id == selectedClipId } ?: clips.first()
        val source: VideoSourceInfo get() = sources.getValue(clip.source).info
        val location: SourceLocation get() = sources.getValue(clip.source).location
        val clipStartUs: Long get() = VideoTimelineEditing.clipStart(displayed, clip.id)
        val durationUs: Long get() = TimelineTimeMapper.durationUs(displayed.timeline)
        val sourceDurationUs: Long get() = source.metadata.durationUs ?: clip.sourceRange.endExclusiveUs
        val isDirty: Boolean get() = transaction.history.isDirty
        // 새로 연 텍스트를 비워 둔 채면 적용해도 빠지므로 바뀐 것으로 보지 않는다.
        val hasDraftChanges: Boolean
            get() = transaction.draft?.let { draft ->
                val overlays = draft.timeline.overlays
                val blank = overlays.firstOrNull { it.overlay.id == editingTextId }?.overlay.let { it is ImageOverlay.Text && it.text.isBlank() }
                val isNew = transaction.history.current.timeline.overlays.none { it.overlay.id == editingTextId }
                val compared = if (blank && isNew) draft.copy(timeline = draft.timeline.copy(overlays = overlays.filterNot { it.overlay.id == editingTextId })) else draft
                // 문구가 빈 워터마크는 없는 것과 같다(워터마크 도구를 열기만 한 경우).
                val settled = if (compared.timeline.watermark?.text?.isBlank() == true) compared.copy(timeline = compared.timeline.copy(watermark = null)) else compared
                !settled.sameContentAs(transaction.history.current)
            } == true

        /** 고른 오디오 조각. */
        val selectedAudio: AudioClip? get() = displayed.timeline.audioClips.firstOrNull { it.id == selectedAudioId }
    }
}

/** 원본을 받아 올 방법. */
internal sealed interface VideoSourceMode {
    /** 영상 picker. [maxItems]가 2 이상이면 여러 개를 고른다. */
    data class Pick(val maxItems: Int) : VideoSourceMode

    /** 카메라 앱으로 녹화. */
    data object Capture : VideoSourceMode
}

/** 스낵바로 한 번 보여 줄 안내. */
internal enum class VideoNotice {
    MASK_LIMIT,

    /** 프로세스 종료 뒤 확정된 편집이 돌아왔다. 실행 취소 기록은 비어 있다. */
    RESTORED,

    /** 저장 중에 프로세스가 종료됐다. 파일은 만들어지지 않았으니 다시 저장해야 한다. */
    EXPORT_INTERRUPTED,
    SPEED_TOO_LONG,
    SPEED_TOO_SHORT,

    /** 설정한 최대 클립 수에 도달했다. */
    CLIP_LIMIT,

    /** 초기화로 여러 항목(가리기·스티커·배경 음악)을 한 번에 지웠다. 실행 취소를 함께 제안한다. */
    CLEARED,

    /** 더 붙이면 최대 길이를 넘는다. */
    TIMELINE_FULL,

    /** 재생 위치가 클립 경계이거나 나누면 최소 길이보다 짧아진다. */
    SPLIT_UNAVAILABLE,

    /** 고른 영상이나 음악을 열 수 없다. */
    ADD_FAILED,

    /** 고른 영상이 호스트가 정한 최소 자르기 크기보다 작아 붙이지 않았다. */
    CLIP_TOO_SMALL,

    /** 저장 설정으로는 호스트가 정한 파일 크기 안에 맞출 수 없다. */
    SIZE_UNREACHABLE,

    /** 장면을 사진으로 담았다. */
    FRAME_ADDED,

    /** 장면을 사진으로 만들지 못했다. */
    FRAME_FAILED,

    /** 사진으로 담을 수 있는 장면 수에 도달했다. */
    FRAME_LIMIT,

    /** 이전 세션의 일부 원본을 다시 열 수 없어 그 클립이나 음악을 빼고 복원했다. */
    PARTIALLY_RESTORED,

    /** 고른 소리 조각의 음량을 맞췄다. 되돌리기를 함께 제안한다. */
    LOUDNESS_MATCHED,

    /** 파형을 아직 읽지 못했거나 소리가 거의 없어 음량을 잴 수 없다. */
    LOUDNESS_UNAVAILABLE,
}

internal sealed interface ExportUiState {
    /** @property progress Media3가 진행률을 추정할 수 있으면 인코딩 중 `0..1`. */
    data class Running(val stage: ExportStageUi, val progress: Float? = null) : ExportUiState
    data class Failed(val code: EditorErrorCode) : ExportUiState
}
