package com.naury.framekit.android.catalog

import android.os.Parcel
import com.google.common.truth.Truth.assertThat
import com.naury.framekit.core.overlay.BackgroundSpec
import com.naury.framekit.core.overlay.ShadowSpec
import com.naury.framekit.core.overlay.StrokeSpec
import com.naury.framekit.core.overlay.TextAlignment
import com.naury.framekit.core.overlay.TextStyleSpec
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CustomTextStyleTest {

    private val brand = CustomTextStyle(
        "brand",
        "Brand",
        TextStyleSpec(
            fontId = "serif-bold",
            colorArgb = 0xFF112233.toInt(),
            alignment = TextAlignment.END,
            letterSpacingEm = 0.1,
            stroke = StrokeSpec(0xFF000000.toInt(), 0.004),
            shadow = ShadowSpec(0x80000000.toInt(), 0.001, 0.002, 0.003),
            background = BackgroundSpec(0xCCFFFFFF.toInt(), 0.01, 0.02),
        ),
    )

    @Test
    fun `catalog with text styles survives a parcel round trip`() {
        val catalog = EditorCatalog(textStyles = listOf(brand, CustomTextStyle("plain", "Plain", TextStyleSpec())), showDefaultTextStyles = false)
        val parcel = Parcel.obtain()
        try {
            parcel.writeParcelable(catalog, 0)
            parcel.setDataPosition(0)
            @Suppress("DEPRECATION")
            val restored = parcel.readParcelable<EditorCatalog>(EditorCatalog::class.java.classLoader)
            assertThat(restored).isEqualTo(catalog)
        } finally {
            parcel.recycle()
        }
        assertThat(catalog.isEmpty).isFalse()
    }

    @Test
    fun `validation checks ids fonts and decoration sizes`() {
        assertThat(EditorCatalog(textStyles = listOf(brand)).validate().isValid).isTrue()
        val clash = CustomTextStyle("classic", "Classic", TextStyleSpec())
        val badFont = CustomTextStyle("x", "X", TextStyleSpec(fontId = "missing"))
        val huge = CustomTextStyle("y", "Y", TextStyleSpec(stroke = StrokeSpec(0, 0.5)))
        val blank = CustomTextStyle("z", " ", TextStyleSpec())
        listOf(clash, badFont, huge, blank, brand.copy(id = "Bad Id")).forEach { style ->
            assertThat(EditorCatalog(textStyles = listOf(style)).validate().isValid).isFalse()
        }
        assertThat(EditorCatalog(textStyles = listOf(brand, brand)).validate().isValid).isFalse()
        // 같은 카탈로그의 호스트 폰트는 쓸 수 있다.
        val font = CustomFont("brand-font", "Brand", CatalogFile.Asset("fonts/brand.ttf"))
        val withFont = CustomTextStyle("f", "F", TextStyleSpec(fontId = "brand-font"))
        assertThat(EditorCatalog(fonts = listOf(font), textStyles = listOf(withFont)).validate().isValid).isTrue()
    }
}
