package com.naury.framekit.image.decode

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.naury.framekit.android.result.EditorErrorCode
import com.naury.framekit.android.result.FrameKitException
import com.naury.framekit.core.model.SourceId
import com.naury.framekit.image.testing.FileSourceResolver
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IsoImageBrandTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `ftyp brands tell still HEIC, HEIF, AVIF and sequences apart`() {
        assertThat(brand("heic", "mif1", "heic")).isEqualTo(IsoImageBrand.HEIC)
        assertThat(brand("mif1", "mif1", "heic")).isEqualTo(IsoImageBrand.HEIC)
        assertThat(brand("mif1", "mif1", "miaf")).isEqualTo(IsoImageBrand.HEIF)
        assertThat(brand("avif", "mif1", "miaf", "MA1B")).isEqualTo(IsoImageBrand.AVIF)
        assertThat(brand("avis", "avif", "msf1")).isEqualTo(IsoImageBrand.AVIF_SEQUENCE)
        assertThat(brand("msf1", "msf1", "hevc")).isEqualTo(IsoImageBrand.HEIF_SEQUENCE)
        assertThat(brand("isom", "isom", "mp42")).isNull()
        assertThat(IsoImageBrand.read(ByteArrayInputStream(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())))).isNull()
    }

    @Test
    @Config(sdk = [27])
    fun `HEIF below API 28 is reported as unsupported, not damaged`() {
        assertThat(readError(ftyp("heic", "mif1", "heic"))).isEqualTo(EditorErrorCode.UNSUPPORTED_FORMAT)
        assertThat(SupportedImageFormats.isSupported("image/heic")).isFalse()
    }

    @Test
    @Config(sdk = [30])
    fun `AVIF below API 31 is unsupported while HEIF is listed`() {
        assertThat(readError(ftyp("avif", "mif1", "avif"))).isEqualTo(EditorErrorCode.UNSUPPORTED_FORMAT)
        assertThat(SupportedImageFormats.isSupported("image/heif")).isTrue()
        assertThat(SupportedImageFormats.isSupported("image/avif")).isFalse()
    }

    @Test
    fun `an undecodable or animated HEIF stays unsupported on newer devices`() {
        // 테스트 환경에는 HEVC·AV1 디코더가 없어 크기를 읽지 못한다. 기기에 디코더가 없을 때와 같다.
        assertThat(readError(ftyp("heic", "mif1", "heic"))).isEqualTo(EditorErrorCode.UNSUPPORTED_FORMAT)
        assertThat(readError(ftyp("avis", "avif"))).isEqualTo(EditorErrorCode.UNSUPPORTED_FORMAT)
        assertThat(SupportedImageFormats.mimeTypes).containsAtLeast("image/heic", "image/heif", "image/avif")
    }

    private fun readError(bytes: ByteArray): EditorErrorCode {
        val file = File(context.cacheDir, "brand_${System.nanoTime()}.bin").apply { writeBytes(bytes) }
        val error = assertThrows(FrameKitException::class.java) { ImageMetadataReader(FileSourceResolver("s" to file)).read(SourceId("s")) }
        return error.code
    }

    private fun brand(major: String, vararg compatible: String) = IsoImageBrand.read(ByteArrayInputStream(ftyp(major, *compatible)))

    private fun ftyp(major: String, vararg compatible: String): ByteArray {
        val size = 16 + compatible.size * 4
        val header = byteArrayOf((size ushr 24).toByte(), (size ushr 16).toByte(), (size ushr 8).toByte(), size.toByte())
        // 뒤에 meta 상자 등이 이어지는 것처럼 0을 덧붙인다.
        return header + "ftyp".toByteArray() + major.toByteArray() + ByteArray(4) + compatible.joinToString("").toByteArray() + ByteArray(64)
    }
}
