// Media3의 composition·effect·Transformer API는 @UnstableApi다. FrameKit은 이 모듈 안의 어댑터에서만 쓰고
// 버전을 고정(1.11.1)해 API 변경을 빌드 단계에서 확인한다.
@file:OptIn(UnstableApi::class)

package com.naury.framekit.video.export

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.TransformationRequest
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.naury.framekit.android.output.AppFileOutputStore
import com.naury.framekit.android.output.OutputTarget
import com.naury.framekit.android.result.EditedMedia
import com.naury.framekit.android.result.EditorErrorCode
import com.naury.framekit.android.result.ExportWarning
import com.naury.framekit.android.result.FrameKitException
import com.naury.framekit.android.source.SourceLocation
import com.naury.framekit.core.model.MediaType
import com.naury.framekit.core.model.SourceId
import com.naury.framekit.core.validation.ValidationResult
import com.naury.framekit.core.validation.VideoProjectValidator
import com.naury.framekit.core.video.TimelineTimeMapper
import com.naury.framekit.core.video.VideoBitrates
import com.naury.framekit.core.video.VideoCodec
import com.naury.framekit.core.video.VideoQuality
import com.naury.framekit.video.frame.StillFrameStore
import com.naury.framekit.core.video.VideoProject
import com.naury.framekit.video.VideoPlanFactory
import com.naury.framekit.video.media3.Media3CompositionFactory
import com.naury.framekit.video.source.AudioSourceInfo
import com.naury.framekit.video.source.VideoSourceInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 영상 내보내기 진행 상태다. */
public sealed interface VideoExportProgress {
    public data object Preparing : VideoExportProgress

    /** @property percent `0..100`. Media3가 진행률을 추정할 수 없으면 `null`. */
    public data class Encoding(val percent: Int?) : VideoExportProgress
    public data object Finalizing : VideoExportProgress
}

/**
 * Media3 Transformer로 [VideoProject]를 MP4(H.264 또는 HEVC/AAC)로 내보낸다.
 *
 * Transformer의 생성·시작·polling·취소는 main looper에서 하고, 인코딩 자체는 Media3의 자체 thread에서
 * 실행된다. coroutine을 취소하면 Transformer를 취소하고 멈출 때까지 기다린 뒤 partial 파일을 지운다.
 * 결과물은 공개하기 전에 영상 트랙과 길이를 검사한다. 화질·코덱·목표 크기는 [VideoExportEstimator]로 정한다.
 *
 * @param stillFrames 정지 화면 클립의 프레임 이미지를 만드는 곳.
 */
public class VideoExportCoordinator(
    context: Context,
    private val outputStore: AppFileOutputStore = AppFileOutputStore(context),
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val stillFrames: StillFrameStore = StillFrameStore(context),
) {
    /** 이전 판과 바이너리 호환을 위한 생성자. */
    @Deprecated("stillFrames를 받는 생성자를 쓴다.", level = DeprecationLevel.HIDDEN)
    public constructor(
        context: Context,
        outputStore: AppFileOutputStore = AppFileOutputStore(context),
        mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) : this(context, outputStore, mainDispatcher, ioDispatcher, StillFrameStore(context))

    private val appContext = context.applicationContext

    /**
     * @param minClipOutputDurationUs 허용하는 최소 클립 길이. 편집기 설정 값과 같다.
     * @param audioSources 배경 음악 원본 정보. [locations]에 음악 원본의 위치도 넣는다.
     * @throws FrameKitException `INVALID_PROJECT`, `INVALID_CONFIGURATION`, `INSUFFICIENT_STORAGE`,
     *   `DECODE_FAILED`, `UNSUPPORTED_FORMAT`, `ENCODE_FAILED`, `SOURCE_UNAVAILABLE` 또는
     *   `OUTPUT_WRITE_FAILED`. [VideoExportConfig.maxFileSizeBytes]에 맞출 수 없으면 `UNSUPPORTED_OPERATION`이며 파일은 남지 않는다.
     */
    public suspend fun export(
        project: VideoProject,
        sources: Map<SourceId, VideoSourceInfo>,
        locations: Map<SourceId, SourceLocation>,
        config: VideoExportConfig = VideoExportConfig(),
        target: OutputTarget = OutputTarget.AppFile,
        minClipOutputDurationUs: Long = 0L,
        audioSources: Map<SourceId, AudioSourceInfo> = emptyMap(),
        onProgress: (VideoExportProgress) -> Unit = {},
    ): EditedMedia {
        onProgress(VideoExportProgress.Preparing)
        val configCheck = config.validate()
        if (configCheck is ValidationResult.Invalid) {
            throw FrameKitException(EditorErrorCode.INVALID_CONFIGURATION, configCheck.issues.joinToString { it.path })
        }
        val projectCheck = VideoProjectValidator.validate(
            project,
            sources.mapValues { it.value.metadata } + audioSources.mapValues { it.value.metadata },
            minClipOutputDurationUs,
        )
        if (projectCheck is ValidationResult.Invalid) {
            throw FrameKitException(EditorErrorCode.INVALID_PROJECT, projectCheck.issues.joinToString { "${it.path}: ${it.code}" })
        }
        val plan = withContext(ioDispatcher) {
            stillFrames.prepare(VideoPlanFactory.create(project, sources, locations, config.maxShortSide, audioSources))
        }
        val durationUs = TimelineTimeMapper.durationUs(project.timeline)
        val estimate = VideoExportEstimator.estimate(plan, config)
        if (estimate.sizeLimitUnreachable) {
            throw FrameKitException(EditorErrorCode.UNSUPPORTED_OPERATION, "File size limit unreachable, minimum ${estimate.minimumBytes} bytes")
        }
        checkStorage(plan.canvasSize.width, plan.canvasSize.height, durationUs, config.maxFrameRate)
        val composition = Media3CompositionFactory.create(plan, config.maxFrameRate)

        val warnings = mutableListOf<ExportWarning>()
        if (plan.clips.any { it.source.isHdr }) warnings += ExportWarning.HDR_CONVERTED_TO_SDR
        if (plan.clips.any { !it.clip.freezeFrame && (it.source.frameRate ?: 0f) * it.clip.speed > config.maxFrameRate + 0.5f }) warnings += ExportWarning.FRAME_RATE_REDUCED
        if (config.codec == VideoCodec.HEVC && estimate.codec != VideoCodec.HEVC) warnings += ExportWarning.CODEC_FALLBACK
        if (estimate.reducedForSize) warnings += ExportWarning.QUALITY_REDUCED_FOR_SIZE

        val partial = withContext(ioDispatcher) { outputStore.createPartial(EXTENSION) }
        var published: File? = null
        var delivered = false
        try {
            withContext(mainDispatcher) { runTransformer(composition, partial, config, estimate.codec, estimate.videoBitrate, warnings, onProgress) }
            val limit = config.maxFileSizeBytes
            if (limit != null && partial.length() > limit) {
                // 인코더가 목표 비트레이트를 넘겼다. 넘은 비율만큼 낮춰 한 번만 다시 만든다.
                val used = estimate.videoBitrate ?: VideoBitrates.videoBitrate(estimate.width, estimate.height, estimate.frameRate, config.quality, estimate.codec)
                val retry = (used * limit.toDouble() / partial.length() * VideoBitrates.SIZE_SAFETY).toLong()
                val floor = VideoBitrates.videoBitrate(estimate.width, estimate.height, estimate.frameRate, VideoQuality.LOW, estimate.codec, config.maxVideoBitrate)
                if (retry < floor) throw FrameKitException(EditorErrorCode.UNSUPPORTED_OPERATION, "File size limit exceeded")
                warnings += ExportWarning.QUALITY_REDUCED_FOR_SIZE
                withContext(ioDispatcher) { partial.delete() }
                withContext(mainDispatcher) { runTransformer(composition, partial, config, estimate.codec, retry, warnings, onProgress) }
                if (partial.length() > limit) throw FrameKitException(EditorErrorCode.UNSUPPORTED_OPERATION, "File size limit exceeded")
            }
            onProgress(VideoExportProgress.Finalizing)
            val media = withContext(ioDispatcher + NonCancellable) {
                val output = verify(partial)
                val file = outputStore.publish(partial, EXTENSION)
                published = file
                EditedMedia(
                    uri = outputStore.uriFor(file),
                    mediaType = MediaType.VIDEO,
                    width = output.width,
                    height = output.height,
                    durationMs = output.durationUs / 1000,
                    mimeType = MimeTypes.VIDEO_MP4,
                    fileSize = file.length(),
                    warnings = warnings.distinct(),
                )
            }
            delivered = true
            return media
        } finally {
            // 마무리 중에 취소되면 withContext가 결과를 버리고 취소를 던진다. 공개한 파일도 넘기지 못했으니 지운다.
            if (!delivered) withContext(NonCancellable) { (published ?: partial).delete() }
        }
    }

    private suspend fun runTransformer(
        composition: Composition,
        output: File,
        config: VideoExportConfig,
        codec: VideoCodec,
        videoBitrate: Long?,
        warnings: MutableList<ExportWarning>,
        onProgress: (VideoExportProgress) -> Unit,
    ): ExportResult = coroutineScope {
        val transformerHolder = arrayOfNulls<Transformer>(1)
        val poller = launch {
            val holder = ProgressHolder()
            while (isActive) {
                val transformer = transformerHolder[0]
                if (transformer != null) {
                    val state = transformer.getProgress(holder)
                    onProgress(VideoExportProgress.Encoding(if (state == Transformer.PROGRESS_STATE_AVAILABLE) holder.progress else null))
                }
                delay(PROGRESS_INTERVAL_MS)
            }
        }
        try {
            suspendCancellableCoroutine<ExportResult> { continuation ->
                val transformer = Transformer.Builder(appContext)
                    .setVideoMimeType(if (codec == VideoCodec.HEVC) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .apply { encoderFactory(videoBitrate)?.let(::setEncoderFactory) }
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (continuation.isActive) continuation.resume(exportResult)
                        }

                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            if (continuation.isActive) continuation.resumeWithException(VideoExportErrors.map(exportException, output.parentFile?.usableSpace))
                        }

                        override fun onFallbackApplied(
                            composition: Composition,
                            originalTransformationRequest: TransformationRequest,
                            fallbackTransformationRequest: TransformationRequest,
                        ) {
                            warnings += ExportWarning.ENCODER_FALLBACK_APPLIED
                            if (!config.allowFallback && continuation.isActive) {
                                transformerHolder[0]?.cancel()
                                continuation.resumeWithException(FrameKitException(EditorErrorCode.UNSUPPORTED_OPERATION, "Encoder fallback not allowed"))
                            }
                        }
                    })
                    .build()
                transformerHolder[0] = transformer
                transformer.start(composition, output.absolutePath)
            }
        } catch (cancelled: CancellationException) {
            // 취소는 main looper에서 Transformer를 멈춘 뒤에 전파한다. 그래야 호출 측이 partial 파일을 지울 때
            // muxer가 이미 닫혀 있다.
            withContext(NonCancellable) { transformerHolder[0]?.cancel() }
            throw cancelled
        } finally {
            poller.cancel()
        }
    }

    // 기본 설정(비트레이트 null)은 이전 판과 같도록 Media3 기본 인코더 설정을 그대로 둔다.
    private fun encoderFactory(videoBitrate: Long?): DefaultEncoderFactory? {
        videoBitrate ?: return null
        return DefaultEncoderFactory.Builder(appContext)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(videoBitrate.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()).build())
            .setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder().setBitrate(VideoBitrates.AUDIO_BITRATE).build())
            .build()
    }

    private class OutputInfo(val width: Int, val height: Int, val durationUs: Long)

    // 세로 영상은 가로로 인코딩하고 회전 메타데이터를 붙이므로, 호스트에는 회전을 반영한 크기를 돌려준다.
    private fun verify(file: File): OutputInfo {
        if (file.length() <= 0L) throw FrameKitException(EditorErrorCode.ENCODE_FAILED, "Output is empty")
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            var video: MediaFormat? = null
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                if (format.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) video = format
            }
            // AAC는 인코더 지연·패딩 때문에 영상보다 수십 ms 길 수 있다. 결과 길이는 영상 트랙 기준이다.
            val duration = video?.takeIf { it.containsKey(MediaFormat.KEY_DURATION) }?.getLong(MediaFormat.KEY_DURATION) ?: 0L
            if (video == null || duration <= 0L) throw FrameKitException(EditorErrorCode.ENCODE_FAILED, "Output has no playable video")
            val rotation = if (video.containsKey(MediaFormat.KEY_ROTATION)) Math.floorMod(video.getInteger(MediaFormat.KEY_ROTATION), 360) else 0
            val width = video.getInteger(MediaFormat.KEY_WIDTH)
            val height = video.getInteger(MediaFormat.KEY_HEIGHT)
            return if (rotation == 90 || rotation == 270) OutputInfo(height, width, duration) else OutputInfo(width, height, duration)
        } finally {
            extractor.release()
        }
    }

    // 비트레이트를 넉넉히 잡은 추정치(화소 × fps × 0.15 bit)와 여유 공간을 비교한다.
    private fun checkStorage(width: Int, height: Int, durationUs: Long, frameRate: Int) {
        val bitsPerSecond = width.toLong() * height * frameRate * BITS_PER_PIXEL_FRAME + AUDIO_BITS_PER_SECOND
        val estimate = (bitsPerSecond / 8.0 * durationUs / 1_000_000).toLong() + STORAGE_MARGIN_BYTES
        if (outputStore.allocatableBytes() < estimate) throw FrameKitException(EditorErrorCode.INSUFFICIENT_STORAGE, "Not enough space")
    }

    /** 중단된 내보내기의 partial 파일을 지운다. [AppFileOutputStore.deleteStalePartials] 참고. */
    public fun deleteStalePartials() {
        outputStore.deleteStalePartials()
    }

    private companion object {
        const val EXTENSION = "mp4"
        const val PROGRESS_INTERVAL_MS = 200L
        const val BITS_PER_PIXEL_FRAME = 0.15
        const val AUDIO_BITS_PER_SECOND = 192_000L
        const val STORAGE_MARGIN_BYTES = 5L * 1024 * 1024
    }
}

/** Media3 내보내기 오류를 FrameKit 오류 코드로 변환한다. */
internal object VideoExportErrors {
    /** @param freeBytes 출력 폴더의 남은 공간. 쓰기 실패가 공간 부족 때문인지 구분하는 데 쓴다. */
    fun map(error: ExportException, freeBytes: Long? = null): FrameKitException {
        // 저장 도중 공간이 다 차면 muxer 쓰기 실패로만 보고되므로 남은 공간으로 원인을 구분한다.
        val writeFailure = error.errorCode == ExportException.ERROR_CODE_MUXING_FAILED || error.errorCode == ExportException.ERROR_CODE_IO_UNSPECIFIED
        val code = when {
            writeFailure && freeBytes != null && freeBytes < LOW_STORAGE_BYTES -> EditorErrorCode.INSUFFICIENT_STORAGE
            else -> codeOf(error.errorCode)
        }
        return FrameKitException(code, "Export failed: ${error.errorCodeName}", error)
    }

    private fun codeOf(errorCode: Int): EditorErrorCode =
        when (errorCode) {
            ExportException.ERROR_CODE_IO_FILE_NOT_FOUND -> EditorErrorCode.SOURCE_UNAVAILABLE
            ExportException.ERROR_CODE_IO_NO_PERMISSION -> EditorErrorCode.PERMISSION_DENIED
            in IO_RANGE -> EditorErrorCode.SOURCE_UNAVAILABLE
            ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> EditorErrorCode.UNSUPPORTED_FORMAT
            ExportException.ERROR_CODE_DECODER_INIT_FAILED, ExportException.ERROR_CODE_DECODING_FAILED -> EditorErrorCode.DECODE_FAILED
            ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED -> EditorErrorCode.UNSUPPORTED_OPERATION
            ExportException.ERROR_CODE_ENCODER_INIT_FAILED, ExportException.ERROR_CODE_ENCODING_FAILED -> EditorErrorCode.ENCODE_FAILED
            ExportException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED -> EditorErrorCode.UNSUPPORTED_OPERATION
            ExportException.ERROR_CODE_MUXING_FAILED, ExportException.ERROR_CODE_MUXING_TIMEOUT -> EditorErrorCode.OUTPUT_WRITE_FAILED
            else -> EditorErrorCode.UNKNOWN
        }

    private val IO_RANGE = 2000..2999
    private const val LOW_STORAGE_BYTES = 8L * 1024 * 1024
}
