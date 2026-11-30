package com.naury.framekit.ui.video.editor

import com.naury.framekit.android.source.SourceLocation
import com.naury.framekit.video.audio.WaveformExtractor
import com.naury.framekit.android.input.MediaKind
import com.naury.framekit.android.capture.CaptureFiles
import androidx.compose.runtime.CompositionLocalProvider
import com.naury.framekit.ui.catalog.LocalCatalogUi
import com.naury.framekit.ui.catalog.CatalogUi
import com.naury.framekit.image.catalog.CatalogAssets
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.core.content.IntentCompat
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.naury.framekit.android.output.AppFileOutputStore
import com.naury.framekit.android.output.OutputDelivery
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import com.naury.framekit.android.session.EditorSessionStore
import com.naury.framekit.android.result.EditorError
import com.naury.framekit.android.result.EditorErrorCode
import com.naury.framekit.android.result.FrameKitResult
import com.naury.framekit.android.result.FrameKitResultCodec
import com.naury.framekit.android.source.SessionSourceRegistry
import com.naury.framekit.core.validation.ValidationResult
import com.naury.framekit.ui.config.ThemeMode
import com.naury.framekit.ui.audio.VoiceRecorder
import com.naury.framekit.ui.design.FrameKitTheme
import com.naury.framekit.ui.design.ProvideEditorLocale
import com.naury.framekit.ui.layout.FoldPosture
import com.naury.framekit.ui.layout.foldPostureFlow
import com.naury.framekit.ui.video.contract.VideoEditorContract
import com.naury.framekit.ui.video.contract.VideoEditorRequest
import com.naury.framekit.video.export.VideoExportCoordinator
import com.naury.framekit.video.export.VideoExportEstimator
import com.naury.framekit.video.frame.StillFrameStore
import com.naury.framekit.video.frame.VideoFrameGrabber
import com.naury.framekit.video.preview.Media3VideoPreviewEngine
import com.naury.framekit.video.source.VideoMetadataReader
import com.naury.framekit.video.thumbnail.VideoThumbnailLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** 영상 에디터를 호스팅한다. [VideoEditorContract]로 실행하며 exported되지 않는다. */
internal class VideoEditorActivity : ComponentActivity() {

    private var delivered = false
    private var editor: VideoEditorViewModel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val request = IntentCompat.getParcelableExtra(intent, VideoEditorContract.EXTRA_REQUEST, VideoEditorRequest::class.java)
        if (request == null || request.validate() is ValidationResult.Invalid) {
            deliver(FrameKitResult.Failure(EditorError(EditorErrorCode.INVALID_CONFIGURATION)))
            return
        }

        // 호스트 필터·스티커·폰트를 등록한다. Activity가 다시 만들어질 때도 같은 요청으로 다시 등록한다.
        CatalogAssets.install(this, request.catalog)
        val catalogUi = CatalogUi(request.catalog, CatalogAssets::sticker, CatalogAssets::typeface)
        // 이전에 끝나지 못한 촬영·내보내기가 남긴 임시 파일을 정리한다.
        lifecycleScope.launch(Dispatchers.IO) { runCatching { CaptureFiles.deleteStale(applicationContext) } }
        lifecycleScope.launch(Dispatchers.IO) { runCatching { VoiceRecorder.deleteStale(applicationContext) } }
        val darkBars = request.ui.themeMode != ThemeMode.LIGHT
        enableEdgeToEdge(
            statusBarStyle = if (darkBars) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = if (darkBars) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )

        val viewModel = viewModels<VideoEditorViewModel> { videoEditorFactory(request) }.value
        editor = viewModel
        // 결과가 나오면 화면이 백그라운드여도 바로 돌려준다. setResult·finish로 넘긴 결과는 시스템이 보관하므로 이 프로세스가 끝나도 남는다.
        lifecycleScope.launch { deliver(viewModel.result.filterNotNull().first()) }
        val posture = foldPostureFlow(this)
        setContent {
            val currentPosture by posture.collectAsStateWithLifecycle(FoldPosture.Flat)
            CompositionLocalProvider(LocalCatalogUi provides catalogUi) {
                ProvideEditorLocale(request.ui.localeTag) {
                    FrameKitTheme(request.ui) {
                        VideoEditorScreen(viewModel, currentPosture)
                    }
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        editor?.onStop()
    }

    private fun deliver(result: FrameKitResult) {
        if (delivered) return
        delivered = true
        val (code, data) = FrameKitResultCodec.encode(result)
        setResult(code, data)
        finish()
    }
}

// 배경 음악 이름 표시용. 파일 이름을 읽지 못하면 이름 없이 표시한다.
private fun displayName(resolver: ContentResolver, uri: Uri): String? = runCatching {
    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }
}.getOrNull()

/** 에디터 ViewModel을 만든다. Activity와 혼합 편집 화면이 함께 쓴다. */
internal fun videoEditorFactory(request: VideoEditorRequest) = viewModelFactory {
    initializer {
        val application = checkNotNull(this[APPLICATION_KEY])
        val registry = SessionSourceRegistry(application)
        val outputStore = AppFileOutputStore(application)
        val stillFrames = StillFrameStore(application)
        val coordinator = VideoExportCoordinator(application, outputStore, stillFrames = stillFrames)
        val grabber = VideoFrameGrabber(application, outputStore)
        val loader = VideoThumbnailLoader(application)
        val reader = VideoMetadataReader(application, registry)
        VideoEditorViewModel(
            request = request,
            savedState = createSavedStateHandle(),
            registry = registry,
            readSource = reader::read,
            readAudio = reader::readAudio,
            describe = { uri -> displayName(application.contentResolver, uri) },
            waveformLoader = { location ->
                val uri = when (location) {
                    is SourceLocation.Content -> location.uri
                    is SourceLocation.LocalFile -> Uri.fromFile(location.file)
                }
                WaveformExtractor.extract(application, uri)
            },
            exporter = { project, sources, locations, audioSources, config, onProgress ->
                OutputDelivery.check(outputStore, request.output)
                val media = coordinator.export(
                    project = project,
                    sources = sources,
                    locations = locations,
                    config = config,
                    target = request.output,
                    minClipOutputDurationUs = request.config.minClipDurationUs,
                    audioSources = audioSources,
                    onProgress = onProgress,
                )
                // 갤러리·호스트 폴더로 옮긴다. 공개한 뒤에는 취소로 되돌리지 않는다.
                withContext(NonCancellable + Dispatchers.IO) { OutputDelivery.deliver(outputStore, listOf(media), request.output).single() }
            },
            previewEngineFactory = { scope -> Media3VideoPreviewEngine(application, scope) },
            frames = VideoFrameSource(loader::load),
            ioDispatcher = Dispatchers.IO,
            closeables = listOf(loader),
            sessionStore = EditorSessionStore(application),
            captureFile = { CaptureFiles.create(application, MediaKind.VIDEO) },
            cleanup = coordinator::deleteStalePartials,
            stillFrames = stillFrames::prepare,
            frameGrabber = FrameGrabber(grabber::grab),
            deleteOutput = { uri -> outputStore.delete(uri) },
            hevcSupported = VideoExportEstimator::isHevcSupported,
            deliverPhotos = { photos -> OutputDelivery.deliver(outputStore, photos, request.output) },
        )
    }
}
