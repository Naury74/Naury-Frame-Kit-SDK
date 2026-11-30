package com.naury.framekit.video.export

import android.os.Parcelable
import com.naury.framekit.core.validation.ValidationCode
import com.naury.framekit.core.validation.ValidationIssue
import com.naury.framekit.core.validation.ValidationResult
import com.naury.framekit.core.video.VideoBitrates
import com.naury.framekit.core.video.VideoCodec
import com.naury.framekit.core.video.VideoQuality
import kotlinx.parcelize.Parcelize

/**
 * 영상 내보내기 출력 설정이다. 출력은 H.264(또는 HEVC) 영상과 AAC 오디오를 담은 SDR MP4다.
 *
 * @property maxShortSide 출력 짧은 변의 상한(픽셀). 1080이면 가로·세로 영상 모두 1080p가 된다.
 *   출력은 편집된 원본보다 커지지 않는다.
 * @property maxFrameRate 이 frame rate를 넘는 프레임은 버린다. 실제 frame rate는 결과에 보고한다.
 * @property allowFallback `false`면 인코더가 다른 해상도나 코덱 설정을 제안할 때 받아들이지 않고
 *   내보내기를 실패시킨다. HEVC 인코더가 없어 H.264로 바꾸는 것은 이 값과 상관없이 한다.
 * @property quality 화질. 비트레이트는 [VideoBitrates.videoBitrate]로 정한다. 기본값 [VideoQuality.HIGH]는 이전 판과 같다.
 * @property codec 코덱. [VideoCodec.HEVC]인데 기기에 인코더가 없으면 H.264로 저장하고 `CODEC_FALLBACK` 경고를 붙인다.
 *   기기 지원 여부는 [VideoExportEstimator.isHevcSupported]로 알 수 있다.
 * @property maxVideoBitrate 영상 비트레이트 상한(bps), [MIN_VIDEO_BITRATE]..[MAX_VIDEO_BITRATE]. 없으면 `null`.
 * @property maxFileSizeBytes 결과 파일 크기 상한(바이트), [MIN_FILE_SIZE_BYTES] 이상. 길이와 소리 비트레이트로 영상 비트레이트를
 *   낮춰 맞추고 `QUALITY_REDUCED_FOR_SIZE` 경고를 붙인다. 가장 낮은 화질로도 넘으면 파일을 만들지 않고 `UNSUPPORTED_OPERATION`으로
 *   실패한다. 인코더가 목표를 넘기면 한 번 더 낮춰 저장하고, 그래도 넘으면 같은 오류로 실패한다.
 */
@Parcelize
public data class VideoExportConfig @JvmOverloads constructor(
    val maxShortSide: Int = 1080,
    val maxFrameRate: Int = 30,
    val allowFallback: Boolean = true,
    val quality: VideoQuality = VideoQuality.HIGH,
    val codec: VideoCodec = VideoCodec.H264,
    val maxVideoBitrate: Long? = null,
    val maxFileSizeBytes: Long? = null,
) : Parcelable {

    /** 비트레이트를 직접 정하지 않고 인코더 기본값(이전 판과 같은 출력)을 쓰는 설정이면 `true`. */
    internal val usesEncoderDefaults: Boolean
        get() = quality == VideoQuality.HIGH && maxVideoBitrate == null && maxFileSizeBytes == null

    public fun validate(): ValidationResult {
        val issues = mutableListOf<ValidationIssue>()
        if (maxShortSide !in MIN_SHORT_SIDE..MAX_SHORT_SIDE) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "export.maxShortSide", "Expected $MIN_SHORT_SIDE..$MAX_SHORT_SIDE")
        }
        if (maxFrameRate !in 1..MAX_FRAME_RATE) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "export.maxFrameRate", "Expected 1..$MAX_FRAME_RATE")
        }
        if (maxVideoBitrate != null && maxVideoBitrate !in MIN_VIDEO_BITRATE..MAX_VIDEO_BITRATE) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "export.maxVideoBitrate", "Expected $MIN_VIDEO_BITRATE..$MAX_VIDEO_BITRATE")
        }
        if (maxFileSizeBytes != null && maxFileSizeBytes < MIN_FILE_SIZE_BYTES) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "export.maxFileSizeBytes", "Must be at least $MIN_FILE_SIZE_BYTES")
        }
        return ValidationResult.of(issues)
    }

    public companion object {
        public const val MIN_SHORT_SIDE: Int = 144
        public const val MAX_SHORT_SIDE: Int = 2160
        public const val MAX_FRAME_RATE: Int = 60
        public const val MIN_VIDEO_BITRATE: Long = VideoBitrates.MIN_VIDEO_BITRATE
        public const val MAX_VIDEO_BITRATE: Long = 200_000_000L
        public const val MIN_FILE_SIZE_BYTES: Long = 100_000L
    }
}
