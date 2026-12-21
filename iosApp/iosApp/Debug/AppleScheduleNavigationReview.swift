#if DEBUG && os(iOS)
import SwiftUI
import shared

/// Future calendar keys through the real Home shelf, See All and detail loader.
/// Uses public show metadata only; it does not simulate a successful detail load.
struct AppleScheduleNavigationReview: View {
    @State private var router = AppRouter()
    @StateObject private var home = HomeViewModelWrapper()
    @StateObject private var watching = WatchingHubViewModelWrapper()
    @StateObject private var channels = ChannelsViewModelWrapper()
    @State private var calendarTab = ProcessInfo.processInfo.arguments.contains("--torve-calendar-tab")

    private static func item(id: String, tmdb: Int32?, title: String) -> MediaItem {
        MediaItem(id: id, tmdbId: tmdb.map { KotlinInt(int: $0) }, imdbId: nil, type: .series,
                  title: title, adult: nil, year: nil, overview: nil, posterUrl: nil,
                  backdropUrl: nil, logoUrl: nil, rating: nil, voteCount: nil, runtime: nil,
                  genres: [], genreIds: [], cast: [], director: nil, directorId: nil,
                  directorProfileUrl: nil, studios: [], releaseDate: "2099-10-11T13:00:00Z",
                  status: nil, trailerKey: nil, seasons: [], tagline: nil, popularity: nil,
                  ratings: nil, isContentPlaceholder: false, catalogueNotice: nil, isStubDetail: false, titlelessBackdropUrl: nil, creditCharacter: nil, creditJob: nil, creditIsCrew: false, collectionId: nil, collectionName: nil)
    }
    private static let scheduled = item(id: "trakt-calendar:1399:99:1:2099-10-11T13:00:00Z",
                                         tmdb: 1399, title: "Future episode navigation")
    private static let row = AppleHomeLayoutRow(key: "review-upcoming", title: "Upcoming Schedule",
                                                section: .upcomingSchedule, items: [scheduled],
                                                people: [], presetId: nil, seeAllSection: "shelf:review-upcoming")
    private static let resume = WatchingEpisode(
        show: item(id: "provider:resume:20", tmdb: 1418, title: "Resume episode navigation"),
        season: 2, episode: Episode(episodeNumber: 20, name: "Resume episode", overview: "",
                                   stillUrl: nil, airDate: "2009-04-13", runtime: nil, rating: 0),
        date: nil, remainingAired: 1, resume: true, watched: false, positionMs: nil, progressPercent: nil, started: true, activityAt: 0)
    private static let bookmark = WatchProgress(
        mediaId: "1418", mediaType: .series, title: "The Big Bang Theory",
        posterUrl: nil, backdropUrl: nil, positionMs: 600_000, durationMs: 1_800_000,
        seasonNumber: KotlinInt(int: 2), episodeNumber: KotlinInt(int: 20),
        showTitle: "The Big Bang Theory", updatedAt: 0, isContentPlaceholder: false, verifiedWatched: nil)

    private static func libraryEpisode(id: Int32?, title: String, day: Int32?, time: String? = nil,
                                       resume: Bool = false) -> WatchingEpisode {
        WatchingEpisode(show: item(id: id.map(String.init) ?? "missing", tmdb: id, title: title), season: 1,
            episode: Episode(episodeNumber: 1, name: "Episode one", overview: "", stillUrl: nil,
                airDate: time ?? day.map { String(format: "2026-10-%02d", $0) }, runtime: nil, rating: 0),
            date: day.map { Kotlinx_datetimeLocalDate(year: 2026, monthNumber: 10, dayOfMonth: $0) },
            remainingAired: 3, resume: resume, watched: false,
            positionMs: resume ? KotlinLong(longLong: 600_000) : nil,
            progressPercent: resume ? KotlinFloat(float: 0.33) : nil, started: resume, activityAt: 0)
    }
    private static let libraryEpisodes = [
        libraryEpisode(id: 1418, title: "The Big Bang Theory", day: 21, time: "2026-10-21T20:00:00Z", resume: true),
        libraryEpisode(id: 1399, title: "Game of Thrones", day: 19, time: "2026-10-19T18:00:00Z"),
        libraryEpisode(id: nil, title: "A longer show name without available artwork", day: 19),
    ]

    private static func checkCalendarGrouping() -> Bool {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(secondsFromGMT: -7 * 3600)!
        let late = libraryEpisode(id: 1399, title: "Late UTC airing", day: 20, time: "2026-10-20T01:00:00Z")
        let sections = WatchingCalendarSection.group(episodes: [libraryEpisodes[0], late, libraryEpisodes[2]],
            airings: [:], calendar: calendar)
        precondition(sections.count == 2 && sections[0].episodes.count == 2)
        precondition(calendar.component(.day, from: sections[0].day!) == 19)
        precondition(CalendarEpisodeCard.airDate("2026-10-19") == nil) // Never invent a midnight air time.
        let unknown = libraryEpisode(id: nil, title: "Unknown day", day: nil)
        let missing = WatchingCalendarSection.group(episodes: [unknown, late], airings: [:], calendar: calendar)
        precondition(missing.count == 2 && missing.last?.day == nil)
        let supplemented = WatchingCalendarSection.group(episodes: [libraryEpisodes[2]],
            airings: ["missing:1:1": "2026-10-22T01:00:00Z"], calendar: calendar)
        precondition(calendar.component(.day, from: supplemented[0].day!) == 21)
        return true
    }

    var body: some View {
        NavigationStack(path: $router.homePath) {
            ScrollView {
                VStack(spacing: 24) {
                    if ProcessInfo.processInfo.arguments.contains("--torve-your-shows-cards-review") {
                        LazyVStack(alignment: .leading, spacing: 16) {
                            Picker("Your shows", selection: $calendarTab) {
                                Text("Up Next").tag(false); Text("Calendar").tag(true)
                            }.pickerStyle(.segmented)
                            WatchingEpisodeRows(episodes: Self.libraryEpisodes, calendar: calendarTab, hideSpoilers: false,
                                open: { router.navigate(to: .episode($0)) }, markWatched: { _ in })
                        }.padding(.horizontal)
                    } else {
                    if ProcessInfo.processInfo.arguments.contains("--torve-calendar-cards-review") {
                        VStack(alignment: .leading, spacing: 12) {
                            Text("Monday, October 19").font(.headline)
                            CalendarEpisodeCard(showTitle: "Game of Thrones", season: 1, episode: 1,
                                episodeTitle: "Winter Is Coming", firstAired: "2099-10-11T13:00:00Z", mediaID: "1399") {
                                router.navigate(to: .detail(mediaId: "1399", mediaType: "tv"))
                            }
                            CalendarEpisodeCard(showTitle: "The Big Bang Theory", season: 2, episode: 20,
                                episodeTitle: "The Hofstadter Isotope", firstAired: "2099-10-11T14:00:00Z", mediaID: "1418") {
                                router.navigate(to: .detail(mediaId: "1418", mediaType: "tv"))
                            }
                            Text("Wednesday, October 21").font(.headline).padding(.top, 12)
                            CalendarEpisodeCard(showTitle: "A show without available artwork", season: 10, episode: 12,
                                episodeTitle: "A longer episode name stays readable without artwork", firstAired: "2099-10-13T22:00:00Z", mediaID: nil) {}
                                .disabled(true)
                        }.padding(.horizontal)
                    }
                    HomeConfiguredRow(row: Self.row, featured: [], home: home, watching: watching, channels: channels)
                    ContinueWatchingShelf(items: [Self.bookmark])
                    Button("Resume episode navigation") { router.navigate(to: .episode(Self.resume)) }
                        .accessibilityIdentifier("scheduleReview.resume")
                    Button("Unmapped calendar entry") {
                        router.navigate(to: .detail(mediaId: "trakt-calendar:Unmapped show:2:20:2099-10-11T13:00:00+00:00", mediaType: "tv"))
                    }.accessibilityIdentifier("scheduleReview.unmapped")
                    }
                }.padding(.vertical)
            }.navigationTitle("Your shows").navigationBarTitleDisplayMode(.inline)
                .navigationDestination(for: Route.self) { route in
                    switch route {
                    case .detail(let id, let type): DetailScreen(mediaId: id, mediaType: type)
                    case .episodeDetail(let id, let season, let episode, let autoPlay, let continuationToken):
                        DetailScreen(mediaId: id, mediaType: "tv", initialSeason: season,
                                     initialEpisode: episode, autoStart: autoPlay, continuationToken: continuationToken)
                            .overlay(alignment: .bottom) {
                                Text("S\(season) · E\(episode)")
                                    .accessibilityIdentifier("scheduleReview.episodeContext")
                            }
                    case .seeAll(let title, let category, let type):
                        SeeAllScreen(title: title, category: category, mediaType: type)
                    default: Text("Unexpected review destination")
                    }
                }
        }.environment(router).preferredColorScheme(.dark).tint(AppleAccessTheme.accent)
            .task {
                if ProcessInfo.processInfo.arguments.contains("--torve-your-shows-cards-review") {
                    precondition(!ExtensionRuntimePolicy.shared.restorePandaFromAccount)
                    let passed = Self.checkCalendarGrouping()
                    let directory = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
                    try? Data("{\"calendarGroupingPassed\":\(passed)}".utf8)
                        .write(to: directory.appendingPathComponent("your-shows-review.json"), options: .atomic)
                }
            }
    }
}
#endif
