package com.naury.framekit.ui.video.editor

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.naury.framekit.core.video.ClipTransition
import com.naury.framekit.core.video.FreezeFrames
import com.naury.framekit.core.video.TransitionKind
import com.naury.framekit.core.video.VideoCodec
import com.naury.framekit.core.video.VideoQuality
import com.naury.framekit.core.video.VideoTransitions
import com.naury.framekit.ui.component.ChoiceChips
import com.naury.framekit.ui.component.DialogAction
import com.naury.framekit.ui.component.DialogActionStyle
import com.naury.framekit.ui.component.FrameKitDialog
import com.naury.framekit.ui.design.FrameKitTheme
import com.naury.framekit.ui.video.R
import com.naury.kinetica.ui.KLabeledIconButton
import com.naury.kinetica.ui.KSwitch
import java.util.Locale
import com.naury.framekit.ui.R as UiR

/** 고른 클립 경계의 전환: 종류·길이·빼기. 바꿀 때마다 실행 취소 한 단계다. */
@Composable
internal fun TransitionSelectionPanel(state: VideoEditorUiState.Ready, viewModel: VideoEditorViewModel) {
    val colors = FrameKitTheme.colors
    val id = state.selectedBoundaryId ?: return
    val transition = VideoTransitions.after(state.displayed.timeline, id)
    Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.framekit_transition), color = colors.foreground, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 12.dp).weight(1f))
            if (transition != null) {
                KLabeledIconButton(rememberVectorPainter(Icons.Filled.Delete), stringResource(R.string.framekit_transition_remove), { viewModel.setTransition(null) }, tint = colors.foreground)
            }
            KLabeledIconButton(rememberVectorPainter(Icons.Filled.Close), stringResource(R.string.framekit_selection_done), viewModel::clearTimelineSelection, tint = colors.foregroundMuted)
        }
        // 고르지 않은 상태가 칩 하나로 보이도록 '없음'을 첫 선택지로 둔다.
        val kinds = listOf<TransitionKind?>(null) + TransitionKind.entries
        ChoiceChips(
            options = kinds,
            selected = transition?.kind,
            label = { kind ->
                when (kind) {
                    null -> stringResource(R.string.framekit_transition_add)
                    TransitionKind.FADE_BLACK -> stringResource(R.string.framekit_transition_fade_black)
                    TransitionKind.FADE_WHITE -> stringResource(R.string.framekit_transition_fade_white)
                }
            },
            onSelect = viewModel::setTransition,
        )
        if (transition != null) {
            SectionLabel(stringResource(R.string.framekit_transition_duration))
            val options = (ClipTransition.durationPresets + transition.durationUs).distinct().sorted()
            ChoiceChips(options = options, selected = transition.durationUs, label = { seconds(it) }, onSelect = viewModel::setTransitionDuration)
        }
        Text(
            stringResource(R.string.framekit_transition_help),
            color = colors.foregroundMuted,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
    }
}

/** 프레임 도구: 재생 위치의 장면을 사진으로 담거나 정지 화면으로 넣는다. */
@Composable
internal fun FrameToolPanel(state: VideoEditorUiState.Ready, viewModel: VideoEditorViewModel) {
    val colors = FrameKitTheme.colors
    val enabled = state.export == null && !state.grabbingFrame && !state.busy
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(stringResource(R.string.framekit_frame_help), color = colors.foregroundMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            if (viewModel.frameGrabEnabled) {
                KLabeledIconButton(painterResource(R.drawable.framekit_ic_frame), stringResource(R.string.framekit_frame_save_photo), viewModel::grabFrame, tint = colors.foreground, enabled = enabled)
            }
            KLabeledIconButton(painterResource(UiR.drawable.framekit_ic_pause), stringResource(R.string.framekit_frame_freeze), viewModel::insertFreezeFrame, tint = colors.foreground, enabled = enabled)
        }
        SectionLabel(stringResource(R.string.framekit_frame_freeze_length))
        val options = (FreezeFrames.durationPresets.filter { it >= viewModel.config.minClipDurationUs } + state.freezeDurationUs).distinct().sorted()
        ChoiceChips(options = options, selected = state.freezeDurationUs, label = { seconds(it) }, onSelect = viewModel::selectFreezeDuration)
    }
}

/**
 * 저장 설정 화면. 해상도·화질·HEVC를 고르고, 고른 값의 예상 크기를 보여 준다. 정한 파일 크기 안에 맞출 수 없으면 저장을 막는다.
 */
@Composable
internal fun VideoSaveSheet(viewModel: VideoEditorViewModel) {
    val colors = FrameKitTheme.colors
    val context = LocalContext.current
    val options = viewModel.config.saveOptions ?: return
    val resolutions = remember { viewModel.saveResolutions() }
    var choice by remember {
        val initial = viewModel.initialSaveConfig()
        // 호스트 값이 선택지에 없으면 그보다 작은 것 중 가장 큰 선택지(없으면 가장 작은 것)로 시작한다.
        val side = resolutions.lastOrNull { it.first <= initial.maxShortSide }?.first ?: resolutions.firstOrNull()?.first ?: initial.maxShortSide
        mutableStateOf(initial.copy(maxShortSide = side))
    }
    val estimate = remember(choice) { viewModel.saveEstimate(choice) }
    val unreachable = estimate?.sizeLimitUnreachable == true
    FrameKitDialog(
        title = stringResource(R.string.framekit_video_save_title),
        onDismiss = viewModel::dismissSaveSheet,
        actions = listOf(
            DialogAction(stringResource(UiR.string.framekit_action_save), DialogActionStyle.PRIMARY, enabled = !unreachable) { viewModel.saveWith(choice) },
            DialogAction(stringResource(UiR.string.framekit_action_cancel), DialogActionStyle.SECONDARY, onClick = viewModel::dismissSaveSheet),
        ),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (resolutions.size > 1) {
                SectionLabel(stringResource(R.string.framekit_video_save_resolution))
                ChoiceChips(
                    options = resolutions.map { it.first },
                    selected = choice.maxShortSide,
                    label = { side -> stringResource(R.string.framekit_video_resolution_value, resolutions.first { it.first == side }.second) },
                    onSelect = { choice = choice.copy(maxShortSide = it) },
                )
            }
            if (options.qualities.size > 1) {
                SectionLabel(stringResource(R.string.framekit_video_save_quality))
                ChoiceChips(
                    options = VideoQuality.entries.filter { it in options.qualities },
                    selected = choice.quality,
                    label = { quality ->
                        stringResource(
                            when (quality) {
                                VideoQuality.LOW -> R.string.framekit_video_quality_low
                                VideoQuality.STANDARD -> R.string.framekit_video_quality_standard
                                VideoQuality.HIGH -> R.string.framekit_video_quality_high
                            },
                        )
                    },
                    onSelect = { choice = choice.copy(quality = it) },
                )
            }
            // HEVC 인코더가 없는 기기에서는 고를 수 없으므로 아예 보여 주지 않는다.
            if (options.allowHevc && viewModel.hevcAvailable) {
                val hevc = choice.codec == VideoCodec.HEVC
                Row(
                    Modifier
                        .fillMaxWidth()
                        .toggleable(value = hevc, role = Role.Switch) { choice = choice.copy(codec = if (it) VideoCodec.HEVC else VideoCodec.H264) }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.framekit_video_codec_hevc), color = colors.foreground, style = MaterialTheme.typography.labelLarge)
                        Text(stringResource(R.string.framekit_video_codec_hevc_help), color = colors.foregroundMuted, style = MaterialTheme.typography.bodySmall)
                    }
                    KSwitch(checked = hevc, onCheckedChange = { choice = choice.copy(codec = if (it) VideoCodec.HEVC else VideoCodec.H264) }, modifier = Modifier.clearAndSetSemantics {})
                }
            }
            val limit = choice.maxFileSizeBytes
            val line = when {
                estimate == null -> null
                unreachable && limit != null -> stringResource(R.string.framekit_video_size_unreachable, Formatter.formatShortFileSize(context, limit))
                else -> stringResource(R.string.framekit_video_save_estimate, Formatter.formatShortFileSize(context, estimate.estimatedBytes))
            }
            if (line != null) {
                Text(
                    line,
                    color = if (unreachable) colors.error else colors.foregroundMuted,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        color = FrameKitTheme.colors.foregroundMuted,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp),
    )
}

// 전환·정지 화면 길이는 0.5초 단위라 소수 한 자리로 충분하다.
private fun seconds(us: Long): String = String.format(Locale.ROOT, "%.1fs", us / 1_000_000f)
