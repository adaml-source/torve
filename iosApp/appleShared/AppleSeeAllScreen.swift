import SwiftUI
import shared

@MainActor final class SeeAllViewModelWrapper: ObservableObject {
    let viewModel = AppleViewModels.shared.resolve(name: "SeeAllViewModel") as! SeeAllViewModel
    @Published var state: SeeAllUiState
    @Published private(set) var displayedItems: [MediaItem] = []
    @Published private(set) var shelfGenres: [Genre] = []
    func loadShelfGenres(_ section: String) async {
        guard section.hasPrefix("addon:") else { return }
        let choices = try? await AppleViewModels.shared.nativeFeatures().extensionShelfGenres(section: section)
        if !Task.isCancelled { shelfGenres = choices ?? [] }
    }
    private var collector: Closeable?
    private var positions: [String: Int] = [:]
    private var visibleIDs = Set<String>()
    private var gridColumns = 3
    private var requestedPage: Int?
    private var artworkTask: Task<Void, Never>?
    private var lastArtworkWindow: [String] = []
    private var prepareCatalogueContinuation = false
    private var retryTask: Task<Void, Never>?
    private var failedPage: Int?
    private var pageFailures = 0
    #if os(iOS)
    @Published private(set) var canRetryPage = false
    #endif
    func prepareContinuation() { prepareCatalogueContinuation = true; warmNextRows() }
    init(section: String, discoveryRail: Bool = false) {
        state = viewModel.state.value as! SeeAllUiState
        if discoveryRail { viewModel.loadDiscoveryRail(sectionId: section, force: false) }
        else { viewModel.loadSection(sectionId: section, force: false) }
        collector = FlowCollectorHelper.shared.collect(flow: viewModel.state) { [weak self] value in
            DispatchQueue.main.async {
                guard let self, let value = value as? SeeAllUiState else { return }
                let failedAppend = self.state.isLoading && !value.isLoading && value.hasMore &&
                    value.page == self.state.page && self.requestedPage == Int(value.page)
                if failedAppend {
                    let page = Int(value.page)
                    if self.failedPage != page { self.failedPage = page; self.pageFailures = 0 }
                    self.pageFailures += 1
                    if self.pageFailures <= 2 {
                        self.retryTask?.cancel()
                        self.retryTask = Task { [weak self] in
                            try? await Task.sleep(for: .seconds(Double(self?.pageFailures ?? 1) * 2))
                            guard !Task.isCancelled, let self, Int(self.state.page) == page,
                                  self.state.hasMore, !self.state.isLoading else { return }
                            self.requestedPage = nil
                            #if os(iOS)
                            self.requestPage(self.state.page)
                            #else
                            self.requestNextPage()
                            #endif
                        }
                    }
                    #if os(iOS)
                    self.canRetryPage = self.pageFailures > 2
                    #endif
                }
                if value.sectionId != self.state.sectionId || value.page < self.state.page { self.requestedPage = nil }
                // Derive the sorted grid once per emission, rather than once per
                // poster while SwiftUI constructs a growing catalogue.
                let sorted = value.displayedItems
                let unchangedSelection = value.sectionId == self.state.sectionId && value.sortMode == self.state.sortMode &&
                    value.filterMinImdb == self.state.filterMinImdb && value.filterYearFrom == self.state.filterYearFrom &&
                    value.filterYearTo == self.state.filterYearTo && value.filterGenreIds == self.state.filterGenreIds &&
                    value.filterStudioIds == self.state.filterStudioIds && value.filterRuntime == self.state.filterRuntime &&
                    value.catalogSort == self.state.catalogSort && value.page >= self.state.page
                if !unchangedSelection { self.requestedPage = nil; self.visibleIDs.removeAll() }
                #if os(iOS)
                if !unchangedSelection || value.page != self.state.page || !value.hasMore {
                    self.retryTask?.cancel(); self.failedPage = nil; self.pageFailures = 0; self.canRetryPage = false
                }
                #endif
                #if os(tvOS)
                // Rating enrichment can change the ordering and filter membership.
                // Retaining the old positions here silently undid IMDb sorting.
                self.displayedItems = sorted
                #else
                // A live watchlist may insert titles at the front when Trakt finishes.
                if unchangedSelection && !value.preserveSourceOrder {
                    let byID = Dictionary(sorted.map { ($0.appleGridID, $0) }, uniquingKeysWith: { a, _ in a })
                    let oldIDs = Set(self.displayedItems.map { $0.appleGridID })
                    self.displayedItems = self.displayedItems.compactMap { byID[$0.appleGridID] } + sorted.filter { !oldIDs.contains($0.appleGridID) }
                } else { self.displayedItems = sorted }
                #endif
                self.positions = Dictionary(self.displayedItems.enumerated().map { ($0.element.appleGridID, $0.offset) }, uniquingKeysWith: { a, _ in a })
                self.state = value
                #if DEBUG && os(iOS)
                AppleGRootMetrics.grid(self.displayedItems, kind: "seeAll", loading: value.isLoading)
                ApplePosterLatencyReview.grid(self.displayedItems)
                #endif
                self.warmNextRows()
            }
        }
    }
    #if os(tvOS)
    func requestNextPage(retry: Bool = false) {
        guard state.hasMore, !state.isLoading else { return }
        if retry, failedPage == Int(state.page) { requestedPage = nil }
        guard requestedPage != Int(state.page) else { return }
        requestedPage = Int(state.page)
        viewModel.loadMore()
    }
    #endif
    func appeared(_ id: String, columns: Int) {
        gridColumns = max(1, columns)
        guard let index = positions[id] else { return }
        // Fetch three rows before the boundary, on both touch and remote grids.
        if index >= max(0, displayedItems.count - max(12, gridColumns * 3)),
           state.hasMore, !state.isLoading, requestedPage != Int(state.page) {
            requestedPage = Int(state.page)
            viewModel.loadMore()
        }
        warmNextRows()
    }
    func disappeared(_ id: String) { visibleIDs.remove(id) }
    #if os(iOS)
    func requestPage(_ page: Int32) {
        guard state.page == page, state.hasMore, !state.isLoading, requestedPage != Int(page) else { return }
        requestedPage = Int(page)
        viewModel.loadMore()
    }
    func retryPage() {
        retryTask?.cancel(); requestedPage = nil; failedPage = nil; pageFailures = 0; canRetryPage = false
        requestPage(state.page)
    }
    #endif
    func visibility(_ id: String, visible: Bool) {
        if visible { visibleIDs.insert(id) } else { visibleIDs.remove(id) }
        warmNextRows()
    }
    func railAppeared(_ item: MediaItem) {
        guard let index = state.items.firstIndex(where: { $0.appleGridID == item.appleGridID }),
              index >= max(0, state.items.count - 3), state.hasMore, !state.isLoading,
              requestedPage != Int(state.page) else { return }
        requestedPage = Int(state.page)
        viewModel.loadMore()
    }
    private func warmNextRows() {
        if prepareCatalogueContinuation, state.sectionId.hasPrefix("addon:"),
           !displayedItems.isEmpty, displayedItems.count <= 20, state.hasMore, !state.isLoading,
           requestedPage != Int(state.page) {
            prepareCatalogueContinuation = false
            requestedPage = Int(state.page); viewModel.loadMore()
        }
        let start = min(displayedItems.count, max(0, visibleIDs.compactMap { positions[$0] }.min() ?? 0))
        // A Home preview prepares its twenty titles. Only an active grid warms
        // twelve rows; several Home rows must not evict each other's artwork.
        let end = min(displayedItems.count, start + (visibleIDs.isEmpty ? 20 : max(48, gridColumns * 12)))
        if !visibleIDs.isEmpty, end == displayedItems.count, state.hasMore, !state.isLoading,
           requestedPage != Int(state.page) {
            requestedPage = Int(state.page); viewModel.loadMore()
        }
        let items = Array(displayedItems[start..<end])
        let language = ApplePreferencesStore.shared.state.appLanguage.code
        let window = [language] + items.map { $0.appleGridID }
        guard window != lastArtworkWindow else { return }
        lastArtworkWindow = window
        artworkTask?.cancel()
        artworkTask = Task {
            await AppleIMDbEnrichment.prime(Array(items.prefix(16)))
            await ApplePosterPreparation.prepare(items, language: language)
        }
    }
    func stopPrefetch() { artworkTask?.cancel(); retryTask?.cancel(); visibleIDs.removeAll(); lastArtworkWindow = [] }
    deinit { artworkTask?.cancel(); retryTask?.cancel(); collector?.close(); viewModel.close() }
}

/// Home and its destination share one live catalogue and decoded look-ahead.
/// Opening See All must not start a second loader from an unprepared snapshot.
@MainActor enum AppleSeeAllPreparation {
    private static var models: [String: SeeAllViewModelWrapper] = [:]
    private static var order: [String] = []
    private static var activeScope = ""
    static func wrapper(_ section: String) -> SeeAllViewModelWrapper {
        guard section.hasPrefix("addon:") else { return SeeAllViewModelWrapper(section: section) }
        let scope = "\(AppleViewModels.shared.nativeFeatures().owner()):\(ApplePreferencesStore.shared.state.appLanguage.code)"
        if scope != activeScope { models.removeAll(); order.removeAll(); activeScope = scope }
        let key = "\(scope):\(section)"
        if let model = models[key] {
            if !model.state.isLoading && model.displayedItems.isEmpty {
                model.viewModel.loadSection(sectionId: section, force: true)
            }
            return model
        }
        let model = SeeAllViewModelWrapper(section: section)
        models[key] = model; order.append(key)
        while order.count > 4 { models.removeValue(forKey: order.removeFirst()) }
        return model
    }
    static func prepare(_ section: String) {
        guard section.hasPrefix("addon:") else { return }
        wrapper(section).prepareContinuation()
    }
}

struct AppleSeeAllScreen: View {
    let title: String
    let category: String
    let mediaType: String
    let showsTitle: Bool
    @StateObject private var wrapper: SeeAllViewModelWrapper
    @StateObject private var layout = ApplePosterGridState(page: "seeAll")
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    #if os(iOS)
    @Environment(\.phoneTabActive) private var tabActive
    @ObservedObject private var ratingConfiguration = ExtensionCardRatingsConfiguration.shared
    @State private var checkingScores: UUID?
    #endif
    @State private var availableWidth: CGFloat = 0
    @State private var filterPresented = false
    #if os(tvOS)
    @State private var selectedItem: MediaItem?
    @ObservedObject private var preview = TVFocusPreviewStore.shared
    #endif
    private var spacing: CGFloat {
        #if os(tvOS)
        max(24, CGFloat(preferences.cardStyle.appearance.cardSpacingDp))
        #else
        CGFloat(preferences.cardStyle.appearance.cardSpacingDp)
        #endif
    }
    private var minimumWidth: CGFloat {
        #if os(tvOS)
        max(120, 220 * preferences.cardWidth / 140)
        #else
        preferences.cardWidth
        #endif
    }
    init(title: String, category: String, mediaType: String? = nil, showsTitle: Bool = true) {
        self.title = title; self.category = category; self.showsTitle = showsTitle
        self.mediaType = mediaType ?? (category == "watchlist_tv" || category.contains("_TV") || category.hasPrefix("TV_") ? "tv" : "movie")
        _wrapper = StateObject(wrappedValue: AppleSeeAllPreparation.wrapper(category))
    }
    var body: some View {
        #if os(tvOS)
        TVSeeAllBrowse(title: title, category: category, wrapper: wrapper, layout: layout)
            .task(id: AppleViewModels.shared.nativeFeatures().owner()) { layout.restore(); await wrapper.loadShelfGenres(category) }
            .onContentLanguageChange { wrapper.viewModel.loadSection(sectionId: category, force: true) }
            .onDisappear { wrapper.stopPrefetch() }
        #else
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                #if os(iOS)
                if wrapper.state.activeFilterCount > 0 {
                    HStack {
                        Text(Int(wrapper.state.activeFilterCount), format: .number) + Text(" active filters")
                        Spacer()
                        Button("Clear filters") { wrapper.viewModel.clearFilters() }
                            .accessibilityIdentifier("seeAll.filters.clear")
                    }.font(AppleTypography.subheadline).foregroundStyle(.secondary)
                }
                #endif
                #if os(tvOS)
                HStack { if showsTitle { Text(LocalizedStringKey(title)).font(AppleTypography.title2) }; Spacer(); if !preview.enabled("page:seeAll") { ApplePosterGridControl(layout: layout).frame(width: 360) } }
                #endif
                if wrapper.state.isLoading && wrapper.displayedItems.isEmpty { ProgressView().frame(maxWidth: .infinity) }
                ForEach(wrapper.displayedItems.filter { $0.catalogueNotice != nil }, id: \.appleGridID) { item in
                    AppleCatalogueNotice(message: item.catalogueNotice ?? "This extension could not return titles.")
                }
                if checkingScores != nil && wrapper.displayedItems.isEmpty {
                    ProgressView("Checking IMDb ratings…").frame(maxWidth: .infinity)
                } else if showsEmptyState {
                    ContentUnavailableView("No matching titles", systemImage: "line.3.horizontal.decrease",
                        description: Text("Try changing your filters."))
                    #if os(tvOS)
                    HStack(spacing: 20) {
                        if wrapper.state.activeFilterCount > 0 {
                            Button("Clear filters") { wrapper.viewModel.clearFilters() }.accessibilityIdentifier("seeAll.filters.clear")
                        }
                        Button("Reload catalogue") { wrapper.viewModel.loadSection(sectionId: category, force: true) }
                            .accessibilityIdentifier("seeAll.retry")
                    }
                    #endif
                }
                #if os(tvOS)
                if preview.enabled("page:seeAll") {
                    TVFocusPreviewRows(rows: wrapper.displayedItems.filter { $0.catalogueNotice == nil }.map { TVRow.preview(item: $0) }, appeared: { row in
                        if let item = wrapper.displayedItems.first(where: { $0.appleGridID == row.id }) { appeared(item) }
                    }) { row in selectedItem = wrapper.displayedItems.first { $0.appleGridID == row.id } }
                } else { posterGrid }
                #else
                posterGrid
                #endif
                // Appending never inserts a spinner above the grid or replaces
                // existing posters. Reserve the footer's height as pages arrive.
                if wrapper.state.hasMore || !wrapper.displayedItems.isEmpty {
                    #if os(iOS)
                    paginationFooter(page: wrapper.state.page)
                    #else
                    ZStack {
                        if wrapper.state.isLoading { ProgressView().accessibilityLabel("Loading more titles") }
                        else if wrapper.state.hasMore {
                            Button("Load more") { wrapper.viewModel.loadMore() }
                                .accessibilityIdentifier("grid.seeAll.loadMore")
                        }
                    }.frame(maxWidth: .infinity, minHeight: 64)
                    #endif
                }
            }.padding(16)
        }
        .applePersonalBackground()
        #if os(iOS)
        .localizedNavigationTitle(title)
        .toolbar {
            AppleBrowseToolbar(layout: layout, filters: {
                Button { filterPresented = true } label: {
                    AppleBrowseControlLabel(.filter, active: wrapper.state.activeFilterCount > 0)
                }
                .accessibilityLabel("Filters")
                .accessibilityValue(Text(Int(wrapper.state.activeFilterCount), format: .number) + Text(" active filters"))
                .accessibilityIdentifier("seeAll.filters.open")
            }, sort: {}, extras: {})
        }
        .sheet(isPresented: $filterPresented) {
            CatalogFilterSheet(currentFilter: wrapper.state.catalogFilter,
                genres: wrapper.shelfGenres.isEmpty ? wrapper.viewModel.catalogGenres(type: mediaType) : wrapper.shelfGenres,
                selectedGenreId: (wrapper.state.filterGenreIds.first as? KotlinInt)?.int32Value,
                mediaType: mediaType,
                onApply: { filter, genre in
                    wrapper.viewModel.applyCatalogFilters(filter: filter, genreId: genre.map { KotlinInt(value: $0) })
                }, onClear: { wrapper.viewModel.clearFilters() })
        }
        #else
        .toolbar { sortControl.labelStyle(.iconOnly).accessibilityLabel("Sort and filters")
            .buttonStyle(AppleAccessButtonStyle(compact: true)).fixedSize() }
        .navigationDestination(isPresented: Binding(get: { selectedItem != nil }, set: { if !$0 { selectedItem = nil } })) {
            if let item = selectedItem {
                TelevisionRoot(initialItem: item)
            }
        }
        #endif
        .task(id: AppleViewModels.shared.nativeFeatures().owner()) { layout.restore(); await wrapper.loadShelfGenres(category) }
        .task(id: ratingRequest) {
            guard let request = ratingRequest else { checkingScores = nil; return }
            await checkFilterScores(request)
        }
        #if DEBUG && os(iOS)
        .task { await AppleFilterReview.exercise(wrapper.viewModel, type: mediaType,
            open: { filterPresented = true }, close: { filterPresented = false }) }
        .task { await ApplePosterLatencyReview.scroll() }
        #endif
        .onContentLanguageChange { wrapper.viewModel.loadSection(sectionId: category, force: true) }
        .refreshable { AppleArtworkCache.retryFailed(); wrapper.viewModel.loadSection(sectionId: category, force: true) }
        .onDisappear { wrapper.stopPrefetch() }
        #endif
    }
    private var showsEmptyState: Bool {
        #if os(iOS)
        if wrapper.state.hasMore { return false }
        #endif
        return !wrapper.state.isLoading && wrapper.displayedItems.isEmpty
    }
    #if os(iOS)
    // Ordinarily only visible posters ask for ratings. A minimum score can
    // exclude an unrated item before its poster ever appears in the grid.
    private struct RatingRequest: Equatable {
        let scope: String
        let ids: [String]
    }
    private var ratingRequest: RatingRequest? {
        let state = wrapper.state
        guard tabActive, !state.isLoading,
              state.filterMinImdb != nil || (state.preserveSourceOrder && state.sortMode.name == "IMDB_DESC"),
              !state.items.isEmpty else { return nil }
        let scope = [category, AppleViewModels.shared.nativeFeatures().owner(),
                     preferences.state.appLanguage.code, ratingConfiguration.revision].joined(separator: "|")
        return RatingRequest(scope: scope, ids: state.items.map(\.appleGridID))
    }

    @MainActor private func checkFilterScores(_ request: RatingRequest) async {
        let token = UUID()
        checkingScores = token
        defer { if checkingScores == token { checkingScores = nil } }
        let language = preferences.state.appLanguage.code
        let candidates = wrapper.state.items.filter { $0.catalogueNotice == nil && !$0.hasAppleIMDbScore }
        for start in stride(from: 0, to: candidates.count, by: 12) {
            guard !Task.isCancelled, ratingRequest == request else { return }
            let results = await withTaskGroup(of: (MediaItem, MediaItem)?.self) { group in
                for seed in candidates.dropFirst(start).prefix(12) {
                    group.addTask {
                        guard let scored = await ExtensionCardRatings.resolvedRatings(seed, language: language) else { return nil }
                        return (seed, AppleCatalogueDetail.shared.withSelectedRating(item: seed, rating: scored.ratings))
                    }
                }
                var batch = [(MediaItem, MediaItem)]()
                for await pair in group { if let pair { batch.append(pair) } }
                return batch
            }
            guard !Task.isCancelled, ratingRequest == request else { return }
            for (seed, scored) in results {
                wrapper.viewModel.mergePresentation(sectionId: category, seed: seed, resolved: scored)
            }
        }
    }

    private func paginationFooter(page: Int32) -> some View {
        ZStack {
            Color.clear
            if wrapper.state.isLoading && !wrapper.displayedItems.isEmpty {
                ProgressView().accessibilityLabel("Loading more titles")
            } else if wrapper.canRetryPage {
                Button("Try again") { wrapper.retryPage() }
                    .accessibilityIdentifier("grid.seeAll.loadMore")
            } else if !wrapper.state.isLoading {
                Button("Load more results") { wrapper.retryPage() }
                    .accessibilityIdentifier("grid.seeAll.loadMore")
            }
        }
        .frame(height: 64)
        .loadWhenNearSeeAllEnd { if checkingScores == nil { wrapper.requestPage(page) } }
        .id("\(page):\(checkingScores != nil)")
    }
    #endif
    private var posterGrid: some View {
                LazyVGrid(columns: layout.columns(minimum: minimumWidth, spacing: spacing), spacing: 24) {
                    ForEach(wrapper.displayedItems.filter { $0.catalogueNotice == nil }, id: \.appleGridID) { item in
                        #if os(tvOS)
                            AppleMediaCard(title: item.title, artwork: item.posterUrl, releaseYear: item.year?.intValue, width: 220,
                                gridWidth: layout.width(available: availableWidth, spacing: spacing, automatic: 220),
                                ratings: preferences.ratings(item),
                                mediaID: item.tmdbId.map { String($0.int32Value) } ?? item.id,
                                mediaType: item.type == .series ? "tv" : "movie") { selectedItem = item }
                                .onGeometryChange(for: Bool.self) { geometry in
                                    let frame = geometry.frame(in: .global)
                                    return frame.maxY > 125 && frame.minY < UIScreen.main.bounds.height - 80
                                } action: { wrapper.visibility(item.appleGridID, visible: $0) }
                                .onAppear { appeared(item) }
                                .onDisappear { wrapper.disappeared(item.appleGridID) }
                        #else
                        NavigationLink(value: Route.media(item)) { PosterCard(item: item, preferSuppliedArtwork: category.hasPrefix("addon:")) }.buttonStyle(.plain)
                            .accessibilityIdentifier("seeAll.result.\(item.appleGridID)")
                            .onGeometryChange(for: Bool.self) { geometry in
                                let frame = geometry.frame(in: .global)
                                return frame.maxY > 125 && frame.minY < UIScreen.main.bounds.height - 80
                            } action: { wrapper.visibility(item.appleGridID, visible: $0) }
                            .onAppear { appeared(item) }
                            .onDisappear { wrapper.disappeared(item.appleGridID) }
                        #endif
                    }
                }.observePosterGridWidth($availableWidth)
                    #if DEBUG && os(iOS)
                    .environment(\.posterLatencyStage, "grid")
                    #endif
                    .accessibilityIdentifier("grid.seeAll.results")
    }
    private func appeared(_ item: MediaItem) {
        let width = layout.width(available: availableWidth, spacing: spacing, automatic: minimumWidth) ?? minimumWidth
        let columns = max(1, Int((availableWidth + spacing) / max(1, width + spacing)))
        wrapper.appeared(item.appleGridID, columns: columns)
    }
    private var sortControl: some View {
        Menu {
            Button("Highest IMDb rating") { sort("IMDB_DESC") }
            #if !os(iOS)
            minimumRatingControl
            #endif
            Button("Recommended") { sort("DEFAULT") }
            Button("A–Z") { sort("A_Z") }
            Button("Newest") { sort("YEAR_DESC") }
        } label: {
            #if os(tvOS)
            Image(systemName: "arrow.up.arrow.down")
            #else
            Label("Sort", systemImage: "arrow.up.arrow.down")
            #endif
        }
    }
    private var minimumRatingControl: some View {
            Menu("Minimum IMDb rating") {
                Button("Any") { wrapper.viewModel.setMinimumImdb(value: nil) }
                ForEach([6.0, 6.5, 7.0, 7.5, 8.0, 8.5, 9.0], id: \.self) { value in
                    Button(String(format: "%.1f or higher", value)) { wrapper.viewModel.setMinimumImdb(value: KotlinFloat(value: Float(value))) }
                }
            }
    }
    private func sort(_ mode: String) { AppleViewModels.shared.nativeFeatures().seeAllSort(vm: wrapper.viewModel, mode: mode) }
}

#if os(iOS)
extension View {
    func loadWhenNearSeeAllEnd(_ load: @escaping () -> Void) -> some View {
        onGeometryChange(for: Bool.self) { geometry in
            guard let viewport = geometry.bounds(of: .scrollView), viewport.height > 0 else { return false }
            return geometry.frame(in: .scrollView).minY <= viewport.height + 300
        } action: { nearEnd in
            if nearEnd { load() }
        }
    }
}
#endif
