import SwiftUI
import shared

/// Preserve the complete provider record; the shared Stremio mapper owns its semantics.
struct ExtensionMedia: Decodable, Identifiable {
    let id: String
    let name: String
    var type: String?
    var poster: String?
    let providerJSON: String
    private let originalType: String?
    private let mappedJSON: String
    private let mappedItem: MediaItem
    private let manifestID: String
    private let manifestURL: String?
    private enum CodingKeys: String, CodingKey { case id, name, type, poster }
    init(from decoder: Decoder) throws {
        let fields = try decoder.container(keyedBy: CodingKeys.self)
        manifestID = decoder.userInfo[.extensionManifestID] as? String ?? ""
        if manifestID == "tmdb-addon", let number = try? fields.decode(Int32.self, forKey: .id), number > 0 {
            id = String(number)
        } else {
            id = try fields.decode(String.self, forKey: .id)
        }
        name = try fields.decodeIfPresent(String.self, forKey: .name) ?? ""
        type = try fields.decodeIfPresent(String.self, forKey: .type)
        poster = try fields.decodeIfPresent(String.self, forKey: .poster)
        var raw = try ExtensionJSONValue(from: decoder)
        if case .object(var object) = raw, case .number = object["id"] {
            object["id"] = .string(id)
            raw = .object(object)
        }
        providerJSON = String(data: try JSONEncoder().encode(raw), encoding: .utf8) ?? "{}"
        originalType = type
        manifestURL = decoder.userInfo[.extensionManifestURL] as? String
        let seed = AppleCatalogueDetail.shared.extensionCatalogueSeed(value: providerJSON, type: type ?? "movie", manifestId: manifestID)
        mappedJSON = manifestURL.map { AppleCatalogueDetail.shared.withExtensionSource(seedJSON: seed, manifestUrl: $0) } ?? seed
        mappedItem = AppleCatalogueDetail.shared.decode(value: mappedJSON)
    }
    var seedJSON: String {
        if type == originalType { return mappedJSON }
        let seed = AppleCatalogueDetail.shared.extensionCatalogueSeed(value: providerJSON, type: type ?? "movie", manifestId: manifestID)
        return manifestURL.map { AppleCatalogueDetail.shared.withExtensionSource(seedJSON: seed, manifestUrl: $0) } ?? seed
    }
    var item: MediaItem { type == originalType ? mappedItem : AppleCatalogueDetail.shared.decode(value: seedJSON) }
}
private indirect enum ExtensionJSONValue: Codable {
    case object([String: ExtensionJSONValue]), array([ExtensionJSONValue]), string(String), number(Double), bool(Bool), null
    init(from decoder: Decoder) throws {
        let box = try decoder.singleValueContainer()
        if box.decodeNil() { self = .null }
        else if let value = try? box.decode(Bool.self) { self = .bool(value) }
        else if let value = try? box.decode(String.self) { self = .string(value) }
        else if let value = try? box.decode(Double.self) { self = .number(value) }
        else if let value = try? box.decode([String: Self].self) { self = .object(value) }
        else { self = .array(try box.decode([Self].self)) }
    }
    func encode(to encoder: Encoder) throws {
        var box = encoder.singleValueContainer()
        switch self {
        case .object(let value): try box.encode(value)
        case .array(let value): try box.encode(value)
        case .string(let value): try box.encode(value)
        case .number(let value): try box.encode(value)
        case .bool(let value): try box.encode(value)
        case .null: try box.encodeNil()
        }
    }
}

private extension CodingUserInfoKey {
    static let extensionManifestID = CodingUserInfoKey(rawValue: "torve.extension.manifestID")!
    static let extensionManifestURL = CodingUserInfoKey(rawValue: "torve.extension.manifestURL")!
}
struct ExtensionCatalogueResponse: Decodable {
    let metas: [ExtensionMedia]
    private struct Row: Decodable {
        let value: ExtensionMedia?
        init(from decoder: Decoder) throws { value = try? ExtensionMedia(from: decoder) }
    }
    private enum CodingKeys: String, CodingKey { case metas }
    init(from decoder: Decoder) throws {
        let fields = try decoder.container(keyedBy: CodingKeys.self)
        let rows = try fields.decode([Row].self, forKey: .metas)
        let decoded = rows.compactMap(\.value)
        guard rows.isEmpty || !decoded.isEmpty else { throw URLError(.cannotParseResponse) }
        // A provider can encode a configuration error as a title. Do not show
        // that row as a movie or copy its arbitrary description into an alert.
        metas = decoded.filter { $0.item.catalogueNotice == nil }
        if metas.isEmpty && !decoded.isEmpty { throw URLError(.badServerResponse) }
    }
    static func decode(_ data: Data, manifestID: String, manifestURL: URL? = nil) throws -> Self {
        let decoder = JSONDecoder(); decoder.userInfo[.extensionManifestID] = manifestID
        decoder.userInfo[.extensionManifestURL] = manifestURL?.absoluteString
        return try decoder.decode(Self.self, from: data)
    }
}

struct ExtensionCatalogueErrors: View {
    let failures: [Int: ExtensionCatalogueFailure]
    @Environment(\.locale) private var locale

    var body: some View {
        let language = locale.language.languageCode?.identifier ?? "en"
        ForEach(ExtensionCatalogueFailure.grouped(failures), id: \.problem) { group in
            let failure = group.problem
            let name = failure.name ?? appleLocalizedString("This add-on", language: language)
            let message = String(format: appleLocalizedString(failure.messageKey, language: language),
                                 locale: locale, name)
            let details = [
                group.types.contains("movie") ? appleLocalizedString("Movies", language: language) : nil,
                group.types.contains("series") ? appleLocalizedString("TV shows", language: language) : nil,
                failure.status.map { "HTTP \($0)" }
            ].compactMap { $0 }.joined(separator: " · ")
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Image(systemName: "exclamationmark.triangle").foregroundStyle(AppleAccessTheme.accent)
                VStack(alignment: .leading, spacing: 4) {
                    Text(verbatim: message).font(.subheadline)
                    if !details.isEmpty { Text(verbatim: details).font(.caption).foregroundStyle(.secondary) }
                }
            }
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(Text(verbatim: message + " " + details))
            .accessibilityIdentifier("catalogue.addonFailure")
        }
    }
}

/// Browses installed JSON catalogues, including their own IDs rather than requiring IMDb/TMDB IDs.
struct ExtensionCatalogueScreen: View {
    private struct CatalogueRequest: Equatable {
        let selection: String
        let search: String
        let filter: ExtensionDiscoveryFilter
        let owner: String
        let language: String
        let ratingRevision: String
    }

    let entry: ExtensionLinkEntry
    @ObservedObject var wrapper: AddonViewModelWrapper
    @State private var selection: String
    @State private var items: [MediaItem]
    @State private var loading = false
    @State private var error: ExtensionCatalogueFailure?
    @State private var query = ""
    @State private var submittedQuery = ""
    @State private var pagination = ExtensionCataloguePagination()
    @State private var startedRequest: CatalogueRequest?
    @State private var loadedRequest: CatalogueRequest?
    @State private var pageTask: Task<Void, Never>?
    @State private var footerRevision = 0
    @State private var generation = UUID()
    @State private var artworkTask: Task<Void, Never>?
    @StateObject private var grid = ApplePosterGridState(page: "extensionSeeAll")
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var ratingConfiguration = ExtensionCardRatingsConfiguration.shared
    @State private var filter: ExtensionDiscoveryFilter
    @State private var showFilters = false
    private var choices: [ExtensionCatalogue] { entry.catalogues.filter { !$0.requiresGenre } }
    private var catalogue: ExtensionCatalogue? { choices.first { $0.selectionKey == selection } ?? choices.first }
    private var searchTarget: ExtensionCatalogue? { catalogue.flatMap { entry.searchTarget(for: $0) } }
    private var request: CatalogueRequest {
        CatalogueRequest(selection: selection, search: submittedQuery, filter: filter,
            owner: AppleViewModels.shared.nativeFeatures().owner(), language: preferences.state.appLanguage.code,
            ratingRevision: filter.usesImdb ? ratingConfiguration.revision : "")
    }

    init(entry: ExtensionLinkEntry, wrapper: AddonViewModelWrapper, catalogue: ExtensionCatalogue? = nil, seed: [ExtensionMedia] = [], filter: ExtensionDiscoveryFilter = ExtensionDiscoveryFilter()) {
        self.entry = entry; _wrapper = ObservedObject(wrappedValue: wrapper)
        _filter = State(initialValue: filter)
        let chosen = catalogue ?? entry.catalogues.first { !$0.requiresGenre }
        _selection = State(initialValue: chosen?.selectionKey ?? "")
        _query = State(initialValue: chosen?.initialSearch ?? "")
        _submittedQuery = State(initialValue: chosen?.initialSearch ?? "")
        let family = AppleViewModels.shared.familyControls()
        let source = "extension:" + entry.manifestID
        _items = State(initialValue: filter.activeCount == 0 ? seed.map(\.item).filter { family.allows(item: $0, source: source) } : [])
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                if loading && items.isEmpty { ProgressView("Loading catalogue…") }
                LazyVGrid(columns: grid.columns(minimum: preferences.cardWidth, spacing: 12), spacing: 24) {
                    ForEach(items, id: \.id) { item in
                        NavigationLink(value: Route.catalogueDetail(seedJSON: AppleCatalogueDetail.shared.encode(item: item))) {
                            PosterCard(item: item, preferSuppliedArtwork: true, useSuppliedRatings: filter.usesImdb,
                                useSuppliedYear: filter.yearFrom != nil || filter.yearTo != nil)
                        }.buttonStyle(.plain).accessibilityIdentifier("extensions.media.\(item.id)")
                            .onAppear { prepareArtwork(after: item.id) }
                    }
                }
                if let error {
                    VStack(spacing: 8) {
                        ExtensionCatalogueErrors(failures: [0: error])
                        Button("Try again") {
                            if loadedRequest == request { requestNextPage(at: pagination.offset, manual: true) }
                            else { startPage(request, reset: true, force: true) }
                        }
                    }.frame(maxWidth: .infinity)
                } else if pagination.hasMore {
                    paginationFooter(at: pagination.offset)
                } else if !loading && items.isEmpty && (loadedRequest == request || catalogue == nil) {
                    AppleUIText(catalogue?.requiresSearch == true && submittedQuery.count < 2 ? "Enter a search to see titles from this catalogue." : filter.activeCount > 0 ? "No titles match this filter." : "This catalogue has no titles to display.").foregroundStyle(.secondary)
                }
            }.padding(16)
        }.applePersonalBackground()
        .navigationTitle(catalogue?.name ?? entry.name).navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if choices.count > 1 {
                    Menu {
                        Picker("Catalogue", selection: Binding(get: { selection }, set: { value in
                            query = ""; submittedQuery = ""; selection = value
                        })) {
                            ForEach(choices, id: \.selectionKey) { Text($0.name + " · " + $0.type).tag($0.selectionKey) }
                        }
                    } label: { Image(systemName: "rectangle.stack") }.accessibilityLabel("Catalogue")
                }
                Button { showFilters = true } label: { AppleBrowseControlLabel(.filter, active: filter.activeCount > 0) }
                    .accessibilityLabel("Filters").accessibilityIdentifier("extensions.catalogue.filters")
                ApplePosterGridControl(layout: grid)
            }
        }
        .modifier(ExtensionCollectionSearch(enabled: searchTarget != nil, query: $query, submit: {
            let term = query.trimmingCharacters(in: .whitespacesAndNewlines)
            submittedQuery = term.count >= 2 ? term : ""
        }))
        .task(id: query) {
            let term = query.trimmingCharacters(in: .whitespacesAndNewlines)
            guard term != submittedQuery, searchTarget != nil else { return }
            if term.count < 2 { submittedQuery = ""; return }
            do { try await Task.sleep(for: .milliseconds(180)) } catch { return }
            if !Task.isCancelled { submittedQuery = term }
        }
        .sheet(isPresented: $showFilters) {
            CatalogFilterSheet(currentFilter: sheetFilter, genres: [], selectedGenreId: nil,
                mediaType: catalogue?.type == "series" ? "tv" : "movie", extensionCatalogue: true, showGenre: false, usesImdbRating: true,
                onApply: { value, _ in
                    filter = ExtensionDiscoveryFilter(minimumRating: value.minRating.map { Double($0.floatValue) },
                        yearFrom: value.year?.intValue, yearTo: value.yearTo?.intValue,
                        runtimeFrom: value.runtimeFilter?.minMinutes?.intValue, runtimeTo: value.runtimeFilter?.maxMinutes?.intValue,
                        sort: value.sortBy.apiValue)
                }, onClear: { filter = ExtensionDiscoveryFilter() })
        }
        .task { grid.restore() }
        .task(id: request) { [request] in
            guard !Task.isCancelled, self.request == request, loadedRequest != request else { return }
            startPage(request, reset: true)
        }
        .onAppear { footerRevision += 1 }
        .onDisappear {
            generation = UUID()
            artworkTask?.cancel(); pageTask?.cancel(); pageTask = nil; loading = false
        }
    }
    private var sheetFilter: CatalogFilter {
        let runtime: RuntimeFilter? = filter.runtimeTo == 90 ? .short_ : filter.runtimeFrom == 90 ? .standard : filter.runtimeFrom == 150 ? .long_ : nil
        let sort: SortOption = filter.sort == "primary_release_date.desc" ? .releaseDateDesc : filter.sort == "primary_release_date.asc" ? .releaseDateAsc : filter.sort == "vote_average.desc" ? .imdbScoreDesc : .popularityDesc
        return CatalogFilter(minRating: filter.minimumRating.map { KotlinFloat(value: Float($0)) }, ratingSource: .imdb,
            year: filter.yearFrom.map { KotlinInt(value: Int32($0)) }, yearTo: filter.yearTo.map { KotlinInt(value: Int32($0)) },
            runtimeFilter: runtime, sortBy: sort)
    }
    private func paginationFooter(at pageOffset: Int) -> some View {
        ZStack {
            Color.clear
            if loading { ProgressView("Loading more titles…") }
            else {
                Button("Load more results") { requestNextPage(at: pageOffset) }
                    .accessibilityIdentifier("extensions.catalogue.loadMore")
            }
        }
        .frame(height: 52)
        .loadWhenNearSeeAllEnd { requestNextPage(at: pageOffset) }
        // An empty filtered page still moves the raw offset. Evaluate the next
        // footer against the viewport even when no cards were added.
        .id("\(pageOffset):\(footerRevision)")
    }
    @MainActor private func requestNextPage(at pageOffset: Int, manual: Bool = false) {
        let pending = request
        guard loadedRequest == pending, pageOffset == pagination.offset, pagination.hasMore, !loading,
              manual || error == nil else { return }
        startPage(pending, reset: false, force: manual)
    }
    @MainActor private func startPage(_ pending: CatalogueRequest, reset: Bool, force: Bool = false) {
        guard pending == request else { return }
        let expected = UUID()
        generation = expected
        pageTask?.cancel()
        if reset {
            // A retry can still be showing the Home preview. Only a different
            // catalogue, account, search or filter invalidates that preview.
            if let startedRequest, startedRequest != pending { items = [] }
            startedRequest = pending
            loadedRequest = nil
            pagination = ExtensionCataloguePagination()
            artworkTask?.cancel()
        }
        loading = true; error = nil
        pageTask = Task {
            defer { if expected == generation { loading = false; pageTask = nil } }
            await load(pending, reset: reset, force: force, expected: expected)
        }
    }
    @MainActor private func prepareArtwork(after id: String) {
        guard let index = items.firstIndex(where: { $0.id == id }) else { return }
        let end = min(items.count, index + 13)
        let requests = items[(index + 1)..<end].compactMap { item -> AppleArtworkRequest? in
            guard let value = item.posterUrl, let url = URL(string: value) else { return nil }
            return AppleArtworkRequest(url: url, maxPixelSize: AppleArtworkRequest.posterPixels)
        }
        artworkTask?.cancel()
        artworkTask = Task {
            try? await Task.sleep(nanoseconds: 100_000_000)
            guard !Task.isCancelled else { return }
            await AppleIMDbEnrichment.prime(Array(items.dropFirst(index).prefix(12)))
            if !Task.isCancelled { await AppleArtworkCache.shared.prefetch(requests) }
        }
    }
    @MainActor private func load(_ pending: CatalogueRequest, reset: Bool, force: Bool, expected: UUID) async {
        guard !Task.isCancelled, expected == generation, pending == request,
              let catalogue = pending.search.isEmpty ? catalogue : searchTarget else { return }
        if catalogue.requiresSearch && pending.search.count < 2 { items = []; loadedRequest = pending; return }
        let family = AppleViewModels.shared.familyControls()
        let source = "extension:" + entry.manifestID
        guard family.allowsSource(key: source) else { items = []; loadedRequest = pending; return }
        do {
            let url = try ExtensionLinkDecoder.resourceURL(entry.manifestURL, resource: "catalog", type: catalogue.type, id: catalogue.id,
                search: catalogue.supportsSearch && !pending.search.isEmpty ? pending.search : nil,
                skip: catalogue.supportsSkip ? pagination.offset : nil, parameters: catalogue.parameters)
            var metadataFilter = pending.filter
            metadataFilter.minimumRating = nil
            metadataFilter.yearFrom = nil
            metadataFilter.yearTo = nil
            if metadataFilter.sort == "vote_average.desc" { metadataFilter.sort = "popularity.desc" }
            let cursor = pagination, manifestID = entry.manifestID, manifestURL = entry.manifestURL
            let decode: @Sendable (Data) async throws -> ([MediaItem], ExtensionCataloguePagination) = { [metadataFilter] data in
                try Task.checkCancellation()
                return try await Task.detached(priority: .userInitiated) {
                    let page = try ExtensionCataloguePage(data, manifestID: manifestID)
                    let decoded = try ExtensionCatalogueResponse.decode(metadataFilter.filteredData(page),
                        manifestID: manifestID, manifestURL: manifestURL)
                    var unique = cursor.seenProviderIDs
                    let candidates = decoded.metas.filter { unique.insert($0.id).inserted }.map { value in
                        var media = value; if media.type == nil { media.type = catalogue.type }; return media.item
                    }
                    var next = cursor
                    next.accept(page, supportsSkip: catalogue.supportsSkip, manifestID: manifestID)
                    return (candidates, next)
                }.value
            }
            let (response, next) = try await ExtensionCatalogueFetch.load(force: force, manifestID: manifestID) { bypassCache in
                if pending.search.isEmpty {
                    let data = try await ExtensionCatalogueCache.shared.data(owner: pending.owner, url: url, force: bypassCache)
                    return try await decode(data)
                }
                return try await ExtensionCatalogueCache.shared.searchPage(owner: pending.owner, url: url,
                                                                           force: bypassCache, decode: decode)
            }
            guard expected == generation, pending == request, !Task.isCancelled else { return }
            let allowed = try await family.prepare(items: response, source: source)
            guard expected == generation, pending == request, !Task.isCancelled else { return }
            let added = await matchingItems(allowed, for: pending)
            guard expected == generation, pending == request, !Task.isCancelled else { return }
            if reset { items = added } else { items += added }
            loadedRequest = pending
            // A provider that ignores skip must not create an endless request loop.
            // A filtered-out page may still be followed by matching titles.
            pagination = next
        } catch is CancellationError { }
        catch {
            guard expected == generation, pending == request, !Task.isCancelled else { return }
            self.error = ExtensionCatalogueFailure(error, entry: entry, type: catalogue.type)
        }
    }

    @MainActor private func matchingItems(_ candidates: [MediaItem], for pending: CatalogueRequest) async -> [MediaItem] {
        let filter = pending.filter
        let eligible = candidates.filter { item in
            let year = item.year?.intValue
            if let from = filter.yearFrom, (year ?? 0) < from { return false }
            if let to = filter.yearTo, (year ?? .max) > to { return false }
            return true
        }
        guard filter.usesImdb else { return eligible }
        let hasRatingExtension = ratingConfiguration.hasRatingSource
        let resolved = await withTaskGroup(of: (Int, MediaItem).self) { group in
            for (index, item) in eligible.enumerated() {
                group.addTask {
                    guard hasRatingExtension || !item.hasAppleIMDbScore,
                          let resolved = await ExtensionCardRatings.resolvedRatings(item, language: pending.language) else { return (index, item) }
                    return (index, AppleCatalogueDetail.shared.withSelectedRating(item: item, rating: resolved.ratings))
                }
            }
            var ordered = eligible
            for await (index, item) in group { ordered[index] = item }
            return ordered
        }
        let matching = resolved.filter { item in
            guard let minimum = filter.minimumRating else { return true }
            return (Self.imdbScore(item) ?? -1) >= minimum
        }
        if filter.sort == "vote_average.desc" {
            return matching.sorted { (Self.imdbScore($0) ?? -1) > (Self.imdbScore($1) ?? -1) }
        }
        return matching
    }

    private static func imdbScore(_ item: MediaItem) -> Double? {
        guard let score = item.ratings?.imdbScore?.doubleValue, score > 0, score <= 10 else { return nil }
        return score
    }
}

extension ExtensionCatalogueCache {
    func searchPage<T>(owner: String, url: URL, force: Bool,
                       decode: @Sendable (Data) async throws -> T) async throws -> T {
        try await titleSearch(owner: owner, url: url, force: force, load: {
            try await ExtensionLinkLoader().data(url, maximumBytes: 8 * 1024 * 1024,
                                                 catalogue: true, titleSearch: true)
        }, decode: decode)
    }
}

private extension ExtensionDiscoveryFilter {
    var usesImdb: Bool { minimumRating != nil || sort == "vote_average.desc" }
}

private struct ExtensionCollectionSearch: ViewModifier {
    let enabled: Bool
    @Binding var query: String
    let submit: () -> Void
    @ViewBuilder func body(content: Content) -> some View {
        if enabled { content.searchable(text: $query, prompt: "Search this catalogue").onSubmit(of: .search, submit) }
        else { content }
    }
}

struct ExtensionMediaScreen: View {
    let media: ExtensionMedia
    let entry: ExtensionLinkEntry
    @ObservedObject var wrapper: AddonViewModelWrapper
    var body: some View {
        DetailScreen(mediaId: media.id, mediaType: media.type == "series" ? "tv" : "movie",
            extensionJSON: AppleCatalogueDetail.shared.withExtensionSource(seedJSON: media.seedJSON, manifestUrl: entry.manifestURL.absoluteString), resolveCatalogue: true)
    }
}

/// Value-based routes keep the containing NavigationPath accurate for root controls.
struct ExtensionCatalogueDestination: View {
    let entry: ExtensionLinkEntry
    let catalogue: ExtensionCatalogue?
    let filter: ExtensionDiscoveryFilter
    private let seed: [ExtensionMedia]
    @StateObject private var wrapper = AddonViewModelWrapper()
    init(entry: ExtensionLinkEntry, catalogue: ExtensionCatalogue?, seedJSON: String, filter: ExtensionDiscoveryFilter) {
        self.entry = entry; self.catalogue = catalogue; self.filter = filter
        seed = ((try? ExtensionCatalogueResponse.decode(Data(seedJSON.utf8), manifestID: entry.manifestID, manifestURL: entry.manifestURL).metas) ?? []).map { value in
            var media = value; if media.type == nil { media.type = catalogue?.type }; return media
        }
    }
    var body: some View { ExtensionCatalogueScreen(entry: entry, wrapper: wrapper, catalogue: catalogue, seed: seed, filter: filter) }
}
