package com.naury.framekit.core.canvas

import com.google.common.truth.Truth.assertThat
import com.naury.framekit.core.geometry.Size2D
import com.naury.framekit.core.model.ImageProject
import com.naury.framekit.core.model.MediaType
import com.naury.framekit.core.model.PixelSize
import com.naury.framekit.core.model.ProjectId
import com.naury.framekit.core.model.SourceId
import com.naury.framekit.core.model.SourceMetadata
import com.naury.framekit.core.validation.ImageProjectValidator
import org.junit.Test

class PhotoCanvasTest {

    @Test
    fun `square canvas letterboxes a landscape photo without shrinking it`() {
        val layout = PhotoCanvasLayout.of(Size2D(4000.0, 3000.0), PhotoCanvas(1, 1))

        assertThat(layout.canvasSize.width).isWithin(1e-6).of(4000.0)
        assertThat(layout.canvasSize.height).isWithin(1e-6).of(4000.0)
        assertThat(layout.content.left).isWithin(1e-9).of(0.0)
        assertThat(layout.content.top).isWithin(1e-9).of(0.125)
        assertThat(layout.content.bottom).isWithin(1e-9).of(0.875)
    }

    @Test
    fun `margin keeps at least that fraction of the short side on every edge`() {
        val layout = PhotoCanvasLayout.of(Size2D(1000.0, 1000.0), PhotoCanvas(4, 5, margin = 0.1))
        val short = minOf(layout.canvasSize.width, layout.canvasSize.height)

        assertThat(layout.canvasSize.width / layout.canvasSize.height).isWithin(1e-9).of(0.8)
        assertThat(layout.content.left * layout.canvasSize.width).isWithin(1e-6).of(0.1 * short)
        assertThat(layout.content.top * layout.canvasSize.height).isAtLeast(0.1 * short - 1e-6)
        assertThat(layout.content.width * layout.canvasSize.width).isWithin(1e-6).of(1000.0)
    }

    @Test
    fun `original aspect with margin is a border around the photo`() {
        val layout = PhotoCanvasLayout.of(Size2D(300.0, 200.0), PhotoCanvas(margin = 0.05))

        assertThat(layout.canvasSize.width / layout.canvasSize.height).isWithin(1e-9).of(1.5)
        assertThat(layout.content.left).isGreaterThan(0.0)
        assertThat(layout.content.top).isGreaterThan(0.0)
    }

    @Test
    fun `content pixels stay inside the output`() {
        val layout = PhotoCanvasLayout.of(Size2D(4000.0, 3000.0), PhotoCanvas(9, 16))
        val pixels = layout.contentPixels(PixelSize(900, 1600))

        assertThat(pixels[0]).isEqualTo(0)
        assertThat(pixels[2]).isEqualTo(900)
        assertThat(pixels[1] + pixels[3]).isAtMost(1600)
        assertThat(pixels[3]).isIn(com.google.common.collect.Range.closed(674, 676))
    }

    @Test
    fun `validator rejects half aspects, wide margins and strong blur`() {
        val source = SourceId("s")
        val metadata = SourceMetadata(source, MediaType.IMAGE, "image/jpeg", PixelSize(100, 100))
        fun valid(canvas: PhotoCanvas) = ImageProjectValidator.validate(ImageProject(ProjectId("p"), source, canvas = canvas), metadata).isValid

        assertThat(valid(PhotoCanvas(1, 1, CanvasBackground.Blur(), 0.1))).isTrue()
        assertThat(valid(PhotoCanvas(aspectWidth = 1))).isFalse()
        assertThat(valid(PhotoCanvas(margin = 0.5))).isFalse()
        assertThat(valid(PhotoCanvas(background = CanvasBackground.Blur(0.5)))).isFalse()
    }
}

class CanvasBackdropTest {

    @Test
    fun `size keeps the canvas aspect with a fixed short edge`() {
        assertThat(CanvasBackdrop.size(9.0 / 16.0)).isEqualTo(PixelSize(96, 171))
        assertThat(CanvasBackdrop.size(1.0)).isEqualTo(PixelSize(96, 96))
    }

    @Test
    fun `blur keeps a flat color and spreads an edge`() {
        val flat = IntArray(16 * 16) { 0xFF336699.toInt() }
        CanvasBackdrop.blur(flat, 16, 16, 0.1)
        assertThat(flat.distinct()).containsExactly(0xFF336699.toInt())

        val edge = IntArray(32 * 8) { index -> if (index % 32 < 16) 0xFF000000.toInt() else -1 }
        CanvasBackdrop.blur(edge, 32, 8, 0.25)
        val middle = edge[4 * 32 + 15] and 0xFF
        assertThat(middle).isIn(com.google.common.collect.Range.open(0, 255))
    }
}
