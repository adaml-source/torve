package com.torve.android.tv.screens

import androidx.compose.runtime.Composable
import com.torve.presentation.watching.ContinueWatchingEntry
import com.torve.presentation.watching.WatchingEpisode
import com.torve.presentation.watching.forPresentation
import com.torve.presentation.watching.homeViewingQueue
import com.torve.presentation.watching.continueWatchingEntries
import com.torve.android.ui.home.asWatchingEpisodeOrNull
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import com.torve.android.R
import com.torve.android.tv.components.TvBrowseLayout
import com.torve.android.tv.components.TvCardStyle
import com.torve.android.tv.components.TvContentRail
import com.torve.android.tv.components.TvMediaContextMenuAction
import com.torve.android.tv.components.TvMediaRails
import com.torve.android.tv.components.TvRailsPresentationMode
import com.torve.android.tv.components.TvOnNowRail
import com.torve.android.tv.components.dedupeAcrossRails
import com.torve.android.tv.components.rememberTvFocusMemory
import com.torve.android.tv.focus.TvScreenFocusHandle
import com.torve.android.tv.isTvCatalogProgress
import com.torve.android.tv.TvWatchlistRail
import com.torve.android.tv.rememberTvWatchlistState
import com.torve.android.tv.toMediaItemOrNull
import com.torve.android.ui.home.ALL_STREAMING_SERVICES
import com.torve.domain.lanlibrary.NetworkMode
import com.torve.domain.model.CatalogShelf
import com.torve.domain.model.CustomSection
import com.torve.domain.model.EnrichedChannel
import com.torve.domain.model.HomeSection
import com.torve.domain.model.HomeSectionConfig
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaRatings
import com.torve.domain.model.MediaType
import com.torve.domain.model.PersonSummary
import com.torve.domain.model.WatchlistItem
import com.torve.domain.model.withEnrichedRatingsFrom
import com.torve.platform.NetworkMonitor
import com.torve.platform.NetworkType
import com.torve.android.ui.home.homeSpotlight
import com.torve.presentation.home.FeaturedDiscovery
import com.torve.presentation.home.HomeUiState
import com.torve.presentation.home.HomeViewModel
import com.torve.presentation.lanlibrary.LanLibraryConsumer
import com.torve.presentation.lanlibrary.PendingLanPlaybackHandoff
import com.torve.presentation.settings.SettingsViewModel
import com.torve.presentation.tvhome.TvHomeOutcomeUiState
import com.torve.presentation.tvhome.TvHomeOutcomeViewModel
import com.torve.presentation.tvhome.TvHomePlaybackDecision
import com.torve.presentation.tvhome.TvHomePlaybackRouter
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import org.koin.compose.koinInject

internal fun WatchingEpisode.tvEpisodeSynopsis(hideSpoilers: Boolean): String? {
    val visible = episode.forPresentation(hideSpoilers, watched)
    if (visible.overview.isBlank()) return null
    val heading = listOf("S$season E${visible.episodeNumber}", visible.name.trim()).filter { it.isNotBlank() }
    return heading.joinToString(" · ") + " — " + visible.overview.trim()
}

private data class TvHomeWatchingState(
    val personalDataUserId: String? = null,
    val upNext: List<com.torve.presentation.watching.WatchingEpisode> = emptyList(),
    val hideSpoilers: Boolean = false,
    val hiddenContinueWatchingKeys: Set<String> = emptySet(),
)

private data class TvHomeRailsInputs(
    val state: HomeUiState,
    val watchlistItems: List<WatchlistItem>,
    val sectionConfigs: List<HomeSectionConfig>,
    val customSections: List<CustomSection>,
    val homeLayoutOrder: List<String>,
    val enabledStreamingServiceIds: Set<Int>,
    val providerLogos: Map<Int, String>,
    val outcomeState: TvHomeOutcomeUiState,
    val groupDefinitions: List<com.torve.domain.model.CatalogGroup>,
    val watchingState: TvHomeWatchingState,
    val replayItems: Lazy<List<MediaItem>>,
    val replayOwner: String?,
    val tmdbCatalogueEnabled: Boolean,
    val showRemainingEpisodes: Boolean,
    val availableNowTitle: String,
    val downloadsOnDesktopTitle: String,
    val recentlyAddedTitle: String,
)

private data class TvHomeRailsSnapshot(
    val state: HomeUiState? = null,
    val rails: List<TvContentRail> = emptyList(),
    val discovery: List<MediaItem> = emptyList(),
    val replayOwner: String? = null,
)

private sealed interface TvHomeRenderItem {
    val order: Int
}

private data class BuiltInHomeItem(
    val config: HomeSectionConfig,
) : TvHomeRenderItem {
    override val order: Int = config.order
}

private data class CustomHomeItem(
    val section: CustomSection,
) : TvHomeRenderItem {
    override val order: Int = section.order
}

private data class AddonShelfHomeItem(
    val shelf: CatalogShelf,
    override val order: Int,
) : TvHomeRenderItem

@Composable
internal fun TvHomeScreen(
    railFocusRequester: FocusRequester,
    headerFocusRequester: FocusRequester?,
    onMediaClick: (MediaItem) -> Unit,
    onOpenSetup: (TvSetupAction) -> Unit,
    onSkipSetup: () -> Unit,
    onFirstContentRequester: (FocusRequester) -> Unit,
    onContentFocused: (FocusRequester) -> Unit,
    onMediaFocused: ((MediaItem) -> Unit)? = null,
    onSeeAll: ((railKey: String, title: String) -> Unit)? = null,
    heroOverlay: (@Composable () -> Unit)? = null,
    shouldAutoFocus: Boolean = true,
    browseLayout: TvBrowseLayout = TvBrowseLayout.INFO_PANEL,
    progressResolver: ((MediaItem, Float?) -> Float?)? = null,
    contextMenuActionsForItem: ((MediaItem, Float?) -> List<TvMediaContextMenuAction>)? = null,
    onContextMenuAction: ((MediaItem, TvMediaContextMenuAction, Float?) -> Unit)? = null,
    registerFocusHandle: ((TvScreenFocusHandle?) -> Unit)? = null,
    /**
     * Direct-to-player launch for AutoplayLocal decisions. Caller
     * navigates to the player route with the given absolute file path
     * as a `file://` URL. When null, autoplay-eligible tiles fall
     * through to [onMediaClick] (loses the single-OK property).
     */
    onPlayLocalFile: ((MediaItem, absolutePath: String) -> Unit)? = null,
    /**
     * Direct-to-player launch for AutoplayLan decisions. Caller
     * navigates to the player route with the LAN URL — headers are
     * attached automatically via PendingLanPlaybackHandoff.
     */
    onPlayLanRoute: ((MediaItem, lanUrl: String) -> Unit)? = null,
    /**
     * Live-channel tile click. Receives an [EnrichedChannel] from the
     * outcome state's onNow bucket; caller navigates to the live
     * player route. Hidden when null.
     */
    onLiveChannelClick: ((EnrichedChannel) -> Unit)? = null,
    isActive: Boolean = true,
    menuFocused: Boolean = false,
    onEpisodeClick: ((com.torve.presentation.watching.WatchingEpisode) -> Unit)? = null,
    onResumeEntry: ((ContinueWatchingEntry) -> Unit)? = null,
    onBackdrop: (String?) -> Unit = {},
    onWebReplayClick: (String) -> Unit = {},
    onWebReplaySettingsClick: () -> Unit = {},
    onWebReplaysClick: () -> Unit = {},
) {
    val replayCatalogue: com.torve.data.replays.WebReplayCatalogue = koinInject()
    val replayState by replayCatalogue.state.collectAsState()
    val homeViewModel: HomeViewModel = koinInject()
    val settingsViewModel: SettingsViewModel = koinInject()
    val services by androidx.compose.runtime.produceState<TvHomeServices?>(null) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            loadTvHomeServices()
        }
    }
    val emptyGroups = remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList<com.torve.domain.model.CatalogGroup>()) }
    val emptyWatching = remember { kotlinx.coroutines.flow.MutableStateFlow(com.torve.presentation.watching.WatchingHubState()) }
    val emptyOutcomes = remember { kotlinx.coroutines.flow.MutableStateFlow(TvHomeOutcomeUiState()) }
    val groupDefinitions by (services?.catalogGroups?.groups ?: emptyGroups).collectAsState()
    val watchingFlow = services?.watching?.state ?: emptyWatching
    val homeWatchingFlow = remember(watchingFlow) {
        watchingFlow.map { TvHomeWatchingState(it.personalDataUserId, it.upNext, it.hideSpoilers, it.hiddenContinueWatchingKeys) }
            .distinctUntilChanged()
    }
    val rawWatchingState by homeWatchingFlow.collectAsState(TvHomeWatchingState())
    val ids: com.torve.data.auth.UserIdProvider = koinInject()
    val watchingState = rawWatchingState.takeIf { it.personalDataUserId == ids.currentDataUserId() }
        ?: TvHomeWatchingState()

    val state by homeViewModel.state.collectAsState()
    val watchlist = rememberTvWatchlistState(isActive)
    val sectionConfigs by homeViewModel.sectionConfigs.collectAsState()
    val customSections by homeViewModel.customSections.collectAsState()
    val homeLayoutOrder by homeViewModel.homeLayoutOrder.collectAsState()
    val enabledStreamingServiceIds by homeViewModel.enabledServiceIds.collectAsState()
    val providerLogos by homeViewModel.providerLogos.collectAsState()
    val outcomeState by (services?.outcomeViewModel?.state ?: emptyOutcomes).collectAsState()
    val settingsState by settingsViewModel.state.collectAsState()
    val coroutineScope = rememberCoroutineScope()
    val onNowFocusRequester = remember { FocusRequester() }

    val focusMemory = rememberTvFocusMemory()
    val emptyMessage = state.error ?: stringResource(R.string.tv_no_data)
    val onNowTitle = stringResource(R.string.tv_home_on_now)
    val availableNowTitle = stringResource(R.string.tv_home_available_now)
    val downloadsOnDesktopTitle = stringResource(R.string.tv_home_downloads_on_desktop)
    val recentlyAddedTitle = stringResource(R.string.tv_home_recently_added_sources)
    val showSportsReplays = replayState.enabled && replayState.owner == ids.currentDataUserId() &&
        sectionConfigs.any { it.section == HomeSection.SPORTS_REPLAYS && it.enabled }
    val replayEvents = remember(showSportsReplays, replayState.events) {
        if (showSportsReplays) replayState.events.associateBy { it.id } else emptyMap()
    }
    val replayItems = remember(replayEvents) {
        // Resolve spoiler-safe titles once per catalogue on the rail builder's worker.
        lazy {
            replayEvents.values.map { event ->
                event.mediaItem().copy(title = com.torve.data.replays.ReplayPresentation.title(event, null),
                    posterUrl = null, backdropUrl = null)
            }
        }
    }

    // Building/deduplicating a large installed catalogue is independent of UI
    // rendering. Keep the last rails visible while a new snapshot is prepared.
    val railInputs = TvHomeRailsInputs(
        state,
        watchlist.items,
        sectionConfigs,
        customSections,
        homeLayoutOrder,
        enabledStreamingServiceIds,
        providerLogos,
        outcomeState,
        groupDefinitions,
        watchingState,
        replayItems,
        replayState.owner.takeIf { showSportsReplays },
        settingsState.tmdbCatalogueEnabled,
        settingsState.showRemainingEpisodes,
        availableNowTitle,
        downloadsOnDesktopTitle,
        recentlyAddedTitle,
    )
    val queue = remember(state.continueWatching, watchingState, sectionConfigs) {
        if (sectionConfigs.none { it.section == HomeSection.CONTINUE_WATCHING && it.enabled }) emptyList()
        else homeViewingQueue(
            continueWatchingEntries(state.continueWatching, watchingState.upNext, watchingState.hiddenContinueWatchingKeys),
            watchingState.upNext.takeIf { sectionConfigs.any { it.section == HomeSection.UP_NEXT && it.enabled } }.orEmpty(),
            watchingState.hiddenContinueWatchingKeys,
        )
    }
    val railSnapshot by androidx.compose.runtime.produceState(TvHomeRailsSnapshot(), railInputs) {
        val (preparedRails, discovery) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            // Read one immutable input snapshot, never Compose state from the worker.
            with(railInputs) {
                val outcomeRails = buildOutcomeRails(
                    outcome = outcomeState,
                    availableNowTitle = availableNowTitle,
                    downloadsOnDesktopTitle = downloadsOnDesktopTitle,
                    recentlyAddedTitle = recentlyAddedTitle,
                    ratingsByKey = state.continueWatchingRatings,
                )
                val configuredRails = buildTvHomeRails(
                    state = state,
                    watchlistItems = watchlistItems,
                    sectionConfigs = sectionConfigs.filter { tmdbCatalogueEnabled || it.section !in com.torve.android.ui.community.tmdbHomeSections },
                    customSections = customSections.takeIf { tmdbCatalogueEnabled }.orEmpty(),
                    homeLayoutOrder = homeLayoutOrder,
                    enabledStreamingServiceIds = enabledStreamingServiceIds,
                    providerLogos = providerLogos,
                    catalogGroups = groupDefinitions,
                    queue = queue,
                    upNext = watchingState.upNext,
                    hiddenContinueWatchingKeys = watchingState.hiddenContinueWatchingKeys,
                    hideSpoilers = watchingState.hideSpoilers,
                    showRemainingEpisodes = showRemainingEpisodes,
                    replayItems = replayItems.value,
                )
                val picks = if ((sectionConfigs.firstOrNull { it.section == HomeSection.HERO }?.enabled
                    ?: HomeSection.HERO.defaultEnabled)) {
                    homeSpotlight(FeaturedDiscovery.home(state, tmdbCatalogueEnabled, null), queue)
                } else emptyList()
                mergeTvHomePlaybackRails(configuredRails, outcomeRails) to picks
            }
        }
        value = TvHomeRailsSnapshot(railInputs.state, preparedRails, discovery, railInputs.replayOwner)
        if (com.torve.android.BuildConfig.STARTUP_METRICS) {
            com.torve.android.debug.StartupMetrics.record("STARTUP home_rails_ready rows=${preparedRails.size} cards=${preparedRails.sumOf { it.items.size }}")
        }
    }
    val rails = if (showSportsReplays && railSnapshot.replayOwner == replayState.owner) railSnapshot.rails
        else railSnapshot.rails.filterNot { it.key == "web_replays" }
    val heroEnabled = sectionConfigs.firstOrNull { it.section == HomeSection.HERO }?.enabled ?: HomeSection.HERO.defaultEnabled
    // Rotation takes the resume banner off screen. Keep the same title reachable in Up Next.
    val lead = if (heroEnabled && onResumeEntry != null) tvHomeResumeEntry(queue, rails) else null
    val startupSnapshotReady = railSnapshot.state === state && !state.isLoading && sectionConfigs.isNotEmpty()
    val activity = androidx.compose.ui.platform.LocalContext.current as? com.torve.android.TvMainActivity
    val application = androidx.compose.ui.platform.LocalContext.current.applicationContext as? com.torve.android.TorveApp

    LaunchedEffect(startupSnapshotReady, rails.isEmpty(), isActive) {
        // A resolved empty/setup page is also usable. It has no card-layout callback.
        if (isActive && startupSnapshotReady && rails.isEmpty()) {
            androidx.compose.runtime.withFrameNanos { }
            activity?.revealStartup()
            application?.onTvUiReady()
        }
    }

    // Map a tap into a one-shot decision. Router lookup is suspend
    // (one DB read on the way in), then we either resolve a route and
    // launch the player directly (single-OK path) or open detail.
    // LAN token mint runs on the same coroutine — if the publisher has
    // gone away between the snapshot and the tap, we fall back to
    // opening detail rather than crashing or staring at a black screen.
    val handleMediaClick: (MediaItem) -> Unit = { item ->
        val providerId = item.id.removePrefix(TV_HOME_PROVIDER_ID_PREFIX)
            .takeIf { item.id.startsWith(TV_HOME_PROVIDER_ID_PREFIX) }
            ?.toIntOrNull()
        val personId = item.id.removePrefix(TV_HOME_PERSON_ID_PREFIX)
            .takeIf { item.id.startsWith(TV_HOME_PERSON_ID_PREFIX) }
            ?.toIntOrNull()
        if (item.id == "web-replay-settings") {
            onWebReplaySettingsClick()
        } else if (item.id.startsWith("web-replay:")) {
            onWebReplayClick(item.id)
        } else if (providerId != null) {
            onSeeAll?.invoke("provider_movie_$providerId", item.title)
        } else if (personId != null) {
            onSeeAll?.invoke("person_credits_$personId", item.title)
        } else if (services == null) {
            onMediaClick(item)
        } else {
            val readyServices = services!!
            coroutineScope.launch {
                val networkMode = readyServices.networkMonitor.currentNetworkType().toLanlibraryMode()
                val decision = readyServices.playbackRouter.resolve(
                    item = item,
                    availability = outcomeState.availabilityByTmdbId,
                    lanTitlesLowercase = outcomeState.lanTitlesLowercase,
                    networkMode = networkMode,
                    wifiOnlyForLan = settingsState.lanPlaybackWifiOnly,
                )
                when (decision) {
                    is TvHomePlaybackDecision.AutoplayLocal -> {
                        val launch = onPlayLocalFile
                        if (launch != null) launch(item, decision.absolutePath)
                        else onMediaClick(item)
                    }
                    is TvHomePlaybackDecision.AutoplayLan -> {
                        val launch = onPlayLanRoute
                        val route = runCatching {
                            readyServices.lanLibraryConsumer.findLanRoute(
                                title = decision.title,
                                seasonNumber = decision.seasonNumber,
                                episodeNumber = decision.episodeNumber,
                            )
                        }.getOrNull()
                        if (launch != null && route != null) {
                            // Stage headers BEFORE navigating so the player
                            // attaches `X-Torve-Lan-Auth` on the same frame
                            // it calls play().
                            PendingLanPlaybackHandoff.stage(route)
                            launch(item, route.url)
                        } else {
                            onMediaClick(item)
                        }
                    }
                    TvHomePlaybackDecision.OpenDetail -> onMediaClick(item)
                }
            }
        }
    }

    val composedHeroOverlay: (@Composable () -> Unit)? = remember(
        outcomeState.onNow,
        settingsState.optionalAppFeatures.channels,
        sectionConfigs,
        heroOverlay,
        onLiveChannelClick,
        onNowTitle,
        onNowFocusRequester,
        railFocusRequester,
        onContentFocused,
    ) {
        val onNow = outcomeState.onNow
        val showConfiguredHero = sectionConfigs
            .firstOrNull { it.section == HomeSection.HERO }
            ?.enabled
            ?: HomeSection.HERO.defaultEnabled
        val showOnNow = sectionConfigs
            .firstOrNull { it.section == HomeSection.ON_NOW }
            ?.enabled
            ?: HomeSection.ON_NOW.defaultEnabled
        val showOnNowRail = settingsState.optionalAppFeatures.channels && showOnNow && onNow.isNotEmpty() && onLiveChannelClick != null
        if (!showOnNowRail && (!showConfiguredHero || heroOverlay == null)) {
            null
        } else {
            @Composable {
                if (showConfiguredHero) heroOverlay?.invoke()
                if (showOnNowRail) {
                    TvOnNowRail(
                        title = onNowTitle,
                        channels = onNow,
                        onChannelClick = { ch -> onLiveChannelClick?.invoke(ch) },
                        firstTileFocusRequester = onNowFocusRequester,
                        railFocusRequester = railFocusRequester,
                        onContentFocused = onContentFocused,
                    )
                }
            }
        }
    }

    val resumeRequester = remember { FocusRequester() }
    val bannerFocus = remember { androidx.compose.runtime.mutableStateOf(false) }
    // Returning to the top menu must undo the previous poster's vertical pivot,
    // including when Home's leading item has been recycled out of the list.
    val keepBannerAtTop = remember(isActive, menuFocused, bannerFocus) {
        derivedStateOf { isActive && (menuFocused || bannerFocus.value) }
    }
    val pageCount = railSnapshot.discovery.size + if (lead == null) 0 else 1
    val rotation = rememberHomeHeroRotation(
        settingsState.personalDataUserId, settingsState.appLanguage.code,
        isActive && heroEnabled && onResumeEntry != null, keepBannerAtTop, pageCount,
    )
    val resumeHeader: (@Composable () -> Unit)? = if (heroEnabled && pageCount > 0 && onResumeEntry != null) {
        @Composable {
            androidx.compose.foundation.layout.Column {
            TvHomeResumeHero(lead, resumeRequester, railFocusRequester, onContentFocused,
                discovery = railSnapshot.discovery,
                bannerFocus = bannerFocus, rotation = rotation,
                owner = settingsState.personalDataUserId, language = settingsState.appLanguage.code,
                active = isActive, ratingPrefs = settingsState.ratingPrefs, onBackdrop = onBackdrop,
                onPlay = onResumeEntry,
                onDetails = { selection -> selection.asWatchingEpisodeOrNull()?.let { episode ->
                    onEpisodeClick?.invoke(episode) ?: onMediaClick(selection.item)
                } ?: onMediaClick(selection.item) })
            if (settingsState.optionalAppFeatures.channels && outcomeState.onNow.isNotEmpty() &&
                onLiveChannelClick != null && sectionConfigs.any { it.section == HomeSection.ON_NOW && it.enabled }) {
                TvOnNowRail(title = onNowTitle, channels = outcomeState.onNow, onChannelClick = onLiveChannelClick,
                    firstTileFocusRequester = onNowFocusRequester, railFocusRequester = railFocusRequester,
                    onContentFocused = onContentFocused)
            }
            }
        }
    } else null
    if (resumeHeader != null && rails.isEmpty()) {
        LaunchedEffect(resumeRequester, shouldAutoFocus) {
            onFirstContentRequester(resumeRequester)
            if (shouldAutoFocus) runCatching { resumeRequester.requestFocus() }
        }
        resumeHeader()
        return
    }

    if (rails.isEmpty() && startupSnapshotReady && settingsState.tmdbExtensionsLoaded) {
        val addons: com.torve.domain.repository.AddonRepository = koinInject()
        val hasCatalogue by androidx.compose.runtime.produceState(false, addons, settingsState.personalDataUserId) {
            value = try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    addons.getEnabledAddons().any { it.manifest.catalogs.isNotEmpty() }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) { false }
        }
        // Settings can import or remove a playlist while Home stays composed.
        // Query local, profile-filtered groups on return without starting the Live screen.
        val hasLive = if (settingsState.optionalAppFeaturesLoaded && settingsState.optionalAppFeatures.channels) {
            val channels: com.torve.domain.repository.ChannelRepository = koinInject()
            androidx.compose.runtime.key(ids.currentDataUserId()) {
                androidx.compose.runtime.produceState(false, channels, isActive) {
                    if (!isActive) return@produceState
                    value = try {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            tvHomeHasLiveChannels(channels.getPlaylistSummaries(), channels::getLiveCategoryCounts)
                        }
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) { false }
                }.value
            }
        } else false
        TvHomeSetup(
            features = settingsState.optionalAppFeatures,
            hasLive = hasLive,
            configured = settingsState.tmdbCatalogueEnabled || hasCatalogue,
            failed = state.error != null,
            rail = railFocusRequester,
            requestEntry = shouldAutoFocus && isActive,
            onFirstContentRequester = onFirstContentRequester,
            onContentFocused = onContentFocused,
            onOpenSetup = onOpenSetup,
            onRefresh = homeViewModel::refresh,
            onSkip = onSkipSetup,
        )
        return
    }

    TvMediaRails(
        rails = rails,
        replayEvents = replayEvents,
        railFocusRequester = railFocusRequester,
        headerFocusRequester = headerFocusRequester,
        onMediaClick = handleMediaClick,
        onFirstContentRequester = onFirstContentRequester,
        onContentFocused = onContentFocused,
        screenId = "home",
        loading = !startupSnapshotReady || !settingsState.tmdbExtensionsLoaded,
        emptyMessage = emptyMessage,
        focusMemory = focusMemory,
        onMediaFocused = { item ->
            if (!item.id.startsWith(TV_HOME_PROVIDER_ID_PREFIX)) {
                onMediaFocused?.invoke(item)
            }
        },
        onRailMediaClick = { railKey, item ->
            val target = when (railKey) {
                "continue_watching" -> queue.firstOrNull { it.item.id == item.id && it.item.type == item.type }?.asWatchingEpisodeOrNull()
                "up_next" -> watchingState.upNext.firstOrNull { it.show.id == item.id }
                else -> null
            }
            if (target != null && onEpisodeClick != null) {
                onEpisodeClick(target)
                true
            } else {
            val watchedSourceRail = state.becauseYouWatched.firstOrNull { shelf ->
                shelf.id == railKey && shelf.items.any { it.hasSameTvRecommendationIdentity(item) }
            }
            if (watchedSourceRail == null) {
                false
            } else {
                val destination = item.tvMoreLikeRailKey()
                if (destination != null) {
                    onSeeAll?.invoke(
                        destination,
                        "$TV_HOME_BECAUSE_YOU_WATCHED_COLLECTION_PREFIX ${item.title}",
                    )
                }
                // Never fall through to the normal detail-page click path for
                // posters in these watched-source rails.
                true
            }
            }
        },
        onSeeAll = { key, title -> if (key == "web_replays") onWebReplaysClick() else onSeeAll?.invoke(key, title) },
        heroOverlay = composedHeroOverlay.takeIf { resumeHeader == null },
        leadingContent = resumeHeader,
        homeBannerFocus = keepBannerAtTop.takeIf { resumeHeader != null },
        leadingContentFocusRequester = resumeRequester.takeIf { resumeHeader != null },
        presentationMode = if (resumeHeader == null) TvRailsPresentationMode.CatalogHero else TvRailsPresentationMode.Plain,
        focusExclusive = true,
        heroOverlayFocusRequester = onNowFocusRequester.takeIf {
            resumeHeader == null && settingsState.optionalAppFeatures.channels && outcomeState.onNow.isNotEmpty() &&
                onLiveChannelClick != null &&
                (
                    sectionConfigs.firstOrNull { config -> config.section == HomeSection.ON_NOW }?.enabled
                        ?: HomeSection.ON_NOW.defaultEnabled
                    )
        },
        shouldAutoFocus = shouldAutoFocus,
        initialFocusFollowsTop = isActive,
        onContentLaidOut = { if (isActive && startupSnapshotReady) application?.onTvUiReady() },
        browseLayout = browseLayout,
        progressResolver = progressResolver,
        contextMenuActionsForItem = contextMenuActionsForItem,
        onContextMenuAction = onContextMenuAction,
        registerFocusHandle = registerFocusHandle,
    )
}

private fun NetworkType.toLanlibraryMode(): NetworkMode = when (this) {
    NetworkType.WIFI -> NetworkMode.WIFI
    NetworkType.CELLULAR -> NetworkMode.CELLULAR
    NetworkType.ETHERNET -> NetworkMode.ETHERNET
    NetworkType.UNKNOWN, NetworkType.NONE -> NetworkMode.UNKNOWN
}

/**
 * Outcome rails are surfaced FIRST so the user lands on something they
 * can play immediately. Empty buckets are skipped, so the rest of the
 * (TMDB-shaped) rails fall into place when nothing's playable.
 */
private fun buildOutcomeRails(
    outcome: TvHomeOutcomeUiState,
    availableNowTitle: String,
    downloadsOnDesktopTitle: String,
    recentlyAddedTitle: String,
    ratingsByKey: Map<String, MediaRatings>,
): List<TvContentRail> {
    val out = mutableListOf<TvContentRail>()
    if (outcome.availableNow.isNotEmpty()) {
        out += TvContentRail(
            key = "outcome:available_now",
            title = availableNowTitle,
            items = outcome.availableNow.withEnrichedRatingsFrom(ratingsByKey),
        )
    }
    if (outcome.downloadsOnDesktop.isNotEmpty()) {
        out += TvContentRail(
            key = "outcome:downloads_on_desktop",
            title = downloadsOnDesktopTitle,
            items = outcome.downloadsOnDesktop.withEnrichedRatingsFrom(ratingsByKey),
        )
    }
    if (outcome.recentlyAdded.isNotEmpty()) {
        out += TvContentRail(
            key = "outcome:recently_added",
            title = recentlyAddedTitle,
            items = outcome.recentlyAdded.withEnrichedRatingsFrom(ratingsByKey),
        )
    }
    return out
}

internal fun buildTvHomeRails(
    state: HomeUiState,
    sectionConfigs: List<HomeSectionConfig>,
    customSections: List<CustomSection>,
    homeLayoutOrder: List<String>,
    enabledStreamingServiceIds: Set<Int> = emptySet(),
    providerLogos: Map<Int, String> = emptyMap(),
    catalogGroups: List<com.torve.domain.model.CatalogGroup> = emptyList(),
    upNext: List<com.torve.presentation.watching.WatchingEpisode> = emptyList(),
    hideSpoilers: Boolean = false,
    showRemainingEpisodes: Boolean = true,
    hiddenContinueWatchingKeys: Set<String> = emptySet(),
    replayItems: List<MediaItem> = emptyList(),
    watchlistItems: List<WatchlistItem>? = null,
    queue: List<ContinueWatchingEntry>? = null,
): List<TvContentRail> {
    val orderIndex = homeLayoutOrder.withIndex().associate { it.value to it.index }
    val addonShelfVisibility = state.addonShelfVisibility

    fun itemKey(item: TvHomeRenderItem): String = when (item) {
        is BuiltInHomeItem -> "section:${item.config.section.name}"
        is CustomHomeItem -> "custom:${item.section.id}"
        is AddonShelfHomeItem -> "addon:${item.shelf.id}"
    }

    val renderItems = buildList<TvHomeRenderItem> {
        val addonSectionEnabled = sectionConfigs
            .firstOrNull { it.section == HomeSection.ADDON_SHELVES }
            ?.enabled
            ?: HomeSection.ADDON_SHELVES.defaultEnabled
        sectionConfigs.filter { it.enabled }.forEach { add(BuiltInHomeItem(it)) }
        customSections.filter { it.enabled }.forEach { add(CustomHomeItem(it)) }
        state.addonShelves.takeIf { addonSectionEnabled }.orEmpty().forEachIndexed { index, shelf ->
            if (addonShelfVisibility[shelf.id] != false) {
                add(
                    AddonShelfHomeItem(
                        shelf = shelf,
                        order = orderIndex["addon:${shelf.id}"] ?: (10_000 + 100 + index),
                    ),
                )
            }
        }
    }.sortedWith(
        compareBy<TvHomeRenderItem> { item ->
            orderIndex[itemKey(item)] ?: (10_000 + item.order)
        }.thenBy { it.order },
    )

    val rails = mutableListOf<TvContentRail>()
    val continuing = queue ?: continueWatchingEntries(state.continueWatching, upNext, hiddenContinueWatchingKeys)
    // An empty merged queue can mean every title was hidden. Only a separate
    // Up Next shelf may read the original schedule.
    val merged = queue != null && sectionConfigs.any { it.section == HomeSection.CONTINUE_WATCHING && it.enabled }
    val sources = com.torve.presentation.home.catalogGroupSources(state, customSections)
    val groupRails = catalogGroups.filter { it.pinned }.mapNotNull { group ->
        val items = com.torve.domain.model.mergeCatalogGroup(group, sources)
        if (items.isNotEmpty()) TvContentRail("group:${group.id}", group.name, items,
            cardStyle = if (group.presentation == com.torve.domain.model.CatalogGroupPresentation.LANDSCAPE) TvCardStyle.BACKDROP else TvCardStyle.POSTER,
            showSeeAllCard = false, allowCrossRailDuplicates = true) else null
    }
    renderItems.forEach { item ->
        when (item) {
            is BuiltInHomeItem -> {
                if (item.config.section == HomeSection.CONTINUE_WATCHING) {
                    val visible = continuing.take(20)
                    if (visible.isNotEmpty()) rails += TvContentRail("continue_watching",
                        item.config.customTitle ?: if (queue != null) "Up Next" else item.config.section.defaultTitle,
                        visible.map { entry -> entry.item.copy(overview = entry.season?.let { season ->
                            "S$season E${entry.episode} · ${entry.item.overview.orEmpty()}"
                        } ?: entry.item.overview) }.withEnrichedRatingsFrom(state.continueWatchingRatings),
                        cardStyle = TvCardStyle.BACKDROP, allowCrossRailDuplicates = true,
                        episodeCodeByMediaId = visible.mapNotNull { entry ->
                            if (entry.item.type != MediaType.SERIES) return@mapNotNull null
                            val season = entry.season ?: return@mapNotNull null
                            val episode = entry.episode ?: return@mapNotNull null
                            entry.item.id to "S$season E$episode"
                        }.toMap(),
                        episodeSynopsisByMediaId = visible.mapNotNull { entry ->
                            val next = upNext.firstOrNull { it.show.id == entry.item.id && it.show.type == entry.item.type &&
                                it.season == entry.season && it.episode.episodeNumber == entry.episode }
                            next?.tvEpisodeSynopsis(hideSpoilers)?.let { entry.item.id to it }
                        }.toMap(),
                        // Zero belongs to the next episode; never borrow the last episode's completed bar.
                        progressByMediaId = visible.associate { entry -> entry.item.id to (entry.progressPercent ?: 0f) },
                        remainingEpisodesByMediaId = if (showRemainingEpisodes) visible.filter { it.remainingAired > 0 }
                            .associate { it.item.id to it.remainingAired } else emptyMap())
                } else if (item.config.section == HomeSection.UP_NEXT) {
                    if (!merged && upNext.isNotEmpty()) rails += TvContentRail("up_next", "Up Next", upNext.map { next ->
                        next.show.copy(title = "S${next.season} E${next.episode.episodeNumber} · ${next.show.title}")
                    }, cardStyle = TvCardStyle.BACKDROP, allowCrossRailDuplicates = true,
                        episodeSynopsisByMediaId = upNext.mapNotNull { next ->
                            next.tvEpisodeSynopsis(hideSpoilers)?.let { next.show.id to it }
                        }.toMap(),
                        remainingEpisodesByMediaId = if (showRemainingEpisodes) upNext.filter { it.remainingAired > 0 }
                            .associate { it.show.id to it.remainingAired } else emptyMap())
                } else {
                rails += buildBuiltInRails(
                    config = item.config,
                    state = state,
                    watchlistItems = watchlistItems,
                    enabledStreamingServiceIds = enabledStreamingServiceIds,
                    providerLogos = providerLogos,
                    replayItems = replayItems,
                )
                }
            }
            is CustomHomeItem -> {
                val items = state.customShelves[item.section.id].orEmpty().tvHomeCardItems()
                if (items.isNotEmpty()) {
                    rails += TvContentRail(
                        key = "custom:${item.section.id}",
                        title = item.section.title,
                        items = items,
                    )
                }
            }
            is AddonShelfHomeItem -> {
                val items = item.shelf.items.tvHomeCardItems()
                if (items.isNotEmpty()) {
                    rails += TvContentRail(
                        key = "addon:${item.shelf.id}",
                        title = item.shelf.title,
                        items = items,
                    )
                }
            }
        }
    }

    // Explicitly enabled Home rails remain visible whenever they have at
    // least one unique item. The generic 20-item threshold is useful for
    // discovery pagination, but made Appearance toggles appear broken.
    val groupPosition = rails.indexOfLast { it.key.startsWith("continue_watching") || it.key == "up_next" }
    rails.addAll((groupPosition + 1).coerceAtLeast(0), groupRails)
    return rails.dedupeAcrossRails(minItemsPerRail = 1)
}

private fun buildBuiltInRails(
    config: HomeSectionConfig,
    state: HomeUiState,
    watchlistItems: List<WatchlistItem>?,
    enabledStreamingServiceIds: Set<Int>,
    providerLogos: Map<Int, String>,
    replayItems: List<MediaItem>,
): List<TvContentRail> {
    val title = config.customTitle ?: config.section.defaultTitle
    return when (config.section) {
        HomeSection.SEARCH_BAR,
        HomeSection.HERO,
        HomeSection.UP_NEXT,
        HomeSection.ON_NOW,
        HomeSection.ADDON_SHELVES,
        HomeSection.BECAUSE_YOU_WATCHED -> {
            emptyList()
        }

        HomeSection.SPORTS_REPLAYS -> if (replayItems.isEmpty()) emptyList() else listOf(
            TvContentRail("web_replays", title, replayItems, cardStyle = TvCardStyle.BACKDROP),
        )

        HomeSection.STREAMING_SERVICES -> {
            val items = ALL_STREAMING_SERVICES
                .sortedBy { service ->
                    // Saved services stay at the front for quick access, but
                    // the discovery rail must not silently hide the rest of
                    // Torve's supported providers.
                    if (service.tmdbProviderId in enabledStreamingServiceIds) 0 else 1
                }
                .map { service ->
                    MediaItem(
                        id = "$TV_HOME_PROVIDER_ID_PREFIX${service.tmdbProviderId}",
                        type = MediaType.MOVIE,
                        title = service.name,
                        posterUrl = providerLogos[service.tmdbProviderId],
                        backdropUrl = providerLogos[service.tmdbProviderId],
                    )
                }
            if (items.isEmpty()) {
                emptyList()
            } else {
                listOf(
                    TvContentRail(
                        key = "streaming_services",
                        title = title,
                        items = items,
                        cardStyle = TvCardStyle.SERVICE,
                    ),
                )
            }
        }

        HomeSection.UPCOMING_SCHEDULE -> {
            val items = scheduleGroups(state.upcomingSchedule).values.map { it.first() }.tvHomeCardItems()
            if (items.isEmpty()) emptyList()
            else listOf(TvContentRail(key = "upcoming_schedule", title = title, items = items, allowCrossRailDuplicates = true))
        }

        HomeSection.ACTORS -> {
            val items = state.popularActors.map { it.toTvHomePersonItem() }
            if (items.isEmpty()) emptyList()
            else listOf(TvContentRail(key = "popular_actors", title = title, items = items))
        }

        HomeSection.DIRECTORS -> {
            val items = state.popularDirectors.map { it.toTvHomePersonItem() }
            if (items.isEmpty()) emptyList()
            else listOf(TvContentRail(key = "popular_directors", title = title, items = items))
        }

        HomeSection.CONTINUE_WATCHING -> {
            val items = state.continueWatching
                .mapNotNull { it.toMediaItemOrNull() }
                .tvHomeCardItems(limit = 20)
                .withEnrichedRatingsFrom(state.continueWatchingRatings)
            if (items.isEmpty()) emptyList()
            else {
                listOf(
                    TvContentRail(
                        key = "continue_watching",
                        title = title,
                        items = items,
                        cardStyle = TvCardStyle.BACKDROP,
                        progressByMediaId = state.continueWatching
                            .filter { it.isTvCatalogProgress() && it.progressPercent > 0f }
                            .associate { it.mediaId to it.progressPercent },
                    ),
                )
            }
        }

        HomeSection.WATCHLIST,
        HomeSection.WATCHLIST_MOVIES,
        HomeSection.WATCHLIST_TV -> {
            val rail = when (config.section) {
                HomeSection.WATCHLIST_MOVIES -> TvWatchlistRail.MOVIES
                HomeSection.WATCHLIST_TV -> TvWatchlistRail.SHOWS
                else -> TvWatchlistRail.ALL
            }
            // Only reuse artwork from Home's short snapshot. The live list owns membership,
            // even when a removal or profile change leaves it empty.
            val cached = state.watchlistItems.associateBy { it.type to it.id }
            val cards = watchlistItems?.let(rail::cards) ?: state.watchlistItems.asSequence()
                .filter { rail.type == null || rail.type == it.type }
            val items = cards
                .filter { it.isTvHomeDisplayable() }
                .take(20)
                .map { card ->
                    val previous = cached[card.type to card.id] ?: return@map card
                    card.copy(
                        posterUrl = card.posterUrl ?: previous.posterUrl,
                        backdropUrl = card.backdropUrl ?: previous.backdropUrl,
                        ratings = card.ratings ?: previous.ratings,
                    )
                }
                .toList()
                .withEnrichedRatingsFrom(state.continueWatchingRatings)
            if (items.isEmpty()) emptyList()
            else listOf(TvContentRail(key = rail.key, title = title, items = items, allowCrossRailDuplicates = true))
        }

        HomeSection.TRENDING_MOVIES,
        HomeSection.TRENDING_TV,
        HomeSection.POPULAR_MOVIES,
        HomeSection.NOW_PLAYING,
        HomeSection.NEW_RELEASES,
        HomeSection.TOP_RATED -> {
            val shelf = state.shelves.firstOrNull { it.id == config.section.shelfId }
            val items = shelf?.items?.tvHomeCardItems().orEmpty()
            if (items.isEmpty()) emptyList()
            else {
                listOf(
                    TvContentRail(
                        key = config.section.shelfId ?: config.section.name.lowercase(),
                        title = title,
                        items = items,
                    ),
                )
            }
        }

        HomeSection.RECOMMENDED -> {
            val items = state.recommendedItems.map { it.item }.tvHomeCardItems()
            if (items.isEmpty()) emptyList()
            else listOf(TvContentRail(key = "recommended", title = title, items = items))
        }

        HomeSection.RECENTLY_WATCHED -> {
            val items = state.recentlyWatched.tvHomeCardItems()
            if (items.isEmpty()) emptyList()
            else listOf(TvContentRail(key = "recently_watched", title = title, items = items))
        }

        HomeSection.HIDDEN_GEMS -> {
            val shelf = state.hiddenGemsShelf
            val items = shelf?.items?.tvHomeCardItems().orEmpty()
            if (items.isEmpty()) emptyList()
            else listOf(TvContentRail(key = shelf?.id ?: "hidden_gems", title = title, items = items))
        }

        HomeSection.BECAUSE_YOU_WATCHED_MOVIES,
        HomeSection.BECAUSE_YOU_WATCHED_TV -> {
            val shelf = state.becauseYouWatched.firstOrNull { it.id == config.section.shelfId }
            val watchedSources = shelf?.items?.tvHomeCardItems().orEmpty()
            if (shelf == null || watchedSources.isEmpty()) emptyList()
            else listOf(
                TvContentRail(
                    key = shelf.id,
                    title = config.customTitle ?: shelf.title,
                    items = watchedSources,
                    showSeeAllCard = false,
                    // Watched posters intentionally also appear in Recently
                    // Watched, but every poster here opens recommendations.
                    allowCrossRailDuplicates = true,
                ),
            )
        }

        HomeSection.MDBLIST_SHELVES -> {
            state.mdbListShelves.mapNotNull { shelf ->
                shelf.items.tvHomeCardItems()
                    .takeIf { it.isNotEmpty() }
                    ?.let { items ->
                        TvContentRail(
                            key = "mdblist:${shelf.id}",
                            title = shelf.title,
                            items = items,
                        )
                    }
            }
        }
    }
}

private fun List<MediaItem>.tvHomeCardItems(limit: Int = 24): List<MediaItem> =
    asSequence()
        .filter { it.isTvHomeDisplayable() }
        .take(limit)
        .toList()

private fun MediaItem.isTvHomeDisplayable(): Boolean =
    !isContentPlaceholder &&
        !isStubDetail &&
        title.isNotBlank()

private const val TV_HOME_PERSON_ID_PREFIX = "person:"
private const val TV_HOME_PROVIDER_ID_PREFIX = "provider:"
internal const val TV_HOME_BECAUSE_YOU_WATCHED_COLLECTION_PREFIX = "Because You Watched"

internal fun MediaItem.tvMoreLikeRailKey(): String? {
    val id = tmdbId?.takeIf { it > 0 } ?: return null
    val mediaType = if (type == MediaType.SERIES) "tv" else "movie"
    return "more_like_${mediaType}_$id"
}

private fun MediaItem.hasSameTvRecommendationIdentity(other: MediaItem): Boolean {
    val canonicalTmdbId = tmdbId?.takeIf { it > 0 }
    return if (canonicalTmdbId != null && other.tmdbId != null) {
        canonicalTmdbId == other.tmdbId && type == other.type
    } else {
        id == other.id && type == other.type
    }
}

private fun PersonSummary.toTvHomePersonItem(): MediaItem = MediaItem(
    id = "$TV_HOME_PERSON_ID_PREFIX$id",
    type = MediaType.MOVIE,
    title = name,
    overview = knownForDepartment,
    posterUrl = profileUrl,
    backdropUrl = profileUrl,
)
