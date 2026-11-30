package com.naury.framekit.ui.source

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.naury.framekit.android.input.MediaKind
import com.naury.framekit.ui.config.EditorUiConfig
import com.naury.framekit.ui.design.FrameKitTheme
import com.naury.framekit.ui.picker.MediaPickerContract
import com.naury.framekit.ui.picker.MediaPickerRequest
import com.naury.framekit.ui.picker.MediaPickerResult

/**
 * 사진·로고 스티커로 넣을 이미지 한 장을 고르는 화면을 여는 함수를 돌려준다.
 *
 * 원본 고르기와 같은 [MediaPickerContract]를 쓴다(`framekit-picker`가 있으면 앱 안 갤러리, 없으면 시스템 사진 선택기).
 * 시스템 사진 선택기는 저장소 권한이 필요 없다.
 *
 * @param onPicked 고른 이미지. 닫으면 부르지 않는다.
 * @param onUnavailable 고르는 화면을 열 수 없을 때.
 * @param ui 고르는 화면의 종류([EditorUiConfig.picker])와 앱 안 갤러리의 색·언어.
 */
@Composable
public fun rememberOverlayImagePicker(
    onPicked: (Uri) -> Unit,
    onUnavailable: () -> Unit = {},
    ui: EditorUiConfig = FrameKitTheme.config,
): () -> Unit {
    val picked by rememberUpdatedState(onPicked)
    val unavailable by rememberUpdatedState(onUnavailable)
    val currentUi by rememberUpdatedState(ui)
    val launcher = rememberLauncherForActivityResult(MediaPickerContract()) { result ->
        (result as? MediaPickerResult.Picked)?.items?.firstOrNull()?.uri?.let(picked)
    }
    return remember(launcher) {
        {
            try {
                launcher.launch(MediaPickerRequest(MediaKind.IMAGE, maxItems = 1, style = currentUi.picker, ui = currentUi))
            } catch (_: ActivityNotFoundException) {
                unavailable()
            }
        }
    }
}
