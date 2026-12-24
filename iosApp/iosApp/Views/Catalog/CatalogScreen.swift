import SwiftUI
import Combine
import shared

struct ProviderCatalogScreen: View {
    let providerId: Int32
    let providerName: String
    @State private var mediaType = "movie"
    @StateObject private var pages: ProviderCatalogPages

    init(providerId: Int32, providerName: String, providerIds: [Int32]? = nil) {
        self.providerId = providerId; self.providerName = providerName
        _pages = StateObject(wrappedValue: ProviderCatalogPages(providerId: providerId, providerName: providerName, providerIds: providerIds))
    }

    var body: some View {
        VStack(spacing: 0) {
            Picker("Content type", selection: $mediaType) {
                Text("Movies").tag("movie")
                Text("TV Shows").tag("tv")
            }
            .pickerStyle(.segmented)
            .padding(.horizontal)
            .padding(.vertical, 8)
            .accessibilityIdentifier("provider.mediaType")

            CatalogScreen(mediaType: mediaType, providerId: providerId, providerName: providerName,
                          retainedWrapper: pages.page(mediaType))
                .id(mediaType)
        }
        .navigationTitle(providerName)
        .onAppear { pages.prepareContentTypes() }
    }
}

/// The tab is a discovery page. A category, genre, provider or search has its own focused grid.
struct CatalogScreen: View {
    @StateObject private var railPreparation = CatalogRailPreparation()
    let mediaType: String
    let providerName: String?
    private let showContentSelector: Bool
    private let rootFilterRequest: Int
    private let rootFilterCount: Binding<Int>?
    private let genreName: String?
    private let isCollection: Bool
    @StateObject private var wrapper: CatalogViewModelWrapper
    @StateObject private var gridLayout: ApplePosterGridState
    @StateObject private var watching = WatchingHubViewModelWrapper()
    @StateObject private var home = HomeViewModelWrapper.discovery()
    @StateObject private var progress = ContinueWatchingProgressStore()
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var family = AppleFamilyStore.shared
    @Environment(AppRouter.self) private var router
    @State private var searchText = ""
    @State private var searchPresented = false
    @State private var discoveryRefresh = 0

    init(mediaType: String, providerId: Int32? = nil, providerName: String? = nil,
         genreId: Int32? = nil, genreName: String? = nil, initialCategory: CatalogCategory? = nil,
         retainedWrapper: CatalogViewModelWrapper? = nil, showContentSelector: Bool = false, rootFilterRequest: Int = 0, rootFilterCount: Binding<Int>? = nil) {
        self.mediaType = mediaType
        self.showContentSelector = showContentSelector
        self.rootFilterRequest = rootFilterRequest
        self.rootFilterCount = rootFilterCount
        self.providerName = providerName
        self.genreName = genreName
        self.isCollection = providerId != nil || genreId != nil || initialCategory != nil
        _wrapper = StateObject(wrappedValue: retainedWrapper ?? CatalogViewModelWrapper(mediaType: mediaType,
            providerId: providerId, providerName: providerName, genreId: genreId, initialCategory: initialCategory))
        _gridLayout = StateObject(wrappedValue: ApplePosterGridState(page: "catalog_\(mediaType)_\(providerId.map(String.init) ?? "all")"))
    }

    private var activeFilterCount: Int {
        Int(wrapper.state.filter.activeCount) + (wrapper.state.selectedGenreId == nil ? 0 : 1)
    }
    private var isDiscovery: Bool { !isCollection && searchText.isEmpty && activeFilterCount == 0 }
    private var title: String {
        if let providerName { return providerName }
        if let genreID = wrapper.state.selectedGenreId?.int32Value {
            return wrapper.genres.first(where: { $0.id == genreID })?.name ?? genreName ?? "Browse"
        }
        if isCollection { return wrapper.state.selectedCategory.label }
        return mediaType == "movie" ? "Movies" : "TV Shows"
    }
    private var displayItems: [MediaItem] {
        wrapper.displayedItems
    }
    private var continuing: [ContinueWatchingEntry] {
        AppleContinueWatching.shared.scopedEntries(progress: progress.progress,
            watching: watching.state, progressOwner: progress.owner,
            currentOwner: AppleViewModels.shared.nativeFeatures().owner())
            .filter { $0.item.type == (mediaType == "movie" ? .movie : .series) }
    }
    private var cardSpacing: CGFloat { CGFloat(preferences.cardStyle.appearance.cardSpacingDp) }
    private var featuredItems: [MediaItem] {
        FeaturedDiscovery.shared.catalogue(state: home.state, catalogue: wrapper.state,
            allowBuiltIn: preferences.state.tmdbCatalogueEnabled, mediaType: mediaType == "movie" ? .movie : .series)
    }
    private var discoverySections: [String] {
        (mediaType == "movie" ? ["UPCOMING"] : []) + wrapper.genres.map {
            "\(mediaType == "movie" ? "MOVIE" : "TV")_GENRE_\($0.id)"
        }
    }
    private var searchPrompt: Text {
        if let providerName { return Text("Search") + Text(verbatim: " \(providerName)") }
        return Text(LocalizedStringKey(mediaType == "movie" ? "Search movies…" : "Search TV shows…"))
    }

    var body: some View {
        ScrollView {
            if preferences.state.tmdbExtensionsLoaded && !preferences.state.tmdbCatalogueEnabled {
                ContentUnavailableView {
                    Label("Choose a catalogue", systemImage: "rectangle.stack")
                } description: {
                    Text("Enable catalogue browsing or add a catalogue extension in Extensions.")
                } actions: {
                    Button("Set up catalogues") { router.navigate(to: .addonManager) }
                }.accessibilityIdentifier("catalog.setup")
            } else if isDiscovery { discovery }
            else { collection }
            AppleMetadataAttribution().padding()
        }
        .onChange(of: rootFilterRequest) { _, _ in
            if showContentSelector && router.selectedTab == (mediaType == "movie" ? .movies : .tvShows) {
                wrapper.toggleFilterSheet()
            }
        }
        .onChange(of: activeFilterCount, initial: true) { _, count in rootFilterCount?.wrappedValue = count }
        .toolbar(showContentSelector ? .hidden : .automatic, for: .navigationBar)
        .applePersonalBackground()
        // A short result grid must not inherit an offset deep inside discovery.
        .id(isDiscovery)
        .scrollDismissesKeyboard(.interactively)
        .localizedNavigationTitle(isCollection ? title : "")
        .navigationBarTitleDisplayMode(.inline)
        .modifier(CatalogCollectionSearch(enabled: isCollection, text: $searchText,
                                          presented: $searchPresented, prompt: searchPrompt))
        .task(id: AppleViewModels.shared.nativeFeatures().owner()) { gridLayout.restore(); progress.refresh() }
        .onAppear { searchText = wrapper.state.searchQuery }
        .onChange(of: preferences.state.tmdbCatalogueEnabled) { _, enabled in
            if enabled { wrapper.refresh(); discoveryRefresh += 1 }
        }
        .onChange(of: searchText) { _, value in wrapper.updateSearchQuery(value) }
        .onContentLanguageChange { wrapper.viewModel.refreshLocalizedContent() }
        .toolbar {
            AppleBrowseToolbar(layout: isDiscovery ? nil : gridLayout, filters: {
                Button { wrapper.toggleFilterSheet() } label: {
                    AppleBrowseControlLabel(.filter, active: activeFilterCount > 0)
                }
                .accessibilityLabel("Filters")
                .accessibilityValue(Text(activeFilterCount, format: .number) + Text(verbatim: " ") + Text("active filters"))
                .accessibilityIdentifier("catalog.filters.open")
            }, sort: {}, extras: {
                if isCollection && !searchPresented {
                    Button { searchPresented = true } label: { Image(systemName: "magnifyingglass") }
                        .accessibilityLabel("Search").accessibilityIdentifier("catalog.search.open")
                }
            })
        }
        .sheet(isPresented: Binding(get: { wrapper.state.showFilterSheet },
            set: { if !$0 { wrapper.dismissFilterSheet() } })) {
            CatalogFilterSheet(currentFilter: wrapper.state.filter, genres: wrapper.genres,
                selectedGenreId: wrapper.state.selectedGenreId?.int32Value, mediaType: mediaType,
                onApply: { wrapper.applyFilter($0, genreId: $1) }, onClear: { wrapper.clearFilters() })
        }
        .refreshable { wrapper.refresh(); progress.refresh(); discoveryRefresh += 1 }
    }

    private var discovery: some View {
        LazyVStack(alignment: .leading, spacing: preferences.railSpacing) {
            if (mediaType == "movie" ? preferences.state.moviesHeroEnabled : preferences.state.showsHeroEnabled) && !featuredItems.isEmpty {
                HomeHeroCarousel(items: featuredItems, open: { router.navigate(to: .media($0)) },
                                 identifierPrefix: "catalog.\(mediaType)")
            }
            genreShortcuts
            if !continuing.isEmpty {
                ContinueWatchingShelf(entries: continuing, progress: progress.progress,
                    scope: .catalogue(series: mediaType != "movie"))
            }
            discoveryShelf("Trending", category: .trending, items: wrapper.state.trendingItems as? [MediaItem] ?? [])
            discoveryShelf("Popular", category: .popular, items: wrapper.state.popularItems as? [MediaItem] ?? [])
            discoveryShelf("Top Rated", category: .topRated, items: wrapper.state.topRatedItems as? [MediaItem] ?? [])
            if !family.state.access.isKids && mediaType == "movie" && railPreparation.readySections.contains("UPCOMING") {
                CatalogDiscoveryRail(title: "Upcoming", section: "UPCOMING", refresh: discoveryRefresh,
                    preparation: railPreparation, nextSections: Array(discoverySections.dropFirst().prefix(3)))
            }
            if !family.state.access.isKids && (wrapper.state.shelvesLoaded || !featuredItems.isEmpty) {
                ForEach(wrapper.genres.filter { railPreparation.readySections.contains("\(mediaType == "movie" ? "MOVIE" : "TV")_GENRE_\($0.id)") }, id: \.id) { genre in
                    CatalogDiscoveryRail(title: genre.name,
                        section: "\(mediaType == "movie" ? "MOVIE" : "TV")_GENRE_\(genre.id)", refresh: discoveryRefresh,
                        preparation: railPreparation)
                }
            }
            if !railPreparation.failedSections.isEmpty {
                Button("Retry unavailable categories") { railPreparation.retryFailed(refresh: discoveryRefresh) }
                    .font(.callout).padding(.horizontal).accessibilityIdentifier("catalog.rails.retry")
            }
            if !wrapper.state.shelvesLoaded && featuredItems.isEmpty && continuing.isEmpty {
                Text("Preparing your catalogues…").font(.callout).foregroundStyle(.secondary).padding()
            } else if wrapper.state.shelvesLoaded && wrapper.state.trendingItems.isEmpty && wrapper.state.popularItems.isEmpty && wrapper.state.topRatedItems.isEmpty {
                ContentUnavailableView {
                    AppleUILabel(family.state.access.isKids ? "No titles match this profile" : "Couldn’t load discovery", systemImage: "film")
                } description: {
                    AppleUIText(family.state.access.isKids ? "Only titles with a verified age rating within this profile’s limit are shown. Try a genre or pull to refresh." : "Pull to refresh or try again to find something to watch.")
                } actions: { Button("Try again") { wrapper.refresh() } }
            }
        }.task(id: discoverySections.joined(separator: "|") + ":\(wrapper.state.shelvesLoaded):\(featuredItems.count):\(discoveryRefresh):" + preferences.state.appLanguage.code) {
            guard !family.state.access.isKids, wrapper.state.shelvesLoaded || !featuredItems.isEmpty else { return }
            railPreparation.prepare(discoverySections, refresh: discoveryRefresh)
        }
        .padding(.bottom, 12)
        .accessibilityIdentifier("catalog.discovery")
    }

    @ViewBuilder private func discoveryShelf(_ title: String, category: CatalogCategory, items: [MediaItem]) -> some View {
        if !items.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                SectionHeader(title: title) { router.navigate(to: .catalogCollection(mediaType: mediaType, category: category)) }
                HorizontalShelf(items: items, onItemTap: { router.navigate(to: .media($0)) }, discovery: true)
            }
        }
    }

    private var genreShortcuts: some View {
        VStack(alignment: .leading, spacing: 8) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(wrapper.genres, id: \.id) { genre in
                        NavigationLink(value: Route.genreCatalog(mediaType: mediaType, genreId: genre.id, genreName: genre.name)) {
                            AppleUIText(genre.name).modifier(PhoneGenreLabel())
                        }.buttonStyle(.plain).accessibilityIdentifier("catalog.genre.\(genre.id)")
                    }
                }.padding(.horizontal)
            }
        }
    }

    private var collection: some View {
        LazyVStack(spacing: 16) {
            if let region = wrapper.state.providerRegion {
                AppleUIText("Available in \(Locale.current.localizedString(forRegionCode: region) ?? region)")
                    .font(.caption).foregroundStyle(.secondary).accessibilityIdentifier("provider.region")
            }
            if searchText.isEmpty && wrapper.state.providerId == nil { categoryChips }
            if activeFilterCount > 0 {
                HStack {
                    Label {
                        Text(activeFilterCount, format: .number) + Text(verbatim: " ") + Text("active filters")
                    } icon: { Image(systemName: "line.3.horizontal.decrease") }
                    .font(.subheadline).foregroundStyle(.secondary)
                    Spacer()
                    Button("Clear") { wrapper.clearFilters() }.frame(minHeight: 44)
                        .accessibilityLabel("Clear filters").accessibilityIdentifier("catalog.filters.clear")
                }.padding(.horizontal)
            }
            if (wrapper.state.isLoading || wrapper.state.isSearching) && !displayItems.isEmpty {
                ProgressView("Loading…").frame(maxWidth: .infinity)
            }
            if searchText.count == 1 {
                ContentUnavailableView("Keep typing", systemImage: "magnifyingglass", description: Text("Enter at least two characters to search."))
            } else if (wrapper.state.isLoading || wrapper.state.isSearching) && displayItems.isEmpty {
                ProgressView().tint(SVColor.amber).padding(40)
            } else {
                LazyVGrid(columns: gridLayout.columns(minimum: preferences.cardWidth, spacing: cardSpacing), spacing: 16) {
                    ForEach(displayItems, id: \.appleGridID) { item in
                        NavigationLink(value: Route.media(item)) { PosterCard(item: item) }
                            .buttonStyle(.plain).accessibilityIdentifier("provider.title.\(item.id)")
                            .onAppear { wrapper.appeared(item.appleGridID) }
                            .onDisappear { wrapper.disappeared(item.appleGridID) }
                    }
                }.accessibilityIdentifier("catalog.results").padding(.horizontal)
                if displayItems.isEmpty {
                    ContentUnavailableView {
                        AppleUILabel(wrapper.state.error == nil ? "No matching titles" : "Couldn’t load titles", systemImage: "film")
                    } description: {
                        AppleUIText(wrapper.state.error ?? "Try changing your filters or search. Availability depends on the selected country.")
                    } actions: {
                        if wrapper.state.error != nil { Button("Try again") { wrapper.refresh() } }
                        else if activeFilterCount > 0 { Button("Clear filters") { wrapper.clearFilters() } }
                    }
                }
            }
            if wrapper.state.isLoadingMore || wrapper.state.isSearchingMore {
                ProgressView().tint(SVColor.amber).padding()
            } else if (searchText.count >= 2 && wrapper.state.searchHasMore) || (searchText.count < 2 && wrapper.state.hasMore) {
                Button("Load more results") { wrapper.loadMore() }.padding()
            }
            if wrapper.state.providerId != nil {
                Text("Streaming-service availability is unavailable with the current metadata providers.").font(.caption2).foregroundStyle(.secondary).padding()
            }
        }.padding(.vertical, 12)
    }

    private var categoryChips: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach([CatalogCategory.trending, .popular, .topRated], id: \.self) { category in
                    Button { wrapper.selectCategory(category) } label: {
                        Text(LocalizedStringKey(category.label)).font(.subheadline.weight(.medium))
                            .padding(.horizontal, 16).frame(minHeight: 44)
                            .background(wrapper.state.selectedCategory == category ? SVColor.amber : SVColor.surfaceVariant, in: Capsule())
                            .foregroundStyle(wrapper.state.selectedCategory == category ? .black : SVColor.onSurface)
                    }.buttonStyle(.plain)
                        .accessibilityAddTraits(wrapper.state.selectedCategory == category ? [.isSelected] : [])
                        .accessibilityIdentifier("catalog.category.\(category.name)")
                }
            }.padding(.horizontal)
        }
    }
}

/// Service/genre collections keep their scoped search. Root discovery uses the Search tab.
private struct CatalogCollectionSearch: ViewModifier {
    let enabled: Bool
    @Binding var text: String
    @Binding var presented: Bool
    let prompt: Text

    @ViewBuilder func body(content: Content) -> some View {
        if enabled {
            content.searchable(text: $text, isPresented: $presented,
                               placement: .navigationBarDrawer(displayMode: .automatic), prompt: prompt)
        } else {
            content
        }
    }
}

/// Load additional discovery rails as they enter the viewport. The shared See All
/// loader preserves content filtering, ratings, pagination and each genre's query.
@MainActor private final class CatalogRailPreparation: ObservableObject {
    @Published private(set) var readySections = Set<String>()
    @Published private(set) var failedSections = Set<String>()
    private var wrappers: [String: SeeAllViewModelWrapper] = [:]
    private var observers: [String: AnyCancellable] = [:]
    private var tasks: [String: Task<Void, Never>] = [:]
    private var queue: [String] = []
    private var active = Set<String>()
    private var scope = ""
    private var refresh = 0
    #if DEBUG
    private var expected = Set<String>()
    private var emptySections = Set<String>()
    private var counts: [String: Int] = [:]
    private func metrics() {
        guard ApplePosterLatencyReview.metricsEnabled else { return }
        let kind = expected.contains(where: { $0.hasPrefix("TV_") }) ? "tv" : "movie"
        let result: [String: Any] = ["expected": expected.sorted(), "ready": readySections.sorted(), "empty": emptySections.sorted(),
            "failed": failedSections.sorted(), "queued": queue.count, "active": active.count, "counts": counts,
            "settled": queue.isEmpty && active.isEmpty, "time": ProcessInfo.processInfo.systemUptime]
        if let data = try? JSONSerialization.data(withJSONObject: result) {
            try? data.write(to: FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("catalog-rails-\(kind).json"), options: .atomic)
        }
    }
    #endif
    func wrapper(_ section: String, refresh: Int) -> SeeAllViewModelWrapper {
        resetIfNeeded(refresh)
        if let wrapper = wrappers[section] { return wrapper }
        let wrapper = SeeAllViewModelWrapper(section: section, discoveryRail: true)
        wrappers[section] = wrapper
        return wrapper
    }
    func prepare(_ sections: [String], refresh: Int) {
        resetIfNeeded(refresh)
        #if DEBUG
        expected.formUnion(sections)
        #endif
        for section in sections where wrappers[section] == nil && !queue.contains(section) { queue.append(section) }
        drain()
    }
    func retryFailed(refresh: Int) {
        let retry = Array(failedSections); failedSections.removeAll()
        for section in retry { wrappers[section] = nil }
        prepare(retry, refresh: refresh)
    }
    private func resetIfNeeded(_ refresh: Int) {
        let current = AppleViewModels.shared.nativeFeatures().owner() + ":" + ApplePreferencesStore.shared.state.appLanguage.code + ":\(refresh)"
        guard current != scope else { return }
        tasks.values.forEach { $0.cancel() }; tasks.removeAll(); observers.removeAll()
        wrappers.removeAll(); queue.removeAll(); active.removeAll()
        readySections.removeAll(); failedSections.removeAll(); scope = current; self.refresh = refresh
        #if DEBUG
        expected.removeAll(); emptySections.removeAll(); counts.removeAll()
        #endif
    }
    private func drain() {
        while active.count < 3, !queue.isEmpty {
            let section = queue.removeFirst(); active.insert(section)
            let model = wrapper(section, refresh: refresh), startedScope = scope
            observers[section] = model.$state.sink { [weak self, weak model] state in
                guard let self, let model, self.scope == startedScope, state.sectionId == section, !state.isLoading,
                      self.tasks[section] == nil else { return }
                self.tasks[section] = Task { @MainActor [weak self] in
                    guard let self else { return }
                    let language = ApplePreferencesStore.shared.state.appLanguage.code
                    let items = Array(model.state.items.prefix(3))
                    await ApplePosterPreparation.prepareCached(items, language: language)
                    var requests: [AppleArtworkRequest] = []
                    for item in items {
                        let id = item.tmdbId.map { String($0.int32Value) } ?? item.id
                        let kind = item.type == .series ? "tv" : "movie"
                        let localized = AppleMediaLocalization.cachedPresentation(id: id, type: kind, language: language)
                        if let address = localized?.posterUrl ?? item.posterUrl, let url = URL(string: address), AppleArtworkCache.permits(url) {
                            requests.append(AppleArtworkRequest(url: url, maxPixelSize: AppleArtworkRequest.posterPixels))
                        }
                    }
                    await AppleArtworkCache.shared.prefetch(requests)
                    guard !Task.isCancelled, self.scope == startedScope else { return }
                    let prepared = !items.isEmpty && requests.count == items.count && requests.allSatisfy {
                        AppleArtworkCache.memory.image(for: $0.url, maxPixelSize: $0.maxPixelSize) != nil || AppleArtworkCache.memory.image(for: $0.url, maxPixelSize: 128) != nil
                    }
                    if prepared { self.readySections.insert(section) }
                    else if !items.isEmpty || model.state.title.isEmpty { self.failedSections.insert(section) }
                    #if DEBUG
                    self.counts[section] = model.state.items.count
                    if items.isEmpty && !model.state.title.isEmpty { self.emptySections.insert(section) }
                    #endif
                    self.observers[section] = nil; self.active.remove(section); self.drain()
                }
            }
        }
        #if DEBUG
        metrics()
        #endif
    }
}

private struct CatalogDiscoveryRail: View {
    let title: String
    let section: String
    let refresh: Int
    let preparation: CatalogRailPreparation
    var nextSections: [String] = []
    @State private var appeared = false
    @ObservedObject private var preferences = ApplePreferencesStore.shared

    var body: some View {
        Group {
            LoadedCatalogDiscoveryRail(title: title, section: section, refresh: refresh, preparation: preparation, nextSections: nextSections)
        }.onAppear { appeared = true }
    }
}

/// Creating the loader is deferred until a real-height rail enters the lazy
/// stack. Empty initial views otherwise instantiate every genre at startup.
private struct LoadedCatalogDiscoveryRail: View {
    let title: String
    let section: String
    let refresh: Int
    let preparation: CatalogRailPreparation
    let nextSections: [String]
    @StateObject private var wrapper: SeeAllViewModelWrapper
    @Environment(AppRouter.self) private var router

    init(title: String, section: String, refresh: Int, preparation: CatalogRailPreparation, nextSections: [String]) {
        self.title = title; self.section = section; self.refresh = refresh
        self.preparation = preparation; self.nextSections = nextSections
        _wrapper = StateObject(wrappedValue: preparation.wrapper(section, refresh: refresh))
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if !wrapper.state.items.isEmpty {
                SectionHeader(title: title) { router.navigate(to: .seeAll(title: title, category: section,
                    mediaType: section.hasPrefix("TV_") ? "tv" : "movie")) }
                HorizontalShelf(items: wrapper.state.items, onItemTap: { router.navigate(to: .media($0)) }, discovery: true,
                                onItemAppear: { wrapper.railAppeared($0) })
            } else if !wrapper.state.isLoading && wrapper.state.title.isEmpty {
                VStack(alignment: .leading, spacing: 12) {
                    Text(title).font(.headline)
                    Button("Try again") { wrapper.viewModel.loadSection(sectionId: section, force: true) }
                }.frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal)
            }
            // A successful fetch supplies the section title, even with zero
            // results. Such genres have no discovery rail; a failed first
            // fetch keeps its retry control instead of showing a dead row.
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("catalog.rail.\(section)")
        #if DEBUG
        .background(ApplePosterLatencyProbe(url: "rail:" + section, ready: !wrapper.state.items.isEmpty))
        .onAppear {
            AppleScrollPerformanceMetrics.event("rail.visible", id: section)
            if !wrapper.state.items.isEmpty { AppleScrollPerformanceMetrics.event("rail.ready", id: section) }
        }
        .onChange(of: wrapper.state.items.isEmpty) { _, empty in
            if !empty { AppleScrollPerformanceMetrics.event("rail.ready", id: section) }
        }
        #endif
        .task(id: nextSections.joined(separator: "|") + ":\(refresh):" + ApplePreferencesStore.shared.state.appLanguage.code) {
            preparation.prepare(nextSections, refresh: refresh)
        }
        .onChange(of: refresh) { _, _ in wrapper.viewModel.loadSection(sectionId: section, force: true) }
        .onContentLanguageChange { wrapper.viewModel.loadSection(sectionId: section, force: true) }
    }
}
