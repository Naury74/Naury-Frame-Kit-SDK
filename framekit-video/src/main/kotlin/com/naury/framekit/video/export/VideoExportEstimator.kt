// EncoderUtil은 Media3의 @UnstableApi다. 이 모듈 안에서만 쓰고 버전을 고정해 API 변경을 빌드 단계에서 확인한다.
@file:OptIn(UnstableApi::class)

package com.naury.framekit.video.export

import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.EncoderUtil
import com.naury.framekit.core.video.SizeFit
import com.naury.framekit.core.video.TimelineTimeMapper
import com.naury.framekit.core.video.VideoBitrates
import com.naury.framekit.core.video.VideoCodec
import com.naury.framekit.video.VideoRenderPlan
import kotlin.math.roundToInt

/**
 * 저장 전에 계산한 출력 설정과 예상 크기.
 *
 * @property width 출력 너비(px).
 * @property height 출력 높이(px).
 * @property frameRate 비트레이트 계산에 쓴 초당 프레임.
 * @property codec 실제로 쓸 코덱. HEVC를 요청했어도 인코더가 없으면 [VideoCodec.H264]다.
 * @property videoBitrate 인코더에 요청할 영상 비트레이트(bps). 인코더 기본값을 쓰면 `null`.
 * @property estimatedBytes 예상 파일 크기(바이트). 실제 크기는 장면에 따라 다르다.
 * @property reducedForSize 목표 크기에 맞추려고 비트레이트를 낮췄으면 `true`.
 * @property minimumBytes 목표 크기에 맞출 수 없으면 가장 낮은 화질의 예상 크기(바이트), 맞출 수 있으면 `null`.
 */
public data class VideoExportEstimate(
    val width: Int,
    val height: Int,
    val frameRate: Int,
    val codec: VideoCodec,
    val videoBitrate: Long?,
    val estimatedBytes: Long,
    val reducedForSize: Boolean,
    val minimumBytes: Long?,
) {
    /** 목표 파일 크기에 맞출 수 없으면 `true`. 이때는 저장하지 않는다. */
    val sizeLimitUnreachable: Boolean get() = minimumBytes != null
}

/** 저장 화질·코덱·목표 크기로 실제 출력 설정을 정한다. 저장과 저장 설정 화면이 같은 계산을 쓴다. */
public object VideoExportEstimator {

    @Volatile
    private var hevcSupported: Boolean? = null

    /** 이 기기에 HEVC 인코더가 있으면 `true`. 처음 한 번 코덱 목록을 읽고 기억한다. */
    public fun isHevcSupported(): Boolean = hevcSupported ?: runCatching {
        EncoderUtil.getSupportedEncoders(MimeTypes.VIDEO_H265).isNotEmpty()
    }.getOrDefault(false).also { hevcSupported = it }

    /**
     * @param plan [VideoExportConfig.maxShortSide]로 만든 계획.
     * @param hevcAvailable HEVC 인코더가 있는지. 기본값은 [isHevcSupported].
     */
    @JvmOverloads
    public fun estimate(plan: VideoRenderPlan, config: VideoExportConfig, hevcAvailable: Boolean = isHevcSupported()): VideoExportEstimate {
        val codec = if (config.codec == VideoCodec.HEVC && hevcAvailable) VideoCodec.HEVC else VideoCodec.H264
        val width = plan.canvasSize.width
        val height = plan.canvasSize.height
        val frameRate = frameRate(plan, config.maxFrameRate)
        val durationUs = TimelineTimeMapper.durationUs(plan.project.timeline)
        val hasAudio = plan.clips.any { !it.clip.muted && !it.clip.freezeFrame && it.source.metadata.hasAudio } || plan.audio.isNotEmpty()
        val preferred = VideoBitrates.videoBitrate(width, height, frameRate, config.quality, codec, config.maxVideoBitrate)
        val limit = config.maxFileSizeBytes
        val fit = limit?.let { VideoBitrates.fitToSize(it, durationUs, hasAudio, width, height, frameRate, config.quality, codec, config.maxVideoBitrate) }
        val bitrate = (fit as? SizeFit.Fits)?.videoBitrate ?: preferred
        val reduced = bitrate < preferred
        // 기본 설정의 H.264는 이전 판과 같도록 인코더가 정하는 비트레이트(같은 식)를 그대로 쓴다.
        val requested = if (codec == VideoCodec.H264 && config.usesEncoderDefaults) null else bitrate
        return VideoExportEstimate(
            width = width,
            height = height,
            frameRate = frameRate,
            codec = codec,
            videoBitrate = requested,
            estimatedBytes = VideoBitrates.estimateBytes(bitrate, durationUs, hasAudio),
            reducedForSize = reduced,
            minimumBytes = (fit as? SizeFit.Unreachable)?.minimumBytes,
        )
    }

    /** 원본 frame rate × 속도 중 가장 큰 값을 상한으로 자른 값. 알 수 없으면 30. */
    internal fun frameRate(plan: VideoRenderPlan, maxFrameRate: Int): Int {
        val highest = plan.clips.mapNotNull { resolved -> resolved.source.frameRate?.let { it * if (resolved.clip.freezeFrame) 1.0 else resolved.clip.speed } }.maxOrNull()
        return (highest?.roundToInt() ?: DEFAULT_FRAME_RATE).coerceIn(1, maxFrameRate)
    }

    private const val DEFAULT_FRAME_RATE = 30
}
