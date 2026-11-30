package com.naury.framekit.ui.image.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import com.naury.framekit.core.geometry.GeometryEdit
import kotlin.math.ceil
import kotlin.math.floor

/** 배경을 지운 피사체를 스티커 이미지로 만든다. */
internal object SubjectSticker {

    /** 이 값 이하의 alpha는 피사체 둘레를 잡을 때 배경으로 본다. 가장자리의 옅은 번짐 때문에 상자가 커지지 않게 한다. */
    private const val EDGE_ALPHA = 24

    /**
     * [image]에 [mask]를 alpha로 씌워 피사체 둘레로 자르고, 90° 회전·뒤집기를 사진과 같게 맞춘다. 수평 보정·색 보정은 넣지 않는다.
     *
     * @param image 바로 세운 원본(미리보기 크기).
     * @param mask 같은 원본에 맞춘 피사체 mask. 크기가 달라도 늘려 맞춘다.
     * @return 피사체가 없으면 `null`.
     */
    fun render(image: Bitmap, mask: Bitmap, geometry: GeometryEdit): Bitmap? {
        val bounds = subjectBounds(mask) ?: return null
        val sx = image.width.toFloat() / mask.width
        val sy = image.height.toFloat() / mask.height
        val left = floor(bounds.left * sx).toInt().coerceIn(0, image.width - 1)
        val top = floor(bounds.top * sy).toInt().coerceIn(0, image.height - 1)
        val right = ceil(bounds.right * sx).toInt().coerceIn(left + 1, image.width)
        val bottom = ceil(bounds.bottom * sy).toInt().coerceIn(top + 1, image.height)
        val width = right - left
        val height = bottom - top
        val cut = createBitmap(width, height)
        val canvas = Canvas(cut)
        canvas.drawBitmap(image, Rect(left, top, right, bottom), Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
        val maskPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
        val maskRect = Rect(
            floor(left / sx).toInt(),
            floor(top / sy).toInt(),
            ceil(right / sx).toInt().coerceAtMost(mask.width),
            ceil(bottom / sy).toInt().coerceAtMost(mask.height),
        )
        canvas.drawBitmap(mask, maskRect, Rect(0, 0, width, height), maskPaint)
        if (geometry.quarterTurns.mod(4) == 0 && !geometry.flipX && !geometry.flipY) return cut
        val matrix = Matrix().apply {
            postRotate(90f * geometry.quarterTurns.mod(4))
            postScale(if (geometry.flipX) -1f else 1f, if (geometry.flipY) -1f else 1f)
        }
        val turned = Bitmap.createBitmap(cut, 0, 0, width, height, matrix, true)
        if (turned !== cut) cut.recycle()
        return turned
    }

    // mask에서 피사체가 있는 가장 작은 상자(mask px). 피사체가 없으면 `null`.
    private fun subjectBounds(mask: Bitmap): Rect? {
        var minX = mask.width
        var minY = mask.height
        var maxX = -1
        var maxY = -1
        val row = IntArray(mask.width)
        for (y in 0 until mask.height) {
            mask.getPixels(row, 0, mask.width, 0, y, mask.width, 1)
            for (x in row.indices) {
                if ((row[x] ushr 24) > EDGE_ALPHA) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    maxY = y
                }
            }
        }
        return if (maxX < 0) null else Rect(minX, minY, maxX + 1, maxY + 1)
    }
}
