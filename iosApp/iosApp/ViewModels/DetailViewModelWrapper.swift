import Foundation
import shared

@MainActor final class DetailViewModelWrapper: ObservableObject {
    let viewModel: DetailViewModel
    private let ownsViewModel: Bool
    @Published var state: DetailUiState
    private struct WatchlistStatus: Equatable {
        var saved = false
        var updating = false
    }
    @Published private var watchlistStatus = WatchlistStatus()
    var inWatchlist: Bool { watchlistStatus.saved }
    var updatingWatchlist: Bool { watchlistStatus.updating }
    @Published private(set) var watchlistMessage: String?
    @Published private(set) var isFavorite = false
    @Published private(set) var loadingError: String?
    @Published private(set) var playableLibraryCopies = Set<String>()
    @Published private(set) var jellyfinAvailabilityChecked = false
    @Published private(set) var checkingLibraryCopies = true
    @Published private(set) var canSearchOtherSources = false
    @Published private(set) var libraryCopyError: String?
    private var libraryLookupGeneration = UUID()
    private var loadingDeadline: Task<Void, Never>?
    private let watchlist = KoinViewModelFactory.watchlistViewModel()
    private var watchlistCollector: Closeable?
    private var watchlistAction: (owner: String, itemID: String, type: MediaType, mutationID: String)?
    private let favorites = AppleViewModels.shared.nativeFeatures().mediaFavorites()
    private var favoritesCollector: Closeable?

    private var collector: Closeable?
    private var repairedPresentation: String?
    private var catalogueOwner: String?
    private var catalogueInitialSelectionKey: String?
    #if DEBUG
    private var timedDetail: String?
    #endif
    @Published private(set) var selectedSource: ParsedStream?
    @Published private(set) var waitingForProviderRecovery = false
    var sourceOpeningError: String? { state.resolveError }
    private let providerRecovery = AppleProviderPreparationRecovery()
    private var providerRecoveryTask: Task<Void, Never>?
    private var sourceLookupGeneration = UUID()

    init(viewModel injected: DetailViewModel? = nil) {
        let viewModel = injected ?? KoinViewModelFactory.detailViewModel()
        self.ownsViewModel = injected == nil
        self.viewModel = viewModel
        self.state = viewModel.state.value as! DetailUiState
        self.collector = nil

        collector = FlowCollectorHelper.shared.collect(flow: viewModel.state) { [weak self] _ in
            DispatchQueue.main.async {
                // A queued pre-cancellation snapshot must not launch the old episode
                // after Close or a new lookup. StateFlow's current value is authoritative.
                if let self, let s = self.viewModel.state.value as? DetailUiState, self.state !== s {
                    let oldItem = self.state.mediaItem
                    if let resolved = s.resolvedStream,
                       resolved.url != self.state.resolvedStream?.url,
                       let stream = self.selectedSource ?? s.autoPlayStream,
                       let url = URL(string: resolved.url) {
                        AppleSourceTrackCache.shared.associate(stream: stream, url: url,
                            owner: AppleViewModels.shared.nativeFeatures().owner())
                    }
                    self.state = s
                    #if DEBUG
                    if ProcessInfo.processInfo.arguments.contains("--torve-detail-opening-review") {
                        let episodes = s.seasonDetail?.episodes as? [Episode] ?? []
                        let diagnostic: [String: Any] = ["time": Date().timeIntervalSince1970,
                            "language": ApplePreferencesStore.shared.state.appLanguage.code,
                            "id": s.mediaItem?.id ?? "", "title": s.mediaItem?.title ?? "",
                            "overview": s.mediaItem?.overview ?? "", "loading": s.isLoading,
                            "cast": s.mediaItem?.cast.count ?? 0, "season": s.selectedSeason,
                            "episodes": episodes.count, "loadingEpisodes": s.isLoadingSeasonDetail,
                            "episodeNames": episodes.prefix(3).map(\.name),
                            "pendingTranslations": s.seasonDetail?.metadataPending ?? false]
                        if let bytes = try? JSONSerialization.data(withJSONObject: diagnostic) {
                            try? bytes.write(to: FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
                                .appendingPathComponent("detail-live.json"), options: .atomic)
                        }
                    }
                    #endif
                    if !s.isLoading, let item = s.mediaItem, !item.isStubDetail, !item.isContentPlaceholder,
                       let id = item.tmdbId?.stringValue {
                        let type = item.type == .series ? "tv" : "movie"
                        let language = ApplePreferencesStore.shared.state.appLanguage.code
                        let signature = "\(type):\(id):\(language):\(item.posterUrl ?? ""):\(item.backdropUrl ?? "")"
                        if self.repairedPresentation != signature {
                            self.repairedPresentation = signature
                            Task { await AppleMediaLocalization.refreshCached(id:id,type:type,language:language) }
                        }
                    }
                    #if DEBUG
                    if !s.isLoading, let item = s.mediaItem, self.timedDetail != item.id {
                        self.timedDetail = item.id
                        AppleScrollPerformanceMetrics.event("detail.ready", id: item.id)
                    }
                    #endif
                    if !s.isResolving, s.preparing == nil, s.resolvedStream == nil {
                        self.recoverExistingPreparation(error: s.resolveError)
                    }
                    if !s.isLoading {
                        self.loadingDeadline?.cancel()
                        if s.mediaItem != nil, self.loadingError != nil { self.loadingError = nil }
                    }
                    // Source and episode updates do not change library membership.
                    // An extension detail may add a TMDB or IMDb ID to the search seed.
                    if oldItem?.id != s.mediaItem?.id || oldItem?.type != s.mediaItem?.type ||
                        oldItem?.tmdbId?.int32Value != s.mediaItem?.tmdbId?.int32Value || oldItem?.imdbId != s.mediaItem?.imdbId {
                        self.refreshWatchlistStatus()
                        self.refreshFavoriteStatus()
                    }
                }
            }
        }
        watchlistCollector = FlowCollectorHelper.shared.collect(flow: watchlist.state) { [weak self] _ in
            DispatchQueue.main.async { self?.refreshWatchlistStatus() }
        }
        favoritesCollector = FlowCollectorHelper.shared.collect(flow: favorites.state) { [weak self] _ in
            DispatchQueue.main.async { self?.refreshFavoriteStatus() }
        }
        favorites.refresh(force: false)
    }

    deinit {
        providerRecoveryTask?.cancel(); loadingDeadline?.cancel()
        collector?.close(); watchlistCollector?.close(); favoritesCollector?.close()
        // The TV presenter releases its own injected model.
        if ownsViewModel { viewModel.clear() }
    }

    private func watchlistKey(_ item: MediaItem) -> String {
        if let id = item.tmdbId, id.int32Value > 0 { return id.stringValue }
        return item.id // The shared membership check also normalizes tmdb:movie:123.
    }

    private func refreshWatchlistStatus() {
        let current = watchlist.state.value as? WatchlistUiState
        let item = state.mediaItem
        if let action = watchlistAction,
           action.itemID != item?.id || action.type != item?.type || action.mutationID != current?.mutationState.mediaId ||
            action.owner != AppleViewModels.shared.nativeFeatures().owner() {
            watchlistAction = nil
        }
        var status = WatchlistStatus()
        if let item, let current {
            let key = watchlistKey(item)
            status.saved = current.containsMedia(mediaId: key)
            status.updating = current.isMutatingMedia(mediaId: key)
            if let action = watchlistAction, action.mutationID != key {
                // The detail can finish resolving the provider ID while a save is pending.
                status.updating = status.updating || current.isMutatingMedia(mediaId: action.mutationID)
            }
        }
        if status != watchlistStatus { watchlistStatus = status }
        // All details observe the same watchlist. Only the initiating title owns an error.
        let message = watchlistAction == nil ? nil : (current?.mutationState as? WatchlistMutationStateError)?.userMessage
        if watchlistMessage != message { watchlistMessage = message }
    }

    private func refreshFavoriteStatus() {
        var selected = false
        if let item = state.mediaItem, let saved = favorites.state.value as? MediaFavoritesState {
            selected = AppleViewModels.shared.nativeFeatures().isMediaFavorite(item: item, state: saved)
        }
        if selected != isFavorite { isFavorite = selected }
    }

    func toggleFavorite() {
        guard let item = state.mediaItem, !item.isContentPlaceholder else { return }
        favorites.toggleFavorite(item: item)
    }

    // MARK: - Load

    func loadDetail(mediaType: String, mediaId: String) {
        loadingDeadline?.cancel()
        loadingError = nil
        if ExtensionRuntimePolicy.shared.userMetadataOnly {
            let owner = AppleViewModels.shared.nativeFeatures().owner()
            Task { [weak self] in
                guard let self else { return }
                if let seed = AppleDetailSelection.item(id: mediaId, type: mediaType) {
                    await self.loadCatalogueDetail(AppleCatalogueDetail.shared.encode(item: seed))
                } else if let item = try? await AppleViewModels.shared.nativeFeatures().extensionMetadata(
                    mediaId: mediaId, type: mediaType, language: ApplePreferencesStore.shared.state.appLanguage.code),
                          owner == AppleViewModels.shared.nativeFeatures().owner() {
                    self.loadExtensionDetail(AppleCatalogueDetail.shared.encode(item: item))
                } else if owner == AppleViewModels.shared.nativeFeatures().owner() {
                    self.loadingError = "Install a metadata extension that supports this title in Extensions."
                }
            }
            return
        }
        guard let id = AppleDetailNavigation.shared.catalogId(mediaId: mediaId)?.int32Value,
              mediaType == "tv" || mediaType == "movie" else {
            loadingError = "Details aren’t available for this title yet. Please return to the list and try another title."
            return
        }
        if let item = AppleDetailSelection.item(id: String(id), type: mediaType) {
            viewModel.loadDetailWithSeed(type: mediaType, id: id, seedJSON: AppleCatalogueDetail.shared.encode(item: item))
        } else {
            viewModel.loadDetail(type: mediaType, id: id)
        }
        #if DEBUG
        timedDetail = nil
        AppleScrollPerformanceMetrics.event("detail.open", id: mediaId)
        #endif
        loadingDeadline = Task { [weak self] in
            do { try await Task.sleep(for: .seconds(30)) } catch { return }
            guard let self, self.state.isLoading, self.state.mediaItem == nil else { return }
            self.loadingError = "Loading details is taking too long. Check your connection and try again."
        }
    }

    func loadExtensionDetail(_ json: String) {
        loadingDeadline?.cancel()
        loadingError = nil
        viewModel.loadExtensionDetail(json: json)
    }

    func loadCatalogueDetail(_ json: String, initialSeason: Int32? = nil, initialEpisode: Int32? = nil) async {
        loadingDeadline?.cancel()
        loadingError = nil
        let features = AppleViewModels.shared.nativeFeatures(), owner = features.owner()
        // Source-supplied title/artwork is already available at the tap. Resolve
        // richer metadata in the background rather than hiding that selection.
        let seed = AppleCatalogueDetail.shared.decode(value: json)
        #if os(iOS)
        let language = ApplePreferencesStore.shared.state.appLanguage.code
        let key = ExtensionCardRatings.key(seed, language: language)
        let selection = PhoneDetailPreparation.shared.selection(seed, language: language)
        #else
        let selection = seed
        #endif
        let selectedJSON = AppleCatalogueDetail.shared.encode(item: selection)
        if catalogueOwner != owner || state.mediaItem?.id != selection.id || state.mediaItem?.type != selection.type {
            try? await viewModel.showExtensionDetailPreview(json: selectedJSON)
        }
        catalogueOwner = owner
        applyCatalogueInitialSelection(selection, owner: owner, season: initialSeason, episode: initialEpisode)
        // Keep the original catalogue source key so a tap can join the poster's
        // request even if a different installed provider supplied the detail.
        let detail = try? await features.catalogueDetail(seedJSON: json, language: ApplePreferencesStore.shared.state.appLanguage.code)
        guard !Task.isCancelled, owner == features.owner() else { return }
        #if os(iOS)
        guard language == ApplePreferencesStore.shared.state.appLanguage.code else { return }
        if let key, let detail, let resolved = AppleCatalogueDetail.shared.decodeCached(value: detail) {
            PhoneDetailPreparation.shared.remember(resolved, for: seed, language: language, key: key)
        }
        #endif
        try? await viewModel.completeExtensionDetail(json: detail ?? selectedJSON)
        applyCatalogueInitialSelection(selection, owner: owner, season: initialSeason, episode: initialEpisode)
    }

    private func applyCatalogueInitialSelection(_ selection: MediaItem, owner: String, season: Int32?, episode: Int32?) {
        let key = "\(owner):\(selection.type):\(selection.id)"
        guard !Task.isCancelled, let season, catalogueInitialSelectionKey != key,
              let current = viewModel.state.value as? DetailUiState, let item = current.mediaItem,
              item.id == selection.id, item.type == .series else { return }
        // Read the authoritative Kotlin state here. Its main-queue publication
        // to SwiftUI can still be pending when a fast cached detail completes.
        if item.tmdbId != nil && !ExtensionRuntimePolicy.shared.userMetadataOnly { viewModel.selectSeason(seasonNumber: season) }
        else if item.seasons.contains(where: { $0.seasonNumber == season }) { viewModel.selectExtensionSeason(number: season) }
        else { return }
        if let episode { viewModel.selectEpisodeForPlayback(season: season, episode: episode, pinPlaybackTarget: true) }
        catalogueInitialSelectionKey = key
    }

    // MARK: - Streams

    func inspectLibraryCopies() async {
        let generation = UUID()
        libraryLookupGeneration = generation
        playableLibraryCopies = []; jellyfinAvailabilityChecked = false; libraryCopyError = nil; checkingLibraryCopies = true
        let settings = ApplePreferencesStore.shared.state
        canSearchOtherSources = settings.hasStreamAddon
        guard let item = state.mediaItem else { checkingLibraryCopies = false; return }
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        defer { if generation == libraryLookupGeneration { checkingLibraryCopies = false } }
        do {
            let sourcesAvailable = try await AppleViewModels.shared.nativeFeatures().hasPlaybackSources().boolValue
            guard !Task.isCancelled, generation == libraryLookupGeneration,
                  owner == AppleViewModels.shared.nativeFeatures().owner(), state.mediaItem?.id == item.id else { return }
            canSearchOtherSources = sourcesAvailable
            let result = try await AppleViewModels.shared.nativeFeatures().catalogLibraryAvailability(item: item)
            guard !Task.isCancelled, generation == libraryLookupGeneration,
                  owner == AppleViewModels.shared.nativeFeatures().owner(), state.mediaItem?.id == item.id else { return }
            playableLibraryCopies = result?.playableKeys ?? []
            jellyfinAvailabilityChecked = result?.jellyfinChecked == true
            canSearchOtherSources = result?.canSearchSources ?? false
        } catch {
            guard !Task.isCancelled, generation == libraryLookupGeneration,
                  owner == AppleViewModels.shared.nativeFeatures().owner(), state.mediaItem?.id == item.id else { return }
            libraryCopyError = "Couldn’t check your library. Try again."
        }
    }

    func hasLibraryCopy(season: Int32? = nil, episode: Int32? = nil) -> Bool {
        if state.mediaItem?.type == .series {
            guard let season, let episode else { return false }
            return playableLibraryCopies.contains("s\(season)e\(episode)")
        }
        return playableLibraryCopies.contains("movie")
    }

    func fetchStreams() {
        guard AppleFeatureAccess.allowed else { return }
        cancelSourceLookup()
        viewModel.fetchStreams(season: nil, episode: nil, forceManualPick: false)
    }

    func fetchStreamsForEpisode(season: Int32, episode: Int32) {
        guard AppleFeatureAccess.allowed else { return }
        cancelSourceLookup()
        viewModel.fetchStreams(season: KotlinInt(value: season), episode: KotlinInt(value: episode), forceManualPick: false)
    }

    /// Browsing sources must never start the autoplay / cloud preparation flow.
    func browseSources(season: Int32? = nil, episode: Int32? = nil) {
        guard AppleFeatureAccess.allowed else { return }
        cancelSourceLookup()
        viewModel.fetchStreams(season: season.map { KotlinInt(value: $0) },
                               episode: episode.map { KotlinInt(value: $0) }, forceManualPick: true)
    }

    func continueEpisode(token: String, season: Int32, episode: Int32) {
        guard AppleFeatureAccess.allowed else { return }
        cancelSourceLookup()
        _ = AppleViewModels.shared.nativeFeatures().continueEpisode(sessions: AppleViewModels.shared.playback(),
            token: token, detail: viewModel, season: season, episode: episode)
    }

    func retrySources() {
        guard AppleFeatureAccess.allowed else { return }
        cancelSourceLookup()
        viewModel.refreshStreams(season: state.streamContextSeason, episode: state.streamContextEpisode)
    }

    func resolveStream(_ stream: ParsedStream) {
        guard AppleFeatureAccess.allowed else { return }
        cancelSourceLookup()
        selectedSource = stream
        // Resolve via SettingsViewModel provider (auto-play path uses this internally)
        let settings = KoinViewModelFactory.settingsViewModel()
        let provider = settings.getDebridProvider()
        let apiKey = settings.getDebridApiKey()
        viewModel.resolveStream(stream: stream, provider: provider, apiKey: apiKey)
    }

    func retrySelectedSource() {
        guard let stream = selectedSource else { return }
        if stream.accelerationProvenanceKind == .usenetNzbdav { selectUsenetSource(stream) }
        else { resolveStream(stream) }
    }

    func cancelSourceLookup() {
        // Use Android's existing cancellation path, including the cloud preparation poll.
        // Starting another episode must not leave that poll or isResolving active.
        viewModel.cancelSourceLookup()
        sourceLookupGeneration = UUID()
        providerRecoveryTask?.cancel(); providerRecoveryTask = nil
        providerRecovery.reset(); waitingForProviderRecovery = false
        selectedSource = nil
    }

    private func recoverExistingPreparation(error: String?) {
        guard providerRecoveryTask == nil, AppleProviderPreparationRecovery.accepts(error),
              let source = selectedSource, let service = AppleSourceProgressContext(source).service else { return }
        let account = AppleViewModels.shared.nativeFeatures().owner()
        guard let connection = AppleDownloadProgressConnections.read(owner: account, service: service) else { return }
        let generation = sourceLookupGeneration, recovery = providerRecovery
        providerRecoveryTask = Task { @MainActor [weak self] in
            await recovery.recover(error: error, release: source.title, connection: connection,
                isCurrent: { [weak self] in
                    guard let self else { return false }
                    return self.sourceLookupGeneration == generation && self.selectedSource === source &&
                        account == AppleViewModels.shared.nativeFeatures().owner() && AppleFeatureAccess.allowed &&
                        AppleDownloadProgressConnections.read(owner: account, service: service) == connection
                }, waiting: { [weak self] value in
                    guard self?.sourceLookupGeneration == generation else { return }
                    self?.waitingForProviderRecovery = value
                }, retry: { [weak self] in
                    guard let self else { return }
                    // Keep the recovery attempt consumed. Calling resolveStream(_:) here
                    // would reset it and could create an endless retry loop.
                    let settings = KoinViewModelFactory.settingsViewModel()
                    self.viewModel.resolveStream(stream: source, provider: settings.getDebridProvider(), apiKey: settings.getDebridApiKey())
                })
            if self?.sourceLookupGeneration == generation { self?.providerRecoveryTask = nil }
        }
    }

    // MARK: - Seasons

    func selectSeason(_ number: Int32) {
        guard let item = state.mediaItem else { return }
        if item.tmdbId == nil || ExtensionRuntimePolicy.shared.userMetadataOnly { viewModel.selectExtensionSeason(number: number); return }
        viewModel.selectSeason(seasonNumber: number)
    }

    // MARK: - Watched & Library

    func toggleWatched() {
        if state.isMarkedWatched {
            viewModel.markUnwatched()
        } else {
            viewModel.markWatched()
        }
    }

    func toggleWatchlist() {
        guard !updatingWatchlist, let item = state.mediaItem,
              let current = watchlist.state.value as? WatchlistUiState,
              !current.isMutatingMedia(mediaId: watchlistKey(item)) else { return }
        // toggleWatchlist clears the previous message when it starts. Clearing it
        // separately used to reset the shared in-flight guard on repeated taps.
        watchlist.toggleWatchlist(mediaItem: item)
        if let mutationID = (watchlist.state.value as? WatchlistUiState)?.mutationState.mediaId {
            watchlistAction = (AppleViewModels.shared.nativeFeatures().owner(), item.id, item.type, mutationID)
        }
        refreshWatchlistStatus()
    }

    func refreshLibraryAvailability() {
        viewModel.refreshMediaLifecycleStatus(force: true)
    }

    func requestLibraryCopy(season: Int32?) {
        viewModel.requestPermanentCopy(is4k: false, seasons: season.map { [KotlinInt(value: $0)] })
    }

    func retryLibraryRequest() {
        viewModel.retryMediaLifecycleRequest()
    }

    func removeLibraryRequest() {
        viewModel.deleteMediaLifecycleRequest()
    }

    func setUserRating(_ rating: Int32?) {
        if let r = rating {
            viewModel.setUserRating(rating: KotlinInt(value: r))
        } else {
            viewModel.setUserRating(rating: nil)
        }
    }

    func playNextEpisode() {
        guard AppleFeatureAccess.allowed else { return }
        cancelSourceLookup()
        viewModel.playNextEpisode()
    }

    func markSeasonWatched(_ seasonNumber: Int32) {
        viewModel.markSeasonWatched(seasonNumber: seasonNumber)
    }

    func markSeasonUnwatched(_ seasonNumber: Int32) {
        viewModel.markSeasonUnwatched(seasonNumber: seasonNumber)
    }

    func toggleEpisodeWatched(season: Int32, episode: Int32) {
        viewModel.toggleEpisodeWatched(seasonNumber: season, episodeNumber: episode)
    }

    func dismissStreamPicker() {
        cancelSourceLookup()
        viewModel.dismissStreamPicker()
    }

    func showManualPicker() {
        viewModel.showManualPicker()
    }

    func clearResolvedStream() {
        viewModel.clearResolvedStream()
    }

    // MARK: - NzbDAV / Usenet routing

    /// Fire when the source sheet becomes visible (false → true edge).
    /// Triggers the expanded warm pass for Usenet rows in the current
    /// stream list. Idempotent and safely a no-op when there are no
    /// Usenet rows; the shared coordinator dedupes.
    func onSourceSheetOpened() {
        guard AppleFeatureAccess.allowed else { return }
        viewModel.onSourceSheetOpened()
    }

    /// Route a USENET_NZBDAV row to the resolver. Non-Usenet rows must
    /// continue to use `resolveStream(...)` — the call site decides via
    /// `stream.accelerationProvenanceKind`.
    func selectUsenetSource(_ stream: ParsedStream) {
        guard AppleFeatureAccess.allowed else { return }
        cancelSourceLookup()
        selectedSource = stream
        viewModel.selectUsenetSource(stream: stream)
    }

    /// Acknowledge that the UI has consumed the Usenet playback intent
    /// (staged the handoff URL into the player). Clears the intent in
    /// shared state so a recomposition / re-render cannot re-launch
    /// playback for the same handoff.
    func consumeUsenetPlaybackIntent() {
        viewModel.consumeUsenetPlaybackIntent()
    }

    /// Optional explicit cleanup hook. Cancels any in-flight Usenet
    /// resolve / poll for this VM's content. Safe to call from a
    /// `.onDisappear` if the screen wants deterministic teardown.
    func clearUsenetWork() {
        viewModel.clear()
    }
}
