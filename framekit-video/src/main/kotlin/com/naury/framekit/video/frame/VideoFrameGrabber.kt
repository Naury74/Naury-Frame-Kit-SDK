package com.naury.framekit.video.frame

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import androidx.core.graphics.createBitmap
import com.naury.framekit.android.output.AppFileOutputStore
import com.naury.framekit.android.result.EditedMedia
import com.naury.framekit.android.result.EditorErrorCode
import com.naury.framekit.android.result.FrameKitException
import com.naury.framekit.core.model.ImageProject
import com.naury.framekit.core.model.MediaType
import com.naury.framekit.core.model.PixelSize
import com.naury.framekit.core.model.ProjectId
import com.naury.framekit.core.model.SourceId
import com.naury.framekit.core.model.SourceMetadata
import com.naury.framekit.core.video.CanvasFit
import com.naury.framekit.core.video.ClipEffects
import com.naury.framekit.core.video.FreezeFrames
import com.naury.framekit.core.video.TransitionKind
import com.naury.framekit.core.video.VideoTransitions
import com.naury.framekit.image.decode.DecodedImage
import com.naury.framekit.image.effect.ColorEffectRenderer
import com.naury.framekit.image.effect.CpuColorEffectRenderer
import com.naury.framekit.image.overlay.OverlayRenderer
import com.naury.framekit.video.media3.visibleOverlays
import com.naury.framekit.image.overlay.PrivacyRenderer
import com.naury.framekit.image.overlay.WatermarkRenderer
import com.naury.framekit.image.render.CanvasGeometryRenderer
import com.naury.framekit.image.render.ImageRenderPlanFactory
import com.naury.framekit.video.VideoRenderPlan
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 출력 타임라인의 한 시각을 결과 영상과 같은 모습의 JPEG 사진으로 저장한다.
 *
 * 클립의 기하·색 편집, 화면 비율 맞추기, 클립 경계 전환, 가리기, 텍스트·스티커, 워터마크를 저장 때와 같은 순서로 적용한다.
 * 크기는 [VideoRenderPlan.canvasSize]이므로 저장 설정의 짧은 변 상한으로 만든 계획을 넘긴다.
 */
public class VideoFrameGrabber(
    context: Context,
    private val outputStore: AppFileOutputStore = AppFileOutputStore(context),
    private val colorRenderer: ColorEffectRenderer = CpuColorEffectRenderer,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val appContext = context.applicationContext

    /**
     * @param timelineUs 출력 시각(µs). 타임라인 끝이면 마지막 프레임이다.
     * @return 앱 결과 폴더의 JPEG. 호스트가 읽을 수 있는 `content://` Uri다.
     * @throws FrameKitException 프레임을 읽지 못하면 `DECODE_FAILED`, 공간이 부족하면 `INSUFFICIENT_STORAGE`, 쓰지 못하면 `OUTPUT_WRITE_FAILED`.
     */
    public suspend fun grab(plan: VideoRenderPlan, timelineUs: Long): EditedMedia = withContext(ioDispatcher) {
        val bitmap = render(plan, timelineUs)
        try {
            if (outputStore.allocatableBytes() < bitmap.byteCount.toLong() / 2 + MARGIN_BYTES) {
                throw FrameKitException(EditorErrorCode.INSUFFICIENT_STORAGE, "Not enough space")
            }
            val partial = outputStore.createPartial(EXTENSION)
            try {
                val written = runCatching { partial.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) } }.getOrDefault(false)
                if (!written) throw FrameKitException(EditorErrorCode.OUTPUT_WRITE_FAILED, "Frame encode failed")
                val file: File = outputStore.publish(partial, EXTENSION)
                EditedMedia(
                    uri = outputStore.uriFor(file),
                    mediaType = MediaType.IMAGE,
                    width = bitmap.width,
                    height = bitmap.height,
                    durationMs = null,
                    mimeType = "image/jpeg",
                    fileSize = file.length(),
                )
            } finally {
                partial.delete()
            }
        } finally {
            bitmap.recycle()
        }
    }

    /** [timelineUs]의 결과 화면을 새 bitmap으로 그린다. 호출자가 소유한다. */
    internal fun render(plan: VideoRenderPlan, timelineUs: Long): Bitmap {
        val timeline = plan.project.timeline
        val frame = FreezeFrames.frameAt(timeline, timelineUs) ?: throw FrameKitException(EditorErrorCode.INVALID_PROJECT, "Timeline is empty")
        val resolved = plan.clips.firstOrNull { it.clip.id == frame.clip.id } ?: throw FrameKitException(EditorErrorCode.INVALID_PROJECT, "Unknown clip")
        val upright = resolved.source.metadata.uprightSize
        val clipImage = clipBitmap(SourceFrameReader.read(appContext, resolved.location, frame.sourceTimeUs, upright), resolved.clip.effects, upright, plan.project.grainSeed)
        val size = plan.canvasSize
        val output = createBitmap(size.width, size.height)
        val canvas = Canvas(output)
        canvas.drawColor(Color.BLACK)
        // 캔버스 맞추기는 Media3 Presentation과 같다: FIT은 전체가 보이게, FILL은 가득 차게 가운데에 둔다.
        val scale = if (plan.project.canvas.fit == CanvasFit.FILL) {
            maxOf(size.width.toFloat() / clipImage.width, size.height.toFloat() / clipImage.height)
        } else {
            minOf(size.width.toFloat() / clipImage.width, size.height.toFloat() / clipImage.height)
        }
        val matrix = Matrix().apply {
            postScale(scale, scale)
            postTranslate((size.width - clipImage.width * scale) / 2, (size.height - clipImage.height * scale) / 2)
        }
        canvas.drawBitmap(clipImage, matrix, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        clipImage.recycle()
        VideoTransitions.fadeAt(timeline, timelineUs)?.let { fade ->
            val color = if (fade.kind == TransitionKind.FADE_WHITE) Color.WHITE else Color.BLACK
            canvas.drawColor(Color.argb((fade.amount * 255).toInt(), Color.red(color), Color.green(color), Color.blue(color)))
        }
        PrivacyRenderer.apply(output, timeline.privacyMasks.filter { timelineUs in it.range }.map { it.mask })
        val pixelSize = PixelSize(size.width, size.height)
        val (overlays, revealed) = visibleOverlays(timeline.overlays, timelineUs)
        OverlayRenderer().draw(canvas, pixelSize, overlays, emptyList(), null, revealed)
        WatermarkRenderer().draw(canvas, pixelSize, timeline.watermark)
        return output
    }

    // 사진 편집과 같은 기하·색 렌더러로 클립 편집을 적용한다.
    private fun clipBitmap(source: Bitmap, effects: ClipEffects, upright: PixelSize, grainSeed: Long): Bitmap {
        val decoded = DecodedImage(source, upright, hasGainMap = false)
        try {
            val metadata = SourceMetadata(SOURCE, MediaType.IMAGE, "image/jpeg", upright)
            val project = ImageProject(ProjectId("frame"), SOURCE, geometry = effects.geometry, adjustments = effects.adjustments, filter = effects.filter, grainSeed = grainSeed)
            val plan = ImageRenderPlanFactory.create(project, metadata, ImageRenderPlanFactory.outputSize(project, metadata, Long.MAX_VALUE))
            val bitmap = CanvasGeometryRenderer.render(decoded, plan, backgroundArgb = null)
            colorRenderer.apply(bitmap, project.colorSpec, includeCanvasEffects = true)
            return bitmap
        } finally {
            decoded.recycle()
        }
    }

    private companion object {
        const val EXTENSION = "jpg"
        const val JPEG_QUALITY = 92
        const val MARGIN_BYTES = 2L * 1024 * 1024
        val SOURCE = SourceId("frame")
    }
}
