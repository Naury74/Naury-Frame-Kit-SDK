package com.naury.framekit.image.overlay

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.naury.framekit.android.catalog.EditorCatalog
import com.naury.framekit.android.session.EditorSessionStore
import com.naury.framekit.android.session.ProjectAssetStore
import com.naury.framekit.core.model.PixelSize
import com.naury.framekit.core.overlay.ImageOverlay
import com.naury.framekit.core.overlay.StickerCatalog
import com.naury.framekit.image.catalog.CatalogAssets
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OverlayImagesTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()

    private fun store() = ProjectAssetStore(File(context.cacheDir, "overlay-images/${UUID.randomUUID()}"))

    @Test
    fun `saved image is downscaled and keeps its aspect ratio in layout`() {
        val image = createBitmap(2560, 1280).apply { eraseColor(Color.RED) }

        val imported = OverlayImages.save(image, store())

        assertThat(StickerCatalog.contains(imported.assetId)).isTrue()
        assertThat(imported.aspectRatio).isWithin(1e-6).of(2.0)
        val loaded = checkNotNull(OverlayImages.bitmap(imported.assetId))
        assertThat(loaded.width).isEqualTo(OverlayImages.MAX_LONG_EDGE)
        val layout = OverlayRenderer().layout(ImageOverlay.Sticker("s", imported.assetId, widthRatio = 0.5), PixelSize(1000, 1000))
        assertThat(layout.height).isWithin(1f).of(layout.width / 2)
    }

    @Test
    fun `transparent image is stored as png and opaque as jpeg`() {
        val transparent = createBitmap(10, 10).apply { eraseColor(Color.TRANSPARENT) }
        val opaque = createBitmap(10, 10, Bitmap.Config.RGB_565)

        assertThat(OverlayImages.save(transparent, store()).assetId).endsWith(".png")
        assertThat(OverlayImages.save(opaque, store()).assetId).endsWith(".jpg")
    }

    @Test
    fun `copy puts the file into the other store`() {
        val source = store()
        val target = store()
        val imported = OverlayImages.save(createBitmap(8, 8).apply { eraseColor(Color.BLUE) }, source)

        val copied = checkNotNull(OverlayImages.copy(imported.assetId, target))

        assertThat(copied).isNotEqualTo(imported.assetId)
        assertThat(target.file(checkNotNull(StickerCatalog.imageFileOf(copied)))).isNotNull()
        assertThat(OverlayImages.copy(copied, target)).isEqualTo(copied)
    }

    @Test
    fun `session asset is found without attaching after restore`() {
        CatalogAssets.install(context, EditorCatalog())
        val sessions = EditorSessionStore(context)
        val sessionId = UUID.randomUUID().toString()
        val assets = sessions.assets(sessionId)
        val fileId = assets.write("png") { stream -> createBitmap(4, 4).compress(Bitmap.CompressFormat.PNG, 100, stream) }

        assertThat(OverlayImages.file(StickerCatalog.imageAssetId(fileId))).isNotNull()
        assertThat(CatalogAssets.sticker(StickerCatalog.imageAssetId(fileId))).isNotNull()
        assertThat(OverlayImages.bitmap(StickerCatalog.imageAssetId("missing.png"))).isNull()
    }

    @Test
    fun `initial width keeps tall images inside half the canvas height`() {
        assertThat(OverlayImages.initialWidthRatio(2.0, 1.0)).isEqualTo(OverlayImages.DEFAULT_WIDTH_RATIO)
        assertThat(OverlayImages.initialWidthRatio(0.25, 1.0)).isWithin(1e-9).of(0.125)
        assertThat(OverlayImages.initialWidthRatio(Double.NaN, 1.0)).isEqualTo(OverlayImages.DEFAULT_WIDTH_RATIO)
    }
}
