import SwiftUI
import UniformTypeIdentifiers

struct LibraryView: View {
    @EnvironmentObject private var store: ComicStore
    @State private var showImporter = false
    @State private var searchOpen = false
    @State private var savedShowBookmarks = true
    @State private var confirmResetStats = false

    private let supportedTypes: [UTType] = [
        UTType(filenameExtension: "cbz") ?? .zip,
        .zip,
        .pdf,
        .jpeg,
        .png,
        .webP,
    ]

    var body: some View {
        TabView {
            libraryTab
                .tabItem { Label("Library", systemImage: "books.vertical.fill") }

            savedTab
                .tabItem { Label("Saved", systemImage: "bookmark.fill") }

            statsTab
                .tabItem { Label("Stats", systemImage: "chart.bar.fill") }
        }
        .background(FoldTheme.oledBg.ignoresSafeArea())
        .fileImporter(
            isPresented: $showImporter,
            allowedContentTypes: supportedTypes,
            allowsMultipleSelection: true
        ) { result in
            switch result {
            case .success(let urls):
                store.importFiles(urls: urls)
            case .failure(let error):
                store.errorMessage = error.localizedDescription
            }
        }
    }

    // MARK: - Library Tab

    private var libraryTab: some View {
        NavigationStack {
            VStack(spacing: 0) {
                if let err = store.errorMessage {
                    HStack {
                        Text(err)
                            .font(.caption)
                            .foregroundColor(Color(red: 1, green: 0.71, blue: 0.67))
                        Spacer()
                        Button { store.errorMessage = nil } label: {
                            Image(systemName: "xmark")
                                .font(.caption)
                                .foregroundColor(.white.opacity(0.7))
                        }
                    }
                    .padding(12)
                    .background(Color(red: 0.23, green: 0.09, blue: 0.09))
                    .clipShape(RoundedRectangle(cornerRadius: 12))
                    .padding(.horizontal)
                    .padding(.top, 6)
                }

                if searchOpen {
                    TextField("Search comics...", text: $store.searchQuery)
                        .textFieldStyle(.plain)
                        .padding(12)
                        .background(FoldTheme.surfaceElevated)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                        .overlay(RoundedRectangle(cornerRadius: 12).stroke(FoldTheme.surfaceBorder))
                        .padding(.horizontal)
                        .padding(.top, 8)
                }

                // Filter pills + sort
                HStack(spacing: 8) {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            filterPill(.all, label: "All")
                            filterPill(.reading, label: "Reading")
                            filterPill(.unread, label: "Unread")
                            filterPill(.done, label: "Done")
                        }
                    }
                    Button {
                        store.cycleSort()
                    } label: {
                        Text(sortLabel)
                            .font(.caption2.weight(.semibold))
                            .foregroundColor(FoldTheme.textDim)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 6)
                    }
                }
                .padding(.horizontal)
                .padding(.vertical, 10)

                if store.filteredHistory.isEmpty {
                    Spacer()
                    VStack(spacing: 6) {
                        Text(store.searchQuery.isEmpty ? "Your shelf is quiet" : "No matches found")
                            .font(.headline)
                            .foregroundColor(FoldTheme.textPrimary)
                        Text("Tap + to import .cbz, .zip, .pdf, or comic images.")
                            .font(.subheadline)
                            .foregroundColor(FoldTheme.textMuted)
                    }
                    Spacer()
                } else {
                    ScrollView {
                        LazyVStack(spacing: 12) {
                            ForEach(store.filteredHistory, id: \.id) { entry in
                                ComicCardView(
                                    entry: entry,
                                    coverImage: entry.id == store.sampleId ? store.sampleCover : nil,
                                    inReadLater: store.readLaterIds.contains(entry.id),
                                    onOpen: { store.openEntry(entry) },
                                    onToggleReadLater: { store.toggleReadLater(entry.id) },
                                    onToggleCoverOffset: { _ = store.toggleCoverOffset(entry.id) },
                                    onRemove: entry.id == store.sampleId ? nil : { store.removeComic(entry) }
                                )
                            }
                        }
                        .padding(.horizontal)
                        .padding(.bottom, 24)
                    }
                }
            }
            .background(FoldTheme.oledBg)
            .navigationTitle("FOLDCOMIC")
            .toolbar {
                ToolbarItemGroup(placement: .topBarTrailing) {
                    Button {
                        withAnimation { searchOpen.toggle() }
                        if !searchOpen { store.searchQuery = "" }
                    } label: {
                        Image(systemName: searchOpen ? "xmark" : "magnifyingglass")
                    }
                    Button { showImporter = true } label: {
                        Image(systemName: "plus.circle.fill")
                            .font(.title3)
                    }
                }
            }
        }
    }

    // MARK: - Saved Tab

    private var savedTab: some View {
        NavigationStack {
            VStack(spacing: 12) {
                Picker("Saved", selection: $savedShowBookmarks) {
                    Text("Bookmarks (\(store.bookmarks.count))").tag(true)
                    Text("Read Later (\(store.readLaterIds.count))").tag(false)
                }
                .pickerStyle(.segmented)
                .padding(.horizontal)
                .padding(.top, 8)

                if savedShowBookmarks {
                    if store.bookmarks.isEmpty {
                        Spacer()
                        Text("No bookmarks yet")
                            .font(.headline)
                            .foregroundColor(FoldTheme.textPrimary)
                        Text("Tap the bookmark icon while reading to save your spot.")
                            .font(.subheadline)
                            .foregroundColor(FoldTheme.textMuted)
                        Spacer()
                    } else {
                        List {
                            ForEach(Array(store.bookmarks.enumerated()), id: \.offset) { _, bm in
                                Button {
                                    if let match = store.allHistory.first(where: { $0.id == bm.comicId }) {
                                        store.openEntry(match, jumpPage: Int(bm.pageIndex))
                                    }
                                } label: {
                                    HStack(spacing: 12) {
                                        Image(systemName: "bookmark.fill")
                                            .foregroundColor(store.accentColor)
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(bm.comicTitle)
                                                .foregroundColor(FoldTheme.textPrimary)
                                                .fontWeight(.semibold)
                                                .lineLimit(1)
                                            let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
                                            Text("Page \(bm.pageIndex + 1) · \(ffiRelativeTime(nowMs: nowMs, tsMs: bm.createdAtMs))")
                                                .font(.caption)
                                                .foregroundColor(FoldTheme.textMuted)
                                        }
                                    }
                                }
                                .listRowBackground(FoldTheme.surface)
                            }
                        }
                        .scrollContentBackground(.hidden)
                    }
                } else {
                    let queue = store.allHistory.filter { store.readLaterIds.contains($0.id) }
                    if queue.isEmpty {
                        Spacer()
                        Text("Read Later queue is empty")
                            .font(.headline)
                            .foregroundColor(FoldTheme.textPrimary)
                        Spacer()
                    } else {
                        ScrollView {
                            LazyVStack(spacing: 12) {
                                ForEach(queue, id: \.id) { entry in
                                    ComicCardView(
                                        entry: entry,
                                        coverImage: entry.id == store.sampleId ? store.sampleCover : nil,
                                        inReadLater: true,
                                        onOpen: { store.openEntry(entry) },
                                        onToggleReadLater: { store.toggleReadLater(entry.id) },
                                        onToggleCoverOffset: { _ = store.toggleCoverOffset(entry.id) },
                                        onRemove: entry.id == store.sampleId ? nil : { store.removeComic(entry) }
                                    )
                                }
                            }
                            .padding(.horizontal)
                        }
                    }
                }
            }
            .background(FoldTheme.oledBg)
            .navigationTitle("Saved")
        }
    }

    // MARK: - Stats Tab

    private var statsTab: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 12) {
                    HStack(spacing: 12) {
                        statCard(title: "Streak", value: "\(store.stats.streakDays)d", icon: "flame.fill", tint: store.accentColor)
                        statCard(title: "Time Read", value: ffiFormatDuration(ms: store.stats.totalReadingMs), icon: "clock.fill", tint: .blue)
                    }
                    HStack(spacing: 12) {
                        statCard(title: "Pages Turned", value: "\(store.stats.pagesRead)", icon: "book.pages.fill", tint: FoldTheme.statusDone)
                        statCard(title: "Completed", value: "\(store.stats.completedCount)", icon: "checkmark.seal.fill", tint: .yellow)
                    }

                    VStack(alignment: .leading, spacing: 6) {
                        Text("Shared Rust Core")
                            .font(.subheadline.bold())
                            .foregroundColor(FoldTheme.textPrimary)
                        Text("Powered by foldcomic-core via UniFFI — identical page-curl physics, virtual spreads, CBZ decoder, and auto-crop across iOS, Android, and Desktop.")
                            .font(.caption)
                            .foregroundColor(FoldTheme.textMuted)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(16)
                    .background(FoldTheme.surface)
                    .clipShape(RoundedRectangle(cornerRadius: 16))
                    .overlay(RoundedRectangle(cornerRadius: 16).stroke(FoldTheme.surfaceBorder))

                    Button(role: .destructive) {
                        confirmResetStats = true
                    } label: {
                        Text("Reset reading stats")
                            .font(.subheadline.weight(.medium))
                            .padding(.top, 16)
                    }
                }
                .padding()
            }
            .background(FoldTheme.oledBg)
            .navigationTitle("Stats")
            .alert("Reset Stats?", isPresented: $confirmResetStats) {
                Button("Reset", role: .destructive) { store.resetStats() }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("Clears your streak, reading time, and pages turned.")
            }
        }
    }

    private func filterPill(_ mode: FfiLibraryFilter, label: String) -> some View {
        let selected = store.filter == mode
        return Button {
            store.filter = mode
        } label: {
            Text(label)
                .font(.caption.weight(selected ? .bold : .medium))
                .foregroundColor(selected ? Color(red: 10 / 255, green: 10 / 255, blue: 12 / 255) : FoldTheme.textMuted)
                .padding(.horizontal, 14)
                .padding(.vertical, 7)
                .background(selected ? store.accentColor : FoldTheme.surfaceElevated)
                .clipShape(Capsule())
        }
    }

    private var sortLabel: String {
        switch store.sort {
        case .recent: return "Recent"
        case .title: return "A–Z"
        case .progress: return "Progress"
        }
    }

    private func statCard(title: String, value: String, icon: String, tint: Color) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Image(systemName: icon)
                .font(.title3)
                .foregroundColor(tint)
            Text(value)
                .font(.title.bold())
                .foregroundColor(FoldTheme.textPrimary)
            Text(title)
                .font(.caption)
                .foregroundColor(FoldTheme.textMuted)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(16)
        .background(FoldTheme.surface)
        .clipShape(RoundedRectangle(cornerRadius: 16))
        .overlay(RoundedRectangle(cornerRadius: 16).stroke(FoldTheme.surfaceBorder))
    }
}

private struct ComicCardView: View {
    let entry: FfiHistoryEntry
    let coverImage: CGImage?
    let inReadLater: Bool
    let onOpen: () -> Void
    let onToggleReadLater: () -> Void
    let onToggleCoverOffset: () -> Void
    let onRemove: (() -> Void)?

    var body: some View {
        let itemAccent = entry.accent.swiftUIColor
        let statusColor: Color = switch entry.status {
        case .done: FoldTheme.statusDone
        case .reading: itemAccent
        case .unread: FoldTheme.textDim
        }
        let statusText = switch entry.status {
        case .done: "Done"
        case .reading: "Reading"
        case .unread: "Unread"
        }

        Button(action: onOpen) {
            HStack(spacing: 14) {
                ZStack {
                    LinearGradient(
                        colors: [itemAccent.opacity(0.85), Color(red: 21 / 255, green: 23 / 255, blue: 34 / 255)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                    if let cg = coverImage {
                        Image(decorative: cg, scale: 1.0)
                            .resizable()
                            .scaledToFill()
                    } else {
                        Image(systemName: "book.closed.fill")
                            .font(.title2)
                            .foregroundColor(.white.opacity(0.88))
                    }
                }
                .frame(width: 62, height: 92)
                .clipShape(RoundedRectangle(cornerRadius: 10))

                VStack(alignment: .leading, spacing: 5) {
                    HStack(spacing: 6) {
                        Circle()
                            .fill(statusColor)
                            .frame(width: 7, height: 7)
                        Text("\(statusText) · \(entry.pageCount)p")
                            .font(.caption2.weight(.medium))
                            .foregroundColor(FoldTheme.textMuted)
                        if inReadLater {
                            Image(systemName: "clock.fill")
                                .font(.caption2)
                                .foregroundColor(itemAccent)
                        }
                    }

                    Text(entry.title)
                        .font(.subheadline.bold())
                        .foregroundColor(FoldTheme.textPrimary)
                        .lineLimit(2)
                        .multilineTextAlignment(.leading)

                    ProgressView(value: Double(min(max(entry.progress, 0), 1)))
                        .tint(statusColor)
                        .padding(.top, 2)

                    let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
                    Text(entry.openedOnce ? "Page \(entry.lastPage + 1) / \(entry.pageCount) · \(ffiRelativeTime(nowMs: nowMs, tsMs: entry.lastReadAtMs))" : "Ready to read")
                        .font(.caption2)
                        .foregroundColor(FoldTheme.textDim)
                }

                Spacer()

                Menu {
                    Button(inReadLater ? "Remove from Read Later" : "Add to Read Later", action: onToggleReadLater)
                    Button("Dual cover offset (+1): \(entry.coverOffset ? "ON" : "OFF")", action: onToggleCoverOffset)
                    if let onRemove {
                        Divider()
                        Button("Remove from library", role: .destructive, action: onRemove)
                    }
                } label: {
                    Image(systemName: "ellipsis")
                        .foregroundColor(FoldTheme.textMuted)
                        .padding(8)
                }
            }
            .padding(12)
            .background(FoldTheme.surface)
            .clipShape(RoundedRectangle(cornerRadius: 16))
            .overlay(RoundedRectangle(cornerRadius: 16).stroke(FoldTheme.surfaceBorder))
        }
        .buttonStyle(.plain)
    }
}
