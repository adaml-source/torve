import Foundation
import SwiftUI
import Combine
import shared

final class HomeViewModelWrapper: ObservableObject {
    // The retained discovery tabs use Home's viewing history for featured
    // titles. Don't start another Home refresh and artwork pipeline per tab.
    @MainActor private static weak var currentDiscovery: HomeViewModelWrapper?
    @MainActor private static var discoveryOwner = ""
    @MainActor static func discovery() -> HomeViewModelWrapper {
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        if discoveryOwner == owner, let currentDiscovery { return currentDiscovery }
        let wrapper = HomeViewModelWrapper()
        discoveryOwner = owner
        currentDiscovery = wrapper
        return wrapper
    }
    let viewModel: HomeViewModel
    let watchlist = KoinViewModelFactory.watchlistViewModel()
    @Published var state: HomeUiState
    @Published var sectionConfigs: [HomeSectionConfig] = []
    @Published var customSections: [CustomSection] = []
    @Published var layoutOrder: [String] = []
    @Published var enabledServiceIds: Set<Int32> = []
    @Published var providerLogos: [Int32: String] = [:]
    @Published private(set) var featured: [MediaItem] = []
    @Published private(set) var preparingFeatured = false
    @MainActor lazy var heroPresentation = HomeHeroPresentation()

    private var collector: Closeable?
    private var layoutCollectors: [Closeable] = []
    private var artworkTask: Task<Void, Never>?
    private var publicationTask: Task<Void, Never>?
    private var firstContentPublished = false
    private var artworkPlan: [AppleArtworkRequest] = []
    private var preparedRowWindows = Set<String>()
    private var preparedPublication = ""
    private var featuredPublication: Task<Void, Never>?
    private var featuredScope = ""
    private var featuredKey = ""
    private var pendingFeatured: [MediaItem] = []
    private var catalogueObserver: AnyCancellable?

    init() {
        self.viewModel = KoinViewModelFactory.homeViewModel()
        self.state = viewModel.state.value as! HomeUiState
        self.sectionConfigs = viewModel.sectionConfigs.value as? [HomeSectionConfig] ?? []
        self.customSections = viewModel.customSections.value as? [CustomSection] ?? []
        self.layoutOrder = viewModel.homeLayoutOrder.value as? [String] ?? []
        self.enabledServiceIds = Set((viewModel.enabledServiceIds.value as? Set<KotlinInt> ?? []).map(\.int32Value))
        self.providerLogos = Dictionary(uniqueKeysWithValues: (viewModel.providerLogos.value as? [KotlinInt: String] ?? [:]).map { ($0.key.int32Value, $0.value) })
        self.collector = nil
        collector = FlowCollectorHelper.shared.collect(flow: viewModel.state) { [weak self] newState in
            DispatchQueue.main.async {
                if let self, let s = newState as? HomeUiState {
                    self.publish(s)
                }
            }
        }
        layoutCollectors = [
            FlowCollectorHelper.shared.collect(flow: watchlist.state) { [weak self] _ in
                // Read the current profile's value at render time, even if a callback was queued earlier.
                DispatchQueue.main.async { self?.objectWillChange.send() }
            },
            FlowCollectorHelper.shared.collect(flow: viewModel.sectionConfigs) { [weak self] value in
                DispatchQueue.main.async {
                    let configs = value as? [HomeSectionConfig] ?? []
                    if self?.sectionConfigs != configs { self?.sectionConfigs = configs }
                }
            },
            FlowCollectorHelper.shared.collect(flow: viewModel.customSections) { [weak self] value in
                DispatchQueue.main.async {
                    let sections = value as? [CustomSection] ?? []
                    if self?.customSections != sections { self?.customSections = sections }
                }
            },
            FlowCollectorHelper.shared.collect(flow: viewModel.homeLayoutOrder) { [weak self] value in
                DispatchQueue.main.async {
                    let order = value as? [String] ?? []
                    if self?.layoutOrder != order { self?.layoutOrder = order }
                }
            },
            FlowCollectorHelper.shared.collect(flow: viewModel.enabledServiceIds) { [weak self] value in
                DispatchQueue.main.async {
                    let ids = Set((value as? Set<KotlinInt> ?? []).map(\.int32Value))
                    if self?.enabledServiceIds != ids { self?.enabledServiceIds = ids }
                }
            },
            FlowCollectorHelper.shared.collect(flow: viewModel.providerLogos) { [weak self] value in
                DispatchQueue.main.async {
                    let logos = value as? [KotlinInt: String] ?? [:]
                    let mapped = Dictionary(uniqueKeysWithValues: logos.map { ($0.key.int32Value, $0.value) })
                    if self?.providerLogos != mapped { self?.providerLogos = mapped }
                }
            },
        ]
        Task { @MainActor [weak self] in
            if let self {
                self.warmArtwork(self.state)
                self.catalogueObserver = ExtensionCardRatingsConfiguration.shared.$revision.dropFirst()
                    .receive(on: DispatchQueue.main).sink { [weak self] _ in
                        if let self { self.prepareFeatured(self.state) }
                    }
            }
        }
    }

    deinit { publicationTask?.cancel(); artworkTask?.cancel(); featuredPublication?.cancel(); collector?.close(); layoutCollectors.forEach { $0.close() } }

    @MainActor private func publish(_ value: HomeUiState) {
        publicationTask?.cancel()
        publicationTask = Task { [weak self] in
            guard let self else { return }
            let incomingRows = layoutRows(value)
            let firstCards = Array(incomingRows.lazy.filter { !$0.items.isEmpty }.prefix(4)).flatMap { Array($0.items.prefix(3)) }
            let language = ApplePreferencesStore.shared.state.appLanguage.code
            let presentation = language + ":" + firstCards.map(\.appleShelfID).joined(separator: "|")
            if !firstCards.isEmpty, preparedPublication != presentation {
                await ApplePosterPreparation.prepareCached(Array(firstCards), language: language, deadlineMilliseconds: 120)
                guard !Task.isCancelled else { return }
                preparedPublication = presentation
            }
            if !self.firstContentPublished {
                var images: [AppleArtworkRequest] = []
                func append(_ address: String?) {
                    if let address, let url = URL(string: address) { images.append(AppleArtworkRequest(url: url)) }
                }
                for item in Self.featuredItems(value).prefix(1) { append(item.backdropUrl ?? item.posterUrl); append(item.logoUrl) }
                for item in value.continueWatching.prefix(2) { append(item.backdropUrl ?? item.posterUrl) }
                await AppleArtworkCache.shared.prefetchCached(images)
            }
            guard !Task.isCancelled else { return }
            self.state = value
            self.prepareFeatured(value)
            #if DEBUG
            AppleHomeCarouselTrace.record("home", ["ids": Self.featuredItems(value).map(\.appleShelfID), "loading": value.isLoading])
            #endif
            #if DEBUG && os(iOS)
            AppleGRootMetrics.home(value)
            #endif
            if !value.shelves.isEmpty || !value.continueWatching.isEmpty { self.firstContentPublished = true }
            self.warmArtwork(value)
        }
    }

    /// Home publishes partial catalogue sets in arrival order. Keep the current
    /// cohort until membership has settled; other Home rows still publish freely.
    @MainActor private func prepareFeatured(_ value: HomeUiState) {
        let scope = HomeHeroPresentation.presentationScope
        if scope != featuredScope {
            featuredPublication?.cancel(); featured = []; featuredKey = ""; featuredScope = scope
        }
        let candidates = Self.featuredItems(value)
        pendingFeatured = candidates
        let key = scope + candidates.map(\.appleShelfID).joined(separator: "\n")
        guard key != featuredKey else {
            if Set(featured.map(\.appleShelfID)) == Set(candidates.map(\.appleShelfID)) {
                let incoming = Dictionary(uniqueKeysWithValues: candidates.map { ($0.appleShelfID, $0) })
                featured = featured.compactMap { incoming[$0.appleShelfID] }
            }
            return
        }
        featuredKey = key; featuredPublication?.cancel()
        preparingFeatured = !candidates.isEmpty
        featuredPublication = Task { @MainActor [weak self] in
            let order = await HomeHeroCache.shared.orderedCohort(scope: scope, ids: candidates.map(\.appleShelfID))
            if order == nil {
                do { try await Task.sleep(for: .seconds(2)) } catch { return }
            }
            guard let self, !Task.isCancelled, featuredKey == key, featuredScope == scope,
                  HomeHeroPresentation.presentationScope == scope else { return }
            featured = pendingFeatured
            preparingFeatured = false
            #if DEBUG
            AppleHomeCarouselTrace.record("cohort", ["ids": featured.map(\.appleShelfID)])
            #endif
        }
    }

    static func featuredItems(_ state: HomeUiState) -> [MediaItem] {
        FeaturedDiscovery.shared.home(state: state, allowBuiltIn: !ExtensionRuntimePolicy.shared.userMetadataOnly, mediaType: nil)
    }

    static func requiresBuiltInCatalogue(_ section: HomeSection) -> Bool {
        if section.name == "NEW_RELEASES" { return true }
        switch section {
        case .actors, .directors, .trendingMovies, .trendingTv, .popularMovies,
             .nowPlaying, .recommended, .topRated, .hiddenGems,
             .becauseYouWatched, .becauseYouWatchedMovies, .becauseYouWatchedTv: return true
        default: return false
        }
    }

    @MainActor private func warmArtwork(_ state: HomeUiState) {
        let rows = layoutRows(state).filter { row in
                guard !ApplePreferencesStore.shared.state.tmdbCatalogueEnabled, let section = row.section else { return true }
                if section.name == "NEW_RELEASES" { return false }
                switch section {
                case .hero: return ExtensionRuntimePolicy.shared.userMetadataOnly
                case .actors, .directors, .streamingServices,
                     .trendingMovies, .trendingTv, .popularMovies, .nowPlaying,
                     .recommended, .topRated, .hiddenGems,
                     .becauseYouWatched, .becauseYouWatchedMovies, .becauseYouWatchedTv: return false
                default: return true
                }
            }
        var plan: [AppleArtworkRequest] = []
        func append(_ address: String?, pixels: Int = 1600) {
            if let address, let url = URL(string: address) { plan.append(AppleArtworkRequest(url: url, maxPixelSize: pixels)) }
        }
        if rows.contains(where: { $0.section == .hero }) {
            for item in Self.featuredItems(state).prefix(2) {
                append(item.titlelessBackdropUrl ?? item.backdropUrl)
                append(item.logoUrl.flatMap(URL.init(string:)).map { AppleClearLogo.url($0).absoluteString })
            }
        }
        for row in rows.filter({ $0.section != .hero && !$0.items.isEmpty }).prefix(4) {
            let landscape = ApplePreferencesStore.shared.style(presetID: row.presetId).size.orientation == .landscape
            for item in row.items.prefix(6) {
                append(landscape ? item.backdropUrl ?? item.posterUrl : item.posterUrl,
                    pixels: landscape ? 1600 : AppleArtworkRequest.posterPixels)
            }
        }
        guard plan != artworkPlan else { return }
        artworkPlan = plan; artworkTask?.cancel()
        artworkTask = Task(priority: .userInitiated) { await AppleArtworkCache.shared.prefetch(plan) }
    }

    var rows: [AppleHomeLayoutRow] { layoutRows(state) }

    private func layoutRows(_ value: HomeUiState) -> [AppleHomeLayoutRow] {
        AppleHomeLayoutPolicy.shared.rowsWithWatchlist(state: value, configs: sectionConfigs,
            customSections: customSections, layoutOrder: layoutOrder,
            watchlist: watchlist.state.value as! WatchlistUiState)
    }

    @MainActor func prepareArtwork(from rowKey: String) {
        let visible = rows.filter { !$0.items.isEmpty }
        guard let index = visible.firstIndex(where: { $0.key == rowKey }) else { return }
        let window = Array(visible.dropFirst(index).prefix(4))
        let items = window.flatMap { Array($0.items.prefix(3)) }
        let language = ApplePreferencesStore.shared.state.appLanguage.code
        let key = language + ":" + items.map(\.appleShelfID).joined(separator: "|")
        guard preparedRowWindows.insert(key).inserted else { return }
        if preparedRowWindows.count > 100 { preparedRowWindows = [key] }
        Task { @MainActor in
            for row in window {
                await AppleIMDbEnrichment.prime(Array(row.items.prefix(5)), presetID: row.presetId)
            }
            // Include tiny poster and backdrop previews before the next Home
            // rows enter the viewport. Full artwork continues independently.
            await ApplePosterPreparation.prepareCached(items, language: language)
        }
    }

    func openRow(_ row: AppleHomeLayoutRow) -> String {
        // The shared See All screen can reopen retained snapshots and supports
        // custom discovery pagination. Built-in rows use their normal loader.
        if let category = row.seeAllSection, !category.hasPrefix("shelf:") {
            if category.hasPrefix("addon:") {
                AppleViewModels.shared.nativeFeatures().retainHomeShelf(key: category, title: row.title, items: row.items)
            }
            return category
        }
        AppleViewModels.shared.nativeFeatures().retainHomeShelf(key: row.key, title: row.title, items: row.items)
        return "shelf:\(row.key)"
    }

    var layoutEntries: [AppleHomeLayoutEntry] {
        AppleHomeLayoutPolicy.shared.editorRows(state: state, configs: sectionConfigs,
                                                customSections: customSections, layoutOrder: layoutOrder)
    }

    func moveLayoutRows(from source: IndexSet, to destination: Int, entries: [AppleHomeLayoutEntry]? = nil) {
        var keys = (entries ?? layoutEntries).map(\.key)
        keys.move(fromOffsets: source, toOffset: destination)
        let updated = AppleHomeLayoutPolicy.shared.reorderedKeys(existingOrder: layoutOrder, editedKeys: keys)
        layoutOrder = updated
        viewModel.updateHomeLayoutOrder(order: updated)
    }

    func refresh() { AppleArtworkCache.retryFailed(); watchlist.refreshIfIdle(); viewModel.refresh() }
}
