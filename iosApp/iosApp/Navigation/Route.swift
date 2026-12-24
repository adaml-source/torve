import Foundation
import shared

enum Route: Hashable {
    case home
    case playFromHome(id: String, type: String, seed: String?, season: Int32?, episode: Int32?)
    case catalog(mediaType: String)
    case catalogCollection(mediaType: String, category: CatalogCategory)
    case detail(mediaId: String, mediaType: String)
    case catalogueDetail(seedJSON: String)
    case extensionCatalogue(entry: ExtensionLinkEntry, catalogue: ExtensionCatalogue?, seedJSON: String, filter: ExtensionDiscoveryFilter)
    case episodeDetail(mediaId: String, season: Int32, episode: Int32, autoPlay: Bool = false, continuationToken: String? = nil)
    case yourShows
    case continueWatching(title: String, scope: ContinueWatchingScope)
    case libraryTools
    case libraryCollection(kind: String)
    case companion
    case connectionCenter
    case person(personId: Int32)
    case player(streamUrl: String, title: String, fallbackUrl: String = "", playbackToken: String? = nil)
    case search
    case seeAll(title: String, category: String, mediaType: String)
    case channels
    case channelsSettings
    case jellyfinLibrary
    case channelPlayer(channelUrl: String, channelName: String)
    case provider(providerId: Int32, providerName: String)
    case genreCatalog(mediaType: String, genreId: Int32, genreName: String)
    case settings
    case settingsGroup(SettingsGroup)
    case usenetSettings
    case pandaSetup
    case traktSettings
    case simklSettings
    case addonManager
    case integrations
    case automationConnections
    case streamGroups
    case homeLayout
    case ratingSettings
    case regexPatterns
    case mdbListSettings
    case cardStyleSettings
    case streamingServices
    case nowStreaming
    case webReplays
    case webReplaySettings
    case webReplay(id: String)
    case customSectionEditor
    case playbackSettings
    case diagnostics
    case privacyPolicy
    case backupSync
    case watchlist
    case downloads
    case downloadCatalogue
    case downloadedShowDetail(showTitle: String, mediaId: String? = nil, isMovie: Bool = false)
    case calendar
    case discover
    case moodMatcher
    case stats
    case profile
    case profileTab
    case setupWizard
    case login
    case account
    case devices
    case manageDevices
    case deviceLimitReached
    case legal
    case transferSend
    case transferReceive
    case transferDiagnostics
}

extension Route {
    @MainActor static func playFromHome(_ entry: ContinueWatchingEntry) -> Route {
        let item = entry.item
        AppleDetailSelection.retain(item)
        let seeded = ExtensionRuntimePolicy.shared.userMetadataOnly || AppleDetailNavigation.shared.catalogId(mediaId: item.id) == nil
        return .playFromHome(id: item.appleDetailID, type: item.type == .series ? "tv" : "movie",
            seed: seeded ? AppleCatalogueDetail.shared.encode(item: item) : nil,
            season: entry.season?.int32Value, episode: entry.episode?.int32Value)
    }

    @MainActor static func continuing(_ entry: ContinueWatchingEntry) -> Route {
        if let episode = AppleContinueWatching.shared.episode(entry: entry) { return .episode(episode) }
        return .media(entry.item)
    }
    static func collection(entry: ExtensionLinkEntry, catalogue: ExtensionCatalogue? = nil, seed: [ExtensionMedia] = [], filter: ExtensionDiscoveryFilter = ExtensionDiscoveryFilter()) -> Route {
        .extensionCatalogue(entry: entry, catalogue: catalogue,
            seedJSON: "{\"metas\":[" + seed.map(\.providerJSON).joined(separator: ",") + "]}", filter: filter)
    }
    static func extensionMedia(_ media: ExtensionMedia, entry: ExtensionLinkEntry) -> Route {
        .catalogueDetail(seedJSON: AppleCatalogueDetail.shared.withExtensionSource(seedJSON: media.seedJSON, manifestUrl: entry.manifestURL.absoluteString))
    }
    @MainActor static func resume(_ progress: WatchProgress) -> Route {
        AppleDetailSelection.retainCard(id: progress.mediaId, type: progress.mediaType == .series ? "tv" : "movie",
            title: progress.showTitle ?? progress.title, poster: progress.posterUrl, backdrop: progress.backdropUrl,
            placeholder: progress.isContentPlaceholder)
        if progress.mediaType == .series, let season = progress.seasonNumber, let episode = progress.episodeNumber {
            return .episodeDetail(mediaId: progress.mediaId, season: season.int32Value, episode: episode.int32Value)
        }
        return .detail(mediaId: progress.mediaId, mediaType: progress.mediaType == .series ? "tv" : "movie")
    }

    @MainActor static func media(_ item: MediaItem) -> Route {
        AppleDetailSelection.retain(item)
        if ExtensionRuntimePolicy.shared.userMetadataOnly || AppleDetailNavigation.shared.catalogId(mediaId: item.id) == nil {
            return .catalogueDetail(seedJSON: AppleCatalogueDetail.shared.encode(item: item))
        }
        return .detail(mediaId: item.appleDetailID, mediaType: item.type == .series ? "tv" : "movie")
    }

    @MainActor static func episode(_ value: WatchingEpisode) -> Route {
        AppleDetailSelection.retain(value.show)
        return .episodeDetail(mediaId: value.show.appleDetailID, season: value.season,
                       episode: value.episode.episodeNumber)
    }

    @MainActor static func browse(_ row: NativeBrowseRow) -> Route {
        AppleDetailSelection.retainCard(id: row.mediaId, type: row.mediaType, title: row.title,
            poster: row.artwork, backdrop: row.backdrop)
        if row.season > 0 && row.episode > 0 {
            return .episodeDetail(mediaId: row.mediaId, season: Int32(row.season), episode: Int32(row.episode))
        }
        return .detail(mediaId: row.mediaId, mediaType: row.mediaType)
    }

    @MainActor static func history(_ entry: WatchHistoryEntry) -> Route {
        AppleDetailSelection.retainCard(id: entry.mediaId, type: entry.mediaType,
            title: entry.showTitle ?? entry.title, poster: entry.posterUrl, backdrop: entry.backdropUrl,
            placeholder: entry.isContentPlaceholder)
        if let season = entry.seasonNumber, let episode = entry.episodeNumber, entry.mediaType != "movie" {
            return .episodeDetail(mediaId: entry.mediaId, season: season.int32Value, episode: episode.int32Value)
        }
        return .detail(mediaId: entry.mediaId, mediaType: entry.mediaType)
    }
}
