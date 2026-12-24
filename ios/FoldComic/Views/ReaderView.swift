import SwiftUI
import UIKit

struct ReaderView: View {
    @EnvironmentObject private var store: ComicStore
    let comic: OpenedComic

    @State private var slotIndex = 0
    @State private var lastPageIndex = 0
    @State private var coverOffset = false
    @State private var showChrome = true
    @State private var showSettings = false
    @State private var showJumpAlert = false
    @State private var jumpText = ""
    @State private var isBookmarked = false
    @State private var pageAssets: [Int: PageRenderAsset] = [:]
    @State private var sessionStart = Date()

    var body: some View {
        GeometryReader { geo in
            let isWebtoon = store.viewMode == .webtoon
            let effectiveDual = ffiResolveEffectiveDual(
                viewMode: store.viewMode,
                viewportW: Float(geo.size.width),
                viewportH: Float(geo.size.height)
            )
            let slots = ffiBuildVirtualSlots(
                pages: comic.pages,
                isDual: effectiveDual,
                isWebtoon: isWebtoon,
                direction: store.direction,
                coverOffset: coverOffset
            )
            let currentSlot = slots.indices.contains(slotIndex) ? slots[slotIndex] : nil
            let primaryPage = Int(currentSlot?.primaryPageIndex ?? UInt32(lastPageIndex))

            ZStack {
                Color.black.ignoresSafeArea()

                if isWebtoon {
                    WebtoonReaderView(
                        pageCount: comic.pageCount,
                        settings: store.settings,
                        pageAssets: pageAssets,
                        onAppearPage: { idx in
                            lastPageIndex = idx
                            prefetchRange(start: max(idx - 1, 0), end: min(idx + 3, comic.pageCount - 1), dual: false)
                        },
                        onCenterTap: { withAnimation(.easeInOut(duration: 0.18)) { showChrome.toggle() } }
                    )
                } else {
                    CurlReaderView(
                        comic: comic,
                        slots: slots,
                        slotIndex: $slotIndex,
                        isDual: effectiveDual,
                        direction: store.direction,
                        settings: store.settings,
                        paperTexture: store.paperTexture,
                        pageAssets: pageAssets,
                        onCommitSlot: { dest in
                            slotIndex = min(max(dest, 0), max(slots.count - 1, 0))
                        },
                        onCenterTap: { withAnimation(.easeInOut(duration: 0.18)) { showChrome.toggle() } },
                        onHapticTick: { store.audioHaptics.hapticTick(light: $0) },
                        onPlayRustle: { store.audioHaptics.playPaperRustle() }
                    )
                }

                // Top & bottom glass HUD overlays
                if showChrome {
                    VStack {
                        topBar(slotLabel: isWebtoon ? "Webtoon · \(lastPageIndex + 1) / \(comic.pageCount)" : (currentSlot?.label ?? "\(primaryPage + 1) / \(comic.pageCount)"), primaryPage: primaryPage)
                        Spacer()
                        bottomBar(slots: slots, primaryPage: primaryPage, effectiveDual: effectiveDual)
                    }
                    .transition(.opacity)
                }
            }
            .statusBarHidden(!showChrome)
            .onAppear {
                sessionStart = Date()
                coverOffset = store.activeCoverOffset
                lastPageIndex = store.activeInitialPage
                slotIndex = Int(ffiFindSlotForPage(slots: slots, pageIndex: UInt32(max(lastPageIndex, 0))))
                isBookmarked = store.stateStore.hasBookmark(comicId: comic.id, pageIndex: UInt32(primaryPage))
                UIApplication.shared.isIdleTimerDisabled = store.settings.keepAwake
                prefetchForSlot(slots: slots, idx: slotIndex, dual: effectiveDual)
            }
            .onDisappear {
                UIApplication.shared.isIdleTimerDisabled = false
            }
            .onChange(of: slotIndex) { newIdx in
                let p = Int(slots.indices.contains(newIdx) ? slots[newIdx].primaryPageIndex : UInt32(lastPageIndex))
                lastPageIndex = p
                isBookmarked = store.stateStore.hasBookmark(comicId: comic.id, pageIndex: UInt32(p))
                store.stateStore.recordPageProgress(comicId: comic.id, pageIndex: UInt32(p), direction: store.direction)
                store.save()
                prefetchForSlot(slots: slots, idx: newIdx, dual: effectiveDual)
            }
            .onChange(of: store.settings.keepAwake) { keepAwake in
                UIApplication.shared.isIdleTimerDisabled = keepAwake
            }
            .onChange(of: store.settings.contrastBoost) { _ in
                pageAssets.removeAll()
                prefetchForSlot(slots: slots, idx: slotIndex, dual: effectiveDual)
            }
            .onChange(of: store.settings.autoCrop) { _ in
                pageAssets.removeAll()
                prefetchForSlot(slots: slots, idx: slotIndex, dual: effectiveDual)
            }
            .sheet(isPresented: $showSettings) {
                ReaderSettingsSheet()
            }
            .alert("Jump to Page", isPresented: $showJumpAlert) {
                TextField("1 – \(comic.pageCount)", text: $jumpText)
                    .keyboardType(.numberPad)
                Button("Go") {
                    let target = min(max((Int(jumpText) ?? 1), 1), comic.pageCount) - 1
                    slotIndex = Int(ffiFindSlotForPage(slots: slots, pageIndex: UInt32(target)))
                }
                Button("Cancel", role: .cancel) {}
            }
        }
    }

    private func topBar(slotLabel: String, primaryPage: Int) -> some View {
        HStack(spacing: 10) {
            Button {
                let elapsedMs = UInt64(max(Date().timeIntervalSince(sessionStart) * 1000, 0))
                store.closeReader(durationMs: elapsedMs)
            } label: {
                Image(systemName: "chevron.left")
                    .font(.headline)
                    .padding(10)
            }

            VStack(alignment: .leading, spacing: 1) {
                Text(comic.title)
                    .font(.subheadline.bold())
                    .foregroundColor(FoldTheme.textPrimary)
                    .lineLimit(1)
                Text(slotLabel)
                    .font(.caption2.weight(.medium))
                    .foregroundColor(store.accentColor)
            }

            Spacer()

            Button {
                let next: FfiViewMode = switch store.viewMode {
                case .auto: .dual
                case .dual: .single
                case .single: .webtoon
                case .webtoon: .auto
                }
                store.setViewMode(next)
            } label: {
                Image(systemName: viewModeIcon)
                    .padding(8)
            }

            Button {
                let added = store.stateStore.toggleBookmark(
                    comicId: comic.id,
                    comicTitle: comic.title,
                    pageIndex: UInt32(primaryPage)
                )
                store.save()
                isBookmarked = added
                if store.settings.haptics { store.audioHaptics.hapticTick(light: true) }
            } label: {
                Image(systemName: isBookmarked ? "bookmark.fill" : "bookmark")
                    .foregroundColor(isBookmarked ? store.accentColor : FoldTheme.textPrimary)
                    .padding(8)
            }

            Button { showSettings = true } label: {
                Image(systemName: "slider.horizontal.3")
                    .padding(8)
            }
        }
        .foregroundColor(FoldTheme.textPrimary)
        .padding(.horizontal, 8)
        .padding(.vertical, 6)
        .background(.ultraThinMaterial.opacity(0.92))
    }

    private func bottomBar(slots: [FfiSpreadSlot], primaryPage: Int, effectiveDual: Bool) -> some View {
        VStack(spacing: 8) {
            HStack {
                Button {
                    jumpText = "\(primaryPage + 1)"
                    showJumpAlert = true
                } label: {
                    Text(slots.indices.contains(slotIndex) ? slots[slotIndex].label : "\(primaryPage + 1) / \(comic.pageCount)")
                        .font(.caption.weight(.semibold))
                        .foregroundColor(FoldTheme.textPrimary)
                }

                Spacer()

                HStack(spacing: 6) {
                    miniPill(title: store.direction == .rtl ? "RTL" : "LTR", active: store.direction == .rtl) {
                        store.setDirection(store.direction == .ltr ? .rtl : .ltr)
                    }
                    if effectiveDual {
                        miniPill(title: "+1 Cover", active: coverOffset) {
                            coverOffset = store.toggleCoverOffset(comic.id)
                        }
                    }
                    miniPill(title: viewModeLabel, active: false) {
                        showSettings = true
                    }
                }
            }

            if slots.count > 1 {
                Slider(
                    value: Binding(
                        get: { Double(slotIndex) },
                        set: { slotIndex = Int($0.rounded()) }
                    ),
                    in: 0...Double(slots.count - 1),
                    step: 1
                )
                .tint(store.accentColor)
            }
        }
        .padding(.horizontal, 18)
        .padding(.vertical, 12)
        .background(.ultraThinMaterial.opacity(0.92))
        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
        .padding(.horizontal, 10)
        .padding(.bottom, 6)
    }

    private func miniPill(title: String, active: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.caption2.weight(.semibold))
                .foregroundColor(active ? store.accentColor : FoldTheme.textMuted)
                .padding(.horizontal, 9)
                .padding(.vertical, 4)
                .background(active ? store.accentColor.opacity(0.2) : FoldTheme.surfaceElevated)
                .clipShape(RoundedRectangle(cornerRadius: 9))
                .overlay(RoundedRectangle(cornerRadius: 9).stroke(active ? store.accentColor : FoldTheme.surfaceBorder))
        }
    }

    private var viewModeIcon: String {
        switch store.viewMode {
        case .auto: return "rectangle.split.2x1"
        case .dual: return "book.fill"
        case .single: return "doc.fill"
        case .webtoon: return "rectangle.grid.1x2"
        }
    }

    private var viewModeLabel: String {
        switch store.viewMode {
        case .auto: return "Auto"
        case .dual: return "Dual"
        case .single: return "Single"
        case .webtoon: return "Webtoon"
        }
    }

    private func prefetchForSlot(slots: [FfiSpreadSlot], idx: Int, dual: Bool) {
        var indices = Set<Int>()
        for offset in -1...2 {
            let i = idx + offset
            guard slots.indices.contains(i) else { continue }
            if let l = slots[i].left { indices.insert(Int(l.pageIndex)) }
            if let r = slots[i].right { indices.insert(Int(r.pageIndex)) }
        }
        let targetW: UInt32 = dual ? 960 : 1200
        Task {
            for pageIdx in indices where pageAssets[pageIdx] == nil {
                if let asset = await store.loadPageIfNeeded(comic: comic, index: pageIdx, targetW: targetW) {
                    pageAssets[pageIdx] = asset
                }
            }
        }
    }

    private func prefetchRange(start: Int, end: Int, dual: Bool) {
        let targetW: UInt32 = dual ? 960 : 1200
        Task {
            for pageIdx in start...end where pageAssets[pageIdx] == nil {
                if let asset = await store.loadPageIfNeeded(comic: comic, index: pageIdx, targetW: targetW) {
                    pageAssets[pageIdx] = asset
                }
            }
        }
    }
}

private struct ReaderSettingsSheet: View {
    @EnvironmentObject private var store: ComicStore
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                Section("Display") {
                    sliderRow("Brightness", value: binding(\.brightness), range: 30...100, suffix: "%")
                    sliderRow("Warmth", value: binding(\.warmth), range: 0...100, suffix: "%")
                    sliderRow("Gutter Shadow", value: binding(\.gutterShadow), range: 0...100, suffix: "%")
                    Toggle("OLED Contrast Boost", isOn: binding(\.contrastBoost))
                    Toggle("Auto-Crop White Margins", isOn: binding(\.autoCrop))
                    Toggle("Paper Grain Texture", isOn: binding(\.paperTexture))
                }
                Section("Controls & Feedback") {
                    Toggle("Paper Rustle Sound", isOn: binding(\.soundEnabled))
                    Toggle("Edge-Tap Page Turn", isOn: binding(\.edgeTapTurn))
                    Toggle("Haptic Feedback", isOn: binding(\.haptics))
                    Toggle("Keep Screen Awake", isOn: binding(\.keepAwake))
                }
            }
            .scrollContentBackground(.hidden)
            .background(FoldTheme.oledBg)
            .navigationTitle("Reader Settings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
        .presentationDetents([.medium, .large])
    }

    private func binding<T>(_ keyPath: WritableKeyPath<FfiReaderSettings, T>) -> Binding<T> {
        Binding(
            get: { store.settings[keyPath: keyPath] },
            set: { newValue in
                var copy = store.settings
                copy[keyPath: keyPath] = newValue
                store.updateSettings(copy)
            }
        )
    }

    private func sliderRow(_ title: String, value: Binding<Float>, range: ClosedRange<Float>, suffix: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text(title)
                Spacer()
                Text("\(Int(value.wrappedValue.rounded()))\(suffix)")
                    .foregroundColor(store.accentColor)
                    .font(.caption.weight(.semibold))
            }
            Slider(
                value: Binding(
                    get: { Double(value.wrappedValue) },
                    set: { value.wrappedValue = Float($0) }
                ),
                in: Double(range.lowerBound)...Double(range.upperBound)
            )
            .tint(store.accentColor)
        }
    }
}
