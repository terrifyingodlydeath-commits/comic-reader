import CoreGraphics
import Foundation
import PDFKit
import SwiftUI

/// Observable store coordinating the shared Rust core (FoldStateStore + FoldComicArchive)
/// and native iOS PDFKit rendering + security-scoped file imports.
@MainActor
final class ComicStore: ObservableObject {
    let stateStore: FoldStateStore
    let audioHaptics = AudioHaptics()

    @Published var allHistory: [FfiHistoryEntry] = []
    @Published var filteredHistory: [FfiHistoryEntry] = []
    @Published var bookmarks: [FfiBookmark] = []
    @Published var readLaterIds: Set<String> = []
    @Published var stats = FfiReadingStats(
        totalReadingMs: 0,
        pagesRead: 0,
        lastActiveDate: nil,
        streakDays: 0,
        completedCount: 0
    )
    @Published var settings: FfiReaderSettings
    @Published var viewMode: FfiViewMode
    @Published var direction: FfiReadingDirection

    @Published var filter: FfiLibraryFilter = .all { didSet { refresh() } }
    @Published var sort: FfiSortMode = .recent { didSet { refresh() } }
    @Published var searchQuery: String = "" { didSet { refresh() } }

    @Published var activeComic: OpenedComic?
    @Published var activeInitialPage: Int = 0
    @Published var activeCoverOffset: Bool = false
    @Published var sampleCover: CGImage?
    @Published var paperTexture: CGImage?
    @Published var errorMessage: String?

    let sampleId: String
    private let comicsDir: URL
    private var pageCache: [String: PageRenderAsset] = [:]
    private var cacheOrder: [String] = []
    private let maxCachedPages = 24

    var accentColor: Color {
        activeComic?.accent.swiftUIColor ?? FoldTheme.defaultAccent
    }

    init() {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first!
        let statePath = docs.appendingPathComponent("foldcomic_state.json").path
        self.stateStore = FoldStateStore.load(path: statePath)
        self.comicsDir = docs.appendingPathComponent("comics", isDirectory: true)
        try? FileManager.default.createDirectory(at: comicsDir, withIntermediateDirectories: true)

        self.sampleId = ffiSampleId()
        self.settings = stateStore.getSettings()
        self.viewMode = stateStore.getViewMode()
        self.direction = stateStore.getDirection()

        audioHaptics.prewarm()
        refresh()
        loadSampleCover()
    }

    func refresh() {
        allHistory = stateStore.filteredHistory(filter: .all, query: "", sort: .recent)
        filteredHistory = stateStore.filteredHistory(filter: filter, query: searchQuery, sort: sort)
        bookmarks = stateStore.getBookmarks()
        readLaterIds = Set(stateStore.getReadLaterIds())
        stats = stateStore.getStats()
        settings = stateStore.getSettings()
        viewMode = stateStore.getViewMode()
        direction = stateStore.getDirection()
    }

    func save() {
        try? stateStore.save()
    }

    func cycleSort() {
        switch sort {
        case .recent: sort = .title
        case .title: sort = .progress
        case .progress: sort = .recent
        }
    }

    func updateSettings(_ next: FfiReaderSettings) {
        let contrastChanged = next.contrastBoost != settings.contrastBoost
        let cropChanged = next.autoCrop != settings.autoCrop
        settings = next
        stateStore.updateSettings(settings: next)
        save()
        if contrastChanged || cropChanged {
            pageCache.removeAll()
            cacheOrder.removeAll()
        }
        if next.paperTexture && paperTexture == nil {
            Task.detached(priority: .utility) { [weak self] in
                let tex = ffiGeneratePaperTexture(size: 128).toCGImage()
                await MainActor.run {
                    self?.paperTexture = tex
                }
            }
        }
    }

    func setViewMode(_ mode: FfiViewMode) {
        viewMode = mode
        stateStore.setViewMode(mode: mode)
        save()
    }

    func setDirection(_ dir: FfiReadingDirection) {
        direction = dir
        stateStore.setDirection(dir: dir)
        save()
    }

    func openEntry(_ entry: FfiHistoryEntry, jumpPage: Int? = nil) {
        errorMessage = nil
        if entry.id == sampleId || entry.sourcePath == nil {
            Task.detached(priority: .userInitiated) { [weak self] in
                let archive = FoldComicArchive.openSample(targetW: 960)
                let opened = OpenedComic(rustArchive: archive)
                await MainActor.run {
                    self?.activeInitialPage = jumpPage ?? Int(entry.lastPage)
                    self?.activeCoverOffset = entry.coverOffset
                    self?.pageCache.removeAll()
                    self?.cacheOrder.removeAll()
                    self?.activeComic = opened
                }
            }
            return
        }

        guard let path = entry.sourcePath else { return }
        let url = URL(fileURLWithPath: path)
        guard FileManager.default.fileExists(atPath: url.path) else {
            errorMessage = "Comic file was moved or removed."
            return
        }

        Task.detached(priority: .userInitiated) { [weak self] in
            do {
                let opened: OpenedComic
                if url.pathExtension.lowercased() == "pdf" {
                    guard let doc = PDFDocument(url: url) else {
                        throw NSError(domain: "FoldComic", code: 1, userInfo: [NSLocalizedDescriptionKey: "Could not open PDF document."])
                    }
                    opened = OpenedComic(pdfDocument: doc, id: entry.id, title: entry.title, sourcePath: url.path)
                } else {
                    let archive = try FoldComicArchive.openPath(path: url.path)
                    opened = OpenedComic(rustArchive: archive)
                }
                await MainActor.run {
                    self?.activeInitialPage = jumpPage ?? Int(entry.lastPage)
                    self?.activeCoverOffset = entry.coverOffset
                    self?.pageCache.removeAll()
                    self?.cacheOrder.removeAll()
                    self?.activeComic = opened
                }
            } catch {
                await MainActor.run {
                    self?.errorMessage = error.localizedDescription
                }
            }
        }
    }

    func importFiles(urls: [URL]) {
        guard !urls.isEmpty else { return }
        errorMessage = nil

        Task.detached(priority: .userInitiated) { [weak self] in
            guard let self else { return }
            do {
                let fm = FileManager.default
                let stamp = Int64(Date().timeIntervalSince1970 * 1000)

                if urls.count == 1 {
                    let src = urls[0]
                    let scoped = src.startAccessingSecurityScopedResource()
                    defer { if scoped { src.stopAccessingSecurityScopedResource() } }

                    let ext = src.pathExtension.lowercased()
                    let base = src.deletingPathExtension().lastPathComponent
                    let safe = Self.sanitize(base)
                    let dest = self.comicsDir.appendingPathComponent("\(safe)_\(stamp).\(ext)")
                    try fm.copyItem(at: src, to: dest)

                    let opened: OpenedComic
                    if ext == "pdf" {
                        guard let doc = PDFDocument(url: dest) else {
                            throw NSError(domain: "FoldComic", code: 1, userInfo: [NSLocalizedDescriptionKey: "Unable to parse PDF."])
                        }
                        opened = OpenedComic(pdfDocument: doc, id: "pdf:\(dest.path)", title: base, sourcePath: dest.path)
                    } else {
                        let archive = try FoldComicArchive.openPath(path: dest.path)
                        opened = OpenedComic(rustArchive: archive)
                    }
                    await self.finishImport(opened)
                } else {
                    let dir = self.comicsDir.appendingPathComponent("images_\(stamp)", isDirectory: true)
                    try fm.createDirectory(at: dir, withIntermediateDirectories: true)
                    var copied: [String] = []
                    var firstTitle = "Imported Images"
                    for (idx, src) in urls.enumerated() {
                        let scoped = src.startAccessingSecurityScopedResource()
                        defer { if scoped { src.stopAccessingSecurityScopedResource() } }
                        if idx == 0 {
                            firstTitle = src.deletingPathExtension().lastPathComponent
                        }
                        let dest = dir.appendingPathComponent(Self.sanitize(src.lastPathComponent))
                        try fm.copyItem(at: src, to: dest)
                        copied.append(dest.path)
                    }
                    let archive = try FoldComicArchive.openImageFiles(paths: copied.sorted(), title: firstTitle)
                    await self.finishImport(OpenedComic(rustArchive: archive))
                }
            } catch {
                await MainActor.run {
                    self.errorMessage = error.localizedDescription
                }
            }
        }
    }

    private func finishImport(_ opened: OpenedComic) {
        stateStore.upsertComicEntry(
            id: opened.id,
            title: opened.title,
            format: opened.format,
            pageCount: UInt32(opened.pageCount),
            sourcePath: opened.sourcePath,
            accent: opened.accent,
            direction: direction,
            coverOffset: false
        )
        save()
        refresh()
        activeInitialPage = 0
        activeCoverOffset = false
        pageCache.removeAll()
        cacheOrder.removeAll()
        activeComic = opened
    }

    func toggleReadLater(_ comicId: String) {
        _ = stateStore.toggleReadLater(comicId: comicId)
        save()
        refresh()
    }

    func toggleCoverOffset(_ comicId: String) -> Bool {
        let next = stateStore.toggleCoverOffset(comicId: comicId)
        save()
        refresh()
        return next
    }

    func removeComic(_ entry: FfiHistoryEntry) {
        stateStore.removeHistoryEntry(comicId: entry.id)
        if let path = entry.sourcePath, path.hasPrefix(comicsDir.path) {
            try? FileManager.default.removeItem(atPath: path)
        }
        save()
        refresh()
    }

    func resetStats() {
        stateStore.resetStats()
        save()
        refresh()
    }

    func closeReader(durationMs: UInt64) {
        stateStore.addReadingDuration(durationMs: durationMs)
        save()
        activeComic = nil
        pageCache.removeAll()
        cacheOrder.removeAll()
        refresh()
    }

    func cachedPage(comicId: String, index: Int) -> PageRenderAsset? {
        let key = cacheKey(comicId: comicId, index: index)
        return pageCache[key]
    }

    func loadPageIfNeeded(comic: OpenedComic, index: Int, targetW: UInt32) async -> PageRenderAsset? {
        guard index >= 0 && index < comic.pageCount else { return nil }
        let key = cacheKey(comicId: comic.id, index: index)
        if let hit = pageCache[key] { return hit }

        let contrast = settings.contrastBoost
        let autoCrop = settings.autoCrop

        let decoded: PageRenderAsset? = await Task.detached(priority: .userInitiated) {
            switch comic.source {
            case .rust(let archive):
                guard let cg = archive.getPage(pageIndex: UInt32(index), targetW: targetW, contrastBoost: contrast)?.toCGImage() else {
                    return nil
                }
                let crop = autoCrop ? CropBounds(rect: archive.getCropBox(pageIndex: UInt32(index), targetW: 500)) : .full
                return PageRenderAsset(image: cg, crop: crop)
            case .pdf(let doc):
                guard let page = doc.page(at: index) else { return nil }
                let bounds = page.bounds(for: .mediaBox)
                let scale = CGFloat(targetW) / max(bounds.width, 1)
                let size = CGSize(width: CGFloat(targetW), height: max(bounds.height * scale, 1))
                let renderer = UIGraphicsImageRenderer(size: size)
                let uiImg = renderer.image { ctx in
                    UIColor.white.setFill()
                    ctx.fill(CGRect(origin: .zero, size: size))
                    ctx.cgContext.translateBy(x: 0, y: size.height)
                    ctx.cgContext.scaleBy(x: scale, y: -scale)
                    page.draw(with: .mediaBox, to: ctx.cgContext)
                }
                guard let cg = uiImg.cgImage else { return nil }
                return PageRenderAsset(image: cg, crop: .full)
            }
        }.value

        if let asset = decoded {
            pageCache[key] = asset
            cacheOrder.removeAll { $0 == key }
            cacheOrder.append(key)
            while cacheOrder.count > maxCachedPages {
                let oldest = cacheOrder.removeFirst()
                pageCache.removeValue(forKey: oldest)
            }
        }
        return decoded
    }

    private func cacheKey(comicId: String, index: Int) -> String {
        "\(comicId):\(index):\(settings.contrastBoost):\(settings.autoCrop)"
    }

    private func loadSampleCover() {
        Task.detached(priority: .utility) { [weak self] in
            let archive = FoldComicArchive.openSample(targetW: 360)
            let cg = archive.getPage(pageIndex: 0, targetW: 360, contrastBoost: false)?.toCGImage()
            await MainActor.run {
                self?.sampleCover = cg
            }
        }
    }

    nonisolated private static func sanitize(_ raw: String) -> String {
        let allowed = CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "._-"))
        let cleaned = raw.unicodeScalars.map { allowed.contains($0) ? Character($0) : "_" }
        let s = String(cleaned).trimmingCharacters(in: CharacterSet(charactersIn: "_"))
        return s.isEmpty ? "comic" : String(s.prefix(64))
    }
}
