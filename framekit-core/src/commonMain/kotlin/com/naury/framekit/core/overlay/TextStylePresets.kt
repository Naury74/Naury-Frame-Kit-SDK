package com.naury.framekit.core.overlay

/**
 * 한 번에 적용하는 텍스트 모양 묶음.
 *
 * @property id 프리셋 id. 내장 프리셋은 [TextStylePresets.builtIn]의 id이고, 호스트 프리셋은 카탈로그의 id다.
 * @property style 적용할 모양. 크기·줄바꿈 너비·행간은 적용할 때 쓰지 않는다([TextStylePresets.apply]).
 */
public data class TextStylePreset(val id: String, val style: TextStyleSpec)

/** 내장 텍스트 스타일 프리셋과 적용 규칙. */
public object TextStylePresets {
    private const val BLACK = 0xFF000000.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()
    private val SOFT_SHADOW = ShadowSpec(0x99000000.toInt(), 0.002, 0.003, 0.006)

    /** 내장 프리셋. 글꼴은 모두 [FontCatalog.fontIds] 안의 것이다. */
    public val builtIn: List<TextStylePreset> = listOf(
        TextStylePreset("classic", TextStyleSpec(fontId = "sans-bold", colorArgb = WHITE, shadow = SOFT_SHADOW)),
        TextStylePreset("outline", TextStyleSpec(fontId = "sans-bold", colorArgb = WHITE, stroke = StrokeSpec(BLACK, 0.008))),
        TextStylePreset("label", TextStyleSpec(fontId = "sans-bold", colorArgb = BLACK, background = BackgroundSpec(WHITE, 0.012, 0.01))),
        TextStylePreset("caption", TextStyleSpec(fontId = "sans", colorArgb = WHITE, background = BackgroundSpec(0xB3000000.toInt(), 0.01, 0.004))),
        TextStylePreset("highlight", TextStyleSpec(fontId = "sans-bold", colorArgb = BLACK, background = BackgroundSpec(0xFFFFCC00.toInt(), 0.008, 0.002))),
        TextStylePreset("neon", TextStyleSpec(fontId = "sans-bold", colorArgb = WHITE, shadow = ShadowSpec(0xFF00E5FF.toInt(), 0.0, 0.0, 0.02))),
        TextStylePreset("elegant", TextStyleSpec(fontId = "serif", colorArgb = WHITE, alignment = TextAlignment.START, letterSpacingEm = 0.08, shadow = SOFT_SHADOW)),
        TextStylePreset("mono", TextStyleSpec(fontId = "mono", colorArgb = BLACK, background = BackgroundSpec(0xE6FFFFFF.toInt(), 0.008, 0.0))),
    )

    /**
     * [preset]의 글꼴·색·정렬·자간·외곽선·그림자·배경을 [current]에 덮는다. 글자 크기·줄바꿈 너비·행간은 [current] 값을 남겨
     * 이미 맞춘 배치가 바뀌지 않게 한다.
     */
    public fun apply(preset: TextStyleSpec, current: TextStyleSpec): TextStyleSpec = preset.copy(
        fontSizeHeightRatio = current.fontSizeHeightRatio,
        maxWidthRatio = current.maxWidthRatio,
        lineSpacingMultiplier = current.lineSpacingMultiplier,
    )

    /** [current]가 [preset]을 적용한 모습과 같으면 `true`. 프리셋 줄에서 지금 고른 항목을 표시할 때 쓴다. */
    public fun matches(preset: TextStyleSpec, current: TextStyleSpec): Boolean = apply(preset, current) == current
}
