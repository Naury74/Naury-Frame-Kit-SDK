package com.naury.framekit.ui.image.editor

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.naury.framekit.android.input.EditorInput
import com.naury.framekit.android.output.AppFileOutputStore
import com.naury.framekit.android.result.EditorErrorCode
import com.naury.framekit.android.result.FrameKitException
import com.naury.framekit.android.result.FrameKitResult
import com.naury.framekit.android.session.EditorSessionStore
import com.naury.framekit.android.session.ProjectAssetStore
import com.naury.framekit.android.source.SessionSourceRegistry
import com.naury.framekit.core.overlay.ImageOverlay
import com.naury.framekit.core.overlay.MaskShape
import com.naury.framekit.core.overlay.StickerCatalog
import com.naury.framekit.image.cutout.BackgroundRemover
import com.naury.framekit.image.export.ImageExportCoordinator
import com.naury.framekit.image.face.DetectedFace
import com.naury.framekit.image.face.FaceDetector
import com.naury.framekit.image.overlay.OverlayImages
import com.naury.framekit.ui.image.contract.ImageEditorConfig
import com.naury.framekit.ui.image.contract.ImageEditorRequest
import com.naury.framekit.ui.image.contract.ImageTool
import com.naury.framekit.ui.tool.PrivacyShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.UUID
import java.util.concurrent.Executor

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageEditorImageStickerTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val sourceFile = File(context.cacheDir, "sticker-photo.png")
    private val store = AppFileOutputStore(context, availableBytes = { Long.MAX_VALUE })
    private val sessions = EditorSessionStore(context, background = Executor { it.run() })

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.let {
            (it.get(null) as MutableMap<*, *>).clear()
        }
        val bitmap = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.BLUE)
            drawRect(0f, 0f, 200f, 200f, Paint().apply { color = Color.RED })
        }
        sourceFile.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `found faces become masks in one undo step`() {
        val faces = listOf(DetectedFace(40f, 40f, 80f, 80f), DetectedFace(300f, 60f, 340f, 100f))
        val viewModel = viewModel(detector = FixedFaces(faces))
        assertThat(viewModel.facesAvailable).isTrue()

        viewModel.selectTool(ImageTool.PRIVACY)
        viewModel.updatePrivacy { it.copy(shape = PrivacyShape.RECTANGLE) }
        viewModel.findFaces()

        val masks = ready(viewModel).transaction.history.current.privacyMasks
        assertThat(masks).hasSize(2)
        assertThat(masks.all { it.shape is MaskShape.Rectangle }).isTrue()
        assertThat(ready(viewModel).findingFaces).isFalse()
        viewModel.undo()
        assertThat(ready(viewModel).transaction.history.current.privacyMasks).isEmpty()
    }

    @Test
    fun `no faces and failures only show a notice`() {
        val empty = viewModel(detector = FixedFaces(emptyList()))
        empty.selectTool(ImageTool.PRIVACY)
        empty.findFaces()
        assertThat(ready(empty).notice).isEqualTo(SessionNotice.NO_FACES)
        assertThat(ready(empty).transaction.history.canUndo).isFalse()

        val failing = viewModel(detector = object : FaceDetector {
            override suspend fun detect(image: Bitmap): List<DetectedFace> = throw FrameKitException(EditorErrorCode.UNKNOWN, "x")
        })
        failing.selectTool(ImageTool.PRIVACY)
        failing.findFaces()
        assertThat(ready(failing).notice).isEqualTo(SessionNotice.FACES_FAILED)
        assertThat(ready(failing).findingFaces).isFalse()
    }

    @Test
    fun `face finding is hidden without a detector`() {
        assertThat(viewModel(detector = null).facesAvailable).isFalse()
    }

    @Test
    fun `cut out subject is listed and placed as an image sticker`() {
        val viewModel = viewModel(remover = LeftHalfRemover())
        viewModel.selectTool(ImageTool.CUTOUT)
        viewModel.removeBackground()
        viewModel.useCutoutAsSticker()

        val subject = viewModel.imageStickers.value.single()
        assertThat(StickerCatalog.imageFileOf(subject)).isNotNull()
        assertThat(ready(viewModel).activeTool).isEqualTo(ImageTool.STICKER)
        assertThat(ready(viewModel).notice).isEqualTo(SessionNotice.CUTOUT_STICKER_ADDED)
        // 피사체(왼쪽 절반)만 남아 정사각형이다.
        val image = checkNotNull(OverlayImages.bitmap(subject))
        assertThat(image.width).isEqualTo(image.height)

        val before = ready(viewModel).transaction.history.current.overlays.size
        viewModel.placeImageSticker(subject)
        val sticker = ready(viewModel).transaction.history.current.overlays.last() as ImageOverlay.Sticker
        assertThat(ready(viewModel).transaction.history.current.overlays).hasSize(before + 1)
        assertThat(sticker.assetId).isEqualTo(subject)
        assertThat(ready(viewModel).selectedOverlayId).isEqualTo(sticker.id)
        viewModel.undo()
        assertThat(ready(viewModel).transaction.history.current.overlays).hasSize(before)
    }

    @Test
    fun `sticker from another store is copied and exported`() {
        val other = ProjectAssetStore(File(context.cacheDir, "other-${UUID.randomUUID()}"))
        val green = Bitmap.createBitmap(100, 50, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
        val imported = OverlayImages.save(green, other)
        val viewModel = viewModel()

        viewModel.selectTool(ImageTool.STICKER)
        viewModel.placeImageSticker(imported.assetId)

        val sticker = ready(viewModel).transaction.history.current.overlays.single() as ImageOverlay.Sticker
        assertThat(sticker.assetId).isNotEqualTo(imported.assetId)
        assertThat(sticker.widthRatio).isWithin(1e-9).of(OverlayImages.DEFAULT_WIDTH_RATIO)
        viewModel.closeTool()
        viewModel.save()
        assertThat(viewModel.result.value).isInstanceOf(FrameKitResult.Success::class.java)
        val exported = android.graphics.BitmapFactory.decodeFile(store.directory.listFiles().orEmpty().single { !it.name.startsWith(".") }.absolutePath)
        assertThat(Color.green(exported.getPixel(200, 100))).isGreaterThan(200)
    }

    @Test
    fun `missing image sticker is dropped with a notice`() {
        val viewModel = viewModel()
        viewModel.selectTool(ImageTool.STICKER)
        viewModel.placeImageSticker(StickerCatalog.imageAssetId("gone.png"))

        assertThat(ready(viewModel).notice).isEqualTo(SessionNotice.IMAGE_STICKER_FAILED)
        assertThat(ready(viewModel).transaction.history.current.overlays).isEmpty()
        assertThat(ready(viewModel).addingImage).isFalse()
    }

    @Test
    fun `picked photo is imported as a sticker`() {
        val viewModel = viewModel()
        viewModel.selectTool(ImageTool.STICKER)
        viewModel.importImageSticker(Uri.fromFile(sourceFile))

        val sticker = ready(viewModel).transaction.history.current.overlays.single() as ImageOverlay.Sticker
        assertThat(StickerCatalog.imageFileOf(sticker.assetId)).isNotNull()
        assertThat(OverlayImages.bitmap(sticker.assetId)?.width).isEqualTo(400)
    }

    private class FixedFaces(private val faces: List<DetectedFace>) : FaceDetector {
        override suspend fun detect(image: Bitmap): List<DetectedFace> = faces
    }

    private class LeftHalfRemover : BackgroundRemover {
        override suspend fun subjectMask(image: Bitmap): Bitmap = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until height) for (x in 0 until width / 2) setPixel(x, y, Color.WHITE)
        }
    }

    private fun viewModel(
        detector: FaceDetector? = null,
        remover: BackgroundRemover? = null,
        config: ImageEditorConfig = ImageEditorConfig(),
    ): ImageEditorViewModel {
        val registry = SessionSourceRegistry(context)
        return ImageEditorViewModel(
            request = ImageEditorRequest(input = EditorInput.FileSource(sourceFile.absolutePath), config = config),
            savedState = SavedStateHandle(),
            registry = registry,
            exportCoordinator = ImageExportCoordinator(registry, store, memoryBudgetBytes = 256L * 1024 * 1024, dispatcher = Dispatchers.Unconfined),
            previewLongEdge = 2048,
            ioDispatcher = Dispatchers.Unconfined,
            sessionStore = sessions,
            snapshotDebounceMillis = 0L,
            contentResolver = context.contentResolver,
            renderDispatcher = Dispatchers.Unconfined,
            backgroundRemover = remover,
            assetFallback = ProjectAssetStore(File(context.cacheDir, "assets-${UUID.randomUUID()}")),
            documentDirectory = File(context.filesDir, "documents-test"),
            faceDetector = detector,
        )
    }

    private fun ready(viewModel: ImageEditorViewModel) = viewModel.state.value as ImageEditorUiState.Ready
}
