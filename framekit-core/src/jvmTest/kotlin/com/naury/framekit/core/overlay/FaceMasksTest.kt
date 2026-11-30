package com.naury.framekit.core.overlay

import com.google.common.truth.Truth.assertThat
import com.naury.framekit.core.geometry.GeometryEdit
import com.naury.framekit.core.geometry.RectN
import com.naury.framekit.core.model.PixelSize
import org.junit.Test

class FaceMasksTest {

    private val effect = PrivacyEffect.Mosaic()
    private var next = 0
    private fun id() = "m${next++}"

    @Test
    fun `face is padded and kept in place without geometry`() {
        val masks = FaceMasks.cover(listOf(RectN(0.4, 0.4, 0.6, 0.6)), PixelSize(1000, 1000), GeometryEdit(), effect, ellipse = true, ::id)

        val rect = (masks.single().shape as MaskShape.Ellipse).rect
        assertThat(rect.left).isWithin(1e-9).of(0.36)
        assertThat(rect.right).isWithin(1e-9).of(0.64)
        assertThat(rect.top).isWithin(1e-9).of(0.33)
        assertThat(rect.bottom).isWithin(1e-9).of(0.63)
        assertThat(masks.single().effect).isEqualTo(effect)
    }

    @Test
    fun `quarter turn moves the face to the rotated position`() {
        // 왼쪽 위 얼굴은 시계 방향 90° 회전 뒤 오른쪽 위로 간다.
        val masks = FaceMasks.cover(listOf(RectN(0.1, 0.1, 0.2, 0.2)), PixelSize(2000, 1000), GeometryEdit(quarterTurns = 1), effect, ellipse = false, ::id)

        val rect = (masks.single().shape as MaskShape.Rectangle).rect
        assertThat(rect.centerX).isGreaterThan(0.5)
        assertThat(rect.centerY).isLessThan(0.5)
    }

    @Test
    fun `crop maps into canvas space and drops faces outside`() {
        val geometry = GeometryEdit(crop = RectN(0.5, 0.0, 1.0, 1.0))
        val faces = listOf(RectN(0.7, 0.4, 0.8, 0.5), RectN(0.05, 0.4, 0.15, 0.5))

        val masks = FaceMasks.cover(faces, PixelSize(1000, 1000), geometry, effect, ellipse = true, ::id)

        val rect = (masks.single().shape as MaskShape.Ellipse).rect
        assertThat(rect.centerX).isWithin(1e-9).of(0.5)
        assertThat(rect.isValidUnitRect).isTrue()
    }

    @Test
    fun `partly visible face is clipped to the canvas`() {
        val masks = FaceMasks.cover(listOf(RectN(0.0, 0.0, 0.2, 0.2)), PixelSize(1000, 1000), GeometryEdit(), effect, ellipse = true, ::id)

        val rect = (masks.single().shape as MaskShape.Ellipse).rect
        assertThat(rect.left).isEqualTo(0.0)
        assertThat(rect.top).isEqualTo(0.0)
    }

    @Test
    fun `image sticker ids accept only asset file names`() {
        assertThat(StickerCatalog.imageFileOf(StickerCatalog.imageAssetId("abc-1.png"))).isEqualTo("abc-1.png")
        assertThat(StickerCatalog.contains("image:abc.jpg")).isTrue()
        assertThat(StickerCatalog.contains("image:../x.png")).isFalse()
        assertThat(StickerCatalog.contains("image:abc.gif")).isFalse()
    }
}
