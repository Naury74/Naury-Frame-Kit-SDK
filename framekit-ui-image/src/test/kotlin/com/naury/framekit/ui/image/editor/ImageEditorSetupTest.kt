package com.naury.framekit.ui.image.editor

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.content.FileProvider
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.naury.framekit.android.input.EditorInput
import com.naury.framekit.android.output.AppFileOutputStore
import com.naury.framekit.android.result.EditorErrorCode
import com.naury.framekit.android.result.FrameKitResult
import com.naury.framekit.android.session.EditorSessionStore
import com.naury.framekit.android.session.ImageProjectSnapshot
import com.naury.framekit.android.session.ProjectAssetStore
import com.naury.framekit.android.source.SessionSourceRegistry
import com.naury.framekit.core.canvas.CanvasBackground
import com.naury.framekit.core.canvas.PhotoCanvas
import com.naury.framekit.core.geometry.CropHandle
import com.naury.framekit.core.geometry.GeometryFrame
import com.naury.framekit.core.model.ImageProject
import com.naury.framekit.core.model.ProjectId
import com.naury.framekit.core.model.SourceId
import com.naury.framekit.core.overlay.ImageOverlay
import com.naury.framekit.core.validation.ValidationResult
import com.naury.framekit.image.export.ImageExportConfig
import com.naury.framekit.image.export.ImageExportCoordinator
import com.naury.framekit.ui.config.CropAspect
import com.naury.framekit.ui.config.CropConfig
import com.naury.framekit.ui.config.ToolOptions
import com.naury.framekit.ui.image.contract.ImageEditorConfig
import com.naury.framekit.ui.image.contract.ImageEditorRequest
import com.naury.framekit.ui.image.contract.ImageTool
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
import java.util.concurrent.Executor

/** 호스트 설정(자르기 제약·첫 도구·도구 한도)과 틀·자동 보정. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageEditorSetupTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val sourceFile = File(context.cacheDir, "setup-photo.png")
    private val store = AppFileOutputStore(context, availableBytes = { Long.MAX_VALUE })
    private val sessions = EditorSessionStore(context, background = Executor { it.run() })

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.let {
            (it.get(null) as MutableMap<*, *>).clear()
        }
        store.directory.listFiles()?.forEach { it.delete() }
        writeImage(400, 200) { canvas, _, height ->
            canvas.drawColor(Color.BLUE)
            canvas.drawRect(0f, 0f, height.toFloat(), height.toFloat(), Paint().apply { color = Color.RED })
        }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun writeImage(width: Int, height: Int, paint: (Canvas, Int, Int) -> Unit) {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        paint(Canvas(bitmap), width, height)
        sourceFile.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun `fixed aspect starts with a centered crop and saves that shape without opening the tool`() {
        val viewModel = viewModel(ImageEditorConfig(crop = CropConfig(aspects = listOf(CropAspect.Fixed(1, 1)))))

        viewModel.save()

        val result = viewModel.result.value as FrameKitResult.Success
        assertThat(result.output.width).isEqualTo(200)
        assertThat(result.output.height).isEqualTo(200)
    }

    @Test
    fun `crop panel only offers allowed ratios and rejects others`() {
        val viewModel = viewModel(ImageEditorConfig(crop = CropConfig(aspects = listOf(CropAspect.Fixed(4, 5), CropAspect.Fixed(1, 1)))))

        viewModel.selectTool(ImageTool.CROP)
        assertThat(ready(viewModel).cropAspect).isEqualTo(com.naury.framekit.core.geometry.CropAspectRatio.Fixed(4, 5))
        viewModel.selectAspect(com.naury.framekit.core.geometry.CropAspectRatio.Fixed(16, 9))

        assertThat(ready(viewModel).cropAspect).isEqualTo(com.naury.framekit.core.geometry.CropAspectRatio.Fixed(4, 5))
        assertThat(viewModel.cropAspectOptions).hasSize(2)
    }

    @Test
    fun `rotating keeps the only allowed ratio`() {
        val viewModel = viewModel(ImageEditorConfig(crop = CropConfig(aspects = listOf(CropAspect.Fixed(4, 5)))))

        viewModel.selectTool(ImageTool.ROTATE)
        viewModel.rotateRight()
        viewModel.applyTool()

        val project = ready(viewModel).transaction.history.current
        val frame = GeometryFrame(ready(viewModel).source.metadata.uprightSize, project.geometry)
        assertThat(frame.pixelAspect(project.geometry.crop)).isWithin(1e-3).of(0.8)
    }

    @Test
    fun `crop handles stop at the minimum size`() {
        val viewModel = viewModel(ImageEditorConfig(crop = CropConfig(minWidthPx = 300, minHeightPx = 150)))

        viewModel.selectTool(ImageTool.CROP)
        viewModel.beginCropDrag(CropHandle.BOTTOM_RIGHT)
        viewModel.dragCrop(-0.9, -0.9)
        viewModel.endCropDrag()

        val project = ready(viewModel).displayed
        val size = GeometryFrame(ready(viewModel).source.metadata.uprightSize, project.geometry).cropPixelSize(project.geometry.crop)
        assertThat(size.width).isAtLeast(300.0 - 1e-6)
        assertThat(size.height).isAtLeast(150.0 - 1e-6)
    }

    @Test
    fun `a photo smaller than the minimum fails with SOURCE_TOO_SMALL`() {
        val viewModel = viewModel(ImageEditorConfig(crop = CropConfig(aspects = listOf(CropAspect.Fixed(1, 1)), minWidthPx = 300, minHeightPx = 300)))

        val failed = viewModel.state.value as ImageEditorUiState.LoadFailed
        assertThat(failed.code).isEqualTo(EditorErrorCode.SOURCE_TOO_SMALL)
        viewModel.requestClose()
        assertThat((viewModel.result.value as FrameKitResult.Failure).error.code).isEqualTo(EditorErrorCode.SOURCE_TOO_SMALL)
    }

    @Test
    fun `initial tool opens once after loading`() {
        val savedState = SavedStateHandle()
        val viewModel = viewModel(ImageEditorConfig(initialTool = ImageTool.CROP), savedState)

        assertThat(ready(viewModel).activeTool).isEqualTo(ImageTool.CROP)
        val recreated = viewModel(ImageEditorConfig(initialTool = ImageTool.CROP), savedState)
        assertThat(ready(recreated).activeTool).isNull()
    }

    @Test
    fun `overlay limit stops new stickers and text is cut at the maximum length`() {
        val viewModel = viewModel(ImageEditorConfig(toolOptions = ToolOptions(maxTextLength = 5, maxOverlayCount = 1, colorSwatches = listOf(0xFF112233.toInt()))))

        viewModel.addSticker("😀")
        viewModel.addSticker("😎")
        assertThat(ready(viewModel).transaction.history.current.overlays).hasSize(1)
        assertThat(ready(viewModel).notice).isEqualTo(SessionNotice.OVERLAY_LIMIT)

        viewModel.undo()
        viewModel.dismissNotice()
        viewModel.selectTool(ImageTool.TEXT)
        viewModel.updateText("abcdefgh")
        val text = ready(viewModel).displayed.overlays.single() as ImageOverlay.Text
        assertThat(text.text).isEqualTo("abcde")
        assertThat(text.style.colorArgb).isEqualTo(0xFF112233.toInt())
        assertThat(ready(viewModel).brush.colorArgb).isEqualTo(0xFF112233.toInt())
    }

    @Test
    fun `canvas tool is one undo step and saves the photo inside a colored square`() {
        val viewModel = viewModel(ImageEditorConfig())

        viewModel.selectTool(ImageTool.CANVAS)
        viewModel.updateCanvas { PhotoCanvas(1, 1, CanvasBackground.Solid(Color.GREEN)) }
        viewModel.updateCanvas { it?.copy(margin = 0.1) }
        viewModel.applyTool()
        assertThat(ready(viewModel).transaction.history.past).hasSize(1)

        viewModel.save()

        val result = viewModel.result.value as FrameKitResult.Success
        // 400×200 사진에 짧은 변 10% 여백 → 바탕 500×500, 사진 400×200이 가운데.
        assertThat(result.output.width).isEqualTo(500)
        assertThat(result.output.height).isEqualTo(500)
        val exported = BitmapFactory.decodeFile(store.directory.listFiles().orEmpty().single { !it.name.startsWith(".") }.absolutePath)
        assertThat(Color.green(exported.getPixel(250, 20))).isGreaterThan(200)
        assertThat(Color.red(exported.getPixel(100, 250))).isGreaterThan(200)
        assertThat(Color.blue(exported.getPixel(400, 250))).isGreaterThan(200)
    }

    @Test
    fun `blurred canvas saves at the canvas ratio`() {
        val viewModel = viewModel(ImageEditorConfig())

        viewModel.selectTool(ImageTool.CANVAS)
        viewModel.updateCanvas { PhotoCanvas(9, 16, CanvasBackground.Blur()) }
        viewModel.applyTool()
        viewModel.save()

        val result = viewModel.result.value as FrameKitResult.Success
        assertThat(result.output.width).isEqualTo(400)
        assertThat(result.output.height).isWithin(1).of(711)
    }

    @Test
    fun `auto adjust brightens a dark photo as one undo step`() {
        writeImage(200, 200) { canvas, width, height ->
            canvas.drawColor(Color.rgb(20, 22, 24))
            canvas.drawRect(0f, 0f, width / 2f, height.toFloat(), Paint().apply { color = Color.rgb(50, 45, 40) })
        }
        val viewModel = viewModel(ImageEditorConfig())

        viewModel.selectTool(ImageTool.ADJUST)
        viewModel.autoAdjust()

        val history = ready(viewModel).transaction.history
        assertThat(history.current.adjustments.exposure).isGreaterThan(0.0)
        assertThat(history.past).hasSize(1)
    }

    @Test
    fun `invalid setup is rejected`() {
        fun invalid(config: ImageEditorConfig, export: ImageExportConfig = ImageExportConfig()) =
            ImageEditorRequest(EditorInput.FileSource(sourceFile.absolutePath), config, export).validate() is ValidationResult.Invalid

        assertThat(invalid(ImageEditorConfig(crop = CropConfig(circleGuide = true)))).isTrue()
        assertThat(invalid(ImageEditorConfig(crop = CropConfig(aspects = emptyList())))).isTrue()
        assertThat(invalid(ImageEditorConfig(crop = CropConfig(aspects = listOf(CropAspect.Fixed(0, 1)))))).isTrue()
        assertThat(invalid(ImageEditorConfig(enabledTools = setOf(ImageTool.CROP), initialTool = ImageTool.TEXT))).isTrue()
        assertThat(invalid(ImageEditorConfig(toolOptions = ToolOptions(colorSwatches = emptyList())))).isTrue()
        assertThat(invalid(ImageEditorConfig(toolOptions = ToolOptions(maxOverlayCount = 0)))).isTrue()
        assertThat(invalid(ImageEditorConfig(crop = CropConfig(minWidthPx = 800)), ImageExportConfig(maxWidth = 640))).isTrue()
        assertThat(
            invalid(ImageEditorConfig(initialTool = ImageTool.CROP, crop = CropConfig(listOf(CropAspect.Fixed(2, 2)), circleGuide = true, minWidthPx = 10, minHeightPx = 10))),
        ).isFalse()
    }

    @Test
    fun `canvas survives the session snapshot`() {
        val project = ImageProject(ProjectId("p"), SourceId("s"), canvas = PhotoCanvas(4, 5, CanvasBackground.Blur(0.05), 0.12))

        assertThat(ImageProjectSnapshot.of(project).toProject(SourceId("s")).canvas).isEqualTo(project.canvas)
    }

    private fun viewModel(config: ImageEditorConfig, savedState: SavedStateHandle = SavedStateHandle()): ImageEditorViewModel {
        val registry = SessionSourceRegistry(context)
        return ImageEditorViewModel(
            request = ImageEditorRequest(input = EditorInput.FileSource(sourceFile.absolutePath), config = config),
            savedState = savedState,
            registry = registry,
            exportCoordinator = ImageExportCoordinator(registry, store, memoryBudgetBytes = 256L * 1024 * 1024, dispatcher = Dispatchers.Unconfined),
            previewLongEdge = 2048,
            ioDispatcher = Dispatchers.Unconfined,
            sessionStore = sessions,
            snapshotDebounceMillis = 0L,
            renderDispatcher = Dispatchers.Unconfined,
            assetFallback = ProjectAssetStore(File(context.cacheDir, "assets-setup-test")),
            documentDirectory = File(context.filesDir, "documents-setup-test"),
        )
    }

    private fun ready(viewModel: ImageEditorViewModel) = viewModel.state.value as ImageEditorUiState.Ready
}
