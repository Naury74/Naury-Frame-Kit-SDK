package com.naury.framekit.picker

import java.util.Calendar
import java.util.TimeZone

/** 격자의 날짜 구분. 문구는 화면이 언어에 맞게 만든다. */
internal sealed interface DateGroup {
    data object Today : DateGroup
    data object Yesterday : DateGroup

    /** [month]는 1..12. */
    data class Month(val year: Int, val month: Int) : DateGroup
}

/** 날짜 구분 머리말 또는 항목 하나. [index]는 앨범 안의 위치다. */
internal sealed interface GridEntry {
    data class Header(val group: DateGroup) : GridEntry
    data class Media(val item: MediaItem, val index: Int) : GridEntry
}

internal object DateGroups {

    /**
     * 최근 것부터 정렬된 [items]를 날짜(오늘·어제·월)로 묶는다. 머리말은 묶음이 바뀔 때만 넣는다. 추가한 날짜를 모르는
     * 항목(0 이하)은 앞 묶음에 붙인다. 항목이 많을 수 있어 메인 스레드 밖에서 부른다.
     */
    fun of(items: List<MediaItem>, nowMs: Long, timeZone: TimeZone = TimeZone.getDefault()): List<GridEntry> {
        val calendar = Calendar.getInstance(timeZone)
        fun dayKey(millis: Long): Int {
            calendar.timeInMillis = millis
            return calendar.get(Calendar.YEAR) * 1000 + calendar.get(Calendar.DAY_OF_YEAR)
        }
        val today = dayKey(nowMs)
        val yesterday = dayKey(nowMs - DAY_MS)
        val entries = ArrayList<GridEntry>(items.size + 16)
        var last: DateGroup? = null
        items.forEachIndexed { index, item ->
            val group = if (item.dateAdded <= 0) {
                null
            } else {
                when (dayKey(item.dateAdded * 1000)) {
                    today -> DateGroup.Today
                    yesterday -> DateGroup.Yesterday
                    // dayKey가 calendar를 맞춰 두었으므로 연·월을 그대로 읽는다.
                    else -> DateGroup.Month(calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH) + 1)
                }
            }
            if (group != null && group != last) {
                entries += GridEntry.Header(group)
                last = group
            }
            entries += GridEntry.Media(item, index)
        }
        return entries
    }

    private const val DAY_MS = 24L * 60 * 60 * 1000
}
