import SwiftUI
import shared

struct DetailScreen: View {
    let mediaId: String
    let mediaType: String
    var initialSeason: Int32? = nil
    var initialEpisode: Int32? = nil
    var autoStart = false
    var continuationToken: String? = nil
    var extensionJSON: String? = nil
    var extensionCastNames: [String] = []
    var resolveCatalogue = false
    @State private var publicTitle: AppleIMDbBatch.Title?
    @State private var matchedRatings: AppleIMDbBatch.Detail?
    @State private var classifications: [AppleTitleClassifications.Certificate] = []
    @State private var started = false
    @State private var appliedInitialSeason = false
    @StateObject private var wrapper = DetailViewModelWrapper()
    @StateObject private var localization = AppleMediaLocalization()
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var subscription = StoreKitManager.shared
    @ObservedObject private var playbackSession = iOSPlaybackSession.shared
    @ObservedObject private var offline = AppleOfflineDownloads.shared
    @State private var playbackReturnRevision = 0
    @State private var artworkPalette: AppleDetailArtworkPalette?
    @State private var compactTitleVisible = false
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var actionTypeSize
    @Environment(\.horizontalSizeClass) private var actionSizeClass
    @Environment(AppRouter.self) private var router
    @State private var plexLookup: DetailPlexLookup?
    @State private var embyLookup: AppleEmbyTitleLookup?
    @State private var checkingPlex = false
    @State private var openingPlex = false
    @State private var plexPlaybackError: String?
    @State private var plexPlaybackTask: Task<Void, Never>?
    @State private var plexChoices: PlexPlaybackChoices?
    @State private var libraryChoices: LibraryPlaybackChoices?

    private struct LibraryPlaybackChoices {
        let routes: [LibraryServerPlayback]
        let item: MediaItem
        let owner: String
        let season: Int32?
        let episode: Int32?
    }

    private struct PlexPlaybackChoices: Identifiable {
        let id = UUID()
        let routes: [PlexMediaPlayback]
        let item: MediaItem
        let owner: String
        let key: String
        let season: Int32?
        let episode: Int32?
    }
    @State private var manualSourceSeason: Int32?
    @State private var manualSourceEpisode: Int32?
    @State private var showStreamPicker = false
    @State private var devicePlayback: PairedDevicePlayback?
    @State private var showTrailer = false
    @State private var trailerPlayback: ServerLibraryPlayback?
    @State private var showCollectionChooser = false
    @State private var showRatingPicker = false
    @State private var downloadIntent = false
    @State private var downloadMessage: String?
    @State private var showLibraryAccess = false
    @State private var openingLibraryCopy = false
    @State private var libraryPlaybackTask: Task<Void, Never>?
    @ObservedObject private var priority = WatchNowStore.shared
    @ObservedObject private var watchFamily = AppleFamilyStore.shared
    @Environment(\.openURL) private var openURL
    @State private var pendingWatch: WatchRequest?
    @State private var watchOptions: [String] = []
    @State private var checkingPriority = false
    @State private var priorityTask: Task<Void, Never>?
    private struct WatchRequest {
        let identity: String
        let owner: String
        let season: Int32?
        let episode: Int32?
    }
    private var watchOwner: String { AppleViewModels.shared.nativeFeatures().owner() }
    private var watchOrder: WatchNowOrder { priority.read(watchOwner) }
    @State private var showPlaybackChoice = false
    @State private var waitingForLibraryChoice = false
    @State private var playbackChoiceSeason: Int32?
    @State private var playbackChoiceEpisode: Int32?
    @State private var serverTitles: [ServerLibraryTitle] = []
    @State private var serverTitlesKey: String?
    @State private var selectedServerKey: String?
    @State private var showServerPicker = false
    @State private var preferredTracks = ServerDetailTrackSelection()

    private var serverLibrary: ServerLibrary { AppleViewModels.shared.resolve(name: "ServerLibrary") as! ServerLibrary }
    private var serverDetailKey: String {
        let servers = preferences.state.serverLibraries.map(\.key).joined(separator: ",")
        return "\(jellyfinLookupKey)|\(plexLookupKey ?? "")|\(embyLookupKey ?? "")|\(servers)|\(primarySeason ?? -1)|\(primaryEpisode ?? -1)"
    }
    private var currentServerTitles: [ServerLibraryTitle] { serverTitlesKey == serverDetailKey ? serverTitles : [] }
    private var selectedServer: ServerLibraryTitle? {
        if let explicit = currentServerTitles.first(where: { $0.key == selectedServerKey }) { return explicit }
        let provider = watchOrder.mode == .custom ? watchOrder.ordered(currentServerTitles.map(\.connection.provider)).first
            : currentServerTitles.first?.connection.provider
        return bestMatch(currentServerTitles.filter { $0.connection.provider == provider })
    }

    private func bestMatch(_ targets: [ServerLibraryTitle]) -> ServerLibraryTitle? {
        let quality = preferences.state.watchNowQuality
        guard quality.preferred != 0 else { return targets.first }
        return targets.min { $0.preferenceRank(quality: quality) < $1.preferenceRank(quality: quality) }
    }

    private func suggestedTracks(_ target: ServerLibraryTitle?) -> ServerDetailTrackSelection {
        ServerDetailTrackSelection(versionID: target?.preferredVersion(quality: preferences.state.watchNowQuality)?.id)

    }

    private var primarySeason: Int32? { wrapper.state.nextEpisode?.season ?? wrapper.state.streamContextSeason?.int32Value ?? initialSeason }
    private var primaryEpisode: Int32? { wrapper.state.nextEpisode?.episode ?? wrapper.state.streamContextEpisode?.int32Value ?? initialEpisode }
    private var initialSeasonKey: String {
        "\(wrapper.state.mediaItem?.id ?? "")|\(wrapper.state.mediaItem?.tmdbId?.int32Value ?? 0)|\(wrapper.state.mediaItem?.seasons.count ?? 0)"
    }
    private var presentationIdentity: String? { wrapper.state.mediaItem?.tmdbId?.stringValue ?? wrapper.state.mediaItem?.id }
    private var presentationType: String { wrapper.state.mediaItem?.type == .series ? "tv" : "movie" }
    private static let detailViewport = "detail.viewport"
    private var localized: MediaItem? { localization.value(id:presentationIdentity,type:presentationType,language:preferences.state.appLanguage.code) }
    private var showsArtworkHeader: Bool {
        guard wrapper.loadingError == nil, let item = wrapper.state.mediaItem else { return false }
        return item.catalogueNotice == nil
    }
    private var plexConfigured: Bool {
        preferences.state.plexConnected && AppleViewModels.shared.nativeFeatures().canOpenExternalLibrary()
    }
    private var showJellyfinAvailability: Bool {
        preferences.state.jellyfinConfigured &&
            AppleViewModels.shared.nativeFeatures().canOpenExternalLibrary()
    }
    private var plexLookupKey: String? {
        guard plexConfigured, let item = wrapper.state.mediaItem, showsArtworkHeader,
              !item.isContentPlaceholder, !item.isStubDetail else { return nil }
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        return [owner, preferences.state.plexServerUrl, String(preferences.state.plexServerRevision),
                preferences.state.plexServers.map(\.url).joined(separator: ","), item.id, item.tmdbId?.stringValue ?? "",
                item.imdbId ?? "", presentationType, item.title].joined(separator: "|")
    }
    private var currentPlexLookup: DetailPlexLookup? {
        guard let plexLookup, plexLookup.key == plexLookupKey else { return nil }
        return plexLookup
    }
    private var plexMatch: PlexCatalogMatch? { currentPlexLookup?.match }
    private var embyLookupKey: String? { AppleEmbyTitleLookup.key(item: wrapper.state.mediaItem, state: preferences.state) }
    private var currentEmby: AppleEmbyTitleLookup? { embyLookup?.key == embyLookupKey ? embyLookup : nil }

    private func hasEmbyCopy(season: Int32?, episode: Int32?) -> Bool {
        currentEmby?.hasCopy(isSeries: wrapper.state.mediaItem?.type == .series, season: season, episode: episode) == true
    }
    private var requestSites: [URL] {
        guard AppleViewModels.shared.nativeFeatures().canOpenExternalLibrary() else { return [] }
        return preferences.state.seerrRequestSiteUrls.compactMap { SeerrRequestSite.base($0) }
    }

    private var jellyfinLookupKey: String {
        let item = wrapper.state.mediaItem
        let settings = preferences.state
        return [item?.id ?? "", item?.tmdbId?.stringValue ?? "", item?.imdbId ?? "",
                AppleViewModels.shared.nativeFeatures().owner(), String(settings.jellyfinConfigured),
                String(settings.jellyfinServerRevision), settings.jellyfinServerUrl,
                settings.selectedJellyfinUserId ?? ""].joined(separator: "|")
    }

    private var observedDetail: some View {
        detailPage
        .task {
            #if DEBUG
            Task { await AppleKidsPlaybackReview.exercise(wrapper) }
            #endif
        }
        .onChange(of: playbackSession.showPlayer) { _, visible in
            if !visible {
                showStreamPicker = false
                wrapper.viewModel.resumeDetail()
                playbackReturnRevision += 1
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: .torvePlaybackProgressSaved)) { _ in
            if !playbackSession.showPlayer { wrapper.viewModel.refreshWatchState(preserveSelectedSeason: true) }
        }
        .onContentLanguageChange { if extensionJSON == nil { wrapper.loadDetail(mediaType: mediaType, mediaId: mediaId) } }
        .task(id: "\(wrapper.state.mediaItem?.id ?? ""):\(wrapper.state.mediaItem?.metadataSourceKey ?? ""):\(wrapper.state.mediaItem?.ratings?.imdbScore?.floatValue ?? 0):\(preferences.state.appLanguage.code):\(AppleViewModels.shared.nativeFeatures().owner())") {
            if let item = wrapper.state.mediaItem { await ExtensionCardRatings.publish(item, language: preferences.state.appLanguage.code) }
        }
        .task(id: "\(presentationIdentity ?? ""):\(presentationType):\(preferences.state.appLanguage.code):\(AppleViewModels.shared.nativeFeatures().owner())") {
            guard let id = presentationIdentity, let item = wrapper.state.mediaItem,
                  !item.isContentPlaceholder, !item.isStubDetail else { return }
            let type = presentationType, language = preferences.state.appLanguage.code
            await AppleMediaLocalization.refreshDetail(id:id,type:type,language:language)
            guard !Task.isCancelled else { return }
            await localization.load(id:id,type:type,language:language)
        }
        .onAppear {
            showStreamPicker = false
            if wrapper.state.mediaItem != nil { wrapper.viewModel.resumeDetail() }
            if wrapper.state.mediaItem == nil && !resolveCatalogue {
                if let extensionJSON { wrapper.loadExtensionDetail(extensionJSON) }
                else { wrapper.loadDetail(mediaType: mediaType, mediaId: mediaId) }
            }
        }
        .task(id: resolveCatalogue ? "\(extensionJSON ?? "")|\(AppleViewModels.shared.nativeFeatures().owner())|\(preferences.state.appLanguage.code)|\(preferences.state.tmdbEnrichmentEnabled)" : "") {
            if resolveCatalogue, let extensionJSON { await wrapper.loadCatalogueDetail(extensionJSON, initialSeason: initialSeason, initialEpisode: initialEpisode) }
        }
        .task(id: jellyfinLookupKey) {
            await wrapper.inspectLibraryCopies()
            if autoStart, !started, wrapper.state.mediaItem != nil, !wrapper.checkingLibraryCopies {
                started = true
                if let continuationToken, let season = initialSeason, let episode = initialEpisode {
                    if playDownloaded(season: season, episode: episode) { return }
                    if plexConfigured {
                        openPlex(season: season, episode: episode, otherwise: {
                            wrapper.continueEpisode(token: continuationToken, season: season, episode: episode)
                        })
                    } else { wrapper.continueEpisode(token: continuationToken, season: season, episode: episode) }
                } else { watch(season: initialSeason, episode: initialEpisode, allowBrowser: false) }
            }
        }
        .task(id: plexLookupKey) { await inspectPlex() }
        .task(id: serverDetailKey) { await loadServerDetails() }
        .confirmationDialog("Choose library server", isPresented: Binding(
            get: { libraryChoices != nil }, set: { if !$0 { libraryChoices = nil } }
        ), presenting: libraryChoices) { choices in
            ForEach(choices.routes, id: \.server.url) { route in
                Button(route.server.name) { playLibraryChoice(route, choices: choices) }
            }
            Button("Cancel", role: .cancel) { }
        }
        .task(id: embyLookupKey) {
            let key = embyLookupKey
            let result = await AppleEmbyTitleLookup.load(key: key, item: wrapper.state.mediaItem)
            if !Task.isCancelled, key == embyLookupKey { embyLookup = result }
        }
        .onChange(of: wrapper.checkingLibraryCopies) { _, checking in
            if !checking && waitingForLibraryChoice {
                waitingForLibraryChoice = false
                watchWithExistingSources(season: playbackChoiceSeason, episode: playbackChoiceEpisode)
            }
        }
        .confirmationDialog("Watch from", isPresented: Binding(
            get: { pendingWatch != nil }, set: { if !$0 { pendingWatch = nil } }
        ), titleVisibility: .visible, presenting: pendingWatch) { request in
            ForEach(watchOptions, id: \.self) { source in
                Button(source.hasPrefix("web:") ? "Open \(watchOrder.label(source)) in browser" : watchOrder.label(source)) {
                    routeWatch(source, request)
                }
            }
            Button("Cancel", role: .cancel) {}
        }
        .confirmationDialog("Watch from", isPresented: $showPlaybackChoice, titleVisibility: .visible) {
            Button("Jellyfin") { openLibraryCopy(season: playbackChoiceSeason, episode: playbackChoiceEpisode) }
            if hasEmbyCopy(season: playbackChoiceSeason, episode: playbackChoiceEpisode) {
                Button("Emby") { openLibraryCopy(season: playbackChoiceSeason, episode: playbackChoiceEpisode, emby: true) }
            }
            Button("Other sources") { watchSources(season: playbackChoiceSeason, episode: playbackChoiceEpisode) }
            Button("Cancel", role: .cancel) { }
        } message: {
            Text("This title is available in your library. Choose where to watch it.")
        }
        .onChange(of: initialSeasonKey, initial: true) { _, _ in
            #if DEBUG
            if ProcessInfo.processInfo.arguments.contains("--torve-detail-opening-review") {
                let row: [String: Any] = ["requested": initialSeason ?? -1, "applied": appliedInitialSeason,
                    "selected": wrapper.state.selectedSeason, "key": initialSeasonKey, "time": Date().timeIntervalSince1970]
                if let data = try? JSONSerialization.data(withJSONObject: row) {
                    let file = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("detail-initial-season.jsonl")
                    if !FileManager.default.fileExists(atPath: file.path) { FileManager.default.createFile(atPath: file.path, contents: nil) }
                    if let handle = try? FileHandle(forWritingTo: file) { try? handle.seekToEnd(); try? handle.write(contentsOf: data + Data([10])); try? handle.close() }
                }
            }
            #endif
            if !resolveCatalogue, !appliedInitialSeason, let item = wrapper.state.mediaItem, let season = initialSeason,
               item.tmdbId != nil || item.seasons.contains(where: { $0.seasonNumber == season }) {
                appliedInitialSeason = true
                wrapper.selectSeason(season)
                if let episode = initialEpisode {
                    wrapper.viewModel.selectEpisodeForPlayback(season: season, episode: episode, pinPlaybackTarget: true)
                }
            }
        }
    }

    private var streamPickerBinding: Binding<Bool> {
        Binding(get: { showStreamPicker }, set: { visible in
            showStreamPicker = visible
            if !visible { dismissSources() }
        })
    }

    private var detailStreamPicker: some View {
        let playPlex: (() -> Void)? = plexConfigured ? { openPlex(season: pickerSeason, episode: pickerEpisode) } : nil
        return ApplePremiumFeature(.playback) {
            DetailStreamPickerView(
                wrapper: wrapper,
                onDismiss: dismissSources,
                onDownload: { stream in
                    downloadIntent = true
                    downloadMessage = nil
                    if stream.accelerationProvenanceKind == .usenetNzbdav { wrapper.selectUsenetSource(stream) }
                    else { wrapper.resolveStream(stream) }
                },
                onSelectPlayback: { downloadIntent = false },
                onCancelOpening: { downloadIntent = false },
                devicePlayback: PairedDevicePlayback(item: wrapper.state.mediaItem),
                playbackSeason: pickerSeason,
                playbackEpisode: pickerEpisode,
                onPlayPlex: playPlex,
                openingPlex: openingPlex,
                plexError: plexPlaybackError
            )
        }
        .sheet(item: plexChoiceBinding(inSourcePicker: true), content: plexSourcePicker)
    }

    private var detailWithSheets: some View {
        observedDetail
        .sheet(item: plexChoiceBinding(inSourcePicker: false), content: plexSourcePicker)
        .sheet(isPresented: streamPickerBinding) { detailStreamPicker }
        .sheet(item: $devicePlayback) { playback in
            ApplePremiumFeature(.playback) { SyncDevicePickerSheet(playback: playback) }
        }
        .onChange(of: showStreamPicker) { _, isVisible in
            // One-shot per false → true cycle. Fires the expanded sheet
            // warmup for Usenet rows in the current list. The shared
            // coordinator dedupes; safe even on rapid reopens.
            if isVisible && AppleFeatureAccess.allowed { wrapper.onSourceSheetOpened() }
        }
        .onChange(of: wrapper.state.showStreamPicker) { _, visible in
            if visible { showStreamPicker = true }
        }
        .onChange(of: wrapper.state.preparing?.startedAt) { _, startedAt in
            // Auto-selected sources can enter preparation without opening the
            // picker. Keep the wait status and Cancel action visible on iPhone.
            if startedAt != nil { showStreamPicker = true }
        }
        .onChange(of: wrapper.state.isResolving) { _, resolving in
            if resolving { showStreamPicker = true }
        }
        .sheet(isPresented: $showTrailer, onDismiss: finishTrailerSelection) {
            if let item = wrapper.state.mediaItem {
                PhoneTitleTrailerSheet(item: item, name: localized?.title ?? item.title, year: item.year?.intValue,
                    language: preferences.state.appLanguage.code, loadTrailers: { await findTrailers(for: item) },
                    playServerTrailer: { trailerPlayback = $0 })
            }
        }
        .sheet(isPresented: $showLibraryAccess) { NavigationStack { AppleSubscriptionView() } }
        .sheet(isPresented: $showCollectionChooser) {
            if let item = wrapper.state.mediaItem {
                NavigationStack { AppleCollectionChooser(movieID: item.tmdbId?.int32Value,
                    collectionID: item.collectionId?.int32Value, collectionName: item.collectionName, title: item.title) }
            }
        }
    }

    var body: some View {
        detailWithSheets
        .onChange(of: wrapper.state.resolvedStream?.url) { _, url in
            if let url = url, !url.isEmpty {
                if openingPlex { wrapper.clearResolvedStream(); return }
                if downloadIntent {
                    downloadIntent = false
                    enqueueOfflineDownload(url: url)
                    wrapper.clearResolvedStream()
                    showStreamPicker = false
                    return
                }
                showStreamPicker = false
                let title = wrapper.state.mediaItem?.title ?? "Video"
                let nativeURL = wrapper.state.resolvedStream?.transcodeUrls?.hls ?? url
                #if DEBUG
                if ProcessInfo.processInfo.arguments.contains("--kids-unregistered-url") {
                    AppleViewModels.shared.familyControls().lock()
                }
                #endif
                let token = AppleViewModels.shared.playback().begin(state: wrapper.state)
                wrapper.clearResolvedStream()
                router.navigate(to: .player(streamUrl: nativeURL, title: title, fallbackUrl: nativeURL == url ? "" : url, playbackToken: token))
            }
        }
        .onChange(of: wrapper.state.usenetPlaybackIntent?.url) { _, url in
            // Ready handoff for Usenet sources. The opaque URL is passed
            // byte-for-byte into the existing iOS player entrypoint —
            // no parsing, no normalization. The intent is cleared in
            // shared state so recomposition cannot re-launch.
            if let url = url, !url.isEmpty {
                if openingPlex { wrapper.consumeUsenetPlaybackIntent(); return }
                if downloadIntent {
                    downloadIntent = false
                    enqueueOfflineDownload(url: url)
                    wrapper.consumeUsenetPlaybackIntent()
                    showStreamPicker = false
                    return
                }
                showStreamPicker = false
                let title = wrapper.state.mediaItem?.title ?? "Video"
                let token = AppleViewModels.shared.playback().begin(state: wrapper.state)
                wrapper.consumeUsenetPlaybackIntent()
                router.navigate(to: .player(streamUrl: url, title: title, playbackToken: token))
            }
        }
        .onDisappear {
            priorityTask?.cancel()
            checkingPriority = false
            waitingForLibraryChoice = false
            libraryPlaybackTask?.cancel()
            plexPlaybackTask?.cancel()
            showStreamPicker = false
            downloadIntent = false
            wrapper.cancelSourceLookup()
            wrapper.viewModel.leaveDetail()
        }
    }

    @MainActor private func enqueueOfflineDownload(url: String) {
        let features = AppleViewModels.shared.nativeFeatures()
        guard let source = URL(string: url), let scheme = source.scheme?.lowercased(),
              ["http", "https"].contains(scheme), source.host != nil,
              let download = features.makeDownload(state: wrapper.state, url: url) else {
            downloadMessage = "This source couldn’t be added to Downloads. Try another source."
            return
        }
        let owner = features.owner()
        downloadMessage = "Adding download…"
        Task { @MainActor in
            do {
                let saved = try await AppleViewModels.shared.enqueueOfflineDownload(download: download)
                guard features.owner() == owner else { return }
                AppleDownloadController.shared.start(saved.id)
                NotificationCenter.default.post(name: .torveDownloadsChanged, object: nil)
                downloadMessage = "Download added. Open Library → Downloads to check progress."
            } catch {
                guard features.owner() == owner else { return }
                downloadMessage = "Couldn’t add the download. Try again."
            }
        }
    }

    // MARK: - Detail Content

    private var detailPage: some View {
        let title = localized?.title ?? wrapper.state.mediaItem?.title ?? "Details"
        let hasTrailer = showsArtworkHeader && compactTitleVisible
        return detailPageContent
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .overlay(alignment: .top) {
                PhoneDetailControls(
                    title: title,
                    showsTitle: !showsArtworkHeader || compactTitleVisible,
                    hasTrailer: hasTrailer,
                    goBack: { dismiss() },
                    playTrailer: { showTrailer = true }
                )
            }
            .preference(key: PhoneNavigationHiddenKey.self, value: true)
            .navigationTitle(title)
            .toolbar(.hidden, for: .navigationBar)
    }

    @ViewBuilder
    private var detailPageContent: some View {
        if let error = wrapper.loadingError {
            loadingFailure(error)
        } else if let item = wrapper.state.mediaItem {
            if let notice = item.catalogueNotice {
                AppleCatalogueNotice(message: notice).padding().applePersonalBackground()
            } else {
                detailContent(item)
                    #if DEBUG && os(iOS)
                    .environment(\.posterLatencyStage, "detail")
                    .background(ApplePosterLatencyProbe(url: "detail:" + item.id, ready: true, stage: "detail-content"))
                    #endif
            }
        } else if wrapper.state.isLoading {
            VStack {
                Spacer()
                ProgressView().tint(SVColor.amber).scaleEffect(1.2)
                Spacer()
            }
            .frame(maxWidth: .infinity)
        } else {
            loadingFailure("Couldn’t load details for this title. Check your connection and try again.")
        }
    }

    private func loadingFailure(_ message: String) -> some View {
        ContentUnavailableView {
            Label("Details unavailable", systemImage: "exclamationmark.triangle")
        } description: {
            AppleUIText(message)
        } actions: {
            Button("Try again") { wrapper.loadDetail(mediaType: mediaType, mediaId: mediaId) }
                .buttonStyle(AppleAccessButtonStyle()).accessibilityIdentifier("detail.retry")
            Button("Back to list") { dismiss() }
                .accessibilityIdentifier("detail.back")
        }.accessibilityIdentifier("detail.failure")
    }

    @ViewBuilder
    private func detailContent(_ item: MediaItem) -> some View {
        GeometryReader { viewport in
            detailScroll(item, controlsBottom: viewport.frame(in: .global).minY + PhoneDetailControls.height,
                heroHeight: min(510, max(270, min(viewport.size.width * 0.96, viewport.size.height * 0.48))))
        }
    }

    private func detailScroll(_ item: MediaItem, controlsBottom: CGFloat, heroHeight: CGFloat) -> some View {
        ScrollViewReader { scroll in
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 16) {
                // Backdrop
                backdropView(item, height: heroHeight)
                    .onGeometryChange(for: Bool.self) { geometry in
                        geometry.frame(in: .global).maxY <= controlsBottom
                    } action: { compactTitleVisible = $0 }
                    .id("detail.top")

                Group {
                    // Meta row
                    metaRow(item)

                    // Action buttons
                    if offlineRecord(season: primarySeason, episode: primaryEpisode) != nil {
                        AppleOfflineMark().accessibilityIdentifier("detail.downloaded")
                    } else if item.type == .series, offline.record(mediaID: item.id, type: .series) != nil {
                        AppleOfflineMark(containsEpisodes: true).accessibilityIdentifier("detail.downloaded")
                    }
                    actionButtons(item)
                    serverPlaybackControls
                    if let downloadMessage { Label(downloadMessage, systemImage: "arrow.down.circle").font(.callout).foregroundStyle(.secondary) }

                    // Auto-play message
                    if let message = wrapper.state.autoPlayMessage {
                        HStack {
                            Image(systemName: "play.circle.fill")
                                .foregroundColor(SVColor.amber)
                            AppleUIText(message)
                                .font(.caption)
                                .foregroundColor(SVColor.onSurfaceVariant)
                        }
                        .padding(10)
                        .background(SVColor.surfaceVariant)
                        .cornerRadius(8)
                    }

                    // Streams error
                    if let error = wrapper.state.streamsError {
                        AppleUIText(error)
                            .font(.caption)
                            .foregroundColor(SVColor.error)
                    }

                    // Resolve error
                    if let error = wrapper.state.resolveError {
                        AppleUIText(error)
                            .font(.caption)
                            .foregroundColor(SVColor.error)
                    }

                    // Season/Episode selector (TV only)
                    if item.type == .series {
                        EpisodeSelector(wrapper: wrapper, onOpenSources: { season, episode in requestPlaybackSources(season: season, episode: episode) },
                            plexAvailable: plexMatch != nil || checkingPlex, plexConfigured: plexConfigured,
                            plexLookup: currentPlexLookup, showJellyfinAvailability: showJellyfinAvailability,
                            embyAvailability: currentEmby?.availability,
                            isDownloaded: { season, episode in offlineRecord(season: season, episode: episode) != nil },
                            onWatchEpisode: { season, episode in
                                wrapper.viewModel.selectEpisodeForPlayback(season: season, episode: episode, pinPlaybackTarget: true)
                                watch(season: season, episode: episode)
                            })
                    }

                    genreChips(item)
                    // Tagline
                    if let tagline = localized?.tagline ?? item.tagline, !tagline.isEmpty {
                        Text(tagline)
                            .font(.subheadline)
                            .italic()
                            .foregroundColor(SVColor.onSurfaceVariant)
                    }

                    AppleMetadataAttribution()

                    // Overview
                    AppleDetailSynopsis(item: item)

                    // Director
                    if let director = item.director, !director.isEmpty {
                        HStack(spacing: 4) {
                            Text("Director:")
                                .font(.subheadline)
                                .foregroundColor(SVColor.onSurfaceVariant)
                            if let directorId = item.directorId {
                                Button {
                                    router.navigate(to: .person(personId: directorId.int32Value))
                                } label: {
                                    Text(director)
                                        .font(.subheadline)
                                        .fontWeight(.medium)
                                        .foregroundColor(AppleAccessTheme.action)
                                }
                            } else {
                                Text(director)
                                    .font(.subheadline)
                                    .fontWeight(.medium)
                            }
                        }
                    }

                    // Cast
                    if !item.cast.isEmpty {
                        castSection(item)
                    } else if !extensionCastNames.isEmpty {
                        VStack(alignment: .leading, spacing: 8) {
                            SectionHeader(title: "Cast")
                            Text(extensionCastNames.joined(separator: ", ")).foregroundStyle(.secondary)
                        }
                    }

                    // User rating
                    ratingSection()

                    if !item.isStubDetail && !item.isContentPlaceholder {
                        ContentCommunityPanel(item: communityItem(item), connectTrakt: { router.navigate(to: .traktSettings) })
                            .id(AppleViewModels.shared.nativeFeatures().owner() + "|" + item.id)
                            .tint(AppleAccessTheme.action)
                    }

                    // Similar
                    if !(wrapper.state.similar as? [MediaItem] ?? []).isEmpty {
                        similarSection()
                    }
                }
                .padding(.horizontal)
            }
        }
        .accessibilityIdentifier("detail.content")
        .task(id: AppleIMDbEnrichment.title(item)) { await supplementRatings(item) }
        .coordinateSpace(name: Self.detailViewport)
        .ignoresSafeArea(.container, edges: .top)
        .applePersonalBackground(artworkPalette: artworkPalette)
        .onAppear { scroll.scrollTo("detail.top", anchor: .top) }
        .onChange(of: playbackReturnRevision) { _, _ in scroll.scrollTo("detail.top", anchor: .top) }
        }
    }

    // MARK: - Backdrop

    private func backdropView(_ item: MediaItem, height: CGFloat) -> some View {
        ServerDetailHero(media: localized ?? item, logo: nil, scope: AppleViewModels.shared.nativeFeatures().owner(),
            height: height, scrollSpace: Self.detailViewport, onPalette: { artworkPalette = $0 })
    }

    private func loadServerDetails() async {
        guard !preferences.state.serverLibraries.isEmpty, let item = wrapper.state.mediaItem else { return }
        let key = serverDetailKey
        let hasEpisode = primarySeason != nil && primaryEpisode != nil
        let titles = try? await serverLibrary.catalogueDetails(item: item, match: plexMatch,
            season: hasEpisode ? primarySeason.map { KotlinInt(value: $0) } : nil,
            episode: hasEpisode ? primaryEpisode.map { KotlinInt(value: $0) } : nil)
        guard !Task.isCancelled, key == serverDetailKey else { return }
        serverTitles = titles ?? []
        serverTitlesKey = key
        selectedServerKey = nil
        preferredTracks = suggestedTracks(selectedServer)
    }

    @ViewBuilder private var serverPlaybackControls: some View {
        if let selectedServer {
            VStack(alignment: .leading, spacing: 0) {
                if currentServerTitles.count > 1 {
                    Button { showServerPicker = true } label: {
                        ServerDetailInfoRow(title: "Server", value: serverLabel(selectedServer, includeFormat: false), selectable: true)
                    }.buttonStyle(.plain).accessibilityIdentifier("detail.server.choose")
                } else { ServerDetailInfoRow(title: "Server", value: serverLabel(selectedServer, includeFormat: false)) }
                if selectedServer.detail.entry.type == "episode" {
                    ServerDetailInfoRow(title: "Episode", value: selectedServer.detail.entry.title)
                }
                ServerDetailTrackControls(detail: selectedServer.detail, selection: $preferredTracks)
                    .id(selectedServer.key)
            }
            .confirmationDialog("Choose library server", isPresented: $showServerPicker, titleVisibility: .visible) {
                ForEach(currentServerTitles, id: \.key) { target in
                    Button(serverLabel(target)) {
                        if target.key != selectedServer.key { preferredTracks = suggestedTracks(target) }
                        selectedServerKey = target.key
                    }
                }
            }
        }
    }

    private func serverLabel(_ target: ServerLibraryTitle, includeFormat: Bool = true) -> String {
        let server = target.connection
        let name = server.name == server.title ? server.name : "\(server.name) · \(server.title)"
        if includeFormat, currentServerTitles.filter({ $0.connection.key == server.key }).count > 1,
           let format = target.detail.video { return "\(name) · \(format)" }
        return name
    }

    private func findTrailers(for item: MediaItem) async -> [PhoneServerTrailer] {
        guard !preferences.state.serverLibraries.isEmpty else { return [] }
        let available = currentServerTitles
        let matches: [ServerLibraryTitle]
        if available.isEmpty {
            matches = (try? await serverLibrary.catalogueDetails(item: item, match: plexMatch, season: nil, episode: nil)) ?? []
        } else {
            matches = available
        }
        var seen = Set<String>(), result: [PhoneServerTrailer] = []
        for match in matches {
            guard !Task.isCancelled else { return [] }
            let connection = match.connection, entry = match.detail.entry
            let id = entry.isSeriesChild ? entry.showEntry()?.id : entry.id
            guard let id, seen.insert("\(connection.key):\(id)").inserted else { continue }
            let cached = entry.isSeriesChild ? [] : match.detail.trailers
            let clips = (try? await serverLibrary.trailers(provider: connection.provider, serverUrl: connection.url, id: id)) ?? []
            result += (cached + clips).map { PhoneServerTrailer(server: connection, trailer: $0) }
        }
        return result
    }

    private func finishTrailerSelection() {
        guard let route = trailerPlayback else { return }
        trailerPlayback = nil
        iOSPlaybackSession.shared.present(url: route.url, title: route.title)
    }

    // MARK: - Meta Row

    @ViewBuilder
    private func metaRow(_ item: MediaItem) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
        HStack(spacing: 7) {
            if let year = item.year {
                Text(String(year.int32Value))
                    .foregroundColor(SVColor.onSurfaceVariant)
            }
            if let certificate = ageCertificate(item) {
                Text(certificate)
                    .font(.caption.weight(.semibold))
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .overlay(RoundedRectangle(cornerRadius: 5).stroke(SVColor.onSurfaceVariant, lineWidth: 1))
                    .accessibilityLabel("Content rating: \(certificate)")
            }
            if let runtime = item.runtime, runtime.intValue > 0 {
                Text(Duration.seconds(runtime.intValue * 60).formatted(.units(allowed: [.hours, .minutes], width: .narrow)))
                    .foregroundColor(SVColor.onSurfaceVariant)
            }
            AppleDetailRatings(item: item, compact: true, critics: matches(item) ? matchedRatings?.critics : nil)
            if let status = currentPlexLookup?.status {
                DetailPlexBadge(status: status, compact: true)
                    .accessibilityIdentifier("detail.plex")
            }
            if showJellyfinAvailability && (wrapper.jellyfinAvailabilityChecked || !wrapper.playableLibraryCopies.isEmpty) {
                DetailPlexBadge(status: wrapper.playableLibraryCopies.isEmpty ? .unavailable : .available([]), jellyfin: true)
                    .accessibilityIdentifier("detail.jellyfin")
            }
            if let available = currentEmby?.availability.titleStatus?.boolValue { AppleEmbyBadge(available: available) }
        }
        .font(.subheadline)
        .fixedSize(horizontal: true, vertical: false)
        }
        .accessibilityIdentifier("detail.metadata")
    }

    private func matches(_ item: MediaItem) -> Bool {
        publicTitle != nil && publicTitle == AppleIMDbEnrichment.title(item)
    }

    private func communityItem(_ item: MediaItem) -> MediaItem {
        guard matches(item), let imdb = matchedRatings?.imdb else { return item }
        return AppleCatalogueDetail.shared.forCommunity(item: item, imdb: imdb)
    }

    @MainActor private func supplementRatings(_ item: MediaItem) async {
        let title = AppleIMDbEnrichment.title(item)
        if title != publicTitle {
            publicTitle = title
            matchedRatings = nil
            classifications = []
        }
        guard let title else { return }
        let result = await AppleIMDbBatch.shared.detail(title)
        guard publicTitle == title, !Task.isCancelled else { return }
        matchedRatings = result
        // When two IDs were supplied, only a verified pair can authorize a cross-ID lookup.
        guard let id = result?.tmdb ?? (title.imdb == nil ? title.tmdb : nil) else { return }
        let rows = await AppleTitleClassifications.shared.lookup(series: title.kind == "tv", id: id)
        guard publicTitle == title, !Task.isCancelled else { return }
        classifications = rows
    }

    private func ageCertificate(_ item: MediaItem) -> String? {
        var certificates = item.ageCertifications
        if matches(item) {
            certificates += classifications.map { AgeCertification(country: $0.country, rating: $0.rating) }
        }
        let country = Locale.current.region?.identifier.uppercased() ?? "US"
        func certificate(for region: String) -> String? {
            let options = certificates.filter {
                $0.country.uppercased() == region && AppleTitleClassifications.clean($0.rating) != nil
            }
            let best = options.max { a, b in
                (FamilyPolicy.shared.minimumAge(certification: a)?.int32Value ?? -1) <
                (FamilyPolicy.shared.minimumAge(certification: b)?.int32Value ?? -1)
            }
            guard let rating = AppleTitleClassifications.clean(best?.rating) else { return nil }
            if region == "DE", ["0","6","12","16","18"].contains(rating) { return "FSK \(rating)" }
            return rating
        }
        if let local = certificate(for: country) { return local }
        if selectedServer?.detail.entry.type != "episode",
           let server = AppleTitleClassifications.clean(selectedServer?.detail.contentRating) {
            return server
        }
        if country != "US", let fallback = certificate(for: "US") { return "US \(fallback)" }
        return nil
    }

    // MARK: - Genre Chips

    @ViewBuilder
    private func genreChips(_ item: MediaItem) -> some View {
        if !item.genres.isEmpty {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(item.genres, id: \.id) { genre in
                        Text(appleLocalizedString(genre.name, language: preferences.state.appLanguage.code))
                            .font(.caption)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 6)
                            .background(SVColor.amber.opacity(0.2))
                            .foregroundColor(AppleAccessTheme.action)
                            .cornerRadius(16)
                    }
                }
            }
        }
    }

    // MARK: - Action Buttons

    private func inspectPlex() async {
        plexLookup = nil
        checkingPlex = false
        guard let key = plexLookupKey, let item = wrapper.state.mediaItem else { return }
        let features = AppleViewModels.shared.nativeFeatures()
        checkingPlex = true
        defer { if !Task.isCancelled && plexLookupKey == key { checkingPlex = false } }
        do {
            let match = try await features.plexCatalogMatch(item: item)
            guard !Task.isCancelled, plexLookupKey == key else { return }
            checkingPlex = false
            guard let match else {
                plexLookup = DetailPlexLookup(key: key, match: nil, status: .unavailable)
                return
            }
            let isMovie = item.type == .movie
            plexLookup = DetailPlexLookup(key: key, match: match, status: isMovie ? nil : .available([]))
            if isMovie {
                let languages = try await features.plexMovieAudioLanguages(item: item, match: match)
                guard !Task.isCancelled, plexLookupKey == key else { return }
                plexLookup = DetailPlexLookup(key: key, match: match, status: languages.map(DetailPlexStatus.available) ?? .unavailable)
            }
        } catch {
            // A failed request leaves availability unknown.
        }
    }

    private var pickerSeason: Int32? { manualSourceSeason ?? wrapper.state.streamContextSeason?.int32Value ?? primarySeason }
    private var pickerEpisode: Int32? { manualSourceEpisode ?? wrapper.state.streamContextEpisode?.int32Value ?? primaryEpisode }

    private func requestPlaybackSources(season: Int32? = nil, episode: Int32? = nil) {
        guard AppleFeatureAccess.allowed else { return }
        plexPlaybackError = nil
        showStreamPicker = true
        if wrapper.state.mediaItem?.type == .series {
            manualSourceSeason = season ?? primarySeason ?? wrapper.state.selectedSeason
            manualSourceEpisode = episode ?? primaryEpisode ?? 1
            if let season, let episode {
                wrapper.viewModel.selectEpisodeForPlayback(season: season, episode: episode, pinPlaybackTarget: true)
            }
            if wrapper.canSearchOtherSources { wrapper.browseSources(season: manualSourceSeason, episode: manualSourceEpisode) }
        } else if wrapper.canSearchOtherSources { wrapper.browseSources() }
    }

    private func dismissSources() {
        plexPlaybackTask?.cancel()
        wrapper.dismissStreamPicker()
        showStreamPicker = false; downloadIntent = false
        manualSourceSeason = nil; manualSourceEpisode = nil; plexPlaybackError = nil
    }

    private func websiteLink(_ site: WatchWebsite, season: Int32?, episode: Int32?) -> URL? {
        let access = watchFamily.state.access
        guard access.loaded, !access.needsUnlock, !access.isKids,
              preferences.state.personalDataUserId == watchOwner, !watchOwner.isEmpty,
              AppleViewModels.shared.nativeFeatures().canOpenExternalLibrary(),
              let item = wrapper.state.mediaItem, item.type == .movie || item.type == .series,
              let tmdb = item.tmdbId?.intValue else { return nil }
        return site.link(tmdb: tmdb, isSeries: item.type == .series, season: season, episode: episode)
    }
    private func websites(_ season: Int32?, _ episode: Int32?) -> [WatchWebsite] {
        watchOrder.sites.filter { websiteLink($0, season: season, episode: episode) != nil }
    }
    private func openWebsite(_ site: WatchWebsite, season: Int32?, episode: Int32?) {
        guard AppleFeatureAccess.allowed else { showLibraryAccess = true; return }
        guard watchOrder.sites.contains(site), let url = websiteLink(site, season: season, episode: episode) else { return }
        wrapper.cancelSourceLookup()
        let owner = watchOwner
        openURL(url) { success in
            if !success && owner == watchOwner { downloadMessage = "Couldn’t open this website. Check the address in Watch Now settings." }
        }
    }

    private func matchedServers(_ season: Int32?, _ episode: Int32?) -> [ServerLibraryTitle] {
        guard season == primarySeason && episode == primaryEpisode else { return [] }
        return currentServerTitles.filter { ["movie", "episode"].contains($0.detail.entry.type) }
    }

    private func options(_ request: WatchRequest, allowBrowser: Bool) -> [String] {
        let season = request.season, episode = request.episode
        var sources = matchedServers(season, episode).map(\.connection.provider)
        if offlineRecord(season: season, episode: episode) != nil { sources.append("offline") }
        if plexConfigured && plexMatch != nil { sources.append("plex") }
        if wrapper.hasLibraryCopy(season: season, episode: episode) { sources.append("jellyfin") }
        if hasEmbyCopy(season: season, episode: episode) { sources.append("emby") }
        if wrapper.canSearchOtherSources { sources.append("extensions") }
        if allowBrowser { sources += websites(season, episode).map(\.id) }
        return watchOrder.ordered(sources)
    }

    private func routeWatch(_ source: String, _ request: WatchRequest, remaining: [String] = []) {
        guard request.owner == watchOwner, request.identity == presentationIdentity, AppleFeatureAccess.allowed else { return }
        let season = request.season, episode = request.episode
        if let target = bestMatch(matchedServers(season, episode).filter { $0.connection.provider == source }) {
            openSelectedServer(target, season: season, episode: episode)
            return
        }
        switch source {
        case "offline": _ = playDownloaded(season: season, episode: episode)
        case "plex":
            openPlex(season: season, episode: episode, otherwise: remaining.first.map { next in
                { routeWatch(next, request, remaining: Array(remaining.dropFirst())) }
            })
        case "jellyfin", "emby": openLibraryCopy(season: season, episode: episode, emby: source == "emby")
        case "extensions": watchSources(season: season, episode: episode)
        default:
            if let site = watchOrder.sites.first(where: { $0.id == source }) {
                openWebsite(site, season: season, episode: episode)
            }
        }
    }

    private func watch(season: Int32? = nil, episode: Int32? = nil, allowBrowser: Bool = true) {
        guard AppleFeatureAccess.allowed else { showLibraryAccess = true; return }
        let season = season ?? primarySeason
        let episode = episode ?? primaryEpisode
        if let selectedServerKey, let explicit = matchedServers(season, episode).first(where: { $0.key == selectedServerKey }) {
            openSelectedServer(explicit, season: season, episode: episode)
            return
        }
        if let identity = presentationIdentity, watchOrder.mode != .automatic || preferences.state.watchNowQuality.preferred != 0 || (allowBrowser && !websites(season, episode).isEmpty) {
            let request = WatchRequest(identity: identity, owner: watchOwner, season: season, episode: episode)
            priorityTask?.cancel()
            checkingPriority = true
            priorityTask = Task { @MainActor in
                // Reuse the in-flight availability checks. Never start a second catalogue or provider lookup.
                for _ in 0..<60 {
                    let available = options(request, allowBrowser: allowBrowser)
                    let awaitingServer = preferences.state.serverLibraryConfigured && serverTitlesKey != serverDetailKey
                    let waiting = checkingPlex || wrapper.checkingLibraryCopies || awaitingServer
                    if !waiting || (watchOrder.mode == .custom && available.first != nil && available.first == watchOrder.ids.first) { break }
                    do { try await Task.sleep(for: .milliseconds(50)) } catch { return }
                }
                guard !Task.isCancelled else { return }
                checkingPriority = false
                guard request.owner == watchOwner, identity == presentationIdentity else { return }
                let sources = options(request, allowBrowser: allowBrowser)
                if watchOrder.mode == .automatic {
                    if !sources.isEmpty && sources.allSatisfy({ $0.hasPrefix("web:") }) {
                        watchOptions = sources; pendingWatch = request
                    } else { defaultWatch(season: season, episode: episode) }
                } else if let source = watchOrder.decision(sources) {
                    routeWatch(source, request, remaining: Array(sources.dropFirst()))
                } else if sources.isEmpty { defaultWatch(season: season, episode: episode) }
                else { watchOptions = sources; pendingWatch = request }
            }
            return
        }
        defaultWatch(season: season, episode: episode)
    }

    private func defaultWatch(season: Int32?, episode: Int32?) {
        if playDownloaded(season: season, episode: episode) { return }
        if let selectedServer, season == primarySeason, episode == primaryEpisode,
           selectedServer.detail.entry.type == "movie" || selectedServer.detail.entry.type == "episode" {
            openSelectedServer(selectedServer, season: season, episode: episode)
            return
        }
        if plexConfigured && (plexMatch != nil || checkingPlex) {
            let canFallBack = wrapper.canSearchOtherSources || wrapper.checkingLibraryCopies ||
                wrapper.hasLibraryCopy(season: season, episode: episode) || hasEmbyCopy(season: season, episode: episode)
            openPlex(season: season, episode: episode,
                otherwise: canFallBack ? { watchWithExistingSources(season: season, episode: episode) } : nil)
        } else { watchWithExistingSources(season: season, episode: episode) }
    }

    private func offlineRecord(season: Int32?, episode: Int32?) -> Download? {
        guard let item = wrapper.state.mediaItem else { return nil }
        guard item.type == .movie || (item.type == .series && season != nil && episode != nil) else { return nil }
        if let record = offline.record(mediaID: item.id, type: item.type, season: season, episode: episode) {
            return record
        }
        guard season == primarySeason && episode == primaryEpisode else { return nil }
        for target in serverTitles {
            let entry = target.detail.entry
            guard entry.type == "movie" || entry.type == "episode" else { continue }
            if let record = offline.record(entry: entry, provider: target.connection.provider, server: target.connection.url) {
                return record
            }
        }
        return nil
    }

    private func playDownloaded(season: Int32?, episode: Int32?) -> Bool {
        guard let download = offlineRecord(season: season, episode: episode) else { return false }
        guard AppleFeatureAccess.allowed else { showLibraryAccess = true; return true }
        guard !openingLibraryCopy else { return true }
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        openingLibraryCopy = true
        downloadIntent = false
        downloadMessage = nil
        libraryPlaybackTask = Task { @MainActor in
            defer { openingLibraryCopy = false }
            do {
                let local = try await DownloadCatalogueViewModelWrapper().playback(downloadID: download.id)
                guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                router.playOffline(local)
            } catch {
                guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                downloadMessage = error.localizedDescription
                offline.refresh()
            }
        }
        return true
    }

    private func openSelectedServer(_ target: ServerLibraryTitle, season: Int32?, episode: Int32?) {
        guard !openingLibraryCopy, let item = wrapper.state.mediaItem else { return }
        let features = AppleViewModels.shared.nativeFeatures()
        let owner = features.owner(), key = serverDetailKey
        let selection = selectedServer?.key == target.key ? preferredTracks : suggestedTracks(target)
        let server = target.connection
        openingLibraryCopy = true; plexPlaybackError = nil
        libraryPlaybackTask = Task { @MainActor in
            defer { openingLibraryCopy = false }
            do {
                let route = try await serverLibrary.playbackVersion(provider: server.provider, serverUrl: server.url,
                    id: target.detail.entry.id, versionId: selection.versionID, audioId: selection.audioID,
                    subtitleId: selection.subtitleID, preferNativeHdr10: true)
                guard !Task.isCancelled, key == serverDetailKey, owner == features.owner() else { return }
                guard let route, features.stageServerLibraryPlayback(route: route, expectedOwner: owner) else {
                    plexPlaybackError = "This title isn’t available on this server."; return
                }
                wrapper.cancelSourceLookup()
                if let season, let episode, item.type == .series {
                    wrapper.viewModel.selectEpisodeForPlayback(season: season, episode: episode, pinPlaybackTarget: true)
                }
                let token = AppleViewModels.shared.playback().begin(state: wrapper.state)
                let tracks = AppleInitialTrackSelection(audioIndex: route.initialAudioIndex?.intValue,
                    subtitleIndex: route.initialSubtitleIndex?.intValue, subtitlesEnabled: route.subtitlesEnabled?.boolValue)
                showStreamPicker = false
                playbackSession.present(url: route.url, title: route.title, token: token, initialTracks: tracks)
            } catch {
                if !Task.isCancelled, key == serverDetailKey, owner == features.owner() {
                    plexPlaybackError = "Couldn’t play from this server. Check the connection and selected tracks, then try again."
                }
            }
        }
    }

    private func watchWithExistingSources(season: Int32?, episode: Int32?) {
        playbackChoiceSeason = season; playbackChoiceEpisode = episode
        if !wrapper.checkingLibraryCopies, !wrapper.hasLibraryCopy(season: season, episode: episode),
           hasEmbyCopy(season: season, episode: episode) {
            openLibraryCopy(season: season, episode: episode, emby: true)
            return
        }
        switch DetailWatchAction.resolve(libraryCheckPending: wrapper.checkingLibraryCopies,
            libraryCopy: wrapper.hasLibraryCopy(season: season, episode: episode),
            playbackSources: wrapper.canSearchOtherSources, hasTrailer: wrapper.state.mediaItem != nil) {
        case .waitForLibrary: waitingForLibraryChoice = true
        case .chooseLocation: showPlaybackChoice = true
        case .library: openLibraryCopy(season: season, episode: episode)
        case .sources: watchSources(season: season, episode: episode)
        case .trailer: showTrailer = true
        case .unavailable: break
        }
    }

    private func watchSources(season: Int32?, episode: Int32?) {
        manualSourceSeason = nil; manualSourceEpisode = nil; plexPlaybackError = nil
        if wrapper.state.mediaItem?.type == .series {
            if let season, let episode {
                wrapper.fetchStreamsForEpisode(season: season, episode: episode)
            } else { wrapper.playNextEpisode() }
        } else { wrapper.fetchStreams() }
    }

    private var findingPlayback: Bool {
        checkingPriority || waitingForLibraryChoice || wrapper.state.isLoadingStreams || wrapper.state.isResolving || wrapper.state.preparing != nil || wrapper.state.isInspectingSourceLanguages
    }

    private var resumeFraction: Double? {
        if wrapper.state.mediaItem?.type == .series {
            guard let next = wrapper.state.nextEpisode, next.season == primarySeason, next.episode == primaryEpisode,
                  next.mode == .resumeInProgress, let fraction = next.progressPercent?.doubleValue,
                  fraction > 0, fraction < 1 else { return nil }
            return fraction
        }
        guard let progress = wrapper.state.watchProgress, progress.mediaId == wrapper.state.mediaItem?.id,
              progress.progressPercent > 0.02, progress.progressPercent < 0.9 else { return nil }
        return Double(progress.progressPercent)
    }

    private var watchLabel: String {
        guard wrapper.state.mediaItem?.type == .series else {
            guard let fraction = resumeFraction else { return "Watch now" }
            return "Resume · \(Int((fraction * 100).rounded()))%"
        }
        if let next = wrapper.state.nextEpisode, next.season == primarySeason, next.episode == primaryEpisode {
            if let fraction = resumeFraction {
                return "Resume S\(next.season) E\(next.episode) (\(Int((fraction * 100).rounded()))%)"
            }
            return next.label.replacingOccurrences(of: "Play ", with: "Watch ")
        }
        if let season = primarySeason, let episode = primaryEpisode { return "Watch S\(season) E\(episode)" }
        return "Watch next episode"
    }

    private func openLibraryCopy(season: Int32?, episode: Int32?, emby: Bool = false) {
        guard AppleFeatureAccess.allowed else { showLibraryAccess = true; return }
        guard let item = wrapper.state.mediaItem, !openingLibraryCopy, item.type != .series || (season != nil && episode != nil) else { return }
        let features = AppleViewModels.shared.nativeFeatures()
        let owner = features.owner()
        let provider = emby ? "Emby" : "Jellyfin"
        openingLibraryCopy = true
        libraryPlaybackTask?.cancel()
        libraryPlaybackTask = Task { @MainActor in
            defer { openingLibraryCopy = false }
            do {
                let routes = try await features.libraryServerPlaybackOptions(item: item,
                    season: season.map { KotlinInt(value: $0) }, episode: episode.map { KotlinInt(value: $0) },
                    provider: provider, serverUrl: nil)
                guard !Task.isCancelled, owner == features.owner(), wrapper.state.mediaItem?.id == item.id else { return }
                let choices = LibraryPlaybackChoices(routes: routes, item: item, owner: owner, season: season, episode: episode)
                if routes.count > 1 { libraryChoices = choices }
                else if let route = routes.first { playLibraryChoice(route, choices: choices) }
                else { downloadMessage = "No \(provider) server can play this video right now." }
            } catch {
                if !Task.isCancelled { downloadMessage = "Couldn’t play this video from \(provider)." }
            }
        }
    }

    private func playLibraryChoice(_ route: LibraryServerPlayback, choices: LibraryPlaybackChoices) {
        guard AppleFeatureAccess.allowed, wrapper.state.mediaItem?.id == choices.item.id,
              AppleViewModels.shared.nativeFeatures().stageLibraryServerPlayback(route: route, expectedOwner: choices.owner) else { return }
        wrapper.cancelSourceLookup()
        if let season = choices.season, let episode = choices.episode, choices.item.type == .series {
            wrapper.viewModel.selectEpisodeForPlayback(season: season, episode: episode, pinPlaybackTarget: true)
        }
        let token = AppleViewModels.shared.playback().begin(state: wrapper.viewModel.state.value as! DetailUiState)
        showStreamPicker = false
        router.navigate(to: .player(streamUrl: route.url, title: choices.item.title, playbackToken: token))
    }

    private func openPlex(season: Int32?, episode: Int32?, choose: Bool = false, otherwise: (() -> Void)? = nil) {
        guard AppleFeatureAccess.allowed else { showLibraryAccess = true; return }
        guard plexConfigured, let item = wrapper.state.mediaItem, let key = plexLookupKey, !openingPlex else { return }
        if item.type == .series && (season == nil || episode == nil) {
            if let otherwise { otherwise() } else { plexPlaybackError = "Choose an episode to play from Plex." }
            return
        }
        // A manual Plex selection wins over pending provider search or autoplay.
        wrapper.cancelSourceLookup()
        downloadIntent = false
        let features = AppleViewModels.shared.nativeFeatures(), owner = features.owner(), match = plexMatch
        openingPlex = true; plexPlaybackError = nil
        plexPlaybackTask = Task { @MainActor in
            defer { openingPlex = false }
            do {
                let routes = try await features.plexPlaybackOptions(item: item, match: match,
                    season: season.map { KotlinInt(value: $0) }, episode: episode.map { KotlinInt(value: $0) }, preferNativeHdr10: true)
                guard !Task.isCancelled, owner == features.owner(), key == plexLookupKey else { return }
                guard let route = routes.first else {
                    if let otherwise {
                        otherwise()
                    } else { plexPlaybackError = item.type == .series ? "This episode isn’t available on your Plex server." : "This title isn’t available on your Plex server." }
                    return
                }
                let choices = PlexPlaybackChoices(routes: routes, item: item, owner: owner, key: key, season: season, episode: episode)
                let quality = preferences.state.watchNowQuality
                if !choose && quality.preferred > 0, let best = routes.min(by: {
                    quality.rank(description: $0.sourceLabel, target: quality.preferred) < quality.rank(description: $1.sourceLabel, target: quality.preferred)
                }) { playPlexChoice(best, choices: choices) }
                else if choose || routes.count > 1 { plexChoices = choices }
                else { playPlexChoice(route, choices: choices) }
            } catch {
                guard !Task.isCancelled, owner == features.owner() else { return }
                if let otherwise { otherwise() }
                else { plexPlaybackError = "Couldn’t play from Plex. Check your server connection and try again." }
            }
        }
    }

    private func plexChoiceBinding(inSourcePicker: Bool) -> Binding<PlexPlaybackChoices?> {
        Binding(get: { showStreamPicker == inSourcePicker ? plexChoices : nil }, set: { value in
            if showStreamPicker == inSourcePicker { plexChoices = value }
        })
    }

    private func plexSourcePicker(_ choices: PlexPlaybackChoices) -> some View {
        NavigationStack {
            List(choices.routes, id: \.url) { route in
                Button { playPlexChoice(route, choices: choices) } label: {
                    VStack(alignment: .leading, spacing: 4) {
                        Label(route.sourceLabel, systemImage: "play.circle").font(.headline)
                        if let audio = route.audioDescription { ServerDetailInfoRow(title: "Audio", value: audio) }
                        if let subtitles = route.subtitleDescription { ServerDetailInfoRow(title: "Subtitles", value: subtitles) }
                    }
                    .padding(.vertical, 9)
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle("Choose Plex version")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { plexChoices = nil } } }
        }
        .presentationDetents([.medium, .large])
    }

    private func playPlexChoice(_ route: PlexMediaPlayback, choices: PlexPlaybackChoices) {
        guard choices.key == plexLookupKey, AppleFeatureAccess.allowed,
              AppleViewModels.shared.nativeFeatures().stagePlexPlayback(route: route, expectedOwner: choices.owner) else { return }
        wrapper.cancelSourceLookup()
        if let season = choices.season, let episode = choices.episode, choices.item.type == .series {
            wrapper.viewModel.selectEpisodeForPlayback(season: season, episode: episode, pinPlaybackTarget: true)
        }
        let token = AppleViewModels.shared.playback().begin(state: wrapper.viewModel.state.value as! DetailUiState)
        plexChoices = nil; wrapper.dismissStreamPicker()
        showStreamPicker = false; manualSourceSeason = nil; manualSourceEpisode = nil
        router.navigate(to: .player(streamUrl: route.url, title: choices.item.title, playbackToken: token))
    }

    /// Fit the episode and progress in the play pill before wrapping any
    /// controls. VoiceOver still gets the full playback target.
    private func episodeAction(season: Int32, episode: Int32) -> some View {
        let target = "S\(season) E\(episode)"
        let fraction = resumeFraction
        return VStack(spacing: 1) {
            HStack(spacing: 5) {
                Image(systemName: "play.fill").font(.caption.bold())
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 4) {
                        AppleUIText(fraction == nil ? "Watch" : "Resume")
                        Text(verbatim: target)
                    }.fixedSize()
                    Text(verbatim: target).minimumScaleFactor(0.75)
                }
            }
            .font(.subheadline.bold()).lineLimit(1)
            if let fraction {
                HStack(spacing: 6) {
                    ProgressView(value: fraction).progressViewStyle(.linear).tint(.black.opacity(0.78))
                    Text(verbatim: "\(Int((fraction * 100).rounded()))%")
                        .font(.caption2.bold().monospacedDigit()).fixedSize()
                }
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(watchLabel)
    }

    @ViewBuilder
    private func playbackAction(_ item: MediaItem, inline: Bool) -> some View {
        if offlineRecord(season: primarySeason, episode: primaryEpisode) != nil ||
            selectedServer != nil || plexMatch != nil || wrapper.hasLibraryCopy(season: primarySeason, episode: primaryEpisode) ||
            hasEmbyCopy(season: primarySeason, episode: primaryEpisode) || wrapper.canSearchOtherSources ||
            !websites(primarySeason, primaryEpisode).isEmpty {
            Button { watch() } label: {
                HStack {
                    if openingLibraryCopy || openingPlex || findingPlayback {
                        ProgressView().tint(.white)
                        AppleUIText(openingLibraryCopy || openingPlex ? "Opening…" : "Finding source…")
                            .font(.subheadline)
                    } else if inline, item.type == .series {
                        if let season = primarySeason, let episode = primaryEpisode {
                            episodeAction(season: season, episode: episode)
                        } else {
                            AppleUILabel("Watch now", systemImage: "play.fill")
                                .font(.headline).lineLimit(1).minimumScaleFactor(0.75)
                                .accessibilityLabel(watchLabel)
                        }
                    } else {
                        VStack(spacing: 6) {
                            AppleUILabel(watchLabel, systemImage: "play.fill")
                                .font(.headline).multilineTextAlignment(.center)
                            if let fraction = resumeFraction {
                                ProgressView(value: fraction).progressViewStyle(.linear)
                                    .tint(.black.opacity(0.78)).frame(maxWidth: 240)
                                    .accessibilityHidden(true)
                            }
                        }
                    }
                }
                .frame(minWidth: inline ? 80 : nil, idealWidth: inline && item.type == .series ? 106 : nil,
                       maxWidth: .infinity, minHeight: inline ? 32 : nil)
            }
            .buttonStyle(AppleAccessButtonStyle(tone: .primary, expanded: true, compact: inline))
            .disabled(openingLibraryCopy || openingPlex || findingPlayback || (item.type == .series && primaryEpisode == nil))
            .accessibilityIdentifier("detail.watch")
        } else if wrapper.checkingLibraryCopies || checkingPlex {
            ProgressView("Checking library…").frame(maxWidth: .infinity, minHeight: 44)
        } else if wrapper.libraryCopyError == nil && AppleViewModels.shared.nativeFeatures().canOpenExternalLibrary() {
            Button { router.navigate(to: .settingsGroup(.connections)) } label: {
                Label("Configure sources", systemImage: "link").font(.headline).frame(maxWidth: .infinity)
            }
            .buttonStyle(AppleAccessButtonStyle(tone: .primary, expanded: true, compact: inline))
            .accessibilityIdentifier("detail.configureSources")
        }
    }

    private func secondaryActions(_ item: MediaItem, inline: Bool, spacing: CGFloat = 0) -> some View {
        HStack(alignment: .top, spacing: spacing) {
            ServerDetailAction(title: wrapper.updatingWatchlist ? "Updating…" : wrapper.inWatchlist ? "In Watchlist" : "Watchlist",
                symbol: wrapper.updatingWatchlist ? "hourglass" : wrapper.inWatchlist ? "bookmark.fill" : "bookmark", selected: wrapper.inWatchlist,
                identifier: "detail.quickWatchlist", iconOnly: inline, action: wrapper.toggleWatchlist)
                .disabled(wrapper.updatingWatchlist)
            ServerDetailAction(title: wrapper.isFavorite ? "Favorited" : "Favorite",
                symbol: wrapper.isFavorite ? "heart.fill" : "heart", selected: wrapper.isFavorite,
                identifier: "detail.quickFavorite", iconOnly: inline, action: wrapper.toggleFavorite)
            ServerDetailAction(title: "Trailer", symbol: "film", identifier: "detail.quickTrailer", iconOnly: inline) { showTrailer = true }
            DetailLibraryActions(wrapper: wrapper,
                onChooseCollection: item.type == .movie ? { showCollectionChooser = true } : nil,
                websites: websites(primarySeason, primaryEpisode),
                onOpenWebsite: { openWebsite($0, season: primarySeason, episode: primaryEpisode) },
                onChooseSource: wrapper.canSearchOtherSources || plexConfigured ? { requestPlaybackSources() } : nil,
                onPlayOnDevice: PairedDevicePlayback(item: item).map { playback in { devicePlayback = playback } },
                onSetUpLibraryRequests: { router.navigate(to: .automationConnections) },
                onChoosePlexSource: plexConfigured && (item.type != .series || primaryEpisode != nil) ? {
                    openPlex(season: primarySeason, episode: primaryEpisode, choose: true)
                } : nil,
                onWatchJellyfin: wrapper.hasLibraryCopy(season: primarySeason, episode: primaryEpisode) ? {
                    openLibraryCopy(season: primarySeason, episode: primaryEpisode)
                } : nil,
                onWatchEmby: hasEmbyCopy(season: primarySeason, episode: primaryEpisode) ? {
                    openLibraryCopy(season: primarySeason, episode: primaryEpisode, emby: true)
                } : nil,
                requestSites: requestSites, confirmedServerCopy: selectedServer != nil || wrapper.hasLibraryCopy() || currentEmby?.availability.titleAvailable == true,
                iconOnly: inline)
        }
        .buttonStyle(.plain)
    }

    private func actionButtons(_ item: MediaItem) -> some View {
        let spacing: CGFloat = actionSizeClass == .regular ? 12 : 6
        return VStack(alignment: .leading, spacing: 10) {
            // Fit the localized playback label at its natural width. Preserve readable
            // labels and touch targets if the window or text size needs a second row.
            ViewThatFits(in: .horizontal) {
                if !actionTypeSize.isAccessibilitySize {
                    HStack(spacing: spacing) {
                        playbackAction(item, inline: true)
                        secondaryActions(item, inline: true, spacing: spacing)
                    }
                }
                VStack(spacing: 10) {
                    playbackAction(item, inline: false)
                    secondaryActions(item, inline: false).frame(maxWidth: 360)
                }
            }
            .frame(maxWidth: 448, alignment: .leading)
            .frame(maxWidth: .infinity, alignment: .leading)
            if let message = wrapper.watchlistMessage {
                AppleUILabel(message, systemImage: "exclamationmark.circle").font(.callout)
                    .foregroundStyle(.secondary).accessibilityIdentifier("detail.watchlist.error")
            }
            if let plexPlaybackError, !showStreamPicker {
                AppleUILabel(plexPlaybackError, systemImage: "exclamationmark.circle").font(.callout)
                    .foregroundStyle(.secondary).accessibilityIdentifier("detail.plexPlaybackError")
            }
            if let error = wrapper.libraryCopyError, !wrapper.canSearchOtherSources {
                Button { Task { await wrapper.inspectLibraryCopies() } } label: { AppleUILabel(error, systemImage: "arrow.clockwise") }
                    .font(.subheadline).frame(minHeight: 44).accessibilityIdentifier("detail.retryLibraryCopies")
            }
            if findingPlayback {
                Button("Cancel") { waitingForLibraryChoice = false; wrapper.cancelSourceLookup() }.font(.subheadline)
            }
        }
    }

    // MARK: - Cast Section

    @ViewBuilder
    private func castSection(_ item: MediaItem) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            SectionHeader(title: "Cast")
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: 12) {
                    ForEach(item.cast, id: \.id) { person in
                        Button {
                            router.navigate(to: .person(personId: person.id))
                        } label: {
                            CastAvatar(
                                name: person.name,
                                character: person.character,
                                imageUrl: person.profileUrl
                            )
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal)
            }
        }
    }

    // MARK: - Rating Section

    @ViewBuilder
    private func ratingSection() -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("Your Rating")
                    .font(SVFont.sectionTitle)
                    .foregroundColor(SVColor.onSurface)
                Spacer()
                if let rating = wrapper.state.userRating {
                    Button {
                        wrapper.setUserRating(nil)
                    } label: {
                        Text("Clear")
                            .font(.caption)
                            .foregroundColor(SVColor.amber)
                    }
                    Text("\(rating.int32Value)/10")
                        .font(.subheadline)
                        .fontWeight(.semibold)
                        .foregroundColor(SVColor.amber)
                }
            }

            HStack(spacing: 4) {
                ForEach(1..<11) { i in
                    let currentRating = wrapper.state.userRating?.int32Value ?? 0
                    Button {
                        wrapper.setUserRating(Int32(i))
                    } label: {
                        Image(systemName: i <= currentRating ? "star.fill" : "star")
                            .font(.system(size: 20))
                            .foregroundColor(i <= currentRating ? SVColor.rating : SVColor.surfaceVariant)
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }

    // MARK: - Similar Section

    @ViewBuilder
    private func similarSection() -> some View {
        let similar = wrapper.state.similar as? [MediaItem] ?? []
        VStack(alignment: .leading, spacing: 8) {
            SectionHeader(title: "Similar")
            HorizontalShelf(items: similar) { similarItem in
                router.navigate(to: .media(similarItem))
            }
        }
    }
}

private struct PhoneDetailControls: View {
    static let height: CGFloat = 48
    private static let buttonHeight: CGFloat = 44
    private static let trailerWidth: CGFloat = 100

    let title: String
    let showsTitle: Bool
    let hasTrailer: Bool
    let goBack: () -> Void
    let playTrailer: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private var showsTrailerText: Bool { !dynamicTypeSize.isAccessibilitySize }

    var body: some View {
        HStack {
            Button(action: goBack) {
                Image(systemName: "chevron.backward")
                    .font(.body.weight(.semibold))
                    .frame(width: Self.buttonHeight, height: Self.buttonHeight)
                    .background(.regularMaterial, in: Circle())
            }
            .accessibilityLabel("Back")
            .accessibilityIdentifier("detail.controls.back")

            Spacer()

            if hasTrailer {
                Button(action: playTrailer) {
                    ViewThatFits(in: .horizontal) {
                        if showsTrailerText {
                            Label("Trailer", systemImage: "play.rectangle").fixedSize()
                        }
                        Image(systemName: "play.rectangle")
                    }
                    .font(.subheadline.weight(.semibold))
                    .padding(.horizontal, 10)
                    .frame(minWidth: Self.buttonHeight, maxWidth: showsTrailerText ? Self.trailerWidth : Self.buttonHeight,
                           minHeight: Self.buttonHeight)
                    .background(.regularMaterial, in: Capsule())
                }
                .accessibilityLabel("Trailer")
                .accessibilityIdentifier("detail.controls.trailer")
            }
        }
        .buttonStyle(.plain)
        .overlay {
            Text(title)
                .font(.subheadline.weight(.semibold))
                .lineLimit(1)
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(.regularMaterial, in: Capsule())
                .padding(.horizontal, hasTrailer && showsTrailerText ? Self.trailerWidth + 6 : Self.buttonHeight + 6)
                .opacity(showsTitle ? 1 : 0)
                .accessibilityHidden(!showsTitle)
                .accessibilityIdentifier("detail.compactTitle")
                .accessibilityAddTraits(.isHeader)
                .allowsHitTesting(false)
                .animation(reduceMotion ? nil : .easeInOut(duration: 0.18), value: showsTitle)
        }
        .frame(height: Self.height, alignment: .bottom)
        .padding(.horizontal, 16)
    }
}
