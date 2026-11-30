package com.naury.framekit.ui.tool

import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import android.graphics.Bitmap
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.Image
import com.naury.framekit.ui.catalog.LocalCatalogUi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.annotation.StringRes
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.naury.framekit.core.overlay.EmojiCatalog
import com.naury.framekit.ui.component.ChoiceChips
import com.naury.framekit.ui.R
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.naury.framekit.ui.design.FrameKitTheme
import com.naury.kinetica.ui.KEmojiPicker
import com.naury.kinetica.ui.KEmojiSkinTone
import com.naury.kinetica.ui.KProgressRing
import com.naury.kinetica.ui.rememberKEmojiPickerState
import com.naury.kinetica.ui.skeleton

@Deprecated("이전 판과의 바이너리 호환용", level = DeprecationLevel.HIDDEN)
@Composable
public fun StickerToolPanel(
    category: EmojiCatalog.Category?,
    onCategory: (EmojiCatalog.Category?) -> Unit,
    onAdd: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    StickerToolPanel(category, onCategory, onAdd, modifier, images = emptyList())
}

/**
 * 이모지와 호스트 스티커 목록. 탭하면 캔버스 중앙에 놓인다.
 *
 * 이모지 탭은 검색, 최근 쓴 이모지, 피부색 고르기를 함께 둔다. 최근 목록과 피부색은 앱이 살아 있는 동안 편집기를 다시 열어도 남는다.
 * [onAddImage]가 있거나 [images]가 비어 있지 않으면 맨 위에 "사진 추가"와 사용자 이미지 스티커 줄을 보여 준다.
 *
 * @param category `null`이면 호스트 스티커 탭, 그 밖에는 이모지 탭이다. 이모지 탭 안의 분류는 이 값과 상관없이 사용자가 고른다.
 * @param onCategory 탭을 바꿀 때. 이모지 탭은 [EmojiCatalog.groups]의 첫 분류로 알린다.
 * @param onAdd 고른 스티커의 에셋 id(이모지는 [EmojiCatalog.assetId], 호스트 스티커는 `sticker:` id, 사용자 이미지는 `image:` id).
 * @param images 줄에 보여 줄 사용자 이미지 스티커 에셋 id(오려 낸 피사체 등). 미리보기는 [LocalCatalogUi]의 `stickerImage`로 읽는다.
 * @param onAddImage 기기에서 사진·로고를 고르는 화면을 연다. `null`이면 "사진 추가"를 숨긴다.
 * @param addingImage 고른 이미지를 넣는 중이면 `true`. 그동안 "사진 추가"를 누를 수 없다.
 */
@Composable
public fun StickerToolPanel(
    category: EmojiCatalog.Category?,
    onCategory: (EmojiCatalog.Category?) -> Unit,
    onAdd: (String) -> Unit,
    modifier: Modifier = Modifier,
    images: List<String> = emptyList(),
    onAddImage: (() -> Unit)? = null,
    addingImage: Boolean = false,
) {
    val catalog = LocalCatalogUi.current
    val custom = catalog.stickers
    val tabs = buildList {
        if (custom.isNotEmpty()) add(StickerTab.CUSTOM)
        if (catalog.showEmoji) add(StickerTab.EMOJI)
    }
    val requested = if (category == null) StickerTab.CUSTOM else StickerTab.EMOJI
    val selected = requested.takeIf { it in tabs } ?: tabs.firstOrNull()
    Column(modifier.fillMaxWidth().padding(top = 8.dp)) {
        if (onAddImage != null || images.isNotEmpty()) ImageStickerRow(images, onAdd, onAddImage, addingImage)
        if (tabs.size > 1 && selected != null) {
            ChoiceChips(
                options = tabs,
                selected = selected,
                label = { stringResource(it.label) },
                onSelect = { tab -> onCategory(if (tab == StickerTab.CUSTOM) null else EmojiCatalog.groups.first().category) },
            )
        }
        when (selected) {
            StickerTab.CUSTOM -> CustomStickerGrid(custom, onAdd)
            StickerTab.EMOJI -> EmojiTab(onAdd)
            null -> Unit
        }
    }
}

private enum class StickerTab(@StringRes val label: Int) {
    CUSTOM(R.string.framekit_sticker_custom),
    EMOJI(R.string.framekit_sticker_emoji),
}

@Composable
private fun CustomStickerGrid(custom: List<Pair<String, String>>, onAdd: (String) -> Unit) {
    val catalog = LocalCatalogUi.current
    LazyVerticalGrid(
        columns = GridCells.Adaptive(64.dp),
        modifier = Modifier.fillMaxWidth().height(184.dp).padding(horizontal = 8.dp, vertical = 8.dp),
    ) {
        items(custom, key = { it.first }) { (assetId, label) ->
            Box(Modifier.size(64.dp).padding(4.dp).clickable { onAdd(assetId) }, contentAlignment = Alignment.Center) {
                // 파일을 읽어 디코딩하므로 화면 구성 중이 아니라 IO 스레드에서 읽는다.
                val image by produceState<StickerImage>(StickerImage.Loading, assetId) {
                    value = withContext(Dispatchers.IO) { StickerImage.Loaded(catalog.stickerImage(assetId)) }
                }
                val bitmap = (image as? StickerImage.Loaded)?.bitmap?.takeIf { !it.isRecycled }
                when {
                    image == StickerImage.Loading -> Box(Modifier.size(56.dp).skeleton(visible = true))
                    bitmap != null -> Image(bitmap.asImageBitmap(), contentDescription = label, contentScale = ContentScale.Fit, modifier = Modifier.size(56.dp))
                    else -> Text(label, fontSize = 11.sp, maxLines = 2)
                }
            }
        }
    }
}

@Composable
private fun EmojiTab(onAdd: (String) -> Unit) {
    val picker = rememberKEmojiPickerState(initialRecent = EmojiMemory.recent, skinTone = EmojiMemory.skinTone)
    LaunchedEffect(picker) {
        snapshotFlow { picker.recent.toList() to picker.skinTone }.collect { (recent, tone) ->
            EmojiMemory.recent = recent
            EmojiMemory.skinTone = tone
        }
    }
    // 고른 글자를 그대로 에셋 id로 쓴다. 피부색을 입힌 글자도 같은 방식으로 그려진다.
    KEmojiPicker(
        onSelect = { emoji -> onAdd(EmojiCatalog.assetId(emoji)) },
        modifier = Modifier.fillMaxWidth().height(EMOJI_PICKER_HEIGHT).padding(horizontal = 4.dp),
        state = picker,
    )
}

// 패널을 닫으면 선택판 상태가 사라지므로 최근 목록과 피부색은 프로세스 안에만 따로 둔다. 기기에 저장하지 않는다.
private object EmojiMemory {
    var recent: List<String> = emptyList()
    var skinTone: KEmojiSkinTone = KEmojiSkinTone.Default
}

// 검색창과 분류 탭 아래에 이모지가 세 줄 넘게 보이는 높이.
private val EMOJI_PICKER_HEIGHT = 264.dp

// "사진 추가"와 사용자 이미지 스티커. 이모지 분류와 상관없이 늘 같은 자리에 둔다.
@Composable
private fun ImageStickerRow(images: List<String>, onAdd: (String) -> Unit, onAddImage: (() -> Unit)?, adding: Boolean) {
    val catalog = LocalCatalogUi.current
    val colors = FrameKitTheme.colors
    val label = stringResource(R.string.framekit_sticker_image)
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
    ) {
        if (onAddImage != null) {
            item(key = "add") {
                val addLabel = stringResource(R.string.framekit_sticker_add_image)
                Column(
                    Modifier.size(width = 72.dp, height = 64.dp).clip(RoundedCornerShape(12.dp)).background(colors.raised)
                        .clickable(enabled = !adding, role = Role.Button, onClickLabel = addLabel, onClick = onAddImage)
                        .semantics(mergeDescendants = true) {},
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (adding) {
                        KProgressRing(progress = null, modifier = Modifier.size(22.dp), thickness = 2.dp)
                    } else {
                        Icon(Icons.Filled.Add, contentDescription = null, tint = colors.foreground, modifier = Modifier.size(22.dp))
                    }
                    Text(addLabel, color = colors.foreground, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
                }
            }
        }
        items(images, key = { it }) { assetId ->
            val image by produceState<StickerImage>(StickerImage.Loading, assetId) {
                value = withContext(Dispatchers.IO) { StickerImage.Loaded(catalog.stickerImage(assetId)) }
            }
            val bitmap = (image as? StickerImage.Loaded)?.bitmap?.takeIf { !it.isRecycled }
            Box(
                Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)).background(colors.raised)
                    .clickable(role = Role.Button) { onAdd(assetId) }
                    .semantics { contentDescription = label },
                contentAlignment = Alignment.Center,
            ) {
                when {
                    image == StickerImage.Loading -> Box(Modifier.size(56.dp).skeleton(visible = true))
                    bitmap != null -> Image(bitmap.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(56.dp))
                }
            }
        }
    }
}

/** 호스트 스티커 미리보기를 읽는 상태. 읽지 못하면 [Loaded.bitmap]이 `null`이다. */
private sealed interface StickerImage {
    data object Loading : StickerImage
    data class Loaded(val bitmap: Bitmap?) : StickerImage
}
