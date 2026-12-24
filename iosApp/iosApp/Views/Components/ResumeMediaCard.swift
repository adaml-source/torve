import SwiftUI
import shared

extension ContinueWatchingEntry {
    var appleContinueIdentity: String { item.type.name + ":" + item.id }
}

/// A resume destination keeps the episode identity and useful progress visible together.
struct ResumeMediaCard: View {
    @StateObject private var localization = AppleMediaLocalization()
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    let title: String
    let subtitle: String
    let artwork: [String]
    let mediaID: String
    let mediaType: String
    var progress: Double = 0
    var remainingMinutes: Int? = nil
    var resuming = true
    var remainingEpisodes: Int = 0
    /// A rail sizes its cards from the screen; a grid sizes them from its columns.
    var fillsColumn = false
    let open: () -> Void
    private var shownTitle: String {
        localization.value(id: mediaID, type: mediaType, language: preferences.state.appLanguage.code)?.title.nonEmpty ?? title
    }

    var body: some View {
        Button(action: open) {
            VStack(alignment: .leading, spacing: 10) {
                Color.clear.aspectRatio(16 / 9, contentMode: .fit).overlay {
                    GeometryReader { geometry in
                        AppleMediaArtwork(candidates: artwork, mediaID: mediaID, mediaType: mediaType, landscape: true)
                            .frame(width: geometry.size.width, height: geometry.size.height).clipped()
                    }
                }
                .overlay(alignment: .bottom) {
                    if progress > 0 {
                        GeometryReader { geometry in
                            ZStack(alignment: .leading) {
                                Color.black.opacity(0.55)
                                SVColor.amber.frame(width: geometry.size.width * min(1, max(0, progress)))
                            }
                        }.frame(height: 4).accessibilityHidden(true)
                    }
                }
                .clipShape(RoundedRectangle(cornerRadius: 12))
                VStack(alignment: .leading, spacing: 4) {
                    Text(shownTitle).font(.subheadline.bold()).lineLimit(1).padding(.trailing, 40)
                    HStack(spacing: 4) {
                        if !subtitle.isEmpty { Text(subtitle) }
                        if !subtitle.isEmpty && (!resuming || remainingMinutes != nil) { Text(verbatim: "·") }
                        if !resuming { Text("Next episode") }
                        else if let remainingMinutes {
                            (Text(remainingMinutes, format: .number) + Text(verbatim: " ") + Text("min left"))
                        }
                    }.font(.caption).foregroundStyle(.secondary).lineLimit(1).minimumScaleFactor(0.8)
                }.frame(maxWidth: .infinity, alignment: .leading)
            }.contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .modifier(ResumeCardWidth(fillsColumn: fillsColumn))
        .accessibilityElement(children: .combine)
        .accessibilityHint("Open details and playback options")
        .task(id: AppleMediaLocalization.key(mediaID, mediaType, preferences.state.appLanguage.code)) {
            await localization.load(id: mediaID, type: mediaType, language: preferences.state.appLanguage.code)
        }
    }
}

private struct ResumeCardWidth: ViewModifier {
    let fillsColumn: Bool
    func body(content: Content) -> some View {
        if fillsColumn { content.frame(maxWidth: .infinity) }
        else { content.containerRelativeFrame(.horizontal) { available, _ in min(300, max(150, available * 0.46)) } }
    }
}

/// Which unfinished titles a page shows. The page reads them itself, so it stays current while it is open.
enum ContinueWatchingScope: Hashable {
    case home(upcoming: Bool)
    case catalogue(series: Bool)
}

private struct ContinueWatchingCard: View {
    let value: ContinueWatchingEntry
    let progress: [WatchProgress]
    var fillsColumn = false
    @Environment(AppRouter.self) private var router

    var body: some View {
        ResumeMediaCard(title: value.item.title,
            subtitle: episodeLabel,
            artwork: [value.item.backdropUrl, value.item.posterUrl].compactMap { $0 },
            mediaID: value.item.id, mediaType: value.item.type == .series ? "tv" : "movie",
            progress: Double(value.progressPercent?.floatValue ?? 0), remainingMinutes: minutesLeft,
            resuming: (value.positionMs?.int64Value ?? 0) > 0, remainingEpisodes: Int(value.remainingAired),
            fillsColumn: fillsColumn) {
                router.navigate(to: .continuing(value))
            }.accessibilityIdentifier("resume.\(value.item.id)")
            .overlay(alignment: .bottomTrailing) { ContinueWatchingMenu(item: value.item) }
    }

    private var episodeLabel: String {
        guard value.item.type == .series, let season = value.season, let episode = value.episode else { return "" }
        return "S\(season.int32Value) E\(episode.int32Value)"
    }
    private var minutesLeft: Int? {
        guard let saved = progress.first(where: { $0.mediaId == value.item.id &&
            $0.seasonNumber == value.season && $0.episodeNumber == value.episode && $0.positionMs == value.positionMs?.int64Value }),
            saved.durationMs > 0 else { return nil }
        return Int(ceil(Double(max(0, saved.durationMs - saved.positionMs)) / 60_000))
    }
}

struct ContinueWatchingShelf: View {
    let entries: [ContinueWatchingEntry]
    let progress: [WatchProgress]
    var title: String
    let scope: ContinueWatchingScope
    @Environment(AppRouter.self) private var router

    init(entries: [ContinueWatchingEntry], progress: [WatchProgress] = [], title: String = "Continue Watching",
         scope: ContinueWatchingScope = .home(upcoming: false)) {
        self.entries = entries; self.progress = progress; self.title = title; self.scope = scope
    }
    init(items: [WatchProgress], title: String = "Continue Watching", episodes: [WatchingEpisode] = []) {
        self.init(entries: AppleContinueWatching.shared.entries(progress: items, upNext: episodes, hiddenKeys: []),
            progress: items, title: title)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            SectionHeader(title: title, onSeeAll: entries.count > 2 ? {
                router.navigate(to: .continueWatching(title: title, scope: scope))
            } : nil)
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 12) {
                    ForEach(entries, id: \.appleContinueIdentity) { value in
                        ContinueWatchingCard(value: value, progress: progress)
                    }
                }.padding(.horizontal)
            }
        }
    }
}

struct ContinueWatchingPage: View {
    let title: String
    let scope: ContinueWatchingScope
    @StateObject private var watching = WatchingHubViewModelWrapper()
    @StateObject private var progress = ContinueWatchingProgressStore()

    private var entries: [ContinueWatchingEntry] {
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        switch scope {
        case .home(let upcoming):
            return AppleContinueWatching.shared.homeQueue(progress: progress.progress, watching: watching.state,
                progressOwner: progress.owner, currentOwner: owner, includeUpcoming: upcoming)
        case .catalogue(let series):
            return AppleContinueWatching.shared.scopedEntries(progress: progress.progress, watching: watching.state,
                progressOwner: progress.owner, currentOwner: owner).filter { ($0.item.type == .series) == series }
        }
    }

    var body: some View {
        let entries = self.entries
        ScrollView {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 150, maximum: 300), spacing: 14, alignment: .top)],
                      alignment: .leading, spacing: 20) {
                ForEach(entries, id: \.appleContinueIdentity) { value in
                    ContinueWatchingCard(value: value, progress: progress.progress, fillsColumn: true)
                }
            }.padding()
        }
        .overlay {
            if entries.isEmpty {
                if progress.owner == nil || watching.state.loading { ProgressView() }
                else { ContentUnavailableView("Nothing to continue", systemImage: "play.rectangle") }
            }
        }
        .applePersonalBackground()
        .localizedNavigationTitle(title)
        .task(id: AppleViewModels.shared.nativeFeatures().owner()) { progress.refresh() }
        .refreshable { progress.refresh(); watching.viewModel.refresh(force: true) }
        .accessibilityIdentifier("continueWatching.page")
    }
}
