import SwiftUI
import shared
import Combine
import CryptoKit

@MainActor final class ExtensionCardRatingsConfiguration: ObservableObject {
    static let shared = ExtensionCardRatingsConfiguration()
    @Published private(set) var revision = ""
    private(set) var hasStreamRatings = false
    private(set) var hasMetadataRatings = false
    @Published private(set) var retry = 0
    var hasRatingSource: Bool {
        let state = ApplePreferencesStore.shared.state
        return hasStreamRatings || !state.omdbApiKey.isEmpty || state.traktConnected
    }
    private let wrapper = AddonViewModelWrapper()
    private var observer: AnyCancellable?
    private var recovery: AnyCancellable?
    private init() {
        recovery = NotificationCenter.default.publisher(for: AppleArtworkCache.retryNotification).sink { [weak self] _ in
            Task { @MainActor in
                await AppleIMDbBatch.shared.retryMissing()
                self?.retry += 1
            }
        }
        observer = wrapper.$state.sink { [weak self] state in
            guard let self else { return }
            let addons = state.addons.filter { $0.isEnabled }.sorted { $0.priority < $1.priority }
            let signature = addons.map { "\($0.manifestUrl):\($0.manifest.version):\($0.priority)" }.joined(separator: "\n")
            let next = SHA256.hash(data: Data(signature.utf8)).map { String(format: "%02x", $0) }.joined()
            self.hasStreamRatings = addons.contains {
                ExtensionStreamRatings.shared.supports(manifest: $0.manifest) || $0.manifest.id == "com.linvo.cinemeta"
            }
            self.hasMetadataRatings = addons.contains { $0.manifest.id == "tmdb-addon" && $0.manifest.resources.contains("meta") }
            if next != self.revision { self.revision = next }
        }
    }
}

@MainActor final class ExtensionCardRatings: ObservableObject {
    private static let changed = Notification.Name("TorveExtensionCardRatingsChanged")
    private static let cache = ExtensionRatingCache(directory: FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("TorveExtensionRatings-v3"))
    private static var displayedRatings: [String: (item: MediaItem, date: Date)] = [:]
    @Published private var item: MediaItem?
    private var loadedKey: String?
    private var requestedKey: String?
    private var observer: AnyCancellable?
    static func key(_ item: MediaItem, language: String) -> String? {
        let source: String
        if let key = item.metadataSourceKey, !key.isEmpty { source = key }
        else if let tmdbID = item.tmdbId { source = "personal-tmdb:\(tmdbID)" }
        else if let title = AppleIMDbEnrichment.title(item) { source = title.key }
        else { return nil }
        let state = ApplePreferencesStore.shared.state
        let revision = ExtensionCardRatingsConfiguration.shared.revision + (state.traktConnected ? ":trakt" : "") + (state.omdbApiKey.isEmpty ? "" : ":omdb")
        return ExtensionRatingCache.key(owner: AppleViewModels.shared.nativeFeatures().owner(), source: source + ":" + revision,
            language: language, type: item.type.name, id: item.id + "\n" + (item.imdbId ?? "") + "\n" + (item.tmdbId?.stringValue ?? ""))
    }
    static func selection(_ seed: MediaItem, language: String) -> MediaItem {
        guard let key = key(seed, language: language), let displayed = displayedRatings[key],
              Date().timeIntervalSince(displayed.date) < 300 else { return seed }
        let payload = displayed.item.ratings
        return AppleCatalogueDetail.shared.withSelectedRating(item: seed, rating: payload)
    }
    func value(_ seed: MediaItem, language: String) -> MediaItem? {
        value(for: Self.key(seed, language: language))
    }
    func value(for key: String?) -> MediaItem? {
        guard let key, loadedKey == key else { return nil }
        return item
    }
    func load(_ seed: MediaItem, language: String) async {
        guard ExtensionRuntimePolicy.shared.userMetadataOnly, let key = Self.key(seed, language: language) else { return }
        guard !seed.hasAppleIMDbScore || ExtensionCardRatingsConfiguration.shared.hasRatingSource else { return }
        if requestedKey != key {
            requestedKey = key
            if loadedKey != nil { item = nil; loadedKey = nil }
            observer = NotificationCenter.default.publisher(for: Self.changed)
                .filter { $0.object as? String == key }
                .sink { [weak self] note in
                    guard let self, let updated = note.userInfo?["item"] as? MediaItem else { return }
                    self.loadedKey = key
                    self.item = updated
                }
        }
        if let ready = Self.displayedRatings[key], Date().timeIntervalSince(ready.date) < 300 {
            if loadedKey != key { loadedKey = key; item = ready.item }
            return
        }
        // Start the local/cache-only path immediately. The actor coalesces
        // visible misses and drops cancelled requests before contacting providers.
        if AppleIMDbEnrichment.title(seed) == nil {
            do { try await Task.sleep(for: .milliseconds(180)) } catch { return }
        }
        for attempt in 0...1 {
            if attempt != 0 {
                // A failed batch used to strand its visible posters until the
                // user left the page. Retry once after the transport cooldown.
                do { try await Task.sleep(for: .seconds(17)) } catch { return }
            }
            guard !Task.isCancelled, requestedKey == key, Self.key(seed, language: language) == key else { return }
            if let value = await Self.resolvedRatings(seed, language: language) {
                guard !Task.isCancelled, requestedKey == key, Self.key(seed, language: language) == key else { return }
                loadedKey = key; item = value
                Self.remember(value, key: key)
                return
            }
            guard let title = AppleIMDbEnrichment.title(seed),
                  await AppleIMDbBatch.shared.shouldRetry(title) else { return }
        }
    }
    private static func remember(_ item: MediaItem, key: String) {
        displayedRatings[key] = (item, Date())
        if displayedRatings.count > 512 {
            for entry in displayedRatings.sorted(by: { $0.value.date < $1.value.date }).prefix(64) {
                displayedRatings[entry.key] = nil
            }
        }
    }
    static func resolvedRatings(_ seed: MediaItem, language: String) async -> MediaItem? {
        guard ExtensionRuntimePolicy.shared.userMetadataOnly, !Task.isCancelled,
              let key = key(seed, language: language) else { return nil }
        if let ready = displayedRatings[key], Date().timeIntervalSince(ready.date) < 300 { return ready.item }
        let publicID = AppleIMDbEnrichment.title(seed)
        // A connected account must not serialize a whole shelf behind full
        // per-title metadata requests. Personal providers can still fill gaps.
        if publicID != nil, !seed.hasAppleIMDbScore {
            let enriched = await AppleIMDbEnrichment.fill(seed)
            guard !Task.isCancelled, Self.key(seed, language: language) == key else { return nil }
            if let enriched { return enriched }
            let config = ExtensionCardRatingsConfiguration.shared
            if !config.hasRatingSource && !config.hasMetadataRatings { return nil }
        }
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        let seedJSON = AppleCatalogueDetail.shared.encode(item: seed), source = seed.metadataSourceKey
        let data = await Self.cache.value(key: key) { @MainActor in
            guard owner == AppleViewModels.shared.nativeFeatures().owner(),
                  let json = try? await AppleViewModels.shared.nativeFeatures().catalogueRatings(seedJSON: seedJSON, language: language),
                  owner == AppleViewModels.shared.nativeFeatures().owner() else { return nil }
            let resolved = AppleCatalogueDetail.shared.decode(value: json)
            guard resolved.metadataSourceKey == source, resolved.type == seed.type, resolved.id == seed.id else { return nil }
            if !resolved.hasAppleIMDbScore, AppleIMDbEnrichment.title(resolved) != publicID,
               let enriched = await AppleIMDbEnrichment.fill(resolved), owner == AppleViewModels.shared.nativeFeatures().owner() {
                return Self.record(enriched)
            }
            return Self.record(resolved)
        }
        guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner(),
              Self.key(seed, language: language) == key else { return nil }
        return data.map(Self.decode)
    }
    static func publish(_ item: MediaItem, language: String) async {
        guard ExtensionRuntimePolicy.shared.userMetadataOnly, !Task.isCancelled,
              let key = key(item, language: language) else { return }
        // Detail changes alone need to notify retained posters. Other posters
        // awaiting the same lookup receive the result from the batch directly.
        guard let data = record(item), Self.key(item, language: language) == key else { return }
        await cache.put(key: key, data: data)
        guard !Task.isCancelled, Self.key(item, language: language) == key else { return }
        let result = decode(data)
        remember(result, key: key)
        NotificationCenter.default.post(name: changed, object: key, userInfo: ["item": result])
    }
    private static func record(_ item: MediaItem) -> Data? {
        guard let imdb = item.ratings?.imdbScore?.doubleValue, imdb > 0, imdb <= 10,
              let raw = try? JSONSerialization.jsonObject(with: Data(AppleCatalogueDetail.shared.encode(item: item).utf8)) as? [String: Any],
              let ratings = raw["ratings"] as? [String: Any] else { return nil }
        // Persist no title, artwork, account information, provider URL or credentials.
        return try? JSONSerialization.data(withJSONObject: ["id": "ratings", "type": item.type.name, "title": "", "ratings": ratings])
    }
    private static func decode(_ data: Data) -> MediaItem {
        AppleCatalogueDetail.shared.decode(value: String(data: data, encoding: .utf8)!)
    }
}
