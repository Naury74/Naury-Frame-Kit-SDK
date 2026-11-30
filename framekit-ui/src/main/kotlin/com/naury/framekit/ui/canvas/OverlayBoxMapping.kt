package com.naury.framekit.ui.canvas

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.naury.framekit.core.overlay.OverlayTransform
import com.naury.kinetica.ui.KTransform

/**
 * 오버레이 변환([OverlayTransform], 출력 캔버스 정규화 좌표)과 Kinetica 변환 상자 값([KTransform], 화면 px) 사이 변환.
 * 저장 값은 언제나 [com.naury.framekit.ui.tool.OverlayGestures]가 시작 값과 변화량으로 계산하므로, 상자는 변화량만 넘긴다.
 */
internal object OverlayBoxMapping {

    /** [transform]을 [area](정규화 0..1이 놓이는 사각형, px) 위의 상자 값으로 바꾼다. */
    fun toBox(transform: OverlayTransform, area: Rect): KTransform = KTransform(
        offset = Offset(
            (area.left + transform.center.x * area.width).toFloat(),
            (area.top + transform.center.y * area.height).toFloat(),
        ),
        scale = transform.scale.toFloat(),
        rotation = transform.rotationDegrees.toFloat(),
    )

    /**
     * 제스처를 시작한 상자 값 [start]에서 [now]까지의 변화량. 이동은 [area] 크기로 나눈 정규화 값, 확대는 배율, 회전은 도(-180..180)다.
     * 크기가 0인 [area]면 이동은 0이다.
     */
    fun delta(start: KTransform, now: KTransform, area: Rect): OverlayDelta {
        val move = now.offset - start.offset
        return OverlayDelta(
            panX = if (area.width > 0f) move.x.toDouble() / area.width else 0.0,
            panY = if (area.height > 0f) move.y.toDouble() / area.height else 0.0,
            zoom = if (start.scale > 0f) now.scale.toDouble() / start.scale else 1.0,
            rotation = wrapDegrees(now.rotation.toDouble() - start.rotation),
        )
    }

    /** 상자 가운데가 [area] 밖으로 나가지 않게 한다. 오버레이 가운데도 캔버스 밖으로 나가지 않으므로 틀이 오버레이를 따라간다. */
    fun clampToArea(transform: KTransform, area: Rect): KTransform {
        val o = transform.offset
        val clamped = Offset(o.x.coerceIn(area.left, maxOf(area.left, area.right)), o.y.coerceIn(area.top, maxOf(area.top, area.bottom)))
        return if (clamped == o) transform else transform.copy(offset = clamped)
    }

    // 한 바퀴 넘게 돌려도 같은 자리이므로 -180 초과 180 이하로 맞춘다.
    private fun wrapDegrees(degrees: Double): Double {
        val r = ((degrees % FULL_TURN) + FULL_TURN) % FULL_TURN
        return if (r > HALF_TURN) r - FULL_TURN else r
    }

    private const val FULL_TURN = 360.0
    private const val HALF_TURN = 180.0
}

/** 제스처 시작 이후의 변화량. 단위는 [OverlayBoxMapping.delta]와 같다. */
internal data class OverlayDelta(val panX: Double, val panY: Double, val zoom: Double, val rotation: Double)
