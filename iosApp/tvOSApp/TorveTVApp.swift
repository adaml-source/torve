import SwiftUI
import AVKit
import BackgroundTasks
import shared

@main
struct TorveTVApp: App {
    @Environment(\.scenePhase) private var tvPhase
    @StateObject private var preferences = ApplePreferencesStore.shared
    init() {
        ExtensionRuntimePolicy.shared.userManagedOnly = true
        ExtensionRuntimePolicy.shared.userMetadataOnly = true
        AppleArtworkProviderPolicy.userManagedOnly = true
        ExtensionRuntimePolicy.shared.optionalMetadataExtensions = true
        #if DEBUG && targetEnvironment(simulator)
        TVJellyfinSimulatorTunnel.installIfConfigured()
        #endif
        #if DEBUG
        if ProcessInfo.processInfo.arguments.contains("--torve-community-review") { AppleCommunityBackendIsolation.install() }
        if ProcessInfo.processInfo.arguments.contains("--torve-tvos-catchup-review") || ProcessInfo.processInfo.arguments.contains(where: { $0.hasPrefix("--torve-connected-audit=") || $0.hasPrefix("--torve-tv-gallery=") || $0.hasPrefix("--torve-focus-preview-review=") }) {
            TVCatchupBackendIsolation.install()
        }
        #endif
        IosPlatformModuleKt.initializeIosApp(storage: IOSKeychainSecretStore(), deviceInfo: IOSDeviceIdProvider(), transferEngine: IOSTransferCryptoEngine())
        AppleViewModels.shared.enableLiveLineupMaintenance()
        TVLiveMaintenance.register()
        AppleNewsPlayback.shared.player = AppleNewsServerPlayer.shared
        AppleAISharingPermission.install()
        _ = AppleNetworkMonitor.shared
    }
    var body: some Scene {
        WindowGroup {
            Group {
            #if DEBUG
            if let route = ProcessInfo.processInfo.arguments.first(where: { $0.hasPrefix("--torve-tv-server-review=") }),
               let service = TVLibraryService.allCases.first(where: { $0.rawValue.lowercased() == route.split(separator: "=").last.map(String.init) }) {
                TVServerParityReview(service: service).environment(\.locale, Locale(identifier: preferences.state.appLanguage.code))
            } else if let route = ProcessInfo.processInfo.arguments.first(where: { $0.hasPrefix("--torve-connected-audit=") }) {
                AppleSubscriptionGate { AppleFamilyGate { TVPageAudit(route: String(route.dropFirst("--torve-connected-audit=".count))) } }
                    .environment(\.locale, Locale(identifier: preferences.state.appLanguage.code))
            } else if ProcessInfo.processInfo.arguments.contains(where: { $0.hasPrefix("--torve-focus-preview-review=") }) {
                TVFocusPreviewReview().preferredColorScheme(preferences.colorScheme)
            } else if ProcessInfo.processInfo.arguments.contains("--torve-german-proof") {
                TVGermanProofReview().preferredColorScheme(.dark)
            } else if ProcessInfo.processInfo.arguments.contains("--torve-tv-status-review") {
                TVStatusReview()
            } else if ProcessInfo.processInfo.arguments.contains("--torve-community-review") {
                AppleCommunityReview()
            } else if ProcessInfo.processInfo.arguments.contains("--torve-apple-device-review") {
                AppleSubscriptionContractReview()
            } else if ProcessInfo.processInfo.arguments.contains("--torve-content-refinements-review") {
                TVContentRefinementsReview()
            } else if ProcessInfo.processInfo.arguments.contains("--torve-tv-retained-player-review") {
                TVPlaybackRetentionReview()
            } else if ProcessInfo.processInfo.arguments.contains("--torve-local-player-review") {
                ApplePlayerView(url: "http://127.0.0.1:18174/playback.mp4", title: "Original local audio and subtitle check")
            } else if ProcessInfo.processInfo.arguments.contains("--torve-appearance-review") {
                TVFeatureReview()
                    .environment(\.locale, Locale(identifier: preferences.state.appLanguage.code))
            } else if ProcessInfo.processInfo.arguments.contains("--torve-tvos-catchup-review") {
                TVFeatureReview().preferredColorScheme(ProcessInfo.processInfo.arguments.contains("--torve-audit-light") ? .light : .dark)
                    .environment(\.locale, Locale(identifier: preferences.state.appLanguage.code))
            } else if let mode = ProcessInfo.processInfo.arguments.first(where: { $0.hasPrefix("--torve-visual-review=") }) {
                AppleVisualReview(detail: mode.hasSuffix("detail")).preferredColorScheme(.dark)
            } else if ProcessInfo.processInfo.arguments.contains("--torve-functional-review") {
                TelevisionRoot().preferredColorScheme(preferences.colorScheme)
                    .environment(\.locale, Locale(identifier: preferences.state.appLanguage.code))
            } else {
                AppleSubscriptionGate { AppleFamilyGate { TelevisionRoot() } }.preferredColorScheme(preferences.colorScheme).environment(\.locale, Locale(identifier: preferences.state.appLanguage.code))
            }
            #else
            AppleSubscriptionGate { AppleFamilyGate { TelevisionRoot() } }.preferredColorScheme(preferences.colorScheme).environment(\.locale, Locale(identifier: preferences.state.appLanguage.code))
            #endif
            }.modifier(TVPageDefaults()).tvRetainedPlayback()
                .onChange(of: tvPhase, initial: true) { _, phase in
                    if phase == .background { TVLiveMaintenance.schedule() }
                }
        }
    }
}

/// Use the same account-scoped, playback-aware maintenance pass as iOS.
/// Schedule before suspension and check again when tvOS brings Torve back.
private enum TVLiveMaintenance {
    private static let identifier = "com.torve.liveGuide"
    static let lineup = Notification.Name("TorveTVLineupUpdated")
    static let guide = Notification.Name("TorveTVGuideUpdated")
    @MainActor private static var activePass: Closeable?

    static func register() {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: identifier, using: .main) { task in
            guard let processing = task as? BGProcessingTask else {
                task.setTaskCompleted(success: false)
                return
            }
            schedule()
            let work = AppleViewModels.shared.refreshDueGuides(restoreSession: true, lineupUpdated: publishLineup, updated: publishGuide) { success in
                processing.expirationHandler = nil
                processing.setTaskCompleted(success: success.boolValue)
            }
            processing.expirationHandler = { work.close() }
        }
    }

    static func schedule() {
        BGTaskScheduler.shared.getPendingTaskRequests { requests in
            guard !requests.contains(where: { $0.identifier == identifier }) else { return }
            let request = BGProcessingTaskRequest(identifier: identifier)
            request.requiresNetworkConnectivity = true
            request.earliestBeginDate = Date(timeIntervalSinceNow: 3600)
            do { try BGTaskScheduler.shared.submit(request) }
            catch { print("[Live TV] Background scheduling unavailable. Will check on activation.") }
        }
    }

    private static func publishLineup(_ id: String) {
        NotificationCenter.default.post(name: lineup, object: id)
    }

    private static func publishGuide(_ id: String) {
        NotificationCenter.default.post(name: guide, object: id)
    }

    @MainActor static func checkWhileActive() {
        guard activePass == nil else { return }
        activePass = AppleViewModels.shared.refreshDueGuides(restoreSession: false, lineupUpdated: publishLineup, updated: publishGuide) { _ in
            activePass = nil
        }
    }
}

struct TVRating: Decodable { let provider: String; let value: String }
struct TVProgramme: Decodable, Identifiable {
    let id: String; let title: String; let start: Int64; let end: Int64; let description: String; let replay: Bool
    let displayStart: Int64?; let displayEnd: Int64?
}
struct TVRow: Decodable, Identifiable {
    let id: String
    let title: String
    let subtitle: String
    let artwork: String?
    let mediaType: String
    let season: Int
    let episode: Int
    let progress: Float
    let targetId: String
    let backdrop: String?
    let logo: String?
    let overview: String?
    let ratings: [TVRating]
    let watched: Bool
    let favorite: Bool
    let programmes: [TVProgramme]
    let status: String
    let year: Int?
    var airDate: String? = nil
    var watchedAt: Int64? = nil
    var remainingEpisodes: Int? = nil
    var channelNumber: Int? = nil
    var minutes: Int? = nil
    var imdbVotes: Int? = nil
}
private struct TVSearchResultSection: Identifiable {
    let id: String
    let title: LocalizedStringKey?
    let rows: [TVRow]

    func rowID(_ index: Int) -> String { "search.row.\(id).\(index)" }
}

private struct TVShelf: Decodable, Identifiable { let id: String; let title: String; let items: [TVRow]; let section: String; let emptyMessage: String; var presetId: String? = nil }
private struct TVSnapshot: Decodable {
    var collectionId: Int32?
    var collectionName: String?
    var screen = "home"
    var title = "Torve"
    var busy = true
    var error: String?
    var shelves: [TVShelf] = []
    var rows: [TVRow] = []
    var groups: [String] = []
    var selectedGroup: String?
    var artwork: String?
    var logo: String?
    var overview: String?
    var featuredHeroEnabled = true
    var hero: TVRow?
    var catalogueFeatured: [TVRow] = []
    var sources: [TVRow] = []
    var seasonNumbers: [Int] = []
    var playerUrl: String?
    var playbackToken: String?
    var signedIn = false
    var playerFallback: String?
    var selectedSeason = 1
    var primaryPlayLabel = "Play"
    var inWatchlist = false
    var watched = false
    var favorite = false
    var canRequest = false
    var libraryStatus: String?
    var cast: [TVRow] = []
    var ratings: [TVRating] = []
    var trailer: String?
    var playlists: [TVRow] = []
    var selectedPlaylist: String?
    var channelMode = "live"
    var guideRevision: Int64?
    var guideStartMs: Int64?
    var guideEndMs: Int64?
    var channelCountries: [String: String]?
    var channelCounts: [String: Int]?
    var showAdultChannels: Bool?
    var liveQuality: String?
    var liveEvents: String?
    var liveSort: String?
    var guideLoading: Bool?
    var selectedCountry: String?
    var hiddenGroups: [String] = []
    var allGroups: [String] = []
    var message: String?
    var aiSearchEnabled = false
    var sourcePickerVisible = false
    var related: TVShelf?
    var relatedBusy = false
    var relatedError: String?
    var detailId: String?
    var detailType = "movie"
    var hideUnwatchedSpoilers = false
}

@MainActor private final class TelevisionModel: ObservableObject {
    let presenter = AppleViewModels.shared.television()
    @Published var snapshot = TVSnapshot()
    @Published var decodingError: String?
    private var collector: Closeable?
    lazy var detailStore = DetailViewModelWrapper(viewModel: presenter.detailViewModel())
    private var selectedSource: ParsedStream?
    private var selectedSourceOwner = ""
    private var artworkTask: Task<Void, Never>?
    private var artworkPlan: [AppleArtworkRequest] = []
    private func warmArtwork(_ value: TVSnapshot) {
        guard ["home", "movies", "shows"].contains(value.screen) else { artworkTask?.cancel(); artworkPlan = []; return }
        var plan: [AppleArtworkRequest] = []
        func append(_ address: String?, pixels: Int = 1600) {
            if let address, let url = URL(string: address) { plan.append(AppleArtworkRequest(url: url, maxPixelSize: pixels)) }
        }
        append(value.hero?.backdrop ?? value.artwork); append(value.hero?.logo ?? value.logo)
        for shelf in value.shelves.filter({ !$0.items.isEmpty }).prefix(2) {
            let landscape = ApplePreferencesStore.shared.style(presetID: shelf.presetId).size.orientation == .landscape
            for row in shelf.items.prefix(6) {
                append(landscape ? row.backdrop ?? row.artwork : row.artwork,
                    pixels: landscape ? 1600 : AppleArtworkRequest.posterPixels)
            }
        }
        guard plan != artworkPlan else { return }
        artworkPlan = plan; artworkTask?.cancel()
        artworkTask = Task(priority: .userInitiated) { await AppleArtworkCache.shared.prefetch(plan) }
    }
    func selectSource(_ source: ParsedStream) {
        selectedSource = source
        selectedSourceOwner = AppleViewModels.shared.nativeFeatures().owner()
        if source.accelerationProvenanceKind == .usenetNzbdav { detailStore.selectUsenetSource(source) }
        else { detailStore.resolveStream(source) }
    }
    init() {
        collector = FlowCollectorHelper.shared.collect(flow: presenter.state) { [weak self] value in
            guard let json = value as? String, let data = json.data(using: .utf8) else { return }
            Task { @MainActor [weak self] in
                do {
                    let value = try JSONDecoder().decode(TVSnapshot.self, from: data)
                    if let self, let source = self.selectedSource, let address = value.playerUrl,
                       address != self.snapshot.playerUrl, let url = URL(string: address),
                       self.selectedSourceOwner == AppleViewModels.shared.nativeFeatures().owner() {
                        AppleSourceTrackCache.shared.associate(stream: source, url: url, owner: self.selectedSourceOwner)
                    }
                    if value.screen != "detail" { self?.selectedSource = nil }
                    self?.warmArtwork(value)
                    self?.snapshot = value; self?.decodingError = nil
                }
                catch { self?.decodingError = "Could not display this page. Return to the menu and try again." }
            }
        }
        presenter.activate(destination: "home")
    }
    deinit { artworkTask?.cancel(); collector?.close(); presenter.close() }
}

private struct TVPlayback: Identifiable {
    let id = UUID()
    let url: URL
    let title: String
    let token: String?
    let fallback: String
}

private struct TVSeeAllPage: Identifiable, Hashable {
    let id: String
    let title: String
    var mediaType: String? = nil
}

struct TelevisionRoot: View {
    let initialItem: MediaItem?
    let initialMediaId: String?
    let initialMediaType: String
    let initialSeason: Int
    let initialEpisode: Int
    let initialDestination: String?
    init(initialItem: MediaItem? = nil, initialMediaId: String? = nil, initialMediaType: String = "movie", initialSeason: Int = 0, initialEpisode: Int = 0, initialDestination: String? = nil) {
        self.initialItem = initialItem; self.initialMediaId = initialMediaId; self.initialMediaType = initialMediaType
        self.initialSeason = initialSeason; self.initialEpisode = initialEpisode
        self.initialDestination = initialDestination
    }
    @StateObject private var model = TelevisionModel()
    @StateObject private var navigationProfiles = TVProfilesStore()
    @Environment(\.scenePhase) private var scenePhase
    @State private var menuOpen = true
    @State private var selectedMenu = "home"
    @State private var didInitializeNavigation = false
    @State private var genreScrollTarget: String?
    @State private var requestedShelfID: String?
    @State private var pendingShelfFocus: String?
    @State private var retainedCatalogueScope = ""
    @State private var retainedCatalogueShelves: [TVShelf] = []
    @State private var query = ""
    @State private var playback: TVPlayback?
    @State private var showPlaybackAccess = false
    @State private var showLogin = false
    @State private var showSubscription = false
    @State private var showPlaylist = false
    @State private var provider = "REAL_DEBRID"
    @State private var email = ""
    @State private var password = ""
    @State private var loginError: String?
    @State private var addPlaylistAfterSettings = false
    @State private var connectionTests = false
    @ObservedObject private var serviceHealth = TVProviderHealthStore.shared
    @State private var directTests = false
    @State private var settingsVisit = 0
    @State private var showSettings = false
    @State private var showNowStreaming = false
    @StateObject private var webReplays = AppleWebReplayStore()
    @State private var showWebReplayBrowse = false
    @State private var webReplaySelection: AppleReplaySelection?
    @State private var webReplaySettingsAfterBrowse = false
    @State private var streamingSettingsAfterBrowse = false
    @State private var showProfiles = false
    @State private var familyAfterProfiles = false
    @State private var settingsSection = "Connections"
    @State private var showLibraryTools = false
    @State private var librarySearch = false
    @State private var libraryQuery = ""
    @State private var lastLibraryCard: String?
    @State private var showJellyfin = false
    @State private var browseDestination: String?
    @State private var trailer = false
    @State private var personID: String?
    @State private var pendingNext: ApplePlaybackIdentity?
    @State private var pendingChannel: Int32?
    @State private var heroRow: TVRow?
    @State private var homeSlideID: String?
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
    @State private var sourceSort = "DEFAULT"
    @State private var sourceQuality = ""
    @State private var cachedOnly = false
    @State private var channelQuery = ""
    @State private var showSearchFilters = false
    @State private var searchType = ""
    @State private var searchGenre = ""
    @State private var historyRevision = 0
    @State private var searchOrder = "RELEVANCE"
    @State private var searchTool = "Filters"
    @State private var searchRuntime = ""
    @State private var availability = ""
    @State private var voteMinimum = ""
    @State private var languageFilter = ""
    @State private var libraryOwner = ""
    @State private var libraryResults:[String:[String]] = [:]
    @State private var checkedAudio:Set<String> = []
    @State private var checkingLibrary = false
    @State private var initializedSearchOrder = false
    @State private var minimumRating = ""
    @State private var yearFrom = ""
    @State private var yearTo = ""
    @State private var libraryMode = "watchlist"
    @State private var libraryService: TVLibraryService?
    @State private var calendar = false
    @State private var detailSection = ""
    @State private var embyLookup: AppleEmbyTitleLookup?
    @State private var jellyfinLookup: AppleJellyfinTitleLookup?
    @State private var plexAvailability: (key: String, value: PlexCatalogAvailability)?
    @State private var plexLanguageLookup: (key: String, title: [String], episodes: [Int: [String]])?
    @State private var shelfLastFocus: [String: String] = [:]
    @State private var leadingShelfPosterFocused = false
    @State private var genreHeroRow: TVRow?
    @State private var seerrTitle: TVSeerrTitleSelection?
    @State private var showOverview = false
    @State private var showPersonalRating = false
    @State private var continueManagementItem: MediaItem?
    @State private var continueManagementNextFocus: String?
    @State private var showCollectionChooser = false
    @State private var fullDetailSynopsis: ApplePlaybackSynopsis?
    @State private var detailSynopsisTruncated = false
    @State private var seeAllPage: TVSeeAllPage?
    @StateObject private var searchGrid = ApplePosterGridState(page: "search")
    @StateObject private var libraryGrid = ApplePosterGridState(page: "library")
    @State private var searchGridWidth: CGFloat = 0
    @State private var homeShelfWidth: CGFloat = 1500
    @State private var searchVisibleRow: String?
    #if DEBUG
    @State private var galleryScrollTarget: String?
    #endif
    @FocusState private var focus: String?
    @State private var savedFocus: String?
    @State private var pendingDetailReturn: String?
    @State private var detailHistory: [(id: String, type: String, focus: String, section: String, season: Int)] = []
    @State private var detailOriginFocus: String?
    private let amber = AppleAccessTheme.accent
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var personalBackground = AppleBackgroundStore.shared
    @ObservedObject private var focusPreview = TVFocusPreviewStore.shared
    @ObservedObject private var posterMetadata = TVFocusPreviewMetadata.shared
    @ObservedObject private var catalogueConfiguration = ExtensionCardRatingsConfiguration.shared
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dismiss) private var dismiss

    private var content: some View {
        ZStack(alignment: .leading) {
            if model.snapshot.screen == "detail" {
                AppleTVDetailArtwork(url: detailArtworkURL, useArtworkColors: personalBackground.preset == .standard)
            } else {
                AppleAppBackground()
                if personalBackground.preset == .standard && !["search","connections"].contains(model.snapshot.screen) && !hasBrowseSideHero, let art = backgroundArtwork {
                    GeometryReader { geometry in
                        AppleCachedImage(url: URL(string: art)) { image in image.resizable().scaledToFill() } placeholder: { Color.clear }
                            .frame(width: geometry.size.width, height: geometry.size.height).clipped()
                        LinearGradient(colors: [AppleAccessTheme.background.opacity(0.93), AppleAccessTheme.background.opacity(0.05)], startPoint: .leading, endPoint: .trailing)
                        LinearGradient(stops: [.init(color: .clear, location: 0.28), .init(color: AppleAccessTheme.background.opacity(0.52), location: 0.53), .init(color: AppleAccessTheme.background, location: 0.8)], startPoint: .top, endPoint: .bottom)
                    }.ignoresSafeArea()
                }
            }
            VStack(alignment: .leading, spacing: 16) {
                if model.snapshot.screen != "detail" {
                    sidebar
                        // Exclude the header from a sideways focus search at a shelf boundary.
                        // Back and the explicit Up route re-enable it before requesting focus.
                        .disabled(leadingShelfPosterFocused && !menuOpen && !voiceOver)
                    if ["movies", "shows"].contains(model.snapshot.screen) { browseTypes }
                }
                page.frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            }.padding(model.snapshot.screen == "detail" ? TVLayout.pageInset : 0)
                .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width in
                    if width > 0 { homeShelfWidth = width - 72 }
                }
        }
        .tint(amber)
        .fullScreenCover(item: $webReplaySelection, onDismiss: restoreFocus) { selected in
            AppleWebReplayDetail(id: selected.id)
        }
        .fullScreenCover(isPresented: $showNowStreaming, onDismiss: {
            if streamingSettingsAfterBrowse {
                streamingSettingsAfterBrowse = false
                settingsSection = "Streaming Services"; showSettings = true
            }
        }) {
            TVNowStreamingBrowse(configure: {
                streamingSettingsAfterBrowse = true; showNowStreaming = false
            }, open: { item in
                showNowStreaming = false
                model.presenter.openItem(item: item, season: 0, episode: 0, autoPlay: false)
                focus = "play"
            })
        }
        .task(id: AppleViewModels.shared.nativeFeatures().owner()) { AppleBackgroundStore.shared.activate(owner: AppleViewModels.shared.nativeFeatures().owner()) }
        #if DEBUG
        .task { await captureGalleryDestination() }
        .task {
            guard ProcessInfo.processInfo.arguments.contains("--torve-standard-browse-review"),
                  ["movies", "shows"].contains(initialDestination ?? ""),
                  !ProcessInfo.processInfo.arguments.contains("--torve-grid-caption-review") else { return }
            for _ in 0..<120 {
                if model.snapshot.screen == initialDestination, let shelf = catalogShelves.first, !shelf.items.isEmpty { focusShelfCard(shelf); return }
                do { try await Task.sleep(for: .milliseconds(250)) } catch { return }
            }
        }
        .task {
            guard ProcessInfo.processInfo.arguments.contains("--torve-grid-caption-review") else { return }
            // Enter through the production catalogue route so extension-backed
            // rows use their retained seed and continuation, just as on Select.
            for _ in 0..<120 {
                if model.snapshot.screen == "shows", let shelf = catalogShelves.first(where: shelfHasSeeAll) {
                    openShelfSeeAll(shelf); return
                }
                do { try await Task.sleep(for: .milliseconds(250)) } catch { return }
            }
        }
        #endif
        .task(id: scenePhase) {
            guard scenePhase == .active else { return }
            do {
                try await Task.sleep(for: .seconds(5))
                while !Task.isCancelled {
                    TVLiveMaintenance.checkWhileActive()
                    try await Task.sleep(for: .seconds(3600))
                }
            } catch { return }
        }
        .onReceive(NotificationCenter.default.publisher(for: TVLiveMaintenance.lineup)) { update in
            if let id = update.object as? String { model.presenter.backgroundLineupReady(playlistId: id) }
        }
        .onReceive(NotificationCenter.default.publisher(for: TVLiveMaintenance.guide)) { update in
            if let id = update.object as? String { model.presenter.backgroundGuideReady(playlistId: id) }
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { model.presenter.refreshVisibleWatchlist() }
        }
        .onAppear {
            guard !didInitializeNavigation else { return }
            didInitializeNavigation = true
            if initialDestination == nil && initialItem == nil && initialMediaId == nil { focus = "menu_home" }
            #if DEBUG
            #if targetEnvironment(simulator)
            if SimulatorViewingHistory.enabled {
                if let request = ProcessInfo.processInfo.arguments.first(where: { $0.hasPrefix("--review-search-settings=") }) {
                    let target=String(request.dropFirst("--review-search-settings=".count))
                    menuOpen=false
                    if ["search","filters"].contains(target) {
                        selectedMenu="search";model.presenter.activate(destination:"search");focus="query"
                        Task { @MainActor in
                            try? await Task.sleep(for:.milliseconds(900))
                            if selectedMenu=="search" { runSearch("Dune") }
                        }
                        if target=="filters" { drawer("Filters") }
                    } else {
                        directTests = target == "connections"
                        selectedMenu="connections";model.presenter.activate(destination:"connections")
                    }
                    return
                }
                let page = SimulatorViewingHistory.page
                let route = page == "calendar" ? "yourshows" : page
                menuOpen = false
                selectedMenu = route
                if page == "calendar" { calendar = true; model.presenter.showsCalendar(enabled: true) }
                model.presenter.activate(destination: route)
                focus = page == "library" ? "library_tab_watchlist" : page == "calendar" ? "shows_tab_calendar" : page == "search" ? "query" : page == "channels" ? "channels_live" : "menu_home"
                return
            }
            #endif
            if ProcessInfo.processInfo.arguments.contains("--torve-tvos-catchup-review"),
               let flag = ProcessInfo.processInfo.arguments.first(where: { $0.hasPrefix("--torve-tv-library=") }) {
                libraryMode = flag.hasSuffix("history") ? "history" : "continue"
                selectedMenu = "library"; menuOpen = false
                model.presenter.libraryTab(value: libraryMode); focus = "library_tab_\(libraryMode)"
                return
            }
            #endif
            if let initialDestination {
                selectedMenu = initialDestination; menuOpen = false
                model.presenter.activate(destination: initialDestination); focus = "query"
                #if DEBUG
                if initialDestination == "library" {
                    if let flag = ProcessInfo.processInfo.arguments.first(where: { $0.hasPrefix("--torve-library-layout-review=") }),
                       let tab = flag.split(separator: "=").last, ["watchlist", "favorites", "continue", "history"].contains(String(tab)) {
                        libraryMode = String(tab); model.presenter.libraryTab(value: libraryMode)
                    }
                    focus = "library_tab_" + libraryMode
                }
                #endif
            }
            if let initialItem { menuOpen = false; model.presenter.openItem(item: initialItem, season: 0, episode: 0, autoPlay: false); focus = "play" }
            else if let initialMediaId { menuOpen = false; model.presenter.open(mediaId: initialMediaId, type: initialMediaType, season: Int32(initialSeason), episode: Int32(initialEpisode), autoPlay: false); focus = "play" }
        }
        .buttonStyle(AppleAccessButtonStyle())
        .onContentLanguageChange { model.presenter.refreshLocalizedContent() }
        .task(id: AppleViewModels.shared.nativeFeatures().owner()) {
            // Settings can initialize before the saved account session restores.
            // Reload for the active owner so connected services appear on launch.
            preferences.vm.refreshSettings()
            focusPreview.activate()
            navigationProfiles.vm.loadProfiles()
            await TVEpisodeReminders.shared.activate(owner: AppleViewModels.shared.nativeFeatures().owner())
        }
        .animation(reduceMotion ? nil : .easeInOut(duration: 0.2), value: menuOpen)
        .onExitCommand(perform: exitAction)
        .onChange(of: activeHomeSlide?.id, initial: true) { previous, current in
            if previous == nil, current != nil, focus == nil || focus == "menu_home" {
                focus = "home_resume"
            } else if current == nil && (focus == "home_resume" || focus == "home_details") {
                focus = "menu_home"
            }
        }
        .onChange(of: focus) { _, value in
            #if DEBUG
            if ProcessInfo.processInfo.arguments.contains("--torve-standard-browse-review") {
                TVExpandedReceipt.write("catalogue-focus.json", ["focus": value ?? "", "screen": model.snapshot.screen,
                    "requested": requestedShelfID ?? "", "pending": pendingShelfFocus ?? "",
                    "shelves": catalogShelves.map { ["id": $0.id, "focus": shelfCardFocus($0) ?? ""] }])
            }
            #endif
            if let value, let shelf = catalogShelves.first(where: { shelf in value == shelf.id + ".seeAll" || shelf.items.contains { value == "\(shelf.id)_\($0.id)" } }) {
                shelfLastFocus[shelf.id] = value
                leadingShelfPosterFocused = shelf.items.first.map { value == "\(shelf.id)_\($0.id)" } ?? false
            } else {
                leadingShelfPosterFocused = false
            }
            if let value, value.hasPrefix("menu_") {
                menuOpen = true
            }
            else if value != nil { menuOpen = false }
            if let value, model.snapshot.screen != "detail", model.snapshot.screen != "channels", !value.hasPrefix("search_cast_") {
                heroRow = (catalogShelves.flatMap { $0.items } + model.snapshot.rows).first { value.hasSuffix("_\($0.id)") }
            }
        }
        .onReceive(iOSSyncCoordinator.shared.inboundEvents.receive(on: RunLoop.main)) { event in
            switch event {
            case .searchPush(let value, _, _): selectedMenu = "search"; heroRow = nil; query = value; model.presenter.activate(destination: "search"); model.presenter.query(value: value); focus = "query"
            case .playbackIntent(let id, _, _, let type, _, _, _): savedFocus = focus; model.presenter.open(mediaId: id, type: type == "tv" ? "tv" : "movie", season: 0, episode: 0, autoPlay: false); focus = "play"
            case .settingsPush: break
            }
        }
        .onChange(of: model.snapshot.related?.items.map { $0.id } ?? []) { _, _ in
            guard let pendingDetailReturn, model.snapshot.detailId == pendingDetailReturn,
                  model.snapshot.related?.items.contains(where: { savedFocus == "related_\($0.id)" }) == true else { return }
            self.pendingDetailReturn = nil
            restoreFocus()
        }
        .onChange(of: preferences.state.tmdbCatalogueEnabled) { _, _ in model.presenter.refreshMetadataSelection() }
        .onChange(of: catalogueSnapshotKey, initial: true) { _, _ in
            guard ["movies", "shows"].contains(model.snapshot.screen) else {
                retainedCatalogueScope = ""; retainedCatalogueShelves = []; return
            }
            let shelves = sourceCatalogShelves
            retainedCatalogueScope = catalogueScope; retainedCatalogueShelves = shelves
        }
        .onChange(of: model.snapshot.screen) { _, _ in
            requestedShelfID = nil; pendingShelfFocus = nil; genreScrollTarget = nil
        }
        .onChange(of: model.snapshot.sourcePickerVisible) { _, visible in
            if !visible && model.snapshot.screen == "detail" { restoreFocus() }
        }
        .onReceive(NotificationCenter.default.publisher(for: .torvePlaybackProgressSaved)) { _ in
            if playback == nil && model.snapshot.screen == "detail" { model.presenter.detailViewModel().refreshWatchState(preserveSelectedSeason: false) }
        }
        .onChange(of: model.snapshot.playerUrl) { _, value in
            if let value, let url = URL(string: value), ["http", "https"].contains(url.scheme?.lowercased() ?? "") {
                savedFocus = focus
                playback = TVPlayback(url: url, title: model.snapshot.title, token: model.snapshot.playbackToken, fallback: model.snapshot.playerFallback ?? "")
            }
        }
        .task(id: jellyfinLookupKey) {
            let key = jellyfinLookupKey
            let result = await AppleJellyfinTitleLookup.load(key: key, item: model.presenter.detailItem())
            if !Task.isCancelled, key == jellyfinLookupKey { jellyfinLookup = result }
        }
        .task(id: embyLookupKey) {
            let key = embyLookupKey
            let result = await AppleEmbyTitleLookup.load(key: key, item: model.presenter.detailItem())
            if !Task.isCancelled, key == embyLookupKey { embyLookup = result }
        }
        .task(id: plexAvailabilityKey) { await loadPlexAvailability() }
    }

    var body: some View {
        NavigationStack {
            content.toolbar(.hidden, for: .navigationBar)
                .navigationDestination(item: $seeAllPage) { page in
                    AppleSeeAllScreen(title: page.title, category: page.id, mediaType: page.mediaType, showsTitle: false)
                        .id(page.id).modifier(TVLibraryNavigationChrome(title: page.title))
                        .toolbar(.visible, for: .navigationBar)
                        .navigationBarBackButtonHidden()
                        .toolbar { ToolbarItem(placement: .topBarLeading) {
                            Button { seeAllPage = nil } label: { Image(systemName: "chevron.left") }
                                .accessibilityLabel("Back")
                                .accessibilityIdentifier("seeAll.back")
                        } }
                        .onExitCommand { seeAllPage = nil }
                }
                .navigationDestination(isPresented: $showWebReplayBrowse) {
                    AppleWebReplayBrowser(configure: {
                        webReplaySettingsAfterBrowse = true; showWebReplayBrowse = false
                    })
                }
        }
        .onChange(of: seeAllPage) { old, value in if old != nil && value == nil { restoreFocus() } }
        .onChange(of: showWebReplayBrowse) { _, value in
            if !value {
                if webReplaySettingsAfterBrowse {
                    webReplaySettingsAfterBrowse = false; settingsSection = "Sports Replays"; showSettings = true
                } else { restoreFocus() }
            }
        }
        .sheet(isPresented: Binding(get: { continueManagementItem != nil }, set: { if !$0 { continueManagementItem = nil } }), onDismiss: restoreFocus) {
            if let item = continueManagementItem {
                TVContinueWatchingManagement(item: item) { hidden in
                    if hidden, let next = continueManagementNextFocus { savedFocus = next }
                }
            }
        }.fullScreenCover(item: $playback, onDismiss: {
            if model.snapshot.screen == "detail" { savedFocus = "play"; focus = "play" }
            model.presenter.playerClosed()
            if let next = pendingNext { pendingNext = nil; model.presenter.open(mediaId: next.mediaId, type: "tv", season: next.season?.int32Value ?? 1, episode: next.episode?.int32Value ?? 1, autoPlay: true); focus = "play" }
            else if let direction = pendingChannel { pendingChannel = nil; model.presenter.nextChannel(direction: direction) }
            else { restoreFocus() }
            TVPlaybackSession.shared.presentationDidDismiss()
        }) { item in
            ApplePremiumFeature(.playback) {
                ApplePlayerView(url: item.url.absoluteString, title: item.title, fallback: item.fallback, token: item.token, onNext: { identity in model.presenter.open(mediaId: identity.mediaId, type: "tv", season: identity.season?.int32Value ?? 1, episode: identity.episode?.int32Value ?? 1, autoPlay: true) }, onChannel: model.snapshot.screen == "channels" ? { direction in TVPlaybackSession.shared.changeChannel(direction: direction) } : nil, isLive: model.snapshot.screen == "channels")
            }.onExitCommand { playback = nil }
        }
        .sheet(item: $seerrTitle, onDismiss: restoreFocus) { selection in
            TVSeerrDestinationSheet(item: selection.item, season: selection.season) { openConnectionSettings("Seerr") }
                .id(preferences.state.personalDataUserId)
        }
        .sheet(isPresented: $showPlaybackAccess, onDismiss: restoreFocus) {
            ApplePremiumFeature(.playback) { Color.clear.onAppear { showPlaybackAccess = false } }
        }
        .appleSubscriptionPresentation(isPresented: $showSubscription, onDismiss: { focus = savedFocus })
        .fullScreenCover(isPresented: $showSettings, onDismiss: {
            if addPlaylistAfterSettings { addPlaylistAfterSettings = false; showPlaylist = true }
            else { restoreFocus() }
        }) {
            TVSettingsPanel(initialSection: "Connections", requestedSection: $settingsSection, initialProvider: provider, addPlaylist: { addPlaylistAfterSettings = true; showSettings = false })
        }
        .fullScreenCover(isPresented: $showProfiles, onDismiss: {
            if familyAfterProfiles { familyAfterProfiles = false; settingsSection = "Profiles & Family"; showSettings = true }
            else { restoreFocus() }
        }) {
            TVProfilesScreen {
                familyAfterProfiles = true; showProfiles = false
            }
        }
        .fullScreenCover(isPresented: $showLibraryTools, onDismiss: restoreFocus) { TVLibraryTools() }
        .fullScreenCover(isPresented: $showJellyfin, onDismiss: restoreFocus) {
            ZStack {
                AppleAppBackground()
                NavigationStack { TVServerLibrary(service: .jellyfin).toolbar { Button("Done") { showJellyfin = false }.buttonStyle(ApplePlayerMenuButtonStyle(compact: true, expanded: false)) } }
            }
                .onExitCommand { showJellyfin = false }
        }
        .fullScreenCover(isPresented: Binding(get: { browseDestination != nil }, set: { if !$0 { browseDestination = nil } }), onDismiss: restoreFocus) {
            ZStack {
                AppleAppBackground()
                if let kind = browseDestination { NavigationStack { AppleLibraryBrowserView(kind: kind).toolbar { Button("Done") { browseDestination = nil }.buttonStyle(ApplePlayerMenuButtonStyle(compact: true, expanded: false)) } }.buttonStyle(AppleAccessButtonStyle()) }
            }
        }
        .sheet(isPresented: $trailer, onDismiss: restoreFocus) { if let key = model.snapshot.trailer { TVTrailerHandoff(videoID: key, title: model.snapshot.title) } }
        .fullScreenCover(isPresented: $showCollectionChooser, onDismiss: restoreFocus) {
            collectionChooser
        }
        .sheet(isPresented: $showOverview, onDismiss: restoreFocus) {
            VStack(alignment: .leading, spacing: 24) {
                HStack {
                    Text("Synopsis").font(AppleTypography.title2.bold()); Spacer()
                    Button("Close") { showOverview = false }.focused($focus, equals: "overview_close")
                        .onMoveCommand { if $0 == .down { focus = "overview_body" } }
                }
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        AppleTVReadableText(text: fullDetailSynopsis?.overview ?? model.snapshot.overview ?? "",
                            identifier: "detail.synopsis.text", prefix: "overview_body", upTarget: "overview_close", focus: $focus)
                        if let source = fullDetailSynopsis?.source { Text(source).font(AppleTypography.caption).foregroundStyle(.secondary) }
                    }.padding(24)
                }.accessibilityIdentifier("detail.synopsis.scroll")
            }.padding(48).frame(width: 1300, height: 760).applePersonalBackground()
                .defaultFocus($focus, "overview_body")
        }
        .sheet(isPresented: $showPersonalRating, onDismiss: restoreFocus) {
            TVPersonalRatingPicker(title: model.snapshot.title, currentRating: model.detailStore.state.userRating?.intValue) { model.presenter.rating(value: Int32($0)) }
        }
        .fullScreenCover(isPresented: $showSearchFilters, onDismiss: restoreFocus) { searchFilters }
        .task(id: AppleViewModels.shared.nativeFeatures().owner()) { searchGrid.restore() }
        .fullScreenCover(isPresented: Binding(get: { personID != nil }, set: { if !$0 { personID = nil } }), onDismiss: restoreFocus) { if let personID { TVPersonScreen(personID: Int32(personID) ?? 0) } }
        .fullScreenCover(isPresented: $showLogin, onDismiss: restoreFocus) {
            VStack(alignment: .leading, spacing: 24) {
                Text("Sign in to Torve").font(AppleTypography.title3)
                TextField("Email", text: $email).appleTVTextEntry("Email", text: $email).textContentType(.emailAddress).accessibilityIdentifier("account.login.email")
                SecureField("Password", text: $password).appleTVTextEntry("Password", text: $password, secure: true).textContentType(.password).accessibilityIdentifier("account.login.password")
                if let loginError { Text(loginError).foregroundStyle(.red) }
                Button("Sign in") {
                    Task {
                        do { loginError = try await model.presenter.login(email: email, password: password)
                            if loginError == nil { password = ""; showLogin = false } }
                        catch { loginError = "Could not sign in. Check your connection and try again." }
                    }
                }.disabled(email.isEmpty || password.isEmpty).accessibilityIdentifier("account.login.submit")
                Button("Close") { password = ""; showLogin = false }
            }.padding(48).frame(width: 850)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .buttonStyle(AppleAccessButtonStyle())
                .background(AppleAccessTheme.background.ignoresSafeArea())
                .onExitCommand { password = ""; showLogin = false }
        }
        .fullScreenCover(isPresented: $showPlaylist, onDismiss: restoreFocus) {
            TVPlaylistSetup {
                showPlaylist = false
                selectedMenu = "channels"
                model.presenter.activate(destination: "channels")
                savedFocus = "channels_manage"
            }.applePremiumFeature(.sourceSetup)
        }
    }

    #if DEBUG
    /// Drives the real presenter and controls in an isolated simulator clone.
    /// It records state for screenshot readiness; it does not substitute page content.
    @MainActor private func captureGalleryDestination() async {
        guard let flag = ProcessInfo.processInfo.arguments.first(where: { $0.hasPrefix("--torve-tv-gallery=") }) else { return }
        let mode = String(flag.dropFirst("--torve-tv-gallery=".count))
        try? await Task.sleep(for: .seconds(2))
        focusPreview.activate()
        let previewMode = ProcessInfo.processInfo.arguments.first { $0.hasPrefix("--focus-preview=") }?.components(separatedBy: "=").last ?? "off"
        focusPreview.set("global", previewMode == "global")
        for page in ["movies", "shows", "library", "search"] { focusPreview.set("page:" + page, previewMode == "individual") }
        if previewMode != "off" {
            focusPreview.set("section:UP_NEXT", true)
            focusPreview.set("section:CONTINUE_WATCHING", true)
        }
        if ProcessInfo.processInfo.arguments.contains("--gallery-enable-catalogue") {
            preferences.vm.setTmdbCatalogueEnabled(enabled: true)
            try? await Task.sleep(for: .seconds(1))
        }
        let destination = mode.hasPrefix("profile-") ? "home" : mode.split(separator: "-").first.map(String.init) ?? "home"
        let activatedAt = Date()
        var firstContentSeconds: Double?
        selectedMenu = destination; menuOpen = true; focus = "menu_" + destination
        model.presenter.activate(destination: destination)
        if mode == "profile-header" { focus = "menu_profiles" }
        if mode == "profile-switcher" { openProfiles() }
        if mode.hasPrefix("search-") {
            model.presenter.setAiSearchEnabled(enabled: false)
            query = "Batman"; updateSearchQuery(query)
            model.presenter.submitSearch()
        }
        if mode == "search-filters" || mode == "search-filtered" {
            searchType = "movie"; minimumRating = "7"; yearFrom = "2000"; searchOrder = "IMDB_SCORE_DESC"
            if mode == "search-filtered" {
                model.presenter.searchFilter(type: "movie", rating: 7, from: 2000, to: 0, sort: "IMDB_SCORE_DESC")
            }
        }
        if mode == "search-filters" { try? await Task.sleep(for: .seconds(2)); showSearchFilters = true }
        if mode.hasSuffix("-content") || mode == "home-second-row" {
            for _ in 0..<600 {
                if model.snapshot.screen == destination && !model.snapshot.busy &&
                    (!model.snapshot.rows.isEmpty || model.snapshot.shelves.contains(where: { !$0.items.isEmpty })) {
                    firstContentSeconds = Date().timeIntervalSince(activatedAt); break
                }
                try? await Task.sleep(for: .milliseconds(100))
            }
            if destination == "home" {
                let rails = model.snapshot.shelves.filter { usesSpotlight($0) }
                let index = mode == "home-second-row" && rails.count > 1 ? 1 : 0
                if rails.indices.contains(index), let row = rails[index].items.dropFirst().first ?? rails[index].items.first {
                    galleryScrollTarget = "shelf_" + rails[index].id
                    try? await Task.sleep(for: .milliseconds(650))
                    focus = rails[index].id + "_" + row.id
                }
            } else if let row = model.snapshot.rows.dropFirst().first ?? model.snapshot.rows.first {
                focus = (destination == "channels" ? "channel_" : "grid_") + row.id
            }
        }
        for _ in 0..<480 {
            let expanded = model.snapshot.shelves.filter { usesSpotlight($0) }.flatMap { shelf in
                shelf.items.filter { focus == shelf.id + "_" + $0.id }.map { $0.title }
            } + ((pageFocusPreview || (destination == "search" && focusPreview.enabled("page:search")))
                 ? model.snapshot.rows.filter { focus == "grid_" + $0.id }.map { $0.title } : [])
            let report: [String: Any] = ["mode": mode, "screen": model.snapshot.screen,
                "busy": model.snapshot.busy, "rows": model.snapshot.rows.count,
                "shelves": model.snapshot.shelves.map { ["title": $0.title, "count": $0.items.count] },
                "error": model.snapshot.error ?? "", "filtersVisible": showSearchFilters,
                "menuVisible": menuOpen, "focus": focus ?? "", "focusedTitle": heroRow?.title ?? "",
                "tmdbEnabled": preferences.state.tmdbCatalogueEnabled, "globalFocusPreview": focusPreview.global,
                "pageFocusPreview": pageFocusPreview || (destination == "search" && focusPreview.enabled("page:search")),
                "firstContentSeconds": firstContentSeconds ?? -1,
                "expandedPosterCount": expanded.count, "expandedTitles": expanded,
                "previewShelves": model.snapshot.shelves.filter { usesSpotlight($0) }.map { $0.id }]
            TVExpandedReceipt.write("tv-gallery.json", report)
            do { try await Task.sleep(for: .milliseconds(250)) } catch { return }
        }
    }
    #endif

    private var collectionChooser: some View {
        let movieID: Int32? = model.presenter.detailItem()?.tmdbId?.int32Value
        let collectionID: Int32? = model.snapshot.collectionId.map { Int32($0) }
        return NavigationStack {
            AppleCollectionChooser(movieID: movieID, collectionID: collectionID,
                collectionName: model.snapshot.collectionName, title: model.snapshot.title)
        }
    }

    private var exitAction: (() -> Void)? {
        if model.snapshot.screen == "detail" {
            return { closeDetail() }
        }
        if model.snapshot.screen == "connections" { return nil }
        if !menuOpen && model.snapshot.screen == "library" && libraryService == nil {
            if let focus, focus.hasPrefix("grid_") {
                return { lastLibraryCard = focus; self.focus = "library_tab_" + libraryMode }
            }
            if librarySearch {
                return { libraryQuery = ""; librarySearch = false; focus = "library_search" }
            }
        }
        if !menuOpen { return { openMenu() } }
        return nil
    }
    private func openMenu() {
        let previous = selectedMenu
        let destination = previous == "shows" ? "movies" : previous == "yourshows" ? "library" : previous
        menuOpen = true
        DispatchQueue.main.asyncAfter(deadline: .now() + (reduceMotion ? 0 : 0.25)) {
            if menuOpen && selectedMenu == previous { focus = "menu_\(destination)" }
        }
    }

    private func enterSettings(shortcut: Bool) {
        directTests = shortcut && serviceHealth.firstIssue != nil
        heroRow = nil; menuOpen = false; focus = nil
        selectedMenu = "connections"; settingsVisit += 1
        if model.snapshot.screen != "connections" { model.presenter.activate(destination:"connections") }
    }
    private var sidebar: some View {
        AppleTVNavigationRail(selection: selectedMenu, focus: $focus,
            profileName: navigationProfiles.state.activeProfile?.name ?? "Profile", profiles: openProfiles,
            liveEnabled:preferences.state.optionalAppFeatures.channels,
            warning: serviceHealth.firstIssue != nil,
            browseSettings: { enterSettings(shortcut:false) }) { id in
            if id == "connections" { enterSettings(shortcut:true); return }
            heroRow = nil
            menuOpen = false
            selectedMenu = id
            // Keep a populated tab intact when the user selects it again.
            if model.snapshot.screen != id { model.presenter.activate(destination: id) }
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) {
                    if id == "home", activeHomeSlide != nil { focus = "home_resume" }
                    else if id == "movies" { focus = "browse_movies" }
                    else if id == "jellyfin" { focus = nil }
                    else if id == "search" { focus = "query" }
                    else if id == "channels" { focus = model.snapshot.channelMode == "guide" ? "channels_guide" : "channels_live" }
                    else if id == "library" { focus = "library_tab_watchlist" }
                    else if id == "yourshows" { focus = "shows_tab_upnext" }
                    else if id == "connections" { focus = nil }
                    else if let shelf = catalogShelves.first(where: {
                        !$0.items.isEmpty || $0.section == "STREAMING_SERVICES" || replayShelfIsVisible($0)
                    }) {
                        if shelf.section == "SPORTS_REPLAYS" || shelf.id == catalogueFeaturedID { focusShelfCard(shelf) }
                        else { focus = shelf.section == "STREAMING_SERVICES" ? "streaming.cog" : shelf.items.first.map { "\(shelf.id)_\($0.id)" } ?? "empty_\(shelf.id)" }
                    } else if ["home", "movies", "shows"].contains(id) && !preferences.state.tmdbCatalogueEnabled { focus = "catalogue_setup" }
                    else { focus = model.snapshot.rows.first.map { "grid_\($0.id)" } ?? "refresh" }
            }
        }
    }
    private func openProfiles() { savedFocus = "menu_profiles"; showProfiles = true }

    private var page: some View {
        Group {
        if focus == "menu_connections", serviceHealth.firstIssue != nil {
            TVSettingsPanel(initialSection:"",embedded:true,warningPreview:true)
                .disabled(true).accessibilityHidden(true)
        } else if model.snapshot.screen == "library", let libraryService {
            VStack(spacing: TVLayout.contentGap) {
                libraryTabs
                NavigationStack {
                    TVServerLibrary(service: libraryService)
                }.id("library-server-" + libraryService.rawValue)
            }
        } else if selectedMenu == "jellyfin" {
            NavigationStack { TVServerLibrary(service: .jellyfin, onContentFocused: { menuOpen = false }) }
                .id("menu-page-jellyfin")
                .onAppear { restoreMenuPreviewFocus("jellyfin") }
        } else if model.snapshot.screen == "channels" {
            TVChannelsView(rows: model.snapshot.rows, groups: model.snapshot.groups, playlists: model.snapshot.playlists,
                countryByGroup: model.snapshot.channelCountries ?? [:], selectedCountry: model.snapshot.selectedCountry,
                selectedGroup: model.snapshot.selectedGroup,
                selectedPlaylist: model.snapshot.selectedPlaylist, mode: model.snapshot.channelMode, busy: model.snapshot.busy,
                editableGroups: model.snapshot.allGroups, hiddenGroups: Set(model.snapshot.hiddenGroups),
                counts: model.snapshot.channelCounts ?? [:], adult: model.snapshot.showAdultChannels ?? false,
                quality: model.snapshot.liveQuality ?? "ALL", events: model.snapshot.liveEvents ?? "active",
                sort: model.snapshot.liveSort ?? "DEFAULT", loadingGuide: model.snapshot.guideLoading ?? false,
                suspended: playback != nil || showPlaylist || showSettings || menuOpen,
                guideRevision: model.snapshot.guideRevision ?? 0, guideStart: model.snapshot.guideStartMs, guideEnd: model.snapshot.guideEndMs,
                error: model.snapshot.error, presenter: model.presenter, focus: $focus,
                manage: { savedFocus = focus; settingsSection = "Channels"; showSettings = true },
                add: { savedFocus = focus; showPlaylist = true }, backToMenu: { openMenu() }, play: { id in protectedPlayback { model.presenter.channel(id: id) } })
        } else if model.snapshot.screen == "search" {
            searchPage
        } else if model.snapshot.screen == "detail" {
            detailPage
        } else if model.snapshot.screen == "connections" {
            connectionsPage
        } else if model.snapshot.screen == "library" {
            libraryBrowsePage
        } else {
            VStack(alignment: .leading, spacing: 24) {
            if let row = activeHomeSlide {
                resumeHero(row)
            } else if fixedHero && featuredHeroEnabled && !spotlightBrowsing && !catalogSideHero { heroHeader.frame(height: hasHeroContent ? 250 : 64, alignment: .topLeading) }
            else if fixedHero {
                HStack {
                    AppleUIText(model.snapshot.screen == "home" ? "Home" : model.snapshot.screen == "movies" ? "Movies" : "TV Shows").font(AppleTypography.title2)
                    Spacer()
                }.frame(height: 52).padding(.horizontal, catalogSideHero ? 32 : 0)
            }
            else if compactPage {
                if model.snapshot.screen == "library" { libraryTabs }
                if model.snapshot.screen == "yourshows" { showsTabs }
            }
            HStack(alignment: .top, spacing: 32) {
            ScrollViewReader { scroll in
            ScrollView {
                TVBrowseColumn(measured: catalogSideHero, spacing: preferences.railSpacing) {
                    if !compactPage && resumeRow == nil { Color.clear.frame(height: 1).id("catalog_start") }
                    if !fixedHero && !compactPage { heroHeader }
                    AppleMetadataAttribution()
                    if let message = model.snapshot.message { AppleUIText(message).font(AppleTypography.callout).foregroundStyle(AppleAccessTheme.muted) }
                    if let error = model.decodingError ?? model.snapshot.error {
                        AppleUILabel(error, systemImage: "exclamationmark.circle").font(AppleTypography.body)
                            .foregroundStyle(AppleAccessTheme.muted)
                            .padding(24).background(AppleAccessTheme.surface, in: RoundedRectangle(cornerRadius: 16))
                    }
                    if model.snapshot.screen == "channels" {
                        ScrollView(.horizontal) { HStack(spacing: 20) {
                            ForEach(model.snapshot.groups, id: \.self) { group in
                                Button(group) { model.presenter.group(value: group) }.focused($focus, equals: "group_\(group)")
                            }
                            Button("Manage channels") { selectedMenu = "connections"; model.presenter.activate(destination: "connections"); focus = "row_iptv" }
                        }.padding(.vertical, 16) }
                    }
                    if resumeRow == nil && model.snapshot.screen == "home" && !preferences.state.tmdbCatalogueEnabled && !model.snapshot.busy && !hasExternalCatalogues && !catalogShelves.contains(where: replayShelfIsVisible) {
                        TVServiceCard(title: "Choose your catalogue", message: "Enable optional catalogue browsing or add your own catalogue extension.", icon: "rectangle.stack.badge.plus") {
                            Button("Content sources") { openConnectionSettings("Content sources") }.focused($focus, equals: "catalogue_setup")
                        }.accessibilityIdentifier("home.catalogue.setup")
                    }
                    ForEach(catalogShelves) { shelf in
                        if shelf.section == "SPORTS_REPLAYS" {
                            AppleWebReplayRail(store: webReplays, title: shelf.title, browse: { savedFocus = focus; showWebReplayBrowse = true },
                                configure: { savedFocus = focus; settingsSection = "Sports Replays"; showSettings = true },
                                open: { event in savedFocus = "webreplays.\(event.id)"; webReplaySelection = AppleReplaySelection(id: event.id) },
                                focusBinding: $focus, moveAbove: { moveShelfCard(prefix: shelf.id, from: $0, direction: .up) },
                                moveBelow: { moveShelfCard(prefix: shelf.id, from: focus ?? "webreplays.configure", direction: .down) })
                                .id("shelf_\(shelf.id)")
                        } else {
                            VStack(alignment: .leading, spacing: shelf.section == "CONTINUE_WATCHING" ? 6 : 24) {
                                HStack(spacing: 12) {
                                    Text(LocalizedStringKey(shelf.title)).font(AppleTypography.title2)
                                        .accessibilityIdentifier("home.row.header.\(shelf.id)")
                                    Spacer()
                                    if shelf.section == "CONTINUE_WATCHING" && shelf.items.count > 4 {
                                        Button("See All") {
                                            selectedMenu = "library"; libraryMode = "continue"
                                            model.presenter.activate(destination: "library")
                                            model.presenter.libraryTab(value: "continue")
                                            focus = "library_tab_continue"
                                        }.buttonStyle(AppleAccessButtonStyle(tone: .quiet, compact: true))
                                    }
                                }
                                if shelf.section == "STREAMING_SERVICES" {
                                    TVNowStreamingContent(presetId: shelf.presetId, focusBinding: $focus, configure: {
                                        savedFocus = focus; settingsSection = "Streaming Services"; showSettings = true
                                    }, open: { item in
                                        savedFocus = "streaming_\(item.appleGridID)"
                                        model.presenter.openItem(item: item, season: 0, episode: 0, autoPlay: false)
                                        focus = "play"
                                    })
                                } else if shelf.section == "SEARCH_BAR" {
                                    Button("Search movies and shows") {
                                        selectedMenu = "search"; model.presenter.activate(destination: "search"); focus = "query"
                                    }.focused($focus, equals: "empty_\(shelf.id)")
                                        .accessibilityIdentifier("home.row.action.\(shelf.id)")
                                } else if let notice = shelf.items.first(where: { $0.status == "provider_error" })?.overview {
                                    AppleCatalogueNotice(message: notice)
                                } else if shelf.items.isEmpty {
                                    Text(LocalizedStringKey(shelf.emptyMessage)).font(AppleTypography.body)
                                        .foregroundStyle(AppleAccessTheme.muted)
                                        .padding(24).frame(maxWidth: .infinity, minHeight: 100, alignment: .leading)
                                        .background(AppleAccessTheme.surface, in: RoundedRectangle(cornerRadius: 16))
                                        .overlay(RoundedRectangle(cornerRadius: 16).stroke(focus == "empty_\(shelf.id)" ? amber : .clear, lineWidth: 3))
                                        .focusable().focused($focus, equals: "empty_\(shelf.id)")
                                        .accessibilityIdentifier("home.row.empty.\(shelf.id)")
                                } else if shelf.id == catalogueFeaturedID || usesSpotlight(shelf) {
                                    TVSpotlightRail(rows: shelf.items, prefix: shelf.id, focus: $focus,
                                        presetID: shelf.presetId, featured: shelf.id == catalogueFeaturedID,
                                        verticalMove: { moveShelfCard(prefix: shelf.id, from: $0, direction: $1) },
                                        seeAllTitle: shelf.title, seeAll: shelfHasSeeAll(shelf) ? { openShelfSeeAll(shelf) } : nil) {
                                        row in openPoster(row, id: shelf.id + "_" + row.id)
                                    }
                                } else {
                                    ScrollView(.horizontal) { LazyHStack(alignment: .top, spacing: CGFloat(preferences.style(presetID: shelf.presetId).appearance.cardSpacingDp) * 2) {
                                        ForEach(shelf.items) { row in poster(row, prefix: shelf.id) }
                                        if shelfHasSeeAll(shelf) {
                                            TVSeeAllCard(title: shelf.title, width: shelfPosterWidth(shelf),
                                                height: shelfPosterWidth(shelf) / preferences.aspect(presetID: shelf.presetId),
                                                focus: $focus, focusID: shelf.id + ".seeAll") { openShelfSeeAll(shelf) }
                                                .onMoveCommand { moveShelfCard(prefix: shelf.id, from: shelf.id + ".seeAll", direction: $0) }
                                        }
                                    }.padding(.top, 12).padding(.bottom, 20).padding(.horizontal, 8) }
                                        .scrollIndicators(.hidden).scrollClipDisabled()
                                        .defaultFocus($focus, shelfLastFocus[shelf.id] ?? shelf.items.first.map { "\(shelf.id)_\($0.id)" } ?? "empty_\(shelf.id)", priority: catalogSideHero ? .automatic : .userInitiated)
                                }
                            }.id("shelf_\(shelf.id)")
                                .accessibilityElement(children: .contain).accessibilityIdentifier("home.row.\(shelf.id)")
                        }
                    }
                    if ExtensionRuntimePolicy.shared.userMetadataOnly && ["movies", "shows"].contains(model.snapshot.screen) {
                        TVExtensionGenreRows(type: model.snapshot.screen == "movies" ? "movie" : "tv", focus: $focus,
                            open: { item, id in
                                savedFocus = id; detailOriginFocus = id; heroRow = nil
                                model.presenter.openItem(item: item, season: 0, episode: 0, autoPlay: false); focus = "play"
                            }, focused: { row, target in genreHeroRow = row; genreScrollTarget = target }, seeAll: { key, title, items in
                                let category = "extension-genre:\(model.snapshot.screen == "movies" ? "movie" : "tv"):\(key)"
                                AppleViewModels.shared.nativeFeatures().retainHomeShelf(key: category, title: title, items: items)
                                savedFocus = focus
                                seeAllPage = TVSeeAllPage(id: category, title: title, mediaType: model.snapshot.screen == "movies" ? "movie" : "tv")
                            })
                    }
                    if pageFocusPreview && !model.snapshot.rows.isEmpty {
                        TVFocusPreviewRows(rows: model.snapshot.rows, focus: $focus, appeared: { row in
                            if row.id == model.snapshot.rows.last?.id { model.presenter.loadMore() }
                        }) { row in openPoster(row, id: "grid_" + row.id) }
                        Button("Load more") { model.presenter.loadMore() }.focused($focus, equals: "more")
                    } else if model.snapshot.screen == "library", model.snapshot.rows.contains(where: { $0.status == "history" || $0.status == "continue" }) {
                        LazyVGrid(columns: [GridItem(.flexible(), spacing: 28), GridItem(.flexible(), spacing: 28)], spacing: 24) {
                            ForEach(model.snapshot.rows) { row in
                                TVViewingLibraryCard(title: row.title, mediaID: row.targetId, mediaType: row.mediaType,
                                    poster: row.artwork, backdrop: row.backdrop, season: row.season, episode: row.episode,
                                    progress: row.status == "continue" ? Double(row.progress) : nil,
                                    watchedAt: row.watchedAt, status: row.subtitle) { select(row) }
                                    .focused($focus, equals: "grid_\(row.id)").id("grid_\(row.id)")
                                    .accessibilityIdentifier("library.viewing.\(row.id)")
                            }
                        }
                    } else if ["movies", "shows", "search", "library"].contains(model.snapshot.screen) && !model.snapshot.rows.isEmpty {
                        if model.snapshot.screen == "search" { ApplePosterGridControl(layout: searchGrid).frame(width: 360) }
                        LazyVGrid(columns: model.snapshot.screen == "search" ? searchGrid.columns(minimum: 220, spacing: 32) : preferences.cardStyle.appearance.postersPerRow > 0 ? Array(repeating: GridItem(.flexible(minimum: 0), spacing: 32), count: Int(preferences.cardStyle.appearance.postersPerRow)) : [GridItem(.adaptive(minimum: max(120, (model.snapshot.screen == "library" ? 160 : 176) * preferences.cardWidth / 140)), spacing: 32)], spacing: 24) {
                            ForEach(model.snapshot.rows) { row in
                                poster(row, prefix: "grid").onAppear {
                                    if model.snapshot.screen == "search" && row.id == model.snapshot.rows.last?.id { model.presenter.loadMore() }
                                }
                            }
                        }.observePosterGridWidth($searchGridWidth)
                        if model.snapshot.screen != "search" { Button("Load more") { model.presenter.loadMore() }.focused($focus, equals: "more") }
                    } else if model.snapshot.screen == "yourshows" && calendar {
                        TVShowsCalendar(rows: model.snapshot.rows, focus: $focus,
                            mark: { model.presenter.markShow(id: $0.id) }, open: { select($0) })
                    } else {
                        LazyVStack(alignment: .leading, spacing: 12) {
                            ForEach(model.snapshot.rows) { row in
                                if model.snapshot.screen == "yourshows" || row.mediaType == "episode" {
                                    compactEpisodeRow(row)
                                } else {
                                    HStack(spacing: 16) {
                                        rowButton(row, id: "row_\(row.id)") { select(row) }.modifier(AppleGlassSurface(radius: 22, interactive: false))
                                    }
                                }
                            }
                        }
                    }
                    if model.snapshot.screen == "detail" && !model.snapshot.cast.isEmpty {
                        Text("Cast").font(AppleTypography.title2.bold()).accessibilityIdentifier("detail.cast.title")
                        ScrollView(.horizontal) { HStack(spacing: 32) { ForEach(model.snapshot.cast) { row in poster(row, prefix: "cast") } }.padding(24) }
                    }
                    if model.snapshot.screen == "connections" { Button("All connections & preferences") { savedFocus = focus; settingsSection = "Connections"; showSettings = true }.focused($focus, equals: "all_settings") }
                    if model.snapshot.screen == "yourshows" && !preferences.state.tmdbCatalogueEnabled && !preferences.state.tmdbEnrichmentEnabled && (model.snapshot.rows.isEmpty || model.snapshot.error != nil) {
                        TVServiceCard(title: "Episode metadata is optional", message: "Up Next and Calendar need title and episode metadata. Enable Catalogue metadata enrichment in Content sources to refresh these views. Your connected tracking services and saved library are still available.", icon: "calendar.badge.exclamationmark") {
                            Button("Content sources") { openConnectionSettings("Content sources") }.focused($focus, equals: "shows_metadata_setup")
                        }.accessibilityIdentifier("shows.metadata.setup")
                    } else if ["movies", "shows"].contains(model.snapshot.screen) && !preferences.state.tmdbCatalogueEnabled && model.snapshot.shelves.isEmpty && !model.snapshot.busy {
                        TVServiceCard(title: "Choose your catalogue", message: "Enable catalogue browsing or add your own catalogue extension in Content sources.", icon: "rectangle.stack.badge.plus") {
                            Button("Content sources") { openConnectionSettings("Content sources") }.focused($focus, equals: "catalogue_setup")
                        }.accessibilityIdentifier("catalogue.setup")
                    } else if model.snapshot.busy && model.snapshot.rows.isEmpty && model.snapshot.shelves.allSatisfy({ $0.items.isEmpty }) {
                        ProgressView("Loading your library…").padding(.vertical, 48).accessibilityIdentifier("page.loading")
                    } else if !model.snapshot.busy && model.snapshot.rows.isEmpty && model.snapshot.shelves.isEmpty && model.snapshot.screen != "detail" && !(model.snapshot.screen == "yourshows" && calendar) {
                        VStack(alignment: .leading, spacing: 20) {
                            Text(LocalizedStringKey(model.snapshot.screen == "channels" ? "Your channels, in one place" : model.snapshot.screen == "search" ? "Find your next watch" : "Your titles will appear here"))
                                .font(.system(size: 30, weight: .semibold))
                            Text(LocalizedStringKey(model.snapshot.screen == "channels" ? "Connect your playlist to browse channels and programme information." : model.snapshot.screen == "search" ? "Search for a movie or show using its title." : "Connect your services or add titles to your library to get started."))
                                .font(AppleTypography.body).foregroundStyle(AppleAccessTheme.muted)
                            if model.snapshot.screen == "channels" {
                                Button("Add playlist") { showPlaylist = true }.focused($focus, equals: "add_playlist")
                            }
                        }.padding(.vertical, 48)
                    }
                }.padding(.horizontal, 32).padding(.top, compactPage ? 8 : 24).padding(.bottom, 60)
                    .id(compactPage ? "catalog_start" : "page_content")
            }.clipped().accessibilityIdentifier("catalog.posterArea")
            .onChange(of: focus) { _, id in
                if let id, !id.hasPrefix("menu_") {
                    let prefix = ["movies", "shows", "search", "library"].contains(model.snapshot.screen) ? "grid_" : "row_"
                    let first = model.snapshot.rows.first.map { "\(prefix)\($0.id)" }, last = model.snapshot.rows.last.map { "\(prefix)\($0.id)" }
                    let anchor: UnitPoint = id == first ? .top : id == last ? .bottom : .center
                    if id.hasPrefix("webreplays."), let replay = catalogShelves.first(where: replayShelfIsVisible) {
                        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.18)) { scroll.scrollTo("shelf_\(replay.id)", anchor: .top) }
                    } else if id.hasPrefix("genre.") {
                        // Provider IDs can contain underscores. Use the exact
                        // row ID reported by the focused genre instead.
                    } else if id.hasPrefix("streaming") {
                        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.18)) { scroll.scrollTo("shelf_section:STREAMING_SERVICES", anchor: .top) }
                    } else if let shelf = catalogShelves.first(where: { id.hasPrefix("\($0.id)_") || id == "empty_\($0.id)" || id == "seeall_\($0.id)" }) {
                        if !catalogSideHero {
                            withAnimation(reduceMotion ? nil : .easeOut(duration: 0.18)) { scroll.scrollTo("shelf_\(shelf.id)", anchor: .top) }
                        }
                    } else if pageFocusPreview, let index = model.snapshot.rows.firstIndex(where: { id == "grid_" + $0.id }) {
                        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.18)) { scroll.scrollTo("focusPreview.grid.\(index / 6)", anchor: .top) }
                    } else {
                        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.18)) { scroll.scrollTo(id == first && prefix != "grid_" ? "catalog_start" : id, anchor: anchor) }
                    }
                }
            }
            #if DEBUG
            .onChange(of: galleryScrollTarget) { _, target in if let target { scroll.scrollTo(target, anchor: .top) } }
            #endif
            .onChange(of: genreScrollTarget) { _, target in
                guard let target else { return }
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.12) {
                    guard genreScrollTarget == target else { return }
                    withAnimation(reduceMotion ? nil : .easeOut(duration: 0.18)) { scroll.scrollTo(target, anchor: .top) }
                }
            }
            .onChange(of: requestedShelfID) { _, target in
                guard let target else { return }
                let destination = model.snapshot.screen, nextFocus = pendingShelfFocus
                withAnimation(reduceMotion ? nil : .easeOut(duration: 0.18)) { scroll.scrollTo("shelf_" + target, anchor: .top) }
                // A lazy shelf must be on screen before assigning its focus.
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.24) {
                    guard requestedShelfID == target, model.snapshot.screen == destination else { return }
                    focus = nextFocus
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.12) {
                        guard requestedShelfID == target, model.snapshot.screen == destination else { return }
                        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.18)) { scroll.scrollTo("shelf_" + target, anchor: .top) }
                        requestedShelfID = nil; pendingShelfFocus = nil
                    }
                }
            }
            }
            if catalogSideHero {
                TVBrowseHero(row: displayedHero, identifier: "catalog.sideHero").frame(width: 420)
            }
            }.padding(.trailing, catalogSideHero ? 32 : 0)
            }
        }
        }
    }


    private var featuredHeroEnabled: Bool {
        switch model.snapshot.screen {
        case "movies": return preferences.state.moviesHeroEnabled
        case "shows": return preferences.state.showsHeroEnabled
        default: return model.snapshot.featuredHeroEnabled
        }
    }
    private var catalogSideHero: Bool {
        ["movies", "shows"].contains(model.snapshot.screen) && !spotlightBrowsing
    }
    private var hasBrowseSideHero: Bool {
        catalogSideHero || (model.snapshot.screen == "library" && libraryService == nil && !pageFocusPreview)
    }
    private var visibleLibraryTitles: [TVRow] {
        let term = libraryQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !term.isEmpty else { return model.snapshot.rows }
        return model.snapshot.rows.filter { $0.title.localizedStandardContains(term) || $0.subtitle.localizedStandardContains(term) }
    }
    private var libraryBrowsePage: some View {
        let rows = visibleLibraryTitles
        let tab = "library_tab_" + libraryMode
        let problem = model.decodingError ?? model.snapshot.error
        return VStack(alignment: .leading, spacing: 18) {
            libraryTabs
            if librarySearch {
                HStack {
                    TVTextEntryControl(title: "Search", text: $libraryQuery, search: true, liveSearch: true)
                        .focused($focus, equals: "library_query")
                    Button("Clear search") { libraryQuery = ""; librarySearch = false; focus = "library_search" }
                }.padding(.horizontal, 32)
            }
            if rows.isEmpty && !model.snapshot.busy && !libraryQuery.isEmpty && problem == nil {
                Text("No matching titles").font(AppleTypography.title3).padding(48)
                Spacer()
            } else if pageFocusPreview && !rows.isEmpty {
                ScrollView {
                    if let problem { AppleUIText(problem) }
                    TVFocusPreviewRows(rows: rows, focus: $focus, verticalMove: { id, direction in
                        guard let i = rows.firstIndex(where: { id == "grid_" + $0.id }) else { return }
                        if direction == .up { focus = i < 6 ? tab : "grid_" + rows[i-6].id }
                        if direction == .down && i + 6 < rows.count { focus = "grid_" + rows[i+6].id }
                    }) { row in openPoster(row, id: "grid_" + row.id) }
                }.padding(.horizontal, 32)
            } else {
                if !pageFocusPreview, let current = rows.first(where: { $0.id == heroRow?.id }) ?? rows.first {
                    TVLibraryBanner(row: current).frame(height: 228)
                }
                TVLibraryBrowse(rows: rows, busy: model.snapshot.busy, error: problem, topFocus: tab,
                    focus: $focus, layout: libraryGrid, manage: { manageContinueWatching($0, prefix: "grid") },
                    discover: {
                        librarySearch = false; libraryQuery = ""; heroRow = nil
                        selectedMenu = "search"; model.presenter.activate(destination: "search"); focus = "query"
                    }) { row in openPoster(row, id: "grid_" + row.id) }
                    .padding(.horizontal, 32)
            }
        }.task(id: AppleViewModels.shared.nativeFeatures().owner()) {
            libraryGrid.restore()
        }.onChange(of: preferences.state.personalDataUserId) { _, _ in
            libraryQuery = ""; librarySearch = false; lastLibraryCard = nil
        }
    }
    private func usesSpotlight(_ shelf: TVShelf) -> Bool {
        guard shelf.section != "CONTINUE_WATCHING", ["home", "movies", "shows"].contains(model.snapshot.screen), !shelf.items.isEmpty,
              shelf.items.allSatisfy({ ["movie", "tv", "episode"].contains($0.mediaType) && $0.status != "provider_error" }) else { return false }
        if model.snapshot.screen != "home" { return pageFocusPreview }
        guard focusPreview.enabled("page:home", defaultValue: true) else { return false }
        return focusPreview.enabled(shelf.id, defaultValue: TVFocusPreviewStore.rowDefault(section: shelf.section, presetID: shelf.presetId))
    }
    private var pageFocusPreview: Bool {
        ["movies", "shows", "library", "yourshows"].contains(model.snapshot.screen) && focusPreview.enabled("page:" + (model.snapshot.screen == "yourshows" ? "library" : model.snapshot.screen)) && !calendar
    }
    private var spotlightBrowsing: Bool { pageFocusPreview || model.snapshot.shelves.contains(where: usesSpotlight) }
    private var compactPage: Bool { ["library", "yourshows", "connections"].contains(model.snapshot.screen) }
    private var hasExternalCatalogues: Bool {
        model.snapshot.shelves.contains { ($0.section == "ADDON_SHELVES" || $0.id.hasPrefix("addon:")) && !$0.items.isEmpty }
    }
    private func restoreMenuPreviewFocus(_ destination: String) {
        DispatchQueue.main.async {
            if menuOpen && selectedMenu == destination { focus = "menu_\(destination)" }
        }
    }
    private var connectionsPage: some View {
        TVSettingsPanel(initialSection: directTests ? "Connection tests" : "", embedded: true,
            contentFocused: { menuOpen = false }, close: { openMenu() }).id(settingsVisit)
            .onAppear { restoreMenuPreviewFocus("connections") }
    }
    @ViewBuilder private var compactPageActions: some View {
            if model.snapshot.busy { ProgressView() }
            Button { model.presenter.refresh() } label: { Image(systemName: "arrow.clockwise") }
                .focused($focus, equals: "refresh").accessibilityLabel("Refresh")
                .onMoveCommand { if $0 == .down && model.snapshot.screen == "yourshows" { focus = "shows_tab_upnext" } }
    }
    private var libraryTabs: some View {
        let services = TVLibraryService.configured(preferences.state)
        return HStack(spacing: 10) {
            ForEach(["watchlist", "continue", "favorites", "history"], id: \.self) { key in
                Button(LocalizedStringKey(["watchlist": "Watchlist", "favorites": "Favorites", "continue": "Continue watching", "history": "History"][key]!)) {
                    libraryService = nil; libraryMode = key; lastLibraryCard = nil
                    model.presenter.libraryTab(value: key)
                }.buttonStyle(TVSearchStyle(selected: libraryService == nil && libraryMode == key))
                    .focused($focus, equals: "library_tab_\(key)").accessibilityIdentifier("library.tab.\(key)")
                    .onMoveCommand { direction in
                        if direction == .down && libraryService == nil && visibleLibraryTitles.isEmpty {
                            if librarySearch { focus = "library_query" }
                            else if !model.snapshot.busy && model.snapshot.error == nil && model.decodingError == nil { focus = "library_discover" }
                        } else if direction == .down && libraryService == nil, let first = visibleLibraryTitles.first {
                            focus = librarySearch ? "library_query" : visibleLibraryTitles.first(where: { "grid_" + $0.id == lastLibraryCard }).map { "grid_" + $0.id } ?? "grid_" + first.id
                        } else if direction == .up { openMenu() }
                    }
            }
            Button("Your shows") { showLibrarySchedule(false) }
                .focused($focus, equals: "library_shows")
            Button { showLibrarySchedule(true) } label: { Image(systemName: "calendar") }
                .accessibilityLabel("Calendar").focused($focus, equals: "library_tab_calendar")
                .accessibilityIdentifier("library.tab.calendar")
            Spacer(minLength: 4)
            if !services.isEmpty {
                Menu {
                    ForEach(services) { service in
                        Button(service.rawValue) { libraryService = service }
                            .accessibilityIdentifier("library.service." + service.rawValue.lowercased())
                    }
                } label: {
                    if let libraryService { Label(libraryService.rawValue, systemImage: "externaldrive") }
                    else { Image(systemName: "externaldrive") }
                }.accessibilityLabel("Media servers").focused($focus, equals: "library_server")
            }
            if libraryService == nil {
                Button {
                    librarySearch.toggle()
                    if librarySearch { DispatchQueue.main.async { focus = "library_query" } }
                    else { libraryQuery = "" }
                } label: { Label("Search", systemImage: "magnifyingglass") }
                    .focused($focus, equals: "library_search").accessibilityIdentifier("library.search")
                if !pageFocusPreview && !model.snapshot.rows.isEmpty {
                    ApplePosterGridControl(layout: libraryGrid, focusBinding: $focus)
                }
                compactPageActions
            }
            Button { savedFocus = focus; showLibraryTools = true } label: { Label("More", systemImage: "ellipsis") }
                .focused($focus, equals: "library_tools").accessibilityIdentifier("library.tools")
        }.buttonStyle(TVSearchStyle()).focusSection()
            .padding(.horizontal, 32).padding(.bottom, 6)
            .overlay(alignment: .bottom) { Divider() }
            .onChange(of: services) { _, available in
                if let libraryService, !available.contains(libraryService) { self.libraryService = nil }
            }
    }
    private func showLibrarySchedule(_ showCalendar: Bool) {
        selectedMenu = "yourshows"; calendar = showCalendar
        model.presenter.showsCalendar(enabled: showCalendar)
        model.presenter.activate(destination: "yourshows")
        focus = showCalendar ? "shows_tab_calendar" : "shows_tab_upnext"
    }
    private var showsTabs: some View {
        HStack(spacing: 16) {
            ForEach(["upnext", "calendar"], id: \.self) { key in
                Button(LocalizedStringKey(key == "upnext" ? "Up Next" : "Calendar")) {
                    calendar = key == "calendar"; model.presenter.showsCalendar(enabled: calendar)
                }.buttonStyle(AppleAccessButtonStyle(tone: calendar == (key == "calendar") ? .primary : .quiet))
                    .focused($focus, equals: "shows_tab_\(key)").accessibilityIdentifier("shows.tab.\(key)")
            }
            Button { model.presenter.refresh() } label: { Label("Refresh", systemImage: "arrow.clockwise") }
                .buttonStyle(AppleAccessButtonStyle(compact: true)).focused($focus, equals: "refresh")
                .accessibilityIdentifier("shows.refresh")
            if model.snapshot.busy { ProgressView() }
            Spacer()
        }.padding(.horizontal, 32)
            .onMoveCommand { if $0 == .up { focus = "refresh" } }
    }
    private var searchOwner: String { AppleViewModels.shared.nativeFeatures().owner() }
    private var matchingSearchRows: [TVRow] {
        let minimum = Int(voteMinimum) ?? 0
        return model.snapshot.rows.filter { row in
            if minimum > 0 && (row.imdbVotes ?? 0)<minimum { return false }
            if availability.isEmpty && languageFilter.isEmpty { return true }
            let codes = libraryResults[searchOwner + ":" + row.id] ?? []
            return (availability.isEmpty || (availability == "library" ? !codes.isEmpty : codes.contains(availability))) &&
                (languageFilter.isEmpty || codes.contains(languageFilter))
        }
    }
    private var libraryRequest: String {
        if availability.isEmpty && languageFilter.isEmpty { return "" }
        return [searchOwner,query,availability,languageFilter,model.snapshot.rows.map(\.id).joined(separator:";")].joined(separator:"|")
    }
    private func refreshLibraryMatches() async {
        let request=libraryRequest
        if libraryOwner != searchOwner {
            libraryOwner=searchOwner
            libraryResults=[:]
            checkedAudio=[]
        }
        guard !request.isEmpty else { checkingLibrary=false; return }
        let owner=searchOwner
        checkingLibrary=true
        defer { if !Task.isCancelled { checkingLibrary=false } }
        let audio = !languageFilter.isEmpty
        for row in model.snapshot.rows where ["movie","tv"].contains(row.mediaType) {
            guard !Task.isCancelled, owner == searchOwner else { return }
            let key=owner + ":" + row.id
            if libraryResults[key] != nil && (!audio || checkedAudio.contains(key)) { continue }
            let result = try? await model.presenter.searchLibrary(id: row.targetId, type: row.mediaType, owner: owner, audio: audio)
            guard !Task.isCancelled, owner == searchOwner else { return }
            libraryResults[key]=(result ?? "").split(separator:"|").map(String.init)
            if audio { checkedAudio.insert(key) }
        }
    }
    private var hasSearchFilters: Bool {
        ![searchGenre,minimumRating,yearFrom,yearTo,searchRuntime,voteMinimum,availability,languageFilter].allSatisfy(\.isEmpty)
    }
    private func applySearch() {
        let floor = max(voteMinimum.isEmpty ? Float(0) : 0.1,Float(minimumRating) ?? 0)
        model.presenter.tvFilters(type:searchType,rating:min(10,floor),from:Int32(yearFrom) ?? 0,to:Int32(yearTo) ?? 0,
            sort:searchOrder,genres:searchGenre,runtime:searchRuntime)
    }
    private func resetSearch() {
        searchGenre="";minimumRating="";yearFrom="";yearTo="";searchRuntime="";voteMinimum="";availability="";languageFilter=""
        searchOrder="RELEVANCE";searchType="";applySearch()
    }
    private var suggestions: [String] {
        let needle=query.trimmingCharacters(in:.whitespacesAndNewlines)
        guard !needle.isEmpty else { return Array(recentQueries.prefix(4)) }
        var seen=Set([needle.lowercased()])
        let saved=recentQueries.filter { $0.localizedCaseInsensitiveContains(needle) }
        let ranked = saved + model.snapshot.rows.prefix(8).map(\.title)
        return Array(ranked.filter { !$0.isEmpty && seen.insert($0.lowercased()).inserted }.prefix(4))
    }
    private func runSearch(_ value:String) {
        query=value;updateSearchQuery(value);rememberSearch();model.presenter.submitSearch()
    }
    private func drawer(_ title:String) {
        savedFocus=focus;searchTool=title;showSearchFilters=true
    }
    private var searchTools: some View {
        HStack(spacing: 10) {
            TVTextEntryControl(title:"Search movies and shows",text:$query,search:true,liveSearch:true) { runSearch($0) }
                .frame(minWidth:330,maxWidth:530).focused($focus,equals:"query").accessibilityIdentifier("search.query")
                .onChange(of:query) { _, value in updateSearchQuery(value) }
            if !query.isEmpty {
                Button { query="";focus="query" } label:{ Image(systemName:"xmark") }
                    .accessibilityLabel("Clear search").focused($focus,equals:"search_clear")
            }
            ForEach(["","movie","tv"],id:\.self) { type in
                Button(LocalizedStringKey(type.isEmpty ? "All" : type=="movie" ? "Movies" : "Shows")) {
                    if searchType != type { searchType=type;searchGenre="";if type=="tv" {languageFilter=""};applySearch() }
                }.buttonStyle(TVSearchStyle(selected:searchType==type))
                    .focused($focus,equals:"search_type_"+type)
                    .accessibilityIdentifier("search.type."+(type.isEmpty ? "all":type))
            }
            Divider().frame(height:34)
            Button {drawer("Filters")} label:{Label("Filters",systemImage:"slider.horizontal.3")}
                .buttonStyle(TVSearchStyle(selected:hasSearchFilters)).focused($focus,equals:"search_filters")
                .accessibilityIdentifier("search.filters.open")
            Button {drawer("View")} label:{Label("View",systemImage:"square.grid.2x2")}
                .focused($focus,equals:"search_view")
            if !recentQueries.isEmpty {
                Button { drawer("Recent searches") } label:{Image(systemName:"clock.arrow.circlepath")}
                    .focused($focus,equals:"search_recent").accessibilityLabel("Recent searches")
            }
            Button {model.presenter.setAiSearchEnabled(enabled: !model.snapshot.aiSearchEnabled)} label:{Label("AI",systemImage:"sparkles")}
                .buttonStyle(TVSearchStyle(selected:model.snapshot.aiSearchEnabled)).focused($focus,equals:"search_ai")
                .accessibilityIdentifier("search.ai.toggle")
            if model.snapshot.aiSearchEnabled {
                Button("Search") {runSearch(query)}.disabled(query.isEmpty || model.snapshot.busy)
                    .focused($focus,equals:"search_submit").accessibilityIdentifier("search.ai.submit")
            }
            Spacer(minLength:0)
        }.buttonStyle(TVSearchStyle()).focusSection()
    }
    private var searchInfo: some View {
        HStack(spacing:20) {
            if model.snapshot.busy || checkingLibrary { ProgressView().scaleEffect(0.65).frame(width:38) }
            AppleUIText("\(matchingSearchRows.count) results").accessibilityIdentifier("search.results.count")
            if checkingLibrary { Text("Checking libraries…").foregroundStyle(.secondary) }
            else if focus=="query" || focus?.hasPrefix("suggest_")==true {
                ForEach(suggestions,id:\.self) { value in
                    Button { runSearch(value);focus="query" } label:{Text(verbatim:value).frame(maxWidth:310)}
                        .buttonStyle(TVSearchStyle()).focused($focus,equals:"suggest_"+value)
                }
            } else {
                Text(LocalizedStringKey(sortChoices.first { $0.id==searchOrder }?.label ?? "Best match")).foregroundStyle(.secondary)
                if !availability.isEmpty { Text(availability=="library" ? "In my library" : availability) }
                if !languageFilter.isEmpty { Text("Plex audio · \(languageFilter.uppercased())") }
            }
            Spacer()
        }.font(.system(size:24,weight:.medium)).frame(height:56)
    }
    private func updateSearchQuery(_ value: String) {
        model.presenter.query(value: value)
        if !initializedSearchOrder && value.trimmingCharacters(in: .whitespacesAndNewlines).count >= 2 {
            initializedSearchOrder = true
            applySearch()
        }
    }
    private var searchResultSections: [TVSearchResultSection] {
        let rows = matchingSearchRows
        guard searchType.isEmpty, query.trimmingCharacters(in: .whitespacesAndNewlines).count >= 2 else {
            return [TVSearchResultSection(id: "all", title: nil, rows: rows)]
        }
        return [
            TVSearchResultSection(id: "movie", title: "Movies", rows: rows.filter { $0.mediaType == "movie" }),
            TVSearchResultSection(id: "tv", title: "TV Shows", rows: rows.filter { $0.mediaType == "tv" }),
            TVSearchResultSection(id: "people", title: "People", rows: rows.filter { $0.mediaType == "person" }),
        ].filter { !$0.rows.isEmpty }
    }
    private var searchPage: some View {
        let sections = searchResultSections
        let lastResultID = sections.last?.rows.last?.id
        return Group {
            VStack(alignment:.leading,spacing:4) {
                searchTools
                searchInfo
                if let error = model.decodingError ?? model.snapshot.error {
                    HStack {
                        AppleUIText(error).font(AppleTypography.body).foregroundStyle(.secondary)
                        Button("Try again") { model.presenter.retrySearch() }.buttonStyle(TVSearchStyle())
                    }
                }
                HStack(alignment: .top, spacing: 32) {
                    if focusPreview.enabled("page:search") && !matchingSearchRows.isEmpty {
                        ScrollView {
                            LazyVStack(alignment: .leading, spacing: 16) {
                                ForEach(sections) { section in
                                    TVFocusPreviewRows(rows: section.rows, focus: $focus, appeared: { row in
                                        if row.id == lastResultID { model.presenter.loadMore() }
                                    }, sectionTitle: section.title, scrollIDPrefix: section.id) { row in
                                        openPoster(row, id: "grid_" + row.id)
                                    }
                                }
                            }.padding(.vertical, 16).padding(.horizontal, 8)
                        }.accessibilityIdentifier("search.results")
                    } else {
                        searchResultGrid(sections, lastResultID: lastResultID)
                        if let selected = heroRow.flatMap({ selected in matchingSearchRows.first { $0.id == selected.id } }) ?? sections.first?.rows.first {
                            TVSearchPreview(row: selected, focusBinding: $focus, active: !menuOpen && !showSearchFilters && personID==nil && playback==nil) { actor in
                                savedFocus = "search_cast_\(actor.id)"; personID = String(actor.id)
                            }
                        }
                    }
                }.frame(maxHeight: .infinity)
            }.padding(.horizontal, 32)
                .accessibilityElement(children: .contain).accessibilityIdentifier("search.page")
        }.task(id:searchOwner) {
            searchGrid.restore()
        }.task(id:libraryRequest) { await refreshLibraryMatches() }
        .onChange(of:query) { _,_ in libraryResults=[:];checkedAudio=[] }

    }
    private func searchResultGrid(_ sections: [TVSearchResultSection], lastResultID: String?) -> some View {
        GeometryReader { geometry in
            // Reserve two complete rows, including headings and enlarged focused posters.
            let headingSpace: CGFloat = sections.first?.title == nil ? 0 : CGFloat(min(sections.count, 2)) * 36
            let twoRowWidth = max(1, ((geometry.size.height - 88 - 16 - headingSpace) / 2 - 72) * preferences.cardAspect / 1.12)
            let automaticColumns = 6
            let columns = searchGrid.count == 0 ? automaticColumns : searchGrid.count
            let cellWidth = max(1, (geometry.size.width - 64 - CGFloat(columns - 1) * 22) / CGFloat(columns))
            let cardWidth = min(cellWidth, searchGrid.count == 0 ? twoRowWidth : max(1, (geometry.size.height - 170) * preferences.cardAspect / 1.12))
            ScrollViewReader { resultScroll in
                ScrollView {
                    if matchingSearchRows.isEmpty && !model.snapshot.busy && !checkingLibrary &&
                        model.snapshot.error == nil && model.decodingError == nil {
                        VStack(alignment: .leading, spacing: 16) {
                            AppleUIText(query.isEmpty ? "Find your next watch" : "No results").font(AppleTypography.title2)
                            if hasSearchFilters { Button("Reset filters",action:resetSearch).buttonStyle(TVSearchStyle()) }
                            if !model.snapshot.rows.isEmpty { Button("Load more",action:{model.presenter.loadMore()}).buttonStyle(TVSearchStyle()) }
                            AppleUIText(query.isEmpty ? "Enter a title or choose a recent search." : "Try another title or change the filters.").font(AppleTypography.body).foregroundStyle(.secondary)
                            if !query.isEmpty && !hasSearchFilters {
                                Button("Content sources") {
                                    savedFocus=focus
                                    openConnectionSettings("Content sources")
                                }.buttonStyle(TVSearchStyle()).focused($focus,equals:"search_sources")
                            }
                        }.frame(maxWidth: .infinity, alignment: .leading).padding(32)
                    } else {
                        LazyVStack(alignment: .leading, spacing: 8) {
                            ForEach(sections) { section in
                                ForEach(0..<((section.rows.count + columns - 1) / columns), id: \.self) { index in
                                    searchResultRow(section, index: index, columns: columns, cellWidth: cellWidth,
                                        cardWidth: cardWidth, lastResultID: lastResultID)
                                }
                            }
                        }.padding(.horizontal, 32).padding(.vertical, 24)
                            .padding(.bottom, max(40, geometry.size.height - (cardWidth / preferences.cardAspect * 1.04 + 80)))
                    }
                }.clipped().accessibilityIdentifier("search.results")
                    .task(id: focus) {
                        guard let id = focus else { return }
                        let target = sections.lazy.compactMap { section in
                            section.rows.firstIndex { id == "grid_\($0.id)" }.map { section.rowID($0 / columns) }
                        }.first
                        guard let row = target, searchVisibleRow != row else { return }
                        // Align the full row after tvOS centers the newly focused poster.
                        do { try await Task.sleep(for: .milliseconds(350)) } catch { return }
                        guard !Task.isCancelled, focus == id else { return }
                        searchVisibleRow = row
                        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.18)) { resultScroll.scrollTo(row, anchor: .top) }
                    }
                    .onChange(of: query) { _, _ in searchVisibleRow = nil }
                    .onChange(of: searchType) { _, _ in searchVisibleRow = nil }
                    .onChange(of: searchGrid.count) { _, _ in searchVisibleRow = nil }
            }
        }
    }
    private func searchResultRow(_ section: TVSearchResultSection, index: Int, columns: Int, cellWidth: CGFloat,
                                 cardWidth: CGFloat, lastResultID: String?) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            if index == 0, let title = section.title {
                Text(title).font(AppleTypography.title3)
                    .accessibilityAddTraits(.isHeader)
                    .accessibilityIdentifier("search.section.\(section.id)")
            }
            HStack(alignment: .top, spacing: 22) {
                ForEach(Array(section.rows.dropFirst(index * columns).prefix(columns))) { row in
                    poster(row, prefix: "grid", widthOverride: cardWidth, captionSpacing: 6)
                        .frame(width: cellWidth, alignment: .leading)
                        .onAppear { if row.id == lastResultID { model.presenter.loadMore() } }
                }
                Spacer(minLength: 0)
            }
        }.padding(.top, index == 0 && section.title != nil ? 8 : 0)
            .id(section.rowID(index)).focusSection()
    }
    private var jellyfinLookupKey: String? { AppleJellyfinTitleLookup.key(item: model.presenter.detailItem(), state: preferences.state) }
    private var currentJellyfin: AppleJellyfinTitleLookup? { jellyfinLookup?.key == jellyfinLookupKey ? jellyfinLookup : nil }
    private var primaryOnJellyfin: Bool {
        let target = model.presenter.detailPlaybackTarget()
        return currentJellyfin?.hasCopy(isSeries: model.snapshot.detailType == "tv", season: target.season?.int32Value,
                                      episode: target.episode?.int32Value) == true
    }

    private var jellyfinServers: [LibraryServer] {
        var servers = preferences.state.jellyfinServers
        let url = preferences.state.jellyfinServerUrl
        if preferences.state.jellyfinConnected && !servers.contains(where: { $0.url == url }) {
            servers.insert(LibraryServer(url: url, name: url), at: 0)
        }
        return servers
    }

    private var embyLookupKey: String? { AppleEmbyTitleLookup.key(item: model.presenter.detailItem(), state: preferences.state) }
    private var plexAvailabilityKey: String? {
        let features = AppleViewModels.shared.nativeFeatures()
        guard preferences.state.plexConnected, features.canOpenExternalLibrary(), let item = model.presenter.detailItem() else { return nil }
        let episodes = model.snapshot.rows.map { String($0.episode) }.joined(separator: ",")
        return [features.owner(), String(preferences.state.plexServerRevision), preferences.state.plexServerUrl,
                preferences.state.plexServers.map(\.url).joined(separator: ","), item.id, item.type.name, item.tmdbId?.stringValue ?? "",
                String(model.snapshot.selectedSeason), episodes].joined(separator: "|")
    }

    private var currentPlex: PlexCatalogAvailability? {
        plexAvailability?.key == plexAvailabilityKey ? plexAvailability?.value : nil
    }

    private func loadPlexAvailability() async {
        guard let key = plexAvailabilityKey, let item = model.presenter.detailItem() else { plexAvailability = nil; return }
        let episodes = model.snapshot.rows.filter { $0.mediaType == "episode" }.map { KotlinInt(value: Int32($0.episode)) }
        let available = try? await AppleViewModels.shared.nativeFeatures().plexAvailability(item: item,
            season: Int32(model.snapshot.selectedSeason), episodes: episodes)
        guard !Task.isCancelled, key == plexAvailabilityKey else { return }
        plexAvailability = available.map { (key, $0) }
        plexLanguageLookup = nil
        guard available?.titleAvailable == true,
              let match = try? await AppleViewModels.shared.nativeFeatures().plexCatalogMatch(item: item),
              key == plexAvailabilityKey else { return }
        if item.type == .movie {
            let languages = (try? await AppleViewModels.shared.nativeFeatures().plexMovieAudioLanguages(item: item, match: match)) ?? []
            guard !Task.isCancelled, key == plexAvailabilityKey else { return }
            plexLanguageLookup = (key, languages, [:])
        } else {
            let values = (try? await AppleViewModels.shared.nativeFeatures().plexSeasonAvailability(item: item, match: match,
                season: Int32(model.snapshot.selectedSeason), episodeNumbers: episodes)) ?? []
            guard !Task.isCancelled, key == plexAvailabilityKey else { return }
            let byEpisode = Dictionary(uniqueKeysWithValues: values.map { (Int($0.episodeNumber), $0.audioLanguages ?? []) })
            let languages = Array(Set(byEpisode.values.flatMap { $0 })).sorted()
            plexLanguageLookup = (key, languages, byEpisode)
        }
    }

    private var primaryOnPlex: Bool {
        guard let currentPlex else { return false }
        guard model.snapshot.detailType == "tv" else { return currentPlex.titleAvailable }
        let target = model.presenter.detailPlaybackTarget()
        guard target.season?.int32Value == Int32(model.snapshot.selectedSeason), let episode = target.episode?.int32Value else { return false }
        return currentPlex.episodeAvailability(episode: episode)?.boolValue == true
    }

    private func plexBadge(_ available: Bool, languages: [String] = []) -> some View {
        let color = available ? Color.green : Color.red
        let options = SourceLanguages.shared.allOptions()
        let flags = Array(Set(languages.compactMap { code in
            SourceLanguages.shared.normalize(value: code).flatMap { normalized in options.first { $0.code == normalized }?.flag }
        })).sorted()
        return HStack(spacing: 8) {
            Text("Plex").font(AppleTypography.caption.weight(.semibold)).foregroundStyle(color)
            ForEach(Array(flags.prefix(3)), id: \.self) { Text($0).font(AppleTypography.body) }
        }
            .padding(.horizontal, 6).padding(.vertical, 3)
            .background(.black.opacity(0.9), in: RoundedRectangle(cornerRadius: 5))
            .overlay { RoundedRectangle(cornerRadius: 5).strokeBorder(color.opacity(0.7)) }
            .accessibilityLabel(available ? Text("Available on Plex") : Text("Unavailable on Plex"))
    }
    private var currentEmby: AppleEmbyTitleLookup? { embyLookup?.key == embyLookupKey ? embyLookup : nil }
    private var primaryOnEmby: Bool {
        let target = model.presenter.detailPlaybackTarget()
        return currentEmby?.hasCopy(isSeries: model.snapshot.detailType == "tv", season: target.season?.int32Value,
                                    episode: target.episode?.int32Value) == true
    }

    @ViewBuilder
    private func libraryServerMenu(_ provider: String, servers: [LibraryServer], season: KotlinInt? = nil, episode: KotlinInt? = nil) -> some View {
        if servers.count > 1 {
            Menu("Choose \(provider) server") {
                ForEach(servers, id: \.url) { server in
                    Button(server.name) {
                        protectedPlayback { model.presenter.playOnLibraryServer(season: season, episode: episode, provider: provider, serverUrl: server.url) }
                    }
                }
            }
        } else {
            Button("Watch on \(provider)") {
                protectedPlayback { model.presenter.playOnLibraryServer(season: season, episode: episode, provider: provider, serverUrl: nil) }
            }
        }
    }

    private struct TVWatchRequest {
        let detail: String
        let owner: String
        let row: TVRow?
        let options: [String]
    }
    @State private var watchRequest: TVWatchRequest?

    private func watchNow(_ row: TVRow? = nil) {
        guard let id = model.snapshot.detailId else { return }
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        let order = WatchNowStore.shared.read(owner)
        var options: [String] = []
        if let row {
            let key = "s\(row.season)e\(row.episode)"
            if currentPlex?.episodeAvailability(episode: Int32(row.episode))?.boolValue == true { options.append("plex") }
            if currentJellyfin?.availability.playableKeys.contains(key) == true { options.append("jellyfin") }
            if currentEmby?.availability.episodeKeys.contains(key) == true { options.append("emby") }
        } else {
            if primaryOnPlex { options.append("plex") }
            if primaryOnJellyfin { options.append("jellyfin") }
            if primaryOnEmby { options.append("emby") }
        }
        if options.isEmpty || preferences.state.hasStreamAddon { options.append("extensions") }
        let request = TVWatchRequest(detail: id, owner: owner, row: row, options: order.ordered(options))
        if let source = order.mode == .automatic ? options.first : order.decision(options) {
            playWatchSource(source, request)
        } else { watchRequest = request }
    }

    private func playWatchSource(_ source: String, _ request: TVWatchRequest) {
        guard model.snapshot.detailId == request.detail, request.owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
        let season = request.row.map { KotlinInt(value: Int32($0.season)) }
        let episode = request.row.map { KotlinInt(value: Int32($0.episode)) }
        protectedPlayback {
            switch source {
            case "plex": model.presenter.playOnPlex(season: season, episode: episode, serverUrl: nil)
            case "jellyfin", "emby":
                model.presenter.playOnLibraryServer(season: season, episode: episode,
                    provider: source == "emby" ? "Emby" : "Jellyfin", serverUrl: nil)
            default:
                if let row = request.row { select(row) }
                else { model.presenter.play() }
            }
        }
    }

    private var detailActions: some View {
                        HStack(spacing: 20) {
                            Button { closeDetail() } label: {
                                Label("Back", systemImage: "chevron.left")
                            }.focused($focus, equals: "detail_back").accessibilityIdentifier("detail.back")
                            Button {
                                watchNow()
                            } label: {
                                Label(model.snapshot.primaryPlayLabel, systemImage: "play.fill")
                                    .font(.headline).frame(minWidth: 210)
                            }
                                .focused($focus, equals: "play").id("play").accessibilityIdentifier("detail.watch")
                                .confirmationDialog("Watch from", isPresented: Binding(
                                    get: { watchRequest != nil }, set: { if !$0 { watchRequest = nil } }
                                ), titleVisibility: .visible, presenting: watchRequest) { request in
                                    ForEach(request.options, id: \.self) { source in
                                        Button(WatchNowOrder().label(source)) { playWatchSource(source, request) }
                                    }
                                    Button("Cancel", role: .cancel) {}
                                }
                                .buttonStyle(AppleAccessButtonStyle(tone: .primary))
                            if model.snapshot.trailer != nil { Button("Trailer") { savedFocus = focus; trailer = true }.focused($focus, equals: "trailer") }
                            Button { model.presenter.toggleWatchlist() } label: { AppleUILabel(model.snapshot.inWatchlist ? "In watchlist" : "Watchlist", systemImage: model.snapshot.inWatchlist ? "bookmark.fill" : "bookmark") }.focused($focus, equals: "watchlist")
                            Button { model.presenter.toggleFavorite() } label: { Image(systemName: model.snapshot.favorite ? "heart.fill" : "heart") }.focused($focus, equals: "favorite").accessibilityLabel("Favorite")
                            if let id = model.snapshot.detailId, AppleViewModels.shared.nativeFeatures().canManageContinueWatching() {
                                Button {
                                    savedFocus = focus; continueManagementNextFocus = nil
                                    continueManagementItem = model.presenter.detailItem()
                                } label: { Image(systemName: "ellipsis.circle") }
                                .focused($focus, equals: "continue_manage").accessibilityLabel("Manage Continue Watching")
                            }
                            Menu {
                                Button { savedFocus = "detail_more"; showPersonalRating = true } label: {
                                    Label("Rate", systemImage: "star")
                                }.accessibilityIdentifier("detail.rate")
                                Button(model.snapshot.watched ? "Mark unwatched" : "Mark watched") { model.presenter.watched() }
                                if !model.snapshot.seasonNumbers.isEmpty { Button("Mark season \(model.snapshot.selectedSeason) watched") { model.presenter.watchedSeason(number: Int32(model.snapshot.selectedSeason)) } }
                                if model.snapshot.canRequest { Button("Request library copy") { model.presenter.requestCopy() } }
                                if primaryOnPlex || primaryOnJellyfin || primaryOnEmby {
                                    Button("Choose other sources") { protectedPlayback { model.presenter.play() } }
                                }
                                if primaryOnPlex && preferences.state.plexServers.count > 1 {
                                    Menu("Choose Plex server") {
                                        ForEach(preferences.state.plexServers, id: \.url) { server in
                                            Button(server.name) { protectedPlayback { model.presenter.playOnPlex(season: nil, episode: nil, serverUrl: server.url) } }
                                        }
                                    }
                                }
                                if primaryOnJellyfin {
                                    libraryServerMenu("Jellyfin", servers: jellyfinServers)
                                }
                                if primaryOnEmby {
                                    libraryServerMenu("Emby", servers: preferences.state.embyServers)
                                }
                                if !preferences.state.seerrRequestSiteUrls.isEmpty,
                                   AppleViewModels.shared.nativeFeatures().canOpenExternalLibrary(),
                                   let item = model.presenter.detailItem(), !item.isContentPlaceholder && !item.isStubDetail {
                                    Button("Request from Seerr") {
                                        savedFocus = focus
                                        seerrTitle = TVSeerrTitleSelection(item: item, season: Int32(model.snapshot.selectedSeason))
                                    }
                                }
                            } label: { Label("More", systemImage: "ellipsis") }.focused($focus, equals: "detail_more")
                                .accessibilityLabel("More").accessibilityIdentifier("detail.more")
                        }.focusSection()
                            .onMoveCommand { direction in
                                if direction == .left && focus == "play" { focus = "detail_back" }
                                else if direction == .right && focus == "detail_back" { focus = "play" }
                                else if direction == .up && detailSynopsisTruncated { focus = "detail_overview" }
                            }

    }
    private func libraryStatusLabel(_ value: String) -> String {
        ["UNCONFIGURED": "Not connected", "NOT_REQUESTED": "Not in library", "PENDING_APPROVAL": "Awaiting approval",
         "APPROVED": "Request approved", "PROCESSING": "Preparing", "PARTIALLY_AVAILABLE": "Partially available",
         "AVAILABLE": "Available", "DECLINED": "Request declined", "FAILED": "Request failed", "DELETED": "Removed",
         "UNKNOWN": "Status unavailable"][value] ?? "Status unavailable"
    }
    private var detailArtworkURL: URL? {
        let item = model.presenter.detailItem()
        guard item?.catalogueNotice == nil, item?.isContentPlaceholder != true, item?.isStubDetail != true else { return nil }
        return (item?.titlelessBackdropUrl ?? item?.backdropUrl ?? model.snapshot.artwork ?? item?.posterUrl)
            .flatMap(URL.init(string:))
    }

    private var detailPage: some View {
        Group {
        if let notice = model.presenter.detailItem()?.catalogueNotice {
            AppleCatalogueNotice(message: notice).padding(32)
        } else {
        ScrollViewReader { scroll in
            VStack(alignment: .leading, spacing: 20) {
                if !model.snapshot.sourcePickerVisible {
                HStack(alignment: .top, spacing: 56) {
                    VStack(alignment: .leading, spacing: 12) {
                        AppleMediaTitle(title: model.snapshot.title, logoURL: model.snapshot.logo, maximumWidth: 420,
                            mediaID: model.snapshot.detailId, mediaType: model.snapshot.detailType, catalogueItem: model.presenter.detailItem())
                            .frame(minHeight: 80, alignment: .leading)
                        if let item = model.presenter.detailItem() { AppleDetailRatings(item: item) }
                        else { AppleRatingRow(values: model.snapshot.ratings.map { AppleRatingValue(provider: $0.provider, value: $0.value) }) }
                        if let currentPlex { plexBadge(currentPlex.titleAvailable,
                            languages: plexLanguageLookup?.key == plexAvailabilityKey ? plexLanguageLookup?.title ?? [] : []) }
                        if let available = currentEmby?.availability.titleStatus?.boolValue { AppleEmbyBadge(available: available) }
                        if let available = currentJellyfin?.availability.titleAvailable?.boolValue {
                            AppleEmbyBadge(available: available, provider: "Jellyfin")
                        }
                    }.frame(width: 460, alignment: .leading)
                    VStack(alignment: .leading, spacing: 12) {
                        AppleMetadataAttribution()
                        if let overview = fullDetailSynopsis?.overview ?? model.snapshot.overview {
                            TVExpandableSynopsis(text: overview, focus: $focus, onTruncationChange: { detailSynopsisTruncated = $0 }) {
                                savedFocus = "detail_overview"; showOverview = true
                            }
                        }
                        if let status = model.snapshot.libraryStatus {
                            AppleUIText("Library: \(libraryStatusLabel(status))")
                                .font(AppleTypography.caption).foregroundStyle(.secondary).accessibilityIdentifier("detail.library.status")
                        }
                    }.frame(maxWidth: .infinity, alignment: .leading)
                    if model.snapshot.busy { ProgressView() }
                }
                detailActions.padding(.top, 12).padding(.bottom, 8)
                if model.snapshot.detailType == "movie" {
                    Button { savedFocus = focus; showCollectionChooser = true } label: {
                        AppleUILabel(model.snapshot.collectionName ?? "Choose a collection", systemImage: "square.stack")
                    }.accessibilityIdentifier("detail.collection").focused($focus, equals: "detail_collection")
                }
                if !model.snapshot.seasonNumbers.isEmpty {
                    HStack(spacing: 16) {
                        Button("Episodes") { detailSection = "episodes" }.focused($focus, equals: "detail_tab_episodes")
                            .buttonStyle(AppleAccessButtonStyle(tone: detailSection != "cast" ? .primary : .quiet)).accessibilityIdentifier("detail.tab.episodes")
                        Button("Cast") { detailSection = "cast" }.focused($focus, equals: "detail_tab_cast")
                            .buttonStyle(AppleAccessButtonStyle(tone: detailSection == "cast" ? .primary : .quiet)).accessibilityIdentifier("detail.tab.cast")
                        Spacer()
                        if detailSection != "cast" {
                            ScrollView(.horizontal) {
                            HStack(spacing: 16) {
                            ForEach(model.snapshot.seasonNumbers, id: \.self) { number in
                                Button("Season \(number)") { model.presenter.season(number: Int32(number)) }
                                    .focused($focus, equals: "season_\(number)").accessibilityIdentifier("detail.season.\(number)").fixedSize()
                            }
                            }.padding(.vertical, 4)
                            }.scrollClipDisabled().scrollIndicators(.hidden)
                        }
                    }
                }
                }
                ScrollView {
                    VStack(alignment: .leading, spacing: 20) {
                        if !model.snapshot.sourcePickerVisible, let error = model.decodingError ?? model.snapshot.error { AppleUIText(error).font(AppleTypography.body).foregroundStyle(.secondary) }
                        if model.snapshot.sourcePickerVisible {
                            TVSourcePickerView(wrapper: model.detailStore) { source in protectedPlayback { model.selectSource(source) } }
                        } else if model.snapshot.seasonNumbers.isEmpty || detailSection == "cast" {
                            Text("Cast").font(AppleTypography.title2).id("detail.cast").accessibilityIdentifier("detail.cast.title")
                            if model.snapshot.cast.isEmpty { Text("Cast information is not available yet.").foregroundStyle(.secondary) }
                            else {
                                ScrollView(.horizontal) {
                                    HStack(alignment: .top, spacing: 20) {
                                        ForEach(model.snapshot.cast) { row in poster(row, prefix: "cast", widthOverride: 124, captionSpacing: 6) }
                                    }.padding(.horizontal, 12).padding(.vertical, 12)
                                }.scrollClipDisabled().scrollIndicators(.hidden)
                            }
                        } else {
                            LazyVStack(alignment: .leading, spacing: 16) {
                                ForEach(model.snapshot.rows) { row in
                                    compactEpisodeRow(row)
                                }
                            }
                        }
                        if !model.snapshot.sourcePickerVisible, let item = model.presenter.detailItem() { ContentCommunityPanel(item: item) }
                        if !model.snapshot.sourcePickerVisible, let shelf = model.snapshot.related {
                            VStack(alignment: .leading, spacing: 12) {
                                HStack {
                                    Text(shelf.title).font(AppleTypography.title2)
                                        .accessibilityIdentifier("detail.related.title")
                                    if model.snapshot.relatedBusy { ProgressView() }
                                }
                                if shelf.items.isEmpty {
                                    AppleUIText(model.snapshot.relatedBusy ? "Finding related titles…" : model.snapshot.relatedError == nil ? shelf.emptyMessage : "Related titles could not be loaded.")
                                        .font(AppleTypography.body).foregroundStyle(.secondary)
                                } else if focusPreview.enabled("page:related") {
                                    TVSpotlightRail(rows: shelf.items, prefix: "related", focus: $focus) { row in openPoster(row, id: "related_" + row.id) }
                                } else {
                                    ScrollView(.horizontal) {
                                        HStack(alignment: .top, spacing: 28) {
                                            ForEach(shelf.items) { row in poster(row, prefix: "related", widthOverride: model.snapshot.seasonNumbers.isEmpty ? 180 : 150) }
                                        }.padding(.horizontal, 12).padding(.vertical, 12)
                                    }.scrollClipDisabled().scrollIndicators(.hidden)
                                }
                            }.padding(.top, 8).id("detail.related")
                        }
                    }.padding(.horizontal, 32).padding(.vertical, 12).padding(.bottom, 160)
                }.clipped().frame(maxHeight: .infinity).accessibilityIdentifier("detail.content")
            }.padding(.horizontal, 32)
                .accessibilityElement(children: .contain).accessibilityIdentifier("detail.page")
                .onChange(of: focus) { _, id in
                    if let id, id.hasPrefix("row_") { withAnimation(.easeOut(duration: 0.18)) { scroll.scrollTo(id, anchor: .top) } }
                    else if let id, id.hasPrefix("cast_") { withAnimation(reduceMotion ? nil : .easeOut(duration: 0.18)) { scroll.scrollTo("detail.cast", anchor: .top) } }
                    else if let id, id.hasPrefix("related_") { withAnimation(reduceMotion ? nil : .easeOut(duration: 0.18)) { scroll.scrollTo("detail.related", anchor: .top) } }
                }
        }.task(id: "\(model.snapshot.detailId ?? "")|\(AppleViewModels.shared.nativeFeatures().owner())|\(preferences.state.appLanguage.code)") {
            fullDetailSynopsis = nil
            guard let item = model.presenter.detailItem() else { return }
            let result = try? await AppleViewModels.shared.nativeFeatures().fullSynopsis(item: item, season: nil, episode: nil, fallback: item.overview ?? "")
            guard !Task.isCancelled else { return }
            fullDetailSynopsis = result
        }
        }
        }
    }

    private var resumeRow: TVRow? {
        guard model.snapshot.screen == "home" else { return nil }
        return model.snapshot.shelves.first { $0.section == "CONTINUE_WATCHING" }?.items.first
    }
    private var queueWidth: CGFloat {
        let spacing = CGFloat(preferences.style(presetID: nil).appearance.cardSpacingDp) * 2
        return max(260, (homeShelfWidth - 16 - 3 * spacing) / 4)
    }
    private var backgroundArtwork: String? {
        let lead = activeHomeSlide ?? heroRow ?? displayedHero
        let enriched = lead.flatMap { posterMetadata.item($0) }
        return enriched?.titlelessBackdropUrl ?? enriched?.backdropUrl ?? lead?.backdrop ?? lead?.artwork ?? model.snapshot.artwork
    }

    private var browseTypes: some View {
        HStack(spacing: 16) {
            ForEach(["movies", "shows"], id: \.self) { id in
                Button(LocalizedStringKey(id == "movies" ? "Movies" : "TV Shows")) {
                    if model.snapshot.screen != id {
                        selectedMenu = id; heroRow = nil; model.presenter.activate(destination: id)
                    } else if let shelf = catalogShelves.first { focusShelfCard(shelf) }
                }.buttonStyle(AppleAccessButtonStyle(tone: selectedMenu == id ? .primary : .quiet, compact: true))
                    .focused($focus, equals: "browse_" + id)
                    .accessibilityIdentifier("browse." + id)
            }
        }.focusSection()
    }
    private var homeSlides: [TVRow] {
        guard model.snapshot.screen == "home" else { return [] }
        var result: [TVRow] = []
        var seen = Set<String>()
        func add(_ row: TVRow?) {
            guard let row, ["movie", "tv"].contains(row.mediaType), !row.targetId.isEmpty,
                  row.status != "provider_error", seen.insert(row.mediaType + ":" + row.targetId).inserted else { return }
            result.append(row)
        }
        add(resumeRow)
        if featuredHeroEnabled {
            add(model.snapshot.hero)
            let shelves = model.snapshot.shelves.filter { !["CONTINUE_WATCHING", "UP_NEXT", "SPORTS_REPLAYS", "UPCOMING_SCHEDULE"].contains($0.section) }
            for index in 0..<5 {
                for shelf in shelves where shelf.items.indices.contains(index) {
                    add(shelf.items[index])
                    if result.count == 5 { return result }
                }
            }
        }
        if let more = model.snapshot.shelves.first(where: { $0.section == "CONTINUE_WATCHING" }) {
            for next in more.items.prefix(5) where result.count < 5 { add(next) }
        }
        return result
    }
    private var activeHomeSlide: TVRow? {
        let slides = homeSlides
        return slides.first { $0.id == homeSlideID } ?? slides.first
    }
    private func resumeHero(_ row: TVRow) -> some View {
        let info = posterMetadata.item(row)
        let continuing = row.status == "continue" || row.id == resumeRow?.id
        let slides = homeSlides
        return VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 16) {
                AppleUIText(continuing ? "Continue Watching" : "Featured").textCase(.uppercase).tracking(3)
                    .font(.system(size: 21, weight: .bold)).foregroundStyle(AppleAccessTheme.action)
                if slides.count > 1 {
                    ForEach(slides) { slide in
                        Capsule().fill(slide.id == row.id ? AppleAccessTheme.accent : .white.opacity(0.4))
                            .frame(width: slide.id == row.id ? 32 : 9, height: 8)
                    }.accessibilityHidden(true)
                }
            }
            AppleMediaTitle(title: info?.title.nonEmpty ?? row.title, logoURL: info?.logoUrl ?? row.logo,
                maximumWidth: 530, mediaID: row.targetId, mediaType: row.mediaType, artworkHeight: 100, catalogueItem: info)
                .frame(width: 720, height: 106, alignment: .leading).id(row.id)
            HStack(spacing: 16) {
                if let year = info?.year?.intValue ?? row.year { Text(String(year)).font(AppleTypography.caption) }
                AppleRatingRow(values: info.map { AppleHeroBadges.merge($0, $0, retaining: posterRatings(row)) } ?? posterRatings(row))
            }
            if let overview = info?.overview?.nonEmpty ?? row.overview?.nonEmpty {
                AppleScrollingSynopsis(text: overview).frame(maxWidth: 960, alignment: .leading)
                    .accessibilityIdentifier("home.hero.synopsis")
            }
            HStack(spacing: 22) {
                if continuing && row.progress > 0 {
                    ProgressView(value: min(1, Double(row.progress))).tint(AppleAccessTheme.accent).frame(width: 300)
                }
                if continuing || row.year == nil {
                    AppleUIText(row.subtitle).font(.system(size: 23, weight: .medium))
                }
            }
            HStack(spacing: 24) {
                Button { protectedPlayback { openPoster(row, id: "home_resume", autoPlay: true) } } label: {
                    Label(continuing && row.progress > 0 ? "Resume" : "Play", systemImage: "play.fill")
                        .foregroundStyle(.black).frame(minWidth: 230, minHeight: 74)
                        .background(AppleAccessTheme.accent, in: Capsule())
                }.focused($focus, equals: "home_resume").accessibilityIdentifier("home.resume")
                    .overlay(resumeRing("home_resume"))
                Button { openPoster(row, id: "home_details") } label: {
                    Text("Details").frame(minWidth: 162, minHeight: 74).background(.primary.opacity(0.16), in: Capsule())
                }.focused($focus, equals: "home_details").accessibilityIdentifier("home.details")
                    .overlay(resumeRing("home_details"))
            }.buttonStyle(TVHeaderButtonStyle()).font(.system(size: 28, weight: .bold)).focusEffectDisabled()
                .onMoveCommand { direction in
                    if direction == .up { openMenu() }
                    if direction == .down, let first = catalogShelves.first { focusShelfCard(first) }
                }
                .contextMenu {
                    if continuing && AppleViewModels.shared.nativeFeatures().canManageContinueWatching() {
                        Button("Manage Continue Watching") { manageContinueWatching(row, prefix: "section:CONTINUE_WATCHING") }
                    }
                }
        }.frame(maxWidth: .infinity, minHeight: 436, alignment: .bottomLeading).padding(.bottom, 8)
            .focusSection()
            .task(id: posterMetadata.key(row)) { await posterMetadata.warm(row, force: true) }
            .task(id: [row.id, focus ?? "", String(slides.count), String(reduceMotion), String(voiceOver), String(scenePhase == .active)]) {
                guard slides.count > 1, !voiceOver, !reduceMotion, scenePhase == .active,
                      focus == "home_resume" || focus == "home_details" || focus == "menu_home" else { return }
                do { try await Task.sleep(for: .seconds(12)) } catch { return }
                guard !Task.isCancelled, let index = slides.firstIndex(where: { $0.id == row.id }) else { return }
                homeSlideID = slides[(index + 1) % slides.count].id
            }
    }
    private func resumeRing(_ id: String) -> some View {
        Capsule().strokeBorder(focus == id ? Color.primary : .clear, lineWidth: 4).padding(-8)
    }

    private var displayedHero: TVRow? {
        if focus?.hasPrefix("genre.") == true { return genreHeroRow }
        if model.snapshot.screen == "home" {
            let items = model.snapshot.shelves.flatMap { $0.items }
            return heroRow.flatMap { selected in
                items.first { $0.id == selected.id && ["movie", "tv"].contains($0.mediaType) }
            } ?? model.snapshot.hero
        }
        if ["movies", "shows"].contains(model.snapshot.screen) {
            return heroRow ?? model.snapshot.rows.first ?? model.snapshot.shelves.first?.items.first
        }
        return heroRow
    }
    private var hasHeroContent: Bool { displayedHero != nil || model.snapshot.logo != nil || model.snapshot.overview != nil }
    private var fixedHero: Bool { ["home", "movies", "shows"].contains(model.snapshot.screen) }
    private var catalogBrowsing: Bool { ["movies", "shows"].contains(model.snapshot.screen) && ((focus?.hasPrefix("grid_") ?? false) || (focus?.hasPrefix("genre.") ?? false)) }
    private var heroHeader: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .top) {
                AppleMediaTitle(title: displayedHero?.title ?? model.snapshot.title,
                    logoURL: displayedHero?.logo ?? model.snapshot.logo, maximumWidth: 580,
                    mediaID: displayedHero?.targetId, mediaType: displayedHero?.mediaType ?? "movie")
                    .frame(width: 600, height: 88, alignment: .leading)
                Spacer()
                if model.snapshot.busy { ProgressView() }
            }
            AppleRatingRow(values: displayedHero.map { posterRatings($0) } ?? model.snapshot.ratings.map { AppleRatingValue(provider: $0.provider, value: $0.value) })
            if let row = displayedHero { TVRowLibraryAvailability(row: row) }
            if let overview = displayedHero.flatMap({ row in row.overview?.isEmpty == false ? row.overview : posterMetadata.item(row)?.overview }) ?? model.snapshot.overview {
                AppleScrollingSynopsis(text: overview, lines: 2)
                    .frame(maxWidth: 1100, alignment: .leading).foregroundStyle(AppleAccessTheme.text.opacity(0.92))
                    .accessibilityIdentifier("catalog.hero.overview")
            }
        }.frame(maxWidth: .infinity, alignment: .topLeading)
            .accessibilityElement(children: .contain).accessibilityIdentifier("hero.header")
            .task(id: displayedHero.map { posterMetadata.key($0) }) {
                if let row = displayedHero { await posterMetadata.warm(row) }
            }
    }
    private func posterRatings(_ row: TVRow, presetID: String? = nil) -> [AppleRatingValue] {
        let style = preferences.style(presetID: presetID)
        let enriched = posterMetadata.item(row).map { preferences.ratings($0, style: style) } ?? []
        return enriched + row.ratings.filter { source in !enriched.contains { $0.provider == source.provider } }
            .map { AppleRatingValue(provider: $0.provider, value: $0.value) }
    }
    private func replayShelfIsVisible(_ shelf: TVShelf) -> Bool {
        model.snapshot.screen == "home" && shelf.section == "SPORTS_REPLAYS" && webReplays.state?.enabled == true
    }
    private let catalogueFeaturedID = "catalogue.featured"
    private var catalogShelves: [TVShelf] {
        let shelves = sourceCatalogShelves
        let screen = model.snapshot.screen
        if resumeRow != nil {
            return shelves.compactMap { shelf -> TVShelf? in
                if shelf.section == "HERO" { return nil }
                guard shelf.section == "CONTINUE_WATCHING" else { return shelf }
                // The carousel rotates away. Keep the resume title directly accessible in this row.
                return TVShelf(id: shelf.id, title: "Up Next", items: shelf.items,
                    section: shelf.section, emptyMessage: shelf.emptyMessage, presetId: shelf.presetId)
            }
        }
        guard ["movies", "shows"].contains(screen), featuredHeroEnabled else { return shelves }
        let featured = model.snapshot.catalogueFeatured
        guard !featured.isEmpty else { return shelves }
        return [TVShelf(id: catalogueFeaturedID, title: "Featured", items: featured, section: "HERO", emptyMessage: "")] + shelves
    }
    private var sourceCatalogShelves: [TVShelf] {
        let incoming = model.snapshot.shelves.filter {
            $0.section != "STREAMING_SERVICES" && (!$0.items.isEmpty || replayShelfIsVisible($0))
        }
        guard ["movies", "shows"].contains(model.snapshot.screen), retainedCatalogueScope == catalogueScope else { return incoming }
        let retained = retainedCatalogueShelves.map { old in
            guard let latest = incoming.first(where: { $0.id == old.id }) else { return old }
            let rows = old.items.map { item in latest.items.first { $0.id == item.id } ?? item }
                + latest.items.filter { item in !old.items.contains { $0.id == item.id } }
            return TVShelf(id: latest.id, title: latest.title, items: rows, section: latest.section,
                           emptyMessage: latest.emptyMessage, presetId: latest.presetId)
        }
        return retained + incoming.filter { shelf in !retained.contains { $0.id == shelf.id } }
    }
    private var catalogueScope: String {
        AppleViewModels.shared.nativeFeatures().catalogueContentBoundary() + "|" + model.snapshot.screen + "|" + preferences.state.appLanguage.code + "|" + catalogueConfiguration.revision
    }
    private var catalogueSnapshotKey: String {
        catalogueScope + model.snapshot.shelves.map { $0.id + $0.items.map(\.id).joined(separator: ",") }.joined(separator: "|")
    }
    private func openShelfSeeAll(_ shelf: TVShelf) {
        guard let category = model.presenter.homeShelfSection(key: shelf.id) else { return }
        AppleSeeAllPreparation.prepare(category)
        savedFocus = focus; seeAllPage = TVSeeAllPage(id: category, title: shelf.title)
    }
    private func shelfHasSeeAll(_ shelf: TVShelf) -> Bool {
        !shelf.items.isEmpty && shelf.items.allSatisfy { ["movie", "tv"].contains($0.mediaType) && $0.status != "provider_error" } &&
            !["HERO", "UP_NEXT", "CONTINUE_WATCHING"].contains(shelf.section)
    }
    private func shelfCardFocus(_ shelf: TVShelf) -> String? {
        let remembered = shelfLastFocus[shelf.id]
        return remembered.flatMap { value in (value == shelf.id + ".seeAll" && shelfHasSeeAll(shelf)) || shelf.items.contains { value == shelf.id + "_" + $0.id } ? value : nil }
            ?? shelf.items.first.map { shelf.id + "_" + $0.id }
    }
    private func shelfPosterWidth(_ shelf: TVShelf) -> CGFloat {
        let style = preferences.style(presetID: shelf.presetId), count = Int(style.appearance.postersPerRow)
        if model.snapshot.screen == "home", count > 0 {
            return max(80, (homeShelfWidth - 16 - CGFloat(count - 1) * CGFloat(style.appearance.cardSpacingDp) * 2) / CGFloat(count))
        }
        return (["movies", "shows"].contains(model.snapshot.screen) ? 176 : 200) * preferences.width(presetID: shelf.presetId) / 140
    }
    private func focusShelfCard(_ shelf: TVShelf) {
        let nextFocus: String?
        switch shelf.section {
        case "SPORTS_REPLAYS": nextFocus = webReplays.state?.events.first.map { "webreplays." + $0.id } ?? "webreplays.configure"
        case "SEARCH_BAR": nextFocus = "empty_" + shelf.id
        default: nextFocus = shelfCardFocus(shelf)
        }
        if catalogSideHero {
            pendingShelfFocus = nextFocus; requestedShelfID = shelf.id
        } else { focus = nextFocus }
    }
    /// Vertical navigation is independent of a card's horizontal position.
    /// Up visits this row's actions; Down restores the next row's own card.
    private func moveShelfCard(prefix: String, from origin: String, direction: MoveCommandDirection) {
        guard direction == .up || direction == .down, model.snapshot.screen != "detail",
              let index = catalogShelves.firstIndex(where: { $0.id == prefix }) else { return }
        shelfLastFocus[prefix] = origin
        let next = index + (direction == .down ? 1 : -1)
        if catalogShelves.indices.contains(next) { focusShelfCard(catalogShelves[next]) }
        else if direction == .up {
            if activeHomeSlide != nil { focus = "home_resume" } else { openMenu() }
        }
    }
    private func poster(_ row: TVRow, prefix: String, widthOverride: CGFloat? = nil, captionSpacing: CGFloat = 6) -> some View {
        let id = "\(prefix)_\(row.id)"
        let landscape = row.status == "continue" || prefix == "continue" || prefix == "section:CONTINUE_WATCHING"
        let presetID = catalogShelves.first(where: { $0.id == prefix })?.presetId
        let cardStyle = preferences.style(presetID: presetID)
        let count = Int(cardStyle.appearance.postersPerRow)
        let shelfWidth: CGFloat? = model.snapshot.screen == "home" && count > 0 ? max(80, (homeShelfWidth - 16 - CGFloat(count - 1) * CGFloat(cardStyle.appearance.cardSpacingDp) * 2) / CGFloat(count)) : nil
        let catalogWidth: CGFloat? = count > 0 && searchGridWidth > 0 ? max(1, (searchGridWidth - CGFloat(count - 1) * 32) / CGFloat(count)) : nil
        let pageWidth = model.snapshot.screen == "search" ? searchGrid.width(available: searchGridWidth, spacing: 32, automatic: 220) : catalogWidth
        return AppleMediaCard(title: row.title, subtitle: row.subtitle, artwork: landscape || cardStyle.size.orientation == .landscape ? row.backdrop ?? row.artwork : row.artwork,
                              releaseYear: landscape ? nil : row.year, progress: Double(row.progress), width: landscape ? 320 : model.snapshot.screen == "library" ? 160 : ["movies", "shows"].contains(model.snapshot.screen) ? 176 : 200,
                              gridWidth: landscape && model.snapshot.screen == "home" ? queueWidth : widthOverride ?? shelfWidth ?? (prefix == "grid" ? pageWidth : nil), captionSpacing: captionSpacing, landscape: landscape,
                              ratings: posterRatings(row, presetID: presetID), watched: row.watched,
                              mediaID: row.mediaType == "person" ? nil : row.targetId, mediaType: row.mediaType, presetID: presetID,
                              focusBinding: $focus, focusID: id, focusScaleLimit: 1.04) {
            openPoster(row, id: id)
        }.task(id: posterMetadata.key(row)) { await posterMetadata.warm(row) }
            .overlay(alignment: .topTrailing) { if !landscape { RemainingEpisodesBadge(count: row.remainingEpisodes ?? 0).padding(12) } }
            .contextMenu {
                if ["movie", "tv"].contains(row.mediaType), AppleViewModels.shared.nativeFeatures().canManageContinueWatching() {
                    Button("Manage Continue Watching") { manageContinueWatching(row, prefix: prefix) }
                }
            }.id(id)
            .onMoveCommand { moveShelfCard(prefix: prefix, from: id, direction: $0) }
    }
    private func manageContinueWatching(_ row: TVRow, prefix: String) {
        savedFocus = focus
        continueManagementNextFocus = nil
        if row.status == "continue" {
            let rows = model.snapshot.shelves.first(where: { $0.id == prefix })?.items ?? model.snapshot.rows
            if let index = rows.firstIndex(where: { $0.id == row.id }) {
                let next = rows.indices.contains(index + 1) ? rows[index + 1] : index > 0 ? rows[index - 1] : nil
                continueManagementNextFocus = next.map { "\(prefix)_\($0.id)" }
            }
        }
        continueManagementItem = model.presenter.continueWatchingItem(mediaId: row.targetId, type: row.mediaType)
    }
    private func openPoster(_ row: TVRow, id: String, autoPlay: Bool = false) {
            savedFocus = id
            if row.mediaType == "person" { model.presenter.detailViewModel().leaveDetail(); personID = row.targetId; return }
            if row.mediaType == "channel" { protectedPlayback { model.presenter.channel(id: row.id) }; return }
            if row.mediaType == "provider", let provider = Int32(row.targetId) {
                selectedMenu = "movies"; model.presenter.streamingProvider(id: provider); return
            }
            if model.snapshot.screen == "detail", let current = model.snapshot.detailId {
                detailHistory.append((current, model.snapshot.detailType, id, detailSection, model.snapshot.selectedSeason))
            } else { detailHistory.removeAll(); detailOriginFocus = id }
            heroRow = nil; detailSection = ""
            model.presenter.open(mediaId: row.targetId, type: row.mediaType, season: Int32(row.season), episode: Int32(row.episode), autoPlay: autoPlay)
            focus = "play"
    }
    private func compactEpisodeRow(_ row: TVRow) -> some View {
        let upNext = model.snapshot.screen == "yourshows"
        return HStack(spacing: 12) {
            rowButton(row, id: "row_\(row.id)") {
                if upNext { select(row) } else { watchNow(row) }
            }
                .buttonStyle(TVRowContentButtonStyle())
            if !upNext {
                let key = "s\(row.season)e\(row.episode)"
                let hasJellyfin = currentJellyfin?.availability.playableKeys.contains(key) == true
                let hasEmby = currentEmby?.availability.episodeKeys.contains(key) == true
                if (hasJellyfin && jellyfinServers.count > 1) || (hasEmby && preferences.state.embyServers.count > 1) || (hasJellyfin && hasEmby) {
                    Menu {
                        let season = KotlinInt(value: Int32(row.season))
                        let episode = KotlinInt(value: Int32(row.episode))
                        if hasJellyfin { libraryServerMenu("Jellyfin", servers: jellyfinServers, season: season, episode: episode) }
                        if hasEmby { libraryServerMenu("Emby", servers: preferences.state.embyServers, season: season, episode: episode) }
                    } label: { Image(systemName: "server.rack") }
                    .accessibilityLabel("Choose episode server")
                }
            }
            Rectangle().fill(.white.opacity(0.10)).frame(width: 1, height: 88).accessibilityHidden(true)
            Button {
                if upNext { model.presenter.markShow(id: row.id) }
                else { model.presenter.watchedEpisode(season: Int32(row.season), episode: Int32(row.episode)) }
            } label: {
                AppleUILabel(row.watched ? "Watched" : "Mark watched", systemImage: row.watched ? "checkmark.circle.fill" : "checkmark.circle")
                    .font(.system(size: 20, weight: .medium)).lineLimit(1)
            }.buttonStyle(ApplePlayerMenuButtonStyle(compact: true))
                .frame(width: 210).focused($focus, equals: (upNext ? "watched_" : "episode_watched_") + row.id)
                .accessibilityLabel(upNext ? "Mark \(row.title) S\(row.season) E\(row.episode) watched" : "Toggle episode watched")
                .disabled(upNext && row.watched)
        }.padding(12).modifier(AppleGlassSurface(radius: 22, interactive: false))
            .id("row_\(row.id)").focusSection()
            .accessibilityElement(children: .contain).accessibilityIdentifier("episode.row." + row.id)
    }
    private func rowButton(_ row: TVRow, id: String, action: @escaping () -> Void) -> some View {
        let compact = model.snapshot.screen == "yourshows" || row.mediaType == "episode"
        return Button(action: action) { HStack(spacing: 16) {
            if let art = row.artwork {
                AppleCachedImage(url: URL(string: art)) { image in image.resizable().scaledToFit() } placeholder: { Color.clear }
                    .frame(width: model.snapshot.screen == "yourshows" ? 72 : 144, height: model.snapshot.screen == "yourshows" ? 108 : 81)
                    .clipShape(RoundedRectangle(cornerRadius: 8))
            }
            VStack(alignment: .leading, spacing: 8) {
                Text(row.title).font(AppleTypography.body.weight(.semibold)).lineLimit(2)
                AppleUIText(([model.snapshot.screen == "yourshows" ? row.year.map(String.init) : nil, row.subtitle.components(separatedBy: " · ").filter { !(calendar && model.snapshot.screen == "yourshows" && ($0 == row.airDate || $0.hasSuffix("episodes left"))) }.joined(separator: " · ").nonEmpty]
                    .compactMap { $0 }).joined(separator: " · "))
                    .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted).lineLimit(2)
                if model.snapshot.screen == "yourshows", !row.ratings.isEmpty {
                    AppleRatingRow(values: row.ratings.map { AppleRatingValue(provider: $0.provider, value: $0.value) }, compact: true)
                        .accessibilityIdentifier("yourshows.ratings.\(row.id)")
                }
                if row.mediaType == "episode" {
                    AppleUIText(row.overview?.isEmpty == false ? row.overview! : model.snapshot.hideUnwatchedSpoilers && !row.watched ? "Synopsis hidden by your spoiler setting." : "Episode synopsis is unavailable.")
                        .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted).lineLimit(2)
                        .fixedSize(horizontal: false, vertical: true)
                        .accessibilityIdentifier("detail.episode.synopsis.\(row.id)")
                    if model.snapshot.screen == "detail", let available = currentEmby?.availability.episodeStatus(key: "s\(row.season)e\(row.episode)")?.boolValue {
                        AppleEmbyBadge(available: available)
                    }
                    if model.snapshot.screen == "detail", let available = currentJellyfin?.availability.contains(key: "s\(row.season)e\(row.episode)")?.boolValue {
                        AppleEmbyBadge(available: available, provider: "Jellyfin")
                    }
                    if model.snapshot.screen == "detail", let available = currentPlex?.episodeAvailability(episode: Int32(row.episode))?.boolValue {
                        plexBadge(available, languages: plexLanguageLookup?.key == plexAvailabilityKey ? plexLanguageLookup?.episodes[row.episode] ?? [] : [])
                    }
                }
            }.frame(maxWidth: .infinity, alignment: .leading)
            Spacer(); if row.watched { Image(systemName: "checkmark.circle.fill").foregroundStyle(amber) }; if row.status == "RED" || row.status == "YELLOW" { Image(systemName: "exclamationmark.circle.fill").foregroundStyle(.red) }; Image(systemName: "chevron.right")
        }.padding(compact ? 8 : 20).frame(maxWidth: .infinity, minHeight: compact ? 124 : 95, alignment: .leading) }
        .buttonStyle(TVRowContentButtonStyle()).focused($focus, equals: id).id(compact ? "details_" + id : id)
    }
    private func select(_ row: TVRow) {
        savedFocus = "row_\(row.id)"
        if model.snapshot.screen == "connections" {
            switch row.id {
            case "account": if model.snapshot.signedIn { showSubscription = true } else { showLogin = true }
            case "debrid": openConnectionSettings("Connections")
            case "trakt": openConnectionSettings("Trakt")
            case "simkl": openConnectionSettings("SIMKL")
            case "iptv": openConnectionSettings("Channels")
            default:
                if row.targetId.hasPrefix("debrid:") {
                    provider = String(row.targetId.dropFirst("debrid:".count)).uppercased()
                    openConnectionSettings("Connections")
                } else if row.targetId.hasPrefix("trakt:") { openConnectionSettings("Trakt") }
                else if row.targetId.hasPrefix("simkl:") { openConnectionSettings("SIMKL") }
                else if row.targetId.hasPrefix("iptv:") { openConnectionSettings("Channels") }
                else if row.targetId.hasPrefix("panda:") { openConnectionSettings("Content sources") }
                else if row.targetId.hasPrefix("addon:") { openConnectionSettings("Content sources") }
                else if row.targetId.hasPrefix("seerr:") { openConnectionSettings("Seerr") }
                else if row.targetId.hasPrefix("library:") { openConnectionSettings(preferences.state.plexConnected && !preferences.state.jellyfinConnected ? "Plex" : "Jellyfin") }
                else { openConnectionSettings("Connections") }
            }
        } else if row.mediaType == "channel" { protectedPlayback { model.presenter.channel(id: row.id) } }
        else if row.mediaType == "episode" { protectedPlayback { model.presenter.episode(season: Int32(row.season), episode: Int32(row.episode)) } }
        else { detailOriginFocus = savedFocus; heroRow = nil; model.presenter.open(mediaId: row.targetId, type: row.mediaType, season: Int32(row.season), episode: Int32(row.episode), autoPlay: false); focus = "play" }
    }
    private func openConnectionSettings(_ section: String) {
        settingsSection = section
        showSettings = true
    }
    private func protectedPlayback(_ action: () -> Void) {
        savedFocus = focus
        if AppleFeatureAccess.allowed { action() }
        else { showPlaybackAccess = true }
    }
    private func closeDetail() {
        if let previous = detailHistory.popLast() {
            detailSection = previous.section
            model.presenter.open(mediaId: previous.id, type: previous.type, season: Int32(previous.season), episode: 0, autoPlay: false)
            savedFocus = previous.focus
            pendingDetailReturn = previous.id
            focus = "play"
            return
        }
        if initialItem != nil || initialMediaId != nil { dismiss(); return }
        let origin = detailOriginFocus
        heroRow = nil
        model.presenter.activate(destination: selectedMenu)
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
            menuOpen = origin == nil
            focus = origin ?? "menu_\(selectedMenu)"
        }
    }
    private func restoreFocus() {
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
            if model.snapshot.screen == "detail" {
                let available = Set(model.snapshot.cast.map { "cast_\($0.id)" }
                    + model.snapshot.rows.map { "row_\($0.id)" }
                    + (model.snapshot.related?.items ?? []).map { "related_\($0.id)" }
                    + model.snapshot.seasonNumbers.map { "season_\($0)" }
                    + ["detail_back", "play", "watchlist", "favorite", "detail_more"]
                    + (detailSynopsisTruncated ? ["detail_overview"] : [])
                    + (model.snapshot.trailer == nil ? [] : ["trailer"]))
                if let savedFocus, available.contains(savedFocus) { focus = savedFocus }
                else { focus = "play" }
                return
            }
            let rows = model.snapshot.rows + model.snapshot.shelves.flatMap { $0.items }
            if let savedFocus, savedFocus.hasPrefix("row_"), !rows.contains(where: { savedFocus == "row_\($0.id)" }) {
                focus = rows.first.map { "row_\($0.id)" } ?? "menu_\(selectedMenu)"
            } else { focus = savedFocus ?? "menu_\(selectedMenu)" }
        }
    }
    private func applySources() { model.presenter.sortSources(mode: sourceSort, quality: sourceQuality, cached: cachedOnly) }
    private var recentQueries: [String] { let _ = historyRevision; return Array((UserDefaults.standard.stringArray(forKey: "tv_search_\(AppleViewModels.shared.nativeFeatures().owner())") ?? []).prefix(12)) }
    private func rememberSearch() { let text = query.trimmingCharacters(in: .whitespacesAndNewlines); if !text.isEmpty { UserDefaults.standard.set(Array(([text] + recentQueries.filter { $0 != text }).prefix(12)), forKey: "tv_search_\(AppleViewModels.shared.nativeFeatures().owner())"); historyRevision += 1 } }
    private var sortChoices:[TVChoiceOption] {
        [("RELEVANCE","Best match"),("IMDB_SCORE_DESC","Highest IMDb rating"),("POPULARITY_DESC","Popular"),
         ("VOTE_AVERAGE_DESC","Highest TMDB rating"),("RELEASE_DATE_DESC","Newest"),("RELEASE_DATE_ASC","Oldest"),
         ("VOTE_COUNT_DESC","Most votes")].map { TVChoiceOption(id:$0.0,label:$0.1) }
    }
    private var searchFacets: [TVSearchFacet] {
        func options(_ pairs:[(String,String)]) -> [TVChoiceOption] { pairs.map { TVChoiceOption(id:$0.0,label:$0.1) } }
        if searchTool=="View" {
            var items=[TVSearchFacet("columns","Posters per row",String(searchGrid.count),options([("0","Automatic")]+(2...12).map { (String($0),String($0)) }))]
            if !focusPreview.global { items.insert(TVSearchFacet("layout","Layout",focusPreview.enabled("page:search") ? "preview" : "grid",
                options([("grid","Grid"),("preview","Focus preview")])),at:0) }
            return items
        }
        if searchTool=="Recent searches" {
            return recentQueries.enumerated().map { TVSearchFacet("history."+String($0.offset),$0.element,"") } + [TVSearchFacet("reset","Clear history","")]
        }
        let genres=AppleViewModels.shared.nativeFeatures().searchGenres(type:searchType).map { TVChoiceOption(id:String($0.id),label:$0.name) }
        let years=options([("","Any year")]+(1870...(Calendar.current.component(.year,from:Date())+6)).reversed().map { (String($0),String($0)) })
        let ratings=options([("","Any rating")]+(1...20).reversed().map { (String(Double($0)/2),String(Double($0)/2)+"+") })
        let audio = ["en","de","fr","es","it","pt","tr","ja","ko","nl","pl","ru","ar","hi","zh"].map { TVChoiceOption(id:$0,label:Locale.current.localizedString(forLanguageCode:$0) ?? $0) }
        var facets=[TVSearchFacet("genre","Genre",searchGenre,options([("","All genres")])+genres),
            TVSearchFacet("from","From year",yearFrom,years),TVSearchFacet("to","To year",yearTo,years),
            TVSearchFacet("rating","IMDb rating",minimumRating,ratings),
            TVSearchFacet("order","Sort by",searchOrder,sortChoices),
            TVSearchFacet("votes","IMDb votes",voteMinimum,options([("","Any number"),("100","100+"),("1000","1,000+"),("10000","10,000+"),("100000","100,000+")])),
            TVSearchFacet("length","Runtime",searchRuntime,options([("","Any length"),("SHORT","Under 90 min"),("STANDARD","90–150 min"),("LONG","Over 150 min")])),
            TVSearchFacet("source","Availability",availability,options([("","All sources"),("library","In my library"),("Plex","Plex"),("Jellyfin","Jellyfin"),("Emby","Emby")]))]
        if searchType != "tv" && ["","library","Plex"].contains(availability) {
            facets.append(TVSearchFacet("audio","Plex movie audio",languageFilter,options([("","Any language")])+audio))
        }
        return facets + [TVSearchFacet("reset","Reset filters","")]
    }
    private func changeFacet(_ key:String,_ value:String) {
        if searchTool=="Recent searches" {
            if key=="reset" {
                UserDefaults.standard.removeObject(forKey:"tv_search_"+searchOwner);historyRevision += 1;savedFocus="query"
            } else if let item=searchFacets.first(where:{$0.id==key}) { runSearch(item.name) }
            showSearchFilters=false;return
        }
        switch key {
        case "columns": searchGrid.select(Int(value) ?? 0);return
        case "layout":focusPreview.set("page:search",value=="preview");return
        case "genre":searchGenre=value
        case "from":yearFrom=value;if !yearTo.isEmpty && value>yearTo {yearTo=value}
        case "to":yearTo=value;if !value.isEmpty && value<yearFrom {yearFrom=value}
        case "rating":minimumRating=value
        case "order":searchOrder=value
        case "votes":voteMinimum=value
        case "length":searchRuntime=value
        case "source":availability=value;if ["Emby","Jellyfin"].contains(value) { languageFilter="" };return
        case "audio":languageFilter=value;return
        default:resetSearch();return
        }
        applySearch()
    }
    private var searchFilters: some View {
        let scope = searchType.isEmpty ? "All" : searchType=="movie" ? "Movies" : "Shows"
        return TVSearchDrawer(title:searchTool,context:[query,scope].filter { !$0.isEmpty }.joined(separator:"  /  "),
            facets:searchFacets,select:changeFacet,close:{showSearchFilters=false})
    }

}
