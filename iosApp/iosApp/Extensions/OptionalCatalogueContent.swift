import SwiftUI
import shared

/// The signed app contains the optional adapter. Adding it is an explicit data-provider choice.
struct OptionalCatalogueContent<Content: View>: View {
    let title: String
    let type: String?
    let search: Bool
    let homeNavigation: Bool
    let personalHome: Bool
    let rootFilterRequest: Int?
    let rootFilterCount: Binding<Int>?
    let content: () -> Content
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    init(title: String = "Catalogues", type: String? = nil, search: Bool = false, homeNavigation: Bool = false, personalHome: Bool = false,
         rootFilterRequest: Int? = nil, rootFilterCount: Binding<Int>? = nil,
         @ViewBuilder content: @escaping () -> Content) {
        self.title = title; self.type = type; self.search = search; self.homeNavigation = homeNavigation; self.personalHome = personalHome; self.content = content
        self.rootFilterRequest = rootFilterRequest; self.rootFilterCount = rootFilterCount
    }
    var body: some View {
        Group {
            if ExtensionRuntimePolicy.shared.userMetadataOnly && personalHome { content() }
            else if !preferences.state.tmdbExtensionsLoaded { ProgressView("Loading catalogue choices…") }
            else if preferences.state.tmdbCatalogueEnabled { content() }
            else { ExtensionCatalogueHub(title: title, type: type, search: search, rootFilterRequest: rootFilterRequest, rootFilterCount: rootFilterCount) }
        }.id("\(preferences.state.personalDataUserId ?? ""):\(preferences.state.tmdbCatalogueEnabled)")
            .toolbar(homeNavigation || search ? .hidden : .automatic, for: .navigationBar)
            .applePersonalBackground()
    }
}

struct OptionalMetadataContent<Content: View>: View {
    let content: () -> Content
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    init(@ViewBuilder content: @escaping () -> Content) { self.content = content }
    var body: some View {
        Group {
            if ExtensionRuntimePolicy.shared.userMetadataOnly { content() }
            else if preferences.state.tmdbCatalogueEnabled || preferences.state.tmdbEnrichmentEnabled { content() }
            else {
                ContentUnavailableView {
                    Label("Add your own catalogues", systemImage: "puzzlepiece.extension")
                } description: {
                    Text("Install a compatible metadata extension to add movies, shows, artwork and descriptions.")
                } actions: {
                    NavigationLink("Add extension", value: Route.addonManager)
                }
            }
        }.id("\(preferences.state.personalDataUserId ?? ""):\(preferences.state.tmdbCatalogueEnabled):\(preferences.state.tmdbEnrichmentEnabled)")
    }
}

@Observable private final class ExtensionSearchInput {
    var query = "" {
        didSet {
            let active = !term.isEmpty
            if hasTerm != active { hasTerm = active }
        }
    }
    private(set) var hasTerm = false
    var term: String { query.trimmingCharacters(in: .whitespacesAndNewlines) }
}

private struct ExtensionCatalogueHub: View {
    let title: String
    let type: String?
    let search: Bool
    let rootFilterRequest: Int?
    let rootFilterCount: Binding<Int>?
    @StateObject private var wrapper = AddonViewModelWrapper()
    @StateObject private var home = HomeViewModelWrapper.discovery()
    @Environment(\.phoneTabActive) private var tabActive
    @State private var completedRequest: String?
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var family = AppleFamilyStore.shared
    @Environment(AppRouter.self) private var router
    @State private var rows: [ExtensionHomeRow] = []
    @State private var loading = false
    @State private var failedProviders: [Int: ExtensionCatalogueFailure] = [:]
    @State private var input = ExtensionSearchInput()
    @State private var aiSearchEnabled = false
    @State private var searchMediaType: String?
    @State private var refresh = 0
    @State private var lastRefresh = 0
    @State private var loadGeneration = UUID()
    @State private var presentedScope = ""
    @State private var showFilters = false
    @State private var selectedGenre: String?
    @State private var providerCount = 0
    @State private var filter = CatalogFilter(minRating: nil, ratingSource: .imdb, year: nil, yearTo: nil,
        runtimeFilter: nil, sortBy: .popularityDesc)
    private var isDiscovery: Bool { type != nil && !search }
    private var isSearchBrowsing: Bool { search && !input.hasTerm }
    private var catalogueType: String? { type ?? searchMediaType }
    private var entries: [ExtensionLinkEntry] {
        #if DEBUG && targetEnvironment(simulator)
        if SimulatorViewingHistory.enabled { return [Self.reviewEntry(catalogueType ?? "movie")] }
        #endif
        return addons.compactMap { try? ExtensionLinkDecoder.installed($0, type: catalogueType) }.filter { !$0.catalogues.isEmpty } }
    private var localFilter: ExtensionDiscoveryFilter {
        return ExtensionDiscoveryFilter(minimumRating: filter.minRating.map { Double($0.floatValue) },
            yearFrom: filter.year?.intValue, yearTo: filter.yearTo?.intValue,
            runtimeFrom: filter.runtimeFilter?.minMinutes?.intValue, runtimeTo: filter.runtimeFilter?.maxMinutes?.intValue,
            sort: filter.sortBy.apiValue)
    }
    private var activeFilterCount: Int { localFilter.activeCount + (selectedGenre == nil ? 0 : 1) }
    private var familySession: String { family.vm.controls.contentSessionKey() }
    private var addons: [InstalledAddon] {
        wrapper.state.addons.filter { addon in
            addon.isEnabled && wrapper.viewModel.isInstallAllowed(manifestUrl: addon.manifestUrl) && !addon.manifest.catalogs.isEmpty &&
                family.vm.controls.allowsSource(key: "extension:" + addon.manifest.id) &&
                (catalogueType == nil || addon.manifest.catalogs.contains { $0.type == catalogueType })
        }
    }
    private var scopeKey: String {
        let sources = addons.map { addon in
            addon.manifestUrl + ":" + addon.manifest.version + ":" + addon.manifest.catalogs.map { $0.type + ":" + $0.id }.joined(separator: ",")
        }.joined(separator: "\n")
        return [familySession, AppleViewModels.shared.nativeFeatures().owner(), catalogueType ?? "all",
                preferences.state.appLanguage.code, localFilter.key, selectedGenre ?? "", sources].joined(separator: ":")
    }
    private func featured(from visibleRows: [ExtensionHomeRow]) -> [MediaItem] {
        guard isDiscovery, activeFilterCount == 0, let type else { return [] }
        let mediaType: MediaType = type == "movie" ? .movie : .series
        guard mediaType == .movie ? preferences.state.moviesHeroEnabled : preferences.state.showsHeroEnabled else { return [] }
        let shelves = visibleRows.map { row in
            CatalogShelf(id: row.catalogue.id + "::source=" + row.entry.id, title: row.catalogue.name,
                items: row.items.map(\.item), type: .poster)
        }
        return FeaturedDiscovery.shared.fromShelves(shelves: shelves, state: home.state, mediaType: mediaType)
    }
    @ViewBuilder var body: some View {
        if search && aiSearchEnabled {
            SearchScreen(extensionAiQuery: input.query,
                extensionAiCategory: searchMediaType == "series" ? "tv" : (searchMediaType ?? "all"),
                onExitExtensionAiSearch: { term in
                    input.query = term
                    aiSearchEnabled = false
                })
        } else {
            catalogueContent
        }
    }
    private var catalogueContent: some View {
        let scope = scopeKey
        let requestKey = scope + ":\(refresh)"
        let visibleRows = presentedScope == scope ? rows : []
        let live = search && input.hasTerm
        let preview = tabActive && !live ? visibleRows.prefix(5).flatMap { $0.items.prefix(4).map(\.item) } : []
        let entries = self.entries
        let genres = isDiscovery || search ? ExtensionDiscovery.genres(entries) : []
        let browsingGenres = isDiscovery || isSearchBrowsing ? genres : []
        return VStack(spacing: 0) {
            if search { searchBrowseControls }
            Group {
                if live {
                    ExtensionLiveResults(input: input, mediaType: catalogueType, entries: entries, wrapper: wrapper,
                        browseRows: visibleRows, home: home.state, refresh: refresh, retry: { refresh += 1 })
                } else {
                    browseContent(visibleRows, scope: scope, entries: entries, browsingGenres: browsingGenres)
                }
            }.id(scope)
        }
        .onChange(of: router.incomingSearch, initial: true) { _, value in
            guard search, let value else { return }
            input.query = value
            router.incomingSearch = nil
        }
        .refreshable { refresh += 1 }
        .navigationTitle(search ? "" : title).navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if isDiscovery && rootFilterRequest == nil {
                Button { showFilters = true } label: { AppleBrowseControlLabel(.filter, active: activeFilterCount > 0) }
                    .accessibilityLabel("Filters").accessibilityIdentifier("catalog.filters.open")
            }
            if !search {
                NavigationLink(value: Route.settings) { Image(systemName: "gearshape") }.accessibilityLabel("Settings")
            }
        }
        .onChange(of: rootFilterRequest) { _, request in
            if request != nil && router.selectedTab == (type == "movie" ? .movies : .tvShows) { showFilters = true }
        }
        .onChange(of: activeFilterCount, initial: true) { _, count in rootFilterCount?.wrappedValue = count }
        .onChange(of: genres) { _, values in
            if let selectedGenre, !values.contains(selectedGenre) { self.selectedGenre = nil }
        }
        .onChange(of: AppleViewModels.shared.nativeFeatures().owner()) { _, _ in clearFilters() }
        .sheet(isPresented: $showFilters) {
            CatalogFilterSheet(currentFilter: filter,
                genres: browsingGenres.enumerated().map { Genre(id: Int32($0.offset + 1), name: $0.element) },
                selectedGenreId: selectedGenre.flatMap { browsingGenres.firstIndex(of: $0) }.map { Int32($0 + 1) },
                mediaType: catalogueType == "series" ? "tv" : "movie", extensionCatalogue: true,
                showGenre: !browsingGenres.isEmpty,
                onApply: { value, genreID in
                    filter = value
                    selectedGenre = genreID.flatMap { id in browsingGenres.indices.contains(Int(id) - 1) ? browsingGenres[Int(id) - 1] : nil }
                        }, onClear: { clearFilters() })
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("catalogue.externalHub")
        .task(id: preview.map(\.appleShelfID)) {
            if !preview.isEmpty { await AppleIMDbEnrichment.prime(preview) }
        }
        .task(id: tabActive && !live ? requestKey : nil) {
            guard tabActive, !live, completedRequest != requestKey else { return }
            completedRequest = nil
            await loadRows()
            if !Task.isCancelled, presentedScope == scope, failedProviders.isEmpty { completedRequest = requestKey }
        }
    }

    private func browseContent(_ visibleRows: [ExtensionHomeRow], scope: String, entries: [ExtensionLinkEntry],
                               browsingGenres: [String]) -> some View {
        GeometryReader { geometry in
        ScrollView {
            // Background requests publish ready rows; layout never changes the request plan.
            LazyVStack(alignment: .leading, spacing: preferences.railSpacing) {
                let items = featured(from: visibleRows)
                if !items.isEmpty {
                    HomeHeroCarousel(items: items, open: { router.navigate(to: .media($0)) },
                        identifierPrefix: "extensions.discovery.featured")
                }
                if isDiscovery && !browsingGenres.isEmpty { genreShortcuts(browsingGenres) }
                ForEach(visibleRows) { row in
                    VStack(alignment: .leading, spacing: 4) {
                        HStack(alignment: .center) {
                            VStack(alignment: .leading, spacing: 4) {
                                AppleUIText(row.catalogue.name).font(.title3.bold()).accessibilityAddTraits(.isHeader)
                                    .accessibilityIdentifier("extensions.discovery.heading." + row.catalogue.selectionKey)
                                if !isDiscovery || providerCount > 1 {
                                    (Text(row.entry.name + " · ") + Text(LocalizedStringKey(row.catalogue.type == "series" ? "TV shows" : "Movies")))
                                        .font(.caption).foregroundStyle(.secondary)
                                }
                            }
                            Spacer()
                            NavigationLink(value: Route.collection(entry: row.entry, catalogue: row.catalogue, seed: row.items, filter: localFilter)) {
                                PhoneShelfAction()
                            }.fixedSize(horizontal: true, vertical: false)
                        }.padding(.horizontal)
                        if !row.items.isEmpty {
                            ExtensionHomeShelf(row: row, wrapper: wrapper, availableWidth: geometry.size.width)
                        }
                    }
                }
                if (loading || wrapper.state.isLoading || presentedScope != scope) && visibleRows.isEmpty {
                    ProgressView("Loading your catalogues…").frame(maxWidth: .infinity).padding()
                } else if visibleRows.isEmpty && addons.isEmpty && catalogueType == nil {
                    ContentUnavailableView {
                        Label("Add your own catalogues", systemImage: "puzzlepiece.extension")
                    } description: {
                        Text("Torve starts without a metadata provider. Install a compatible metadata extension to add movies, shows, artwork and descriptions.")
                    } actions: {
                        NavigationLink("Open Library", value: Route.watchlist)
                        NavigationLink("Add extension", value: Route.addonManager)
                    }.accessibilityIdentifier("catalogue.disabled")
                } else if visibleRows.isEmpty && (!search || isSearchBrowsing) && activeFilterCount > 0 && failedProviders.isEmpty {
                    ContentUnavailableView { Text("No titles match this filter.") } description: { EmptyView() } actions: {
                        Button("Clear filters") { clearFilters() }
                    }
                } else if visibleRows.isEmpty && (!search || isSearchBrowsing) && failedProviders.isEmpty {
                    ContentUnavailableView {
                        Label("No titles available yet", systemImage: "rectangle.stack")
                    } description: {
                        Text("Your catalogue providers haven’t returned titles. Try Search, refresh, or check the enabled extensions.")
                    } actions: {
                        Button("Try again") { refresh += 1 }
                        NavigationLink("Add a catalogue extension", value: Route.addonManager)
                    }
                }
                if presentedScope == scope && !failedProviders.isEmpty {
                    VStack(alignment: .leading, spacing: 10) {
                        ExtensionCatalogueErrors(failures: failedProviders)
                        Button("Retry") { refresh += 1 }.font(.subheadline)
                    }.padding(.horizontal)
                }
                if !visibleRows.isEmpty {
                    if !search {
                        ForEach(entries) { entry in
                            NavigationLink(value: Route.collection(entry: entry)) {
                                VStack(alignment: .leading, spacing: 3) {
                                    Text("Browse all catalogues")
                                    Text(entry.name).font(.caption).foregroundStyle(.secondary)
                                }
                            }.padding(.horizontal)
                        }
                    }
                    NavigationLink(value: Route.addonManager) { Label("Manage extensions", systemImage: "puzzlepiece.extension") }
                        .font(.subheadline).padding(.horizontal)
                }
            }
            .padding(.top, search || isDiscovery ? 0 : 6).padding(.bottom, 20)
        }
        }

    }

    private var searchBrowseControls: some View {
        @Bindable var bound = input
        return PhoneSearchToolbar(query: $bound.query, prompt: "Library & catalogues",
            identifier: "search.catalogues.query", aiEnabled: false, onAiToggle: { aiSearchEnabled = true }) { compact in
            if compact {
                Menu {
                    Picker("Search scope", selection: $searchMediaType) { scopeOptions }
                } label: {
                    Image(systemName: searchMediaType == "movie" ? "film" : searchMediaType == "series" ? "tv" : "square.grid.2x2")
                        .frame(width: 44, height: 44).contentShape(Rectangle())
                }.accessibilityLabel("Search scope")
                    .accessibilityValue(searchMediaType == "movie" ? Text("Movies") : searchMediaType == "series" ? Text("TV Shows") : Text("All"))
                    .accessibilityIdentifier("search.scope.menu")
            } else {
                Picker("Content", selection: $searchMediaType) { scopeOptions }
                    .pickerStyle(.segmented).accessibilityIdentifier("search.catalogues.content")
            }
        } tools: {
            Button { showFilters = true } label: {
                Image(systemName: "slider.horizontal.3").font(.title3.weight(.medium))
                    .foregroundStyle(activeFilterCount > 0 ? AppleAccessTheme.accent : .primary)
                    .frame(width: 44, height: 44).contentShape(Rectangle())
                    .overlay(alignment: .topTrailing) {
                        if activeFilterCount > 0 { Circle().fill(AppleAccessTheme.accent).frame(width: 7, height: 7).padding(5) }
                    }
            }.accessibilityLabel("Filters").accessibilityValue(String(activeFilterCount))
                .accessibilityIdentifier("search.catalogues.filters.open")
        }
    }

    @ViewBuilder private var scopeOptions: some View {
        Text("All").tag(nil as String?)
        Text("Movies").tag(Optional("movie"))
        Text("TV Shows").tag(Optional("series"))
    }

    private func genreShortcuts(_ browsingGenres: [String]) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    genreChip(nil)
                    ForEach(browsingGenres, id: \.self) { genre in genreChip(genre) }
                }.padding(.horizontal)
            }
        }.accessibilityLabel("Browse by genre")
            .accessibilityIdentifier("extensions.discovery.genres")
    }
    private func genreChip(_ genre: String?) -> some View {
        Button { selectedGenre = genre } label: {
            Group { if let genre { AppleUIText(genre) } else { Text("All genres") } }
                .modifier(PhoneGenreLabel(selected: selectedGenre == genre))
        }.buttonStyle(.plain).accessibilityAddTraits(selectedGenre == genre ? .isSelected : [])
            .accessibilityIdentifier("extensions.discovery.genre." + (genre ?? "all"))
    }
    private func clearFilters() {
        selectedGenre = nil
        filter = CatalogFilter(minRating: nil, ratingSource: .imdb, year: nil, yearTo: nil, runtimeFilter: nil, sortBy: .popularityDesc)
    }

    #if DEBUG && targetEnvironment(simulator)
    private static func reviewEntry(_ type: String) -> ExtensionLinkEntry {
        let categories = ["Popular", "Latest Releases", "Top Rated"].enumerated().map { index, name in
            ExtensionCatalogue(id: "review-\(index)", type: type, name: name,
                               options: ["genre": ["Action", "Adventure", "Animation", "Comedy", "Drama"]])
        }
        return ExtensionLinkEntry(manifestURL: URL(string: "http://127.0.0.1:18691/manifest.json")!,
            name: "Sample catalogue", summary: "", capabilities: [], configurationURL: nil,
            requiresConfiguration: false, catalogues: categories)
    }

    private static func reviewRows(_ type: String) -> [ExtensionHomeRow] {
        let entry = reviewEntry(type)
        let movies = [("Talent", "A Talent for Murder"), ("Stars", "Guarding Stars"), ("Avengers", "Avengers: Doomsday"),
                      ("Spring", "Spring"), ("Charge", "Charge"), ("Law", "The Law")]
        let series = [("Vienna", "Vienna Game"), ("Gordon", "Gordon"), ("Law", "The Law"), ("Stars", "Guarding Stars")]
        let rows = type == "series" ? series : movies
        let host = "http://127.0.0.1:18691/"
        return entry.catalogues.enumerated().map { offset, catalogue in
            let cards = rows.indices.compactMap { index -> ExtensionMedia? in
                let (key, title) = rows[(index + offset * 2) % rows.count]
                let values = ["id": "local-review-" + key, "type": type, "name": title,
                              "poster": host + "p" + key + ".jpg", "background": host + "b" + key + ".jpg"]
                guard let data = try? JSONEncoder().encode(values) else { return nil }
                return try? JSONDecoder().decode(ExtensionMedia.self, from: data)
            }
            return ExtensionHomeRow(entry: entry, catalogue: catalogue, items: cards)
        }
    }
    #endif

    @MainActor private func loadRows() async {
        #if DEBUG && targetEnvironment(simulator)
        if SimulatorViewingHistory.enabled {
            rows = Self.reviewRows(catalogueType ?? "movie")
            presentedScope = scopeKey
            providerCount = 1
            loading = false
            return
        }
        #endif
        let generation = UUID(); loadGeneration = generation
        let scope = scopeKey
        if presentedScope != scope { rows = []; presentedScope = scope }
        failedProviders = [:]
        loading = true
        defer { if loadGeneration == generation { loading = false } }
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        let installed = entries
        let providers = isDiscovery || (isSearchBrowsing && selectedGenre != nil)
            ? ExtensionDiscovery.plan(installed, genre: selectedGenre, genreLimit: isDiscovery ? Int.max : 0)
            : installed
        providerCount = providers.count
        let appliedFilter = localFilter
        let groups = providers.map { entry in
            let source = installed.first { $0.id == entry.id } ?? entry
            return entry.catalogues.filter {
                !$0.requiresGenre && !$0.requiresSearch
            }.map { catalogue in
                ExtensionHomeRequest(entry: source.collection(catalogue), catalogue: catalogue)
            }
        }
        let plan = groups.flatMap { $0 }
        // Fetch providers fairly while retaining their existing display order.
        var offset = 0
        var queues = groups.map { group -> [Int] in
            defer { offset += group.count }; return Array(offset..<(offset + group.count))
        }
        var loadingOrder: [Int] = []
        while queues.contains(where: { !$0.isEmpty }) {
            for index in queues.indices where !queues[index].isEmpty { loadingOrder.append(queues[index].removeFirst()) }
        }
        var completed: [Int: ExtensionHomeRow] = Dictionary(uniqueKeysWithValues: plan.enumerated().compactMap { index, request in
            rows.first { $0.entry.id == request.entry.id && $0.catalogue.selectionKey == request.catalogue.selectionKey }.map { (index, $0) }
        })
        var pending: [Int] = []
        let force = refresh != lastRefresh
        lastRefresh = refresh
        func active() -> Bool { !Task.isCancelled && loadGeneration == generation && owner == AppleViewModels.shared.nativeFeatures().owner() }
        // Publish retained previews first; refresh stale feeds without clearing their posters.
        for (index, request) in plan.enumerated() {
            guard active() else { return }
            if let endpoint = try? request.url(search: nil),
               let cached = await ExtensionCatalogueCache.shared.preview(owner: owner, url: endpoint),
               let row = try? await request.decode(cached.data, filter: appliedFilter) {
                guard active() else { return }
                if !row.items.isEmpty { completed[index] = row }
                if rows.isEmpty || index % 4 == 3 { rows = completed.keys.sorted().compactMap { completed[$0] } }
                if cached.isFresh && !force && appliedFilter.activeCount == 0 { continue }
            }
            pending.append(index)
        }
        rows = completed.keys.sorted().compactMap { completed[$0] }
        let missing = Set(pending)
        pending = loadingOrder.filter { missing.contains($0) }
        await withTaskGroup(of: (Int, ExtensionHomeRow?, ExtensionCatalogueFailure?).self) { group in
            var next = 0
            func add(_ position: Int) {
                let index = pending[position], request = plan[index]
                group.addTask {
                    do {
                        let endpoint = try request.url(search: nil)
                        let data = try await ExtensionCatalogueCache.shared.data(owner: owner, url: endpoint,
                            force: force)
                        return (index, try await request.decode(data, filter: appliedFilter), nil)
                    } catch { return (index, nil, request.failure(error)) }
                }
            }
            while next < min(4, pending.count) { add(next); next += 1 }
            var lastPublication = ProcessInfo.processInfo.systemUptime
            for await (index, row, failure) in group {
                guard active() else { group.cancelAll(); return }
                if let row {
                    // A year or rating filter may match only later pages. Keep
                    // See All reachable even when the preview has no matches.
                    let canBrowseMore = appliedFilter.activeCount > 0 && row.catalogue.supportsSkip &&
                        (selectedGenre != nil || row.catalogue.parameters["genre"] == nil)
                    completed[index] = row.items.isEmpty && !canBrowseMore ? nil : row
                } else if let failure { failedProviders[index] = failure }
                let now = ProcessInfo.processInfo.systemUptime
                if rows.isEmpty || now - lastPublication >= 0.1 {
                    rows = completed.keys.sorted().compactMap { completed[$0] }
                    lastPublication = now
                }
                if next < pending.count { add(next); next += 1 }
            }
            if active() { rows = completed.keys.sorted().compactMap { completed[$0] } }
        }
    }
}

private struct LiveTitle: Identifiable {
    let title: String
    let key: SearchTitleKey
    let origin: LocalizedStringKey
    let mediaID: String
    let type: String
    let year: Int?
    let poster: String?
    let aliases: [String]
    let select: @MainActor () -> Route
    var id: String { aliases[0] }

    init(_ title: String, id: String, type: MediaType, poster: String?, year: Int? = nil,
         tmdb: Int? = nil, imdb: String? = nil, origin: LocalizedStringKey = "Catalogue", select: @escaping @MainActor () -> Route) {
        self.title = title
        self.year = year
        self.poster = poster
        self.origin = origin
        self.select = select
        mediaID = id
        key = SearchTitleKey(title, year: year)
        let kind = type == .series ? "series" : "movie"
        self.type = kind
        var ids = [kind + ":" + id]
        if let tmdb, tmdb > 0 { ids.append(kind + ":\(tmdb)") }
        if let imdb, !imdb.isEmpty { ids.append(kind + ":" + imdb) }
        aliases = ids
    }

    init?(_ item: MediaItem, select: @escaping @MainActor () -> Route) {
        guard !item.isContentPlaceholder, !item.isStubDetail, item.catalogueNotice == nil,
              !item.title.isEmpty else { return nil }
        self.init(item.title, id: item.id, type: item.type, poster: item.posterUrl,
                  year: item.year?.intValue, tmdb: item.tmdbId?.intValue, imdb: item.imdbId, select: select)
    }

    static func titles(_ row: ExtensionHomeRow) -> [Self] {
        let entry = row.entry
        return row.items.compactMap { media in
            LiveTitle(media.item) { .extensionMedia(media, entry: entry) }
        }
    }

    static func local(home: HomeUiState, watchlist: WatchlistUiState, downloads: [Download],
                      browse: [ExtensionHomeRow], type: String?) -> [Self] {
        // Only use the active profile's already filtered projections. No sync, artwork or
        // metadata requests while indexing. This work runs once per changed snapshot.
        let saved = watchlist.items.map { item in
            LiveTitle(item.title, id: item.mediaId, type: item.mediaType, poster: item.posterUrl,
                      year: item.year?.intValue, tmdb: Int(item.tmdbId), imdb: item.imdbId, origin: "Watchlist") {
                .media(AppleViewModels.shared.nativeFeatures().watchlistCard(item: item))
            }
        }
        let offline = downloads.filter { !ReplayDownloads.shared.isReplay(download: $0) }.map { item in
            LiveTitle(item.title, id: item.mediaId, type: item.mediaType, poster: item.posterUrl, origin: "Downloads") {
                .downloadedShowDetail(showTitle: item.title, mediaId: item.mediaId, isMovie: item.mediaType == .movie)
            }
        }
        let progress = home.continueWatching.filter { !$0.isContentPlaceholder }.map { item in
            LiveTitle(item.showTitle ?? item.title, id: item.mediaId, type: item.mediaType,
                      poster: item.posterUrl, origin: "Continue Watching") { .resume(item) }
        }
        let cards = (home.shelves + home.addonShelves + home.mdbListShelves).flatMap { $0.items.prefix(24) }
        let catalogue = cards.prefix(600).compactMap { item in LiveTitle(item) { .media(item) } }
        let all = offline + progress + saved + browse.flatMap(titles) + catalogue
        return all.filter { type == nil || type == $0.type }
    }

    static func matches(_ text: String, local: [Self], feeds: [[Self]]) -> [Self] {
        let query = SearchTitleKey(text, year: nil)
        var buckets = Array(repeating: [Self](), count: 5)
        var seen = Set<String>()
        func append(_ item: Self, remote: Bool) {
            guard let rank = item.key.rank(for: query) ?? (remote ? 4 : nil),
                  item.aliases.allSatisfy({ !seen.contains($0) }) else { return }
            seen.formUnion(item.aliases)
            buckets[rank].append(item)
        }
        for item in local { append(item, remote: false) }
        // Keep equal-ranked movie and series suggestions interleaved regardless of response order.
        for index in 0..<(feeds.map(\.count).max() ?? 0) {
            for feed in feeds where index < feed.count { append(feed[index], remote: true) }
        }
        return buckets.flatMap { $0 }
    }
}

private struct ExtensionLiveResults: View {
    let input: ExtensionSearchInput
    let mediaType: String?
    let entries: [ExtensionLinkEntry]
    let wrapper: AddonViewModelWrapper
    let browseRows: [ExtensionHomeRow]
    let home: HomeUiState
    let refresh: Int
    let retry: () -> Void
    @Environment(\.phoneTabActive) private var tabActive
    @Environment(AppRouter.self) private var router
    @StateObject private var watchlist = WatchlistViewModelWrapper()
    @ObservedObject private var offline = AppleOfflineDownloads.shared
    @State private var local: [LiveTitle] = []
    @State private var indexed = false
    @State private var feeds: [Int: Feed] = [:]
    @State private var prefixMatches: [Int: [LiveTitle]] = [:]
    @State private var active: Request?
    @State private var completed: Request?
    @State private var failures: [Int: ExtensionCatalogueFailure] = [:]
    @State private var waiting: [Int: String] = [:]
    @State private var slowRequest: Request?

    private struct Feed {
        let row: ExtensionHomeRow
        let titles: [LiveTitle]
    }
    private struct Request: Equatable {
        let term: String
        let refresh: Int
    }
    private struct Library: Equatable {
        let home: ObjectIdentifier
        let watchlist: ObjectIdentifier
        let downloads: Int
    }

    var body: some View {
        let request = Request(term: input.term, refresh: refresh)
        let library = Library(home: ObjectIdentifier(home), watchlist: ObjectIdentifier(watchlist.state),
                              downloads: offline.titleSearchRevision)
        let visible = active?.term == request.term ? feeds.keys.sorted().compactMap { feeds[$0] } : []
        // While narrowing a prefix, keep only prior titles that still match locally.
        // Never show an unrelated result just because the next request is pending.
        let refining = active.map { request.term != $0.term && request.term.hasPrefix($0.term) } ?? false
        let prior = refining ? feeds.keys.sorted().flatMap { feeds[$0]?.titles ?? [] } : []
        let retained = prefixMatches.keys.sorted().flatMap { prefixMatches[$0] ?? [] }
        let candidates = refining || active?.term == request.term ? local + retained + prior : local
        let matches = LiveTitle.matches(request.term, local: candidates, feeds: visible.map(\.titles))
        let pending = request.term.count >= 2 && completed != request
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 4) {
                if let first = matches.first {
                    suggestion(first, featured: true)
                    ForEach(Array(matches.dropFirst())) { item in suggestion(item) }
                }
                if pending || !indexed {
                    ProgressView().frame(maxWidth: .infinity).padding()
                } else if matches.isEmpty && request.term.count < 2 {
                    Text("Keep typing to search your catalogues.").foregroundStyle(.secondary).padding()
                } else if matches.isEmpty && failures.isEmpty {
                    ContentUnavailableView.search(text: request.term)
                }
                recovery(request: request, pending: pending, visible: visible)
                ForEach(visible.map(\.row).filter { $0.catalogue.supportsSkip || $0.items.count == 24 }) { row in
                    Button {
                        router.navigate(to: .collection(entry: row.entry, catalogue: row.catalogue, seed: row.items))
                    } label: {
                        HStack {
                            Text("See all")
                            Text(row.entry.name)
                            Text(row.catalogue.type == "movie" ? "Movies" : "TV shows")
                            Spacer()
                            Image(systemName: "chevron.right")
                        }.font(.subheadline).padding()
                    }
                }
            }.padding(.bottom)
        }
        .scrollDismissesKeyboard(.interactively)
        .id(request.term)
        .task(id: tabActive ? library : nil) {
            guard tabActive else { return }
            let state = watchlist.state, downloads = offline.titleSearchDownloads
            let snapshot = await Task.detached(priority: .userInitiated) { [home, browseRows, mediaType] in
                LiveTitle.local(home: home, watchlist: state, downloads: downloads, browse: browseRows, type: mediaType)
            }.value
            guard !Task.isCancelled else { return }
            local = snapshot
            indexed = true
        }
        .task(id: tabActive ? request : nil) {
            guard tabActive, request != completed, request.term.count >= 2 else { return }
            do { try await Task.sleep(for: .milliseconds(180)) } catch { return }
            await search(request)
        }
        .task(id: tabActive ? request : nil) {
            guard tabActive, pending else { return }
            do { try await Task.sleep(for: .seconds(2)) } catch { return }
            if completed != request { slowRequest = request }
        }
    }

    @ViewBuilder private func recovery(request: Request, pending: Bool, visible: [Feed]) -> some View {
        let delayed = pending && slowRequest == request && visible.isEmpty
        if active == request && (delayed || (!pending && !failures.isEmpty)) {
            VStack(alignment: .leading, spacing: 10) {
                if delayed {
                    let names = Set(waiting.values).sorted().joined(separator: ", ")
                    if !names.isEmpty { AppleUIFormatText("Waiting for %@…", names) }
                } else if !pending && !failures.isEmpty {
                    HStack(alignment: .firstTextBaseline, spacing: 12) {
                        VStack(alignment: .leading, spacing: 10) {
                            ExtensionCatalogueErrors(failures: failures)
                        }
                        Button("Retry", action: retry).fixedSize()
                    }
                }
            }.font(.subheadline).padding()
        }
    }

    private func suggestion(_ item: LiveTitle, featured: Bool = false) -> some View {
        Button { router.navigate(to: item.select()) } label: {
            HStack(spacing: 12) {
                AppleCachedImage(url: item.poster.flatMap(URL.init(string:)), maxPixelSize: 220) { image in
                    image.resizable().scaledToFill()
                } placeholder: {
                    ZStack {
                        Color.secondary.opacity(0.12)
                        Image(systemName: item.type == "movie" ? "film" : "tv").foregroundStyle(.secondary)
                    }
                }
                .frame(width: featured ? 84 : 48, height: featured ? 124 : 72).clipShape(RoundedRectangle(cornerRadius: 9))
                VStack(alignment: .leading, spacing: 5) {
                    if featured {
                        Text("Top result").font(.caption2.bold()).tracking(1.3).textCase(.uppercase)
                            .foregroundStyle(AppleAccessTheme.action)
                    }
                    Text(item.origin).font(.caption.weight(.medium)).foregroundStyle(.secondary)
                    Text(item.title).font(featured ? .title3.bold() : .body.weight(.medium)).lineLimit(2)
                    HStack(spacing: 6) {
                        Text(item.type == "movie" ? "Movie" : "TV Show")
                        if let year = item.year { Text("·  " + String(year)) }
                    }.font(.subheadline).foregroundStyle(.secondary)
                }
                Spacer()
                Image(systemName: "chevron.right").font(.caption).foregroundStyle(.secondary)
            }.multilineTextAlignment(.leading)
                .padding(featured ? 12 : 0)
                .background(Color.primary.opacity(featured ? 0.08 : 0), in: RoundedRectangle(cornerRadius: 18))
                .padding(.horizontal).padding(.vertical, 6).contentShape(Rectangle())
        }.buttonStyle(.plain)
            .accessibilityIdentifier("search.live.\(item.type).\(item.mediaID)")
    }

    private func search(_ request: Request) async {
        guard !Task.isCancelled, request.term == input.term else { return }
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        let force = active.map { $0.refresh != request.refresh } ?? false
        let retryMissing = force && active?.term == request.term && !failures.isEmpty && completed == active
        let retryIndices = Set(failures.keys)
        if active?.term != request.term {
            if let active, request.term.hasPrefix(active.term) {
                for (index, feed) in feeds { prefixMatches[index] = feed.titles }
                prefixMatches = prefixMatches.mapValues { LiveTitle.matches(request.term, local: $0, feeds: []) }
            } else { prefixMatches = [:] }
            feeds = [:]
        }
        active = request
        completed = nil
        failures = [:]
        // Give independent providers a turn before a single slow provider can
        // occupy all the connections with multiple catalogues of the same kind.
        let groups = entries.map { entry in
            entry.catalogues.filter(\.supportsTitleSearch).map { catalogue in
                var selected = catalogue
                selected.initialSearch = request.term
                return ExtensionHomeRequest(entry: entry.collection(selected), catalogue: selected)
            }
        }
        var plan: [ExtensionHomeRequest] = []
        for offset in 0..<(groups.map(\.count).max() ?? 0) {
            for group in groups where offset < group.count { plan.append(group[offset]) }
        }
        let indices = plan.indices.filter { !retryMissing || retryIndices.contains($0) }
        waiting = Dictionary(uniqueKeysWithValues: indices.compactMap { index in
            plan[index].entry.noticeName.map { (index, $0) }
        })
        await withTaskGroup(of: (Int, Feed?, ExtensionCatalogueFailure?).self) { group in
            func add(_ position: Int) {
                let index = indices[position]
                let source = plan[index]
                group.addTask {
                    do {
                        let url = try source.url(search: request.term)
                        // Recover short-lived failures once. A gateway that has already
                        // spent many seconds timing out should not double the wait.
                        let row = try await ExtensionCatalogueFetch.load(force: force,
                            manifestID: source.entry.manifestID, retryWindow: 4) { bypass in
                            try await ExtensionCatalogueCache.shared.searchPage(owner: owner, url: url, force: bypass) { data in
                                try await source.decode(data, filter: ExtensionDiscoveryFilter())
                            }
                        }
                        return (index, Feed(row: row, titles: LiveTitle.titles(row)), nil)
                    } catch { return (index, nil, source.failure(error)) }
                }
            }
            var next = 0
            while next < min(4, indices.count) { add(next); next += 1 }
            for await (index, result, failure) in group {
                guard !Task.isCancelled, input.term == request.term, active == request,
                      owner == AppleViewModels.shared.nativeFeatures().owner() else { group.cancelAll(); return }
                waiting[index] = nil
                if let result {
                    prefixMatches[index] = nil
                    feeds[index] = result.titles.isEmpty ? nil : result
                } else if let failure { failures[index] = failure }
                if next < indices.count { add(next); next += 1 }
            }
            if !Task.isCancelled, active == request { completed = request }
        }
    }
}

private struct ExtensionHomeRow: Identifiable {
    let entry: ExtensionLinkEntry
    let catalogue: ExtensionCatalogue
    let items: [ExtensionMedia]
    var id: String { entry.id + ":" + catalogue.selectionKey }

}

private struct ExtensionHomeRequest {
    let entry: ExtensionLinkEntry
    let catalogue: ExtensionCatalogue
    func failure(_ error: Error) -> ExtensionCatalogueFailure? {
        ExtensionCatalogueFailure(error, entry: entry, type: catalogue.type)
    }
    func url(search: String?) throws -> URL {
        try ExtensionLinkDecoder.resourceURL(entry.manifestURL, resource: "catalog", type: catalogue.type, id: catalogue.id, search: search, parameters: catalogue.parameters)
    }
    func decode(_ data: Data, filter: ExtensionDiscoveryFilter) async throws -> ExtensionHomeRow {
        // Only a small preview needs Kotlin model mapping; parse away from the UI thread.
        let items = try await Task.detached(priority: .userInitiated) {
            let preview = try filter.data(data, limit: 24, manifestID: entry.manifestID)
            let response = try ExtensionCatalogueResponse.decode(preview, manifestID: entry.manifestID, manifestURL: entry.manifestURL)
            var seen = Set<String>()
            return response.metas.filter { seen.insert($0.id).inserted }.map { value in
                var media = value; if media.type == nil { media.type = catalogue.type }; return media
            }
        }.value
        let family = AppleViewModels.shared.familyControls()
        let source = "extension:" + entry.manifestID
        if let access = family.state.value as? FamilyAccessState, access.isKids {
            let mapped = items.map(\.item)
            let allowed = try await family.prepare(items: mapped, source: source)
            let ids = Set(allowed.map(\.id))
            let visible = zip(items, mapped).compactMap { media, item in ids.contains(item.id) ? media : nil }
            return ExtensionHomeRow(entry: entry, catalogue: catalogue, items: visible)
        }
        return ExtensionHomeRow(entry: entry, catalogue: catalogue, items: family.allowsSource(key: source) ? items : [])
    }
}

/// Give each lazy horizontal row a real height before SwiftUI asks for its offscreen children.
private struct ExtensionHomeShelf: View {
    let row: ExtensionHomeRow
    @ObservedObject var wrapper: AddonViewModelWrapper
    let availableWidth: CGFloat
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @ScaledMetric(relativeTo: .subheadline) private var titleHeight: CGFloat = 44
    @State private var artworkTask: Task<Void, Never>?
    private var width: CGFloat {
        let count: CGFloat = dynamicTypeSize.isAccessibilitySize ? 2 : 3.28
        let available = availableWidth > 0 ? availableWidth : UIScreen.main.bounds.width
        return min(180, max(100, (available - 32 - 12 * (count - 1)) / count))
    }
    private var height: CGFloat {
        let style = preferences.style(presetID: nil)
        return width / preferences.aspect(presetID: nil) +
            (style.appearance.titlePosition == .below ? titleHeight + 8 : 0) +
            (style.ratingPrefs.pillPosition == .outside ? 32 : 0) +
            (style.appearance.showRuntime ? 26 : 0) + (style.appearance.showGenreTags ? 26 : 0) + 4
    }
    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            LazyHStack(alignment: .top, spacing: 12) {
                ForEach(row.items) { media in
                    NavigationLink(value: Route.extensionMedia(media, entry: row.entry)) {
                        PosterCard(item: media.item, preferSuppliedArtwork: true)
                            .frame(width: width, height: height, alignment: .top)
                    }.buttonStyle(.plain).accessibilityIdentifier("extensions.home.title.\(media.id)")
                        .onAppear { prepareArtwork(after: media.id) }
                }
            }.padding(.horizontal).frame(height: height, alignment: .top)
        }.frame(height: height, alignment: .top)
            .accessibilityIdentifier("extensions.home.row.\(AppleArtworkCache.key(row.entry.manifestURL)).\(row.catalogue.selectionKey)")
            .onDisappear { artworkTask?.cancel() }
    }
    private func prepareArtwork(after id: String) {
        guard let index = row.items.firstIndex(where: { $0.id == id }) else { return }
        let requests = row.items.dropFirst(index).prefix(6).compactMap { item -> AppleArtworkRequest? in
            guard let address = item.poster, let url = URL(string: address) else { return nil }
            return AppleArtworkRequest(url: url, maxPixelSize: AppleArtworkRequest.posterPixels)
        }
        artworkTask?.cancel()
        artworkTask = Task {
            try? await Task.sleep(for: .milliseconds(80))
            if !Task.isCancelled { await AppleArtworkCache.shared.prefetch(requests) }
        }
    }
}


private struct InstalledCatalogueDestination: View {
    let addon: InstalledAddon
    let type: String?
    @ObservedObject var wrapper: AddonViewModelWrapper
    var body: some View {
        if let entry = try? ExtensionLinkDecoder.installed(addon, type: type) {
            ExtensionCatalogueScreen(entry: entry, wrapper: wrapper)
        } else {
            ContentUnavailableView("Catalogue unavailable", systemImage: "wifi.exclamationmark",
                description: Text("Check the extension provider or update its manifest in Extensions."))
        }
    }
}
