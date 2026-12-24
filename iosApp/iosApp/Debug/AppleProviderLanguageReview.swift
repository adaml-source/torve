#if DEBUG && os(iOS)
import SwiftUI
import shared

/// Production screens, live provider metadata and original media with real tracks.
/// The clearly named source metadata samples test filtering only; they are never played.
struct AppleProviderLanguageReview: View {
    @State private var router = AppRouter()
    @State private var sources = false
    @State private var failure: String?
    @State private var accountReady = !ProcessInfo.processInfo.arguments.contains("--torve-language-account")
    @State private var replayReview = true
    @ObservedObject private var preferences = ApplePreferencesStore.shared

    private static let streams: [ParsedStream] = [
        ("German audio sample", "Audio: German, English\nSubtitles: German, French, Spanish, Italian, Japanese, Korean, Arabic, Polish, Portuguese, Dutch, Czech, Danish, Finnish, Swedish, Norwegian"),
        ("Korean subtitle sample", "Audio: Korean 💬 German"),
        // Untyped provider flags can describe subtitles; they must never make
        // this English-only source pass a German audio or subtitle filter.
        ("English audio sample", "Audio: English\n🇬🇧 / 🇩🇪 / 🇫🇷 / 🇪🇸 / 🇮🇹 / 🇯🇵 / 🇰🇷"),
        ("Unknown MULTI sample", "MULTI")
    ].map { title, metadata in
        StreamParser.shared.parse(stream: StremioStream(name: "Language review", title: title + "\n" + metadata,
            infoHash: nil, infoHashSnake: nil, hash: nil, fileIdx: nil, url: nil, externalUrl: nil,
            magnet: nil, ytId: nil, behaviorHints: nil, description: nil), fallbackAddonName: "Language review", addonBaseUrl: nil)
    }

    var body: some View {
        Group {
            if accountReady {
                if ProcessInfo.processInfo.arguments.contains("--torve-plex-detail-review") || ProcessInfo.processInfo.arguments.contains("--torve-server-libraries-review") {
                    ApplePlexDetailReview().environment(router)
                } else if ProcessInfo.processInfo.arguments.contains("--torve-home-carousel-lifecycle-review") {
                    AppleHomeCarouselLifecycleReview().environment(router)
                } else if ProcessInfo.processInfo.arguments.contains("--torve-carousel-provider-review") {
                    AppleCarouselProviderReview().environment(router)
                } else if ProcessInfo.processInfo.arguments.contains("--torve-carousel-stability-review") {
                    AppleCarouselStabilityReview().environment(router)
                } else if ProcessInfo.processInfo.arguments.contains("--torve-episode-watch-review") {
                    AppleEpisodeWatchReview().environment(router)
                } else if ProcessInfo.processInfo.arguments.contains("--torve-cold-locale-artwork-review") {
                    AppleColdLocaleArtworkReview().environment(router)
                } else if ProcessInfo.processInfo.arguments.contains("--torve-detail-preparation-review") {
                    DetailPreparationReview()
                } else if ProcessInfo.processInfo.arguments.contains("--torve-detail-opening-review") {
                    AppleDetailOpeningReview().environment(router)
                } else if ProcessInfo.processInfo.arguments.contains("--torve-replay-detail-review") {
                    NavigationStack { WebReplayDetailScreen(id: "replay-review") }.environment(router)
                } else if ProcessInfo.processInfo.arguments.contains("--torve-replay-fullscreen-review") {
                    Color.black.fullScreenCover(isPresented: $replayReview) {
                        TrailerPlayerSheet(videoID: "M7lc1UVf-VE", title: "YouTube highlights")
                    }
                } else if ProcessInfo.processInfo.arguments.contains("--torve-poster-latency-review") {
                    NavigationStack { ApplePosterLatencyReview() }.environment(router)
                } else if ProcessInfo.processInfo.arguments.contains("--torve-channel-navigation-review") {
                    AppleChannelsNavigationReview().environment(router)
                        .preferredColorScheme(preferences.colorScheme)
                        .environment(\.locale, Locale(identifier: preferences.state.appLanguage.code))
                } else if ProcessInfo.processInfo.arguments.contains("--torve-grid-layout-review") {
                    AppleGridLayoutReview()
                } else if ProcessInfo.processInfo.arguments.contains("--torve-metadata-workload-review") {
                    NavigationStack { AppleMetadataWorkloadReview() }.environment(router)
                } else if ProcessInfo.processInfo.arguments.contains("--torve-home-language-review") {
                    NavigationStack { AppleHomeLocalizationReview() }.environment(router)
                } else if ProcessInfo.processInfo.arguments.contains("--torve-appearance-review") {
                    ContentView(initialTab: compactReviewTab).preferredColorScheme(preferences.colorScheme)
                        .environment(\.locale, Locale(identifier: preferences.state.appLanguage.code))
                } else { reviewContent }
            }
            else if let failure { Text(failure) }
            else { ProgressView("Preparing isolated preferences check") }
        }.task {
            guard !accountReady else { return }
            do {
                let auth = AppleViewModels.shared.auth()
                let accountID = "native-local-library-review"
                let currentUser = try await auth.getCurrentUser()
                guard currentUser == nil || currentUser?.id == accountID else {
                    failure = "Preferences checks require the isolated simulator account."; return
                }
                // Persisted simulator tokens expire between review sessions.
                if currentUser == nil || ProcessInfo.processInfo.arguments.contains("--torve-channel-navigation-review") ||
                    ProcessInfo.processInfo.arguments.contains("--torve-poster-to-detail") {
                    let result = try await auth.signInViaPairing(
                        accessToken: "native-library-test-only-access", refreshToken: "native-library-test-only-refresh",
                        expiresInSeconds: 3600, userId: accountID, email: "native-library@example.invalid",
                        displayName: "Local preferences check", isVerified: true, deviceId: nil)
                    guard result.success else { failure = "Could not prepare the isolated preferences account."; return }
                }
                guard (try await auth.getAuthenticatedUser())?.id == accountID else {
                    failure = "Preferences checks require the isolated simulator account."; return
                }
                // This isolated route bypasses the normal account bootstrap that
                // reloads saved preferences after restoring authentication.
                preferences.vm.refreshSettings()
                if ProcessInfo.processInfo.arguments.contains("--torve-metadata-live-review") {
                    preferences.vm.setTmdbEnrichmentEnabled(enabled: true)
                }
                if ProcessInfo.processInfo.arguments.contains("--torve-compact-header-review") ||
                    ProcessInfo.processInfo.arguments.contains("--torve-library-navigation-review") {
                    // Only the isolated review account opts into real public catalogue data.
                    preferences.vm.setTmdbCatalogueEnabled(enabled: true)
                    preferences.vm.setAppLanguage(language: .english)
                }
                if ProcessInfo.processInfo.arguments.contains("--torve-library-controls-review") {
                    // Loopback original-media fixture, scoped to the isolated simulator account above.
                    preferences.vm.setJellyfinServerUrl(url: "http://127.0.0.1:18172/jellyfin")
                    preferences.vm.setJellyfinApiKey(key: "test-only")
                    preferences.vm.selectJellyfinProfile(userId: "fixture-user")
                    preferences.vm.saveAndTestJellyfinConnection(storageMode: .deviceOnly)
                }
                if ProcessInfo.processInfo.arguments.contains("--torve-library-loading-review") {
                    let watchlist = KoinViewModelFactory.watchlistViewModel()
                    let examples: [(Int32, String, String)] = [
                        (13, "Forrest Gump", "arw2vcBveWOVZr6pxd9XTd1TdQa.jpg"),
                        (238, "The Godfather", "3bhkrj58Vtu7enYsRolD1fZdja1.jpg"),
                        (155, "The Dark Knight", "qJ2tW6WMUDux911r6m7haRef0WH.jpg")
                    ]
                    for (index, example) in examples.enumerated() {
                        let item = WatchlistItem(mediaId: String(example.0), mediaType: .movie, tmdbId: example.0,
                            imdbId: nil, title: example.1, posterUrl: "https://image.tmdb.org/t/p/w500/" + example.2,
                            backdropUrl: nil, rating: nil, year: nil, genres: nil, addedAt: Int64(100 - index), sortOrder: Int32(index))
                        watchlist.addToWatchlist(mediaItem: AppleViewModels.shared.nativeFeatures().watchlistCard(item: item), syncTrakt: false, syncSimkl: false)
                    }
                    for _ in 0..<40 {
                        if (watchlist.state.value as? WatchlistUiState)?.items.count == examples.count { break }
                        try await Task.sleep(for: .milliseconds(100))
                    }
                }
                if ProcessInfo.processInfo.arguments.contains("--torve-artwork-recovery-review") ||
                    ProcessInfo.processInfo.arguments.contains("--torve-artwork-refresh-review") {
                    await AppleArtworkCache.shared.clear()
                }
                if ProcessInfo.processInfo.arguments.contains("--torve-metadata-contract-probe") {
                    TorveRuntimeDebug.shared.verboseLoggingEnabled = true
                    for id in ["1416", "4057"] {
                        do {
                            let urls = try await AppleViewModels.shared.nativeFeatures().mediaArtwork(mediaId: id, type: "tv", landscape: false, language: "en")
                            FileHandle.standardOutput.write(Data("METADATA_PROBE \(id) artwork=\(urls.count)\n".utf8))
                        } catch {
                            FileHandle.standardOutput.write(Data("METADATA_PROBE \(id) error=\(String(describing: error))\n".utf8))
                        }
                    }
                }
                accountReady = true
            } catch { failure = "Could not prepare the isolated preferences account." }
        }
    }

    private var compactReviewTab: AppTab {
        if ProcessInfo.processInfo.arguments.contains("--torve-library-navigation-review") {
            if ProcessInfo.processInfo.arguments.contains("--torve-review-home") { return .home }
            if ProcessInfo.processInfo.arguments.contains("--torve-review-search") { return .search }
            if ProcessInfo.processInfo.arguments.contains("--torve-review-movies") { return .movies }
            if ProcessInfo.processInfo.arguments.contains("--torve-review-tv") { return .tvShows }
            return .watchlist
        }
        guard ProcessInfo.processInfo.arguments.contains("--torve-compact-header-review") else { return .home }
        if ProcessInfo.processInfo.arguments.contains("--torve-review-movies") { return .movies }
        if ProcessInfo.processInfo.arguments.contains("--torve-review-shows") { return .tvShows }
        return .home
    }

    private var reviewContent: some View {
        NavigationStack {
            List {
                Button("Reset review preferences") {
                    preferences.vm.setAppLanguage(language: .german)
                    preferences.vm.setRegionCode(value: "DE")
                    preferences.vm.setPreferredAudioLanguage(language: "system")
                    preferences.vm.setAllowSubtitleLanguageFallback(enabled: false)
                }
                Text("Language: \(PlaybackLanguagePolicy.shared.preferredLanguage(preference: preferences.state.preferredAudioLanguage, appLanguage: preferences.state.appLanguage.code)); subtitles: \(preferences.state.allowSubtitleLanguageFallback ? "on" : "off")")
                    .accessibilityIdentifier("languageReview.preferences")
                NavigationLink("Netflix catalogue") { ProviderCatalogScreen(providerId: 8, providerName: "Netflix") }
                NavigationLink("Playback settings") { PlaybackSettingsScreen() }
                Button("Source language samples") { sources = true }
                NavigationLink("Pre-play track inspection") { AppleTrackInspectionReview() }
                Button("Enable subtitle fallback for playback") { preferences.vm.setAllowSubtitleLanguageFallback(enabled: true) }
                Button("Play German audio fixture") { play(fallback: false) }
                Button("Play German subtitle fixture") { play(fallback: true) }
                if let failure { Text(failure) }
            }.navigationTitle("Provider and language check")
                .sheet(isPresented: $sources) {
                    StreamPickerView(streams: Self.streams, isResolving: false, onStreamSelected: { _ in }, onDismiss: { sources = false })
                }
        }.environment(router).iosRetainedPlayback().preferredColorScheme(.dark)
    }

    private func play(fallback: Bool) {
        do {
            let url = try fallback ? AppleLanguageFixture.localVideo() : ApplePlaybackReview.localVideo()
            iOSPlaybackSession.shared.present(url: url.absoluteString, title: fallback ? "German subtitle fixture" : "German audio fixture")
        } catch { failure = "Original language fixture could not be prepared." }
    }
}
/// Only reachable in a Debug build after the isolated simulator account check above.
/// Imports the existing loopback Xtream fixture through the real playlist repository.
private struct AppleChannelsNavigationReview: View {
    @StateObject private var wrapper = ChannelsViewModelWrapper()
    @State private var ready = false
    @State private var failure: String?
    private var page: String {
        let args = ProcessInfo.processInfo.arguments
        return ["group", "guide", "favorites", "on-demand", "vod-movies", "vod-shows"].first { args.contains("--torve-review-" + $0) } ?? "groups"
    }
    var body: some View {
        Group {
            if ready, let playlist = wrapper.state.playlists.first {
                NavigationStack {
                    switch page {
                    case "group", "guide": ChannelGroupScreen(wrapper: wrapper,
                        destination: ChannelGroupDestination(playlistID: playlist.id, name: "Germany News", country: "DE", opensGuide: page == "guide"))
                    case "on-demand": AppleOnDemandLibrary(playlistID: playlist.id, playlistName: playlist.name)
                    case "vod-movies": AppleXtreamLibrary(playlistID: playlist.id, playlistName: playlist.name, kind: .movies)
                    case "vod-shows": AppleXtreamLibrary(playlistID: playlist.id, playlistName: playlist.name, kind: .shows)
                    default: ChannelsScreen(wrapper: wrapper, initialFavorites: page == "favorites")
                    }
                }.tint(AppleAccessTheme.action)
            } else if let failure { Text(failure) }
            else { ProgressView("Preparing isolated channel navigation check") }
        }.task {
            guard !ready else { return }
            guard (try? await AppleViewModels.shared.auth().getAuthenticatedUser())?.id == "native-local-library-review" else {
                failure = "Channel checks require the isolated simulator account."; return
            }
            let family = AppleViewModels.shared.familyControls()
            do { try await family.initialize(); try await family.refreshRemote() }
            catch { failure = "Could not load the isolated channel permissions."; return }
            guard family.canManage() else {
                failure = "The isolated account cannot manage its channel fixture."; return
            }
            if ProcessInfo.processInfo.arguments.contains("--torve-review-gold-background") {
                AppleBackgroundStore.shared.activate(owner: AppleViewModels.shared.nativeFeatures().owner())
                AppleBackgroundStore.shared.select(.gold)
            }
            try? await Task.sleep(for: .seconds(1))
            if wrapper.state.playlists.isEmpty {
                wrapper.setNewPlaylistName("Local navigation check")
                wrapper.setNewPlaylistType("xtream")
                wrapper.setNewXtreamServer("http://127.0.0.1:18172/xtream")
                wrapper.setNewXtreamUsername("fixture")
                wrapper.setNewXtreamPassword("test-only")
                wrapper.addPlaylist()
            }
            for _ in 0..<300 {
                wrapper.state = wrapper.viewModel.state.value as! ChannelsUiState
                if !wrapper.state.playlists.isEmpty && !wrapper.state.isAddingPlaylist && !wrapper.state.isLoadingChannels { ready = true; return }
                if Task.isCancelled { return }
                try? await Task.sleep(for: .milliseconds(100))
            }
            failure = "The local fixture import did not finish."
        }
    }
}
/// No external services. Simulate a delayed provider and a cached transparent logo.
private struct DetailPreparationReview: View {
    @State private var result = "Preparing"
    @State private var selected: MediaItem?
    var body: some View {
        VStack {
            if let selected {
                AppleMediaTitle(title: selected.title, logoURL: selected.logoUrl, catalogueItem: selected)
                Text(selected.cast.first?.name ?? "Missing cast")
                Text(selected.seasons.first?.episodes.first?.name ?? "Missing episode")
            }
            Text(result)
        }.task { await check() }
    }

    @MainActor private func check() async {
        let language = ApplePreferencesStore.shared.state.appLanguage.code
        let codec = AppleCatalogueDetail.shared
        let url = URL(string: "https://example.invalid/review/logo.png")!
        let bitmap = UIGraphicsImageRenderer(size: CGSize(width: 260, height: 72)).image { _ in
            ("Series" as NSString).draw(at: CGPoint(x: 28, y: 8), withAttributes: [
                .font: UIFont.boldSystemFont(ofSize: 44), .foregroundColor: UIColor.orange
            ])
        }
        AppleArtworkCache.memory.insert(AppleArtworkBitmap(bitmap.cgImage!, expiresAt: Date().addingTimeInterval(60)), for: url)
        func seed(_ id: Int, _ source: String = "fixture") -> MediaItem {
            codec.decode(value: #"{"id":"show-\#(id)","type":"SERIES","title":"Series","metadataSourceKey":"\#(source)"}"#)
        }
        var started = 0, concurrent = 0, peak = 0
        let preparation = PhoneDetailPreparation { item, _ in
            started += 1; concurrent += 1; peak = max(peak, concurrent)
            defer { concurrent -= 1 }
            try? await Task.sleep(for: .milliseconds(150))
            return codec.decode(value: #"{"id":"\#(item.id)","type":"SERIES","title":"Series","logoUrl":"\#(url.absoluteString)","cast":[{"id":1,"name":"Prepared cast"}],"seasons":[{"seasonNumber":1,"episodeCount":1,"episodes":[{"episodeNumber":1,"name":"Prepared episode"}]}]}"#)
        }
        func prepare(_ item: MediaItem) async {
            guard let key = ExtensionCardRatings.key(item, language: language) else { return }
            await preparation.prepare(item, key: key, language: language)
        }
        let scrolling = Task { await prepare(seed(4)) }
        scrolling.cancel()
        await scrolling.value
        let requests = [1, 1, 2, 3].map { number in Task { @MainActor in await prepare(seed(number)) } }
        for request in requests { await request.value }
        await prepare(seed(1))
        guard started == 3, peak == 2, preparation.selection(seed(1, "other"), language: language).logoUrl == nil,
              preparation.selection(seed(1), language: language + "-other").logoUrl == nil,
              preparation.selection(seed(4), language: language).logoUrl == nil else {
            result = "Unexpected requests \(started), peak \(peak)"
            return
        }
        selected = preparation.selection(seed(1), language: language)
        result = "Prepared before opening"
    }
}
#endif
