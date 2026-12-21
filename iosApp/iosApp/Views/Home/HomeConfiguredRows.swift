import SwiftUI
import shared

/// Render saved Home rows. HomeScreen hides empty rows without changing their configuration.
struct HomeConfiguredRow: View {
    let row: AppleHomeLayoutRow
    let featured: [MediaItem]
    @ObservedObject var home: HomeViewModelWrapper
    @ObservedObject var watching: WatchingHubViewModelWrapper
    @ObservedObject var channels: ChannelsViewModelWrapper
    @ObservedObject var progress = ContinueWatchingProgressStore()
    @Environment(AppRouter.self) private var router
    @ObservedObject private var preferences = ApplePreferencesStore.shared

    var body: some View {
        Group {
            if let section = row.section {
                sectionContent(section)
            } else { media }
        }.accessibilityElement(children: .contain).accessibilityIdentifier("home.row.\(row.key)")
            .task(id: row.key + ":" + preferences.state.appLanguage.code + ":" + row.items.map(\.id).joined(separator: ",")) {
                home.prepareArtwork(from: row.key)
                if row.seeAllSection?.hasPrefix("addon:") == true, !row.items.isEmpty {
                    let section = home.openRow(row)
                    AppleSeeAllPreparation.prepare(section)
                }
            }
    }

    @ViewBuilder private func sectionContent(_ section: HomeSection) -> some View {
            switch section {
            case .hero:
                HomeHeroCarousel(items: featured, open: openMedia, presentation: home.heroPresentation)
            case .upNext: upNext
            case .continueWatching: continueWatching
            case .actors, .directors: people
            case .streamingServices: providers
            case .searchBar:
                Button { router.navigate(to: .search) } label: {
                    Label("Search movies, shows and people", systemImage: "magnifyingglass")
                        .foregroundStyle(.secondary).frame(maxWidth: .infinity, alignment: .leading)
                        .padding(16).background(.regularMaterial, in: Capsule())
                }.buttonStyle(.plain).padding(.horizontal)
            case .onNow: onNow
            default: media
            }
    }

    private var media: some View {
        VStack(alignment: .leading, spacing: 10) {
            if row.items.isEmpty { emptyRow(emptyMessage) }
            else {
                SectionHeader(title: row.title) {
                    #if DEBUG
                    ApplePosterLatencyReview.navigation(row.title)
                    #endif
                    router.navigate(to: .seeAll(title: row.title, category: home.openRow(row),
                                               mediaType: row.items.first?.type == .series ? "tv" : "movie"))
                }
                .contextMenu {
                    if row.key.hasPrefix("addon:") {
                        Button {
                            home.viewModel.setAddonShelfVisible(shelfId: String(row.key.dropFirst("addon:".count)), visible: false)
                        } label: { Label("Hide this row", systemImage: "eye.slash") }
                        Button { router.navigate(to: .homeLayout) } label: {
                            Label("Customize Home", systemImage: "rectangle.3.group")
                        }
                    }
                }
                HorizontalShelf(preferSuppliedArtwork: row.key.hasPrefix("addon:"), items: row.items, onItemTap: openMedia, presetId: row.presetId, discovery: true)
            }
        }
    }

    private var people: some View {
        VStack(alignment: .leading, spacing: 10) {
            if row.people.isEmpty { emptyRow("People will appear here when the catalog finishes loading.") }
            else {
                SectionHeader(title: row.title)
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(alignment: .top, spacing: 16) {
                        ForEach(row.people, id: \.id) { person in
                            NavigationLink(value: Route.person(personId: person.id)) {
                                VStack(spacing: 10) {
                                    HomeRowArtwork(url: person.profileUrl, symbol: "person.fill", fill: true)
                                        .frame(width: 116, height: 145).clipShape(RoundedRectangle(cornerRadius: 20))
                                    Text(person.name).font(.subheadline.weight(.medium)).lineLimit(2)
                                        .multilineTextAlignment(.center).frame(width: 116)
                                }
                            }.buttonStyle(.plain).accessibilityIdentifier("home.person.\(person.id)")
                        }
                    }.padding(.horizontal)
                }
            }
        }
    }

    private var providers: some View {
        HomeNowStreamingRow(title: row.title, presetId: row.presetId)
    }

    private var upNext: some View {
        VStack(alignment: .leading, spacing: 10) {
            if watching.state.upNext.isEmpty { emptyRow("Your next episodes will appear here as you watch shows.") }
            else {
                SectionHeader(title: row.title) { router.navigate(to: .yourShows) }
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(alignment: .top, spacing: 16) {
                        ForEach(Array(watching.state.upNext.enumerated()), id: \.offset) { _, value in
                            let hideSpoilers = watching.state.hideSpoilers && !value.watched
                            ResumeMediaCard(title: value.show.title,
                                subtitle: "S\(value.season) · E\(value.episode.episodeNumber)" +
                                    (hideSpoilers || value.episode.name.isEmpty ? "" : " · \(value.episode.name)"),
                                artwork: [hideSpoilers ? nil : value.episode.stillUrl, value.show.backdropUrl, value.show.posterUrl].compactMap { $0 },
                                mediaID: value.show.appleDetailID, mediaType: "tv",
                                progress: Double(value.progressPercent?.floatValue ?? 0),
                                remainingMinutes: remainingMinutes(value), resuming: value.resume, remainingEpisodes: Int(value.remainingAired)) {
                                    router.navigate(to: .episode(value))
                                }.accessibilityIdentifier("upNext.\(value.show.id).\(value.season).\(value.episode.episodeNumber)")
                        }
                    }.padding(.horizontal)
                }
            }
        }
    }

    private var continueWatching: some View {
        ContinueWatchingShelf(entries: AppleContinueWatching.shared.scopedEntries(
            progress: progress.progress, watching: watching.state,
            progressOwner: progress.owner, currentOwner: AppleViewModels.shared.nativeFeatures().owner()),
            progress: progress.progress, title: row.title)
    }

    private func remainingMinutes(_ value: WatchingEpisode) -> Int? {
        guard let runtime = value.episode.runtime?.intValue, runtime > 0 else { return nil }
        let elapsed = Double(value.positionMs?.int64Value ?? 0) / 60_000
        return max(0, Int(ceil(Double(runtime) - elapsed)))
    }

    static func visibleChannels(_ channels: ChannelsViewModelWrapper) -> [Channel] {
        let source = channels.state.favorites.isEmpty ? channels.state.recentlyViewedChannels : channels.state.favorites
        let allowed = channels.viewModel.filterVisibleLiveChannels(channels: source.map {
            EnrichedChannel(channel: $0, currentProgramme: nil, nextProgramme: nil)
        }).map(\.channel)
        var seen = Set<String>()
        return allowed.filter { AppleChannelBrowsePolicy.shared.isDisplayable(channel: $0) && seen.insert($0.appleBrowseID).inserted }
    }

    private var onNow: some View {
        let values = Self.visibleChannels(channels)
        return VStack(alignment: .leading, spacing: 10) {
            if !channels.state.playlists.isEmpty {
                SectionHeader(title: row.title) { router.navigate(to: .channels) }
                if values.isEmpty {
                    Text("Your favorite and recently watched channels will appear here.")
                        .font(.callout).foregroundStyle(.secondary).padding(.horizontal)
                } else {
                    ScrollView(.horizontal, showsIndicators: false) {
                        LazyHStack(spacing: 14) {
                            ForEach(values, id: \.appleBrowseID) { channel in
                                Button {
                                    channels.selectChannel(channel)
                                    router.navigate(to: .channelPlayer(channelUrl: channel.url, channelName: channel.name))
                                } label: {
                                    VStack(spacing: 10) {
                                        HomeRowArtwork(url: channel.tvgLogo, symbol: "tv")
                                            .frame(width: 100, height: 70)
                                        Text(channel.name).font(.subheadline.weight(.medium)).lineLimit(2)
                                    }.frame(width: 140).padding(12).background(.regularMaterial, in: RoundedRectangle(cornerRadius: 20))
                                }.buttonStyle(.plain)
                            }
                        }.padding(.horizontal)
                    }
                }
            }
        }
    }

    private var emptyMessage: String {
        guard let section = row.section else { return "No titles are available for this row yet." }
        switch section {
        case .watchlist, .watchlistMovies, .watchlistTv: return "Save movies and shows to your watchlist to see them here."
        case .recentlyWatched, .becauseYouWatchedMovies, .becauseYouWatchedTv, .recommended, .hiddenGems:
            return "This row fills as your viewing history and recommendations sync."
        case .upcomingSchedule: return "Upcoming episodes will appear here for the shows you follow."
        case .addonShelves: return "Connect an addon with catalogs to see its titles here."
        case .mdblistShelves: return "Choose MDBList lists in Settings to see their titles here."
        default: return "No titles are available for this row yet."
        }
    }
    private func emptyRow(_ message: String) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            SectionHeader(title: row.title)
            HStack(spacing: 10) {
                if home.state.isLoading { ProgressView() }
                Text(LocalizedStringKey(home.state.isLoading ? "Loading…" : message)).font(.callout).foregroundStyle(.secondary)
            }.padding(.horizontal)
        }
    }
    private func openMedia(_ item: MediaItem) {
        router.navigate(to: .media(item))
    }
}

private struct HomeRowArtwork: View {
    let url: String?
    let symbol: String
    var fill = false
    var body: some View {
        GeometryReader { geometry in
            AppleCachedImage(url: url.flatMap(URL.init(string:))) { phase in
                if let image = phase.image {
                    image.resizable().aspectRatio(contentMode: fill ? .fill : .fit)
                        .frame(width: geometry.size.width, height: geometry.size.height)
                } else {
                    ZStack {
                        AppleAccessTheme.surface
                        if phase.error == nil && url != nil { ProgressView() }
                        else { Image(systemName: symbol).font(.title).foregroundStyle(.secondary) }
                    }
                }
            }
        }.clipped()
    }
}
