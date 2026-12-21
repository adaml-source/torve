import SwiftUI
import shared

/// The retained Home screen supplies its saved search choice to the root header.
struct HomeSearchEnabledPreferenceKey: PreferenceKey {
    static var defaultValue: Bool { false }
    static func reduce(value: inout Bool, nextValue: () -> Bool) { value = value || nextValue() }
}

struct HomeScreen: View {
    var showContentSelector = false
    @State private var playbackPage: String?
    @State private var spotlightDay = HomeScreen.localDay
    private static var localDay: Int { Calendar.current.ordinality(of: .day, in: .era, for: Date()) ?? 0 }
    @StateObject private var wrapper = HomeViewModelWrapper.discovery()
    @StateObject private var watching = WatchingHubViewModelWrapper()
    @StateObject private var progress = ContinueWatchingProgressStore()
    @StateObject private var channels = ChannelsViewModelWrapper()
    @StateObject private var webReplays = AppleWebReplayStore()
    @StateObject private var extensions = AddonViewModelWrapper()
    @ObservedObject private var accountSync = AppleAccountSyncStore.shared
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @Environment(AppRouter.self) private var router
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.phoneTabActive) private var tabActive

    private var featuredItems: [MediaItem] {
        wrapper.featured
    }
    private func queue(in rows: [AppleHomeLayoutRow]) -> [ContinueWatchingEntry] {
        guard rows.contains(where: { $0.section == .continueWatching }) else { return [] }
        return AppleContinueWatching.shared.homeQueue(progress: progress.progress, watching: watching.state,
            progressOwner: progress.owner, currentOwner: AppleViewModels.shared.nativeFeatures().owner(),
            includeUpcoming: rows.contains { $0.section == .upNext })
    }

    /// Empty personal rows remain configured, but don't interrupt discovery.
    private func visibleRows(in rows: [AppleHomeLayoutRow], queue: [ContinueWatchingEntry]) -> [AppleHomeLayoutRow] {
        rows.filter { row in
            guard let section = row.section else { return !row.items.isEmpty }
            if !preferences.state.tmdbCatalogueEnabled {
                if section.name == "NEW_RELEASES" { return false }
                switch section {
                case .hero: if !ExtensionRuntimePolicy.shared.userMetadataOnly { return false }
                case .actors, .directors,
                     .trendingMovies, .trendingTv, .popularMovies, .nowPlaying,
                     .recommended, .topRated, .hiddenGems,
                     .becauseYouWatched, .becauseYouWatchedMovies, .becauseYouWatchedTv: return false
                default: break
                }
            }
            switch section {
            case .hero: return queue.isEmpty && (!featuredItems.isEmpty || wrapper.preparingFeatured)
            case .sportsReplays: return webReplays.state?.enabled == true
            case .continueWatching: return queue.count > 1 || (queue.count == 1 && playbackPage != nil && playbackPage != queue.first?.item.appleShelfID)
            case .upNext: return !rows.contains { $0.section == .continueWatching } && !watching.state.upNext.isEmpty
            case .actors, .directors: return !row.people.isEmpty
            case .streamingServices: return AppleMetadataCapabilities.availability || extensions.state.addons.contains {
                $0.isEnabled && $0.manifest.id == "pw.ers.netflix-catalog" && !$0.manifest.catalogs.isEmpty
            }
            case .onNow: return !HomeConfiguredRow.visibleChannels(channels).isEmpty
            case .searchBar: return !showContentSelector
            default: return !row.items.isEmpty
            }
        }
    }

    /// Only label a title as trending or newly released when an enabled
    /// catalogue actually supplied it in that category.
    private func discoveries(rows: [AppleHomeLayoutRow], queue: [ContinueWatchingEntry]) -> [HomeHeroCarousel.Discovery] {
        guard rows.contains(where: { $0.section == .hero }),
              preferences.state.tmdbCatalogueEnabled || ExtensionRuntimePolicy.shared.userMetadataOnly else { return [] }
        let today = String(Date().ISO8601Format().prefix(10))
        var sources: [String: HomeSpotlight.Source] = [:]
        var extra: [MediaItem] = []
        for row in rows where !row.items.isEmpty {
            guard row.key.hasPrefix("addon:") || row.key.hasPrefix("mdblist:") ||
                (preferences.state.tmdbCatalogueEnabled && row.section?.shelfId != nil) else { continue }
            let source = HomeSpotlight.Source.catalogue(row.title)
            guard source != .featured else { continue }
            // A large trending catalogue can fill the original ranked seven.
            // Also consider the first results of each release and popular shelf.
            for item in row.items.prefix(12) where !item.isContentPlaceholder && item.catalogueNotice == nil {
                if sources[item.appleShelfID] == nil {
                    sources[item.appleShelfID] = source.verified(year: item.year?.intValue,
                        releaseDate: item.releaseDate, today: today)
                    extra.append(item)
                }
            }
        }
        let playing = Set(queue.flatMap { $0.item.continueWatchingIdentityKeys() })
        var candidates: [String: MediaItem] = [:]
        let ranked = (featuredItems + extra).compactMap { item -> HomeSpotlight.Pick? in
            let id = item.appleShelfID
            guard candidates[id] == nil else { return nil }
            candidates[id] = item
            return .init(id: id, aliases: item.continueWatchingIdentityKeys(), series: item.type == .series,
                         source: sources[id] ?? .featured)
        }
        return HomeSpotlight.discovery(ranked, excluding: playing, day: spotlightDay).compactMap { pick in
            candidates[pick.id].map { .init(item: $0, source: pick.source) }
        }
    }

    private func heroCatalogue(_ rows: [AppleHomeLayoutRow]) -> [MediaItem] {
        var items = featuredItems + rows.flatMap { $0.items.prefix(24) }
        #if DEBUG && targetEnvironment(simulator)
        if let sample = SimulatorViewingHistory.metadata { items.insert(sample, at: 0) }
        #endif
        return items
    }

    private var homeHeader: some View {
        PhoneBrandHeader(showSearch: wrapper.sectionConfigs.contains { $0.section == .searchBar && $0.enabled })
    }

    var body: some View {
        let rows = wrapper.rows
        let queue = queue(in: rows)
        let discoveries = discoveries(rows: rows, queue: queue)
        let active = playbackPage ?? queue.first?.item.appleShelfID
        let ordered = self.visibleRows(in: rows, queue: queue)
        // Keep custom Featured placement when the viewer chose a different first row.
        let featuredAtTop = queue.isEmpty && ordered.first?.section == .hero && !discoveries.isEmpty
        let showHero = !queue.isEmpty || featuredAtTop
        let visibleRows = featuredAtTop ? Array(ordered.dropFirst()) : ordered
        GeometryReader { viewport in
            let topInset = showHero ? viewport.safeAreaInsets.top : 0
            ScrollView {
            LazyVStack(spacing: preferences.railSpacing) {
                if showHero {
                    ZStack(alignment: .top) {
                        HomeHeroCarousel(items: discoveries.map(\.item), open: { router.navigate(to: .media($0)) },
                            identifierPrefix: queue.isEmpty ? "home" : "home.playback", presentation: wrapper.heroPresentation,
                            playback: .init(entries: Array(queue.prefix(5)), discoveries: discoveries, topInset: topInset, catalogue: heroCatalogue(rows),
                                            selected: { playbackPage = $0 }))
                        homeHeader.padding(.top, topInset).shadow(color: .black.opacity(0.72), radius: 5, y: 1)
                    }
                    .padding(.bottom, -min(14, preferences.railSpacing / 2))
                } else if showContentSelector {
                    homeHeader
                }
                if queue.isEmpty && preferences.state.tmdbExtensionsLoaded && !preferences.state.tmdbCatalogueEnabled &&
                    !extensions.state.isLoading && !extensions.state.addons.contains(where: { $0.isEnabled && !$0.manifest.catalogs.isEmpty }) &&
                    wrapper.sectionConfigs.first(where: { $0.section == .addonShelves })?.enabled != false &&
                    !rows.contains(where: { $0.section == nil && !$0.items.isEmpty }) {
                    VStack(alignment: .leading, spacing: 10) {
                        Label("Add your own catalogues", systemImage: "puzzlepiece.extension").font(.headline)
                        Text("Torve starts without a metadata provider. Install a compatible metadata extension to add movies, shows, artwork and descriptions.")
                            .font(.subheadline).foregroundStyle(.secondary)
                        Button("Add extension") { router.navigate(to: .addonManager) }
                            .buttonStyle(.bordered)
                    }.frame(maxWidth: .infinity, alignment: .leading).padding(16)
                        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 18))
                        .padding(.horizontal).accessibilityIdentifier("home.catalogueSetup")
                }
                if accountSync.isRunning {
                    NavigationLink(value: Route.account) {
                        HStack(spacing: 12) {
                            if accountSync.isRunning { ProgressView() }
                            else { Image(systemName: "exclamationmark.arrow.triangle.2.circlepath").foregroundStyle(.orange) }
                            AppleUIText(accountSync.progress.message).font(.callout).foregroundStyle(.secondary)
                            Spacer()
                            Image(systemName: "chevron.right").font(.caption)
                        }.padding(14).background(.regularMaterial, in: RoundedRectangle(cornerRadius: 18))
                    }.buttonStyle(.plain).padding(.horizontal).accessibilityIdentifier("home.accountSync")
                }
                if let error = wrapper.state.error {
                    VStack(spacing: 10) {
                        AppleUIText(error).font(.callout).foregroundStyle(.secondary)
                        Button("Try again") { wrapper.refresh() }
                    }.padding(.horizontal)
                }
                ForEach(visibleRows, id: \.key) { row in
                    if row.section == .continueWatching {
                        ContinueWatchingShelf(entries: queue.filter { $0.item.appleShelfID != active }, allEntries: queue,
                            progress: progress.progress, title: "Up Next")
                    } else if row.section == .sportsReplays {
                        AppleWebReplayRail(store: webReplays, title: row.title, browse: { router.navigate(to: .webReplays) },
                            configure: { router.navigate(to: .webReplaySettings) },
                            open: { router.navigate(to: .webReplay(id: $0.id)) })
                    } else {
                        HomeConfiguredRow(row: row, featured: featuredItems, home: wrapper,
                                          watching: watching, channels: channels, progress: progress)
                    }
                }
                // Background catalogue and episode refreshes must not leave a
                // permanent loading footer below an already usable Home feed.
                if !showHero && visibleRows.isEmpty && preferences.state.tmdbCatalogueEnabled && !wrapper.state.isLoading && !watching.state.loading {
                    ContentUnavailableView {
                        Label("Make yourself at home", systemImage: "play.rectangle")
                    } description: {
                        Text("Explore movies and shows, or choose the rows you want on Home.")
                    } actions: {
                        Button("Explore movies") { router.selectedTab = .movies }
                        Button("Customize Home") { router.navigate(to: .homeLayout) }
                    }.accessibilityIdentifier("home.empty")
                }
                AppleMetadataAttribution().padding(.horizontal)
            }
            .padding(.bottom, 16)
            }
            .ignoresSafeArea(.container, edges: showHero ? .top : [])
        }
        .toolbar(showContentSelector ? .hidden : .automatic, for: .navigationBar)
        .applePersonalBackground()
        .localizedNavigationTitle("")
        // The shared settings notifier reloads Home after the language is
        // persisted. An immediate second refresh can still read the old locale
        // and queues duplicate catalogue/enrichment work ahead of the new one.
        .navigationBarTitleDisplayMode(.inline)
        .task(id: AppleViewModels.shared.nativeFeatures().owner()) { progress.refresh() }
        .task(id: tabActive && scenePhase == .active) {
            if tabActive && scenePhase == .active {
                spotlightDay = Self.localDay
                wrapper.watchlist.refreshIfIdle()
            }
        }
        .preference(key: HomeSearchEnabledPreferenceKey.self,
                    value: showContentSelector && wrapper.sectionConfigs.contains { $0.section == .searchBar && $0.enabled })
        .refreshable {
            progress.refresh()
            wrapper.refresh()
            watching.viewModel.refresh(force: true)
        }
    }
}

struct PhoneBrandHeader: View {
    var showSearch = false
    @Environment(AppRouter.self) private var router
    var body: some View {
        HStack(spacing: 12) {
            TorveBrandmark().frame(width: 104, height: 32)
            Spacer()
            if showSearch {
                Button { router.selectedTab = .search } label: {
                    Image(systemName: "magnifyingglass").frame(width: 44, height: 44)
                }.accessibilityLabel("Search").accessibilityIdentifier("home.search")
            }
            Menu {
                Button { router.navigate(to: .profileTab) } label: { Label("Profiles", systemImage: "person.2") }
                Button { router.navigate(to: .homeLayout) } label: { Label("Customize Home", systemImage: "rectangle.3.group") }
                Button { router.navigate(to: .settings) } label: { Label("Settings", systemImage: "gearshape") }
            } label: {
                Image(systemName: "face.smiling").font(.title2).foregroundStyle(.black)
                    .frame(width: 36, height: 36).background(AppleAccessTheme.accent, in: Circle()).frame(width: 44, height: 44)
            }.accessibilityLabel("Profile and settings").accessibilityIdentifier("tab.settings")
        }.padding(.horizontal, 18).padding(.top, 4)
    }
}

struct HomePlaybackHero: View {
    let entry: ContinueWatchingEntry
    var snapshot: HomeHeroSnapshot? = nil
    private var item: MediaItem { snapshot?.item ?? entry.item }
    let paged: Bool
    let topInset: CGFloat
    @Environment(AppRouter.self) private var router
    @State private var showManagement = false
    @Environment(\.verticalSizeClass) private var sizeClass
    private var fraction: Double { min(1, max(0, Double(entry.progressPercent?.floatValue ?? 0))) }
    private var position: Int64 { entry.positionMs?.int64Value ?? 0 }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Spacer(minLength: 44 + topInset)
            VStack(alignment: .leading, spacing: sizeClass == .compact ? 5 : 10) {
                Text("Continue Watching").textCase(.uppercase).tracking(1.6)
                    .font(.caption.bold()).foregroundStyle(AppleAccessTheme.accent)
                Group {
                    if let logo = snapshot?.logo {
                        Image(decorative: logo.image, scale: 1).resizable().scaledToFit()
                            .accessibilityLabel(item.title).accessibilityIdentifier("media.title.artwork")
                    } else {
                        AppleMediaTitle(title: item.title, logoURL: item.logoUrl ?? entry.item.logoUrl,
                            maximumWidth: 248, mediaID: item.id, mediaType: item.type == .series ? "tv" : "movie",
                            compact: sizeClass == .compact, catalogueItem: item)
                    }
                }.frame(maxWidth: 248, maxHeight: sizeClass == .compact ? 54 : 86, alignment: .leading)
                let badges = AppleHeroBadges.merge(item, entry.item, retaining: snapshot?.ratings ?? [])
                if !badges.isEmpty || item.year != nil {
                    HStack(spacing: 10) {
                        if let year = item.year { Text(String(year.intValue)).font(.caption) }
                        AppleRatingRow(values: badges, compact: true)
                    }
                }
                if let overview = item.overview?.nonEmpty ?? entry.item.overview?.nonEmpty {
                    AppleScrollingSynopsis(text: overview, lines: sizeClass == .compact ? 2 : 3, font: .subheadline)
                        .frame(maxWidth: 560, alignment: .leading).accessibilityIdentifier("home.resume.synopsis")
                }
                HStack(spacing: 10) {
                    if let season = entry.season, let episode = entry.episode {
                        Text(verbatim: "S\(season.int32Value) E\(episode.int32Value)")
                    }
                    if fraction > 0 && fraction < 1 && position > 0 {
                        ProgressView(value: fraction).tint(AppleAccessTheme.accent).frame(maxWidth: 152)
                        let minutes = max(1, Int(ceil(Double(position) * (1 / fraction - 1) / 60000 - 0.0001)))
                        (Text(minutes, format: .number) + Text(verbatim: " ") + Text("min left"))
                    }
                }.font(.caption.weight(.medium)).foregroundStyle(.white).shadow(color: .black, radius: 4, y: 1)
                HStack(spacing: 12) {
                    Button { router.navigate(to: .playFromHome(entry)) } label: {
                        Label(position > 0 ? "Resume" : "Play", systemImage: "play.fill")
                            .frame(maxWidth: .infinity, minHeight: 48)
                            .foregroundStyle(.black).background(AppleAccessTheme.accent, in: Capsule())
                    }.accessibilityIdentifier("home.resume")
                    Button { router.navigate(to: .continuing(entry)) } label: {
                        Label("Details", systemImage: "info.circle").padding(.horizontal, 18).frame(minHeight: 48)
                            .background(.white.opacity(0.15), in: Capsule())
                    }.accessibilityIdentifier("home.details")
                }.font(.subheadline.bold()).buttonStyle(.plain).frame(maxWidth: 480)
            }.padding(.horizontal, 18).padding(.bottom, paged ? 44 : 18)
        }
        .frame(maxWidth: .infinity, minHeight: (sizeClass == .compact ? 320 : 470) + topInset, alignment: .bottomLeading)
        .foregroundStyle(.white)
        .background {
            GeometryReader { proxy in
                if let bitmap = snapshot?.backdrop {
                    Image(decorative: bitmap.image, scale: 1).resizable().scaledToFill()
                        .frame(width: proxy.size.width, height: proxy.size.height).clipped()
                } else {
                    AppleMediaArtwork(candidates: [item.titlelessBackdropUrl, item.backdropUrl, entry.item.backdropUrl, entry.item.posterUrl].compactMap { $0 },
                    mediaID: entry.item.id, mediaType: entry.item.type == .series ? "tv" : "movie", landscape: true)
                    .frame(width: proxy.size.width, height: proxy.size.height).clipped()
                }
            }.modifier(PhoneHeroArtwork())
        }
        .contentShape(Rectangle())
        .contextMenu {
            Button("Details") { router.navigate(to: .continuing(entry)) }
            if AppleViewModels.shared.nativeFeatures().canManageContinueWatching() {
                Button("Manage Continue Watching") { showManagement = true }
            }
        }
        .sheet(isPresented: $showManagement) { ContinueWatchingManagement(item: entry.item) }
    }
    private var title: some View {
        Text(entry.item.title).font(.largeTitle.bold()).lineLimit(3).minimumScaleFactor(0.7).shadow(color: .black.opacity(0.65), radius: 6, y: 2)
    }
}
