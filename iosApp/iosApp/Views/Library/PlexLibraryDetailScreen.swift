import SwiftUI
import shared

/// Reopening paints the last successful response while the server refreshes it.
/// Profile and connection revisions are part of the key; nothing is persisted.
@MainActor private enum ServerLibraryDetailSnapshots {
    private struct Snapshot { let detail: ServerLibraryDetail; let date: Date }
    private static var values: [String: Snapshot] = [:]
    static func get(scope: String, id: String) -> ServerLibraryDetail? {
        guard let value = values[scope + "|" + id], Date().timeIntervalSince(value.date) < 120 else { return nil }
        return value.detail
    }
    static func put(_ detail: ServerLibraryDetail, scope: String) {
        values[scope + "|" + detail.entry.id] = Snapshot(detail: detail, date: Date())
        if values.count > 24, let oldest = values.min(by: { $0.value.date < $1.value.date })?.key { values.removeValue(forKey: oldest) }
    }
    static func remove(scope: String, id: String) { values.removeValue(forKey: scope + "|" + id) }
}

struct ServerLibraryDetailScreen: View {
    let entry: PlexLibraryEntry
    let server: String
    let connectionID: String
    var provider = "plex"
    @State private var history: [ServerLibraryEntry] = []
    @State private var rootOverride: ServerLibraryEntry?
    @Environment(\.dismiss) private var dismiss
    private var root: ServerLibraryEntry { rootOverride ?? entry }
    private var active: ServerLibraryEntry { history.last ?? root }
    var body: some View {
        ServerLibraryDetailPage(entry: active, server: server, connectionID: connectionID, provider: provider,
            selectEntry: replace, openEntry: { history.append($0) }, back: back)
            .id(connectionID + "|" + active.id)
    }
    private func back() {
        if history.isEmpty { dismiss() } else { history.removeLast() }
    }
    private func replace(_ selected: ServerLibraryEntry) {
        if selected.type == "show", active.isSeriesChild {
            let pages = [root] + history
            if let index = pages.lastIndex(where: { $0.type == "show" && $0.id == selected.id }) {
                history = Array(history.prefix(index))
            } else { rootOverride = selected; history = [] }
        } else if history.isEmpty { rootOverride = selected }
        else { history[history.count - 1] = selected }
    }
}

private struct ServerLibraryDetailPage: View {
    let entry: PlexLibraryEntry
    let server: String
    let connectionID: String
    let provider: String
    let selectEntry: (ServerLibraryEntry) -> Void
    let openEntry: (ServerLibraryEntry) -> Void
    let back: () -> Void
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @StateObject private var actions = DetailViewModelWrapper()
    @StateObject private var downloadStore = ServerLibraryDownloadStore()
    @ObservedObject private var offline = AppleOfflineDownloads.shared
    @Environment(AppRouter.self) private var router
    @State private var detail: PlexLibraryDetail?
    @State private var extraTrailers: [ServerLibraryTrailer] = []
    @State private var relatedShelves: [ServerLibraryShelf] = []
    @State private var enriched: MediaItem?
    @State private var loading = false
    @State private var serverDetailsLoaded = false
    @State private var loadError: String?
    @State private var loadRevision = UUID()
    @State private var opening = false
    @State private var playbackTask: Task<Void, Never>?
    @State private var actionTask: Task<Void, Never>?
    @State private var actionError: String?
    @State private var showPlaybackAccess = false
    @State private var sheet: ServerDetailSheet?
    @State private var selectedTrailer: String?
    @State private var trailerPlayback: ServerLibraryPlayback?
    @State private var trackSelection = ServerDetailTrackSelection()
    @State private var devicePlayback: PairedDevicePlayback?
    @State private var showSourcePicker = false
    @State private var sourceRoute: (url: String, fallback: String, token: String?)?
    @State private var userRating: Int?
    @State private var watched = false
    @State private var saving = false
    @State private var initialized = false
    @State private var expandedSynopsis = false
    @State private var compactTitle = false
    @State private var palette: AppleDetailArtworkPalette?
    @State private var contentsScrollRequest = 0
    @State private var seasonPlayEntry: ServerLibraryEntry?
    @State private var pendingEntry: ServerLibraryEntry?
    @State private var showMedia: MediaItem?

    private static let scrollSpace = "plex.detail.viewport"
    private var features: AppleNativeFeatures { AppleViewModels.shared.nativeFeatures() }
    private var service: ServerLibrary { AppleViewModels.shared.resolve(name: "ServerLibrary") as! ServerLibrary }
    private var liveConnectionID: String { serverLibraryConnectionID(provider, server, preferences.state) }
    private var serverTitle: String { provider == "plex" ? "Plex" : provider == "jellyfin" ? "Jellyfin" : "Emby" }
    private var trailers: [ServerLibraryTrailer] {
        var seen = Set<String>()
        return ((detail?.trailers ?? []) + extraTrailers).filter { seen.insert($0.id).inserted }
    }
    private var connectionIsCurrent: Bool {
        connectionID == liveConnectionID && features.canOpenExternalLibrary() && preferences.state.serverLibraries.contains { $0.provider == provider && $0.url == server }
    }
    private var title: PlexLibraryEntry { detail?.entry.withNavigationFrom(seed: entry) ?? entry }
    private var seedMedia: MediaItem? { detail?.mediaItem ?? entry.presentation?.mediaItem }
    private var media: MediaItem? { enriched ?? seedMedia }
    private var isContainer: Bool { ["show", "season", "folder"].contains(entry.type) }
    private var actionMedia: MediaItem? { entry.isSeriesChild ? showMedia : media }
    private var showName: String { title.showTitle ?? entry.showEntry()?.title ?? entry.title }
    private var hasTrailers: Bool { media?.trailerKey != nil || !trailers.isEmpty }
    private var trailerName: String { entry.isSeriesChild ? showName : media?.title ?? title.title }
    private var trailerYear: Int? { actionMedia?.year?.intValue ?? (entry.isSeriesChild ? nil : title.year?.intValue) }
    private var trailerServer: ServerLibraryConnection? {
        preferences.state.serverLibraries.first { $0.provider == provider && $0.url == server }
    }
    private var knownServerTrailers: [PhoneServerTrailer] {
        guard let trailerServer, !entry.isSeriesChild else { return [] }
        return trailers.map { PhoneServerTrailer(server: trailerServer, trailer: $0) }
    }
    private var enrichmentKey: String { "\(liveConnectionID)|\(seedMedia?.id ?? "")|\(seedMedia?.imdbId ?? "")|\(seedMedia?.tmdbId?.intValue ?? 0)|\(preferences.state.appLanguage.code)" }
    private var serverName: String {
        preferences.state.serverLibraries.first { $0.provider == provider && $0.url == server }?.name ?? serverTitle
    }
    private var sourceSeason: Int32? { entry.type == "episode" ? title.seasonNumber?.int32Value : nil }
    private var sourceEpisode: Int32? { entry.type == "episode" ? title.index?.int32Value : nil }
    private var canChooseSource: Bool {
        actions.canSearchOtherSources && actionMedia != nil && (entry.type == "movie" || (sourceSeason != nil && sourceEpisode != nil))
    }
    private var metadata: String {
        if entry.type == "season" { return "" }
        var parts: [String] = []
        if entry.type == "episode" {
            if let season = title.seasonNumber?.intValue, let episode = title.index?.intValue { parts.append("S\(season) · E\(episode)") }
            if let raw = title.premiereDate, let date = ServerSeriesDate.parser.date(from: raw) { parts.append(date.formatted(date: .abbreviated, time: .omitted)) }
            else if let year = title.year { parts.append(year.stringValue) }
        } else { parts = [title.year?.stringValue].compactMap { $0 } }
        if let duration = detail?.durationMs?.int64Value ?? (media?.runtime).map({ Int64($0.intValue) * 60_000 }), duration > 0 {
            let minutes = max(1, Int(duration / 60_000))
            parts.append(Duration.seconds(minutes * 60).formatted(.units(allowed: [.hours, .minutes], width: .abbreviated)))
        }
        if let rating = (detail?.contentRating ?? entry.presentation?.contentRating ?? "").split(separator: "/").last, !rating.isEmpty { parts.append(String(rating)) }
        return parts.joined(separator: "  ·  ")
    }

    private var loadedPage: some View {
        Group {
            if connectionIsCurrent { page }
            else { ContentUnavailableView("This server is unavailable for this profile", systemImage: "play.tv") }
        }
        .environment(\.colorScheme, .dark)
        .applePersonalBackground(artworkPalette: palette)
        .toolbar(.hidden, for: .navigationBar)
        .preference(key: PhoneNavigationHiddenKey.self, value: true)
        .tint(SVColor.amber)
        .task(id: liveConnectionID) {
            detail = nil; enriched = nil; serverDetailsLoaded = false; trackSelection = ServerDetailTrackSelection()
            await load()
        }
        .task(id: enrichmentKey) { await enrich() }
        .task(id: "supplemental|\(liveConnectionID)|\(loadRevision)|\(serverDetailsLoaded)") {
            guard provider == "plex", serverDetailsLoaded, connectionIsCurrent else { return }
            let request = loadRevision, owner = features.owner()
            let value = try? await service.detail(provider: provider, serverUrl: server, id: entry.id)
            guard !Task.isCancelled, request == loadRevision, owner == features.owner(), connectionIsCurrent, let value else { return }
            extraTrailers = value.trailers; relatedShelves = value.related
            ServerLibraryDetailSnapshots.put(value, scope: liveConnectionID)
        }
        .task(id: "trailers|" + enrichmentKey) {
            guard provider != "plex", detail != nil, connectionIsCurrent else { return }
            let values = try? await service.trailers(provider: provider, serverUrl: server, id: entry.id)
            if !Task.isCancelled && connectionIsCurrent { extraTrailers = values ?? [] }
        }
        .task(id: "related|" + enrichmentKey) {
            guard provider != "plex", detail != nil, connectionIsCurrent else { return }
            let values = try? await service.related(provider: provider, serverUrl: server, id: entry.id)
            if !Task.isCancelled && connectionIsCurrent { relatedShelves = values ?? [] }
        }
    }

    var body: some View {
        loadedPage
        .modifier(ServerLibraryDownloadPresentation(store: downloadStore))
        .task(id: "personalRating|" + enrichmentKey + "|\(media?.tmdbId?.intValue ?? 0)") {
            guard detail?.supportsServerRating == false, let media else { return }
            let value = try? await service.personalRating(item: media)
            if !Task.isCancelled && connectionIsCurrent { userRating = value?.intValue }
        }
        .task(id: "showAction|" + liveConnectionID + "|" + (entry.showEntry()?.id ?? "")) {
            guard entry.isSeriesChild, connectionIsCurrent, let show = entry.showEntry() else { return }
            let value = try? await service.coreDetail(provider: provider, serverUrl: server, id: show.id)
            guard !Task.isCancelled, connectionIsCurrent else { return }
            showMedia = value?.mediaItem
            if let seed = showMedia { actions.loadExtensionDetail(AppleCatalogueDetail.shared.encode(item: seed)) }
        }
        .onDisappear { playbackTask?.cancel(); actionTask?.cancel() }
        .task(id: actions.state.mediaItem?.id) { await actions.inspectLibraryCopies() }
        .onReceive(actions.$watchlistMessage) { message in
            if let message, message != "Added to watchlist.", message != "Removed from watchlist." { actionError = message }
        }
        .sheet(item: $sheet, onDismiss: {
            selectedTrailer = nil
            if let route = trailerPlayback {
                trailerPlayback = nil
                iOSPlaybackSession.shared.present(url: route.url, title: route.title)
            }
            if let pendingEntry { self.pendingEntry = nil; selectEntry(pendingEntry) }
        }) { active in
            sheetContent(active)
                .presentationDetents(detents(active))
                .presentationDragIndicator(.visible).presentationCornerRadius(28)
                .environment(\.colorScheme, .dark).tint(SVColor.amber)
        }
        .sheet(isPresented: $showPlaybackAccess) { NavigationStack { AppleSubscriptionView() } }
        .sheet(item: $devicePlayback) { playback in
            ApplePremiumFeature(.playback) { SyncDevicePickerSheet(playback: playback) }
        }
        .sheet(isPresented: $showSourcePicker, onDismiss: finishSourceSelection) {
            ApplePremiumFeature(.playback) {
                DetailStreamPickerView(wrapper: actions, onDismiss: { showSourcePicker = false },
                    devicePlayback: PairedDevicePlayback(item: actionMedia), playbackSeason: sourceSeason,
                    playbackEpisode: sourceEpisode, onPlayPlex: provider == "plex" ? { showSourcePicker = false; play() } : nil)
            }
        }
        .onChange(of: actions.state.resolvedStream?.url) { _, url in
            guard showSourcePicker, let url, !url.isEmpty else { return }
            let native = actions.state.resolvedStream?.transcodeUrls?.hls ?? url
            queueSourcePlayback(url: native, fallback: native == url ? "" : url)
            actions.clearResolvedStream()
        }
        .onChange(of: actions.state.usenetPlaybackIntent?.url) { _, url in
            guard showSourcePicker, let url, !url.isEmpty else { return }
            queueSourcePlayback(url: url)
            actions.consumeUsenetPlaybackIntent()
        }
        .alert("Library", isPresented: Binding(get: { actionError != nil }, set: { if !$0 { actionError = nil } })) {
            Button("OK", role: .cancel) { actionError = nil }
        } message: { AppleUIText(actionError ?? "") }
    }

    private func detents(_ active: ServerDetailSheet) -> Set<PresentationDetent> {
        if active == .trailer { return [.large] }
        if active == .navigation { return [.fraction(0.75), .large] }
        return [.medium, .large]
    }

    private var page: some View {
        GeometryReader { viewport in
            ScrollViewReader { scroll in
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    ServerDetailHero(entry: title, media: media, logo: detail?.logo ?? entry.presentation?.logo, scope: connectionID,
                        height: entry.isSeriesChild ? min(390, max(280, min(viewport.size.width * 0.82, viewport.size.height * 0.42))) : min(620, max(380, min(viewport.size.width * 1.15, viewport.size.height * 0.66))),
                        scrollSpace: Self.scrollSpace, separatedTitle: entry.isSeriesChild, onPalette: { palette = $0 })
                        .onGeometryChange(for: Bool.self) { geometry in
                            geometry.frame(in: .named(Self.scrollSpace)).maxY < 90
                        } action: { compactTitle = $0 }
                    VStack(alignment: .leading, spacing: 16) {
                        if entry.isSeriesChild { seriesHeading }
                        if entry.type != "season" { headingMetadata }
                        if offline.record(entry: title, provider: provider, server: server) != nil {
                            AppleOfflineMark(containsEpisodes: title.type == "show" || title.type == "season")
                                .accessibilityIdentifier("library.server.downloaded")
                        }
                        HStack(spacing: 12) {
                            primaryAction
                            if ["movie", "show", "season", "episode"].contains(title.type) {
                                ServerLibraryDownloadControl(entry: title, provider: provider, server: server, connectionID: connectionID, store: downloadStore)
                                    .disabled(!serverDetailsLoaded)
                            }
                        }
                        actionRow
                        VStack(alignment: .leading, spacing: 0) {
                            ServerDetailInfoRow(title: "Server", value: serverName == serverTitle ? serverName : "\(serverName) · \(serverTitle)")
                            if !isContainer, let detail {
                                ServerDetailTrackControls(detail: detail, selection: $trackSelection)
                            }
                        }
                        synopsis
                        if loading && !serverDetailsLoaded { ProgressView("Loading server details…").frame(maxWidth: .infinity) }
                        if let loadError {
                            VStack(alignment: .leading, spacing: 8) {
                                Text(loadError).font(.callout).foregroundStyle(.secondary)
                                Button("Try again") { Task { await load() } }
                            }
                        }
                        if let detail { information(detail) }
                    }.padding(.horizontal, 20).padding(.top, 8).padding(.bottom, 40)
                        .frame(maxWidth: 900).frame(maxWidth: .infinity)
                }
            }
            .coordinateSpace(name: Self.scrollSpace)
            .ignoresSafeArea(.container, edges: .top)
            .refreshable { await load() }
            .overlay(alignment: .top) { topControls }
            .onChange(of: contentsScrollRequest) { _, _ in
                withAnimation { scroll.scrollTo("library.server.contents", anchor: UnitPoint(x: 0, y: 0.15)) }
            }
            }
        }
    }

    private var topControls: some View {
        HStack(spacing: 12) {
            Button(action: back) {
                Image(systemName: entry.type == "season" || entry.type == "episode" ? "chevron.left" : "xmark").font(.title3).frame(width: 44, height: 44)
                    .background(.ultraThinMaterial, in: Circle())
            }.accessibilityLabel("Close details").accessibilityIdentifier("library.server.back")
            Spacer(minLength: 0)
            if compactTitle { Text(title.title).font(.headline).lineLimit(1).accessibilityIdentifier("library.server.compactTitle") }
            Spacer(minLength: 0)
        }.foregroundStyle(.white).padding(.horizontal, 18).padding(.vertical, 6)
            .background { if compactTitle { Rectangle().fill(.ultraThinMaterial).ignoresSafeArea(edges: .top) } }
    }

    private var headingMetadata: some View {
        VStack(spacing: 10) {
            if !metadata.isEmpty { Text(metadata).font(.subheadline).foregroundStyle(.secondary) }
            if !entry.isSeriesChild, let genres = detail?.genres ?? media?.genres.map(\.name), !genres.isEmpty {
                Text(genres.joined(separator: ", ")).font(.subheadline).foregroundStyle(.secondary)
            }
            if entry.type != "season", let media, media.ratings != nil {
                ServerDetailRatingRow(item: media).frame(maxWidth: .infinity)
            } else if entry.type != "season", (detail?.rating ?? entry.presentation?.rating) != nil || (detail?.audienceRating ?? entry.presentation?.audienceRating) != nil {
                HStack(spacing: 18) {
                    if let score = detail?.rating ?? entry.presentation?.rating { Label("\(serverTitle) \(score.doubleValue, specifier: "%.1f")", systemImage: "star.fill") }
                    if let score = detail?.audienceRating ?? entry.presentation?.audienceRating { Label("\(score.doubleValue, specifier: "%.1f")", systemImage: "person.2.fill") }
                }.font(.subheadline).foregroundStyle(.secondary)
            }
        }.multilineTextAlignment(.center).frame(maxWidth: .infinity)
    }

    private var seriesHeading: some View {
        VStack(spacing: 10) {
            Text(showName).font(.title2.weight(.bold)).multilineTextAlignment(.center).accessibilityIdentifier("library.server.showTitle")
            if title.showEntry() != nil, title.type == "season" || title.parentId != nil {
                Button { sheet = .navigation } label: {
                    HStack(spacing: 5) { Text(title.title).lineLimit(2); Image(systemName: "chevron.down").font(.caption) }
                        .font(.headline).foregroundStyle(.secondary)
                }.buttonStyle(.plain).accessibilityIdentifier("library.server.seriesSelector")
            } else { Text(title.title).font(.headline).foregroundStyle(.secondary) }
        }.frame(maxWidth: .infinity).padding(.top, 2)
    }

    @ViewBuilder private var primaryAction: some View {
        if entry.type == "season" {
            Button { if let seasonPlayEntry { play(child: seasonPlayEntry) } } label: {
                Label(opening ? "Opening…" : "Watch", systemImage: "play.fill").font(.headline).frame(maxWidth: .infinity).padding(.vertical, 8)
            }.buttonStyle(.borderedProminent).tint(SVColor.amber).foregroundStyle(.black)
                .disabled(opening || seasonPlayEntry == nil).accessibilityIdentifier("library.server.watch")
        } else if entry.type == "show" {
            Button { contentsScrollRequest += 1 } label: {
                Label(entry.type == "show" ? "View seasons" : "View episodes", systemImage: "rectangle.stack")
                    .font(.headline).frame(maxWidth: .infinity).padding(.vertical, 8)
            }.buttonStyle(.borderedProminent).tint(SVColor.amber).foregroundStyle(.black).accessibilityIdentifier("library.server.showContents")
        } else if isContainer {
            NavigationLink { ServerLibraryScreen(provider: provider, serverUrl: server, parent: title) } label: {
                Label(entry.type == "show" ? "Browse seasons" : "Browse episodes", systemImage: "rectangle.stack")
                    .font(.headline).frame(maxWidth: .infinity).padding(.vertical, 8)
            }.buttonStyle(.borderedProminent).tint(SVColor.amber).foregroundStyle(.black)
        } else {
            Button { play() } label: {
                HStack(spacing: 10) {
                    if opening { ProgressView().tint(.black) } else { Image(systemName: "play.fill") }
                    AppleUIText(opening ? "Opening…" : "Watch")
                }.font(.headline).frame(maxWidth: .infinity).padding(.vertical, 8)
            }.buttonStyle(.borderedProminent).tint(SVColor.amber).foregroundStyle(.black)
                .disabled(opening).accessibilityIdentifier("library.server.watch")
        }
    }

    @ViewBuilder private var actionRow: some View {
        HStack(alignment: .top, spacing: 8) {
            ServerDetailAction(title: actions.inWatchlist ? "In Watchlist" : entry.isSeriesChild ? "Add Show to Watchlist" : "Watchlist", symbol: actions.inWatchlist ? "bookmark.fill" : "bookmark",
                selected: actions.inWatchlist, identifier: "library.server.watchlist", action: actions.toggleWatchlist).disabled(actionMedia == nil || (actionMedia?.tmdbId == nil && actionMedia?.imdbId == nil))
            ServerDetailAction(title: actions.isFavorite ? "Favorited" : "Favorite",
                symbol: actions.isFavorite ? "heart.fill" : "heart", selected: actions.isFavorite,
                identifier: "library.server.favorite", action: actions.toggleFavorite).disabled(actionMedia == nil)
            if entry.type != "folder" { ServerDetailAction(title: "Trailer", symbol: "film", identifier: "library.server.trailer") {
                selectedTrailer = nil
                sheet = .trailer
            } }
            ServerDetailAction(title: userRating.map { "\($0)/10" } ?? "Rate", symbol: userRating == nil ? "star.bubble" : "star.bubble.fill",
                selected: userRating != nil, identifier: "library.server.rate") { sheet = .rating }.disabled(!serverDetailsLoaded || saving)
            ServerDetailAction(title: watched ? "Watched" : "Mark watched", symbol: watched ? "checkmark.circle.fill" : "checkmark.circle",
                selected: watched, identifier: "library.server.watched") { setWatched(!watched) }.disabled(!serverDetailsLoaded || saving)
        }.buttonStyle(.plain)
        if canChooseSource || PairedDevicePlayback(item: actionMedia) != nil {
            HStack(spacing: 16) {
                if canChooseSource {
                    Button {
                        guard AppleFeatureAccess.allowed else { showPlaybackAccess = true; return }
                        showSourcePicker = true
                        actions.browseSources(season: sourceSeason, episode: sourceEpisode)
                    } label: { AppleUILabel("Choose source", systemImage: "list.bullet") }
                }
                if let playback = PairedDevicePlayback(item: actionMedia) {
                    Button { devicePlayback = playback } label: { AppleUILabel("Play on device", systemImage: "airplay.video") }
                }
            }.font(.subheadline)
        }
    }

    private func queueSourcePlayback(url: String, fallback: String = "") {
        sourceRoute = (url, fallback, AppleViewModels.shared.playback().begin(state: actions.state))
        showSourcePicker = false
    }

    private func finishSourceSelection() {
        actions.dismissStreamPicker()
        guard let route = sourceRoute else { return }
        sourceRoute = nil
        guard connectionIsCurrent, AppleFeatureAccess.allowed else { return }
        router.navigate(to: .player(streamUrl: route.url, title: actionMedia?.title ?? title.title,
            fallbackUrl: route.fallback, playbackToken: route.token))
    }

    @ViewBuilder private var synopsis: some View {
        let summary = media?.overview.flatMap { $0.isEmpty ? nil : $0 } ?? detail?.summary ?? entry.summary
        if !summary.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                Text(summary).font(.body).foregroundStyle(.primary).lineLimit(expandedSynopsis ? nil : entry.type == "season" ? 3 : 4)
                    .accessibilityIdentifier("library.server.synopsis")
                Button(expandedSynopsis ? "Less" : "More") { expandedSynopsis.toggle() }.font(.subheadline.weight(.medium))
            }
        }
    }

    private func information(_ detail: PlexLibraryDetail) -> some View {
        VStack(alignment: .leading, spacing: 28) {
            if !detail.directors.isEmpty {
                Text("Directed by \(detail.directors.joined(separator: ", "))").font(.subheadline).foregroundStyle(.secondary)
            }
            if entry.type == "show" || entry.type == "season" {
                ServerLibraryChildrenSection(parent: title, provider: provider, server: server, scope: connectionID,
                    revision: loadRevision.uuidString, playEpisode: { play(child: $0) }, openEntry: openEntry, downloads: downloadStore, episodesLoaded: { seasonPlayEntry = $0.first(where: { !$0.watched }) ?? $0.first })
            }
            if !detail.cast.isEmpty {
                VStack(alignment: .leading, spacing: 16) {
                    Text("Cast & Crew").font(.title3.weight(.semibold)).accessibilityAddTraits(.isHeader)
                    ScrollView(.horizontal, showsIndicators: false) {
                        LazyHStack(alignment: .top, spacing: 16) {
                            ForEach(Array(detail.cast.enumerated()), id: \.offset) { _, person in
                                let matched = media?.cast.first { $0.name.compare(person.name, options: [.caseInsensitive, .diacriticInsensitive]) == .orderedSame }
                                if person.id != nil {
                                    NavigationLink { ServerLibraryScreen(provider: provider, serverUrl: server, person: person) } label: {
                                        ServerDetailActor(person: person, publicURL: matched?.profileUrl, scope: connectionID)
                                    }.buttonStyle(.plain)
                                } else if let matched {
                                    Button { router.navigate(to: .person(personId: matched.id)) } label: {
                                        ServerDetailActor(person: person, publicURL: matched.profileUrl, scope: connectionID)
                                    }.buttonStyle(.plain)
                                } else { ServerDetailActor(person: person, scope: connectionID) }
                            }
                        }
                    }.accessibilityIdentifier("library.server.cast")
                }
            }
            if hasTrailers { trailerShelf(detail) }
            VStack(alignment: .leading, spacing: 12) {
                Text("Ratings & Reviews").font(.title3.weight(.semibold)).accessibilityAddTraits(.isHeader)
                Button(userRating.map { "Your rating: \($0)/10" } ?? "Rate this title") { sheet = .rating }
                if let imdb = media?.imdbId, imdb.range(of: "^tt[0-9]+$", options: .regularExpression) != nil,
                   let url = URL(string: "https://www.imdb.com/title/\(imdb)/reviews/") {
                    Link("Read IMDb reviews", destination: url)
                }
            }.font(.subheadline)
            ForEach(Array((detail.related + relatedShelves).enumerated()), id: \.offset) { _, shelf in
                VStack(alignment: .leading, spacing: 14) {
                    Text(shelf.title).font(.title3.weight(.semibold)).accessibilityAddTraits(.isHeader)
                    ScrollView(.horizontal, showsIndicators: false) {
                        LazyHStack(alignment: .top, spacing: 12) {
                            ForEach(shelf.entries, id: \.id) { item in
                                NavigationLink { ServerLibraryDetailScreen(entry: item, server: server, connectionID: connectionID, provider: provider) } label: {
                                    PlexLibraryPosterCard(entry: item, scope: connectionID, provider: provider, server: server).frame(width: 120)
                                }.buttonStyle(.plain)
                            }
                        }
                    }
                }
            }
        }
    }

    private func trailerShelf(_ detail: PlexLibraryDetail) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("Trailers & Extras").font(.title3.weight(.semibold)).accessibilityAddTraits(.isHeader)
            if let key = media?.trailerKey {
                Button { selectedTrailer = key; sheet = .trailer } label: { Label("Watch trailer", systemImage: "play.rectangle.fill") }
            }
            if !trailers.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(alignment: .top, spacing: 12) {
                        ForEach(trailers, id: \.id) { trailer in
                            Button { openTrailer(trailer) } label: {
                                VStack(alignment: .leading, spacing: 8) {
                                    ServerLibraryArtworkView(artwork: trailer.image, scope: connectionID)
                                        .frame(width: 240, height: 135).clipShape(RoundedRectangle(cornerRadius: 10))
                                        .overlay { Image(systemName: "play.circle.fill").font(.largeTitle).foregroundStyle(.white) }
                                    Text(trailer.title).font(.subheadline).lineLimit(2)
                                }.frame(width: 240, alignment: .leading)
                            }.buttonStyle(.plain)
                        }
                    }
                }
            }
        }
    }

    @ViewBuilder private func sheetContent(_ active: ServerDetailSheet) -> some View {
        switch active {
        case .navigation:
            ServerSeriesPicker(entry: title, provider: provider, server: server, scope: connectionID) {
                pendingEntry = $0; sheet = nil
            }
        case .rating:
            ServerRatingPicker(rating: userRating, saving: saving, select: setRating)
        case .trailer:
            if let selectedTrailer {
                TrailerPlayerSheet(videoID: selectedTrailer,
                    searchURL: PhoneTitleTrailerSheet.youtubeSearchURL(name: trailerName, year: trailerYear))
            } else {
                PhoneTitleTrailerSheet(item: actionMedia, name: trailerName, year: trailerYear,
                    language: preferences.state.appLanguage.code, initialTrailers: knownServerTrailers,
                    loadTrailers: findTrailers, playServerTrailer: { trailerPlayback = $0 })
            }
        }
    }

    private func findTrailers() async -> [PhoneServerTrailer] {
        guard connectionIsCurrent, let trailerServer, knownServerTrailers.isEmpty else { return [] }
        let id = entry.isSeriesChild ? entry.showEntry()?.id : entry.id
        guard let id else { return [] }
        let clips = (try? await service.trailers(provider: provider, serverUrl: server, id: id)) ?? []
        return clips.map { PhoneServerTrailer(server: trailerServer, trailer: $0) }
    }

    private func load() async {
        guard connectionIsCurrent else { return }
        if detail == nil, let cached = ServerLibraryDetailSnapshots.get(scope: liveConnectionID, id: entry.id) { apply(cached, complete: true) }
        let request = UUID(); loadRevision = request
        let owner = features.owner()
        loading = true; loadError = nil
        do {
            if detail == nil, let preview = try await service.preview(provider: provider, serverUrl: server, id: entry.id) {
                guard !Task.isCancelled, loadRevision == request, owner == features.owner(), connectionIsCurrent else { return }
                apply(preview, complete: false)
            }
            let value = try await service.coreDetail(provider: provider, serverUrl: server, id: entry.id)
            guard !Task.isCancelled, loadRevision == request, owner == features.owner(), connectionIsCurrent else { return }
            if let value {
                ServerLibraryDetailSnapshots.put(value, scope: liveConnectionID)
                apply(value, complete: true)
            } else {
                detail = nil
                ServerLibraryDetailSnapshots.remove(scope: liveConnectionID, id: entry.id)
                loadError = "This title is no longer available on this server."
            }
        } catch {
            guard !Task.isCancelled, loadRevision == request, owner == features.owner(), connectionIsCurrent else { return }
            loadError = "Couldn’t load server details. Try again."
        }
        loading = false
    }

    private func apply(_ value: ServerLibraryDetail, complete: Bool) {
        detail = value
        if complete { serverDetailsLoaded = true }
        if complete && !initialized {
            userRating = value.supportsServerRating ? value.userRating.flatMap { $0.doubleValue > 0 ? Int($0.doubleValue.rounded()) : nil } : actions.state.userRating?.intValue
            watched = value.watched; initialized = true
        }
        if !entry.isSeriesChild, let seed = value.mediaItem { actions.loadExtensionDetail(AppleCatalogueDetail.shared.encode(item: seed)) }
    }

    private func enrich() async {
        guard connectionIsCurrent, let seed = seedMedia else { return }
        if !entry.isSeriesChild { actions.loadExtensionDetail(AppleCatalogueDetail.shared.encode(item: seed)) }
        let owner = features.owner(), key = enrichmentKey
        let value = try? await service.enrich(seed: seed, language: preferences.state.appLanguage.code)
        guard !Task.isCancelled, owner == features.owner(), key == enrichmentKey, connectionIsCurrent, let value else { return }
        enriched = value
        if !entry.isSeriesChild { actions.loadExtensionDetail(AppleCatalogueDetail.shared.encode(item: value)) }
    }

    private func setRating(_ rating: Int?) {
        performAction {
            if detail?.supportsServerRating == true {
                try await service.rate(provider: provider, serverUrl: server, id: entry.id, rating: rating.map { KotlinInt(value: Int32($0)) })
            } else {
                guard let media, media.tmdbId != nil else { actionError = "A matching metadata identity is needed to save a personal rating."; return }
                try await service.ratePersonal(item: media, rating: rating.map { KotlinInt(value: Int32($0)) })
            }
            guard connectionIsCurrent else { return }
            ServerLibraryDetailSnapshots.remove(scope: liveConnectionID, id: entry.id)
            userRating = rating; sheet = nil
        }
    }

    private func setWatched(_ value: Bool) {
        performAction {
            try await service.watched(provider: provider, serverUrl: server, id: entry.id, value: value)
            guard connectionIsCurrent else { return }
            ServerLibraryDetailSnapshots.remove(scope: liveConnectionID, id: entry.id)
            watched = value
            if entry.type == "movie" || entry.type == "show" {
                if value { actions.viewModel.markWatched() } else { actions.viewModel.markUnwatched() }
            }
        }
    }

    private func performAction(_ operation: @escaping @MainActor () async throws -> Void) {
        guard !saving, connectionIsCurrent else { return }
        let owner = features.owner(); saving = true
        actionTask = Task { @MainActor in
            defer { saving = false }
            do { try await operation() }
            catch { if !Task.isCancelled, owner == features.owner(), connectionIsCurrent { actionError = "Couldn’t save this library change. Try again." } }
        }
    }

    private func openTrailer(_ trailer: ServerLibraryTrailer) {
        if let key = trailer.videoKey { selectedTrailer = key; sheet = .trailer }
        else { sheet = nil; play(trailer: trailer) }
    }

    private func play(trailer: PlexLibraryTrailer? = nil, child: ServerLibraryEntry? = nil) {
        guard AppleFeatureAccess.allowed else { showPlaybackAccess = true; return }
        guard !opening else { return }
        let target = child.map { title.type == "season" ? $0.withParent(parent: title) : $0 } ?? title
        let local = trailer == nil && (target.type == "movie" || target.type == "episode")
            ? offline.record(entry: target, provider: provider, server: server) : nil
        guard local != nil || connectionIsCurrent else { return }
        let owner = features.owner(); opening = true
        playbackTask = Task { @MainActor in
            defer { opening = false }
            do {
                if let local {
                    let playback = try await DownloadCatalogueViewModelWrapper().playback(downloadID: local.id)
                    guard !Task.isCancelled, owner == features.owner() else { return }
                    router.playOffline(playback)
                    return
                }
                let route: ServerLibraryPlayback?
                let selection = trailer == nil && child == nil ? trackSelection : ServerDetailTrackSelection()
                route = try await service.playbackVersion(provider: provider, serverUrl: server, id: trailer?.id ?? child?.id ?? entry.id,
                    versionId: selection.versionID, audioId: selection.audioID, subtitleId: selection.subtitleID,
                    preferNativeHdr10: true)
                guard !Task.isCancelled, owner == features.owner(), connectionIsCurrent, AppleFeatureAccess.allowed else { return }
                guard let route, features.stageServerLibraryPlayback(route: route, expectedOwner: owner) else {
                    actionError = "This title isn’t available on this server."; return
                }
                let tracks = AppleInitialTrackSelection(audioIndex: route.initialAudioIndex?.intValue,
                    subtitleIndex: route.initialSubtitleIndex?.intValue, subtitlesEnabled: route.subtitlesEnabled?.boolValue)
                let selected = child ?? title
                let subtitleIdentity = trailer == nil ? ApplePlaybackIdentity(mediaId: actionMedia?.id ?? selected.id,
                    title: selected.isSeriesChild ? selected.showTitle ?? showName : selected.title,
                    imdbId: actionMedia?.imdbId, mediaType: selected.type == "movie" ? .movie : .series,
                    season: selected.isSeriesChild ? selected.seasonNumber : nil,
                    episode: selected.type == "episode" ? selected.index : nil, continuationToken: nil,
                    tmdbId: actionMedia?.tmdbId, year: actionMedia?.year,
                    libraryProvider: provider, libraryServerUrl: server,
                    libraryEntryId: selected.isSeriesChild ? selected.showEntry()?.id : selected.id) : nil
                ServerPauseTitle.stage(subtitleIdentity, item: actionMedia ?? media, artwork: detail?.logo ?? entry.presentation?.logo, scope: connectionID)
                iOSPlaybackSession.shared.present(url: route.url, title: trailer?.title ?? child?.title ?? title.title,
                    initialTracks: tracks, subtitleIdentity: subtitleIdentity)
            } catch {
                guard !Task.isCancelled, owner == features.owner() else { return }
                if local != nil {
                    actionError = error.localizedDescription
                    offline.refresh()
                } else if connectionIsCurrent {
                    actionError = "Couldn’t play from this server. Check the connection and selected tracks, then try again."
                }
            }
        }
    }
}

enum ServerDetailSheet: String, Identifiable {
    case rating, trailer, navigation
    var id: String { rawValue }
}

typealias PlexLibraryDetailScreen = ServerLibraryDetailScreen
