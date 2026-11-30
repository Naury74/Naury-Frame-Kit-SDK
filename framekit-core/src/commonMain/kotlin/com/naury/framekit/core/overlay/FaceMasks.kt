package com.naury.framekit.core.overlay

import com.naury.framekit.core.geometry.GeometryEdit
import com.naury.framekit.core.geometry.GeometryFrame
import com.naury.framekit.core.geometry.RectN
import com.naury.framekit.core.model.PixelSize

/**
 * 찾은 얼굴 상자를 가리기 마스크로 바꾼다.
 *
 * 얼굴 인식 상자는 이마·머리카락·턱을 빼고 잡으므로 좌우 [SIDE_MARGIN], 위 [TOP_MARGIN], 아래 [BOTTOM_MARGIN]만큼
 * 넓힌 뒤 지금 기하(회전·수평·뒤집기·자르기)를 거쳐 출력 캔버스(C) 좌표로 옮긴다.
 */
public object FaceMasks {

    /** 얼굴 상자 너비에 대한 좌우 여백 비율. */
    public const val SIDE_MARGIN: Double = 0.2

    /** 얼굴 상자 높이에 대한 위쪽 여백 비율. */
    public const val TOP_MARGIN: Double = 0.35

    /** 얼굴 상자 높이에 대한 아래쪽 여백 비율. */
    public const val BOTTOM_MARGIN: Double = 0.15

    /** 자르기 안에 보이는 부분이 넓힌 상자의 이 비율보다 작으면 마스크를 만들지 않는다. */
    public const val MIN_VISIBLE_FRACTION: Double = 0.25

    /**
     * @param faces 바로 세운 원본 기준 정규화(`0..1`) 얼굴 상자.
     * @param sourceSize 바로 세운 원본 크기(px). 양수여야 한다.
     * @param geometry 지금 프로젝트의 기하.
     * @param effect 마스크마다 쓸 효과.
     * @param ellipse `true`면 타원, `false`면 사각형 마스크.
     * @param newId 마스크 id를 만든다.
     * @return 얼굴 순서대로의 마스크. 자르기 밖으로 거의 나간 얼굴과 비어 있는 상자는 뺀다.
     * @throws IllegalArgumentException [sourceSize]가 양수가 아닐 때.
     */
    public fun cover(
        faces: List<RectN>,
        sourceSize: PixelSize,
        geometry: GeometryEdit,
        effect: PrivacyEffect,
        ellipse: Boolean,
        newId: () -> String,
    ): List<PrivacyMask> {
        val frame = GeometryFrame(sourceSize, geometry)
        val crop = geometry.crop
        return faces.mapNotNull { face ->
            if (!face.isFinite || face.width <= 0.0 || face.height <= 0.0) return@mapNotNull null
            val padded = RectN(
                face.left - face.width * SIDE_MARGIN,
                face.top - face.height * TOP_MARGIN,
                face.right + face.width * SIDE_MARGIN,
                face.bottom + face.height * BOTTOM_MARGIN,
            )
            // 회전된 상자는 네 꼭짓점을 감싸는 축 정렬 상자로 덮는다.
            val points = padded.corners().map { corner ->
                val g = frame.uprightToBounds.map(corner.x * sourceSize.width, corner.y * sourceSize.height)
                val gx = g.x / frame.bounds.width
                val gy = g.y / frame.bounds.height
                ((gx - crop.left) / crop.width) to ((gy - crop.top) / crop.height)
            }
            val box = RectN(points.minOf { it.first }, points.minOf { it.second }, points.maxOf { it.first }, points.maxOf { it.second })
            val visible = box.clampedToUnit()
            val area = box.width * box.height
            if (!visible.isValidUnitRect || area <= 0.0 || visible.width * visible.height < area * MIN_VISIBLE_FRACTION) return@mapNotNull null
            PrivacyMask(newId(), if (ellipse) MaskShape.Ellipse(visible) else MaskShape.Rectangle(visible), effect)
        }
    }
}
