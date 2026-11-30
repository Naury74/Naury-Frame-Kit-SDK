package com.naury.framekit.android.project

import android.net.Uri
import android.os.Parcel
import com.google.common.truth.Truth.assertThat
import com.naury.framekit.android.input.EditorInput
import com.naury.framekit.android.result.EditedMedia
import com.naury.framekit.android.result.FrameKitResult
import com.naury.framekit.android.result.FrameKitResultCodec
import com.naury.framekit.android.session.ImageProjectSnapshot
import com.naury.framekit.android.session.SourceFingerprint
import com.naury.framekit.android.session.SourceReference
import com.naury.framekit.core.model.ImageProject
import com.naury.framekit.core.model.MediaType
import com.naury.framekit.core.model.ProjectId
import com.naury.framekit.core.model.SourceId
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class EditedProjectTest {

    private val fingerprint = SourceFingerprint("image/jpeg", 400, 300, 6)
    private val page = EditedImagePage(
        SourceReference.Content("content://host/photo/1"),
        fingerprint,
        ImageProjectSnapshot.of(ImageProject(ProjectId("p"), SourceId("s"))),
    )

    @Test
    fun `the value round-trips through text, parcels and activity results`() {
        val project = checkNotNull(EditedProject.ofImages(listOf(page, page.copy(source = SourceReference.LocalFile("/data/b.jpg")))))

        val restored = EditedProject.fromValue(project.value)
        assertThat(restored).isEqualTo(project)
        assertThat(restored.mediaType).isEqualTo(MediaType.IMAGE)
        assertThat(restored.sourceCount).isEqualTo(2)
        assertThat(restored.input).isEqualTo(EditorInput.Multiple(listOf(EditorInput.UriSource(Uri.parse("content://host/photo/1")), EditorInput.FileSource("/data/b.jpg"))))
        assertThat(restored.imagePages?.first()?.fingerprint).isEqualTo(fingerprint)

        val parcel = Parcel.obtain()
        try {
            parcel.writeParcelable(project, 0)
            parcel.setDataPosition(0)
            @Suppress("DEPRECATION")
            assertThat(parcel.readParcelable<EditedProject>(EditedProject::class.java.classLoader)).isEqualTo(project)
        } finally {
            parcel.recycle()
        }

        val media = EditedMedia(Uri.parse("content://x/1"), MediaType.IMAGE, 1, 1, null, "image/jpeg", 1)
        val (code, data) = FrameKitResultCodec.encode(FrameKitResult.Success(media, project = project))
        assertThat((FrameKitResultCodec.decode(code, data) as FrameKitResult.Success).project).isEqualTo(project)
    }

    @Test
    fun `newer values with unknown fields are read and incompatible ones are rejected`() {
        val value = checkNotNull(EditedProject.ofImages(listOf(page))).value
        val newer = value.replaceFirst("{", "{\"futureField\":{\"a\":1},").replace("\"version\":1", "\"version\":7")
        assertThat(EditedProject.fromValue(newer).sourceCount).isEqualTo(1)

        assertThrows(IllegalArgumentException::class.java) { EditedProject.fromValue(value.replace("\"minReaderVersion\":1", "\"minReaderVersion\":2")) }
        assertThrows(IllegalArgumentException::class.java) { EditedProject.fromValue("{\"format\":\"other\"}") }
        assertThrows(IllegalArgumentException::class.java) { EditedProject.fromValue("not json") }
    }

    @Test
    fun `requests must pass the same number of plain sources to the matching editor`() {
        val project = checkNotNull(EditedProject.ofImages(listOf(page)))
        assertThat(project.issuesFor(EditorInput.UriSource(Uri.parse("content://host/moved")), MediaType.IMAGE)).isEmpty()
        assertThat(project.issuesFor(EditorInput.Pick(), MediaType.IMAGE)).isNotEmpty()
        assertThat(project.issuesFor(EditorInput.Multiple(listOf(EditorInput.FileSource("/a"), EditorInput.FileSource("/b"))), MediaType.IMAGE)).isNotEmpty()
        assertThat(project.issuesFor(EditorInput.FileSource("/a"), MediaType.VIDEO)).isNotEmpty()
    }
}
