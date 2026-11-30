import CoreGraphics
import Foundation
import ImageIO
import Testing
import UniformTypeIdentifiers
@testable import FrameKit

/// 모든 편집기의 이벤트를 모은다. 테스트는 편집기 sessionId로 자기 이벤트만 본다.
@MainActor
private enum EventLog {
    static var events: [FrameKitEvent] = []

    static func install() {
        FrameKitEvents.handler = { events.append($0) }
    }

    static func kinds(_ sessionId: String) -> [FrameKitEvent.Kind] {
        events.filter { $0.sessionId == sessionId }.map(\.kind)
    }
}

private func waitUntil(_ condition: @MainActor () -> Bool) async throws {
    for _ in 0..<500 where await !condition() { try await Task.sleep(nanoseconds: 20_000_000) }
}

private final class ResultBox {
    var results: [FrameKitResult] = []
    var success: (output: EditedMedia, outputs: [EditedMedia])? {
        if case .success(let output, let outputs) = results.first { return (output, outputs) }
        return nil
    }
}

private func temporaryDirectory() -> URL {
    FileManager.default.temporaryDirectory.appendingPathComponent("out-\(UUID().uuidString)", isDirectory: true)
}

@MainActor
struct HostIntegrationTests {
    // MARK: - 이벤트

    @Test func imageEditorSendsEventsInOrder() async throws {
        EventLog.install()
        let box = ResultBox()
        let model = EditorModel(request: ImageEditorRequest(input: .file(stillFile(0xFF33_6699)))) { box.results.append($0) }
        model.start()
        try await waitUntil { model.phase == .ready }
        model.selectTool(.crop)
        model.applyTool()
        model.save()
        try await waitUntil { !box.results.isEmpty }
        let id = model.events.sessionId
        #expect(EventLog.kinds(id) == [.editorOpened, .toolOpened, .toolApplied, .exportStarted, .exportFinished])
        let events = EventLog.events.filter { $0.sessionId == id }
        #expect(events.allSatisfy { $0.editor == .image })
        #expect(events[1].toolId == "crop" && events[2].toolId == "crop")
        #expect(events[4].outputCount == 1 && (events[4].durationMs ?? -1) >= 0)
        if let output = box.success?.output { FrameKitOutputs.delete(output.url) }
    }

    @Test func closingSendsCancelledOrDiscarded() async throws {
        EventLog.install()
        let clean = EditorModel(request: ImageEditorRequest(input: .file(stillFile(0xFF00_FF00)))) { _ in }
        clean.start()
        try await waitUntil { clean.phase == .ready }
        clean.requestClose()
        #expect(EventLog.kinds(clean.events.sessionId).last == .editorCancelled)

        let dirty = EditorModel(request: ImageEditorRequest(input: .file(stillFile(0xFF00_FF00)))) { _ in }
        dirty.start()
        try await waitUntil { dirty.phase == .ready }
        dirty.rotate(clockwise: true)
        dirty.discardAndClose()
        #expect(EventLog.kinds(dirty.events.sessionId).last == .editsDiscarded)
    }

    @Test func exportFailureAndCancelAreReported() {
        let recorder = EditorEventRecorder(.video)
        EventLog.install()
        recorder.exportChanged(from: nil, to: .running(nil, nil))
        recorder.exportChanged(from: .running(nil, nil), to: .failed(EditorError(code: .encodeFailed)))
        recorder.exportChanged(from: .failed(EditorError(code: .encodeFailed)), to: nil)
        recorder.exportChanged(from: nil, to: .running(nil, nil))
        recorder.exportChanged(from: .running(nil, nil), to: .cancelling)
        recorder.exportChanged(from: .cancelling, to: nil)
        let events = EventLog.events.filter { $0.sessionId == recorder.sessionId }
        #expect(events.map(\.kind) == [.exportStarted, .exportFailed, .exportStarted, .exportCancelled])
        #expect(events[1].errorCode == .encodeFailed)
    }

    // MARK: - 저장 위치

    @Test func fileNamePatternRules() {
        #expect(FileNamePattern.isValid(OutputTarget.defaultFileNamePattern))
        #expect(FileNamePattern.isValid("사진 {date}"))
        for bad in ["", "  ", "a/b", "a\\b", "a:b", "x?", "\u{0007}", "..", String(repeating: "a", count: 101)] {
            #expect(!FileNamePattern.isValid(bad), "\(bad)")
        }
        var components = DateComponents()
        components.year = 2026; components.month = 3; components.day = 4; components.hour = 5; components.minute = 6; components.second = 7
        let date = Calendar.current.date(from: components)!
        #expect(FileNamePattern.render("Shot_{date}_{time}", date: date) == "Shot_20260304_050607")
    }

    @Test func outputTargetValidation() {
        let pdf = ImageEditorRequest(input: .pick, export: ImageExportConfig(format: .pdf), output: .photoLibrary())
        #expect(pdf.validate().contains { $0.path == "output" })
        #expect(ImageEditorRequest(input: .pick, output: .photoLibrary()).validate().isEmpty)
        #expect(ImageEditorRequest(input: .pick, output: .directory(URL(string: "https://example.com")!)).validate().contains { $0.path == "output" })
        #expect(ImageEditorRequest(input: .pick, output: .photoLibrary(fileNamePattern: "a/b")).validate()
            .contains { $0.path == "output.fileNamePattern" })
        #expect(AudioEditorRequest(input: .pick, output: .photoLibrary()).validate().contains { $0.path == "output" })
        // 진입점은 사진 보관함을 받지 않는 결과만 앱 폴더에 둔다.
        let router = FrameKitRequest(input: .pick, output: .photoLibrary())
        #expect(router.validate().isEmpty)
        #expect(router.audioRequest(.pick).output == .appFile && router.imageRequest(.pick, pdf: true).output == .appFile)
        #expect(router.imageRequest(.pick).output == .photoLibrary())
        // 사용 설명이 없으면 열기 전에 막는다.
        #expect(OutputDelivery.check(.photoLibrary(), infoDictionary: [:])?.code == .invalidConfiguration)
        #expect(OutputDelivery.check(.photoLibrary(), infoDictionary: [OutputDelivery.photoUsageKey: "x"]) == nil)
        #expect(OutputDelivery.check(.appFile, infoDictionary: [:]) == nil)
    }

    @Test func savesIntoHostDirectoryWithPattern() async throws {
        let directory = temporaryDirectory()
        var names: [String] = []
        for _ in 0..<2 {
            let box = ResultBox()
            let request = ImageEditorRequest(input: .file(stillFile(0xFF11_2233)), output: .directory(directory, fileNamePattern: "Shot"))
            let model = EditorModel(request: request) { box.results.append($0) }
            model.start()
            try await waitUntil { model.phase == .ready }
            model.save()
            try await waitUntil { !box.results.isEmpty }
            let output = try #require(box.success?.output)
            #expect(output.url.deletingLastPathComponent().standardizedFileURL == directory.standardizedFileURL)
            #expect(FileManager.default.fileExists(atPath: output.url.path))
            names.append(output.url.lastPathComponent)
        }
        #expect(names == ["Shot.jpg", "Shot_1.jpg"])
        try? FileManager.default.removeItem(at: directory)
    }

    // MARK: - 다시 편집

    private func savedImage(_ request: ImageEditorRequest, edit: (EditorModel) -> Void) async throws -> FrameKitResult {
        let box = ResultBox()
        let model = EditorModel(request: request) { box.results.append($0) }
        model.start()
        try await waitUntil { model.phase == .ready }
        edit(model)
        model.save()
        try await waitUntil { !box.results.isEmpty }
        let result = try #require(box.results.first)
        if case .success(_, let outputs) = result { outputs.forEach { FrameKitOutputs.delete($0.url) } }
        return result
    }

    @Test func photoProjectReopensSameEdits() async throws {
        let files = [stillFile(0xFFFF_0000, width: 60, height: 40), stillFile(0xFF00_00FF, width: 40, height: 60)]
        let result = try await savedImage(ImageEditorRequest(input: .files(files))) { model in
            model.selectFilter("mono")
            model.selectPage(1)
            model.selectTool(.rotate)
            model.rotate(clockwise: true)
            model.applyTool()
            model.movePage(1, by: -1)
        }
        let project = try #require(result.project)
        #expect(project.mediaType == .image && project.sourceCount == 2)
        // 저장해 둔 문자열에서 다시 만든다.
        let restored = try EditedProject(value: project.value)

        let model = EditorModel(request: ImageEditorRequest(input: .files(files), project: restored)) { _ in }
        model.start()
        try await waitUntil { model.phase == .ready }
        #expect(model.pages.count == 2)
        #expect(model.pages.map(\.inputIndex) == [1, 0])
        #expect(model.pages[0].history.current.geometry.quarterTurns == 1)
        #expect(model.pages[1].history.current.filterId == "mono")
        #expect(!model.isDirty)
        model.finish(.cancelled)
    }

    @Test func photoProjectFailsClearly() async throws {
        let file = stillFile(0xFF12_3456)
        let result = try await savedImage(ImageEditorRequest(input: .file(file))) { model in
            model.selectTool(.rotate)
            model.rotate(clockwise: true)
            model.applyTool()
        }
        let project = try #require(result.project)

        func open(_ input: EditorInput) async throws -> EditorModel.Phase {
            let model = EditorModel(request: ImageEditorRequest(input: input, project: project)) { _ in }
            model.start()
            try await waitUntil { if case .loading = model.phase { false } else { true } }
            defer { model.finish(.cancelled) }
            return model.phase
        }
        let missing = FileManager.default.temporaryDirectory.appendingPathComponent("missing-\(UUID().uuidString).png")
        if case .failed(let error) = try await open(.file(missing)) { #expect(error.code == .sourceUnavailable) } else { Issue.record("opened") }
        let other = stillFile(0xFF12_3456, width: 30, height: 30)
        if case .failed(let error) = try await open(.file(other)) { #expect(error.code == .invalidSource) } else { Issue.record("opened") }
        // 입력 수가 맞지 않으면 설정 오류다.
        #expect(ImageEditorRequest(input: .files([file, other]), project: project).validate().contains { $0.path == "project" })
        #expect(VideoEditorRequest(input: .file(file), project: project).validate().contains { $0.path == "project" })
    }

    @Test func pickedPhotosMakeNoProject() async throws {
        // 편집기 안에서 고른 사진은 호스트가 다시 넘길 수 없다.
        let box = ResultBox()
        let model = EditorModel(request: ImageEditorRequest(input: .data(try Data(contentsOf: stillFile(0xFF00_0000))))) { box.results.append($0) }
        model.start()
        try await waitUntil { model.phase == .ready }
        model.save()
        try await waitUntil { !box.results.isEmpty }
        #expect(box.results.first?.project == nil)
        if let output = box.success?.output { FrameKitOutputs.delete(output.url) }
    }

    @Test func projectVersionRules() throws {
        func code(_ value: String) -> EditorErrorCode? {
            do { _ = try EditedProject(value: value); return nil } catch { return error.code }
        }
        #expect(code("not json") == .invalidProject)
        #expect(code(#"{"format":"other","minReaderVersion":1}"#) == .invalidProject)
        let payload = ProjectPayload(kind: ProjectPayload.imageKind, inputCount: 1, sources: [.init(bytes: 1, width: 2, height: 3)],
                                     pages: [.init(input: 0, edit: PhotoEdit(grainSeed: 1))])
        let value = try payload.encoded()
        #expect(code(value) == nil)
        // 새 판이 더한 항목은 무시하고, 이 판이 읽을 수 없는 판이면 거부한다.
        var object = try #require(try JSONSerialization.jsonObject(with: Data(value.utf8)) as? [String: Any])
        object["futureField"] = ["a": 1]
        object["version"] = 5
        #expect(code(String(data: try JSONSerialization.data(withJSONObject: object), encoding: .utf8)!) == nil)
        object["minReaderVersion"] = EditedProject.formatVersion + 1
        #expect(code(String(data: try JSONSerialization.data(withJSONObject: object), encoding: .utf8)!) == .invalidProject)
        // 입력 밖을 가리키는 장은 거부한다.
        var bad = payload
        bad.pages = [.init(input: 3, edit: PhotoEdit(grainSeed: 1))]
        #expect(code(try bad.encoded()) == .invalidProject)
    }

    @Test func videoProjectReopensSameEdits() async throws {
        let file = try await makeTestVideo(seconds: 2)
        let box = ResultBox()
        let model = VideoEditorModel(request: VideoEditorRequest(input: .file(file))) { box.results.append($0) }
        model.start()
        try await waitUntil { model.phase == .ready }
        model.selectSpeed(2)
        model.save()
        try await waitUntil { !box.results.isEmpty }
        let project = try #require(box.results.first?.project)
        #expect(project.mediaType == .video && project.sourceCount == 1)
        if let output = box.success?.output { FrameKitOutputs.delete(output.url) }

        let reopened = VideoEditorModel(request: VideoEditorRequest(input: .file(file), project: try EditedProject(value: project.value))) { _ in }
        reopened.start()
        try await waitUntil { reopened.phase == .ready }
        #expect(reopened.history.current == model.history.current)
        #expect(!reopened.isDirty)
        reopened.finish(.cancelled)

        // 다른 영상이면 열지 않는다.
        let other = try await makeTestVideo(seconds: 1.5)
        let mismatch = VideoEditorModel(request: VideoEditorRequest(input: .file(other), project: project)) { _ in }
        mismatch.start()
        try await waitUntil { if case .failed = mismatch.phase { true } else { false } }
        if case .failed(let error) = mismatch.phase { #expect(error.code == .invalidSource) } else { Issue.record("opened") }
        mismatch.finish(.cancelled)
    }

    // MARK: - AVIF

    @Test func readsAVIFWhereImageIOCan() throws {
        let identifier = SourceImage.avifIdentifier
        let encoders = CGImageDestinationCopyTypeIdentifiers() as? [String] ?? []
        guard encoders.contains(identifier) else { return }
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".avif")
        let destination = try #require(CGImageDestinationCreateWithURL(url as CFURL, identifier as CFString, 1, nil))
        CGImageDestinationAddImage(destination, solid(0xFF80_4020, width: 50, height: 30),
                                   [kCGImagePropertyOrientation: 6] as CFDictionary)
        #expect(CGImageDestinationFinalize(destination))
        let source = try SourceImage(url: url, removeOnClose: true)
        // 인코더가 방향을 irot로 남겼으면 ImageIO가 방향 값으로 읽어 준다. 그 값대로 세운 크기여야 한다.
        let orientation = source.properties[kCGImagePropertyOrientation] as? Int ?? 1
        #expect(source.uprightSize == (orientation >= 5 ? PixelSizeValue(width: 30, height: 50) : PixelSizeValue(width: 50, height: 30)))
        #expect(source.type.identifier == identifier)
        source.close()
    }
}
