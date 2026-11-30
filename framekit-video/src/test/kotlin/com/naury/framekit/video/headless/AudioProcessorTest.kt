package com.naury.framekit.video.headless

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.naury.framekit.android.output.OutputTarget
import com.naury.framekit.android.result.EditorErrorCode
import com.naury.framekit.android.result.FrameKitException
import com.naury.framekit.android.source.SourceLocation
import com.naury.framekit.core.model.MediaType
import com.naury.framekit.core.model.PixelSize
import com.naury.framekit.core.model.SourceId
import com.naury.framekit.core.model.SourceMetadata
import com.naury.framekit.core.video.AudioRole
import com.naury.framekit.core.video.TimeRangeUs
import com.naury.framekit.video.source.AudioSourceInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class AudioProcessorTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val processor = AudioProcessor(context)
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    @Test
    fun `new projects place sources one after another on the voice lane`() {
        val project = processor.newProject(listOf(source("a", 2_000_000), source("b", 3_000_000)))

        assertThat(project.clips.map { it.timelineStartUs }).containsExactly(0L, 2_000_000L).inOrder()
        assertThat(project.clips.map { it.role }.toSet()).containsExactly(AudioRole.VOICE)
        assertThat(project.durationUs).isEqualTo(5_000_000)
    }

    @Test
    fun `projects and settings out of range are rejected before starting`() {
        val a = source("a", 2_000_000)
        val project = processor.newProject(listOf(a))

        fun code(block: () -> Unit) = assertThrows(FrameKitException::class.java) { block() }.code
        assertThat(code { processor.startExport(project, emptyList(), scope = scope) }).isEqualTo(EditorErrorCode.INVALID_PROJECT)
        val tooLong = project.copy(clips = project.clips.map { it.copy(sourceRange = TimeRangeUs(0, 9_000_000)) })
        assertThat(code { processor.startExport(tooLong, listOf(a), scope = scope) }).isEqualTo(EditorErrorCode.INVALID_PROJECT)
        val loud = project.copy(clips = project.clips.map { it.copy(volume = 3.0) })
        assertThat(code { processor.startExport(loud, listOf(a), scope = scope) }).isEqualTo(EditorErrorCode.INVALID_PROJECT)
        assertThat(code { processor.startExport(project, listOf(a), bitrate = 8_000, scope = scope) }).isEqualTo(EditorErrorCode.INVALID_CONFIGURATION)
        assertThat(code { processor.startExport(project, listOf(a), scope = scope, target = OutputTarget.Directory("relative")) }).isEqualTo(EditorErrorCode.INVALID_CONFIGURATION)
    }

    private fun source(id: String, durationUs: Long): AudioSource {
        val metadata = SourceMetadata(SourceId(id), MediaType.AUDIO, "audio/mp4a-latm", PixelSize(0, 0), durationUs, hasAudio = true)
        return AudioSource(metadata, AudioSourceInfo(metadata, "audio/mp4a-latm"), SourceLocation.LocalFile(File(context.cacheDir, "$id.m4a")))
    }
}
