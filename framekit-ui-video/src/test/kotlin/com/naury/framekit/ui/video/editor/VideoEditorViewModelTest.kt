package com.naury.framekit.ui.video.editor

import com.naury.framekit.core.video.AudioRole
import com.naury.framekit.core.overlay.EmojiCatalog
import com.naury.framekit.video.source.AudioSourceInfo
import com.naury.framekit.core.video.TimelineTimeMapper
import com.naury.framekit.android.session.EditorSessionStore
import java.util.concurrent.Executor
import android.app.Application
import android.net.Uri
import android.view.Surface
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.naury.framekit.android.input.EditorInput
import com.naury.framekit.android.result.EditedMedia
import com.naury.framekit.android.result.FrameKitResult
import com.naury.framekit.android.result.EditorErrorCode
import com.naury.framekit.android.source.SessionSourceRegistry
import com.naury.framekit.core.model.MediaType
import com.naury.framekit.core.model.PixelSize
import com.naury.framekit.core.model.SourceMetadata
import com.naury.framekit.core.video.TimeRangeUs
import com.naury.framekit.core.video.Timeline
import com.naury.framekit.core.video.VideoProject
import com.naury.framekit.ui.video.contract.VideoEditorConfig
import com.naury.framekit.ui.config.WatermarkConfig
import com.naury.framekit.core.overlay.WatermarkPattern
import com.naury.framekit.ui.video.contract.VideoEditorRequest
import com.naury.framekit.ui.video.contract.VideoTool
import com.naury.framekit.video.VideoRenderPlan
import com.naury.framekit.video.export.VideoExportConfig
import com.naury.framekit.core.video.TransitionKind
import com.naury.framekit.core.video.VideoQuality
import com.naury.framekit.ui.video.contract.VideoSaveOptions
import com.naury.framekit.video.export.VideoExportProgress
import com.naury.framekit.video.preview.VideoPlaybackState
import com.naury.framekit.video.preview.VideoPreviewEngine
import com.naury.framekit.video.source.VideoSourceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import com.naury.framekit.core.overlay.MaskShape
import com.naury.framekit.core.overlay.TextAnimation
import com.naury.framekit.core.overlay.TextAnimationEffect
import com.naury.framekit.core.overlay.TextStylePresets
import com.naury.framekit.core.overlay.ImageOverlay
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import android.graphics.Bitmap
import org.robolectric.annotation.GraphicsMode
import com.naury.framekit.core.geometry.CropAspectRatio
import com.naury.framekit.core.geometry.CropHandle
import com.naury.framekit.core.geometry.GeometryFrame
import com.naury.framekit.ui.config.CropAspect
import com.naury.framekit.ui.config.CropConfig

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class VideoEditorViewModelTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val sourceFile = File(context.cacheDir, "clip.mp4").apply { writeBytes(ByteArray(16)) }
    private val dispatcher = StandardTestDispatcher()
    private val engine = FakeEngine()
    private val exported = mutableListOf<VideoProject>()
    private val exportConfigs = mutableListOf<VideoExportConfig>()
    private val deleted = mutableListOf<Uri>()
    private var grabs = 0
    private val sessions = EditorSessionStore(context, background = Executor { it.run() })
    private val musicDurationUs = 2_000_000L

    // 추가하는 클립의 길이. 키는 SourceLocation 문자열이다.
    private val extraDurations = mutableMapOf<String, Long>()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `long source opens trimmed to the maximum length`() {
        val viewModel = viewModel(durationUs = 20_000_000, config = VideoEditorConfig(maxTimelineDurationUs = 10_000_000))

        assertThat(ready(viewModel).clip.sourceRange).isEqualTo(TimeRangeUs(0, 10_000_000))
        assertThat(ready(viewModel).durationUs).isEqualTo(10_000_000)
    }

    @Test
    fun `source shorter than the minimum clip fails to load`() {
        val viewModel = viewModel(durationUs = 500_000)

        assertThat(viewModel.state.value).isInstanceOf(VideoEditorUiState.LoadFailed::class.java)
    }

    @Test
    fun `trim keeps the minimum length and is one undo step`() {
        val viewModel = viewModel(durationUs = 10_000_000)

        viewModel.selectTool(VideoTool.TRIM)
        viewModel.beginTrim(TrimEdge.START)
        listOf(1_000_000L, 4_000_000L, 9_800_000L).forEach(viewModel::dragTrim)
        viewModel.endTrim()
        viewModel.beginTrim(TrimEdge.END)
        viewModel.dragTrim(9_500_000)
        viewModel.endTrim()
        viewModel.applyTool()

        val history = ready(viewModel).transaction.history
        assertThat(history.past).hasSize(1)
        // 시작 손잡이는 끝에서 최소 길이(1초)보다 가까이 갈 수 없다.
        assertThat(history.current.timeline.videoClips.single().sourceRange).isEqualTo(TimeRangeUs(9_000_000, 10_000_000))
    }

    @Test
    fun `cancelled trim leaves the project unchanged`() {
        val viewModel = viewModel(durationUs = 10_000_000)

        viewModel.selectTool(VideoTool.TRIM)
        viewModel.beginTrim(TrimEdge.END)
        viewModel.dragTrim(5_000_000)
        viewModel.cancelTool()

        assertThat(ready(viewModel).isDirty).isFalse()
    }

    @Test
    fun `speed that breaks the length limits is rejected with a notice`() {
        val viewModel = viewModel(durationUs = 8_000_000, config = VideoEditorConfig(maxTimelineDurationUs = 10_000_000))

        viewModel.selectTool(VideoTool.SPEED)
        viewModel.selectSpeed(0.5)
        assertThat(ready(viewModel).clip.speed).isEqualTo(1.0)
        assertThat(ready(viewModel).notice).isEqualTo(VideoNotice.SPEED_TOO_LONG)

        viewModel.selectSpeed(2.0)
        assertThat(ready(viewModel).clip.speed).isEqualTo(2.0)
        assertThat(ready(viewModel).durationUs).isEqualTo(4_000_000)
        viewModel.cancelTool()
        assertThat(ready(viewModel).clip.speed).isEqualTo(1.0)
    }

    @Test
    fun `mask drawn at the playhead covers three seconds and is clamped when the video gets shorter`() {
        val viewModel = viewModel(durationUs = 10_000_000)
        engine.seekTo(6_000_000)

        viewModel.selectTool(VideoTool.PRIVACY)
        viewModel.beginMask(0.2, 0.2)
        viewModel.extendMask(0.6, 0.5)
        viewModel.finishMask()
        val mask = ready(viewModel).displayed.timeline.privacyMasks.single()
        assertThat(mask.range).isEqualTo(TimeRangeUs(6_000_000, 9_000_000))
        viewModel.closeTool()

        viewModel.selectTool(VideoTool.SPEED)
        viewModel.selectSpeed(1.5)
        viewModel.applyTool()

        val clamped = ready(viewModel).displayed.timeline.privacyMasks.single()
        assertThat(clamped.range.endExclusiveUs).isEqualTo(ready(viewModel).durationUs)
    }

    @Test
    fun `masks move and resize inside the frame as one undo step each`() {
        val viewModel = viewModel(durationUs = 10_000_000)
        viewModel.selectTool(VideoTool.PRIVACY)
        viewModel.beginMask(0.2, 0.2)
        viewModel.extendMask(0.4, 0.4)
        viewModel.finishMask()
        val id = ready(viewModel).selectedMaskId!!
        fun rect() = (ready(viewModel).displayed.timeline.privacyMasks.single().mask.shape as MaskShape.Rectangle).rect

        viewModel.beginMaskEdit(id, resize = false)
        viewModel.dragMaskEdit(0.9, 0.1)
        viewModel.finishMaskEdit()
        assertThat(rect().right).isWithin(1e-9).of(1.0)
        assertThat(rect().width).isWithin(1e-9).of(0.2)

        viewModel.beginMaskEdit(id, resize = true)
        viewModel.dragMaskEdit(-1.0, 0.3)
        viewModel.finishMaskEdit()
        assertThat(rect().width).isWithin(1e-9).of(0.01)
        assertThat(rect().height).isWithin(1e-9).of(0.5)

        val before = ready(viewModel).transaction.history
        viewModel.beginMaskEdit(id, resize = false)
        viewModel.dragMaskEdit(0.0, 0.0)
        viewModel.finishMaskEdit()
        assertThat(ready(viewModel).transaction.history).isEqualTo(before)

        viewModel.undo()
        assertThat(rect().width).isWithin(1e-9).of(0.2)
    }

    @Test
    fun `scrubbing pauses playback and resumes it only if it was playing`() {
        val viewModel = viewModel(durationUs = 10_000_000)
        engine.play()

        viewModel.seekTo(3_000_000, scrubbing = true)
        assertThat(engine.state.value.isPlaying).isFalse()
        viewModel.finishScrub()
        assertThat(engine.state.value.isPlaying).isTrue()
        assertThat(engine.state.value.positionUs).isEqualTo(3_000_000)

        engine.pause()
        viewModel.seekTo(5_000_000, scrubbing = true)
        viewModel.finishScrub()
        assertThat(engine.state.value.isPlaying).isFalse()
    }

    @Test
    fun `immediate tools ask on back and cancel restores the state before opening`() {
        val viewModel = viewModel(durationUs = 10_000_000)
        viewModel.selectTool(VideoTool.FILTER)
        viewModel.selectFilter("bright")
        assertThat(ready(viewModel).clip.effects.filter.presetId).isEqualTo("bright")

        viewModel.onBack()
        assertThat(ready(viewModel).showDraftDialog).isTrue()
        viewModel.discardDraftFromDialog()

        assertThat(ready(viewModel).activeTool).isNull()
        assertThat(ready(viewModel).clip.effects.filter.isIdentity).isTrue()

        viewModel.selectTool(VideoTool.FILTER)
        viewModel.selectFilter("bright")
        viewModel.onBack()
        viewModel.applyDraftFromDialog()
        assertThat(ready(viewModel).clip.effects.filter.presetId).isEqualTo("bright")
    }

    @Test
    fun `undo from the reset notice only undoes the reset itself`() {
        val viewModel = viewModel(durationUs = 10_000_000)
        viewModel.selectTool(VideoTool.STICKER)
        viewModel.addSticker(EmojiCatalog.assetId("😀"))
        viewModel.resetTool()
        assertThat(ready(viewModel).notice).isEqualTo(VideoNotice.CLEARED)
        assertThat(viewModel.canUndoCleared()).isTrue()
        viewModel.undoCleared()
        assertThat(ready(viewModel).displayed.timeline.overlays).hasSize(1)

        viewModel.resetTool()
        viewModel.addSticker(EmojiCatalog.assetId("😀"))
        // 초기화 뒤에 다른 편집이 있었으면 안내의 실행 취소는 아무것도 하지 않는다.
        assertThat(viewModel.canUndoCleared()).isFalse()
        viewModel.undoCleared()
        assertThat(ready(viewModel).displayed.timeline.overlays).hasSize(1)
        assertThat(ready(viewModel).transaction.history.canRedo).isFalse()
    }

    @Test
    fun `a tap does not create a mask and the limit is enforced`() {
        val viewModel = viewModel(durationUs = 10_000_000)
        viewModel.selectTool(VideoTool.PRIVACY)

        viewModel.beginMask(0.5, 0.5)
        viewModel.finishMask()
        assertThat(ready(viewModel).displayed.timeline.privacyMasks).isEmpty()
        assertThat(ready(viewModel).transaction.isActive).isFalse()

        repeat(Timeline.MAX_PRIVACY_MASKS + 1) {
            viewModel.beginMask(0.1, 0.1)
            viewModel.extendMask(0.3, 0.3)
            viewModel.finishMask()
        }
        assertThat(ready(viewModel).displayed.timeline.privacyMasks).hasSize(Timeline.MAX_PRIVACY_MASKS)
        assertThat(ready(viewModel).notice).isEqualTo(VideoNotice.MASK_LIMIT)
    }

    @Test
    fun `preview is rebuilt once after a burst of slider changes`() {
        val viewModel = viewModel(durationUs = 10_000_000)
        val before = engine.plans.size

        viewModel.selectTool(VideoTool.ADJUST)
        repeat(10) { viewModel.changeAdjustment(it * 5f) }
        viewModel.finishGesture()
        dispatcher.scheduler.advanceUntilIdle()

        assertThat(engine.plans.size - before).isEqualTo(1)
        assertThat(engine.plans.last().project.timeline.videoClips.single().effects.adjustments)
            .isEqualTo(ready(viewModel).clip.effects.adjustments)
    }

    @Test
    fun `retrying the preview rebuilds it for the same project`() {
        val viewModel = viewModel(durationUs = 10_000_000)
        val before = engine.plans.size

        viewModel.retryPreview()

        assertThat(engine.plans.size).isEqualTo(before + 1)
    }

    @Test
    fun `watermark is drawn by the screen while editing and exported after apply`() {
        val viewModel = viewModel(durationUs = 4_000_000)
        viewModel.selectTool(VideoTool.WATERMARK)
        assertThat(ready(viewModel).hasDraftChanges).isFalse()
        viewModel.updateWatermark { it.copy(text = "@naury", pattern = WatermarkPattern.DIAGONAL) }
        dispatcher.scheduler.advanceUntilIdle()
        // 편집 중에는 재생 구성에 넣지 않는다(화면이 그린다).
        assertThat(engine.plans.last().project.timeline.watermark).isNull()

        viewModel.applyTool()
        dispatcher.scheduler.advanceUntilIdle()
        assertThat(engine.plans.last().project.timeline.watermark?.text).isEqualTo("@naury")
        assertThat(ready(viewModel).transaction.history.past).hasSize(1)

        viewModel.save()
        dispatcher.scheduler.advanceUntilIdle()
        assertThat(exported.single().timeline.watermark?.pattern).isEqualTo(WatermarkPattern.DIAGONAL)
    }

    @Test
    fun `locked video watermark hides the tool and is always exported`() {
        val config = VideoEditorConfig(watermark = WatermarkConfig(text = "SAMPLE", applyOnOpen = true, locked = true))
        val viewModel = viewModel(durationUs = 4_000_000, config = config)

        viewModel.selectTool(VideoTool.WATERMARK)
        assertThat(ready(viewModel).activeTool).isNull()
        viewModel.save()
        dispatcher.scheduler.advanceUntilIdle()

        assertThat(exported.single().timeline.watermark?.text).isEqualTo("SAMPLE")
    }

    @Test
    fun `save applies an open draft and exports it`() {
        val viewModel = viewModel(durationUs = 10_000_000)
        viewModel.selectTool(VideoTool.TRIM)
        viewModel.beginTrim(TrimEdge.END)
        viewModel.dragTrim(4_000_000)
        viewModel.save()
        assertThat(ready(viewModel).showApplyHint).isFalse()
        dispatcher.scheduler.advanceUntilIdle()

        assertThat(viewModel.result.value).isInstanceOf(FrameKitResult.Success::class.java)
        assertThat(exported.single().timeline.videoClips.single().sourceRange).isEqualTo(TimeRangeUs(0, 4_000_000))
    }

    @Test
    fun `committed edits come back after process death`() {
        val savedState = SavedStateHandle()
        val first = viewModel(durationUs = 10_000_000, savedState = savedState, sessions = sessions)
        first.selectTool(VideoTool.SPEED)
        first.selectSpeed(2.0)
        first.applyTool()
        dispatcher.scheduler.advanceUntilIdle()

        // 같은 SavedStateHandle로 새 ViewModel을 만들면 프로세스가 다시 시작된 것과 같다.
        val second = viewModel(durationUs = 10_000_000, savedState = savedState, sessions = sessions)

        assertThat(ready(second).clip.speed).isEqualTo(2.0)
        assertThat(ready(second).notice).isEqualTo(VideoNotice.RESTORED)
        assertThat(ready(second).isDirty).isTrue()
        assertThat(ready(second).transaction.history.canUndo).isFalse()
    }

    @Test
    fun `a different video behind the same reference is not restored`() {
        val savedState = SavedStateHandle()
        val first = viewModel(durationUs = 10_000_000, savedState = savedState, sessions = sessions)
        first.selectTool(VideoTool.SPEED)
        first.selectSpeed(2.0)
        first.applyTool()
        dispatcher.scheduler.advanceUntilIdle()

        val second = viewModel(durationUs = 12_000_000, savedState = savedState, sessions = sessions)

        assertThat(ready(second).clip.speed).isEqualTo(1.0)
        assertThat(ready(second).notice).isNull()
    }

    @Test
    fun `clips are added split moved and deleted one undo step each`() {
        val viewModel = viewModel(durationUs = 6_000_000, config = VideoEditorConfig(maxClipCount = 4))
        val second = fileUri("video2")
        extraDurations[locationOf(second)] = 3_000_000

        viewModel.addClips(listOf(second))
        dispatcher.scheduler.advanceUntilIdle()
        assertThat(ready(viewModel).clips).hasSize(2)
        assertThat(ready(viewModel).durationUs).isEqualTo(9_000_000)

        engine.seekTo(2_000_000)
        viewModel.splitAtPlayhead()
        assertThat(ready(viewModel).clips.map { it.outputDurationUs }).containsExactly(2_000_000L, 4_000_000L, 3_000_000L).inOrder()

        viewModel.moveSelectedClip(1)
        val moved = ready(viewModel).clips
        assertThat(moved.map { it.outputDurationUs }).containsExactly(2_000_000L, 3_000_000L, 4_000_000L).inOrder()
        assertThat(ready(viewModel).clip.id).isEqualTo(moved[2].id)

        viewModel.deleteSelectedClip()
        assertThat(ready(viewModel).clips).hasSize(2)
        assertThat(ready(viewModel).transaction.history.past).hasSize(4)

        viewModel.undo()
        assertThat(ready(viewModel).clips).hasSize(3)
    }

    @Test
    fun `adding clips stops at the clip count and length limits`() {
        val viewModel = viewModel(durationUs = 6_000_000, config = VideoEditorConfig(maxClipCount = 2, maxTimelineDurationUs = 8_000_000))
        val uris = (1..3).map { fileUri("video$it") }
        uris.forEach { extraDurations[locationOf(it)] = 5_000_000 }

        viewModel.addClips(uris)
        dispatcher.scheduler.advanceUntilIdle()

        // 두 번째 클립은 남은 2초만큼만 붙고, 나머지는 클립 수 제한에 걸린다.
        assertThat(ready(viewModel).clips.map { it.outputDurationUs }).containsExactly(6_000_000L, 2_000_000L).inOrder()
        assertThat(ready(viewModel).notice).isEqualTo(VideoNotice.CLIP_LIMIT)
    }

    @Test
    fun `single clip editors cannot split or add`() {
        val viewModel = viewModel(durationUs = 6_000_000, config = VideoEditorConfig(maxClipCount = 1))
        engine.seekTo(3_000_000)

        viewModel.splitAtPlayhead()
        viewModel.addClips(listOf(fileUri("video9")))
        dispatcher.scheduler.advanceUntilIdle()

        assertThat(ready(viewModel).clips).hasSize(1)
        assertThat(viewModel.multiClip).isFalse()
    }

    @Test
    fun `music starts at the playhead and is removed when the video ends before it`() {
        val viewModel = viewModel(durationUs = 6_000_000)
        engine.seekTo(4_000_000)

        viewModel.selectTool(VideoTool.AUDIO)
        viewModel.addMusic(fileUri("audio1"))
        dispatcher.scheduler.advanceUntilIdle()
        val music = ready(viewModel).displayed.timeline.audioClips.single()
        assertThat(music.timelineStartUs).isEqualTo(4_000_000)
        assertThat(music.sourceRange).isEqualTo(TimeRangeUs(0, musicDurationUs))
        assertThat(ready(viewModel).music.values.single().name).isEqualTo("song.m4a")

        viewModel.setMusicLoop(true)
        viewModel.closeTool()
        viewModel.selectTool(VideoTool.TRIM)
        viewModel.beginTrim(TrimEdge.END)
        viewModel.dragTrim(3_000_000)
        viewModel.applyTool()

        assertThat(ready(viewModel).displayed.timeline.audioClips).isEmpty()
    }

    @Test
    fun `clip edges trim directly on the timeline as one undo step`() {
        val viewModel = viewModel(durationUs = 6_000_000)
        val id = ready(viewModel).clip.id
        assertThat(viewModel.beginClipEdgeTrim(id, TrimEdge.END)).isTrue()
        viewModel.dragClipEdgeTrim(-1_500_000)
        viewModel.dragClipEdgeTrim(-2_000_000)
        viewModel.endClipEdgeTrim()
        assertThat(ready(viewModel).clip.sourceRange).isEqualTo(TimeRangeUs(0, 4_000_000))
        assertThat(ready(viewModel).transaction.history.past).hasSize(1)

        viewModel.beginClipEdgeTrim(id, TrimEdge.START)
        viewModel.dragClipEdgeTrim(1_000_000)
        viewModel.endClipEdgeTrim()
        assertThat(ready(viewModel).clip.sourceRange).isEqualTo(TimeRangeUs(1_000_000, 4_000_000))
        viewModel.undo()
        assertThat(ready(viewModel).clip.sourceRange).isEqualTo(TimeRangeUs(0, 4_000_000))
    }

    @Test
    fun `dragging a clip edge keeps the playhead and shows the trimmed end after release`() {
        val viewModel = viewModel(durationUs = 6_000_000)
        engine.seekTo(1_000_000)
        val id = ready(viewModel).clip.id

        viewModel.beginClipEdgeTrim(id, TrimEdge.END)
        viewModel.dragClipEdgeTrim(-2_000_000)
        // 손가락을 멈춰 미리보기가 다시 만들어져도 재생 위치는 그대로다.
        dispatcher.scheduler.advanceUntilIdle()
        assertThat(engine.state.value.positionUs).isEqualTo(1_000_000)

        viewModel.endClipEdgeTrim()
        dispatcher.scheduler.advanceUntilIdle()
        assertThat(engine.state.value.positionUs).isEqualTo(4_000_000 - 33_333)

        // 멈추지 않고 끈 뒤 놓아도 다시 만든 미리보기가 끝 프레임으로 간다.
        engine.seekTo(500_000)
        viewModel.beginClipEdgeTrim(id, TrimEdge.START)
        viewModel.dragClipEdgeTrim(1_000_000)
        viewModel.endClipEdgeTrim()
        dispatcher.scheduler.advanceUntilIdle()
        assertThat(engine.state.value.positionUs).isEqualTo(0)
    }

    @Test
    fun `talkback actions trim the selected clip and move between clips`() {
        val viewModel = viewModel(durationUs = 6_000_000, config = VideoEditorConfig(maxClipCount = 3))
        val second = fileUri("video2")
        extraDurations[locationOf(second)] = 3_000_000
        viewModel.addClips(listOf(second))
        dispatcher.scheduler.advanceUntilIdle()

        viewModel.selectAdjacentClip(-1)
        assertThat(ready(viewModel).clip.id).isEqualTo(ready(viewModel).clips.first().id)
        viewModel.nudgeSelectedClipEdge(TrimEdge.END, -100_000)
        viewModel.nudgeSelectedClipEdge(TrimEdge.START, 100_000)
        assertThat(ready(viewModel).clip.sourceRange).isEqualTo(TimeRangeUs(100_000, 5_900_000))
        assertThat(ready(viewModel).transaction.history.past).hasSize(3)

        viewModel.selectAdjacentClip(1)
        assertThat(ready(viewModel).clip.id).isEqualTo(ready(viewModel).clips.last().id)
        assertThat(engine.state.value.positionUs).isEqualTo(5_800_000)
    }

    @Test
    fun `audio pieces split move and fade on their own lane`() {
        val viewModel = viewModel(durationUs = 6_000_000)
        viewModel.addMusic(fileUri("audio1"))
        dispatcher.scheduler.advanceUntilIdle()
        viewModel.addVoice(fileUri("audio2"))
        dispatcher.scheduler.advanceUntilIdle()
        val voice = ready(viewModel).displayed.timeline.audioClips.single { it.role == AudioRole.VOICE }
        // 같은 쓰임새여도 바꾸지 않고 줄에 더한다.
        assertThat(ready(viewModel).displayed.timeline.audioClips.map { it.role }).containsExactly(AudioRole.MUSIC, AudioRole.VOICE)
        assertThat(ready(viewModel).selectedAudioId).isEqualTo(voice.id)

        engine.seekTo(1_000_000)
        viewModel.splitSelectedAudio()
        val voices = ready(viewModel).displayed.timeline.audioClips.filter { it.role == AudioRole.VOICE }
        assertThat(voices).hasSize(2)
        assertThat(voices.map { it.outputRange(6_000_000) }).containsExactly(TimeRangeUs(0, 1_000_000), TimeRangeUs(1_000_000, 2_000_000)).inOrder()

        assertThat(viewModel.beginAudioDrag(voices[1].id, AudioDragMode.MOVE)).isTrue()
        viewModel.dragAudio(2_000_000)
        viewModel.endAudioDrag()
        assertThat(ready(viewModel).selectedAudio!!.outputRange(6_000_000)).isEqualTo(TimeRangeUs(3_000_000, 4_000_000))

        viewModel.changeSelectedAudioFade(300_000, 900_000)
        viewModel.finishGesture()
        // 페이드는 조각 길이의 절반을 넘지 않는다.
        assertThat(ready(viewModel).selectedAudio!!.fadeInUs).isEqualTo(300_000)
        assertThat(ready(viewModel).selectedAudio!!.fadeOutUs).isEqualTo(500_000)
        viewModel.deleteSelectedAudio()
        assertThat(ready(viewModel).displayed.timeline.audioClips.count { it.role == AudioRole.VOICE }).isEqualTo(1)
    }

    @Test
    fun `part of the original sound can be muted and restored`() {
        val viewModel = viewModel(durationUs = 6_000_000)
        engine.seekTo(1_000_000)
        viewModel.selectOriginal(ready(viewModel).clip.id)
        viewModel.beginMuteSelection()
        assertThat(ready(viewModel).muteSelection).isEqualTo(TimeRangeUs(1_000_000, 3_000_000))
        viewModel.moveMuteSelection(TrimEdge.END, 4_000_000)
        viewModel.applyMuteSelection()
        assertThat(ready(viewModel).clip.mutedRanges).containsExactly(TimeRangeUs(1_000_000, 4_000_000))
        assertThat(viewModel.isMutedAtPlayhead(ready(viewModel), 2_000_000)).isTrue()

        engine.seekTo(2_000_000)
        viewModel.restoreMutedAtPlayhead()
        assertThat(ready(viewModel).clip.mutedRanges).isEmpty()
    }

    @Test
    fun `mute selection is dropped when the selected clip changes or undo moves it out of the clip`() {
        val viewModel = viewModel(durationUs = 6_000_000, config = VideoEditorConfig(maxClipCount = 3))
        val second = fileUri("video2")
        extraDurations[locationOf(second)] = 3_000_000
        viewModel.addClips(listOf(second))
        dispatcher.scheduler.advanceUntilIdle()
        val secondId = ready(viewModel).clip.id

        engine.seekTo(7_000_000)
        viewModel.selectOriginal(secondId)
        viewModel.beginMuteSelection()
        assertThat(ready(viewModel).muteSelection).isEqualTo(TimeRangeUs(7_000_000, 9_000_000))

        // 재생 위치를 앞 클립으로 옮기면 고른 클립이 바뀌므로 끌 구간을 버린다.
        viewModel.seekTo(1_000_000, scrubbing = true)
        viewModel.finishScrub()
        viewModel.selectClipAtPlayhead()
        assertThat(ready(viewModel).clip.id).isNotEqualTo(secondId)
        assertThat(ready(viewModel).muteSelection).isNull()
        viewModel.moveMuteSelection(TrimEdge.END, 8_000_000)
        viewModel.applyMuteSelection()
        assertThat(ready(viewModel).clips.all { it.mutedRanges.isEmpty() }).isTrue()

        // 실행 취소로 클립이 사라져도 남지 않는다.
        viewModel.selectClip(secondId)
        engine.seekTo(7_000_000)
        viewModel.selectOriginal(secondId)
        viewModel.beginMuteSelection()
        viewModel.undo()
        assertThat(ready(viewModel).muteSelection).isNull()
    }

    @Test
    fun `mute selection handles stay ordered on clips shorter than the minimum piece`() {
        val config = VideoEditorConfig(minClipDurationUs = VideoEditorConfig.MIN_CLIP_US)
        val viewModel = viewModel(durationUs = 150_000, config = config)
        viewModel.selectOriginal(ready(viewModel).clip.id)
        viewModel.beginMuteSelection()

        viewModel.moveMuteSelection(TrimEdge.END, 0)
        viewModel.moveMuteSelection(TrimEdge.START, 150_000)

        assertThat(ready(viewModel).muteSelection).isEqualTo(TimeRangeUs(0, 150_000))
    }

    @Test
    fun `stickers get three seconds from the playhead and blank text is dropped`() {
        val viewModel = viewModel(durationUs = 10_000_000)
        engine.seekTo(8_000_000)

        viewModel.selectTool(VideoTool.STICKER)
        viewModel.addSticker(EmojiCatalog.assetId("😀"))
        val sticker = ready(viewModel).displayed.timeline.overlays.single()
        assertThat(sticker.range).isEqualTo(TimeRangeUs(7_000_000, 10_000_000))
        viewModel.closeTool()

        viewModel.selectTool(VideoTool.TEXT)
        viewModel.applyTool()
        assertThat(ready(viewModel).displayed.timeline.overlays).hasSize(1)

        viewModel.selectTool(VideoTool.TEXT)
        viewModel.updateText("안녕")
        viewModel.applyTool()
        assertThat(ready(viewModel).displayed.timeline.overlays).hasSize(2)
        assertThat(ready(viewModel).transaction.history.past).hasSize(2)
    }

    @Test
    fun `text preset and enter exit effects are part of the one text step`() {
        val viewModel = viewModel(durationUs = 10_000_000)
        viewModel.selectTool(VideoTool.TEXT)
        viewModel.updateText("안녕")
        val preset = TextStylePresets.builtIn.first { it.id == "outline" }
        viewModel.updateTextStyle { TextStylePresets.apply(preset.style, it) }
        val animation = TextAnimation(TextAnimationEffect.SLIDE_UP, TextAnimationEffect.TYPEWRITER, 300_000, 700_000)
        viewModel.updateTextAnimation(animation)
        viewModel.applyTool()

        val timed = ready(viewModel).displayed.timeline.overlays.single()
        assertThat(timed.animation).isEqualTo(animation)
        assertThat(TextStylePresets.matches(preset.style, (timed.overlay as ImageOverlay.Text).style)).isTrue()
        assertThat(ready(viewModel).transaction.history.past).hasSize(1)
        viewModel.undo()
        assertThat(ready(viewModel).displayed.timeline.overlays).isEmpty()
    }

    @Test
    fun `tapping timeline items opens their tool and text timing is part of the text draft`() {
        val viewModel = viewModel(durationUs = 10_000_000)
        viewModel.selectTool(VideoTool.TEXT)
        viewModel.updateText("안녕")
        viewModel.applyTool()
        val textId = ready(viewModel).displayed.timeline.overlays.single().overlay.id

        viewModel.openTimelineItem(com.naury.framekit.ui.video.timeline.TimelineItemKind.OVERLAY, textId)
        assertThat(ready(viewModel).activeTool).isEqualTo(VideoTool.TEXT)
        assertThat(ready(viewModel).editingTextId).isEqualTo(textId)
        engine.seekTo(1_000_000)
        viewModel.setOverlayEdge(textId, start = false)
        assertThat(ready(viewModel).displayed.timeline.overlays.single().range).isEqualTo(TimeRangeUs(0, 1_033_333))
        viewModel.deleteEditingText()
        assertThat(ready(viewModel).activeTool).isNull()
        assertThat(ready(viewModel).displayed.timeline.overlays).isEmpty()
        assertThat(ready(viewModel).transaction.history.past).hasSize(2)

        viewModel.selectTool(VideoTool.PRIVACY)
        viewModel.beginMask(0.2, 0.2)
        viewModel.extendMask(0.4, 0.4)
        viewModel.finishMask()
        val maskId = ready(viewModel).selectedMaskId!!
        viewModel.closeTool()
        viewModel.openTimelineItem(com.naury.framekit.ui.video.timeline.TimelineItemKind.MASK, maskId)
        assertThat(ready(viewModel).activeTool).isEqualTo(VideoTool.PRIVACY)
        assertThat(ready(viewModel).selectedMaskId).isEqualTo(maskId)
    }

    @Test
    fun `added clips and music come back after process death`() {
        val savedState = SavedStateHandle()
        val config = VideoEditorConfig(maxClipCount = 3)
        val second = fileUri("video2")
        extraDurations[locationOf(second)] = 3_000_000
        val first = viewModel(durationUs = 6_000_000, config = config, savedState = savedState, sessions = sessions)
        first.addClips(listOf(second))
        dispatcher.scheduler.advanceUntilIdle()
        first.addMusic(fileUri("audio1"))
        dispatcher.scheduler.advanceUntilIdle()

        val restored = viewModel(durationUs = 6_000_000, config = config, savedState = savedState, sessions = sessions)

        assertThat(ready(restored).clips).hasSize(2)
        assertThat(ready(restored).durationUs).isEqualTo(9_000_000)
        assertThat(ready(restored).displayed.timeline.audioClips).hasSize(1)
        assertThat(ready(restored).notice).isEqualTo(VideoNotice.RESTORED)
    }

    @Test
    fun `transition is chosen at a clip boundary and is one undo step`() {
        val viewModel = viewModel(durationUs = 6_000_000, config = VideoEditorConfig(maxClipCount = 3))
        viewModel.addClips(listOf(fileUri("video2")))
        dispatcher.scheduler.advanceUntilIdle()
        val first = ready(viewModel).clips.first().id

        viewModel.selectBoundary(first)
        viewModel.setTransition(TransitionKind.FADE_BLACK)
        viewModel.setTransitionDuration(2_000_000)

        val timeline = ready(viewModel).displayed.timeline
        assertThat(timeline.transitions.single().afterClipId).isEqualTo(first)
        assertThat(timeline.transitions.single().durationUs).isEqualTo(2_000_000)
        assertThat(ready(viewModel).hasTimelineSelection).isTrue()
        viewModel.undo()
        viewModel.undo()
        assertThat(ready(viewModel).displayed.timeline.transitions).isEmpty()
    }

    @Test
    fun `freeze frame is inserted at the playhead and undone in one step`() {
        val viewModel = viewModel(durationUs = 6_000_000)
        engine.seekTo(3_000_000)

        viewModel.selectTool(VideoTool.FRAME)
        viewModel.selectFreezeDuration(2_000_000)
        viewModel.insertFreezeFrame()

        val clips = ready(viewModel).clips
        assertThat(clips).hasSize(3)
        assertThat(clips[1].freezeFrame).isTrue()
        assertThat(clips[1].sourceRange.startUs).isEqualTo(3_000_000)
        assertThat(ready(viewModel).durationUs).isEqualTo(8_000_000)
        assertThat(ready(viewModel).clip.id).isEqualTo(clips[1].id)
        viewModel.closeTool()
        viewModel.undo()
        assertThat(ready(viewModel).clips).hasSize(1)
    }

    @Test
    fun `grabbed frames follow the video in the result`() {
        val viewModel = viewModel(durationUs = 6_000_000)

        viewModel.grabFrame()
        dispatcher.scheduler.advanceUntilIdle()
        viewModel.grabFrame()
        dispatcher.scheduler.advanceUntilIdle()
        assertThat(ready(viewModel).frameGrabs).isEqualTo(2)
        viewModel.save()
        dispatcher.scheduler.advanceUntilIdle()

        val result = viewModel.result.value as FrameKitResult.Success
        assertThat(result.outputs.map { it.mediaType }).containsExactly(MediaType.VIDEO, MediaType.IMAGE, MediaType.IMAGE).inOrder()
        assertThat(deleted).isEmpty()
    }

    @Test
    fun `grabbed frames are deleted when editing is discarded`() {
        val viewModel = viewModel(durationUs = 6_000_000)
        viewModel.grabFrame()
        dispatcher.scheduler.advanceUntilIdle()

        viewModel.confirmDiscard()

        assertThat(deleted).hasSize(1)
    }

    @Test
    fun `frame grabs stop at the host limit`() {
        val viewModel = viewModel(durationUs = 6_000_000, config = VideoEditorConfig(maxFrameGrabs = 1))
        viewModel.grabFrame()
        dispatcher.scheduler.advanceUntilIdle()

        viewModel.grabFrame()

        assertThat(ready(viewModel).notice).isEqualTo(VideoNotice.FRAME_LIMIT)
        assertThat(grabs).isEqualTo(1)
    }

    @Test
    fun `save options open a sheet and export with the chosen settings`() {
        val viewModel = viewModel(durationUs = 6_000_000, config = VideoEditorConfig(saveOptions = VideoSaveOptions()))

        viewModel.save()
        assertThat(ready(viewModel).showSaveSheet).isTrue()
        assertThat(exported).isEmpty()
        // 360p 원본이라 480·720·1080은 모두 360으로 같아 하나로 합친다.
        assertThat(viewModel.saveResolutions().map { it.second }).containsExactly(360)
        viewModel.saveWith(viewModel.initialSaveConfig().copy(quality = VideoQuality.LOW))
        dispatcher.scheduler.advanceUntilIdle()

        assertThat(exportConfigs.single().quality).isEqualTo(VideoQuality.LOW)
        assertThat(viewModel.result.value).isInstanceOf(FrameKitResult.Success::class.java)
    }

    @Test
    fun `unreachable size limit keeps editing with a notice`() {
        val viewModel = viewModel(durationUs = 600_000_000, config = VideoEditorConfig(), export = VideoExportConfig(maxFileSizeBytes = 200_000))

        viewModel.save()
        dispatcher.scheduler.advanceUntilIdle()

        assertThat(ready(viewModel).notice).isEqualTo(VideoNotice.SIZE_UNREACHABLE)
        assertThat(exported).isEmpty()
        assertThat(viewModel.result.value).isNull()
    }

    @Test
    fun `fixed aspect starts each clip with a centered crop`() {
        val viewModel = viewModel(durationUs = 5_000_000, config = VideoEditorConfig(crop = CropConfig(aspects = listOf(CropAspect.Fixed(1, 1)))))

        val geometry = ready(viewModel).clip.effects.geometry
        val size = GeometryFrame(PixelSize(640, 360), geometry).cropPixelSize(geometry.crop)
        assertThat(size.width).isWithin(0.5).of(360.0)
        assertThat(size.height).isWithin(0.5).of(360.0)
        assertThat(ready(viewModel).isDirty).isFalse()
    }

    @Test
    fun `crop tool only offers allowed ratios`() {
        val viewModel = viewModel(durationUs = 5_000_000, config = VideoEditorConfig(crop = CropConfig(aspects = listOf(CropAspect.Fixed(4, 5), CropAspect.Fixed(1, 1)))))

        viewModel.selectTool(VideoTool.CROP)
        assertThat(ready(viewModel).cropAspect).isEqualTo(CropAspectRatio.Fixed(4, 5))
        viewModel.selectAspect(CropAspectRatio.Fixed(16, 9))
        assertThat(ready(viewModel).cropAspect).isEqualTo(CropAspectRatio.Fixed(4, 5))
        viewModel.selectAspect(CropAspectRatio.Fixed(1, 1))
        viewModel.applyTool()

        val geometry = ready(viewModel).clip.effects.geometry
        assertThat(GeometryFrame(PixelSize(640, 360), geometry).pixelAspect(geometry.crop)).isWithin(1e-3).of(1.0)
        assertThat(viewModel.cropAspectOptions).hasSize(2)
    }

    @Test
    fun `crop handles stop at the minimum size`() {
        val viewModel = viewModel(durationUs = 5_000_000, config = VideoEditorConfig(crop = CropConfig(minWidthPx = 300, minHeightPx = 150)))

        viewModel.selectTool(VideoTool.CROP)
        viewModel.beginCropDrag(CropHandle.BOTTOM_RIGHT)
        viewModel.dragCrop(-0.9, -0.9)
        viewModel.endCropDrag()
        viewModel.applyTool()

        val geometry = ready(viewModel).clip.effects.geometry
        val size = GeometryFrame(PixelSize(640, 360), geometry).cropPixelSize(geometry.crop)
        assertThat(size.width).isAtLeast(299.9)
        assertThat(size.height).isAtLeast(149.9)
    }

    @Test
    fun `a video smaller than the minimum fails with SOURCE_TOO_SMALL`() {
        val viewModel = viewModel(durationUs = 5_000_000, config = VideoEditorConfig(crop = CropConfig(aspects = listOf(CropAspect.Fixed(1, 1)), minWidthPx = 400, minHeightPx = 400)))

        val failed = viewModel.state.value as VideoEditorUiState.LoadFailed
        assertThat(failed.code).isEqualTo(EditorErrorCode.SOURCE_TOO_SMALL)
        viewModel.requestClose()
        assertThat((viewModel.result.value as FrameKitResult.Failure).error.code).isEqualTo(EditorErrorCode.SOURCE_TOO_SMALL)
    }

    @Test
    fun `a session that breaks the crop constraints is not restored`() {
        val savedState = SavedStateHandle()
        val first = viewModel(durationUs = 10_000_000, savedState = savedState, sessions = sessions)
        first.selectTool(VideoTool.SPEED)
        first.selectSpeed(2.0)
        first.applyTool()
        dispatcher.scheduler.advanceUntilIdle()

        val config = VideoEditorConfig(crop = CropConfig(aspects = listOf(CropAspect.Fixed(1, 1))))
        val second = viewModel(durationUs = 10_000_000, config = config, savedState = savedState, sessions = sessions)

        assertThat(ready(second).clip.speed).isEqualTo(1.0)
        assertThat(ready(second).notice).isNull()
    }

    @Test
    fun `crop config is validated against the export size`() {
        fun invalid(config: VideoEditorConfig, export: VideoExportConfig = VideoExportConfig()) =
            !VideoEditorRequest(EditorInput.FileSource(sourceFile.absolutePath), config = config, export = export).validate().isValid

        assertThat(invalid(VideoEditorConfig(crop = CropConfig(circleGuide = true)))).isTrue()
        assertThat(invalid(VideoEditorConfig(crop = CropConfig(aspects = emptyList())))).isTrue()
        assertThat(invalid(VideoEditorConfig(crop = CropConfig(minWidthPx = 1200)), VideoExportConfig(maxShortSide = 1080))).isTrue()
        assertThat(invalid(VideoEditorConfig(crop = CropConfig(listOf(CropAspect.Fixed(1, 1)), circleGuide = true, minWidthPx = 720, minHeightPx = 720)))).isFalse()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `auto adjust brightens a dark frame as one undo step`() {
        val dark = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.rgb(30, 30, 30)) }
        val viewModel = viewModel(durationUs = 5_000_000, frames = VideoFrameSource { _, _, _, _ -> dark.copy(Bitmap.Config.ARGB_8888, false) })

        viewModel.selectTool(VideoTool.ADJUST)
        viewModel.autoAdjust()
        dispatcher.scheduler.advanceUntilIdle()

        val history = ready(viewModel).transaction.history
        assertThat(history.past).hasSize(1)
        assertThat(history.current.timeline.videoClips.single().effects.adjustments.exposure).isGreaterThan(0.0)
    }

    private fun fileUri(name: String): Uri = Uri.fromFile(File(context.cacheDir, "$name.mp4").apply { writeBytes(ByteArray(16)) })

    private fun locationOf(uri: Uri) = com.naury.framekit.android.source.SourceLocation.Content(uri).toString()

    private fun viewModel(
        durationUs: Long,
        config: VideoEditorConfig = VideoEditorConfig(),
        savedState: SavedStateHandle = SavedStateHandle(),
        sessions: EditorSessionStore? = null,
        export: VideoExportConfig = VideoExportConfig(),
        frames: VideoFrameSource = VideoFrameSource { _, _, _, _ -> null },
        project: com.naury.framekit.android.project.EditedProject? = null,
    ): VideoEditorViewModel {
        val registry = SessionSourceRegistry(context)
        val viewModel = VideoEditorViewModel(
            request = VideoEditorRequest(EditorInput.FileSource(sourceFile.absolutePath), config = config, export = export, project = project),
            savedState = savedState,
            registry = registry,
            readSource = { id ->
                VideoSourceInfo(
                    metadata = SourceMetadata(id, MediaType.VIDEO, "video/mp4", PixelSize(640, 360), extraDurations[registry.location(id).toString()] ?: durationUs, hasAudio = true),
                    encodedSize = PixelSize(640, 360),
                    rotationDegrees = 0,
                    videoMimeType = "video/avc",
                    audioMimeType = "audio/mp4a-latm",
                    frameRate = 30f,
                    isHdr = false,
                )
            },
            exporter = { project, _, _, _, exportConfig, onProgress ->
                onProgress(VideoExportProgress.Encoding(50))
                exported += project
                exportConfigs += exportConfig
                EditedMedia(Uri.EMPTY, MediaType.VIDEO, 640, 360, TimelineTimeMapper.durationUs(project.timeline) / 1000, "video/mp4", 1L)
            },
            readAudio = { id -> AudioSourceInfo(SourceMetadata(id, MediaType.AUDIO, "audio/mp4a-latm", PixelSize(0, 0), musicDurationUs, hasAudio = true), "audio/mp4a-latm") },
            describe = { "song.m4a" },
            previewEngineFactory = { engine },
            frames = frames,
            ioDispatcher = dispatcher,
            sessionStore = sessions,
            snapshotDebounceMillis = 0,
            frameGrabber = { _, _ ->
                grabs += 1
                EditedMedia(Uri.parse("content://frame/$grabs"), MediaType.IMAGE, 640, 360, null, "image/jpeg", 1L)
            },
            deleteOutput = { deleted += it },
        )
        dispatcher.scheduler.advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `a saved video project reopens with the same timeline and checks the source`() {
        val first = viewModel(durationUs = 10_000_000, sessions = sessions)
        first.selectTool(VideoTool.TRIM)
        first.beginTrim(TrimEdge.START)
        first.dragTrim(2_000_000)
        first.endTrim()
        first.applyTool()
        first.save()
        dispatcher.scheduler.advanceUntilIdle()
        val project = checkNotNull((first.result.value as FrameKitResult.Success).project)
        assertThat(project.mediaType).isEqualTo(MediaType.VIDEO)

        val reopened = viewModel(durationUs = 10_000_000, sessions = sessions, project = com.naury.framekit.android.project.EditedProject.fromValue(project.value))
        assertThat(ready(reopened).clip.sourceRange).isEqualTo(TimeRangeUs(2_000_000, 10_000_000))
        assertThat(ready(reopened).notice).isNull()

        // 길이가 다르면 다른 영상이다.
        val other = viewModel(durationUs = 12_000_000, sessions = sessions, project = project)
        assertThat((other.state.value as VideoEditorUiState.LoadFailed).code).isEqualTo(EditorErrorCode.INVALID_SOURCE)
    }

    private fun ready(viewModel: VideoEditorViewModel) = viewModel.state.value as VideoEditorUiState.Ready

    private class FakeEngine : VideoPreviewEngine {
        private val _state = MutableStateFlow(VideoPlaybackState())
        override val state: StateFlow<VideoPlaybackState> = _state
        val plans = mutableListOf<VideoRenderPlan>()

        override fun setPlan(plan: VideoRenderPlan, positionUs: Long) {
            plans += plan
            _state.value = _state.value.copy(positionUs = positionUs, planRevision = plan.projectRevision)
        }

        override fun play() {
            _state.value = _state.value.copy(isPlaying = true)
        }

        override fun pause() {
            _state.value = _state.value.copy(isPlaying = false)
        }

        override fun seekTo(positionUs: Long) {
            _state.value = _state.value.copy(positionUs = positionUs)
        }

        override fun setScrubbing(enabled: Boolean) = Unit
        override fun attachSurface(surface: Surface, width: Int, height: Int) = Unit
        override fun detachSurface(surface: Surface) = Unit
        override fun release() = Unit
    }
}
