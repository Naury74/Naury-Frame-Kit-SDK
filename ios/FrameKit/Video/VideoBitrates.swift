import AVFoundation
import Foundation
import VideoToolbox

/// 영상 비트레이트와 파일 크기 계산. Android core VideoBitrates와 같은 표와 식이다.
///
/// 비트레이트는 `너비 × 높이 × 초당 프레임 × 화소당 비트`이고 HEVC는 H.264의 `hevcFactor`배다. 소리는 `audioBitrate`의 AAC다.
/// 크기 예상에는 MP4 컨테이너 여유를 더한다.
enum VideoBitrateMath {
    /// AAC 소리 비트레이트(bps).
    static let audioBitrate: Int64 = 128_000
    /// 영상 비트레이트 하한(bps).
    static let minVideoBitrate: Int64 = 100_000
    static let hevcFactor = 0.6
    static let overheadRatio = 0.02
    static let overheadBytes: Int64 = 64_000
    /// 인코더가 목표를 조금 넘는 것을 감안해 목표 크기의 이 비율만 쓴다.
    static let sizeSafety = 0.95

    /// 목표 크기에 맞춘 결과.
    enum SizeFit: Hashable, Sendable {
        /// 쓸 영상 비트레이트(bps).
        case fits(Int64)
        /// 가장 낮은 화질로도 넘는다. 그때의 예상 크기(바이트).
        case unreachable(minimumBytes: Int64)
    }

    static func bitsPerPixel(_ quality: VideoQuality, _ codec: VideoCodec) -> Double {
        let h264 = switch quality {
        case .low: 0.05
        case .standard: 0.09
        case .high: 0.14
        }
        return codec == .hevc ? h264 * hevcFactor : h264
    }

    /// 영상 비트레이트(bps). [maxBitrate]가 있으면 넘지 않고, `minVideoBitrate`보다 낮아지지 않는다.
    static func videoBitrate(width: Int, height: Int, frameRate: Int, quality: VideoQuality, codec: VideoCodec, maxBitrate: Int64? = nil) -> Int64 {
        let natural = saturating((Double(width) * Double(height) * Double(frameRate) * bitsPerPixel(quality, codec)).rounded())
        return max(min(natural, maxBitrate ?? .max), minVideoBitrate)
    }

    /// 예상 파일 크기(바이트). [duration]은 µs.
    static func estimateBytes(videoBitrate: Int64, duration: Micros, hasAudio: Bool) -> Int64 {
        let bits = Double(videoBitrate + (hasAudio ? audioBitrate : 0)) * Double(max(0, duration)) / 1_000_000
        return saturating((bits / 8 * (1 + overheadRatio)).rounded(.up)) + overheadBytes
    }

    /// [maxBytes]를 넘지 않는 영상 비트레이트. 고른 화질로 맞으면 그 값, 아니면 낮춘 값. 낮은 화질 비트레이트보다 낮아야 하면 `unreachable`.
    static func fitToSize(maxBytes: Int64, duration: Micros, hasAudio: Bool, width: Int, height: Int, frameRate: Int,
                          quality: VideoQuality, codec: VideoCodec, maxBitrate: Int64? = nil) -> SizeFit {
        let preferred = videoBitrate(width: width, height: height, frameRate: frameRate, quality: quality, codec: codec, maxBitrate: maxBitrate)
        let minimum = min(preferred, lowBitrate(width: width, height: height, frameRate: frameRate, codec: codec, maxBitrate: maxBitrate))
        let seconds = Double(max(duration, 1)) / 1_000_000
        let payload = (Double(maxBytes) * sizeSafety - Double(overheadBytes)) / (1 + overheadRatio)
        let budget = saturating(payload * 8 / seconds - (hasAudio ? Double(audioBitrate) : 0))
        if budget >= preferred { return .fits(preferred) }
        if budget >= minimum { return .fits(budget) }
        return .unreachable(minimumBytes: estimateBytes(videoBitrate: minimum, duration: duration, hasAudio: hasAudio))
    }

    /// 낮은 화질 비트레이트. 크기 맞추기의 하한이다.
    static func lowBitrate(width: Int, height: Int, frameRate: Int, codec: VideoCodec, maxBitrate: Int64?) -> Int64 {
        videoBitrate(width: width, height: height, frameRate: frameRate, quality: .low, codec: codec, maxBitrate: maxBitrate)
    }

    /// Kotlin `toLong()`처럼 범위를 넘으면 끝 값으로 자른다(소수는 버림).
    private static func saturating(_ value: Double) -> Int64 {
        if value.isNaN { return 0 }
        if value >= Double(Int64.max) { return .max }
        if value <= Double(Int64.min) { return .min }
        return Int64(value)
    }
}

/// 이 기기의 HEVC 인코더.
enum HEVCSupport {
    /// HEVC로 인코딩할 수 있으면 `true`. 한 번만 확인한다.
    static let canEncode: Bool = {
        var list: CFArray?
        guard VTCopyVideoEncoderList(nil, &list) == noErr, let encoders = list as? [[String: Any]] else { return false }
        return encoders.contains { ($0[kVTVideoEncoderList_CodecType as String] as? NSNumber)?.uint32Value == kCMVideoCodecType_HEVC }
    }()
}
