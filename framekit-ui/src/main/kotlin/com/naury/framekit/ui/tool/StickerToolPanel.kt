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
import com.naury.kinetica.ui.KProgressRing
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
 * 카테고리별 이모지와 호스트 스티커 목록. 탭하면 캔버스 중앙에 놓인다.
 *
 * [onAddImage]가 있거나 [images]가 비어 있지 않으면 맨 위에 "사진 추가"와 사용자 이미지 스티커 줄을 보여 준다.
 *
 * @param category 고른 이모지 분류. `null`이면 호스트 스티커 탭이다.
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
    val tabs = buildList<EmojiCatalog.Category?> {
        if (custom.isNotEmpty()) add(null)
        if (catalog.showEmoji) addAll(EmojiCatalog.groups.map { it.category })
    }
    val selected = category.takeIf { it in tabs } ?: tabs.firstOrNull()
    val customLabel = stringResource(R.string.framekit_sticker_custom)
    Column(modifier.fillMaxWidth().padding(top = 8.dp)) {
        if (onAddImage != null || images.isNotEmpty()) ImageStickerRow(images, onAdd, onAddImage, addingImage)
        if (tabs.size > 1) {
            ChoiceChips(
                options = tabs,
                selected = selected,
                label = { it?.let { tab -> stringResource(tab.labelRes()) } ?: customLabel },
                onSelect = onCategory,
            )
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(if (selected == null) 64.dp else 48.dp),
            modifier = Modifier.fillMaxWidth().height(184.dp).padding(horizontal = 8.dp, vertical = 8.dp),
        ) {
            if (selected == null) {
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
            } else {
                val group = EmojiCatalog.groups.first { it.category == selected }
                items(group.emoji, key = { it }) { emoji ->
                    Box(Modifier.size(48.dp).clickable { onAdd(EmojiCatalog.assetId(emoji)) }, contentAlignment = Alignment.Center) {
                        Text(emoji, fontSize = 28.sp)
                    }
                }
            }
        }
    }
}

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

private fun EmojiCatalog.Category.labelRes(): Int = when (this) {
    EmojiCatalog.Category.SMILEYS -> R.string.framekit_sticker_smileys
    EmojiCatalog.Category.GESTURES -> R.string.framekit_sticker_gestures
    EmojiCatalog.Category.HEARTS -> R.string.framekit_sticker_hearts
    EmojiCatalog.Category.ANIMALS -> R.string.framekit_sticker_animals
    EmojiCatalog.Category.FOOD -> R.string.framekit_sticker_food
    EmojiCatalog.Category.ACTIVITIES -> R.string.framekit_sticker_activities
    EmojiCatalog.Category.TRAVEL -> R.string.framekit_sticker_travel
    EmojiCatalog.Category.OBJECTS -> R.string.framekit_sticker_objects
    EmojiCatalog.Category.SYMBOLS -> R.string.framekit_sticker_symbols
}
