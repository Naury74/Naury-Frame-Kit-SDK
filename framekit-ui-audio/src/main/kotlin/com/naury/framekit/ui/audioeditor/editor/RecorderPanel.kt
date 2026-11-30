package com.naury.framekit.ui.audioeditor.editor

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.naury.framekit.ui.audio.rememberRetainedVoiceRecorder
import com.naury.framekit.ui.audioeditor.R
import com.naury.framekit.ui.audioeditor.contract.RecordMode
import com.naury.framekit.ui.component.ChoiceChips
import com.naury.framekit.ui.design.FrameKitTheme
import com.naury.kinetica.ui.KHoldCancelReason
import com.naury.kinetica.ui.KHoldInterruption
import com.naury.kinetica.ui.KHoldToRecordButton
import com.naury.kinetica.ui.KLiveWaveform
import com.naury.kinetica.ui.KPermissionPrompt
import com.naury.kinetica.ui.KPermissionStatus
import com.naury.kinetica.ui.KRecordButton
import com.naury.kinetica.ui.rememberKHoldToRecordState
import kotlinx.coroutines.delay
import java.io.File
import java.util.Locale
import com.naury.framekit.ui.R as UiR

/** 녹음기 상태. */
private enum class RecState { IDLE, RECORDING, PAUSED, HOLDING }

/**
 * 녹음 화면. 큰 시간 표시, 소리에 맞춰 흐르는 파형, 녹음 버튼으로 이뤄진다.
 *
 * - 탭: 눌러서 시작, 녹음 중에는 버리기·잠시 멈춤/이어 녹음, 가운데 버튼을 다시 누르면 마친다.
 * - 누르고 말하기: 누르는 동안만 녹음하고 떼면 끝난다. 위로 밀면 손을 떼도 계속 녹음하고(고정), 시작 쪽으로 밀면 취소한다.
 * - 마이크 권한을 거절했으면 권한 안내를 둔다.
 *
 * @param compact 시트 안에 넣을 때 `true`(조금 작게). 창 높이가 낮으면(가로 화면 등) 시간·파형과 버튼을 나란히 둔다.
 * @param onRecorded 녹음을 마친 파일.
 * @param onTooShort 너무 짧아 버렸을 때.
 * @param onActiveChange 녹음 중(잠시 멈춤 포함)이 되거나 끝날 때.
 */
@Composable
internal fun RecorderPanel(
    mode: RecordMode,
    maxRecordingMs: Long,
    compact: Boolean,
    onRecorded: (File) -> Unit,
    onTooShort: () -> Unit,
    modifier: Modifier = Modifier,
    onActiveChange: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val colors = FrameKitTheme.colors
    val recorder = rememberRetainedVoiceRecorder("framekit_recorder_panel")
    // 화면이 다시 만들어지면 이어지던 녹음을 잠근 녹음으로 보여 준다(누르고 있던 손가락은 이미 떨어졌다).
    var state by remember {
        mutableStateOf(
            when {
                !recorder.isRecording -> RecState.IDLE
                recorder.isPaused -> RecState.PAUSED
                else -> RecState.RECORDING
            },
        )
    }
    var activeMode by remember { mutableStateOf(if (mode == RecordMode.HOLD) RecordMode.HOLD else RecordMode.TAP) }
    var elapsed by remember { mutableLongStateOf(0L) }
    var error by remember { mutableStateOf<Int?>(null) }
    var level by remember { mutableFloatStateOf(0f) }
    // 새 녹음마다 파형을 비운다.
    var take by remember { mutableIntStateOf(0) }
    val hold = rememberKHoldToRecordState()
    val short = compact && LocalConfiguration.current.screenHeightDp < SHORT_SCREEN_DP
    val recorded by rememberUpdatedState(onRecorded)
    val tooShort by rememberUpdatedState(onTooShort)
    val activeChange by rememberUpdatedState(onActiveChange)

    fun hasPermission() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    // 권한 창에서 거절 결과를 받았을 때만 true로 둔다.
    var denied by rememberSaveable { mutableStateOf(false) }
    // 설정에서 권한을 바꾸고 돌아오면 다시 확인한다.
    var permissionCheck by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { permissionCheck++ }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied = !granted
        permissionCheck++
    }
    val permissionStatus = remember(denied, permissionCheck) {
        KPermissionStatus.of(
            granted = hasPermission(),
            requestedBefore = denied,
            // 다시 묻지 않게 거부됐으면 시스템이 창을 띄우지 않으므로 설정으로 보낸다.
            shouldShowRationale = activity == null || ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO),
        )
    }

    fun start(next: RecState): Boolean {
        if (!hasPermission()) {
            permission.launch(Manifest.permission.RECORD_AUDIO)
            return false
        }
        return try {
            recorder.start()
            level = 0f
            take++
            error = null
            state = next
            true
        } catch (_: Exception) {
            error = R.string.framekit_audio_mic_failed
            false
        }
    }

    fun finish() {
        // 최대 길이로 이미 마친 뒤 손을 떼도 다시 마치지 않는다.
        if (state == RecState.IDLE) return
        val file = recorder.stop()
        state = RecState.IDLE
        elapsed = 0
        // 누르던 중에 끝났으면(최대 길이, 화면 가려짐) 버튼도 처음 상태로 돌린다.
        hold.cancel()
        if (file != null) recorded(file) else tooShort()
    }

    fun discard() {
        recorder.cancel()
        state = RecState.IDLE
        elapsed = 0
        level = 0f
        take++
    }

    LaunchedEffect(state) {
        activeChange(state != RecState.IDLE)
        while (state == RecState.RECORDING || state == RecState.HOLDING || state == RecState.PAUSED) {
            elapsed = recorder.elapsedMs
            level = if (state == RecState.PAUSED) 0f else recorder.level()
            if (elapsed >= maxRecordingMs) {
                finish()
                break
            }
            delay(TICK_MS)
        }
    }

    // 백그라운드에서는 마이크가 무음으로 들어오므로, 화면이 가려지면 이어 녹음할 수 있게 멈추거나 누르던 녹음을 마친다.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (activity?.isChangingConfigurations == true) return@LifecycleEventEffect
        when (state) {
            RecState.RECORDING -> {
                recorder.pause()
                state = RecState.PAUSED
            }
            RecState.HOLDING -> finish()
            else -> Unit
        }
    }

    // 거절한 뒤에는 녹음 화면 대신 권한 안내를 둔다. 처음에는 녹음 버튼을 누를 때 권한을 묻는다.
    if (state == RecState.IDLE && (permissionStatus == KPermissionStatus.Denied || permissionStatus == KPermissionStatus.PermanentlyDenied)) {
        KPermissionPrompt(
            status = permissionStatus,
            onRequest = { permission.launch(Manifest.permission.RECORD_AUDIO) },
            modifier = modifier.fillMaxWidth(),
            title = stringResource(R.string.framekit_audio_permission_title),
            message = stringResource(
                if (permissionStatus == KPermissionStatus.PermanentlyDenied) R.string.framekit_audio_permission else R.string.framekit_audio_permission_denied,
            ),
            settingsLabel = stringResource(R.string.framekit_audio_open_settings),
        )
        return
    }

    val info: @Composable ColumnScope.() -> Unit = {
        Text(
            formatClock(elapsed),
            color = if (state == RecState.IDLE) colors.foregroundMuted else colors.foreground,
            style = if (compact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.displayMedium,
            fontWeight = FontWeight.Light,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Text(
            stringResource(
                when {
                    error != null -> error!!
                    state == RecState.PAUSED -> R.string.framekit_audio_paused
                    state == RecState.RECORDING || state == RecState.HOLDING -> R.string.framekit_audio_recording
                    activeMode == RecordMode.HOLD -> R.string.framekit_audio_hold_hint
                    else -> R.string.framekit_audio_tap_hint
                },
            ),
            color = if (error != null) colors.error else colors.foregroundMuted,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
        )
        val waveHeight = when {
            short -> 40.dp
            compact -> 64.dp
            else -> 120.dp
        }
        val recording = state == RecState.RECORDING || state == RecState.HOLDING
        key(take) {
            KLiveWaveform(
                level = { level },
                modifier = Modifier.fillMaxWidth().height(waveHeight).padding(vertical = if (short) 8.dp else 12.dp),
                active = recording,
                color = if (recording) RECORD_RED else colors.foregroundMuted.copy(alpha = 0.4f),
                barGap = 2.5.dp,
                sampleIntervalMs = TICK_MS,
            )
        }
        if (mode == RecordMode.BOTH && state == RecState.IDLE) {
            ChoiceChips(
                options = listOf(RecordMode.TAP, RecordMode.HOLD),
                selected = activeMode,
                label = { stringResource(if (it == RecordMode.TAP) R.string.framekit_audio_mode_tap else R.string.framekit_audio_mode_hold) },
                onSelect = { activeMode = it },
            )
            Spacer(Modifier.height(if (short) 0.dp else 8.dp))
        }
    }
    val recordLabel = stringResource(R.string.framekit_audio_record)
    val controls: @Composable BoxScope.() -> Unit = {
        when {
            // 잠근 녹음도 여기로 온다. 가운데 버튼을 다시 누르면 마친다.
            state == RecState.RECORDING || state == RecState.PAUSED -> Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SideButton(rememberVectorPainter(Icons.Filled.Delete), stringResource(R.string.framekit_audio_discard), colors.foregroundMuted) { discard() }
                KRecordButton(
                    recording = true,
                    onRecordingChange = { finish() },
                    modifier = Modifier.size(RECORD_SIZE),
                    level = { if (state == RecState.RECORDING) level else 0f },
                    label = recordLabel,
                    color = RECORD_RED,
                )
                SideButton(
                    painterResource(if (state == RecState.PAUSED) UiR.drawable.framekit_ic_mic else UiR.drawable.framekit_ic_pause),
                    stringResource(if (state == RecState.PAUSED) R.string.framekit_audio_resume else R.string.framekit_audio_pause),
                    colors.foreground,
                ) {
                    if (state == RecState.PAUSED) {
                        recorder.resume()
                        state = RecState.RECORDING
                    } else {
                        recorder.pause()
                        state = RecState.PAUSED
                    }
                }
            }
            activeMode == RecordMode.HOLD -> KHoldToRecordButton(
                // 권한이 없거나 마이크를 열지 못하면 false를 돌려 버튼이 녹음 단계로 들어가지 않게 한다.
                onStart = { start(RecState.HOLDING) },
                onSend = { finish() },
                modifier = Modifier.size(HOLD_SIZE),
                onLock = { state = RecState.RECORDING },
                onCancel = { reason ->
                    // 회전 중에는 녹음기를 살려 두고, 잠근 뒤 버튼이 빠질 때도 불리므로 누르던 녹음일 때만 버린다.
                    if (state == RecState.HOLDING && reason != KHoldCancelReason.ConfigurationChange) discard()
                },
                // 시스템 제스처나 스크롤이 손가락을 가져가면 버리지 않고 그때까지 녹음한 것을 보낸다.
                interruption = KHoldInterruption.Send,
                level = { level },
                state = hold,
                label = stringResource(R.string.framekit_audio_mode_hold),
                accent = RECORD_RED,
            )
            else -> KRecordButton(
                recording = false,
                onRecordingChange = { if (it) start(RecState.RECORDING) },
                modifier = Modifier.size(RECORD_SIZE),
                label = recordLabel,
                color = RECORD_RED,
            )
        }
    }
    if (short) {
        // 낮은 창에서는 시트가 화면 높이를 넘지 않도록 시간·파형과 버튼을 나란히 둔다.
        Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, content = info)
            Box(Modifier.weight(1f).height(120.dp), contentAlignment = Alignment.Center, content = controls)
        }
    } else {
        Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            info()
            Box(Modifier.fillMaxWidth().height(if (compact) 128.dp else 168.dp), contentAlignment = Alignment.Center, content = controls)
        }
    }
}

@Composable
private fun SideButton(icon: Painter, label: String, tint: Color, onClick: () -> Unit) {
    Column(
        Modifier.semantics { role = Role.Button }.clickable(onClick = onClick).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(52.dp).background(FrameKitTheme.colors.raised, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        }
        Text(label, color = FrameKitTheme.colors.foregroundMuted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp))
    }
}

/** `m:ss.d`. */
internal fun formatClock(ms: Long): String {
    val tenths = ms.coerceAtLeast(0) / 100
    return String.format(Locale.ROOT, "%d:%02d.%d", tenths / 600, tenths / 10 % 60, tenths % 10)
}

private val RECORD_RED = Color(0xFFFF4D5E)
private val RECORD_SIZE = 76.dp
private val HOLD_SIZE = 80.dp
private const val TICK_MS = 50L
private const val SHORT_SCREEN_DP = 500
