import SwiftUI
import shared

struct ContentView: View {
    @State private var router = AppRouter()
    @State private var visited: Set<AppTab> = [.home]
    @State private var discoveryFilterRequest = 0
    @State private var movieFilterCount = 0
    @State private var showFilterCount = 0
    @State private var homeSearchEnabled = false
    @State private var hidesPhoneNavigation = false
    @ObservedObject private var api = TorveAPIClient.shared
    @ObservedObject private var preferences = ApplePreferencesStore.shared

    private let settingsRoot: Route?
    init(initialTab: AppTab = .home, settingsRoot: Route? = nil) {
        self.settingsRoot = settingsRoot
        let router = AppRouter()
        router.selectedTab = initialTab
        _router = State(initialValue: router)
        _visited = State(initialValue: [initialTab])
    }

    var body: some View {
        VStack(spacing: 0) {
            if showHomeContentHeader {
                PhoneHomeRootHeader(showSearch: router.selectedTab == .home && homeSearchEnabled) {
                    if router.selectedTab != .home {
                        Button { discoveryFilterRequest += 1 } label: {
                            AppleBrowseControlLabel(.filter, active: (router.selectedTab == .movies ? movieFilterCount : showFilterCount) > 0)
                        }.buttonStyle(.plain).frame(width: 44, height: 44)
                            .background(.ultraThinMaterial, in: Circle())
                            .overlay(Circle().stroke(AppleAccessTheme.border))
                            .accessibilityLabel("Filters").accessibilityIdentifier("catalog.filters.open")
                    }
                }
            }

            ZStack {
                if visited.contains(.home) { homeTab.phoneTabVisible(router.selectedTab == .home) }
                if visited.contains(.movies) { moviesTab.phoneTabVisible(router.selectedTab == .movies) }
                if visited.contains(.tvShows) { tvShowsTab.phoneTabVisible(router.selectedTab == .tvShows) }
                if visited.contains(.channels) { channelsTab.phoneTabVisible(router.selectedTab == .channels) }
                if visited.contains(.search) { searchTab.phoneTabVisible(router.selectedTab == .search) }
                if visited.contains(.calendar) { calendarTab.phoneTabVisible(router.selectedTab == .calendar) }
                if visited.contains(.watchlist) { watchlistTab.phoneTabVisible(router.selectedTab == .watchlist) }
                if visited.contains(.settings) { settingsTab.phoneTabVisible(router.selectedTab == .settings) }
            }
            .frame(minHeight: 0, maxHeight: .infinity)
            .onPreferenceChange(PhoneNavigationHiddenKey.self) { hidesPhoneNavigation = $0 }
            if !hidesPhoneNavigation && settingsRoot == nil {
                phoneNavigation
            }
        }
        .applePersonalBackground()
        .onChange(of: router.selectedTab) { _, tab in visited.insert(tab) }
        // Recreate account-bound view models when the signed-in account changes.
        .id(api.userEmail ?? "signed-out")
        .tint(AppleAccessTheme.action)
        .environment(router)
        .iosRetainedPlayback()
        .onOpenURL { url in
            guard url.scheme == "torve", url.host == "extensions",
                  let text = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?.first(where: { $0.name == "url" })?.value,
                  (try? ExtensionLinkDecoder.url(text)) != nil else { return }
            router.incomingExtensionURL = text
            router.navigate(to: .addonManager)
        }
        .onReceive(NotificationCenter.default.publisher(for: Notification.Name("TorveEpisodeReminder"))) { notification in openReminder(notification.userInfo) }
        .task { openReminder(TorveNativeAppDelegate.pendingEpisode) }
        #if DEBUG
        .task { await AppleGRootMetrics.exerciseNavigation(router, requestFilter: { discoveryFilterRequest += 1 }) }
        #endif
        .onReceive(iOSSyncCoordinator.shared.inboundEvents.receive(on: RunLoop.main)) { event in
            switch event {
            case .searchPush(let query, _, _):
                router.selectedTab = .search; router.searchPath = NavigationPath(); router.incomingSearch = query
            case .playbackIntent(let id, _, _, let type, _, _, _):
                router.navigate(to: .detail(mediaId: id, mediaType: type == "tv" ? "tv" : "movie"))
            case .settingsPush: break
            }
        }
    }
    private func openReminder(_ value: [AnyHashable: Any]?) {
        guard let value, value["owner"] as? String == AppleViewModels.shared.nativeFeatures().owner(), let id = value["mediaID"] as? String,
              let season = value["season"] as? Int, let episode = value["episode"] as? Int else { return }
        TorveNativeAppDelegate.pendingEpisode = nil
        router.selectedTab = .watchlist
        router.navigate(to: .episodeDetail(mediaId: id, season: Int32(season), episode: Int32(episode)))
    }

    private var showHomeContentHeader: Bool {
        switch router.selectedTab {
        case .home: return false
        case .movies: return router.moviesPath.isEmpty
        case .tvShows: return router.tvShowsPath.isEmpty
        default: return false
        }
    }

    // MARK: - Tabs

    private var homeTab: some View {
        NavigationStack(path: $router.homePath) {
            OptionalCatalogueContent(title: "Home", homeNavigation: true, personalHome: true) { HomeScreen(showContentSelector: true) }
                .navigationDestination(for: Route.self) { route in
                    routeDestination(route)
                }
        }
        .onPreferenceChange(HomeSearchEnabledPreferenceKey.self) { homeSearchEnabled = $0 }
    }

    private var moviesTab: some View {
        NavigationStack(path: $router.moviesPath) {
            OptionalCatalogueContent(title: "Movies", type: "movie", homeNavigation: true, rootFilterRequest: discoveryFilterRequest, rootFilterCount: $movieFilterCount) { CatalogScreen(mediaType: "movie", showContentSelector: true, rootFilterRequest: discoveryFilterRequest, rootFilterCount: $movieFilterCount) }
                .navigationDestination(for: Route.self) { route in
                    routeDestination(route)
                }
        }
    }

    private var tvShowsTab: some View {
        NavigationStack(path: $router.tvShowsPath) {
            OptionalCatalogueContent(title: "TV Shows", type: "series", homeNavigation: true, rootFilterRequest: discoveryFilterRequest, rootFilterCount: $showFilterCount) { CatalogScreen(mediaType: "tv", showContentSelector: true, rootFilterRequest: discoveryFilterRequest, rootFilterCount: $showFilterCount) }
                .navigationDestination(for: Route.self) { route in
                    routeDestination(route)
                }
        }
    }

    private var channelsTab: some View {
        NavigationStack(path: $router.channelsPath) {
            ChannelsScreen()
                .navigationDestination(for: Route.self) { route in
                    routeDestination(route)
                }
        }
    }

    private var searchTab: some View {
        NavigationStack(path: $router.searchPath) {
            OptionalCatalogueContent(title: "Search", search: true) { SearchScreen() }
                .navigationDestination(for: Route.self) { routeDestination($0) }
        }
    }

    private var watchlistTab: some View {
        NavigationStack(path: $router.watchlistPath) {
            LibraryScreen()
                .navigationDestination(for: Route.self) { route in
                    routeDestination(route)
                }
        }
    }

    private var calendarTab: some View {
        NavigationStack(path: $router.calendarPath) {
            OptionalMetadataContent { CalendarScreen() }
                .navigationDestination(for: Route.self) { routeDestination($0) }
        }
    }
    private var phoneNavigation: some View {
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        return PhoneNavigationBar(owner: owner, selection: router.selectedTab) { tab in
            if router.selectedTab == tab { router.popToRoot() }
            visited.insert(tab)
            router.selectedTab = tab
        }.id(owner)
    }

    private var settingsTab: some View {
        NavigationStack(path: $router.settingsPath) {
            Group {
                if let settingsRoot {
                    AppleFamilySettingsGuard { routeDestination(settingsRoot) }
                } else { SettingsScreen() }
            }
                .navigationDestination(for: Route.self) { route in
                    routeDestination(route)
                }
        }
    }

    // MARK: - Route Destination

    @ViewBuilder
    private func routeDestination(_ route: Route) -> some View {
        let destination = routeContent(route).applePersonalBackground()
        switch route {
        case .detail, .catalogueDetail, .episodeDetail, .playFromHome:
            destination
        default:
            destination.toolbar(.visible, for: .navigationBar)
        }
    }

    @ViewBuilder
    private func routeContent(_ route: Route) -> some View {
        switch route {
        case .playFromHome(let id, let type, let seed, let season, let episode):
            if let seed {
                DetailScreen(mediaId: "", mediaType: "", initialSeason: season, initialEpisode: episode,
                             autoStart: true, extensionJSON: seed, resolveCatalogue: true)
            } else {
                OptionalMetadataContent {
                    DetailScreen(mediaId: id, mediaType: type, initialSeason: season, initialEpisode: episode, autoStart: true)
                }
            }
        case .detail(let mediaId, let mediaType):
            OptionalMetadataContent { DetailScreen(mediaId: mediaId, mediaType: mediaType) }
        case .catalogueDetail(let seedJSON):
            DetailScreen(mediaId: "", mediaType: "", extensionJSON: seedJSON, resolveCatalogue: true)
        case .extensionCatalogue(let entry, let catalogue, let seedJSON, let filter):
            ExtensionCatalogueDestination(entry: entry, catalogue: catalogue, seedJSON: seedJSON, filter: filter)
        case .episodeDetail(let mediaId, let season, let episode, let autoPlay, let continuationToken):
            OptionalMetadataContent { DetailScreen(mediaId: mediaId, mediaType: "tv", initialSeason: season, initialEpisode: episode, autoStart: autoPlay, continuationToken: continuationToken) }
        case .home:
            OptionalCatalogueContent(title: "Home", personalHome: true) { HomeScreen() }
        case .catalog(let mediaType):
            OptionalCatalogueContent(title: mediaType == "tv" ? "TV Shows" : "Movies", type: mediaType == "tv" ? "series" : "movie") { CatalogScreen(mediaType: mediaType) }
        case .catalogCollection(let mediaType, let category):
            OptionalCatalogueContent(title: "Catalogues") { CatalogScreen(mediaType: mediaType, initialCategory: category) }
        case .channels:
            ChannelsScreen()
        case .channelsSettings:
            AppleFamilySettingsGuard { ChannelsSettingsScreen() }
        case .jellyfinLibrary:
            AppleJellyfinLibrary()
        case .channelPlayer(let url, let title):
            PlayerScreen(streamUrl: url, title: title, isLive: true)
        case .settings:
            SettingsScreen()
        case .settingsGroup(let group):
            SettingsScreen(group: group)
        case .continueWatching(let title, let scope):
            ContinueWatchingPage(title: title, scope: scope)
        case .yourShows:
            OptionalMetadataContent { YourShowsScreen() }
        case .libraryTools:
            AppleLibraryToolsScreen()
        case .libraryCollection(let kind):
            if kind == "sports" { AppleLibraryToolsScreen() }
            else {
            AppleLibraryBrowserView(kind: kind, openDetail: { row in
                router.navigate(to: .browse(row))
            }, openSetup: { setup in router.navigate(to: setup == "sports" || setup == "cloud" ? .addonManager : setup == "account" ? .account : setup == "requests" ? .automationConnections : .integrations) })
            }
        case .companion:
            AppleCompanionScreen()
        case .connectionCenter:
            SettingsScreen(group: .connections)
        case .person(let personId):
            OptionalMetadataContent { PersonScreen(personId: personId) }
        case .player(let streamUrl, let title, let fallbackUrl, let playbackToken):
            PlayerScreen(streamUrl: streamUrl, title: title, fallbackUrl: fallbackUrl, playbackToken: playbackToken)
        case .search:
            OptionalCatalogueContent(title: "Search", search: true) { SearchScreen() }
        case .seeAll(let title, let category, let mediaType):
            if ExtensionRuntimePolicy.shared.userMetadataOnly {
                SeeAllScreen(title: title, category: category, mediaType: mediaType)
            } else {
                OptionalCatalogueContent(title: title) { SeeAllScreen(title: title, category: category, mediaType: mediaType) }
            }
        case .watchlist:
            WatchlistScreen()
        case .downloads:
            DownloadScreen()
        case .downloadCatalogue:
            DownloadCatalogueScreen()
        case .downloadedShowDetail(let showTitle, let mediaId, let isMovie):
            DownloadedShowDetailScreen(showTitle: showTitle, mediaId: mediaId, isMovie: isMovie)
        case .calendar:
            OptionalMetadataContent { CalendarScreen() }
        case .discover:
            OptionalCatalogueContent(title: "Discover") { DiscoverScreen() }
        case .moodMatcher:
            OptionalCatalogueContent(title: "Discover") { MoodMatcherScreen() }
        case .stats:
            StatsScreen()
        case .profile:
            ProfileScreen()
        case .profileTab:
            ProfileTabScreen()
        case .provider(let providerId, let providerName):
            OptionalCatalogueContent(title: providerName) { ProviderCatalogScreen(providerId: providerId, providerName: providerName) }
        case .genreCatalog(let mediaType, let genreId, let genreName):
            OptionalCatalogueContent(title: genreName) { CatalogScreen(mediaType: mediaType, genreId: genreId, genreName: genreName) }
        case .login:
            LoginScreen()
        case .traktSettings:
            TraktSettingsScreen()
        case .simklSettings:
            SimklSettingsScreen()
        case .usenetSettings:
            UsenetSettingsScreen()
        case .addonManager, .pandaSetup, .setupWizard:
            AddonManagerScreen(initialURL: router.incomingExtensionURL ?? "", initialURLConsumed: { router.incomingExtensionURL = nil })
        case .integrations:
            IntegrationsScreen().applePremiumFeature(.sourceSetup)
        case .automationConnections:
            AutomationConnectionsScreen().applePremiumFeature(.sourceSetup)
        case .streamGroups:
            StreamGroupsScreen()
        case .homeLayout:
            HomeLayoutScreen()
        case .ratingSettings:
            RatingSettingsScreen()
        case .regexPatterns:
            RegexPatternsScreen()
        case .mdbListSettings:
            MdbListSettingsScreen()
        case .cardStyleSettings:
            CardStyleSettingsScreen()
        case .streamingServices:
            StreamingServicesScreen()
        case .nowStreaming:
            NowStreamingBrowseScreen()
        case .webReplays:
            WebReplayBrowserScreen()
        case .webReplaySettings:
            AppleWebReplaySettings()
        case .webReplay(let id):
            WebReplayDetailScreen(id: id)
        case .customSectionEditor:
            CustomSectionEditorScreen()
        case .playbackSettings:
            SettingsScreen(group: .playback)
        case .diagnostics:
            DiagnosticsScreen()
        case .privacyPolicy:
            PrivacyPolicyScreen()
        case .backupSync:
            BackupSyncScreen().applePremiumFeature(.sourceSetup)
        case .account:
            AccountScreen()
        case .devices:
            DevicesScreen()
        case .manageDevices:
            ManageDevicesScreen()
        case .deviceLimitReached:
            DeviceLimitReachedScreen()
        case .legal:
            LegalScreen()
        case .transferSend:
            SecretsTransferSendScreen().applePremiumFeature(.sourceSetup)
        case .transferReceive:
            SecretsTransferReceiveScreen().applePremiumFeature(.sourceSetup)
        case .transferDiagnostics:
            TransferDiagnosticsScreen()
        }
    }
}

private struct PhoneTabActiveKey: EnvironmentKey {
    static var defaultValue: Bool { true }
}
extension EnvironmentValues {
    var phoneTabActive: Bool {
        get { self[PhoneTabActiveKey.self] }
        set { self[PhoneTabActiveKey.self] = newValue }
    }
}

private extension View {
    func phoneTabVisible(_ visible: Bool) -> some View {
        opacity(visible ? 1 : 0).allowsHitTesting(visible).accessibilityHidden(!visible).zIndex(visible ? 1 : 0)
            .environment(\.phoneTabActive, visible)
            .transformPreference(PhoneNavigationHiddenKey.self) {
                if !visible { $0 = false }
            }
    }
}

struct PhoneNavigationHiddenKey: PreferenceKey {
    static let defaultValue = false
    static func reduce(value: inout Bool, nextValue: () -> Bool) { value = value || nextValue() }
}
/// The floating controls occupy their own row above the content viewport.
/// Only the controls have material; no full-width bar covers the hero artwork.
struct PhoneHomeRootHeader<Trailing: View>: View {
    var showSearch = false
    @ViewBuilder let trailing: () -> Trailing
    @Environment(AppRouter.self) private var router
    var body: some View {
        Group {
            if showSearch {
                HStack(spacing: 12) {
                    Button { router.navigate(to: .search) } label: {
                        Label("Search", systemImage: "magnifyingglass")
                            .foregroundStyle(.secondary).lineLimit(1)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.horizontal, 14).frame(minHeight: 44)
                            .background(.regularMaterial, in: Capsule())
                    }.buttonStyle(.plain)
                        .accessibilityLabel("Search movies, shows and people")
                        .accessibilityIdentifier("home.search")
                    PhoneHomeSelector().fixedSize()
                }
            } else {
                HStack(spacing: 10) {
                    ViewThatFits(in: .horizontal) {
                        TorveBrandmark().frame(width: 92, height: 30)
                        TorveBrandmark().frame(width: 68, height: 24)
                    }.accessibilityLabel("Browse")
                    Spacer(minLength: 0)
                    PhoneHomeSelector().layoutPriority(1)
                    Spacer(minLength: 0)
                    trailing()
                }
            }
        }.frame(maxWidth: .infinity).frame(height: 44).padding(.horizontal, 16).padding(.vertical, 4)
            .accessibilityIdentifier("home.contentHeader")
            #if DEBUG
            .onAppear { AppleGRootMetrics.header() }
            .background {
                GeometryReader { geometry in
                    Color.clear.onAppear { AppleGRootMetrics.headerFrame = geometry.frame(in: .global) }
                        .onChange(of: geometry.frame(in: .global)) { _, frame in AppleGRootMetrics.headerFrame = frame }
                }
            }
            #endif
    }
}

struct PhoneHomeSelector: View {
    @Environment(AppRouter.self) private var router
    var body: some View {
        HStack(spacing: 0) {
            choice(.movies, "Movies", "film", "movies")
            choice(.tvShows, "TV Shows", "tv", "shows")
        }
        .accessibilityElement(children: .contain).accessibilityLabel("Browse")
        .accessibilityIdentifier("home.contentSelector")
    }
    private func choice(_ tab: AppTab, _ title: String, _ icon: String, _ identifier: String) -> some View {
        let selected = router.selectedTab == tab
        return Button { router.selectedTab = tab } label: {
            Text(LocalizedStringKey(title)).font(.subheadline.weight(.semibold))
                .lineLimit(1).minimumScaleFactor(0.7)
                .padding(.horizontal, 9).frame(minWidth: 44, minHeight: 44)
                .foregroundStyle(selected ? AppleAccessTheme.accent : .primary.opacity(0.78))
                .overlay(alignment: .bottom) {
                    if selected { Capsule().fill(AppleAccessTheme.accent).frame(width: 28, height: 3).padding(.bottom, 2) }
                }
            .contentShape(Rectangle())
        }.buttonStyle(.plain).accessibilityLabel(LocalizedStringKey(title))
            .accessibilityAddTraits(selected ? .isSelected : [])
            .accessibilityIdentifier("home.content." + identifier)
    }
}
