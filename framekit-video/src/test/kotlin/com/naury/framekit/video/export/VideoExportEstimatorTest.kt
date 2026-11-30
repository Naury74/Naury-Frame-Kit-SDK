package com.naury.framekit.video.export

import com.google.common.truth.Truth.assertThat
import com.naury.framekit.android.source.SourceLocation
import com.naury.framekit.core.model.MediaType
import com.naury.framekit.core.model.PixelSize
import com.naury.framekit.core.model.ProjectId
import com.naury.framekit.core.model.SourceId
import com.naury.framekit.core.model.SourceMetadata
import com.naury.framekit.core.validation.ValidationResult
import com.naury.framekit.core.video.TimeRangeUs
import com.naury.framekit.core.video.Timeline
import com.naury.framekit.core.video.VideoBitrates
import com.naury.framekit.core.video.VideoClip
import com.naury.framekit.core.video.VideoCodec
import com.naury.framekit.core.video.VideoProject
import com.naury.framekit.core.video.VideoQuality
import com.naury.framekit.video.VideoPlanFactory
import com.naury.framekit.video.source.VideoSourceInfo
import org.junit.Test
import java.io.File

class VideoExportEstimatorTest {

    private val id = SourceId("v")
    private val info = VideoSourceInfo(
        metadata = SourceMetadata(id, MediaType.VIDEO, "video/mp4", PixelSize(1920, 1080), 60_000_000, hasAudio = true),
        encodedSize = PixelSize(1920, 1080),
        rotationDegrees = 0,
        videoMimeType = "video/avc",
        audioMimeType = "audio/mp4a-latm",
        frameRate = 60f,
        isHdr = false,
    )

    private fun plan(maxShortSide: Int) = VideoPlanFactory.create(
        VideoProject(ProjectId("p"), Timeline(listOf(VideoClip("a", id, TimeRangeUs(0, 60_000_000))))),
        mapOf(id to info),
        mapOf(id to SourceLocation.LocalFile(File("/dev/null"))),
        maxShortSide,
    )

    @Test
    fun `default config keeps the encoder default bitrate`() {
        val estimate = VideoExportEstimator.estimate(plan(1080), VideoExportConfig(), hevcAvailable = true)

        assertThat(estimate.videoBitrate).isNull()
        assertThat(estimate.frameRate).isEqualTo(30)
        assertThat(estimate.estimatedBytes).isEqualTo(VideoBitrates.estimateBytes(8_709_120, 60_000_000, hasAudio = true))
    }

    @Test
    fun `hevc falls back to h264 without an encoder`() {
        val config = VideoExportConfig(codec = VideoCodec.HEVC)

        assertThat(VideoExportEstimator.estimate(plan(1080), config, hevcAvailable = false).codec).isEqualTo(VideoCodec.H264)
        assertThat(VideoExportEstimator.estimate(plan(1080), config, hevcAvailable = true).videoBitrate).isEqualTo(5_225_472)
    }

    @Test
    fun `file size limit lowers the bitrate or reports it cannot be met`() {
        val fits = VideoExportEstimator.estimate(plan(720), VideoExportConfig(maxShortSide = 720, maxFileSizeBytes = 20_000_000), hevcAvailable = false)
        val impossible = VideoExportEstimator.estimate(plan(720), VideoExportConfig(maxShortSide = 720, maxFileSizeBytes = 5_000_000), hevcAvailable = false)

        assertThat(fits.reducedForSize).isTrue()
        assertThat(fits.estimatedBytes).isAtMost(20_000_000)
        assertThat(impossible.sizeLimitUnreachable).isTrue()
        assertThat(impossible.minimumBytes!!).isGreaterThan(5_000_000)
    }

    @Test
    fun `config validates bitrate and size limits`() {
        assertThat(VideoExportConfig(maxVideoBitrate = 10).validate()).isInstanceOf(ValidationResult.Invalid::class.java)
        assertThat(VideoExportConfig(maxFileSizeBytes = 10).validate()).isInstanceOf(ValidationResult.Invalid::class.java)
        assertThat(VideoExportConfig(quality = VideoQuality.LOW, maxVideoBitrate = 2_000_000, maxFileSizeBytes = 1_000_000).validate().isValid).isTrue()
    }
}
