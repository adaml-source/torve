import Foundation
import shared

/// Only selections from this account and language can seed a detail destination.
@MainActor enum AppleDetailSelection {
    private struct Entry { let item: MediaItem; let expires: Date }
    private static var values: [String: Entry] = [:]
    private static var scope = ""
    static func retainCard(id: String, type: String, title: String, poster: String?, backdrop: String?, placeholder: Bool = false) {
        var row: [String: Any] = ["id": id, "type": type == "movie" ? "MOVIE" : "SERIES", "title": title,
            "isContentPlaceholder": placeholder]
        if let poster { row["posterUrl"] = poster }
        if let backdrop { row["backdropUrl"] = backdrop }
        if let data = try? JSONSerialization.data(withJSONObject: row), let json = String(data: data, encoding: .utf8) {
            retain(AppleCatalogueDetail.shared.decode(value: json))
        }
    }
    private static func key(_ id: String, _ type: String) -> String {
        let current = AppleViewModels.shared.nativeFeatures().owner() + ":" + ApplePreferencesStore.shared.state.appLanguage.code
        if current != scope { values.removeAll(); scope = current }
        return AppleMediaLocalization.key(id, type, ApplePreferencesStore.shared.state.appLanguage.code)
    }
    static func retain(_ item: MediaItem) {
        let type = item.type == .series ? "tv" : "movie"
        values[key(item.appleDetailID, type)] = Entry(item: item, expires: Date().addingTimeInterval(300))
        while values.count > 32, let oldest = values.min(by: { $0.value.expires < $1.value.expires })?.key { values.removeValue(forKey: oldest) }
        #if DEBUG
        AppleScrollPerformanceMetrics.event("detail.tap", id: item.appleDetailID)
        #endif
    }
    static func item(id: String, type: String) -> MediaItem? {
        let cacheKey = key(id, type)
        let selected = values[cacheKey].flatMap { $0.expires > Date() ? $0.item : nil }
        // The card's localized overlay is already prepared. Use that exact
        // language selection instead of going back to the original shelf text.
        if let item = AppleMediaLocalization.cachedPresentation(id: id, type: type,
            language: ApplePreferencesStore.shared.state.appLanguage.code) {
            return AppleCatalogueDetail.shared.withSelectedItemRating(item: item, selection: selected)
        }
        return selected
    }
}

extension MediaItem {
    /// Calendar entries keep an episode/date key for list identity. Details
    /// must use the parent show's catalog identity, just as Android does.
    var appleDetailID: String {
        AppleDetailNavigation.shared.mediaId(item: self)
    }
}
