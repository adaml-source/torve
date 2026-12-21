#if DEBUG && os(iOS)
import SwiftUI
import shared

/// Production cards, routing, visibility actions and SQLite under an isolated local account.
struct AppleContinueWatchingReview: View {
    private static let account = "native-continue-watching-review"
    private static let show = AppleCatalogueDetail.shared.decode(value:
        "{\"id\":\"tt5875444\",\"tmdbId\":95480,\"type\":\"SERIES\",\"title\":\"Slow Horses\"}")
    #if targetEnvironment(simulator)
    static let sampleEpisodes: [WatchingEpisode] = {
        let shows: [(String, String, Int32, String, Int64, Int32)] = [
            ("Vienna", "Vienna Game", 3, "The Opening", 27, 4),
            ("Gordon", "Gordon", 6, "Last Stop", 14, 2),
            ("Stars", "Guarding Stars", 2, "Into the Night", 22, 6),
            ("Law", "The Law", 4, "The Hearing", 7, 0)
        ]
        return shows.map { key, title, number, name, minutes, remaining in
            let show = AppleCatalogueDetail.shared.decode(value:
                #"{"id":"local-review-\#(key)","type":"SERIES","title":"\#(title)","posterUrl":"http://127.0.0.1:18691/p\#(key).jpg","backdropUrl":"http://127.0.0.1:18691/b\#(key).jpg"}"#)
            return WatchingEpisode(show: show, season: 1,
                episode: Episode(episodeNumber: number, name: name, overview: "", stillUrl: nil, airDate: nil, runtime: nil, rating: 0),
                date: nil, remainingAired: remaining, resume: true, watched: false,
                positionMs: KotlinLong(longLong: minutes * 60_000), progressPercent: KotlinFloat(float: Float(minutes) / 46),
                started: true, activityAt: 10)
        }
    }()
    #endif
    private static let next = WatchingEpisode(show: show, season: 3,
        episode: Episode(episodeNumber: 3, name: "Episode three", overview: "", stillUrl: nil, airDate: nil, runtime: nil, rating: 0),
        date: nil, remainingAired: 4, resume: false, watched: false, positionMs: nil, progressPercent: nil, started: true, activityAt: 10)
    private static let completed = WatchProgress(mediaId: show.id, mediaType: .series, title: show.title,
        posterUrl: nil, backdropUrl: nil, positionMs: 100, durationMs: 100, seasonNumber: KotlinInt(int: 3),
        episodeNumber: KotlinInt(int: 2), showTitle: show.title, updatedAt: 10, isContentPlaceholder: false, verifiedWatched: nil)
    @State private var router = AppRouter()
    @State private var progress: [WatchProgress] = []
    @State private var hidden: Set<String> = []
    @State private var collector: Closeable?
    @State private var ready = false
    @State private var error: String?
    @State private var saved = ""
    private var repository: WatchProgressRepository {
        KoinViewModelFactory.resolve(WatchProgressRepository.self, name: "WatchProgressRepository")
    }
    private var entries: [ContinueWatchingEntry] {
        AppleContinueWatching.shared.entries(progress: progress, upNext: [Self.next], hiddenKeys: hidden)
    }
    var body: some View {
        #if targetEnvironment(simulator)
        if SimulatorViewingHistory.enabled && ready {
            let page = SimulatorViewingHistory.page
            let tabs: [String: AppTab] = ["library": .watchlist, "yourshows": .watchlist, "calendar": .calendar,
                "search": .search, "settings": .settings, "movies": .movies, "series": .tvShows, "channels": .channels]
            if page == "title", let seed = ProcessInfo.processInfo.arguments.first(where: { $0.hasPrefix("--title-sample=") }),
               let data = Data(base64Encoded: String(seed.dropFirst("--title-sample=".count))),
               let json = String(data: data, encoding: .utf8), let item = AppleCatalogueDetail.shared.decodeCached(value: json) {
                NavigationStack {
                    DetailScreen(mediaId: item.id, mediaType: item.type == .series ? "tv" : "movie",
                                 extensionJSON: json, resolveCatalogue: true)
                }.environment(router).iosRetainedPlayback().preferredColorScheme(.dark)
            } else {
                ContentView(initialTab: page == "connections" ? .settings : tabs[page] ?? .home,
                            settingsRoot: page == "connections" ? .settingsGroup(.connections) : nil)
                    .preferredColorScheme(.dark)
            }
        } else { review }
        #else
        review
        #endif
    }
    private var review: some View {
        NavigationStack(path: $router.homePath) {
            ScrollView {
                VStack(alignment: .leading, spacing: 24) {
                    if let error { Text(error).accessibilityIdentifier("continueReview.error") }
                    if ready {
                        ContinueWatchingShelf(entries: entries, progress: progress)
                        ContinueWatchingManagementButton(item: Self.show).padding(.horizontal)
                        Text("Saved progress").accessibilityIdentifier("continueReview.saved").accessibilityValue(saved)
                    } else { ProgressView("Preparing local check") }
                }
            }
            .navigationDestination(for: Route.self) { route in
                switch route {
                case let .episodeDetail(mediaId, season, episode, _, _):
                    Text("Opened \(mediaId) S\(season)E\(episode)").accessibilityIdentifier("continueReview.opened")
                default: Text("Unexpected continuation destination").accessibilityIdentifier("continueReview.wrongRoute")
                }
            }
        }
        .environment(router).preferredColorScheme(.dark)
        .task {
            do {
                let auth = AppleViewModels.shared.auth()
                let current = try await auth.getCurrentUser()
                guard current == nil || current?.id == Self.account else { error = "Requires an empty isolated simulator account"; return }
                if current == nil || ProcessInfo.processInfo.arguments.contains("--sample-library") {
                    let result = try await auth.signInViaPairing(accessToken: "native-continue-test-only-access",
                        refreshToken: "native-continue-test-only-refresh", expiresInSeconds: 3600,
                        userId: Self.account, email: "native-continue@example.invalid", displayName: "Local continuation check",
                        isVerified: true, deviceId: nil)
                    guard result.success else { error = "Local account setup failed"; return }
                }
                #if targetEnvironment(simulator)
                if SimulatorViewingHistory.enabled {
                    try await SimulatorViewingHistory.prepare()
                    AppleBackgroundStore.shared.activate(owner: Self.account)
                    AppleBackgroundStore.shared.select(.gold)
                    if SimulatorViewingHistory.page == "settings" && ProcessInfo.processInfo.arguments.contains("--sample-library") {
                        ApplePreferencesStore.shared.vm.refreshSettings()
                        try await AppleViewModels.shared.familyControls().initialize()
                        _ = try? await AppleViewModels.shared.nativeFeatures().foreground()
                    }
                    if SimulatorViewingHistory.page == "title" && ProcessInfo.processInfo.arguments.contains("--sample-library") {
                        let settings = ApplePreferencesStore.shared
                        settings.vm.refreshSettings()
                        let features = AppleViewModels.shared.nativeFeatures()
                        try await AppleViewModels.shared.familyControls().initialize()
                        _ = try? await features.foreground()
                        let base = "http://127.0.0.1:18407"
                        let addons = AppleViewModels.shared.resolve(name: "AddonViewModel") as! AddonViewModel
                        if (addons.state.value as? AddonUiState)?.addons.contains(where: { $0.manifestUrl == base + "/manifest.json" }) != true {
                            addons.setInstallUrl(url: base + "/manifest.json")
                            addons.installAddon()
                        }
                        if !settings.state.plexServers.contains(where: { $0.url == base }) {
                            settings.vm.savePlexServer(serverUrl: base, name: "Cinema", accessToken: "plex-review-only")
                        }
                        try await Task.sleep(for: .seconds(1))
                    }
                    if SimulatorViewingHistory.page == "channels" && ProcessInfo.processInfo.arguments.contains("--sample-live-guide") {
                        // Only the isolated simulator review account reaches this point.
                        try await AppleViewModels.shared.familyControls().initialize()
                        _ = try? await AppleViewModels.shared.nativeFeatures().foreground()
                        let live = ChannelsViewModelWrapper()
                        try await Task.sleep(for: .milliseconds(500))
                        let base = "http://127.0.0.1:18592"
                        for _ in 0..<50 where live.state.isLoading { try await Task.sleep(for: .milliseconds(100)) }
                        if live.state.playlists.isEmpty {
                            live.setNewPlaylistType("m3u")
                            live.setNewPlaylistName("Studio TV")
                            live.setNewPlaylistUrl(base + "/live.m3u")
                            live.setNewPlaylistEpgUrl(base + "/tv.xml")
                            live.addPlaylist()
                            for _ in 0..<150 {
                                try await Task.sleep(for: .milliseconds(100))
                                if let message = live.viewModel.playlistImportErrorMessage(), live.state.error != nil {
                                    error = message
                                    return
                                }
                                if let sample = live.state.categoryChannels.first ?? live.state.channels.first {
                                    live.recordChannelViewed(sample.channel)
                                    try await Task.sleep(for: .milliseconds(400))
                                    break
                                }
                            }
                        }
                    }
                    if SimulatorViewingHistory.page == "library" {
                        let watchlist = KoinViewModelFactory.watchlistViewModel()
                        let titles = [("Talent", "A Talent for Murder"), ("Vienna", "Vienna Game"),
                            ("Stars", "Guarding Stars"), ("Avengers", "Avengers: Doomsday"),
                            ("Gordon", "Gordon"), ("Spring", "Spring"), ("Charge", "Charge"), ("Law", "The Law")]
                        for (index, row) in titles.enumerated() {
                            let host = "http://127.0.0.1:18691/"
                            let card = WatchlistItem(mediaId: "local-review-" + row.0, mediaType: .movie,
                                tmdbId: Int32(980001 + index), imdbId: nil, title: row.1, posterUrl: host + "p" + row.0 + ".jpg",
                                backdropUrl: host + "b" + row.0 + ".jpg", rating: nil, year: nil, genres: nil,
                                addedAt: Int64(100 - index), sortOrder: Int32(index))
                            watchlist.addToWatchlist(mediaItem: AppleViewModels.shared.nativeFeatures().watchlistCard(item: card),
                                syncTrakt: false, syncSimkl: false)
                        }
                        try await Task.sleep(for: .milliseconds(500))
                    }
                    ready = true
                    return
                }
                #endif
                try await repository.saveBookmark(progress: Self.completed)
                try await repository.setContinueWatchingHidden(item: Self.show, hidden: false)
                collector = FlowCollectorHelper.shared.collectEvents(flow: repository.progressChanges) { _ in
                    Task { @MainActor in await reload() }
                }
                await reload(); ready = true
            } catch { self.error = "Local continuation setup failed" }
        }
        .onDisappear { collector?.close(); collector = nil }
    }
    @MainActor private func reload() async {
        do {
            if let value = try await repository.getProgress(mediaId: Self.show.id) {
                progress = [value]
                saved = "S\(value.seasonNumber?.int32Value ?? 0)E\(value.episodeNumber?.int32Value ?? 0) \(value.positionMs)/\(value.durationMs)"
            } else { progress = []; saved = "missing" }
            hidden = try await repository.getContinueWatchingHiddenKeys()
        } catch { self.error = "Local continuation read failed" }
    }
}
#endif
