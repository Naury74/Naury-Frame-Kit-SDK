import CoreGraphics
import Foundation
import AVFoundation
import UIKit
import UniformTypeIdentifiers
internal import FrameKitCore

extension CropAspect {
    var kotlin: CropAspectRatio {
        switch self {
        case .free: CropAspectRatioFree.shared
        case .original: CropAspectRatioOriginal.shared
        case .fixed(let w, let h): CropAspectRatioFixed(width: Int32(w), height: Int32(h))
        }
    }
}

/// 저장 진행 상태.
enum ExportUI: Equatable {
    case running(ExportStage?, Double?)
    case cancelling
    case failed(EditorError)
}

/// 편집기 상태와 동작. 화면은 이 값만 그린다.
@MainActor
final class EditorModel: ObservableObject {
    enum Phase: Equatable {
        case awaitingSource
        case loading
        case failed(EditorError)
        case ready
    }

    let request: ImageEditorRequest
    let tools: [ImageTool]
    private let onFinish: (FrameKitResult) -> Void
    private var delivered = false
    private var started = false
    /// 결과를 넘겼다.
    var isFinished: Bool { delivered }
    /// 혼합 편집 화면이 결과를 받는다.
    var onExternalFinish: ((FrameKitResult) -> Void)?
    /// 마지막으로 적용한 편집을 남기는 곳.
    let session: EditSession?
    /// 세션을 이어 열지 못했을 때 부른다. 없으면 요청 입력으로 처음부터 연다.
    var onRestoreFailed: (() -> Void)?

    @Published private(set) var phase: Phase {
        didSet {
            persistSession()
            if phase == .ready { events.editorOpened() }
        }
    }
    /// 분석용 이벤트.
    let events = EditorEventRecorder(.image)
    /// 편집 중인 사진들. 순서가 저장 순서다.
    @Published var pages: [EditorPage] = [] { didSet { persistSession() } }
    @Published private(set) var pageIndex = 0
    /// 사진 추가 선택기를 띄운다.
    @Published var showAddPicker = false

    /// 현재 장의 실행 취소 기록.
    var history: EditHistory {
        get { pages.indices.contains(pageIndex) ? pages[pageIndex].history : EditHistory(PhotoEdit()) }
        set { if pages.indices.contains(pageIndex) { pages[pageIndex].history = newValue } }
    }
    /// 적용 전 도구 편집이나 끌기 중인 값. 있으면 화면은 이것을 그린다.
    @Published var working: PhotoEdit?
    @Published private(set) var activeTool: ImageTool?
    /// 마지막으로 연 도구(도구 줄 위치 기억용).
    @Published private(set) var lastTool: ImageTool?
    @Published private var toolEntry: PhotoEdit?
    @Published private(set) var cropAspect: CropAspect = .free
    @Published var adjustKind: AdjustKind = .brightness
    @Published private(set) var chromeHidden = false
    @Published var showingOriginal = false
    @Published private(set) var export: ExportUI? { didSet { events.exportChanged(from: oldValue, to: export) } }
    @Published var showDiscardDialog = false
    @Published var showDraftDialog = false
    /// 호스트가 닫기를 요청해 시트를 닫았다. 시트가 내려간 뒤 버리기 확인을 띄운다.
    private var discardAfterSheet = false
    @Published private(set) var notice: String?
    /// [notice] 문구에 넣을 숫자. 없으면 `nil`.
    @Published private(set) var noticeArgument: Int?
    /// 틀이 있으면 미리 보기 결과 안 사진 영역(바탕 기준 0...1). 요소 조작은 이 영역에서 한다.
    @Published private(set) var renderedContentRect: NRect?
    /// 호스트가 정한 첫 도구를 이미 열었다.
    private var initialToolOpened = false
    /// 화면이 준비되면 보일 알림.
    private var pendingNotice: String?
    @Published private(set) var draggingCrop = false
    /// 배경 제거 상태.
    @Published var cutoutBusy = false
    /// 이 기기에서 배경 제거를 할 수 있으면 `true`. 확인이 끝나기 전에는 도구를 보이지 않는다.
    @Published var cutoutAvailable = false
    @Published var cutoutError: EditorError?
    /// 오려 낸 피사체를 스티커로 만드는 중.
    @Published var makingSubjectSticker = false
    /// 이 편집기에서 만든 이미지 스티커(오려 낸 피사체). 어느 장에든 붙일 수 있다.
    @Published var imageStickerIds: [String] = [] { didSet { persistSession() } }
    /// 얼굴을 찾는 중.
    @Published var findingFaces = false

    /// 미리 보기 결과(현재 편집, 출력 화면 크기).
    @Published var rendered: CGImage?
    /// 자르기·회전 도구에서 보이는 자르기 전 이미지.
    @Published private(set) var boundsImage: CGImage?
    @Published var filterThumbnails: [String: CGImage] = [:]

    /// 고른 요소(글자·스티커·도형).
    @Published var selectedOverlayId: String?
    /// 그리는 중인 획(캔버스 기준 0...1). 손을 떼면 편집에 들어간다.
    @Published var liveStroke: [NPoint]?
    @Published var brush = BrushSettings()
    @Published var privacy = PrivacySettings()
    @Published var stickerCategory = 0
    /// 미리 보기 결과의 캔버스 크기(px). 요소 배치 계산에 쓴다.
    @Published private(set) var renderedCanvas = CGSize(width: 1, height: 1)
    private let previewCache = PreviewCache()
    private var nextId = 0

    var source: SourceImage? { pages.indices.contains(pageIndex) ? pages[pageIndex].source : nil }
    var preview: UprightImage? { pages.indices.contains(pageIndex) ? pages[pageIndex].preview : nil }
    /// 지금 장의 작은 그림. 미리 보기를 푸는 동안 대신 보인다.
    var pageThumbnail: CGImage? { pages.indices.contains(pageIndex) ? pages[pageIndex].thumbnail : nil }
    var pageLimit: Int { request.config.maxImageCount }
    private var viewport = CGSize(width: 1000, height: 1000)
    private var renderTask: Task<Void, Never>?
    private var renderGeneration = 0
    private var exportTask: Task<Void, Never>?
    private var cropDragStart: (rect: NRect, handle: CropHandle)?
    private var straightenStart: GeometryState?
    private var noticeTask: Task<Void, Never>?
    /// 미리 보기를 푸는 중인 장.
    private var decodingPreviews = Set<ObjectIdentifier>()

    init(request: ImageEditorRequest, session: EditSession? = nil, onFinish: @escaping (FrameKitResult) -> Void) {
        self.request = request
        self.session = session
        self.onFinish = onFinish
        var seen = Set<ImageTool>()
        let locked = request.config.watermark?.locked == true
        tools = request.config.enabledTools.filter { seen.insert($0).inserted && !($0 == .watermark && locked) }
        if case .pick = request.input, session?.storedKind == nil { phase = .awaitingSource } else { phase = .loading }
        // 호스트가 색 견본을 정했으면 펜은 첫 견본 색으로 시작한다.
        if let first = request.config.toolOptions.opaqueSwatches?.first { brush.color = first }
    }

    // MARK: - 표시 값

    var displayed: PhotoEdit { working ?? history.current }
    var isDirty: Bool {
        pages.contains { $0.history.isDirty } || (working.map { !$0.sameContent(as: history.current) } ?? false)
    }
    var canUndo: Bool { request.config.allowUndo && history.canUndo && export == nil && working == nil }
    var canRedo: Bool { request.config.allowRedo && history.canRedo && export == nil && working == nil }
    var uprightSize: PixelSizeValue { source?.uprightSize ?? PixelSizeValue(width: 1, height: 1) }
    var toolHasChanges: Bool {
        guard let tool = activeTool else { return false }
        if tool.isDraft {
            guard var working else { return false }
            if let watermark = working.watermark, !watermark.isValid { working.watermark = history.current.watermark }
            working.overlays.removeAll { overlay in
                if case .text(let text, _) = overlay.content { return text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
                return false
            }
            return !working.sameContent(as: history.current)
        }
        return toolEntry.map { !$0.sameContent(as: displayed) } ?? false
    }

    // MARK: - 원본 열기

    /// 열기에 실패한 뒤 사진을 다시 고른다.
    func chooseAnother() {
        guard case .failed = phase else { return }
        phase = .awaitingSource
    }

    func start() {
        // 화면이 다시 나타나도 원본을 다시 열지 않는다.
        guard !started else { return }
        started = true
        OutputStore.removeStalePartials()
        if tools.contains(.cutout) {
            Task.detached(priority: .utility) {
                let supported = SubjectCutout.isSupported
                await MainActor.run { self.cutoutAvailable = supported }
            }
        }
        let issues = request.validate()
        guard issues.isEmpty else {
            frameKitLog.error("invalid configuration: \(issues.map(\.description).joined(separator: ", "), privacy: .public)")
            finish(.failure(EditorError(code: .invalidConfiguration)))
            return
        }
        if let error = OutputDelivery.check(request.output) {
            finish(.failure(error))
            return
        }
        do {
            try CatalogInstaller.install(request.catalog)
        } catch {
            finish(.failure(error))
            return
        }
        if !restoreSession() { openInput() }
    }

    private func openInput() {
        if let project = request.project?.payload {
            // 다시 편집: 편집 내용이 가리키는 입력만 그 순서로 연다.
            let urls: [URL] = switch request.input {
            case .file(let url): [url]
            case .files(let urls): urls
            default: []
            }
            let indices = (project.pages ?? []).map(\.input).filter { urls.indices.contains($0) }
            load(indices.map { index in { try Self.copyToTemporary(urls[index]) } }, append: false, inputIndices: indices)
            return
        }
        switch request.input {
        case .file(let url): load([{ try Self.copyToTemporary(url) }], append: false, inputIndices: [0])
        case .files(let urls):
            if urls.count > request.config.maxImageCount { pendingNotice = "items_truncated" }
            let kept = Array(urls.prefix(request.config.maxImageCount))
            load(kept.map { url in { try Self.copyToTemporary(url) } }, append: false, inputIndices: Array(kept.indices))
        case .data(let data): load([{ try Self.writeTemporary(data) }], append: false)
        case .pick, .pickMultiple: phase = .awaitingSource
        case .capture: startCapture()
        }
    }

    /// 카메라를 쓸 수 있는지 확인하고 촬영 화면으로 간다.
    private func startCapture() {
        guard Bundle.main.object(forInfoDictionaryKey: "NSCameraUsageDescription") != nil else {
            // 설명이 없으면 iOS가 앱을 종료시키므로 카메라를 열지 않는다.
            frameKitLog.error("NSCameraUsageDescription is missing in the host Info.plist")
            finish(.failure(EditorError(code: .invalidConfiguration)))
            return
        }
        guard UIImagePickerController.isSourceTypeAvailable(.camera) else {
            finish(.failure(EditorError(code: .cameraUnavailable)))
            return
        }
        // 촬영 화면을 띄우기 전에 묻는다. 거절하면 빈 카메라 화면 대신 오류로 끝낸다.
        phase = .loading
        Task {
            let granted = await CameraPermission.request()
            guard !delivered else { return }
            if granted { phase = .awaitingSource } else { finish(.failure(.deviceAccessDenied)) }
        }
    }

    /// 카메라 결과. `nil`이면 닫은 것이다.
    func captured(_ image: UIImage?) {
        guard let image else { finish(.cancelled); return }
        guard let data = image.jpegData(compressionQuality: 0.95) else {
            phase = .failed(.logged(.encodeFailed, "capture jpeg"))
            return
        }
        load([{ try Self.writeTemporary(data) }], append: false)
    }

    /// 처음 선택기에서 고를 수 있는 장 수.
    var initialPickLimit: Int {
        if case .pickMultiple(let max) = request.input { return min(max, pageLimit) }
        return 1
    }

    /// 사진 선택기 결과. 비어 있으면 닫은 것이다.
    func picked(_ providers: [NSItemProvider], append: Bool = false) {
        showAddPicker = false
        guard !providers.isEmpty else {
            if !append { finish(.cancelled) }
            return
        }
        let room = append ? max(0, pageLimit - pages.count) : pageLimit
        let chosen = Array(providers.prefix(room))
        if chosen.count < providers.count {
            if append { showNotice("page_limit") } else { pendingNotice = "items_truncated" }
        }
        guard !chosen.isEmpty else { return }
        if !append { phase = .loading }
        Task { @MainActor in
            var prepares: [@Sendable () throws -> URL] = []
            for provider in chosen {
                let copied = await Self.copy(from: ItemProviderBox(provider: provider))
                prepares.append { try copied.get() }
            }
            self.load(prepares, append: append)
        }
    }

    /// 선택기가 넘긴 항목. 한 번만 읽고 버린다.
    struct ItemProviderBox: @unchecked Sendable { let provider: NSItemProvider }

    nonisolated private static func copy(from box: ItemProviderBox) async -> Result<URL, EditorError> {
        let provider = box.provider
        let type = provider.registeredTypeIdentifiers.compactMap(UTType.init).first { t in
            SourceImage.supportedTypes.contains { t.conforms(to: $0) }
        } ?? .image
        return await withCheckedContinuation { continuation in
            provider.loadFileRepresentation(forTypeIdentifier: type.identifier) { url, error in
                // 이 콜백이 끝나면 url은 지워지므로 그 전에 복사한다.
                continuation.resume(returning: Result { () throws(EditorError) -> URL in
                    guard let url else { throw .logged(.sourceUnavailable, "picker: \(String(describing: error))") }
                    return try copyToTemporary(url)
                })
            }
        }
    }

    /// - Parameter inputIndices: 호스트 입력에서 온 장이면 장마다 입력 위치.
    private func load(_ prepares: [@Sendable () throws -> URL], append: Bool, inputIndices: [Int]? = nil) {
        if !append { phase = .loading }
        Task.detached(priority: .userInitiated) {
            var opened: [OpenedPage] = []
            var errors: [EditorError] = []
            for (position, prepare) in prepares.enumerated() {
                do {
                    let url = try prepare()
                    let source: SourceImage
                    do {
                        source = try SourceImage(url: url, removeOnClose: true)
                    } catch {
                        OutputStore.discardTemporary(url)
                        throw error
                    }
                    do {
                        // 처음 보일 장만 미리 보기로 푼다. 나머지는 작은 그림만 만들고 볼 때 푼다.
                        var page = try OpenedPage(source, preview: !append && opened.isEmpty)
                        page.inputIndex = inputIndices?[position]
                        opened.append(page)
                    } catch {
                        source.close()
                        throw error
                    }
                } catch {
                    // 열지 못한 장은 빼고 나머지를 연다.
                    errors.append((error as? EditorError) ?? .logged(.unknown, "load: \(error)"))
                }
            }
            let result = opened, failures = errors
            await MainActor.run { self.opened(result, errors: failures, append: append) }
        }
    }

    private func opened(_ items: [OpenedPage], errors: [EditorError], append: Bool) {
        guard !delivered else { items.forEach { $0.source.close() }; return }
        if !append, let project = request.project?.payload {
            reopened(project, items, errors: errors)
            return
        }
        guard !items.isEmpty else {
            let error = errors.first ?? .logged(.unknown, "no pages")
            if append { showNotice(errorKey(error.code)) } else { phase = .failed(error) }
            return
        }
        if !errors.isEmpty {
            if append { showNotice("add_failed") } else { pendingNotice = "add_failed" }
        }
        if !append {
            pages.forEach { $0.source.close() }
            pages = []
        }
        var initial = PhotoEdit()
        if let config = request.config.watermark, config.applyOnOpen, config.spec.isValid { initial.watermark = config.spec }
        // 이미 있는 장에 워터마크가 있으면 새 장에도 같게 넣는다.
        if append, let shared = pages.first?.history.current.watermark { initial.watermark = shared }
        for (index, item) in items.enumerated() {
            var edit = initial
            edit.grainSeed = Int64.random(in: Int64.min...Int64.max)
            guard let geometry = startGeometry(item.source.uprightSize) else {
                // 최소 자르기 크기를 채우지 못하는 사진은 열지 않는다.
                item.source.close()
                if append {
                    showNotice(errorKey(.sourceTooSmall))
                    continue
                }
                items.dropFirst(index + 1).forEach { $0.source.close() }
                pages.forEach { $0.source.close() }
                pages = []
                phase = .failed(.logged(.sourceTooSmall, "source smaller than the minimum crop"))
                return
            }
            edit.geometry = geometry
            pages.append(EditorPage(source: item.source, preview: item.preview, history: EditHistory(edit), thumbnail: item.thumbnail,
                                    inputIndex: item.inputIndex))
        }
        if !append {
            pageIndex = 0
            working = nil
            activeTool = nil
            phase = .ready
            if let pendingNotice {
                self.pendingNotice = nil
                showNotice(pendingNotice)
            }
            openInitialTool()
        } else {
            selectPage(pages.count - 1)
        }
        loadNearbyPreviews()
        requestRender()
    }

    /// 호스트가 정한 첫 도구를 처음 사진을 열 때 한 번만 연다.
    private func openInitialTool() {
        guard !initialToolOpened, let tool = request.config.initialTool, tools.contains(tool) else { return }
        initialToolOpened = true
        if tool == .cutout && !cutoutAvailable { return }
        selectTool(tool)
    }

    // MARK: - 자르기 제약

    private var cropConfig: CropConfig { request.config.crop }

    /// 비율이 [aspect]와 같은지. 자유 비율은 늘 맞는다.
    private func matches(_ aspect: CropAspect, _ geometry: GeometryState, _ upright: PixelSizeValue) -> Bool {
        if aspect == .free { return true }
        let frame = GeometryFrame(sourceSize: upright.kotlin, geometry: geometry.kotlin)
        let target = CropBoundsCalculator.shared.resolvePixelAspect(frame: frame, aspect: aspect.kotlin)
        return abs(frame.pixelAspect(crop: geometry.crop.kotlin) / target - 1) < 1e-3
    }

    /// 처음 자르기. 자유 비율이 없고 원본 비율이 맞지 않으면 첫 비율의 가장 큰 가운데 자르기다. 최소 크기를 채우지 못하면 `nil`.
    func startGeometry(_ upright: PixelSizeValue) -> GeometryState? {
        let config = cropConfig
        let start: CropAspect? = config.allowsFree || config.aspects.contains(where: { matches($0, GeometryState(), upright) }) ? nil : config.aspects.first
        let frame = GeometryFrame(sourceSize: upright.kotlin, geometry: GeometryState().kotlin)
        guard CropBoundsCalculator.shared.canFit(frame: frame, aspect: (start ?? .free).kotlin,
                                                  minWidthPx: Double(config.minWidthPx), minHeightPx: Double(config.minHeightPx)) else { return nil }
        guard let start else { return GeometryState() }
        return GeometryState(GeometryOperations.shared.withAspect(sourceSize: upright.kotlin, geometry: GeometryState().kotlin, aspect: start.kotlin))
    }

    func meetsCropConstraints(_ geometry: GeometryState, _ upright: PixelSizeValue) -> Bool {
        let frame = GeometryFrame(sourceSize: upright.kotlin, geometry: geometry.kotlin)
        return (cropConfig.allowsFree || cropConfig.aspects.contains { matches($0, geometry, upright) })
            && CropBoundsCalculator.shared.meetsSize(frame: frame, crop: geometry.crop.kotlin,
                                                     minWidthPx: Double(cropConfig.minWidthPx), minHeightPx: Double(cropConfig.minHeightPx))
    }

    /// 자르기 도구를 열 때 고를 비율.
    private func entryAspect(_ geometry: GeometryState) -> CropAspect {
        if cropConfig.allowsFree { return .free }
        return cropConfig.aspects.first { matches($0, geometry, uprightSize) } ?? cropConfig.aspects.first ?? .free
    }

    var cropAspectOptions: [CropAspect] { cropConfig.aspects }
    var allowsCustomAspect: Bool { cropConfig.allowsFree }
    var cropMinimumSize: (width: Int, height: Int)? { cropConfig.hasMinimumSize ? (cropConfig.minWidthPx, cropConfig.minHeightPx) : nil }

    // MARK: - 세션

    /// 남은 세션이 있으면 이어 연다. 열기 시작했으면 `true`.
    private func restoreSession() -> Bool {
        guard let session, let state = session.load(ImageSessionState.self), !state.pages.isEmpty else { return false }
        guard let urls = session.restoreFiles(state.pages.map(\.file)) else {
            session.discard()
            return false
        }
        phase = .loading
        let current = min(max(0, state.pageIndex), urls.count - 1)
        Task.detached(priority: .userInitiated) {
            var opened: [OpenedPage] = []
            do {
                for (index, url) in urls.enumerated() {
                    let source = try SourceImage(url: url, removeOnClose: true)
                    do {
                        opened.append(try OpenedPage(source, preview: index == current))
                    } catch {
                        source.close()
                        throw error
                    }
                }
                let result = opened
                await MainActor.run { self.restored(state, result) }
            } catch {
                opened.forEach { $0.source.close() }
                await MainActor.run { self.restoreFailed() }
            }
        }
        return true
    }

    private func restored(_ state: ImageSessionState, _ items: [OpenedPage]) {
        guard let session, !delivered else { items.forEach { $0.source.close() }; return }
        let overlays = state.pages.flatMap { $0.current.overlays + $0.baseline.overlays }
        let stickers = (state.imageStickers ?? []).compactMap(ImageStickers.name(of:))
        session.restoreImages(ImageStickers.names(in: overlays).union(stickers))
        var restored: [EditorPage] = []
        for (saved, item) in zip(state.pages, items) {
            var current = saved.current, baseline = saved.baseline
            current.cutout = saved.cutout.flatMap(session.restoreMask)
            baseline.cutout = saved.baselineCutout.flatMap(session.restoreMask)
            guard (saved.cutout == nil) == (current.cutout == nil), (saved.baselineCutout == nil) == (baseline.cutout == nil) else {
                items.forEach { $0.source.close() }
                restoreFailed()
                return
            }
            // 지금 자르기 제약에 맞지 않으면 이어 열지 않는다.
            guard meetsCropConstraints(current.geometry, item.source.uprightSize) else {
                items.forEach { $0.source.close() }
                restoreFailed()
                return
            }
            restored.append(EditorPage(source: item.source, preview: item.preview, history: EditHistory(current: current, baseline: baseline),
                                       thumbnail: item.thumbnail, inputIndex: saved.input))
        }
        pages = restored
        imageStickerIds = (state.imageStickers ?? []).filter { ImageStickers.image(for: $0) != nil }
        pageIndex = min(max(0, state.pageIndex), pages.count - 1)
        working = nil
        activeTool = nil
        phase = .ready
        showNotice("session_restored")
        loadNearbyPreviews()
        requestRender()
    }

    private func restoreFailed() {
        session?.discard()
        if let onRestoreFailed { onRestoreFailed() } else { openInput() }
    }

    /// 적용한 편집만 남긴다. 도구에서 바꾸는 중인 값은 남기지 않는다.
    private func persistSession() {
        guard let session, phase == .ready, !delivered, !pages.isEmpty else { return }
        var files = Set<String>()
        func mask(_ mask: CutoutMask?) -> String? {
            guard let mask else { return nil }
            let name = session.name(for: mask)
            files.insert(name)
            return name
        }
        let saved = pages.map { page in
            let file = session.name(for: page.source.url)
            files.insert(file)
            return ImageSessionState.Page(file: file, current: page.history.current, baseline: page.history.baseline,
                                          cutout: mask(page.history.current.cutout), baselineCutout: mask(page.history.baseline.cutout),
                                          input: page.inputIndex)
        }
        let overlays = pages.flatMap { $0.history.current.overlays + $0.history.baseline.overlays }
        let stickers = imageStickerIds.compactMap(ImageStickers.name(of:))
        session.keepImages(ImageStickers.names(in: overlays).union(stickers), into: &files)
        session.save(ImageSessionState(pages: saved, pageIndex: pageIndex, imageStickers: imageStickerIds), files: files)
    }

    // MARK: - 다시 편집

    /// 편집 내용으로 연 장들을 채운다. 원본이 하나라도 없거나 다르면 실패로 둔다.
    private func reopened(_ project: ProjectPayload, _ items: [OpenedPage], errors: [EditorError]) {
        let saved = project.pages ?? []
        func fail(_ error: EditorError) {
            items.forEach { $0.source.close() }
            phase = .failed(error)
        }
        if let error = errors.first { return fail(error) }
        guard items.count == saved.count else { return fail(.logged(.sourceUnavailable, "project sources")) }
        var restored: [EditorPage] = []
        for (page, item) in zip(saved, items) {
            let fingerprint = ProjectPayload.fingerprint(url: item.source.url, size: item.source.uprightSize)
            guard project.sources.indices.contains(page.input), project.sources[page.input] == fingerprint else {
                return fail(.logged(.invalidSource, "project source differs"))
            }
            guard page.edit.isValid(uprightSize: item.source.uprightSize), meetsCropConstraints(page.edit.geometry, item.source.uprightSize) else {
                return fail(.logged(.invalidProject, "project edit out of range"))
            }
            restored.append(EditorPage(source: item.source, preview: item.preview, history: EditHistory(page.edit), thumbnail: item.thumbnail,
                                       inputIndex: page.input))
        }
        pages = restored
        pageIndex = min(max(0, project.pageIndex ?? 0), pages.count - 1)
        working = nil
        activeTool = nil
        phase = .ready
        loadNearbyPreviews()
        requestRender()
    }

    /// 지금 장들의 다시 편집용 내용. 호스트 입력에서 오지 않은 장이 있으면 `nil`.
    private func makeProject(_ edits: [PhotoEdit]) -> EditedProject? {
        let count: Int
        switch request.input {
        case .file: count = 1
        case .files(let urls): count = urls.count
        default: return nil
        }
        // 열지 않은(지운) 입력의 지문은 비워 둔다. 다시 열 때는 편집 내용이 가리키는 입력만 비교한다.
        var sources = [ProjectPayload.Fingerprint](repeating: .init(bytes: -1, width: 0, height: 0), count: count)
        for page in pages {
            guard let index = page.inputIndex, sources.indices.contains(index) else { return nil }
            sources[index] = ProjectPayload.fingerprint(url: page.source.url, size: page.source.uprightSize)
        }
        let saved = zip(pages, edits).map { ProjectPayload.ImagePage(input: $0.inputIndex ?? 0, edit: $1) }
        return try? EditedProject(ProjectPayload(kind: ProjectPayload.imageKind, inputCount: count, sources: sources, pages: saved,
                                                 pageIndex: pageIndex))
    }

    // MARK: - 여러 장

    func selectPage(_ index: Int) {
        guard pages.indices.contains(index), index != pageIndex || working == nil, activeTool == nil, export == nil else { return }
        pageIndex = index
        selectedOverlayId = nil
        filterThumbnails = [:]
        rendered = nil
        loadNearbyPreviews()
        requestRender()
    }

    func removePage(_ index: Int) {
        guard pages.count > 1, pages.indices.contains(index), activeTool == nil, export == nil else { return }
        pages[index].source.close()
        pages.remove(at: index)
        pageIndex = min(pageIndex, pages.count - 1)
        rendered = nil
        loadNearbyPreviews()
        requestRender()
    }

    func movePage(_ index: Int, by offset: Int) {
        let target = index + offset
        guard pages.indices.contains(index), pages.indices.contains(target), activeTool == nil else { return }
        pages.swapAt(index, target)
        if pageIndex == index { pageIndex = target } else if pageIndex == target { pageIndex = index }
        loadNearbyPreviews()
    }

    /// 보는 장과 양옆 장만 미리 보기를 둔다. 많이 열어도 메모리가 늘지 않게 나머지는 버리고, 다시 보면 푼다.
    private func loadNearbyPreviews() {
        guard !pages.isEmpty else { return }
        let nearby = max(0, pageIndex - 1)...min(pages.count - 1, pageIndex + 1)
        for i in pages.indices where !nearby.contains(i) && pages[i].preview != nil { pages[i].preview = nil }
        for i in nearby.sorted(by: { abs($0 - pageIndex) < abs($1 - pageIndex) }) where pages[i].preview == nil {
            let source = pages[i].source
            let id = ObjectIdentifier(source)
            guard decodingPreviews.insert(id).inserted else { continue }
            Task.detached(priority: i == pageIndex ? .userInitiated : .utility) {
                let result = Result { () throws(EditorError) -> UprightImage in try source.decode(maxLongEdge: OpenedPage.previewEdge) }
                await MainActor.run { self.previewDecoded(id, result) }
            }
        }
    }

    private func previewDecoded(_ id: ObjectIdentifier, _ result: Result<UprightImage, EditorError>) {
        decodingPreviews.remove(id)
        guard !delivered, let index = pages.firstIndex(where: { ObjectIdentifier($0.source) == id }), abs(index - pageIndex) <= 1 else { return }
        switch result {
        case .success(let preview):
            pages[index].preview = preview
            guard index == pageIndex else { return }
            requestRender()
            if activeTool == .filter { makeFilterThumbnails() }
        case .failure(let error):
            if index == pageIndex { showNotice(errorKey(error.code)) }
        }
    }

    func requestAddPages() {
        guard pages.count < pageLimit else { showNotice("page_limit"); return }
        showAddPicker = true
    }

    nonisolated private static func copyToTemporary(_ url: URL) throws(EditorError) -> URL {
        try OutputStore.copyToTemporary(url, fallbackExtension: "img")
    }

    nonisolated private static func writeTemporary(_ data: Data) throws(EditorError) -> URL {
        let target = try OutputStore.temporaryDirectory.appendingPathComponent(UUID().uuidString).appendingPathExtension("img")
        do {
            try data.write(to: target)
            return target
        } catch {
            throw .logged(.outputWriteFailed, "write data: \(error)")
        }
    }

    // MARK: - 미리 보기

    /// 사진 영역 크기(px)가 바뀌면 부른다.
    func setViewport(_ size: CGSize) {
        guard size.width > 1, size.height > 1, size != viewport else { return }
        viewport = size
        requestRender()
    }

    private var showsBounds: Bool { activeTool == .crop || activeTool == .rotate }

    func requestRender() {
        guard let preview, let source else { return }
        renderGeneration += 1
        let generation = renderGeneration
        let edit = displayed
        let bounds = showsBounds
        let upright = source.uprightSize
        // GPU가 없으면 CPU로 계산하므로 미리 보기를 작게 만든다.
        let limit = ColorPipeline.shared == nil ? 0.5 : 1.0
        let maxW = max(1, Int(viewport.width * limit))
        let maxH = max(1, Int(viewport.height * limit))
        renderTask?.cancel()
        let cache = previewCache
        renderTask = Task.detached(priority: .userInitiated) {
            let image: CGImage?
            var contentRect: NRect?
            var contentSize: CGSize?
            do {
                let math = GeometryMath(source: upright, geometry: edit.geometry)
                let crop = bounds ? NRect.full : edit.geometry.crop
                let output = try math.outputSize(crop: crop, maxPixels: Int(Int32.max), maxWidth: maxW, maxHeight: maxH)
                if bounds {
                    image = try PhotoRenderer.render(image: preview, uprightSize: upright, edit: edit, crop: crop, output: output,
                                                     background: nil, includeCanvasEffects: false)
                } else {
                    // 틀이 있으면 바탕을 화면에 맞추고, 사진은 그 안 사진 영역 크기로 그린다.
                    let layout = PhotoCanvasRenderer.layout(uprightSize: upright, edit: edit)
                    let framed = try layout.map { layout throws(EditorError) in
                        try PhotoCanvasRenderer.outputSize(layout, maxPixels: Int(Int32.max), maxWidth: maxW, maxHeight: maxH)
                    }
                    var output = output
                    if let layout, let framed {
                        let rect = PhotoCanvasRenderer.contentRect(layout, output: framed)
                        output = PixelSizeValue(width: Int(rect.width), height: Int(rect.height))
                    }
                    // 기하·색이 같으면 앞서 만든 바탕을 다시 쓰고 겹쳐 그리기만 새로 한다.
                    let key = PreviewCache.Key(edit: edit, output: output, source: ObjectIdentifier(preview.cgImage))
                    let base: CGImage
                    if let cached = cache.image(for: key) {
                        base = cached
                    } else {
                        var colorOnly = edit
                        colorOnly.overlays = []; colorOnly.drawing = []; colorOnly.privacyMasks = []; colorOnly.watermark = nil
                        base = try PhotoRenderer.render(image: preview, uprightSize: upright, edit: colorOnly, crop: crop, output: output,
                                                        background: nil, includeCanvasEffects: true)
                        cache.store(base, for: key)
                    }
                    if let layout, let framed, let canvas = edit.canvas {
                        image = try PhotoCanvasRenderer.frame(colored: base, edit: edit, canvas: canvas, layout: layout, output: framed, background: nil)
                        contentRect = PhotoCanvasRenderer.contentNRect(layout)
                        contentSize = CGSize(width: output.width, height: output.height)
                    } else {
                        image = try CanvasLayersRenderer.apply(base, edit: edit)
                    }
                }
            } catch {
                image = nil
            }
            let finalRect = contentRect, finalSize = contentSize
            guard !Task.isCancelled else { return }
            await MainActor.run {
                guard generation == self.renderGeneration, let image else { return }
                if bounds {
                    self.boundsImage = image
                } else {
                    self.rendered = image
                    self.renderedContentRect = finalRect
                    self.renderedCanvas = finalSize ?? CGSize(width: image.width, height: image.height)
                    if self.pages.indices.contains(self.pageIndex) {
                        self.pages[self.pageIndex].thumbnail = UprightImage(cgImage: image).thumbnail(maxSide: 160)
                    }
                }
            }
        }
    }

    /// 필터 미리 보기 작은 그림을 만든다.
    func makeFilterThumbnails() {
        guard let preview, let source, filterThumbnails.isEmpty else { return }
        let base = history.current
        let upright = source.uprightSize
        Task.detached(priority: .utility) {
            var result: [String: CGImage] = [:]
            var thumbEdit = base
            thumbEdit.adjustments = [:]
            thumbEdit.filterId = "original"
            thumbEdit.filterIntensity = 0
            let math = GeometryMath(source: upright, geometry: base.geometry)
            guard let output = try? math.outputSize(crop: base.geometry.crop, maxPixels: 160 * 160, maxWidth: 200, maxHeight: 200),
                  let small = try? PhotoRenderer.render(image: preview, uprightSize: upright, edit: thumbEdit, crop: base.geometry.crop,
                                                        output: output, background: nil, includeCanvasEffects: true) else { return }
            let smallImage = UprightImage(cgImage: small)
            let size = PixelSizeValue(width: small.width, height: small.height)
            for id in FilterCatalog.shared.all.map(\.id) {
                var edit = PhotoEdit(grainSeed: base.grainSeed)
                edit.filterId = id
                edit.filterIntensity = id == "original" ? 0 : 1
                if let image = try? PhotoRenderer.render(image: smallImage, uprightSize: size, edit: edit, crop: .full, output: size,
                                                         background: nil, includeCanvasEffects: true) {
                    result[id] = image
                }
            }
            let thumbnails = result
            await MainActor.run { self.filterThumbnails = thumbnails }
        }
    }

    // MARK: - 도구

    func selectTool(_ tool: ImageTool) {
        guard phase == .ready, export == nil else { return }
        if tool == .text, !(selectedOverlay?.isText ?? false), overlayLimitReached(history.current) {
            showOverlayLimit()
            return
        }
        showChrome()
        activeTool = tool
        lastTool = tool
        events.toolOpened(tool.rawValue)
        if tool.isDraft {
            working = history.current
        } else {
            toolEntry = history.current
        }
        if tool == .crop { cropAspect = entryAspect(history.current.geometry) }
        if tool == .filter { makeFilterThumbnails() }
        if tool == .text { beginText() }
        if tool == .watermark, working?.watermark == nil {
            working?.watermark = request.config.watermark.map { config in
                var spec = config.spec
                spec.text = ""
                return spec
            } ?? WatermarkSpec(text: "")
        }
        if tool == .draw || tool == .privacy { selectedOverlayId = nil }
        requestRender()
    }

    /// 적용 단추.
    func applyTool() {
        guard let tool = activeTool else { return }
        events.toolApplied(tool.rawValue)
        if tool.isDraft, var working {
            // 빈 글자와 빈 워터마크는 넣지 않는다.
            working.overlays.removeAll { overlay in
                if case .text(let text, _) = overlay.content { return text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
                return false
            }
            if let watermark = working.watermark, !watermark.isValid { working.watermark = nil }
            history.commit(working)
            if tool == .watermark {
                // 워터마크는 모든 장에 같게 넣는다.
                for index in pages.indices where index != pageIndex {
                    var edit = pages[index].history.current
                    edit.watermark = working.watermark
                    pages[index].history.commit(edit)
                }
            }
        }
        closeTool()
    }

    func closeToolAfterDocument() { closeTool() }

    private func closeTool() {
        working = nil
        activeTool = nil
        toolEntry = nil
        draggingCrop = false
        requestRender()
    }

    /// 적용하지 않고 닫는다. 바로 반영되는 도구는 연 뒤 바꾼 것을 되돌린다.
    func discardTool() {
        guard let tool = activeTool else { return }
        if !tool.isDraft, let entry = toolEntry {
            history.commit(entry)
        }
        closeTool()
    }

    func onBack() {
        guard activeTool != nil else { requestClose(); return }
        if toolHasChanges { showDraftDialog = true } else { closeTool() }
    }

    func requestClose() {
        if export != nil {
            cancelExport()
        } else if isDirty {
            showDiscardDialog = true
        } else {
            finish(.cancelled)
        }
    }

    func discardAndClose() {
        showDiscardDialog = false
        finish(.cancelled)
    }

    func undo() {
        guard canUndo else { return }
        selectedOverlayId = nil
        history.undo()
        filterThumbnails = [:]
        requestRender()
    }

    func redo() {
        guard canRedo else { return }
        history.redo()
        filterThumbnails = [:]
        requestRender()
    }

    func toggleChrome() {
        guard activeTool == nil, export == nil else { return }
        chromeHidden.toggle()
    }

    func showChrome() { chromeHidden = false }

    // MARK: - 자르기·회전

    func updateWorking(_ change: (inout PhotoEdit) -> Void) {
        var edit = working ?? history.current
        change(&edit)
        working = edit
        requestRender()
    }

    func setAspect(_ aspect: CropAspect) {
        // 자유 비율이 없으면 직접 입력도 없으므로 목록 밖 비율은 받지 않는다.
        guard cropConfig.allowsFree || cropConfig.aspects.contains(aspect) else { return }
        cropAspect = aspect
        let size = uprightSize.kotlin
        updateWorking { edit in
            edit.geometry = GeometryState(GeometryOperations.shared.withAspect(sourceSize: size, geometry: edit.geometry.kotlin, aspect: aspect.kotlin))
        }
    }

    func rotate(clockwise: Bool) {
        let size = uprightSize.kotlin
        // 자르기 도구의 고정 비율, 또는 자유 비율을 허용하지 않을 때 돌리기 전 비율을 유지한다.
        var keep: CropAspect?
        if activeTool == .crop, case .fixed = cropAspect { keep = cropAspect }
        if keep == nil, !cropConfig.allowsFree {
            keep = activeTool == .crop ? cropAspect : (cropConfig.aspects.first { matches($0, displayed.geometry, uprightSize) } ?? cropConfig.aspects.first)
        }
        updateWorking { edit in
            let ops = GeometryOperations.shared
            var geometry = clockwise ? ops.rotateClockwise(geometry: edit.geometry.kotlin) : ops.rotateCounterClockwise(geometry: edit.geometry.kotlin)
            if let keep { geometry = ops.withAspect(sourceSize: size, geometry: geometry, aspect: keep.kotlin) }
            edit.geometry = GeometryState(geometry)
        }
    }

    func flip(horizontal: Bool) {
        updateWorking { edit in
            let ops = GeometryOperations.shared
            edit.geometry = GeometryState(horizontal ? ops.flipHorizontal(geometry: edit.geometry.kotlin) : ops.flipVertical(geometry: edit.geometry.kotlin))
        }
    }

    func setStraighten(_ degrees: Double) {
        let start = straightenStart ?? displayed.geometry
        straightenStart = start
        let size = uprightSize.kotlin
        let minW = Double(cropConfig.minWidthPx), minH = Double(cropConfig.minHeightPx)
        updateWorking { edit in
            let next = GeometryOperations.shared.withStraighten(sourceSize: size, start: start.kotlin, degrees: degrees)
            // 기울이면 자르기가 줄어든다. 최소 크기보다 작아지는 각도에서는 멈춘다.
            let frame = GeometryFrame(sourceSize: size, geometry: next)
            if CropBoundsCalculator.shared.meetsSize(frame: frame, crop: next.crop, minWidthPx: minW, minHeightPx: minH) {
                edit.geometry = GeometryState(next)
            }
        }
    }

    func finishStraighten() { straightenStart = nil }

    func beginCropDrag(_ handle: CropHandle) {
        cropDragStart = (displayed.geometry.crop, handle)
        draggingCrop = true
    }

    /// - Parameters: dx, dy: 끌기 시작점부터 이동한 거리(자르기 전 이미지 기준 0...1).
    func dragCrop(dx: Double, dy: Double) {
        guard let start = cropDragStart else { return }
        let math = GeometryMath(source: uprightSize, geometry: displayed.geometry)
        let pixelAspect: KotlinDouble? = cropAspect == .free ? nil
            : KotlinDouble(double: CropBoundsCalculator.shared.resolvePixelAspect(frame: math.frame, aspect: cropAspect.kotlin))
        let rect = CropHandleDrag.shared.drag(frame: math.frame, start: start.rect.kotlin, handle: start.handle, dx: dx, dy: dy, pixelAspect: pixelAspect,
                                              minWidthPx: Double(cropConfig.minWidthPx), minHeightPx: Double(cropConfig.minHeightPx))
        updateWorking { $0.geometry.crop = NRect(rect) }
    }

    func endCropDrag() {
        cropDragStart = nil
        draggingCrop = false
    }

    // MARK: - 보정·필터

    /// 끄는 동안 부른다. 끝나면 `commitGesture()`.
    func setAdjustment(_ kind: AdjustKind, display: Double) {
        let value = kind.fromDisplay(display)
        updateWorking { $0.adjustments[kind] = value == 0 ? nil : value }
    }

    func setFilterIntensity(display: Double) {
        updateWorking { $0.filterIntensity = min(1, max(0, display / 100)) }
    }

    func commitGesture() {
        guard activeTool?.isDraft != true, let working else { return }
        history.commit(working)
        self.working = nil
        requestRender()
    }

    func selectFilter(_ id: String) {
        var edit = history.current
        if id == "original" {
            edit.filterId = id
            edit.filterIntensity = 0
        } else if edit.filterId != id {
            edit.filterId = id
            edit.filterIntensity = 1
        }
        history.commit(edit)
        requestRender()
    }

    /// 초기화 단추.
    func resetTool() {
        switch activeTool {
        case .crop:
            // 자유 비율을 허용하지 않으면 첫 비율로 되돌린다.
            let aspect = cropConfig.allowsFree ? CropAspect.free : (cropConfig.aspects.first ?? .free)
            cropAspect = aspect
            let size = uprightSize.kotlin
            updateWorking { edit in
                edit.geometry = GeometryState(GeometryOperations.shared.withAspect(sourceSize: size, geometry: edit.geometry.kotlin, aspect: aspect.kotlin))
            }
        case .rotate:
            let size = uprightSize.kotlin
            let aspect = cropConfig.allowsFree ? nil : cropConfig.aspects.first
            updateWorking { edit in
                edit.geometry = aspect.map { GeometryState(GeometryOperations.shared.withAspect(sourceSize: size, geometry: GeometryState().kotlin, aspect: $0.kotlin)) }
                    ?? GeometryState()
            }
        case .canvas:
            updateWorking { $0.canvas = nil }
        case .adjust:
            var edit = history.current
            edit.adjustments = [:]
            history.commit(edit)
            requestRender()
        case .filter:
            var edit = history.current
            edit.filterId = "original"
            edit.filterIntensity = 0
            history.commit(edit)
            requestRender()
        default:
            break
        }
    }

    // MARK: - 저장

    func save() {
        guard phase == .ready, export == nil, !pages.isEmpty else { return }
        if let tool = activeTool {
            if tool.isDraft { applyTool() } else if working != nil { showNotice("apply_first"); return } else { closeTool() }
        }
        // 고정 워터마크는 편집 내용과 관계없이 다시 넣는다.
        let lockedMark = request.config.watermark.flatMap { $0.locked ? $0.spec : nil }
        let items = pages.map { page in
            var edit = page.history.current
            if let lockedMark { edit.watermark = lockedMark }
            return (page.source, edit)
        }
        let config = request.export, target = request.output
        let project = makeProject(items.map(\.1))
        export = .running(nil, nil)
        exportTask = Task.detached(priority: .userInitiated) {
            let report: @Sendable (ExportStage, Double?) -> Void = { stage, fraction in
                Task { @MainActor in if case .running = self.export { self.export = .running(stage, fraction) } }
            }
            do {
                let outputs: [EditedMedia]
                if config.format == .pdf {
                    outputs = try PdfExporter.export(pages: items, config: config) { report($0, $1) }
                } else if items.count > 1 {
                    outputs = try ImageExporter.exportAll(pages: items, config: config) { report($0, $1) }
                } else {
                    outputs = [try ImageExporter.export(source: items[0].0, edit: items[0].1, config: config) { report($0, nil) }]
                }
                var final = try await OutputDelivery.deliver(outputs, to: target)
                final[0].project = project
                let results = final
                await MainActor.run { self.finish(.success(output: results[0], outputs: results)) }
            } catch is CancellationError {
                await MainActor.run { self.export = nil }
            } catch let error as EditorError {
                await MainActor.run { self.export = Task.isCancelled ? nil : .failed(error) }
            } catch {
                await MainActor.run { self.export = .failed(.logged(.unknown, "export: \(error)")) }
            }
        }
    }

    func cancelExport() {
        guard case .running = export else { return }
        export = .cancelling
        exportTask?.cancel()
    }

    func dismissExportError() { export = nil }

    func retryExport() {
        export = nil
        save()
    }

    // MARK: - 도구 한도

    /// 텍스트·스티커·도형 수가 호스트 한도에 닿았으면 `true`.
    func overlayLimitReached(_ edit: PhotoEdit) -> Bool {
        request.config.toolOptions.maxOverlayCount.map { edit.overlays.count >= $0 } ?? false
    }

    func showOverlayLimit() { showNotice("overlay_limit", argument: request.config.toolOptions.maxOverlayCount) }

    /// 호스트 색 견본. 없으면 `nil`.
    var swatches: [UInt32]? { request.config.toolOptions.opaqueSwatches }

    // MARK: - 자동 보정

    nonisolated static let autoSamplePx = 256

    /// 보정 전 결과(자르기·배경 제거 반영)의 밝기 분포로 노출·대비·밝은/어두운 영역·채도·색온도·색조를 정해 실행 취소 한 단계로 넣는다.
    func autoAdjust() {
        guard activeTool == .adjust, working == nil, export == nil, let preview, let source else { return }
        let current = history.current
        var plain = current
        plain.adjustments = [:]; plain.filterId = "original"; plain.filterIntensity = 0
        plain.privacyMasks = []; plain.overlays = []; plain.drawing = []; plain.watermark = nil; plain.canvas = nil
        let upright = source.uprightSize
        Task.detached(priority: .userInitiated) {
            guard let values = Self.autoValues(preview: preview, upright: upright, plain: plain, base: current) else { return }
            await MainActor.run {
                guard self.activeTool == .adjust, self.working == nil, self.history.current == current else { return }
                var edit = current
                edit.adjustments = values
                guard !edit.sameColor(as: current) else { return }
                self.history.commit(edit)
                self.requestRender()
            }
        }
    }

    nonisolated static func autoValues(preview: UprightImage, upright: PixelSizeValue, plain: PhotoEdit, base: PhotoEdit) -> [AdjustKind: Double]? {
        let math = GeometryMath(source: upright, geometry: plain.geometry)
        guard let output = try? math.outputSize(crop: plain.geometry.crop, maxPixels: Int(Int32.max), maxWidth: autoSamplePx, maxHeight: autoSamplePx),
              let image = try? PhotoRenderer.render(image: preview, uprightSize: upright, edit: plain, crop: plain.geometry.crop, output: output,
                                                     background: nil, includeCanvasEffects: false) else { return nil }
        return autoValues(image, base: base)
    }

    /// [image] 픽셀로 core 자동 보정 값을 구한다. [base]의 나머지 보정은 그대로 둔다.
    nonisolated static func autoValues(_ image: CGImage, base: PhotoEdit) -> [AdjustKind: Double]? {
        let w = image.width, h = image.height
        guard w > 0, h > 0, let context = BitmapContext.make(width: w, height: h) else { return nil }
        context.draw(image, in: CGRect(x: 0, y: 0, width: w, height: h))
        guard let data = context.data else { return nil }
        let bytes = data.bindMemory(to: UInt8.self, capacity: context.bytesPerRow * h)
        let row = context.bytesPerRow
        let pixels = KotlinIntArray(size: Int32(w * h))
        for y in 0..<h {
            for x in 0..<w {
                let o = y * row + x * 4
                let argb = UInt32(bytes[o + 3]) << 24 | UInt32(bytes[o]) << 16 | UInt32(bytes[o + 1]) << 8 | UInt32(bytes[o + 2])
                pixels.set(index: Int32(y * w + x), value: Int32(bitPattern: argb))
            }
        }
        let result = AutoEnhance.shared.adjustments(argb: pixels, base: base.kotlinAdjustments)
        var values: [AdjustKind: Double] = [:]
        for kind in AdjustKind.allCases {
            let value = result.get(kind: kind.kotlin)
            if value != 0 { values[kind] = value }
        }
        return values
    }

    // MARK: - 끝내기

    func showNotice(_ key: String, argument: Int? = nil) {
        notice = key
        noticeArgument = argument
        noticeTask?.cancel()
        noticeTask = Task { @MainActor in
            try? await Task.sleep(nanoseconds: 3_000_000_000)
            if !Task.isCancelled { self.notice = nil }
        }
    }

    func finish(_ result: FrameKitResult) {
        guard !delivered else { return }
        delivered = true
        session?.discard()
        events.finished(result, dirty: isDirty)
        onExternalFinish?(result)
        renderTask?.cancel()
        exportTask?.cancel()
        pages.forEach { $0.source.close() }
        onFinish(result)
    }

    /// 화면이 결과 없이 사라질 때(호스트가 직접 닫는 등) 부른다.
    func dismissedWithoutResult() {
        finish(.cancelled)
    }
}

// MARK: - 호스트 닫기

extension EditorModel: HostCloseTarget {
    /// 저장·대화상자·여는 중이 아니면 닫기를 시작할 수 있다. 시트가 떠 있으면 `false`.
    var hostCanDismiss: Bool {
        guard !hostCloseBlocked, !showAddPicker, !discardAfterSheet else { return false }
        return phase != .loading
    }

    /// SDK 시트가 떠 있다.
    var hostSheetOpen: Bool { showAddPicker }

    /// 저장 중이거나 확인 대화상자가 떠 있다. 이때는 호스트 닫기를 받지 않는다.
    var hostCloseBlocked: Bool { delivered || export != nil || showDiscardDialog || showDraftDialog }

    /// 닫기 단추와 같다. 도구가 열려 있으면 적용 전 내용도 바꾼 것으로 보고 버리기 확인을 띄운다(버리면 적용하지 않고 끝난다).
    func hostRequestClose() {
        guard !hostCloseBlocked, !discardAfterSheet else { return }
        switch phase {
        case .loading: return
        case .awaitingSource: finish(.cancelled)
        case .failed(let error): finish(.failure(error))
        case .ready:
            let sheetOpen = showAddPicker
            showAddPicker = false
            guard isDirty else { finish(.cancelled); return }
            // 시트가 내려가기 전에 대화상자를 띄우면 보이지 않으므로 기다린다.
            if sheetOpen { discardAfterSheet = true } else { showDiscardDialog = true }
        }
    }

    /// 화면의 시트가 내려갔다.
    func sheetDismissed() {
        guard discardAfterSheet else { return }
        discardAfterSheet = false
        if !delivered && export == nil { showDiscardDialog = true }
    }
}
