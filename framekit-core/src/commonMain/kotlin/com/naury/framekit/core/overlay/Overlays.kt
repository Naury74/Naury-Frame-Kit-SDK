package com.naury.framekit.core.overlay

import com.naury.framekit.core.geometry.PointN
import kotlin.concurrent.Volatile

/**
 * 출력 캔버스(C 공간, 자르기 후 `0..1`)에서의 오버레이 배치.
 *
 * 오버레이는 자르기가 바뀌어도 같은 정규화 위치에 머문다. 사진 속 대상에 고정되지 않는다.
 *
 * @property center C에서 오버레이의 중심.
 * @property scale 크기 배율. `1.0`은 오버레이를 만들 때의 크기다.
 * @property rotationDegrees 시계 방향 회전.
 * @property opacity `0..1`.
 */
public data class OverlayTransform(
    val center: PointN = PointN(0.5, 0.5),
    val scale: Double = 1.0,
    val rotationDegrees: Double = 0.0,
    val opacity: Double = 1.0,
) {
    public companion object {
        public const val MIN_SCALE: Double = 0.1
        public const val MAX_SCALE: Double = 10.0
    }
}

/** 텍스트 상자 안의 문단 정렬. */
public enum class TextAlignment {
    START,
    CENTER,
    END,
}

/** 글리프 외곽선. [widthHeightRatio]는 캔버스 높이에 대한 비율이다. */
public data class StrokeSpec(val colorArgb: Int, val widthHeightRatio: Double)

/** 그림자. 오프셋과 블러는 캔버스 높이에 대한 비율이다. */
public data class ShadowSpec(
    val colorArgb: Int,
    val offsetXHeightRatio: Double,
    val offsetYHeightRatio: Double,
    val blurHeightRatio: Double,
)

/** 텍스트 뒤의 둥근 상자. 패딩과 모서리 반경은 캔버스 높이에 대한 비율이다. */
public data class BackgroundSpec(val colorArgb: Int, val paddingHeightRatio: Double = 0.008, val cornerHeightRatio: Double = 0.006)

/**
 * 텍스트 모양. 크기는 출력 캔버스에 대한 비율이므로 같은 프로젝트는 어떤 내보내기 해상도에서도
 * 똑같이 보인다.
 *
 * @property fontId 폰트 카탈로그의 폰트 id. 예: `sans`, `serif-bold`.
 * @property fontSizeHeightRatio 텍스트 크기를 캔버스 높이로 나눈 값.
 * @property maxWidthRatio 줄바꿈 너비를 캔버스 너비로 나눈 값.
 */
public data class TextStyleSpec(
    val fontId: String = "sans",
    val fontSizeHeightRatio: Double = 0.06,
    val colorArgb: Int = 0xFFFFFFFF.toInt(),
    val alignment: TextAlignment = TextAlignment.CENTER,
    val letterSpacingEm: Double = 0.0,
    val lineSpacingMultiplier: Double = 1.0,
    val maxWidthRatio: Double = 0.8,
    val stroke: StrokeSpec? = null,
    val shadow: ShadowSpec? = null,
    val background: BackgroundSpec? = null,
)

/** 이미지 위에 놓는 텍스트·스티커·도형. 목록 순서가 z-order이며 마지막이 맨 위다. */
public sealed interface ImageOverlay {
    public val id: String
    public val transform: OverlayTransform

    public fun withTransform(transform: OverlayTransform): ImageOverlay

    public data class Text(
        override val id: String,
        val text: String,
        val style: TextStyleSpec = TextStyleSpec(),
        override val transform: OverlayTransform = OverlayTransform(),
    ) : ImageOverlay {
        override fun withTransform(transform: OverlayTransform): Text = copy(transform = transform)
    }

    /**
     * 카탈로그 에셋으로 그리는 스티커.
     *
     * @property assetId 시스템 이모지 폰트로 렌더링하는 표준 이모지면 `emoji:<characters>`, 사용자가 넣은 사진·로고면
     *   [StickerCatalog.imageAssetId], 아니면 호스트 스티커 카탈로그의 id.
     * @property widthRatio 배율 1에서의 스티커 너비를 캔버스 너비로 나눈 값.
     */
    public data class Sticker(
        override val id: String,
        val assetId: String,
        val widthRatio: Double = 0.25,
        override val transform: OverlayTransform = OverlayTransform(),
    ) : ImageOverlay {
        override fun withTransform(transform: OverlayTransform): Sticker = copy(transform = transform)
    }

    /**
     * 사각형·원·화살표 같은 도형. 손으로 그린 획과 달리 그린 뒤에도 옮기고 크기·회전·색·굵기를 바꿀 수 있다.
     *
     * 상자 크기는 배율 1에서의 값이고 [OverlayTransform.scale]이 곱해진다. 선 굵기는 배율과 상관없이 그대로다.
     * 선·화살표는 상자 왼쪽 가운데에서 오른쪽 가운데로 긋고, 방향은 [OverlayTransform.rotationDegrees]로 정한다.
     *
     * @property widthRatio 상자 너비를 캔버스 너비로 나눈 값. `0` 초과 [MAX_SIZE_RATIO] 이하.
     * @property heightRatio 상자 높이를 캔버스 높이로 나눈 값. 선·화살표는 쓰지 않는다. `0` 이상 [MAX_SIZE_RATIO] 이하.
     */
    public data class Shape(
        override val id: String,
        val kind: ShapeKind,
        val widthRatio: Double,
        val heightRatio: Double,
        val style: ShapeStyle = ShapeStyle(),
        override val transform: OverlayTransform = OverlayTransform(),
    ) : ImageOverlay {
        override fun withTransform(transform: OverlayTransform): Shape = copy(transform = transform)

        public companion object {
            /** 상자 한 변의 최대 비율. 캔버스 밖으로 넉넉히 키울 수 있게 1보다 크다. */
            public const val MAX_SIZE_RATIO: Double = 4.0
        }
    }
}

/** 도형 종류. */
public enum class ShapeKind {
    RECTANGLE,
    ROUNDED_RECTANGLE,
    ELLIPSE,
    TRIANGLE,
    STAR,
    LINE,
    ARROW,

    /** 양쪽 끝에 화살촉이 있는 선. */
    DOUBLE_ARROW,
    ;

    /** 상자 대신 한 줄로 긋는 도형이면 `true`. 이때 높이는 쓰지 않고 채우기도 적용되지 않는다. */
    public val isLine: Boolean get() = this == LINE || this == ARROW || this == DOUBLE_ARROW
}

/**
 * 도형 모양.
 *
 * @property colorArgb 선(또는 채우기) 색.
 * @property strokeWidthShortEdgeRatio 선 굵기를 캔버스 짧은 변으로 나눈 값. `0` 초과 [MAX_STROKE_RATIO] 이하.
 * @property filled `true`면 안을 [colorArgb]로 채운다. 선·화살표에는 적용되지 않는다.
 * @property dashed `true`면 점선으로 긋는다. 채운 도형에는 적용되지 않는다.
 */
public data class ShapeStyle(
    val colorArgb: Int = 0xFFFFFFFF.toInt(),
    val strokeWidthShortEdgeRatio: Double = 0.008,
    val filled: Boolean = false,
    val dashed: Boolean = false,
) {
    public companion object {
        public const val MAX_STROKE_RATIO: Double = 0.1
    }
}

/** 그리기 레이어의 브러시 종류. */
public enum class BrushKind {
    PEN,
    MARKER,

    /** 반투명 획. 한 획 안에서 겹쳐도 더 어두워지지 않는다. */
    HIGHLIGHTER,

    /** 획 아래의 그리기 레이어만 지운다. 사진, 텍스트, 스티커는 절대 지우지 않는다. */
    ERASER,
}

/**
 * C 공간에서 획의 샘플 하나.
 *
 * @property pressure `0..1`. 굵기 변화에 쓴다.
 */
public data class StrokePoint(val x: Double, val y: Double, val pressure: Double = 1.0)

/**
 * 손가락을 대고 뗄 때까지의 획 하나. 굵기는 캔버스 짧은 변에 대한 비율이다.
 */
public data class DrawingStroke(
    val id: String,
    val points: List<StrokePoint>,
    val widthShortEdgeRatio: Double,
    val colorArgb: Int,
    val opacity: Double,
    val brush: BrushKind,
) {
    public companion object {
        /** 획당 점 개수의 상한. 더 긴 획은 기록할 때 솎아낸다. */
        public const val MAX_POINTS: Int = 2_000
    }
}

/**
 * 텍스트 폰트 id 목록. 모든 기기가 렌더링할 수 있는 내장 폰트([fontIds])와 호스트가 등록한 폰트([custom]).
 * 호스트 폰트 파일은 Android 모듈이 불러오고, 여기에는 id만 둔다.
 */
public object FontCatalog {
    public val fontIds: List<String> = listOf("sans", "sans-bold", "serif", "serif-bold", "mono", "handwriting")

    @Volatile
    private var installed: List<String> = emptyList()

    /** 호스트가 등록한 폰트 id. */
    public val custom: List<String> get() = installed

    public fun contains(id: String): Boolean = id in fontIds || id in installed

    /**
     * 호스트 폰트 id를 바꾼다.
     *
     * @throws IllegalArgumentException 내장 폰트와 id가 겹치거나 id가 중복될 때.
     */
    public fun install(ids: List<String>) {
        require(ids.none { it in fontIds }) { "Custom font ids must not reuse built-in ids" }
        require(ids.toSet().size == ids.size) { "Custom font ids must be unique" }
        installed = ids.toList()
    }
}

/**
 * 호스트가 등록한 이미지 스티커. 에셋 id는 [ASSET_PREFIX] + 호스트 id이고, 이미지는 Android 모듈이 불러온다.
 * 이모지 스티커는 [EmojiCatalog]를 쓴다. 사용자가 기기에서 고른 사진·로고와 오려 낸 피사체는 [IMAGE_PREFIX] 에셋이다.
 */
public object StickerCatalog {
    public const val ASSET_PREFIX: String = "sticker:"

    /** 편집 세션 에셋 저장소에 복사한 사용자 이미지의 에셋 id 접두사. 뒤에 에셋 파일 id가 온다. */
    public const val IMAGE_PREFIX: String = "image:"

    private val IMAGE_FILE_PATTERN = Regex("[A-Za-z0-9_-]{1,64}\\.(png|jpg)")

    /** 에셋 파일 id([fileId], 예: `<uuid>.png`)를 가리키는 사용자 이미지 스티커 에셋 id. */
    public fun imageAssetId(fileId: String): String = IMAGE_PREFIX + fileId

    /** 사용자 이미지 스티커면 에셋 파일 id. 아니거나 파일 id 형식(`png`·`jpg`, 경로 없음)이 아니면 `null`. */
    public fun imageFileOf(assetId: String): String? =
        assetId.takeIf { it.startsWith(IMAGE_PREFIX) }?.removePrefix(IMAGE_PREFIX)?.takeIf(IMAGE_FILE_PATTERN::matches)

    @Volatile
    private var installed: List<String> = emptyList()

    /** 등록한 스티커의 에셋 id. */
    public val assetIds: List<String> get() = installed

    public fun assetId(id: String): String = ASSET_PREFIX + id

    /** 이모지 스티커, 등록한 이미지 스티커, 형식이 맞는 사용자 이미지 스티커이면 `true`. 사용자 이미지 파일이 있는지는 보지 않는다. */
    public fun contains(assetId: String): Boolean = EmojiCatalog.emojiOf(assetId) != null || assetId in installed || imageFileOf(assetId) != null

    /** @throws IllegalArgumentException id가 중복될 때. */
    public fun install(ids: List<String>) {
        require(ids.toSet().size == ids.size) { "Custom sticker ids must be unique" }
        installed = ids.map(::assetId)
    }
}
