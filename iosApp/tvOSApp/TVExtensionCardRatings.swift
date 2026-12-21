import SwiftUI
import CryptoKit
import shared

/// TV observes the shared extension configuration without importing iPhone routers.
@MainActor final class ExtensionCardRatingsConfiguration: ObservableObject {
    static let shared = ExtensionCardRatingsConfiguration()
    @Published private(set) var revision = ""
    private(set) var hasStreamRatings = false
    private(set) var hasMetadataRatings = false
    var hasRatingSource: Bool {
        let state = ApplePreferencesStore.shared.state
        return hasStreamRatings || !state.omdbApiKey.isEmpty || state.traktConnected
    }
    private let vm = AppleViewModels.shared.resolve(name: "AddonViewModel") as! AddonViewModel
    private var collector: Closeable?
    private init() {
        collector = FlowCollectorHelper.shared.collect(flow: vm.state) { [weak self] value in
            Task { @MainActor in
                guard let self, let state = value as? AddonUiState else { return }
                let signature = state.addons.filter { $0.isEnabled }.sorted { $0.priority < $1.priority }
                    .map { "\($0.manifestUrl):\($0.manifest.version):\($0.priority)" }.joined(separator: "\n")
                let next = SHA256.hash(data: Data(signature.utf8)).map { String(format: "%02x", $0) }.joined()
                self.hasStreamRatings = state.addons.contains {
                    $0.isEnabled && (ExtensionStreamRatings.shared.supports(manifest: $0.manifest) || $0.manifest.id == "com.linvo.cinemeta")
                }
                self.hasMetadataRatings = state.addons.contains {
                    $0.isEnabled && $0.manifest.id == "tmdb-addon" && $0.manifest.resources.contains("meta")
                }
                if self.revision != next { self.revision = next }
            }
        }
    }
    deinit { collector?.close() }
}

@MainActor final class ExtensionCardRatings: ObservableObject {
    @Published private var item: MediaItem?
    private var loadedKey: String?
    static func key(_ item: MediaItem, language: String) -> String? {
        guard let source = item.metadataSourceKey ?? item.tmdbId.map({ "personal-tmdb:\($0)" }) ?? AppleIMDbEnrichment.title(item)?.key, !source.isEmpty else { return nil }
        let state = ApplePreferencesStore.shared.state
        return [AppleViewModels.shared.nativeFeatures().owner(), source,
            state.traktConnected ? "trakt" : "", state.omdbApiKey.isEmpty ? "" : "omdb",
            ExtensionCardRatingsConfiguration.shared.revision, language, item.type.name, item.id,
            item.imdbId ?? "", item.tmdbId?.stringValue ?? ""].joined(separator: "|")
    }
    func value(_ seed: MediaItem, language: String) -> MediaItem? {
        guard loadedKey == Self.key(seed, language: language) else { return nil }; return item
    }
    func load(_ seed: MediaItem, language: String) async {
        guard let key = Self.key(seed, language: language), loadedKey != key else { return }
        item = nil; loadedKey = nil
        do { try await Task.sleep(for: .milliseconds(180)) } catch { return }
        let result = await Self.resolve(seed, language: language)
        guard !Task.isCancelled, Self.key(seed, language: language) == key else { return }
        if let result {
            loadedKey = key
            item = result
        }
    }

    static func resolve(_ seed: MediaItem, language: String) async -> MediaItem? {
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        if let enriched = await AppleIMDbEnrichment.fill(seed) { return enriched }
        guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner(),
              ExtensionCardRatingsConfiguration.shared.hasRatingSource ||
                ExtensionCardRatingsConfiguration.shared.hasMetadataRatings || AppleIMDbEnrichment.title(seed) == nil,
              let json = try? await AppleViewModels.shared.nativeFeatures().catalogueRatings(
                  seedJSON: AppleCatalogueDetail.shared.encode(item: seed), language: language) else { return nil }
        let resolved = AppleCatalogueDetail.shared.decode(value: json)
        guard resolved.id == seed.id, resolved.type == seed.type, resolved.metadataSourceKey == seed.metadataSourceKey,
              !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return nil }
        if resolved.hasAppleIMDbScore { return resolved }
        guard AppleIMDbEnrichment.title(resolved) != AppleIMDbEnrichment.title(seed) else { return nil }
        return await AppleIMDbEnrichment.fill(resolved)
    }
}
