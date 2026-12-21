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
                    Text(shownTitle).font(.subheadline.bold()).lineLimit(1).padding(.trailing, 24)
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
        .containerRelativeFrame(.horizontal) { available, _ in min(300, max(150, available * 0.46)) }
        .accessibilityElement(children: .combine)
        .accessibilityHint("Open details and playback options")
        .task(id: AppleMediaLocalization.key(mediaID, mediaType, preferences.state.appLanguage.code)) {
            await localization.load(id: mediaID, type: mediaType, language: preferences.state.appLanguage.code)
        }
    }
}

struct ContinueWatchingShelf: View {
    @State private var showAll = false
    let entries: [ContinueWatchingEntry]
    let allEntries: [ContinueWatchingEntry]
    let progress: [WatchProgress]
    var title: String
    @Environment(AppRouter.self) private var router

    init(entries: [ContinueWatchingEntry], allEntries: [ContinueWatchingEntry]? = nil, progress: [WatchProgress] = [], title: String = "Continue Watching") {
        self.allEntries = allEntries ?? entries
        self.entries = entries; self.progress = progress; self.title = title
    }
    init(items: [WatchProgress], title: String = "Continue Watching", episodes: [WatchingEpisode] = []) {
        self.init(entries: AppleContinueWatching.shared.entries(progress: items, upNext: episodes, hiddenKeys: []),
            progress: items, title: title)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            SectionHeader(title: title, onSeeAll: allEntries.count > 2 ? { showAll = true } : nil)
                .sheet(isPresented: $showAll) {
                    NavigationStack {
                        List(allEntries, id: \.appleContinueIdentity) { value in
                            Button {
                                showAll = false
                                router.navigate(to: .continuing(value))
                            } label: {
                                VStack(alignment: .leading) {
                                    Text(value.item.title).font(.headline)
                                    Text(episodeLabel(value)).font(.caption).foregroundStyle(.secondary)
                                }
                            }
                        }.navigationTitle(LocalizedStringKey(title))
                            .toolbar { Button("Done") { showAll = false } }
                    }
                }
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 12) {
                    ForEach(entries, id: \.appleContinueIdentity) { value in
                        ResumeMediaCard(title: value.item.title,
                            subtitle: episodeLabel(value),
                            artwork: [value.item.backdropUrl, value.item.posterUrl].compactMap { $0 },
                            mediaID: value.item.id, mediaType: value.item.type == .series ? "tv" : "movie",
                            progress: Double(value.progressPercent?.floatValue ?? 0), remainingMinutes: minutesLeft(value),
                            resuming: (value.positionMs?.int64Value ?? 0) > 0, remainingEpisodes: Int(value.remainingAired)) {
                                router.navigate(to: .continuing(value))
                            }.accessibilityIdentifier("resume.\(value.item.id)")
                            .overlay(alignment: .bottomTrailing) { ContinueWatchingMenu(item: value.item) }
                    }
                }.padding(.horizontal)
            }
        }
    }

    private func episodeLabel(_ value: ContinueWatchingEntry) -> String {
        guard value.item.type == .series, let season = value.season, let episode = value.episode else { return "" }
        return "S\(season.int32Value) E\(episode.int32Value)"
    }
    private func minutesLeft(_ entry: ContinueWatchingEntry) -> Int? {
        guard let value = progress.first(where: { $0.mediaId == entry.item.id &&
            $0.seasonNumber == entry.season && $0.episodeNumber == entry.episode && $0.positionMs == entry.positionMs?.int64Value }) else { return nil }
        guard value.durationMs > 0 else { return nil }
        return Int(ceil(Double(max(0, value.durationMs - value.positionMs)) / 60_000))
    }
}
