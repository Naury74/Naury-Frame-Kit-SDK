package com.naury.framekit.ui.motion.editor

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.naury.kinetica.ui.ReorderableListState
import com.naury.kinetica.ui.rememberReorderableListState

/**
 * 사진 줄의 순서 바꾸기. 끄는 동안은 화면의 순서만 바꾸고 손을 뗄 때 [onMove]를 한 번 불러, 한 번 옮기기가 실행 취소 한 단계가 되게 한다.
 * TalkBack이나 키보드로 한 칸 옮기면 바로 부른다. [onMove]는 옮긴 사진의 id와 새 자리(0부터)를 받고, 자리가 그대로여도 불릴 수 있다.
 * 돌려주는 목록이 지금 화면에 그릴 순서다.
 */
@Composable
internal fun rememberSlideReorder(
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
    // 바깥에서 목록이 바뀌면(더하기, 빼기, 되돌리기, 옮긴 결과) 그 순서를 따른다. 끄는 중에는 화면 순서를 지킨다.
    LaunchedEffect(ids) { if (state.draggingKey == null) order = ids }
    return state to order
}
