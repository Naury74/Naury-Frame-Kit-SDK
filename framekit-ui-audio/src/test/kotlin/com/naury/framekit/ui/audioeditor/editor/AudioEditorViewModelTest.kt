package com.naury.framekit.ui.audioeditor.editor

import android.app.Application
import androidx.core.content.FileProvider
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.naury.framekit.android.input.EditorInput
import com.naury.framekit.android.input.MediaKind
import com.naury.framekit.android.output.AppFileOutputStore
import com.naury.framekit.android.result.EditorErrorCode
import com.naury.framekit.android.result.FrameKitResult
import com.naury.framekit.android.source.SessionSourceRegistry
import com.naury.framekit.core.model.MediaType
import com.naury.framekit.core.video.AudioRole
import com.naury.framekit.ui.audioeditor.contract.AudioEditorConfig
import com.naury.framekit.ui.audioeditor.contract.AudioEditorRequest
import com.naury.framekit.ui.audioeditor.contract.AudioTool
import com.naury.framekit.video.audio.Waveform
import com.naury.framekit.video.media3.AudioMixTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AudioEditorViewModelTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val dispatcher = StandardTestDispatcher()
    private var freeBytes = Long.MAX_VALUE
    private val store = AppFileOutputStore(context, availableBytes = { freeBytes })
    private val mixed = mutableListOf<Pair<Long, List<AudioMixTrack>>>()

    // 파일 이름별 길이(µs). 없는 이름은 열 수 없는 파일이다.
    private val durations = mutableMapOf<String, Long>()

    // 파일 이름별 파형. 없으면 읽지 못한 것이다.
    private val waveforms = mutableMapOf<String, Waveform>()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        // FileProvider는 경로 규칙을 정적으로 캐시하는데, Robolectric은 테스트마다 데이터 폴더가 달라 이전 경로가 남는다.
        FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.let { (it.get(null) as MutableMap<*, *>).clear() }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `files open joined on the voice lane`() {
        val viewModel = viewModel(EditorInput.Multiple(listOf(file("a.m4a", 2_000_000), file("b.m4a", 3_000_000))))

        val project = ready(viewModel).project
        assertThat(project.mainClips).hasSize(2)
        assertThat(project.durationUs).isEqualTo(5_000_000)
        assertThat(project.clips.all { it.role == AudioRole.VOICE }).isTrue()
    }

    @Test
    fun `unreadable file fails to load`() {
        val viewModel = viewModel(EditorInput.FileSource(File(context.cacheDir, "broken.m4a").apply { writeBytes(ByteArray(4)) }.absolutePath))

        assertThat(viewModel.state.value).isInstanceOf(AudioEditorUiState.LoadFailed::class.java)
    }

    @Test
    fun `capture starts on the recorder and a recording opens the editor`() {
        val viewModel = viewModel(EditorInput.Capture(MediaKind.AUDIO))
        assertThat(viewModel.state.value).isEqualTo(AudioEditorUiState.Recording)

        viewModel.onRecorded(fileOf("rec.m4a", 4_000_000))
        dispatcher.scheduler.advanceUntilIdle()

        assertThat(ready(viewModel).project.durationUs).isEqualTo(4_000_000)
    }

    @Test
    fun `closing right after recording asks before discarding it`() {
        val viewModel = viewModel(EditorInput.Capture(MediaKind.AUDIO))
        viewModel.onRecorded(fileOf("rec.m4a", 4_000_000))
        dispatcher.scheduler.advanceUntilIdle()

        viewModel.requestClose()
        assertThat(ready(viewModel).showDiscardDialog).isTrue()
        assertThat(viewModel.result.value).isNull()
    }

    @Test
    fun `recorder only mode returns the recording without editing`() {
        val viewModel = viewModel(EditorInput.Capture(MediaKind.AUDIO), AudioEditorConfig(editAfterRecording = false))

        viewModel.onRecorded(fileOf("rec.m4a", 4_000_000))
        dispatcher.scheduler.advanceUntilIdle()

        val result = viewModel.result.value as FrameKitResult.Success
        assertThat(result.output.mediaType).isEqualTo(MediaType.AUDIO)
        assertThat(mixed).isEmpty()
    }

    @Test
    fun `insert recording pushes the rest back while overlay keeps the length`() {
        val viewModel = viewModel(file("a.m4a", 4_000_000))
        viewModel.seekTo(1_000_000)

        viewModel.openRecordSheet(RecordTarget.INSERT)
        viewModel.onRecorded(fileOf("rec1.m4a", 2_000_000))
        dispatcher.scheduler.advanceUntilIdle()
        assertThat(ready(viewModel).project.durationUs).isEqualTo(6_000_000)
        assertThat(ready(viewModel).project.mainClips).hasSize(3)
        // 끼워 넣은 소리 끝으로 재생 위치가 옮겨 간다.
        assertThat(ready(viewModel).positionUs).isEqualTo(3_000_000)

        viewModel.openRecordSheet(RecordTarget.OVERLAY)
        viewModel.onRecorded(fileOf("rec2.m4a", 1_000_000))
        dispatcher.scheduler.advanceUntilIdle()
        val project = ready(viewModel).project
        assertThat(project.durationUs).isEqualTo(6_000_000)
        assertThat(project.clips.count { it.role == AudioRole.MUSIC }).isEqualTo(1)
        assertThat(ready(viewModel).transaction.history.past).hasSize(2)
    }

    @Test
    fun `split then delete closes the gap and undo restores it`() {
        val viewModel = viewModel(file("a.m4a", 4_000_000))
        viewModel.seekTo(1_000_000)
        viewModel.splitAtPlayhead()
        assertThat(ready(viewModel).project.mainClips).hasSize(2)

        viewModel.deleteSelected()
        assertThat(ready(viewModel).project.durationUs).isEqualTo(1_000_000)

        viewModel.undo()
        assertThat(ready(viewModel).project.durationUs).isEqualTo(4_000_000)
    }

    @Test
    fun `split at an edge shows a notice instead of a change`() {
        val viewModel = viewModel(file("a.m4a", 4_000_000))
        viewModel.seekTo(0)

        viewModel.splitAtPlayhead()

        assertThat(ready(viewModel).notice).isEqualTo(AudioNotice.SPLIT_UNAVAILABLE)
        assertThat(ready(viewModel).transaction.history.past).isEmpty()
    }

    @Test
    fun `cut range and keep range change the length`() {
        val viewModel = viewModel(file("a.m4a", 10_000_000))
        viewModel.seekTo(2_000_000)
        viewModel.beginRange()
        viewModel.moveRangeEdge(start = false, timeUs = 6_000_000)
        viewModel.deleteRange()
        assertThat(ready(viewModel).project.durationUs).isEqualTo(6_000_000)

        viewModel.seekTo(1_000_000)
        viewModel.beginRange()
        viewModel.moveRangeEdge(start = false, timeUs = 3_000_000)
        viewModel.keepRange()
        assertThat(ready(viewModel).project.durationUs).isEqualTo(2_000_000)
    }

    @Test
    fun `volume drag is one undo step`() {
        val viewModel = viewModel(file("a.m4a", 4_000_000))
        viewModel.selectClipAtPlayhead()

        listOf(80f, 50f, 150f).forEach(viewModel::changeSelectedVolume)
        viewModel.finishGesture()

        assertThat(ready(viewModel).transaction.history.past).hasSize(1)
        assertThat(ready(viewModel).project.clips.single().volume).isEqualTo(1.5)
    }

    @Test
    fun `trimming the voice lane end keeps it gapless`() {
        val viewModel = viewModel(EditorInput.Multiple(listOf(file("a.m4a", 2_000_000), file("b.m4a", 3_000_000))))
        val first = ready(viewModel).project.mainClips.first()

        assertThat(viewModel.beginDrag(first.id, DragKind.MOVE)).isFalse()
        assertThat(viewModel.beginDrag(first.id, DragKind.END)).isTrue()
        viewModel.dragBy(-1_000_000)
        viewModel.endDrag()

        val project = ready(viewModel).project
        assertThat(project.durationUs).isEqualTo(4_000_000)
        assertThat(project.rangeOf(project.mainClips[1]).startUs).isEqualTo(1_000_000)
    }

    @Test
    fun `save mixes every clip and returns audio`() {
        val viewModel = viewModel(EditorInput.Multiple(listOf(file("a.m4a", 2_000_000), file("b.m4a", 3_000_000))))

        viewModel.save()
        dispatcher.scheduler.advanceUntilIdle()

        val (duration, tracks) = mixed.single()
        assertThat(duration).isEqualTo(5_000_000)
        assertThat(tracks).hasSize(2)
        val media = (viewModel.result.value as FrameKitResult.Success).output
        assertThat(media.mediaType).isEqualTo(MediaType.AUDIO)
        assertThat(media.mimeType).isEqualTo("audio/mp4")
    }

    @Test
    fun `edits survive process death`() {
        val savedState = SavedStateHandle()
        val first = viewModel(file("a.m4a", 4_000_000), savedState = savedState)
        first.seekTo(1_000_000)
        first.splitAtPlayhead()
        dispatcher.scheduler.advanceUntilIdle()

        val restored = viewModel(file("a.m4a", 4_000_000), savedState = SavedStateHandle(savedState.keys().associateWith { savedState.get<Any>(it) }))

        assertThat(ready(restored).project.mainClips).hasSize(2)
        assertThat(ready(restored).notice).isEqualTo(AudioNotice.RESTORED)
    }

    @Test
    fun `back closes the selection before asking to discard`() {
        val viewModel = viewModel(file("a.m4a", 4_000_000))
        viewModel.seekTo(1_000_000)
        viewModel.splitAtPlayhead()

        viewModel.onBack()
        assertThat(ready(viewModel).selectedClipId).isNull()
        viewModel.onBack()
        assertThat(ready(viewModel).showDiscardDialog).isTrue()
        assertThat(viewModel.result.value).isNull()
    }

    @Test
    fun `closing after a failed open returns the real error`() {
        val viewModel = viewModel(EditorInput.FileSource(File(context.cacheDir, "missing.m4a").absolutePath))
        assertThat((viewModel.state.value as AudioEditorUiState.LoadFailed).code).isEqualTo(EditorErrorCode.SOURCE_UNAVAILABLE)

        viewModel.requestClose()
        assertThat((viewModel.result.value as FrameKitResult.Failure).error.code).isEqualTo(EditorErrorCode.SOURCE_UNAVAILABLE)
    }

    @Test
    fun `a file without readable audio is an unsupported format`() {
        val viewModel = viewModel(EditorInput.FileSource(File(context.cacheDir, "noise.bin").apply { writeBytes(ByteArray(4)) }.absolutePath))
        assertThat((viewModel.state.value as AudioEditorUiState.LoadFailed).code).isEqualTo(EditorErrorCode.UNSUPPORTED_FORMAT)
    }

    @Test
    fun `without the microphone permission declared recording is hidden and capture fails`() {
        val editing = viewModel(file("a.m4a", 2_000_000), recordBlocked = EditorErrorCode.PERMISSION_DENIED)
        assertThat(editing.hasTool(AudioTool.RECORD)).isFalse()
        editing.openRecordSheet(RecordTarget.OVERLAY)
        assertThat(ready(editing).recordSheet).isNull()

        val capture = viewModel(EditorInput.Capture(MediaKind.AUDIO), recordBlocked = EditorErrorCode.PERMISSION_DENIED)
        assertThat((capture.result.value as FrameKitResult.Failure).error.code).isEqualTo(EditorErrorCode.PERMISSION_DENIED)
    }

    @Test
    fun `a recording that could not be returned is kept for retry`() {
        val viewModel = viewModel(EditorInput.Capture(MediaKind.AUDIO), AudioEditorConfig(editAfterRecording = false))
        freeBytes = 1024
        val recording = fileOf("rec.m4a", 4_000_000)
        viewModel.onRecorded(recording)
        dispatcher.scheduler.advanceUntilIdle()

        assertThat(viewModel.recordingFailure.value).isEqualTo(EditorErrorCode.INSUFFICIENT_STORAGE)
        assertThat(viewModel.result.value).isNull()
        assertThat(recording.exists()).isTrue()

        freeBytes = Long.MAX_VALUE
        viewModel.retryRecordingDelivery()
        dispatcher.scheduler.advanceUntilIdle()
        assertThat(viewModel.result.value).isInstanceOf(FrameKitResult.Success::class.java)
        assertThat(recording.exists()).isFalse()
    }

    @Test
    fun `closing the sheet recorder with an undelivered recording discards it once`() {
        val config = AudioEditorConfig(editAfterRecording = false, recorderPresentation = com.naury.framekit.ui.audioeditor.contract.RecorderPresentation.SHEET)
        val viewModel = viewModel(EditorInput.Capture(MediaKind.AUDIO), config)
        assertThat(viewModel.hasPendingRecording()).isFalse()
        freeBytes = 1024
        val recording = fileOf("rec.m4a", 4_000_000)
        viewModel.onRecorded(recording)
        dispatcher.scheduler.advanceUntilIdle()
        assertThat(viewModel.hasPendingRecording()).isTrue()

        viewModel.cancelRecording()
        viewModel.cancelRecording()
        dispatcher.scheduler.advanceUntilIdle()
        assertThat(viewModel.result.value).isEqualTo(FrameKitResult.Cancelled)
        assertThat(recording.exists()).isFalse()
        assertThat(viewModel.hasPendingRecording()).isFalse()
    }

    @Test
    fun `saving without enough space fails with INSUFFICIENT_STORAGE`() {
        val viewModel = viewModel(file("a.m4a", 2_000_000))
        freeBytes = 1024
        viewModel.save()
        dispatcher.scheduler.advanceUntilIdle()
        assertThat((ready(viewModel).export as AudioExportUiState.Failed).code).isEqualTo(EditorErrorCode.INSUFFICIENT_STORAGE)
        assertThat(mixed).isEmpty()
    }

    @Test
    fun `matching all volumes and trimming silence are single undoable steps`() {
        // a: 고르게 작은 소리(0.05), b: 0~1초 말, 1~3초 조용, 3~4초 말.
        waveforms["a.m4a"] = Waveform(FloatArray(100) { 0.05f }, 20_000)
        waveforms["b.m4a"] = Waveform(FloatArray(200) { if (it < 50 || it >= 150) 0.3f else 0.001f }, 20_000)
        val viewModel = viewModel(EditorInput.Multiple(listOf(file("a.m4a", 2_000_000), file("b.m4a", 4_000_000))))
        dispatcher.scheduler.advanceUntilIdle()

        viewModel.matchAllLoudness()
        val matched = ready(viewModel)
        assertThat(matched.project.mainClips.map { it.volume }).containsExactly(2.0, 0.67).inOrder()
        assertThat(matched.notice).isEqualTo(AudioNotice.LOUDNESS_MATCHED)
        assertThat(matched.transaction.history.past).hasSize(1)

        val silences = checkNotNull(viewModel.silences(matched.project))
        assertThat(silences).hasSize(1)
        viewModel.trimSilences()
        val trimmed = ready(viewModel)
        assertThat(trimmed.project.durationUs).isEqualTo(6_000_000 - 1_700_000)
        assertThat(trimmed.notice).isEqualTo(AudioNotice.SILENCE_TRIMMED)
        assertThat(trimmed.noticeUs).isEqualTo(1_700_000)

        viewModel.undo()
        assertThat(ready(viewModel).project.durationUs).isEqualTo(6_000_000)
        viewModel.undo()
        assertThat(ready(viewModel).project.mainClips.map { it.volume }).containsExactly(1.0, 1.0)
    }

    @Test
    fun `matching without a waveform only shows a notice`() {
        val viewModel = viewModel(file("a.m4a", 2_000_000))
        viewModel.selectClip(ready(viewModel).project.mainClips.first().id)
        viewModel.matchSelectedLoudness()
        assertThat(ready(viewModel).notice).isEqualTo(AudioNotice.LOUDNESS_UNAVAILABLE)
        assertThat(ready(viewModel).transaction.history.past).isEmpty()
        assertThat(viewModel.silences(ready(viewModel).project)).isNull()
    }

    @Test
    fun `redo without undo is rejected`() {
        assertThat(AudioEditorConfig(allowUndo = false).validate()).isInstanceOf(com.naury.framekit.core.validation.ValidationResult.Invalid::class.java)
    }

    private fun fileOf(name: String, durationUs: Long): File {
        durations[name] = durationUs
        return File(context.cacheDir, name).apply { writeBytes(ByteArray(16)) }
    }

    private fun file(name: String, durationUs: Long) = EditorInput.FileSource(fileOf(name, durationUs).absolutePath)

    private fun ready(viewModel: AudioEditorViewModel): AudioEditorUiState.Ready {
        dispatcher.scheduler.advanceUntilIdle()
        return viewModel.state.value as AudioEditorUiState.Ready
    }

    private fun viewModel(
        input: EditorInput,
        config: AudioEditorConfig = AudioEditorConfig(),
        savedState: SavedStateHandle = SavedStateHandle(),
        recordBlocked: EditorErrorCode? = null,
    ): AudioEditorViewModel {
        val viewModel = AudioEditorViewModel(
            request = AudioEditorRequest(input, config = config),
            savedState = savedState,
            registry = SessionSourceRegistry(context),
            outputStore = store,
            ioDispatcher = dispatcher,
            describe = { source ->
                val name = (source as? EditorInput.FileSource)?.let { File(it.absolutePath).name }
                durations[name]?.let { AudioSource(name, it) }
            },
            mixer = { duration, tracks, output, _, onProgress ->
                onProgress(0.5f)
                output.writeBytes(ByteArray(8))
                mixed += duration to tracks
            },
            recordBlocked = recordBlocked,
            waveformLoader = { uri -> waveforms[uri.lastPathSegment] },
        )
        dispatcher.scheduler.advanceUntilIdle()
        return viewModel
    }
}
