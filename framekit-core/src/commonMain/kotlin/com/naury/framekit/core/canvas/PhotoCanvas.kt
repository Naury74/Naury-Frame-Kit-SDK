package com.naury.framekit.core.canvas

import com.naury.framekit.core.geometry.RectN
import com.naury.framekit.core.geometry.Size2D
import com.naury.framekit.core.model.PixelSize
import kotlin.math.min
import kotlin.math.roundToInt

/** 사진 둘레를 채우는 바탕. */
public sealed interface CanvasBackground {
    /** 한 가지 색. [argb]의 알파는 무시하고 불투명하게 칠한다. */
    public data class Solid(val argb: Int) : CanvasBackground

    /**
     * 편집한 사진을 바탕 전체에 채워 흐리게 한 것. 텍스트·스티커·그리기는 넣지 않는다.
     *
     * @property strength 흐림 반경을 바탕 짧은 변으로 나눈 값, [MIN_STRENGTH]..[MAX_STRENGTH].
     */
    public data class Blur(val strength: Double = DEFAULT_STRENGTH) : CanvasBackground {
        public companion object {
            public const val MIN_STRENGTH: Double = 0.01
            public const val MAX_STRENGTH: Double = 0.1
            public const val DEFAULT_STRENGTH: Double = 0.04
        }
    }
}

/**
 * 사진을 정해진 비율의 바탕 안에 맞춰 넣는 틀. 사진은 잘리지 않고 가운데에 놓이며, 남는 곳은 [background]로 채운다.
 *
 * 텍스트·스티커·그리기·가리기는 사진 영역 기준 그대로이고, 워터마크만 바탕 전체 기준이다.
 *
 * @property aspectWidth 바탕 비율의 가로 값, `1..`[MAX_ASPECT_SIDE]. [aspectHeight]와 함께 `null`이면 사진 비율을 따른다.
 * @property aspectHeight 바탕 비율의 세로 값, `1..`[MAX_ASPECT_SIDE].
 * @property margin 사진과 바탕 가장자리 사이 여백을 바탕 짧은 변으로 나눈 값, `0..`[MAX_MARGIN].
 */
public data class PhotoCanvas(
    val aspectWidth: Int? = null,
    val aspectHeight: Int? = null,
    val background: CanvasBackground = CanvasBackground.Solid(DEFAULT_BACKGROUND_ARGB),
    val margin: Double = 0.0,
) {
    /** 바탕 비율(가로 / 세로). 사진 비율을 따르면 `null`. */
    public val aspect: Double?
        get() = if (aspectWidth != null && aspectHeight != null && aspectWidth > 0 && aspectHeight > 0) aspectWidth.toDouble() / aspectHeight else null

    public companion object {
        public const val MAX_ASPECT_SIDE: Int = 100
        public const val MAX_MARGIN: Double = 0.3
        public const val DEFAULT_BACKGROUND_ARGB: Int = -1 // 0xFFFFFFFF

        /** 기본 틀 도구가 고를 수 있는 비율. `null`은 사진 비율이다. */
        public val presets: List<Pair<Int, Int>?> = listOf(null, 1 to 1, 4 to 5, 9 to 16, 16 to 9)
    }
}

/**
 * [PhotoCanvas]의 배치.
 *
 * @property canvasSize 사진을 원래 크기로 넣었을 때의 바탕 크기(px).
 * @property content 바탕 안 사진 영역. 바탕 기준 정규화 좌표다.
 */
public data class PhotoCanvasLayout(val canvasSize: Size2D, val content: RectN) {

    /** 바탕을 [output] 크기로 만들 때 사진이 놓일 정수 픽셀 영역(왼쪽, 위, 너비, 높이). 너비·높이는 1 이상이다. */
    public fun contentPixels(output: PixelSize): IntArray {
        val left = (content.left * output.width).roundToInt().coerceIn(0, output.width - 1)
        val top = (content.top * output.height).roundToInt().coerceIn(0, output.height - 1)
        val right = (content.right * output.width).roundToInt().coerceIn(left + 1, output.width)
        val bottom = (content.bottom * output.height).roundToInt().coerceIn(top + 1, output.height)
        return intArrayOf(left, top, right - left, bottom - top)
    }

    public companion object {
        /**
         * 사진 크기 [content](px)를 줄이지 않고 담는 가장 작은 바탕을 구한다.
         *
         * @throws IllegalArgumentException [content]가 양수가 아니거나 [canvas] 값이 범위를 벗어났을 때.
         */
        public fun of(content: Size2D, canvas: PhotoCanvas): PhotoCanvasLayout {
            require(content.width > 0.0 && content.height > 0.0) { "Content size must be positive" }
            require(canvas.margin in 0.0..PhotoCanvas.MAX_MARGIN) { "Margin must be in 0..${PhotoCanvas.MAX_MARGIN}" }
            val aspect = canvas.aspect ?: content.aspectRatio
            // 높이를 1로 둔 바탕에서 짧은 변은 min(aspect, 1)이고, 여백을 뺀 안쪽에 사진이 들어가야 한다.
            val inset = 2.0 * canvas.margin * min(aspect, 1.0)
            val height = maxOf(content.width / (aspect - inset), content.height / (1.0 - inset))
            val width = aspect * height
            val left = (width - content.width) / 2.0 / width
            val top = (height - content.height) / 2.0 / height
            return PhotoCanvasLayout(
                Size2D(width, height),
                RectN(left, top, 1.0 - left, 1.0 - top),
            )
        }
    }
}

/**
 * 흐린 바탕을 만드는 계산. 사진을 바탕 비율로 채워 [size]만큼 작게 줄인 뒤 흐리고, 그릴 때 바탕 크기로 늘린다.
 * 작은 크기가 해상도와 상관없이 같아서 미리보기와 저장 결과가 같아 보인다.
 */
public object CanvasBackdrop {
    /** 작은 바탕의 짧은 변(px). */
    public const val SHORT_EDGE_PX: Int = 96

    private const val MAX_LONG_EDGE_PX = 512
    private const val PASSES = 3

    /** 바탕 비율 [aspect](가로 / 세로)에 쓸 작은 바탕 크기. */
    public fun size(aspect: Double): PixelSize {
        require(aspect.isFinite() && aspect > 0.0) { "Aspect must be positive" }
        return if (aspect >= 1.0) {
            PixelSize(min(MAX_LONG_EDGE_PX, (SHORT_EDGE_PX * aspect).roundToInt()).coerceAtLeast(1), SHORT_EDGE_PX)
        } else {
            PixelSize(SHORT_EDGE_PX, min(MAX_LONG_EDGE_PX, (SHORT_EDGE_PX / aspect).roundToInt()).coerceAtLeast(1))
        }
    }

    /**
     * 작은 바탕 [argb](0xAARRGGBB, 행 우선)를 제자리에서 흐린다. 상자 흐림을 가로·세로로 세 번 반복해 가우스 흐림에 가깝게
     * 만들고, 가장자리 밖은 가장자리 픽셀로 본다.
     *
     * @param strength [CanvasBackground.Blur.strength]. 반경은 짧은 변 × [strength] px이다.
     * @throws IllegalArgumentException 크기가 [argb]와 맞지 않을 때.
     */
    public fun blur(argb: IntArray, width: Int, height: Int, strength: Double) {
        require(width > 0 && height > 0 && argb.size == width * height) { "Size does not match the pixels" }
        val radius = (min(width, height) * strength).roundToInt().coerceAtLeast(1)
        val buffer = IntArray(argb.size)
        repeat(PASSES) {
            boxPass(argb, buffer, width, height, radius, horizontal = true)
            boxPass(buffer, argb, width, height, radius, horizontal = false)
        }
    }

    private fun boxPass(from: IntArray, to: IntArray, width: Int, height: Int, radius: Int, horizontal: Boolean) {
        val lines = if (horizontal) height else width
        val length = if (horizontal) width else height
        val window = 2 * radius + 1
        for (line in 0 until lines) {
            fun at(i: Int): Int {
                val clamped = i.coerceIn(0, length - 1)
                return from[if (horizontal) line * width + clamped else clamped * width + line]
            }
            var a = 0
            var r = 0
            var g = 0
            var b = 0
            for (i in -radius..radius) {
                val p = at(i)
                a += p ushr 24
                r += (p shr 16) and 0xFF
                g += (p shr 8) and 0xFF
                b += p and 0xFF
            }
            for (i in 0 until length) {
                to[if (horizontal) line * width + i else i * width + line] =
                    ((a / window) shl 24) or ((r / window) shl 16) or ((g / window) shl 8) or (b / window)
                val outgoing = at(i - radius)
                val incoming = at(i + radius + 1)
                a += (incoming ushr 24) - (outgoing ushr 24)
                r += ((incoming shr 16) and 0xFF) - ((outgoing shr 16) and 0xFF)
                g += ((incoming shr 8) and 0xFF) - ((outgoing shr 8) and 0xFF)
                b += (incoming and 0xFF) - (outgoing and 0xFF)
            }
        }
    }
}
