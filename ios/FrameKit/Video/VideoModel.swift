import CoreGraphics
import Foundation
internal import FrameKitCore

/// 마이크로초. Android core와 같은 시간 단위다.
typealias Micros = Int64

/// 반열린 시간 범위 [start, end).
struct TimeRangeUs: Hashable, Sendable, Codable {
    var start: Micros
    var end: Micros

    var duration: Micros { end - start }
    var isEmpty: Bool { duration <= 0 }
    func contains(_ t: Micros) -> Bool { t >= start && t < end }

    /// 정렬하고 겹치거나 맞닿은 범위를 합친다. 빈 범위는 버린다.
    static func normalize(_ ranges: [TimeRangeUs]) -> [TimeRangeUs] {
        var result: [TimeRangeUs] = []
        for range in ranges.filter({ !$0.isEmpty }).sorted(by: { $0.start < $1.start }) {
            if var last = result.last, range.start <= last.end {
                last.end = max(last.end, range.end)
                result[result.count - 1] = last
            } else {
                result.append(range)
            }
        }
        return result
    }
}

/// 클립 하나의 기하·색 편집.
struct ClipEffects: Hashable, Sendable, Codable {
    var geometry = GeometryState()
    var adjustments: [AdjustKind: Double] = [:]
    var filterId = "original"
    var filterIntensity = 0.0

    func colorSpec(grainSeed: Int64) -> ColorEffectSpec {
        var edit = PhotoEdit(grainSeed: grainSeed)
        edit.adjustments = adjustments
        edit.filterId = filterId
        edit.filterIntensity = filterIntensity
        return edit.colorSpec
    }

    var hasColor: Bool { adjustments.values.contains { $0 != 0 } || (filterId != "original" && filterIntensity > 0) }
}

/// 영상 클립. 타임라인 위치는 저장하지 않고 순서로 정한다.
struct VideoClipState: Hashable, Sendable, Codable, Identifiable {
    static let minSpeed = 0.25
    static let maxSpeed = 4.0
    static let maxVolume = 2.0
    static let speedPresets = [0.25, 0.5, 1.0, 1.5, 2.0, 4.0]

    var id: String
    /// 원본 목록에서의 위치.
    var source: Int
    /// 원본 시간 기준 사용 범위.
    var sourceRange: TimeRangeUs
    var speed = 1.0
    var effects = ClipEffects()
    var muted = false
    /// 0...2.
    var volume = 1.0
    /// 원본 시간 기준 소리를 끈 구간.
    var mutedRanges: [TimeRangeUs] = []
    /// 정지 화면. 원본의 `sourceRange.start` 프레임 하나를 `sourceRange.duration` 동안 보여 준다. 속도 1, 소리 없음.
    /// 끝은 원본 길이를 넘을 수 있다.
    var freezeFrame = false

    /// 속도를 반영한 결과 길이(한 번만 반올림).
    var outputDuration: Micros { Micros((Double(sourceRange.duration) / speed).rounded()) }

    /// 클립 안으로 결과 시간 [offset]만큼 들어간 곳의 원본 시각. 정지 화면은 늘 그 프레임이다.
    func sourceTime(offset: Micros) -> Micros {
        freezeFrame ? sourceRange.start : sourceRange.start + Micros((Double(offset) * speed).rounded())
    }

    private enum CodingKeys: String, CodingKey {
        case id, source, sourceRange, speed, effects, muted, volume, mutedRanges, freezeFrame
    }

    init(id: String, source: Int, sourceRange: TimeRangeUs, speed: Double = 1.0, effects: ClipEffects = ClipEffects(), muted: Bool = false,
         volume: Double = 1.0, mutedRanges: [TimeRangeUs] = [], freezeFrame: Bool = false) {
        self.id = id
        self.source = source
        self.sourceRange = sourceRange
        self.speed = speed
        self.effects = effects
        self.muted = muted
        self.volume = volume
        self.mutedRanges = mutedRanges
        self.freezeFrame = freezeFrame
    }

    /// 이전 판 세션에 없는 값은 기본값으로 읽는다.
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        source = try c.decode(Int.self, forKey: .source)
        sourceRange = try c.decode(TimeRangeUs.self, forKey: .sourceRange)
        speed = try c.decode(Double.self, forKey: .speed)
        effects = try c.decode(ClipEffects.self, forKey: .effects)
        muted = try c.decode(Bool.self, forKey: .muted)
        volume = try c.decode(Double.self, forKey: .volume)
        mutedRanges = try c.decodeIfPresent([TimeRangeUs].self, forKey: .mutedRanges) ?? []
        freezeFrame = try c.decodeIfPresent(Bool.self, forKey: .freezeFrame) ?? false
    }
}

/// 클립 [afterClipId]와 바로 다음 클립 사이 경계의 전환. 화면에만 적용하고 소리는 그대로 이어진다.
/// 앞 클립 끝 `duration`/2 동안 색으로 사라지고 다음 클립 처음 `duration`/2 동안 색에서 나타난다. 결과 길이는 그대로다.
struct ClipTransitionState: Hashable, Sendable, Codable {
    enum Kind: String, Hashable, Sendable, Codable, CaseIterable { case fadeBlack, fadeWhite }

    static let minDuration: Micros = 200_000
    static let maxDuration: Micros = 2_000_000
    static let defaultDuration: Micros = 1_000_000
    /// 전환 길이 선택지(µs).
    static let durationPresets: [Micros] = [500_000, 1_000_000, 1_500_000, 2_000_000]

    var afterClipId: String
    var kind: Kind
    /// 전체 길이(µs), `minDuration`...`maxDuration`.
    var duration: Micros = defaultDuration
}

/// 클립 경계 전환 계산. Android core VideoTransitions와 같은 식이다.
enum TransitionMath {
    /// 쓰이는 전환 하나. [range]는 결과 시간 `[경계 - 사라짐, 경계 + 나타남)`.
    struct Window: Hashable, Sendable {
        var transition: ClipTransitionState
        var boundary: Micros
        var range: TimeRangeUs
    }

    /// 결과 시각 한 곳의 전환 상태. [amount]는 색이 덮는 정도 0...1.
    struct Fade: Hashable, Sendable {
        var kind: ClipTransitionState.Kind
        var amount: Double
    }

    /// 없는 클립·마지막 클립 뒤의 전환은 빠지고, 같은 경계에 여러 개면 처음 것만 쓴다. 한쪽 길이는 그 클립 결과 길이의 절반까지 줄어든다.
    static func windows(_ edit: VideoEdit) -> [Window] {
        guard !edit.transitions.isEmpty else { return [] }
        let clips = edit.clips
        let starts = edit.clipStarts
        var seen = Set<String>()
        return edit.transitions.compactMap { transition -> Window? in
            guard let index = clips.firstIndex(where: { $0.id == transition.afterClipId }), index < clips.count - 1,
                  seen.insert(transition.afterClipId).inserted else { return nil }
            let half = min(max(transition.duration, ClipTransitionState.minDuration), ClipTransitionState.maxDuration) / 2
            let out = min(half, clips[index].outputDuration / 2)
            let into = min(half, clips[index + 1].outputDuration / 2)
            let boundary = starts[index + 1]
            guard out > 0, into > 0 else { return nil }
            return Window(transition: transition, boundary: boundary, range: TimeRangeUs(start: boundary - out, end: boundary + into))
        }
        .sorted { $0.boundary < $1.boundary }
    }

    /// 결과 시각 [t]의 전환 상태. 구간 밖이면 `nil`. 경계 시각에서 1이다.
    static func fade(_ windows: [Window], at t: Micros) -> Fade? {
        guard let hit = windows.first(where: { $0.range.contains(t) }) else { return nil }
        let amount = t < hit.boundary
            ? Double(t - hit.range.start) / Double(hit.boundary - hit.range.start)
            : 1 - Double(t - hit.boundary) / Double(hit.range.end - hit.boundary)
        return Fade(kind: hit.transition.kind, amount: min(1, max(0, amount)))
    }
}

/// 정지 화면 길이.
enum FreezeFrameMath {
    static let defaultDuration: Micros = 2_000_000
    static let maxDuration: Micros = 10_000_000
    /// 길이 선택지(µs).
    static let durationPresets: [Micros] = [1_000_000, 2_000_000, 3_000_000, 5_000_000]
}

enum AudioRole: String, Hashable, Sendable, Codable { case music, voice }

/// 배경 음악·음성 조각.
struct AudioClipState: Hashable, Sendable, Codable, Identifiable {
    var id: String
    /// 소리 원본 목록에서의 위치.
    var source: Int
    var sourceRange: TimeRangeUs
    var timelineStart: Micros
    var volume = 1.0
    var loop = false
    var role = AudioRole.music
    var timelineEnd: Micros?
    var fadeIn: Micros = 0
    var fadeOut: Micros = 0
    /// 첫 재생만 원본 범위 안에서 이만큼 건너뛴다. 반복은 원본 범위 처음부터.
    var startOffset: Micros = 0

    /// 결과 시간 범위. 영상 길이를 넘지 않는다.
    func outputRange(videoDuration: Micros) -> TimeRangeUs {
        let start = max(0, timelineStart)
        let natural = loop ? Micros.max : start + max(0, sourceRange.duration - startOffset)
        let end = min(natural, timelineEnd ?? Micros.max, videoDuration)
        return TimeRangeUs(start: start, end: max(end, start))
    }

    /// 재생 조각. Android AudioPlacement.segments와 같다.
    func segments(videoDuration: Micros) -> [(output: Micros, source: TimeRangeUs)] {
        let range = outputRange(videoDuration: videoDuration)
        let length = sourceRange.duration
        guard length > 0, !range.isEmpty else { return [] }
        var result: [(Micros, TimeRangeUs)] = []
        var cursor = range.start
        var from = sourceRange.start + min(max(0, startOffset), length - 1)
        while cursor < range.end {
            let play = min(sourceRange.end - from, range.end - cursor)
            guard play > 0 else { break }
            result.append((cursor, TimeRangeUs(start: from, end: from + play)))
            cursor += play
            guard loop else { break }
            from = sourceRange.start
        }
        return result
    }
}

/// 시간이 정해진 요소·가리기(결과 시간 기준).
struct TimedOverlay: Hashable, Sendable, Codable {
    var overlay: Overlay
    var range: TimeRangeUs
    /// 등장·퇴장 효과. 효과가 없으면 `nil`로 두어 이전 판 세션과 같게 비교된다.
    var animation: TextAnimationState?

    /// [t] 시각 모습(효과 적용)과 보일 글자 수.
    func visible(at t: Micros) -> (overlay: Overlay, revealed: Int?) {
        TextAnimationMath.apply(overlay, animation, start: range.start, end: range.end, at: t)
    }
}

struct TimedMask: Hashable, Sendable, Codable {
    var mask: PrivacyMask
    var range: TimeRangeUs
}

enum CanvasFit: String, Hashable, Sendable, Codable, CaseIterable { case fit, fill }

/// 결과 화면 비율. 비율이 없으면 첫 클립의 편집 결과 비율.
struct CanvasState: Hashable, Sendable, Codable {
    var aspectWidth: Int?
    var aspectHeight: Int?
    var fit = CanvasFit.fit
}

/// 영상 편집 상태 전체.
struct VideoEdit: Hashable, Sendable, Codable {
    static let maxPrivacyMasks = 8

    var clips: [VideoClipState]
    var audio: [AudioClipState] = []
    var overlays: [TimedOverlay] = []
    var masks: [TimedMask] = []
    var watermark: WatermarkSpec?
    var canvas = CanvasState()
    var grainSeed: Int64 = Int64.random(in: Int64.min...Int64.max)
    /// 저장 값. 이전 세션에는 없어 선택 값으로 둔다. [duckMusic]으로 읽고 쓴다.
    var duckMusicSetting: Bool?

    /// 음성 조각이 나오는 동안 배경 음악을 줄인다(AudioDucking). 미리보기와 저장에 같이 적용한다.
    var duckMusic: Bool {
        get { duckMusicSetting ?? false }
        // 끈 상태는 늘 nil로 두어, 켰다 끈 편집이 처음 상태와 같게 비교되게 한다.
        set { duckMusicSetting = newValue ? true : nil }
    }

    /// 클립 경계 전환. 경계마다 하나이며 앞 클립 id로 가리킨다.
    var transitions: [ClipTransitionState] = []

    private enum CodingKeys: String, CodingKey {
        case clips, audio, overlays, masks, watermark, canvas, grainSeed, duckMusicSetting, transitions
    }

    init(clips: [VideoClipState], audio: [AudioClipState] = [], overlays: [TimedOverlay] = [], masks: [TimedMask] = [],
         watermark: WatermarkSpec? = nil, canvas: CanvasState = CanvasState(), grainSeed: Int64 = Int64.random(in: Int64.min...Int64.max),
         duckMusic: Bool = false, transitions: [ClipTransitionState] = []) {
        self.clips = clips
        self.audio = audio
        self.overlays = overlays
        self.masks = masks
        self.watermark = watermark
        self.canvas = canvas
        self.grainSeed = grainSeed
        self.duckMusicSetting = duckMusic ? true : nil
        self.transitions = transitions
    }

    /// 이전 판 세션에 없는 값은 기본값으로 읽는다.
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        clips = try c.decode([VideoClipState].self, forKey: .clips)
        audio = try c.decode([AudioClipState].self, forKey: .audio)
        overlays = try c.decode([TimedOverlay].self, forKey: .overlays)
        masks = try c.decode([TimedMask].self, forKey: .masks)
        watermark = try c.decodeIfPresent(WatermarkSpec.self, forKey: .watermark)
        canvas = try c.decode(CanvasState.self, forKey: .canvas)
        grainSeed = try c.decode(Int64.self, forKey: .grainSeed)
        duckMusicSetting = try c.decodeIfPresent(Bool.self, forKey: .duckMusicSetting)
        transitions = try c.decodeIfPresent([ClipTransitionState].self, forKey: .transitions) ?? []
    }

    var duration: Micros { clips.reduce(0) { $0 + $1.outputDuration } }

    /// 각 클립의 결과 시작 시각.
    var clipStarts: [Micros] {
        var t: Micros = 0
        return clips.map { clip in
            defer { t += clip.outputDuration }
            return t
        }
    }

    /// 결과 시각 [t]의 클립 위치와 원본 시각. 끝이면 마지막 클립의 끝.
    func locate(_ t: Micros) -> (index: Int, sourceTime: Micros, clipStart: Micros)? {
        guard t >= 0, !clips.isEmpty else { return nil }
        let starts = clipStarts
        for (i, clip) in clips.enumerated() where t < starts[i] + clip.outputDuration {
            return (i, clip.sourceTime(offset: t - starts[i]), starts[i])
        }
        let last = clips.count - 1
        return (last, clips[last].freezeFrame ? clips[last].sourceRange.start : clips[last].sourceRange.end, starts[last])
    }

    /// [t] 아래 클립을 둘로 나눈다. 정지 화면은 같은 프레임의 두 정지 화면이 되고, 나눈 클립 뒤의 전환은 둘째 조각으로 옮긴다.
    /// 경계이거나 한 조각이 [minClip]보다 짧아지면 `nil`.
    func splitting(at t: Micros, minClip: Micros, newId: String) -> VideoEdit? {
        guard let found = locate(t) else { return nil }
        let clip = clips[found.index]
        let offset = t - found.clipStart
        guard offset >= minClip, clip.outputDuration - offset >= minClip else { return nil }
        var first = clip, second = clip
        second.id = newId
        let start = clip.sourceRange.start
        if clip.freezeFrame {
            first.sourceRange = TimeRangeUs(start: start, end: start + offset)
            second.sourceRange = TimeRangeUs(start: start, end: start + clip.sourceRange.duration - offset)
        } else {
            first.sourceRange.end = found.sourceTime
            second.sourceRange.start = found.sourceTime
        }
        var next = self
        next.clips.replaceSubrange(found.index...found.index, with: [first, second])
        next.transitions = transitions.map { transition in
            var moved = transition
            if moved.afterClipId == clip.id { moved.afterClipId = newId }
            return moved
        }
        return next
    }

    /// 결과 시각 [t]의 프레임으로 [length] 길이의 정지 화면을 그 자리에 넣는다. Android core FreezeFrames.insert와 같다.
    /// 클립 가운데면 나눠 사이에 넣고, 나눈 조각이 [minClip]보다 짧아지면 가까운 경계에 넣는다. 타임라인 끝이면 마지막 프레임을 쓴다.
    /// 길이가 [minClip]...`FreezeFrameMath.maxDuration`을 벗어나거나 클립이 없으면 `nil`.
    func insertingFreeze(at t: Micros, length: Micros, minClip: Micros, freezeId: String, splitId: String) -> VideoEdit? {
        guard length >= minClip, length <= FreezeFrameMath.maxDuration, let found = locate(t) else { return nil }
        let clip = clips[found.index]
        let frame = clip.freezeFrame ? clip.sourceRange.start : min(max(found.sourceTime, clip.sourceRange.start), clip.sourceRange.end - 1)
        let freeze = VideoClipState(id: freezeId, source: clip.source, sourceRange: TimeRangeUs(start: frame, end: frame + length),
                                    effects: clip.effects, freezeFrame: true)
        let offset = t - found.clipStart
        var base = self
        let index: Int
        if t >= duration {
            index = clips.count
        } else if offset < minClip {
            index = found.index
        } else if clip.outputDuration - offset < minClip {
            index = found.index + 1
        } else {
            guard let split = splitting(at: t, minClip: minClip, newId: splitId) else { return nil }
            base = split
            index = found.index + 1
        }
        base.clips.insert(freeze, at: index)
        return base
    }

    /// 지운 클립을 가리키는 전환을 뺀다.
    mutating func pruneTransitions() {
        let ids = Set(clips.map(\.id))
        transitions.removeAll { !ids.contains($0.afterClipId) }
    }

    func transition(after clipId: String) -> ClipTransitionState? { transitions.first { $0.afterClipId == clipId } }

    /// [clipId] 뒤 경계의 전환을 바꾼다. `nil`이면 뺀다.
    mutating func setTransition(after clipId: String, _ transition: ClipTransitionState?) {
        transitions.removeAll { $0.afterClipId == clipId }
        if var transition {
            transition.afterClipId = clipId
            transitions.append(transition)
        }
    }

    /// 길이가 바뀐 뒤 범위를 넘는 요소·가리기를 줄이거나 지우고, 끝 뒤에서 시작하는 소리를 지운다.
    mutating func clampTimed() {
        let total = duration
        func clamp(_ r: TimeRangeUs) -> TimeRangeUs { TimeRangeUs(start: min(r.start, total), end: min(r.end, total)) }
        overlays = overlays.map { var item = $0; item.range = clamp(item.range); return item }.filter { !$0.range.isEmpty }
        masks = masks.map { TimedMask(mask: $0.mask, range: clamp($0.range)) }.filter { !$0.range.isEmpty }
        audio = audio.filter { $0.timelineStart < total }
    }

    func sameContent(as other: VideoEdit) -> Bool {
        clips == other.clips && audio == other.audio && overlays == other.overlays && masks == other.masks
            && watermark == other.watermark && canvas == other.canvas && duckMusic == other.duckMusic && transitions == other.transitions
    }
}
