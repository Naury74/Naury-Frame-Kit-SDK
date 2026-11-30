package com.naury.framekit.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.dp
import com.naury.kinetica.ui.KToolItem
import com.naury.kinetica.ui.KToolStrip
import com.naury.kinetica.ui.KToolStripLayout

/** [ToolRail]의 항목 하나. */
public data class ToolRailItem<T>(val key: T, val label: String, val icon: Painter)

/**
 * 편집 도구의 하단 줄. 도구는 누르면 그 도구를 여는 버튼이고, [selected]인 도구는 접근성 selected 상태로도 알린다.
 * 좁은 화면에서는 가로로 스크롤하며 가려진 쪽에 흐림과 화살표를 띄우고, 넓은 창에서는 여러 줄로 늘어놓는다.
 */
@Composable
public fun <T> ToolRail(
    items: List<ToolRailItem<T>>,
    selected: T?,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Kinetica 항목 key는 문자열이라 목록 위치를 key로 쓴다. 호스트의 key 값은 겹칠 수 있어 그대로 문자열로 바꾸지 않는다.
    val selectedIndex = items.indexOfFirst { it.key == selected }
    KToolStrip(
        items = items.mapIndexed { index, item -> KToolItem(index.toString(), item.label, painter = item.icon) },
        onItemClick = { onSelect(items[it.key.toInt()].key) },
        modifier = modifier.padding(vertical = 8.dp),
        selectedKey = selectedIndex.takeIf { it >= 0 }?.toString(),
    )
}

/**
 * 모든 도구를 [columns]개씩 한꺼번에 보여준다. 넓은 화면의 사이드 패널에서 스크롤 줄을 쓰면
 * 도구가 가려지고 패널 대부분이 비기 때문이다.
 */
@Composable
public fun <T> ToolGrid(
    items: List<ToolRailItem<T>>,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    columns: Int = 3,
) {
    // 패널 폭과 상관없이 한 줄에 columns개씩 놓도록 줄마다 따로 늘어놓는다.
    Column(modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.chunked(columns.coerceAtLeast(1)).forEach { row ->
            KToolStrip(
                items = row.mapIndexed { index, item -> KToolItem(index.toString(), item.label, painter = item.icon) },
                onItemClick = { onSelect(row[it.key.toInt()].key) },
                layout = KToolStripLayout.Wrap,
                contentPadding = PaddingValues(horizontal = 12.dp),
                itemSpacing = 8.dp,
            )
        }
    }
}
