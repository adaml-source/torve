import SwiftUI
import CryptoKit
import shared

struct HomeHeroSnapshot {
    var item: MediaItem
    var backdrop: AppleArtworkBitmap?
    var logo: AppleArtworkBitmap?
    var ratings: [AppleRatingValue]
}

/// Each of the seven titles owns its presentation. Images and metadata can fill
/// independently; a missing field never replaces one that has already loaded.
@MainActor final class HomeHeroPresentation: ObservableObject {
    typealias Resolve = @MainActor (MediaItem, String) async -> MediaItem
    typealias LoadImage = @Sendable (URL) async -> AppleArtworkBitmap?
    @Published private(set) var revision = 0
    private var state = HomeHeroState<HomeHeroSnapshot>()
    private var generation = UUID()
    private var completed: [String: String] = [:]
    private let resolve: Resolve
    private let loadImage: LoadImage
    private let loadCachedImage: LoadImage
    private let cache: HomeHeroCache?
    #if DEBUG
    private let reviewInstance = UUID().uuidString
    #endif

    init(resolve: Resolve? = nil, loadImage: LoadImage? = nil,
         cache: HomeHeroCache? = .shared, loadCachedImage: LoadImage? = nil) {
        self.resolve = resolve ?? Self.resolveMetadata
        self.loadImage = loadImage ?? { try? await AppleArtworkCache.shared.image(for: $0) }
        self.cache = cache
        self.loadCachedImage = loadCachedImage ?? { await AppleArtworkCache.shared.cachedImage(for: $0) }
    }
    static var presentationScope: String {
        let preferences = ApplePreferencesStore.shared
        return [AppleViewModels.shared.nativeFeatures().owner(), preferences.state.appLanguage.code,
            ExtensionCardRatingsConfiguration.shared.revision, String(describing: preferences.cardStyle.ratingPrefs),
            String(ExtensionRuntimePolicy.shared.userMetadataOnly)].joined(separator: "\n")
    }
    static func signature(_ item: MediaItem) -> String {
        SHA256.hash(data: Data(AppleCatalogueDetail.shared.encode(item: item).utf8))
            .map { String(format: "%02x", $0) }.joined()
    }
    func value(_ item: MediaItem, scope: String) -> HomeHeroSnapshot? {
        guard state.scope == scope else { return nil }
        return state.value(id: item.appleShelfID)
    }
    func select(_ id: String?) { state.select(id); revision += 1 }
    func retryPreparation() { completed = [:] }
    #if DEBUG
    var reviewState: String {
        guard let id = state.selected else { return "none" }
        guard let value = state.value(id: id) else { return id + "|preparing" }
        return [id, value.backdrop == nil ? "no backdrop" : "backdrop", value.logo == nil ? "text" : "logo",
                value.ratings.map { $0.provider + ":" + $0.value }.joined(separator: ",")].joined(separator: "|")
    }
    #endif

    func prepare(_ items: [MediaItem], scope: String, language: String, selected: String?) async {
        #if DEBUG
        AppleHomeCarouselTrace.record("prepare", ["instance": reviewInstance, "scope": AppleHomeCarouselTrace.hash(scope),
            "previousScope": AppleHomeCarouselTrace.hash(state.scope), "ids": items.map(\.appleShelfID), "selected": selected ?? "",
            "retainedBackdrops": items.filter { state.value(id: $0.appleShelfID)?.backdrop != nil }.count])
        #endif
        let token = UUID(); generation = token
        if state.scope != scope { completed = [:] }
        state.configure(scope: scope, ids: items.map(\.appleShelfID), selected: selected)
        for item in items {
            state.seed(snapshot(item), id: item.appleShelfID)
            state.update(id: item.appleShelfID) { snapshot in
                snapshot.item = AppleCatalogueDetail.shared.heroPresentation(seed: item, matches: [snapshot.item])
            }
        }
        revision += 1
        #if DEBUG
        let restoreStarted = ProcessInfo.processInfo.systemUptime
        #endif
        let cacheVersion = await cache?.version() ?? 0
        let records = await cache?.records(scope: scope) ?? [:]
        guard current(token) else { return }
        for seed in items {
            guard let record = records[seed.appleShelfID], record.source == (seed.metadataSourceKey ?? ""),
                  let restored = AppleCatalogueDetail.shared.decodeCached(value: record.json),
                  restored.id == seed.id, restored.type == seed.type else { continue }
            state.update(id: seed.appleShelfID) { value in
                value.item = AppleCatalogueDetail.shared.heroPresentation(seed: restored, matches: [seed, value.item])
                let ratings = snapshot(restored).ratings
                value.ratings = AppleHeroBadges.merge(restored, seed, retaining: ratings + value.ratings)
            }
            if record.isFresh(), restored.logoUrl?.nonEmpty != nil, restored.overview?.nonEmpty != nil { completed[seed.appleShelfID] = Self.signature(seed) }
        }
        // Decode local files first. Slow refreshes and missing files must never
        // hold cached backdrops or logos behind a network task on relaunch.
        await withTaskGroup(of: Void.self) { group in
            for seed in items {
                let item = state.value(id: seed.appleShelfID)?.item ?? seed
                group.addTask { @MainActor in
                    await self.prepareAssets(item, fallback: seed, id: seed.appleShelfID, token: token, cachedOnly: true)
                }
            }
        }
        guard current(token) else { return }
        let work = items.filter { completed[$0.appleShelfID] != Self.signature($0) }
        #if DEBUG
        AppleHomeCarouselTrace.record("cacheRestore", ["instance": reviewInstance, "records": records.count,
            "backdrops": items.filter { state.value(id: $0.appleShelfID)?.backdrop != nil }.count,
            "logos": items.filter { state.value(id: $0.appleShelfID)?.logo != nil }.count,
            "metadataRefreshes": work.count, "milliseconds": (ProcessInfo.processInfo.systemUptime - restoreStarted) * 1000])
        #endif
        // The carousel is capped at seven titles. Start each independently so a
        // slow response cannot hold the later titles behind the same lane.
        await withTaskGroup(of: Void.self) { group in
            for seed in items {
                let retained = state.value(id: seed.appleShelfID)?.item ?? seed
                group.addTask { @MainActor [weak self] in
                    guard let self else { return }
                    await prepareAssets(retained, fallback: seed, id: seed.appleShelfID, token: token)
                }
            }
            for seed in work {
                group.addTask { @MainActor [weak self] in
                    guard let self else { return }
                    guard current(token) else { return }
                    let resolved = await resolve(seed, language)
                    guard current(token), resolved.id == seed.id, resolved.type == seed.type else { return }
                    let incoming = snapshot(resolved).ratings
                    state.update(id: seed.appleShelfID) { value in
                        value.item = AppleCatalogueDetail.shared.heroPresentation(seed: resolved, matches: [seed, value.item])
                        // A partial detail response must not erase a catalogue
                        // score or downgrade an IMDb score already obtained.
                        value.ratings = AppleHeroBadges.merge(resolved, seed, retaining: incoming + value.ratings)
                    }
                    completed[seed.appleShelfID] = Self.signature(seed)
                    revision += 1
                    if let cache {
                        await cache.store(scope: scope, ids: items.map(\.appleShelfID), id: seed.appleShelfID,
                            source: seed.metadataSourceKey ?? "", json: AppleCatalogueDetail.shared.encode(item: resolved), version: cacheVersion)
                    }
                    await prepareAssets(resolved, fallback: seed, id: seed.appleShelfID, token: token)
                }
            }
        }
        #if DEBUG
        AppleHomeCarouselTrace.record("prepareEnd", ["instance": reviewInstance, "cancelled": Task.isCancelled])
        #endif
    }
    private func current(_ token: UUID) -> Bool { !Task.isCancelled && generation == token }
    private func snapshot(_ item: MediaItem) -> HomeHeroSnapshot {
        let known = ExtensionCardRatings.selection(item, language: ApplePreferencesStore.shared.state.appLanguage.code)
        let value = item.hasAppleIMDbScore ? item : known
        return HomeHeroSnapshot(item: item, ratings: AppleHeroBadges.merge(value, item))
    }
    private func prepareAssets(_ item: MediaItem, fallback: MediaItem, id: String, token: UUID, cachedOnly: Bool = false) async {
        await withTaskGroup(of: Void.self) { group in
            group.addTask { @MainActor in
                guard self.current(token), self.state.value(id: id)?.backdrop == nil else { return }
                let primary = await self.backdrop(item, cachedOnly: cachedOnly)
                let bitmap: AppleArtworkBitmap?
                if let primary { bitmap = primary }
                else { bitmap = await self.backdrop(fallback, cachedOnly: cachedOnly) }
                guard self.current(token), let bitmap, self.state.value(id: id)?.backdrop == nil else { return }
                self.state.update(id: id) { $0.backdrop = bitmap }; self.revision += 1
                #if DEBUG
                AppleHomeCarouselTrace.record("backdrop", ["instance": self.reviewInstance, "id": id])
                #endif
            }
            group.addTask { @MainActor in
                guard self.current(token), self.state.value(id: id)?.logo == nil else { return }
                let primary = await self.logo(item, cachedOnly: cachedOnly)
                let bitmap: AppleArtworkBitmap?
                if let primary { bitmap = primary }
                else if fallback.logoUrl != item.logoUrl { bitmap = await self.logo(fallback, cachedOnly: cachedOnly) }
                else { bitmap = nil }
                guard self.current(token), let bitmap, self.state.value(id: id)?.logo == nil else { return }
                self.state.update(id: id) { $0.logo = bitmap }; self.revision += 1
            }
        }
    }
    private func backdrop(_ item: MediaItem, cachedOnly: Bool = false) async -> AppleArtworkBitmap? {
        // Portrait posters are never a temporary carousel background.
        for address in [item.titlelessBackdropUrl, item.backdropUrl].compactMap({ $0 }).filter({ $0 != item.posterUrl }) {
            guard !Task.isCancelled, let url = URL(string: address), AppleArtworkCache.permits(url) else { continue }
            if let bitmap = await (cachedOnly ? loadCachedImage(url) : loadImage(url)) { return bitmap }
        }
        return nil
    }
    private func logo(_ item: MediaItem, cachedOnly: Bool = false) async -> AppleArtworkBitmap? {
        if let address = item.logoUrl, let url = URL(string: address), AppleArtworkCache.permits(url),
           let bitmap = await (cachedOnly ? loadCachedImage(AppleClearLogo.url(url)) : loadImage(AppleClearLogo.url(url))),
           AppleClearLogo.accepts(bitmap.image) { return bitmap }
        for candidate in item.logoCandidates.prefix(2) {
            guard !Task.isCancelled, let url = URL(string: candidate.url), url.host == "api.torve.app",
                  url.path.hasPrefix("/apple-metadata/v1/images/"), AppleArtworkCache.permits(url),
                  let bitmap = await (cachedOnly ? loadCachedImage(AppleClearLogo.url(url)) : loadImage(AppleClearLogo.url(url))) else { continue }
            if await AppleLogoCandidateVerifier.accepts(bitmap, titles: candidate.titles,
                key: url.absoluteString + candidate.titles.joined(separator: "\n")) { return bitmap }
        }
        return nil
    }
    private static func resolveMetadata(_ seed: MediaItem, _ language: String) async -> MediaItem {
        let codec = AppleCatalogueDetail.shared
        let key = ExtensionCardRatings.key(seed, language: language)
        // This path honours the provider policy and preserves catalogue/playback
        // identity, including when a native lookup normalises a TMDB/IMDb alias.
        guard seed.catalogueNotice == nil,
              let json = try? await AppleViewModels.shared.nativeFeatures().catalogueDetail(
                seedJSON: codec.encode(item: seed), language: language) else { return seed }
        let resolved = codec.decode(value: json)
        if let key, !Task.isCancelled {
            PhoneDetailPreparation.shared.remember(resolved, for: seed, language: language, key: key)
        }
        return resolved
    }
}

/// A rating can arrive independently of the hero artwork. Keep caption space
/// fixed so the arriving logo or rating doesn't move the layout.
struct HomeHeroSlide: View {
    let seed: MediaItem
    let snapshot: HomeHeroSnapshot?
    @Environment(\.phoneTabActive) private var tabActive
    @StateObject private var scores = ExtensionCardRatings()
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    var height: CGFloat = 308
    var source: HomeSpotlight.Source? = nil
    @ScaledMetric(relativeTo: .title2) private var titleHeight: CGFloat = 64
    private var item: MediaItem { snapshot?.item ?? seed }

    var body: some View {
        let language = preferences.state.appLanguage.code
        let key = ExtensionCardRatings.key(item, language: language)
        let badges = AppleHeroBadges.merge(scores.value(for: key) ?? item, item, retaining: snapshot?.ratings ?? [])
        ZStack(alignment: .bottomLeading) {
            GeometryReader { geometry in
                if let bitmap = snapshot?.backdrop {
                    Image(decorative: bitmap.image, scale: 1).resizable().scaledToFill()
                        .frame(width: geometry.size.width, height: geometry.size.height).clipped()
                        .accessibilityIdentifier("media.hero.artwork")
                } else { Rectangle().fill(AppleAccessTheme.surface) }
            }.modifier(PhoneHeroArtwork())
            VStack(alignment: .leading, spacing: 8) {
                if let source {
                    AppleUIText(source.verified(year: item.year?.intValue, releaseDate: item.releaseDate,
                        today: String(Date().ISO8601Format().prefix(10))).rawValue)
                        .textCase(.uppercase).tracking(1.6)
                        .font(.caption.bold()).foregroundStyle(AppleAccessTheme.accent)
                        .accessibilityIdentifier("home.discovery.source")
                } else if !seed.genres.isEmpty {
                    Text(seed.genres.prefix(3).map { appleLocalizedString($0.name, language: ApplePreferencesStore.shared.state.appLanguage.code) }.joined(separator: " · "))
                        .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.accent).lineLimit(1)
                }
                Group {
                    if let logo = snapshot?.logo {
                        Image(decorative: logo.image, scale: 1).resizable().scaledToFit()
                            .frame(maxWidth: source == nil ? 180 : 224, alignment: .leading)
                            .frame(height: source == nil ? 54 : 92, alignment: .leading)
                            .accessibilityLabel(item.title).accessibilityIdentifier("media.title.artwork")
                    } else {
                        AppleMediaTitle(title: item.title, logoURL: item.logoUrl ?? seed.logoUrl,
                            maximumWidth: source == nil ? 180 : 224, mediaID: item.id,
                            mediaType: item.type == .series ? "tv" : "movie", compact: source == nil, catalogueItem: item)
                    }
                }.frame(height: max(source == nil ? 64 : 96, titleHeight), alignment: .bottomLeading)
                if let overview = item.overview?.nonEmpty ?? seed.overview?.nonEmpty {
                    AppleScrollingSynopsis(text: overview, lines: source == nil ? 2 : 3, font: .subheadline)
                        .frame(maxWidth: 560, alignment: .leading).accessibilityIdentifier("hero.synopsis")
                }
                HStack(spacing: 10) {
                    if let year = item.year { Text(String(year.int32Value)).font(AppleTypography.subheadline).foregroundStyle(AppleAccessTheme.muted) }
                    if !badges.isEmpty { AppleRatingRow(values: badges, compact: true) }
                    Spacer(minLength: 4)
                    Label("Details", systemImage: "info.circle")
                        .font(.subheadline.weight(.semibold)).padding(.horizontal, 14)
                        .frame(minHeight: source == nil ? 36 : 44).background(.white.opacity(0.16), in: Capsule())
                        .overlay(Capsule().stroke(.white.opacity(0.16))).layoutPriority(1)
                }.frame(minHeight: 28, alignment: .leading)
            }.padding(.horizontal, 18).padding(.bottom, 40)
                .shadow(color: .black.opacity(0.65), radius: 5, y: 1)
        }.frame(height: height).environment(\.colorScheme, .dark)
            .task(id: tabActive ? key : nil) {
                guard tabActive, preferences.cardStyle.ratingPrefs.enabledProviders.contains(RatingSource.imdb),
                      !item.hasAppleIMDbScore || ExtensionCardRatingsConfiguration.shared.hasRatingSource else { return }
                await scores.load(item, language: language)
            }
    }
}
