// Media3의 composition·effect·Transformer API는 @UnstableApi다. FrameKit은 이 모듈 안의 어댑터에서만 쓰고
// 버전을 고정(1.11.1)해 API 변경을 빌드 단계에서 확인한다.
@file:OptIn(UnstableApi::class)

package com.naury.framekit.video.media3

import com.naury.framekit.core.overlay.Watermark
import com.naury.framekit.image.overlay.WatermarkRenderer
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.annotation.OptIn
import androidx.core.graphics.createBitmap
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import com.naury.framekit.core.model.PixelSize
import com.naury.framekit.core.overlay.ImageOverlay
import com.naury.framekit.core.video.TimedOverlay
import com.naury.framekit.image.overlay.OverlayRenderer

/**
 * 출력 캔버스 크기의 비트맵 하나에 지금 보여야 할 텍스트·스티커를 그려 영상 위에 얹는다.
 *
 * 사진과 같은 [OverlayRenderer]를 쓰므로 위치·크기·글꼴이 사진 편집과 같다. 보이는 오버레이 묶음이나 등장·퇴장 효과 상태가
 * 바뀔 때만 다시 그리고, 그 사이 프레임은 같은 비트맵을 재사용한다. [watermark]는 처음부터 끝까지 맨 위에 그린다.
 */
internal class TimedBitmapOverlay(private val overlays: List<TimedOverlay>, private val watermark: Watermark? = null) : BitmapOverlay() {

    private val renderer = OverlayRenderer()
    private val watermarkRenderer = WatermarkRenderer()
    private var frameSize = Size(1, 1)
    private var cachedKey: Pair<List<ImageOverlay>, Map<String, Int>>? = null
    private var cached: Bitmap? = null

    override fun configure(videoSize: Size) {
        super.configure(videoSize)
        if (videoSize != frameSize) {
            frameSize = videoSize
            cachedKey = null
        }
    }

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val key = visibleOverlays(overlays, presentationTimeUs)
        val (active, revealed) = key
        cached?.takeIf { key == cachedKey && !it.isRecycled }?.let { return it }
        val bitmap = createBitmap(frameSize.width, frameSize.height)
        val canvas = Canvas(bitmap)
        val size = PixelSize(frameSize.width, frameSize.height)
        renderer.draw(canvas, size, active, emptyList(), null, revealed)
        watermarkRenderer.draw(canvas, size, watermark)
        // 이전 비트맵은 GL 텍스처로 이미 올라갔으므로 바로 정리해도 된다.
        cached?.recycle()
        cached = bitmap
        cachedKey = key
        return bitmap
    }

    override fun release() {
        super.release()
        cached?.recycle()
        cached = null
    }
}

/** [timeUs]에 보이는 오버레이(등장·퇴장 효과 적용)와 일부만 보이는 텍스트의 글자 수. [OverlayRenderer.draw]에 그대로 넘긴다. */
internal fun visibleOverlays(overlays: List<TimedOverlay>, timeUs: Long): Pair<List<ImageOverlay>, Map<String, Int>> {
    val visible = overlays.filter { timeUs in it.range }
    val revealed = visible.mapNotNull { timed ->
        val length = timed.revealedLength(timeUs) ?: return@mapNotNull null
        if (length < (timed.overlay as ImageOverlay.Text).text.length) timed.overlay.id to length else null
    }.toMap()
    return visible.map { it.overlayAt(timeUs) } to revealed
}
