package com.naury.framekit.ui.canvas

import androidx.annotation.RestrictTo
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.positionChange

/** [awaitEditStart]의 결과. */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
public sealed interface EditStart {
    /** 첫 손가락이 움직였다. [change]는 소비했으며 이 손가락으로 편집을 이어 간다. */
    public class Moved(public val change: PointerInputChange) : EditStart

    /** 움직이지 않고 뗐다. [up]은 소비하지 않았다. */
    public class Tapped(public val up: PointerInputChange) : EditStart

    /** 두 번째 손가락이 먼저 닿았거나 다른 쪽이 손을 가져갔다. 확대 캔버스가 이 제스처를 맡는다. */
    public data object Yielded : EditStart
}

/**
 * 그리기·자르기처럼 한 손가락이 편집인 제스처를 [down] 다음부터 확대 캔버스와 나눈다. 아무것도 소비하지 않고 기다리다가,
 * 첫 손가락이 터치 슬롭보다 움직이면 그 이벤트를 소비해 편집으로 가져간다. 그 전에 두 번째 손가락이 닿으면 손을 놓아
 * 두 손가락 확대·이동이 되게 한다. 확대 캔버스도 같은 슬롭에서 옮기기 시작하므로 같은 이벤트에서 이쪽이 먼저 소비한다.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
public suspend fun AwaitPointerEventScope.awaitEditStart(down: PointerInputChange): EditStart {
    val slop = viewConfiguration.touchSlop
    var travel = Offset.Zero
    while (true) {
        val event = awaitPointerEvent()
        if (event.changes.count { it.pressed } >= 2) return EditStart.Yielded
        val change = event.changes.firstOrNull { it.id == down.id } ?: return EditStart.Yielded
        if (!change.pressed) return EditStart.Tapped(change)
        if (change.isConsumed) return EditStart.Yielded
        travel += change.positionChange()
        if (travel.getDistance() > slop) {
            change.consume()
            return EditStart.Moved(change)
        }
    }
}
