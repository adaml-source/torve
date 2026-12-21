import SwiftUI
import shared
import UserNotifications
struct LibraryScreen: View {
    var initialSection: PhoneLibrarySection = .shows
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    var body: some View {
        PhoneLibraryContents(initialSection: initialSection)
            .id("\(preferences.state.personalDataUserId):\(AppleViewModels.shared.nativeFeatures().owner())")
    }
}

@MainActor private final class PhoneLibrarySession: ObservableObject {
    lazy var shows = WatchingHubViewModelWrapper()
    lazy var showsOptions = AppleLibraryViewOptions()
    lazy var watchlist = WatchlistViewModelWrapper()
    lazy var favorites = NativeBrowseStore()
    lazy var downloads = DownloadViewModelWrapper()
    lazy var downloadOptions = AppleLibraryViewOptions()
    lazy var jellyfin = AppleJellyfinStore()
}

private struct PhoneLibraryContents: View {
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var section: PhoneLibrarySection
    @StateObject private var session = PhoneLibrarySession()
    @State private var collectionHelp = false
    @Environment(AppRouter.self) private var router

    init(initialSection: PhoneLibrarySection = .shows) {
        var selected = initialSection
        #if DEBUG
        let arguments = ProcessInfo.processInfo.arguments
        #if targetEnvironment(simulator)
        if SimulatorViewingHistory.enabled && SimulatorViewingHistory.page == "library" { selected = .watchlist }
        #endif
        if arguments.contains("--torve-library-navigation-review"),
           let value = PhoneLibrarySection.allCases.first(where: { arguments.contains("--torve-library-" + $0.rawValue) }) {
            selected = value
        }
        #endif
        _section = State(initialValue: selected)
    }
    private var sections: [PhoneLibrarySection] {
        PhoneLibrarySection.allCases.filter { section in
            switch section {
            case .plex: return preferences.state.serverLibraries.contains { $0.provider == "plex" }
            case .jellyfin: return preferences.state.serverLibraries.contains { $0.provider == "jellyfin" }
            case .emby: return preferences.state.serverLibraries.contains { $0.provider == "emby" }
            default: return true
            }
        }
    }
    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                PhoneLibrarySelector(selection: $section, sections: sections)
                Button { router.navigate(to: .calendar) } label: {
                    Image(systemName: "calendar").font(.system(size: 18, weight: .medium))
                        .frame(width: 44, height: 44)
                        .background(.ultraThinMaterial, in: Circle())
                        .overlay(Circle().stroke(.primary.opacity(0.08)))
                }.buttonStyle(.plain)
                    .accessibilityLabel("Calendar").accessibilityIdentifier("tab.calendar")
            }.padding(.horizontal, 16).padding(.vertical, 4)
            Group {
                switch section {
                case .shows: OptionalMetadataContent { YourShowsScreen(showsPageTitle: false, wrapper: session.shows, options: session.showsOptions) }
                case .watchlist: WatchlistScreen(showCollectionHelp: { collectionHelp = true }, wrapper: session.watchlist)
                case .favorites:
                    AppleLibraryBrowserView(kind: "favorites", openDetail: openDetail,
                        openSetup: { _ in router.navigate(to: .account) }, showsPageTitle: false,
                        showCollectionHelp: { collectionHelp = true }, store: session.favorites)
                case .downloads: DownloadScreen(showsPageTitle: false, wrapper: session.downloads, options: session.downloadOptions)
                case .plex: ServerLibraryScreen(provider: "plex")
                case .jellyfin: ServerLibraryScreen(provider: "jellyfin")
                case .emby: ServerLibraryScreen(provider: "emby")
                case .collections: AppleLibraryToolsScreen(showsPageTitle: false)
                }
            }.frame(maxWidth: .infinity, maxHeight: .infinity)
        }.applePersonalBackground().toolbar(.hidden, for: .navigationBar)
            .onChange(of: sections) { _, choices in if !choices.contains(section) { section = .watchlist } }
            #if DEBUG
            .task {
                guard ProcessInfo.processInfo.arguments.contains("--torve-library-switch-review"),
                      (try? await AppleViewModels.shared.auth().getAuthenticatedUser())?.id == "native-local-library-review" else { return }
                var snapshots: [[String: Any]] = []
                for destination in [PhoneLibrarySection.watchlist, .favorites, .watchlist, .shows, .watchlist, .downloads, .watchlist] {
                    section = destination
                    try? await Task.sleep(for: .seconds(destination == .watchlist ? 3 : 1))
                    guard !Task.isCancelled else { return }
                    if destination == .watchlist {
                        let model = session.watchlist
                        snapshots.append(["model": String(describing: ObjectIdentifier(model)), "order": model.order,
                                          "ids": model.orderedItems(model.state.items).map(\.mediaId),
                                          "enrichmentCompletions": model.ratingEnrichmentCompletions])
                    }
                }
                let directory = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
                if let data = try? JSONSerialization.data(withJSONObject: snapshots, options: [.prettyPrinted, .sortedKeys]) {
                    try? data.write(to: directory.appendingPathComponent("library-switch-review.json"))
                }
            }
            #endif
            .alert("Favorites & Watchlist", isPresented: $collectionHelp) { Button("Close", role: .cancel) {} } message: {
                Text("Favorites are titles you like. They sync across devices through your Torve account, separately from Trakt. Watchlist is your plan to watch and syncs with Trakt and SIMKL when connected. A title can be in both lists; changing one does not change the other.")
            }
    }
    private func openDetail(_ row: NativeBrowseRow) {
        router.navigate(to: .browse(row))
    }
}
struct YourShowsScreen: View {
    var showsPageTitle = true
    @StateObject private var wrapper: WatchingHubViewModelWrapper
    @StateObject private var options: AppleLibraryViewOptions
    @State private var reminders = false
    @State private var notificationMessage: String?
    @Environment(AppRouter.self) private var router
    init(showsPageTitle: Bool = true, wrapper: WatchingHubViewModelWrapper? = nil, options: AppleLibraryViewOptions? = nil) {
        self.showsPageTitle = showsPageTitle
        _wrapper = StateObject(wrappedValue: wrapper ?? WatchingHubViewModelWrapper())
        _options = StateObject(wrappedValue: options ?? AppleLibraryViewOptions())
    }
    private var episodes: [WatchingEpisode] {
        #if DEBUG && targetEnvironment(simulator)
        if SimulatorViewingHistory.enabled && SimulatorViewingHistory.page == "yourshows" {
            return AppleContinueWatchingReview.sampleEpisodes
        }
        #endif
        return AppleLibraryPresentation.select(wrapper.state.upNext, episode: options.episode, backlog: options.backlog, sort: options.sort) {
            AppleLibraryItemFacts(title: $0.show.title, resume: $0.resume, remaining: Int($0.remainingAired))
        }
    }
    private var filtersActive: Bool { options.episode != .all || options.backlog != .all }
    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 16) {
                if wrapper.state.loading && episodes.isEmpty { ProgressView().frame(maxWidth: .infinity) }
                if let error = wrapper.state.error { AppleUILabel(error, systemImage: "exclamationmark.circle").font(.callout).foregroundStyle(.secondary) }
                if episodes.isEmpty && !wrapper.state.loading {
                    if filtersActive {
                        ContentUnavailableView("No matching shows", systemImage: "line.3.horizontal.decrease", description: Text("Try another filter or show all episodes."))
                        Button("Clear filters") { options.episode = .all; options.backlog = .all }
                    } else { ContentUnavailableView("Your shows", systemImage: "play.rectangle.on.rectangle", description: Text("Add a show to your watchlist or start watching an episode.")) }
                }
                WatchingEpisodeRows(episodes: episodes, calendar: false, hideSpoilers: wrapper.state.hideSpoilers,
                    open: { router.navigate(to: .episode($0)) },
                    markWatched: { wrapper.viewModel.markWatched(value: $0) })
            }.padding(16)
        }.localizedNavigationTitle(showsPageTitle ? "Your shows" : "").refreshable { wrapper.viewModel.refresh(force: true) }
        .toolbar {
            AppleBrowseToolbar(refresh: { wrapper.viewModel.refresh(force: true) }, filters: {
                Menu {
                    Picker("Episodes", selection: $options.episode) {
                        Text("All episodes").tag(AppleEpisodeFilter.all)
                        Text("Resume episodes").tag(AppleEpisodeFilter.resume)
                        Text("Next unwatched episodes").tag(AppleEpisodeFilter.next)
                    }
                    Picker("Episodes left", selection: $options.backlog) {
                        Text("Any number").tag(AppleBacklogFilter.all)
                        Text("1–5 episodes").tag(AppleBacklogFilter.short)
                        Text("6–20 episodes").tag(AppleBacklogFilter.medium)
                        Text("More than 20 episodes").tag(AppleBacklogFilter.long)
                    }
                    if filtersActive { Button("Clear filters") { options.episode = .all; options.backlog = .all } }
                } label: { AppleBrowseControlLabel(.filter, active: filtersActive) }.accessibilityIdentifier("shows.filters.open")
            }, sort: {
                Menu {
                    Picker("Sort", selection: $options.sort) {
                        Text("Up Next order").tag(AppleLibrarySort.automatic)
                        Text("Title A–Z").tag(AppleLibrarySort.title)
                        Text("Most episodes left").tag(AppleLibrarySort.mostRemaining)
                        Text("Fewest episodes left").tag(AppleLibrarySort.fewestRemaining)
                    }
                } label: { AppleBrowseControlLabel(.sort) }.accessibilityIdentifier("shows.sort")
            }, extras: {
                Menu { Toggle("Episode reminders", isOn: Binding(get: { reminders }, set: { value in
            Task {
                if value {
                    let granted = (try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge])) ?? false
                    reminders = granted; try? await AppleViewModels.shared.nativeFeatures().setNotifications(enabled: granted)
                    if granted { EpisodeNotificationService.shared.registerCategory(); BackgroundTaskService.scheduleEpisodeCheck() }
                    else { notificationMessage = "Enable notifications for Torve in iOS Settings to receive episode reminders." }
                } else { reminders = false; try? await AppleViewModels.shared.nativeFeatures().setNotifications(enabled: false); EpisodeNotificationService.shared.cancelAllEpisodeNotifications() }
            }
                })) } label: { Image(systemName: "bell") }.accessibilityLabel("Episode notifications")
            })
        }
        .task { reminders = (try? await AppleViewModels.shared.nativeFeatures().notificationsEnabled())?.boolValue ?? false }
        .alert("Episode reminders", isPresented: Binding(get: { notificationMessage != nil }, set: { if !$0 { notificationMessage = nil } })) { Button("OK") { notificationMessage = nil } } message: { Text(notificationMessage ?? "") }
    }
}
/// Exact Trakt times supplement the saved library without making a Trakt connection required.
private struct WatchingCalendarRows: View {
    let episodes: [WatchingEpisode]
    let hideSpoilers: Bool
    let open: (WatchingEpisode) -> Void
    let markWatched: (WatchingEpisode) -> Void
    @StateObject private var calendar = CalendarViewModelWrapper()

    private var airings: [String: String] {
        var result: [String: String] = [:]
        for airing in calendar.state.episodes {
            guard let id = airing.showTmdbId else { continue }
            result["\(id.int32Value):\(airing.season):\(airing.episode)"] = airing.firstAired
        }
        return result
    }
    var body: some View {
        WatchingEpisodeRows(episodes: episodes, calendar: true, hideSpoilers: hideSpoilers,
            airings: airings, open: open, markWatched: markWatched)
    }
}

/// Both tabs use the same cards; only Calendar introduces chronological day sections.
struct WatchingEpisodeRows: View {
    let episodes: [WatchingEpisode]
    let calendar: Bool
    let hideSpoilers: Bool
    var airings: [String: String] = [:]
    let open: (WatchingEpisode) -> Void
    let markWatched: (WatchingEpisode) -> Void

    var body: some View {
        if calendar {
            ForEach(sections, id: \.day) { section in
                Section {
                    ForEach(entries(section.episodes, calendar: true)) { entry in row(entry) }
                } header: {
                    Group {
                        if let day = section.day {
                            Text(day, format: .dateTime.weekday(.wide).month(.wide).day())
                        } else { Text("Date unavailable") }
                    }.font(.headline).padding(.top, 8).accessibilityAddTraits(.isHeader)
                }
            }
        } else {
            ForEach(entries(episodes, calendar: false)) { entry in row(entry) }
        }
    }

    private var sections: [WatchingCalendarSection] {
        WatchingCalendarSection.group(episodes: episodes, airings: airings)
    }
    private func entries(_ values: [WatchingEpisode], calendar: Bool) -> [WatchingEpisodeRowData] {
        values.map { WatchingEpisodeRowData(value: $0, calendar: calendar,
            firstAired: calendar ? $0.firstAired(in: airings) : nil) }
    }
    private func row(_ entry: WatchingEpisodeRowData) -> some View {
        WatchingEpisodeCard(value: entry.value, calendar: entry.calendar, hideSpoilers: hideSpoilers,
            firstAired: entry.firstAired,
            open: { open(entry.value) }, markWatched: { markWatched(entry.value) })
    }
}

private struct WatchingEpisodeRowData: Identifiable {
    let value: WatchingEpisode
    let calendar: Bool
    let firstAired: String?
    // A lazy list must not reuse an Up Next presentation for the same Calendar episode.
    var id: String { "\(calendar ? "calendar" : "next"):\(value.calendarIdentity)" }
}

struct WatchingCalendarSection {
    let day: Date?
    let episodes: [WatchingEpisode]

    static func group(episodes: [WatchingEpisode], airings: [String: String],
                      calendar: Calendar = .current) -> [WatchingCalendarSection] {
        let grouped = Dictionary(grouping: episodes) { value -> Date? in
            if let instant = value.firstAired(in: airings).flatMap(CalendarEpisodeCard.airDate) {
                return calendar.startOfDay(for: instant)
            }
            // Date-only metadata has no air time or timezone. Keep its published day.
            guard let date = value.date else { return nil }
            return calendar.date(from: DateComponents(year: Int(date.year), month: Int(date.monthNumber), day: Int(date.dayOfMonth)))
        }
        return grouped.map { day, values in
            WatchingCalendarSection(day: day, episodes: values.sorted {
                let first = $0.firstAired(in: airings).flatMap(CalendarEpisodeCard.airDate) ?? .distantFuture
                let second = $1.firstAired(in: airings).flatMap(CalendarEpisodeCard.airDate) ?? .distantFuture
                if first != second { return first < second }
                if $0.show.title != $1.show.title { return $0.show.title.localizedStandardCompare($1.show.title) == .orderedAscending }
                if $0.season != $1.season { return $0.season < $1.season }
                return $0.episode.episodeNumber < $1.episode.episodeNumber
            })
        }.sorted { ($0.day ?? .distantFuture) < ($1.day ?? .distantFuture) }
    }
}

extension WatchingEpisode {
    fileprivate var calendarIdentity: String { "\(show.tmdbId?.description ?? show.id):\(season):\(episode.episodeNumber)" }
    fileprivate func firstAired(in airings: [String: String]) -> String? {
        let candidates = [airings[calendarIdentity], episode.airDate].compactMap { $0 }
        return candidates.first { CalendarEpisodeCard.airDate($0) != nil }
    }
}

private struct WatchingEpisodeCard: View {
    let value: WatchingEpisode
    let calendar: Bool
    let hideSpoilers: Bool
    let firstAired: String?
    let open: () -> Void
    let markWatched: () -> Void
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    private var episodeTitle: String { hideSpoilers && !value.watched ? "Next episode" : value.episode.name }
    private var secondary: String {
        if value.resume {
            let position = value.positionMs?.int64Value ?? 0
            guard position >= 60_000 else { return "Resume" }
            return "Resume · \(position / 60_000) min"
        }
        return preferences.state.showRemainingEpisodes ? "\(value.remainingAired) aired episodes left" : "Next episode"
    }
    var body: some View {
        HStack(spacing: 10) {
            CalendarEpisodeCard(showTitle: value.show.title, season: Int(value.season),
                episode: Int(value.episode.episodeNumber), episodeTitle: episodeTitle,
                firstAired: firstAired, mediaID: value.show.tmdbId.map { String($0.int32Value) },
                posters: [value.show.posterUrl].compactMap { $0 },
                backdrops: [value.show.backdropUrl].compactMap { $0 },
                status: calendar ? nil : secondary,
                progress: calendar ? nil : value.progressPercent.map { Double($0.floatValue) }, open: open)
                .overlay(alignment: .topTrailing) { if !calendar { RemainingEpisodesBadge(count: Int(value.remainingAired)).padding(8) } }
            watchedButton
        }
    }
    private var watchedButton: some View {
        Button(action: markWatched) { Image(systemName: value.watched ? "checkmark.circle.fill" : "checkmark.circle").font(.title2) }
            .frame(minWidth: 44, minHeight: 44)
            .accessibilityLabel("Mark episode watched").disabled(value.watched)
    }
}
struct AppleLibraryToolsScreen: View {
    var showsPageTitle = true
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    private var requestSites: [URL] {
        guard AppleViewModels.shared.nativeFeatures().canOpenExternalLibrary() else { return [] }
        return preferences.state.seerrRequestSiteUrls.compactMap { SeerrRequestSite.base($0) }
    }
    var body: some View {
        List {
            Section("Lists") {
                NavigationLink { AppleSavedCollectionsScreen() } label: { Label("Saved collections", systemImage: "square.stack") }
                    .accessibilityIdentifier("library.collections.saved")
                NavigationLink { AppleTraktListsScreen() } label: { Label("Trakt lists", systemImage: "list.bullet.rectangle") }
                    .accessibilityIdentifier("library.collections.trakt")
            }
            Section("Connected libraries") {
                if requestSites.isEmpty || preferences.state.seerrConnected {
                    NavigationLink(value: Route.libraryCollection(kind: "requests")) { Label("Requests", systemImage: "tray.and.arrow.down") }
                }
                if !requestSites.isEmpty {
                    NavigationLink { SeerrGuestRequestsScreen() } label: { Label("Seerr requests", systemImage: "tray.and.arrow.down") }
                }
                NavigationLink { AppleStorageView() } label: { Label("Cloud storage", systemImage: "externaldrive") }
                NavigationLink(value: Route.libraryCollection(kind: "cloud")) { Label("Provider downloads", systemImage: "cloud") }
            }
            Section("Activity and offline") {
                NavigationLink(value: Route.libraryCollection(kind: "history")) { Label("Viewing history", systemImage: "clock") }
                NavigationLink(value: Route.downloadCatalogue) { Label("Offline library", systemImage: "arrow.down.circle") }
            }
            Section("Organize") {
                NavigationLink { AppleCatalogGroupsScreen() } label: { Label("Catalog groups", systemImage: "rectangle.3.group") }
            }
        }.listStyle(.insetGrouped).scrollContentBackground(.hidden).applePersonalBackground()
            .labelStyle(LibraryCollectionLabelStyle())
            .localizedNavigationTitle(showsPageTitle ? "Collections" : "")
            .accessibilityIdentifier("library.collections")
    }

}

private struct LibraryCollectionLabelStyle: LabelStyle {
    func makeBody(configuration: Configuration) -> some View {
        HStack(spacing: 12) {
            configuration.icon.foregroundStyle(AppleAccessTheme.action).frame(width: 24)
            configuration.title.foregroundStyle(.primary)
        }
    }
}
