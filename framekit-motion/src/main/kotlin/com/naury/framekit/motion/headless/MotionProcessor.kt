package com.naury.framekit.motion.headless

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import com.naury.framekit.android.catalog.EditorCatalog
import com.naury.framekit.android.export.CoroutineExportHandle
import com.naury.framekit.android.export.ExportHandle
import com.naury.framekit.android.export.ExportState
import com.naury.framekit.android.input.EditorInput
import com.naury.framekit.android.input.isSingleSource
import com.naury.framekit.android.output.AppFileOutputStore
import com.naury.framekit.android.output.OutputTarget
import com.naury.framekit.android.result.EditorErrorCode
import com.naury.framekit.android.result.FrameKitException
import com.naury.framekit.android.source.SessionSourceRegistry
import com.naury.framekit.core.model.SourceId
import com.naury.framekit.core.validation.ValidationResult
import com.naury.framekit.image.catalog.CatalogAssets
import com.naury.framekit.image.effect.DefaultColorEffectRenderer
import com.naury.framekit.image.export.ImageMemoryBudget
import com.naury.framekit.motion.codec.AnimatedFrames
import com.naury.framekit.motion.export.MotionExportSettings
import com.naury.framekit.motion.export.MotionExporter
import com.naury.framekit.motion.export.MotionExportConfig
import com.naury.framekit.motion.export.MotionFormat
import com.naury.framekit.motion.export.MotionSize
import com.naury.framekit.motion.model.MotionKind
import com.naury.framekit.motion.model.MotionProject
import com.naury.framekit.motion.render.MotionMedia
import com.naury.framekit.motion.source.MotionSourceLoader
import com.naury.framekit.motion.source.MotionSourceType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.random.Random

/**
 * [MotionProcessor]로 연 원본. 슬라이드쇼는 사진 여러 장, 움직이는 이미지는 GIF·움직이는 WebP 하나다.
 *
 * @property kind 이 원본으로 만들 프로젝트 종류.
 * @property sourceIds 프로젝트의 [MotionProject.sourceIds]에 쓸 id. 순서가 슬라이드 순서다.
 * @property aspects 사진마다 정방향 너비/높이 비율. 움직이는 이미지는 비어 있다.
 */
public class MotionSource internal constructor(
    public val kind: MotionKind,
    public val sourceIds: List<String>,
    public val aspects: List<Double>,
)

/**
 * 편집 화면 없이 사진 슬라이드쇼나 GIF·움직이는 WebP를 MP4·GIF·움직이는 WebP로 만든다. 편집기와 같은 렌더러·인코더를 쓴다.
 *
 * ```
 * val processor = MotionProcessor(context)
 * val source = processor.openSlideshow(uris.map(EditorInput::UriSource))
 * val project = processor.newProject(source).copy(slideDurationMs = 1_500)
 * val handle = processor.startExport(project, source, MotionProcessor.settings(MotionFormat.MP4), lifecycleScope)
 * val result = handle.awaitResult()
 * ```
 *
 * MP4 인코더(EGL)가 저장 스레드에 묶이므로 저장 하나는 전용 스레드에서 돈다. 움직이는 원본의 프레임은 메모리에 풀어 두므로,
 * 프레임 수는 [maxAnimationFrames], 메모리는 기기 예산의 1/3(최대 256MB)까지만 쓴다.
 *
 * @param catalog 호스트 필터·스티커·폰트. `null`이면 이미 등록된 카탈로그를 쓴다.
 * @param maxAnimationFrames 움직이는 원본에서 읽을 최대 프레임 수(10..1000). 넘는 프레임은 버린다.
 */
public class MotionProcessor @JvmOverloads constructor(
    context: Context,
    catalog: EditorCatalog? = null,
    private val maxAnimationFrames: Int = DEFAULT_MAX_FRAMES,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {

    init {
        require(maxAnimationFrames in 10..MAX_FRAMES) { "maxAnimationFrames must be in 10..$MAX_FRAMES" }
    }

    private val appContext = context.applicationContext.also { if (catalog != null) CatalogAssets.install(it, catalog) else CatalogAssets.attach(it) }
    private val registry = SessionSourceRegistry(appContext)
    private val loader = MotionSourceLoader(registry, appContext.contentResolver)
    private val outputStore = AppFileOutputStore(appContext)
    private val exporter = MotionExporter(outputStore, appContext) { DefaultColorEffectRenderer() }
    private val animationBytes = (ImageMemoryBudget.bytes(appContext) / 3).coerceAtMost(MAX_ANIMATION_BYTES)

    /**
     * 사진 1..100장을 슬라이드쇼 원본으로 연다. 움직이는 이미지가 섞여 있으면 첫 프레임을 쓴다.
     *
     * @throws FrameKitException 원본·형식 오류, 비었거나 100장을 넘거나 `UriSource`·`FileSource`가 아닌 항목이 있으면 `INVALID_CONFIGURATION`.
     */
    public suspend fun openSlideshow(inputs: List<EditorInput>): MotionSource = withContext(ioDispatcher) {
        if (inputs.isEmpty() || inputs.size > EditorInput.MAX_PICK_ITEMS || inputs.any { !it.isSingleSource }) {
            throw FrameKitException(EditorErrorCode.INVALID_CONFIGURATION, "Open 1..${EditorInput.MAX_PICK_ITEMS} Uri or file sources")
        }
        val ids = inputs.map(registry::register)
        MotionSource(MotionKind.SLIDESHOW, ids.map { it.value }, ids.map(loader::stillAspect))
    }

    /**
     * GIF·움직이는 WebP 하나를 연다.
     *
     * @throws FrameKitException 움직이지 않는 이미지면 `UNSUPPORTED_FORMAT`, 원본 오류, `UriSource`·`FileSource`가 아니면 `INVALID_CONFIGURATION`.
     */
    public suspend fun openAnimation(input: EditorInput): MotionSource = withContext(ioDispatcher) {
        if (!input.isSingleSource) throw FrameKitException(EditorErrorCode.INVALID_CONFIGURATION, "Open one Uri or file")
        val id = registry.register(input)
        if (loader.probe(id) == MotionSourceType.STILL) throw FrameKitException(EditorErrorCode.UNSUPPORTED_FORMAT, "Not an animated image")
        MotionSource(MotionKind.ANIMATION, listOf(id.value), emptyList())
    }

    /** 배경 음악·음성 원본을 등록하고 [com.naury.framekit.motion.model.MotionAudio.sourceId]에 쓸 id를 돌려준다. 소리는 MP4에만 들어간다. */
    public suspend fun registerAudio(input: EditorInput): String = withContext(ioDispatcher) {
        if (!input.isSingleSource) throw FrameKitException(EditorErrorCode.INVALID_CONFIGURATION, "Open one Uri or file")
        registry.register(input).value
    }

    /** [source]의 기본 프로젝트. 새 grain seed를 쓴다. */
    public fun newProject(source: MotionSource): MotionProject = MotionProject(source.kind, source.sourceIds, grainSeed = Random.nextLong())

    /**
     * [project]를 [scope]에서 바로 저장하기 시작한다.
     *
     * @param settings 형식·긴 변·초당 프레임 수. [settings] 함수로 편집기와 같은 기본값을 만들 수 있다.
     * @param target 저장 위치.
     * @throws FrameKitException 프로젝트가 [source]와 맞지 않거나 값이 범위를 벗어나면 `INVALID_PROJECT`, 설정·저장 위치가 잘못됐으면
     *   `INVALID_CONFIGURATION`. 저장 중의 실패는 handle로 전달된다.
     */
    public fun startExport(
        project: MotionProject,
        source: MotionSource,
        settings: MotionExportSettings,
        scope: CoroutineScope,
        target: OutputTarget = OutputTarget.AppFile,
    ): ExportHandle {
        checkProject(project, source)
        if (settings.longEdge !in MIN_LONG_EDGE..MAX_LONG_EDGE || settings.frameRate !in 5..60 || settings.webpQuality !in 1..100 || settings.loopCount !in 0..0xFFFF) {
            throw FrameKitException(EditorErrorCode.INVALID_CONFIGURATION, "Export settings are out of range")
        }
        if (target.validate() is ValidationResult.Invalid) throw FrameKitException(EditorErrorCode.INVALID_CONFIGURATION, "Invalid output target")
        return CoroutineExportHandle(scope) { report ->
            report(ExportState.Preparing)
            val slides = object : LruCache<String, Bitmap>(SLIDE_CACHE) {}
            try {
                val animation = if (project.kind == MotionKind.ANIMATION) {
                    withContext(ioDispatcher) { decodeAnimation(SourceId(project.sourceIds.single()), settings.longEdge) }
                } else {
                    null
                }
                val media = MotionMedia(project.kind, if (project.kind == MotionKind.SLIDESHOW) source.aspects else emptyList(), { index ->
                    val id = project.sourceIds[index]
                    slides.get(id) ?: loader.decodeStill(SourceId(id), settings.longEdge).also { slides.put(id, it) }
                }, animation)
                exporter.export(project, media, settings, onProgress = { report(ExportState.Running(it)) }, audioUri = ::uriOf, target = target)
            } finally {
                slides.evictAll()
            }
        }
    }

    /** 내보낸 파일을 지운다. `FrameKitOutputs.deleteOutput` 참고. */
    public fun deleteOutput(uri: Uri): Boolean = outputStore.delete(uri)

    /** 이전 저장이 남긴 임시 파일을 지운다. */
    public fun deleteStalePartials(): Unit = outputStore.deleteStalePartials()

    private fun decodeAnimation(id: SourceId, longEdge: Int): AnimatedFrames = loader.decodeAnimation(id, longEdge, maxAnimationFrames, animationBytes)

    private fun uriOf(id: String): Uri? = runCatching {
        when (val input = registry.describe(SourceId(id))) {
            is EditorInput.UriSource -> input.uri
            is EditorInput.FileSource -> Uri.fromFile(File(input.absolutePath))
            else -> null
        }
    }.getOrNull()

    private fun checkProject(project: MotionProject, source: MotionSource) {
        val problems = buildList {
            if (project.kind != source.kind) add("kind")
            if (project.sourceIds.isEmpty() || project.sourceIds.any { it !in source.sourceIds }) add("sourceIds")
            if (project.kind == MotionKind.ANIMATION && project.sourceIds.size != 1) add("sourceIds")
            if (project.slideDurationMs !in MotionProject.MIN_SLIDE_MS..MotionProject.MAX_SLIDE_MS) add("slideDurationMs")
            if (project.transitionMs !in 0..project.slideDurationMs / 2) add("transitionMs")
            if (!project.speed.isFinite() || project.speed !in MotionProject.MIN_SPEED..MotionProject.MAX_SPEED) add("speed")
            if (project.trimStartMs < 0 || (project.trimEndMs != null && project.trimEndMs <= project.trimStartMs)) add("trim")
        }
        if (problems.isNotEmpty()) throw FrameKitException(EditorErrorCode.INVALID_PROJECT, problems.joinToString())
    }

    public companion object {
        public const val DEFAULT_MAX_FRAMES: Int = 300
        public const val MAX_FRAMES: Int = 1000
        public const val MIN_LONG_EDGE: Int = 64
        public const val MAX_LONG_EDGE: Int = 2160
        private const val MAX_ANIMATION_BYTES = 256L * 1024 * 1024
        private const val SLIDE_CACHE = 3

        /**
         * 편집기 저장 화면과 같은 기본 설정. [size]는 `MotionSize` 단계와 같은 긴 변을 쓴다.
         *
         * @param frameRate 초당 프레임 수(5..60). `null`이면 MP4 30, WebP 20, GIF 15.
         */
        @JvmOverloads
        public fun settings(
            format: MotionFormat,
            size: MotionSize = MotionSize.MEDIUM,
            frameRate: Int? = null,
            loopCount: Int = 0,
        ): MotionExportSettings = MotionExportSettings(
            format = format,
            longEdge = size.longEdge(format),
            frameRate = frameRate ?: MotionExportConfig().frameRateFor(format),
            loopCount = loopCount,
        )
    }
}
