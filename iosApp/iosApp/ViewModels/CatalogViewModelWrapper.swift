import Foundation
import shared

final class CatalogViewModelWrapper: ObservableObject {
    let viewModel: CatalogViewModel
    @Published var state: CatalogUiState
    private(set) var displayedItems: [MediaItem] = []
    private var positions: [String: Int] = [:]
    private var visibleIDs = Set<String>()
    private var requestedPage: Int?

    private var collector: Closeable?
    private var publicationTask: Task<Void, Never>?
    private var artworkTask: Task<Void, Never>?
    private var artworkPlan: [AppleArtworkRequest] = []
    private var hasPublishedTitles = false
    private var preparedFirstScreen = ""

    init(mediaType: String, providerId: Int32? = nil, providerName: String? = nil, genreId: Int32? = nil, initialCategory: CatalogCategory? = nil, providerIds: [Int32]? = nil) {
        if let providerIds {
            self.viewModel = AppleViewModels.shared.streamingCatalog(type: mediaType, providerIds: providerIds.map { KotlinInt(int: $0) })
        } else if let providerId {
            self.viewModel = AppleViewModels.shared.providerCatalog(type: mediaType, providerId: providerId, providerName: providerName ?? "")
        } else {
            self.viewModel = AppleViewModels.shared.catalog(type: mediaType)
        }
        self.state = viewModel.state.value as! CatalogUiState
        self.collector = nil
        if let genreId { viewModel.selectGenre(genreId: KotlinInt(int: genreId)) }
        if let initialCategory { viewModel.selectCategory(category: initialCategory) }
        self.state = viewModel.state.value as! CatalogUiState
        collector = FlowCollectorHelper.shared.collect(flow: viewModel.state) { [weak self] newState in
            DispatchQueue.main.async {
                if let s = newState as? CatalogUiState { self?.publish(s) }
            }
        }
    }

    deinit { publicationTask?.cancel(); artworkTask?.cancel(); collector?.close(); viewModel.close() }

    @MainActor private func publish(_ value: CatalogUiState) {
        publicationTask?.cancel()
        publicationTask = Task { [weak self] in
            guard let self else { return }
            if !hasPublishedTitles {
                // Decode saved posters before the first grid paint; this never waits for HTTP.
                await AppleArtworkCache.shared.prefetchCached(Self.requests(value, start: 0, count: 6))
            }
            let collections = [value.trendingItems, value.popularItems, value.topRatedItems, value.items]
            let firstScreen = collections.flatMap { Array(($0 as? [MediaItem] ?? []).prefix(6)) }
            let language = ApplePreferencesStore.shared.state.appLanguage.code
            let firstKey = language + ":" + firstScreen.map(\.appleShelfID).joined(separator: ",")
            if !firstScreen.isEmpty, firstKey != self.preparedFirstScreen {
                await ApplePosterPreparation.prepareCached(firstScreen, language: language)
                guard !Task.isCancelled else { return }
                self.preparedFirstScreen = firstKey
            }
            guard !Task.isCancelled else { return }
            if value.currentPage < state.currentPage || value.selectedCategory != state.selectedCategory || value.searchQuery != state.searchQuery {
                requestedPage = nil; visibleIDs.removeAll()
            }
            displayedItems = (value.searchQuery.count >= 2 ? value.searchResults : value.items) as? [MediaItem] ?? []
            positions = Dictionary(displayedItems.enumerated().map { ($0.element.appleGridID, $0.offset) }, uniquingKeysWith: { a, _ in a })
            state = value
            #if DEBUG && os(iOS)
            AppleGRootMetrics.catalog(value)
            #endif
            if !value.items.isEmpty || !value.searchResults.isEmpty { hasPublishedTitles = true }
            warmArtwork(around: visibleIDs.compactMap { id in positions[id].map { (id, $0) } }.max { $0.1 < $1.1 }?.0)
        }
    }

    private static func requests(_ value: CatalogUiState, start: Int, count: Int) -> [AppleArtworkRequest] {
        let items = (value.searchQuery.count >= 2 ? value.searchResults : value.items) as? [MediaItem] ?? []
        return items.dropFirst(start).prefix(count).compactMap { item in
            guard let address = item.posterUrl ?? item.backdropUrl, let url = URL(string: address) else { return nil }
            return AppleArtworkRequest(url: url, maxPixelSize: AppleArtworkRequest.posterPixels)
        }
    }

    @MainActor func warmArtwork(around id: String?) {
        let start = ((id.flatMap { positions[$0] } ?? 0) / 6) * 6
        let plan = displayedItems.dropFirst(start).prefix(12).compactMap { item -> AppleArtworkRequest? in
            guard let address = item.posterUrl ?? item.backdropUrl, let url = URL(string: address) else { return nil }
            return AppleArtworkRequest(url: url, maxPixelSize: AppleArtworkRequest.posterPixels)
        }
        guard !plan.isEmpty, plan != artworkPlan else { return }
        artworkPlan = plan; artworkTask?.cancel()
        artworkTask = Task(priority: .userInitiated) {
            try? await Task.sleep(nanoseconds: 100_000_000)
            guard !Task.isCancelled else { return }
            await AppleArtworkCache.shared.prefetch(plan)
        }
    }

    @MainActor func appeared(_ id: String) {
        visibleIDs.insert(id)
        warmArtwork(around: id)
        guard let index = positions[id], index >= max(0, displayedItems.count - 9) else { return }
        let searching = state.searchQuery.count >= 2
        let page = Int(searching ? state.searchPage : state.currentPage)
        guard !(searching ? state.isSearching || state.isSearchingMore : state.isLoading || state.isLoadingMore),
              searching ? state.searchHasMore : state.hasMore, requestedPage != page else { return }
        requestedPage = page
        viewModel.loadMore()
    }
    func disappeared(_ id: String) { visibleIDs.remove(id) }

    var genres: [Genre] { viewModel.genres }

    func selectCategory(_ category: CatalogCategory) { viewModel.selectCategory(category: category) }
    func selectGenre(_ genreId: KotlinInt?) { viewModel.selectGenre(genreId: genreId) }
    func loadMore() { viewModel.loadMore() }
    func updateSearchQuery(_ query: String) { viewModel.updateSearchQuery(query: query) }
    func clearSearch() { viewModel.clearSearch() }
    func applyFilter(_ filter: CatalogFilter, genreId: Int32?) {
        viewModel.applyFilters(filter: filter, genreId: genreId.map { KotlinInt(value: $0) })
    }
    func clearFilters() { viewModel.clearFilters() }
    func toggleFilterSheet() { viewModel.toggleFilterSheet() }
    func dismissFilterSheet() { viewModel.dismissFilterSheet() }
    func refresh() { AppleArtworkCache.retryFailed(); viewModel.refresh() }
}

/// Switching content type keeps each page's titles, filters and pagination alive.
final class ProviderCatalogPages: ObservableObject {
    private let providerId: Int32
    private let providerName: String
    private let providerIds: [Int32]?
    private var owner: String?
    private var pages: [String: CatalogViewModelWrapper] = [:]
    init(providerId: Int32, providerName: String, providerIds: [Int32]? = nil) { self.providerId = providerId; self.providerName = providerName; self.providerIds = providerIds }
    func prepareContentTypes() {
        // Start both requests while the service is open, before the user switches.
        _ = page("movie"); _ = page("tv")
    }
    func page(_ type: String) -> CatalogViewModelWrapper {
        let current = AppleViewModels.shared.nativeFeatures().owner()
        if owner != current { pages.removeAll(); owner = current }
        if let page = pages[type] { return page }
        let page = CatalogViewModelWrapper(mediaType: type, providerId: providerId, providerName: providerName, providerIds: providerIds)
        pages[type] = page
        return page
    }
}
