package com.naury.framekit.ui.canvas

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.google.common.truth.Truth.assertThat
import com.naury.framekit.core.geometry.PointN
import com.naury.framekit.core.overlay.OverlayTransform
import com.naury.framekit.ui.tool.OverlayGestures
import com.naury.kinetica.ui.KTransform
import org.junit.Test

class OverlayBoxMappingTest {

    // 화면에 맞춘 캔버스가 놓인 자리(px). 글자 띠가 있는 화면처럼 원점이 0이 아니다.
    private val area = Rect(left = 40f, top = 120f, right = 40f + 600f, bottom = 120f + 400f)

    @Test
    fun `overlay transform maps to the box center scale and rotation`() {
        val transform = OverlayTransform(center = PointN(0.25, 0.75), scale = 1.8, rotationDegrees = -35.0, opacity = 0.5)

        val box = OverlayBoxMapping.toBox(transform, area)

        assertThat(box.offset.x).isWithin(1e-4f).of(40f + 150f)
        assertThat(box.offset.y).isWithin(1e-4f).of(120f + 300f)
        assertThat(box.scale).isEqualTo(1.8f)
        assertThat(box.rotation).isEqualTo(-35f)
    }

    @Test
    fun `unchanged box gives a no-op gesture so stored values stay identical`() {
        val start = OverlayTransform(center = PointN(0.3125, 0.6), scale = 0.7, rotationDegrees = 12.5)
        val box = OverlayBoxMapping.toBox(start, area)

        val delta = OverlayBoxMapping.delta(box, box, area)

        assertThat(delta).isEqualTo(OverlayDelta(panX = 0.0, panY = 0.0, zoom = 1.0, rotation = 0.0))
        assertThat(apply(start, delta)).isEqualTo(start)
    }

    @Test
    fun `box movement in px matches the finger movement divided by the fitted canvas size`() {
        val start = OverlayTransform(center = PointN(0.2, 0.3), scale = 1.0, rotationDegrees = 0.0)
        val box = OverlayBoxMapping.toBox(start, area)
        val finger = Offset(90f, -40f)
        val moved = box.copy(offset = box.offset + finger, scale = 1.5f, rotation = 30f)

        val delta = OverlayBoxMapping.delta(box, moved, area)
        val result = apply(start, delta)

        // 예전 캔버스는 손가락 이동(px)을 화면에 맞춘 캔버스 크기로 나눠 같은 계산에 넘겼다.
        val before = OverlayGestures.transform(start, finger.x / 600.0, finger.y / 400.0, 1.5, 30.0, 0.0, 0.0)
        assertThat(result.center.x).isWithin(1e-6).of(before.center.x)
        assertThat(result.center.y).isWithin(1e-6).of(before.center.y)
        assertThat(result.scale).isWithin(1e-6).of(before.scale)
        assertThat(result.rotationDegrees).isWithin(1e-4).of(before.rotationDegrees)
        assertThat(result.center.x).isWithin(1e-6).of(0.35)
        assertThat(result.center.y).isWithin(1e-6).of(0.2)
    }

    @Test
    fun `rotation change takes the short way across 180 degrees`() {
        val start = KTransform(Offset(100f, 100f), 1f, 170f)
        val now = start.copy(rotation = -170f)

        assertThat(OverlayBoxMapping.delta(start, now, area).rotation).isWithin(1e-4).of(20.0)
        assertThat(OverlayBoxMapping.delta(now, start, area).rotation).isWithin(1e-4).of(-20.0)
    }

    @Test
    fun `box value maps back through the box mapping for every stored transform`() {
        val transforms = listOf(
            OverlayTransform(),
            OverlayTransform(center = PointN(0.0, 1.0), scale = OverlayTransform.MIN_SCALE, rotationDegrees = 180.0),
            OverlayTransform(center = PointN(1.0, 0.0), scale = OverlayTransform.MAX_SCALE, rotationDegrees = -90.0),
        )
        for (transform in transforms) {
            val box = OverlayBoxMapping.toBox(transform, area)
            val back = PointN(((box.offset.x - area.left) / area.width).toDouble(), ((box.offset.y - area.top) / area.height).toDouble())
            assertThat(back.x).isWithin(1e-6).of(transform.center.x)
            assertThat(back.y).isWithin(1e-6).of(transform.center.y)
            assertThat(box.scale.toDouble()).isWithin(1e-6).of(transform.scale)
        }
    }

    @Test
    fun `box center is kept inside the canvas area`() {
        val outside = KTransform(Offset(10f, 900f), 2f, 45f)

        val clamped = OverlayBoxMapping.clampToArea(outside, area)

        assertThat(clamped.offset).isEqualTo(Offset(40f, 520f))
        assertThat(clamped.scale).isEqualTo(2f)
        assertThat(clamped.rotation).isEqualTo(45f)
        val inside = KTransform(Offset(300f, 300f))
        assertThat(OverlayBoxMapping.clampToArea(inside, area)).isSameInstanceAs(inside)
    }

    @Test
    fun `fit scale fills the area and stays between 1x and the maximum`() {
        val size = androidx.compose.ui.geometry.Size(1000f, 800f)

        assertThat(CanvasZoom.fitScale(Rect(0f, 0f, 472f, 372f), size, 28f)).isWithin(1e-4f).of(2f)
        assertThat(CanvasZoom.fitScale(Rect(0f, 0f, 2000f, 2000f), size, 28f)).isEqualTo(1f)
        assertThat(CanvasZoom.fitScale(Rect(0f, 0f, 1f, 1f), size, 28f)).isEqualTo(CanvasZoom.MAX_ZOOM)
        assertThat(CanvasZoom.fitScale(Rect(0f, 0f, 0f, 10f), size, 28f)).isEqualTo(1f)
    }

    private fun apply(start: OverlayTransform, d: OverlayDelta): OverlayTransform =
        OverlayGestures.transform(start, d.panX, d.panY, d.zoom, d.rotation, 0.0, 0.0)
}
