package com.naury.framekit.ui.audioeditor.editor

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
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
import com.naury.kinetica.ui.KButton
import com.naury.kinetica.ui.KLiveWaveform
import com.naury.kinetica.ui.KTone
import com.naury.kinetica.ui.KVariant
import kotlinx.coroutines.delay
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt
import com.naury.framekit.ui.R as UiR

/** 녹음기 상태. */
private enum class RecState { IDLE, RECORDING, PAUSED, HOLDING }

/**
 * 녹음 화면. 큰 시간 표시, 소리에 맞춰 흐르는 파형, 녹음 버튼으로 이뤄진다.
 *
 * - 탭: 눌러서 시작, 녹음 중에는 버리기·잠시 멈춤/이어 녹음·완료.
 * - 누르고 말하기: 누르는 동안만 녹음하고 떼면 끝난다. 위로 밀면 손을 떼도 계속 녹음하고(고정), 왼쪽으로 밀면 취소한다.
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
    val haptics = LocalHapticFeedback.current
    val hapticsOn = FrameKitTheme.config.enableHaptics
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
    val short = compact && LocalConfiguration.current.screenHeightDp < SHORT_SCREEN_DP
    val recorded by rememberUpdatedState(onRecorded)
    val tooShort by rememberUpdatedState(onTooShort)
    val activeChange by rememberUpdatedState(onActiveChange)

    fun hasPermission() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    // 다시 묻지 않게 거부됐으면 시스템이 창을 띄우지 않으므로 설정으로 보낸다.
    var blocked by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        error = if (granted) null else R.string.framekit_audio_permission
        blocked = !granted && activity != null && !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO)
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
            if (hapticsOn) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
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
        if (blocked && error == R.string.framekit_audio_permission) {
            KButton(
                stringResource(R.string.framekit_audio_open_settings),
                onClick = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) },
                variant = KVariant.Tonal,
                tone = KTone.Neutral,
            )
        }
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
    val controls: @Composable BoxScope.() -> Unit = {
        when {
            state == RecState.RECORDING || state == RecState.PAUSED -> Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SideButton(rememberVectorPainter(Icons.Filled.Delete), stringResource(R.string.framekit_audio_discard), colors.foregroundMuted) { discard() }
                BigButton(
                    icon = painterResource(if (state == RecState.PAUSED) UiR.drawable.framekit_ic_mic else UiR.drawable.framekit_ic_pause),
                    description = stringResource(if (state == RecState.PAUSED) R.string.framekit_audio_resume else R.string.framekit_audio_pause),
                    color = RECORD_RED,
                    level = if (state == RecState.RECORDING) level else 0f,
                ) {
                    if (state == RecState.PAUSED) {
                        recorder.resume()
                        state = RecState.RECORDING
                    } else {
                        recorder.pause()
                        state = RecState.PAUSED
                    }
                }
                SideButton(rememberVectorPainter(Icons.Filled.Check), stringResource(R.string.framekit_audio_done), colors.accent) { finish() }
            }
            activeMode == RecordMode.HOLD -> HoldButton(
                holding = state == RecState.HOLDING,
                level = level,
                onPress = { start(RecState.HOLDING) },
                onAccessibilityStart = { start(RecState.RECORDING) },
                onRelease = { finish() },
                onLock = {
                    state = RecState.RECORDING
                    if (hapticsOn) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                },
                onCancel = {
                    discard()
                    if (hapticsOn) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                },
            )
            else -> BigButton(painterResource(UiR.drawable.framekit_ic_mic), stringResource(R.string.framekit_audio_record), RECORD_RED, 0f) { start(RecState.RECORDING) }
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

/** 소리 크기만큼 둘레가 퍼지는 큰 원형 버튼. */
@Composable
private fun BigButton(icon: Painter, description: String, color: Color, level: Float, onClick: () -> Unit) {
    val ring by animateFloatAsState(1f + level * 0.35f, tween(90), label = "ring")
    Box(Modifier.size(112.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(84.dp).scale(ring).background(color.copy(alpha = 0.18f), CircleShape))
        Box(
            Modifier
                .size(76.dp)
                .background(color, CircleShape)
                .semantics {
                    contentDescription = description
                    role = Role.Button
                }
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(32.dp)) }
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

/**
 * 누르고 말하기 버튼. 누르면 [onPress], 떼면 [onRelease]. 위로 밀면 [onLock], 왼쪽으로 밀면 [onCancel]하고 손을 떼도 녹음 결과를 내지 않는다.
 * TalkBack에서는 누른 채 있을 수 없으므로 두 번 탭하면 [onAccessibilityStart]로 탭 녹음을 시작한다.
 */
@Composable
private fun HoldButton(
    holding: Boolean,
    level: Float,
    onPress: () -> Boolean,
    onAccessibilityStart: () -> Unit,
    onRelease: () -> Unit,
    onLock: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = FrameKitTheme.colors
    val description = stringResource(R.string.framekit_audio_mode_hold)
    val density = LocalDensity.current
    val lockPx = with(density) { 72.dp.toPx() }
    val cancelPx = with(density) { 96.dp.toPx() }
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val press by rememberUpdatedState(onPress)
    val release by rememberUpdatedState(onRelease)
    val lock by rememberUpdatedState(onLock)
    val cancel by rememberUpdatedState(onCancel)
    val scale by animateFloatAsState(if (holding) 1.18f else 1f, tween(140), label = "hold-scale")
    val ring by animateFloatAsState(1f + level * 0.5f, tween(90), label = "hold-ring")
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        if (holding) {
            // 손을 떼지 않고 밀 방향을 알려 준다.
            Column(Modifier.align(Alignment.TopCenter).offset { IntOffset(0, (-8).dp.roundToPx()) }, horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Filled.Lock, contentDescription = null, tint = if (dragY < -lockPx / 2) colors.accent else colors.foregroundMuted, modifier = Modifier.size(18.dp))
                Icon(Icons.Filled.KeyboardArrowUp, contentDescription = null, tint = colors.foregroundMuted, modifier = Modifier.size(18.dp))
            }
            Row(Modifier.align(Alignment.CenterStart).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, tint = if (dragX < -cancelPx / 2) colors.error else colors.foregroundMuted)
                Text(stringResource(R.string.framekit_audio_slide_cancel), color = if (dragX < -cancelPx / 2) colors.error else colors.foregroundMuted, style = MaterialTheme.typography.labelSmall)
            }
        }
        Box(
            Modifier
                .size(120.dp)
                .offset { IntOffset((dragX.coerceIn(-cancelPx, 0f)).roundToInt(), (dragY.coerceIn(-lockPx, 0f)).roundToInt()) }
                .semantics {
                    contentDescription = description
                    role = Role.Button
                    onClick {
                        onAccessibilityStart()
                        true
                    }
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown()
                        if (!press()) return@awaitEachGesture
                        dragX = 0f
                        dragY = 0f
                        var outcome = 0 // 0: 떼서 끝내기, 1: 고정, 2: 취소
                        do {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: break
                            dragX += change.position.x - change.previousPosition.x
                            dragY += change.position.y - change.previousPosition.y
                            change.consume()
                            if (dragY < -lockPx) outcome = 1
                            if (dragX < -cancelPx) outcome = 2
                        } while (outcome == 0 && event.changes.any { it.pressed })
                        dragX = 0f
                        dragY = 0f
                        when (outcome) {
                            1 -> lock()
                            2 -> cancel()
                            else -> release()
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(92.dp).scale(scale * if (holding) ring else 1f).background(RECORD_RED.copy(alpha = 0.18f), CircleShape))
            Box(Modifier.size(80.dp).scale(scale).background(RECORD_RED, CircleShape), contentAlignment = Alignment.Center) {
                Icon(painterResource(UiR.drawable.framekit_ic_mic), contentDescription = null, tint = Color.White, modifier = Modifier.size(34.dp))
            }
        }
    }
}

/** `m:ss.d`. */
internal fun formatClock(ms: Long): String {
    val tenths = ms.coerceAtLeast(0) / 100
    return String.format(Locale.ROOT, "%d:%02d.%d", tenths / 600, tenths / 10 % 60, tenths % 10)
}

private val RECORD_RED = Color(0xFFFF4D5E)
private const val TICK_MS = 50L
private const val SHORT_SCREEN_DP = 500
