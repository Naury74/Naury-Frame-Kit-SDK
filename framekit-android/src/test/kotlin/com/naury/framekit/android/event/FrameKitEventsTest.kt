package com.naury.framekit.android.event

import com.google.common.truth.Truth.assertThat
import com.naury.framekit.android.result.EditedMedia
import com.naury.framekit.android.result.EditorErrorCode
import com.naury.framekit.android.result.FrameKitResult
import com.naury.framekit.core.model.MediaType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class FrameKitEventsTest {

    private enum class Tool { CROP, FILTER }

    private val received = mutableListOf<FrameKitEvent>()

    @After
    fun tearDown() {
        FrameKitEvents.listener = null
    }

    @Test
    fun `state changes become open, tool, export and close events`() = runTest(UnconfinedTestDispatcher()) {
        FrameKitEvents.listener = FrameKitEventListener { received += it }
        var now = 1_000L
        val recorder = EditorEventRecorder(EditorKind.IMAGE, "s1", clock = { now })
        val states = MutableStateFlow(EditorEventState(ready = false))
        val result = MutableStateFlow<FrameKitResult?>(null)
        val job = recorder.track(backgroundScope, states, result)

        states.value = EditorEventState(ready = true, content = 0)
        states.value = EditorEventState(ready = true, tool = Tool.CROP, content = 0)
        states.value = EditorEventState(ready = true, content = 1, dirty = true)
        // 바꾼 것 없이 닫은 도구는 적용 이벤트가 없다.
        states.value = EditorEventState(ready = true, tool = Tool.FILTER, content = 1, dirty = true)
        states.value = EditorEventState(ready = true, content = 1, dirty = true)
        states.value = EditorEventState(ready = true, content = 1, exporting = true, dirty = true)
        now += 250
        states.value = EditorEventState(ready = true, content = 1, exportError = EditorErrorCode.ENCODE_FAILED, dirty = true)
        states.value = EditorEventState(ready = true, content = 1, dirty = true)
        states.value = EditorEventState(ready = true, content = 1, exporting = true, dirty = true)
        now += 100
        states.value = EditorEventState(ready = true, content = 1, dirty = true)
        result.value = FrameKitResult.Cancelled

        assertThat(received.map { it.type }).containsExactly(
            FrameKitEvent.Type.EDITOR_OPENED,
            FrameKitEvent.Type.TOOL_OPENED,
            FrameKitEvent.Type.TOOL_APPLIED,
            FrameKitEvent.Type.TOOL_OPENED,
            FrameKitEvent.Type.EXPORT_STARTED,
            FrameKitEvent.Type.EXPORT_FAILED,
            FrameKitEvent.Type.EXPORT_STARTED,
            FrameKitEvent.Type.EXPORT_CANCELLED,
            FrameKitEvent.Type.EDITS_DISCARDED,
        ).inOrder()
        assertThat(received.map { it.toolId }.filterNotNull()).containsExactly("crop", "crop", "filter").inOrder()
        val failed = received.single { it.type == FrameKitEvent.Type.EXPORT_FAILED }
        assertThat(failed.errorCode).isEqualTo(EditorErrorCode.ENCODE_FAILED)
        assertThat(failed.durationMs).isEqualTo(250)
        assertThat(received.single { it.type == FrameKitEvent.Type.EXPORT_CANCELLED }.durationMs).isEqualTo(100)
        assertThat(received.map { it.sessionId }.toSet()).containsExactly("s1")
        job.cancel()
    }

    @Test
    fun `a successful export reports its output count and a restored editor does not reopen`() = runTest(UnconfinedTestDispatcher()) {
        FrameKitEvents.listener = FrameKitEventListener { received += it }
        val recorder = EditorEventRecorder(EditorKind.VIDEO, "s2", opened = true, clock = { 0L })
        val states = MutableStateFlow(EditorEventState(ready = true))
        val result = MutableStateFlow<FrameKitResult?>(null)
        recorder.track(backgroundScope, states, result)

        states.value = EditorEventState(ready = true, exporting = true)
        val media = EditedMedia(android.net.Uri.parse("content://x/1"), MediaType.VIDEO, 2, 2, 1, "video/mp4", 1)
        result.value = FrameKitResult.Success(media, listOf(media, media))

        assertThat(received.map { it.type }).containsExactly(FrameKitEvent.Type.EXPORT_STARTED, FrameKitEvent.Type.EXPORT_FINISHED).inOrder()
        assertThat(received.last().outputCount).isEqualTo(2)
        assertThat(received.all { it.editor == EditorKind.VIDEO }).isTrue()
    }

    @Test
    fun `a throwing listener does not break the editor and no listener sends nothing`() {
        val recorder = EditorEventRecorder(EditorKind.AUDIO, "s3")
        recorder.editorOpened()
        FrameKitEvents.listener = FrameKitEventListener { throw IllegalStateException("host bug") }
        recorder.closed(dirty = false)
    }
}
