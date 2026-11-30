package com.naury.framekit.ui.video.editor

import com.naury.framekit.core.audio.AudioLoudness
import com.naury.framekit.core.overlay.Watermark
import com.naury.framekit.video.audio.Waveform
import com.naury.framekit.core.video.TimeRanges
import com.naury.framekit.core.video.AudioEditing
import java.io.File
import com.naury.framekit.android.capture.CaptureFiles
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.view.Surface
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.naury.framekit.android.input.EditorInput
import com.naury.framekit.android.result.EditedMedia
import com.naury.framekit.android.result.EditorError
import com.naury.framekit.android.result.EditorErrorCode
import com.naury.framekit.android.result.FrameKitException
import com.naury.framekit.android.result.FrameKitResult
import com.naury.framekit.android.session.EditorSessionStore
import com.naury.framekit.android.session.ProjectAssetStore
import com.naury.framekit.android.session.SessionRecord
import com.naury.framekit.android.source.SessionSourceRegistry
import com.naury.framekit.android.source.SourceLocation
import com.naury.framekit.core.effect.AdjustmentKind
import com.naury.framekit.core.effect.Adjustments
import com.naury.framekit.core.effect.ColorEffectSpec
import com.naury.framekit.core.effect.FilterCatalog
import com.naury.framekit.core.effect.FilterSelection
import com.naury.framekit.core.geometry.CropAspectRatio
import com.naury.framekit.core.geometry.CropBoundsCalculator
import com.naury.framekit.core.geometry.CropHandle
import com.naury.framekit.core.geometry.CropHandleDrag
import com.naury.framekit.core.geometry.GeometryEdit
import com.naury.framekit.core.geometry.GeometryFrame
import com.naury.framekit.core.geometry.GeometryOperations
import com.naury.framekit.core.geometry.PointN
import com.naury.framekit.core.geometry.RectN
import com.naury.framekit.core.history.EditHistory
import com.naury.framekit.core.history.HistoryTransaction
import com.naury.framekit.core.model.ProjectId
import com.naury.framekit.core.model.SourceId
import com.naury.framekit.core.overlay.EmojiCatalog
import com.naury.framekit.core.overlay.ImageOverlay
import com.naury.framekit.core.overlay.MaskShape
import com.naury.framekit.core.overlay.PrivacyMask
import com.naury.framekit.core.overlay.TextStyleSpec
import com.naury.framekit.core.validation.VideoProjectValidator
import com.naury.framekit.core.video.AudioClip
import com.naury.framekit.core.video.AudioRole
import com.naury.framekit.core.video.CanvasSpec
import com.naury.framekit.core.video.ClipEffects
import com.naury.framekit.core.video.TimeRangeUs
import com.naury.framekit.core.video.TimedOverlay
import com.naury.framekit.core.overlay.TextAnimation
import com.naury.framekit.core.video.TimedPrivacyMask
import com.naury.framekit.core.video.Timeline
import com.naury.framekit.core.video.TimelineTimeMapper
import com.naury.framekit.core.video.VideoClip
import com.naury.framekit.core.video.VideoProject
import com.naury.framekit.image.effect.ColorEffectRenderer
import com.naury.framekit.image.effect.CpuColorEffectRenderer
import com.naury.framekit.ui.component.ExportStageUi
import com.naury.framekit.ui.tool.OverlayGestures
import com.naury.framekit.ui.tool.PrivacySettings
import com.naury.framekit.ui.tool.PrivacyShape
import com.naury.framekit.ui.video.contract.VideoEditorRequest
import com.naury.framekit.ui.video.contract.VideoTool
import com.naury.framekit.ui.video.editor.VideoSessionRecorder.Companion.toInput
import com.naury.framekit.ui.video.editor.VideoSessionRecorder.Companion.toReference
import com.naury.framekit.ui.video.editor.VideoTimelineEditing as Edit
import com.naury.framekit.ui.video.timeline.TimelineItemKind
import com.naury.framekit.video.VideoPlanFactory
import com.naury.framekit.video.VideoRenderPlan
import com.naury.framekit.video.export.VideoExportConfig
import com.naury.framekit.video.export.VideoExportEstimate
import com.naury.framekit.video.export.VideoExportEstimator
import com.naury.framekit.core.video.ClipTransition
import com.naury.framekit.core.video.FreezeFrames
import com.naury.framekit.core.video.TransitionKind
import com.naury.framekit.core.video.VideoQuality
import com.naury.framekit.core.video.VideoCodec
import com.naury.framekit.core.video.VideoTransitions
import com.naury.framekit.video.export.VideoExportProgress
import com.naury.framekit.video.preview.VideoPlaybackState
import com.naury.framekit.video.preview.VideoPreviewEngine
import com.naury.framekit.video.source.AudioSourceInfo
import com.naury.framekit.video.source.VideoSourceInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.random.Random
import android.graphics.Canvas
import android.graphics.Paint
import com.naury.framekit.core.effect.AutoEnhance
import com.naury.framekit.core.model.PixelSize
import com.naury.framekit.core.geometry.Affine2D
import com.naury.framekit.image.render.toAndroidMatrix
import com.naury.framekit.ui.config.toCore
import com.naury.framekit.android.event.EditorEventRecorder
import com.naury.framekit.android.project.EditedProject
import com.naury.framekit.android.session.SourceFingerprint
import com.naury.framekit.android.session.VideoProjectSnapshot
import com.naury.framekit.ui.video.editor.VideoSessionRecorder.Companion.fingerprint
import com.naury.framekit.android.event.EditorEventState
import com.naury.framekit.android.event.EditorKind
import com.naury.framekit.android.event.track
import kotlinx.coroutines.flow.map

/** 편집한 영상을 저장한다. 실제 앱에서는 [VideoExportCoordinator][com.naury.framekit.video.export.VideoExportCoordinator]다. */
internal fun interface VideoExporter {
    suspend fun export(
        project: VideoProject,
        sources: Map<SourceId, VideoSourceInfo>,
        locations: Map<SourceId, SourceLocation>,
        audioSources: Map<SourceId, AudioSourceInfo>,
        config: VideoExportConfig,
        onProgress: (VideoExportProgress) -> Unit,
    ): EditedMedia
}

/** 출력 시각의 결과 화면을 사진으로 저장한다. 실제 앱에서는 [VideoFrameGrabber][com.naury.framekit.video.frame.VideoFrameGrabber]다. */
internal fun interface FrameGrabber {
    suspend fun grab(plan: VideoRenderPlan, timelineUs: Long): EditedMedia
}

/** 타임라인 프레임. 실제 앱에서는 [VideoThumbnailLoader][com.naury.framekit.video.thumbnail.VideoThumbnailLoader]다. */
internal fun interface VideoFrameSource {
    suspend fun frame(location: SourceLocation, sourceKey: String, timeUs: Long, heightPx: Int): Bitmap?
}

/**
 * 영상 편집 세션 하나의 상태 홀더.
 *
 * 편집 방식은 사진 편집기를 따른다. 초안 도구(구간·자르기·회전·속도·텍스트)는 도구를 열고 적용할 때까지가
 * 실행 취소 한 단계이고, 슬라이더는 드래그당, 클립 나누기·순서 변경·추가·삭제는 각각 한 단계다. 클립 단위
 * 도구는 선택한 클립을 고친다. 미리보기는 표시 중인 프로젝트를 짧게 모았다가 다시 구성하고, 저장은 항상
 * 확정된 프로젝트를 쓴다.
 */
internal class VideoEditorViewModel(
    private val request: VideoEditorRequest,
    private val savedState: SavedStateHandle,
    private val registry: SessionSourceRegistry,
    private val readSource: (SourceId) -> VideoSourceInfo,
    private val exporter: VideoExporter,
    previewEngineFactory: (CoroutineScope) -> VideoPreviewEngine,
    private val frames: VideoFrameSource,
    private val ioDispatcher: CoroutineDispatcher,
    private val colorRenderer: ColorEffectRenderer = CpuColorEffectRenderer,
    private val previewDebounceMillis: Long = PREVIEW_DEBOUNCE_MILLIS,
    private val closeables: List<Closeable> = emptyList(),
    sessionStore: EditorSessionStore? = null,
    snapshotDebounceMillis: Long = SNAPSHOT_DEBOUNCE_MILLIS,
    private val readAudio: (SourceId) -> AudioSourceInfo = { throw FrameKitException(EditorErrorCode.UNSUPPORTED_OPERATION, "No audio reader") },
    private val describe: (Uri) -> String? = { null },
    private val captureFile: (() -> Pair<File, Uri>)? = null,
    cleanup: (() -> Unit)? = null,
    private val waveformLoader: (SourceLocation) -> Waveform? = { null },
    private val stillFrames: (VideoRenderPlan) -> VideoRenderPlan = { it },
    private val frameGrabber: FrameGrabber? = null,
    private val deleteOutput: (Uri) -> Unit = {},
    private val hevcSupported: () -> Boolean = { false },
    // 담은 장면 사진을 영상과 같은 저장 위치(갤러리·호스트 폴더)로 옮긴다.
    private val deliverPhotos: (List<EditedMedia>) -> List<EditedMedia> = { it },
) : ViewModel(), VideoCanvasActions {

    // 사진으로 담은 장면. 영상을 저장하면 결과에 함께 넣고, 저장하지 않고 닫으면 지운다.
    private val grabbedFrames = mutableListOf<EditedMedia>()

    private val _state = MutableStateFlow<VideoEditorUiState>(VideoEditorUiState.Loading)
    val state: StateFlow<VideoEditorUiState> = _state.asStateFlow()

    private val _result = MutableStateFlow<FrameKitResult?>(null)

    /** 최종 결과. 이 값이 `null`이 아니게 되는 즉시 Activity가 종료된다. */
    val result: StateFlow<FrameKitResult?> = _result.asStateFlow()

    private val engine = previewEngineFactory(viewModelScope)

    private val _waveforms = MutableStateFlow<Map<SourceId, Waveform>>(emptyMap())

    /** 원본(영상의 소리·배경 음악·음성)별 파형. 타임라인의 소리 줄에 그린다. 처음 보이면 그때 읽는다. */
    val waveforms: StateFlow<Map<SourceId, Waveform>> = _waveforms.asStateFlow()
    private val waveformsLoading = mutableSetOf<SourceId>()

    /** 미리보기의 재생 위치와 상태(미리보기 타임라인의 출력 시간 기준). */
    val playback: StateFlow<VideoPlaybackState> = engine.state

    private val _previewSize = MutableStateFlow<Pair<Int, Int>?>(null)

    /** 미리보기가 보여 주는 프레임 크기. 출력 캔버스이며, 자르는 중에는 선택한 클립의 자르기 전 프레임이다. */
    val previewSize: StateFlow<Pair<Int, Int>?> = _previewSize.asStateFlow()

    private val _previewFailed = MutableStateFlow(false)

    /** 미리보기를 구성하지 못했으면 `true`. 재생 오류는 [playback]의 `error`로 온다. */
    val previewFailed: StateFlow<Boolean> = _previewFailed.asStateFlow()

    private val _filterThumbnails = MutableStateFlow<Map<String, Bitmap>>(emptyMap())
    val filterThumbnails: StateFlow<Map<String, Bitmap>> = _filterThumbnails.asStateFlow()

    private var exportJob: Job? = null
    private var thumbnailJob: Job? = null
    private var thumbnailClipSource: SourceId? = null
    private var cropDragStart: Pair<CropHandle, RectN>? = null
    private var straightenStart: GeometryEdit? = null
    private var trimEdge: TrimEdge? = null
    private var maskAnchor: PointN? = null
    // 바로 기록되는 도구(보정·필터 등)를 열 때의 프로젝트. 뒤로 가기·취소 때 이 상태로 되돌린다.
    private var toolEntry: VideoProject? = null

    // 워터마크 도구를 다시 열 때 채울 마지막 값.
    private var lastWatermark: Watermark? = null
    private var maskEditStart: Triple<String, RectN, Boolean>? = null
    private var resumeAfterScrub = false
    private var overlayGestureStart: ImageOverlay? = null
    private var planRevision = 0L
    private var lastPreviewProject: VideoProject? = null
    private var shownPreviewProject: VideoProject? = null
    private var pendingSeekUs: Long? = null
    private val previewRequests = MutableStateFlow<VideoProject?>(null)
    private val session = sessionStore?.let { VideoSessionRecorder(it, savedState, viewModelScope, ioDispatcher, snapshotDebounceMillis) }

    // 권한을 잃은 원본을 다시 고를 때까지 이전 세션을 들고 있다가, 같은 영상인지 확인한 뒤에만 복원한다.
    private var pendingRestore: SessionRecord? = null

    // 처음 열 때 되살릴 다시 편집 내용.
    private var pendingReedit: EditedProject? = null

    val config get() = request.config

    // 호스트가 허용한 자르기 비율(core 값)과 최소 크기(원본 px). IO 스레드의 openVideo가 읽으므로 init보다 먼저 둔다.
    private val cropAspects: List<CropAspectRatio> = request.config.crop.aspects.map { it.toCore() }
    private val minCropWidth = request.config.crop.minWidthPx.toDouble()
    private val minCropHeight = request.config.crop.minHeightPx.toDouble()

    /** 클립을 더 붙이거나 나눌 수 있는 설정이면 `true`. */
    val multiClip: Boolean get() = config.maxClipCount > 1

    // 분석 이벤트. 화면이 다시 만들어져도 같은 실행으로 묶이도록 id를 저장해 둔다.
    private val events = savedState.get<String>(KEY_EVENT_SESSION).let { saved ->
        EditorEventRecorder(EditorKind.VIDEO, saved ?: EditorEventRecorder.newSessionId().also { savedState[KEY_EVENT_SESSION] = it }, opened = saved != null)
    }

    init {
        events.track(viewModelScope, state.map(::eventState), result)
        // 이전 저장이 중단되며 남긴 임시 MP4를 지운다(수 GB일 수 있다).
        cleanup?.let { task -> viewModelScope.launch(ioDispatcher) { runCatching(task) } }
        if (savedState.contains(VideoSessionRecorder.KEY_SESSION_ID) && session != null) restore() else start()
        viewModelScope.launch {
            state.collect { current ->
                if (current is VideoEditorUiState.Ready) {
                    requestPreview(current)
                    loadWaveforms(current)
                }
            }
        }
        viewModelScope.launch {
            previewRequests.filterNotNull().collectLatest { project ->
                delay(previewDebounceMillis)
                showPreview(project)
            }
        }
    }

    // 소리가 있는 영상 원본과 소리 조각 원본의 파형을 한 번씩 읽는다.
    private fun loadWaveforms(ready: VideoEditorUiState.Ready) {
        val wanted = ready.clips.mapNotNull { clip -> ready.sources[clip.source]?.takeIf { it.info.metadata.hasAudio }?.let { clip.source to it.location } } +
            ready.displayed.timeline.audioClips.mapNotNull { clip -> ready.music[clip.source]?.let { clip.source to it.location } }
        wanted.distinctBy { it.first }.forEach { (id, location) ->
            if (id in _waveforms.value || !waveformsLoading.add(id)) return@forEach
            viewModelScope.launch(ioDispatcher) {
                val waveform = runCatching { waveformLoader(location) }.getOrNull()
                if (waveform != null) _waveforms.update { it + (id to waveform) }
            }
        }
    }

    // ---- 열기·복원 ----

    /** 이 요청으로 처음에 고를 수 있는 최대 영상 수. */
    private val pickLimit: Int
        get() = when (val input = request.input) {
            is EditorInput.Pick -> minOf(input.maxItems, config.maxClipCount)
            else -> 1
        }

    private fun start() {
        pendingReedit = request.project?.takeIf { it.video != null }
        when (val input = request.input) {
            is EditorInput.UriSource, is EditorInput.FileSource -> load(input)
            is EditorInput.Multiple -> load(input.items.first(), then = input.items.drop(1))
            is EditorInput.Pick -> {
                val picked = savedState.get<ArrayList<Uri>>(KEY_PICKED_URIS)
                if (picked.isNullOrEmpty()) {
                    _state.value = VideoEditorUiState.AwaitingSource(VideoSourceMode.Pick(pickLimit))
                } else {
                    load(EditorInput.UriSource(picked.first()), then = picked.drop(1).map(EditorInput::UriSource))
                }
            }
            is EditorInput.Capture -> {
                val path = savedState.get<String>(KEY_CAPTURE_PATH)
                if (path != null && CaptureFiles.isFilled(File(path))) {
                    load(EditorInput.FileSource(path))
                } else {
                    _state.value = VideoEditorUiState.AwaitingSource(VideoSourceMode.Capture)
                }
            }
        }
    }

    private fun restore() {
        viewModelScope.launch {
            val previous = withContext(ioDispatcher) { session?.loadPrevious() }
            if (previous == null) {
                start()
            } else {
                pendingRestore = previous
                load(previous.source.toInput())
            }
        }
    }

    /** picker 결과와 함께 호출된다. 빈 목록은 사용자가 picker를 닫았다는 뜻이다. */
    fun onPicked(uris: List<Uri>) {
        if (uris.isEmpty()) {
            if (_state.value is VideoEditorUiState.AwaitingSource) finish(FrameKitResult.Cancelled)
            return
        }
        val limited = uris.take(maxOf(1, pickLimit))
        savedState[KEY_PICKED_URIS] = ArrayList(limited)
        load(EditorInput.UriSource(limited.first()), then = limited.drop(1).map(EditorInput::UriSource))
    }

    /** 한 개 picker 결과. `null`은 picker를 닫았다는 뜻이다. */
    fun onPicked(uri: Uri?) = onPicked(listOfNotNull(uri))

    /** 촬영 파일을 만들고 카메라 앱에 넘길 Uri를 돌려준다. 만들 수 없으면 실패로 닫고 `null`. */
    fun prepareCapture(): Uri? {
        val factory = captureFile ?: return null.also { finish(FrameKitResult.Failure(EditorError(EditorErrorCode.CAMERA_UNAVAILABLE))) }
        return try {
            val (file, uri) = factory()
            savedState[KEY_CAPTURE_PATH] = file.absolutePath
            uri
        } catch (error: Exception) {
            logFailure("capture", FrameKitException(EditorErrorCode.OUTPUT_WRITE_FAILED, cause = error))
            finish(FrameKitResult.Failure(EditorError(EditorErrorCode.OUTPUT_WRITE_FAILED)))
            null
        }
    }

    /** 카메라 앱이 돌아왔다. 찍지 않고 돌아오면 취소로 닫는다. */
    fun onCaptured(success: Boolean) {
        val path = savedState.get<String>(KEY_CAPTURE_PATH)
        if (success && path != null && CaptureFiles.isFilled(File(path))) {
            load(EditorInput.FileSource(path))
        } else {
            CaptureFiles.delete(path)
            savedState.remove<String>(KEY_CAPTURE_PATH)
            finish(FrameKitResult.Cancelled)
        }
    }

    /** 카메라를 쓸 수 없거나 권한이 거부됐다. */
    fun onCaptureFailed(code: EditorErrorCode) = finish(FrameKitResult.Failure(EditorError(code)))

    /** 원본을 열지 못한 뒤 picker로 돌아간다. */
    fun chooseAnother() {
        savedState.remove<ArrayList<Uri>>(KEY_PICKED_URIS)
        _state.value = VideoEditorUiState.AwaitingSource(VideoSourceMode.Pick(pickLimit))
    }

    /** @param then 처음 영상 뒤에 이어 붙일 영상. 처음 상태(기준)로 들어가 실행 취소 대상이 아니다. */
    private fun load(input: EditorInput, then: List<EditorInput> = emptyList()) {
        _state.value = VideoEditorUiState.Loading
        viewModelScope.launch {
            try {
                val reedit = pendingReedit
                pendingReedit = null
                val restoring = pendingRestore != null || reedit != null
                _state.value = withContext(ioDispatcher) {
                    val (sourceId, loaded) = openVideo(input)
                    val previous = session?.attach(pendingRestore, input, sourceId, loaded.info)
                    pendingRestore = null
                    if (reedit != null) restoredState(reeditRecord(reedit, input, loaded), sourceId, loaded, reedit.fingerprints) else restoredState(previous, sourceId, loaded)
                }
                if (then.isNotEmpty() && !restoring) addClipInputs(then, asBaseline = true)
            } catch (error: FrameKitException) {
                logFailure("load", error)
                _state.value = VideoEditorUiState.LoadFailed(error.code, canChooseAnother = request.input is EditorInput.Pick)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                logFailure("load", FrameKitException(EditorErrorCode.UNKNOWN, cause = error))
                _state.value = VideoEditorUiState.LoadFailed(EditorErrorCode.UNKNOWN, canChooseAnother = request.input is EditorInput.Pick)
            }
        }
    }

    /** IO 스레드에서 영상 원본을 등록하고 읽는다. */
    private fun openVideo(input: EditorInput): Pair<SourceId, LoadedVideo> {
        val sourceId = registry.register(input)
        val info = readSource(sourceId)
        val location = registry.location(sourceId) ?: throw FrameKitException(EditorErrorCode.SOURCE_UNAVAILABLE, "Source has no location")
        if ((info.metadata.durationUs ?: 0L) < config.minClipDurationUs) {
            throw FrameKitException(EditorErrorCode.INVALID_SOURCE, "Video is shorter than the minimum clip")
        }
        startGeometry(info.metadata.uprightSize)
        return sourceId to LoadedVideo(info, location, input.toReference())
    }

    private fun openAudio(input: EditorInput, name: String?): Pair<SourceId, LoadedAudio> {
        val sourceId = registry.register(input)
        val info = readAudio(sourceId)
        val location = registry.location(sourceId) ?: throw FrameKitException(EditorErrorCode.SOURCE_UNAVAILABLE, "Source has no location")
        return sourceId to LoadedAudio(info, location, input.toReference(), name)
    }

    // 다시 편집 내용을 세션 복원과 같은 길로 되살린다. 추가 영상은 호스트가 이번에 넘긴 원본을 쓴다.
    private fun reeditRecord(project: EditedProject, main: EditorInput, loaded: LoadedVideo): SessionRecord {
        if (loaded.info.fingerprint() != project.fingerprints.first()) throw FrameKitException(EditorErrorCode.INVALID_SOURCE, "Source differs from the project")
        val inputs = (request.input as? EditorInput.Multiple)?.items ?: listOf(main)
        val snapshot = checkNotNull(project.video).project.copy(extraSources = inputs.drop(1).mapNotNull { it.toReference() })
        return SessionRecord("", checkNotNull(main.toReference()), project.fingerprints.first(), snapshot = null, exportWasInterrupted = false, videoSnapshot = snapshot)
    }

    /** @param expected 다시 편집이면 원본 순서대로의 확인용 정보. 이때는 원본이나 편집이 맞지 않으면 일부만 되살리지 않고 실패한다. */
    private fun restoredState(previous: SessionRecord?, mainId: SourceId, main: LoadedVideo, expected: List<SourceFingerprint>? = null): VideoEditorUiState.Ready {
        val sources = mutableMapOf(mainId to main)
        val music = mutableMapOf<SourceId, LoadedAudio>()
        val snapshot = previous?.videoSnapshot
        // 이전 세션에서 붙였던 원본을 다시 연다. 열지 못한 원본의 클립은 빼고 복원한다.
        val extra = snapshot?.extraSources.orEmpty().mapIndexed { index, reference ->
            if (expected != null) {
                val (id, loaded) = openVideo(reference.toInput())
                if (loaded.info.fingerprint() != expected.getOrNull(index + 1)) throw FrameKitException(EditorErrorCode.INVALID_SOURCE, "Source differs from the project")
                sources[id] = loaded
                return@mapIndexed id to reference
            }
            runCatching { openVideo(reference.toInput()) }.getOrNull()?.let { (id, loaded) ->
                sources[id] = loaded
                id to reference
            }
        }
        val audio = snapshot?.audioSources.orEmpty().map { reference ->
            runCatching { openAudio(reference.toInput(), null) }.getOrNull()?.let { (id, loaded) ->
                music[id] = loaded
                id to reference
            }
        }
        val restoredPair = session?.restoredProject(previous, extra, audio)
        val restored = restoredPair?.first?.takeIf { project ->
            val metadata = sources.mapValues { it.value.info.metadata } + music.mapValues { it.value.info.metadata }
            VideoProjectValidator.validate(project, metadata, config.minClipDurationUs).isValid &&
                TimelineTimeMapper.durationUs(project.timeline) <= config.maxTimelineDurationUs &&
                project.timeline.videoClips.size <= config.maxClipCount &&
                // 지금 자르기 제약에 맞지 않는 클립이 있으면 복원하지 않고 처음부터 연다.
                project.timeline.videoClips.all { clip ->
                    sources[clip.source]?.let { meetsCropConstraints(clip.effects.geometry, it.info.metadata.uprightSize) } == true
                }
        }
        if (expected != null && (restored == null || restoredPair?.second == true)) throw FrameKitException(EditorErrorCode.INVALID_PROJECT, "The project does not fit these sources")
        // 허용 길이보다 긴 영상은 앞부분만 남긴 채로 열고, 사용자가 구간을 옮겨 고른다.
        val duration = main.info.metadata.durationUs ?: 0L
        val firstClipId = restored?.timeline?.videoClips?.firstOrNull { it.source == mainId }?.id ?: newId()
        val clip = VideoClip(
            firstClipId,
            mainId,
            TimeRangeUs(0, min(duration, config.maxTimelineDurationUs)),
            effects = ClipEffects(geometry = startGeometry(main.info.metadata.uprightSize)),
        )
        val baseline = VideoProject(
            restored?.id ?: ProjectId(newId()),
            Timeline(listOf(clip), watermark = config.watermark?.initialWatermark),
            grainSeed = restored?.grainSeed ?: Random.nextLong(),
        )
        val transaction = if (restored != null) HistoryTransaction(EditHistory.restore(baseline, restored)) else HistoryTransaction.start(baseline)
        val notice = when {
            expected != null -> null
            previous?.exportWasInterrupted == true -> VideoNotice.EXPORT_INTERRUPTED
            restored != null && restoredPair.second -> VideoNotice.PARTIALLY_RESTORED
            restored != null && !restored.sameContentAs(baseline) -> VideoNotice.RESTORED
            else -> null
        }
        if (expected != null || previous?.exportWasInterrupted == true || restoredPair?.second == true) session?.saveCommitted(transaction.history.current)
        return VideoEditorUiState.Ready(sources, transaction, transaction.history.current.timeline.videoClips.first().id, music = music, notice = notice)
    }

    // ---- 미리보기 ----

    private fun requestPreview(ready: VideoEditorUiState.Ready) {
        val project = previewProject(ready)
        if (lastPreviewProject?.sameContentAs(project) == true) return
        lastPreviewProject = project
        previewRequests.value = project
    }

    private fun previewProject(ready: VideoEditorUiState.Ready): VideoProject {
        val project = ready.displayed
        return when {
            // 자르기·회전 중에는 선택한 클립만, 잘리기 전 전체 프레임으로 보여 주고 그 위에 자르기 프레임을 그린다.
            ready.activeTool?.isGeometry == true -> {
                val clip = ready.clip.let { it.copy(effects = it.effects.copy(geometry = it.effects.geometry.copy(crop = RectN.Full))) }
                project.copy(timeline = Timeline(listOf(clip)))
            }
            // 텍스트·스티커를 고치는 동안에는 화면이 직접 그려 손가락을 바로 따라가게 한다.
            ready.activeTool == VideoTool.TEXT || ready.activeTool == VideoTool.STICKER ->
                project.copy(timeline = project.timeline.copy(overlays = emptyList()))
            // 워터마크를 고치는 동안에도 화면이 그려, 슬라이더를 움직일 때마다 재생 구성을 다시 만들지 않는다.
            ready.activeTool == VideoTool.WATERMARK -> project.copy(timeline = project.timeline.copy(watermark = null))
            else -> project
        }
    }

    private fun showPreview(project: VideoProject) {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        shownPreviewProject = project
        val plan = try {
            VideoPlanFactory.create(
                project,
                ready.sources.mapValues { it.value.info },
                ready.sources.mapValues { it.value.location } + ready.music.mapValues { it.value.location },
                PREVIEW_SHORT_SIDE,
                ready.music.mapValues { it.value.info },
            ).copy(projectRevision = ++planRevision)
        } catch (error: FrameKitException) {
            logFailure("preview", error)
            return
        }
        if (plan.clips.none { it.clip.freezeFrame }) return applyPreview(plan, project)
        // 정지 화면은 원본 프레임 이미지가 있어야 재생할 수 있다. 이미지는 한 번만 만들고, 늦게 끝난 이전 계획은 엔진이 버린다.
        viewModelScope.launch {
            val prepared = try {
                withContext(ioDispatcher) { stillFrames(plan) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                logFailure("preview", error as? FrameKitException ?: FrameKitException(EditorErrorCode.DECODE_FAILED, cause = error))
                _previewFailed.value = true
                return@launch
            }
            applyPreview(prepared, project)
        }
    }

    private fun applyPreview(plan: VideoRenderPlan, project: VideoProject) {
        val duration = TimelineTimeMapper.durationUs(project.timeline)
        val position = (pendingSeekUs ?: engine.state.value.positionUs).coerceIn(0, max(0, duration - FRAME_US))
        pendingSeekUs = null
        _previewSize.value = plan.canvasSize.width to plan.canvasSize.height
        try {
            engine.setPlan(plan, position)
            _previewFailed.value = false
        } catch (error: RuntimeException) {
            // 미리보기 구성에 실패해도 편집과 저장은 계속할 수 있게 한다. 화면에는 미리보기 오류를 표시한다.
            logFailure("preview", FrameKitException(EditorErrorCode.DECODE_FAILED, cause = error))
            _previewFailed.value = true
        }
    }

    /** 미리보기를 같은 프로젝트로 다시 구성한다. 구성이나 재생에 실패한 뒤 다시 시도할 때 쓴다. */
    fun retryPreview() {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        val project = previewProject(ready)
        lastPreviewProject = project
        showPreview(project)
    }

    fun togglePlayback() {
        if (engine.state.value.isPlaying) engine.pause() else engine.play()
    }

    /** 출력 시간으로 탐색한다. 사용자가 드래그하는 동안 [scrubbing]이면 정확도보다 속도를 우선한다. */
    fun seekTo(positionUs: Long, scrubbing: Boolean = false) {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (scrubbing && engine.state.value.isPlaying) {
            // 재생 중에 끌었으면 손을 뗀 뒤 그 위치부터 다시 재생한다.
            resumeAfterScrub = true
            engine.pause()
        }
        engine.setScrubbing(scrubbing)
        // 직접 고른 위치가 다시 구성할 때 갈 위치보다 나중이므로 그쪽을 버린다.
        pendingSeekUs = null
        engine.seekTo(positionUs.coerceIn(0, max(0, ready.durationUs - FRAME_US)))
    }

    fun finishScrub() {
        engine.setScrubbing(false)
        if (resumeAfterScrub) {
            resumeAfterScrub = false
            engine.play()
        }
    }

    fun attachSurface(surface: Surface, width: Int, height: Int) = engine.attachSurface(surface, width, height)

    fun detachSurface(surface: Surface) = engine.detachSurface(surface)

    /** Activity가 멈출 때 호출된다. 백그라운드에서는 재생을 계속하지 않는다. */
    fun onStop() = engine.pause()

    /** [source] 원본의 타임라인 프레임. 읽을 수 없으면 `null`. */
    suspend fun timelineFrame(source: SourceId, sourceTimeUs: Long, heightPx: Int): Bitmap? {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return null
        val location = ready.sources[source]?.location ?: return null
        return frames.frame(location, source.value, sourceTimeUs, heightPx)
    }

    // ---- 도구 ----

    fun dismissNotice() = updateReady { it.copy(notice = null) }

    fun selectTool(tool: VideoTool) {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (ready.activeTool != null || ready.export != null || ready.transaction.isActive || ready.busy || tool !in config.enabledTools) return
        if (tool == VideoTool.WATERMARK && watermarkLocked) return
        if (tool == VideoTool.TRANSITION) return
        if (ready.clip.freezeFrame && tool in FREEZE_HIDDEN_TOOLS) return
        if (tool == VideoTool.FILTER) ensureFilterThumbnails(ready)
        if (tool.isDraft || tool == VideoTool.STICKER) engine.pause()
        if (tool.isGeometry) {
            // 선택한 클립만 미리보므로 위치를 그 클립 안의 시간으로 바꾼다.
            pendingSeekUs = (engine.state.value.positionUs - ready.clipStartUs).coerceIn(0, ready.clip.outputDurationUs)
        }
        if (tool == VideoTool.TEXT) return openText(existingId = null)
        updateReady {
            when {
                tool == VideoTool.WATERMARK -> {
                    val begun = it.transaction.begin()
                    val draft = checkNotNull(begun.draft)
                    val start = draft.timeline.watermark ?: lastWatermark ?: config.watermark?.template() ?: Watermark("")
                    it.copy(activeTool = tool, transaction = begun.update(draft.copy(timeline = draft.timeline.copy(watermark = start))))
                }
                tool.isDraft -> it.copy(activeTool = tool, cropAspect = entryAspect(it), transaction = it.transaction.begin())
                else -> it.copy(activeTool = tool, selectedMaskId = null, selectedOverlayId = null)
            }
        }
        // 바로 기록되는 도구는 열 때의 상태를 기억해 두었다가, 취소하면 그 상태로 되돌린다.
        if (!tool.isDraft) toolEntry = (_state.value as? VideoEditorUiState.Ready)?.transaction?.history?.current
    }

    fun applyTool() {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (ready.activeTool?.isDraft != true) return
        var draft = ready.transaction.draft ?: return
        val editing = ready.editingTextId
        if (editing != null) {
            val text = draft.timeline.overlays.firstOrNull { it.overlay.id == editing }?.overlay as? ImageOverlay.Text
            if (text != null && text.text.isBlank()) draft = Edit.removeOverlay(draft, editing)
        }
        if (ready.activeTool == VideoTool.WATERMARK) {
            // 문구가 빈 워터마크는 없애는 것으로 본다.
            val watermark = draft.timeline.watermark?.takeIf { it.text.isNotBlank() }?.normalized()
            draft = draft.copy(timeline = draft.timeline.copy(watermark = watermark))
            if (watermark != null) lastWatermark = watermark
        }
        leaveGeometry(ready)
        updateReady { current ->
            val committed = current.transaction.update(Edit.clampTimed(draft)).commit()
            val selected = current.selectedOverlayId?.takeIf { id -> committed.history.current.timeline.overlays.any { it.overlay.id == id } }
            current.copy(activeTool = null, transaction = committed, editingTextId = null, selectedOverlayId = selected)
        }
    }

    // ---- 워터마크 ----

    /** 워터마크 도구에서 고친 값. 문구가 비어 있는 동안은 그려지지 않고, 그대로 적용하면 워터마크가 없어진다. */
    fun updateWatermark(transform: (Watermark) -> Watermark) = updateReady { ready ->
        val draft = ready.transaction.draft ?: return@updateReady ready
        if (ready.activeTool != VideoTool.WATERMARK) return@updateReady ready
        val next = transform(draft.timeline.watermark ?: Watermark(""))
        ready.copy(transaction = ready.transaction.update(draft.copy(timeline = draft.timeline.copy(watermark = next))))
    }

    /** 워터마크를 없애고 도구를 닫는다. 실행 취소 한 단계다. */
    fun removeWatermark() {
        updateWatermark { it.copy(text = "") }
        applyTool()
    }

    /** 호스트가 워터마크를 잠갔으면 사용자가 바꿀 수 없다. */
    internal val watermarkLocked: Boolean get() = config.watermark?.locked == true

    internal val watermarkSuggestions: List<String> get() = config.watermark?.suggestions.orEmpty()

    /** 초안 도구 취소. 프로젝트는 도구를 열기 전 상태로 돌아간다. */
    fun cancelTool() {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (ready.activeTool?.isDraft != true) return
        leaveGeometry(ready)
        updateReady { current ->
            val cancelled = current.transaction.cancel()
            val selected = current.selectedOverlayId?.takeIf { id -> cancelled.history.current.timeline.overlays.any { it.overlay.id == id } }
            current.copy(activeTool = null, transaction = cancelled, editingTextId = null, selectedOverlayId = selected)
        }
    }

    private fun leaveGeometry(ready: VideoEditorUiState.Ready) {
        if (ready.activeTool?.isGeometry == true) pendingSeekUs = ready.clipStartUs + engine.state.value.positionUs
    }

    /** 변경이 이미 확정된 도구를 닫는다. */
    fun closeTool() {
        updateReady { ready ->
            if (ready.activeTool?.isDraft != false || ready.transaction.isActive) ready else ready.copy(activeTool = null, selectedMaskId = null, selectedOverlayId = null)
        }
        if ((_state.value as? VideoEditorUiState.Ready)?.activeTool == null) toolEntry = null
    }

    fun resetTool() {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        val id = ready.clip.id
        when (ready.activeTool) {
            VideoTool.ADJUST -> commitImmediate { Edit.updateClip(it, id) { c -> c.copy(effects = c.effects.copy(adjustments = Adjustments())) } }
            VideoTool.FILTER -> commitImmediate { Edit.updateClip(it, id) { c -> c.copy(effects = c.effects.copy(filter = FilterSelection())) } }
            VideoTool.SPEED -> selectSpeed(1.0)
            VideoTool.AUDIO -> {
                val hadMusic = ready.displayed.timeline.audioClips.isNotEmpty()
                commitImmediate { Edit.setMusic(Edit.updateClip(it, id) { c -> c.copy(muted = false, volume = 1.0) }, null) }
                if (hadMusic) notifyCleared()
            }
            VideoTool.PRIVACY -> if (ready.displayed.timeline.privacyMasks.isNotEmpty()) {
                commitImmediate { it.copy(timeline = it.timeline.copy(privacyMasks = emptyList())) }
                notifyCleared()
            }
            VideoTool.STICKER -> if (ready.displayed.timeline.overlays.any { it.overlay is ImageOverlay.Sticker }) {
                commitImmediate { p -> p.copy(timeline = p.timeline.copy(overlays = p.timeline.overlays.filterNot { it.overlay is ImageOverlay.Sticker })) }
                notifyCleared()
            }
            VideoTool.TEXT -> updateEditingText { it.copy(style = TextStyleSpec()) }
            VideoTool.TRIM -> updateDraftClip { r, clip ->
                clip.copy(sourceRange = TimeRangeUs(0, min(r.sourceDurationUs, (maxClipOutputUs(r, clip) * clip.speed).roundToLong())))
            }
            VideoTool.CROP -> {
                // 자유 비율을 허용하지 않으면 첫 비율로 되돌린다.
                val aspect = resetAspect
                updateReady { it.copy(cropAspect = aspect) }
                updateDraftGeometry { r, geometry -> geometry.copy(crop = CropBoundsCalculator.maxCrop(frameOf(r, geometry), aspect)) }
            }
            VideoTool.ROTATE -> updateDraftGeometry { r, _ ->
                if (config.crop.allowsFree) GeometryEdit() else GeometryOperations.withAspect(r.source.metadata.uprightSize, GeometryEdit(), resetAspect)
            }
            VideoTool.CANVAS -> setCanvas(CanvasSpec())
            // 문구는 두고 모양만 처음 값으로 되돌린다.
            VideoTool.WATERMARK -> updateWatermark { current -> (config.watermark?.template() ?: Watermark("")).copy(text = current.text) }
            VideoTool.FRAME -> selectFreezeDuration(FreezeFrames.DEFAULT_DURATION_US)
            VideoTool.TRANSITION -> Unit
            null -> Unit
        }
    }

    // 초기화 직후의 기록. 안내의 실행 취소는 그 뒤로 기록이 바뀌지 않았을 때만 초기화를 되돌린다.
    private var clearedHistory: EditHistory<VideoProject>? = null

    // 여러 항목을 한 번에 지운 초기화는 되돌리기 쉽도록 실행 취소를 안내한다.
    private fun notifyCleared() = updateReady {
        clearedHistory = it.transaction.history
        it.copy(notice = VideoNotice.CLEARED)
    }

    /** 초기화 안내의 실행 취소를 아직 쓸 수 있으면 `true`. 초기화 뒤에 다른 편집·실행 취소가 있었으면 `false`. */
    fun canUndoCleared(): Boolean {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return false
        return clearedHistory != null && clearedHistory === ready.transaction.history && !ready.transaction.isActive
    }

    /** 초기화 안내의 실행 취소. 초기화 뒤에 기록이 바뀌었으면 아무것도 하지 않는다. */
    fun undoCleared() {
        if (!canUndoCleared()) return
        clearedHistory = null
        undo()
    }

    // ---- 클립 ----

    /** 클립을 고른다. [seek]이면 그 클립의 시작으로 이동한다. */
    fun selectClip(id: String, seek: Boolean = false) {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (ready.activeTool != null || ready.clips.none { it.id == id }) return
        updateReady { it.copy(selectedClipId = id) }
        if (seek) seekTo(Edit.clipStart(ready.displayed, id))
    }

    /** 재생 위치를 지나는 클립을 고른다. 타임라인을 끌어 재생 위치를 옮긴 뒤 호출한다. */
    fun selectClipAtPlayhead() {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (ready.activeTool != null) return
        val id = Edit.clipAt(ready.displayed, engine.state.value.positionUs) ?: return
        if (id != ready.selectedClipId) updateReady { it.copy(selectedClipId = id) }
    }

    /** 재생 위치에서 클립을 둘로 나눈다. 효과는 양쪽에 그대로 남는다. */
    fun splitAtPlayhead() {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (!multiClip || ready.transaction.isActive) return
        if (ready.clips.size >= config.maxClipCount) return updateReady { it.copy(notice = VideoNotice.CLIP_LIMIT) }
        val newId = newId()
        val split = Edit.split(ready.transaction.history.current, engine.state.value.positionUs, config.minClipDurationUs, newId)
            ?: return updateReady { it.copy(notice = VideoNotice.SPLIT_UNAVAILABLE) }
        engine.pause()
        commitImmediate { split }
        updateReady { it.copy(selectedClipId = newId) }
    }

    /** 선택한 클립을 앞(-1)이나 뒤(+1)로 옮긴다. 텍스트·마스크·음악은 출력 시간에 그대로 남는다. */
    fun moveSelectedClip(delta: Int) {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        engine.pause()
        commitImmediate { Edit.move(it, ready.clip.id, delta) }
        (_state.value as? VideoEditorUiState.Ready)?.let { seekTo(it.clipStartUs) }
    }

    fun deleteSelectedClip() {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (ready.clips.size <= 1) return
        val index = ready.clips.indexOfFirst { it.id == ready.clip.id }
        val next = ready.clips.getOrNull(index + 1) ?: ready.clips[index - 1]
        engine.pause()
        commitImmediate { Edit.remove(it, ready.clip.id) }
        updateReady { it.copy(selectedClipId = next.id) }
    }

    /** 고른 영상을 끝에 붙인다. 클립 수·전체 길이 제한을 넘는 영상은 붙이지 않는다. 한 번에 한 단계다. */
    fun addClips(uris: List<Uri>) {
        if (!multiClip) return
        addClipInputs(uris.map(EditorInput::UriSource), asBaseline = false)
    }

    /** @param asBaseline `true`면 처음 연 상태로 넣어 실행 취소 기록을 남기지 않는다(여러 개를 한 번에 열 때). */
    private fun addClipInputs(inputs: List<EditorInput>, asBaseline: Boolean) {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (inputs.isEmpty() || ready.busy || ready.transaction.isActive) return
        engine.pause()
        updateReady { it.copy(busy = true) }
        viewModelScope.launch {
            var notice: VideoNotice? = null
            val opened = withContext(ioDispatcher) {
                inputs.mapNotNull { input ->
                    try {
                        openVideo(input)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        logFailure("add", error as? FrameKitException ?: FrameKitException(EditorErrorCode.DECODE_FAILED, cause = error))
                        notice = if ((error as? FrameKitException)?.code == EditorErrorCode.SOURCE_TOO_SMALL) VideoNotice.CLIP_TOO_SMALL else VideoNotice.ADD_FAILED
                        null
                    }
                }
            }
            val current = _state.value as? VideoEditorUiState.Ready ?: return@launch
            var remaining = config.maxTimelineDurationUs - current.durationUs
            var slots = config.maxClipCount - current.clips.size
            val added = mutableListOf<VideoClip>()
            opened.forEach { (id, loaded) ->
                val length = min(loaded.info.metadata.durationUs ?: 0L, remaining)
                when {
                    slots <= 0 -> notice = VideoNotice.CLIP_LIMIT
                    length < config.minClipDurationUs -> notice = VideoNotice.TIMELINE_FULL
                    else -> {
                        added += VideoClip(newId(), id, TimeRangeUs(0, length), effects = ClipEffects(geometry = startGeometry(loaded.info.metadata.uprightSize)))
                        remaining -= length
                        slots -= 1
                        session?.addSource(id, loaded.reference)
                    }
                }
            }
            updateReady { it.copy(sources = it.sources + opened.toMap(), busy = false, notice = notice ?: it.notice) }
            if (added.isNotEmpty() && asBaseline) {
                updateReady { it.copy(transaction = HistoryTransaction.start(Edit.append(it.transaction.history.current, added))) }
            } else if (added.isNotEmpty()) {
                commitImmediate { Edit.append(it, added) }
                updateReady { it.copy(selectedClipId = added.first().id) }
                (_state.value as? VideoEditorUiState.Ready)?.let { seekTo(it.clipStartUs) }
            }
        }
    }

    // ---- 구간 자르기 ----

    /** 구간 손잡이 드래그를 시작한다. */
    fun beginTrim(edge: TrimEdge) {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (ready.activeTool != VideoTool.TRIM) return
        trimEdge = edge
        engine.pause()
    }

    /**
     * 드래그 중인 손잡이를 원본 시간 [sourceTimeUs]로 옮긴다. 남길 구간은 배속 적용 뒤 출력 시간 기준으로
     * 최소 클립 길이와, 다른 클립을 뺀 남은 최대 길이 사이로 유지된다.
     */
    fun dragTrim(sourceTimeUs: Long) {
        val edge = trimEdge ?: return
        updateDraftClip { ready, clip ->
            val range = clip.sourceRange
            val minLength = (config.minClipDurationUs * clip.speed).roundToLong()
            val maxLength = (maxClipOutputUs(ready, clip) * clip.speed).toLong()
            val next = when (edge) {
                TrimEdge.START -> {
                    val start = sourceTimeUs.coerceIn(max(0, range.endExclusiveUs - maxLength), max(0, range.endExclusiveUs - minLength))
                    TimeRangeUs(start, range.endExclusiveUs)
                }
                TrimEdge.END -> {
                    val end = sourceTimeUs.coerceIn(min(ready.sourceDurationUs, range.startUs + minLength), min(ready.sourceDurationUs, range.startUs + maxLength))
                    TimeRangeUs(range.startUs, end)
                }
            }
            // 타임라인 손잡이를 끄는 동안에는 재생 위치를 두어야 가운데 재생 헤드 기준 화면이 손가락을 따라간다.
            if (edgeTrimOrigin == null) {
                val start = ready.clipStartUs
                pendingSeekUs = if (edge == TrimEdge.START) start else start + ((next.durationUs / clip.speed).toLong() - FRAME_US).coerceAtLeast(0)
            }
            clip.copy(sourceRange = next)
        }
    }

    fun endTrim() {
        trimEdge = null
    }

    // 다른 클립의 길이를 뺀, 이 클립이 가질 수 있는 최대 출력 길이.
    private fun maxClipOutputUs(ready: VideoEditorUiState.Ready, clip: VideoClip): Long =
        config.maxTimelineDurationUs - (TimelineTimeMapper.durationUs(ready.displayed.timeline) - clip.outputDurationUs)

    // ---- 자르기·회전 ----

    fun selectAspect(aspect: CropAspectRatio) {
        // 자유 비율이 없으면 직접 입력도 없으므로 목록 밖 비율은 받지 않는다.
        if (!config.crop.allowsFree && aspect !in cropAspects) return
        updateReady { it.copy(cropAspect = aspect) }
        updateDraftGeometry { ready, geometry -> GeometryOperations.withAspect(ready.source.metadata.uprightSize, geometry, aspect) }
    }

    override fun beginCropDrag(handle: CropHandle) {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (ready.activeTool != VideoTool.CROP) return
        cropDragStart = handle to ready.clip.effects.geometry.crop
        updateReady { it.copy(draggingCrop = true) }
    }

    override fun dragCrop(dx: Double, dy: Double) {
        val (handle, start) = cropDragStart ?: return
        updateDraftGeometry { ready, geometry ->
            val frame = frameOf(ready, geometry)
            val aspect = when (val ratio = ready.cropAspect) {
                CropAspectRatio.Free -> null
                else -> CropBoundsCalculator.resolvePixelAspect(frame, ratio)
            }
            geometry.copy(crop = CropHandleDrag.drag(frame, start, handle, dx, dy, aspect, minCropWidth, minCropHeight))
        }
    }

    override fun endCropDrag() {
        cropDragStart = null
        updateReady { it.copy(draggingCrop = false) }
    }

    fun rotateLeft() = updateDraftGeometry { ready, geometry -> keepAspect(ready, GeometryOperations.rotateCounterClockwise(geometry)) }

    fun rotateRight() = updateDraftGeometry { ready, geometry -> keepAspect(ready, GeometryOperations.rotateClockwise(geometry)) }

    // 자르기 중 90° 회전하면 프레임의 가로세로가 뒤바뀐다. 고른 비율 칩과 실제 프레임이 어긋나지 않도록 다시 맞춘다.
    // 자유 비율을 허용하지 않으면 회전 도구에서도 돌리기 전 비율을 유지한다.
    private fun keepAspect(ready: VideoEditorUiState.Ready, geometry: GeometryEdit): GeometryEdit {
        val upright = ready.source.metadata.uprightSize
        return when {
            ready.activeTool == VideoTool.CROP && ready.cropAspect != CropAspectRatio.Free -> GeometryOperations.withAspect(upright, geometry, ready.cropAspect)
            !config.crop.allowsFree -> {
                val before = ready.clip.effects.geometry
                val aspect = cropAspects.firstOrNull { matches(it, before, upright) } ?: cropAspects.first()
                GeometryOperations.withAspect(upright, geometry, aspect)
            }
            else -> geometry
        }
    }

    fun flipHorizontal() = updateDraftGeometry { _, geometry -> GeometryOperations.flipHorizontal(geometry) }

    fun flipVertical() = updateDraftGeometry { _, geometry -> GeometryOperations.flipVertical(geometry) }

    fun changeStraighten(degrees: Double) {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        val start = straightenStart ?: ready.clip.effects.geometry.also { straightenStart = it }
        updateDraftGeometry { current, geometry ->
            val upright = current.source.metadata.uprightSize
            val next = GeometryOperations.withStraighten(upright, start, degrees)
            // 기울이면 자르기가 줄어든다. 최소 크기보다 작아지는 각도에서는 멈춘다.
            if (CropBoundsCalculator.meetsSize(GeometryFrame(upright, next), next.crop, minCropWidth, minCropHeight)) next else geometry
        }
    }

    fun finishStraighten() {
        straightenStart = null
    }

    // ---- 자르기 제약 ----

    // [geometry]의 자르기가 [aspect]와 같은 비율이면 `true`. 자유 비율은 늘 맞는다.
    private fun matches(aspect: CropAspectRatio, geometry: GeometryEdit, upright: PixelSize): Boolean {
        if (aspect == CropAspectRatio.Free) return true
        val frame = GeometryFrame(upright, geometry)
        return abs(frame.pixelAspect(geometry.crop) / CropBoundsCalculator.resolvePixelAspect(frame, aspect) - 1.0) < ASPECT_TOLERANCE
    }

    private fun meetsCropConstraints(geometry: GeometryEdit, upright: PixelSize): Boolean =
        (config.crop.allowsFree || cropAspects.any { matches(it, geometry, upright) }) &&
            CropBoundsCalculator.meetsSize(GeometryFrame(upright, geometry), geometry.crop, minCropWidth, minCropHeight)

    /**
     * 새 클립의 처음 기하. 자유 비율을 허용하지 않고 원본 비율이 목록에 맞지 않으면 첫 비율의 가장 큰 가운데 자르기다.
     *
     * @throws FrameKitException 그 자르기가 최소 크기를 채우지 못하면 `SOURCE_TOO_SMALL`.
     */
    private fun startGeometry(upright: PixelSize): GeometryEdit {
        val aspect = if (config.crop.allowsFree || cropAspects.any { matches(it, GeometryEdit(), upright) }) null else cropAspects.first()
        if (!CropBoundsCalculator.canFit(GeometryFrame(upright, GeometryEdit()), aspect ?: CropAspectRatio.Free, minCropWidth, minCropHeight)) {
            throw FrameKitException(EditorErrorCode.SOURCE_TOO_SMALL, "Source is smaller than the minimum crop")
        }
        return aspect?.let { GeometryOperations.withAspect(upright, GeometryEdit(), it) } ?: GeometryEdit()
    }

    // 자르기 도구를 열 때 고를 비율. 자유 비율을 허용하면 자유, 아니면 지금 자르기와 맞는 비율(없으면 첫 비율)이다.
    private fun entryAspect(ready: VideoEditorUiState.Ready): CropAspectRatio =
        if (config.crop.allowsFree) {
            CropAspectRatio.Free
        } else {
            cropAspects.firstOrNull { matches(it, ready.clip.effects.geometry, ready.source.metadata.uprightSize) } ?: cropAspects.first()
        }

    private val resetAspect: CropAspectRatio get() = if (config.crop.allowsFree) CropAspectRatio.Free else cropAspects.first()

    /** 자르기 패널에 보일 비율. */
    internal val cropAspectOptions: List<CropAspectRatio> get() = cropAspects

    // ---- 화면 비율 ----

    /** 결과 화면 비율과 맞춤 방식을 바꾼다. 한 번 고를 때마다 한 단계다. */
    fun setCanvas(canvas: CanvasSpec) = commitImmediate { it.copy(canvas = canvas) }

    // ---- 보정·필터 ----

    fun selectAdjustment(kind: AdjustmentKind) = updateReady { it.copy(adjustKind = kind) }

    private var autoJob: Job? = null

    /**
     * 선택한 클립의 재생 위치 프레임(위치가 클립 밖이면 클립 첫 프레임)을 자르기·회전대로 줄여 그린 뒤, 밝기 분포로
     * 노출·대비·밝은/어두운 영역·채도·색온도·색조를 정해 실행 취소 한 단계로 넣는다. 다른 보정 값은 그대로 둔다.
     */
    fun autoAdjust() {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (ready.activeTool != VideoTool.ADJUST || ready.transaction.isActive || ready.export != null || autoJob?.isActive == true) return
        val clip = ready.clip
        val offset = engine.state.value.positionUs - ready.clipStartUs
        val sourceUs = if (offset in 0 until clip.outputDurationUs) TimelineTimeMapper.sourceTime(clip, offset) else clip.sourceRange.startUs
        val upright = ready.source.metadata.uprightSize
        val location = ready.location
        autoJob = viewModelScope.launch {
            val frame = frames.frame(location, clip.source.value, sourceUs, AUTO_SAMPLE_PX) ?: return@launch
            val adjustments = withContext(ioDispatcher) {
                try {
                    AutoEnhance.adjustments(croppedPixels(frame, upright, clip.effects.geometry), clip.effects.adjustments)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                } catch (_: OutOfMemoryError) {
                    null
                }
            } ?: return@launch
            val current = _state.value as? VideoEditorUiState.Ready ?: return@launch
            val target = current.clips.firstOrNull { it.id == clip.id } ?: return@launch
            // 계산하는 사이 도구를 닫거나 다른 편집을 했으면 넣지 않는다.
            if (current.activeTool != VideoTool.ADJUST || current.transaction.isActive || target.effects != clip.effects) return@launch
            if (adjustments != clip.effects.adjustments) {
                commitImmediate { Edit.updateClip(it, clip.id) { c -> c.copy(effects = c.effects.copy(adjustments = adjustments)) } }
            }
        }
    }

    // [frame](바로 세운 원본을 줄인 것)을 [geometry]의 자르기·회전대로 긴 변 [AUTO_SAMPLE_PX] 이하로 그려 ARGB 픽셀을 돌려준다.
    private fun croppedPixels(frame: Bitmap, upright: PixelSize, geometry: GeometryEdit): IntArray {
        val geometryFrame = GeometryFrame(upright, geometry)
        val crop = geometryFrame.cropPixelSize(geometry.crop)
        val scale = AUTO_SAMPLE_PX / max(crop.width, crop.height)
        val output = PixelSize(max(1, (crop.width * scale).roundToInt()), max(1, (crop.height * scale).roundToInt()))
        val matrix = geometryFrame.sourceToOutput(geometry.crop, output) *
            Affine2D.scale(upright.width.toDouble() / frame.width, upright.height.toDouble() / frame.height)
        val bitmap = Bitmap.createBitmap(output.width, output.height, Bitmap.Config.ARGB_8888)
        try {
            Canvas(bitmap).drawBitmap(frame, matrix.toAndroidMatrix(), Paint(Paint.FILTER_BITMAP_FLAG))
            return IntArray(output.width * output.height).also { bitmap.getPixels(it, 0, output.width, 0, 0, output.width, output.height) }
        } finally {
            bitmap.recycle()
        }
    }

    fun changeAdjustment(display: Float) = updateGesture { ready, project ->
        val kind = ready.adjustKind
        Edit.updateClip(project, ready.clip.id) { it.copy(effects = it.effects.copy(adjustments = it.effects.adjustments.with(kind, kind.fromDisplay(display)))) }
    }

    /** 슬라이더나 화면 제스처가 끝났다. 실행 취소 한 단계로 확정한다. */
    fun finishGesture() = updateReady { ready ->
        if (ready.activeTool?.isDraft == true || !ready.transaction.isActive) ready else ready.copy(transaction = ready.transaction.commit())
    }

    fun selectFilter(presetId: String) {
        val id = (_state.value as? VideoEditorUiState.Ready)?.clip?.id ?: return
        commitImmediate { project ->
            Edit.updateClip(project, id) { clip ->
                val current = clip.effects.filter
                val intensity = when {
                    presetId == FilterCatalog.ORIGINAL_ID -> 0.0
                    current.presetId == presetId && current.intensity > 0.0 -> current.intensity
                    else -> 1.0
                }
                clip.copy(effects = clip.effects.copy(filter = FilterSelection(presetId, intensity)))
            }
        }
    }

    fun changeFilterIntensity(display: Float) = updateGesture { ready, project ->
        Edit.updateClip(project, ready.clip.id) { clip ->
            val filter = clip.effects.filter
            if (filter.presetId == FilterCatalog.ORIGINAL_ID) {
                clip
            } else {
                val intensity = (display.toDouble() / AdjustmentKind.DISPLAY_RANGE).coerceIn(0.0, 1.0)
                clip.copy(effects = clip.effects.copy(filter = filter.copy(intensity = intensity)))
            }
        }
    }

    private fun ensureFilterThumbnails(ready: VideoEditorUiState.Ready) {
        if (thumbnailClipSource == ready.clip.source && thumbnailJob != null) return
        thumbnailJob?.cancel()
        thumbnailClipSource = ready.clip.source
        _filterThumbnails.value = emptyMap()
        thumbnailJob = viewModelScope.launch {
            val frame = frames.frame(ready.location, ready.clip.source.value, ready.clip.sourceRange.startUs, FILTER_THUMBNAIL_PX)
            if (frame == null) {
                // 프레임을 못 읽었으면 다음에 필터 도구를 열 때 다시 시도한다.
                thumbnailJob = null
                return@launch
            }
            FilterCatalog.all.forEach { preset ->
                // 썸네일 하나를 못 만들어도(메모리·GL 오류) 나머지는 계속 만든다.
                val thumbnail = withContext(Dispatchers.Default) {
                    try {
                        frame.copy(Bitmap.Config.ARGB_8888, true)?.also {
                            colorRenderer.apply(it, ColorEffectSpec.of(Adjustments(), FilterSelection(preset.id, 1.0), 0L), includeCanvasEffects = false)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    } catch (_: OutOfMemoryError) {
                        null
                    }
                } ?: return@forEach
                _filterThumbnails.update { it + (preset.id to thumbnail) }
            }
        }
    }

    // ---- 속도·소리 ----

    /** 선택한 클립에 [speed]를 적용해도 전체 결과가 설정된 길이 제한 안에 있는지 확인한다. */
    fun speedAllowed(speed: Double): SpeedCheck {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return SpeedCheck.OK
        val clipOutput = ready.clip.sourceRange.durationUs / speed
        val total = ready.durationUs - ready.clip.outputDurationUs + clipOutput
        return when {
            total > config.maxTimelineDurationUs -> SpeedCheck.TOO_LONG
            clipOutput < config.minClipDurationUs -> SpeedCheck.TOO_SHORT
            else -> SpeedCheck.OK
        }
    }

    /** 속도 도구 안에서 고른 배속. 적용하기 전까지는 초안이다. */
    fun selectSpeed(speed: Double) {
        when (speedAllowed(speed)) {
            SpeedCheck.TOO_LONG -> return updateReady { it.copy(notice = VideoNotice.SPEED_TOO_LONG) }
            SpeedCheck.TOO_SHORT -> return updateReady { it.copy(notice = VideoNotice.SPEED_TOO_SHORT) }
            SpeedCheck.OK -> Unit
        }
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (ready.activeTool == VideoTool.SPEED) {
            pendingSeekUs = ready.clipStartUs
            updateDraftClip { _, clip -> clip.copy(speed = speed) }
        }
    }

    fun setMuted(muted: Boolean) {
        val id = (_state.value as? VideoEditorUiState.Ready)?.clip?.id ?: return
        commitImmediate { Edit.updateClip(it, id) { c -> c.copy(muted = muted) } }
    }

    /** 원본 소리 볼륨 슬라이더(퍼센트), `0..200`. */
    fun changeVolume(percent: Float) = updateGesture { ready, project ->
        Edit.updateClip(project, ready.clip.id) { it.copy(volume = (percent / 100.0).coerceIn(0.0, VideoClip.MAX_VOLUME), muted = false) }
    }

    /** 배경 음악을 고른다. 이미 있으면 바꾼다. 재생 위치에서 시작한다. */
    fun addMusic(uri: Uri?) {
        if (uri != null) addAudio(AudioRole.MUSIC, EditorInput.UriSource(uri), describe(uri))
    }

    /** 음성 파일을 고른다. 이미 있으면 바꾼다. 재생 위치에서 시작한다. */
    fun addVoice(uri: Uri?) {
        if (uri != null) addAudio(AudioRole.VOICE, EditorInput.UriSource(uri), describe(uri))
    }

    /** 방금 녹음한 음성 파일을 넣는다. 재생 위치에서 시작한다. */
    fun addRecordedVoice(file: File) = addAudio(AudioRole.VOICE, EditorInput.FileSource(file.absolutePath), null)

    private fun addAudio(role: AudioRole, input: EditorInput, name: String?) {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (ready.busy || ready.transaction.isActive) return
        updateReady { it.copy(busy = true) }
        viewModelScope.launch {
            val opened = withContext(ioDispatcher) {
                try {
                    openAudio(input, name)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    logFailure("audio", error as? FrameKitException ?: FrameKitException(EditorErrorCode.DECODE_FAILED, cause = error))
                    null
                }
            }
            if (opened == null) return@launch updateReady { it.copy(busy = false, notice = VideoNotice.ADD_FAILED) }
            val (id, loaded) = opened
            session?.addAudio(id, loaded.reference)
            updateReady { it.copy(music = it.music + (id to loaded), busy = false) }
            val start = engine.state.value.positionUs.coerceAtLeast(0)
            // 같은 줄에 조각을 더한다(바꾸지 않음). 배경 음악만 영상 끝까지 반복한다.
            val clip = AudioClip(newId(), id, TimeRangeUs(0, loaded.info.metadata.durationUs ?: 0L), timelineStartUs = start, role = role, loop = role == AudioRole.MUSIC)
            commitImmediate { Edit.clampTimed(it.copy(timeline = it.timeline.copy(audioClips = it.timeline.audioClips + clip))) }
            updateReady { it.copy(selectedAudioId = clip.id, originalSelected = false) }
        }
    }

    fun removeMusic() = removeAudio(AudioRole.MUSIC)

    fun removeAudio(role: AudioRole) = commitImmediate { Edit.setAudio(it, role, null) }

    fun setMusicLoop(loop: Boolean) = setAudioLoop(AudioRole.MUSIC, loop)

    fun setAudioLoop(role: AudioRole, loop: Boolean) = commitImmediate { p -> Edit.updateAudio(p, role) { it.copy(loop = loop) } }

    /** 배경 음악이 재생 위치에서 시작하게 한다. */
    fun startMusicHere() = startAudioHere(AudioRole.MUSIC)

    /** [role] 트랙이 재생 위치에서 시작하게 한다. */
    fun startAudioHere(role: AudioRole) {
        val position = engine.state.value.positionUs
        commitImmediate { p -> Edit.clampTimed(Edit.updateAudio(p, role) { it.copy(timelineStartUs = position.coerceAtLeast(0)) }) }
    }

    /** 배경 음악 볼륨 슬라이더(퍼센트), `0..200`. */
    fun changeMusicVolume(percent: Float) = changeAudioVolume(AudioRole.MUSIC, percent)

    /** [role] 트랙 볼륨 슬라이더(퍼센트), `0..200`. */
    fun changeAudioVolume(role: AudioRole, percent: Float) = updateGesture { _, project ->
        Edit.updateAudio(project, role) { it.copy(volume = (percent / 100.0).coerceIn(0.0, VideoClip.MAX_VOLUME)) }
    }

    /** 곡의 어느 지점부터 쓸지(원본 시간 µs). 곡 끝에서 1초는 남긴다. */
    fun changeMusicOffset(offsetUs: Long) = changeAudioOffset(AudioRole.MUSIC, offsetUs)

    /** [role] 트랙 원본의 어느 지점부터 쓸지(원본 시간 µs). 끝에서 1초는 남긴다. */
    fun changeAudioOffset(role: AudioRole, offsetUs: Long) = updateGesture { ready, project ->
        Edit.updateAudio(project, role) { clip ->
            val total = ready.music[clip.source]?.info?.metadata?.durationUs ?: clip.sourceRange.endExclusiveUs
            val start = offsetUs.coerceIn(0, max(0, total - MIN_MUSIC_US))
            clip.copy(sourceRange = TimeRangeUs(start, total))
        }
    }

    // ---- 타임라인에서 바로 고치기 ----

    private var edgeTrimOrigin: TimeRangeUs? = null
    private var audioDrag: Pair<AudioDragMode, AudioClip>? = null

    /** 타임라인에서 클립의 끝 손잡이를 잡았다. 한 번 끌기가 실행 취소 한 단계다. */
    fun beginClipEdgeTrim(clipId: String, edge: TrimEdge): Boolean {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return false
        if (ready.activeTool != null || ready.export != null || ready.transaction.isActive || VideoTool.TRIM !in config.enabledTools) return false
        val clip = ready.clips.firstOrNull { it.id == clipId } ?: return false
        // 정지 화면의 길이는 넣을 때 정하며, 손잡이로 늘이면 원본 범위 계산이 맞지 않는다.
        if (clip.freezeFrame) return false
        engine.pause()
        updateReady { it.copy(selectedClipId = clipId, selectedAudioId = null, originalSelected = false, transaction = it.transaction.begin()) }
        trimEdge = edge
        edgeTrimOrigin = clip.sourceRange
        return true
    }

    /** @param deltaOutputUs 손잡이를 잡은 뒤 움직인 거리(출력 시간 µs). 오른쪽이 양수. */
    fun dragClipEdgeTrim(deltaOutputUs: Long) {
        val origin = edgeTrimOrigin ?: return
        val edge = trimEdge ?: return
        val clip = (_state.value as? VideoEditorUiState.Ready)?.clip ?: return
        val delta = (deltaOutputUs * clip.speed).toLong()
        dragTrim(if (edge == TrimEdge.START) origin.startUs + delta else origin.endExclusiveUs + delta)
    }

    fun endClipEdgeTrim() {
        if (edgeTrimOrigin == null) return
        val edge = trimEdge
        edgeTrimOrigin = null
        trimEdge = null
        var changed = false
        updateReady { ready ->
            val draft = ready.transaction.draft ?: return@updateReady ready
            changed = !draft.sameContentAs(ready.transaction.history.current)
            // 클립 길이가 바뀌면 끝을 넘은 텍스트·마스크·소리를 맞춘다.
            val next = if (changed) ready.transaction.update(Edit.clampTimed(draft)).commit() else ready.transaction.cancel()
            ready.copy(transaction = next)
        }
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (!changed || edge == null) return
        // 손을 뗀 뒤에 자른 끝 프레임을 한 번 보여 준다. 미리보기를 다시 만들 차례면 그때 그 위치로 간다.
        val target = if (edge == TrimEdge.START) ready.clipStartUs else ready.clipStartUs + (ready.clip.outputDurationUs - FRAME_US).coerceAtLeast(0)
        if (shownPreviewProject?.sameContentAs(previewProject(ready)) == true) seekTo(target) else pendingSeekUs = target
    }

    /** 고른 클립의 한쪽 끝을 출력 시간 [deltaOutputUs]만큼 옮긴다. 끌기 없이 자르는 TalkBack 동작이다. 실행 취소 한 단계다. */
    fun nudgeSelectedClipEdge(edge: TrimEdge, deltaOutputUs: Long) {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (!beginClipEdgeTrim(ready.clip.id, edge)) return
        dragClipEdgeTrim(deltaOutputUs)
        endClipEdgeTrim()
    }

    /** 앞(-1)이나 뒤(+1) 클립을 고르고 그 시작으로 간다. */
    fun selectAdjacentClip(delta: Int) {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        val index = ready.clips.indexOfFirst { it.id == ready.clip.id }
        val next = ready.clips.getOrNull(index + delta) ?: return
        clearTimelineSelection()
        selectClip(next.id, seek = true)
    }

    /** 타임라인에서 배경 음악·음성 조각을 고른다. `null`이면 고르기를 푼다. */
    fun selectAudio(id: String?) = updateReady { ready ->
        if (ready.activeTool != null) ready else ready.copy(selectedAudioId = id, originalSelected = false, muteSelection = null, selectedOverlayId = null, selectedMaskId = null, selectedBoundaryId = null)
    }

    /** 클립의 원본 소리 줄을 고른다. */
    fun selectOriginal(clipId: String) = updateReady { ready ->
        if (ready.activeTool != null) ready else ready.copy(selectedClipId = clipId, originalSelected = true, selectedAudioId = null, muteSelection = null, selectedBoundaryId = null)
    }

    fun clearTimelineSelection() = updateReady { it.copy(selectedAudioId = null, originalSelected = false, muteSelection = null, selectedBoundaryId = null) }

    // ---- 클립 경계 전환 ----

    /** 전환을 고칠 수 있으면 `true`. 클립이 둘 이상이고 호스트가 켰을 때다. */
    val transitionsEnabled: Boolean get() = VideoTool.TRANSITION in config.enabledTools && multiClip

    /** 타임라인에서 클립 [afterClipId] 뒤의 경계를 고른다. 전환이 보이도록 그 앞쪽으로 재생 위치를 옮긴다. */
    fun selectBoundary(afterClipId: String) {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (!transitionsEnabled || ready.activeTool != null || ready.export != null || ready.transaction.isActive) return
        val index = ready.clips.indexOfFirst { it.id == afterClipId }
        if (index < 0 || index >= ready.clips.lastIndex) return
        updateReady { it.copy(selectedBoundaryId = afterClipId, selectedAudioId = null, originalSelected = false, muteSelection = null) }
        val window = VideoTransitions.windows(ready.displayed.timeline).firstOrNull { it.transition.afterClipId == afterClipId }
        engine.pause()
        seekTo(window?.window?.startUs ?: TimelineTimeMapper.clipStarts(ready.displayed.timeline)[index + 1])
    }

    /** 고른 경계의 전환 종류를 바꾼다. `null`이면 전환을 뺀다. 실행 취소 한 단계다. */
    fun setTransition(kind: TransitionKind?) {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        val id = ready.selectedBoundaryId ?: return
        val existing = VideoTransitions.after(ready.displayed.timeline, id)
        if (existing?.kind == kind) return
        commitImmediate { p -> p.copy(timeline = VideoTransitions.set(p.timeline, id, kind?.let { ClipTransition(id, it, existing?.durationUs ?: ClipTransition.DEFAULT_DURATION_US) })) }
    }

    /** 고른 경계의 전환 길이(µs)를 바꾼다. 전환이 없으면 무시한다. */
    fun setTransitionDuration(durationUs: Long) {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        val id = ready.selectedBoundaryId ?: return
        val existing = VideoTransitions.after(ready.displayed.timeline, id) ?: return
        val clamped = durationUs.coerceIn(ClipTransition.MIN_DURATION_US, ClipTransition.MAX_DURATION_US)
        if (existing.durationUs == clamped) return
        commitImmediate { p -> p.copy(timeline = VideoTransitions.set(p.timeline, id, existing.copy(durationUs = clamped))) }
    }

    // ---- 장면 사진·정지 화면 ----

    /** 사진으로 담기를 보여 줄지. */
    val frameGrabEnabled: Boolean get() = config.maxFrameGrabs > 0 && frameGrabber != null

    /** 재생 위치의 장면을 결과와 같은 모습의 사진으로 담는다. 실행 취소 대상이 아니다. */
    fun grabFrame() {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        val grabber = frameGrabber ?: return
        if (ready.grabbingFrame || ready.export != null || ready.transaction.isActive) return
        if (grabbedFrames.size >= config.maxFrameGrabs) return updateReady { it.copy(notice = VideoNotice.FRAME_LIMIT) }
        engine.pause()
        val position = engine.state.value.positionUs
        val project = savedProject(ready.transaction.history.current)
        updateReady { it.copy(grabbingFrame = true) }
        viewModelScope.launch {
            val notice = try {
                val plan = withContext(ioDispatcher) { stillFrames(exportPlan(ready, project, request.export.maxShortSide)) }
                grabbedFrames += grabber.grab(plan, position.coerceIn(0, max(0, ready.durationUs - FRAME_US)))
                VideoNotice.FRAME_ADDED
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                logFailure("frame", error as? FrameKitException ?: FrameKitException(EditorErrorCode.UNKNOWN, cause = error))
                VideoNotice.FRAME_FAILED
            }
            updateReady { it.copy(grabbingFrame = false, frameGrabs = grabbedFrames.size, notice = notice) }
        }
    }

    /** 정지 화면 넣기에 쓸 길이(µs)를 고른다. */
    fun selectFreezeDuration(durationUs: Long) = updateReady { it.copy(freezeDurationUs = durationUs.coerceIn(config.minClipDurationUs, FreezeFrames.MAX_DURATION_US)) }

    /** 재생 위치의 장면으로 정지 화면을 만들어 그 자리에 넣는다. 실행 취소 한 단계다. */
    fun insertFreezeFrame() {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (ready.export != null || ready.transaction.isActive || ready.busy) return
        val duration = ready.freezeDurationUs
        if (ready.durationUs + duration > config.maxTimelineDurationUs) return updateReady { it.copy(notice = VideoNotice.TIMELINE_FULL) }
        val freezeId = newId()
        val current = ready.transaction.history.current
        val inserted = FreezeFrames.insert(current.timeline, engine.state.value.positionUs, duration, config.minClipDurationUs, freezeId, newId())
            ?: return updateReady { it.copy(notice = VideoNotice.SPLIT_UNAVAILABLE) }
        if (inserted.videoClips.size > config.maxClipCount) return updateReady { it.copy(notice = VideoNotice.CLIP_LIMIT) }
        engine.pause()
        commitImmediate { it.copy(timeline = inserted) }
        updateReady { it.copy(selectedClipId = freezeId) }
        (_state.value as? VideoEditorUiState.Ready)?.let { seekTo(it.clipStartUs) }
    }

    // ---- 저장 설정 ----

    /** 이 기기에서 HEVC로 저장할 수 있으면 `true`. */
    val hevcAvailable: Boolean by lazy { runCatching(hevcSupported).getOrDefault(false) }

    /** 호스트가 정한 결과 파일 크기 상한(바이트). 없으면 `null`. */
    val exportSizeLimit: Long? get() = request.export.maxFileSizeBytes

    /**
     * 저장 설정 화면의 해상도 선택지. 실제 짧은 변이 같은 선택지는 하나로 합친다.
     *
     * @return (요청할 짧은 변 상한, 실제 짧은 변) 목록. 작은 것부터.
     */
    fun saveResolutions(): List<Pair<Int, Int>> {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return emptyList()
        val options = config.saveOptions ?: return emptyList()
        val project = ready.transaction.history.current
        val crop = config.crop
        return (options.resolutions + request.export.maxShortSide).distinct().sorted().mapNotNull { side ->
            runCatching { exportPlan(ready, project, side).canvasSize }.getOrNull()
                // 호스트 기본 해상도가 아니면서 최소 자르기 크기보다 작게 줄이는 선택지는 뺀다.
                ?.takeIf { side == request.export.maxShortSide || (it.width >= crop.minWidthPx && it.height >= crop.minHeightPx) }
                ?.let { side to minOf(it.width, it.height) }
        }.distinctBy { it.second }
    }

    /** 저장 설정 화면에서 고른 값으로 계산한 예상. 계산할 수 없으면 `null`. */
    fun saveEstimate(config: VideoExportConfig): VideoExportEstimate? {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return null
        return runCatching { VideoExportEstimator.estimate(exportPlan(ready, ready.transaction.history.current, config.maxShortSide), config, hevcAvailable) }.getOrNull()
    }

    /** 저장 설정 화면의 처음 값. 호스트 설정에서 고를 수 없는 값은 가장 가까운 선택지로 바꾼다. */
    fun initialSaveConfig(): VideoExportConfig {
        val options = config.saveOptions
        val export = request.export
        val quality = if (options == null || export.quality in options.qualities) export.quality else options.qualities.last()
        val codec = if (export.codec == VideoCodec.HEVC && (options?.allowHevc != false) && hevcAvailable) VideoCodec.HEVC else VideoCodec.H264
        return export.copy(quality = quality, codec = codec)
    }

    fun dismissSaveSheet() = updateReady { it.copy(showSaveSheet = false) }

    /** 저장 설정 화면에서 고른 [choice]로 저장한다. */
    fun saveWith(choice: VideoExportConfig) {
        updateReady { it.copy(showSaveSheet = false) }
        startExport(choice)
    }

    private fun exportPlan(ready: VideoEditorUiState.Ready, project: VideoProject, maxShortSide: Int): VideoRenderPlan = VideoPlanFactory.create(
        project,
        ready.sources.mapValues { it.value.info },
        ready.sources.mapValues { it.value.location } + ready.music.mapValues { it.value.location },
        maxShortSide,
        ready.music.mapValues { it.value.info },
    )

    // 잠긴 워터마크는 복원된 세션 등과 상관없이 저장할 때 항상 넣는다.
    private fun savedProject(committed: VideoProject): VideoProject =
        if (watermarkLocked) committed.copy(timeline = committed.timeline.copy(watermark = config.watermark?.initialWatermark)) else committed

    /** 고른 조각을 재생 위치에서 둘로 나눈다. */
    fun splitSelectedAudio() {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        val clip = ready.selectedAudio ?: return
        val split = AudioEditing.split(clip, engine.state.value.positionUs, ready.durationUs, newId(), MIN_AUDIO_PIECE_US)
            ?: return updateReady { it.copy(notice = VideoNotice.SPLIT_UNAVAILABLE) }
        engine.pause()
        commitImmediate { project -> project.copy(timeline = project.timeline.copy(audioClips = project.timeline.audioClips.flatMap { if (it.id == clip.id) split.toList() else listOf(it) })) }
        updateReady { it.copy(selectedAudioId = split.second.id) }
    }

    fun deleteSelectedAudio() {
        val id = (_state.value as? VideoEditorUiState.Ready)?.selectedAudioId ?: return
        commitImmediate { project -> project.copy(timeline = project.timeline.copy(audioClips = project.timeline.audioClips.filterNot { it.id == id })) }
        updateReady { it.copy(selectedAudioId = null) }
    }

    /** 고른 조각을 끝까지 반복할지. 반복을 켜면 조각의 끝 제한을 풀어 영상 끝까지 채운다. */
    fun setSelectedAudioLoop(loop: Boolean) = updateSelectedAudio(commit = true) { it.copy(loop = loop, timelineEndUs = if (loop) null else it.timelineEndUs) }

    /** 고른 조각의 볼륨(퍼센트, `0..200`). 슬라이더를 끄는 동안 불리고 [finishGesture]로 기록한다. */
    fun changeSelectedAudioVolume(percent: Float) = updateSelectedAudio(commit = false) { it.copy(volume = (percent / 100.0).coerceIn(0.0, VideoClip.MAX_VOLUME)) }

    /** 고른 조각의 페이드인·아웃 시간(µs). 조각 길이의 절반을 넘지 않는다. */
    fun changeSelectedAudioFade(fadeInUs: Long?, fadeOutUs: Long?) {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        val half = (ready.selectedAudio?.outputRange(ready.durationUs)?.durationUs ?: 0L) / 2
        updateSelectedAudio(commit = false) { clip ->
            clip.copy(fadeInUs = (fadeInUs ?: clip.fadeInUs).coerceIn(0, half), fadeOutUs = (fadeOutUs ?: clip.fadeOutUs).coerceIn(0, half))
        }
    }

    /** 고른 조각을 [AudioLoudness.TARGET_DB]에 맞춘다(실행 취소 한 단계). 파형을 아직 읽지 못했으면 알리기만 한다. */
    fun matchSelectedAudioLoudness() {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        val clip = ready.selectedAudio ?: return
        val match = _waveforms.value[clip.source]?.let { AudioLoudness.match(clip, it.levels(), ready.durationUs) }
            ?: return updateReady { it.copy(notice = VideoNotice.LOUDNESS_UNAVAILABLE) }
        updateSelectedAudio(commit = true) { it.copy(volume = match.volume) }
        updateReady { it.copy(notice = VideoNotice.LOUDNESS_MATCHED) }
    }

    /** 음성이 나오는 동안 배경 음악을 줄일지(실행 취소 한 단계). */
    fun setDuckMusic(enabled: Boolean) = commitImmediate { it.copy(timeline = it.timeline.copy(duckMusic = enabled)) }

    private fun updateSelectedAudio(commit: Boolean, transform: (AudioClip) -> AudioClip) {
        val id = (_state.value as? VideoEditorUiState.Ready)?.selectedAudioId ?: return
        val change: (VideoProject) -> VideoProject = { project ->
            project.copy(timeline = project.timeline.copy(audioClips = project.timeline.audioClips.map { if (it.id == id) transform(it) else it }))
        }
        if (commit) commitImmediate(change) else updateGesture { _, project -> change(project) }
    }

    /** 조각을 끌기 시작한다. [mode]가 [AudioDragMode.MOVE]면 옮기고, 끝이면 그쪽을 자른다. */
    fun beginAudioDrag(id: String, mode: AudioDragMode): Boolean {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return false
        if (ready.activeTool != null || ready.export != null || ready.transaction.isActive) return false
        val clip = ready.displayed.timeline.audioClips.firstOrNull { it.id == id } ?: return false
        engine.pause()
        audioDrag = mode to clip
        updateReady { it.copy(selectedAudioId = id, originalSelected = false, transaction = it.transaction.begin()) }
        return true
    }

    fun dragAudio(deltaOutputUs: Long) {
        val (mode, origin) = audioDrag ?: return
        updateReady { ready ->
            val draft = ready.transaction.draft ?: return@updateReady ready
            val duration = ready.durationUs
            val range = origin.outputRange(duration)
            val next = when (mode) {
                AudioDragMode.MOVE -> AudioEditing.move(origin, range.startUs + deltaOutputUs, duration)
                AudioDragMode.START -> AudioEditing.trimStart(origin, range.startUs + deltaOutputUs, duration, MIN_AUDIO_PIECE_US)
                AudioDragMode.END -> AudioEditing.trimEnd(origin, range.endExclusiveUs + deltaOutputUs, duration, MIN_AUDIO_PIECE_US)
            }
            ready.copy(transaction = ready.transaction.update(draft.copy(timeline = draft.timeline.copy(audioClips = draft.timeline.audioClips.map { if (it.id == origin.id) next else it }))))
        }
    }

    fun endAudioDrag() {
        if (audioDrag == null) return
        audioDrag = null
        updateReady { ready ->
            val draft = ready.transaction.draft ?: return@updateReady ready
            ready.copy(transaction = if (draft.sameContentAs(ready.transaction.history.current)) ready.transaction.cancel() else ready.transaction.commit())
        }
    }

    // ---- 원본 소리 구간 음소거 ----

    /** 재생 위치부터 2초(클립 끝까지)를 끌 구간으로 잡는다. 손잡이로 조절한 뒤 [applyMuteSelection]으로 끈다. */
    fun beginMuteSelection() {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        val start = ready.clipStartUs
        val end = start + ready.clip.outputDurationUs
        val from = engine.state.value.positionUs.coerceIn(start, (end - MIN_AUDIO_PIECE_US).coerceAtLeast(start))
        engine.pause()
        updateReady { it.copy(originalSelected = true, muteSelection = TimeRangeUs(from, minOf(end, from + DEFAULT_MUTE_US))) }
    }

    /** 끌 구간의 한쪽 끝을 출력 시간 [timeUs]로 옮긴다. 선택한 클립 안에 머문다. */
    fun moveMuteSelection(edge: TrimEdge, timeUs: Long) = updateReady { ready ->
        val selection = ready.muteSelection ?: return@updateReady ready
        val start = ready.clipStartUs
        val end = start + ready.clip.outputDurationUs
        // 최소 구간보다 짧은 클립은 클립 전체까지만 줄인다.
        val minPiece = min(MIN_AUDIO_PIECE_US, end - start)
        val next = when (edge) {
            TrimEdge.START -> TimeRangeUs(timeUs.coerceIn(start, max(start, selection.endExclusiveUs - minPiece)), selection.endExclusiveUs)
            TrimEdge.END -> TimeRangeUs(selection.startUs, timeUs.coerceIn(min(end, selection.startUs + minPiece), end))
        }
        ready.copy(muteSelection = next)
    }

    fun cancelMuteSelection() = updateReady { it.copy(muteSelection = null) }

    /** 고른 구간의 원본 소리를 끈다. 실행 취소 한 단계다. */
    fun applyMuteSelection() {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        val selection = ready.muteSelection ?: return
        val clip = ready.clip
        val source = toSource(clip, ready.clipStartUs, selection)
        commitImmediate { project -> Edit.updateClip(project, clip.id) { it.copy(mutedRanges = TimeRanges.normalize(it.mutedRanges + source)) } }
        updateReady { it.copy(muteSelection = null) }
    }

    /** 재생 위치가 걸친, 소리를 끈 구간을 되살린다. */
    fun restoreMutedAtPlayhead() {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        val clip = ready.clip
        val sourceTime = clip.sourceRange.startUs + ((engine.state.value.positionUs - ready.clipStartUs) * clip.speed).toLong()
        val hit = clip.mutedRanges.firstOrNull { sourceTime in it } ?: return
        commitImmediate { project -> Edit.updateClip(project, clip.id) { it.copy(mutedRanges = TimeRanges.subtract(it.mutedRanges, hit)) } }
    }

    /** 재생 위치가 소리를 끈 구간 안이면 `true`. 동작 줄의 "되살리기"를 보일지 정한다. */
    fun isMutedAtPlayhead(ready: VideoEditorUiState.Ready, positionUs: Long): Boolean {
        val clip = ready.clip
        val sourceTime = clip.sourceRange.startUs + ((positionUs - ready.clipStartUs) * clip.speed).toLong()
        return clip.mutedRanges.any { sourceTime in it }
    }

    private fun toSource(clip: VideoClip, clipStartUs: Long, output: TimeRangeUs): TimeRangeUs = TimeRangeUs(
        clip.sourceRange.startUs + ((output.startUs - clipStartUs) * clip.speed).toLong(),
        clip.sourceRange.startUs + ((output.endExclusiveUs - clipStartUs) * clip.speed).toLong(),
    )

    // ---- 텍스트·스티커 ----

    private fun openText(existingId: String?) {
        updateReady { ready ->
            val begun = ready.transaction.begin()
            val draft = checkNotNull(begun.draft)
            val id = existingId ?: newId()
            val project = if (existingId != null) {
                draft
            } else {
                val range = Edit.defaultRange(engine.state.value.positionUs, ready.durationUs, DEFAULT_ITEM_US)
                draft.copy(timeline = draft.timeline.copy(overlays = draft.timeline.overlays + TimedOverlay(ImageOverlay.Text(id, ""), range)))
            }
            ready.copy(activeTool = VideoTool.TEXT, transaction = begun.update(project), editingTextId = id, selectedOverlayId = id)
        }
    }

    /** 기존 텍스트를 텍스트 도구로 연다. */
    override fun editText(id: String) {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        val canEdit = (ready.activeTool == null || ready.activeTool == VideoTool.STICKER) && ready.export == null &&
            !ready.transaction.isActive && VideoTool.TEXT in config.enabledTools
        if (!canEdit || ready.displayed.timeline.overlays.none { it.overlay.id == id && it.overlay is ImageOverlay.Text }) return
        engine.pause()
        openText(id)
    }

    fun updateText(text: String) = updateEditingText { it.copy(text = text) }

    fun updateTextStyle(transform: (TextStyleSpec) -> TextStyleSpec) = updateEditingText { it.copy(style = transform(it.style)) }

    fun updateTextOpacity(opacity: Double) = updateEditingText { it.copy(transform = it.transform.copy(opacity = opacity.coerceIn(0.0, 1.0))) }

    /** 편집 중인 텍스트의 등장·퇴장 효과를 바꾼다. 텍스트 도구를 적용할 때 다른 변경과 함께 한 단계가 된다. */
    fun updateTextAnimation(animation: TextAnimation) = updateReady { ready ->
        val id = ready.editingTextId ?: return@updateReady ready
        val draft = ready.transaction.draft ?: return@updateReady ready
        ready.copy(transaction = ready.transaction.update(Edit.updateOverlay(draft, id) { it.copy(animation = animation) }))
    }

    private fun updateEditingText(transform: (ImageOverlay.Text) -> ImageOverlay.Text) = updateReady { ready ->
        val id = ready.editingTextId ?: return@updateReady ready
        val draft = ready.transaction.draft ?: return@updateReady ready
        val text = draft.timeline.overlays.firstOrNull { it.overlay.id == id }?.overlay as? ImageOverlay.Text ?: return@updateReady ready
        ready.copy(transaction = ready.transaction.update(Edit.replaceOverlay(draft, transform(text))))
    }

    fun selectStickerCategory(category: EmojiCatalog.Category?) = updateReady { it.copy(stickerCategory = category) }

    /** 스티커(이모지나 호스트 이미지의 에셋 id)를 화면 가운데에 재생 위치부터 3초 동안 붙이고 고른다. 한 단계다. */
    fun addSticker(assetId: String) {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        val id = newId()
        val range = Edit.defaultRange(engine.state.value.positionUs, ready.durationUs, DEFAULT_ITEM_US)
        commitImmediate { it.copy(timeline = it.timeline.copy(overlays = it.timeline.overlays + TimedOverlay(ImageOverlay.Sticker(id, assetId), range))) }
        updateReady { it.copy(selectedOverlayId = id) }
    }

    /** 세션 에셋으로 복사한 사진·로고 스티커([assetId])를 [widthRatio] 너비로 [addSticker]처럼 붙인다. 한 단계다. */
    fun addImageSticker(assetId: String, widthRatio: Double) {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        val id = newId()
        val range = Edit.defaultRange(engine.state.value.positionUs, ready.durationUs, DEFAULT_ITEM_US)
        commitImmediate { it.copy(timeline = it.timeline.copy(overlays = it.timeline.overlays + TimedOverlay(ImageOverlay.Sticker(id, assetId, widthRatio), range))) }
        updateReady { it.copy(selectedOverlayId = id) }
    }

    /** 사진·로고 스티커를 복사해 둘 세션 에셋 저장소. 세션이 없으면 `null`. */
    fun imageStickerAssets(): ProjectAssetStore? = session?.assets()

    override fun selectOverlay(id: String?) = updateReady { it.copy(selectedOverlayId = id) }

    /**
     * 타임라인에서 텍스트·스티커·가리기 항목을 눌렀다. 도구가 닫혀 있으면 그 항목의 도구를 열고 고른다.
     * 텍스트 도구로 다른 텍스트를 고치는 중이면 무시한다.
     */
    fun openTimelineItem(kind: TimelineItemKind, id: String) {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (ready.activeTool == VideoTool.TEXT) return
        when (kind) {
            TimelineItemKind.OVERLAY -> {
                val overlay = ready.displayed.timeline.overlays.firstOrNull { it.overlay.id == id }?.overlay ?: return
                if (ready.activeTool == null) {
                    if (overlay is ImageOverlay.Text && VideoTool.TEXT in config.enabledTools) return editText(id)
                    if (overlay is ImageOverlay.Sticker) selectTool(VideoTool.STICKER)
                }
                selectOverlay(id)
            }
            TimelineItemKind.MASK -> {
                if (ready.activeTool == null) selectTool(VideoTool.PRIVACY)
                selectMask(id)
            }
            TimelineItemKind.MUSIC -> Unit
        }
    }

    fun deleteOverlay(id: String) {
        commitImmediate { Edit.removeOverlay(it, id) }
        updateReady { if (it.selectedOverlayId == id) it.copy(selectedOverlayId = null) else it }
    }

    override fun beginOverlayGesture(id: String) {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        overlayGestureStart = ready.displayed.timeline.overlays.firstOrNull { it.overlay.id == id }?.overlay
        updateReady { it.copy(selectedOverlayId = id) }
    }

    /** 이동은 정규화 캔버스 단위, 확대는 배율, 회전은 도 단위이며 모두 제스처를 시작한 뒤의 변화량이다. */
    override fun updateOverlayGesture(panX: Double, panY: Double, zoom: Double, rotation: Double, snapX: Double, snapY: Double) {
        val start = overlayGestureStart ?: return
        val moved = start.withTransform(OverlayGestures.transform(start.transform, panX, panY, zoom, rotation, snapX, snapY))
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (ready.activeTool == VideoTool.TEXT) {
            updateReady { r -> r.transaction.draft?.let { r.copy(transaction = r.transaction.update(Edit.replaceOverlay(it, moved))) } ?: r }
        } else {
            updateGesture { _, project -> Edit.replaceOverlay(project, moved) }
        }
    }

    override fun finishOverlayGesture() {
        overlayGestureStart = null
        finishGesture()
    }

    // ---- 모자이크 ----

    /** 다음 마스크의 설정. 기존 마스크는 효과를 그대로 유지한다. */
    fun updatePrivacy(transform: (PrivacySettings) -> PrivacySettings) = updateReady { ready ->
        val next = transform(ready.privacy)
        ready.copy(privacy = if (next.shape == PrivacyShape.BRUSH) next.copy(shape = PrivacyShape.RECTANGLE) else next)
    }

    override fun beginMask(x: Double, y: Double) {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (ready.activeTool != VideoTool.PRIVACY || ready.transaction.isActive) return
        if (ready.displayed.timeline.privacyMasks.size >= Timeline.MAX_PRIVACY_MASKS) {
            updateReady { it.copy(notice = VideoNotice.MASK_LIMIT) }
            return
        }
        engine.pause()
        maskAnchor = PointN(x, y)
        val id = newId()
        val start = RectN.spanning(PointN(x, y), PointN(x, y))
        val shape = if (ready.privacy.shape == PrivacyShape.ELLIPSE) MaskShape.Ellipse(start) else MaskShape.Rectangle(start)
        val mask = TimedPrivacyMask(PrivacyMask(id, shape, ready.privacy.effect()), Edit.defaultRange(engine.state.value.positionUs, ready.durationUs, DEFAULT_ITEM_US))
        updateGesture { _, project -> project.copy(timeline = project.timeline.copy(privacyMasks = project.timeline.privacyMasks + mask)) }
        updateReady { it.copy(selectedMaskId = id) }
    }

    override fun extendMask(x: Double, y: Double) {
        val anchor = maskAnchor ?: return
        val id = (_state.value as? VideoEditorUiState.Ready)?.selectedMaskId ?: return
        // 한 축으로만 끌어도 비어 있는 사각형이 되지 않게 최소 크기를 보장한다.
        val rect = RectN.spanning(anchor, PointN(x, y))
        updateGesture { _, project ->
            Edit.updateMask(project, id) { timed ->
                val shape = when (timed.mask.shape) {
                    is MaskShape.Ellipse -> MaskShape.Ellipse(rect)
                    else -> MaskShape.Rectangle(rect)
                }
                timed.copy(mask = timed.mask.copy(shape = shape))
            }
        }
    }

    override fun finishMask() {
        maskAnchor ?: return
        maskAnchor = null
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        val id = ready.selectedMaskId
        val mask = ready.displayed.timeline.privacyMasks.firstOrNull { it.mask.id == id }
        val rect = when (val shape = mask?.mask?.shape) {
            is MaskShape.Rectangle -> shape.rect
            is MaskShape.Ellipse -> shape.rect
            else -> null
        }
        // 손가락을 거의 움직이지 않은 탭은 마스크를 만들지 않는다.
        if (rect == null || rect.width < MIN_MASK_SIZE || rect.height < MIN_MASK_SIZE) {
            updateReady { it.copy(transaction = it.transaction.cancel(), selectedMaskId = null) }
        } else {
            finishGesture()
        }
    }

    override fun selectMask(id: String?) = updateReady { it.copy(selectedMaskId = id) }

    /** 그리던 새 마스크를 남기지 않고 버린다. 두 손가락 확대로 바뀔 때 쓴다. */
    override fun cancelMask() {
        maskAnchor ?: return
        maskAnchor = null
        updateReady { it.copy(transaction = it.transaction.cancel(), selectedMaskId = null) }
    }

    /** 기존 마스크를 옮기거나([resize]가 `false`) 오른쪽 아래 모서리로 크기를 바꾸기 시작한다. */
    override fun beginMaskEdit(id: String, resize: Boolean) {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (ready.activeTool != VideoTool.PRIVACY || ready.transaction.isActive) return
        val rect = ready.displayed.timeline.privacyMasks.firstOrNull { it.mask.id == id }?.mask?.shape?.rectOrNull() ?: return
        engine.pause()
        maskEditStart = Triple(id, rect, resize)
        updateReady { it.copy(selectedMaskId = id) }
    }

    /** @param dx 콘텐츠 너비 대비 이동량. @param dy 콘텐츠 높이 대비 이동량. 마스크는 화면 밖으로 나가지 않는다. */
    override fun dragMaskEdit(dx: Double, dy: Double) {
        val (id, start, resize) = maskEditStart ?: return
        val rect = if (resize) {
            RectN(start.left, start.top, (start.right + dx).coerceIn(start.left + MIN_MASK_SIZE, 1.0), (start.bottom + dy).coerceIn(start.top + MIN_MASK_SIZE, 1.0))
        } else {
            val x = dx.coerceIn(-start.left, 1.0 - start.right)
            val y = dy.coerceIn(-start.top, 1.0 - start.bottom)
            RectN(start.left + x, start.top + y, start.right + x, start.bottom + y)
        }
        updateGesture { _, project ->
            Edit.updateMask(project, id) { timed ->
                val shape = when (timed.mask.shape) {
                    is MaskShape.Ellipse -> MaskShape.Ellipse(rect)
                    else -> MaskShape.Rectangle(rect)
                }
                timed.copy(mask = timed.mask.copy(shape = shape))
            }
        }
    }

    override fun finishMaskEdit() {
        maskEditStart ?: return
        maskEditStart = null
        // 탭으로 고르기만 했으면 실행 취소 기록을 남기지 않는다.
        updateReady { ready ->
            val draft = ready.transaction.draft
            if (draft != null && draft.sameContentAs(ready.transaction.history.current)) ready.copy(transaction = ready.transaction.cancel()) else ready
        }
        finishGesture()
    }

    private fun MaskShape.rectOrNull(): RectN? = when (this) {
        is MaskShape.Rectangle -> rect
        is MaskShape.Ellipse -> rect
        is MaskShape.Brush -> null
    }

    fun deleteMask(id: String) {
        commitImmediate { project -> project.copy(timeline = project.timeline.copy(privacyMasks = project.timeline.privacyMasks.filterNot { it.mask.id == id })) }
        updateReady { if (it.selectedMaskId == id) it.copy(selectedMaskId = null) else it }
    }

    /** 마스크의 시작(또는 끝)을 재생 위치로 옮긴다. 최소 한 프레임은 남긴다. */
    fun setMaskEdge(id: String, start: Boolean) {
        val position = engine.state.value.positionUs
        commitImmediate { project ->
            val duration = TimelineTimeMapper.durationUs(project.timeline)
            Edit.updateMask(project, id) { it.copy(range = Edit.moveEdge(it.range, position, start, duration, FRAME_US)) }
        }
    }

    /** 텍스트·스티커의 시작(또는 끝)을 재생 위치로 옮긴다. 최소 한 프레임은 남긴다. 텍스트 도구에서는 초안을 고친다. */
    fun setOverlayEdge(id: String, start: Boolean) {
        val position = engine.state.value.positionUs
        val change: (VideoProject) -> VideoProject = { project ->
            val duration = TimelineTimeMapper.durationUs(project.timeline)
            Edit.updateOverlay(project, id) { it.copy(range = Edit.moveEdge(it.range, position, start, duration, FRAME_US)) }
        }
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (ready.activeTool == VideoTool.TEXT) {
            updateReady { r -> r.transaction.draft?.let { r.copy(transaction = r.transaction.update(change(it))) } ?: r }
        } else {
            commitImmediate(change)
        }
    }

    /** 텍스트 도구에서 고치던 텍스트를 지우고 도구를 닫는다. 새로 연 텍스트면 기록이 남지 않는다. */
    fun deleteEditingText() {
        updateEditingText { it.copy(text = "") }
        applyTool()
    }

    // ---- 기록·저장·종료 ----

    fun undo() = updateReady { ready ->
        if (!config.allowUndo || ready.export != null) ready else ready.copy(transaction = ready.transaction.undo()).fixSelection()
    }

    fun redo() = updateReady { ready ->
        if (!config.allowRedo || ready.export != null) ready else ready.copy(transaction = ready.transaction.redo()).fixSelection()
    }

    // 실행 취소로 선택한 클립이 사라지면 첫 클립을 고른다.
    private fun VideoEditorUiState.Ready.fixSelection(): VideoEditorUiState.Ready =
        if (clips.any { it.id == selectedClipId }) this else copy(selectedClipId = clips.first().id)

    /** @param showOptions `false`면 저장 설정 화면 없이 호스트 설정으로 바로 저장한다(혼합 편집 화면의 일괄 저장). */
    fun save(showOptions: Boolean = true) {
        // 열린 도구의 초안은 저장 전에 적용한다. 사용자가 적용 버튼을 따로 누르지 않아도 보이는 그대로 저장된다.
        if ((_state.value as? VideoEditorUiState.Ready)?.activeTool?.isDraft == true) applyTool()
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (ready.activeTool?.isDraft == true || ready.transaction.isActive) {
            updateReady { it.copy(showApplyHint = true) }
            return
        }
        // 결과를 이미 보냈거나 저장이 진행 중이면 두 번째 저장 요청은 무시한다.
        if (_result.value != null || ready.export != null || exportJob?.isActive == true || ready.busy || ready.grabbingFrame) return
        engine.pause()
        if (showOptions && config.saveOptions != null) return updateReady { it.copy(showSaveSheet = true) }
        startExport(request.export)
    }

    private fun startExport(exportConfig: VideoExportConfig) {
        val ready = _state.value as? VideoEditorUiState.Ready ?: return
        if (_result.value != null || ready.export != null || exportJob?.isActive == true) return
        val snapshot = savedProject(ready.transaction.history.current)
        // 정한 파일 크기 안에 맞출 수 없으면 만들지 않고 알린다. 편집은 그대로 이어 간다.
        val estimate = runCatching { VideoExportEstimator.estimate(exportPlan(ready, snapshot, exportConfig.maxShortSide), exportConfig, hevcAvailable) }.getOrNull()
        if (estimate?.sizeLimitUnreachable == true) return updateReady { it.copy(notice = VideoNotice.SIZE_UNREACHABLE) }
        updateReady { it.copy(export = ExportUiState.Running(ExportStageUi.PREPARING)) }
        exportJob = viewModelScope.launch {
            try {
                session?.markExport(snapshot, running = true)
                val media = exporter.export(
                    snapshot,
                    ready.sources.mapValues { it.value.info },
                    ready.sources.mapValues { it.value.location } + ready.music.mapValues { it.value.location },
                    ready.music.mapValues { it.value.info },
                    exportConfig,
                ) { progress -> updateReady { current -> current.withProgress(progress) } }
                val photos = withContext(ioDispatcher + NonCancellable) { deliverPhotos(grabbedFrames.toList()) }
                grabbedFrames.clear()
                finish(FrameKitResult.Success(media, listOf(media) + photos, project = editedProject(ready, snapshot)))
            } catch (cancelled: CancellationException) {
                updateReady { it.copy(export = null) }
                withContext(NonCancellable) { session?.markExport(snapshot, running = false) }
                throw cancelled
            } catch (error: FrameKitException) {
                logFailure("export", error)
                session?.markExport(snapshot, running = false)
                updateReady { it.copy(export = ExportUiState.Failed(error.code)) }
            } catch (error: Exception) {
                logFailure("export", FrameKitException(EditorErrorCode.UNKNOWN, cause = error))
                session?.markExport(snapshot, running = false)
                updateReady { it.copy(export = ExportUiState.Failed(EditorErrorCode.UNKNOWN)) }
            }
        }
    }

    // 호스트가 넘긴 원본만으로 편집했을 때 다시 편집할 내용을 만든다. 편집기에서 더한 영상·음악·녹음은 다시 열 수 없어 만들지 않는다.
    private fun editedProject(ready: VideoEditorUiState.Ready, project: VideoProject): EditedProject? {
        val hostInputs = when (val input = request.input) {
            is EditorInput.UriSource, is EditorInput.FileSource -> listOf(input)
            is EditorInput.Multiple -> input.items
            else -> return null
        }
        if (project.timeline.audioClips.isNotEmpty() || ready.music.isNotEmpty()) return null
        val references = hostInputs.map { it.toReference() ?: return null }
        if (ready.sources.values.any { it.reference !in references }) return null
        val opened = references.map { reference -> ready.sources.entries.firstOrNull { it.value.reference == reference } ?: return null }
        return runCatching {
            val snapshot = VideoProjectSnapshot.of(project, opened.map { it.key }).copy(extraSources = references.drop(1))
            EditedProject.ofVideo(references, opened.map { it.value.info.fingerprint() }, snapshot)
        }.getOrNull()
    }

    private fun VideoEditorUiState.Ready.withProgress(progress: VideoExportProgress): VideoEditorUiState.Ready {
        val running = export as? ExportUiState.Running ?: return this
        if (running.stage == ExportStageUi.CANCELLING) return this
        val next = when (progress) {
            VideoExportProgress.Preparing -> ExportUiState.Running(ExportStageUi.PREPARING)
            is VideoExportProgress.Encoding -> ExportUiState.Running(ExportStageUi.ENCODING, progress.percent?.let { it / 100f })
            VideoExportProgress.Finalizing -> ExportUiState.Running(ExportStageUi.FINALIZING)
        }
        return copy(export = next)
    }

    fun cancelExport() {
        val job = exportJob ?: return
        if (!job.isActive) return
        updateReady { it.copy(export = ExportUiState.Running(ExportStageUi.CANCELLING)) }
        job.cancel()
    }

    fun dismissExportError() = updateReady { it.copy(export = null) }

    fun dismissApplyHint() = updateReady { it.copy(showApplyHint = false) }

    /** 닫기 버튼이나 시스템 뒤로 가기. */
    fun requestClose() {
        when (val current = _state.value) {
            is VideoEditorUiState.Ready -> when {
                current.export is ExportUiState.Running -> cancelExport()
                current.isDirty || current.hasDraftChanges -> updateReady { it.copy(showDiscardDialog = true) }
                else -> finish(FrameKitResult.Cancelled)
            }
            is VideoEditorUiState.LoadFailed -> finish(FrameKitResult.Failure(EditorError(current.code)))
            else -> finish(FrameKitResult.Cancelled)
        }
    }

    /** 시스템 뒤로 가기. 열린 도구를 먼저 닫고, 그다음은 [requestClose]와 같다. */
    fun onBack() {
        val ready = _state.value as? VideoEditorUiState.Ready
        when {
            ready == null || ready.activeTool == null || ready.export != null -> requestClose()
            // 바꾼 내용이 있으면 바로 버리지 않고 적용할지 묻는다.
            ready.activeTool.isDraft && ready.hasDraftChanges -> updateReady { it.copy(showDraftDialog = true) }
            ready.activeTool.isDraft -> cancelTool()
            // 바로 기록되는 도구도 연 뒤에 바뀐 게 있으면 자르기처럼 적용할지 묻는다.
            toolSessionChanged(ready) -> updateReady { it.copy(showDraftDialog = true) }
            else -> closeTool()
        }
    }

    fun applyDraftFromDialog() {
        updateReady { it.copy(showDraftDialog = false) }
        if ((_state.value as? VideoEditorUiState.Ready)?.activeTool?.isDraft == true) applyTool() else closeTool()
    }

    fun discardDraftFromDialog() {
        updateReady { it.copy(showDraftDialog = false) }
        if ((_state.value as? VideoEditorUiState.Ready)?.activeTool?.isDraft == true) cancelTool() else revertTool()
    }

    private fun toolSessionChanged(ready: VideoEditorUiState.Ready): Boolean {
        val entry = toolEntry ?: return false
        return ready.activeTool?.isDraft == false && !ready.transaction.history.current.sameContentAs(entry)
    }

    /**
     * 바로 기록되는 도구를 닫으며, 도구를 열기 전 상태로 되돌린다(취소). 그사이 기록된 단계는 실행 취소로 되돌리므로
     * 다시 실행으로 되살릴 수 있다.
     */
    fun revertTool() = updateReady { ready ->
        val entry = toolEntry
        if (ready.activeTool?.isDraft != false || ready.transaction.isActive) return@updateReady ready
        var transaction = ready.transaction
        if (entry != null) {
            while (transaction.history.canUndo && !transaction.history.current.sameContentAs(entry)) transaction = transaction.undo()
            // 기록이 이어지지 않아(복원 등) 되돌아가지 못했으면 열 때의 상태를 새 단계로 넣는다.
            if (!transaction.history.current.sameContentAs(entry)) transaction = transaction.update(entry).commit()
        }
        toolEntry = null
        ready.copy(activeTool = null, transaction = transaction)
    }

    fun dismissDraftDialog() = updateReady { it.copy(showDraftDialog = false) }

    fun confirmDiscard() = finish(FrameKitResult.Cancelled)

    fun dismissDiscard() = updateReady { it.copy(showDiscardDialog = false) }

    private fun finish(result: FrameKitResult) {
        if (_result.value != null) return
        discardGrabbedFrames()
        engine.pause()
        pendingRestore?.let { session?.discard(it) }
        session?.end()
        // 카메라로 찍은 임시 원본은 결과를 만든 뒤에는 필요 없다.
        CaptureFiles.delete(savedState.get<String>(KEY_CAPTURE_PATH))
        _result.value = result
    }

    // ---- 내부 ----

    private fun updateReady(transform: (VideoEditorUiState.Ready) -> VideoEditorUiState.Ready) {
        var committedChange: VideoProject? = null
        _state.update { current ->
            if (current !is VideoEditorUiState.Ready) return@update current
            val next = transform(current).keepMuteSelectionInClip(current)
            committedChange = next.transaction.history.current.takeIf { it !== current.transaction.history.current }
            next
        }
        committedChange?.let { session?.saveCommitted(it) }
    }

    // 끌 구간은 고른 클립 안의 출력 시간이다. 클립이 바뀌거나(재생 위치 이동·실행 취소) 구간이 클립 밖으로 나가면 버린다.
    private fun VideoEditorUiState.Ready.keepMuteSelectionInClip(previous: VideoEditorUiState.Ready): VideoEditorUiState.Ready {
        val selection = muteSelection ?: return this
        val start = clipStartUs
        val inside = clip.id == previous.clip.id && selection.startUs >= start && selection.endExclusiveUs <= start + clip.outputDurationUs
        return if (inside) this else copy(muteSelection = null)
    }

    private fun updateGesture(transform: (VideoEditorUiState.Ready, VideoProject) -> VideoProject) = updateReady { ready ->
        if (ready.activeTool?.isDraft == true || ready.export != null) return@updateReady ready
        val transaction = ready.transaction.begin()
        ready.copy(transaction = transaction.update(transform(ready, checkNotNull(transaction.draft))))
    }

    private fun commitImmediate(transform: (VideoProject) -> VideoProject) = updateReady { ready ->
        if (ready.transaction.isActive || ready.export != null) return@updateReady ready
        val next = transform(ready.transaction.history.current)
        if (next.sameContentAs(ready.transaction.history.current)) ready else ready.copy(transaction = ready.transaction.update(next).commit())
    }

    private fun updateDraftClip(transform: (VideoEditorUiState.Ready, VideoClip) -> VideoClip) = updateReady { ready ->
        val draft = ready.transaction.draft ?: return@updateReady ready
        ready.copy(transaction = ready.transaction.update(Edit.updateClip(draft, ready.clip.id) { transform(ready, it) }))
    }

    private fun updateDraftGeometry(transform: (VideoEditorUiState.Ready, GeometryEdit) -> GeometryEdit) = updateDraftClip { ready, clip ->
        clip.copy(effects = clip.effects.copy(geometry = transform(ready, clip.effects.geometry)))
    }

    private fun frameOf(ready: VideoEditorUiState.Ready, geometry: GeometryEdit) = GeometryFrame(ready.source.metadata.uprightSize, geometry)

    private fun newId(): String = UUID.randomUUID().toString()

    private fun logFailure(stage: String, error: FrameKitException) {
        // URI·파일명이 남지 않도록 예외 메시지 대신 코드와 예외 종류만 기록한다. 검증 실패 메시지는 값의 경로와 사유뿐이라 함께 남긴다.
        val detail = if (error.code == EditorErrorCode.INVALID_PROJECT || error.code == EditorErrorCode.INVALID_CONFIGURATION) " detail=${error.message}" else ""
        Log.w(TAG, "$stage failed: code=${error.code} cause=${error.cause?.javaClass?.simpleName}$detail")
    }

    // 결과로 넘기지 않은 장면 사진은 호스트가 받을 수 없으므로 지운다.
    private fun discardGrabbedFrames() {
        grabbedFrames.forEach { runCatching { deleteOutput(it.uri) } }
        grabbedFrames.clear()
    }

    override fun onCleared() {
        if (_result.value == null) session?.detach()
        discardGrabbedFrames()
        engine.release()
        colorRenderer.release()
        closeables.forEach { runCatching { it.close() } }
    }

    private fun eventState(state: VideoEditorUiState): EditorEventState = when (state) {
        is VideoEditorUiState.Ready -> EditorEventState(
            ready = true,
            tool = state.activeTool,
            content = state.transaction.history.current,
            exporting = state.export is ExportUiState.Running,
            exportError = (state.export as? ExportUiState.Failed)?.code,
            dirty = state.isDirty || state.hasDraftChanges,
        )
        else -> EditorEventState(ready = false)
    }

    private companion object {
        // 정지 화면 클립에는 쓰지 않는 도구. 프레임 하나를 보여 주므로 구간·속도를 고칠 것이 없다.
        val FREEZE_HIDDEN_TOOLS = setOf(VideoTool.TRIM, VideoTool.SPEED)
        const val KEY_EVENT_SESSION = "framekit_event_session"
        const val TAG = "FrameKit"
        const val KEY_PICKED_URIS = "framekit_picked_video_uris"
        const val KEY_CAPTURE_PATH = "framekit_capture_video_path"
        const val PREVIEW_DEBOUNCE_MILLIS = 120L
        const val SNAPSHOT_DEBOUNCE_MILLIS = 300L
        const val PREVIEW_SHORT_SIDE = 720
        const val FILTER_THUMBNAIL_PX = 160
        const val AUTO_SAMPLE_PX = 256
        const val ASPECT_TOLERANCE = 1e-3
        const val FRAME_US = 33_333L
        const val DEFAULT_ITEM_US = 3_000_000L
        const val MIN_MUSIC_US = 1_000_000L
        const val MIN_AUDIO_PIECE_US = 200_000L
        const val DEFAULT_MUTE_US = 2_000_000L
        const val MIN_MASK_SIZE = 0.01
    }
}

internal enum class TrimEdge { START, END }

/** 타임라인에서 오디오 조각을 끄는 방식. */
internal enum class AudioDragMode { MOVE, START, END }

internal enum class SpeedCheck { OK, TOO_LONG, TOO_SHORT }

/** 영상 미리보기 위의 제스처. */
internal interface VideoCanvasActions {
    fun beginCropDrag(handle: CropHandle)
    fun dragCrop(dx: Double, dy: Double)
    fun endCropDrag()
    fun beginMask(x: Double, y: Double)
    fun extendMask(x: Double, y: Double)
    fun finishMask()
    fun cancelMask()
    fun selectMask(id: String?)
    fun beginMaskEdit(id: String, resize: Boolean)
    fun dragMaskEdit(dx: Double, dy: Double)
    fun finishMaskEdit()
    fun selectOverlay(id: String?)
    fun editText(id: String)
    fun beginOverlayGesture(id: String)
    fun updateOverlayGesture(panX: Double, panY: Double, zoom: Double, rotation: Double, snapX: Double, snapY: Double)
    fun finishOverlayGesture()
}
