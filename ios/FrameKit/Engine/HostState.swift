import AVFoundation
import UIKit

/// 저장 중 화면 꺼짐을 막고, 앱이 잠시 뒤로 가도 저장을 이어 가도록 시간을 받는다. 모두 풀리면 호스트 앱이 정해 둔 값으로 돌린다.
@MainActor
enum IdleTimerHold {
    private static var holds = 0
    private static var original = false
    private static var background = UIBackgroundTaskIdentifier.invalid

    static func acquire() {
        if holds == 0 {
            original = UIApplication.shared.isIdleTimerDisabled
            UIApplication.shared.isIdleTimerDisabled = true
            beginBackground()
        }
        holds += 1
    }

    static func release() {
        guard holds > 0 else { return }
        holds -= 1
        if holds == 0 {
            UIApplication.shared.isIdleTimerDisabled = original
            endBackground()
        }
    }

    private static func beginBackground() {
        guard background == .invalid else { return }
        // 시간이 다 되면 바로 돌려줘야 앱이 종료되지 않는다. 멈춘 저장은 다시 시도할 수 있는 오류가 된다.
        background = UIApplication.shared.beginBackgroundTask(withName: "FrameKit export") {
            MainActor.assumeIsolated { endBackground() }
        }
    }

    private static func endBackground() {
        guard background != .invalid else { return }
        UIApplication.shared.endBackgroundTask(background)
        background = .invalid
    }
}

/// 녹음·미리 듣기가 함께 쓰는 오디오 세션. 처음 쓸 때 호스트 앱의 카테고리·모드·옵션을 적어 두고, 모두 끝나면 돌린다.
@MainActor
enum SharedAudioSession {
    private struct Saved {
        let category: AVAudioSession.Category
        let mode: AVAudioSession.Mode
        let options: AVAudioSession.CategoryOptions
        /// 호스트가 세션을 직접 쓰고 있다고 본다. iOS는 활성 여부를 알려 주지 않으므로 기본값에서 바뀐 카테고리·모드로 판단한다.
        var hostManaged: Bool { category != .soloAmbient || mode != .default }
        /// 무음 스위치를 따르는 카테고리. 이때만 미리 듣기에서 바꾼다.
        var followsSilentSwitch: Bool { category == .soloAmbient || category == .ambient }
    }

    /// 시험에서는 끈다. 처음 켤 때 주 스레드가 몇 초 멈춰 다른 시험이 늦어진다.
    static var activates = true
    private static var saved: Saved?
    private static var recordings = 0
    private static var playbacks = 0

    static func claim(recording: Bool) throws {
        let session = AVAudioSession.sharedInstance()
        if saved == nil { saved = Saved(category: session.category, mode: session.mode, options: session.categoryOptions) }
        if recording { recordings += 1 } else { playbacks += 1 }
        do {
            try apply()
        } catch {
            release(recording: recording)
            throw error
        }
    }

    static func release(recording: Bool) {
        if recording { recordings = max(0, recordings - 1) } else { playbacks = max(0, playbacks - 1) }
        try? apply()
    }

    private static func apply() throws {
        guard let saved else { return }
        let session = AVAudioSession.sharedInstance()
        if recordings > 0 {
            try session.setCategory(.playAndRecord, mode: .default, options: [.defaultToSpeaker, .allowBluetoothHFP])
            if activates { try session.setActive(true) }
        } else if playbacks > 0 && saved.followsSilentSwitch {
            // 무음 스위치를 켜도 미리 듣기 소리가 나게 한다. 호스트가 다른 앱 소리와 섞기를 골랐으면 그대로 섞는다.
            try session.setCategory(.playback, mode: saved.mode, options: saved.category == .ambient ? [.mixWithOthers] : [])
            if activates { try session.setActive(true) }
        } else {
            if session.category != saved.category || session.mode != saved.mode || session.categoryOptions != saved.options {
                try? session.setCategory(saved.category, mode: saved.mode, options: saved.options)
            }
            guard playbacks == 0 else { return }
            self.saved = nil
            // 호스트가 쓰던 세션은 끄지 않는다. 끄면 호스트의 재생이 멈춘다.
            if !saved.hostManaged && activates { try? session.setActive(false, options: .notifyOthersOnDeactivation) }
        }
    }
}

/// 녹음용 오디오 세션. 끝나면 호스트 앱의 카테고리·모드·옵션으로 돌린다.
@MainActor
final class RecordingAudioSession {
    private var claimed = false

    func begin() throws {
        guard !claimed else { return }
        try SharedAudioSession.claim(recording: true)
        claimed = true
    }

    func end() {
        guard claimed else { return }
        claimed = false
        SharedAudioSession.release(recording: true)
    }
}

/// 미리 듣기용 오디오 세션. 호스트 카테고리가 무음 스위치를 따르면 듣는 동안만 재생 카테고리로 바꾼다.
/// 호스트가 이미 재생·녹음 카테고리를 쓰면 바꾸지 않는다.
@MainActor
final class PlaybackAudioSession {
    private var claimed = false

    func begin() {
        guard !claimed else { return }
        claimed = (try? SharedAudioSession.claim(recording: false)) != nil
    }

    func end() {
        guard claimed else { return }
        claimed = false
        SharedAudioSession.release(recording: false)
    }
}

/// 마이크 권한.
enum MicPermission {
    enum State { case undetermined, denied, granted }

    static var state: State {
        if #available(iOS 17, *) {
            switch AVAudioApplication.shared.recordPermission {
            case .granted: return .granted
            case .denied: return .denied
            default: return .undetermined
            }
        }
        switch AVAudioSession.sharedInstance().recordPermission {
        case .granted: return .granted
        case .denied: return .denied
        default: return .undetermined
        }
    }

    /// 처음이면 묻는다. 허용되면 `true`.
    static func request() async -> Bool {
        if #available(iOS 17, *) { return await AVAudioApplication.requestRecordPermission() }
        return await withCheckedContinuation { continuation in
            AVAudioSession.sharedInstance().requestRecordPermission { continuation.resume(returning: $0) }
        }
    }
}

/// 카메라 권한.
enum CameraPermission {
    /// 처음이면 묻는다. 허용되면 `true`.
    static func request() async -> Bool {
        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized: return true
        case .notDetermined: return await AVCaptureDevice.requestAccess(for: .video)
        default: return false
        }
    }
}
