package com.naury.framekit.motion

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.naury.framekit.android.input.EditorInput
import com.naury.framekit.android.output.OutputTarget
import com.naury.framekit.android.result.EditorErrorCode
import com.naury.framekit.android.result.FrameKitException
import com.naury.framekit.android.result.FrameKitResult
import com.naury.framekit.core.model.MediaType
import com.naury.framekit.motion.codec.AnimatedImageFormats
import com.naury.framekit.motion.codec.GifDecoder
import com.naury.framekit.motion.export.MotionFormat
import com.naury.framekit.motion.export.MotionSize
import com.naury.framekit.motion.headless.MotionProcessor
import com.naury.framekit.motion.model.MotionKind
import com.naury.framekit.motion.model.MotionTransition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MotionProcessorTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun clearFileProviderCache() {
        FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.let { field ->
            (field.get(null) as MutableMap<*, *>).clear()
        }
    }

    @Test
    fun `a slideshow becomes a GIF in the host folder without the editor`() = runBlocking {
        val photos = listOf(Color.RED, Color.BLUE).mapIndexed { index, color -> png("slide$index.png", color) }
        val processor = MotionProcessor(context)
        val source = processor.openSlideshow(photos.map { EditorInput.FileSource(it.absolutePath) })
        assertThat(source.kind).isEqualTo(MotionKind.SLIDESHOW)
        val project = processor.newProject(source).copy(slideDurationMs = 400, transition = MotionTransition.NONE, transitionMs = 0)
        val folder = File(context.filesDir, "host-gifs")

        val result = processor.startExport(
            project,
            source,
            MotionProcessor.settings(MotionFormat.GIF, MotionSize.SMALL, frameRate = 10),
            CoroutineScope(Dispatchers.Default),
            OutputTarget.Directory(folder.absolutePath, "show"),
        ).awaitResult() as FrameKitResult.Success

        val file = File(folder, "show.gif")
        assertThat(result.output.uri.path).isEqualTo(file.absolutePath)
        assertThat(result.output.mediaType).isEqualTo(MediaType.ANIMATED_IMAGE)
        val bytes = file.readBytes()
        assertThat(AnimatedImageFormats.isGif(bytes)).isTrue()
        assertThat(GifDecoder.decode(bytes, 1000, 100, 100_000_000).frames.size).isAtLeast(2)
    }

    @Test
    fun `projects that do not match the source are rejected before starting`() = runBlocking {
        val processor = MotionProcessor(context)
        val source = processor.openSlideshow(listOf(EditorInput.FileSource(png("one.png", Color.GREEN).absolutePath)))
        val settings = MotionProcessor.settings(MotionFormat.GIF)
        val scope = CoroutineScope(Dispatchers.Default)

        val wrongKind = assertThrows(FrameKitException::class.java) {
            processor.startExport(processor.newProject(source).copy(kind = MotionKind.ANIMATION), source, settings, scope)
        }
        assertThat(wrongKind.code).isEqualTo(EditorErrorCode.INVALID_PROJECT)
        val badSettings = assertThrows(FrameKitException::class.java) {
            processor.startExport(processor.newProject(source), source, settings.copy(frameRate = 120), scope)
        }
        assertThat(badSettings.code).isEqualTo(EditorErrorCode.INVALID_CONFIGURATION)
        val still = assertThrows(FrameKitException::class.java) { runBlocking { processor.openAnimation(EditorInput.FileSource(png("still.png", Color.RED).absolutePath)) } }
        assertThat(still.code).isEqualTo(EditorErrorCode.UNSUPPORTED_FORMAT)
    }

    private fun png(name: String, color: Int): File {
        val bitmap: Bitmap = createBitmap(64, 48).apply { eraseColor(color) }
        return File(context.cacheDir, name).apply { outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }
}
