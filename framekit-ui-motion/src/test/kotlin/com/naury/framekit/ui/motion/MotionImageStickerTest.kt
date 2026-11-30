package com.naury.framekit.ui.motion

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.naury.framekit.android.input.EditorInput
import com.naury.framekit.android.output.AppFileOutputStore
import com.naury.framekit.android.source.SessionSourceRegistry
import com.naury.framekit.core.overlay.ImageOverlay
import com.naury.framekit.core.overlay.StickerCatalog
import com.naury.framekit.image.effect.CpuColorEffectRenderer
import com.naury.framekit.image.overlay.OverlayImages
import com.naury.framekit.motion.export.MotionExporter
import com.naury.framekit.motion.source.MotionSourceLoader
import com.naury.framekit.ui.motion.contract.MotionEditorRequest
import com.naury.framekit.ui.motion.contract.MotionTool
import com.naury.framekit.ui.motion.editor.MotionEditorUiState
import com.naury.framekit.ui.motion.editor.MotionEditorViewModel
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MotionImageStickerTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val store = AppFileOutputStore(context, availableBytes = { Long.MAX_VALUE })
    private val dispatcher = UnconfinedTestDispatcher()
    private val root = File(context.filesDir, "motion-images-${UUID.randomUUID()}")

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.let {
            (it.get(null) as MutableMap<*, *>).clear()
        }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `picked photo becomes a sticker that survives restore and is cleaned up on close`() {
        val savedState = SavedStateHandle()
        val viewModel = viewModel(savedState)
        assertThat(viewModel.canImportImages).isTrue()

        viewModel.selectTool(MotionTool.STICKER)
        viewModel.importImageSticker(Uri.fromFile(file("logo.png", Color.GREEN, 300, 100)))

        val overlay = ready(viewModel).transaction.history.current.overlays.single().overlay as ImageOverlay.Sticker
        assertThat(StickerCatalog.imageFileOf(overlay.assetId)).isNotNull()
        assertThat(ready(viewModel).selectedOverlayId).isEqualTo(overlay.id)
        assertThat(ready(viewModel).addingImage).isFalse()

        // 다시 만든 편집기도 같은 폴더를 써 그림을 찾는다.
        val restored = viewModel(savedState)
        assertThat(restored.canImportImages).isTrue()
        assertThat(OverlayImages.file(overlay.assetId)?.parentFile?.parentFile).isEqualTo(root)

        viewModel.undo()
        assertThat(ready(viewModel).transaction.history.current.overlays).isEmpty()
        viewModel.confirmDiscard()
        assertThat(root.listFiles().orEmpty().none { it.listFiles().orEmpty().isNotEmpty() }).isTrue()
    }

    @Test
    fun `importing is hidden without a folder`() {
        assertThat(viewModel(SavedStateHandle(), imageRoot = null).canImportImages).isFalse()
    }

    private fun file(name: String, color: Int, width: Int = 200, height: Int = 100): File {
        val file = File(context.cacheDir, name)
        val bitmap: Bitmap = createBitmap(width, height).apply { eraseColor(color) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }

    private fun viewModel(savedState: SavedStateHandle, imageRoot: File? = root): MotionEditorViewModel {
        val registry = SessionSourceRegistry(context)
        val input = EditorInput.Multiple(listOf(EditorInput.FileSource(file("a.png", Color.RED).absolutePath), EditorInput.FileSource(file("b.png", Color.BLUE).absolutePath)))
        return MotionEditorViewModel(
            request = MotionEditorRequest(input),
            savedState = savedState,
            registry = registry,
            loader = MotionSourceLoader(registry, context.contentResolver),
            exporter = MotionExporter(store) { CpuColorEffectRenderer },
            colorRenderer = CpuColorEffectRenderer,
            ioDispatcher = dispatcher,
            renderDispatcher = dispatcher,
            memoryBudgetBytes = 512L * 1024 * 1024,
            contentResolver = context.contentResolver,
            imageAssetRoot = imageRoot,
        )
    }

    private fun ready(viewModel: MotionEditorViewModel) = viewModel.state.value as MotionEditorUiState.Ready
}
