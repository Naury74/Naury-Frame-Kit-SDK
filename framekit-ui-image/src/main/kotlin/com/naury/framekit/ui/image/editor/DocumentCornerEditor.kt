package com.naury.framekit.ui.image.editor

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import com.naury.framekit.core.document.DocumentQuad
import com.naury.framekit.ui.design.FrameKitTheme
import com.naury.kinetica.ui.KQuad
import com.naury.kinetica.ui.KQuadEditor

/**
 * 문서 보정에서 원본 사진 위에 문서의 네 모서리를 맞춘다. 모서리는 [quad](사진 정규화 좌표)가 기준이며, 옮긴 모서리만
 * [onMoveCorner]로 알린다. 끄는 동안 돋보기를 띄우고, 꼬이거나 오목해지는 움직임은 받지 않는다.
 *
 * @param quad null이면 모서리를 찾는 중이라 사진만 보여 준다.
 * @param enabled false면 모서리를 옮길 수 없다(펴는 중).
 */
@Composable
internal fun DocumentCornerEditor(
    bitmap: Bitmap,
    quad: DocumentQuad?,
    enabled: Boolean,
    padding: Dp,
    onMoveCorner: (corner: Int, x: Double, y: Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (bitmap.isRecycled) return
    val painter = remember(bitmap) { BitmapPainter(bitmap.asImageBitmap()) }
    if (quad == null) {
        Image(painter, contentDescription = null, modifier = modifier.fillMaxSize().padding(padding), contentScale = ContentScale.Fit)
        return
    }
    val shown = DocumentQuadMapping.toKQuad(quad)
    KQuadEditor(
        image = painter,
        quad = shown,
        onQuadChange = { next -> DocumentQuadMapping.changedCorners(shown, next).forEach { (index, point) -> onMoveCorner(index, point.x, point.y) } },
        modifier = modifier.fillMaxSize(),
        enabled = enabled,
        color = FrameKitTheme.colors.accent,
        contentPadding = padding,
    )
}

/** [DocumentQuad]와 [KQuad] 사이 변환. 둘 다 왼쪽 위부터 시계 방향인 사진 정규화 좌표다. */
internal object DocumentQuadMapping {

    fun toKQuad(quad: DocumentQuad): KQuad = KQuad(
        Offset(quad.topLeft.x.toFloat(), quad.topLeft.y.toFloat()),
        Offset(quad.topRight.x.toFloat(), quad.topRight.y.toFloat()),
        Offset(quad.bottomRight.x.toFloat(), quad.bottomRight.y.toFloat()),
        Offset(quad.bottomLeft.x.toFloat(), quad.bottomLeft.y.toFloat()),
    )

    /** [before]에서 [after]로 바뀐 모서리 번호와 새 자리. 그대로인 모서리는 넣지 않아 저장된 값의 정밀도를 지킨다. */
    fun changedCorners(before: KQuad, after: KQuad): List<Pair<Int, MovedCorner>> =
        after.corners.mapIndexedNotNull { index, point ->
            if (point == before.corners[index]) null else index to MovedCorner(point.x.toDouble(), point.y.toDouble())
        }
}

internal data class MovedCorner(val x: Double, val y: Double)
