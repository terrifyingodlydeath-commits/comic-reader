import SwiftUI

@main
struct FoldComicApp: App {
    @StateObject private var store = ComicStore()

    var body: some Scene {
        WindowGroup {
            RootContentView()
                .environmentObject(store)
                .preferredColorScheme(.dark)
                .tint(store.accentColor)
        }
    }
}

struct RootContentView: View {
    @EnvironmentObject private var store: ComicStore

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            if let comic = store.activeComic {
                ReaderView(comic: comic)
                    .transition(.opacity)
            } else {
                LibraryView()
                    .transition(.opacity)
            }
        }
        .animation(.easeInOut(duration: 0.2), value: store.activeComic?.id)
    }
}
