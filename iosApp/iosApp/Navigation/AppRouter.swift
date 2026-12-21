import SwiftUI
import shared

@MainActor
@Observable
final class AppRouter {
    var homePath = NavigationPath()
    var moviesPath = NavigationPath()
    var tvShowsPath = NavigationPath()
    var channelsPath = NavigationPath()
    var calendarPath = NavigationPath()
    var searchPath = NavigationPath()
    var watchlistPath = NavigationPath()
    var settingsPath = NavigationPath()

    var selectedTab: AppTab = .home
    var incomingSearch: String?
    var incomingExtensionURL: String?

    func resetForSignOut() {
        homePath = NavigationPath()
        moviesPath = NavigationPath()
        tvShowsPath = NavigationPath()
        channelsPath = NavigationPath()
        calendarPath = NavigationPath()
        searchPath = NavigationPath()
        watchlistPath = NavigationPath()
        settingsPath = NavigationPath()
        incomingSearch = nil
        incomingExtensionURL = nil
        selectedTab = .home
        homePath.append(Route.login)
    }

    func navigate(to route: Route) {
        if presentPlayback(route) { return }
        switch selectedTab {
        case .home: homePath.append(route)
        case .movies: moviesPath.append(route)
        case .tvShows: tvShowsPath.append(route)
        case .channels: channelsPath.append(route)
        case .calendar: calendarPath.append(route)
        case .search: searchPath.append(route)
        case .watchlist: watchlistPath.append(route)
        case .settings: settingsPath.append(route)
        }
    }

    @MainActor func playOffline(_ playback: DownloadCatalogueViewModelWrapper.OfflinePlayback) {
        _ = presentPlayback(.player(streamUrl: playback.file.url.absoluteString, title: playback.title, playbackToken: playback.token), file: playback.file)
    }

    private func presentPlayback(_ route: Route, file: OfflineFile? = nil) -> Bool {
        guard AppleFeatureAccess.allowed else { return false }
        switch route {
        case .player(let url, let title, let fallback, let token):
            iOSPlaybackSession.shared.present(url: url, title: title, fallback: fallback, token: token, offlineFile: file, onNext: { [weak self] identity in
                guard let season = identity.season, let episode = identity.episode else { return }
                self?.replaceCurrent(with: .episodeDetail(mediaId: identity.mediaId, season: season.int32Value, episode: episode.int32Value, autoPlay: true, continuationToken: identity.continuationToken))
            })
        case .channelPlayer(let url, let title):
            iOSPlaybackSession.shared.present(url: url, title: title, isLive: true)
        default: return false
        }
        return true
    }

    func back() {
        switch selectedTab {
        case .home: if !homePath.isEmpty { homePath.removeLast() }
        case .movies: if !moviesPath.isEmpty { moviesPath.removeLast() }
        case .tvShows: if !tvShowsPath.isEmpty { tvShowsPath.removeLast() }
        case .channels: if !channelsPath.isEmpty { channelsPath.removeLast() }
        case .calendar: if !calendarPath.isEmpty { calendarPath.removeLast() }
        case .search: if !searchPath.isEmpty { searchPath.removeLast() }
        case .watchlist: if !watchlistPath.isEmpty { watchlistPath.removeLast() }
        case .settings: if !settingsPath.isEmpty { settingsPath.removeLast() }
        }
    }

    func popToRoot() {
        switch selectedTab {
        case .home: homePath = NavigationPath()
        case .movies: moviesPath = NavigationPath()
        case .tvShows: tvShowsPath = NavigationPath()
        case .channels: channelsPath = NavigationPath()
        case .calendar: calendarPath = NavigationPath()
        case .search: searchPath = NavigationPath()
        case .watchlist: watchlistPath = NavigationPath()
        case .settings: settingsPath = NavigationPath()
        }
    }

    func replaceCurrent(with route: Route) {
        switch selectedTab {
        case .home: if !homePath.isEmpty { homePath.removeLast() }; homePath.append(route)
        case .movies: if !moviesPath.isEmpty { moviesPath.removeLast() }; moviesPath.append(route)
        case .tvShows: if !tvShowsPath.isEmpty { tvShowsPath.removeLast() }; tvShowsPath.append(route)
        case .channels: if !channelsPath.isEmpty { channelsPath.removeLast() }
        case .calendar: if !calendarPath.isEmpty { calendarPath.removeLast() }; channelsPath.append(route)
        case .search: if !searchPath.isEmpty { searchPath.removeLast() }; searchPath.append(route)
        case .watchlist: if !watchlistPath.isEmpty { watchlistPath.removeLast() }; watchlistPath.append(route)
        case .settings: if !settingsPath.isEmpty { settingsPath.removeLast() }; settingsPath.append(route)
        }
    }
}

enum AppTab: Hashable {
    case home, movies, tvShows, channels, search, calendar, watchlist, settings
}
