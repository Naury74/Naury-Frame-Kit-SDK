package com.naury.framekit.image.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.core.graphics.createBitmap
import com.naury.framekit.core.canvas.CanvasBackdrop
import com.naury.framekit.core.canvas.CanvasBackground
import com.naury.framekit.core.canvas.PhotoCanvasLayout

/**
 * [com.naury.framekit.core.canvas.PhotoCanvas]의 바탕을 그린다. 미리보기와 저장이 같은 함수를 쓴다.
 */
public object PhotoCanvasRenderer {

    /**
     * 흐린 바탕용 작은 이미지를 만든다. [content]를 바탕 비율로 가운데를 채워 [CanvasBackdrop.size]로 줄이고 흐린다.
     *
     * @param content 텍스트·스티커·그리기를 넣기 전의 편집 결과. 크기는 상관없다.
     * @return 호출한 쪽이 소유하는 새 bitmap.
     */
    public fun backdrop(content: Bitmap, layout: PhotoCanvasLayout, background: CanvasBackground.Blur): Bitmap {
        val size = CanvasBackdrop.size(layout.canvasSize.aspectRatio)
        val small = createBitmap(size.width, size.height)
        val scale = maxOf(size.width.toFloat() / content.width, size.height.toFloat() / content.height)
        val width = content.width * scale
        val height = content.height * scale
        val left = (size.width - width) / 2f
        val top = (size.height - height) / 2f
        Canvas(small).drawBitmap(content, null, RectF(left, top, left + width, top + height), FILTER)
        val pixels = IntArray(size.width * size.height)
        small.getPixels(pixels, 0, size.width, 0, 0, size.width, size.height)
        CanvasBackdrop.blur(pixels, size.width, size.height, background.strength)
        small.setPixels(pixels, 0, size.width, 0, 0, size.width, size.height)
        return small
    }

    /**
     * 바탕을 [target] 사각형에 칠한다. 흐린 바탕인데 [backdrop]이 아직 없으면 아무것도 칠하지 않는다.
     *
     * @param target [canvas] 좌표의 바탕 영역.
     */
    public fun drawBackground(canvas: Canvas, target: RectF, background: CanvasBackground, backdrop: Bitmap?) {
        when (background) {
            is CanvasBackground.Solid -> canvas.drawRect(target, Paint().apply { color = background.argb or OPAQUE })
            is CanvasBackground.Blur -> if (backdrop != null && !backdrop.isRecycled) canvas.drawBitmap(backdrop, null, target, FILTER)
        }
    }

    private val FILTER = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private const val OPAQUE = -0x1000000 // 0xFF000000
}
