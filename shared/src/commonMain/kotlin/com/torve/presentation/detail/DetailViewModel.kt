package com.torve.presentation.detail

import com.torve.data.addon.ParsedStream
import com.torve.data.addon.playbackFileKey
import com.torve.data.addon.inspectForSelection
import com.torve.data.addon.ContinuationSelectionOrigin
import com.torve.data.addon.SourceContinuationSessionStore
import com.torve.data.addon.SourceProfile
import com.torve.data.addon.StreamContinuationSelector
import com.torve.data.addon.StreamSelector
import com.torve.data.addon.cinemaRecordingsLast
import com.torve.data.addon.isAddonHostedUrl
import com.torve.data.addon.isCinemaRecording
import com.torve.data.acceleration.StreamHandoffApiException
import com.torve.data.debrid.DebridMissingException
import com.torve.data.debrid.DebridNeedsReconnectException
import com.torve.data.debrid.DebridNoCachedStreamException
import com.torve.data.debrid.DebridServiceUnavailableException
import com.torve.data.debrid.DebridSourceBlockedException
import com.torve.data.contentpolicy.ContentPolicyCacheInvalidationCoordinator
import com.torve.data.contentpolicy.ContentPolicyRepository
import com.torve.data.kodi.KodiClient
import com.torve.data.kodi.KodiHost
import com.torve.data.simkl.SimklClient
import com.torve.data.simkl.SimklIds
import com.torve.data.simkl.SimklSyncBody
import com.torve.data.simkl.SimklSyncItem
import com.torve.data.stats.WatchSessionMediaIdentity
import com.torve.data.stats.WatchSessionRecorder
import com.torve.data.trakt.api.TraktAuthorizedApi
import com.torve.data.trakt.TraktHistoryBody
import com.torve.data.trakt.TraktHistoryMovie
import com.torve.data.trakt.TraktHistoryShow
import com.torve.data.trakt.TraktIds
import com.torve.data.trakt.TraktRemoveHistoryBody
import com.torve.data.trakt.repo.TraktSyncRepository
import com.torve.domain.model.ContentAccessContext
import com.torve.domain.model.ContentFilterAction
import com.torve.domain.model.ContentPolicyState
import com.torve.domain.model.ContentSourceType
import com.torve.domain.model.DebridServiceType
import com.torve.domain.model.DeviceCodecCaps
import com.torve.domain.model.ContentWarmupTrigger
import com.torve.domain.model.Episode
import com.torve.domain.model.MediaItem
import com.torve.domain.model.ParentalFilter
import com.torve.domain.model.MediaType
import com.torve.domain.model.Season
import com.torve.domain.model.SensitiveClassification
import com.torve.domain.model.SourceAccelerationRequest
import com.torve.domain.model.StreamFetchPolicy
import com.torve.domain.model.StreamPreferences
import com.torve.domain.model.StreamQuality
import com.torve.domain.model.countsAsWatchedEpisode
import com.torve.domain.model.WatchHistoryEntry
import com.torve.domain.model.WatchProgress
import com.torve.domain.integrations.WatchStateTarget
import com.torve.domain.integrations.LibraryOverlayService
import com.torve.domain.repository.AddonRepository
import com.torve.domain.repository.AvailabilityRepository
import com.torve.domain.repository.MetadataRepository
import com.torve.domain.repository.PreferencesRepository
import com.torve.domain.repository.ProfileRepository
import com.torve.domain.repository.StreamRepository
import com.torve.domain.repository.StreamFetchResult
import com.torve.domain.repository.WatchHistoryRepository
import com.torve.domain.repository.WatchProgressRepository
import com.torve.data.mdblist.MdbListApi
import com.torve.data.mdblist.RatingsEnricher
import com.torve.domain.model.withSelectedImdbRating
import com.torve.domain.integrations.IntegrationSecretKey
import com.torve.domain.integrations.IntegrationSecretStore
import com.torve.domain.integrations.MediaLifecycleRequest
import com.torve.domain.integrations.MediaLifecycleService
import com.torve.domain.integrations.MediaLifecycleStatus
import com.torve.domain.integrations.MediaLifecycleState
import com.torve.data.usenet.UsenetMapper
import com.torve.data.usenet.model.UsenetAvailability
import com.torve.data.usenet.model.UsenetCandidatePayload
import com.torve.data.usenet.model.UsenetCandidateStates
import com.torve.data.usenet.model.UsenetCandidateUiModel
import com.torve.data.usenet.model.UsenetUserMessageKey
import com.torve.domain.streams.PollOutcome
import com.torve.domain.streams.ResolveOutcome
import com.torve.domain.streams.UsenetJobPoller
import com.torve.domain.streams.UsenetResolveCoordinator
import com.torve.domain.streams.UsenetWarmCoordinator
import com.torve.domain.streams.formatUsenetContentId
import com.torve.domain.streams.usenetCandidateIdOrNull
import com.torve.domain.streams.usenetCandidatePayloadOrNull
import com.torve.domain.telemetry.TelemetryEmitter
import com.torve.domain.telemetry.UsenetFallbackReason
import com.torve.domain.telemetry.UsenetTelemetryEvents
import com.torve.domain.telemetry.UsenetTelemetryKeys
import com.torve.domain.telemetry.UsenetTelemetryState
import com.torve.domain.telemetry.contentCandidateAttrs
import com.torve.domain.telemetry.timeBucket
import com.torve.platform.torveVerboseLog
import com.torve.presentation.contentpolicy.ContentPolicyFilter
import com.torve.presentation.settings.SettingsViewModel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.min

class DetailViewModel(
    private val metadataRepo: MetadataRepository,
    private val streamRepo: StreamRepository,
    private val watchProgressRepo: WatchProgressRepository,
    private val traktApi: TraktAuthorizedApi,
    private val traktSyncRepo: TraktSyncRepository,
    private val addonRepo: AddonRepository,
    private val watchHistoryRepo: WatchHistoryRepository,
    private val availabilityRepo: AvailabilityRepository,
    private val prefsRepo: PreferencesRepository,
    private val libraryOverlayService: LibraryOverlayService,
    private val streamSelector: StreamSelector,
    private val ratingsEnricher: RatingsEnricher,
    private val integrationSecretStore: IntegrationSecretStore,
    private val kodiClient: KodiClient,
    private val simklClient: SimklClient,
    private val contentPolicyRepository: ContentPolicyRepository? = null,
    private val contentPolicyFilter: ContentPolicyFilter = ContentPolicyFilter(),
    invalidationCoordinator: ContentPolicyCacheInvalidationCoordinator? = null,
    /**
     * Optional so the existing test fixtures that build DetailViewModel with
     * positional args don't have to plumb a new dep in this sprint. A null
     * coordinator means no prewarm is fired — same as if no Usenet
     * candidates were present. Koin wires the real instance (see
     * [com.torve.di.SharedModule]).
     */
    private val usenetWarmCoordinator: UsenetWarmCoordinator? = null,
    private val usenetResolveCoordinator: UsenetResolveCoordinator? = null,
    private val usenetJobPoller: UsenetJobPoller? = null,
    private val telemetry: TelemetryEmitter? = null,
    /**
     * Cross-device resume source. When non-null, `loadDetail` queries the
     * backend for the most recent watch-state report across all the user's
     * devices and merges it with the local SQLDelight row, preferring
     * whichever has the newer timestamp. Nullable so existing test fixtures
     * keep compiling; Koin wires the real implementation on Android.
     */
    private val watchStateRemoteSource: com.torve.domain.integrations.WatchStateRemoteSource? = null,
    private val watchSessionRecorder: WatchSessionRecorder? = null,
    private val mediaLifecycleService: MediaLifecycleService? = null,
    private val profileRepository: ProfileRepository? = null,
    private val sourceTrackInspector: com.torve.data.addon.SourceTrackInspector? = null,
    private val libraryRequestMonitor: com.torve.presentation.library.LibraryRequestMonitor? = null,
    private val extensionDetailRepository: com.torve.data.metadata.ExtensionMetadataRepository? = null,
) {
    private data class StreamPresentationResult(
        val ordered: List<ParsedStream>,
        val rankedPlayable: List<ParsedStream>,
    )

    private data class AutoResolveResult(
        val resolved: Boolean,
        val attemptedKeys: Set<String> = emptySet(),
    )

    private enum class AutoResolveFailureBehavior {
        SHOW_PICKER,
        DEFER_TO_FULL_FETCH,
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private companion object {
        // Preparing loop budget — matches Panda's 5-minute background poll
        // window. 20 attempts × 15s = 300s. If the cloud client hasn't
        // resolved by then, the user is far better served by picking an
        // alternate source than by watching a spinner indefinitely.
        const val PREPARING_PROBE_INTERVAL_MS = 15_000L
        const val PREPARING_MAX_ATTEMPTS = 20
        const val MARKED_WATCHED_PROGRESS_RATIO = 0.85f
        const val MARKED_WATCHED_DURATION_MS = 1_000_000L
        val STREAM_HANDOFF_BLOCKING_ERROR_CODES = setOf(
            "device_required",
            "device_not_registered",
            "device_not_authorized",
            "premium_required",
            "rate_limited",
        )
    }
    private val _state = contentPolicyFilter.profileState(DetailUiState())
    val state: StateFlow<DetailUiState> = _state.asStateFlow()
    private var hasExplicitSeasonSelection = false
    private var pinnedPlaybackEpisode: Pair<Int, Int>? = null
    private var detailLoadJob: Job? = null
    private var ratingsJob: Job? = null
    private var watchedEpisodesJob: Job? = null
    private var progressJob: Job? = null
    // Movie completion may come from the current bookmark, a whole-title
    // history row (including Trakt), or a local explicit mark without an ID.
    private var movieHasHistory = false
    private var movieMarkedManually = false
    private var seriesWatchRefreshJob: Job? = null
    private var seasonDetailJob: Job? = null
    private var mediaLifecycleLookupJob: Job? = null
    private var warmupJob: Job? = null
    private var streamFetchJob: Job? = null
    private val sourceResultsCache = DetailSourceResultsCache()
    private var activeSourceResultsKey: DetailSourceResultsCache.Key? = null
    private var currentType: String? = null
    private var currentId: Int? = null
    private var extensionPreviewOwner: String? = null
    /**
     * Tracks the in-flight Usenet resolve chain so a fresh user tap can
     * pre-empt a stale one. Cancelled on content switch / VM clear.
     */
    private var currentUsenetResolveJob: Job? = null

    /**
     * Candidate the user last tapped through the Usenet resolver.
     * Poll-tick results that don't match this id are dropped as stale —
     * if the user moved to another row while a poll was in flight, we
     * MUST NOT auto-play the old candidate. Also cleared on content
     * switch, sheet dismiss, and VM clear.
     */
    private var activeUsenetCandidateId: String? = null

    /**
     * Timestamp of the most recent [selectUsenetSource] call. Drives
     * the `time_to_play_bucket` attribute on `usenet_playback_started`.
     */
    private var activeUsenetSelectionStartedAt: Long? = null

    /**
     * Zero-based index of the current fallback attempt within one user
     * tap. `0` = the row the user tapped; `1+` = auto-advanced
     * candidates. Used by [UsenetTelemetryKeys.FALLBACK_ATTEMPT_INDEX].
     */
    private var activeUsenetFallbackIndex: Int = 0

    /**
     * Initial candidate for the current resolve chain (the row the user
     * actually tapped). Used on fallback_succeeded so the telemetry
     * attribute reflects "user picked X, we eventually played Y."
     */
    private var initialUsenetCandidateId: String? = null

    init {
        if (invalidationCoordinator != null) {
            scope.launch {
                invalidationCoordinator.events.collectLatest {
                    val type = currentType
                    val id = currentId
                    if (type != null && id != null) {
                        _state.value = DetailUiState(isLoading = true)
                        loadDetail(type, id)
                    }
                }
            }
        }
        // Relock hardening: observe content policy state directly. When policy
        // transitions to locked, immediately replace the current item with a stub
        // so that sensitive artwork/metadata disappears without waiting for reload.
        if (contentPolicyRepository != null) {
            scope.launch {
                var wasLocked = contentPolicyRepository.state.value.isLocked
                contentPolicyRepository.state.collectLatest { policy ->
                    val nowLocked = policy.isLocked
                    if (nowLocked && !wasLocked) {
                        val currentItem = _state.value.mediaItem
                        if (currentItem != null && !currentItem.isStubDetail) {
                            val classification = contentPolicyFilter.classify(currentItem, ContentSourceType.TMDB)
                            if (classification != SensitiveClassification.SAFE) {
                                _state.update {
                                    it.copy(mediaItem = contentPolicyFilter.run { currentItem.asStubDetail() }, similar = emptyList())
                                }
                            }
                        }
                    }
                    wasLocked = nowLocked
                }
            }
        }
    }

    // Injected by the UI layer (Android Compose / iOS) since SettingsViewModel is a singleton
    private var settingsProvider: (() -> SettingsViewModel)? = null

    /** Device codec capabilities — set by the platform layer at init time. */
    private var deviceCodecCaps: DeviceCodecCaps = DeviceCodecCaps.SAFE_BASELINE

    fun setSettingsProvider(provider: () -> SettingsViewModel) {
        settingsProvider = provider
    }

    fun setDeviceCodecCaps(caps: DeviceCodecCaps) {
        deviceCodecCaps = caps
    }

    /**
     * Loads the requested title only when this destination does not already
     * own usable state for it. Navigation Compose may remove a details screen
     * from composition while Player is above it; returning from Player must
     * not clear and fetch the same title again before focus can be restored.
     */
    fun ensureDetailLoaded(type: String, id: Int) {
        ensureDetailLoadedFromSelection(type, id, null)
    }

    fun ensureDetailLoadedFromSelection(type: String, id: Int, seed: MediaItem?) {
        if (currentType == type && currentId == id && _state.value.mediaItem != null) {
            loadWatchedEpisodes(preserveSelectedSeason = true)
            return
        }
        loadDetailInternal(type, id, seed)
    }

    fun loadDetail(type: String, id: Int) {
        loadDetailInternal(type, id, null)
    }

    /** Apple passes the card already selected by the user; no broad detail prefetch. */
    fun loadDetailWithSeed(type: String, id: Int, seedJSON: String) {
        val seed = runCatching { com.torve.presentation.apple.AppleCatalogueDetail.decode(seedJSON) }.getOrNull()
        loadDetailInternal(type, id, seed)
    }

    private fun loadDetailInternal(type: String, id: Int, seed: MediaItem?) {
        sourceResultsCache.clear()
        activeSourceResultsKey = null
        streamFetchJob?.cancel()
        mediaLifecycleLookupJob?.cancel()
        detailLoadJob?.cancel()
        progressJob?.cancel()
        seasonDetailJob?.cancel()
        ratingsJob?.cancel()
        watchedEpisodesJob?.cancel()
        seriesWatchRefreshJob?.cancel()
        warmupJob?.cancel()
        // Content-switch cleanup: drop any Usenet prewarm state for the
        // outgoing content so a later revisit can re-warm, and ask the
        // backend to cancel outstanding warm jobs for that content.
        // Best-effort — no-op if the coordinator isn't wired or the
        // previous content identity can't be formatted.
        val prevType = currentType
        val prevId = currentId
        val contentChanged = prevType != type || prevId != id
        if (prevType != null && prevId != null && contentChanged) {
            val coordinator = usenetWarmCoordinator
            val prevContentId = formatUsenetContentId(type = prevType, tmdbId = prevId)
            if (coordinator != null && prevContentId != null) {
                scope.launch { coordinator.clearForContent(prevContentId) }
            }
            // Also tear down any in-flight resolve/poll for the outgoing
            // content. The poller's internal cancel also calls the
            // backend cancel endpoint for the old jobId.
            cancelUsenetResolveAndPoll()
        }
        currentType = type
        currentId = id
        val openingOwner = contentPolicyFilter.profileOwnerKey()
        val watchOwner = watchStateRemoteSource?.currentOwner
        detailLoadJob = scope.launch {
            detailDiagLog("loadDetail enter")
            if (contentChanged) {
                hasExplicitSeasonSelection = false
                pinnedPlaybackEpisode = null
            }
            val opening = DetailOpeningSeed.accept(type, id, seed, currentPolicy(), contentPolicyFilter)
                ?.takeIf { applyActiveProfileLimit(listOf(it)).isNotEmpty() }
            val openingProgress = opening?.let { runCatching { watchProgressRepo.getProgress(it.id) }.getOrNull() }
            if (openingOwner != contentPolicyFilter.profileOwnerKey()) return@launch
            _state.update { current ->
                if (contentChanged) {
                    // Never render the previous title while the requested one
                    // is loading. Besides showing incorrect details, the stale
                    // Watch-now action allowed a fast click to open a picker
                    // just before the real title replaced the whole surface.
                    DetailUiState(isLoading = true, mediaItem = opening, watchProgress = openingProgress)
                } else current.copy(
                    isLoading = true,
                    error = null,
                    streams = emptyList(), sourceStatistics = emptyList(),
                    startupCandidates = emptyList(),
                    isLoadingStreams = false,
                    isLoadingMoreSources = false,
                    streamsError = null,
                    streamsErrorHint = null,
                    streamFilterHiddenCount = 0,
                    showStreamPicker = false,
                    autoPlayStream = null,
                    autoPlayMessage = null,
                    autoPlayFailed = false,
                    fallbackAttempt = 0,
                    isInLibrary = false,
                    mediaLifecycleStatus = null,
                    isLoadingMediaLifecycle = false,
                    mediaLifecycleOperation = MediaLifecycleOperation.CHECK_AVAILABILITY,
                    mediaLifecycleError = null,
                    mediaLifecycleMessage = null,
                )
            }
            try {
                val openingIdentity = opening ?: MediaItem(
                    id = id.toString(),
                    title = "",
                    type = if (type == "movie") MediaType.MOVIE else MediaType.SERIES,
                    tmdbId = id,
                )
                val resolvedDetails = loadDetailWithExtensionFallback(
                    seed = openingIdentity,
                    loadNative = { metadataRepo.getDetail(type, id) },
                    loadFromExtensions = extensionDetailRepository?.takeUnless { contentPolicyFilter.familyEnabled }?.let { extension ->
                        { item -> extension.resolve(item, includeRatings = false) }
                    },
                )
                val rawItem = contentPolicyFilter.certifiedDetail(
                    ratingsEnricher.hydrateFromCache(resolvedDetails).withSelectedImdbRating(opening))
                val hideSpoilers = prefsRepo.getString(com.torve.presentation.watching.KEY_HIDE_UNWATCHED_SPOILERS) == "true"
                if (openingOwner != contentPolicyFilter.profileOwnerKey()) return@launch
                _state.update { it.copy(hideUnwatchedSpoilers = hideSpoilers) }
                val policy = currentPolicy()
                val blockedByProfile = applyActiveProfileLimit(listOf(rawItem)).isEmpty()
                val item = if (blockedByProfile) {
                    contentPolicyFilter.run { rawItem.asStubDetail() }
                } else when (contentPolicyFilter.decide(
                    policy = policy,
                    context = ContentAccessContext.DETAIL_PAGE,
                    item = rawItem,
                    sourceType = ContentSourceType.TMDB,
                    addonPolicyFlags = null,
                    allowSensitiveBecauseUserReachedSensitiveParent = false,
                ).action) {
                    ContentFilterAction.ALLOW_FULL -> rawItem
                    else -> contentPolicyFilter.run { rawItem.asStubDetail() }
                }
                _state.update {
                    it.copy(
                        mediaItem = item,
                        similar = emptyList(),
                        similarError = null,
                        isLoadingSimilar = false,
                        seasonDetail = null,
                        seasonDetailError = null,
                        isLoadingSeasonDetail = false,
                        isLoading = false,
                    )
                }

                if (item.isStubDetail) {
                    return@launch
                }
                // Observe durable imports before optional metadata or watch-state reads can suspend.
                ensureActive()
                observeProgress(item)
                // Refresh the visible title immediately; recommendations and account
                // progress must not delay its ratings.
                enrichRatings(item, opening)

                // TV pages should expose seasons/episodes immediately. Similar
                // titles and other enrichment can be slower; they must not block
                // the core episode picker workflow.
                if (type == "tv" && item.seasons.isNotEmpty()) {
                    val firstReal = item.seasons.firstOrNull { it.seasonNumber > 0 }
                    if (firstReal != null) {
                        loadSeasonDetail(id, if (hasExplicitSeasonSelection) _state.value.selectedSeason else firstReal.seasonNumber)
                    }
                    loadWatchedEpisodes()
                }

                val allowSensitiveFromParent = contentPolicyFilter.classify(rawItem, ContentSourceType.TMDB) == SensitiveClassification.SENSITIVE &&
                    policy.adultEnabled
                _state.update { it.copy(isLoadingSimilar = true, similarError = null) }
                try {
                    val similarCandidates = mutableListOf<MediaItem>()
                    similarCandidates += relatedTitles(
                        recommended = { metadataRepo.getRecommendations(type, id) },
                        similar = { metadataRepo.getSimilar(type, id) },
                    )
                    if (similarCandidates.size < 12) {
                        val genreFallback = item.genreIds.firstOrNull()?.toString()
                        similarCandidates += runCatching {
                            metadataRepo.discover(
                                type = type,
                                sortBy = "popularity.desc",
                                withGenres = genreFallback,
                            ).items
                        }.getOrDefault(emptyList())
                    }
                    if (similarCandidates.size < 12) {
                        similarCandidates += runCatching { metadataRepo.getPopular(type) }.getOrDefault(emptyList())
                    }
                    if (similarCandidates.size < 12) {
                        similarCandidates += runCatching { metadataRepo.getPopular(type, page = 2) }.getOrDefault(emptyList())
                    }
                    if (similarCandidates.size < 12) {
                        similarCandidates += runCatching { metadataRepo.getTrending(type) }.getOrDefault(emptyList())
                    }
                    val similar = ratingsEnricher.hydrateListFromCache(
                        similarCandidates
                            .asSequence()
                            .filterNot { candidate ->
                                candidate.id == item.id ||
                                    (candidate.tmdbId != null && item.tmdbId != null && candidate.tmdbId == item.tmdbId)
                            }
                            .distinctBy { candidate -> "${candidate.type}:${candidate.tmdbId ?: candidate.id}" }
                            .take(24)
                            .toList(),
                    )
                    val profileSafeSimilar = applyActiveProfileLimit(similar)
                    val filteredSimilar = contentPolicyFilter.filterItems(
                        policy = policy,
                        context = ContentAccessContext.SIMILAR_OR_MORE_LIKE_THIS,
                        items = profileSafeSimilar,
                        sourceType = ContentSourceType.TMDB,
                        allowSensitiveBecauseUserReachedSensitiveParent = allowSensitiveFromParent,
                    ).items
                    _state.update {
                        it.copy(
                            similar = filteredSimilar,
                            isLoadingSimilar = false,
                            similarError = null,
                        )
                    }
                    // Enrich similar (Related rail) the same way CatalogViewModel
                    // enriches its first three rails. Previously this only
                    // hydrated from the local cache, so newly-fetched related
                    // items showed TMDB-only pills until the user had
                    // navigated to each individually.
                    enrichSimilarRatings(filteredSimilar)
                } catch (_: Exception) {
                    _state.update {
                        it.copy(
                            similar = emptyList(),
                            isLoadingSimilar = false,
                            similarError = "recommendations_failed",
                        )
                    }
                }

                // Optional metadata failures may have caught cancellation. Do not
                // start account or playback work for a detail that was closed.
                ensureActive()

                if (openingOwner != contentPolicyFilter.profileOwnerKey()) return@launch
                val merged = loadWatchProgress(item, watchOwner)
                ensureActive()
                if (openingOwner != contentPolicyFilter.profileOwnerKey()) return@launch
                val rating = item.tmdbId?.let { tmdbId ->
                    runCatching { traktSyncRepo.getUserRating(tmdbId, item.type) }.getOrNull()
                }
                val localWholeItemWatched = item.type != MediaType.MOVIE && runCatching {
                    watchHistoryRepo.getForMedia(item.id).any { history ->
                        history.seasonNumber == null && history.episodeNumber == null
                    }
                }.getOrDefault(false)
                val progressWatched = merged?.isWatched(MARKED_WATCHED_PROGRESS_RATIO) == true
                ensureActive()
                if (openingOwner != contentPolicyFilter.profileOwnerKey()) return@launch
                _state.update {
                    it.copy(
                        // The SQL observer owns the bookmark, including updates during the GET.
                        userRating = rating,
                        // A late GET cannot replace the movie observers' newer verdict.
                        isMarkedWatched = if (item.type == MediaType.MOVIE) it.isMarkedWatched
                            else localWholeItemWatched || progressWatched,
                    )
                }

                warmupLikelyPlaybackTarget(ContentWarmupTrigger.DETAIL_OPEN)
                loadAvailability(item)
                loadLibraryStatus(item)
                loadMediaLifecycleStatus(item)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                detailDiagLog("loadDetail FAILED")
                _state.update { current ->
                    if (current.mediaItem != null) {
                        current.copy(isLoading = false, error = null)
                    } else {
                        current.copy(
                            isLoading = false,
                            error = com.torve.presentation.error.UserFacingError.CONTENT_LOAD_FAILED.messageKey,
                        )
                    }
                }
            }
        }
    }

    private fun loadAvailability(item: com.torve.domain.model.MediaItem) {
        val tmdbId = item.tmdbId ?: return
        scope.launch {
            _state.update { it.copy(isLoadingAvailability = true, availabilityError = null) }
            try {
                val region = (prefsRepo.getString("content_region_code") ?: "US").ifBlank { "US" }
                val result = availabilityRepo.getAvailability(
                    tmdbId = tmdbId,
                    mediaType = item.type,
                    region = region,
                )
                _state.update {
                    it.copy(
                        availability = result,
                        isLoadingAvailability = false,
                        availabilityError = null,
                    )
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        isLoadingAvailability = false,
                        availabilityError = com.torve.presentation.error.UserFacingError.CONTENT_LOAD_FAILED.messageKey,
                    )
                }
            }
        }
    }

    private fun enrichRatings(item: com.torve.domain.model.MediaItem, selection: MediaItem? = null) {
        if (item.isStubDetail) return
        ratingsJob?.cancel()
        ratingsJob = scope.launch {
            val apiKey = try {
                integrationSecretStore.get(IntegrationSecretKey.MDBLIST_API_KEY)
                    ?: prefsRepo.getString(SettingsViewModel.KEY_MDBLIST_API_KEY)
                    ?: MdbListApi.DEFAULT_API_KEY
            } catch (_: Exception) { MdbListApi.DEFAULT_API_KEY }
            try {
                fun publish(enriched: com.torve.domain.model.MediaItem) {
                ensureActive()
                val filtered = when (contentPolicyFilter.decide(
                    policy = currentPolicy(),
                    context = ContentAccessContext.DETAIL_PAGE,
                    item = enriched,
                    sourceType = ContentSourceType.TMDB,
                    addonPolicyFlags = null,
                    allowSensitiveBecauseUserReachedSensitiveParent = false,
                ).action) {
                    ContentFilterAction.ALLOW_FULL -> enriched
                    else -> contentPolicyFilter.run { enriched.asStubDetail() }
                }
                val msg = "enrichRatings done"
                println("TORVE_DETAIL: $msg")
                detailDiagLog(msg)
                _state.update { current ->
                    val currentItem = current.mediaItem
                    if (currentItem != null && currentItem.id == item.id && currentItem.type == item.type) {
                        current.copy(mediaItem = currentItem.withDetailRatings(filtered, selection))
                    } else {
                        current
                    }
                }
                }
                val enriched = ratingsEnricher.enrichDetail(item, apiKey, onUpdate = ::publish, selection = selection)
                publish(enriched)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                val msg = "enrichRatings FAILED"
                println("TORVE_DETAIL: $msg")
                detailDiagLog(msg)
            }
        }
    }

    /**
     * Asynchronously enriches the Related rail items via MDBList/OMDB/Trakt
     * after the cache hydrate. Mirrors CatalogViewModel.enrichAndUpdateItems().
     * Replaces state.similar with the enriched list so the rail's pills
     * match the detail page itself instead of staying TMDB-only.
     */
    private fun enrichSimilarRatings(items: List<com.torve.domain.model.MediaItem>) {
        if (items.isEmpty()) return
        scope.launch {
            val apiKey = try {
                integrationSecretStore.get(IntegrationSecretKey.MDBLIST_API_KEY)
                    ?: prefsRepo.getString(SettingsViewModel.KEY_MDBLIST_API_KEY)
                    ?: MdbListApi.DEFAULT_API_KEY
            } catch (_: Exception) { MdbListApi.DEFAULT_API_KEY }
            try {
                val enriched = ratingsEnricher.enrichList(items, apiKey)
                val withRatingsCount = enriched.count {
                    val r = it.ratings ?: return@count false
                    r.imdbScore != null || r.rottenTomatoesScore != null ||
                        r.traktScore != null || r.metacriticScore != null
                }
                detailDiagLog(
                    "enrichSimilar done size=${items.size} withRatings=$withRatingsCount",
                )
                _state.update { it.copy(similar = enriched) }
            } catch (e: Exception) {
                val msg = "enrichSimilar FAILED size=${items.size}"
                println("TORVE_DETAIL: $msg")
                detailDiagLog(msg)
            }
        }
    }

    private fun detailDiagLog(message: String) {
        torveVerboseLog { "TorveDetail $message" }
    }

    private fun currentPolicy(): ContentPolicyState {
        return contentPolicyRepository?.state?.value ?: ContentPolicyState.unrestricted()
    }

    private fun loadLibraryStatus(item: com.torve.domain.model.MediaItem) {
        val tmdbId = item.tmdbId ?: return
        scope.launch {
            val inLibrary = runCatching {
                libraryOverlayService.isInLibrary(tmdbId, item.type)
            }.getOrDefault(false)
            _state.update { current ->
                if (current.mediaItem?.tmdbId == tmdbId) {
                    current.copy(isInLibrary = inLibrary)
                } else {
                    current
                }
            }
        }
    }

    private suspend fun applyActiveProfileLimit(items: List<MediaItem>): List<MediaItem> {
        val repository = profileRepository ?: return items
        val maxRating = runCatching { repository.getActiveProfile()?.maxContentRating }.getOrNull()
        return contentPolicyFilter.filterProfileLimit(items, maxRating)
    }

    private fun loadMediaLifecycleStatus(item: MediaItem, force: Boolean = false) {
        val service = mediaLifecycleService ?: return
        val tmdbId = item.tmdbId ?: return
        // A resume/season refresh must not overwrite progress for a request
        // explicitly submitted by the user. New checks replace old checks.
        if (_state.value.isLoadingMediaLifecycle &&
            _state.value.mediaLifecycleOperation != MediaLifecycleOperation.CHECK_AVAILABILITY
        ) return
        mediaLifecycleLookupJob?.cancel()
        mediaLifecycleLookupJob = scope.launch {
            // These are local checks of configuration and prior validation.
            // No loading UI or title lookup until the request route is ready.
            val configured = service.isConfigured()
            if (!configured || (!force && !service.canAutomaticallyCheckStatus(item.type))) {
                _state.update { current ->
                    if (current.mediaItem?.tmdbId == tmdbId) {
                        current.copy(
                            isLoadingMediaLifecycle = false,
                            // A configured route must remain discoverable even before its
                            // automatic-check readiness has been verified. The user can
                            // explicitly check it from Add to library without an entry-time probe.
                            mediaLifecycleStatus = MediaLifecycleStatus(tmdbId, item.type,
                                if (configured) MediaLifecycleState.UNKNOWN else MediaLifecycleState.UNCONFIGURED),
                        )
                    } else current
                }
                return@launch
            }
            _state.update { current ->
                if (current.mediaItem?.tmdbId == tmdbId) {
                    current.copy(
                        isLoadingMediaLifecycle = true,
                        mediaLifecycleOperation = MediaLifecycleOperation.CHECK_AVAILABILITY,
                        mediaLifecycleError = null,
                        mediaLifecycleMessage = null,
                    )
                } else current
            }
            val seasons = if (item.type == MediaType.SERIES) listOf(_state.value.selectedSeason) else emptyList()
            val status = runCatching { service.getStatus(tmdbId, item.type, seasons = seasons) }
                .getOrElse {
                    if (it is CancellationException) throw it
                    _state.update { current ->
                        if (current.mediaItem?.tmdbId == tmdbId) {
                            current.copy(
                                isLoadingMediaLifecycle = false,
                                mediaLifecycleError = "Library availability could not be checked. No request was sent.",
                            )
                        } else current
                    }
                    return@launch
                }
            libraryRequestMonitor?.track(status, item.title, seasons)
            _state.update { current ->
                if (current.mediaItem?.tmdbId == tmdbId) {
                    current.copy(
                        mediaLifecycleStatus = status,
                        isLoadingMediaLifecycle = false,
                        mediaLifecycleError = null,
                    )
                } else current
            }
        }
    }

    fun refreshMediaLifecycleStatus(force: Boolean = false) {
        _state.value.mediaItem?.let { loadMediaLifecycleStatus(it, force = force) }
    }

    /**
     * Sends a household-safe Seerr request. For series the current season is
     * the conservative default; explicit callers can pass multiple seasons.
     */
    fun requestPermanentCopy(
        is4k: Boolean = false,
        seasons: List<Int>? = null,
    ) {
        if (_state.value.isLoadingMediaLifecycle) return
        val service = mediaLifecycleService ?: return
        val item = _state.value.mediaItem ?: return
        val tmdbId = item.tmdbId ?: return
        val requestedSeasons = when {
            item.type != MediaType.SERIES -> emptyList()
            seasons != null -> seasons.distinct().filter { it >= 0 }
            else -> listOf(_state.value.selectedSeason).filter { it >= 0 }
        }
        scope.launch {
            _state.update {
                it.copy(
                    isLoadingMediaLifecycle = true,
                    mediaLifecycleOperation = MediaLifecycleOperation.REQUEST,
                    mediaLifecycleError = null,
                    mediaLifecycleMessage = null,
                )
            }
            val status = runCatching {
                service.request(
                    MediaLifecycleRequest(
                        tmdbId = tmdbId,
                        mediaType = item.type,
                        seasons = requestedSeasons,
                        is4k = is4k,
                    ),
                )
            }.getOrElse {
                _state.update {
                    it.copy(
                        isLoadingMediaLifecycle = false,
                        mediaLifecycleError = "The library request could not be submitted.",
                    )
                }
                return@launch
            }
            _state.update {
                it.copy(
                    mediaLifecycleStatus = status,
                    isLoadingMediaLifecycle = false,
                    mediaLifecycleError = null,
                    mediaLifecycleMessage = when (status.state) {
                        MediaLifecycleState.PENDING_APPROVAL -> "Request sent for approval"
                        MediaLifecycleState.AVAILABLE -> "Already available in your library"
                        else -> "Added to your library queue"
                    },
                )
            }
            if (status.state == MediaLifecycleState.AVAILABLE) loadLibraryStatus(item)
            libraryRequestMonitor?.track(status, item.title, requestedSeasons)
        }
    }

    fun retryMediaLifecycleRequest() {
        if (_state.value.isLoadingMediaLifecycle) return
        val service = mediaLifecycleService ?: return
        val requestId = _state.value.mediaLifecycleStatus?.requestId ?: return
        scope.launch {
            _state.update {
                it.copy(
                    isLoadingMediaLifecycle = true,
                    mediaLifecycleOperation = MediaLifecycleOperation.RETRY,
                    mediaLifecycleError = null,
                    mediaLifecycleMessage = null,
                )
            }
            val status = runCatching { service.retry(requestId) }.getOrElse {
                _state.update {
                    it.copy(
                        isLoadingMediaLifecycle = false,
                        mediaLifecycleError = "The failed library request could not be retried.",
                    )
                }
                return@launch
            }
            _state.update {
                it.copy(
                    mediaLifecycleStatus = status,
                    isLoadingMediaLifecycle = false,
                    mediaLifecycleMessage = "Library request restarted",
                )
            }
        }
    }

    /**
     * Removes only the Seerr request record. Existing Radarr/Sonarr/Jellyfin
     * files are deliberately left untouched so this action is safe on TV.
     */
    fun deleteMediaLifecycleRequest() {
        if (_state.value.isLoadingMediaLifecycle) return
        val service = mediaLifecycleService ?: return
        val status = _state.value.mediaLifecycleStatus ?: return
        val requestId = status.requestId ?: return
        scope.launch {
            _state.update {
                it.copy(
                    isLoadingMediaLifecycle = true,
                    mediaLifecycleOperation = MediaLifecycleOperation.REMOVE,
                    mediaLifecycleError = null,
                    mediaLifecycleMessage = null,
                )
            }
            val removed = runCatching { service.deleteRequest(requestId) }.getOrDefault(false)
            if (!removed) {
                _state.update {
                    it.copy(
                        isLoadingMediaLifecycle = false,
                        mediaLifecycleError = "The library request could not be removed.",
                    )
                }
                return@launch
            }
            libraryRequestMonitor?.forget(status.tmdbId, status.mediaType)
            _state.update {
                it.copy(
                    mediaLifecycleStatus = status.copy(
                        state = MediaLifecycleState.DELETED,
                        requestId = null,
                    ),
                    isLoadingMediaLifecycle = false,
                    mediaLifecycleError = null,
                    mediaLifecycleMessage = "Library request removed. Downloaded files were kept.",
                )
            }
        }
    }

    /** An explicit browse choice must survive next-episode and watch-state refreshes. */
    fun selectSeason(seasonNumber: Int) {
        val item = _state.value.mediaItem ?: return
        val id = item.tmdbId ?: return
        if (item.type != MediaType.SERIES || seasonNumber <= 0) return
        hasExplicitSeasonSelection = true
        loadSeasonDetail(id, seasonNumber)
    }

    fun loadSeasonDetail(tvId: Int, seasonNumber: Int) {
        seasonDetailJob?.cancel()
        val activeTitle = _state.value.mediaItem
        val extensionSeason = activeTitle
            ?.takeIf { it.tmdbId == tvId && !it.metadataSourceKey.isNullOrBlank() }
            ?.seasons?.firstOrNull { it.seasonNumber == seasonNumber && it.episodes.isNotEmpty() }
        if (extensionSeason != null) {
            _state.update { it.copy(selectedSeason = seasonNumber, seasonDetail = extensionSeason,
                isLoadingSeasonDetail = false, seasonDetailError = null) }
            return
        }
        if (com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly) {
            // Stremio metadata already includes the selected extension's episodes.
            // A second generic lookup can select another language/provider.
            val season = _state.value.mediaItem?.seasons?.firstOrNull { it.seasonNumber == seasonNumber }
            _state.update { it.copy(selectedSeason = seasonNumber, seasonDetail = season,
                isLoadingSeasonDetail = false, seasonDetailError = null) }
            return
        }
        val requestedItem = _state.value.mediaItem?.id
        val requestedOwner = contentPolicyFilter.profileOwnerKey()
        seasonDetailJob = scope.launch {
            _state.update {
                it.copy(
                    selectedSeason = seasonNumber,
                    seasonDetail = it.seasonDetail?.takeIf { season -> season.seasonNumber == seasonNumber },
                    seasonDetailError = null,
                    isLoadingSeasonDetail = true,
                )
            }
            try {
                kotlinx.coroutines.withTimeout(30_000L) {
                    var updates = 0
                    do {
                        val season = metadataRepo.getSeasonDetail(tvId, seasonNumber)
                        ensureActive()
                        if (_state.value.mediaItem?.id != requestedItem ||
                            contentPolicyFilter.profileOwnerKey() != requestedOwner) return@withTimeout
                        _state.update { it.copy(seasonDetail = season,
                            seasonDetailError = null, isLoadingSeasonDetail = false) }
                        if (!season.metadataPending || ++updates >= 15) break
                        // Keep real episodes visible while optional translations
                        // arrive. Never require navigation to republish them.
                        kotlinx.coroutines.delay(1_500)
                    } while (true)
                }
            } catch (e: Exception) {
                if (e is CancellationException && e !is kotlinx.coroutines.TimeoutCancellationException) throw e
                detailDiagLog("loadSeasonDetail FAILED")
                if (_state.value.mediaItem?.id != requestedItem ||
                    contentPolicyFilter.profileOwnerKey() != requestedOwner) return@launch
                val fallbackSeason = _state.value.seasonDetail?.takeIf { it.seasonNumber == seasonNumber }
                    ?: fallbackSeasonFromShowMetadata(seasonNumber)
                _state.update {
                    it.copy(
                        seasonDetail = fallbackSeason,
                        // Numbered playback fallbacks are useful, but do not
                        // claim their episode names/synopses finished loading.
                        seasonDetailError = "season_metadata_failed",
                        isLoadingSeasonDetail = false,
                    )
                }
            }
        }
    }

    private fun fallbackSeasonFromShowMetadata(seasonNumber: Int): Season? {
        val season = _state.value.mediaItem
            ?.seasons
            ?.firstOrNull { it.seasonNumber == seasonNumber }
            ?: return null
        if (season.episodeCount <= 0) return null
        return season.copy(
            episodes = (1..season.episodeCount).map { episode ->
                Episode(
                    episodeNumber = episode,
                    name = "Episode $episode",
                )
            },
        )
    }

    // The title can remain visible during a profile switch. Capture the owner
    // before scheduling work, including one-shot refreshes on player dismissal.
    private fun progressGuard(item: MediaItem): () -> Boolean {
        val owner = contentPolicyFilter.profileOwnerKey()
        val watchOwner = watchStateRemoteSource?.currentOwner
        return {
            val visible = _state.value.mediaItem
            visible != null && visible.id == item.id && visible.type == item.type && !visible.isStubDetail &&
                owner == contentPolicyFilter.profileOwnerKey() && watchOwner == watchStateRemoteSource?.currentOwner
        }
    }

    private fun movieWatched(progress: WatchProgress?): Boolean =
        movieMarkedManually || movieHasHistory || progress?.isWatched(MARKED_WATCHED_PROGRESS_RATIO) == true

    private fun observeProgress(item: MediaItem) {
        progressJob?.cancel()
        movieHasHistory = false
        movieMarkedManually = false
        if (item.isStubDetail || item.id.isBlank()) return
        val stillCurrent = progressGuard(item)
        progressJob = scope.launch {
            try {
                if (!stillCurrent()) return@launch
                if (item.type == MediaType.MOVIE) launch {
                    try {
                        watchHistoryRepo.observeForMedia(item.id).collectLatest { history ->
                            if (!stillCurrent()) return@collectLatest
                            movieHasHistory = history.any { it.seasonNumber == null && it.episodeNumber == null }
                            _state.update { it.copy(isMarkedWatched = movieWatched(it.watchProgress)) }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // History unavailability must not stop bookmark observation.
                    }
                }
                watchProgressRepo.observeProgress(item.id).retryWhen { failure, attempt ->
                    // A fresh SQL subscription replays the missed row without a remote read.
                    if (failure !is Exception || failure is CancellationException || !stillCurrent()) return@retryWhen false
                    delay(500L shl attempt.coerceAtMost(4L).toInt()) // 0.5 s to 8 s
                    stillCurrent()
                }.collectLatest { row ->
                    if (!stillCurrent()) return@collectLatest
                    val current = _state.value
                    val progress = row?.takeIf { it.mediaType == item.type }
                    if (progress == current.watchProgress &&
                        (item.type != MediaType.MOVIE || current.isMarkedWatched == movieWatched(progress))) return@collectLatest
                    val previous = current.watchProgress
                    val next = current.nextEpisode
                    // A normal playback tick changes the label without changing episode priority.
                    val sameEpisode = progress != null && previous != null &&
                        previous.seasonNumber == progress.seasonNumber && previous.episodeNumber == progress.episodeNumber
                    val resumable = progress != null && progress.progressPercent > .02f && !progress.isWatched()
                    val updateResume = sameEpisode && resumable && next?.mode == NextEpisodeMode.RESUME_IN_PROGRESS &&
                        next.season == progress.seasonNumber && next.episode == progress.episodeNumber
                    val stillIneligible = sameEpisode && !resumable && next?.mode != NextEpisodeMode.RESUME_IN_PROGRESS &&
                        (previous.progressPercent <= .02f || previous.isWatched())
                    _state.update { it.copy(watchProgress = progress,
                        isMarkedWatched = if (item.type == MediaType.MOVIE) movieWatched(progress) else it.isMarkedWatched,
                        nextEpisode = if (updateResume) next.copy(progressPercent = progress.progressPercent) else next) }
                    if (item.type == MediaType.SERIES && !updateResume && !stillIneligible) {
                        resolveNextEpisode(preserveSelectedSeason = true)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Keep the last known bookmark. Returning to Details also rereads local state.
            }
        }
    }

    private suspend fun loadWatchProgress(item: MediaItem, owner: String?): WatchProgress? {
        val local = watchProgressRepo.getProgress(item.id) ?: return null
        val source = watchStateRemoteSource ?: return local
        if (item.type != local.mediaType || local.isWatched() || owner != source.currentOwner) return local
        val target = WatchStateTarget.from(owner, local) ?: return local
        val report = try {
            source.getLatest(target)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return local
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (!report.matches(source.currentOwner, local)) return local
        // A playback edit or a deletion during GET must also win the storage race.
        return if (watchProgressRepo.applyRemoteBookmark(local, report))
            local.copy(positionMs = report.positionMs, updatedAt = report.reportedAtMs)
        else watchProgressRepo.getProgress(item.id)
    }

    /**
     * Resolve which episode the play button should target.
     * Priority: 1) resume partially-watched, 2) first unwatched, 3) S01E01.
     * Updates [DetailUiState.nextEpisode] — the single source of truth for both
     * the play button label and the playback target.
     */
    private suspend fun resolveNextEpisode(preserveSelectedSeason: Boolean = false) {
        val item = _state.value.mediaItem ?: return
        if (item.type != MediaType.SERIES) {
            _state.update { it.copy(nextEpisode = null) }
            return
        }

        val stillCurrent = progressGuard(item)
        val observed = _state.value.watchProgress
        val allProgress = runCatching { watchProgressRepo.getAllProgress() }
            .onFailure { if (it is CancellationException) throw it }
            .getOrDefault(emptyList())
        if (!stillCurrent()) return
        val watched = _state.value.watchedEpisodes
        val lastWatched = if (watched.isNotEmpty()) {
            runCatching { watchHistoryRepo.getForMedia(item.id) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrDefault(emptyList())
                .filter { it.countsAsWatchedEpisode() && episodeKey(it.seasonNumber!!, it.episodeNumber!!) in watched }
                .maxByOrNull { it.watchedAt }
        } else null
        if (!stillCurrent() || _state.value.watchedEpisodes != watched ||
            _state.value.watchProgress != observed) return
        val loadedSeason = _state.value.seasonDetail
        val seasons = item.seasons
            .filter { it.seasonNumber > 0 }
            .map { if (loadedSeason?.seasonNumber == it.seasonNumber && loadedSeason.episodes.isNotEmpty()) loadedSeason else it }
            .sortedBy { it.seasonNumber }
        val nextUnwatched = firstUnwatchedEpisode(
            seasons = seasons,
            watchedEpisodes = watched,
            after = lastWatched?.let { it.seasonNumber!! to it.episodeNumber!! },
        )
        val eligibleProgress = if (lastWatched == null) allProgress else allProgress.filter {
            it.updatedAt > lastWatched.watchedAt ||
                it.seasonNumber == nextUnwatched?.first && it.episodeNumber == nextUnwatched?.second
        }
        val inProgress = preferredInProgressEpisode(item, eligibleProgress, watched)

        if (inProgress != null) {
            applyPreferredEpisode(
                NextEpisodeInfo(
                    season = inProgress.seasonNumber!!,
                    episode = inProgress.episodeNumber!!,
                    progressPercent = inProgress.progressPercent,
                    mode = NextEpisodeMode.RESUME_IN_PROGRESS,
                ),
                preserveSelectedSeason = preserveSelectedSeason,
            )
            return
        }

        nextUnwatched?.let { (season, episode) ->
            applyPreferredEpisode(
                NextEpisodeInfo(
                    season = season,
                    episode = episode,
                    mode = NextEpisodeMode.PLAY_FIRST_UNWATCHED,
                ),
                preserveSelectedSeason = preserveSelectedSeason,
            )
            return
        }

        // 3. All episodes watched — restart from S01E01
        val firstSeason = seasons.firstOrNull()
        if (firstSeason != null) {
            applyPreferredEpisode(
                NextEpisodeInfo(
                    season = firstSeason.seasonNumber,
                    episode = firstSeason.episodes.minOfOrNull { it.episodeNumber } ?: 1,
                    mode = NextEpisodeMode.PLAY_FROM_START,
                ),
                preserveSelectedSeason = preserveSelectedSeason,
            )
        } else {
            // An extension can provide a resume target without any season metadata.
            _state.update { current ->
                val old = current.nextEpisode
                val active = current.showStreamPicker || current.isLoadingStreams ||
                    current.isLoadingMoreSources || current.isResolving || current.preparing != null
                val automatic = old != null && current.streamContextSeason == old.season &&
                    current.streamContextEpisode == old.episode && pinnedPlaybackEpisode != (old.season to old.episode)
                if (automatic && !active) {
                    current.copy(nextEpisode = null, streamContextSeason = null, streamContextEpisode = null)
                } else current.copy(nextEpisode = null)
            }
        }
    }

    /** Keep the play target and the visible season/episode selector aligned. */
    private fun applyPreferredEpisode(
        next: NextEpisodeInfo,
        preserveSelectedSeason: Boolean = false,
    ) {
        val item = _state.value.mediaItem ?: return
        val keepSelectedSeason = preserveSelectedSeason || hasExplicitSeasonSelection
        val seasonNeedsLoading = !keepSelectedSeason && (
            _state.value.selectedSeason != next.season ||
                _state.value.seasonDetail?.seasonNumber != next.season
            )
        _state.update {
            val sourceEpisode = it.sourceEpisodeAfterPreferredRefresh(next, pinnedPlaybackEpisode)
            it.copy(
                nextEpisode = next,
                selectedSeason = if (keepSelectedSeason) it.selectedSeason else next.season,
                streamContextSeason = sourceEpisode.first,
                streamContextEpisode = sourceEpisode.second,
            )
        }
        if (seasonNeedsLoading) {
            item.tmdbId?.let { tvId -> loadSeasonDetail(tvId, next.season) }
            loadMediaLifecycleStatus(item)
        }
    }

    /**
     * For TV shows: play the resolved next episode.
     * For movies: delegates straight to fetchStreams().
     */
    fun selectEpisodeForPlayback(season: Int, episode: Int) =
        selectEpisodeForPlayback(season, episode, pinPlaybackTarget = false)

    fun selectEpisodeForPlayback(season: Int, episode: Int, pinPlaybackTarget: Boolean) {
        if (season < 0 || episode <= 0) return
        hasExplicitSeasonSelection = true
        pinnedPlaybackEpisode = (season to episode).takeIf { pinPlaybackTarget }
        _state.update {
            it.copy(
                streamContextSeason = season,
                streamContextEpisode = episode,
            )
        }
    }

    fun playNextEpisode() {
        val item = _state.value.mediaItem ?: return
        if (item.type != MediaType.SERIES) {
            fetchStreams()
            return
        }
        val next = _state.value.nextEpisode
        if (next != null) {
            fetchStreams(season = next.season, episode = next.episode)
        } else {
            // Fallback — resolve inline if not yet computed
            scope.launch {
                resolveNextEpisode()
                val resolved = _state.value.nextEpisode
                if (resolved != null) {
                    fetchStreams(season = resolved.season, episode = resolved.episode)
                }
            }
        }
    }

    /** Same selection, current family policy; does not make an upstream request. */
    @Throws(Exception::class)
    suspend fun showExtensionDetailPreview(json: String) {
        val owner = contentPolicyFilter.profileOwnerKey()
        val seed = com.torve.presentation.apple.AppleCatalogueDetail.decode(json)
        val allowed = DetailOpeningSeed.extension(seed, currentPolicy(), contentPolicyFilter)
            ?.takeIf { applyActiveProfileLimit(listOf(it)).isNotEmpty() } ?: return
        if (owner == contentPolicyFilter.profileOwnerKey()) {
            // A cancelled/restarted language task can finish its preview after
            // the newer full detail. Never replace that detail with the old
            // source card, or reset its selected season back to season one.
            val current = _state.value.mediaItem
            if (extensionPreviewOwner == owner && current != null && current.id == allowed.id && current.type == allowed.type) return
            loadExtensionDetailFromSelection(com.torve.presentation.apple.AppleCatalogueDetail.encode(allowed), allowed)
        }
    }

    /** Fill the visible selection without cancelling playback or resetting its season. */
    @Throws(Exception::class)
    suspend fun completeExtensionDetail(json: String) {
        val owner = contentPolicyFilter.profileOwnerKey()
        val enriched = com.torve.presentation.apple.AppleCatalogueDetail.decode(json)
        val current = _state.value.mediaItem
        if (current == null) { loadExtensionDetail(json); return }
        if (current.id != enriched.id || current.type != enriched.type) return
        val allowed = DetailOpeningSeed.extension(enriched, currentPolicy(), contentPolicyFilter)
            ?.takeIf { applyActiveProfileLimit(listOf(it)).isNotEmpty() }
        if (owner != contentPolicyFilter.profileOwnerKey()) return
        val selection = extensionOpeningSelection
        val item = allowed?.withSelectedImdbRating(selection) ?: contentPolicyFilter.run { enriched.asStubDetail() }
        currentId = item.tmdbId
        _state.update { state ->
            if (state.mediaItem?.id != enriched.id) state else state.copy(mediaItem = item,
                seasonDetail = item.seasons.firstOrNull { it.seasonNumber == state.selectedSeason }
                    ?.takeIf { it.episodes.isNotEmpty() } ?: state.seasonDetail)
        }
        if (item.isStubDetail) { cancelSourceLookup(); return }
        enrichRatings(item, selection)
        if (item.type == MediaType.SERIES && item.tmdbId != null) {
            // The locale may have changed while this page stayed open. Keep
            // the selected season visible, then refresh its text in place.
            loadSeasonDetail(item.tmdbId, _state.value.selectedSeason)
        }
    }

    /** Use an extension's supplied metadata without enabling or querying the built-in catalogue. */
    fun loadExtensionDetail(json: String) = loadExtensionDetailFromSelection(json, null)

    private var extensionOpeningSelection: MediaItem? = null

    fun loadExtensionDetailFromSelection(json: String, selection: MediaItem?) {
        val item = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
            .decodeFromString<MediaItem>(json)
            .withSelectedImdbRating(selection)
        require(item.id.isNotBlank())
        extensionOpeningSelection = selection
        extensionPreviewOwner = contentPolicyFilter.profileOwnerKey()
        detailLoadJob?.cancel()
        seasonDetailJob?.cancel()
        ratingsJob?.cancel()
        cancelSourceLookup()
        watchedEpisodesJob?.cancel()
        seriesWatchRefreshJob?.cancel()
        sourceResultsCache.clear()
        currentType = if (item.type == MediaType.SERIES) "tv" else "movie"
        currentId = item.tmdbId
        hasExplicitSeasonSelection = false
        pinnedPlaybackEpisode = null
        val season = item.seasons.firstOrNull { it.seasonNumber > 0 }
        _state.value = DetailUiState(isLoading = false, mediaItem = item,
            selectedSeason = season?.seasonNumber ?: 1, seasonDetail = season)
        // Catalogue, Search and Library destinations enter here after resolving
        // supplied metadata, rather than through loadDetail.
        enrichRatings(item, selection)
        observeProgress(item)
        if (item.type == MediaType.SERIES) loadWatchedEpisodes()
    }

    fun selectExtensionSeason(number: Int) {
        val season = _state.value.mediaItem?.seasons?.firstOrNull { it.seasonNumber == number } ?: return
        hasExplicitSeasonSelection = true
        _state.update { it.copy(selectedSeason = number, seasonDetail = season) }
    }

    fun warmupLikelyPlaybackTarget(
        trigger: ContentWarmupTrigger = ContentWarmupTrigger.DETAIL_OPEN,
    ) {
        if (com.torve.data.addon.ExtensionRuntimePolicy.userManagedOnly) return
        warmupJob?.cancel()
        warmupJob = scope.launch {
            val uiState = _state.value
            if (uiState.isLoadingStreams || uiState.isResolving) return@launch

            val item = uiState.mediaItem ?: return@launch
            val request = buildStartupRequest(
                item = item,
                season = when {
                    uiState.streamContextSeason != null && uiState.streamContextEpisode != null -> uiState.streamContextSeason
                    item.type == MediaType.SERIES -> uiState.nextEpisode?.season
                    else -> null
                },
                episode = when {
                    uiState.streamContextSeason != null && uiState.streamContextEpisode != null -> uiState.streamContextEpisode
                    item.type == MediaType.SERIES -> uiState.nextEpisode?.episode
                    else -> null
                },
            ) ?: return@launch

            streamRepo.warmupStartupCandidates(
                request = request,
                trigger = trigger,
            )
        }
    }

    fun fetchStreams(season: Int? = null, episode: Int? = null, forceManualPick: Boolean = false) {
        if (_state.value.mediaItem?.catalogueNotice != null) return
        fetchSourceResults(season, episode, forceManualPick, refreshSources = false)
    }

    /** An explicit next-episode handoff carries only the source that actually started playing. */
    fun fetchStreamsForContinuation(season: Int, episode: Int, reference: SourceProfile?) {
        fetchSourceResults(season, episode, forceManualPick = false, refreshSources = false,
            continuationReference = reference, continuingEpisode = true)
    }

    fun refreshStreams(season: Int? = null, episode: Int? = null) {
        fetchSourceResults(season, episode, forceManualPick = true, refreshSources = true)
    }

    fun onPlaybackLaunched(season: Int?, episode: Int?) {
        val key = activeSourceResultsKey ?: return
        if (key.season == season && key.episode == episode) {
            sourceResultsCache.playbackLaunched(key, _state.value)
        }
    }

    fun restoreSourcesAfterPlayback() {
        sourceResultsCache.restoreAfterPlayback(_state.value) {
            sourceTrackInspector?.cached(it) ?: it
        } ?: return
        resumeDetail()
        _state.update { it.copy(returnToPrimaryRequestId = it.returnToPrimaryRequestId + 1) }
    }

    /** Keep reusable results in their identity-bound cache, never an open presentation on return. */
    fun leaveDetail() {
        cancelSourceLookup()
        _state.update { it.withSourcePresentationClosed() }
    }

    /** Re-evaluate Watch now after playback; an explicit old episode is no longer pinned. */
    fun resumeDetail() {
        leaveDetail()
        pinnedPlaybackEpisode = null
        refreshWatchState()
    }

    private fun fetchSourceResults(season: Int?, episode: Int?, forceManualPick: Boolean,
        refreshSources: Boolean, continuationReference: SourceProfile? = null, continuingEpisode: Boolean = false) {
        if (_state.value.mediaItem?.catalogueNotice != null) return
        if (com.torve.data.addon.ExtensionRuntimePolicy.userManagedOnly) {
            fetchUserManagedSources(season, episode, refreshSources, forceManualPick, continuationReference, continuingEpisode)
            return
        }
        val item = _state.value.mediaItem ?: return
        val imdbId = item.imdbId
        if (imdbId == null) {
            _state.update {
                it.copy(
                    isLoadingStreams = false,
                    isLoadingMoreSources = false,
                    isResolving = false,
                    streamsError = "No IMDB ID — cannot fetch streams for this title",
                    streamsErrorHint = null,
                    streamFilterHiddenCount = 0,
                    autoPlayMessage = null,
                    preparing = null,
                )
            }
            return
        }

        activeSourceResultsKey?.let { sourceResultsCache.retain(it, _state.value) }
        streamFetchJob?.cancel()
        cancelPreparingLoop()
        cancelUsenetResolveAndPoll()
        streamFetchJob = scope.launch {
            val settings = settingsProvider?.invoke()
            val preferences = settings?.buildStreamPreferences() ?: StreamPreferences()
            val addons = try { addonRepo.getInstalledAddons() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { emptyList() }
            val debridAccounts = settings?.getDebridAccounts() ?: emptyMap()
            // Account sync updates timestamps without changing the source configuration.
            val sourceAddons = addons.map { it.copy(installedAt = 0L, syncedAt = null) }
            val resultsKey = DetailSourceResultsCache.Key(item.type, imdbId, season, episode,
                preferences, sourceAddons, debridAccounts)
            if (refreshSources) sourceResultsCache.invalidate(resultsKey)
            if (!refreshSources && !continuingEpisode) {
                val retained = sourceResultsCache.restore(resultsKey, _state.value) {
                    sourceTrackInspector?.cached(it) ?: it
                }
                if (retained != null) {
                    activeSourceResultsKey = resultsKey
                    _state.value = retained
                    return@launch
                }
            }
            activeSourceResultsKey = resultsKey
            _state.update {
                it.copy(
                    isLoadingStreams = true,
                    isLoadingMoreSources = false,
                    streamsError = null,
                    streamsErrorHint = null,
                    resolveError = null,
                    resolvedStream = null,
                    streamFilterHiddenCount = 0,
                    streams = emptyList(), sourceStatistics = emptyList(),
                    startupCandidates = emptyList(),
                    streamContextSeason = season,
                    streamContextEpisode = episode,
                    autoPlayStream = null,
                    autoPlayMessage = null,
                    autoPlayFailed = false,
                    fallbackAttempt = 0,
                    playbackStartupStatus = DetailPlaybackStartupOrchestrator.reduce(
                        it.playbackStartupStatus,
                        PlaybackStartupEvent.LoadingStartupCandidates,
                    ),
                )
            }
            try {
                println("TORVE_STREAMS: addons=${addons.size}")
                val request = buildStartupRequest(
                    item = item,
                    season = season,
                    episode = episode,
                    preferences = preferences,
                    addons = addons,
                    debridAccounts = debridAccounts,
                ) ?: return@launch
                val emptyStartupSnapshot = com.torve.domain.model.StartupCandidatesSnapshot(
                        request = request,
                        readinessState = com.torve.domain.model.ReadinessState.EMPTY,
                        candidates = emptyList(),
                    )
                val startupSnapshot = try {
                    streamRepo.getWarmStartupCandidates(request)
                        ?: streamRepo.getStartupCandidates(request)
                } catch (cancellationException: CancellationException) {
                    throw cancellationException
                } catch (_: Exception) {
                    emptyStartupSnapshot
                }
                val startupResult = try {
                    streamRepo.fetchStreamsWithFeedback(
                        type = item.type,
                        imdbId = imdbId,
                        contentId = item.tmdbId?.let { "tmdb:$it" },
                        title = item.title,
                        season = season,
                        episode = episode,
                        addons = addons,
                        debridAccounts = debridAccounts,
                        preferences = preferences,
                        fetchPolicy = StreamFetchPolicy.PLAYBACK_STARTUP,
                    )
                } catch (cancellationException: CancellationException) {
                    throw cancellationException
                } catch (_: Exception) {
                    null
                }
                _state.update { it.copy(sourceStatistics = startupResult?.providerStats.orEmpty()) }
                val startupStreams = startupResult?.streams.orEmpty()
                val startupFilterHiddenCount = startupResult?.filterFeedback?.hiddenCount ?: 0
                val startupPresentation = prioritizeStreamsForPresentation(
                    streams = startupStreams,
                    preferences = preferences,
                    continuationReference = continuationReference,
                )

                if (startupPresentation.ordered.isNotEmpty()) {
                    _state.update {
                        it.copy(
                            streams = startupPresentation.ordered,
                            startupCandidates = startupSnapshot.candidates,
                            isLoadingStreams = false,
                            streamFilterHiddenCount = startupFilterHiddenCount,
                            showStreamPicker = forceManualPick || (!preferences.autoPlayEnabled && !continuingEpisode),
                            playbackStartupStatus = DetailPlaybackStartupOrchestrator.reduce(
                                it.playbackStartupStatus,
                                PlaybackStartupEvent.StartupCandidatesAvailable(startupPresentation.ordered.size),
                            ),
                        )
                    }
                    sourceResultsCache.retain(resultsKey, _state.value, fresh = true)
                }

                val shouldAutoPlay = (preferences.autoPlayEnabled || continuingEpisode) && !forceManualPick
                var startupResolveResult = AutoResolveResult(resolved = false)

                if (shouldAutoPlay && startupPresentation.rankedPlayable.isNotEmpty() &&
                    preferences.watchNowQuality.priority(startupPresentation.rankedPlayable.first()) == 0 &&
                    // Other sources are still on their way, and any of them may be a proper copy.
                    !startupPresentation.rankedPlayable.first().isCinemaRecording() &&
                    StreamContinuationSelector().canStartFromPartialResults(startupPresentation.rankedPlayable, continuationReference)) {
                    val bestStartup = startupPresentation.rankedPlayable.first()
                    _state.update {
                        it.copy(
                            autoPlayStream = bestStartup,
                            autoPlayMessage = "Trying ready-now source...",
                            playbackStartupStatus = DetailPlaybackStartupOrchestrator.reduce(
                                it.playbackStartupStatus,
                                PlaybackStartupEvent.AttemptingStartupAutoplay,
                            ),
                        )
                    }
                    startupResolveResult = autoResolveStreamProgressive(
                        streams = startupPresentation.rankedPlayable,
                        attemptIndex = 0,
                        preferences = preferences,
                        failureBehavior = AutoResolveFailureBehavior.DEFER_TO_FULL_FETCH,
                    )
                    if (startupResolveResult.resolved) {
                        return@launch
                    }
                    _state.update {
                        it.copy(
                            playbackStartupStatus = DetailPlaybackStartupOrchestrator.reduce(
                                it.playbackStartupStatus,
                                PlaybackStartupEvent.StartupCandidateFailed,
                            ),
                            autoPlayMessage = "Ready-now source failed, loading more options...",
                        )
                    }
                }

                _state.update {
                    it.copy(
                        isLoadingStreams = startupPresentation.ordered.isEmpty(),
                        isLoadingMoreSources = startupPresentation.ordered.isNotEmpty(),
                        playbackStartupStatus = DetailPlaybackStartupOrchestrator.reduce(
                            it.playbackStartupStatus,
                            PlaybackStartupEvent.FallingBackToFullFetch,
                        ),
                    )
                }

                val fullFetch = streamRepo.fetchStreamsWithFeedback(
                    type = item.type,
                    imdbId = imdbId,
                    contentId = item.tmdbId?.let { "tmdb:$it" },
                    title = item.title,
                    season = season,
                    episode = episode,
                    addons = addons,
                    debridAccounts = debridAccounts,
                    preferences = preferences,
                    fetchPolicy = StreamFetchPolicy.FULL,
                )
                _state.update { it.copy(sourceStatistics = fullFetch.providerStats) }
                val fullStreams = inspectAutoPlayLanguages(fullFetch.streams, preferences, shouldAutoPlay)
                val fullFilterHiddenCount = fullFetch.filterFeedback.hiddenCount
                val fullPresentation = prioritizeStreamsForPresentation(
                    streams = fullStreams,
                    preferences = preferences,
                    continuationReference = continuationReference,
                )
                val mergedPresentation = mergePresentations(
                    startupPresentation = startupPresentation,
                    fullPresentation = fullPresentation,
                    preferences = preferences,
                    continuationReference = continuationReference,
                )

                _state.update {
                    it.copy(
                        streams = mergedPresentation.ordered,
                        startupCandidates = startupSnapshot.candidates,
                        isLoadingStreams = false,
                        isLoadingMoreSources = false,
                        streamsError = null,
                        streamsErrorHint = null,
                        streamFilterHiddenCount = fullFilterHiddenCount,
                        playbackStartupStatus = DetailPlaybackStartupOrchestrator.reduce(
                            it.playbackStartupStatus,
                            PlaybackStartupEvent.FullResultsAvailable(mergedPresentation.ordered.size),
                        ),
                    )
                }
                sourceResultsCache.retain(resultsKey, _state.value, fresh = true)

                if (mergedPresentation.ordered.isEmpty()) {
                    val filteredMessage = StreamFilterUiText.allHiddenMessage(
                        visibleCount = mergedPresentation.ordered.size,
                        hiddenCount = fullFilterHiddenCount,
                    )
                    _state.update {
                        it.copy(
                            streamsError = if (fullFetch.noSourceConfigured) SourceLookupPresentation.MISSING
                                else fullFetch.sourceErrors.firstOrNull() ?: filteredMessage ?: "No streams found",
                            streamsErrorHint = StreamFilterUiText.allHiddenHint(
                                visibleCount = mergedPresentation.ordered.size,
                                hiddenCount = fullFilterHiddenCount,
                            ),
                        )
                    }
                    return@launch
                }

                if (shouldAutoPlay) {
                    val playable = mergedPresentation.rankedPlayable
                        .filterNot { candidate ->
                            candidate.presentationKey() in startupResolveResult.attemptedKeys
                        }

                    if (playable.isEmpty()) {
                        _state.update {
                            it.copy(
                                showStreamPicker = true,
                                streamsError = "No compatible streams found for this device - pick manually or try a different quality",
                            )
                        }
                    }
                    if (playable.isEmpty()) {
                        _state.update {
                            it.copy(
                                streamsError = null,
                                streamsErrorHint = null,
                                autoPlayFailed = true,
                            )
                        }
                    } else {
                        val best = playable.first()
                        _state.update {
                            it.copy(
                                autoPlayStream = best,
                                autoPlayMessage = buildAutoPlayMessage(best),
                            )
                        }
                        autoResolveStreamProgressive(
                            streams = playable,
                            attemptIndex = 0,
                            preferences = preferences,
                        )
                    }
                } else {
                    _state.update { it.copy(showStreamPicker = true) }
                }
                return@launch

                val streams = streamRepo.fetchStreams(
                    type = item.type,
                    imdbId = imdbId,
                    contentId = item.tmdbId?.let { "tmdb:$it" },
                    title = item.title,
                    season = season,
                    episode = episode,
                    addons = addons,
                    debridAccounts = debridAccounts,
                    preferences = preferences,
                )
                val presentation = prioritizeStreamsForPresentation(
                    streams = streams,
                    preferences = preferences,
                )

                _state.update {
                    it.copy(
                        streams = presentation.ordered,
                        isLoadingStreams = false,
                    )
                }

                if (presentation.ordered.isEmpty()) {
                    _state.update { it.copy(streamsError = "No streams found") }
                    return@launch
                }

                if (preferences.autoPlayEnabled && !forceManualPick) {
                    val playable = presentation.rankedPlayable

                    if (playable.isEmpty()) {
                        // No codec-compatible streams — show picker so user can choose
                        _state.update {
                            it.copy(
                                showStreamPicker = true,
                                streamsError = "No compatible streams found for this device — pick manually or try a different quality",
                            )
                        }
                    } else {
                        val best = playable.first()
                        val info = buildAutoPlayMessage(best)
                        _state.update {
                            it.copy(
                                autoPlayStream = best,
                                autoPlayMessage = info,
                            )
                        }
                        autoResolveStream(playable, 0, preferences)
                    }
                } else {
                    _state.update { it.copy(showStreamPicker = true) }
                }
            } catch (cancellationException: CancellationException) {
                throw cancellationException
            } catch (e: Exception) {
                _state.update { current ->
                    val hasVisibleCandidates = current.streams.isNotEmpty()
                    current.copy(
                        isLoadingStreams = false,
                        isLoadingMoreSources = false,
                        streamsError = if (hasVisibleCandidates) null
                        else com.torve.presentation.error.UserFacingError.STREAMS_LOAD_FAILED.messageKey,
                        streamsErrorHint = null,
                        streamFilterHiddenCount = if (hasVisibleCandidates) current.streamFilterHiddenCount else 0,
                        showStreamPicker = hasVisibleCandidates,
                        autoPlayFailed = hasVisibleCandidates,
                    )
                }
            } finally {
                // Finally — not an else — because several startup-path
                // branches `return@launch` before reaching the full-fetch
                // update and we still want to warm whatever Usenet rows
                // the startup snapshot surfaced. No-op when no Usenet
                // candidates are present.
                maybePrewarmUsenetCandidates(season = season, episode = episode)
            }
        }
    }

    /** Watch and Choose source share one bounded search; only Watch may resolve a result. */
    private fun fetchUserManagedSources(season: Int?, episode: Int?, refresh: Boolean,
        manual: Boolean, continuationReference: SourceProfile?, continuingEpisode: Boolean) {
        val item = _state.value.mediaItem ?: return
        val lookupOwner = contentPolicyFilter.profileOwnerKey()
        fun currentTarget(): Boolean = lookupOwner == contentPolicyFilter.profileOwnerKey() && _state.value.let {
            it.mediaItem?.id == item.id && it.mediaItem.type == item.type &&
                it.streamContextSeason == season && it.streamContextEpisode == episode
        }
        cancelSourceLookup()
        warmupJob?.cancel()
        _state.update { it.copy(streams = emptyList(), sourceStatistics = emptyList(), startupCandidates = emptyList(),
            isLoadingStreams = true, isLoadingMoreSources = false, isInspectingSourceLanguages = false, showStreamPicker = manual,
            streamsError = null, streamsErrorHint = null, streamContextSeason = season,
            streamContextEpisode = episode, resolvedStream = null, autoPlayStream = null,
            autoPlayMessage = if (manual) null else "Finding the best source…", resolveError = null,
            autoPlayFailed = false, streamFilterHiddenCount = 0) }
        streamFetchJob = scope.launch {
            try {
                val settings = settingsProvider?.invoke()
                settings?.awaitPlaybackSettings()
                val preferences = settings?.buildStreamPreferences() ?: StreamPreferences()
                val debridAccounts = settings?.getDebridAccounts().orEmpty()
                var latestPartial: StreamFetchResult? = null
                val completedResult = withTimeoutOrNull(35_000L) {
                    val imdb = item.imdbId ?: item.id
                    val addons = addonRepo.getInstalledAddons()
                    val key = DetailSourceResultsCache.Key(item.type, imdb, season, episode, preferences,
                        addons.map { it.copy(installedAt = 0L, syncedAt = null) }, debridAccounts)
                    activeSourceResultsKey = key
                    if (refresh) sourceResultsCache.invalidate(key)
                    // Keep manifest URLs unchanged. Connected accounts still verify raw
                    // torrent results before the cached-only filter and resolve playback.
                    streamRepo.fetchStreamsProgressively(type = item.type, imdbId = imdb,
                        contentId = item.tmdbId?.let { "tmdb:$it" }, title = item.title,
                        season = season, episode = episode, addons = addons, debridAccounts = debridAccounts,
                        preferences = preferences, fetchPolicy = StreamFetchPolicy.FULL, refresh = refresh,
                        onPartialResults = { partial ->
                            kotlinx.coroutines.currentCoroutineContext().ensureActive()
                            if (currentTarget()) {
                                latestPartial = partial
                                _state.update { it.copy(streams = partial.streams, isLoadingStreams = partial.streams.isEmpty(),
                                    isLoadingMoreSources = true, streamFilterHiddenCount = partial.filterFeedback.hiddenCount,
                                    showStreamPicker = it.showStreamPicker || (partial.streams.isNotEmpty() &&
                                        !preferences.autoPlayEnabled && !continuingEpisode)) }
                            }
                        })
                }
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (!currentTarget()) return@launch
                // A slow provider must not erase usable, already-filtered rows
                // from another provider when the overall search budget expires.
                val result = completedResult ?: latestPartial?.takeIf { it.streams.isNotEmpty() }
                val streams = result?.streams.orEmpty()
                _state.update { it.copy(sourceStatistics = result?.providerStats.orEmpty()) }
                _state.update { it.copy(streams = streams, isLoadingStreams = false, isLoadingMoreSources = false,
                    isResolving = false, streamFilterHiddenCount = result?.filterFeedback?.hiddenCount ?: 0,
                    streamsError = when {
                        streams.isEmpty() && result?.noSourceConfigured == true -> SourceLookupPresentation.MISSING
                        streams.isEmpty() && result?.providerStats?.any { it.requiresService } == true ->
                            "This extension returned torrent references. Connect a playback service in the extension and install its configured link."
                        streams.isEmpty() && !result?.sourceErrors.isNullOrEmpty() -> result?.sourceErrors?.firstOrNull()
                        streams.isEmpty() && result?.providerStats?.any { it.found > 0 } == true ->
                            SourceLookupPresentation.LIMITED
                        streams.isEmpty() && result?.providerStats?.any { it.failed } == true ->
                            "A provider could not be reached. Check Source statistics and try again."
                        result == null -> com.torve.presentation.error.UserFacingError.STREAMS_SEARCH_TIMEOUT.messageKey
                        streams.isEmpty() && result.filterFeedback.hiddenCount > 0 ->
                            com.torve.presentation.error.UserFacingError.STREAMS_FILTERED_OUT.messageKey
                        streams.isEmpty() -> com.torve.presentation.error.UserFacingError.STREAMS_NONE_FOUND.messageKey
                        else -> null
                    }, autoPlayMessage = null, showStreamPicker = manual || streams.isEmpty()) }
                if (streams.isNotEmpty()) activeSourceResultsKey?.let { sourceResultsCache.retain(it, _state.value, fresh = completedResult != null) }
                if (streams.isEmpty()) return@launch
                if (manual || (!preferences.autoPlayEnabled && !continuingEpisode)) {
                    _state.update { it.copy(showStreamPicker = true) }
                    return@launch
                }
                // Track verification and resolver fallback have explicit budgets as well as provider search.
                // Unverified language preferences are never silently relaxed to force autoplay.
                withTimeoutOrNull(25_000L) { inspectAutoPlayLanguages(streams, preferences, true) }
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (!currentTarget()) return@launch
                val presentation = prioritizeStreamsForPresentation(streams, preferences, continuationReference)
                _state.update { it.copy(streams = presentation.ordered, isInspectingSourceLanguages = false) }
                if (presentation.rankedPlayable.isEmpty()) {
                    _state.update { it.copy(showStreamPicker = true, autoPlayMessage = null,
                        streamsError = com.torve.presentation.error.UserFacingError.STREAMS_NO_PREFERENCE_MATCH.messageKey) }
                    return@launch
                }
                // Personal providers can wait two minutes for an existing cloud
                // download before returning a video or an explicit pending state.
                val resolved = withTimeoutOrNull(180_000L) {
                    autoResolveStreamProgressive(presentation.rankedPlayable, 0, preferences,
                        failureBehavior = AutoResolveFailureBehavior.DEFER_TO_FULL_FETCH).resolved
                } == true
                if (!resolved && _state.value.preparing == null) {
                    _state.update { it.copy(isResolving = false, preparing = null, autoPlayMessage = null,
                        showStreamPicker = true, autoPlayFailed = true,
                        streamsError = it.streamsError ?: com.torve.presentation.error.UserFacingError.STREAMS_PROVIDER_OPEN_FAILED.messageKey) }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (!currentTarget()) return@launch
                _state.update { it.copy(isLoadingStreams = false, isLoadingMoreSources = false,
                    isResolving = false, showStreamPicker = true,
                    streamsError = com.torve.presentation.error.UserFacingError.STREAMS_LOAD_FAILED.messageKey) }
            }
        }
    }

    /**
     * UI hook — call when the source sheet is explicitly opened (not
     * merely when `showStreamPicker = true` flips via the auto-resolve
     * error path, though wiring both is safe; the coordinator dedupes).
     *
     * Fires an expanded warmup for the top 3–5 Usenet candidates in the
     * current stream list and merges the response into the sidecar
     * `usenetCandidates` map so the source sheet can render Ready /
     * Preparing / Unavailable pills per row. Fire-and-forget on [scope];
     * the sheet opens immediately with whatever sidecar state already
     * exists, and rows update incrementally as the warm resolves.
     *
     * No-op when: no Usenet candidates, no content identity, no coordinator
     * wired. No resolve, no polling — those land in Prompts 5–6.
     */
    fun onSourceSheetOpened() {
        val coordinator = usenetWarmCoordinator ?: return
        val type = currentType ?: return
        val tmdbId = currentId ?: return
        val contentId = formatUsenetContentId(
            type = type,
            tmdbId = tmdbId,
            season = _state.value.streamContextSeason,
            episode = _state.value.streamContextEpisode,
        ) ?: return
        val candidates = _state.value.streams
            .asSequence()
            .mapNotNull { it.usenetCandidatePayloadOrNull() }
            .distinctBy { it.candidateId }
            .take(UsenetWarmCoordinator.MAX_SHEET_WARM_CANDIDATES)
            .toList()
        emitUsenetTelemetry(
            event = UsenetTelemetryEvents.SOURCE_SHEET_OPENED,
            attributes = contentCandidateAttrs(contentId, null) + mapOf(
                UsenetTelemetryKeys.CANDIDATE_COUNT to candidates.size.toString(),
            ),
        )
        if (candidates.isEmpty()) return
        scope.launch {
            val response = coordinator.prewarmForSheet(
                contentId = contentId,
                candidates = candidates,
            ) ?: return@launch
            val now = Clock.System.now().toEpochMilliseconds()
            _state.update { state ->
                state.copy(
                    usenetCandidates = UsenetMapper.mergeWarmResponse(
                        existing = state.usenetCandidates,
                        response = response,
                        now = now,
                    ),
                )
            }
        }
    }

    /**
     * User-initiated resolve for a Usenet source row.
     *
     * Routing contract:
     *  - **Ready** → populate [DetailUiState.usenetPlaybackIntent]; the UI
     *    layer observes it, stages the handoff headers, and launches the
     *    existing `onPlayClick(url, …)` path with the handoff URL
     *    byte-for-byte.
     *  - **Warming** → sidecar row flips to Preparing + jobId captured.
     *    Sheet stays open. No poller yet (Prompt 6).
     *  - **Failed** → sidecar row flips to Unavailable and the VM auto-
     *    advances to the next-best Usenet candidate in the ranked
     *    `streams` list. The failed row's copy briefly shows
     *    "Trying next source" when a next candidate exists.
     *
     * Non-Usenet rows must NOT be routed here — the existing
     * `resolveStream(...)` path handles them. The UI layer enforces the
     * split by switching on [ParsedStream.accelerationProvenanceKind].
     */
    fun selectUsenetSource(stream: ParsedStream) {
        val coordinator = usenetResolveCoordinator ?: return
        val tappedPayload = stream.usenetCandidatePayloadOrNull() ?: return
        val candidateId = tappedPayload.candidateId
        val type = currentType ?: return
        val tmdbId = currentId ?: return
        val contentId = formatUsenetContentId(
            type = type,
            tmdbId = tmdbId,
            season = _state.value.streamContextSeason,
            episode = _state.value.streamContextEpisode,
        ) ?: return

        // Pre-empt any in-flight chain + any active poll. A fresh user
        // tap is the single most authoritative signal; nothing the
        // backend says about the previous candidate matters after this.
        currentUsenetResolveJob?.cancel()
        scope.launch { usenetJobPoller?.cancelActive() }

        activeUsenetSelectionStartedAt = Clock.System.now().toEpochMilliseconds()
        initialUsenetCandidateId = candidateId
        activeUsenetFallbackIndex = 0
        activeUsenetCandidateId = candidateId

        _state.update { state ->
            val now = Clock.System.now().toEpochMilliseconds()
            val previous = state.usenetCandidates[candidateId]
            val preparingRow = previous?.copy(
                availabilityState = UsenetAvailability.PREPARING,
                isSelected = true,
                jobId = null,
                resolvedStream = null,
                displayMessageKey = UsenetUserMessageKey.PREPARING,
                failureMessageKey = null,
                lastStateChangeAt = now,
            ) ?: UsenetCandidateUiModel(
                candidateId = candidateId,
                title = stream.title,
                qualityLabel = stream.quality.takeIf { it.isNotBlank() },
                sizeLabel = stream.size,
                badge = "Usenet",
                availabilityState = UsenetAvailability.PREPARING,
                isSelected = true,
                displayMessageKey = UsenetUserMessageKey.PREPARING,
                lastStateChangeAt = now,
            )
            state.copy(
                isResolving = true,
                resolveError = null,
                autoPlayMessage = resolvingStatusMessage(stream, provider = null),
                usenetCandidates = mergeSidecarRow(state.usenetCandidates, preparingRow),
            )
        }

        val selectionInitialState = UsenetTelemetryState.from(
            _state.value.usenetCandidates[candidateId]?.availabilityState,
        )
        emitUsenetTelemetry(
            event = UsenetTelemetryEvents.SOURCE_SELECTED,
            attributes = contentCandidateAttrs(contentId, candidateId) + mapOf(
                UsenetTelemetryKeys.INITIAL_STATE to selectionInitialState.name,
            ),
        )

        currentUsenetResolveJob = scope.launch {
            val orderedCandidates = _state.value.streams
                .asSequence()
                .mapNotNull { it.usenetCandidatePayloadOrNull() }
                .distinctBy { it.candidateId }
                .toList()
            val attempted = mutableSetOf<String>()
            var nextToTry: UsenetCandidatePayload? = tappedPayload
            while (nextToTry != null) {
                val tryingThis = nextToTry
                attempted += tryingThis.candidateId
                activeUsenetCandidateId = tryingThis.candidateId

                // Resolve once. If backend returns warming, the helper
                // below awaits poll terminal and collapses it back into
                // the same Ready/Failed shape the outer loop expects.
                val terminal = resolveAndMaybePoll(
                    coordinator = coordinator,
                    contentId = contentId,
                    candidate = tryingThis,
                )

                when (terminal) {
                    is ResolveOutcome.Ready -> {
                        // Stale-tick guard: if the user tapped another
                        // row while we were polling, a late Ready must
                        // NOT auto-play. activeUsenetCandidateId is
                        // updated by every iteration of this loop and
                        // also by fresh taps; if it's drifted, drop.
                        if (activeUsenetCandidateId == tryingThis.candidateId) {
                            val selected = _state.value.streams.firstOrNull {
                                it.usenetCandidateIdOrNull() == tryingThis.candidateId
                            } ?: return@launch
                            try {
                                streamRepo.authorizePreparedStream(selected,
                                    com.torve.domain.model.ResolvedStream(url = terminal.stream.url))
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                _state.update { it.copy(isResolving = false, autoPlayMessage = null,
                                    resolveError = streamResolveErrorKey(error)) }
                                return@launch
                            }
                            sourceTrackInspector?.associate(selected, terminal.stream.url)
                            _state.update {
                                it.copy(
                                    isResolving = false,
                                    autoPlayMessage = null,
                                    resolveError = null,
                                    usenetPlaybackIntent = terminal.stream,
                                )
                            }
                            // If we got here via fallback (not the row
                            // the user originally tapped), emit the
                            // paired "fallback_succeeded" event.
                            if (activeUsenetFallbackIndex > 0) {
                                emitUsenetTelemetry(
                                    event = UsenetTelemetryEvents.FALLBACK_SUCCEEDED,
                                    attributes = contentCandidateAttrs(contentId, tryingThis.candidateId) + mapOf(
                                        UsenetTelemetryKeys.FALLBACK_ATTEMPT_INDEX to
                                            activeUsenetFallbackIndex.toString(),
                                    ),
                                )
                            }
                        }
                        return@launch
                    }
                    is ResolveOutcome.Warming -> {
                        // Exit path: initial resolve returned warming AND
                        // no jobId / poller was available. Row is already
                        // PREPARING via the mapper; the user re-taps to
                        // retry. Not an auto-advance case.
                        _state.update {
                            it.copy(
                                isResolving = false,
                                autoPlayMessage = "Usenet is still preparing this stream.",
                            )
                        }
                        return@launch
                    }
                    is ResolveOutcome.Failed -> {
                        val failedId = tryingThis.candidateId
                        nextToTry = orderedCandidates.firstOrNull { it.candidateId !in attempted }
                        if (nextToTry != null) {
                            activeUsenetFallbackIndex += 1
                            emitUsenetTelemetry(
                                event = UsenetTelemetryEvents.FALLBACK_ATTEMPTED,
                                attributes = contentCandidateAttrs(contentId, nextToTry.candidateId) + mapOf(
                                    UsenetTelemetryKeys.FALLBACK_ATTEMPT_INDEX to
                                        activeUsenetFallbackIndex.toString(),
                                    UsenetTelemetryKeys.FALLBACK_REASON to
                                        UsenetFallbackReason.RESOLVE_FAILED.value,
                                ),
                            )
                            _state.update { state ->
                                val failed = state.usenetCandidates[failedId] ?: return@update state
                                state.copy(
                                    usenetCandidates = mergeSidecarRow(
                                        state.usenetCandidates,
                                        failed.copy(
                                            displayMessageKey = UsenetUserMessageKey.TRYING_NEXT_SOURCE,
                                        ),
                                    ),
                                )
                            }
                        }
                    }
                }
            }
            _state.update {
                it.copy(
                    isResolving = false,
                    autoPlayMessage = null,
                    resolveError = "Usenet source is unavailable. Try another source.",
                )
            }
        }
    }

    /**
     * Resolve [candidateId] and, if the backend says warming, await the
     * bounded poller until a terminal outcome. Normalized return: a
     * resolve-flavored Ready or Failed (never Warming) so the chain
     * outside doesn't have to distinguish "didn't poll" from "polled
     * and got answer."
     *
     * When the poller is wired, the initial Warming response's `jobId`
     * is captured and the poller is handed the row as the seed snapshot
     * for subsequent tick applications.
     */
    private suspend fun resolveAndMaybePoll(
        coordinator: UsenetResolveCoordinator,
        contentId: String,
        candidate: UsenetCandidatePayload,
    ): ResolveOutcome {
        val outcome = coordinator.resolve(
            contentId = contentId,
            candidate = candidate,
            existingSidecar = _state.value.usenetCandidates,
        )
        _state.update { state ->
            state.copy(usenetCandidates = mergeSidecarRow(state.usenetCandidates, outcome.row))
        }
        if (outcome !is ResolveOutcome.Warming) return outcome
        val jobId = outcome.jobId ?: return outcome
        val poller = usenetJobPoller ?: return outcome

        val terminal = awaitPollTerminal(
            poller = poller,
            contentId = contentId,
            candidate = candidate,
            jobId = jobId,
            seedRow = outcome.row,
        )
        _state.update { state ->
            state.copy(usenetCandidates = mergeSidecarRow(state.usenetCandidates, terminal.row))
        }
        return when (terminal) {
            is PollOutcome.Ready -> ResolveOutcome.Ready(row = terminal.row, stream = terminal.stream)
            is PollOutcome.Failed, is PollOutcome.TimedOut -> ResolveOutcome.Failed(row = terminal.row)
            // StillWarming isn't terminal; awaitPollTerminal filters it
            // out before returning. Defensive branch only.
            is PollOutcome.StillWarming -> ResolveOutcome.Failed(row = terminal.row)
        }
    }

    /**
     * Bridge between the callback-driven poller and the suspend-based
     * chain loop. Sidecar is updated on every tick (including
     * StillWarming). Only terminal ticks complete the deferred.
     *
     * Stale-tick guard: if the user has moved to a different candidate,
     * the tick is dropped without updating state or completing. The
     * chain's own cancellation handles cleanup.
     */
    private suspend fun awaitPollTerminal(
        poller: UsenetJobPoller,
        contentId: String,
        candidate: UsenetCandidatePayload,
        jobId: String,
        seedRow: UsenetCandidateUiModel,
    ): PollOutcome {
        val deferred = kotlinx.coroutines.CompletableDeferred<PollOutcome>()
        val pollJob = poller.startPolling(
            contentId = contentId,
            candidate = candidate,
            jobId = jobId,
            scope = scope,
            seedRow = seedRow,
            onOutcome = { outcome ->
                if (activeUsenetCandidateId != outcome.row.candidateId) {
                    // User has moved on; suppress every emission for
                    // this stale candidate, including StillWarming so
                    // the sidecar doesn't churn pointlessly.
                    return@startPolling
                }
                _state.update { s ->
                    s.copy(usenetCandidates = mergeSidecarRow(s.usenetCandidates, outcome.row))
                }
                if (outcome !is PollOutcome.StillWarming && !deferred.isCompleted) {
                    deferred.complete(outcome)
                }
            },
        )
        return try {
            deferred.await()
        } finally {
            pollJob.cancel()
        }
    }

    /**
     * UI layer calls this after it has staged [usenetPlaybackIntent]'s
     * headers + handed the opaque URL to the player. Resetting the field
     * prevents a recomposition from re-launching the player for the same
     * intent. Also tears down the resolve chain / any active poll — the
     * user is leaving the sheet for playback, so nothing on the sheet
     * still needs polling work.
     */
    fun consumeUsenetPlaybackIntent() {
        val hadIntent = _state.value.usenetPlaybackIntent != null
        if (hadIntent) {
            val contentId = currentUsenetContentIdOrNull()
            val candidateId = activeUsenetCandidateId
            val startedAt = activeUsenetSelectionStartedAt
            val timeToPlayMs = if (startedAt != null) {
                Clock.System.now().toEpochMilliseconds() - startedAt
            } else -1L
            emitUsenetTelemetry(
                event = UsenetTelemetryEvents.PLAYBACK_STARTED,
                attributes = contentCandidateAttrs(contentId, candidateId) + mapOf(
                    UsenetTelemetryKeys.TIME_TO_PLAY_BUCKET to timeBucket(timeToPlayMs),
                ),
            )
        }
        _state.update { if (it.usenetPlaybackIntent == null) it else it.copy(usenetPlaybackIntent = null) }
        if (hadIntent) cancelUsenetResolveAndPoll(cancelBackend = false)
    }

    /** Permanent destination disposal. A temporary trip to the player only calls leaveDetail(). */
    fun clear() {
        sourceResultsCache.clear()
        activeSourceResultsKey = null
        cancelUsenetResolveAndPoll()
        scope.releaseDetailSession()
    }

    private fun cancelUsenetResolveAndPoll(cancelBackend: Boolean = true) {
        val hadSelection = activeUsenetCandidateId != null
        currentUsenetResolveJob?.cancel()
        currentUsenetResolveJob = null
        activeUsenetCandidateId = null
        activeUsenetSelectionStartedAt = null
        activeUsenetFallbackIndex = 0
        initialUsenetCandidateId = null
        if (hadSelection && usenetJobPoller != null) {
            // Detach the active poll before clear() cancels this destination.
            scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                usenetJobPoller.cancelActive(cancelOnBackend = cancelBackend)
            }
        }
    }

    private fun currentUsenetContentIdOrNull(): String? {
        val type = currentType ?: return null
        val tmdbId = currentId ?: return null
        return formatUsenetContentId(
            type = type,
            tmdbId = tmdbId,
            season = _state.value.streamContextSeason,
            episode = _state.value.streamContextEpisode,
        )
    }

    private fun emitUsenetTelemetry(event: String, attributes: Map<String, String>) {
        val sink = telemetry ?: return
        runCatching { sink.emit(event, attributes) }
    }

    private fun mergeSidecarRow(
        existing: UsenetCandidateStates,
        row: UsenetCandidateUiModel,
    ): UsenetCandidateStates {
        if (existing[row.candidateId] === row) return existing
        return existing + (row.candidateId to row)
    }

    /**
     * Fire a single-shot prewarm for the top Usenet candidates currently
     * in state. Dedup lives inside [UsenetWarmCoordinator]; this function
     * can safely be called from multiple paths within fetchStreams. Runs
     * as fire-and-forget on [scope] so it never blocks the stream flow.
     */
    private fun maybePrewarmUsenetCandidates(season: Int?, episode: Int?) {
        val coordinator = usenetWarmCoordinator ?: return
        val type = currentType ?: return
        val tmdbId = currentId ?: return
        val contentId = formatUsenetContentId(
            type = type,
            tmdbId = tmdbId,
            season = season,
            episode = episode,
        ) ?: return
        val candidates = _state.value.streams
            .asSequence()
            .mapNotNull { it.usenetCandidatePayloadOrNull() }
            .distinctBy { it.candidateId }
            .take(UsenetWarmCoordinator.MAX_PREWARM_CANDIDATES)
            .toList()
        if (candidates.isEmpty()) return
        scope.launch {
            coordinator.prewarm(contentId = contentId, candidates = candidates)
        }
    }

    private suspend fun inspectAutoPlayLanguages(
        streams: List<ParsedStream>, preferences: StreamPreferences, autoPlay: Boolean,
    ): List<ParsedStream> {
        val inspector = sourceTrackInspector ?: return streams
        if (autoPlay && preferences.preferredAudioLanguages.isNotEmpty()) {
            _state.update { it.copy(streams = streams,
                showStreamPicker = it.showStreamPicker || !com.torve.data.addon.ExtensionRuntimePolicy.userManagedOnly, isLoadingStreams = false,
                isInspectingSourceLanguages = true, autoPlayMessage = "Checking audio and subtitle languages…") }
            try {
                val owner = contentPolicyFilter.profileOwnerKey()
                inspector.inspectForSelection(streams, com.torve.data.addon.ExtensionRuntimePolicy.userManagedOnly,
                    eligible = { candidate ->
                        prioritizeStreamsForPresentation(listOf(candidate), preferences).rankedPlayable.isNotEmpty()
                    },
                ) {
                    if (owner != contentPolicyFilter.profileOwnerKey()) throw CancellationException("Profile changed")
                    _state.update { it.copy(streams = streams.map(inspector::cached)) }
                }
            } finally {
                if (kotlinx.coroutines.currentCoroutineContext().isActive) {
                    _state.update { it.copy(isInspectingSourceLanguages = false, autoPlayMessage = null) }
                }
            }
        }
        return streams.map(inspector::cached)
    }

    private fun prioritizeStreamsForPresentation(
        streams: List<ParsedStream>,
        preferences: StreamPreferences,
        continuationReference: SourceProfile? = null,
    ): StreamPresentationResult {
        if (streams.isEmpty()) return StreamPresentationResult(emptyList(), emptyList())

        val enriched = streams.map { sourceTrackInspector?.cached(it) ?: it }
        val playable = streamSelector.rankWithPresetFallback(
            streams = enriched.filter { stream ->
                preferences.preferredAudioLanguages.isEmpty() || sourceTrackInspector == null ||
                    stream.trackLanguagesVerified || !sourceTrackInspector.canInspect(stream)
            },
            preferences = preferences,
            deviceCaps = deviceCodecCaps,
            context = com.torve.data.addon.StreamSelectionContext(durationMs = (
                _state.value.seasonDetail?.episodes?.firstOrNull { it.episodeNumber == _state.value.streamContextEpisode }?.runtime
                    ?: _state.value.mediaItem?.runtime)?.takeIf { it > 0 }?.times(60_000L)),
        )
        // Compatibility and the user's filters remain authoritative before continuity ranking.
        val continued = if (continuationReference == null) playable else
            StreamContinuationSelector().rankSourcesForContinuation(playable, continuationReference).map { it.stream }
        val rankedPlayable = continued.sortedBy { preferences.watchNowQuality.priority(it) }.cinemaRecordingsLast()
        val rankedKeys = rankedPlayable.mapTo(linkedSetOf()) { it.presentationKey() }
        val remaining = enriched
            .filterNot { it.presentationKey() in rankedKeys }
            .sortedWith(
                compareByDescending<ParsedStream> { it.isInstantPlaybackCandidate() }
                    .thenByDescending { it.isCached }
                    .thenByDescending { it.seeds ?: -1 }
                    .thenBy { StreamQuality.fromString(it.quality).rank }
                    .thenBy { it.addonName.lowercase() },
            )

        return StreamPresentationResult(
            ordered = (rankedPlayable + remaining).cinemaRecordingsLast(),
            rankedPlayable = rankedPlayable,
        )
    }

    private fun mergePresentations(
        startupPresentation: StreamPresentationResult,
        fullPresentation: StreamPresentationResult,
        preferences: StreamPreferences,
        continuationReference: SourceProfile? = null,
    ): StreamPresentationResult {
        val mergedOrdered = DetailPlaybackStartupOrchestrator.mergeStreams(
            startupStreams = startupPresentation.ordered,
            fullStreams = fullPresentation.ordered,
            keySelector = { it.presentationKey() },
        ).cinemaRecordingsLast()
        val mergedRankedPlayable = DetailPlaybackStartupOrchestrator.mergeStreams(
            startupStreams = startupPresentation.rankedPlayable,
            fullStreams = fullPresentation.rankedPlayable,
            keySelector = { it.presentationKey() },
        ).cinemaRecordingsLast()

        if (mergedOrdered.isEmpty()) return StreamPresentationResult(emptyList(), emptyList())

        return StreamPresentationResult(
            ordered = mergedOrdered,
            rankedPlayable = if (continuationReference != null) {
                // Merge can prepend a cached fallback ahead of a newly fetched group match.
                prioritizeStreamsForPresentation(mergedOrdered, preferences, continuationReference).rankedPlayable
            } else if (mergedRankedPlayable.isNotEmpty()) {
                mergedRankedPlayable
            } else {
                prioritizeStreamsForPresentation(mergedOrdered, preferences).rankedPlayable
            },
        )
    }

    private fun ParsedStream.presentationKey(): String = playbackFileKey()

    private fun ParsedStream.isInstantPlaybackCandidate(): Boolean {
        return isCached || (directUrl != null && configuredNzb == null)
    }

    private fun removeFailedStreamCandidate(stream: ParsedStream) {
        val failedKey = stream.presentationKey()
        _state.update { current ->
            current.copy(
                streams = current.streams.filterNot { it.presentationKey() == failedKey },
            )
        }
    }

    private suspend fun autoResolveStream(
        streams: List<ParsedStream>,
        attemptIndex: Int,
        preferences: StreamPreferences,
    ) {
        val maxAttempts = min(preferences.maxFallbackAttempts, streams.size)
        if (attemptIndex >= maxAttempts) {
            _state.update {
                it.copy(
                    autoPlayFailed = true,
                    autoPlayMessage = null,
                    isResolving = false,
                    showStreamPicker = true,
                    streamsError = if (_state.value.streams.isNotEmpty()) "Auto-play failed — pick a stream manually" else null,
                )
            }
            return
        }

        val stream = streams[attemptIndex]
        val hostKey = com.torve.data.addon.StreamRuntimeTelemetry.keyForStream(stream)
        com.torve.data.addon.StreamRuntimeTelemetry.recordPlayAttempt(hostKey)
        val settings = settingsProvider?.invoke()
        val apiKey = settings?.getDebridApiKey() ?: ""
        // Nullable provider: addon-hosted streams (Panda + cloud download
        // client) play without any local debrid key. The stream repo decides
        // whether a provider is required based on the stream shape and
        // throws if one is missing for a hoster URL or torrent.
        val provider: DebridServiceType? = if (apiKey.isBlank()) null else settings?.getDebridProvider()

        _state.update {
            it.copy(
                isResolving = true,
                resolveError = null,
                autoPlayStream = stream,
                autoPlayMessage = resolvingStatusMessage(stream, provider),
                fallbackAttempt = attemptIndex,
            )
        }

        try {
            println("TORVE_AUTORESOLVE: attempt=$attemptIndex hasHash=${stream.infoHash != null}")
            val resolved = withTimeoutOrNull(90_000L) {
                streamRepo.resolveStream(stream, provider, apiKey)
            }
            if (resolved == null) {
                com.torve.data.addon.StreamRuntimeTelemetry.recordStartupTimeout(hostKey, 90_000L)
                streamRepo.reportPlaybackOutcome(stream, provider, success = false)
                _state.update {
                    it.copy(
                        autoPlayMessage = "Stream timed out, trying next...",
                        fallbackAttempt = attemptIndex + 1,
                    )
                }
                autoResolveStream(streams, attemptIndex + 1, preferences)
                return
            }
            println("TORVE_AUTORESOLVE: Success resolvedUrl=${resolved.url.isNotBlank()}")
            val url = resolved.url.orEmpty()
            val dispatch = DetailPlaybackStartupOrchestrator.classifyResolvedStream(
                url = url,
                addonHosted = stream.isAddonHostedUrl(),
            )
            if (dispatch == ResolvedStreamDispatch.REJECT_EMPTY) {
                com.torve.data.addon.StreamRuntimeTelemetry.recordFatalError(hostKey)
                streamRepo.reportPlaybackOutcome(stream, provider, success = false)
                _state.update {
                    it.copy(
                        autoPlayMessage = "Source returned no playable link, trying next...",
                        fallbackAttempt = attemptIndex + 1,
                    )
                }
                autoResolveStream(streams, attemptIndex + 1, preferences)
                return
            }
            // Non-addon URLs are playable immediately — same as the fast
            // path below. Addon URLs go through probe; Ready plays, Preparing
            // locks in on this stream (no fallback), Failed falls through.
            if (dispatch == ResolvedStreamDispatch.PLAY_IMMEDIATELY) {
                stageContinuationSelection(stream, resolved, origin = ContinuationSelectionOrigin.AUTOMATIC)
                _state.update {
                    it.copy(
                        resolvedStream = resolved,
                        isResolving = false,
                        showStreamPicker = false,
                        resolveError = null,
                        streamsError = null,
                        autoPlayFailed = false,
                        autoPlayMessage = if (attemptIndex > 0) {
                            "Switched to a more stable source"
                        } else {
                            buildAutoPlayMessage(stream)
                        },
                    )
                }
                return
            }
            when (val readiness = streamRepo.probeStreamReadiness(url)) {
                is com.torve.domain.repository.StreamReadiness.Ready -> {
                    stageContinuationSelection(
                        stream,
                        resolved,
                        playbackUrl = readiness.finalUrl,
                        origin = ContinuationSelectionOrigin.AUTOMATIC,
                    )
                    _state.update {
                        it.copy(
                            resolvedStream = resolved.copy(url = readiness.finalUrl),
                            isResolving = false,
                            showStreamPicker = false,
                            resolveError = null,
                            streamsError = null,
                            autoPlayFailed = false,
                            autoPlayMessage = if (attemptIndex > 0) {
                                "Switched to a more stable source"
                            } else {
                                buildAutoPlayMessage(stream)
                            },
                        )
                    }
                }
                com.torve.domain.repository.StreamReadiness.Preparing -> {
                    _state.update { it.copy(autoPlayMessage = null) }
                    startPreparingLoop(
                        stream,
                        url,
                        resolved,
                        origin = ContinuationSelectionOrigin.AUTOMATIC,
                    )
                }
                is com.torve.domain.repository.StreamReadiness.Failed -> {
                    streamRepo.reportPlaybackOutcome(stream, provider, success = false)
                    _state.update {
                        it.copy(
                            autoPlayMessage = "Stream failed, trying next...",
                            fallbackAttempt = attemptIndex + 1,
                        )
                    }
                    autoResolveStream(streams, attemptIndex + 1, preferences)
                }
            }
        } catch (cancellationException: CancellationException) {
            throw cancellationException
        } catch (e: Exception) {
            com.torve.data.addon.StreamRuntimeTelemetry.recordFatalError(hostKey)
            streamRepo.reportPlaybackOutcome(stream, provider, success = false)
            // Auth failure: retrying with different streams won't help — surface
            // immediately so the user knows to reconnect their debrid account.
            if (e.shouldStopAutoResolveAndShowUser()) {
                _state.update {
                    it.copy(
                        isResolving = false,
                        autoPlayMessage = null,
                        showStreamPicker = true,
                        streamsError = streamResolveErrorMessage(e),
                    )
                }
                return
            }
            _state.update {
                it.copy(
                    autoPlayMessage = "Stream failed, trying next...",
                    fallbackAttempt = attemptIndex + 1,
                )
            }
            autoResolveStream(streams, attemptIndex + 1, preferences)
        }
    }

    private suspend fun autoResolveStreamProgressive(
        streams: List<ParsedStream>,
        attemptIndex: Int,
        preferences: StreamPreferences,
        failureBehavior: AutoResolveFailureBehavior = AutoResolveFailureBehavior.SHOW_PICKER,
        attemptedKeys: Set<String> = emptySet(),
    ): AutoResolveResult {
        val maxAttempts = min(preferences.maxFallbackAttempts, streams.size)
        if (attemptIndex >= maxAttempts) {
            if (failureBehavior == AutoResolveFailureBehavior.SHOW_PICKER) {
                _state.update {
                    it.copy(
                        autoPlayFailed = true,
                        autoPlayMessage = null,
                        isResolving = false,
                        showStreamPicker = true,
                        streamsError = if (_state.value.streams.isNotEmpty()) "Auto-play failed - pick a stream manually" else null,
                    )
                }
            } else {
                _state.update {
                    it.copy(
                        autoPlayMessage = null,
                        isResolving = false,
                    )
                }
            }
            return AutoResolveResult(
                resolved = false,
                attemptedKeys = attemptedKeys,
            )
        }

        val stream = streams[attemptIndex]
        val currentAttemptedKeys = attemptedKeys + stream.presentationKey()
        val hostKey = com.torve.data.addon.StreamRuntimeTelemetry.keyForStream(stream)
        com.torve.data.addon.StreamRuntimeTelemetry.recordPlayAttempt(hostKey)
        val settings = settingsProvider?.invoke()
        val apiKey = settings?.getDebridApiKey() ?: ""
        // Nullable provider — addon-hosted streams resolve without a local key.
        val provider: DebridServiceType? = if (apiKey.isBlank()) null else settings?.getDebridProvider()

        _state.update {
            it.copy(
                isResolving = true,
                resolveError = null,
                autoPlayStream = stream,
                autoPlayMessage = resolvingStatusMessage(stream, provider),
                fallbackAttempt = attemptIndex,
            )
        }

        return try {
            val resolved = withTimeoutOrNull(90_000L) {
                streamRepo.resolveStream(stream, provider, apiKey)
            }
            if (resolved == null) {
                com.torve.data.addon.StreamRuntimeTelemetry.recordStartupTimeout(hostKey, 90_000L)
                streamRepo.reportPlaybackOutcome(stream, provider, success = false)
                _state.update {
                    it.copy(
                        autoPlayMessage = "Stream timed out, trying next...",
                        fallbackAttempt = attemptIndex + 1,
                    )
                }
                return autoResolveStreamProgressive(
                    streams = streams,
                    attemptIndex = attemptIndex + 1,
                    preferences = preferences,
                    failureBehavior = failureBehavior,
                    attemptedKeys = currentAttemptedKeys,
                )
            }
            val url = resolved.url.orEmpty()
            val dispatch = DetailPlaybackStartupOrchestrator.classifyResolvedStream(
                url = url,
                addonHosted = stream.isAddonHostedUrl(),
            )
            if (dispatch == ResolvedStreamDispatch.REJECT_EMPTY) {
                com.torve.data.addon.StreamRuntimeTelemetry.recordFatalError(hostKey)
                streamRepo.reportPlaybackOutcome(stream, provider, success = false)
                _state.update {
                    it.copy(
                        autoPlayMessage = "Source returned no playable link, trying next...",
                        fallbackAttempt = attemptIndex + 1,
                    )
                }
                return autoResolveStreamProgressive(
                    streams = streams,
                    attemptIndex = attemptIndex + 1,
                    preferences = preferences,
                    failureBehavior = failureBehavior,
                    attemptedKeys = currentAttemptedKeys,
                )
            }
            if (dispatch == ResolvedStreamDispatch.PLAY_IMMEDIATELY) {
                stageContinuationSelection(stream, resolved, origin = ContinuationSelectionOrigin.AUTOMATIC)
                _state.update {
                    it.copy(
                        resolvedStream = resolved,
                        isResolving = false,
                        showStreamPicker = false,
                        resolveError = null,
                        streamsError = null,
                        autoPlayFailed = false,
                        autoPlayMessage = if (attemptIndex > 0) {
                            "Switched to a more stable source"
                        } else {
                            buildAutoPlayMessage(stream)
                        },
                    )
                }
                return AutoResolveResult(resolved = true, attemptedKeys = currentAttemptedKeys)
            }
            when (val readiness = streamRepo.probeStreamReadiness(url)) {
                is com.torve.domain.repository.StreamReadiness.Ready -> {
                    stageContinuationSelection(
                        stream,
                        resolved,
                        playbackUrl = readiness.finalUrl,
                        origin = ContinuationSelectionOrigin.AUTOMATIC,
                    )
                    _state.update {
                        it.copy(
                            resolvedStream = resolved.copy(url = readiness.finalUrl),
                            isResolving = false,
                            showStreamPicker = false,
                            resolveError = null,
                            streamsError = null,
                            autoPlayFailed = false,
                            autoPlayMessage = if (attemptIndex > 0) {
                                "Switched to a more stable source"
                            } else {
                                buildAutoPlayMessage(stream)
                            },
                        )
                    }
                    AutoResolveResult(resolved = true, attemptedKeys = currentAttemptedKeys)
                }
                com.torve.domain.repository.StreamReadiness.Preparing -> {
                    _state.update { it.copy(autoPlayMessage = null) }
                    startPreparingLoop(
                        stream,
                        url,
                        resolved,
                        origin = ContinuationSelectionOrigin.AUTOMATIC,
                    )
                    AutoResolveResult(resolved = false, attemptedKeys = currentAttemptedKeys)
                }
                is com.torve.domain.repository.StreamReadiness.Failed -> {
                    streamRepo.reportPlaybackOutcome(stream, provider, success = false)
                    _state.update {
                        it.copy(
                            autoPlayMessage = "Stream failed, trying next...",
                            fallbackAttempt = attemptIndex + 1,
                        )
                    }
                    autoResolveStreamProgressive(
                        streams = streams,
                        attemptIndex = attemptIndex + 1,
                        preferences = preferences,
                        failureBehavior = failureBehavior,
                        attemptedKeys = currentAttemptedKeys,
                    )
                }
            }
        } catch (cancellationException: CancellationException) {
            throw cancellationException
        } catch (e: Exception) {
            com.torve.data.addon.StreamRuntimeTelemetry.recordFatalError(hostKey)
            streamRepo.reportPlaybackOutcome(stream, provider, success = false)
            if (e.shouldStopAutoResolveAndShowUser()) {
                _state.update {
                    it.copy(
                        autoPlayMessage = null,
                        isResolving = false,
                        showStreamPicker = true,
                        streamsError = streamResolveErrorMessage(e),
                    )
                }
                return AutoResolveResult(
                    resolved = false,
                    attemptedKeys = currentAttemptedKeys,
                )
            }
            _state.update {
                it.copy(
                    autoPlayMessage = "Stream failed, trying next...",
                    fallbackAttempt = attemptIndex + 1,
                )
            }
            autoResolveStreamProgressive(
                streams = streams,
                attemptIndex = attemptIndex + 1,
                preferences = preferences,
                failureBehavior = failureBehavior,
                attemptedKeys = currentAttemptedKeys,
            )
        }
    }

    private fun buildAutoPlayMessage(stream: ParsedStream): String {
        val parts = mutableListOf<String>()
        parts.add(stream.quality)
        if (!stream.codec.isNullOrBlank()) parts.add(stream.codec)
        if (stream.hdr != null) parts.add(stream.hdr)
        if (stream.size != null) parts.add(stream.size)
        val preset = settingsProvider?.invoke()?.buildStreamPreferences()?.let(com.torve.domain.model.PlaybackPreset::recognize)
        if (stream.isCached) parts.add("cached")
        if (stream.recentSuccessCount > 0) parts.add("played successfully before")
        return "${preset?.label ?: "Selected source"}: ${parts.joinToString(" · ")}"
    }

    private fun Exception.shouldStopAutoResolveAndShowUser(): Boolean {
        val message = this.message.orEmpty()
        return (this is StreamHandoffApiException && errorCode in STREAM_HANDOFF_BLOCKING_ERROR_CODES) ||
            this is DebridMissingException ||
            this is DebridNeedsReconnectException ||
            this is DebridServiceUnavailableException ||
            message.contains("Session expired", ignoreCase = true) ||
            message.contains("reconnect", ignoreCase = true) ||
            message.contains("infringing_file", ignoreCase = true)
    }

    private fun resolvingStatusMessage(stream: ParsedStream, provider: DebridServiceType?): String {
        return when {
            stream.configuredNzb != null -> "Preparing Usenet video..."
            stream.accelerationProvenanceKind == com.torve.domain.model.CandidateProvenanceKind.USENET_NZBDAV ->
                "Preparing Usenet stream..."
            stream.isAddonHostedUrl() -> "Checking cloud stream readiness..."
            provider == DebridServiceType.REAL_DEBRID -> "Resolving with Real-Debrid..."
            provider != null -> "Resolving with ${provider.label}..."
            stream.infoHash != null -> "Configure a playback provider in your extension to resolve this torrent stream."
            else -> "Resolving stream..."
        }
    }

    private fun streamResolveErrorKey(error: Exception): String {
        if (error is com.torve.data.usenet.NewsPlaybackException) return error.reason
        if (error is StreamHandoffApiException) {
            return when (error.errorCode) {
                "device_required", "device_not_registered" ->
                    com.torve.presentation.error.UserFacingError.DEVICE_REQUIRED.messageKey
                "device_not_authorized" ->
                    com.torve.presentation.error.UserFacingError.DEVICE_NOT_AUTHORIZED.messageKey
                "premium_required" ->
                    com.torve.presentation.error.UserFacingError.PREMIUM_REQUIRED.messageKey
                "rate_limited" ->
                    com.torve.presentation.error.UserFacingError.RATE_LIMITED.messageKey
                "stream_expired", "invalid_handoff" ->
                    com.torve.presentation.error.UserFacingError.PLAYBACK_LINK_EXPIRED.messageKey
                "stream_reference_required",
                "stream_reference_not_found",
                -> com.torve.presentation.error.UserFacingError.STREAM_REFERENCE_UNAVAILABLE.messageKey
                "stream_handoff_unavailable",
                -> com.torve.presentation.error.UserFacingError.STREAM_RESOLVE_FAILED.messageKey
                else -> com.torve.presentation.error.UserFacingError.STREAM_RESOLVE_FAILED.messageKey
            }
        }
        val message = error.message.orEmpty()
        return when {
            error is DebridMissingException ->
                com.torve.presentation.error.UserFacingError.STREAM_REAL_DEBRID_MISSING.messageKey
            error is DebridNeedsReconnectException ->
                com.torve.presentation.error.UserFacingError.STREAM_REAL_DEBRID_RECONNECT.messageKey
            error is DebridSourceBlockedException ->
                com.torve.presentation.error.UserFacingError.STREAM_REAL_DEBRID_SOURCE_BLOCKED.messageKey
            error is DebridNoCachedStreamException ->
                com.torve.presentation.error.UserFacingError.STREAM_NO_CACHED_SOURCE.messageKey
            error is DebridServiceUnavailableException ->
                com.torve.presentation.error.UserFacingError.INTEGRATION_SERVICE_UNAVAILABLE.messageKey
            message.contains("token refresh failed", ignoreCase = true) ||
                message.contains("refresh failed", ignoreCase = true) ->
                com.torve.presentation.error.UserFacingError.STREAM_REAL_DEBRID_REFRESH_FAILED.messageKey
            message.contains("401", ignoreCase = true) ||
                message.contains("403", ignoreCase = true) ||
                message.contains("invalid api key", ignoreCase = true) ->
                com.torve.presentation.error.UserFacingError.STREAM_REAL_DEBRID_RECONNECT.messageKey
            message.contains("Session expired", ignoreCase = true) ||
                message.contains("re-authenticate", ignoreCase = true) ||
                message.contains("reconnect", ignoreCase = true) ->
                com.torve.presentation.error.UserFacingError.STREAM_REAL_DEBRID_RECONNECT.messageKey
            message.contains("not cached", ignoreCase = true) ||
                message.contains("isn't cached", ignoreCase = true) ||
                message.contains("none produced a playable URL", ignoreCase = true) ->
                com.torve.presentation.error.UserFacingError.STREAM_NO_CACHED_SOURCE.messageKey
            message.contains("blocked this source", ignoreCase = true) ||
                message.contains("infringing_file", ignoreCase = true) ->
                com.torve.presentation.error.UserFacingError.STREAM_REAL_DEBRID_SOURCE_BLOCKED.messageKey
            else -> com.torve.presentation.error.UserFacingError.STREAM_RESOLVE_FAILED.messageKey
        }
    }

    private fun streamResolveErrorMessage(error: Exception): String {
        return when (streamResolveErrorKey(error)) {
            com.torve.presentation.error.UserFacingError.STREAM_REAL_DEBRID_MISSING.messageKey ->
                "Configure a playback provider in your extension to use this stream."
            com.torve.presentation.error.UserFacingError.STREAM_REAL_DEBRID_RECONNECT.messageKey ->
                "Real-Debrid needs reconnecting. Open Extensions and update the provider configuration."
            com.torve.presentation.error.UserFacingError.STREAM_REAL_DEBRID_SOURCE_BLOCKED.messageKey ->
                "Real-Debrid blocked this source. Try another source."
            com.torve.presentation.error.UserFacingError.STREAM_NO_CACHED_SOURCE.messageKey ->
                "No cached stream is available for this title."
            com.torve.presentation.error.UserFacingError.DEVICE_REQUIRED.messageKey ->
                "This device needs to be set up before playback."
            com.torve.presentation.error.UserFacingError.DEVICE_NOT_AUTHORIZED.messageKey ->
                "This device is not authorized for playback. Manage your devices in account settings."
            com.torve.presentation.error.UserFacingError.PREMIUM_REQUIRED.messageKey ->
                "This feature is available to everyone."
            com.torve.presentation.error.UserFacingError.RATE_LIMITED.messageKey ->
                "Too many requests. Please wait and try again."
            com.torve.presentation.error.UserFacingError.PLAYBACK_LINK_EXPIRED.messageKey ->
                "Playback link expired. Try playing this source again."
            com.torve.presentation.error.UserFacingError.STREAM_REFERENCE_UNAVAILABLE.messageKey ->
                "This source is no longer available. Refresh sources or try another one."
            else -> "Could not resolve this stream."
        }
    }

    fun resolveStream(stream: ParsedStream, provider: DebridServiceType?, apiKey: String) {
        streamFetchJob?.cancel()
        streamFetchJob = scope.launch {
            cancelPreparingLoop()
            _state.update {
                it.copy(
                    isResolving = true,
                    resolveError = null,
                    resolvedStream = null,
                    streamsError = null,
                    autoPlayMessage = resolvingStatusMessage(stream, provider),
                    preparing = null,
                )
            }
            println("TORVE_RESOLVE: Starting resolve hasHash=${stream.infoHash != null} hasUrl=${stream.directUrl != null}")
            try {
                // A selected NZB may need a fresh cloud download before a video is ready.
                val timeoutMs = if (stream.configuredNzb != null) 330_000L else 90_000L
                val resolved = withTimeoutOrNull(timeoutMs) {
                    streamRepo.resolveStream(stream, provider, apiKey)
                }
                if (resolved == null) {
                    println("TORVE_RESOLVE: Timed out after ${timeoutMs / 1000}s")
                    streamRepo.reportPlaybackOutcome(stream, provider, success = false)
                    _state.update {
                        it.copy(
                            isResolving = false,
                            autoPlayMessage = null,
                            resolveError = com.torve.presentation.error.UserFacingError.STREAM_RESOLVE_TIMEOUT.messageKey,
                        )
                    }
                    return@launch
                }
                dispatchResolved(stream, provider, resolved)
            } catch (cancellationException: CancellationException) {
                throw cancellationException
            } catch (e: Exception) {
                println("TORVE_RESOLVE: Exception ${e::class.simpleName}")
                streamRepo.reportPlaybackOutcome(stream, provider, success = false)
                if (e is DebridSourceBlockedException || e is DebridNoCachedStreamException) {
                    removeFailedStreamCandidate(stream)
                }
                _state.update {
                    it.copy(
                        isResolving = false,
                        autoPlayMessage = null,
                        resolveError = streamResolveErrorKey(e),
                    )
                }
            }
        }
    }

    private fun stageContinuationSelection(
        stream: ParsedStream,
        resolved: com.torve.domain.model.ResolvedStream,
        playbackUrl: String = resolved.url,
        origin: ContinuationSelectionOrigin,
    ) {
        sourceTrackInspector?.associate(stream, playbackUrl)
        SourceContinuationSessionStore.session.stageResolvedSource(
            stream = stream,
            playbackUrl = playbackUrl,
            alternatePlaybackUrls = listOfNotNull(
                resolved.url,
                resolved.transcodeUrls?.mp4,
                resolved.transcodeUrls?.hls,
                resolved.transcodeUrls?.webm,
            ),
            resolvedFileName = resolved.fileName,
            resolvedFileSize = resolved.fileSize,
            origin = origin,
        )
    }

    /**
     * Route a freshly-resolved stream based on whether it needs a readiness
     * probe. Addon-hosted URLs (Panda's `/u/<token>/…`) go through the
     * probe; torrent/debrid URLs launch the player immediately — they're
     * already playable the moment the debrid client hands them back.
     *
     * Must NEVER set [DetailUiState.resolvedStream] before the probe says
     * Ready. That's the invariant that keeps ExoPlayer from ever seeing
     * Panda's 504 nzb_not_ready response.
     */
    private suspend fun dispatchResolved(
        stream: ParsedStream,
        provider: DebridServiceType?,
        resolved: com.torve.domain.model.ResolvedStream,
        readyMessage: String? = null,
        origin: ContinuationSelectionOrigin = ContinuationSelectionOrigin.MANUAL,
    ) {
        val url = resolved.url.orEmpty()
        val dispatch = DetailPlaybackStartupOrchestrator.classifyResolvedStream(
            url = url,
            addonHosted = stream.isAddonHostedUrl(),
        )
        if (dispatch == ResolvedStreamDispatch.REJECT_EMPTY) {
            streamRepo.reportPlaybackOutcome(stream, provider, success = false)
            _state.update {
                it.copy(
                    isResolving = false,
                    autoPlayMessage = null,
                    showStreamPicker = true,
                    resolveError = com.torve.presentation.error.UserFacingError.STREAM_RESOLVE_FAILED.messageKey,
                )
            }
            return
        }
        if (dispatch == ResolvedStreamDispatch.PLAY_IMMEDIATELY) {
            stageContinuationSelection(stream, resolved, origin = origin)
            _state.update {
                it.copy(
                    resolvedStream = resolved,
                    isResolving = false,
                    autoPlayMessage = readyMessage,
                    showStreamPicker = false,
                    preparing = null,
                    resolveError = null,
                    streamsError = null,
                    autoPlayFailed = false,
                )
            }
            return
        }
        when (val readiness = streamRepo.probeStreamReadiness(url)) {
            is com.torve.domain.repository.StreamReadiness.Ready -> {
                stageContinuationSelection(stream, resolved, readiness.finalUrl, origin)
                _state.update {
                    it.copy(
                            resolvedStream = resolved.copy(url = readiness.finalUrl),
                            isResolving = false,
                            autoPlayMessage = readyMessage,
                        showStreamPicker = false,
                        preparing = null,
                        resolveError = null,
                        streamsError = null,
                        autoPlayFailed = false,
                    )
                }
            }
            com.torve.domain.repository.StreamReadiness.Preparing -> {
                _state.update { it.copy(isResolving = false, autoPlayMessage = null) }
                startPreparingLoop(stream, url, resolved, readyMessage, origin)
            }
            is com.torve.domain.repository.StreamReadiness.Failed -> {
                streamRepo.reportPlaybackOutcome(stream, provider, success = false)
                _state.update {
                    it.copy(
                        isResolving = false,
                        autoPlayMessage = null,
                        resolveError = readiness.reason,
                    )
                }
            }
        }
    }

    /**
     * Coroutine that re-probes the same stream URL every 15s until it's
     * ready, fails, or the 5-minute budget is exhausted. Stored as a Job
     * so [cancelPreparingLoop] can interrupt it mid-delay — which is the
     * mechanism behind the overlay's Cancel button and any re-entry
     * (e.g. the user picks a different stream while the loop is running).
     */
    private var preparingJob: Job? = null

    private fun startPreparingLoop(
        stream: ParsedStream,
        url: String,
        resolved: com.torve.domain.model.ResolvedStream,
        readyMessage: String? = null,
        origin: ContinuationSelectionOrigin = ContinuationSelectionOrigin.MANUAL,
    ) {
        preparingJob?.cancel()
        val startedAt = Clock.System.now().toEpochMilliseconds()
        // Best-effort display name. ResolvedStream.service carries the
        // DebridServiceType enum when unrestrict ran, but for Panda addon-
        // hosted URLs it's null — fall back to the stream's source label
        // (Panda writes the indexer name there) or a generic string. The
        // body copy reads fine either way.
        val serviceName = resolved.service?.label?.takeIf { it.isNotBlank() }
            ?: stream.source?.takeIf { it.isNotBlank() }
            ?: "Your cloud service"
        _state.update {
            it.copy(
                preparing = PreparingStreamState(
                    title = stream.title,
                    startedAt = startedAt,
                    attempt = 1,
                    serviceName = serviceName,
                    canCancel = true,
                ),
                isResolving = false,
                resolveError = null,
                autoPlayMessage = null,
                // Close the source picker so the user doesn't accidentally
                // pick a different stream while the current one is warming
                // up. The preparing overlay is the full-screen surface now.
                showStreamPicker = false,
            )
        }
        preparingJob = scope.launch {
            // The budget includes resolver requests, which can themselves take
            // minutes while a user's cloud service prepares its existing job.
            val terminal = withTimeoutOrNull(PREPARING_PROBE_INTERVAL_MS * PREPARING_MAX_ATTEMPTS) {
                repeat(PREPARING_MAX_ATTEMPTS) { attemptIdx ->
                    delay(PREPARING_PROBE_INTERVAL_MS)
                    val result = try {
                        streamRepo.probeStreamReadiness(url)
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (e: Exception) {
                        com.torve.domain.repository.StreamReadiness.Failed(
                            com.torve.presentation.error.UserFacingError.STREAM_RESOLVE_FAILED.messageKey,
                        )
                    }
                    if (result != com.torve.domain.repository.StreamReadiness.Preparing) {
                        return@withTimeoutOrNull result
                    }
                    _state.update { s ->
                        val current = s.preparing ?: return@update s
                        s.copy(preparing = current.copy(attempt = attemptIdx + 2))
                    }
                }
                null
            }
            when (terminal) {
                is com.torve.domain.repository.StreamReadiness.Ready -> {
                    stageContinuationSelection(stream, resolved, terminal.finalUrl, origin)
                    _state.update {
                        it.copy(
                            preparing = null,
                            isResolving = false,
                            resolvedStream = resolved.copy(url = terminal.finalUrl),
                            showStreamPicker = false,
                            autoPlayMessage = readyMessage,
                            resolveError = null,
                        )
                    }
                }
                is com.torve.domain.repository.StreamReadiness.Failed ->
                    _state.update { it.withPreparingFailure(terminal.reason) }
                else -> _state.update { it.withPreparingFailure("error_stream_preparing_timeout") }
            }
        }
    }

    /** Overlay Cancel / back navigation entry point. Safe to call when idle. */
    fun cancelPreparing() {
        cancelPreparingLoop()
        _state.update { state ->
            state.copy(
                preparing = null,
                isResolving = false,
                autoPlayMessage = null,
                showStreamPicker = state.showStreamPicker || state.streams.isNotEmpty(),
            )
        }
    }

    /** Cancel an active lookup without navigating away from the detail page. */
    fun cancelSourceLookup() {
        streamFetchJob?.cancel()
        streamFetchJob = null
        cancelPreparingLoop()
        cancelUsenetResolveAndPoll()
        _state.update { it.withSourceLookupCancelled() }
    }

    private fun cancelPreparingLoop() {
        preparingJob?.cancel()
        preparingJob = null
    }

    /**
     * Called by the player layer when a codec error occurs at runtime.
     * Silently falls back to the next best stream — never shows errors to the user.
     * Returns a non-null string if a fallback was found (player should switch).
     */
    fun onCodecError(failedStream: ParsedStream): String? {
        val streams = _state.value.streams
        if (streams.isEmpty()) return null

        val preferences = settingsProvider?.invoke()?.buildStreamPreferences() ?: StreamPreferences()
        val fallback = streamSelector.selectFallbackAfterCodecError(
            failedStream = failedStream,
            allStreams = streams,
            preferences = preferences,
            deviceCaps = deviceCodecCaps,
        ) ?: return null

        val settings = settingsProvider?.invoke()
        val apiKey = settings?.getDebridApiKey() ?: ""
        // Nullable provider — addon-hosted streams resolve without a local key.
        val provider: DebridServiceType? = if (apiKey.isBlank()) null else settings?.getDebridProvider()
        val hostKey = com.torve.data.addon.StreamRuntimeTelemetry.keyForStream(fallback)
        com.torve.data.addon.StreamRuntimeTelemetry.recordPlayAttempt(hostKey)

        scope.launch {
            _state.update {
                it.copy(
                    autoPlayStream = fallback,
                    isResolving = true,
                )
            }
            try {
                val resolved = withTimeoutOrNull(30_000L) {
                    streamRepo.resolveStream(fallback, provider, apiKey)
                }
                if (resolved != null) {
                    dispatchResolved(
                        stream = fallback,
                        provider = provider,
                        resolved = resolved,
                        readyMessage = "Switched to a more stable source",
                        origin = ContinuationSelectionOrigin.RETRY,
                    )
                } else {
                    com.torve.data.addon.StreamRuntimeTelemetry.recordStartupTimeout(hostKey, 30_000L)
                    streamRepo.reportPlaybackOutcome(fallback, provider, success = false)
                    // Silently give up — show stream picker as last resort
                    _state.update {
                        it.copy(isResolving = false, showStreamPicker = true)
                    }
                }
            } catch (e: Exception) {
                com.torve.data.addon.StreamRuntimeTelemetry.recordFatalError(hostKey)
                streamRepo.reportPlaybackOutcome(fallback, provider, success = false)
                _state.update {
                    it.copy(
                        isResolving = false,
                        showStreamPicker = true,
                        resolveError = if (e.shouldStopAutoResolveAndShowUser()) {
                            streamResolveErrorKey(e)
                        } else {
                            it.resolveError
                        },
                    )
                }
            }
        }

        return "switching"
    }

    fun toggleStreamPicker() {
        _state.update { it.copy(showStreamPicker = !it.showStreamPicker) }
    }

    fun dismissStreamPicker() {
        _state.update { it.copy(showStreamPicker = false) }
        // If a Usenet row was mid-resolve (PREPARING / never reached
        // Ready) when the user dismissed, emit the abandon event. Play
        // already fires via consumeUsenetPlaybackIntent; no Ready →
        // no abandon.
        val active = activeUsenetCandidateId
        if (active != null) {
            val row = _state.value.usenetCandidates[active]
            if (row?.availabilityState != com.torve.data.usenet.model.UsenetAvailability.READY) {
                val contentId = currentUsenetContentIdOrNull()
                emitUsenetTelemetry(
                    event = UsenetTelemetryEvents.USER_ABANDONED_BEFORE_READY,
                    attributes = contentCandidateAttrs(contentId, active) + mapOf(
                        UsenetTelemetryKeys.ABANDON_STATE to
                            UsenetTelemetryState.from(row?.availabilityState).name,
                    ),
                )
            }
        }
        // Sheet dismiss is an unambiguous "done" — stop any active
        // Usenet poll and cancel the resolve chain. Active selection is
        // cleared so a stale poll tick can't re-enter the VM via the
        // sidecar update path.
        cancelUsenetResolveAndPoll()
    }

    fun clearResolvedStream() {
        _state.update { it.copy(resolvedStream = null, autoPlayMessage = null) }
    }

    fun showManualPicker() {
        _state.update {
            it.copy(
                autoPlayFailed = false,
                autoPlayMessage = null,
                showStreamPicker = true,
            )
        }
    }

    fun markWatched() {
        val item = _state.value.mediaItem ?: return
        scope.launch {
            if (item.type == MediaType.MOVIE) movieMarkedManually = true
            _state.update { it.copy(isMarkedWatched = true) }
            val now = Clock.System.now().toEpochMilliseconds()
            recordManualWatchedSession(
                item = item,
                eventAt = now,
                title = item.title,
                runtimeMinutes = item.runtime,
            )
            val tmdbId = item.tmdbId ?: return@launch
            val localProgressPersisted = saveWholeItemWatchedProgress(item)
            if (item.type == MediaType.MOVIE && localProgressPersisted) {
                return@launch
            }
            // Trakt
            try {
                val ids = TraktIds(tmdb = tmdbId)
                if (item.type == MediaType.MOVIE) {
                    traktApi.addToHistory(TraktHistoryBody(movies = listOf(TraktHistoryMovie(ids))))
                } else {
                    traktApi.addToHistory(TraktHistoryBody(shows = listOf(TraktHistoryShow(ids))))
                }
            } catch (_: Exception) {
                traktSyncRepo.enqueueHistoryAdd(tmdbId, item.type, item.imdbId)
            }
            // Simkl
            runCatching {
                val token = integrationSecretStore.get(IntegrationSecretKey.SIMKL_ACCESS_TOKEN)
                if (!token.isNullOrBlank()) {
                    val simklIds = SimklIds(tmdb = tmdbId, imdb = item.imdbId)
                    val body = if (item.type == MediaType.MOVIE) {
                        SimklSyncBody(movies = listOf(SimklSyncItem(simklIds)))
                    } else {
                        SimklSyncBody(shows = listOf(SimklSyncItem(simklIds)))
                    }
                    simklClient.addToHistory(token, body)
                }
            }
        }
    }

    fun markUnwatched() {
        val item = _state.value.mediaItem ?: return
        scope.launch {
            if (item.type == MediaType.MOVIE) movieMarkedManually = false
            _state.update { it.copy(isMarkedWatched = false) }
            clearWholeItemWatchedState(item)
            val tmdbId = item.tmdbId ?: return@launch
            // Trakt
            try {
                val ids = TraktIds(tmdb = tmdbId)
                if (item.type == MediaType.MOVIE) {
                    traktApi.removeFromHistory(TraktRemoveHistoryBody(movies = listOf(TraktHistoryMovie(ids))))
                } else {
                    traktApi.removeFromHistory(TraktRemoveHistoryBody(shows = listOf(TraktHistoryShow(ids))))
                }
            } catch (_: Exception) {
                traktSyncRepo.enqueueHistoryRemove(tmdbId, item.type, item.imdbId)
            }
            runCatching {
                integrationSecretStore.get(IntegrationSecretKey.SIMKL_ACCESS_TOKEN)?.takeIf { it.isNotBlank() }?.let { token ->
                    val value = SimklSyncItem(SimklIds(tmdb = tmdbId, imdb = item.imdbId))
                    simklClient.removeFromHistory(token, if (item.type == MediaType.MOVIE)
                        SimklSyncBody(movies = listOf(value)) else SimklSyncBody(shows = listOf(value)))
                }
            }.onFailure { if (it is CancellationException) throw it }
        }
    }

    fun playOnKodi(host: KodiHost, url: String) {
        scope.launch {
            _state.update { it.copy(kodiSendResult = null) }
            val success = kodiClient.playUrl(host, url)
            _state.update {
                it.copy(kodiSendResult = if (success) "Sent to ${host.name}" else "Failed to send to ${host.name}")
            }
        }
    }

    fun setUserRating(rating: Int?) {
        val item = _state.value.mediaItem ?: return
        val tmdbId = item.tmdbId ?: return
        scope.launch {
            _state.update { it.copy(userRating = rating?.coerceIn(1, 10)) }
            traktSyncRepo.setUserRating(
                tmdbId = tmdbId,
                mediaType = item.type,
                imdbId = item.imdbId,
                rating = rating,
            )
        }
    }

    fun markSeasonWatched(seasonNumber: Int) {
        val item = _state.value.mediaItem ?: return
        val season = _state.value.seasonDetail?.takeIf { it.seasonNumber == seasonNumber }
            ?: item.seasons.find { it.seasonNumber == seasonNumber } ?: return
        val numbers = if (season.episodes.isNotEmpty()) season.episodes.map { it.episodeNumber }.distinct()
            else (1..season.episodeCount).toList()
        updateEpisodeHistory(item) {
            for (number in numbers) {
                saveEpisodeWatched(item, seasonNumber, number, season.episodes.find { it.episodeNumber == number })
            }
            if (_state.value.mediaItem?.id == item.id) {
                _state.update { it.copy(watchedEpisodes = it.watchedEpisodes + numbers.map { episodeKey(seasonNumber, it) }) }
                resolveNextEpisode(preserveSelectedSeason = true)
            }
        }
    }

    fun markSeasonUnwatched(seasonNumber: Int) {
        val item = _state.value.mediaItem ?: return
        updateEpisodeHistory(item) {
            // Include imported or no-longer-listed episodes as well as the visible season.
            val season = _state.value.seasonDetail?.takeIf { it.seasonNumber == seasonNumber }
                ?: item.seasons.find { it.seasonNumber == seasonNumber }
            val numbers = buildSet {
                if (season != null) {
                    if (season.episodes.isNotEmpty()) addAll(season.episodes.map { it.episodeNumber })
                    else addAll(1..season.episodeCount)
                }
                addAll(watchHistoryRepo.getForMedia(item.id).filter { it.seasonNumber == seasonNumber }
                    .mapNotNull { it.episodeNumber })
                watchProgressRepo.getProgress(item.id)?.takeIf { it.seasonNumber == seasonNumber }
                    ?.episodeNumber?.let { add(it) }
            }
            for (number in numbers) clearEpisodeWatchedState(item, seasonNumber, number)
            if (_state.value.mediaItem?.id == item.id) resolveNextEpisode(preserveSelectedSeason = true)
            runCatching { traktSyncRepo.flushPendingWrites() }.onFailure { if (it is CancellationException) throw it }
        }
    }

    private fun updateEpisodeHistory(item: MediaItem, action: suspend () -> Unit) {
        if (item.type != MediaType.SERIES || _state.value.isUpdatingEpisodeHistory) return
        _state.update { it.copy(isUpdatingEpisodeHistory = true, episodeHistoryError = null) }
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (_state.value.mediaItem?.id == item.id) {
                    _state.update { it.copy(episodeHistoryError = "Couldn’t update watch status. Try again.") }
                    // Reconcile a partially completed season before accepting another tap.
                    runCatching {
                        val watched = watchHistoryRepo.getForMedia(item.id).filter { it.countsAsWatchedEpisode() }
                            .map { episodeKey(it.seasonNumber!!, it.episodeNumber!!) }.toSet()
                        val progress = watchProgressRepo.getProgress(item.id)
                        if (_state.value.mediaItem?.id == item.id) {
                            _state.update { it.copy(watchedEpisodes = watched, watchProgress = progress) }
                            resolveNextEpisode(preserveSelectedSeason = true)
                        }
                    }.onFailure { if (it is CancellationException) throw it }
                }
            } finally {
                if (_state.value.mediaItem?.id == item.id) _state.update { it.copy(isUpdatingEpisodeHistory = false) }
            }
        }
    }

    private suspend fun saveEpisodeWatched(item: MediaItem, season: Int, number: Int, episode: Episode?) {
        val now = Clock.System.now().toEpochMilliseconds()
        val title = episode?.name ?: "Episode $number"
        watchHistoryRepo.record(WatchHistoryEntry(
            id = "${item.id}_${episodeKey(season, number)}", mediaId = item.id,
            mediaType = MediaType.SERIES.name, title = title,
            posterUrl = item.posterUrl, backdropUrl = item.backdropUrl, watchedAt = now,
            durationWatchedMs = 0, seasonNumber = season, episodeNumber = number, showTitle = item.title,
        ))
        recordManualWatchedSession(item, now, season, number, title, episode?.runtime)
        val progress = watchProgressRepo.getProgress(item.id)
        if (_state.value.mediaItem?.id == item.id) _state.update { it.copy(watchProgress = progress) }
    }

    private suspend fun saveWholeItemWatchedProgress(item: com.torve.domain.model.MediaItem): Boolean {
        return try {
            watchProgressRepo.markWatchedManually(
                WatchProgress(
                    mediaId = item.id,
                    mediaType = item.type,
                    title = item.title,
                    posterUrl = item.posterUrl,
                    backdropUrl = item.backdropUrl,
                    positionMs = (MARKED_WATCHED_DURATION_MS * MARKED_WATCHED_PROGRESS_RATIO).toLong(),
                    durationMs = MARKED_WATCHED_DURATION_MS,
                    showTitle = if (item.type == MediaType.SERIES) item.title else null,
                ),
            )
            true
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun recordManualWatchedSession(
        item: MediaItem,
        eventAt: Long,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
        title: String,
        runtimeMinutes: Int?,
    ) {
        watchSessionRecorder?.recordManualCompleted(
            identity = WatchSessionMediaIdentity(
                mediaId = item.id,
                mediaType = item.type,
                title = title,
                showId = if (item.type == MediaType.SERIES) item.id else null,
                showTitle = if (item.type == MediaType.SERIES) item.title else null,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                posterUrl = item.posterUrl,
                backdropUrl = item.backdropUrl,
                tmdbId = item.tmdbId,
                imdbId = item.imdbId,
            ),
            eventAt = eventAt,
            runtimeMs = runtimeMinutes?.takeIf { it > 0 }?.toLong()?.times(60_000L),
        )
    }

    private suspend fun clearWholeItemWatchedState(item: com.torve.domain.model.MediaItem) {
        try {
            watchProgressRepo.deleteProgress(item.id)
            watchHistoryRepo.getForMedia(item.id)
                .filter { it.seasonNumber == null && it.episodeNumber == null }
                .forEach { watchHistoryRepo.delete(it.id) }
        } catch (_: Exception) {
        }
    }

    /**
     * Toggle watched state for a single episode.
     * Unwatching clears completed progress for that episode and retains partial resumes.
     */
    fun toggleEpisodeWatched(seasonNumber: Int, episodeNumber: Int) {
        val key = episodeKey(seasonNumber, episodeNumber)
        if (key in _state.value.watchedEpisodes) {
            unmarkEpisodeWatched(seasonNumber, episodeNumber)
        } else {
            markEpisodeWatched(seasonNumber, episodeNumber)
        }
    }

    private fun markEpisodeWatched(seasonNumber: Int, episodeNumber: Int) {
        val item = _state.value.mediaItem ?: return
        val episode = _state.value.seasonDetail?.takeIf { it.seasonNumber == seasonNumber }
            ?.episodes?.find { it.episodeNumber == episodeNumber }
        updateEpisodeHistory(item) {
            saveEpisodeWatched(item, seasonNumber, episodeNumber, episode)
            if (_state.value.mediaItem?.id == item.id) {
                _state.update { it.copy(watchedEpisodes = it.watchedEpisodes + episodeKey(seasonNumber, episodeNumber)) }
                resolveNextEpisode(preserveSelectedSeason = true)
            }
        }
    }

    private fun unmarkEpisodeWatched(seasonNumber: Int, episodeNumber: Int) {
        val item = _state.value.mediaItem ?: return
        updateEpisodeHistory(item) {
            clearEpisodeWatchedState(item, seasonNumber, episodeNumber)
            if (_state.value.mediaItem?.id == item.id) resolveNextEpisode(preserveSelectedSeason = true)
            runCatching { traktSyncRepo.flushPendingWrites() }.onFailure { if (it is CancellationException) throw it }
        }
    }

    private suspend fun clearEpisodeWatchedState(item: MediaItem, season: Int, episode: Int) {
        // Queue the removal before clearing local and imported history representations.
        item.tmdbId?.let { tmdbId ->
            traktSyncRepo.enqueueEpisodeHistoryRemove(tmdbId = tmdbId, imdbId = item.imdbId,
                season = season, episode = episode)
        }
        watchHistoryRepo.deleteEpisode(item.id, season, episode)
        val progress = watchProgressRepo.getProgress(item.id)
        val clearProgress = shouldClearEpisodeProgressOnUnwatch(progress, season, episode)
        if (clearProgress) watchProgressRepo.deleteProgress(item.id)
        val recovered = if (progress == null || clearProgress) {
            watchSessionRecorder?.getUnfinishedEpisodeBookmark(item.id, season, episode)
        } else null
        if (recovered != null) watchProgressRepo.saveProgress(recovered)
        if (_state.value.mediaItem?.id == item.id) {
            _state.update { it.copy(watchedEpisodes = it.watchedEpisodes - episodeKey(season, episode),
                watchProgress = recovered ?: progress.takeUnless { clearProgress }) }
        }
    }

    /**
     * Refresh watch state from repositories (media-scoped, not full-table).
     * Call after returning from player, after toggling watched, or after sync.
     */
    fun refreshWatchState(preserveSelectedSeason: Boolean = false) {
        val item = _state.value.mediaItem ?: return
        val stillCurrent = progressGuard(item)
        scope.launch {
            try {
                // Refresh watched episodes (media-scoped)
                val history = watchHistoryRepo.getForMedia(item.id)
                val watched = history
                    .filter { it.countsAsWatchedEpisode() }
                    .map { episodeKey(it.seasonNumber!!, it.episodeNumber!!) }
                    .toSet()
                if (!stillCurrent()) return@launch
                val beforeRead = _state.value.watchProgress
                val progress = watchProgressRepo.getProgress(item.id)?.takeIf { it.mediaType == item.type }
                if (!stillCurrent()) return@launch
                _state.update {
                    val latest = if (it.watchProgress == beforeRead) progress else it.watchProgress
                    it.copy(watchedEpisodes = watched, watchProgress = latest,
                        isMarkedWatched = if (item.type == MediaType.MOVIE) movieWatched(latest) else it.isMarkedWatched)
                }
                resolveNextEpisode(preserveSelectedSeason = preserveSelectedSeason)
            } catch (_: Exception) { }
        }
    }

    /** Quiet, series-scoped cloud refresh; callers control its visible lifetime. */
    suspend fun refreshSeriesWatchState() {
        val item = _state.value.mediaItem ?: return
        if (item.type != MediaType.SERIES) return
        val stillCurrent = progressGuard(item)
        try {
            watchHistoryRepo.refreshSeries(item)
            if (stillCurrent()) refreshWatchState(preserveSelectedSeason = true)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // Keep the cached watched set available while offline or unauthorized.
            val status = when (e) {
                is com.torve.data.trakt.TraktServerException -> e.status
                is com.torve.data.trakt.TraktUnknownException -> e.status
                is com.torve.data.trakt.TraktRateLimitedException -> e.status
                is com.torve.data.trakt.api.TraktAuthorizationRequiredException -> 401
                else -> 0
            }
            println("EpisodeWatchSync result=failed kind=${e::class.simpleName} status=$status cause=${e.cause?.let { it::class.simpleName } ?: "none"}")
        }
    }

    fun loadWatchedEpisodes(preserveSelectedSeason: Boolean = false) {
        val item = _state.value.mediaItem ?: return
        watchedEpisodesJob?.cancel()
        watchedEpisodesJob = scope.launch {
            var initial = true
            try {
                watchHistoryRepo.observeForMedia(item.id).collectLatest { history ->
                    if (_state.value.mediaItem?.id != item.id) return@collectLatest
                    val watched = history
                        .filter { it.countsAsWatchedEpisode() }
                        .map { episodeKey(it.seasonNumber!!, it.episodeNumber!!) }
                        .toSet()
                    _state.update { it.copy(watchedEpisodes = watched) }
                    resolveNextEpisode(preserveSelectedSeason = preserveSelectedSeason || !initial)
                    if (initial) warmupLikelyPlaybackTarget(ContentWarmupTrigger.DETAIL_OPEN)
                    initial = false
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
            }
        }
        seriesWatchRefreshJob?.cancel()
        seriesWatchRefreshJob = scope.launch { refreshSeriesWatchState() }
    }

    private suspend fun buildStartupRequest(
        item: com.torve.domain.model.MediaItem,
        season: Int?,
        episode: Int?,
        preferences: StreamPreferences? = null,
        addons: List<com.torve.domain.model.InstalledAddon>? = null,
        debridAccounts: Map<DebridServiceType, String>? = null,
    ): SourceAccelerationRequest? {
        val imdbId = item.imdbId ?: return null
        val settings = settingsProvider?.invoke()
        val resolvedPreferences = preferences ?: settings?.buildStreamPreferences() ?: StreamPreferences()
        val resolvedAddons = addons ?: try {
            addonRepo.getInstalledAddons()
        } catch (_: Exception) {
            emptyList()
        }
        val resolvedDebridAccounts = debridAccounts ?: settings?.getDebridAccounts() ?: emptyMap()

        return SourceAccelerationRequest(
            mediaType = item.type,
            imdbId = imdbId,
            contentId = item.tmdbId?.let { "tmdb:$it" },
            title = item.title,
            seasonNumber = season,
            episodeNumber = episode,
            context = com.torve.domain.model.SourceAccelerationContext(
                addons = resolvedAddons,
                debridAccounts = resolvedDebridAccounts,
                preferences = resolvedPreferences,
                startupFetchPolicy = StreamFetchPolicy.PLAYBACK_STARTUP,
            ),
        )
    }
}
