package com.naury.framekit.ui.image.editor

import com.naury.framekit.core.overlay.EmojiCatalog
import com.naury.framekit.ui.tool.PrivacyShape
import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import com.naury.framekit.android.input.MediaKind
import androidx.core.content.FileProvider
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.naury.framekit.android.input.EditorInput
import com.naury.framekit.android.output.AppFileOutputStore
import com.naury.framekit.android.result.EditorErrorCode
import com.naury.framekit.android.result.FrameKitResult
import com.naury.framekit.android.result.FrameKitException
import com.naury.framekit.android.session.EditorSessionStore
import com.naury.framekit.android.session.ProjectAssetStore
import com.naury.framekit.image.cutout.BackgroundRemover
import com.naury.framekit.image.ml.OnDeviceModelState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import com.naury.framekit.image.export.ImageFormat
import com.naury.framekit.android.source.SessionSourceRegistry
import com.naury.framekit.core.effect.AdjustmentKind
import com.naury.framekit.core.effect.FilterSelection
import com.naury.framekit.core.geometry.CropAspectRatio
import com.naury.framekit.core.geometry.RectN
import com.naury.framekit.core.overlay.ImageOverlay
import com.naury.framekit.core.overlay.ShapeKind
import com.naury.framekit.core.overlay.MaskShape
import com.naury.framekit.core.geometry.CropHandle
import com.naury.framekit.image.export.ImageExportConfig
import com.naury.framekit.image.export.ImageExportCoordinator
import com.naury.framekit.ui.image.contract.ImageEditorConfig
import com.naury.framekit.ui.config.WatermarkConfig
import com.naury.framekit.core.overlay.WatermarkPattern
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageEditorViewModelTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val sourceFile = File(context.cacheDir, "photo.png")
    private val store = AppFileOutputStore(context, availableBytes = { Long.MAX_VALUE })
    private val sessions = EditorSessionStore(context, background = Executor { it.run() })

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.let {
            (it.get(null) as MutableMap<*, *>).clear()
        }
        writeImage(width = 400, height = 200)
    }

    private fun writeImage(width: Int, height: Int) {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.BLUE)
            drawRect(0f, 0f, height.toFloat(), height.toFloat(), Paint().apply { color = Color.RED })
        }
        sourceFile.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `square crop apply undo redo then save returns a square image`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        assertThat(viewModel.state.value).isInstanceOf(ImageEditorUiState.Ready::class.java)

        viewModel.selectTool(ImageTool.CROP)
        viewModel.selectAspect(CropAspectRatio.Fixed(1, 1))
        viewModel.applyTool()
        assertThat(ready(viewModel).transaction.history.canUndo).isTrue()

        viewModel.undo()
        assertThat(ready(viewModel).isDirty).isFalse()
        viewModel.redo()
        assertThat(ready(viewModel).isDirty).isTrue()

        viewModel.save()

        val result = viewModel.result.value as FrameKitResult.Success
        assertThat(result.output.width).isEqualTo(200)
        assertThat(result.output.height).isEqualTo(200)
        val exported = BitmapFactory.decodeFile(publishedFiles().single().absolutePath)
        // 1:1은 가운데 정사각형이므로 왼쪽은 빨강, 오른쪽은 파랑이다.
        assertThat(Color.red(exported.getPixel(10, 100))).isGreaterThan(200)
        assertThat(Color.blue(exported.getPixel(190, 100))).isGreaterThan(200)
    }

    @Test
    fun `reopening crop keeps the ratio that matches the current crop`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        viewModel.selectTool(ImageTool.CROP)
        assertThat(ready(viewModel).cropAspect).isEqualTo(CropAspectRatio.Free)
        viewModel.selectAspect(CropAspectRatio.Fixed(16, 9))
        viewModel.applyTool()

        viewModel.selectTool(ImageTool.CROP)
        assertThat(ready(viewModel).cropAspect).isEqualTo(CropAspectRatio.Fixed(16, 9))
        viewModel.cancelTool()

        // 자유롭게 끌어 다른 모양이 되면 자유 비율로 연다.
        viewModel.selectTool(ImageTool.CROP)
        viewModel.selectAspect(CropAspectRatio.Free)
        viewModel.beginCropDrag(CropHandle.TOP_LEFT)
        viewModel.dragCrop(0.13, 0.07)
        viewModel.endCropDrag()
        viewModel.applyTool()
        viewModel.selectTool(ImageTool.CROP)
        assertThat(ready(viewModel).cropAspect).isEqualTo(CropAspectRatio.Free)
    }

    @Test
    fun `one tool session with many changes is a single undo step`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))

        viewModel.selectTool(ImageTool.ROTATE)
        viewModel.rotateRight()
        viewModel.flipHorizontal()
        repeat(20) { viewModel.changeStraighten(it * 0.5) }
        viewModel.finishStraighten()
        viewModel.applyTool()

        val history = ready(viewModel).transaction.history
        assertThat(history.past).hasSize(1)
        assertThat(history.current.geometry.quarterTurns).isEqualTo(1)
        assertThat(history.current.geometry.flipX).isTrue()
        assertThat(history.undo().isDirty).isFalse()
    }

    @Test
    fun `cancelled crop draft leaves the project unchanged`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))

        viewModel.selectTool(ImageTool.CROP)
        viewModel.beginCropDrag(CropHandle.TOP_LEFT)
        viewModel.dragCrop(0.2, 0.2)
        viewModel.endCropDrag()
        assertThat(ready(viewModel).hasDraftChanges).isTrue()
        viewModel.cancelTool()

        assertThat(ready(viewModel).isDirty).isFalse()
        assertThat(ready(viewModel).transaction.history.canUndo).isFalse()
    }

    @Test
    fun `save while a draft tool is open applies it first`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        viewModel.selectTool(ImageTool.ROTATE)
        viewModel.rotateLeft()

        viewModel.save()

        assertThat(ready(viewModel).showApplyHint).isFalse()
        assertThat(ready(viewModel).transaction.history.current.geometry.quarterTurns).isNotEqualTo(0)
        assertThat(viewModel.result.value).isInstanceOf(FrameKitResult.Success::class.java)
    }

    @Test
    fun `Q10 second save after completion does not export again`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))

        viewModel.save()
        viewModel.save()

        assertThat(viewModel.result.value).isInstanceOf(FrameKitResult.Success::class.java)
        assertThat(publishedFiles()).hasSize(1)
    }

    @Test
    fun `Q01 dismissing the picker returns cancelled once`() {
        val viewModel = viewModel(EditorInput.Pick())
        assertThat(viewModel.state.value).isEqualTo(ImageEditorUiState.AwaitingSource(SourceMode.Pick(1)))

        viewModel.onPicked(null)
        viewModel.onPicked(null)

        assertThat(viewModel.result.value).isEqualTo(FrameKitResult.Cancelled)
    }

    @Test
    fun `picked uri is kept in saved state so recreation does not reopen the picker`() {
        val savedState = SavedStateHandle()
        val first = viewModel(EditorInput.Pick(), savedState)
        first.onPicked(Uri.fromFile(sourceFile))

        val recreated = viewModel(EditorInput.Pick(), savedState)

        assertThat(recreated.state.value).isInstanceOf(ImageEditorUiState.Ready::class.java)
    }

    @Test
    fun `close without changes cancels and close with changes asks first`() {
        val clean = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        clean.requestClose()
        assertThat(clean.result.value).isEqualTo(FrameKitResult.Cancelled)

        val edited = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        edited.selectTool(ImageTool.ROTATE)
        edited.rotateRight()
        edited.applyTool()
        edited.requestClose()
        assertThat(edited.result.value).isNull()
        assertThat(ready(edited).showDiscardDialog).isTrue()
    }

    @Test
    fun `back closes an open tool before the editor`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        viewModel.selectTool(ImageTool.CROP)

        viewModel.onBack()

        assertThat(ready(viewModel).activeTool).isNull()
        assertThat(viewModel.result.value).isNull()
    }

    @Test
    fun `back with draft changes asks before discarding them`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        viewModel.selectTool(ImageTool.ROTATE)
        viewModel.rotateLeft()

        viewModel.onBack()
        assertThat(ready(viewModel).showDraftDialog).isTrue()
        assertThat(ready(viewModel).activeTool).isEqualTo(ImageTool.ROTATE)

        viewModel.applyDraftFromDialog()
        assertThat(ready(viewModel).showDraftDialog).isFalse()
        assertThat(ready(viewModel).activeTool).isNull()
        assertThat(ready(viewModel).displayed.geometry.quarterTurns).isNotEqualTo(0)
    }

    @Test
    fun `rectangle mask is never empty while dragging so the preview stays valid`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        viewModel.selectTool(ImageTool.PRIVACY)
        viewModel.updatePrivacy { it.copy(shape = PrivacyShape.RECTANGLE) }

        viewModel.beginStroke(0.4, 0.4, 1.0)
        fun rect() = (ready(viewModel).displayed.privacyMasks.last().shape as MaskShape.Rectangle).rect
        assertThat(rect().width).isGreaterThan(0.0)
        assertThat(rect().height).isGreaterThan(0.0)

        // 세로로만 끌어도 폭이 0이 되면 안 된다.
        viewModel.extendStroke(0.4, 0.7, 1.0, 0.0, 0.0)
        assertThat(rect().width).isGreaterThan(0.0)
        assertThat(rect().height).isWithin(1e-9).of(0.3)
        viewModel.cancelStroke()
        assertThat(ready(viewModel).displayed.privacyMasks).isEmpty()
    }

    @Test
    fun `document tool flattens the page keeps colour edits and can restore the original`() {
        // 어두운 바탕에 비스듬한 흰 종이가 있는 사진.
        val photo = Bitmap.createBitmap(400, 500, Bitmap.Config.ARGB_8888).apply {
            val canvas = android.graphics.Canvas(this)
            canvas.drawColor(android.graphics.Color.rgb(30, 30, 30))
            val paper = android.graphics.Path().apply { moveTo(100f, 60f); lineTo(330f, 90f); lineTo(350f, 440f); lineTo(70f, 420f); close() }
            canvas.drawPath(paper, android.graphics.Paint().apply { color = android.graphics.Color.WHITE })
            // 문서로 판별되도록 종이 위에 글자 줄을 그린다.
            val ink = android.graphics.Paint().apply { color = android.graphics.Color.rgb(60, 60, 60) }
            for (row in 0 until 12) for (col in 0 until 8) {
                val x = 130f + col * 22f
                val y = 140f + row * 20f
                canvas.drawRect(x, y, x + 14f, y + 4f, ink)
            }
        }
        val docSource = File(context.cacheDir, "document.png").apply { outputStream().use { photo.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        val viewModel = viewModel(EditorInput.FileSource(docSource.absolutePath))
        // 문서 사진이라 열자마자 문서 보정을 제안한다.
        assertThat(ready(viewModel).documentSuggestion).isNotNull()
        viewModel.selectTool(ImageTool.ADJUST)
        viewModel.changeAdjustment(25f)
        viewModel.finishGesture()
        viewModel.closeTool()

        viewModel.selectTool(ImageTool.DOCUMENT)
        val quad = ready(viewModel).documentQuad!!
        // 자동으로 종이 모서리를 찾는다(왼쪽 위 약 (0.25, 0.12)).
        assertThat(quad.topLeft.x).isWithin(0.04).of(0.25)
        assertThat(quad.topLeft.y).isWithin(0.04).of(0.12)

        viewModel.moveDocumentCorner(0, -1.0, 0.1)
        assertThat(ready(viewModel).documentQuad!!.topLeft.x).isEqualTo(0.0)
        viewModel.detectDocument()

        viewModel.selectScanMode(com.naury.framekit.core.document.ScanMode.BLACK_WHITE)
        viewModel.applyDocument()
        val flattened = ready(viewModel)
        // 강한 흑백 스캔이라 종이는 흰색, 펴낸 쪽은 다시 문서 보정을 제안하지 않는다.
        val page = flattened.preview.bitmap
        assertThat(page.getPixel(page.width / 2, page.height / 2)).isEqualTo(android.graphics.Color.WHITE)
        assertThat(flattened.documentSuggestion).isNull()
        assertThat(flattened.activeTool).isNull()
        assertThat(flattened.documentRectified).isTrue()
        // 펴진 문서의 크기와 이어받은 보정 값.
        assertThat(flattened.source.metadata.uprightSize.width).isWithin(15).of(280)
        assertThat(flattened.displayed.adjustments.brightness).isWithin(1e-9).of(0.25)
        assertThat(File(context.filesDir, "documents-test").listFiles().orEmpty()).hasLength(1)

        viewModel.restoreOriginalDocument()
        val restored = ready(viewModel)
        assertThat(restored.documentRectified).isFalse()
        assertThat(restored.source.metadata.uprightSize.width).isEqualTo(400)
        assertThat(restored.displayed.adjustments.brightness).isWithin(1e-9).of(0.25)
        // 다시 쓰지 않는 중간 파일은 지운다.
        assertThat(File(context.filesDir, "documents-test").listFiles().orEmpty()).isEmpty()
    }

    @Test
    fun `crossed document corners explain instead of silently ignoring apply`() {
        val viewModel = viewModel(EditorInput.FileSource(documentPhoto("crossed.png").absolutePath))
        viewModel.selectTool(ImageTool.DOCUMENT)
        viewModel.moveDocumentCorner(0, 1.0, 1.0)
        assertThat(ready(viewModel).documentQuad!!.isUsable).isFalse()

        viewModel.applyDocument()

        assertThat(ready(viewModel).notice).isEqualTo(SessionNotice.DOCUMENT_QUAD_INVALID)
        assertThat(ready(viewModel).activeTool).isEqualTo(ImageTool.DOCUMENT)
        assertThat(ready(viewModel).documentBusy).isFalse()
    }

    @Test
    fun `text recognition confirms or rejects a document candidate`() {
        val photo = Bitmap.createBitmap(400, 500, Bitmap.Config.ARGB_8888).apply {
            val canvas = android.graphics.Canvas(this)
            canvas.drawColor(android.graphics.Color.rgb(30, 30, 30))
            canvas.drawRect(90f, 70f, 330f, 430f, android.graphics.Paint().apply { color = android.graphics.Color.WHITE })
            val ink = android.graphics.Paint().apply { color = android.graphics.Color.rgb(60, 60, 60) }
            for (row in 0 until 12) for (col in 0 until 8) canvas.drawRect(120f + col * 24f, 110f + row * 22f, 136f + col * 24f, 114f + row * 22f, ink)
        }
        val file = File(context.cacheDir, "candidate.png").apply { outputStream().use { photo.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        fun recognizer(text: String) = object : com.naury.framekit.image.ocr.TextRecognizer {
            override suspend fun recognize(image: Bitmap) = listOf(com.naury.framekit.image.ocr.RecognizedLine(text, 120f, 120f, 300f, 140f))
        }
        // 글자가 거의 없으면(장식·무늬) 문서로 제안하지 않는다.
        assertThat(ready(viewModel(EditorInput.FileSource(file.absolutePath), textRecognizer = recognizer("ab"))).documentSuggestion).isNull()
        // 글자가 충분하면 제안한다.
        val text = recognizer("자동차등록증 차량번호 191조6982 최초등록일 2022")
        assertThat(ready(viewModel(EditorInput.FileSource(file.absolutePath), textRecognizer = text)).documentSuggestion).isNotNull()
    }

    // 어두운 바탕에 비스듬한 흰 종이와 글자 줄이 있는 사진 파일.
    private fun documentPhoto(name: String): File {
        val photo = Bitmap.createBitmap(400, 500, Bitmap.Config.ARGB_8888).apply {
            val canvas = android.graphics.Canvas(this)
            canvas.drawColor(android.graphics.Color.rgb(30, 30, 30))
            val paper = android.graphics.Path().apply { moveTo(100f, 60f); lineTo(330f, 90f); lineTo(350f, 440f); lineTo(70f, 420f); close() }
            canvas.drawPath(paper, android.graphics.Paint().apply { color = android.graphics.Color.WHITE })
            val ink = android.graphics.Paint().apply { color = android.graphics.Color.rgb(60, 60, 60) }
            for (row in 0 until 12) for (col in 0 until 8) canvas.drawRect(130f + col * 22f, 140f + row * 20f, 144f + col * 22f, 144f + row * 20f, ink)
        }
        return File(context.cacheDir, name).apply { outputStream().use { photo.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    @Test
    fun `pdf editing trusts detection and scans every page at once`() {
        val pages = EditorInput.Multiple(listOf(documentPhoto("page-a.png"), sourceFile, documentPhoto("page-c.png")).map { EditorInput.FileSource(it.absolutePath) })
        // 글자 확인이 실패해도(글자 2자) PDF로 묶을 때는 감지 결과를 그대로 제안한다.
        val few = object : com.naury.framekit.image.ocr.TextRecognizer {
            override suspend fun recognize(image: Bitmap) = listOf(com.naury.framekit.image.ocr.RecognizedLine("ab", 0f, 0f, 10f, 10f))
        }
        val viewModel = viewModel(pages, export = ImageExportConfig(format = ImageFormat.PDF), textRecognizer = few)
        assertThat(viewModel.documentFirst).isTrue()
        assertThat(ready(viewModel).documentSuggestion).isNotNull()

        viewModel.selectTool(ImageTool.DOCUMENT)
        viewModel.selectScanMode(com.naury.framekit.core.document.ScanMode.GRAYSCALE)
        viewModel.scanAllPages()

        // 문서인 두 쪽만 펴고, 일반 사진은 그대로 두고 안내한다.
        val after = ready(viewModel)
        assertThat(after.documentBatch).isNull()
        assertThat(after.documentBusy).isFalse()
        assertThat(after.documentRectified).isTrue()
        assertThat(after.notice).isEqualTo(SessionNotice.DOCUMENT_BATCH_SKIPPED)
        assertThat(File(context.filesDir, "documents-test").listFiles().orEmpty()).hasLength(2)
        viewModel.selectPage(1)
        assertThat(ready(viewModel).documentRectified).isFalse()
        viewModel.selectPage(2)
        assertThat(ready(viewModel).documentRectified).isTrue()
        assertThat(ready(viewModel).source.metadata.uprightSize.width).isWithin(15).of(280)
    }

    @Test
    fun `a tap on the photo hides the controls until the next tap and tools bring them back`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        viewModel.toggleChrome()
        assertThat(ready(viewModel).chromeHidden).isTrue()
        viewModel.toggleChrome()
        assertThat(ready(viewModel).chromeHidden).isFalse()
        viewModel.toggleChrome()
        viewModel.selectTool(ImageTool.ADJUST)
        assertThat(ready(viewModel).chromeHidden).isFalse()
        // 도구가 열린 동안에는 숨기지 않는다.
        viewModel.toggleChrome()
        assertThat(ready(viewModel).chromeHidden).isFalse()
    }

    @Test
    fun `ordinary photos do not suggest the document tool`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        assertThat(ready(viewModel).documentSuggestion).isNull()
    }

    @Test
    fun `missing source shows an error and close returns the failure`() {
        val viewModel = viewModel(EditorInput.FileSource(File(context.cacheDir, "missing.png").absolutePath))
        val failed = viewModel.state.value as ImageEditorUiState.LoadFailed
        assertThat(failed.code).isEqualTo(EditorErrorCode.SOURCE_UNAVAILABLE)

        viewModel.requestClose()

        assertThat((viewModel.result.value as FrameKitResult.Failure).error.code).isEqualTo(EditorErrorCode.SOURCE_UNAVAILABLE)
    }

    @Test
    fun `disabled tools cannot be opened`() {
        val viewModel = viewModel(
            EditorInput.FileSource(sourceFile.absolutePath),
            config = ImageEditorConfig(enabledTools = setOf(ImageTool.ROTATE)),
        )

        viewModel.selectTool(ImageTool.CROP)

        assertThat(ready(viewModel).activeTool).isNull()
    }

    @Test
    fun `Q13 committed edits come back after process death without undo history`() {
        val savedState = SavedStateHandle()
        val before = viewModel(EditorInput.FileSource(sourceFile.absolutePath), savedState)
        before.selectTool(ImageTool.ROTATE)
        before.rotateRight()
        before.applyTool()

        // 같은 SavedStateHandle로 새 ViewModel을 만들면 프로세스가 다시 시작된 것과 같다.
        val after = viewModel(EditorInput.FileSource(sourceFile.absolutePath), savedState)

        val restored = ready(after)
        assertThat(restored.displayed.geometry.quarterTurns).isEqualTo(1)
        assertThat(restored.transaction.history.canUndo).isFalse()
        assertThat(restored.isDirty).isTrue()
        assertThat(restored.notice).isEqualTo(SessionNotice.RESTORED)
    }

    @Test
    fun `draft of an open tool is not restored`() {
        val savedState = SavedStateHandle()
        val before = viewModel(EditorInput.FileSource(sourceFile.absolutePath), savedState)
        before.selectTool(ImageTool.ROTATE)
        before.rotateRight()

        val after = viewModel(EditorInput.FileSource(sourceFile.absolutePath), savedState)

        assertThat(ready(after).displayed.geometry.quarterTurns).isEqualTo(0)
        assertThat(ready(after).isDirty).isFalse()
        assertThat(ready(after).notice).isNull()
    }

    @Test
    fun `a different image behind the same reference starts fresh`() {
        val savedState = SavedStateHandle()
        val before = viewModel(EditorInput.FileSource(sourceFile.absolutePath), savedState)
        before.selectTool(ImageTool.CROP)
        before.selectAspect(CropAspectRatio.Fixed(1, 1))
        before.applyTool()
        val oldSession = checkNotNull(savedState.get<String>(ImageSessionRecorder.KEY_SESSION_ID))
        writeImage(width = 300, height = 300)

        val after = viewModel(EditorInput.FileSource(sourceFile.absolutePath), savedState)

        assertThat(ready(after).isDirty).isFalse()
        assertThat(File(sessions.directory, oldSession).exists()).isFalse()
    }

    @Test
    fun `interrupted save is reported after restart`() {
        val savedState = SavedStateHandle()
        viewModel(EditorInput.FileSource(sourceFile.absolutePath), savedState)
        val id = checkNotNull(savedState.get<String>(ImageSessionRecorder.KEY_SESSION_ID))
        val record = checkNotNull(sessions.load(id))
        sessions.saveSnapshot(id, record.snapshot, exportInProgress = true)

        val after = viewModel(EditorInput.FileSource(sourceFile.absolutePath), savedState)

        assertThat(ready(after).notice).isEqualTo(SessionNotice.EXPORT_INTERRUPTED)
        assertThat(sessions.load(id)?.exportWasInterrupted).isFalse()
    }

    @Test
    fun `Q14 lost source can be chosen again and is restored only if it is the same image`() {
        val savedState = SavedStateHandle()
        val uri = Uri.fromFile(sourceFile)
        val before = viewModel(EditorInput.Pick(), savedState)
        before.onPicked(uri)
        before.selectTool(ImageTool.ROTATE)
        before.flipVertical()
        before.applyTool()
        val original = sourceFile.readBytes()
        sourceFile.delete()

        val after = viewModel(EditorInput.Pick(), savedState)
        val failed = after.state.value as ImageEditorUiState.LoadFailed
        assertThat(failed.code).isEqualTo(EditorErrorCode.SOURCE_UNAVAILABLE)
        assertThat(failed.canChooseAnother).isTrue()

        sourceFile.writeBytes(original)
        after.chooseAnother()
        after.onPicked(uri)

        assertThat(ready(after).displayed.geometry.flipY).isTrue()
    }

    @Test
    fun `finishing the editor deletes its session`() {
        val savedState = SavedStateHandle()
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath), savedState)
        val id = checkNotNull(savedState.get<String>(ImageSessionRecorder.KEY_SESSION_ID))

        viewModel.save()

        assertThat(viewModel.result.value).isInstanceOf(FrameKitResult.Success::class.java)
        assertThat(File(sessions.directory, id).exists()).isFalse()
        assertThat(savedState.contains(ImageSessionRecorder.KEY_SESSION_ID)).isFalse()
    }

    @Test
    fun `adjustment drag is one undo step and survives in the export`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        viewModel.selectTool(ImageTool.ADJUST)
        viewModel.selectAdjustment(AdjustmentKind.SATURATION)
        listOf(-10f, -40f, -80f, -100f).forEach(viewModel::changeAdjustment)
        viewModel.finishGesture()

        val history = ready(viewModel).transaction.history
        assertThat(history.past).hasSize(1)
        assertThat(history.current.adjustments.saturation).isEqualTo(-1.0)

        viewModel.closeTool()
        viewModel.save()
        val exported = BitmapFactory.decodeFile(publishedFiles().single().absolutePath)
        val pixel = exported.getPixel(10, 100)
        assertThat(Color.red(pixel)).isWithin(2).of(Color.green(pixel))
    }

    @Test
    fun `filter selection and intensity drag are separate undo steps`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        viewModel.selectTool(ImageTool.FILTER)

        viewModel.selectFilter("bright")
        assertThat(ready(viewModel).displayed.filter).isEqualTo(FilterSelection("bright", 1.0))
        viewModel.changeFilterIntensity(70f)
        viewModel.changeFilterIntensity(40f)
        viewModel.finishGesture()

        assertThat(ready(viewModel).displayed.filter.intensity).isWithin(1e-9).of(0.4)
        assertThat(ready(viewModel).transaction.history.past).hasSize(2)
        viewModel.undo()
        assertThat(ready(viewModel).displayed.filter.intensity).isEqualTo(1.0)
    }

    @Test
    fun `effects render a preview bitmap and plain projects draw directly`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        viewModel.onViewportSize(400, 300)
        assertThat(viewModel.renderedPreview.value).isNull()

        viewModel.selectTool(ImageTool.FILTER)
        viewModel.selectFilter("mono")

        val rendered = checkNotNull(viewModel.renderedPreview.value)
        assertThat(rendered.bitmap.width).isAtMost(400)
        assertThat(Color.red(rendered.bitmap.getPixel(5, rendered.bitmap.height / 2)))
            .isEqualTo(Color.green(rendered.bitmap.getPixel(5, rendered.bitmap.height / 2)))
        assertThat(viewModel.filterThumbnails.value.keys).containsAtLeast("original", "bright", "mono")
    }

    @Test
    fun `back in an immediate tool asks first and applying keeps the edits`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        viewModel.selectTool(ImageTool.ADJUST)
        viewModel.changeAdjustment(30f)
        viewModel.finishGesture()

        viewModel.onBack()
        assertThat(ready(viewModel).showDraftDialog).isTrue()
        viewModel.applyDraftFromDialog()

        assertThat(ready(viewModel).activeTool).isNull()
        assertThat(ready(viewModel).displayed.adjustments.brightness).isWithin(1e-9).of(0.3)
    }

    @Test
    fun `cancelling an immediate tool restores the state before it was opened`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        viewModel.selectTool(ImageTool.ADJUST)
        viewModel.changeAdjustment(10f)
        viewModel.finishGesture()
        viewModel.closeTool()

        viewModel.selectTool(ImageTool.ADJUST)
        viewModel.changeAdjustment(40f)
        viewModel.finishGesture()
        viewModel.selectAdjustment(com.naury.framekit.core.effect.AdjustmentKind.CONTRAST)
        viewModel.changeAdjustment(20f)
        viewModel.finishGesture()

        viewModel.onBack()
        viewModel.discardDraftFromDialog()

        val state = ready(viewModel)
        assertThat(state.activeTool).isNull()
        // 이번에 연 도구에서 바꾼 두 값은 되돌아가고, 그 전에 적용한 밝기는 남는다.
        assertThat(state.displayed.adjustments.brightness).isWithin(1e-9).of(0.1)
        assertThat(state.displayed.adjustments.contrast).isWithin(1e-9).of(0.0)

        // 바꾼 게 없으면 묻지 않고 닫는다.
        viewModel.selectTool(ImageTool.FILTER)
        viewModel.onBack()
        assertThat(ready(viewModel).showDraftDialog).isFalse()
        assertThat(ready(viewModel).activeTool).isNull()
    }

    @Test
    fun `adding a sticker and moving it are separate undo steps with center snapping`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        viewModel.selectTool(ImageTool.STICKER)
        viewModel.addSticker(EmojiCatalog.assetId("🎉"))
        val id = checkNotNull(ready(viewModel).selectedOverlayId)
        viewModel.closeTool()

        viewModel.beginOverlayGesture(id)
        viewModel.updateOverlayGesture(0.2, 0.0, 2.0, 1.0, 0.01, 0.01)
        viewModel.updateOverlayGesture(0.3, 0.005, 2.0, 2.0, 0.01, 0.01)
        viewModel.finishOverlayGesture()

        val sticker = ready(viewModel).displayed.overlays.single()
        assertThat(sticker.transform.center.x).isWithin(1e-9).of(0.8)
        assertThat(sticker.transform.center.y).isEqualTo(0.5)
        assertThat(sticker.transform.scale).isEqualTo(2.0)
        assertThat(sticker.transform.rotationDegrees).isEqualTo(0.0)
        assertThat(ready(viewModel).transaction.history.past).hasSize(2)
    }

    @Test
    fun `overlay order nudge and size change are single undo steps`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        viewModel.addSticker(EmojiCatalog.assetId("😀"))
        val first = ready(viewModel).selectedOverlayId!!
        viewModel.addSticker(EmojiCatalog.assetId("🎉"))

        viewModel.reorderOverlay(first, 1)
        assertThat(ready(viewModel).displayed.overlays.last().id).isEqualTo(first)
        // 맨 앞에서 더 앞으로는 가지 않고 기록도 남기지 않는다.
        val steps = ready(viewModel).transaction.history.past.size
        viewModel.reorderOverlay(first, 1)
        assertThat(ready(viewModel).transaction.history.past).hasSize(steps)

        viewModel.nudgeOverlay(first, 0.02, -0.02)
        viewModel.scaleOverlay(first, 1.1)
        val moved = ready(viewModel).displayed.overlays.first { it.id == first }.transform
        assertThat(moved.center.x).isWithin(1e-9).of(0.52)
        assertThat(moved.center.y).isWithin(1e-9).of(0.48)
        assertThat(moved.scale).isWithin(1e-9).of(1.1)
        assertThat(ready(viewModel).transaction.history.past).hasSize(steps + 2)
    }

    @Test
    fun `duplicate and delete edit the overlay list`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        viewModel.selectTool(ImageTool.STICKER)
        viewModel.addSticker(EmojiCatalog.assetId("⭐"))
        viewModel.closeTool()
        val id = checkNotNull(ready(viewModel).selectedOverlayId)

        viewModel.duplicateOverlay(id)
        assertThat(ready(viewModel).displayed.overlays).hasSize(2)
        viewModel.deleteOverlay(id)

        assertThat(ready(viewModel).displayed.overlays.map { it.id }).doesNotContain(id)
        assertThat(ready(viewModel).displayed.overlays).hasSize(1)
    }

    @Test
    fun `text edit session is one undo step and blank text is dropped`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))

        viewModel.selectTool(ImageTool.TEXT)
        viewModel.applyTool()
        assertThat(ready(viewModel).displayed.overlays).isEmpty()
        assertThat(ready(viewModel).transaction.history.canUndo).isFalse()

        viewModel.selectTool(ImageTool.TEXT)
        viewModel.updateText("안")
        viewModel.updateText("안녕")
        viewModel.updateTextStyle { it.copy(colorArgb = Color.RED) }
        viewModel.applyTool()

        val text = ready(viewModel).displayed.overlays.single() as ImageOverlay.Text
        assertThat(text.text).isEqualTo("안녕")
        assertThat(text.style.colorArgb).isEqualTo(Color.RED)
        assertThat(ready(viewModel).transaction.history.past).hasSize(1)

        viewModel.editText(text.id)
        viewModel.updateText("바뀜")
        viewModel.cancelTool()
        assertThat((ready(viewModel).displayed.overlays.single() as ImageOverlay.Text).text).isEqualTo("안녕")
    }

    @Test
    fun `one stroke is one undo step and close points are skipped`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        viewModel.selectTool(ImageTool.DRAW)

        viewModel.beginStroke(0.1, 0.1, 1.0)
        viewModel.extendStroke(0.1001, 0.1001, 1.0, 0.01, 0.01)
        viewModel.extendStroke(0.3, 0.3, 1.0, 0.01, 0.01)
        viewModel.extendStroke(0.5, 0.2, 1.0, 0.01, 0.01)
        viewModel.finishStroke()

        val stroke = ready(viewModel).displayed.drawing.single()
        assertThat(stroke.points).hasSize(3)
        assertThat(ready(viewModel).transaction.history.past).hasSize(1)
        viewModel.undo()
        assertThat(ready(viewModel).displayed.drawing).isEmpty()
    }

    @Test
    fun `dragging draws a selected shape in one undo step and tiny drags leave nothing`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        viewModel.selectTool(ImageTool.DRAW)
        viewModel.updateBrush { it.copy(shapes = true, shape = ShapeKind.RECTANGLE) }

        viewModel.beginShape(0.5, 0.5)
        viewModel.dragShape(0.502, 0.501, 2.0)
        viewModel.finishShape()
        assertThat(ready(viewModel).displayed.overlays).isEmpty()
        assertThat(ready(viewModel).transaction.history.canUndo).isFalse()

        // 시작 모서리(0.6, 0.6)를 고정한 채 왼쪽 위로 끈다. 처음에는 1:1로 그린다(캔버스가 가로 2배라 가로 0.3 = 세로 0.6).
        viewModel.beginShape(0.6, 0.6)
        viewModel.dragShape(0.2, 0.3, 2.0)
        viewModel.dragShape(0.3, 0.2, 2.0)
        viewModel.finishShape()

        val shape = ready(viewModel).displayed.overlays.single() as ImageOverlay.Shape
        assertThat(shape.widthRatio).isWithin(1e-9).of(0.3)
        assertThat(shape.heightRatio).isWithin(1e-9).of(0.6)
        assertThat(shape.transform.center.x).isWithin(1e-9).of(0.45)
        assertThat(shape.transform.center.y).isWithin(1e-9).of(0.3)
        assertThat(ready(viewModel).selectedOverlayId).isEqualTo(shape.id)
        assertThat(ready(viewModel).transaction.history.past).hasSize(1)
        viewModel.undo()
        assertThat(ready(viewModel).displayed.overlays).isEmpty()
    }

    @Test
    fun `resize handle changes width and height separately keeping the opposite corner`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        viewModel.selectTool(ImageTool.DRAW)
        viewModel.updateBrush { it.copy(shapes = true, shape = ShapeKind.RECTANGLE, shapeFill = ShapeFill.FILLED) }
        viewModel.beginShape(0.2, 0.2)
        viewModel.dragShape(0.4, 0.6, 2.0)
        viewModel.finishShape()
        val drawn = ready(viewModel).displayed.overlays.single() as ImageOverlay.Shape
        assertThat(drawn.widthRatio * 2).isWithin(1e-9).of(drawn.heightRatio)

        // 채운 도형은 틀과 상자가 같다. 오른쪽으로만 늘리면 높이와 왼쪽 위 모서리는 그대로다.
        viewModel.beginShapeResize(drawn.id)
        viewModel.resizeShape(0.1, 0.0, 2.0)
        viewModel.resizeShape(0.3, 0.0, 2.0)
        viewModel.finishOverlayGesture()
        val wide = ready(viewModel).displayed.overlays.single() as ImageOverlay.Shape
        assertThat(wide.widthRatio).isWithin(1e-9).of(drawn.widthRatio + 0.3)
        assertThat(wide.heightRatio).isWithin(1e-9).of(drawn.heightRatio)
        assertThat(wide.transform.center.x - wide.widthRatio / 2).isWithin(1e-9).of(0.2)
        assertThat(wide.transform.center.y - wide.heightRatio / 2).isWithin(1e-9).of(0.2)
        assertThat(ready(viewModel).transaction.history.past).hasSize(2)

        // 거의 정사각형으로 되돌리면 정사각형으로 맞춘다.
        viewModel.beginShapeResize(drawn.id)
        viewModel.resizeShape(-0.29, 0.0, 2.0)
        viewModel.finishOverlayGesture()
        val square = ready(viewModel).displayed.overlays.single() as ImageOverlay.Shape
        assertThat(square.widthRatio * 2).isWithin(1e-9).of(square.heightRatio)
    }

    @Test
    fun `arrows snap to 45 degrees and the end handle keeps the start point`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        viewModel.selectTool(ImageTool.DRAW)
        viewModel.updateBrush { it.copy(shapes = true, shape = ShapeKind.ARROW) }
        viewModel.beginShape(0.5, 0.5)
        viewModel.dragShape(0.6, 0.71, 2.0)
        viewModel.finishShape()
        val arrow = ready(viewModel).displayed.overlays.single() as ImageOverlay.Shape
        assertThat(arrow.kind).isEqualTo(ShapeKind.ARROW)
        assertThat(arrow.transform.rotationDegrees).isWithin(1e-9).of(45.0)
        assertThat(arrow.heightRatio).isEqualTo(0.0)

        // 끝점을 왼쪽 아래로 옮기면 시작점(0.5, 0.5)을 지나는 135도 선이 된다.
        viewModel.beginShapeResize(arrow.id)
        viewModel.resizeShape(-0.2, 0.0, 2.0)
        viewModel.finishOverlayGesture()
        val turned = ready(viewModel).displayed.overlays.single() as ImageOverlay.Shape
        assertThat(turned.transform.rotationDegrees).isWithin(1e-9).of(135.0)
        val radians = Math.toRadians(turned.transform.rotationDegrees)
        val half = turned.widthRatio * 2 / 2
        assertThat(turned.transform.center.x - Math.cos(radians) * half / 2).isWithin(1e-9).of(0.5)
        assertThat(turned.transform.center.y - Math.sin(radians) * half).isWithin(1e-9).of(0.5)
    }

    @Test
    fun `changing style while a shape is selected restyles it and sliders commit once`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        viewModel.selectTool(ImageTool.DRAW)
        viewModel.updateBrush { it.copy(shapes = true, shape = ShapeKind.RECTANGLE) }
        viewModel.beginShape(0.2, 0.2)
        viewModel.dragShape(0.6, 0.7, 1.0)
        viewModel.finishShape()

        viewModel.updateBrush { it.copy(colorArgb = 0xFFFF0000.toInt(), shapeFill = ShapeFill.FILLED, shape = ShapeKind.STAR) }
        viewModel.updateBrush(commit = false) { it.copy(opacity = 0.6) }
        viewModel.updateBrush(commit = false) { it.copy(opacity = 0.5) }
        viewModel.finishBrushChange()

        val shape = ready(viewModel).displayed.overlays.single() as ImageOverlay.Shape
        assertThat(shape.kind).isEqualTo(ShapeKind.STAR)
        assertThat(shape.style.colorArgb).isEqualTo(0xFFFF0000.toInt())
        assertThat(shape.style.filled).isTrue()
        assertThat(shape.transform.opacity).isEqualTo(0.5)
        // 그리기 1 + 모양 바꾸기 1 + 슬라이더 1
        assertThat(ready(viewModel).transaction.history.past).hasSize(3)

        // 선 종류로 바꾸면 상자 도형은 그대로 두고 선택만 푼다.
        viewModel.updateBrush { it.copy(shape = ShapeKind.LINE) }
        assertThat((ready(viewModel).displayed.overlays.single() as ImageOverlay.Shape).kind).isEqualTo(ShapeKind.STAR)
        assertThat(ready(viewModel).selectedOverlayId).isNull()

        // 다시 고르면 패널이 그 도형의 모양을 보여 준다.
        viewModel.selectOverlay(shape.id)
        assertThat(ready(viewModel).brush.shape).isEqualTo(ShapeKind.STAR)
        assertThat(ready(viewModel).brush.shapeFill).isEqualTo(ShapeFill.FILLED)
    }

    @Test
    fun `filled shape is drawn into the exported file`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        viewModel.selectTool(ImageTool.DRAW)
        viewModel.updateBrush { it.copy(shapes = true, shape = ShapeKind.RECTANGLE, shapeFill = ShapeFill.FILLED, colorArgb = 0xFF00FF00.toInt()) }
        viewModel.beginShape(0.1, 0.1)
        viewModel.dragShape(0.9, 0.9, 2.0)
        viewModel.finishShape()
        viewModel.closeTool()

        viewModel.save()

        val exported = BitmapFactory.decodeFile(publishedFiles().single().absolutePath)
        val center = exported.getPixel(exported.width / 2, exported.height / 2)
        assertThat(Color.green(center)).isGreaterThan(200)
        assertThat(Color.red(center)).isLessThan(60)
    }

    @Test
    fun `privacy rectangle is one undo step and tiny rectangles are ignored`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        viewModel.selectTool(ImageTool.PRIVACY)
        viewModel.updatePrivacy { it.copy(shape = PrivacyShape.RECTANGLE) }

        viewModel.beginStroke(0.5, 0.5, 1.0)
        viewModel.extendStroke(0.502, 0.501, 1.0, 0.0, 0.0)
        viewModel.finishStroke()
        assertThat(ready(viewModel).displayed.privacyMasks).isEmpty()
        assertThat(ready(viewModel).transaction.history.canUndo).isFalse()

        viewModel.beginStroke(0.6, 0.6, 1.0)
        viewModel.extendStroke(0.3, 0.2, 1.0, 0.0, 0.0)
        viewModel.finishStroke()

        val mask = ready(viewModel).displayed.privacyMasks.single()
        assertThat((mask.shape as MaskShape.Rectangle).rect).isEqualTo(RectN(0.3, 0.2, 0.6, 0.6))
        assertThat(ready(viewModel).transaction.history.past).hasSize(1)
    }

    @Test
    fun `mosaic mask is applied to the exported file`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        viewModel.selectTool(ImageTool.PRIVACY)
        viewModel.updatePrivacy { it.copy(shape = PrivacyShape.RECTANGLE, mosaic = true, strength = 1.0) }
        // 왼쪽 빨강과 오른쪽 파랑 경계를 가로지르는 사각형: 경계 블록은 두 색의 평균이 된다.
        viewModel.beginStroke(0.0, 0.0, 1.0)
        viewModel.extendStroke(1.0, 1.0, 1.0, 0.0, 0.0)
        viewModel.finishStroke()
        viewModel.closeTool()

        viewModel.save()

        val exported = BitmapFactory.decodeFile(publishedFiles().single().absolutePath)
        // 블록 16px(짧은 변 200 × 0.08). x=192..207 블록은 빨강(<200)과 파랑(≥200)이 반씩 섞인다.
        val mixed = exported.getPixel(200, 100)
        assertThat(Color.red(mixed)).isIn(90..170)
        assertThat(Color.blue(mixed)).isIn(90..170)
        assertThat(exported.getPixel(193, 100)).isEqualTo(exported.getPixel(206, 100))
    }

    @Test
    fun `background removal is one undo step and exports a transparent PNG`() {
        val viewModel = viewModel(
            EditorInput.FileSource(sourceFile.absolutePath),
            export = ImageExportConfig(format = ImageFormat.PNG),
            remover = LeftHalfRemover(),
        )
        assertThat(viewModel.cutoutAvailable).isTrue()
        viewModel.selectTool(ImageTool.CUTOUT)

        viewModel.removeBackground()

        assertThat(ready(viewModel).displayed.cutout).isNotNull()
        assertThat(ready(viewModel).transaction.history.past).hasSize(1)
        viewModel.closeTool()
        viewModel.save()
        val exported = BitmapFactory.decodeFile(publishedFiles().single().absolutePath)
        assertThat(Color.alpha(exported.getPixel(20, 100))).isEqualTo(255)
        assertThat(Color.alpha(exported.getPixel(380, 100))).isEqualTo(0)
    }

    @Test
    fun `restore background and model errors`() {
        val working = viewModel(EditorInput.FileSource(sourceFile.absolutePath), remover = LeftHalfRemover())
        working.removeBackground()
        working.restoreBackground()
        assertThat(ready(working).displayed.cutout).isNull()
        working.undo()
        assertThat(ready(working).displayed.cutout).isNotNull()

        val unavailable = viewModel(
            EditorInput.FileSource(sourceFile.absolutePath),
            remover = object : BackgroundRemover {
                override suspend fun subjectMask(image: Bitmap): Bitmap = throw FrameKitException(EditorErrorCode.UNSUPPORTED_OPERATION)
            },
        )
        unavailable.removeBackground()
        assertThat(ready(unavailable).cutoutStatus).isEqualTo(CutoutStatus.Failed(EditorErrorCode.UNSUPPORTED_OPERATION))
        assertThat(ready(unavailable).displayed.cutout).isNull()

        val missing = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        assertThat(missing.cutoutAvailable).isFalse()
    }

    @Test
    fun `missing model asks before downloading and removes background once ready`() {
        val remover = DownloadingRemover()
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath), remover = remover)
        viewModel.selectTool(ImageTool.CUTOUT)
        assertThat(ready(viewModel).cutoutStatus).isEqualTo(CutoutStatus.ModelNeedsDownload)
        // 데이터 사용을 묻기 전에는 받지 않는다.
        viewModel.requestModelDownload()
        assertThat(ready(viewModel).showModelDownloadDialog).isTrue()
        assertThat(remover.downloads).isEqualTo(0)

        viewModel.confirmModelDownload()
        assertThat(ready(viewModel).showModelDownloadDialog).isFalse()
        assertThat(remover.downloads).isEqualTo(1)
        // 다 받으면 따로 누르지 않아도 배경을 지운다.
        assertThat(ready(viewModel).displayed.cutout).isNotNull()
        assertThat(ready(viewModel).cutoutStatus).isNull()
    }

    @Test
    fun `unfinished download resumes when the tool opens again`() {
        val remover = DownloadingRemover(initial = OnDeviceModelState.Downloading(10, 100))
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath), remover = remover)
        viewModel.selectTool(ImageTool.CUTOUT)
        // 앱이 중간에 끝났던 내려받기는 다시 묻지 않고 이어서 따라가고, 다 받으면 화면 그대로 배경을 지운다.
        assertThat(remover.downloads).isEqualTo(1)
        assertThat(ready(viewModel).cutoutStatus).isNull()
        assertThat(ready(viewModel).displayed.cutout).isNotNull()
    }

    @Test
    fun `failed download can be retried and devices without play services explain why`() {
        val offline = DownloadingRemover(result = OnDeviceModelState.DownloadFailed(OnDeviceModelState.Failure.NO_NETWORK))
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath), remover = offline)
        viewModel.selectTool(ImageTool.CUTOUT)
        viewModel.confirmModelDownload()
        assertThat(ready(viewModel).cutoutStatus).isEqualTo(CutoutStatus.ModelDownloadFailed(noNetwork = true))
        viewModel.retryModelDownload()
        assertThat(offline.downloads).isEqualTo(2)

        val noGms = viewModel(
            EditorInput.FileSource(sourceFile.absolutePath),
            remover = DownloadingRemover(initial = OnDeviceModelState.Unavailable(OnDeviceModelState.Unsupported.NO_PLAY_SERVICES)),
        )
        noGms.selectTool(ImageTool.CUTOUT)
        assertThat(ready(noGms).cutoutStatus).isEqualTo(CutoutStatus.NoPlayServices)
        noGms.removeBackground()
        assertThat(ready(noGms).displayed.cutout).isNull()
    }

    @Test
    fun `background removal in progress keeps the tool and page until it finishes`() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val slow = object : BackgroundRemover {
            override suspend fun subjectMask(image: Bitmap): Bitmap {
                gate.await()
                return LeftHalfRemover().subjectMask(image)
            }
        }
        val inputs = EditorInput.Multiple(listOf(EditorInput.FileSource(sourceFile.absolutePath), EditorInput.FileSource(secondPhoto().absolutePath)))
        val viewModel = viewModel(inputs, remover = slow)
        viewModel.selectTool(ImageTool.CUTOUT)
        viewModel.removeBackground()
        assertThat(ready(viewModel).cutoutStatus).isEqualTo(CutoutStatus.Processing)

        viewModel.onBack()
        viewModel.selectPage(1)
        assertThat(ready(viewModel).activeTool).isEqualTo(ImageTool.CUTOUT)
        assertThat(ready(viewModel).pageIndex).isEqualTo(0)

        gate.complete(Unit)
        assertThat(ready(viewModel).displayed.cutout).isNotNull()
        viewModel.closeTool()
        viewModel.selectPage(1)
        assertThat(ready(viewModel).displayed.cutout).isNull()
    }

    /** 처음에는 [initial] 상태이고, 내려받기를 부르면 진행 상황을 낸 뒤 [result]로 끝나는 가짜 배경 제거기. */
    private class DownloadingRemover(
        private var initial: OnDeviceModelState = OnDeviceModelState.NeedsDownload,
        private val result: OnDeviceModelState = OnDeviceModelState.Ready,
    ) : BackgroundRemover {
        var downloads = 0

        override suspend fun modelState(): OnDeviceModelState = initial

        override fun downloadModel(): Flow<OnDeviceModelState> = flow {
            downloads++
            emit(OnDeviceModelState.Downloading(50, 100))
            if (result == OnDeviceModelState.Ready) initial = OnDeviceModelState.Ready
            emit(result)
        }

        override suspend fun subjectMask(image: Bitmap): Bitmap = LeftHalfRemover().subjectMask(image)
    }

    private class LeftHalfRemover : BackgroundRemover {
        override suspend fun subjectMask(image: Bitmap): Bitmap = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until height) for (x in 0 until width / 2) setPixel(x, y, Color.WHITE)
        }
    }

    @Test
    fun `rotation snaps to right angles within three degrees`() {
        assertThat(OverlayEditing.snapRotation(88.0)).isEqualTo(90.0)
        assertThat(OverlayEditing.snapRotation(-2.5)).isEqualTo(0.0)
        assertThat(OverlayEditing.snapRotation(45.0)).isEqualTo(45.0)
        assertThat(OverlayEditing.snapRotation(359.0)).isEqualTo(0.0)
        assertThat(OverlayEditing.snapRotation(-178.0)).isEqualTo(180.0)
    }

    private fun secondPhoto(): File = File(context.cacheDir, "second.png").also { file ->
        val bitmap = Bitmap.createBitmap(120, 240, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun `several photos keep their own edits when switching pages and save one file each`() {
        val inputs = EditorInput.Multiple(listOf(EditorInput.FileSource(sourceFile.absolutePath), EditorInput.FileSource(secondPhoto().absolutePath)))
        val viewModel = viewModel(inputs)
        assertThat(ready(viewModel).pageCount).isEqualTo(2)

        viewModel.selectTool(ImageTool.CROP)
        viewModel.selectAspect(CropAspectRatio.Fixed(1, 1))
        viewModel.applyTool()
        viewModel.selectPage(1)
        assertThat(ready(viewModel).pageIndex).isEqualTo(1)
        assertThat(ready(viewModel).isDirty).isFalse()
        viewModel.selectPage(0)
        assertThat(ready(viewModel).isDirty).isTrue()

        viewModel.save()

        val result = viewModel.result.value as FrameKitResult.Success
        assertThat(result.outputs.map { it.width to it.height }).containsExactly(200 to 200, 120 to 240).inOrder()
        assertThat(publishedFiles()).hasSize(2)
    }

    @Test
    fun `edits on another page survive process death in close prompt and save`() {
        val savedState = SavedStateHandle()
        val inputs = EditorInput.Multiple(listOf(EditorInput.FileSource(sourceFile.absolutePath), EditorInput.FileSource(secondPhoto().absolutePath)))
        val before = viewModel(inputs, savedState)
        before.selectPage(1)
        before.selectTool(ImageTool.ROTATE)
        before.rotateRight()
        before.applyTool()
        before.selectPage(0)

        // 지금 쪽(0)은 편집하지 않았어도 다른 쪽의 편집 때문에 닫기 전에 묻는다.
        val after = viewModel(inputs, savedState)
        assertThat(ready(after).pageIndex).isEqualTo(0)
        after.requestClose()
        assertThat(ready(after).showDiscardDialog).isTrue()
        after.dismissDiscard()

        after.save()
        val result = after.result.value as FrameKitResult.Success
        assertThat(result.outputs.map { it.width to it.height }).containsExactly(400 to 200, 240 to 120).inOrder()
    }

    @Test
    fun `shared watermark reaches pages opened after process death`() {
        val savedState = SavedStateHandle()
        val inputs = EditorInput.Multiple(listOf(EditorInput.FileSource(sourceFile.absolutePath), EditorInput.FileSource(secondPhoto().absolutePath)))
        val before = viewModel(inputs, savedState)
        before.selectTool(ImageTool.WATERMARK)
        before.updateWatermark { it.copy(text = "© Naury") }
        before.applyTool()

        val after = viewModel(inputs, savedState)
        after.selectPage(1)

        assertThat(ready(after).transaction.history.current.watermark?.text).isEqualTo("© Naury")
    }

    @Test
    fun `pages can be reordered removed and combined into one pdf`() {
        val inputs = EditorInput.Multiple(listOf(EditorInput.FileSource(sourceFile.absolutePath), EditorInput.FileSource(secondPhoto().absolutePath)))
        val viewModel = viewModel(inputs, export = ImageExportConfig(format = ImageFormat.PDF))
        viewModel.movePage(viewModel.pageIds[0], 1)
        assertThat(ready(viewModel).pageIndex).isEqualTo(1)

        viewModel.save()

        val result = viewModel.result.value as FrameKitResult.Success
        assertThat(result.outputs).hasSize(1)
        assertThat(result.output.pageCount).isEqualTo(2)
        assertThat(result.output.mimeType).isEqualTo("application/pdf")
        // 순서를 바꿔 세로 사진(120×240)이 첫 쪽이므로 A4 세로다.
        assertThat(result.output.height).isGreaterThan(result.output.width)
    }

    @Test
    fun `moving another page keeps the open page selected`() {
        val inputs = EditorInput.Multiple(listOf(EditorInput.FileSource(sourceFile.absolutePath), EditorInput.FileSource(secondPhoto().absolutePath)))
        val viewModel = viewModel(inputs)
        val first = viewModel.pageIds[0]
        val second = viewModel.pageIds[1]

        viewModel.movePage(second, 0)

        assertThat(viewModel.pageIds).containsExactly(second, first).inOrder()
        assertThat(ready(viewModel).pageIndex).isEqualTo(1)
        viewModel.movePage(second, 5)
        viewModel.movePage("missing", 1)
        assertThat(viewModel.pageIds).containsExactly(second, first).inOrder()
    }

    @Test
    fun `removing a page keeps at least one and marks the session changed`() {
        val inputs = EditorInput.Multiple(listOf(EditorInput.FileSource(sourceFile.absolutePath), EditorInput.FileSource(secondPhoto().absolutePath)))
        val viewModel = viewModel(inputs)

        viewModel.removeCurrentPage()
        viewModel.removeCurrentPage()

        assertThat(ready(viewModel).pageCount).isEqualTo(1)
        viewModel.requestClose()
        assertThat(ready(viewModel).showDiscardDialog).isTrue()
    }

    @Test
    fun `removing an edited page asks first`() {
        val inputs = EditorInput.Multiple(listOf(EditorInput.FileSource(sourceFile.absolutePath), EditorInput.FileSource(secondPhoto().absolutePath)))
        val viewModel = viewModel(inputs)
        viewModel.selectTool(ImageTool.ROTATE)
        viewModel.rotateRight()
        viewModel.applyTool()

        viewModel.removeCurrentPage()
        assertThat(ready(viewModel).showRemovePageDialog).isTrue()
        viewModel.dismissRemovePage()
        assertThat(ready(viewModel).pageCount).isEqualTo(2)

        viewModel.removeCurrentPage()
        viewModel.confirmRemovePage()
        assertThat(ready(viewModel).pageCount).isEqualTo(1)
        assertThat(ready(viewModel).showRemovePageDialog).isFalse()
        assertThat(ready(viewModel).source.metadata.uprightSize.width).isEqualTo(120)
    }

    @Test
    fun `captured photo opens and an empty capture cancels`() {
        val target = File(context.cacheDir, "framekit/captures/test.jpg").apply { parentFile?.mkdirs(); delete() }
        val viewModel = viewModel(EditorInput.Capture(), captureFile = { target to Uri.fromFile(target) })
        assertThat(viewModel.state.value).isEqualTo(ImageEditorUiState.AwaitingSource(SourceMode.Capture))
        assertThat(viewModel.prepareCapture()).isEqualTo(Uri.fromFile(target))
        sourceFile.copyTo(target, overwrite = true)

        viewModel.onCaptured(true)
        assertThat(ready(viewModel).source.metadata.uprightSize.width).isEqualTo(400)

        val empty = viewModel(EditorInput.Capture(), captureFile = { target to Uri.fromFile(target) })
        empty.prepareCapture()
        target.delete()
        empty.onCaptured(false)
        assertThat(empty.result.value).isEqualTo(FrameKitResult.Cancelled)
    }

    @Test
    fun `watermark tool session is one undo step and opening it alone changes nothing`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))

        viewModel.selectTool(ImageTool.WATERMARK)
        assertThat(ready(viewModel).hasDraftChanges).isFalse()
        viewModel.updateWatermark { it.copy(text = "© Naury") }
        viewModel.updateWatermark { it.copy(pattern = WatermarkPattern.TILE) }
        listOf(0.3, 0.5, 0.4).forEach { opacity -> viewModel.updateWatermark { it.copy(opacity = opacity) } }
        viewModel.applyTool()

        val history = ready(viewModel).transaction.history
        assertThat(history.past).hasSize(1)
        assertThat(history.current.watermark?.text).isEqualTo("© Naury")
        assertThat(history.current.watermark?.pattern).isEqualTo(WatermarkPattern.TILE)
    }

    @Test
    fun `blank watermark text or remove leaves no watermark`() {
        val viewModel = viewModel(EditorInput.FileSource(sourceFile.absolutePath))
        viewModel.selectTool(ImageTool.WATERMARK)
        viewModel.applyTool()
        assertThat(ready(viewModel).transaction.history.current.watermark).isNull()
        assertThat(ready(viewModel).isDirty).isFalse()

        viewModel.selectTool(ImageTool.WATERMARK)
        viewModel.updateWatermark { it.copy(text = "draft") }
        viewModel.applyTool()
        viewModel.selectTool(ImageTool.WATERMARK)
        viewModel.removeWatermark()

        assertThat(ready(viewModel).activeTool).isNull()
        assertThat(ready(viewModel).transaction.history.current.watermark).isNull()
    }

    @Test
    fun `host watermark prefills the tool and applyOnOpen starts with it without being dirty`() {
        val prefill = viewModel(
            EditorInput.FileSource(sourceFile.absolutePath),
            config = ImageEditorConfig(watermark = WatermarkConfig(text = "@shop", pattern = WatermarkPattern.BAND)),
        )
        assertThat(ready(prefill).transaction.history.current.watermark).isNull()
        prefill.selectTool(ImageTool.WATERMARK)
        assertThat(ready(prefill).displayed.watermark?.text).isEqualTo("@shop")
        assertThat(ready(prefill).displayed.watermark?.pattern).isEqualTo(WatermarkPattern.BAND)

        val applied = viewModel(
            EditorInput.FileSource(sourceFile.absolutePath),
            config = ImageEditorConfig(watermark = WatermarkConfig(text = "@shop", applyOnOpen = true)),
        )
        assertThat(ready(applied).transaction.history.current.watermark?.text).isEqualTo("@shop")
        assertThat(ready(applied).isDirty).isFalse()
    }

    @Test
    fun `locked watermark cannot be opened and is saved`() {
        val viewModel = viewModel(
            EditorInput.FileSource(sourceFile.absolutePath),
            config = ImageEditorConfig(watermark = WatermarkConfig(text = "SAMPLE", applyOnOpen = true, locked = true)),
        )

        viewModel.selectTool(ImageTool.WATERMARK)
        assertThat(ready(viewModel).activeTool).isNull()
        viewModel.save()

        assertThat(viewModel.result.value).isInstanceOf(FrameKitResult.Success::class.java)
        assertThat(ready(viewModel).transaction.history.current.watermark?.text).isEqualTo("SAMPLE")
    }

    @Test
    fun `watermark set on one photo goes on every photo`() {
        val inputs = EditorInput.Multiple(listOf(EditorInput.FileSource(sourceFile.absolutePath), EditorInput.FileSource(secondPhoto().absolutePath)))
        val viewModel = viewModel(inputs)

        viewModel.selectTool(ImageTool.WATERMARK)
        viewModel.updateWatermark { it.copy(text = "© Naury") }
        viewModel.applyTool()
        viewModel.selectPage(1)

        assertThat(ready(viewModel).transaction.history.current.watermark?.text).isEqualTo("© Naury")
    }

    @Test
    fun `invalid watermark config is rejected`() {
        assertThat(ImageEditorConfig(watermark = WatermarkConfig(text = " ", applyOnOpen = true)).validate().isValid).isFalse()
        assertThat(ImageEditorConfig(watermark = WatermarkConfig(text = "a", locked = true)).validate().isValid).isFalse()
        assertThat(ImageEditorConfig(watermark = WatermarkConfig(text = "a", opacity = 0.0)).validate().isValid).isFalse()
        assertThat(ImageEditorConfig(watermark = WatermarkConfig(text = "a", applyOnOpen = true, locked = true)).validate().isValid).isTrue()
    }

    private fun viewModel(
        input: EditorInput,
        savedState: SavedStateHandle = SavedStateHandle(),
        config: ImageEditorConfig = ImageEditorConfig(),
        export: ImageExportConfig = ImageExportConfig(),
        remover: BackgroundRemover? = null,
        captureFile: (() -> Pair<File, Uri>)? = null,
        documentDirectory: File? = File(context.filesDir, "documents-test"),
        textRecognizer: com.naury.framekit.image.ocr.TextRecognizer? = null,
        project: com.naury.framekit.android.project.EditedProject? = null,
    ): ImageEditorViewModel {
        val registry = SessionSourceRegistry(context)
        return ImageEditorViewModel(
            request = ImageEditorRequest(input = input, config = config, export = export, project = project),
            savedState = savedState,
            registry = registry,
            exportCoordinator = ImageExportCoordinator(registry, store, memoryBudgetBytes = 256L * 1024 * 1024, dispatcher = Dispatchers.Unconfined),
            previewLongEdge = 2048,
            ioDispatcher = Dispatchers.Unconfined,
            sessionStore = sessions,
            snapshotDebounceMillis = 0L,
            renderDispatcher = Dispatchers.Unconfined,
            backgroundRemover = remover,
            assetFallback = ProjectAssetStore(File(context.cacheDir, "assets-test")),
            captureFile = captureFile,
            documentDirectory = documentDirectory,
            textRecognizer = textRecognizer,
        )
    }

    @Test
    fun `a saved project reopens with the same edits and a different image fails clearly`() {
        val input = EditorInput.FileSource(sourceFile.absolutePath)
        val first = viewModel(input)
        first.selectTool(ImageTool.CROP)
        first.selectAspect(CropAspectRatio.Fixed(1, 1))
        first.applyTool()
        first.selectFilter("bright")
        first.save()
        val project = checkNotNull((first.result.value as FrameKitResult.Success).project)
        assertThat(project.mediaType).isEqualTo(com.naury.framekit.core.model.MediaType.IMAGE)
        assertThat(project.input).isEqualTo(input)

        val restored = com.naury.framekit.android.project.EditedProject.fromValue(project.value)
        val reopened = viewModel(input, project = restored)
        val current = ready(reopened).transaction.history.current
        assertThat(current.filter.presetId).isEqualTo("bright")
        assertThat(current.geometry.crop.width * 400).isWithin(1.0).of(current.geometry.crop.height * 200)
        assertThat(ready(reopened).isDirty).isFalse()

        // 같은 경로에 다른 크기의 이미지가 있으면 편집을 넣지 않는다.
        writeImage(width = 300, height = 300)
        val mismatched = viewModel(input, project = restored)
        assertThat((mismatched.state.value as ImageEditorUiState.LoadFailed).code).isEqualTo(EditorErrorCode.INVALID_SOURCE)

        sourceFile.delete()
        val missing = viewModel(input, project = restored)
        assertThat((missing.state.value as ImageEditorUiState.LoadFailed).code).isEqualTo(EditorErrorCode.SOURCE_UNAVAILABLE)
    }

    @Test
    fun `picked or captured sources do not produce a project`() {
        val viewModel = viewModel(EditorInput.Pick(MediaKind.IMAGE))
        viewModel.onPicked(Uri.fromFile(sourceFile))
        viewModel.save()
        assertThat((viewModel.result.value as FrameKitResult.Success).project).isNull()
    }

    private fun ready(viewModel: ImageEditorViewModel) = viewModel.state.value as ImageEditorUiState.Ready

    private fun publishedFiles(): List<File> = store.directory.listFiles().orEmpty().filterNot { it.name.startsWith(".") }
}
