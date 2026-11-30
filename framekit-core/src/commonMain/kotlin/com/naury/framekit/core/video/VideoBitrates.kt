package com.naury.framekit.core.video

import kotlin.math.ceil
import kotlin.math.roundToLong

/** 영상 저장 화질. 화소·프레임당 비트 수로 비트레이트를 정한다([VideoBitrates.bitsPerPixel]). */
public enum class VideoQuality {
    /** 작은 파일. 메시지로 보내는 등 크기가 중요할 때. */
    LOW,

    /** 크기와 화질의 균형. */
    STANDARD,

    /** 높은 화질. 기본값이며 이전 판의 저장 화질과 같다. */
    HIGH,
}

/** 영상 저장 코덱. */
public enum class VideoCodec {
    /** H.264(AVC). 모든 기기에서 만들고 재생할 수 있다. */
    H264,

    /** H.265(HEVC). 같은 화질에서 파일이 작다. 인코더가 없는 기기에서는 H.264로 저장한다. */
    HEVC,
}

/** 목표 파일 크기에 맞춘 결과. */
public sealed interface SizeFit {
    /** @property videoBitrate 쓸 영상 비트레이트(bps). */
    public data class Fits(val videoBitrate: Long) : SizeFit

    /** 가장 낮은 화질로도 목표를 넘는다. @property minimumBytes 가장 낮은 화질로 저장할 때의 예상 크기(바이트). */
    public data class Unreachable(val minimumBytes: Long) : SizeFit
}

/**
 * 영상 비트레이트와 파일 크기 계산. Android와 iOS가 같은 표와 식을 쓴다.
 *
 * 비트레이트는 `너비 × 높이 × 초당 프레임 × 화소당 비트`이며, HEVC는 H.264의 [HEVC_FACTOR]배다. 소리는 [AUDIO_BITRATE]의 AAC다.
 * 크기 예상에는 MP4 컨테이너 여유 [CONTAINER_OVERHEAD_RATIO]와 [CONTAINER_OVERHEAD_BYTES]를 더한다.
 */
public object VideoBitrates {
    /** AAC 소리 비트레이트(bps). */
    public const val AUDIO_BITRATE: Int = 128_000

    /** 영상 비트레이트 하한(bps). */
    public const val MIN_VIDEO_BITRATE: Long = 100_000L

    /** HEVC 비트레이트 배율. */
    public const val HEVC_FACTOR: Double = 0.6

    public const val CONTAINER_OVERHEAD_RATIO: Double = 0.02
    public const val CONTAINER_OVERHEAD_BYTES: Long = 64_000L

    /** 인코더가 목표 비트레이트를 조금 넘는 것을 감안해 목표 크기의 이 비율만 쓴다. */
    public const val SIZE_SAFETY: Double = 0.95

    /** 화소·프레임당 비트 수. */
    public fun bitsPerPixel(quality: VideoQuality, codec: VideoCodec): Double {
        val h264 = when (quality) {
            VideoQuality.LOW -> 0.05
            VideoQuality.STANDARD -> 0.09
            VideoQuality.HIGH -> 0.14
        }
        return if (codec == VideoCodec.HEVC) h264 * HEVC_FACTOR else h264
    }

    /**
     * 영상 비트레이트(bps).
     *
     * @param width 출력 너비(px), 1 이상.
     * @param height 출력 높이(px), 1 이상.
     * @param frameRate 출력 초당 프레임, 1 이상.
     * @param maxBitrate 비트레이트 상한(bps). 없으면 `null`. 결과는 [MIN_VIDEO_BITRATE]보다 낮아지지 않는다.
     */
    public fun videoBitrate(width: Int, height: Int, frameRate: Int, quality: VideoQuality, codec: VideoCodec, maxBitrate: Long? = null): Long {
        val natural = (width.toDouble() * height * frameRate * bitsPerPixel(quality, codec)).roundToLong()
        return minOf(natural, maxBitrate ?: Long.MAX_VALUE).coerceAtLeast(MIN_VIDEO_BITRATE)
    }

    /**
     * 예상 파일 크기(바이트).
     *
     * @param videoBitrate 영상 비트레이트(bps).
     * @param durationUs 결과 길이(µs).
     * @param hasAudio 소리 트랙이 있으면 `true`.
     */
    public fun estimateBytes(videoBitrate: Long, durationUs: Long, hasAudio: Boolean): Long {
        val bits = (videoBitrate + if (hasAudio) AUDIO_BITRATE else 0).toDouble() * durationUs.coerceAtLeast(0) / 1_000_000
        return ceil(bits / 8 * (1 + CONTAINER_OVERHEAD_RATIO)).toLong() + CONTAINER_OVERHEAD_BYTES
    }

    /**
     * [maxBytes]를 넘지 않는 영상 비트레이트. 고른 화질로 이미 맞으면 그 비트레이트를, 아니면 목표에 맞춰 낮춘 비트레이트를 준다.
     * 낮춘 값이 [VideoQuality.LOW]의 비트레이트보다 낮아야 하면 [SizeFit.Unreachable]이다.
     *
     * @param maxBytes 목표 파일 크기 상한(바이트), 1 이상.
     * @param durationUs 결과 길이(µs).
     */
    public fun fitToSize(
        maxBytes: Long,
        durationUs: Long,
        hasAudio: Boolean,
        width: Int,
        height: Int,
        frameRate: Int,
        quality: VideoQuality,
        codec: VideoCodec,
        maxBitrate: Long? = null,
    ): SizeFit {
        val preferred = videoBitrate(width, height, frameRate, quality, codec, maxBitrate)
        val minimum = minOf(preferred, videoBitrate(width, height, frameRate, VideoQuality.LOW, codec, maxBitrate))
        val seconds = durationUs.coerceAtLeast(1) / 1_000_000.0
        val payload = (maxBytes * SIZE_SAFETY - CONTAINER_OVERHEAD_BYTES) / (1 + CONTAINER_OVERHEAD_RATIO)
        val budget = (payload * 8 / seconds - if (hasAudio) AUDIO_BITRATE else 0).toLong()
        return when {
            budget >= preferred -> SizeFit.Fits(preferred)
            budget >= minimum -> SizeFit.Fits(budget)
            else -> SizeFit.Unreachable(estimateBytes(minimum, durationUs, hasAudio))
        }
    }
}
