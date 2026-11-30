import Foundation

/// 소리 원본의 크기 요약(원래 진폭). 칸 하나가 원본 [bucket] 동안의 가장 큰 진폭(0...1, 1이 0 dBFS)이다. Android core AudioLevels와 같다.
struct AudioLevels: Sendable {
    let peaks: [Float]
    let bucket: Micros

    func peak(at sourceTime: Micros) -> Float {
        guard sourceTime >= 0, bucket > 0 else { return 0 }
        let i = sourceTime / bucket
        return i < peaks.count ? peaks[Int(i)] : 0
    }
}

/// 조각 크기. levelDb는 소리가 나는 칸의 봉우리 진폭 RMS, peakDb는 가장 큰 봉우리(dBFS).
struct LoudnessMeasure: Equatable, Sendable {
    var levelDb: Double
    var peakDb: Double
}

/// 음량 맞추기 결과. volume은 원본 기준(0...2, 소수 둘째 자리까지).
struct LoudnessMatch: Equatable, Sendable {
    var volume: Double
    var measure: LoudnessMeasure
    var limitedByPeak: Bool
}

/// 음량 맞추기. 목표 크기(targetDb)가 되는 볼륨을 구하고, 가장 큰 봉우리가 peakCeilingDb를 넘지 않게 덜 키운다. Android core AudioLoudness와 같다.
enum AudioLoudness {
    static let targetDb = -14.0
    static let peakCeilingDb = -1.0
    static let silentDb = -45.0
    static let maxVolume = 2.0

    static func measure(_ levels: AudioLevels, sourceRanges: [TimeRangeUs]) -> LoudnessMeasure? {
        let silent = Float(toLinear(silentDb))
        var sum = 0.0
        var count = 0
        var peak: Float = 0
        for range in sourceRanges where !range.isEmpty && levels.bucket > 0 {
            let first = Int(max(0, range.start) / levels.bucket)
            let last = Int(min((range.end - 1) / levels.bucket, Micros(levels.peaks.count - 1)))
            guard first <= last else { continue }
            for i in first...last {
                let value = levels.peaks[i]
                peak = max(peak, value)
                if value >= silent {
                    sum += Double(value) * Double(value)
                    count += 1
                }
            }
        }
        guard count > 0 else { return nil }
        return LoudnessMeasure(levelDb: toDb((sum / Double(count)).squareRoot()), peakDb: toDb(Double(peak)))
    }

    /// [clip]이 결과에서 쓰는 원본 구간. 반복하면 같은 구간이 한 번만 들어간다.
    static func sourceRanges(_ clip: AudioClipState, duration: Micros) -> [TimeRangeUs] {
        var result: [TimeRangeUs] = []
        for segment in clip.segments(videoDuration: duration) where !result.contains(segment.source) { result.append(segment.source) }
        return result
    }

    static func match(_ clip: AudioClipState, levels: AudioLevels, duration: Micros) -> LoudnessMatch? {
        measure(levels, sourceRanges: sourceRanges(clip, duration: duration)).map(match)
    }

    static func match(_ measure: LoudnessMeasure) -> LoudnessMatch {
        let wanted = targetDb - measure.levelDb
        let allowed = peakCeilingDb - measure.peakDb
        let volume = (min(max(toLinear(min(wanted, allowed)), 0), maxVolume) * 100).rounded() / 100
        return LoudnessMatch(volume: volume, measure: measure, limitedByPeak: allowed < wanted)
    }

    static func toDb(_ linear: Double) -> Double { linear <= 0 ? -120 : 20 * log10(linear) }
    static func toLinear(_ db: Double) -> Double { pow(10, db / 20) }
}

/// 무음 구간 줄이기. 들리는 모든 조각이 각자 크기보다 26 dB 이상 작은 구간이 0.6초 이상이면 앞뒤 0.15초를 남기고 지운다. Android core SilenceTrimming과 같다.
enum SilenceTrimming {
    static let minSilence: Micros = 600_000
    static let margin: Micros = 150_000
    static let relativeDb = -26.0
    static let floorDb = -60.0

    /// 지울 결과 구간. 들리는 조각의 크기를 모르면 nil.
    static func findSilences(_ project: AudioProjectState, levels: (Int) -> AudioLevels?,
                             minSilence: Micros = minSilence, margin: Micros = margin) -> [TimeRangeUs]? {
        let duration = project.duration
        guard duration > 0 else { return [] }
        var probes: [Probe] = []
        for clip in project.clips where clip.volume > 0 && !project.range(of: clip).isEmpty {
            guard let l = levels(clip.source) else { return nil }
            probes.append(Probe(clip: clip, range: project.range(of: clip), levels: l, threshold: threshold(clip, l, duration)))
        }
        guard let step = probes.map(\.levels.bucket).min(), step > 0 else { return [] }
        var quiet: [TimeRangeUs] = []
        var runStart: Micros = -1
        var t: Micros = 0
        while t < duration {
            let end = min(t + step, duration)
            let silent = probes.allSatisfy { $0.isQuiet(t, end) }
            if silent && runStart < 0 { runStart = t }
            if !silent && runStart >= 0 {
                quiet.append(TimeRangeUs(start: runStart, end: t))
                runStart = -1
            }
            t = end
        }
        if runStart >= 0 { quiet.append(TimeRangeUs(start: runStart, end: duration)) }
        return quiet.filter { $0.duration >= minSilence }.map { TimeRangeUs(start: $0.start + margin, end: $0.end - margin) }
    }

    /// 뒤 구간부터 지워 앞 구간 위치가 바뀌지 않게 한다.
    static func removeSilences(_ project: AudioProjectState, _ silences: [TimeRangeUs], newId: () -> String) -> AudioProjectState {
        silences.sorted { $0.start > $1.start }.reduce(project) { AudioProjectEditing.deleteRange($0, $1, newId: newId) }
    }

    static func removed(_ silences: [TimeRangeUs]) -> Micros { silences.reduce(0) { $0 + $1.duration } }

    private static func threshold(_ clip: AudioClipState, _ levels: AudioLevels, _ duration: Micros) -> Float {
        guard let measure = AudioLoudness.measure(levels, sourceRanges: AudioLoudness.sourceRanges(clip, duration: duration)) else {
            return .greatestFiniteMagnitude
        }
        return Float(AudioLoudness.toLinear(max(measure.levelDb + relativeDb, floorDb)))
    }

    private struct Probe {
        let clip: AudioClipState
        let range: TimeRangeUs
        let levels: AudioLevels
        let threshold: Float

        func isQuiet(_ start: Micros, _ end: Micros) -> Bool {
            let from = max(start, range.start), until = min(end, range.end)
            guard from < until else { return true }
            var time = from
            while time < until {
                if !quiet(SilenceTrimming.sourceTime(clip, time)) { return false }
                time += levels.bucket
            }
            return quiet(SilenceTrimming.sourceTime(clip, until - 1))
        }

        // 크기 요약이 닿지 않는 원본 위치는 소리가 있다고 본다.
        private func quiet(_ sourceTime: Micros) -> Bool {
            sourceTime / levels.bucket < Micros(levels.peaks.count) && levels.peak(at: sourceTime) < threshold
        }
    }

    /// 결과 시각에 [clip]이 들려주는 원본 위치.
    static func sourceTime(_ clip: AudioClipState, _ t: Micros) -> Micros {
        let length = max(1, clip.sourceRange.duration)
        let elapsed = max(0, t - clip.timelineStart)
        let first = length - clip.startOffset
        return elapsed < first ? clip.sourceRange.start + clip.startOffset + elapsed : clip.sourceRange.start + (elapsed - first) % length
    }
}

/// 음성이 나올 때 음악 줄이기. 음성 구간 앞뒤 0.3초 동안 서서히 12 dB 줄였다가 되돌린다. Android core AudioDucking과 같다.
enum AudioDucking {
    static let reductionDb = -12.0
    static let fade: Micros = 300_000
    static var reducedGain: Double { AudioLoudness.toLinear(reductionDb) }

    static func duckRanges(_ clips: [AudioClipState], duration: Micros) -> [TimeRangeUs] {
        TimeRangeUs.normalize(clips.filter { $0.role == .voice && $0.volume > 0 }
            .map { $0.outputRange(videoDuration: duration) }
            .filter { !$0.isEmpty }
            .map { TimeRangeUs(start: $0.start - fade, end: $0.end + fade) })
    }

    static func gain(at t: Micros, _ ranges: [TimeRangeUs]) -> Double {
        guard let range = ranges.first(where: { $0.contains(t) }) else { return 1 }
        let edge = min(max(0, min(t - range.start, range.end - t)), fade)
        return 1 - (1 - reducedGain) * Double(edge) / Double(fade)
    }

    /// 배율이 바뀌는 지점(시각, 배율). 지점 사이는 직선이다.
    static func gainPoints(_ ranges: [TimeRangeUs]) -> [(Micros, Double)] {
        ranges.flatMap { [($0.start, 1.0), ($0.start + fade, reducedGain), ($0.end - fade, reducedGain), ($0.end, 1.0)] }
    }
}
