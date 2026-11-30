package com.naury.framekit.ui.image.editor

import androidx.compose.ui.geometry.Offset
import com.google.common.truth.Truth.assertThat
import com.naury.framekit.core.document.DocumentQuad
import com.naury.framekit.core.geometry.PointN
import org.junit.Test

class DocumentQuadMappingTest {

    private val quad = DocumentQuad(
        topLeft = PointN(0.1, 0.12),
        topRight = PointN(0.9, 0.08),
        bottomRight = PointN(0.95, 0.9),
        bottomLeft = PointN(0.05, 0.85),
    )

    @Test
    fun `corners keep the top left first clockwise order`() {
        val k = DocumentQuadMapping.toKQuad(quad)

        assertThat(k.corners).containsExactly(Offset(0.1f, 0.12f), Offset(0.9f, 0.08f), Offset(0.95f, 0.9f), Offset(0.05f, 0.85f)).inOrder()
    }

    @Test
    fun `only the moved corner is reported so the other stored corners keep full precision`() {
        val before = DocumentQuadMapping.toKQuad(quad)
        val after = before.withCorner(2, Offset(0.8f, 0.75f))

        val changed = DocumentQuadMapping.changedCorners(before, after)

        assertThat(changed.map { it.first }).containsExactly(2)
        assertThat(changed.single().second.x).isWithin(1e-6).of(0.8)
        assertThat(changed.single().second.y).isWithin(1e-6).of(0.75)
        assertThat(DocumentQuadMapping.changedCorners(before, before)).isEmpty()
    }
}
