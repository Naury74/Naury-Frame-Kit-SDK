package com.naury.framekit.ui.image.editor

import com.naury.framekit.ui.component.horizontalFadingEdges
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.naury.framekit.ui.design.FrameKitTheme
import com.naury.framekit.ui.image.R
import com.naury.kinetica.ui.KIconButton
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.IntOffset
import com.naury.kinetica.ui.ReorderableListState
import com.naury.kinetica.ui.rememberReorderableListState
import com.naury.kinetica.ui.reorderable
import com.naury.kinetica.ui.KTone
import com.naury.kinetica.ui.KVariant

/**
 * 여러 장 편집의 쪽 목록. 썸네일을 눌러 사진을 바꾸고, 길게 눌러 끌어 순서를 바꾸고, 지금 사진을 빼고, 사진을 더한다.
 * TalkBack은 썸네일마다 앞뒤로 옮기는 동작을, 키보드는 Alt+방향키를 쓴다.
 *
 * @param enabled 도구가 열려 있거나 저장 중이면 `false`. 이때는 사진을 바꾸거나 옮길 수 없다.
 * @param onMove 한 번 옮길 때마다 옮긴 사진의 id와 새 자리(0부터)로 한 번 부른다. 끄는 동안이 아니라 손을 뗐을 때 부른다.
 *   [pageIds]가 늦게 바뀔 수 있어 자리 대신 id로 넘긴다. 자리가 그대로여도 부를 수 있다.
 */
@Composable
internal fun PageStrip(
    pageIds: List<String>,
    selected: Int,
    thumbnails: Map<String, Bitmap>,
    canAdd: Boolean,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
    onAdd: () -> Unit,
    onMove: (id: String, to: Int) -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FrameKitTheme.colors
    val listState = rememberLazyListState()
    LaunchedEffect(selected) { if (selected in pageIds.indices) listState.animateScrollToItem(selected) }
    val (reorder, order) = rememberStripReorder(pageIds, listState, onMove)
    val selectedId = pageIds.getOrNull(selected)
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.framekit_page_position, selected + 1, pageIds.size),
                color = colors.foregroundMuted,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(start = 8.dp).weight(1f),
            )
            KIconButton(
                Icons.Filled.Delete,
                stringResource(R.string.framekit_page_remove),
                onRemove,
                variant = KVariant.Text,
                tone = KTone.Neutral,
                size = 48.dp,
                enabled = enabled && pageIds.size > 1,
            )
        }
        LazyRow(
            state = listState,
            modifier = Modifier.horizontalFadingEdges(listState),
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(order, key = { _, id -> id }) { index, id ->
                val isSelected = id == selectedId
                val label = stringResource(R.string.framekit_page_label, index + 1)
                val held = reorder.isDragging(id)
                Box(
                    Modifier
                        // 끄는 썸네일은 손가락을 따라가고 나머지만 비켜난다.
                        .animateItem(placementSpec = if (held) null else spring(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = IntOffset.VisibilityThreshold))
                        .then(if (enabled) Modifier.reorderable(reorder, id, MaterialTheme.shapes.small) else Modifier)
                        .size(56.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(colors.raised)
                        .border(if (isSelected) 3.dp else 0.dp, if (isSelected) colors.accent else colors.raised, MaterialTheme.shapes.small)
                        .selectable(selected = isSelected, enabled = enabled, role = Role.Tab) { onSelect(index) }
                        .semantics { contentDescription = label },
                    contentAlignment = Alignment.Center,
                ) {
                    thumbnails[id]?.takeIf { !it.isRecycled }?.let { bitmap ->
                        Image(bitmap.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(56.dp))
                    }
                    if (isSelected) {
                        Text(
                            "${index + 1}",
                            color = colors.onAccent,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.align(Alignment.TopStart).background(colors.accent).padding(horizontal = 4.dp),
                        )
                    }
                }
            }
            if (canAdd) {
                item(key = "add") {
                    val label = stringResource(R.string.framekit_page_add)
                    Box(
                        Modifier
                            .size(56.dp)
                            .clip(MaterialTheme.shapes.small)
                            .background(colors.surface)
                            .clickable(enabled = enabled, role = Role.Button, onClick = onAdd)
                            .semantics { contentDescription = label },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, tint = colors.foreground)
                    }
                }
            }
        }
    }
}

/**
 * 썸네일 줄의 순서 바꾸기. 끄는 동안은 화면의 순서만 바꾸고 손을 뗄 때 [onMove]를 한 번 불러, 한 번 옮기기가 한 번의 변경이 되게 한다.
 * TalkBack이나 키보드로 한 칸 옮기면 바로 부른다. 돌려주는 목록이 지금 화면에 그릴 순서다.
 */
@Composable
private fun rememberStripReorder(
    ids: List<String>,
    listState: LazyListState,
    onMove: (id: String, to: Int) -> Unit,
): Pair<ReorderableListState, List<String>> {
    var order by remember { mutableStateOf(ids) }
    val latestMove by rememberUpdatedState(onMove)
    fun commit(id: String) {
        val to = order.indexOf(id)
        if (to >= 0) latestMove(id, to)
    }
    lateinit var state: ReorderableListState
    state = rememberReorderableListState(listState) { from, to ->
        if (from in order.indices && to in order.indices) {
            val id = order[from]
            order = order.toMutableList().apply { add(to, removeAt(from)) }
            if (state.draggingKey == null) commit(id)
        }
    }
    LaunchedEffect(state) {
        var dragged: String? = null
        snapshotFlow { state.draggingKey as String? }.collect { key ->
            if (key != null) dragged = key else dragged?.let { commit(it); dragged = null }
        }
    }
    // 바깥에서 목록이 바뀌면(더하기, 빼기, 옮긴 결과) 그 순서를 따른다. 끄는 중에는 화면 순서를 지킨다.
    LaunchedEffect(ids) { if (state.draggingKey == null) order = ids }
    return state to order
}
