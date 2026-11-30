package com.naury.framekit.picker

import com.naury.kinetica.ui.KMediaDateUnit
import com.naury.kinetica.ui.KMediaSection
import java.util.Calendar
import java.util.TimeZone

internal object DateGroups {

    /**
     * 최근 것부터 정렬된 [items]를 오늘·어제·월 묶음으로 나눈다. 오늘·어제는 하루 단위, 그 밖은 월 단위 머리말이 붙는다.
     * 추가한 날짜를 모르는 항목(0 이하)은 앞 묶음에 붙이고, 맨 앞이면 머리말 없는 묶음이 된다. 항목이 많을 수 있어
     * 메인 스레드 밖에서 부른다.
     */
    fun of(items: List<MediaItem>, nowMs: Long, timeZone: TimeZone = TimeZone.getDefault()): List<KMediaSection<MediaItem>> {
        val calendar = Calendar.getInstance(timeZone)
        fun dayKey(millis: Long): Int {
            calendar.timeInMillis = millis
            return calendar.get(Calendar.YEAR) * 1000 + calendar.get(Calendar.DAY_OF_YEAR)
        }
        val today = dayKey(nowMs)
        val yesterday = dayKey(nowMs - DAY_MS)
        val sections = ArrayList<KMediaSection<MediaItem>>()
        var key: String? = null
        var millis: Long? = null
        var unit = KMediaDateUnit.Day
        var current = ArrayList<MediaItem>()
        val used = HashSet<String>()
        fun flush() {
            if (current.isNotEmpty()) {
                // 격자 키는 겹치면 안 되므로, 정렬이 어긋나 같은 묶음이 다시 나오면 키에 순번을 붙인다.
                val base = key ?: UNDATED_KEY
                var unique = base
                var n = 1
                while (!used.add(unique)) unique = "$base#${n++}"
                sections += KMediaSection(unique, current, millis, unit)
            }
            current = ArrayList()
        }
        for (item in items) {
            if (item.dateAdded > 0) {
                val itemMillis = item.dateAdded * 1000
                val (groupKey, groupUnit) = when (dayKey(itemMillis)) {
                    today -> TODAY_KEY to KMediaDateUnit.Day
                    yesterday -> YESTERDAY_KEY to KMediaDateUnit.Day
                    // dayKey가 calendar를 맞춰 두었으므로 연·월을 그대로 읽는다.
                    else -> "m-${calendar.get(Calendar.YEAR)}-${calendar.get(Calendar.MONTH) + 1}" to KMediaDateUnit.Month
                }
                if (groupKey != key) {
                    flush()
                    key = groupKey
                    millis = itemMillis
                    unit = groupUnit
                }
            }
            current += item
        }
        flush()
        return sections
    }

    const val TODAY_KEY = "today"
    const val YESTERDAY_KEY = "yesterday"
    const val UNDATED_KEY = "undated"
    private const val DAY_MS = 24L * 60 * 60 * 1000
}
