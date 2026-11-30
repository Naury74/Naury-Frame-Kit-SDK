package com.naury.framekit.android.session

import com.google.common.truth.Truth.assertThat
import com.naury.framekit.core.model.ProjectId
import com.naury.framekit.core.model.SourceId
import com.naury.framekit.core.overlay.ImageOverlay
import com.naury.framekit.core.overlay.TextAnimation
import com.naury.framekit.core.overlay.TextAnimationEffect
import com.naury.framekit.core.video.TimeRangeUs
import com.naury.framekit.core.video.TimedOverlay
import com.naury.framekit.core.video.Timeline
import com.naury.framekit.core.video.VideoClip
import com.naury.framekit.core.video.VideoProject
import kotlinx.serialization.json.Json
import org.junit.Test

class TextAnimationSnapshotTest {

    private val source = SourceId("v")

    @Test
    fun `text animation survives a json round trip`() {
        val animated = TimedOverlay(
            ImageOverlay.Text("t", "hi"),
            TimeRangeUs(0, 1_000_000),
            TextAnimation(TextAnimationEffect.TYPEWRITER, TextAnimationEffect.POP, 800_000, 300_000),
        )
        val plain = TimedOverlay(ImageOverlay.Text("u", "plain"), TimeRangeUs(0, 1_000_000))
        val project = VideoProject(ProjectId("p"), Timeline(listOf(VideoClip("a", source, TimeRangeUs(0, 1_000_000))), overlays = listOf(animated, plain)))

        val snapshot = VideoProjectSnapshot.of(project, listOf(source))
        val json = Json.encodeToString(VideoProjectSnapshot.serializer(), snapshot)
        val restored = Json.decodeFromString(VideoProjectSnapshot.serializer(), json).toProject(listOf(source))

        assertThat(restored.timeline.overlays).isEqualTo(project.timeline.overlays)
        // 효과가 없으면 저장하지 않아 이전 판과 같은 형식으로 남는다.
        assertThat(snapshot.overlays[1].animation).isNull()
    }

    @Test
    fun `overlay saved before animations existed loads without one and unknown effects read as none`() {
        val plain = TimedOverlaySnapshot.of(TimedOverlay(ImageOverlay.Text("t", "hi"), TimeRangeUs(0, 1_000)))
        val json = Json.encodeToString(TimedOverlaySnapshot.serializer(), plain)
        assertThat(json).doesNotContain("animation")
        assertThat(Json.decodeFromString(TimedOverlaySnapshot.serializer(), json).toModel().animation).isEqualTo(TextAnimation.NONE)

        val unknown = TextAnimationSnapshot(enter = "SPIN", exit = "FADE", enterDurationUs = 1, exitDurationUs = 99_000_000).toModel()
        assertThat(unknown.enter).isEqualTo(TextAnimationEffect.NONE)
        assertThat(unknown.exit).isEqualTo(TextAnimationEffect.FADE)
        assertThat(unknown.enterDurationUs).isEqualTo(TextAnimation.MIN_DURATION_US)
        assertThat(unknown.exitDurationUs).isEqualTo(TextAnimation.MAX_DURATION_US)
    }
}
