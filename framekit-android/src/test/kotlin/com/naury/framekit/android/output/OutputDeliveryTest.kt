package com.naury.framekit.android.output

import android.app.Application
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.naury.framekit.android.result.EditedMedia
import com.naury.framekit.android.result.EditorErrorCode
import com.naury.framekit.android.result.FrameKitException
import com.naury.framekit.core.model.MediaType
import com.naury.framekit.core.validation.ValidationResult
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
class OutputDeliveryTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val store = AppFileOutputStore(context)

    @Before
    fun clearFileProviderCache() {
        FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.let { field ->
            (field.get(null) as MutableMap<*, *>).clear()
        }
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @Test
    fun `names and folders are validated`() {
        assertThat(OutputTarget.Gallery().validate()).isEqualTo(ValidationResult.Valid)
        assertThat(OutputTarget.Gallery("My App", "Edit_{date}").validate()).isEqualTo(ValidationResult.Valid)
        listOf(
            OutputTarget.Gallery(albumName = "a/b"),
            OutputTarget.Gallery(albumName = ".hidden"),
            OutputTarget.Gallery(fileNamePattern = ""),
            OutputTarget.Gallery(fileNamePattern = "x".repeat(101)),
            OutputTarget.Gallery(fileNamePattern = "photo_{index}"),
            OutputTarget.Gallery(fileNamePattern = "a:b"),
            OutputTarget.Directory("relative/dir"),
        ).forEach { target -> assertThat(target.validate()).isInstanceOf(ValidationResult.Invalid::class.java) }
        assertThat(OutputTarget.Directory(context.filesDir.absolutePath).validate()).isEqualTo(ValidationResult.Valid)
    }

    @Test
    fun `the pattern expands date and time`() {
        // 2027-01-14 09:30:05 UTC
        val name = OutputDelivery.fileName(OutputTarget.Directory("/x", "Edit_{date}-{time}"), 1_799_919_005_000L)
        assertThat(name).isEqualTo("Edit_20270114-093005")
    }

    @Test
    fun `directory delivery moves files, adds suffixes and removes the app copies`() {
        val directory = File(context.filesDir, "host/out")
        val first = published("jpg", 1)
        val second = published("jpg", 2)
        val original = first.copy(uri = Uri.parse("content://host/original"), isOriginal = true)

        val delivered = OutputDelivery.deliver(store, listOf(first, original, second), OutputTarget.Directory(directory.absolutePath, "photo"), clock = { 0L })

        assertThat(delivered.map { it.uri.lastPathSegment }).containsExactly("photo.jpg", "original", "photo_1.jpg").inOrder()
        assertThat(delivered[0].uri.scheme).isEqualTo("file")
        assertThat(File(directory, "photo.jpg").readBytes()).isEqualTo(byteArrayOf(1))
        assertThat(File(directory, "photo_1.jpg").readBytes()).isEqualTo(byteArrayOf(2))
        assertThat(delivered[1]).isEqualTo(original)
        assertThat(store.directory.listFiles().orEmpty().filter { !it.name.startsWith(".") }).isEmpty()
    }

    @Test
    fun `a failed delivery removes everything it produced`() {
        val blocked = File(context.filesDir, "blocked").apply { writeText("file, not a folder") }
        val media = published("png", 3)

        val error = assertThrows(FrameKitException::class.java) {
            OutputDelivery.deliver(store, listOf(media), OutputTarget.Directory(File(blocked, "sub").absolutePath))
        }

        assertThat(error.code).isEqualTo(EditorErrorCode.OUTPUT_WRITE_FAILED)
        assertThat(store.directory.listFiles().orEmpty().filter { !it.name.startsWith(".") }).isEmpty()
    }

    @Test
    @Config(sdk = [28])
    fun `gallery below API 29 needs the declared storage permission`() {
        val error = assertThrows(FrameKitException::class.java) { OutputDelivery.check(store, OutputTarget.Gallery()) }
        assertThat(error.code).isEqualTo(EditorErrorCode.INVALID_CONFIGURATION)
    }

    @Test
    fun `app file and invalid targets`() {
        val media = published("jpg", 4)
        assertThat(OutputDelivery.deliver(store, listOf(media), OutputTarget.AppFile)).containsExactly(media)
        OutputDelivery.check(store, OutputTarget.Gallery())
        val error = assertThrows(FrameKitException::class.java) { OutputDelivery.check(store, OutputTarget.Gallery(albumName = "")) }
        assertThat(error.code).isEqualTo(EditorErrorCode.INVALID_CONFIGURATION)
    }

    private fun published(extension: String, byte: Int): EditedMedia {
        val partial = store.createPartial(extension).apply { writeBytes(byteArrayOf(byte.toByte())) }
        val file = store.publish(partial, extension)
        return EditedMedia(store.uriFor(file), MediaType.IMAGE, 1, 1, null, "image/jpeg", file.length())
    }
}
