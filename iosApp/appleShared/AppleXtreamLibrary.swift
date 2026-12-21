import SwiftUI
import shared

#if os(iOS)

enum AppleXtreamKind: String, CaseIterable {
    case movies, shows
    var title: String { self == .movies ? "Movies on demand" : "TV shows on demand" }
    var symbol: String { self == .movies ? "film" : "tv" }
    var contentType: ChannelContentType { self == .movies ? .vodMovie : .vodSeries }
}

/// On demand has its own destination so live channel groups stay at the top of Channels.
struct AppleOnDemandLibrary: View {
    let playlistID: String
    let playlistName: String
    var body: some View {
        List {
            Section(playlistName) {
                ForEach(AppleXtreamKind.allCases, id: \.self) { kind in
                    NavigationLink {
                        AppleXtreamLibrary(playlistID: playlistID, playlistName: playlistName, kind: kind)
                    } label: {
                        AppleUILabel(kind == .movies ? "Movies" : "TV Shows", systemImage: kind.symbol)
                            .padding(.vertical, 6)
                    }.accessibilityIdentifier("channels.vod.\(kind.rawValue)")
                }
            }
        }.listStyle(.insetGrouped).scrollContentBackground(.hidden)
            .applePersonalBackground().navigationTitle("On demand").navigationBarTitleDisplayMode(.inline)
            .accessibilityIdentifier("vod.library")
    }
}

private enum AppleOnDemandSort: String, CaseIterable {
    case provider = "Provider order", title = "Title A–Z", reverseTitle = "Title Z–A"
}

@MainActor private final class AppleXtreamStore: ObservableObject {
    @Published var categories: [ChannelCategory] = []
    @Published var items: [Channel] = []
    @Published var loading = false
    @Published var message: String?
    @Published var needsPlaybackAccess = false
    private let features = AppleViewModels.shared.nativeFeatures()

    func loadCategories(playlistID: String, kind: AppleXtreamKind) async {
        let owner = features.owner()
        loading = true; message = nil
        defer { loading = false }
        do {
            let values = try await features.vodCategories(playlistId: playlistID, type: kind.contentType)
            guard !Task.isCancelled, owner == features.owner() else { return }
            categories = values
        } catch { if !Task.isCancelled { message = "Could not load this playlist’s on-demand groups." } }
    }
    func loadItems(playlistID: String, kind: AppleXtreamKind, category: String, limit: Int) async {
        let owner = features.owner()
        loading = true; message = nil
        defer { loading = false }
        do {
            let values = try await features.vodItems(playlistId: playlistID, category: category, type: kind.contentType, limit: Int32(clamping: limit))
            guard !Task.isCancelled, owner == features.owner() else { return }
            items = values
        } catch { if !Task.isCancelled { message = "Could not load this on-demand group." } }
    }
    func loadEpisodes(_ series: Channel) async {
        let owner = features.owner()
        loading = true; message = nil
        defer { loading = false }
        do {
            let values = try await features.vodEpisodes(series: series)
            guard !Task.isCancelled, owner == features.owner() else { return }
            items = values
            if values.isEmpty { message = "The provider did not return any episodes for this show." }
        } catch { if !Task.isCancelled { message = "Could not load this show’s episodes." } }
    }
    func play(_ item: Channel) {
        guard AppleFeatureAccess.allowed else { needsPlaybackAccess = true; return }
        let route = features.channelPlaybackRequest(channel: item)
        guard let url = URL(string: route.url), ["http", "https"].contains(url.scheme?.lowercased() ?? ""),
              AppleVodCatalogPolicy.shared.isPlayable(item: item) else {
            message = "Choose a playable episode for this show."; return
        }
        PendingLanPlaybackHandoff.shared.stage(route: PlaybackRouteJellyfinStream(url: route.url, headers: route.headers))
        iOSPlaybackSession.shared.present(url: route.url, title: item.name)
    }
}

/// The same typed, saved Xtream categories used by Android. Live-country filters
/// never hide a movie or series library, and browsing does not require Premium.
struct AppleXtreamLibrary: View {
    let playlistID: String
    let playlistName: String
    let kind: AppleXtreamKind
    @StateObject private var store = AppleXtreamStore()
    @State private var query = ""
    @State private var sort: AppleOnDemandSort = .provider
    private var visible: [ChannelCategory] {
        let values = store.categories.filter { query.isEmpty || $0.name.localizedCaseInsensitiveContains(query) }
        switch sort {
        case .provider: return values
        case .title: return values.sorted { $0.name.localizedStandardCompare($1.name) == .orderedAscending }
        case .reverseTitle: return values.sorted { $0.name.localizedStandardCompare($1.name) == .orderedDescending }
        }
    }
    var body: some View {
        List {
            Section(playlistName) {
                ForEach(visible, id: \.name) { category in
                    NavigationLink {
                        AppleXtreamCategory(playlistID: playlistID, kind: kind, category: category)
                    } label: {
                        HStack {
                            Text(category.name).lineLimit(2)
                            Spacer()
                            Text("\(category.channelCount)").font(AppleTypography.caption).foregroundStyle(.secondary)
                        }.padding(.vertical, 4)
                    }.accessibilityIdentifier("vod.group.\(category.name)")
                }
            }
        }.listStyle(.insetGrouped).scrollContentBackground(.hidden)
            .applePersonalBackground().navigationTitle(kind.title).navigationBarTitleDisplayMode(.inline)
            .accessibilityIdentifier("vod.groups")
            .searchable(text: $query, prompt: kind == .movies ? "Search movie groups" : "Search TV show groups")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Menu {
                        Picker("Sort groups", selection: $sort) {
                            ForEach(AppleOnDemandSort.allCases, id: \.self) { Text($0.rawValue).tag($0) }
                        }
                    } label: { Label("Sort groups", systemImage: "arrow.up.arrow.down") }
                        .accessibilityIdentifier("vod.groups.sort")
                }
            }
            .overlay {
                if store.loading && store.categories.isEmpty { ProgressView("Loading groups…") }
                else if store.categories.isEmpty {
                    ContentUnavailableView(label: { AppleUILabel(store.message == nil ? "No on-demand groups" : "Could not load groups", systemImage: kind.symbol) },
                        description: { AppleUIText(store.message ?? "Refresh this playlist if your provider has recently added movies or shows.") },
                        actions: { Button("Try again") { Task { await load() } } })
                } else if visible.isEmpty { ContentUnavailableView.search(text: query) }
            }.task(id: playlistID + kind.rawValue) { await load() }
    }
    private func load() async { await store.loadCategories(playlistID: playlistID, kind: kind) }
}

private struct AppleXtreamCategory: View {
    let playlistID: String
    let kind: AppleXtreamKind
    let category: ChannelCategory
    @StateObject private var store = AppleXtreamStore()
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var query = ""
    @State private var limit = 160
    @State private var series: Channel?
    @State private var sort: AppleOnDemandSort = .provider
    private var visible: [Channel] {
        let values = store.items.filter { query.isEmpty || $0.name.localizedCaseInsensitiveContains(query) }
        switch sort {
        case .provider: return values
        case .title: return values.sorted { $0.name.localizedStandardCompare($1.name) == .orderedAscending }
        case .reverseTitle: return values.sorted { $0.name.localizedStandardCompare($1.name) == .orderedDescending }
        }
    }
    private var requestedLimit: Int { query.isEmpty && sort == .provider ? limit : Int(category.channelCount) }
    var body: some View {
        ScrollView {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: preferences.cardWidth), spacing: 16)], spacing: 24) {
                ForEach(visible, id: \.url) { item in
                    AppleMediaCard(title: item.name, artwork: item.tvgLogo, width: 140) {
                        if kind == .shows { series = item } else { store.play(item) }
                    }.accessibilityIdentifier("vod.item.\(item.name)")
                }
            }.padding(16)
            if store.loading { ProgressView("Loading titles…").padding() }
            if let message = store.message {
                AppleUIText(message).foregroundStyle(.secondary)
                Button("Try again") { Task { await load() } }.padding()
            } else if query.isEmpty && sort == .provider && store.items.count < Int(category.channelCount) && !store.loading {
                Button("Load more titles") { limit += 160 }.padding()
                    .accessibilityIdentifier("vod.loadMore")
            } else if visible.isEmpty && !store.loading { ContentUnavailableView.search(text: query) }
        }.applePersonalBackground().navigationTitle(category.name).navigationBarTitleDisplayMode(.inline)
            .searchable(text: $query, prompt: "Search this on-demand group")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Menu {
                        Picker("Sort titles", selection: $sort) {
                            ForEach(AppleOnDemandSort.allCases, id: \.self) { Text($0.rawValue).tag($0) }
                        }
                    } label: { Label("Sort titles", systemImage: "arrow.up.arrow.down") }
                        .accessibilityIdentifier("vod.titles.sort")
                }
            }
            .task(id: requestedLimit) { await load() }
            .navigationDestination(isPresented: Binding(get: { series != nil }, set: { if !$0 { series = nil } })) {
                if let series { AppleXtreamSeries(series: series) }
            }.sheet(isPresented: $store.needsPlaybackAccess) {
                ApplePremiumFeature(.playback) { Color.clear.onAppear { store.needsPlaybackAccess = false } }
            }
    }
    private func load() async {
        await store.loadItems(playlistID: playlistID, kind: kind, category: category.name, limit: requestedLimit)
    }
}

private struct AppleXtreamSeries: View {
    let series: Channel
    @StateObject private var store = AppleXtreamStore()
    @State private var selectedSeason = 1
    private var seasons: [Int] { Array(Set(store.items.map { season($0) })).sorted() }
    private var episodes: [Channel] { store.items.filter { season($0) == selectedSeason } }
    var body: some View {
        List {
            if !seasons.isEmpty {
                Picker("Season", selection: $selectedSeason) {
                    ForEach(seasons, id: \.self) { AppleUIText("Season \($0)").tag($0) }
                }.pickerStyle(.menu).accessibilityIdentifier("vod.season")
            }
            ForEach(episodes, id: \.url) { episode in
                Button { store.play(episode) } label: {
                    HStack {
                        VStack(alignment: .leading, spacing: 6) {
                            Text(episode.tvgName ?? episode.name).foregroundStyle(.primary)
                            if let plot = episode.kodiProps["vod_episode_plot"], !plot.isEmpty {
                                Text(plot).font(AppleTypography.caption).foregroundStyle(.secondary).lineLimit(3)
                            }
                        }
                        Spacer(minLength: 12)
                        Image(systemName: "play.fill").foregroundStyle(AppleAccessTheme.accent)
                    }.padding(.vertical, 5)
                }.accessibilityIdentifier("vod.episode.\(episode.kodiProps["vod_episode_id"] ?? "")")
            }
            if let message = store.message {
                AppleUIText(message).foregroundStyle(.secondary)
                Button("Try again") { Task { await load() } }
            }
        }.listStyle(.insetGrouped).scrollContentBackground(.hidden)
            .applePersonalBackground().navigationTitle(series.name).navigationBarTitleDisplayMode(.inline)
            .overlay { if store.loading { ProgressView("Loading episodes…") } }
            .task(id: series.url) { await load() }
            .sheet(isPresented: $store.needsPlaybackAccess) {
                ApplePremiumFeature(.playback) { Color.clear.onAppear { store.needsPlaybackAccess = false } }
            }
    }
    private func season(_ item: Channel) -> Int { Int(item.kodiProps["vod_season_number"] ?? "") ?? 1 }
    private func load() async {
        await store.loadEpisodes(series)
        if !seasons.contains(selectedSeason) { selectedSeason = seasons.first ?? 1 }
    }
}
#endif
