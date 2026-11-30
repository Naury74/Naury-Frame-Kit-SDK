import Foundation
import Testing
@testable import FrameKit

@MainActor
struct VideoCropTests {
    private func model(_ crop: CropConfig) async throws -> VideoEditorModel {
        let request = VideoEditorRequest(input: .file(try await makeTestVideo()), config: VideoEditorConfig(crop: crop))
        let model = VideoEditorModel(request: request) { _ in }
        model.start()
        for _ in 0..<200 where model.phase == .loading || model.phase == .awaitingSource { try await Task.sleep(nanoseconds: 20_000_000) }
        return model
    }

    private func cropSize(_ model: VideoEditorModel) -> (Double, Double) {
        let geometry = model.currentGeometry
        let size = GeometryMath(source: PixelSizeValue(width: 320, height: 240), geometry: geometry).cropPixelSize(geometry.crop)
        return (Double(size.width), Double(size.height))
    }

    @Test func fixedAspectStartsWithCenteredCrop() async throws {
        let model = try await model(CropConfig(aspects: [.fixed(1, 1)]))
        defer { model.finish(.cancelled) }
        #expect(model.phase == .ready)
        let (w, h) = cropSize(model)
        #expect(abs(w - 240) < 0.5 && abs(h - 240) < 0.5)
        #expect(!model.history.canUndo)
    }

    @Test func cropToolOnlyAcceptsAllowedRatios() async throws {
        let model = try await model(CropConfig(aspects: [.fixed(4, 5), .fixed(1, 1)]))
        defer { model.finish(.cancelled) }
        model.selectTool(.crop)
        #expect(model.cropAspect == .fixed(4, 5))
        model.setAspect(.fixed(16, 9))
        #expect(model.cropAspect == .fixed(4, 5))
        #expect(model.cropAspectOptions == [.fixed(4, 5), .fixed(1, 1)])
        #expect(!model.allowsCustomAspect)
    }

    @Test func straightenStopsAtMinimumSize() async throws {
        let model = try await model(CropConfig(minWidthPx: 300, minHeightPx: 220))
        defer { model.finish(.cancelled) }
        model.selectTool(.rotate)
        model.setStraighten(40)
        model.finishStraighten()
        let (w, h) = cropSize(model)
        #expect(w >= 299.9 && h >= 219.9)
    }

    @Test func smallVideoFailsWithSourceTooSmall() async throws {
        let model = try await model(CropConfig(aspects: [.fixed(1, 1)], minWidthPx: 300, minHeightPx: 300))
        defer { model.finish(.cancelled) }
        guard case .failed(let error) = model.phase else { Issue.record("expected failure"); return }
        #expect(error.code == .sourceTooSmall)
    }

    @Test func cropConfigIsValidatedAgainstExportSize() throws {
        func issues(_ crop: CropConfig, shortSide: Int = 1080) -> [ConfigurationIssue] {
            var export = VideoExportConfig()
            export.maxShortSide = shortSide
            return VideoEditorRequest(input: .file(URL(fileURLWithPath: "/tmp/a.mp4")), config: VideoEditorConfig(crop: crop), export: export).validate()
        }
        #expect(!issues(CropConfig(circleGuide: true)).isEmpty)
        #expect(!issues(CropConfig(minWidthPx: 1200), shortSide: 1080).isEmpty)
        #expect(issues(CropConfig(aspects: [.fixed(1, 1)], circleGuide: true, minWidthPx: 720, minHeightPx: 720)).isEmpty)
    }

    @Test func autoAdjustIsOneUndoStep() async throws {
        let model = try await model(CropConfig())
        defer { model.finish(.cancelled) }
        model.selectTool(.adjust)
        model.autoAdjust()
        for _ in 0..<200 where !model.history.canUndo { try await Task.sleep(nanoseconds: 20_000_000) }
        // 빨강·파랑 절반 영상은 어두워 노출이 오른다.
        #expect((model.history.current.clips[0].effects.adjustments[.exposure] ?? 0) > 0)
        model.undo()
        #expect(model.history.current.clips[0].effects.adjustments.isEmpty)
    }
}
