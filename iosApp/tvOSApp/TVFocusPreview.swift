import SwiftUI
import shared

enum TVFocusPreviewSelection {
    static func selectedID(ids: [String], prefix: String, focus: String?) -> String? {
        guard let focus else { return nil }
        return ids.first { prefix + "_" + $0 == focus }
    }
}

enum TVFocusPreviewSize: String, CaseIterable {
    case compact, standard, large, extraLarge
    var title: String {
        switch self { case .compact: "Compact"; case .standard: "Standard"; case .large: "Large"; case .extraLarge: "Extra large" }
    }
    var height: CGFloat {
        switch self { case .compact: 260; case .standard: 310; case .large: 380; case .extraLarge: 450 }
    }
}

/// The global override never changes the saved individual choices. Like the TV
/// poster-count controls, these layout preferences belong to this profile/device.
@MainActor final class TVFocusPreviewStore: ObservableObject {
    static let shared = TVFocusPreviewStore()
    private let defaults: UserDefaults
    private let ownerProvider: () -> String
    @Published private var loadedOwner = ""
    @Published private var values: [String: Bool] = [:]
    @Published private var loadedSize = TVFocusPreviewSize.standard

    init(defaults: UserDefaults = .standard, owner: @escaping () -> String = { AppleViewModels.shared.nativeFeatures().owner() }) {
        self.defaults = defaults; self.ownerProvider = owner
    }
    private func storageKey(_ owner: String) -> String { "Torve.TVFocusPreview.v1." + owner }
    private var current: [String: Bool] {
        loadedOwner == ownerProvider() ? values : defaults.dictionary(forKey: storageKey(ownerProvider())) as? [String: Bool] ?? [:]
    }
    var trailers: Bool { individual("trailers") }
    var sound: Bool { individual("sound") }
    var delay: Double {
        for value in [0.0, 1.0, 2.5, 5.0, 8.0, 10.0] where individual("delay.\(value)") { return value }
        return 2.5
    }
    func setDelay(_ raw: String) {
        guard let delay = Double(raw), [0.0, 1.0, 2.5, 5.0, 8.0, 10.0].contains(delay) else { return }
        activate()
        var next = values
        for value in [0.0, 1.0, 2.5, 5.0, 8.0, 10.0] { next["delay.\(value)"] = value == delay }
        values = next
        defaults.set(next, forKey: storageKey(loadedOwner))
    }
    var global: Bool { current["global"] ?? false }
    var homeSummary: String {
        enabled("page:home", defaultValue: true) ? "Home previews use your row settings." : "Home previews are off."
    }
    var size: TVFocusPreviewSize {
        loadedOwner == ownerProvider() ? loadedSize : TVFocusPreviewSize(rawValue: defaults.string(forKey: sizeKey(ownerProvider())) ?? "") ?? .standard
    }
    private func sizeKey(_ owner: String) -> String { "Torve.TVFocusPreview.Size.v1." + owner }
    func setSize(_ value: String) {
        guard let choice = TVFocusPreviewSize(rawValue: value) else { return }
        activate(); loadedSize = choice; defaults.set(choice.rawValue, forKey: sizeKey(loadedOwner))
    }
    func activate() {
        let owner = ownerProvider()
        guard loadedOwner != owner else { return }
        values = defaults.dictionary(forKey: storageKey(owner)) as? [String: Bool] ?? [:]
        loadedSize = TVFocusPreviewSize(rawValue: defaults.string(forKey: sizeKey(owner)) ?? "") ?? .standard
        loadedOwner = owner
    }
    func individual(_ key: String, defaultValue: Bool = false) -> Bool { current[key] ?? defaultValue }
    func enabled(_ key: String, defaultValue: Bool = false) -> Bool {
        #if DEBUG
        if ProcessInfo.processInfo.arguments.contains("--torve-standard-browse-review") { return false }
        if ProcessInfo.processInfo.arguments.contains("--torve-preview-browse-review") { return true }
        #endif
        return global || individual(key, defaultValue: defaultValue)
    }
    func set(_ key: String, _ value: Bool) {
        activate(); values[key] = value
        defaults.set(values, forKey: storageKey(loadedOwner))
    }
    static func rowDefault(section: String, presetID: String?) -> Bool {
        !["UP_NEXT", "CONTINUE_WATCHING", "UPCOMING_SCHEDULE"].contains(section) &&
        ApplePreferencesStore.shared.style(presetID: presetID).size.orientation == .portrait
    }
}

struct TVFocusPreviewToggle: View {
    let title: String
    let key: String
    var defaultValue = false
    @ObservedObject private var preview = TVFocusPreviewStore.shared
    var body: some View {
        if !preview.global {
            Toggle(title, isOn: Binding(get: { preview.individual(key, defaultValue: defaultValue) }, set: { preview.set(key, $0) }))
                .accessibilityIdentifier("focusPreview." + key)
        }
    }
}

/// Library records can lack text or ratings. Warm either missing field as posters
/// become visible; focus always renders immediately from the snapshot.
@MainActor final class TVFocusPreviewMetadata: ObservableObject {
    static let shared = TVFocusPreviewMetadata()
    @Published private var items: [String: MediaItem] = [:]
    private var requested: Set<String> = []
    private var detailed: Set<String> = []
    private var owner = ""
    private var activeRequests = 0
    func key(_ row: TVRow) -> String {
        AppleViewModels.shared.nativeFeatures().owner() + "|" + ExtensionCardRatingsConfiguration.shared.revision + "|" +
            ApplePreferencesStore.shared.state.appLanguage.code + "|" + row.mediaType + ":" + row.targetId
    }
    func item(_ row: TVRow) -> MediaItem? {
        #if DEBUG && targetEnvironment(simulator)
        if let sample = SimulatorViewingHistory.metadata, sample.id == row.targetId { return sample }
        #endif
        return items[key(row)]
    }
    func warm(_ row: TVRow, force: Bool = false) async {
        let currentOwner = AppleViewModels.shared.nativeFeatures().owner()
        if owner != currentOwner { owner = currentOwner; items = [:]; requested = []; detailed = [] }
        let key = key(row)
        if force, items[key] != nil, !detailed.contains(key) { requested.remove(key) }
        guard (force || row.logo?.nonEmpty == nil || (row.overview ?? "").isEmpty || !row.ratings.contains(where: { $0.provider == "IMDB" })),
              row.status != "jellyfin", ["movie", "tv"].contains(row.mediaType), requested.insert(key).inserted else { return }
        let series = row.mediaType == "tv"
        let title = AppleIMDbBatch.Title(series: series, imdb: nil, tmdb: nil, id: row.targetId)
        let needsDetails = force || (row.overview ?? "").isEmpty || title == nil || row.logo?.nonEmpty == nil
        var detail: MediaItem?
        if needsDetails {
            detail = await fetchDetails(row, owner: currentOwner)
        }
        if !row.ratings.contains(where: { $0.provider == "IMDB" }),
           ApplePreferencesStore.shared.state.ratingPrefs.enabledProviders.contains(RatingSource.imdb) {
            // TVRow has already projected away the MediaItem. Only reconstruct
            // a public identity when the row has an explicit, validated ID.
            var seed = detail
            if seed == nil, let title {
                let id = title.imdb ?? "tmdb:\(title.tmdb ?? 0)"
                let json = """
                {"id":"\(id)","type":"\(series ? "SERIES" : "MOVIE")","title":""}
                """
                seed = AppleCatalogueDetail.shared.decodeCached(value: json)
            }
            if let seed, let enriched = await AppleIMDbEnrichment.fill(seed) { detail = enriched }
            if !needsDetails, detail == nil, !Task.isCancelled,
               ExtensionCardRatingsConfiguration.shared.hasRatingSource || ExtensionCardRatingsConfiguration.shared.hasMetadataRatings {
                detail = await fetchDetails(row, owner: currentOwner)
            }
        }
        guard !Task.isCancelled, self.key(row) == key else { requested.remove(key); return }
        if let detail {
            if items.count >= 128 { items = [:]; requested = [key]; detailed = [] }
            if needsDetails { detailed.insert(key) }
            items[key] = detail
        } else { requested.remove(key) }
    }

    private func fetchDetails(_ row: TVRow, owner currentOwner: String) async -> MediaItem? {
        while activeRequests >= 3 {
            do { try await Task.sleep(for: .milliseconds(50)) } catch { return nil }
        }
        guard !Task.isCancelled, currentOwner == AppleViewModels.shared.nativeFeatures().owner() else { return nil }
        activeRequests += 1
        defer { activeRequests -= 1 }
        let language = ApplePreferencesStore.shared.state.appLanguage.code
        return try? await AppleViewModels.shared.nativeFeatures().extensionMetadata(mediaId: row.targetId, type: row.mediaType, language: language)
    }
}

struct TVFocusPreviewSettings: View {
    @ObservedObject private var preview = TVFocusPreviewStore.shared
    var body: some View {
        TVSettingsGroup("Focus Preview") {
            Toggle("Use on all pages", isOn: Binding(get: { preview.global }, set: { preview.set("global", $0) }))
                .accessibilityIdentifier("focusPreview.global")
            AppleUIText(preview.global
                 ? "On for every movie and TV poster row. Individual controls are hidden; your choices are kept."
                 : preview.homeSummary)
                .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
            TVChoicePicker(title: "Focus preview size", identifier: "focusPreview.size",
                selection: Binding(get: { preview.size.rawValue }, set: { preview.setSize($0) }),
                options: TVFocusPreviewSize.allCases.map { TVChoiceOption(id: $0.rawValue, label: $0.title) }, settingsRow: true)
            Toggle("Preview trailers", isOn: Binding(get: { preview.trailers }, set: { preview.set("trailers", $0) }))
                .accessibilityIdentifier("focusPreview.trailers")
            if preview.trailers {
                Toggle("Trailer sound", isOn: Binding(get: { preview.sound }, set: { preview.set("sound", $0) }))
                    .accessibilityIdentifier("focusPreview.sound")
                TVChoicePicker(title: "Trailer delay", identifier: "focusPreview.delay",
                    selection: Binding(get: { String(preview.delay) }, set: { preview.setDelay($0) }),
                    options: [0.0, 1.0, 2.5, 5.0, 8.0, 10.0].map { TVChoiceOption(id: String($0), label: $0 == 0 ? "Immediately" : $0.formatted() + " s") }, settingsRow: true)
                Text("Trailers from Plex, Jellyfin and Emby play on the focused card. Press Play/Pause to expand. Press Back to return.")
                    .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
            }
            if !preview.global {
                ForEach([("home", "Home"), ("movies", "Movies"), ("shows", "TV shows"), ("library", "Library"), ("search", "Search"), ("jellyfin", "Media servers"), ("seeAll", "See All"), ("related", "Related titles"), ("people", "Filmographies")], id: \.0) { key, title in
                    TVFocusPreviewToggle(title: title, key: "page:" + key, defaultValue: key == "home")
                }
            }
            Text("Layout choices save for this profile on this Apple TV.")
                .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
        }.task(id: AppleViewModels.shared.nativeFeatures().owner()) { preview.activate() }
    }
}

/// Rows share the current remote focus; unfocused rows never expand a poster.
/// Uses the existing snapshot and artwork cache without blocking navigation.
struct TVFocusPreviewRows: View {
    let rows: [TVRow]
    var prefix = "grid"
    var columns = 6
    var focus: FocusState<String?>.Binding? = nil
    var appeared: ((TVRow) -> Void)? = nil
    var verticalMove: ((String, MoveCommandDirection) -> Void)? = nil
    var availability: ((TVRow) -> MediaItem?)? = nil
    var sectionTitle: LocalizedStringKey? = nil
    var scrollIDPrefix: String? = nil
    let select: (TVRow) -> Void
    @FocusState private var localFocus: String?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    var body: some View {
        let binding = focus ?? $localFocus
        ScrollViewReader { scroll in
            LazyVStack(alignment: .leading, spacing: ApplePreferencesStore.shared.railSpacing) {
                ForEach(0..<((rows.count + columns - 1) / columns), id: \.self) { index in
                    VStack(alignment: .leading, spacing: 8) {
                        if index == 0, let sectionTitle {
                            Text(sectionTitle).font(AppleTypography.title3).accessibilityAddTraits(.isHeader)
                                .accessibilityIdentifier("search.section.\(scrollIDPrefix ?? prefix)")
                        }
                        TVSpotlightRail(rows: Array(rows.dropFirst(index * columns).prefix(columns)), prefix: prefix, focus: binding, appeared: appeared, verticalMove: verticalMove, availability: availability, select: select)
                    }.id(rowID(index)).focusSection()
                }
            }.onChange(of: binding.wrappedValue) { _, id in
                guard let index = rows.firstIndex(where: { id == prefix + "_" + $0.id }) else { return }
                withAnimation(reduceMotion ? nil : .easeOut(duration: 0.18)) {
                    scroll.scrollTo(rowID(index / columns), anchor: .top)
                }
            }
        }
    }
    private func rowID(_ index: Int) -> String { "focusPreview.\(scrollIDPrefix ?? prefix).\(index)" }
}

extension TVRow {
    @MainActor static func preview(item: MediaItem) -> TVRow {
        TVRow(id: item.appleGridID, title: item.title, subtitle: item.year.map { String($0.intValue) } ?? "", artwork: item.posterUrl,
              mediaType: item.type == .series ? "tv" : "movie", season: 0, episode: 0, progress: 0,
              targetId: AppleDetailNavigation.shared.mediaId(item: item), backdrop: item.backdropUrl, logo: item.logoUrl,
              overview: item.overview, ratings: ApplePreferencesStore.shared.ratings(item).map { TVRating(provider: $0.provider, value: $0.value) },
              watched: false, favorite: false, programmes: [], status: "", year: item.year?.intValue)
    }
}

struct TVJellyfinFocusPreview: View {
    let items: [JellyfinBrowseItem]
    let viewModel: JellyfinBrowserViewModel
    var focus: FocusState<String?>.Binding
    let select: (JellyfinBrowseItem) -> Void
    @State private var details: [String: MediaItem] = [:]
    @State private var posters: [String: String] = [:]
    @State private var requested: Set<String> = []
    private var rows: [TVRow] {
        items.map { item in
            let detail = details[item.id]
            return TVRow(id: item.id, title: item.displayTitle, subtitle: item.displaySubtitle ?? "",
                artwork: posters[item.id] ?? item.fallbackPosterUrl ?? detail?.posterUrl,
                mediaType: item.type.lowercased() == "movie" ? "movie" : "tv", season: 0, episode: 0, progress: 0,
                targetId: item.id, backdrop: detail?.backdropUrl, logo: detail?.logoUrl, overview: detail?.overview,
                ratings: detail.map { ApplePreferencesStore.shared.ratings($0).map { TVRating(provider: $0.provider, value: $0.value) } } ?? [],
                watched: false, favorite: false, programmes: [], status: "jellyfin", year: item.productionYear?.intValue)
        }
    }
    var body: some View {
        TVFocusPreviewRows(rows: rows, prefix: "jellyfin", focus: focus, appeared: { row in
            guard requested.insert(row.id).inserted, let item = items.first(where: { $0.id == row.id }) else { return }
            let owner = AppleViewModels.shared.nativeFeatures().owner()
            Task {
                let poster = try? await viewModel.buildImageUrl(itemId: item.isEpisode ? item.seriesId ?? item.id : item.id)
                let detail = try? await viewModel.mediaDetails(item: item)
                guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                posters[item.id] = poster; details[item.id] = detail
            }
        }, availability: { details[$0.id] }) { row in if let item = items.first(where: { $0.id == row.id }) { select(item) } }
    }
}
