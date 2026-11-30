// Media3의 composition·effect·Transformer API는 @UnstableApi다. FrameKit은 이 모듈 안의 어댑터에서만 쓰고
// 버전을 고정(1.11.1)해 API 변경을 빌드 단계에서 확인한다.
@file:OptIn(UnstableApi::class)

package com.naury.framekit.video.media3

import android.graphics.Bitmap
import android.graphics.Color
import androidx.annotation.OptIn
import androidx.core.graphics.createBitmap
import androidx.media3.common.OverlaySettings
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.StaticOverlaySettings
import com.naury.framekit.core.video.TransitionKind
import com.naury.framekit.core.video.TransitionWindow
import com.naury.framekit.core.video.VideoTransitions

/**
 * 클립 경계 전환. 출력 캔버스를 덮는 검은색·흰색 면의 불투명도를 [VideoTransitions.fadeAt]으로 정한다.
 * 가리기·텍스트보다 먼저 얹어 영상 화면만 사라지고 나타나게 한다.
 */
internal class TransitionOverlay(private val windows: List<TransitionWindow>) : BitmapOverlay() {

    private var frameSize = Size(1, 1)
    private val bitmaps = mutableMapOf<TransitionKind, Bitmap>()

    override fun configure(videoSize: Size) {
        super.configure(videoSize)
        if (videoSize != frameSize) {
            frameSize = videoSize
            bitmaps.values.forEach(Bitmap::recycle)
            bitmaps.clear()
        }
    }

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val kind = VideoTransitions.fadeAt(windows, presentationTimeUs)?.kind ?: TransitionKind.FADE_BLACK
        return bitmaps.getOrPut(kind) {
            createBitmap(frameSize.width, frameSize.height).apply { eraseColor(if (kind == TransitionKind.FADE_WHITE) Color.WHITE else Color.BLACK) }
        }
    }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings =
        StaticOverlaySettings.Builder().setAlphaScale(VideoTransitions.fadeAt(windows, presentationTimeUs)?.amount ?: 0f).build()

    override fun release() {
        super.release()
        bitmaps.values.forEach(Bitmap::recycle)
        bitmaps.clear()
    }
}
