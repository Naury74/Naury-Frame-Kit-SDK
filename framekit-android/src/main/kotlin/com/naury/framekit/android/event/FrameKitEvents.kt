package com.naury.framekit.android.event

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.naury.framekit.android.result.EditorErrorCode
import com.naury.framekit.android.result.FrameKitResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import java.util.UUID

/** 이벤트를 보낸 편집기. */
public enum class EditorKind { IMAGE, VIDEO, MOTION, AUDIO }

/**
 * 분석용 편집기 이벤트. 사용자 내용(글자·파일 이름·경로·Uri)은 담지 않는다.
 *
 * @property type 이벤트 종류.
 * @property editor 보낸 편집기.
 * @property sessionId 편집기를 한 번 열 때마다 새로 만드는 임의 값. 화면 회전 뒤에도 같다. 같은 실행의 이벤트를 묶는 데 쓴다.
 * @property toolId [Type.TOOL_OPENED]·[Type.TOOL_APPLIED]의 도구 이름(도구 enum 이름의 소문자, 예: `crop`). 그 밖에는 `null`.
 * @property errorCode [Type.EXPORT_FAILED]의 오류 코드. 그 밖에는 `null`.
 * @property durationMs [Type.EXPORT_FINISHED]·[Type.EXPORT_FAILED]·[Type.EXPORT_CANCELLED]에서 저장 시작부터 걸린 시간(밀리초, 0 이상).
 *   그 밖에는 `null`.
 * @property outputCount [Type.EXPORT_FINISHED]의 결과 파일 수(1 이상). 그 밖에는 `null`.
 */
public data class FrameKitEvent(
    val type: Type,
    val editor: EditorKind,
    val sessionId: String,
    val toolId: String? = null,
    val errorCode: EditorErrorCode? = null,
    val durationMs: Long? = null,
    val outputCount: Int? = null,
) {
    /** 이벤트 종류. 새 종류가 더해질 수 있으므로 `when`에는 `else`를 둔다. */
    public enum class Type {
        /** 원본을 열어 편집할 수 있게 됐다. 편집기마다 한 번. */
        EDITOR_OPENED,
        TOOL_OPENED,

        /** 도구를 적용해 닫았다. */
        TOOL_APPLIED,
        EXPORT_STARTED,
        EXPORT_FINISHED,
        EXPORT_FAILED,

        /** 사용자가 저장을 취소해 편집기로 돌아갔다. */
        EXPORT_CANCELLED,

        /** 바꾼 것 없이 닫았다. */
        EDITOR_CANCELLED,

        /** 바꾼 편집을 버리고 닫았다. */
        EDITS_DISCARDED,
    }
}

/** [FrameKitEvents.listener]로 등록하는 받는 쪽. */
public fun interface FrameKitEventListener {
    public fun onEvent(event: FrameKitEvent)
}

/**
 * 앱 전체에 하나인 이벤트 받는 곳. Intent에 콜백을 담을 수 없으므로 프로세스 단위로 등록한다. `Application.onCreate`에서 한 번 정한다.
 *
 * ```
 * FrameKitEvents.listener = FrameKitEventListener { event -> analytics.log(event.type.name, event.toolId) }
 * ```
 */
public object FrameKitEvents {
    /**
     * 주 스레드에서 이벤트 순서대로 부른다. `null`이면 보내지 않는다. 오래 걸리는 일은 다른 스레드로 넘긴다.
     * 받는 쪽이 던진 예외는 로그만 남기고 편집기에 영향을 주지 않는다.
     */
    @Volatile
    public var listener: FrameKitEventListener? = null

    private val main by lazy { Handler(Looper.getMainLooper()) }

    internal fun dispatch(event: FrameKitEvent) {
        val target = listener ?: return
        val call = Runnable {
            try {
                target.onEvent(event)
            } catch (error: RuntimeException) {
                Log.w("FrameKit", "event listener failed: ${error.javaClass.simpleName}")
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) call.run() else main.post(call)
    }
}

/**
 * 편집기 하나의 이벤트를 만든다. FrameKit 내부용 API다.
 *
 * @param sessionId 화면이 다시 만들어져도 같은 값을 쓰도록 편집기가 저장해 둔 값.
 * @param opened 이미 [Type.EDITOR_OPENED][FrameKitEvent.Type.EDITOR_OPENED]를 보냈으면 `true`(프로세스 종료 뒤 복원 등).
 */
public class EditorEventRecorder(
    public val editor: EditorKind,
    public val sessionId: String = newSessionId(),
    opened: Boolean = false,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    /** [editorOpened]를 이미 보냈으면 `true`. 편집기가 저장해 두었다가 [EditorEventRecorder]를 다시 만들 때 넘긴다. */
    public var opened: Boolean = opened
        private set
    private var exportStart: Long? = null

    public fun editorOpened() {
        if (opened) return
        opened = true
        send(FrameKitEvent.Type.EDITOR_OPENED)
    }

    /** [tool]은 도구 enum 값이다. 이름을 소문자로 보낸다. */
    public fun toolOpened(tool: Enum<*>): Unit = send(FrameKitEvent.Type.TOOL_OPENED, toolId = tool.name.lowercase())

    public fun toolApplied(tool: Enum<*>): Unit = send(FrameKitEvent.Type.TOOL_APPLIED, toolId = tool.name.lowercase())

    public fun exportStarted() {
        exportStart = clock()
        send(FrameKitEvent.Type.EXPORT_STARTED)
    }

    public fun exportFinished(outputCount: Int) {
        val elapsed = elapsed() ?: return
        send(FrameKitEvent.Type.EXPORT_FINISHED, durationMs = elapsed, outputCount = outputCount)
    }

    public fun exportFailed(code: EditorErrorCode) {
        val elapsed = elapsed() ?: return
        send(FrameKitEvent.Type.EXPORT_FAILED, errorCode = code, durationMs = elapsed)
    }

    public fun exportCancelled() {
        val elapsed = elapsed() ?: return
        send(FrameKitEvent.Type.EXPORT_CANCELLED, durationMs = elapsed)
    }

    /** 저장하지 않고 닫았다. [dirty]면 바꾼 편집을 버린 것이다. */
    public fun closed(dirty: Boolean): Unit = send(if (dirty) FrameKitEvent.Type.EDITS_DISCARDED else FrameKitEvent.Type.EDITOR_CANCELLED)

    // 시작하지 않은 저장의 끝은 보내지 않는다. 한 저장에 끝 이벤트는 하나다.
    private fun elapsed(): Long? {
        val start = exportStart ?: return null
        exportStart = null
        return (clock() - start).coerceAtLeast(0)
    }

    private fun send(
        type: FrameKitEvent.Type,
        toolId: String? = null,
        errorCode: EditorErrorCode? = null,
        durationMs: Long? = null,
        outputCount: Int? = null,
    ) {
        if (FrameKitEvents.listener == null) return
        FrameKitEvents.dispatch(FrameKitEvent(type, editor, sessionId, toolId, errorCode, durationMs, outputCount))
    }

    public companion object {
        public fun newSessionId(): String = UUID.randomUUID().toString()
    }
}

/**
 * 편집기 화면 상태에서 이벤트에 필요한 것만 뽑은 값. FrameKit 내부용 API다.
 *
 * @property ready 원본을 열어 편집할 수 있는 상태.
 * @property tool 열린 도구. 없으면 `null`.
 * @property content 확정된 편집 내용. 도구를 닫을 때 열 때와 다르면 적용한 것으로 본다.
 * @property exporting 저장 중.
 * @property exportError 저장이 실패해 보이는 오류.
 * @property dirty 닫으면 버려지는 편집이 있다.
 */
public data class EditorEventState(
    val ready: Boolean,
    val tool: Enum<*>? = null,
    val content: Any? = null,
    val exporting: Boolean = false,
    val exportError: EditorErrorCode? = null,
    val dirty: Boolean = false,
)

/**
 * [states]와 [result]의 변화로 이벤트를 보낸다. 편집기 ViewModel이 한 번 부른다. FrameKit 내부용 API다.
 *
 * 성공 결과는 [EditorEventRecorder.exportFinished], 취소 결과는 마지막 상태의 [EditorEventState.dirty]에 따라 닫기 이벤트가 된다.
 */
public fun EditorEventRecorder.track(
    scope: CoroutineScope,
    states: Flow<EditorEventState>,
    result: StateFlow<FrameKitResult?>,
): Job = scope.launch {
    var last: EditorEventState? = null
    var toolEntry: Any? = null
    val events = merge(
        states.map { EventInput.State(it) },
        result.filterNotNull().map { EventInput.Result(it) },
    )
    events.collect { input ->
        when (input) {
            is EventInput.State -> {
                val state = input.state
                val previous = last
                if (state.ready) editorOpened()
                if (previous?.tool != state.tool) {
                    previous?.tool?.let { closedTool -> if (state.content != toolEntry) toolApplied(closedTool) }
                    state.tool?.let { toolOpened(it) }
                    toolEntry = state.content
                }
                val wasExporting = previous?.exporting == true
                if (!wasExporting && state.exporting) exportStarted()
                if (state.exportError != null && previous?.exportError == null) exportFailed(state.exportError)
                // 결과 없이 저장 상태가 사라지면 사용자가 저장을 취소한 것이다.
                if (wasExporting && !state.exporting && state.exportError == null && result.value == null) exportCancelled()
                last = state
            }
            is EventInput.Result -> when (val value = input.result) {
                is FrameKitResult.Success -> exportFinished(value.outputs.size)
                FrameKitResult.Cancelled -> closed(last?.dirty == true)
                is FrameKitResult.Failure -> Unit
            }
        }
    }
}

private sealed interface EventInput {
    data class State(val state: EditorEventState) : EventInput
    data class Result(val result: FrameKitResult) : EventInput
}
