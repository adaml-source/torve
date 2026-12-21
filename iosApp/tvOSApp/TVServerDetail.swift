import SwiftUI
import shared

@MainActor private enum TVServerDetailSnapshots {
    private struct Value { let detail: ServerLibraryDetail; let date: Date }
    private static var values: [String: Value] = [:]
    static func get(_ id: String, scope: String) -> ServerLibraryDetail? {
        guard let value = values[scope + "|" + id], Date().timeIntervalSince(value.date) < 120 else { return nil }
        return value.detail
    }
    static func put(_ value: ServerLibraryDetail, scope: String) {
        values[scope + "|" + value.entry.id] = Value(detail: value, date: Date())
        if values.count > 24, let oldest = values.min(by: { $0.value.date < $1.value.date })?.key { values.removeValue(forKey: oldest) }
    }
    static func remove(_ id: String, scope: String) { values.removeValue(forKey: scope + "|" + id) }
}

private enum TVServerPanel: String, Identifiable {
    case audio, subtitles, rating, trailers
    var id: String { rawValue }
}
private struct TVServerPlayback: Identifiable {
    let id = UUID()
    let route: ServerLibraryPlayback
    let title: String
    let tracks: AppleInitialTrackSelection
    let identity: ApplePlaybackIdentity?
}

/// Server-owned presentation is immediately usable; optional metadata never blocks the page.
struct TVServerDetail: View {
    let entry: ServerLibraryEntry
    let connection: ServerLibraryConnection
    let connectionScope: String
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var family = AppleFamilyStore.shared
    @ObservedObject private var ratingConfiguration = ExtensionCardRatingsConfiguration.shared
    @StateObject private var actions = DetailViewModelWrapper()
    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var detail: ServerLibraryDetail?
    @State private var enriched: MediaItem?
    @State private var showMedia: MediaItem?
    @State private var trailers: [ServerLibraryTrailer] = []
    @State private var related: [ServerLibraryShelf] = []
    @State private var loadedCore = false
    @State private var loading = true
    @State private var loadError: String?
    @State private var refresh = 0
    @State private var audio: String?
    @State private var subtitle = "off"
    @State private var watched = false
    @State private var userRating: Int?
    @State private var saving = false
    @State private var opening = false
    @State private var actionError: String?
    @State private var panel: TVServerPanel?
    @State private var panelReturnFocus = "watch"
    @State private var navigationReturnFocus: String?
    @State private var youtube: String?
    @State private var playback: TVServerPlayback?
    @State private var needsAccess = false
    @State private var picked: ServerLibraryEntry?
    @State private var person: ServerLibraryPerson?
    @State private var firstChild: ServerLibraryEntry?
    @State private var expanded = false
    @State private var actionTask: Task<Void, Never>?
    @State private var playTask: Task<Void, Never>?
    @FocusState private var focus: String?
    private var features: AppleNativeFeatures { AppleViewModels.shared.nativeFeatures() }
    private var library: ServerLibrary { AppleViewModels.shared.resolve(name: "ServerLibrary") as! ServerLibrary }
    private var currentScope: String { tvServerLibraryScope(connection.provider, connection.url, preferences.state) }
    private var valid: Bool { currentScope == connectionScope && features.canOpenExternalLibrary() && preferences.state.serverLibraries.contains { $0.provider == connection.provider && $0.url == connection.url } }
    private var title: ServerLibraryEntry { detail?.entry.withNavigationFrom(seed: entry) ?? entry }
    private var seed: MediaItem? { detail?.mediaItem ?? entry.presentation?.mediaItem }
    private var media: MediaItem? { enriched ?? seed.flatMap {
        TVServerPosterMetadata.cached($0, scope: currentScope, language: preferences.state.appLanguage.code, apiKey: preferences.state.mdblistApiKey)
    } ?? seed }
    private var actionMedia: MediaItem? { entry.isSeriesChild ? showMedia : media }
    private var container: Bool { ["show", "season", "folder"].contains(entry.type) }
    private var service: TVLibraryService { TVLibraryService.allCases.first { $0.rawValue.lowercased() == connection.provider } ?? .plex }
    private var enrichmentKey: String { currentScope + "|" + entry.id + "|" + (seed?.imdbId ?? "") + "|" + (seed?.tmdbId?.stringValue ?? "") + "|" + preferences.state.appLanguage.code + "|" + ratingConfiguration.revision + "|\(preferences.state.mdblistApiKey.hashValue)" }
    private var overview: String {
        if let value = media?.overview, !value.isEmpty { return value }
        return detail?.summary ?? entry.summary
    }
    private var metadata: String { TVServerPresentation.metadata(year: title.year?.intValue,
        runtimeMinutes: detail?.durationMs.map { Int($0.int64Value / 60_000) } ?? media?.runtime?.intValue,
        certification: detail?.contentRating ?? entry.presentation?.contentRating, quality: title.quality,
        locale: Locale(identifier: preferences.state.appLanguage.code)) }

    var body: some View {
        Group {
            if valid { page }
            else { TVServiceCard(title: "Library access", message: "This server connection changed. Return to your library.", icon: "externaldrive") { Button("Back") { dismiss() } } }
        }.applePersonalBackground().toolbar(.hidden, for: .navigationBar)
        .accessibilityIdentifier("server.detail")
        .task(id: currentScope + "|\(refresh)") { await load() }
        .task(id: enrichmentKey) { await enrich() }
        .task(id: currentScope + "|show|" + (entry.showEntry()?.id ?? "")) { await loadShow() }
        .task(id: currentScope + "|extras|\(loadedCore)|\(refresh)") { if loadedCore { await loadExtras() } }
        .task(id: enrichmentKey + "|rating|\(loadedCore)") {
            guard valid, loadedCore, detail?.supportsServerRating == false, let item = actionMedia else { return }
            let value = try? await library.personalRating(item: item)
            if !Task.isCancelled && valid { userRating = value?.intValue }
        }
        .onDisappear { actionTask?.cancel(); playTask?.cancel() }
        .onReceive(actions.$watchlistMessage) { message in
            if let message, message != "Added to watchlist.", message != "Removed from watchlist." { actionError = message }
        }
        .navigationDestination(isPresented: Binding(get: { picked != nil }, set: { if !$0 { picked = nil } })) {
            if let picked { TVServerDetail(entry: picked, connection: connection, connectionScope: connectionScope) }
        }
        .navigationDestination(isPresented: Binding(get: { person != nil }, set: { if !$0 { person = nil } })) {
            if let person { TVServerLibrary(service: service, pinnedServer: connection.url, person: person) }
        }
        .onChange(of: picked) { _, value in if value == nil, let navigationReturnFocus { focus = navigationReturnFocus } }
        .onChange(of: person) { _, value in if value == nil, let navigationReturnFocus { focus = navigationReturnFocus } }
        .sheet(item: $panel, onDismiss: { focus = panelReturnFocus }) { panelContent($0) }
        .sheet(isPresented: $needsAccess) { NavigationStack { AppleSubscriptionView() } }
        .sheet(isPresented: Binding(get: { youtube != nil }, set: { if !$0 { youtube = nil } })) {
            if let youtube { TVTrailerHandoff(videoID: youtube, title: title.title) }
        }
        .fullScreenCover(item: $playback, onDismiss: { TVPlaybackSession.shared.presentationDidDismiss(); focus = "watch" }) { value in
            ApplePlayerView(url: value.route.url, title: value.title, initialTracks: value.tracks, subtitleIdentity: value.identity)
        }
        .alert("Library", isPresented: Binding(get: { actionError != nil }, set: { if !$0 { actionError = nil } })) {
            Button("OK", role: .cancel) { actionError = nil }
        } message: { Text(LocalizedStringKey(actionError ?? "")) }
    }

    private var summary: some View {
        HStack(alignment: .top, spacing: 48) {
            ServerLibraryArtworkView(artwork: title.poster, scope: currentScope, publicURL: media?.posterUrl,
                fallback: title.backdrop, identity: entry.id + "|poster")
                .frame(width: 250, height: entry.type == "episode" ? 150 : 375).clipShape(RoundedRectangle(cornerRadius: 16))
            VStack(alignment: .leading, spacing: 20) {
            TVServerTitle(title: title.title, logo: detail?.logo ?? entry.presentation?.logo, publicLogo: media?.logoUrl, scope: currentScope)
                Text(metadata).font(AppleTypography.callout).foregroundStyle(.secondary)
            if let media { AppleDetailRatings(item: media) }
            if media.map({ preferences.ratings($0, detail: true).isEmpty }) ?? true, let rating = detail?.rating {
                Text(String(format: "%@ %.1f / 10", connection.title, rating.doubleValue)).font(AppleTypography.callout)
            }
            let genres = media?.genres.map(\.name) ?? detail?.genres ?? []
                if !genres.isEmpty { Text(genres.joined(separator: "  ·  ")).font(AppleTypography.callout).foregroundStyle(.secondary) }
                if !overview.isEmpty { Text(overview).font(AppleTypography.body).lineLimit(expanded ? nil : 4).accessibilityIdentifier("server.detail.synopsis") }
            if overview.count > 260 { Button(LocalizedStringKey(expanded ? "Less" : "More")) { expanded.toggle() }.buttonStyle(AppleAccessButtonStyle(tone: .quiet, compact: true)) }
            }.frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private var page: some View {
        ScrollViewReader { scroll in
            ScrollView {
                VStack(alignment: .leading, spacing: 36) {
                    HStack {
                        Button { dismiss() } label: { Label("Back", systemImage: "chevron.left") }.accessibilityIdentifier("server.detail.back")
                        if entry.isSeriesChild, let show = entry.showEntry() { Button(show.title) { picked = show } }
                        Spacer()
                    }.focusSection()
                    summary
                    actionRow(scroll: scroll)
                    if loading && !loadedCore { ProgressView("Loading server details…").accessibilityIdentifier("server.detail.loading") }
                    if let loadError { Text(LocalizedStringKey(loadError)); Button("Try again") { refresh += 1 } }
                    if let detail {
                        if !container && loadedCore { trackControls(detail) }
                        if let video = detail.video, !video.isEmpty { Text(video).font(AppleTypography.caption).foregroundStyle(.secondary) }
                        if !detail.directors.isEmpty { Text(detail.directors.joined(separator: " · ")).font(AppleTypography.callout) }
                        if !detail.cast.isEmpty { cast(detail.cast) }
                    }
                    if entry.type == "show" || entry.type == "season" {
                        TVServerChildren(parent: title, connection: connection, scope: currentScope, open: { navigationReturnFocus = "child." + $0.id; picked = $0 }, focus: $focus,
                            firstLoaded: { firstChild = $0 }).id("contents")
                    }
                    if !trailers.isEmpty {
                        Text("Trailers & Extras").font(AppleTypography.title2)
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 24) { ForEach(trailers, id: \.id) { trailer in
                                Button { openTrailer(trailer) } label: {
                                    TVServerArtworkTile(artwork: trailer.image, title: trailer.title, scope: currentScope)
                                }.buttonStyle(TVServerPosterStyle()).accessibilityIdentifier("server.trailer." + trailer.id)
                            } }.padding(8)
                        }.focusSection()
                    }
                    ForEach(Array(related.enumerated()), id: \.offset) { shelfIndex, shelf in
                        Text(shelf.title).font(AppleTypography.title2)
                        ScrollView(.horizontal, showsIndicators: false) {
                            LazyHStack(alignment: .top, spacing: 24) { ForEach(shelf.entries, id: \.id) { value in
                                Button { navigationReturnFocus = "related.\(shelfIndex)." + value.id; picked = value } label: { TVServerPoster(entry: value, scope: currentScope, serverTitle: connection.title).frame(width: 210) }
                                    .buttonStyle(TVServerPosterStyle()).focused($focus, equals: "related.\(shelfIndex)." + value.id)
                            } }.padding(8)
                        }.focusSection()
                    }
                }.padding(TVLayout.pageInset)
                .background(alignment: .topTrailing) {
                GeometryReader { geometry in
                    let position = geometry.frame(in: .named("server.detail.viewport")).minY
                    let parallax = reduceMotion ? 0 : min(780, max(0, -position)) * 0.30
                    ServerLibraryArtworkView(artwork: title.backdrop ?? title.poster, scope: currentScope, publicURL: media?.backdropUrl,
                        fallback: title.poster, identity: entry.id + "|backdrop")
                        .frame(width: geometry.size.width, height: 780).opacity(0.45)
                        .overlay(LinearGradient(colors: [AppleAccessTheme.background.opacity(0.7), .clear], startPoint: .leading, endPoint: .trailing))
                        .mask(LinearGradient(colors: [.black, .clear], startPoint: .top, endPoint: .bottom))
                        .offset(y: parallax)
                        .tvServerBackdropProbe(position: position, offset: parallax)
                }.allowsHitTesting(false)
            }
            }.coordinateSpace(name: "server.detail.viewport")
        }.buttonStyle(AppleAccessButtonStyle(compact: true)).onAppear { if focus == nil { focus = "watch" } }
    }

    private func actionRow(scroll: ScrollViewProxy) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 20) {
                Button {
                    if entry.type == "show" { scroll.scrollTo("contents", anchor: .top); if let firstChild { focus = "child." + firstChild.id } }
                    else { play(child: entry.type == "season" ? firstChild : nil) }
                } label: { AppleUILabel(entry.type == "show" ? "Seasons" : "Watch", systemImage: entry.type == "show" ? "rectangle.stack" : "play.fill") }
                    .buttonStyle(AppleAccessButtonStyle(tone: .primary)).focused($focus, equals: "watch")
                    .disabled(opening || container && firstChild == nil).accessibilityIdentifier("library.server.watch")
                Button(action: actions.toggleWatchlist) { AppleUILabel(actions.inWatchlist ? "In Watchlist" : "Watchlist", systemImage: actions.inWatchlist ? "bookmark.fill" : "bookmark") }
                    .disabled(actionMedia == nil || actionMedia?.tmdbId == nil && actionMedia?.imdbId == nil).accessibilityIdentifier("library.server.watchlist")
                Button(action: actions.toggleFavorite) { AppleUILabel(actions.isFavorite ? "Favorited" : "Favorite", systemImage: actions.isFavorite ? "heart.fill" : "heart") }
                    .disabled(actionMedia == nil).accessibilityIdentifier("library.server.favorite")
                if !entry.isSeriesChild && (!trailers.isEmpty || media?.trailerKey != nil) {
                    Button { if let first = trailers.first { openTrailer(first) } else { youtube = media?.trailerKey } } label: { Label("Trailer", systemImage: "film") }
                        .accessibilityIdentifier("library.server.trailer")
                }
                if loadedCore && TVServerPresentation.canRate(serverRating: detail?.supportsServerRating == true, tmdbID: actionMedia?.tmdbId?.intValue) {
                    Button { panelReturnFocus = "rating"; panel = .rating } label: { AppleUILabel(userRating.map { "\($0)/10" } ?? "Rate", systemImage: "star.bubble") }
                        .disabled(saving).focused($focus, equals: "rating").accessibilityIdentifier("library.server.rate")
                }
                Button { setWatched(!watched) } label: { AppleUILabel(watched ? "Watched" : "Mark watched", systemImage: watched ? "checkmark.circle.fill" : "checkmark.circle") }
                    .disabled(!loadedCore || saving).accessibilityIdentifier("library.server.watched")
            }.padding(8)
        }.focusSection()
    }
    private func trackControls(_ detail: ServerLibraryDetail) -> some View {
        HStack(spacing: 24) {
            if !detail.audioOptions.isEmpty {
                Button { panelReturnFocus = "audio"; panel = .audio } label: { AppleUILabel(detail.audioOptions.first { $0.id == audio }?.title ?? "Default", systemImage: "speaker.wave.2") }
                    .focused($focus, equals: "audio").accessibilityLabel("Audio").accessibilityIdentifier("server.detail.audio")
            }
            Button { panelReturnFocus = "subtitles"; panel = .subtitles } label: { AppleUILabel(subtitle == "off" ? "Off" : detail.subtitleOptions.first { $0.id == subtitle }?.title ?? "Default", systemImage: "captions.bubble") }
                .focused($focus, equals: "subtitles").accessibilityLabel("Subtitles").accessibilityIdentifier("server.detail.subtitles")
        }.focusSection()
    }
    private func cast(_ values: [ServerLibraryPerson]) -> some View {
        VStack(alignment: .leading, spacing: 20) {
            Text("Cast").font(AppleTypography.title2)
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 24) {
                    ForEach(Array(values.enumerated()), id: \.offset) { _, value in
                        Button { navigationReturnFocus = "actor." + (value.id ?? value.name); person = value } label: {
                            TVServerArtworkTile(artwork: value.photo, title: value.name, scope: currentScope, subtitle: value.role, portrait: true)
                        }.buttonStyle(TVServerPosterStyle()).focused($focus, equals: "actor." + (value.id ?? value.name))
                            .disabled(value.id == nil).accessibilityIdentifier("server.actor." + (value.id ?? value.name))
                    }
                }.padding(8)
            }.focusSection()
        }
    }

    private func panelContent(_ selected: TVServerPanel) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                HStack {
                    AppleUIText(selected == .audio ? "Audio" : selected == .subtitles ? "Subtitles" : selected == .rating ? "Rate" : "Trailers & Extras").font(AppleTypography.title2)
                    Spacer(); Button("Done") { panel = nil }
                }
                if selected == .rating {
                    Button("Remove rating") { setRating(nil) }
                    ForEach(1...10, id: \.self) { value in Button { setRating(value) } label: { Label("\(value) / 10", systemImage: userRating == value ? "checkmark.circle.fill" : "star") } }
                } else if selected == .audio || selected == .subtitles {
                    if selected == .audio { Button("Default") { audio = nil; panel = nil } }
                    else { Button { subtitle = "off"; panel = nil } label: { Label("Off", systemImage: subtitle == "off" ? "checkmark.circle.fill" : "circle") } }
                    ForEach(selected == .audio ? detail?.audioOptions ?? [] : detail?.subtitleOptions ?? [], id: \.id) { track in
                        Button { if selected == .audio { audio = track.id } else { subtitle = track.id }; panel = nil } label: {
                            Label(track.title, systemImage: (selected == .audio ? audio : subtitle) == track.id ? "checkmark.circle.fill" : "circle")
                        }.accessibilityIdentifier("server.track." + track.id)
                    }
                    if selected == .subtitles && detail?.subtitleOptions.isEmpty != false { Text("No embedded subtitles in this source.").foregroundStyle(.secondary) }
                }
            }.padding(48)
        }.frame(width: 1000).buttonStyle(AppleAccessButtonStyle(tone: .quiet, compact: true)).onExitCommand { panel = nil }
    }

    private func load() async {
        guard valid else { return }
        let owner = features.owner(); loading = true; loadError = nil
        if detail == nil, let cached = TVServerDetailSnapshots.get(entry.id, scope: currentScope) { apply(cached, complete: true) }
        do {
            if detail == nil, let preview = try await library.preview(provider: connection.provider, serverUrl: connection.url, id: entry.id) {
                guard !Task.isCancelled, valid, owner == features.owner() else { return }; apply(preview, complete: false)
            }
            let value = try await library.coreDetail(provider: connection.provider, serverUrl: connection.url, id: entry.id)
            guard !Task.isCancelled, valid, owner == features.owner() else { return }
            if let value { apply(value, complete: true); TVServerDetailSnapshots.put(value, scope: currentScope) }
            else { detail = nil; loadedCore = false; loadError = "This title is no longer available on this server."; TVServerDetailSnapshots.remove(entry.id, scope: currentScope) }
        } catch { if !Task.isCancelled && valid && owner == features.owner() { loadError = "Couldn’t load server details. Try again." } }
        if !Task.isCancelled && valid { loading = false }
    }
    private func apply(_ value: ServerLibraryDetail, complete: Bool) {
        detail = value
        if complete && !loadedCore {
            audio = value.audioOptions.first(where: \.selected)?.id
            subtitle = value.subtitleOptions.first(where: \.selected)?.id ?? "off"
            watched = value.watched
            userRating = value.userRating.flatMap { $0.doubleValue > 0 ? Int($0.doubleValue.rounded()) : nil }
            loadedCore = true
        }
    }
    private func enrich() async {
        guard valid, let seed else { return }
        let key = enrichmentKey, owner = features.owner()
        let cached = TVServerPosterMetadata.cached(seed, scope: currentScope, language: preferences.state.appLanguage.code, apiKey: preferences.state.mdblistApiKey)
        if let cached { enriched = cached }
        if !entry.isSeriesChild { actions.loadExtensionDetail(AppleCatalogueDetail.shared.encode(item: cached ?? seed)) }
        let value = (try? await library.enrich(seed: seed, language: preferences.state.appLanguage.code)) ?? seed
        guard !Task.isCancelled, valid, key == enrichmentKey, owner == features.owner() else { return }
        if cached == nil { enriched = value }
        let rated = (try? await library.enrichRatings(seed: value, apiKey: preferences.state.mdblistApiKey)) ?? value
        guard !Task.isCancelled, valid, key == enrichmentKey, owner == features.owner() else { return }
        enriched = rated
        if !entry.isSeriesChild { actions.loadExtensionDetail(AppleCatalogueDetail.shared.encode(item: rated)) }
    }
    private func loadShow() async {
        guard valid, entry.isSeriesChild, let show = entry.showEntry() else { return }
        let value = try? await library.coreDetail(provider: connection.provider, serverUrl: connection.url, id: show.id)
        guard !Task.isCancelled, valid else { return }
        showMedia = value?.mediaItem
        if let showMedia { actions.loadExtensionDetail(AppleCatalogueDetail.shared.encode(item: showMedia)) }
    }
    private func loadExtras() async {
        guard valid else { return }
        if connection.provider == "plex" {
            let value = try? await library.detail(provider: connection.provider, serverUrl: connection.url, id: entry.id)
            guard !Task.isCancelled, valid else { return }; trailers = value?.trailers ?? []; related = value?.related ?? []
        } else {
            async let extra = try? library.trailers(provider: connection.provider, serverUrl: connection.url, id: entry.id)
            async let shelves = try? library.related(provider: connection.provider, serverUrl: connection.url, id: entry.id)
            let values = await (extra, shelves)
            guard !Task.isCancelled, valid else { return }; trailers = values.0 ?? []; related = values.1 ?? []
        }
    }
    private func perform(_ operation: @escaping @MainActor () async throws -> Void) {
        guard valid, !saving else { return }
        saving = true; let owner = features.owner()
        actionTask = Task { @MainActor in
            defer { saving = false }
            do { try await operation() }
            catch { if !Task.isCancelled && valid && owner == features.owner() { actionError = "Couldn’t save this library change. Try again." } }
        }
    }
    private func setWatched(_ value: Bool) {
        perform {
            try await library.watched(provider: connection.provider, serverUrl: connection.url, id: entry.id, value: value)
            guard valid else { return }; watched = value; TVServerDetailSnapshots.remove(entry.id, scope: currentScope)
            if entry.type == "movie" || entry.type == "show" { if value { actions.viewModel.markWatched() } else { actions.viewModel.markUnwatched() } }
        }
    }
    private func setRating(_ value: Int?) {
        perform {
            if detail?.supportsServerRating == true {
                try await library.rate(provider: connection.provider, serverUrl: connection.url, id: entry.id, rating: value.map { KotlinInt(int: Int32($0)) })
            } else if let item = actionMedia { try await library.ratePersonal(item: item, rating: value.map { KotlinInt(int: Int32($0)) }) }
            else { return }
            guard valid else { return }; userRating = value; panel = nil; TVServerDetailSnapshots.remove(entry.id, scope: currentScope)
        }
    }
    private func openTrailer(_ value: ServerLibraryTrailer) {
        panel = nil
        if let key = value.videoKey { youtube = key } else { play(trailer: value) }
    }
    private func play(trailer: ServerLibraryTrailer? = nil, child: ServerLibraryEntry? = nil) {
        guard AppleFeatureAccess.allowed else { needsAccess = true; return }
        guard valid, !opening else { return }
        opening = true; let owner = features.owner()
        playTask = Task { @MainActor in
            defer { opening = false }
            do {
                let selected = child ?? title
                let route = try await library.playback(provider: connection.provider, serverUrl: connection.url, id: trailer?.id ?? selected.id,
                    audioId: trailer == nil && child == nil && loadedCore ? audio : nil,
                    subtitleId: trailer == nil && child == nil && loadedCore ? subtitle : nil, preferNativeHdr10: false)
                guard !Task.isCancelled, valid, owner == features.owner(), AppleFeatureAccess.allowed else { return }
                guard let route, features.stageServerLibraryPlayback(route: route, expectedOwner: owner) else { actionError = "This title could not be opened. Check the server connection."; return }
                let identity = trailer == nil ? ApplePlaybackIdentity(mediaId: actionMedia?.id ?? selected.id,
                    title: selected.isSeriesChild ? selected.showTitle ?? title.showTitle ?? title.title : selected.title,
                    imdbId: actionMedia?.imdbId, mediaType: selected.type == "movie" ? .movie : .series,
                    season: selected.isSeriesChild ? selected.seasonNumber : nil, episode: selected.type == "episode" ? selected.index : nil,
                    continuationToken: nil, tmdbId: actionMedia?.tmdbId, year: actionMedia?.year,
                    libraryProvider: connection.provider, libraryServerUrl: connection.url,
                    libraryEntryId: selected.isSeriesChild ? selected.showEntry()?.id : selected.id) : nil
                ServerPauseTitle.stage(identity, item: actionMedia ?? media, artwork: detail?.logo ?? entry.presentation?.logo, scope: currentScope)
                playback = TVServerPlayback(route: route, title: trailer?.title ?? selected.title,
                    tracks: AppleInitialTrackSelection(audioIndex: route.initialAudioIndex?.intValue,
                        subtitleIndex: route.initialSubtitleIndex?.intValue, subtitlesEnabled: route.subtitlesEnabled?.boolValue), identity: identity)
            } catch { if !Task.isCancelled && valid && owner == features.owner() { actionError = "Couldn’t play from this server. Check the connection and selected tracks, then try again." } }
        }
    }
}
