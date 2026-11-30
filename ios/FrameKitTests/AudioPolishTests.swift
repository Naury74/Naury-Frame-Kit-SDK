import AVFoundation
import Foundation
import Testing
@testable import FrameKit

/// Android core AudioPolishTest와 같은 값으로 음량 맞추기·무음 줄이기·음악 줄이기를 확인한다.
struct AudioPolishTests {
    // 20ms 칸. [loud] 구간(초)만 amplitude, 나머지는 noise.
    private func levels(_ seconds: Double, _ amplitude: Float, noise: Float = 0.001, loud: [Range<Double>]? = nil) -> AudioLevels {
        let spans = loud ?? [0..<seconds]
        let count = Int(seconds * 50)
        return AudioLevels(peaks: (0..<count).map { i in spans.contains { $0.contains(Double(i) / 50) } ? amplitude : noise }, bucket: 20_000)
    }

    private func voice(_ source: Int, _ length: Micros, start: Micros = 0) -> AudioClipState {
        AudioClipState(id: "v\(source)-\(start)", source: source, sourceRange: TimeRangeUs(start: 0, end: length), timelineStart: start, role: .voice)
    }

    private func ids() -> () -> String {
        var n = 0
        return { n += 1; return "n\(n)" }
    }

    @Test func quietClipIsRaisedAndCapped() {
        #expect(AudioLoudness.match(voice(0, 2_000_000), levels: levels(2, 0.05), duration: 2_000_000)?.volume == 2.0)
        let mid = AudioLoudness.match(voice(0, 2_000_000), levels: levels(2, 0.1), duration: 2_000_000)!
        #expect(abs(mid.volume - AudioLoudness.toLinear(6)) < 0.01)
        #expect(!mid.limitedByPeak)
    }

    @Test func peaksNeverPassTheCeiling() {
        let ceiling = AudioLoudness.toLinear(AudioLoudness.peakCeilingDb) + 0.005
        let loud = AudioLoudness.match(voice(0, 2_000_000), levels: levels(2, 0.9), duration: 2_000_000)!
        #expect(loud.volume < 1 && loud.volume * 0.9 <= ceiling)
        let spiky = AudioLevels(peaks: (0..<100).map { $0 == 50 ? 0.8 : 0.05 }, bucket: 20_000)
        let match = AudioLoudness.match(voice(0, 2_000_000), levels: spiky, duration: 2_000_000)!
        #expect(match.limitedByPeak && match.volume * 0.8 <= ceiling)
    }

    @Test func pausesDoNotCountAndSilenceCannotBeMatched() {
        let a = AudioLoudness.match(voice(0, 4_000_000), levels: levels(4, 0.1, loud: [0..<1, 3..<4]), duration: 4_000_000)
        let b = AudioLoudness.match(voice(0, 4_000_000), levels: levels(4, 0.1), duration: 4_000_000)
        #expect(a?.volume == b?.volume)
        #expect(AudioLoudness.match(voice(0, 4_000_000), levels: levels(4, 0.0005), duration: 4_000_000) == nil)
    }

    @Test func longSilencesAreShortenedKeepingMargins() {
        let source = levels(5, 0.3, loud: [0..<1, 3..<4, 4.4..<5])
        let project = AudioProjectState(clips: [voice(0, 5_000_000)])
        let silences = SilenceTrimming.findSilences(project, levels: { _ in source })!
        #expect(silences == [TimeRangeUs(start: 1_000_000 + SilenceTrimming.margin, end: 3_000_000 - SilenceTrimming.margin)])
        let trimmed = SilenceTrimming.removeSilences(project, silences, newId: ids())
        #expect(trimmed.duration == 5_000_000 - SilenceTrimming.removed(silences))
        #expect(trimmed.mainClips.count == 2)
    }

    @Test func silenceIsRelativeAndMusicBlocksIt() {
        let soft = levels(3, 0.02, noise: 0.0005, loud: [0..<1, 2..<3])
        #expect(SilenceTrimming.findSilences(AudioProjectState(clips: [voice(0, 3_000_000)]), levels: { _ in soft })?.count == 1)
        let music = AudioClipState(id: "m", source: 1, sourceRange: TimeRangeUs(start: 0, end: 3_000_000), timelineStart: 0, role: .music)
        let withMusic = AudioProjectState(clips: [voice(0, 3_000_000), music])
        let musicLevels = levels(3, 0.2)
        #expect(SilenceTrimming.findSilences(withMusic, levels: { $0 == 1 ? musicLevels : soft }) == [])
        #expect(SilenceTrimming.findSilences(withMusic, levels: { $0 == 1 ? nil : soft }) == nil)
    }

    @Test func unreadTailIsKept() {
        // 파형이 앞 1초만 있으면 읽은 1초 안에서만 찾고 뒤 4초는 지우지 않는다.
        let partial = levels(1, 0.0005)
        #expect(SilenceTrimming.findSilences(AudioProjectState(clips: [voice(0, 5_000_000)]), levels: { _ in partial })
            == [TimeRangeUs(start: SilenceTrimming.margin, end: 1_000_000 - SilenceTrimming.margin)])
    }

    @Test func silencesAcrossTwoClips() {
        let a = levels(2, 0.3, loud: [0..<1.5])
        let b = levels(3, 0.3, loud: [1.5..<3])
        let second = AudioClipState(id: "b", source: 1, sourceRange: TimeRangeUs(start: 1_000_000, end: 3_000_000), timelineStart: 2_000_000, role: .voice)
        let project = AudioProjectState(clips: [voice(0, 2_000_000), second])
        let silences = SilenceTrimming.findSilences(project, levels: { $0 == 0 ? a : b })
        #expect(silences == [TimeRangeUs(start: 1_500_000 + SilenceTrimming.margin, end: 2_500_000 - SilenceTrimming.margin)])
    }

    @Test func duckingFadesAroundVoice() {
        let music = AudioClipState(id: "m", source: 1, sourceRange: TimeRangeUs(start: 0, end: 10_000_000), timelineStart: 0)
        let ranges = AudioDucking.duckRanges([voice(0, 2_000_000, start: 3_000_000), music], duration: 10_000_000)
        #expect(ranges == [TimeRangeUs(start: 3_000_000 - AudioDucking.fade, end: 5_000_000 + AudioDucking.fade)])
        #expect(AudioDucking.gain(at: 1_000_000, ranges) == 1)
        #expect(abs(AudioDucking.gain(at: 4_000_000, ranges) - AudioDucking.reducedGain) < 1e-9)
        #expect(abs(AudioDucking.gain(at: 3_000_000 - AudioDucking.fade / 2, ranges) - (1 + AudioDucking.reducedGain) / 2) < 1e-9)
        #expect(AudioDucking.gainPoints(ranges).map(\.0) == [2_700_000, 3_000_000, 5_000_000, 5_300_000])
        // 페이드와 곱한 볼륨 곡선: 줄인 구간 안은 볼륨 × 배율.
        let points = AudioClipMixer.envelope(range: TimeRangeUs(start: 0, end: 10_000_000), volume: 0.8, fadeIn: 1_000_000, fadeOut: 0, duck: ranges)
        #expect(points.first! == (0, 0))
        #expect(points.contains { $0.0 == 3_000_000 && abs($0.1 - 0.8 * AudioDucking.reducedGain) < 1e-9 })
    }

    @Test func oldSessionsDecodeWithDuckingOff() throws {
        var edit = VideoEdit(clips: [])
        edit.duckMusic = true
        var json = try #require(try JSONSerialization.jsonObject(with: JSONEncoder().encode(edit)) as? [String: Any])
        #expect(json["duckMusicSetting"] as? Bool == true)
        json.removeValue(forKey: "duckMusicSetting")
        let old = try JSONDecoder().decode(VideoEdit.self, from: JSONSerialization.data(withJSONObject: json))
        #expect(!old.duckMusic)
        edit.duckMusic = false
        #expect(edit == old || edit.sameContent(as: old))
    }

    @Test func duckedMusicIsQuieterInTheMix() async throws {
        let url = try makeTestAudio(seconds: 2)
        let tone = try await AudioSource.open(url: url, name: "tone")
        defer { tone.close() }
        let music = AudioClipState(id: "m", source: 0, sourceRange: TimeRangeUs(start: 0, end: tone.duration), timelineStart: 0)
        // 볼륨 0.001의 음성이 1초 내내 겹친다. 섞은 소리는 음악이 대부분이다.
        var speech = music
        speech.id = "v"
        speech.role = .voice
        speech.volume = 0.001
        let plain = try await mixedPeak([music, speech], sources: [tone], duration: 1_000_000)
        let composition = AVMutableComposition()
        let params = AudioClipMixer.add([music, speech], sources: [tone], duration: 1_000_000, to: composition, duckMusic: true)
        #expect(params.count == 2)
        let ducked = try await duckedPeak(composition: composition, params: params)
        #expect(ducked < plain * 0.5)
    }

    private func duckedPeak(composition: AVMutableComposition, params: [AVMutableAudioMixInputParameters]) async throws -> Float {
        let mix = AVMutableAudioMix()
        mix.inputParameters = params
        let reader = try AVAssetReader(asset: composition)
        let output = AVAssetReaderAudioMixOutput(audioTracks: try await composition.loadTracks(withMediaType: .audio), audioSettings: [
            AVFormatIDKey: kAudioFormatLinearPCM, AVLinearPCMBitDepthKey: 32, AVLinearPCMIsFloatKey: true,
            AVLinearPCMIsBigEndianKey: false, AVLinearPCMIsNonInterleaved: false,
        ])
        output.audioMix = mix
        reader.add(output)
        reader.startReading()
        var peak: Float = 0
        while let buffer = output.copyNextSampleBuffer(), let block = CMSampleBufferGetDataBuffer(buffer) {
            let time = CMSampleBufferGetPresentationTimeStamp(buffer).seconds
            var length = 0
            var pointer: UnsafeMutablePointer<CChar>?
            CMBlockBufferGetDataPointer(block, atOffset: 0, lengthAtOffsetOut: nil, totalLengthOut: &length, dataPointerOut: &pointer)
            // 줄이기 시작한 뒤(0.3초 이후)만 본다.
            guard time >= 0.35, time < 0.6 else { continue }
            pointer?.withMemoryRebound(to: Float.self, capacity: length / 4) { samples in
                for i in 0..<(length / 4) { peak = max(peak, abs(samples[i])) }
            }
        }
        return peak
    }
}
