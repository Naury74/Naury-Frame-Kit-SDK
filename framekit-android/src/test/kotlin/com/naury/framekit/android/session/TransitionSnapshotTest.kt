package com.naury.framekit.android.session

import com.google.common.truth.Truth.assertThat
import com.naury.framekit.core.model.ProjectId
import com.naury.framekit.core.model.SourceId
import com.naury.framekit.core.video.ClipTransition
import com.naury.framekit.core.video.TimeRangeUs
import com.naury.framekit.core.video.Timeline
import com.naury.framekit.core.video.TransitionKind
import com.naury.framekit.core.video.VideoClip
import com.naury.framekit.core.video.VideoProject
import kotlinx.serialization.json.Json
import org.junit.Test

class TransitionSnapshotTest {

    private val source = SourceId("v")

    @Test
    fun `transitions and freeze frames survive a json round trip`() {
        val clips = listOf(
            VideoClip("a", source, TimeRangeUs(0, 1_000_000)),
            VideoClip("f", source, TimeRangeUs(500_000, 2_500_000), freezeFrame = true),
        )
        val project = VideoProject(ProjectId("p"), Timeline(clips, transitions = listOf(ClipTransition("a", TransitionKind.FADE_WHITE, 1_500_000))))

        val json = Json.encodeToString(VideoProjectSnapshot.serializer(), VideoProjectSnapshot.of(project, listOf(source)))
        val restored = Json.decodeFromString(VideoProjectSnapshot.serializer(), json).toProject(listOf(source))

        assertThat(restored.timeline).isEqualTo(project.timeline)
    }

    @Test
    fun `snapshot written before transitions existed loads without them`() {
        val json = """{"projectId":"p","revision":1,"grainSeed":0,"clips":[{"id":"a","sourceIndex":0,"startUs":0,"endUs":1000000}]}"""

        val restored = Json { ignoreUnknownKeys = true }.decodeFromString(VideoProjectSnapshot.serializer(), json).toProject(listOf(source))

        assertThat(restored.timeline.transitions).isEmpty()
        assertThat(restored.timeline.videoClips.single().freezeFrame).isFalse()
    }

    @Test
    fun `unknown transition kind is dropped`() {
        assertThat(TransitionSnapshot("a", "WIPE").toModel()).isNull()
    }
}
