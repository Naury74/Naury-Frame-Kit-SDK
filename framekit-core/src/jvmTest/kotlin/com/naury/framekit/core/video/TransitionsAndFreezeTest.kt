package com.naury.framekit.core.video

import com.google.common.truth.Truth.assertThat
import com.naury.framekit.core.model.MediaType
import com.naury.framekit.core.model.PixelSize
import com.naury.framekit.core.model.ProjectId
import com.naury.framekit.core.model.SourceId
import com.naury.framekit.core.model.SourceMetadata
import com.naury.framekit.core.validation.VideoProjectValidator
import org.junit.Test

class TransitionsAndFreezeTest {

    private val source = SourceId("v")
    private val metadata = mapOf(source to SourceMetadata(source, MediaType.VIDEO, "video/mp4", PixelSize(1920, 1080), durationUs = 10_000_000, hasAudio = true))

    private fun clip(id: String, start: Long, end: Long, speed: Double = 1.0) = VideoClip(id, source, TimeRangeUs(start, end), speed)

    private val twoClips = Timeline(listOf(clip("a", 0, 4_000_000), clip("b", 0, 4_000_000)))

    @Test
    fun `fade darkens toward the boundary and clears after it`() {
        val timeline = VideoTransitions.set(twoClips, "a", ClipTransition("a", TransitionKind.FADE_BLACK, 1_000_000))

        assertThat(VideoTransitions.fadeAt(timeline, 3_400_000)).isNull()
        assertThat(VideoTransitions.fadeAt(timeline, 3_500_000)!!.amount).isEqualTo(0f)
        assertThat(VideoTransitions.fadeAt(timeline, 3_750_000)!!.amount).isEqualTo(0.5f)
        assertThat(VideoTransitions.fadeAt(timeline, 4_000_000)).isEqualTo(FadeSample(TransitionKind.FADE_BLACK, 1f))
        assertThat(VideoTransitions.fadeAt(timeline, 4_250_000)!!.amount).isEqualTo(0.5f)
        assertThat(VideoTransitions.fadeAt(timeline, 4_500_000)).isNull()
        assertThat(TimelineTimeMapper.durationUs(timeline)).isEqualTo(8_000_000)
    }

    @Test
    fun `fade halves shrink to half of a short clip`() {
        val timeline = Timeline(
            listOf(clip("a", 0, 4_000_000), clip("b", 0, 600_000)),
            transitions = listOf(ClipTransition("a", TransitionKind.FADE_WHITE, 2_000_000)),
        )

        val window = VideoTransitions.windows(timeline).single()

        assertThat(window.window).isEqualTo(TimeRangeUs(3_000_000, 4_300_000))
    }

    @Test
    fun `transitions after the last or a missing clip are not used`() {
        val timeline = twoClips.copy(transitions = listOf(ClipTransition("b", TransitionKind.FADE_BLACK), ClipTransition("x", TransitionKind.FADE_BLACK)))

        assertThat(VideoTransitions.windows(timeline)).isEmpty()
        assertThat(VideoTransitions.prune(timeline).transitions.map { it.afterClipId }).containsExactly("b")
    }

    @Test
    fun `splitting a clip moves its transition to the second piece`() {
        val timeline = twoClips.copy(transitions = listOf(ClipTransition("a", TransitionKind.FADE_BLACK)))

        val split = checkNotNull(TimelineTimeMapper.split(timeline, 2_000_000, 100_000, "a2"))

        assertThat(split.transitions.single().afterClipId).isEqualTo("a2")
        assertThat(VideoTransitions.windows(split).single().boundaryUs).isEqualTo(4_000_000)
    }

    @Test
    fun `freeze frame is inserted between the split halves and shows the playhead frame`() {
        val timeline = Timeline(listOf(clip("a", 1_000_000, 5_000_000, speed = 2.0)))

        val inserted = checkNotNull(FreezeFrames.insert(timeline, 1_000_000, 2_000_000, 100_000, "f", "a2"))

        assertThat(inserted.videoClips.map { it.id }).containsExactly("a", "f", "a2").inOrder()
        val freeze = inserted.videoClips[1]
        assertThat(freeze.freezeFrame).isTrue()
        assertThat(freeze.sourceRange).isEqualTo(TimeRangeUs(3_000_000, 5_000_000))
        assertThat(freeze.outputDurationUs).isEqualTo(2_000_000)
        assertThat(TimelineTimeMapper.durationUs(inserted)).isEqualTo(4_000_000)
        assertThat(TimelineTimeMapper.locate(inserted, 2_500_000)!!.sourceTimeUs).isEqualTo(3_000_000)
    }

    @Test
    fun `freeze frame near a boundary goes to the boundary and at the end uses the last frame`() {
        val near = checkNotNull(FreezeFrames.insert(twoClips, 50_000, 1_000_000, 100_000, "f", "s"))
        val end = checkNotNull(FreezeFrames.insert(twoClips, 8_000_000, 1_000_000, 100_000, "f", "s"))

        assertThat(near.videoClips.map { it.id }).containsExactly("f", "a", "b").inOrder()
        assertThat(end.videoClips.last().sourceRange.startUs).isEqualTo(3_999_999)
    }

    @Test
    fun `splitting a freeze frame keeps the same frame`() {
        val freeze = VideoClip("f", source, TimeRangeUs(9_000_000, 12_000_000), freezeFrame = true)

        val split = checkNotNull(TimelineTimeMapper.split(Timeline(listOf(freeze)), 1_000_000, 100_000, "f2"))

        assertThat(split.videoClips.map { it.sourceRange }).containsExactly(TimeRangeUs(9_000_000, 10_000_000), TimeRangeUs(9_000_000, 11_000_000)).inOrder()
    }

    @Test
    fun `validator accepts a freeze past the source end but rejects bad transitions`() {
        val freeze = VideoClip("f", source, TimeRangeUs(9_000_000, 12_000_000), freezeFrame = true)
        val valid = VideoProject(ProjectId("p"), Timeline(listOf(clip("a", 0, 1_000_000), freeze), transitions = listOf(ClipTransition("a", TransitionKind.FADE_BLACK))))
        val badDuration = valid.copy(timeline = valid.timeline.copy(transitions = listOf(ClipTransition("a", TransitionKind.FADE_BLACK, 50_000))))
        val badFrame = valid.copy(timeline = Timeline(listOf(freeze.copy(sourceRange = TimeRangeUs(10_000_000, 11_000_000)))))

        assertThat(VideoProjectValidator.validate(valid, metadata, 100_000).isValid).isTrue()
        assertThat(VideoProjectValidator.validate(badDuration, metadata, 100_000).isValid).isFalse()
        assertThat(VideoProjectValidator.validate(badFrame, metadata, 100_000).isValid).isFalse()
    }

    @Test
    fun `bitrate follows quality and codec`() {
        val high = VideoBitrates.videoBitrate(1920, 1080, 30, VideoQuality.HIGH, VideoCodec.H264)
        val hevc = VideoBitrates.videoBitrate(1920, 1080, 30, VideoQuality.HIGH, VideoCodec.HEVC)

        assertThat(high).isEqualTo(8_709_120)
        assertThat(hevc).isEqualTo(5_225_472)
        assertThat(VideoBitrates.videoBitrate(1920, 1080, 30, VideoQuality.HIGH, VideoCodec.H264, maxBitrate = 2_000_000)).isEqualTo(2_000_000)
        assertThat(VideoBitrates.videoBitrate(16, 16, 1, VideoQuality.LOW, VideoCodec.H264)).isEqualTo(VideoBitrates.MIN_VIDEO_BITRATE)
    }

    @Test
    fun `target size lowers the bitrate until the low quality floor`() {
        val durationUs = 60_000_000L
        val preferred = VideoBitrates.fitToSize(500_000_000, durationUs, true, 1280, 720, 30, VideoQuality.HIGH, VideoCodec.H264)
        val lowered = VideoBitrates.fitToSize(20_000_000, durationUs, true, 1280, 720, 30, VideoQuality.HIGH, VideoCodec.H264)
        val impossible = VideoBitrates.fitToSize(5_000_000, durationUs, true, 1280, 720, 30, VideoQuality.HIGH, VideoCodec.H264)

        assertThat(preferred).isEqualTo(SizeFit.Fits(VideoBitrates.videoBitrate(1280, 720, 30, VideoQuality.HIGH, VideoCodec.H264)))
        val bitrate = (lowered as SizeFit.Fits).videoBitrate
        assertThat(VideoBitrates.estimateBytes(bitrate, durationUs, true)).isAtMost(20_000_000)
        assertThat(bitrate).isAtLeast(VideoBitrates.videoBitrate(1280, 720, 30, VideoQuality.LOW, VideoCodec.H264))
        assertThat((impossible as SizeFit.Unreachable).minimumBytes).isGreaterThan(5_000_000)
    }
}
