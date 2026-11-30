package com.naury.framekit.ui.video.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.naury.framekit.android.result.FrameKitException
import com.naury.framekit.image.overlay.OverlayImages
import com.naury.framekit.ui.source.rememberOverlayImagePicker
import com.naury.framekit.ui.tool.StickerToolPanel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 영상 편집기의 스티커 목록. "사진 추가"로 고른 사진·로고는 세션 에셋으로 줄여 복사한 뒤 다른 스티커처럼 재생 위치부터 붙인다.
 * 세션이 없으면(원본을 다시 열 수 없는 입력 등) 저장·복원에서 그림을 잃으므로 "사진 추가"를 숨긴다.
 *
 * @param onImageFailed 고른 이미지를 넣지 못했을 때.
 */
@Composable
internal fun VideoStickerPanel(state: VideoEditorUiState.Ready, viewModel: VideoEditorViewModel, onImageFailed: () -> Unit) {
    val resolver = LocalContext.current.applicationContext.contentResolver
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    val pick = rememberOverlayImagePicker(
        onPicked = { uri ->
            val assets = viewModel.imageStickerAssets()
            if (assets == null) {
                onImageFailed()
            } else {
                adding = true
                scope.launch {
                    val imported = try {
                        withContext(Dispatchers.IO) { OverlayImages.import(resolver, uri, assets) }
                    } catch (_: FrameKitException) {
                        null
                    }
                    adding = false
                    if (imported == null) return@launch onImageFailed()
                    val (width, height) = viewModel.previewSize.value ?: (1 to 1)
                    viewModel.addImageSticker(imported.assetId, OverlayImages.initialWidthRatio(imported.aspectRatio, width.toDouble() / height))
                }
            }
        },
        onUnavailable = onImageFailed,
    )
    StickerToolPanel(
        category = state.stickerCategory,
        onCategory = viewModel::selectStickerCategory,
        onAdd = viewModel::addSticker,
        onAddImage = pick.takeIf { viewModel.imageStickerAssets() != null },
        addingImage = adding,
    )
}
