package com.naury.framekit.android.session

import com.google.common.truth.Truth.assertThat
import com.naury.framekit.core.model.ProjectId
import com.naury.framekit.core.model.SourceId
import com.naury.framekit.core.video.TimeRangeUs
import com.naury.framekit.core.video.Timeline
import com.naury.framekit.core.video.VideoClip
import com.naury.framekit.core.video.VideoProject
import kotlinx.serialization.json.Json
import org.junit.Test

class DuckMusicSnapshotTest {

    private val sources = listOf(SourceId("v"))
    private val clip = VideoClip("c", SourceId("v"), TimeRangeUs(0, 1_000_000))

    @Test
    fun `music ducking survives a json round trip`() {
        val project = VideoProject(ProjectId("p"), Timeline(listOf(clip), duckMusic = true))

        val json = Json.encodeToString(VideoProjectSnapshot.serializer(), VideoProjectSnapshot.of(project, sources))
        val restored = Json.decodeFromString(VideoProjectSnapshot.serializer(), json).toProject(sources)

        assertThat(restored.timeline.duckMusic).isTrue()
    }

    @Test
    fun `sessions saved before ducking existed restore with it off`() {
        val project = VideoProject(ProjectId("p"), Timeline(listOf(clip)))
        val json = Json.encodeToString(VideoProjectSnapshot.serializer(), VideoProjectSnapshot.of(project, sources))
        assertThat(json).doesNotContain("duckMusic")

        val restored = Json.decodeFromString(VideoProjectSnapshot.serializer(), json).toProject(sources)

        assertThat(restored.timeline.duckMusic).isFalse()
    }
}
