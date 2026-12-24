import SwiftUI
import shared

struct PosterCard: View {
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @StateObject private var localization = AppleMediaLocalization()
    @StateObject private var extensionRatings = ExtensionCardRatings()
    @ObservedObject private var ratingConfiguration = ExtensionCardRatingsConfiguration.shared
    @Environment(\.phoneTabActive) private var tabActive
    @State private var visible = false
    @ScaledMetric(relativeTo: .subheadline) private var titleHeight: CGFloat = 40
    let media: MediaItem?
    let title: String
    let posterUrl: String?
    let rating: Double?
    let releaseYear: Int?
    let watchedPercent: Double?
    let watchState: WatchState?
    let watchedPrefs: WatchedIndicatorPrefs?
    let fallbackArtwork: [String]
    let presetId: String?
    let preferSuppliedArtwork: Bool
    let useSuppliedRatings: Bool
    let useSuppliedYear: Bool
    private var style: CardStyle { preferences.style(presetID: presetId) }
    private var landscape: Bool { style.size.orientation == .landscape }
    private var mediaID: String? {
        if media?.id.hasPrefix("trakt-calendar:") == true { return media?.id }
        return media?.tmdbId.map { String($0.int32Value) } ?? media?.id
    }
    private var mediaType: String { media?.type == .series ? "tv" : "movie" }
    private var localized: MediaItem? { localization.value(id: mediaID, type: mediaType, language: preferences.state.appLanguage.code) }
    private var shownTitle: String { localized?.title.nonEmpty ?? title }
    // Keep the catalogue's artwork; enrichment supplies missing/failed images.
    private var artwork: String? {
        if preferSuppliedArtwork && preferences.state.appLanguage.code == "en" { return landscape ? media?.backdropUrl ?? posterUrl : posterUrl }
        return landscape ? localized?.backdropUrl ?? media?.backdropUrl ?? posterUrl : localized?.posterUrl ?? posterUrl
    }
    private func badgeValues(style: CardStyle, key: String?, landscape: Bool) -> [AppleRatingValue] {
        let presented: MediaItem?
        if useSuppliedRatings && media?.hasAppleIMDbScore == true { presented = media }
        else if let enriched = extensionRatings.value(for: key) { presented = enriched }
        else if let media, !media.hasAppleIMDbScore, let localized, localized.hasAppleIMDbScore {
            presented = AppleCatalogueDetail.shared.withSelectedItemRating(item: media, selection: localized)
        } else { presented = media?.ratings == nil ? localized ?? media : media }
        let values = presented.map { preferences.ratings($0, style: style) } ?? rating.map { [AppleRatingValue(provider: "TMDB", value: String(format: "%.1f", $0))] } ?? []
        return preferences.visibleRatings(values, landscape: landscape, style: style)
    }
    private func ratingRow(_ ratings: [AppleRatingValue]) -> some View {
        ViewThatFits(in: .horizontal) {
            AppleRatingRow(values: ratings, compact: true)
            AppleRatingRow(values: Array(ratings.prefix(1)), compact: true)
            Color.clear.frame(width: 0, height: 0)
        }
    }

    init(item: MediaItem, watchState: WatchState? = nil, watchedPrefs: WatchedIndicatorPrefs? = nil, presetId: String? = nil, preferSuppliedArtwork: Bool = false, useSuppliedRatings: Bool = false, useSuppliedYear: Bool = false) {
        self.preferSuppliedArtwork = preferSuppliedArtwork
        self.useSuppliedRatings = useSuppliedRatings
        self.useSuppliedYear = useSuppliedYear
        self.presetId = presetId
        self.media = item
        self.title = item.title
        self.posterUrl = item.posterUrl
        self.rating = item.rating?.doubleValue
        self.releaseYear = item.year?.intValue
        self.watchedPercent = nil
        self.watchState = watchState
        self.watchedPrefs = watchedPrefs
        self.fallbackArtwork = [item.posterUrl, item.backdropUrl].compactMap { $0 }
    }

    init(
        title: String,
        posterUrl: String?,
        rating: Double? = nil,
        releaseYear: Int? = nil,
        watchedPercent: Double? = nil,
        watchState: WatchState? = nil,
        watchedPrefs: WatchedIndicatorPrefs? = nil,
        fallbackArtwork: [String] = []
    ) {
        self.media = nil
        self.preferSuppliedArtwork = false
        self.useSuppliedRatings = false
        self.useSuppliedYear = false
        self.presetId = nil
        self.title = title
        self.posterUrl = posterUrl
        self.rating = rating
        self.releaseYear = releaseYear
        self.watchedPercent = watchedPercent
        self.watchState = watchState
        self.watchedPrefs = watchedPrefs
        self.fallbackArtwork = fallbackArtwork
    }

    var body: some View {
        let style = preferences.style(presetID: presetId)
        let landscape = style.size.orientation == .landscape
        let language = preferences.state.appLanguage.code
        let showIMDb = (!useSuppliedRatings || media?.hasAppleIMDbScore != true) && style.ratingPrefs.enabledProviders.contains(RatingSource.imdb)
            && style.ratingPrefs.maxRatingsOnCard > 0 && (!landscape || style.ratingPrefs.allowRatingsOnLandscapeCards)
        let lookup = media.flatMap { ExtensionCardRatings.key($0, language: language) }
        let ratingKey = showIMDb ? lookup : nil
        let ratings = badgeValues(style: style, key: ratingKey, landscape: landscape)
        VStack(alignment: .leading, spacing: 8) {
            Color.clear.aspectRatio(preferences.aspect(presetID: presetId), contentMode: .fit).overlay {
            GeometryReader { geometry in
            ZStack(alignment: .bottomLeading) {
                AppleMediaArtwork(candidates: [artwork, posterUrl].compactMap { $0 } + fallbackArtwork,
                    mediaID: mediaID, mediaType: mediaType, landscape: landscape, preferSuppliedArtwork: preferSuppliedArtwork)
                    .id("\(media?.id ?? title):\(landscape)")
                .frame(width: geometry.size.width, height: geometry.size.height).clipped()
                .clipShape(RoundedRectangle(cornerRadius: CGFloat(style.appearance.cornerRadiusDp)))
                // A scaled-to-fill backdrop can be wider than several posters.
                // Its clipped pixels must never intercept another card's tap.
                .allowsHitTesting(false)
                .accessibilityHidden(true)
                if style.appearance.showBottomGradient { LinearGradient(colors: [.clear, .black.opacity(0.65)], startPoint: .center, endPoint: .bottom) }
                VStack(alignment: .leading, spacing: 8) {
                    if style.appearance.titlePosition == .overlayBottom {
                        Text(shownTitle).font(SVFont.cardTitle).lineLimit(landscape ? 1 : 2)
                            .frame(minHeight: landscape ? titleHeight / 2 : titleHeight, alignment: .bottomLeading).foregroundStyle(.white)
                    }
                    if style.ratingPrefs.pillPosition == .inside && !ratings.isEmpty { ratingRow(ratings) }
                }.padding(10).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomLeading)
                if style.appearance.showTypeBadge, let media {
                    Image(systemName: media.type == .series ? "tv" : "film").font(.caption).padding(8).background(.black.opacity(0.6), in: Circle()).foregroundStyle(.white).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing).padding(8)
                }
                if style.appearance.showYear {
                    ApplePosterYearBadge(year: useSuppliedYear ? releaseYear : localized?.year?.intValue ?? releaseYear)
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
                }

                // Rich watched overlay (when WatchState + prefs are provided)
                if let ws = watchState {
                    WatchedOverlay(watchState: ws, prefs: watchedPrefs ?? style.watched, cornerRadius: CGFloat(style.appearance.cornerRadiusDp))
                        .clipShape(RoundedRectangle(cornerRadius: CGFloat(style.appearance.cornerRadiusDp)))
                }

                // Fallback simple progress bar (when only watchedPercent is set)
                if watchState == nil, let percent = watchedPercent, percent > 0, style.watched.progressBarForPartial {
                    GeometryReader { geo in
                        VStack {
                            Spacer()
                            Rectangle()
                                .fill(SVColor.amber)
                                .frame(width: geo.size.width * min(1, max(0, percent)), height: 3)
                        }
                    }
                    .cornerRadius(10)
                }
            }
            }.clipped().clipShape(RoundedRectangle(cornerRadius: CGFloat(style.appearance.cornerRadiusDp)))
            }
            .overlay(alignment: .bottomTrailing) {
                if let media { AppleOfflinePosterBadge(mediaID: media.id, type: media.type) }
            }
            .overlay { if style.appearance.showBorder { RoundedRectangle(cornerRadius: CGFloat(style.appearance.cornerRadiusDp)).stroke(AppleAccessTheme.muted.opacity(0.3), lineWidth: 1) } }
            .shadow(color: .black.opacity(0.18), radius: CGFloat(style.appearance.cardElevationDp))

            if style.appearance.titlePosition == .below { HStack(alignment: .top, spacing: 8) { Text(shownTitle)
                .font(SVFont.cardTitle)
                .foregroundColor(SVColor.onSurface)
                .lineLimit(landscape ? 1 : 2)
                .frame(minHeight: landscape ? titleHeight / 2 : titleHeight, alignment: .topLeading).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
                if landscape && style.ratingPrefs.pillPosition == .outside { ratingRow(ratings) }
            } }

            if !landscape && style.ratingPrefs.pillPosition == .outside && !ratings.isEmpty { ratingRow(ratings) }
            if style.appearance.showRuntime, let runtime = media?.runtime { AppleUIText("\(runtime) min").font(.caption).foregroundStyle(.secondary) }
            if style.appearance.showGenreTags, let media { Text(media.genres.prefix(2).map { $0.name }.joined(separator: " · ")).font(.caption).foregroundStyle(.secondary).lineLimit(1) }
        }
        .contentShape(.interaction, Rectangle())
        .contentShape(.accessibility, Rectangle())
        .onGeometryChange(for: Bool.self) { proxy in
            let frame = proxy.frame(in: .global)
            let intersection = frame.intersection(UIScreen.main.bounds)
            return !intersection.isEmpty && intersection.width >= frame.width * 0.4 && intersection.height >= frame.height * 0.4
        } action: { visible = $0 }
        .task(id: tabActive && visible ? lookup : nil) {
            guard tabActive, visible, let media, let lookup else { return }
            await PhoneDetailPreparation.shared.prepare(media, key: lookup, language: language)
        }
        .task(id: tabActive ? AppleMediaLocalization.key(mediaID, mediaType, language) : nil) {
            guard tabActive, !preferSuppliedArtwork || language != "en" || posterUrl?.isEmpty != false else { return }
            await localization.load(id: mediaID, type: mediaType, language: language)
        }
        .task(id: tabActive ? ratingKey.map { $0 + ":\(ratingConfiguration.retry):\(media?.hasAppleIMDbScore == true)" } : nil) {
            guard tabActive, ratingKey != nil, let media, !media.hasAppleIMDbScore || ratingConfiguration.hasRatingSource else { return }
            await extensionRatings.load(media, language: language)
        }
        .onReceive(NotificationCenter.default.publisher(for: AppleArtworkCache.retryNotification)) { _ in
            guard tabActive, !ExtensionRuntimePolicy.shared.userMetadataOnly else { return }
            Task { await localization.load(id: mediaID, type: mediaType, language: preferences.state.appLanguage.code) }
        }
    }
}

/// Only settled, on-screen cards may start work. A tap never queues behind this
/// limit. The Kotlin metadata repository joins a lookup already in progress.
@MainActor final class PhoneDetailPreparation {
    static let shared = PhoneDetailPreparation()
    typealias Resolve = @MainActor (MediaItem, String) async -> MediaItem?
    private struct Job: Sendable {
        let id = UUID()
        let key: String
    }
    private var waiting: [(job: Job, resume: CheckedContinuation<Bool, Never>)] = []
    private var active = Set<String>()
    private var ready: [String: (item: MediaItem, expires: Date)] = [:]
    private let resolve: Resolve

    init(resolve: Resolve? = nil) {
        self.resolve = resolve ?? { seed, language in
            let codec = AppleCatalogueDetail.shared
            guard let json = try? await AppleViewModels.shared.nativeFeatures().catalogueDetail(
                seedJSON: codec.encode(item: seed), language: language) else { return nil }
            return codec.decodeCached(value: json)
        }
    }

    private func available(_ seed: MediaItem, language: String, key: String) -> Bool {
        ExtensionRuntimePolicy.shared.userMetadataOnly && !seed.id.isEmpty &&
        !seed.isContentPlaceholder && !seed.isStubDetail && seed.catalogueNotice == nil &&
        language == ApplePreferencesStore.shared.state.appLanguage.code &&
        ExtensionCardRatings.key(seed, language: language) == key
    }

    func selection(_ seed: MediaItem, language: String) -> MediaItem {
        let scored = ExtensionCardRatings.selection(seed, language: language)
        guard let key = ExtensionCardRatings.key(seed, language: language),
              let hit = ready[key], hit.expires > Date(), available(seed, language: language, key: key) else { return scored }
        let codec = AppleCatalogueDetail.shared
        let detail = codec.heroPresentation(seed: hit.item, matches: [seed])
        return codec.withSelectedItemRating(item: detail, selection: scored)
    }

    func remember(_ item: MediaItem, for seed: MediaItem, language: String, key: String) {
        guard available(seed, language: language, key: key), item.id == seed.id, item.type == seed.type,
              !item.isContentPlaceholder, !item.isStubDetail, item.catalogueNotice == nil,
              seed.imdbId == nil || item.imdbId == nil || item.imdbId == seed.imdbId,
              seed.tmdbId == nil || item.tmdbId == nil || item.tmdbId == seed.tmdbId else { return }
        if ready.count >= 24, let oldest = ready.min(by: { $0.value.expires < $1.value.expires }) {
            ready.removeValue(forKey: oldest.key)
        }
        ready[key] = (item, Date().addingTimeInterval(180))
    }

    func prepare(_ seed: MediaItem, key: String, language: String) async {
        guard !ProcessInfo.processInfo.isLowPowerModeEnabled, available(seed, language: language, key: key) else { return }
        do { try await Task.sleep(for: .milliseconds(300)) } catch { return }
        guard !Task.isCancelled, available(seed, language: language, key: key) else { return }
        if let hit = ready[key], hit.expires > Date() {
            await warm(hit.item)
            return
        }
        guard !active.contains(key) else { return }
        let job = Job(key: key)
        let granted = await withTaskCancellationHandler {
            await withCheckedContinuation { (continuation: CheckedContinuation<Bool, Never>) in
                if waiting.count == 12 { waiting.removeFirst().resume.resume(returning: false) }
                waiting.append((job, continuation))
                drain()
            }
        } onCancel: {
            Task { @MainActor in
                if let index = self.waiting.firstIndex(where: { $0.job.id == job.id }) {
                    self.waiting.remove(at: index).resume.resume(returning: false)
                }
            }
        }
        guard granted else { return }
        defer { active.remove(key); drain() }
        guard !Task.isCancelled, available(seed, language: language, key: key) else { return }
        await warm(seed)
        guard !Task.isCancelled, let detail = await resolve(seed, language), !Task.isCancelled else { return }
        remember(detail, for: seed, language: language, key: key)
        if let hit = ready[key] { await warm(hit.item) }
    }

    private func drain() {
        while active.count < 2, !waiting.isEmpty {
            let (job, continuation) = waiting.removeFirst()
            let fresh = ready[job.key].map { $0.expires > Date() } ?? false
            continuation.resume(returning: !fresh && active.insert(job.key).inserted)
        }
    }

    private func warm(_ item: MediaItem) async {
        var images: [AppleArtworkRequest] = []
        if let logo = AppleArtworkCache.publicImage(item.logoUrl) {
            images.append(.init(url: AppleClearLogo.url(logo)))
        }
        if let url = AppleArtworkCache.publicImage(item.titlelessBackdropUrl ?? item.backdropUrl ?? item.posterUrl) {
            images.append(.init(url: url))
        }
        for person in item.cast.prefix(4) {
            if let url = AppleArtworkCache.publicImage(person.profileUrl) {
                images.append(.init(url: url, maxPixelSize: 192))
            }
        }
        await AppleArtworkCache.shared.enqueue(images)
    }
}
