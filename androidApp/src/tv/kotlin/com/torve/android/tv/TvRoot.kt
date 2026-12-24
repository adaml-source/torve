package com.torve.android.tv

import com.torve.android.tv.components.ScreenPart
import com.torve.android.tv.components.tvSettingsLabel as localizedUiText

import android.content.Context
import android.util.Log
import com.torve.domain.diagnostics.DiagnosticsRedactor
import com.torve.domain.model.isHiddenFromContinueWatching
import com.torve.domain.model.isCatalogPlaybackIdentity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.LiveRegionMode
import com.torve.android.epg.EpgWarmupWorker
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.torve.android.remote.TorveRemotePopup as Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.zIndex
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.torve.android.R
import com.torve.android.BuildConfig
import com.torve.android.background.BackgroundWork
import com.torve.android.diagnostics.AndroidDiagnosticsRecorder
import com.torve.android.deeplink.TorveAppLink
import com.torve.android.deeplink.TorveAppLinkTarget
import com.torve.android.premium.rememberEffectivePremiumAccessTier
import com.torve.android.session.PostSignInRefresh
import com.torve.android.sync.SyncCoordinator
import com.torve.android.sync.model.SyncInboundEvent
import com.torve.android.update.AppUpdateChecker
import com.torve.android.update.AppUpdateActivity
import com.torve.android.update.AppUpdateNotifier
import com.torve.android.update.AvailableAppUpdate
import com.torve.android.update.usesVpsReleaseUpdates
import com.torve.android.tv.components.TvBrowseLayout
import com.torve.android.tv.components.tvPreviewTmdbId
import com.torve.android.tv.components.canRequestTvTrailer
import com.torve.android.tv.components.resolveTvTrailer
import com.torve.android.tv.components.RepositoryTvPreviewLookup
import com.torve.android.tv.components.cacheTvBrowsePreviewEnrichedItem
import com.torve.android.tv.components.TvHeroBackground
import com.torve.android.tv.components.TvHeroOverlay
import com.torve.android.tv.components.TvLifetimeUnlockDialog
import com.torve.android.tv.components.TvMediaContextMenuAction
import com.torve.android.tv.components.TvNavRail
import com.torve.android.tv.components.withCachedTvBrowsePreviewEnrichment
import com.torve.android.tv.focus.TvFocusOrigin
import com.torve.android.tv.focus.TvScreenFocusHandle
import com.torve.android.tv.focus.TvSettingsItemIds
import com.torve.android.tv.focus.TvSettingsEntryRestoreInputs
import com.torve.android.tv.focus.availableNavigationRoutes
import com.torve.android.tv.focus.didPlaybackReturnFocusReachContent
import com.torve.android.tv.focus.playbackReturnFocusRoute
import com.torve.android.tv.focus.rememberTvSettingsFocusStateMachine
import com.torve.android.tv.focus.resolveContentEntryRoute
import com.torve.android.tv.focus.shouldRunRootContentFocusRestore
import com.torve.android.tv.focus.shouldStopContentFocusRestore
import com.torve.android.tv.focus.shouldRequestSettingsEntryRestore
import com.torve.android.tv.focus.shouldSuppressRailForSettingsSubpageEntry
import com.torve.android.tv.nav.TvNavHost
import com.torve.android.tv.nav.TvRoutes
import com.torve.android.tv.nav.tvTopDestinations
import com.torve.android.tv.premium.AccessTier
import com.torve.android.tv.premium.TvEntitledFeature
import com.torve.android.tv.premium.TvPremiumAccess
import com.torve.android.tv.screens.TvHomeScreen
import com.torve.android.tv.screens.TvIptvScreen
import com.torve.android.tv.screens.tvIptvBackgroundBrush
import com.torve.android.tv.screens.TvIptvRailState
import com.torve.android.tv.screens.TvJellyfinScreen
import com.torve.android.tv.screens.TvLibraryScreen
import com.torve.android.tv.screens.TvMoviesScreen
import com.torve.android.tv.screens.TvManageDevicesScreen
import com.torve.android.tv.screens.TvPairedDevicesScreen
import com.torve.android.tv.screens.TvSettingsCategory
import com.torve.android.tv.screens.TvSettingsScreen
import com.torve.android.tv.screens.TvShowsScreen
import com.torve.android.tv.screens.TvSearchScreen
import com.torve.android.tv.screens.TvVodSeriesDetailsArgs
import com.torve.android.ui.theme.AmberSubtle
import com.torve.android.ui.theme.Charcoal
import com.torve.android.ui.theme.Emerald
import com.torve.android.ui.theme.Ruby
import com.torve.android.ui.theme.Snow
import com.torve.android.ui.player.ActivePlaybackState
import com.torve.domain.model.Channel
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.model.CatalogShelf
import com.torve.presentation.home.FeaturedDiscovery
import com.torve.domain.model.ratingEnrichmentLookupKeys
import com.torve.domain.model.withEnrichedRatingsFrom
import com.torve.domain.model.hasExternalRatingLookupIdentity
import com.torve.android.ui.community.openExtensionDetailIfNeeded
import com.torve.android.ui.community.saveDetailSelection
import com.torve.domain.model.withSelectedImdbRating
import com.torve.domain.model.extractImdbIdOrNull
import com.torve.domain.model.extractTmdbIdOrNull
import com.torve.domain.model.favoriteMediaKey
import com.torve.domain.model.toMediaItem
import com.torve.data.auth.AuthClient
import com.torve.domain.model.WatchProgress
import com.torve.domain.repository.MediaFavoritesRepository
import com.torve.domain.repository.MetadataRepository
import com.torve.domain.repository.SubscriptionRepository
import com.torve.domain.repository.WatchHistoryRepository
import com.torve.domain.repository.WatchProgressRepository
import com.torve.domain.sync.SyncPayload
import com.torve.domain.sync.SyncRepository
import com.torve.presentation.channels.ChannelsViewModel
import com.torve.presentation.providerhealth.ProviderHealthRecoveryStateProvider
import com.torve.presentation.settings.SettingsViewModel
import com.torve.presentation.subscription.SubscriptionViewModel
import com.torve.presentation.transfer.TransferImportCompletionNotifier
import com.torve.presentation.watchlist.WatchlistMutationState
import com.torve.presentation.watchlist.WatchlistViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.koin.compose.koinInject
import androidx.compose.ui.text.font.FontWeight

/** Sub-destinations within the Settings tab — single source of truth. */
internal enum class TvSettingsDestination {
    MAIN,
    PAIRED_DEVICES,
    ACTIVATED_DEVICES,
}

/**
 * Module-level in-memory cache so screen data survives recomposition
 * and tab switching without network re-fetches.
 */
internal object TvScreenCache {
    private val data = mutableMapOf<String, Any>()

    @Suppress("UNCHECKED_CAST")
    fun <T> get(key: String): T? = data[key] as? T
    fun put(key: String, value: Any) { data[key] = value }
    fun clear() { data.clear() }
    fun clearAccountScoped() {
        val stableCatalogData = data.filterKeys { key ->
            key.startsWith("catalog_") ||
                key.startsWith("featured:") ||
                key.startsWith("enriched_")
        }
        data.clear()
        data.putAll(stableCatalogData)
    }
}

private data class TvFocusBackStackEntry(
    val route: String,
    val origin: TvFocusOrigin? = null,
    val exactRequester: FocusRequester? = null,
)

internal fun orderedSettingsEntryCandidates(
    settingsEntryRequester: FocusRequester?,
    settingsMainEntryFocusRequester: FocusRequester?,
    firstContentFocusRequester: FocusRequester?,
): List<FocusRequester> {
    return listOfNotNull(
        settingsEntryRequester,
        settingsMainEntryFocusRequester,
        firstContentFocusRequester,
    ).distinct()
}

private fun NavHostController.navigateToTvDetails(
    item: MediaItem,
    autoPlay: Boolean = false,
    focusEpisodes: Boolean = false,
    season: Int? = null,
    episode: Int? = null,
) {
    if (com.torve.android.ui.community.CommunityNotices.handle(item)) return
    com.torve.android.ui.components.ContentLaunchArtworkStore.show(item)
    if (item.id.startsWith("jf_") && item.type == MediaType.MOVIE) {
        currentBackStackEntry?.lifecycleScope?.launch {
            val koin = org.koin.java.KoinJavaComponent.getKoin()
            val route = koin.get<com.torve.data.integrations.JellyfinLibraryOverlayService>()
                .buildAuthenticatedStream(item.id.removePrefix("jf_")) ?: return@launch
            val progress = koin.get<com.torve.domain.repository.WatchProgressRepository>().getProgress(item.id)
            com.torve.presentation.lanlibrary.PendingLanPlaybackHandoff.stage(route)
            navigate(TvRoutes.player(route.url, "", item.title, item.id, "movie",
                posterUrl = item.posterUrl.orEmpty(), backdropUrl = item.backdropUrl.orEmpty(),
                startPositionMs = progress?.positionMs ?: 0L))
        }
        return
    }
    if (openExtensionDetailIfNeeded(item, tv = true, autoPlay = autoPlay, season = season, episode = episode)) return
    val id = item.tmdbId ?: item.id.toIntOrNull() ?: item.id.extractTmdbIdOrNull() ?: return
    val type = if (item.type == MediaType.SERIES) "tv" else "movie"
    navigate(TvRoutes.details(type = type, id = id, autoPlay = autoPlay, focusEpisodes = focusEpisodes, season = season ?: -1, episode = episode ?: -1))
    saveDetailSelection(item)
}

private suspend fun MediaItem.resolveForTvDetails(metadataRepo: MetadataRepository): MediaItem? {
    val settings = org.koin.mp.KoinPlatform.getKoin().get<com.torve.presentation.settings.SettingsViewModel>().state.value
    if (!settings.tmdbCatalogueEnabled || (tmdbId == null && id.extractTmdbIdOrNull() == null && imdbId == null && id.extractImdbIdOrNull() == null)) return this
    val directId = tmdbId ?: id.toIntOrNull() ?: id.extractTmdbIdOrNull()
    if (directId != null) {
        return if (tmdbId == directId) this else copy(tmdbId = directId)
    }

    val metadataType = if (type == MediaType.SERIES) "tv" else "movie"
    imdbId
        ?.takeIf { it.isNotBlank() }
        ?.let { imdb -> runCatching { metadataRepo.findByImdbId(imdb, metadataType) }.getOrNull() }
        ?.let { return it.withSelectedImdbRating(this) }

    if (title.isBlank()) return null
    val normalizedTitle = title.normalizeTvDetailLookupTitle()
    val searchResult = runCatching { metadataRepo.searchMulti(title, page = 1) }.getOrNull().orEmpty()
        .filter { it.type == type }
        .sortedWith(
            compareByDescending<MediaItem> { candidate ->
                if (candidate.title.normalizeTvDetailLookupTitle() == normalizedTitle) 1 else 0
            }.thenByDescending { candidate ->
                if (year != null && candidate.year == year) 1 else 0
            },
        )
        .firstOrNull()

    return searchResult?.let { found ->
        val foundId = found.tmdbId ?: found.id.toIntOrNull() ?: found.id.extractTmdbIdOrNull()
        if (foundId == null) null else found.copy(tmdbId = foundId)
    }
}

private fun String.normalizeTvDetailLookupTitle(): String =
    lowercase()
        .replace(Regex("""[^a-z0-9]+"""), " ")
        .trim()

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TvRoot(
    appLink: TorveAppLink? = null,
    onAppLinkConsumed: () -> Unit = {},
    inputFocusRecoveryNonce: Int = 0,
    onRequestExit: (() -> Unit)? = null,
) {
    LaunchedEffect(Unit) {
        com.torve.android.debug.AnrDebugLogger.log("STARTUP TvRoot composable entered")
    }
    val navController = rememberNavController()
    val context = LocalContext.current
    val rootFocusManager = LocalFocusManager.current
    val rootScope = rememberCoroutineScope()
    val backgroundWorkStatus by rememberTvBackgroundWorkStatus(context)

    // Cached Home starts preparing after local account restoration, alongside
    // appearance/Family screen setup, instead of waiting for this root to load.
    val deps by produceState<TvRootDependencies?>(initialValue = null) {
        val preparation = (context as? com.torve.android.TvMainActivity)?.startupPreparation
        value = preparation?.home?.await() ?: withContext(Dispatchers.IO) { loadTvRootDependencies() }
    }

    // Show a lightweight shell while singletons initialize on the background thread.
    if (deps == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(com.torve.android.ui.theme.Obsidian),
        )
        return
    }

    val metadataRepo = deps!!.metadataRepo
    val ratingsEnricher = deps!!.ratingsEnricher
    val preferencesRepository = deps!!.preferencesRepository
    val integrationSecretStore = deps!!.integrationSecretStore
    val watchlistViewModel = deps!!.watchlistViewModel
    LaunchedEffect(Unit) {
        withFrameNanos { }
        com.torve.android.debug.AnrDebugLogger.log("STARTUP TV browse dependencies ready")
    }
    val recommendationViewModel = deps!!.homeViewModel
    val recommendationState by recommendationViewModel.state.collectAsState()
    LaunchedEffect(recommendationViewModel) {
        if (com.torve.android.BuildConfig.STARTUP_METRICS) {
            launch {
                recommendationViewModel.state.collect { home ->
                    com.torve.android.debug.StartupMetrics.record("STARTUP home_state loading=${home.isLoading} shelves=${home.shelves.size} continue=${home.continueWatching.size} recs=${home.recommendedItems.size} watched=${home.recentlyWatched.size} addons=${home.addonShelves.size} custom=${home.customShelves.size} people=${home.popularActors.size + home.popularDirectors.size}")
                }
            }
            val family = org.koin.java.KoinJavaComponent.getKoin().get<com.torve.data.profile.FamilyControls>()
            family.state.collect { policy ->
                com.torve.android.debug.StartupMetrics.record("STARTUP family_state loaded=${policy.loaded} enabled=${policy.configuration.enabled}")
            }
        }
    }
    val watchProgressRepo = deps!!.watchProgressRepo
    val watchHistoryRepo = deps!!.watchHistoryRepo
    val syncCoordinator = deps!!.syncCoordinator
    val syncRepository = deps!!.syncRepository
    val settingsViewModel = deps!!.settingsViewModel
    com.torve.android.remote.TorveRemoteInputSurface()
    val settingsState by settingsViewModel.state.collectAsState()
    val jellyfinConfigured =
        settingsState.jellyfinServerUrl.isNotBlank() &&
            settingsState.jellyfinApiKey.isNotBlank()
    val subscriptionViewModel = deps!!.subscriptionViewModel
    val subscriptionRepository = deps!!.subscriptionRepository
    val authClient = deps!!.authClient
    val mediaFavoritesRepository = deps!!.mediaFavoritesRepository
    val transferRecoveryProvider = deps!!.transferRecoveryProvider
    val transferImportCompletionNotifier = deps!!.transferImportCompletionNotifier
    val tvAccountCoordinator = deps!!.accountCoordinator
    val providerHealthCoordinator = deps!!.healthCoordinator
    val providerHealthEntries by providerHealthCoordinator.entries.collectAsState()
    val providersNeedAttention = com.torve.android.tv.screens.providerAttentionEntries(providerHealthEntries).isNotEmpty()

    val authUser by authClient.authUserFlow.collectAsState()
    val mediaFavoritesState by mediaFavoritesRepository.state.collectAsState()
    val watchlistState by watchlistViewModel.state.collectAsState()
    val signedInUserId = authUser?.id?.takeIf { it.isNotBlank() }
    val activeProfileId by produceState("default", signedInUserId) {
        val profiles = org.koin.java.KoinJavaComponent.getKoin().get<com.torve.domain.repository.ProfileRepository>()
        val notifier = org.koin.java.KoinJavaComponent.getKoin().get<com.torve.presentation.settings.SettingsRefreshNotifier>()
        value = profiles.getActiveProfile()?.id ?: "default"
        notifier.events.collect { value = profiles.getActiveProfile()?.id ?: "default" }
    }
    val isSignedIn = signedInUserId != null
    val syncState by syncCoordinator.state.collectAsState()
    val subscriptionState by subscriptionViewModel.state.collectAsState()
    val accessTier = rememberEffectivePremiumAccessTier(
        subscriptionTier = subscriptionState.subscription?.tier,
        subscriptionIsPro = subscriptionState.isPro,
    )
    val tvPrefs = remember(context) {
        context.getSharedPreferences("tv_prefs", Context.MODE_PRIVATE)
    }
    val lastCredentialImportEpoch by transferImportCompletionNotifier.lastImportEpochMs.collectAsState()
    var credentialNudgeDismissed by rememberSaveable(signedInUserId) { mutableStateOf(false) }
    var showCredentialTransferNudge by rememberSaveable(signedInUserId) { mutableStateOf(false) }
    var lastTvChannelReloadAtMs by remember { mutableStateOf(0L) }
    val channelScreen = remember {
        TvDeferredFeature { org.koin.java.KoinJavaComponent.getKoin().get<ChannelsViewModel>() }
    }

    fun reloadTvChannelShell(
        reason: String,
        clearScreenCache: Boolean = false,
        dedupe: Boolean = true,
        stagedImport: Boolean = false,
        refreshSettings: Boolean = true,
    ) {
        val now = System.currentTimeMillis()
        if (dedupe && now - lastTvChannelReloadAtMs < TV_CHANNEL_RELOAD_DEDUPE_MS) {
            Log.d("TvRoot", "Skipping duplicate channel shell reload reason=$reason")
            return
        }
        lastTvChannelReloadAtMs = now
        if (clearScreenCache) {
            TvScreenCache.clearAccountScoped()
        }
        if (refreshSettings) {
            settingsViewModel.refreshSettings()
        }
        if (!settingsState.optionalAppFeatures.channels) return
        rootScope.launch(Dispatchers.IO) {
            runCatching {
                channelScreen.ifOpened { channelsViewModel ->
                    channelsViewModel.loadPlaylists(recoverEmptyCatalog = !stagedImport)
                    channelsViewModel.loadFavorites()
                }
            }
        }
    }

    val connectionsRestored by tvAccountCoordinator.connectionsRestored.collectAsState()
    LaunchedEffect(signedInUserId, lastCredentialImportEpoch, credentialNudgeDismissed, connectionsRestored) {
        showCredentialTransferNudge = false
        // The account may still be bringing the setup. Offering another device before that is wrong.
        if (signedInUserId == null || credentialNudgeDismissed || !connectionsRestored) return@LaunchedEffect
        delay(1_200L)
        val shouldShow = withContext(Dispatchers.IO) {
            runCatching { transferRecoveryProvider.snapshot().shouldShowRecoveryCard }
                .getOrDefault(false)
        }
        showCredentialTransferNudge = shouldShow
    }

    LaunchedEffect(lastCredentialImportEpoch) {
        if (lastCredentialImportEpoch <= 0L) return@LaunchedEffect
        PostSignInRefresh.enqueueAfterCredentialImport(context)
        reloadTvChannelShell(
            reason = "credential_import",
            clearScreenCache = true,
            stagedImport = true,
        )
    }

    /* ── Sub-route tracking (NavHost only handles details/player/see-all/sub-screens) ── */
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentSubRoute = navBackStackEntry?.destination?.route
    val isSubRouteActive = currentSubRoute != null && currentSubRoute != TvRoutes.SUB_NAV_START
    Log.d("TvRoot", "currentSubRoute=$currentSubRoute isSubRouteActive=$isSubRouteActive")
    val isPlayerRoute = currentSubRoute?.startsWith("tv_player") == true ||
        currentSubRoute?.startsWith("tv_live_player") == true
    val hideRailForIptv by TvIptvRailState.hideRail

    LaunchedEffect(watchlistState.snackbarMessage, isSubRouteActive) {
        val message = watchlistState.snackbarMessage?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        if (isSubRouteActive) return@LaunchedEffect
        val notificationType = if (watchlistState.mutationState is WatchlistMutationState.Error) {
            NotificationType.ERROR
        } else {
            NotificationType.SUCCESS
        }
        TvNotificationQueue.post(message, notificationType)
        watchlistViewModel.clearSnackbar()
    }

    /* ── Tab state ─────────────────────────────────────────────────────────────────────── */
    // The top tabs live outside the NavHost. Save the displayed tab in the
    // same Android task as the navigation stack and per-page TvFocusMemory.
    // Exit removes this task, so a new session still starts at Home.
    val tvActivity = context as? com.torve.android.TvMainActivity
    var selectedTopRoute by rememberSaveable { mutableStateOf(TvRoutes.HOME) }
    var highlightedTopRoute by remember { mutableStateOf(selectedTopRoute) }
    var confirmedTopRoute by remember { mutableStateOf(selectedTopRoute) }

    LaunchedEffect(selectedTopRoute, isSubRouteActive) {
        // Search/app links may open another destination without drawing Home.
        if (selectedTopRoute != TvRoutes.HOME || isSubRouteActive) {
            withFrameNanos { }
            (context.applicationContext as? com.torve.android.TorveApp)?.onTvUiReady()
            if (isSubRouteActive || (selectedTopRoute != TvRoutes.MOVIES && selectedTopRoute != TvRoutes.SHOWS)) {
                tvActivity?.revealStartup()
            }
        }
    }

    LaunchedEffect(selectedTopRoute, currentSubRoute) {
        AndroidDiagnosticsRecorder.recordScreen(currentSubRoute ?: selectedTopRoute)
    }

    // Cache LazyListState per route so scroll position survives tab switches.
    // TODO: pass per-route scroll states to individual screen composables (TvHomeScreen, etc.)
    //       once their signatures accept an external LazyListState parameter.
    val scrollStatesByRoute = remember { mutableMapOf<String, LazyListState>() }
    // Debounced rail navigation: focus changes only update highlightedTopRoute immediately.
    // The actual selectedTopRoute commit is delayed so rapid D-pad traversal doesn't trigger
    // expensive full-tab recompositions on every focus move.
    val navDebounceScope = rememberCoroutineScope()
    var pendingNavJob by remember { mutableStateOf<Job?>(null) }
    val serverLibrariesConfigured = settingsState.serverLibraryConfigured
    LaunchedEffect(serverLibrariesConfigured, settingsState.optionalAppFeaturesLoaded) {
        if (!settingsState.optionalAppFeaturesLoaded) return@LaunchedEffect
        if (
            !serverLibrariesConfigured &&
            (
                selectedTopRoute == TvRoutes.JELLYFIN ||
                    highlightedTopRoute == TvRoutes.JELLYFIN ||
                    confirmedTopRoute == TvRoutes.JELLYFIN
                )
        ) {
            pendingNavJob?.cancel()
            pendingNavJob = null
            selectedTopRoute = TvRoutes.LIBRARY
            highlightedTopRoute = TvRoutes.LIBRARY
            confirmedTopRoute = TvRoutes.LIBRARY
        }
    }
    var settingsDestination by rememberSaveable { mutableStateOf(TvSettingsDestination.MAIN) }
    var openSettingsToChannels by remember { mutableStateOf(false) }
    var channelSettingsEntryItemId by remember { mutableStateOf<String?>(null) }
    var settingsFromHome by remember { mutableStateOf(false) }
    LaunchedEffect(selectedTopRoute) {
        if (selectedTopRoute != TvRoutes.SETTINGS) {
            channelSettingsEntryItemId = null
            settingsFromHome = false
        }
    }
    var openSettingsToSubscription by remember { mutableStateOf(false) }
    var pendingSettingsAppLinkItemId by remember { mutableStateOf<String?>(null) }
    var canonicalSettingsEntryAction by remember { mutableStateOf<String?>(null) }
    var canonicalSettingsEntryNonce by remember { mutableIntStateOf(0) }
    var attentionShortcutNonce by remember { mutableIntStateOf(0) }
    var pendingUnlockFeature by remember { mutableStateOf<TvEntitledFeature?>(null) }
    var suppressBackToHome by remember { mutableStateOf(false) }
    val requestLifetimeUnlock: (TvEntitledFeature) -> Unit = remember {
        { feature -> pendingUnlockFeature = feature }
    }

    /* ── Focus state ───────────────────────────────────────────────────────────────────── */
    LaunchedEffect(syncState.blockedFeature) {
        val blockedFeature = syncState.blockedFeature ?: return@LaunchedEffect
        requestLifetimeUnlock(blockedFeature)
        syncCoordinator.clearBlockedFeature()
    }

    val railFocusRequester = remember { FocusRequester() }
    val headerPrimaryActionRequester = remember { FocusRequester() }
    val settingsMainEntryFocusRequester = remember { FocusRequester() }
    val settingsHomeLayoutCardRequester = remember { FocusRequester() }
    val settingsRatingsCardRequester = remember { FocusRequester() }
    val settingsPairedDevicesCardRequester = remember { FocusRequester() }
    val settingsActivatedDevicesCardRequester = remember { FocusRequester() }
    val homeLayoutEntryFocusRequester = remember { FocusRequester() }
    val ratingsEntryFocusRequester = remember { FocusRequester() }
    val pairedDevicesFocusRequester = remember { FocusRequester() }
    val activatedDevicesFocusRequester = remember { FocusRequester() }
    val settingsFocusStateMachine = rememberTvSettingsFocusStateMachine(key = "root_settings_focus_state", initialCategory = com.torve.android.tv.screens.TvSettingsCategory.CONNECTIONS)
    val settingsMainState = rememberSaveableStateHolder()
    val firstContentFocusByRoute = remember { mutableStateMapOf<String, FocusRequester>() }
    val lastFocusedContentByRoute = remember { mutableStateMapOf<String, FocusRequester>() }
    val focusHandlesByRoute = remember { mutableStateMapOf<String, TvScreenFocusHandle>() }
    val rememberedFocusOriginByRoute = remember { mutableStateMapOf<String, TvFocusOrigin>() }
    var contentFocusEpoch by remember { mutableIntStateOf(0) }
    var focusedContentRoute by remember { mutableStateOf<String?>(null) }
    var detailsContentHasFocus by remember { mutableStateOf(false) }
    val focusReturnStack = remember { mutableStateListOf<TvFocusBackStackEntry>() }
    var pendingFocusBackRestore by remember { mutableStateOf<TvFocusBackStackEntry?>(null) }
    var pendingContentEntryRoute by remember { mutableStateOf<String?>(null) }

    // Clear stale focus requesters and account-scoped in-memory data when auth changes.
    // Home is always composed, so its requesters survive across auth transitions
    // but point to nodes that were recomposed during the state change.
    LaunchedEffect(signedInUserId, activeProfileId) {
        firstContentFocusByRoute.clear()
        lastFocusedContentByRoute.clear()
        focusHandlesByRoute.clear()
        rememberedFocusOriginByRoute.clear()
        TvScreenCache.clearAccountScoped()
    }

    var handledDeviceRevocationForUser by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(
        signedInUserId,
        subscriptionState.hasEntitlement,
        subscriptionState.isDeviceActivated,
        subscriptionState.deviceBlockReason,
    ) {
        val userId = signedInUserId ?: return@LaunchedEffect
        if (handledDeviceRevocationForUser == userId) return@LaunchedEffect
        if (
            subscriptionState.hasEntitlement &&
            !subscriptionState.isDeviceActivated &&
            isRemoteDeviceRevocationReason(subscriptionState.deviceBlockReason)
        ) {
            handledDeviceRevocationForUser = userId
            tvAccountCoordinator.clearLocalAccountData(reason = "device_revoked")
            authClient.logout()
            TvNotificationQueue.post(
                context.getString(R.string.tv_notification_device_removed_data_cleared),
                NotificationType.ERROR,
            )
        }
    }

    LaunchedEffect(signedInUserId) {
        if (signedInUserId == null) return@LaunchedEffect
        while (true) {
            delay(TV_DEVICE_ACCESS_MONITOR_INTERVAL_MS)
            subscriptionViewModel.loadSubscription()
        }
    }

    var isRailExpanded by rememberSaveable { mutableStateOf(false) }
    var isRailFocused by rememberSaveable { mutableStateOf(true) }
    // Use the same persisted feature policy for the menu and mounted content.
    val topLevelRoutes = remember(settingsState.optionalAppFeatures, settingsState.optionalAppFeaturesLoaded, serverLibrariesConfigured) {
        com.torve.android.tv.nav.enabledTvNavigationRoutes(tvTopDestinations.map { it.route },
            settingsState.optionalAppFeatures, settingsState.optionalAppFeaturesLoaded, serverLibrariesConfigured,
            respectLivePreference = com.torve.android.tv.screens.fireSettings).toSet()
    }
    val visibleTopDestinations = tvTopDestinations.filter { it.route in topLevelRoutes }
    LaunchedEffect(settingsState.optionalAppFeaturesLoaded, settingsState.optionalAppFeatures.channels) {
        if (!settingsState.optionalAppFeaturesLoaded) return@LaunchedEffect
        if (settingsState.optionalAppFeatures.channels) {
            withContext(Dispatchers.IO) { com.torve.android.epg.EpgWarmupWorker.schedule(context) }
            reloadTvChannelShell("channels_enabled", refreshSettings = false)
        } else {
            withContext(Dispatchers.IO) {
                com.torve.android.epg.EpgWarmupWorker.cancel(context)
                channelScreen.ifOpened { it.stopBackgroundUpdates() }
            }
        }
    }
    LaunchedEffect(topLevelRoutes, selectedTopRoute, highlightedTopRoute, settingsState.optionalAppFeaturesLoaded) {
        if (!settingsState.optionalAppFeaturesLoaded && selectedTopRoute == TvRoutes.JELLYFIN) return@LaunchedEffect
        if (selectedTopRoute !in topLevelRoutes || highlightedTopRoute !in topLevelRoutes) {
            pendingNavJob?.cancel()
            pendingNavJob = null
            selectedTopRoute = TvRoutes.HOME
            highlightedTopRoute = TvRoutes.HOME
            confirmedTopRoute = TvRoutes.HOME
            pendingContentEntryRoute = TvRoutes.HOME
        }
    }
    // The menu is slim when focused and collapses when page content owns focus.
    // Keep the legacy expansion state false for callers that still accept it.
    LaunchedEffect(isRailFocused) {
        isRailExpanded = false
    }
    var focusedMediaItem by remember { mutableStateOf<MediaItem?>(null) }

    fun markContentFocused(route: String, requester: FocusRequester) {
        if (BuildConfig.DEBUG || BuildConfig.STARTUP_METRICS) com.torve.android.debug.AnrDebugLogger.log("INPUT contentFocus=$route")
        lastFocusedContentByRoute[route] = requester
        focusedContentRoute = route
        contentFocusEpoch += 1
        if (pendingContentEntryRoute == route) {
            pendingContentEntryRoute = null
        }
        val pendingBack = pendingFocusBackRestore
        val restoredStableOrigin = pendingBack?.origin?.let { origin ->
            focusHandlesByRoute[route]?.isOriginFocused(origin) == true
        } ?: true
        if (
            pendingBack?.route == route &&
            restoredStableOrigin
        ) {
            // Requester instances can change when a lazy row recomposes. Only
            // stable screen/row/item identity is authoritative here.
            pendingFocusBackRestore = null
            pendingContentEntryRoute = null
        }
    }
    val mediaFavoritesPrefKey = remember(signedInUserId) {
        signedInUserId?.let { "$TV_PREF_KEY_MEDIA_FAVORITES:$it" }
    }
    val legacyFavoriteMediaKeys = remember(mediaFavoritesPrefKey) {
        mediaFavoritesPrefKey
            ?.let { tvPrefs.getStringSet(it, emptySet())?.toSet() }
            ?: emptySet()
    }
    val favoriteMediaKeys = mediaFavoritesState.favoriteKeys
    val favoriteMediaItems = remember(mediaFavoritesState.items) {
        mediaFavoritesState.items.map { it.toMediaItem() }
    }

    LaunchedEffect(signedInUserId) {
        if (signedInUserId != null) {
            mediaFavoritesRepository.refresh(force = true)
        }
    }

    LaunchedEffect(mediaFavoritesPrefKey, legacyFavoriteMediaKeys) {
        val prefKey = mediaFavoritesPrefKey ?: return@LaunchedEffect
        if (legacyFavoriteMediaKeys.isEmpty()) return@LaunchedEffect
        val items = withContext(Dispatchers.IO) {
            legacyFavoriteMediaKeys
                .filterNot { it in favoriteMediaKeys }
                .mapNotNull { it.toLegacyFavoriteMediaRefOrNull() }
                .mapNotNull { ref ->
                    runCatching {
                        metadataRepo.getDetail(
                            type = if (ref.type == MediaType.SERIES) "tv" else "movie",
                            id = ref.tmdbId,
                        )
                    }.getOrNull()
                }
        }
        items.forEach { mediaFavoritesRepository.addFavorite(it) }
        tvPrefs.edit().remove(prefKey).apply()
    }
    val progressByMediaId = remember { mutableStateMapOf<String, Float>() }
    var hiddenContinueWatchingKeys by remember(signedInUserId, activeProfileId) { mutableStateOf(emptySet<String>()) }

    /* ── Clearlogo cache: lazy-fetch logos for focused browse items ─────────────────── */
    val logoCache = remember { mutableStateMapOf<String, String?>() }
    val logoLoadingByKey = remember { mutableStateMapOf<String, Boolean>() }
    // Keep misses briefly, so missing artwork can use a text fallback without
    // treating an unfinished lookup (including IMDb-only titles) as a miss.
    val heroLogoCheckedAt = remember { mutableStateMapOf<String, Long>() }
    val heroDetailCache = remember(settingsState.personalDataUserId, settingsState.appLanguage) {
        mutableStateMapOf<String, MediaItem?>()
    }
    var lastBrowseFocusKey by remember { mutableStateOf<String?>(null) }

    val onBrowseMediaFocused: (MediaItem) -> Unit = remember(logoCache, logoLoadingByKey) {
        onFocus@{ item ->
            val tmdbId = item.tvPreviewTmdbId()
            val focusItem = withCachedTvBrowsePreviewEnrichment(
                if (tmdbId != null && item.tmdbId == null) item.copy(tmdbId = tmdbId) else item,
            )
            // Rails can already contain asynchronously enriched IMDb ratings.
            // Publish that richer representation so the featured hero keeps it
            // when focus moves from the poster back to the navigation rail.
            cacheTvBrowsePreviewEnrichedItem(focusItem)
            val focusKey = tmdbId?.let { "${focusItem.type}:$it" } ?: "${focusItem.type}:${focusItem.id}"
            if (focusKey == lastBrowseFocusKey) {
                val current = focusedMediaItem ?: return@onFocus
                val ratingsByKey = focusItem.ratings?.let { ratings ->
                    focusItem.ratingEnrichmentLookupKeys().associateWith { ratings }
                }.orEmpty()
                val refreshed = current.withEnrichedRatingsFrom(ratingsByKey).copy(
                    tmdbId = current.tmdbId ?: focusItem.tmdbId,
                    imdbId = current.imdbId ?: focusItem.imdbId,
                    rating = current.rating ?: focusItem.rating,
                    posterUrl = current.posterUrl?.takeIf { it.isNotBlank() } ?: focusItem.posterUrl,
                    backdropUrl = current.backdropUrl?.takeIf { it.isNotBlank() } ?: focusItem.backdropUrl,
                    logoUrl = current.logoUrl?.takeIf { it.isNotBlank() } ?: focusItem.logoUrl,
                    overview = current.overview?.takeIf { it.isNotBlank() } ?: focusItem.overview,
                )
                if (refreshed != current) focusedMediaItem = refreshed
                cacheTvBrowsePreviewEnrichedItem(refreshed)
                return@onFocus
            }
            lastBrowseFocusKey = focusKey
            if (tmdbId == null) {
                focusedMediaItem = focusItem
            } else {
                val cacheKey = "${focusItem.type}:$tmdbId"
                when {
                    !focusItem.logoUrl.isNullOrBlank() -> {
                        focusedMediaItem = focusItem
                        logoCache[cacheKey] = focusItem.logoUrl
                        logoLoadingByKey.remove(cacheKey)
                    }
                    logoCache.containsKey(cacheKey) -> {
                        focusedMediaItem = logoCache[cacheKey]?.let { logoUrl ->
                            focusItem.copy(logoUrl = logoUrl)
                        } ?: focusItem
                        logoLoadingByKey.remove(cacheKey)
                    }
                    else -> {
                        focusedMediaItem = focusItem
                        // Mark immediately so the panel can avoid text-first flash.
                        logoLoadingByKey[cacheKey] = true
                    }
                }
            }
        }
    }

    LaunchedEffect(focusedMediaItem?.type, focusedMediaItem?.id, recommendationState.addonShelves) {
        val item = focusedMediaItem ?: return@LaunchedEffect
        val known = withContext(Dispatchers.Default) {
            val imdb = item.imdbId ?: item.id.extractImdbIdOrNull()
            val title = item.title.substringBefore(" - S").trim()
            recommendationViewModel.state.value.addonShelves.asSequence().flatMap { it.items.asSequence() }
                .filter { candidate -> candidate.type == item.type && (
                    (item.tmdbId != null && candidate.tmdbId == item.tmdbId) ||
                    (imdb != null && (candidate.imdbId == imdb || candidate.id == imdb)) ||
                    (candidate.title.equals(title, ignoreCase = true) &&
                        (item.tmdbId == null || candidate.tmdbId == null || candidate.tmdbId == item.tmdbId) &&
                        (item.year == null || candidate.year == null || candidate.year == item.year))) }
                .fold(item) { merged, candidate -> merged.withTvHeroDetail(candidate) }
        }
        val current = focusedMediaItem
        if (current?.id == item.id && current.type == item.type && known != item) {
            focusedMediaItem = current.withTvHeroDetail(known)
            focusedMediaItem?.let(::cacheTvBrowsePreviewEnrichedItem)
        }
    }

    LaunchedEffect(focusedMediaItem?.type, focusedMediaItem?.id) {
        val item = focusedMediaItem ?: return@LaunchedEffect
        val initialTmdbId = item.tvPreviewTmdbId()
        val initialKey = "${item.type}:${initialTmdbId ?: item.id}"
        logoLoadingByKey[initialKey] = true
        try {
            delay(180)
            val detail = withContext(Dispatchers.IO) {
                val type = if (item.type == MediaType.MOVIE) "movie" else "tv"
                val id = initialTmdbId ?: (item.imdbId ?: item.id.extractImdbIdOrNull())?.let {
                    metadataRepo.findByImdbId(it, preferredType = type)?.tmdbId
                } ?: return@withContext null
                heroDetailCache["${item.type}:$id"] ?: metadataRepo.getDetail(type, id)
            } ?: return@LaunchedEffect
            val id = detail.tmdbId ?: initialTmdbId ?: return@LaunchedEffect
            val cacheKey = "${item.type}:$id"
            heroDetailCache[cacheKey] = detail
            detail.logoUrl?.takeIf { it.isNotBlank() }?.let { logoCache[cacheKey] = it }
            val current = focusedMediaItem
            if (current?.id == item.id && current.type == item.type) {
                // Keep the saved playback identity, including IMDb and calendar episode IDs.
                focusedMediaItem = current.withTvHeroDetail(detail)
                focusedMediaItem?.let(::cacheTvBrowsePreviewEnrichedItem)
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A transient provider failure must not become a permanent missing-logo result.
        } finally {
            logoLoadingByKey.remove(initialKey)
        }
    }

    /* ── Notification + sync state ─────────────────────────────────────────────────────── */
    LaunchedEffect(signedInUserId, activeProfileId) {
        progressByMediaId.clear()
        if (!isSignedIn) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            buildMap {
                runCatching { watchProgressRepo.getAllProgress() }.getOrDefault(emptyList()).forEach { entry ->
                    val ratio = if (entry.isWatched(TV_CONTEXT_WATCHED_THRESHOLD)) {
                        entry.progressPercent.coerceIn(TV_CONTEXT_WATCHED_THRESHOLD, 1f)
                    } else {
                        entry.progressPercent.coerceIn(0f, TV_CONTEXT_WATCHED_THRESHOLD - 0.001f)
                    }
                    put(entry.mediaId, ratio)
                }
                runCatching { watchHistoryRepo.getAll() }.getOrDefault(emptyList()).forEach { entry ->
                    if (entry.seasonNumber == null && entry.episodeNumber == null) {
                        put(entry.mediaId, TV_CONTEXT_WATCHED_THRESHOLD)
                        entry.mediaId.toIntOrNull()?.let { put("tmdb:$it", TV_CONTEXT_WATCHED_THRESHOLD) }
                    }
                }
            }
        }
        val recentEdits = progressByMediaId.toMap()
        androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
            progressByMediaId.putAll(loaded)
            progressByMediaId.putAll(recentEdits)
        }
    }

    var searchSeedQuery by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(signedInUserId, activeProfileId) {
        if (!isSignedIn) return@LaunchedEffect
        suspend fun reloadVisibility() {
            try { hiddenContinueWatchingKeys = watchProgressRepo.getContinueWatchingHiddenKeys() }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { /* Preserve the last known visibility while storage recovers. */ }
        }
        reloadVisibility()
        watchProgressRepo.progressChanges.collect {
            reloadVisibility()
        }
    }
    var activeNotification by remember { mutableStateOf<TvNotification?>(null) }

    // ── Restore progress banner (non-blocking) ──
    val restoreProgress by tvAccountCoordinator.restoreProgress.collectAsState()
    LaunchedEffect(restoreProgress.message) {
        val msg = restoreProgress.message
        if (msg.isNotBlank() && restoreProgress.phase != com.torve.presentation.session.RestorePhase.IDLE) {
            TvNotificationQueue.post(msg)
        }
    }

    var previousProfileId by remember(signedInUserId) { mutableStateOf(activeProfileId) }
    LaunchedEffect(activeProfileId) {
        if (previousProfileId != activeProfileId) {
            previousProfileId = activeProfileId
            focusedMediaItem = null
            org.koin.java.KoinJavaComponent.getKoin().get<com.torve.presentation.home.HomeViewModel>().refreshForProfile()
            watchlistViewModel.loadWatchlist()
            settingsViewModel.refreshForProfile()
            reloadTvChannelShell("profile_switch", clearScreenCache = true, dedupe = false, refreshSettings = false)
            runCatching { tvAccountCoordinator.onProfileChanged() }
            settingsViewModel.refreshSettings()
        }
    }

    LaunchedEffect(restoreProgress.phase, signedInUserId) {
        if (signedInUserId == null) return@LaunchedEffect
        if (
            restoreProgress.phase == com.torve.presentation.session.RestorePhase.COMPLETED ||
            restoreProgress.phase == com.torve.presentation.session.RestorePhase.COMPLETED_WITH_ERRORS
        ) {
            syncCoordinator.refreshDevices()
            subscriptionViewModel.loadSubscription()
        }
    }

    /* ── For focus restoration when returning from sub-routes ───────────────────────────── */
    var rootHasFocus by remember { mutableStateOf(false) }
    var focusRestoreTrigger by remember { mutableStateOf(0) }
    var foregroundFocusRestoreTrigger by remember { mutableIntStateOf(0) }
    var appWasPaused by remember { mutableStateOf(false) }
    var subRouteFocusEpoch by remember { mutableIntStateOf(0) }
    var railInteractionEpoch by remember { mutableStateOf(0) }
    var contentEntryRequestNonce by remember { mutableIntStateOf(0) }
    var pendingPlaybackFocusRestoreRoute by remember { mutableStateOf<String?>(null) }
    var playbackFocusRestoreRequestNonce by remember { mutableIntStateOf(0) }
    var iptvPlaybackReturnChannel by remember(signedInUserId, activeProfileId) { mutableStateOf<Channel?>(null) }
    var pendingRailEntryRoute by remember { mutableStateOf<String?>(null) }
    var pendingRailEntryRequestNonce by remember { mutableIntStateOf(0) }
    var restoreSidebar by remember {
        mutableStateOf(tvActivity?.restoringTask == true && isRailFocused && !isSubRouteActive)
    }
    var pendingSettingsSubpageEntryRoute by remember { mutableStateOf<String?>(null) }
    var pendingSettingsDestinationReturnItemId by remember { mutableStateOf<String?>(null) }
    var pendingPandaSetupReturnSettingsItemId by remember { mutableStateOf<String?>(null) }
    var pendingAutomationConnectionReturnItemId by remember { mutableStateOf<String?>(null) }
    var homeLayoutEntryReady by remember { mutableStateOf(false) }
    var ratingsEntryReady by remember { mutableStateOf(false) }
    var focusedSettingsSubpageEntryRoute by remember { mutableStateOf<String?>(null) }
    val settingsEntryRequester = when (settingsDestination) {
        TvSettingsDestination.MAIN -> firstContentFocusByRoute[TvRoutes.SETTINGS] ?: settingsMainEntryFocusRequester
        TvSettingsDestination.PAIRED_DEVICES -> pairedDevicesFocusRequester
        TvSettingsDestination.ACTIVATED_DEVICES -> activatedDevicesFocusRequester
    }
    val pendingSettingsModalRestoreToken = settingsFocusStateMachine.pendingRestore?.restoreToken
    var previousSelectedTopRoute by remember { mutableStateOf(selectedTopRoute) }
    var previousSettingsDestination by remember { mutableStateOf(settingsDestination) }
    var previousIsRailFocused by remember { mutableStateOf(isRailFocused) }
    var backgroundWorkWasVisible by remember { mutableStateOf(false) }
    var suppressNextSeeAllReturnFocusRestore by remember { mutableStateOf(false) }

    fun registerFirstContentFocus(route: String, requester: FocusRequester) {
        val changed = firstContentFocusByRoute[route] !== requester
        firstContentFocusByRoute[route] = requester
        if (
            changed &&
            pendingContentEntryRoute == route &&
            rememberedFocusOriginByRoute[route] == null
        ) {
            contentEntryRequestNonce += 1
            focusRestoreTrigger++
        }
        if (changed && pendingPlaybackFocusRestoreRoute == route) {
            playbackFocusRestoreRequestNonce += 1
        }
    }

    fun registerTopLevelFocusHandle(route: String, handle: TvScreenFocusHandle?) {
        if (handle == null) {
            focusHandlesByRoute[route]
                ?.captureFocusedOrigin()
                ?.let { rememberedFocusOriginByRoute[route] = it }
            focusHandlesByRoute.remove(route)
            return
        }
        focusHandlesByRoute[route] = handle
        if (pendingContentEntryRoute == route) {
            val rememberedOrigin = rememberedFocusOriginByRoute[route]
            if (rememberedOrigin != null) {
                handle.requestRestore(rememberedOrigin, "destination_reentry")
            } else {
                contentEntryRequestNonce += 1
                focusRestoreTrigger++
            }
        }
    }

    fun unregisterDestinationFocus(route: String) {
        focusHandlesByRoute[route]
            ?.captureFocusedOrigin()
            ?.let { rememberedFocusOriginByRoute[route] = it }
        firstContentFocusByRoute.remove(route)
        lastFocusedContentByRoute.remove(route)
        focusHandlesByRoute.remove(route)
        if (focusedContentRoute == route) focusedContentRoute = null
    }

    val pendingPlaybackLastRequester = pendingPlaybackFocusRestoreRoute?.let(lastFocusedContentByRoute::get)
    val pendingPlaybackFirstRequester = pendingPlaybackFocusRestoreRoute?.let(firstContentFocusByRoute::get)

    LaunchedEffect(currentSubRoute) {
        if (currentSubRoute?.startsWith("tv_details/") != true) {
            detailsContentHasFocus = false
        }
    }

    // The background-playback card is a conditional focus owner. Once it is
    // stopped or exited, verify that the destination surface actually reports
    // focus before completing restoration. requestFocus() merely being accepted
    // is not proof: the requester may point to a detached lazy item.
    LaunchedEffect(
        playbackFocusRestoreRequestNonce,
        pendingPlaybackFocusRestoreRoute,
        pendingPlaybackLastRequester,
        pendingPlaybackFirstRequester,
        currentSubRoute,
        isSubRouteActive,
    ) {
        if (playbackFocusRestoreRequestNonce == 0) return@LaunchedEffect
        val focusRoute = pendingPlaybackFocusRestoreRoute ?: return@LaunchedEffect
        val routeReady = when {
            focusRoute == TvRoutes.DETAILS -> currentSubRoute?.startsWith("tv_details/") == true
            focusRoute in topLevelRoutes -> !isSubRouteActive && selectedTopRoute == focusRoute
            else -> currentSubRoute == focusRoute
        }
        if (!routeReady) return@LaunchedEffect
        if (focusRoute == TvRoutes.DETAILS) {
            // Details owns logical Play/episode restoration because its focus
            // requesters are recreated across the player destination.
            Log.d("TvFocusRestore", "playback_return_delegated route=$focusRoute")
            return@LaunchedEffect
        }

        val candidates = listOfNotNull(
            lastFocusedContentByRoute[focusRoute],
            firstContentFocusByRoute[focusRoute],
        ).distinct()
        for (requester in candidates) {
            val contentEpochBefore = contentFocusEpoch
            val subRouteEpochBefore = subRouteFocusEpoch
            runCatching { requester.requestFocus() }
            kotlinx.coroutines.yield()
            withFrameNanos { }
            if (
                didPlaybackReturnFocusReachContent(
                    focusRoute = focusRoute,
                    destinationHasFocus = if (focusRoute == TvRoutes.DETAILS) {
                        detailsContentHasFocus
                    } else {
                        rootHasFocus && !isRailFocused && focusedContentRoute == focusRoute
                    },
                    contentFocusEpochBefore = contentEpochBefore,
                    contentFocusEpochAfter = contentFocusEpoch,
                    focusedContentRoute = focusedContentRoute,
                    subRouteFocusEpochBefore = subRouteEpochBefore,
                    subRouteFocusEpochAfter = subRouteFocusEpoch,
                )
            ) {
                pendingPlaybackFocusRestoreRoute = null
                pendingContentEntryRoute = null
                return@LaunchedEffect
            }
        }

        // Target registration or destination readiness will restart this
        // single-shot effect. Do not redirect focus to the hidden/global rail.
        Log.d(
            "TvFocusRestore",
            "playback_return_pending route=$focusRoute candidates=${candidates.size}",
        )
    }

    // External TV apps (for example YouTube trailer playback) take window focus
    // without changing our navigation route. Compose can keep its internal focus
    // marker in that case even though the activity returns with no usable D-pad
    // target. Track a real pause/resume round-trip and explicitly restore the
    // active surface instead of relying on the lost-focus watchdog, which is
    // intentionally disabled while a sub-route such as Details owns the screen.
    val lifecycleOwner = LocalLifecycleOwner.current
    val requestLifecycleState by lifecycleOwner.lifecycle.currentStateFlow.collectAsState()
    LaunchedEffect(signedInUserId, activeProfileId, requestLifecycleState, settingsState.optionalAppFeatures.arrStack) {
        if (signedInUserId == null || !settingsState.optionalAppFeatures.arrStack ||
            !requestLifecycleState.isAtLeast(Lifecycle.State.RESUMED)) {
            if (!settingsState.optionalAppFeatures.arrStack) TvNotificationQueue.clear("library_request")
            return@LaunchedEffect
        }
        val requestMonitor = withContext(Dispatchers.IO) {
            org.koin.java.KoinJavaComponent.getKoin().get<com.torve.presentation.library.LibraryRequestMonitor>()
        }
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            val notices = requestMonitor.poll()
            for (notice in notices) {
                TvNotificationQueue.post(notice.message,
                    if (notice.available) NotificationType.SUCCESS else NotificationType.ERROR,
                    tag = "library_request",
                    durationMs = 6_000L)
                requestMonitor.acknowledge(notice.key)
                delay(6_000L)
            }
            delay(30_000L)
        }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> appWasPaused = true
                Lifecycle.Event.ON_RESUME -> {
                    if (appWasPaused) {
                        appWasPaused = false
                        foregroundFocusRestoreTrigger += 1
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(foregroundFocusRestoreTrigger) {
        if (foregroundFocusRestoreTrigger == 0 || showCredentialTransferNudge) {
            return@LaunchedEffect
        }
        if (isPlayerRoute) return@LaunchedEffect
        // A live window normally retains the precise button, card or sidebar
        // destination. Re-entering the page here would move focus to its start.
        if (rootHasFocus) return@LaunchedEffect
        val destinationRoute = navController.currentDestination?.route
        if (destinationRoute?.startsWith("tv_details/") == true) {
            pendingPlaybackFocusRestoreRoute = TvRoutes.DETAILS
            playbackFocusRestoreRequestNonce += 1
        } else if (!isSubRouteActive && isRailFocused) {
            pendingRailEntryRoute = selectedTopRoute
            pendingRailEntryRequestNonce++
        } else if (!isSubRouteActive) {
            pendingContentEntryRoute = selectedTopRoute
            contentEntryRequestNonce += 1
            focusRestoreTrigger++
        }
    }

    LaunchedEffect(inputFocusRecoveryNonce) {
        if (inputFocusRecoveryNonce == 0 || isPlayerRoute || isSubRouteActive || showCredentialTransferNudge) return@LaunchedEffect
        // Swallowing a transient Compose focus exception protects the
        // process, but must also rebuild its usable remote-input target.
        val handle = focusHandlesByRoute[selectedTopRoute]
        val origin = pendingFocusBackRestore?.origin
            ?: handle?.captureFocusedOrigin()
            ?: rememberedFocusOriginByRoute[selectedTopRoute]
        runCatching { rootFocusManager.clearFocus(force = true) }
        if (handle != null && origin != null) {
            handle.requestRestore(origin, "input_dispatch_recovery")
        } else {
            pendingContentEntryRoute = selectedTopRoute
            contentEntryRequestNonce += 1
            focusRestoreTrigger += 1
        }
    }

    LaunchedEffect(backgroundWorkStatus.visible) {
        if (backgroundWorkWasVisible && !backgroundWorkStatus.visible) {
            runCatching { settingsViewModel.refreshSettings() }
            val asksForCountries = withContext(Dispatchers.IO) {
                runCatching {
                    val channels = org.koin.java.KoinJavaComponent.getKoin().get<com.torve.domain.repository.ChannelRepository>()
                    channels.getPlaylistSummaries().any { channels.awaitsCountryChoice(it.id) }
                }.getOrDefault(false)
            }
            // The question belongs to the import, so ask it without waiting for Live TV to be opened.
            if (asksForCountries) channelScreen.get()
            reloadTvChannelShell(reason = "background_cache_ready", clearScreenCache = false,
                dedupe = false, refreshSettings = false)
        }
        backgroundWorkWasVisible = backgroundWorkStatus.visible
    }

    var previouslySignedIn by remember { mutableStateOf(isSignedIn) }
    LaunchedEffect(signedInUserId) {
        progressByMediaId.clear()
        focusedMediaItem = null
        if (!isSignedIn && previouslySignedIn) {
            pendingNavJob?.cancel()
            pendingNavJob = null
            pendingFocusBackRestore = null
            pendingRailEntryRoute = null
            pendingSettingsSubpageEntryRoute = null
            pendingPandaSetupReturnSettingsItemId = null
            selectedTopRoute = TvRoutes.HOME
            highlightedTopRoute = TvRoutes.HOME
            confirmedTopRoute = TvRoutes.HOME
            pendingContentEntryRoute = if (isRailFocused) null else TvRoutes.HOME
            settingsDestination = TvSettingsDestination.MAIN
            navController.popBackStack(TvRoutes.SUB_NAV_START, inclusive = false)
        }
        previouslySignedIn = isSignedIn
    }

    val contentTopRoute = selectedTopRoute
    // Keep hero work tied to the committed content route. Highlighting several
    // rail destinations in quick succession must not start full-screen image
    // decodes and metadata requests for every transient focus target.
    val heroPreviewRoute = selectedTopRoute
    val heroRoutes = remember {
        setOf(TvRoutes.HOME, TvRoutes.MOVIES, TvRoutes.SHOWS, TvRoutes.LIBRARY)
    }
    val showRail = !isPlayerRoute && !isSubRouteActive
    val showHero = !isPlayerRoute && !isSubRouteActive && heroPreviewRoute in heroRoutes &&
        when (heroPreviewRoute) { TvRoutes.MOVIES -> settingsState.moviesHeroEnabled; TvRoutes.SHOWS -> settingsState.showsHeroEnabled; else -> true }
    val showInfoPanel = false
    val focusedLogoKey = focusedMediaItem?.tmdbId?.let { tmdbId ->
        focusedMediaItem?.let { item -> "${item.type}:$tmdbId" }
    }
    val focusedLogoLookupInFlight = focusedLogoKey?.let { key ->
        logoLoadingByKey[key] == true
    } ?: false
    val focusedLogoLookupResolved = focusedLogoKey?.let { key ->
        logoCache.containsKey(key)
    } ?: true
    val suppressRailForSettingsSubpageEntry = shouldSuppressRailForSettingsSubpageEntry(
        pendingRoute = pendingSettingsSubpageEntryRoute,
        currentSubRoute = currentSubRoute,
    )

    LaunchedEffect(
        pendingSettingsSubpageEntryRoute,
        currentSubRoute,
        homeLayoutEntryReady,
        ratingsEntryReady,
        focusedSettingsSubpageEntryRoute,
    ) {
        val pendingRoute = pendingSettingsSubpageEntryRoute ?: return@LaunchedEffect
        if (currentSubRoute != pendingRoute) return@LaunchedEffect
        val (requester, isReady) = when (pendingRoute) {
            TvRoutes.HOME_LAYOUT -> homeLayoutEntryFocusRequester to homeLayoutEntryReady
            TvRoutes.RATINGS_SETTINGS -> ratingsEntryFocusRequester to ratingsEntryReady
            else -> return@LaunchedEffect
        }
        if (!isReady) return@LaunchedEffect

        repeat(15) {
            withFrameNanos { }
            delay(50)
            if (currentSubRoute != pendingRoute) return@LaunchedEffect
            runCatching { requester.requestFocus() }
            withFrameNanos { }
            if (focusedSettingsSubpageEntryRoute == pendingRoute) {
                pendingSettingsSubpageEntryRoute = null
                pendingContentEntryRoute = null
                return@LaunchedEffect
            }
        }

        Log.w("TvSettingsFocus", "subpage_entry_focus_failed route=$pendingRoute")
    }

    LaunchedEffect(selectedTopRoute, currentSubRoute, pendingSettingsSubpageEntryRoute) {
        val pendingRoute = pendingSettingsSubpageEntryRoute ?: return@LaunchedEffect
        val subRouteChangedAway = currentSubRoute != null &&
            currentSubRoute != TvRoutes.SUB_NAV_START &&
            currentSubRoute != pendingRoute
        if (selectedTopRoute != TvRoutes.SETTINGS || subRouteChangedAway) {
            pendingSettingsSubpageEntryRoute = null
        }
    }

    /* ── Focus restore: destination-owned, registration-driven handoff ────────────── */
    LaunchedEffect(focusRestoreTrigger, showCredentialTransferNudge) {
        if (focusRestoreTrigger == 0) return@LaunchedEffect
        if (showCredentialTransferNudge) return@LaunchedEffect
        if (!shouldRunRootContentFocusRestore(currentSubRoute, isSubRouteActive)) {
            Log.d("TvFocusRestore", "root_focus_restore_suppressed subRouteOwnsFocus=$currentSubRoute")
            return@LaunchedEffect
        }
        val restoreRailEpoch = railInteractionEpoch
        if (pendingFocusBackRestore != null) {
            Log.d("TvFocusRestore", "root_focus_restore_suppressed pendingBackRestore=${pendingFocusBackRestore?.route}")
            return@LaunchedEffect
        }
        if (pendingSettingsSubpageEntryRoute != null) {
            Log.d("TvSettingsFocus", "root_focus_restore_suppressed pendingSubpageRoute=$pendingSettingsSubpageEntryRoute")
            return@LaunchedEffect
        }
        if (isRailFocused && pendingContentEntryRoute == null) {
            Log.d("TvSettingsFocus", "root_focus_restore_suppressed railOwnsFocus=true")
            return@LaunchedEffect
        }
        if (selectedTopRoute == TvRoutes.SETTINGS && pendingSettingsModalRestoreToken != null) {
            Log.d("TvSettingsFocus", "root_focus_restore_suppressed pendingToken=$pendingSettingsModalRestoreToken")
            return@LaunchedEffect
        }
        if (selectedTopRoute == TvRoutes.SETTINGS && (channelSettingsEntryItemId != null || settingsFromHome)) {
            Log.d("TvSettingsFocus", "root_focus_restore_suppressed channelSettingsOwnsFocus=true")
            return@LaunchedEffect
        }
        val requestedTopRoute = pendingContentEntryRoute
        if (requestedTopRoute in topLevelRoutes && requestedTopRoute != selectedTopRoute) {
            Log.d(
                "TvFocusRestore",
                "content_entry_cancelled staleRoute=$requestedTopRoute active=$selectedTopRoute",
            )
            pendingContentEntryRoute = null
            return@LaunchedEffect
        }
        // One single-shot attempt. Registration of a newly composed target
        // re-arms the contract without timing guesses.
        val delays = listOf(0L)
        for (waitMs in delays) {
            delay(waitMs)
            if (isRailFocused && railInteractionEpoch != restoreRailEpoch) {
                Log.d("TvFocusRestore", "root_focus_restore_cancelled railInteractionEpochChanged")
                return@LaunchedEffect
            }
            if (isRailFocused && pendingContentEntryRoute == null) {
                Log.d("TvFocusRestore", "root_focus_restore_cancelled railOwnsFocus=true")
                return@LaunchedEffect
            }
            val activeRoute = resolveContentEntryRoute(
                pendingContentEntryRoute = pendingContentEntryRoute,
                currentSubRoute = currentSubRoute,
                isSubRouteActive = isSubRouteActive,
                isRailFocused = isRailFocused,
                confirmedTopRoute = confirmedTopRoute,
                selectedTopRoute = selectedTopRoute,
            )
            // IPTV scrolls its saved group into view before taking focus from the rail.
            if (activeRoute == TvRoutes.IPTV && isRailFocused) return@LaunchedEffect
            // Stop retrying as soon as the active surface has reported focus,
            // even when this restore run did not start with an explicit
            // pending route. Otherwise a successful details-screen entry can
            // leave delayed root retries alive; one of those retries can steal
            // focus from a source modal opened immediately afterward.
            if (
                shouldStopContentFocusRestore(
                    activeRoute = activeRoute,
                    focusedContentRoute = focusedContentRoute,
                    contentOwnsFocus = rootHasFocus && !isRailFocused,
                )
            ) {
                pendingContentEntryRoute = null
                return@LaunchedEffect
            }
            val settingsCandidates = if (activeRoute == TvRoutes.SETTINGS) {
                orderedSettingsEntryCandidates(
                    settingsEntryRequester = settingsEntryRequester,
                    settingsMainEntryFocusRequester = settingsMainEntryFocusRequester,
                    firstContentFocusRequester = firstContentFocusByRoute[TvRoutes.SETTINGS],
                )
            } else {
                if (activeRoute == TvRoutes.HOME && isRailFocused && pendingContentEntryRoute == TvRoutes.HOME) {
                    // Enter Home at the banner. Returning from details still restores its origin.
                    listOfNotNull(firstContentFocusByRoute[activeRoute], lastFocusedContentByRoute[activeRoute])
                } else {
                    listOfNotNull(
                        lastFocusedContentByRoute[activeRoute],
                        firstContentFocusByRoute[activeRoute],
                    )
                }
            }
            val candidates = settingsCandidates
            for (candidate in candidates) {
                try {
                    val beforeEpoch = contentFocusEpoch
                    candidate.requestFocus()
                    // Wait a frame, then verify a content node reported focus.
                    kotlinx.coroutines.yield()
                    withFrameNanos { }
                    if (contentFocusEpoch != beforeEpoch && focusedContentRoute == activeRoute) {
                        pendingContentEntryRoute = null
                        return@LaunchedEffect
                    }
                } catch (_: Throwable) { }
            }
            // A missing target remains pending until its destination registers.
        }
        // A newly selected destination may not be composed yet. Its focus
        // target registration restarts this single-shot restoration. Keep the
        // pending owner instead of silently redirecting focus to Home/the rail.
        Log.d(
            "TvFocusRestore",
            "content_entry_pending route=$pendingContentEntryRoute",
        )
    }

    // ScreenPart: see its comment. The contents are not indented, to keep the history readable.
    ScreenPart {
    /* ── Focus watchdog: re-arm the active destination contract ───────────────────── */
    // Reduced polling frequency from 250+150ms to 1500+500ms to lower CPU overhead.
    // Focus is typically restored by the focusRestoreTrigger LaunchedEffect above;
    // this watchdog is only for edge cases where focus escapes entirely.
    LaunchedEffect(Unit) {
        while (true) {
            delay(1500)
            if (showCredentialTransferNudge) continue
            if (isPlayerRoute || isSubRouteActive || rootHasFocus || selectedTopRoute == TvRoutes.SETTINGS) continue
            delay(500)
            if (showCredentialTransferNudge) continue
            if (isSubRouteActive || rootHasFocus || selectedTopRoute == TvRoutes.SETTINGS) continue
            Log.d("TvFocusWatchdog", "Focus lost — re-arming destination=$selectedTopRoute")
            com.torve.android.debug.AnrDebugLogger.log(
                "FOCUS_WATCHDOG fired — re-arming destination=$selectedTopRoute",
            )
            if (pendingPlaybackFocusRestoreRoute != null || pendingContentEntryRoute != null) continue
            pendingContentEntryRoute = selectedTopRoute
            contentEntryRequestNonce += 1
            focusRestoreTrigger++
        }
    }

    /* ── Sub-route transitions trigger focus restore ───────────────────────────────── */
    LaunchedEffect(isSubRouteActive) {
        if (restoreSidebar) {
            restoreSidebar = false
            if (!isSubRouteActive) {
                pendingRailEntryRoute = selectedTopRoute
                pendingRailEntryRequestNonce++
                return@LaunchedEffect
            }
        }
        if (isSubRouteActive) {
            // A keep-alive top-level tab retains its last route marker while
            // hidden. It no longer physically owns focus, so clear the marker
            // before the sub-route takes over. Otherwise Back can mistake this
            // stale value for a successful restore and leave focus on the rail.
            focusedContentRoute = null
            // Entering a sub-route (e.g. Details) — cancel any pending debounced rail
            // navigation to prevent selectedTopRoute from switching while in the sub-route.
            pendingNavJob?.cancel()
            pendingNavJob = null
        }
        if (!isSubRouteActive) {
            if (suppressNextSeeAllReturnFocusRestore) {
                suppressNextSeeAllReturnFocusRestore = false
                pendingFocusBackRestore = null
                pendingContentEntryRoute = null
                pendingRailEntryRoute = null
                return@LaunchedEffect
            }
            // Returning from a sub-route (See All, Details, etc.) — restore focus to
            // the content page, not the rail. Clear stale focus requesters that were
            // registered while the tab had canFocus=false during the sub-route overlay.
            firstContentFocusByRoute.remove(TvRoutes.DETAILS)
            lastFocusedContentByRoute.remove(TvRoutes.DETAILS)
            pendingContentEntryRoute = pendingFocusBackRestore?.route ?: selectedTopRoute
        }
        focusRestoreTrigger++
    }

    /* ── Track visited tabs ────────────────────────────────────────────────────────────── */
    LaunchedEffect(selectedTopRoute) {
        // Clear stale Settings focus entries when leaving the Settings tab.
        // Settings is always disposed on tab changes. Requesters from a disposed
        // tab can crash focusSearch if referenced during spatial navigation.
        if (selectedTopRoute != TvRoutes.SETTINGS) {
            firstContentFocusByRoute.remove(TvRoutes.SETTINGS)
            lastFocusedContentByRoute.remove(TvRoutes.SETTINGS)
        }
        // Only clear hero state when entering a tab via content, not during rail browsing.
        // This prevents the hero from blanking on every debounced tab switch.
        if (!isRailFocused) {
            focusedMediaItem = null
            highlightedTopRoute = selectedTopRoute
            confirmedTopRoute = selectedTopRoute
            focusRestoreTrigger++
        }
    }

    LaunchedEffect(
        selectedTopRoute,
        settingsDestination,
        pendingSettingsAppLinkItemId,
        settingsFocusStateMachine.currentRegistrationVersion,
    ) {
        val itemId = pendingSettingsAppLinkItemId ?: return@LaunchedEffect
        if (selectedTopRoute != TvRoutes.SETTINGS || settingsDestination != TvSettingsDestination.MAIN) {
            return@LaunchedEffect
        }
        canonicalSettingsEntryAction = canonicalTvSettingsEntryAction(itemId)
        canonicalSettingsEntryNonce++
        pendingContentEntryRoute = TvRoutes.SETTINGS
        focusRestoreTrigger++
        pendingSettingsAppLinkItemId = null
    }

    LaunchedEffect(appLink) {
        val link = appLink ?: return@LaunchedEffect
        focusReturnStack.clear()
        pendingFocusBackRestore = null
        pendingRailEntryRoute = null
        pendingNavJob?.cancel()
        pendingNavJob = null
        pendingSettingsDestinationReturnItemId = null
        pendingSettingsSubpageEntryRoute = null
        focusedSettingsSubpageEntryRoute = null

        when (link.target) {
            TorveAppLinkTarget.DETAIL -> {
                val ids = org.koin.java.KoinJavaComponent.getKoin().get<com.torve.data.auth.UserIdProvider>()
                val target = com.torve.android.launcher.readPlayNextTarget(link.uri.toString(), ids.currentDataUserId())
                if (target != null) navController.navigate(TvRoutes.details(target.type, target.id,
                    focusEpisodes = target.season != null && target.episode != null, season = target.season ?: 1, episode = target.episode ?: 1)) { launchSingleTop = true }
            }
            TorveAppLinkTarget.HOME -> {
                link.uri.getQueryParameter("search")?.takeIf { it.isNotBlank() }?.let { query ->
                    searchSeedQuery = query
                    selectedTopRoute = TvRoutes.SEARCH
                    highlightedTopRoute = TvRoutes.SEARCH
                    confirmedTopRoute = TvRoutes.SEARCH
                    if (isSubRouteActive) navController.popBackStack(TvRoutes.SUB_NAV_START, inclusive = false)
                    focusRestoreTrigger++
                    onAppLinkConsumed()
                    return@LaunchedEffect
                }
                pendingSettingsAppLinkItemId = null
                if (isSubRouteActive) {
                    navController.popBackStack(TvRoutes.SUB_NAV_START, inclusive = false)
                }
                selectedTopRoute = TvRoutes.HOME
                highlightedTopRoute = TvRoutes.HOME
                confirmedTopRoute = TvRoutes.HOME
                pendingContentEntryRoute = TvRoutes.HOME
                focusRestoreTrigger++
            }

            TorveAppLinkTarget.ACCOUNT -> {
                pendingSettingsAppLinkItemId = TvSettingsItemIds.ACCOUNT_AUTH_ACCOUNT
                settingsDestination = TvSettingsDestination.MAIN
                settingsFocusStateMachine.selectedCategory = TvSettingsCategory.ACCOUNT
                if (isSubRouteActive) {
                    navController.popBackStack(TvRoutes.SUB_NAV_START, inclusive = false)
                }
                selectedTopRoute = TvRoutes.SETTINGS
                highlightedTopRoute = TvRoutes.SETTINGS
                confirmedTopRoute = TvRoutes.SETTINGS
                pendingContentEntryRoute = TvRoutes.SETTINGS
                focusRestoreTrigger++
            }

            TorveAppLinkTarget.SETUP -> {
                pendingSettingsAppLinkItemId = TvSettingsItemIds.CONNECTIONS_PAIRING
                settingsDestination = TvSettingsDestination.MAIN
                settingsFocusStateMachine.selectedCategory = TvSettingsCategory.CONNECTIONS
                if (isSubRouteActive) {
                    navController.popBackStack(TvRoutes.SUB_NAV_START, inclusive = false)
                }
                selectedTopRoute = TvRoutes.SETTINGS
                highlightedTopRoute = TvRoutes.SETTINGS
                confirmedTopRoute = TvRoutes.SETTINGS
                pendingContentEntryRoute = TvRoutes.SETTINGS
                focusRestoreTrigger++
            }

            TorveAppLinkTarget.HELP -> {
                pendingSettingsAppLinkItemId = TvSettingsItemIds.ABOUT_SUPPORT
                settingsDestination = TvSettingsDestination.MAIN
                settingsFocusStateMachine.selectedCategory = TvSettingsCategory.ABOUT
                if (isSubRouteActive) {
                    navController.popBackStack(TvRoutes.SUB_NAV_START, inclusive = false)
                }
                selectedTopRoute = TvRoutes.SETTINGS
                highlightedTopRoute = TvRoutes.SETTINGS
                confirmedTopRoute = TvRoutes.SETTINGS
                pendingContentEntryRoute = TvRoutes.SETTINGS
                focusRestoreTrigger++
            }
        }

        onAppLinkConsumed()
    }

    LaunchedEffect(
        selectedTopRoute,
        settingsDestination,
        isRailFocused,
        showCredentialTransferNudge,
    ) {
        if (showCredentialTransferNudge) return@LaunchedEffect
        val shouldRequestEntryRestore = shouldRequestSettingsEntryRestore(
            TvSettingsEntryRestoreInputs(
                previousSelectedTopRoute = previousSelectedTopRoute,
                selectedTopRoute = selectedTopRoute,
                previousSettingsDestination = previousSettingsDestination,
                settingsDestination = settingsDestination,
                previousIsRailFocused = previousIsRailFocused,
                isRailFocused = isRailFocused,
                hasSettingsEntryRequester = true,
                hasExplicitReturnFocus = channelSettingsEntryItemId != null || settingsFromHome,
                hasPendingExactRestore = pendingSettingsModalRestoreToken != null,
            ),
        )
        previousSelectedTopRoute = selectedTopRoute
        previousSettingsDestination = settingsDestination
        previousIsRailFocused = isRailFocused
        if (selectedTopRoute != TvRoutes.SETTINGS) return@LaunchedEffect
        if (pendingSettingsModalRestoreToken != null) {
            Log.d("TvSettingsFocus", "root_settings_entry_restore_suppressed pendingToken=$pendingSettingsModalRestoreToken")
            return@LaunchedEffect
        }
        if (!shouldRequestEntryRestore) {
            Log.d("TvSettingsFocus", "root_settings_entry_restore_skipped route=$selectedTopRoute dest=$settingsDestination railFocused=$isRailFocused")
            return@LaunchedEffect
        }
        pendingContentEntryRoute = TvRoutes.SETTINGS
        focusRestoreTrigger++
    }

    val moveFocusToRailForRoute: (String) -> Unit = remember(railFocusRequester) {
        { route ->
            pendingNavJob?.cancel()
            pendingNavJob = null
            selectedTopRoute = route
            highlightedTopRoute = route
            confirmedTopRoute = route
            pendingContentEntryRoute = null
            pendingRailEntryRoute = route
            pendingRailEntryRequestNonce += 1
            runCatching { railFocusRequester.requestFocus() }
        }
    }

    fun pushFocusReturnEntry(route: String) {
        if (route.isBlank() || route == TvRoutes.SUB_NAV_START) return
        val origin = focusHandlesByRoute[route]?.captureFocusedOrigin()
        val entry = TvFocusBackStackEntry(
            route = route,
            origin = origin,
            exactRequester = lastFocusedContentByRoute[route],
        )
        focusReturnStack.add(entry)
        Log.d(
            "TvFocusRestore",
            "push route=${entry.route} hasOrigin=${entry.origin != null} size=${focusReturnStack.size}",
        )
    }

    fun popFocusReturnEntry(): TvFocusBackStackEntry {
        val entry = if (focusReturnStack.isNotEmpty()) {
            focusReturnStack.removeAt(focusReturnStack.lastIndex)
        } else {
            TvFocusBackStackEntry(route = selectedTopRoute)
        }
        Log.d(
            "TvFocusRestore",
            "pop route=${entry.route} hasOrigin=${entry.origin != null} size=${focusReturnStack.size}",
        )
        return entry
    }

    LaunchedEffect(
        pendingFocusBackRestore?.route,
        pendingFocusBackRestore?.origin?.restoreToken,
        currentSubRoute,
        isSubRouteActive,
        selectedTopRoute,
        pendingSettingsSubpageEntryRoute,
        settingsDestination,
    ) {
        val entry = pendingFocusBackRestore ?: return@LaunchedEffect
        val route = entry.route
        val routeReady = when {
            route == TvRoutes.SEE_ALL -> currentSubRoute?.startsWith("tv_see_all/") == true
            route == TvRoutes.DETAILS -> currentSubRoute?.startsWith("tv_details/") == true
            route in topLevelRoutes -> !isSubRouteActive && selectedTopRoute == route
            else -> currentSubRoute == route
        }
        if (!routeReady) return@LaunchedEffect
        if (entry.origin != null && focusHandlesByRoute[route] == null) return@LaunchedEffect
        if (route == TvRoutes.SETTINGS && pendingSettingsSubpageEntryRoute != null) return@LaunchedEffect

        pendingContentEntryRoute = route
        if (entry.origin != null) {
            val handle = focusHandlesByRoute[route] ?: return@LaunchedEffect
            handle.requestRestore(entry.origin, "back_stack")
            repeat(30) {
                if (pendingFocusBackRestore != entry) return@LaunchedEffect
                if (handle.isOriginFocused(entry.origin)) {
                    pendingFocusBackRestore = null
                    return@LaunchedEffect
                }
                entry.exactRequester?.let { requester ->
                    runCatching { requester.requestFocus() }
                }
                withFrameNanos { }
            }
        }
        if (pendingFocusBackRestore != entry) return@LaunchedEffect
        // Missing/disposed exact target: release the guard and let the existing
        // route-level restore policy choose the nearest safe content fallback.
        pendingFocusBackRestore = null
        if (route in topLevelRoutes) {
            focusRestoreTrigger++
        }
    }

    // Use one handler so queued key events see the current focus owner even
    // before Compose has committed the next set of enabled callbacks.
    var menuReadyAt by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(isRailFocused, railInteractionEpoch, isSubRouteActive, pendingContentEntryRoute) {
        menuReadyAt = null
        if (isRailFocused && !isSubRouteActive && pendingContentEntryRoute == null) {
            withFrameNanos { }
            menuReadyAt = android.os.SystemClock.uptimeMillis()
        }
    }
    BackHandler(
        enabled = pendingUnlockFeature == null && !isSubRouteActive &&
            ((isRailFocused && onRequestExit != null) || (!suppressBackToHome &&
                selectedTopRoute != TvRoutes.IPTV && selectedTopRoute != TvRoutes.SETTINGS &&
                (!isRailFocused || selectedTopRoute != TvRoutes.HOME))),
    ) {
        if (!isRailFocused || focusedContentRoute != null || pendingContentEntryRoute != null) {
            pendingFocusBackRestore = null
            menuReadyAt = null
            moveFocusToRailForRoute(selectedTopRoute)
        } else {
            val ready = menuReadyAt ?: return@BackHandler
            val pressed = tvActivity?.remoteBackDownTime ?: android.os.SystemClock.uptimeMillis()
            if (pressed < ready || pendingRailEntryRoute != null) return@BackHandler
            if (onRequestExit != null) onRequestExit() else moveFocusToRailForRoute(TvRoutes.HOME)
        }
    }

    LaunchedEffect(syncState.isAuthenticated) {
        if (
            syncState.isAuthenticated &&
            syncState.devices.isEmpty() &&
            !TvPremiumAccess.isPremiumLocked(TvEntitledFeature.DEVICE_LINKING, accessTier)
        ) {
            syncCoordinator.refreshDevices()
        }
    }

    LaunchedEffect(suppressBackToHome) {
        if (!suppressBackToHome) return@LaunchedEffect
        delay(700)
        suppressBackToHome = false
    }

    val syncSearchReceivedMessage = stringResource(R.string.tv_sync_search_received)
    val syncPlaybackReceivedMessage = stringResource(R.string.tv_sync_playback_received)
    val syncPlaybackTitleUnavailable = stringResource(R.string.tv_sync_title_unavailable)

    LaunchedEffect(Unit) {
        syncCoordinator.inboundEvents.collect { event ->
            when (event) {
                is SyncInboundEvent.RemoteCommand -> {
                    val command = event.command
                    val retained = ActivePlaybackState.session != null && !ActivePlaybackState.isFullScreenPlayerVisible
                    when {
                        command == com.torve.android.sync.model.TorveRemoteCommand.HOME -> {
                            navController.popBackStack(TvRoutes.SUB_NAV_START, false)
                            selectedTopRoute = TvRoutes.HOME; highlightedTopRoute = TvRoutes.HOME; confirmedTopRoute = TvRoutes.HOME
                            pendingContentEntryRoute = TvRoutes.HOME
                        }
                        retained && command == com.torve.android.sync.model.TorveRemoteCommand.STOP -> ActivePlaybackState.stopAndClear()
                        retained && command == com.torve.android.sync.model.TorveRemoteCommand.PLAY_PAUSE -> ActivePlaybackState.togglePlayback()
                        retained && command == com.torve.android.sync.model.TorveRemoteCommand.SEEK_BACK -> ActivePlaybackState.seekBy(-event.seekMs)
                        retained && command == com.torve.android.sync.model.TorveRemoteCommand.SEEK_FORWARD -> ActivePlaybackState.seekBy(event.seekMs)
                        command == com.torve.android.sync.model.TorveRemoteCommand.MENU && ActivePlaybackState.hasFullScreenPlaybackMenuOwner() ->
                            ActivePlaybackState.requestFullScreenPlaybackMenu()
                        else -> com.torve.android.remote.TorveRemoteInput.dispatch(command, event.seekMs)
                    }
                }
                is SyncInboundEvent.SearchPush -> {
                    searchSeedQuery = event.query
                    TvNotificationQueue.post(syncSearchReceivedMessage)
                    selectedTopRoute = TvRoutes.MOVIES
                    highlightedTopRoute = TvRoutes.MOVIES
                    confirmedTopRoute = TvRoutes.MOVIES
                    pendingContentEntryRoute = TvRoutes.MOVIES
                    if (isSubRouteActive) {
                        navController.popBackStack(TvRoutes.SUB_NAV_START, inclusive = false)
                    }
                }

                is SyncInboundEvent.PlaybackIntent -> {
                    val detailType = if (event.mediaType == "tv") "tv" else "movie"
                    val source = com.torve.presentation.detail.PairedPlaybackSource.decode(event.providerTarget, event.mediaType)
                    if (TvPremiumAccess.isPremiumLocked(TvEntitledFeature.STREAM_PLAYBACK, accessTier)) {
                        requestLifetimeUnlock(TvEntitledFeature.STREAM_PLAYBACK)
                        return@collect
                    }
                    val detailId = event.contentId.toIntOrNull()?.takeIf { it > 0 }
                        ?: event.contentId.takeIf { it.startsWith("tt") && com.torve.presentation.detail.PairedPlaybackSource.acceptsContentId(it) }
                            ?.let { imdb ->
                                kotlinx.coroutines.withTimeoutOrNull(8_000) {
                                    try {
                                        org.koin.java.KoinJavaComponent.getKoin().get<MetadataRepository>()
                                            .findByImdbId(imdb, detailType)?.tmdbId
                                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        null
                                    }
                                }
                            }
                    if (detailId == null) {
                        TvNotificationQueue.post(syncPlaybackTitleUnavailable, NotificationType.INFO)
                        return@collect
                    }
                    TvNotificationQueue.post(syncPlaybackReceivedMessage)
                    navController.navigate(
                        TvRoutes.details(
                            type = detailType,
                            id = detailId,
                            autoPlay = true,
                            handoffPositionMs = event.positionMs.coerceAtLeast(0L),
                            handoffSourceKey = source?.key,
                            season = source?.season ?: -1,
                            episode = source?.episode ?: -1,
                        ),
                    ) { launchSingleTop = source == null }
                }

                is SyncInboundEvent.SettingsPush -> {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            subscriptionRepository.refreshFromBackendDetailed()
                        }
                    }.onFailure { e ->
                        Log.e("TvRoot", "Failed to refresh account state for settings sync", e)
                        TvNotificationQueue.post(
                            context.getString(R.string.tv_notification_setup_sync_refresh_failed),
                            NotificationType.INFO,
                        )
                    }
                    subscriptionViewModel.loadSubscription()
                    val syncJson = Json { ignoreUnknownKeys = true }
                    val payload = try {
                        syncJson.decodeFromString<SyncPayload>(event.payloadJson)
                    } catch (e: Exception) {
                        Log.e("TvRoot", "Failed to decode settings payload", e)
                        TvNotificationQueue.post(
                            context.getString(
                                R.string.tv_notification_invalid_settings_data,
                                e.message.orEmpty(),
                            ),
                            NotificationType.ERROR,
                        )
                        null
                    }
                    if (payload != null) {
                        Log.d("TvRoot", "Settings payload: ${payload.addons.size} addons, ${payload.preferences.size} prefs, ${payload.channelPlaylists.size} playlists, ${payload.channelFavorites.size} favorites, ${payload.watchProgress.size} progress, ${payload.integrationSecrets.size} integration rows")
                        val result = try {
                            withContext(Dispatchers.IO) {
                                syncRepository.importForLocalTransfer(payload)
                            }
                        } catch (e: Exception) {
                            Log.e("TvRoot", "Failed to import settings: ${e::class.simpleName} ${DiagnosticsRedactor.redact(e.message)}")
                            TvNotificationQueue.post(
                                context.getString(
                                    R.string.tv_notification_sync_import_failed,
                                    e.message.orEmpty(),
                                ),
                                NotificationType.ERROR,
                            )
                            null
                        }
                        if (result != null) {
                            Log.d("TvRoot", "Import result: $result")
                            // Reload account-scoped UI so IPTV picks up synced playlists/favorites.
                            // The helper also refreshes SettingsViewModel for synced integrations.
                            if (result.playlistsImported > 0 || result.favoritesImported > 0) {
                                if (result.playlistsImported > 0) {
                                    PostSignInRefresh.enqueueAfterCredentialImport(context)
                                }
                                reloadTvChannelShell(
                                    reason = "settings_sync_import",
                                    clearScreenCache = result.playlistsImported > 0,
                                    stagedImport = result.playlistsImported > 0,
                                )
                            }
                            val parts = buildList {
                                if (result.addonsImported > 0) {
                                    add(context.getString(R.string.tv_notification_sync_summary_addons, result.addonsImported))
                                }
                                if (result.preferencesImported > 0) {
                                    add(context.getString(R.string.tv_notification_sync_summary_preferences, result.preferencesImported))
                                }
                                if (result.secretsImported > 0) {
                                    add(context.getString(R.string.tv_notification_sync_summary_integrations, result.secretsImported))
                                }
                                if (result.playlistsImported > 0) {
                                    add(context.getString(R.string.tv_notification_sync_summary_playlists, result.playlistsImported))
                                }
                                if (result.favoritesImported > 0) {
                                    add(context.getString(R.string.tv_notification_sync_summary_favorites, result.favoritesImported))
                                }
                                if (result.progressImported > 0) {
                                    add(context.getString(R.string.tv_notification_sync_summary_progress, result.progressImported))
                                }
                            }
                            val summary = if (parts.isNotEmpty()) {
                                parts.joinToString(", ")
                            } else {
                                context.getString(R.string.tv_notification_sync_no_changes)
                            }
                            TvNotificationQueue.post(
                                context.getString(R.string.tv_notification_settings_synced, summary),
                            )
                        }
                    }
                }
            }
        }
    }

    // Surface sync errors as notifications — skip pairing transport issues
    // which are non-blocking and only affect pairing features, not settings sync.
    LaunchedEffect(syncState.error) {
        syncState.error?.let { err ->
            val isPairingTransportNoise = err.contains("pairing", ignoreCase = true)
                || err.contains("LAN", ignoreCase = true)
                || err.contains("transport", ignoreCase = true)
            if (!isPairingTransportNoise) {
                TvNotificationQueue.post(
                    context.getString(R.string.tv_notification_sync_error, err),
                    NotificationType.ERROR,
                )
            }
        }
    }

    // Download completion observer via WorkManager (poll every 5s)
    var lastCompletedCount by remember { mutableStateOf(-1) }
    LaunchedEffect(Unit) {
        val workManager = androidx.work.WorkManager.getInstance(context)
        while (true) {
            delay(5_000)
            try {
                val infos = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    workManager.getWorkInfosByTag("download_work").get()
                }
                val completed = infos.count { it.state == androidx.work.WorkInfo.State.SUCCEEDED }
                if (lastCompletedCount >= 0 && completed > lastCompletedCount) {
                    val newFinished = completed - lastCompletedCount
                    TvNotificationQueue.post(
                        context.getString(R.string.tv_notification_downloads_completed, newFinished),
                        NotificationType.SUCCESS,
                    )
                }
                lastCompletedCount = completed
            } catch (_: Throwable) { /* ignore */ }
        }
    }

    // Notification collector — show each notification for 2.4s then clear
    LaunchedEffect(Unit) {
        var autoDismissJob: Job? = null
        TvNotificationQueue.events.collect { notification ->
            if (notification.clear) {
                if (shouldClearTvNotification(activeNotification, notification)) {
                    autoDismissJob?.cancel()
                    autoDismissJob = null
                    activeNotification = null
                }
                return@collect
            }
            autoDismissJob?.cancel()
            activeNotification = notification
            autoDismissJob = notification.durationMs?.let { durationMs ->
                launch {
                    delay(durationMs)
                    if (activeNotification == notification) {
                        activeNotification = null
                    }
                }
            }
        }
    }

    // The modal owns foreground announcements. The worker handles background updates.
    val updatePrompt = rememberTvUpdatePrompt()
    LaunchedEffect(requestLifecycleState) {
        if (!usesVpsReleaseUpdates(BuildConfig.FLAVOR) || requestLifecycleState != Lifecycle.State.RESUMED) return@LaunchedEffect
        while (true) {
            val update = runCatching {
                withContext(Dispatchers.IO) { AppUpdateChecker.checkForUpdate() }
            }.getOrNull()
            updatePrompt.offer(update) { accepted ->
                withContext(Dispatchers.IO) { AppUpdateNotifier.recordTvPrompt(context, accepted) }
            }
            delay(15 * 60 * 1_000L)
        }
    }

    /* ── Featured hero item ────────────────────────────────────────────────────────────── */
    var homeBackdrop by remember(signedInUserId, activeProfileId) { mutableStateOf<String?>(null) }
    val heroRoute = heroPreviewRoute
    val heroContentReady = firstContentFocusByRoute.containsKey(heroRoute)
    var heroArtworkReadyRoute by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(heroRoute, showHero, heroContentReady, isSubRouteActive) {
        heroArtworkReadyRoute = null
        if (!showHero || !heroContentReady || isSubRouteActive) return@LaunchedEffect
        // Give cached text/rows and their focus nodes the first render budget.
        // If focus keeps moving, this effect is cancelled and only the final
        // destination gets expensive logo/backdrop work.
        delay(if (heroRoute == TvRoutes.HOME) 320L else 180L)
        heroArtworkReadyRoute = heroRoute
    }
    // The full-bleed Home carousel has its own discovery, details and clock.
    // The generic tab backdrop only needs to run when it can be seen.
    val homeHasBanner = heroRoute == TvRoutes.HOME && homeBackdrop != null
    val heroArtworkReady = showHero && heroArtworkReadyRoute == heroRoute && !homeHasBanner
    // Capture one immutable snapshot for ranking, including while Home is refreshing.
    val recommendationHome = recommendationState
    val allowBuiltInDiscovery = settingsState.tmdbCatalogueEnabled
    val featuredType = when (heroRoute) {
        TvRoutes.MOVIES -> MediaType.MOVIE
        TvRoutes.SHOWS -> MediaType.SERIES
        else -> null
    }
    val featuredCacheKey = "featured:${settingsState.personalDataUserId ?: signedInUserId}:$heroRoute"
    val featuredInitialValue = remember(featuredCacheKey) {
        TvScreenCache.get<MediaItem>(featuredCacheKey)
    }
    val featuredItems by produceState<List<MediaItem>>(
        initialValue = listOfNotNull(featuredInitialValue),
        heroRoute,
        heroArtworkReady,
        featuredCacheKey,
        recommendationHome,
        allowBuiltInDiscovery,
        metadataRepo,
    ) {
        if (!heroArtworkReady) {
            value = listOfNotNull(featuredInitialValue)
            return@produceState
        }
        val ranked = if (heroRoute in listOf(TvRoutes.HOME, TvRoutes.MOVIES, TvRoutes.SHOWS)) {
            withContext(Dispatchers.Default) {
                FeaturedDiscovery.home(recommendationHome, allowBuiltInDiscovery, featuredType)
            }
        } else emptyList()
        val loaded = if (ranked.isNotEmpty() || !allowBuiltInDiscovery) ranked else try {
            val fallback = when (heroRoute) {
                TvRoutes.MOVIES -> metadataRepo.getTrending("movie")
                    .ifEmpty { metadataRepo.discover(type = "movie", sortBy = "popularity.desc").items }
                TvRoutes.SHOWS -> metadataRepo.getTrending("tv")
                    .ifEmpty { metadataRepo.discover(type = "tv", sortBy = "popularity.desc").items }
                TvRoutes.HOME -> metadataRepo.getTrending("movie")
                    .ifEmpty { metadataRepo.getPopular("movie") }
                    .ifEmpty { metadataRepo.discover(type = "movie", sortBy = "popularity.desc").items }
                else -> emptyList()
            }
            withContext(Dispatchers.Default) {
                FeaturedDiscovery.fromShelves(listOf(CatalogShelf("tv-discovery", "Discovery", fallback)),
                    recommendationHome, featuredType)
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            emptyList()
        }
        val usable = loaded
            .filter { !it.backdropUrl.isNullOrBlank() || !it.posterUrl.isNullOrBlank() }
            .distinctBy { "${it.type}:${it.tmdbId ?: it.id}" }
            .take(12)
        if (usable.isNotEmpty()) {
            TvScreenCache.put(featuredCacheKey, usable.first())
        }
        value = usable.ifEmpty { listOfNotNull(TvScreenCache.get(featuredCacheKey)) }
    }
    var featuredItemIndex by remember(heroRoute) { mutableIntStateOf(0) }
    val rotateFeatured = heroArtworkReady && (isRailFocused || focusedMediaItem == null)
    LaunchedEffect(heroRoute, featuredItems, rotateFeatured) {
        if (!rotateFeatured) return@LaunchedEffect
        featuredItemIndex = 0
        if (featuredItems.size <= 1) return@LaunchedEffect
        while (true) {
            delay(6_500L)
            featuredItemIndex = (featuredItemIndex + 1) % featuredItems.size
        }
    }
    val featuredItem = featuredItems.getOrNull(
        featuredItemIndex.coerceIn(0, (featuredItems.size - 1).coerceAtLeast(0)),
    ) ?: featuredInitialValue

    fun MediaItem.matchesHeroRoute(route: String): Boolean = when (route) {
        TvRoutes.MOVIES -> type == MediaType.MOVIE
        TvRoutes.SHOWS -> type == MediaType.SERIES
        TvRoutes.HOME,
        TvRoutes.JELLYFIN,
        TvRoutes.LIBRARY -> true
        else -> false
    }

    val displayedFeaturedItem = if (isRailFocused) {
        // During rail navigation prefer the per-tab hero, but do not leave the
        // backdrop blank if the root-level fetch is still resolving and the
        // active catalog page has already published its first trending item.
        featuredItem ?: focusedMediaItem?.takeIf { it.matchesHeroRoute(heroRoute) }
    } else {
        focusedMediaItem?.takeIf { item ->
            item.matchesHeroRoute(heroRoute) &&
                (!item.backdropUrl.isNullOrBlank() || !item.posterUrl.isNullOrBlank())
        } ?: featuredItem
    }

    LaunchedEffect(
        heroArtworkReady,
        settingsState.personalDataUserId,
        settingsState.appLanguage,
        displayedFeaturedItem?.type,
        displayedFeaturedItem?.id,
        displayedFeaturedItem?.tmdbId,
        displayedFeaturedItem?.imdbId,
    ) {
        if (!heroArtworkReady) return@LaunchedEffect
        val item = displayedFeaturedItem ?: return@LaunchedEffect
        if (item.type != MediaType.MOVIE && item.type != MediaType.SERIES) return@LaunchedEffect
        val tmdbId = item.tvPreviewTmdbId()
        val cacheKey = "${item.type}:${tmdbId ?: item.id}"
        delay(160)
        val type = if (item.type == MediaType.MOVIE) "movie" else "tv"
        val cached = heroDetailCache[cacheKey]
        val needsMetadata = item.overview.isNullOrBlank() || item.logoUrl.isNullOrBlank() ||
            item.cast.isEmpty() || item.runtime == null || item.genres.isEmpty()
        val metadataDetail = if (tmdbId != null && needsMetadata &&
            (cached == null || cached.overview.isNullOrBlank() || cached.isStubDetail)
        ) withContext(Dispatchers.IO) {
            try { metadataRepo.getDetail(type, tmdbId) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { item }
        } else cached ?: item
        heroDetailCache[cacheKey] = metadataDetail
        cacheTvBrowsePreviewEnrichedItem(metadataDetail)
        // A poster can have an IMDb score before the critics' score arrives. Use
        // the title lookup only after focus settles, also for IMDb-only catalogues.
        delay(300)
        val preview = withCachedTvBrowsePreviewEnrichment(metadataDetail)
        if (!preview.hasExternalRatingLookupIdentity() ||
            (preview.ratings?.imdbScore != null && preview.ratings?.rottenTomatoesScore != null)
        ) return@LaunchedEffect
        val detail = withContext(Dispatchers.IO) {
            val apiKey = runCatching {
                integrationSecretStore.get(
                    com.torve.domain.integrations.IntegrationSecretKey.MDBLIST_API_KEY,
                ) ?: preferencesRepository.getString(SettingsViewModel.KEY_MDBLIST_API_KEY)
                    ?: com.torve.data.mdblist.MdbListApi.DEFAULT_API_KEY
            }.getOrDefault(com.torve.data.mdblist.MdbListApi.DEFAULT_API_KEY)
            try { ratingsEnricher.enrichDetail(preview, apiKey, selection = preview) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { preview }
        }
        heroDetailCache[cacheKey] = detail
        cacheTvBrowsePreviewEnrichedItem(detail)
        detail.logoUrl?.takeIf { it.isNotBlank() }?.let { logoUrl ->
            logoCache[cacheKey] = logoUrl
            logoLoadingByKey.remove(cacheKey)
        }
    }

    /* ── Section titles ────────────────────────────────────────────────────────────────── */
    LaunchedEffect(
        heroArtworkReady,
        displayedFeaturedItem?.type,
        displayedFeaturedItem?.id,
    ) {
        if (!heroArtworkReady) return@LaunchedEffect
        val item = displayedFeaturedItem ?: return@LaunchedEffect
        val identityKey = "${item.type}:${item.id}"
        val initialTmdbId = item.tmdbId ?: item.id.extractTmdbIdOrNull()
        val initialCacheKey = initialTmdbId?.let { "${item.type}:$it" }
        if (!item.logoUrl.isNullOrBlank()) {
            if (initialCacheKey != null) logoCache[initialCacheKey] = item.logoUrl
            heroLogoCheckedAt[identityKey] = android.os.SystemClock.elapsedRealtime()
            return@LaunchedEffect
        }
        if (initialCacheKey != null && !logoCache[initialCacheKey].isNullOrBlank()) {
            heroLogoCheckedAt[identityKey] = android.os.SystemClock.elapsedRealtime()
            return@LaunchedEffect
        }
        val checkedAt = heroLogoCheckedAt[identityKey]
        if (checkedAt != null && android.os.SystemClock.elapsedRealtime() - checkedAt < 60_000L) {
            return@LaunchedEffect
        }

        // Remove an expired miss before retrying, reserving the title slot until
        // this attempt settles. A cancelled scroll lookup never becomes a miss.
        heroLogoCheckedAt.remove(identityKey)
        var lookupFinished = false
        try {
            delay(80)
            val type = if (item.type == MediaType.MOVIE) "movie" else "tv"
            // A slow/unavailable provider must still leave a readable title.
            kotlinx.coroutines.withTimeoutOrNull(6_500L) {
                withContext(Dispatchers.IO) {
                    val tmdbId = initialTmdbId ?: (item.imdbId ?: item.id.extractImdbIdOrNull())?.let {
                        metadataRepo.findByImdbId(it, preferredType = type)?.tmdbId
                    } ?: return@withContext
                    val cacheKey = "${item.type}:$tmdbId"
                    val cachedDetail = heroDetailCache[cacheKey]
                    val url = logoCache[cacheKey]?.takeIf { it.isNotBlank() }
                        ?: cachedDetail?.logoUrl?.takeIf { it.isNotBlank() }
                        ?: metadataRepo.getLogoUrl(type, tmdbId)?.takeIf { it.isNotBlank() }
                    val detail = if (url == null) cachedDetail ?: metadataRepo.getDetail(type, tmdbId) else cachedDetail
                    withContext(Dispatchers.Main) {
                        detail?.let {
                            heroDetailCache[cacheKey] = it
                            heroDetailCache[identityKey] = it
                        }
                        (url ?: detail?.logoUrl?.takeIf { it.isNotBlank() })?.let {
                            logoCache[cacheKey] = it
                            logoCache[identityKey] = it
                        }
                        // IMDb-only rows retain their playback ID. Publish the
                        // resolved artwork without requiring their ID to change.
                        if (focusedMediaItem?.id == item.id && focusedMediaItem?.type == item.type) {
                            focusedMediaItem = focusedMediaItem?.copy(
                                tmdbId = tmdbId,
                                logoUrl = focusedMediaItem?.logoUrl?.takeIf { it.isNotBlank() } ?: logoCache[cacheKey],
                            )
                        }
                    }
                }
            }
            lookupFinished = true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            lookupFinished = true
        } finally {
            if (lookupFinished) heroLogoCheckedAt[identityKey] = android.os.SystemClock.elapsedRealtime()
        }
    }

    val displayedHeroItem = displayedFeaturedItem?.let { item ->
        val tmdbId = item.tmdbId ?: item.id.extractTmdbIdOrNull()
        val heroBaseItem = withCachedTvBrowsePreviewEnrichment(
            if (tmdbId != null && item.tmdbId == null) item.copy(tmdbId = tmdbId) else item,
        )
        val detail = (heroBaseItem.tmdbId ?: tmdbId)?.let { heroDetailCache["${heroBaseItem.type}:$it"] }
            ?: heroDetailCache["${heroBaseItem.type}:${heroBaseItem.id}"]
        val enriched = if (detail == null) {
            heroBaseItem
        } else {
            val ratingsByKey = detail.ratings?.let { ratings ->
                heroBaseItem.ratingEnrichmentLookupKeys().associateWith { ratings }
            }.orEmpty()
            val heroBaseWithRatings = heroBaseItem.withEnrichedRatingsFrom(ratingsByKey)
            heroBaseWithRatings.copy(
                imdbId = heroBaseItem.imdbId ?: detail.imdbId,
                year = heroBaseItem.year ?: detail.year,
                overview = heroBaseItem.overview?.takeIf { it.isNotBlank() } ?: detail.overview,
                posterUrl = heroBaseItem.posterUrl?.takeIf { it.isNotBlank() } ?: detail.posterUrl,
                backdropUrl = heroBaseItem.backdropUrl?.takeIf { it.isNotBlank() } ?: detail.backdropUrl,
                logoUrl = heroBaseItem.logoUrl?.takeIf { it.isNotBlank() } ?: detail.logoUrl,
                rating = heroBaseItem.rating ?: detail.rating,
                voteCount = heroBaseItem.voteCount ?: detail.voteCount,
                runtime = heroBaseItem.runtime ?: detail.runtime,
                genres = if (heroBaseItem.genres.isNotEmpty()) heroBaseItem.genres else detail.genres,
                genreIds = if (heroBaseItem.genreIds.isNotEmpty()) heroBaseItem.genreIds else detail.genreIds,
                releaseDate = heroBaseItem.releaseDate?.takeIf { it.isNotBlank() } ?: detail.releaseDate,
                status = heroBaseItem.status?.takeIf { it.isNotBlank() } ?: detail.status,
                trailerKey = heroBaseItem.trailerKey?.takeIf { it.isNotBlank() } ?: detail.trailerKey,
                tagline = heroBaseItem.tagline?.takeIf { it.isNotBlank() } ?: detail.tagline,
            )
        }
        if (!enriched.logoUrl.isNullOrBlank()) {
            enriched
        } else {
            val logo = (enriched.tmdbId ?: tmdbId)?.let { logoCache["${heroBaseItem.type}:$it"] }
                ?: logoCache["${heroBaseItem.type}:${heroBaseItem.id}"]
            logo?.let { enriched.copy(logoUrl = it) } ?: enriched
        }
    }?.let(::withCachedTvBrowsePreviewEnrichment)

    var settledHeroArtworkItem by remember { mutableStateOf<MediaItem?>(null) }
    LaunchedEffect(
        heroArtworkReady,
        displayedHeroItem?.type,
        displayedHeroItem?.tmdbId,
        displayedHeroItem?.id,
        displayedHeroItem?.backdropUrl,
    ) {
        if (!heroArtworkReady) {
            settledHeroArtworkItem = null
            return@LaunchedEffect
        }
        val candidate = displayedHeroItem ?: return@LaunchedEffect
        // Keep the previous backdrop while D-pad focus is moving. Only the item
        // that remains focused gets handed to Coil for a full-screen decode.
        delay(160L)
        settledHeroArtworkItem = candidate
    }

    val sectionTitle = when (contentTopRoute) {
        TvRoutes.MOVIES -> stringResource(R.string.nav_movies)
        TvRoutes.SHOWS -> stringResource(R.string.nav_tv_shows)
        TvRoutes.IPTV -> stringResource(R.string.tv_nav_iptv)
        TvRoutes.SPORTS -> stringResource(R.string.tv_nav_sports)
        TvRoutes.SEARCH -> stringResource(R.string.tv_nav_search)
        TvRoutes.JELLYFIN -> stringResource(R.string.nav_media_servers)
        TvRoutes.LIBRARY -> stringResource(R.string.tv_nav_library)
        TvRoutes.SETTINGS -> stringResource(R.string.tv_nav_settings)
        else -> stringResource(R.string.nav_home)
    }
    val sectionSubtitle = when (contentTopRoute) {
        TvRoutes.MOVIES -> stringResource(R.string.tv_hero_subtitle_movies)
        TvRoutes.SHOWS -> stringResource(R.string.tv_hero_subtitle_shows)
        TvRoutes.IPTV -> stringResource(R.string.tv_hero_subtitle_iptv)
        TvRoutes.SPORTS -> "Newznab sport releases"
        TvRoutes.SEARCH -> stringResource(R.string.tv_hero_subtitle_search)
        TvRoutes.JELLYFIN -> "Movies and series from your media servers"
        TvRoutes.LIBRARY -> stringResource(R.string.tv_hero_subtitle_library)
        TvRoutes.SETTINGS -> stringResource(R.string.tv_hero_subtitle_settings)
        else -> ""
    }

    /* ── Navigation helpers ────────────────────────────────────────────────────────────── */
    val navigateToSeeAll: (String, String, String) -> Unit = remember(navController, selectedTopRoute) {
        { railKey: String, title: String, mediaType: String ->
            searchSeedQuery = null
            pushFocusReturnEntry(selectedTopRoute)
            navController.navigate(
                TvRoutes.seeAll(railKey = railKey, mediaType = mediaType, title = title),
            )
        }
    }

    fun requestContentFocusFromRail(route: String) {
        pendingContentEntryRoute = route
        contentEntryRequestNonce += 1
        // The selected destination owns the handoff. Existing live targets are
        // tried by the root restoration effect; a newly composed destination
        // re-arms that effect from registerFirstContentFocus().
        focusRestoreTrigger++
    }

    fun resolvedProgress(item: MediaItem, railProgress: Float?): Float? {
        // A show's last watched episode does not mark a future airing watched.
        if (item.id.startsWith("trakt-calendar:")) return railProgress ?: progressByMediaId[item.id]
        val candidate = railProgress
            ?: progressByMediaId[item.id]
            ?: item.tmdbId?.let { tmdbId ->
                progressByMediaId[tmdbId.toString()] ?: progressByMediaId["tmdb:$tmdbId"]
            }
        return candidate?.coerceIn(0f, 1f)
    }

    fun updateWatchedProgressHint(item: MediaItem, watched: Boolean) {
        val value = if (watched) TV_CONTEXT_WATCHED_THRESHOLD else 0f
        progressByMediaId[item.id] = value
        item.tmdbId?.let { tmdbId ->
            progressByMediaId[tmdbId.toString()] = value
            progressByMediaId["tmdb:$tmdbId"] = value
        }
    }

    suspend fun persistProgressRatio(item: MediaItem, ratio: Float) {
        val clampedRatio = ratio.coerceIn(0f, 1f)
        val existing = runCatching { watchProgressRepo.getProgress(item.id) }.getOrNull()
        val durationMs = existing?.durationMs?.takeIf { it > 0 } ?: TV_CONTEXT_DEFAULT_DURATION_MS
        val positionMs = (durationMs * clampedRatio).toLong()
        val progress = WatchProgress(
            mediaId = item.id,
            mediaType = item.type,
            title = item.title,
            posterUrl = item.posterUrl,
            backdropUrl = item.backdropUrl,
            positionMs = positionMs,
            durationMs = durationMs,
            seasonNumber = existing?.seasonNumber,
            episodeNumber = existing?.episodeNumber,
            showTitle = existing?.showTitle ?: if (item.type == MediaType.SERIES) item.title else null,
        )
        if (clampedRatio >= TV_CONTEXT_WATCHED_THRESHOLD) watchProgressRepo.markWatchedManually(progress)
        else watchProgressRepo.saveBookmark(progress)
        progressByMediaId[item.id] = clampedRatio
        item.tmdbId?.let { tmdbId ->
            progressByMediaId[tmdbId.toString()] = clampedRatio
            progressByMediaId["tmdb:$tmdbId"] = clampedRatio
        }
    }

    val isFeatureLocked: (TvEntitledFeature) -> Boolean = { feature ->
        TvPremiumAccess.isPremiumLocked(feature, accessTier)
    }
    val featureForContextAction: (String) -> TvEntitledFeature? = { actionId ->
        when (actionId) {
            TV_CONTEXT_ACTION_PLAY,
            TV_CONTEXT_ACTION_RESUME_OR_START_OVER -> TvEntitledFeature.STREAM_PLAYBACK
            TV_CONTEXT_ACTION_TOGGLE_WATCHLIST -> TvEntitledFeature.WATCHLIST_EDIT
            TV_CONTEXT_ACTION_TOGGLE_FAVORITES -> TvEntitledFeature.FAVORITES_EDIT
            TV_CONTEXT_ACTION_TOGGLE_WATCHED -> TvEntitledFeature.WATCHED_STATUS_EDIT
            TV_CONTEXT_ACTION_MORE_LIKE_THIS -> TvEntitledFeature.MORE_LIKE_THIS_PREMIUM
            TV_CONTEXT_ACTION_CHOOSE_SOURCE -> TvEntitledFeature.CHOOSE_SOURCE_PREMIUM
            else -> null
        }
    }

    val playLabel = stringResource(R.string.common_play)
    val resumeLabelText = stringResource(R.string.tv_action_resume)
    val resumeNextEpisodeLabel = stringResource(R.string.player_next_episode)
    val startOverLabel = stringResource(R.string.tv_action_start_over)
    val goToSeasonsLabel = stringResource(R.string.tv_action_go_to_seasons)
    val addWatchlistLabel = stringResource(R.string.tv_action_add_watchlist)
    val removeWatchlistLabel = stringResource(R.string.tv_action_remove_watchlist)
    val addFavoritesLabel = stringResource(R.string.tv_action_add_favorites)
    val removeFavoritesLabel = stringResource(R.string.tv_action_remove_favorites)
    val markShowWatchedLabel = stringResource(R.string.tv_action_mark_show_watched)
    val markShowUnwatchedLabel = stringResource(R.string.tv_action_mark_show_unwatched)
    val markWatchedLabel = stringResource(R.string.tv_action_mark_watched)
    val markUnwatchedLabel = stringResource(R.string.tv_action_mark_unwatched)
    val moreLikeThisLabel = stringResource(R.string.tv_detail_more_like_this)
    val viewDetailsLabel = stringResource(R.string.tv_action_view_details)
    val trailerLabel = stringResource(R.string.tv_menu_play_trailer)
    val chooseSourceLabel = stringResource(R.string.tv_action_choose_source)
    val unlockPremiumLabel = stringResource(TvPremiumAccess.UNLOCK_WITH_LIFETIME_LABEL_RES)
    val dismissRecommendationLabel = stringResource(R.string.gap_recommendation_hide)
    val removeContinueLabel = stringResource(R.string.tv_action_remove_continue)
    val restoreContinueLabel = stringResource(R.string.tv_action_restore_continue)

    var requestedTrailer by remember(settingsState.personalDataUserId, selectedTopRoute, currentSubRoute) {
        mutableStateOf<MediaItem?>(null)
    }
    var menuVideo by remember(settingsState.personalDataUserId, selectedTopRoute, currentSubRoute) {
        mutableStateOf<String?>(null)
    }
    LaunchedEffect(requestedTrailer) {
        val title = requestedTrailer ?: return@LaunchedEffect
        val key = withContext(Dispatchers.IO) { resolveTvTrailer(title, RepositoryTvPreviewLookup(metadataRepo), preferLocalized = true) }
        requestedTrailer = null
        if (lifecycleOwner.lifecycle.currentState != Lifecycle.State.RESUMED) return@LaunchedEffect
        if (key == null) {
            TvNotificationQueue.post(context.getString(R.string.tv_notification_trailer_unavailable), NotificationType.ERROR)
        } else if (!launchTvTrailer(context, key, singleVideoOnly = true)) {
            menuVideo = key
        }
    }
    menuVideo?.let { videoId ->
        TvMenuTrailer(videoId, onClose = { menuVideo = null }, onUnavailable = {
            menuVideo = null
            if (lifecycleOwner.lifecycle.currentState == Lifecycle.State.RESUMED && !launchTvTrailer(context, videoId)) {
                TvNotificationQueue.post(context.getString(R.string.tv_notification_trailer_unavailable), NotificationType.ERROR)
            }
        })
    }

    val contextMenuActionsForItem: (MediaItem, Float?) -> List<TvMediaContextMenuAction> = { item, railProgress ->
        val progress = resolvedProgress(item, railProgress)
        val hasResume = progress != null &&
            progress > TV_CONTEXT_RESUME_THRESHOLD &&
            progress < TV_CONTEXT_WATCHED_THRESHOLD
        val isWatched = (progress ?: 0f) >= TV_CONTEXT_WATCHED_THRESHOLD
        val inWatchlist = watchlistViewModel.isInWatchlist(item.id)
        val isFavorite = item.favoriteMediaKey() in favoriteMediaKeys
        val isShow = item.type == MediaType.SERIES

        val resumeLabel = when {
            hasResume && isShow -> resumeNextEpisodeLabel
            hasResume -> resumeLabelText
            else -> startOverLabel
        }

        val watchedLabel = when {
            isShow && isWatched -> markShowUnwatchedLabel
            isShow -> markShowWatchedLabel
            isWatched -> markUnwatchedLabel
            else -> markWatchedLabel
        }

        buildList {
            if (recommendationState.recommendedItems.any { it.item.id == item.id && it.item.type == item.type }) {
                add(TvMediaContextMenuAction(id = "recommendation_dismiss", label = dismissRecommendationLabel, isSecondary = true))
            }
            add(
                TvMediaContextMenuAction(
                    id = TV_CONTEXT_ACTION_PLAY,
                    label = playLabel,
                    isLocked = isFeatureLocked(TvEntitledFeature.STREAM_PLAYBACK),
                ),
            )
            if (withCachedTvBrowsePreviewEnrichment(item).canRequestTvTrailer()) {
                add(TvMediaContextMenuAction(id = TV_CONTEXT_ACTION_TRAILER, label = trailerLabel))
            }
            add(
                TvMediaContextMenuAction(
                    id = TV_CONTEXT_ACTION_RESUME_OR_START_OVER,
                    label = resumeLabel,
                    isLocked = isFeatureLocked(TvEntitledFeature.STREAM_PLAYBACK),
                ),
            )
            if (isShow) {
                add(TvMediaContextMenuAction(id = TV_CONTEXT_ACTION_GO_TO_SEASONS, label = goToSeasonsLabel))
            }
            if (item.id.isCatalogPlaybackIdentity()) add(TvMediaContextMenuAction(id = "continue_watching_visibility",
                label = if (item.isHiddenFromContinueWatching(hiddenContinueWatchingKeys)) restoreContinueLabel else removeContinueLabel))
            add(
                TvMediaContextMenuAction(
                    id = TV_CONTEXT_ACTION_TOGGLE_WATCHLIST,
                    label = if (inWatchlist) removeWatchlistLabel else addWatchlistLabel,
                    isLocked = isFeatureLocked(TvEntitledFeature.WATCHLIST_EDIT),
                ),
            )
            add(
                TvMediaContextMenuAction(
                    id = TV_CONTEXT_ACTION_TOGGLE_FAVORITES,
                    label = if (isFavorite) removeFavoritesLabel else addFavoritesLabel,
                    isLocked = isFeatureLocked(TvEntitledFeature.FAVORITES_EDIT),
                ),
            )
            add(
                TvMediaContextMenuAction(
                    id = TV_CONTEXT_ACTION_TOGGLE_WATCHED,
                    label = watchedLabel,
                    isLocked = isFeatureLocked(TvEntitledFeature.WATCHED_STATUS_EDIT),
                ),
            )
            if (item.tmdbId != null) {
                add(
                    TvMediaContextMenuAction(
                        id = TV_CONTEXT_ACTION_MORE_LIKE_THIS,
                        label = moreLikeThisLabel,
                        isSecondary = true,
                        isLocked = isFeatureLocked(TvEntitledFeature.MORE_LIKE_THIS_PREMIUM),
                    ),
                )
            }
            add(
                TvMediaContextMenuAction(
                    id = TV_CONTEXT_ACTION_VIEW_DETAILS,
                    label = viewDetailsLabel,
                    isSecondary = true,
                ),
            )
            if (!item.imdbId.isNullOrBlank()) {
                add(
                    TvMediaContextMenuAction(
                        id = TV_CONTEXT_ACTION_CHOOSE_SOURCE,
                        label = chooseSourceLabel,
                        isSecondary = true,
                        isLocked = isFeatureLocked(TvEntitledFeature.CHOOSE_SOURCE_PREMIUM),
                    ),
                )
            }
            if (accessTier == AccessTier.FREE) {
                add(
                    TvMediaContextMenuAction(
                        id = TV_CONTEXT_ACTION_UNLOCK_LIFETIME,
                        label = unlockPremiumLabel,
                        isSecondary = true,
                    ),
                )
            }
        }
    }

    val onContextMenuAction: (MediaItem, TvMediaContextMenuAction, Float?) -> Unit =
        { item, action, railProgress ->
            if (action.id == TV_CONTEXT_ACTION_UNLOCK_LIFETIME) {
                requestLifetimeUnlock(TvEntitledFeature.VIEW_PURCHASE_AND_UNLOCK)
            } else if (action.isLocked) {
                val lockedFeature = featureForContextAction(action.id)
                    ?: TvEntitledFeature.VIEW_PURCHASE_AND_UNLOCK
                requestLifetimeUnlock(lockedFeature)
            } else {
                val progress = resolvedProgress(item, railProgress)
                val hasResume = progress != null &&
                    progress > TV_CONTEXT_RESUME_THRESHOLD &&
                    progress < TV_CONTEXT_WATCHED_THRESHOLD
                val isWatched = (progress ?: 0f) >= TV_CONTEXT_WATCHED_THRESHOLD
                when (action.id) {
                    "continue_watching_visibility" -> rootScope.launch {
                        try {
                            val hide = !item.isHiddenFromContinueWatching(hiddenContinueWatchingKeys)
                            watchProgressRepo.setContinueWatchingHidden(item, hide)
                            hiddenContinueWatchingKeys = watchProgressRepo.getContinueWatchingHiddenKeys()
                            TvNotificationQueue.post(context.getString(if (hide) R.string.tv_continue_removed else R.string.tv_continue_restored))
                        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                        catch (_: Exception) { TvNotificationQueue.post(context.getString(R.string.tv_continue_update_failed), NotificationType.ERROR) }
                    }
                    "recommendation_dismiss" -> recommendationViewModel.dismissRecommendation(item)
                    TV_CONTEXT_ACTION_PLAY -> {
                        pushFocusReturnEntry(selectedTopRoute)
                        navController.navigateToTvDetails(item, autoPlay = true)
                    }

                    TV_CONTEXT_ACTION_RESUME_OR_START_OVER -> {
                        if (hasResume) {
                            pushFocusReturnEntry(selectedTopRoute)
                            navController.navigateToTvDetails(item, autoPlay = true)
                        } else {
                            rootScope.launch {
                                persistProgressRatio(item, 0f)
                                pushFocusReturnEntry(selectedTopRoute)
                                navController.navigateToTvDetails(item, autoPlay = true)
                            }
                        }
                    }

                    TV_CONTEXT_ACTION_GO_TO_SEASONS -> {
                        pushFocusReturnEntry(selectedTopRoute)
                        navController.navigateToTvDetails(item, focusEpisodes = true)
                    }

                    TV_CONTEXT_ACTION_VIEW_DETAILS,
                    TV_CONTEXT_ACTION_CHOOSE_SOURCE -> {
                        pushFocusReturnEntry(selectedTopRoute)
                        navController.navigateToTvDetails(item)
                    }

                    TV_CONTEXT_ACTION_TOGGLE_WATCHLIST -> {
                        watchlistViewModel.toggleWatchlist(item)
                    }

                    TV_CONTEXT_ACTION_TOGGLE_FAVORITES -> {
                        val key = item.favoriteMediaKey()
                        val shouldFavorite = key !in favoriteMediaKeys
                        mediaFavoritesRepository.toggleFavorite(item)
                        TvNotificationQueue.post(
                            if (shouldFavorite) {
                                context.getString(R.string.tv_notification_favorites_added, item.title)
                            } else {
                                context.getString(R.string.tv_notification_favorites_removed, item.title)
                            },
                        )
                    }

                    TV_CONTEXT_ACTION_TOGGLE_WATCHED -> {
                        rootScope.launch {
                            if (isWatched) {
                                persistProgressRatio(item, 0f)
                            } else {
                                persistProgressRatio(item, TV_CONTEXT_WATCHED_THRESHOLD)
                            }
                            TvNotificationQueue.post(
                                if (isWatched) {
                                    context.getString(R.string.tv_notification_marked_unwatched, item.title)
                                } else {
                                    context.getString(R.string.tv_notification_marked_watched, item.title)
                                },
                            )
                        }
                    }

                    TV_CONTEXT_ACTION_MORE_LIKE_THIS -> {
                        val tmdbId = item.tmdbId
                        if (tmdbId != null) {
                            val mediaType = if (item.type == MediaType.SERIES) "tv" else "movie"
                            searchSeedQuery = null
                            pushFocusReturnEntry(selectedTopRoute)
                            navController.navigate(
                                TvRoutes.seeAll(
                                    railKey = "more_like_${mediaType}_$tmdbId",
                                    mediaType = mediaType,
                                    title = "$moreLikeThisLabel: ${item.title}",
                                ),
                            )
                        }
                    }

                    TV_CONTEXT_ACTION_TRAILER -> requestedTrailer = withCachedTvBrowsePreviewEnrichment(item)
                }
            }
        }

    // First-run hint: show a welcome notification on first launch
    LaunchedEffect(Unit) {
        val hasLaunched = tvPrefs.getBoolean("tv_has_launched", false)
        if (!hasLaunched) {
            tvPrefs.edit().putBoolean("tv_has_launched", true).apply()
            TvNotificationQueue.post(
                context.getString(R.string.tv_notification_welcome),
                NotificationType.INFO,
            )
        }
    }

    /* ── Scaffold ──────────────────────────────────────────────────────────────────────── */
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onFocusChanged { rootHasFocus = it.hasFocus }
            .focusGroup(),
    ) {
    com.torve.android.ui.community.CatalogueNoticeHost {
        navController.popBackStack(TvRoutes.SUB_NAV_START, inclusive = false)
        selectedTopRoute = TvRoutes.SETTINGS
    }
    TvScaffold(
        isFullscreen = isPlayerRoute || isSubRouteActive,
        // Existing content padding already protects part of the focus bounds.
        pageGutter = when (contentTopRoute) {
            TvRoutes.HOME -> 22.dp
            TvRoutes.SETTINGS -> 12.dp
            else -> null
        },
        contentFocusEnabled = !isRailFocused || pendingContentEntryRoute != null || isSubRouteActive,
        showRail = showRail,
        showInfoPanel = showInfoPanel,
        infoPanel = null,
        leftRail = {
            // Always compose the rail so railFocusRequester stays attached.
            // Screens reference it in focusProperties { left = railFocusRequester };
            // if the composable is removed, focusSearch crashes on Left press.
            TvNavRail(
                    destinations = visibleTopDestinations,
                    enabledRoutes = topLevelRoutes,
                    selectedRoute = highlightedTopRoute,
                    activeRoute = selectedTopRoute,
                    isExpanded = false,
                    isVisible = showRail,
                    isFocusEnabled = !isSubRouteActive && !suppressRailForSettingsSubpageEntry &&
                        !(selectedTopRoute == TvRoutes.IPTV && hideRailForIptv && pendingRailEntryRoute == null),
                    settingsNeedAttention = providersNeedAttention,
                    railFocusRequester = railFocusRequester,
                    preferredEntryRoute = pendingRailEntryRoute,
                    preferredEntryRequestNonce = pendingRailEntryRequestNonce,
                    // Focus previews a page without requiring confirmation.
                    navigateOnFocus = true,
                    onRailFocusChanged = { hasFocus ->
                        menuReadyAt = null
                        isRailFocused = hasFocus
                        if (hasFocus) {
                            focusedContentRoute = null
                            railInteractionEpoch++
                        }
                        // Only collapse immediately; expansion is debounced below
                        // to prevent the rail from flashing open during transient focus.
                        if (!hasFocus) {
                            isRailExpanded = false
                            pendingNavJob?.cancel()
                            pendingNavJob = null
                        }
                        highlightedTopRoute = pendingRailEntryRoute ?: selectedTopRoute
                    },
                    onPreferredEntryRouteConsumed = {
                        pendingRailEntryRoute = null
                    },
                    onMoveToContent = { route ->
                        Log.w("TvNavDebug", "MOVE_TO_CONTENT: selectedTopRoute $selectedTopRoute → $route")
                        pendingNavJob?.cancel()
                        pendingNavJob = null
                        pendingRailEntryRoute = null
                        confirmedTopRoute = route
                        highlightedTopRoute = route
                        pendingContentEntryRoute = route
                        if (route == TvRoutes.SETTINGS && selectedTopRoute != TvRoutes.SETTINGS) {
                            settingsDestination = TvSettingsDestination.MAIN
                            pendingSettingsDestinationReturnItemId = null
                        }
                        if (selectedTopRoute != route) {
                            selectedTopRoute = route
                        }
                        // Only use per-route focus targets here. Do NOT use
                        // headerPrimaryActionRequester — it's shared and may still
                        // be attached to the *previous* tab's hero overlay (recomposition
                        // hasn't happened yet). The focusRestoreTrigger LaunchedEffect
                        // handles the delayed fallback after recomposition.
                        requestContentFocusFromRail(route)
                    },
                    onConfirm = { route ->
                        Log.w("TvNavDebug", "CONFIRM: selectedTopRoute $selectedTopRoute → $route")
                        pendingNavJob?.cancel()
                        pendingNavJob = null
                        pendingRailEntryRoute = null
                        confirmedTopRoute = route
                        highlightedTopRoute = route
                        if (isSubRouteActive) {
                            navController.popBackStack(TvRoutes.SUB_NAV_START, inclusive = false)
                        }
                        if (route == TvRoutes.SETTINGS && selectedTopRoute != TvRoutes.SETTINGS) {
                            settingsDestination = TvSettingsDestination.MAIN
                            pendingSettingsDestinationReturnItemId = null
                        }
                        selectedTopRoute = route
                        if (route == TvRoutes.SETTINGS && providersNeedAttention && com.torve.android.tv.screens.fireSettings) {
                            settingsDestination = TvSettingsDestination.MAIN
                            canonicalSettingsEntryAction = "tests"
                            canonicalSettingsEntryNonce++
                            attentionShortcutNonce = canonicalSettingsEntryNonce
                        }
                        // Move focus into the content area — same as onMoveToContent.
                        // Previously Enter/Center only selected the tab but left focus
                        // on the rail, so the user couldn't enter content pages.
                        pendingContentEntryRoute = route
                        requestContentFocusFromRail(route)
                    },
                    onHighlight = {
                        railInteractionEpoch++
                        pendingNavJob?.cancel()
                        pendingNavJob = null
                        pendingContentEntryRoute = null
                        pendingRailEntryRoute = null
                    },
                    onNavigate = { route ->
                        if (route == selectedTopRoute) return@TvNavRail
                        if (isSubRouteActive) return@TvNavRail
                        pendingNavJob = navDebounceScope.launch {
                            // Coalesce remote key repeats into one destination.
                            // Center/Right still commits immediately through
                            // onMoveToContent; focus-only previews wait briefly.
                            delay(280L)
                            if (!isRailFocused || isSubRouteActive) {
                                return@launch
                            }
                            highlightedTopRoute = route
                            if (route == TvRoutes.SETTINGS && selectedTopRoute != TvRoutes.SETTINGS) {
                                settingsDestination = TvSettingsDestination.MAIN
                            }
                            selectedTopRoute = route
                        }
                    },
                )
        },
        pageBackground = {
            when {
                contentTopRoute == TvRoutes.HOME && !isSubRouteActive ->
                    homeBackdrop?.let { com.torve.android.tv.screens.TvHomeBackdrop(it) }
                contentTopRoute == TvRoutes.IPTV -> Box(Modifier.fillMaxSize().background(tvIptvBackgroundBrush))
                contentTopRoute == TvRoutes.SEARCH &&
                    (!settingsState.tmdbExtensionsLoaded || settingsState.tmdbCatalogueEnabled) -> {
                    Box(Modifier.fillMaxSize().background(com.torve.android.ui.theme.Obsidian))
                }
                else -> Unit
            }
        },
        background = {
            if ((contentTopRoute != TvRoutes.HOME || homeBackdrop == null) && !com.torve.android.ui.community.LocalPersonalAppearance.current.active && showHero && heroArtworkReady && settledHeroArtworkItem != null) {
                TvHeroBackground(featuredItem = settledHeroArtworkItem)
            }
        },
        content = {
            Box(modifier = Modifier.fillMaxSize()) {
                /* ── Layer 1: Keep-alive tab screens ───────────────────────── */
                val stateHolder = rememberSaveableStateHolder()
                // Keep tab content composed even when a sub-route (Details, See All) is active,
                // but hide it visually. This prevents focus from falling to the rail during
                // content-to-details transitions (which caused the nav rail to flash).
                val activeTabRoute = contentTopRoute
                val tabContentVisible = !isSubRouteActive
                // Reuse only the three browse pages visited during this sidebar
                // interaction. Keep the entered page mounted, releasing its
                // neighbours when focus enters content or the viewer changes.
                val browseRoutes = remember { listOf(TvRoutes.HOME, TvRoutes.MOVIES, TvRoutes.SHOWS) }
                val browsing = isRailFocused && tabContentVisible && activeTabRoute in browseRoutes
                var previews by remember(signedInUserId, activeProfileId, topLevelRoutes) {
                    mutableStateOf(emptySet<String>())
                }
                LaunchedEffect(browsing, activeTabRoute) {
                    previews = if (browsing) previews + activeTabRoute else emptySet()
                }
                val retained = if (browsing) previews else emptySet()
                // Preserve rail geometry without composing the hidden page's hero.
                val reservedHero: @Composable () -> Unit = {}

                // The hero overlay's primary-action button is only attached to a
                // node when displayedFeaturedItem != null (TvHeroOverlay gates its
                // action row behind a non-null item). When the item is missing,
                // headerPrimaryActionRequester has no host node, so any focusProperties
                // edge that targets it (e.g. `up = …` or rail row UP redirect) will
                // throw "FocusRequester is not initialized" the moment the user
                // presses a direction key — the crash is caught and swallowed by
                // TvMainActivity, but Compose's focus state ends up stuck.
                // Pass null downstream when the requester isn't safe to target.
                val heroPrimaryActionRequester: FocusRequester? = null

                // Shared hero overlay content — only attached to the visible tab.
                val heroOverlayContent: (@Composable () -> Unit) = {
                    val heroItem = displayedHeroItem
                    val heroLogoLookupInFlight = heroItem?.let {
                        it.logoUrl.isNullOrBlank() && !heroLogoCheckedAt.containsKey("${it.type}:${it.id}")
                    } == true
                    val heroInWatchlist = heroItem?.let {
                        watchlistViewModel.isInWatchlist(it.id)
                    } == true
                    TvHeroOverlay(
                        featuredItem = heroItem,
                        sectionTitle = sectionTitle,
                        subtitle = sectionSubtitle,
                        primaryActionFocusRequester = headerPrimaryActionRequester,
                        railFocusRequester = railFocusRequester,
                        onDetailsFeatured = {
                            heroItem?.let {
                                navController.navigateToTvDetails(it)
                            }
                        },
                        onTrailerFeatured = {
                            heroItem?.let { item ->
                                val trailerKey = item.trailerKey
                                if (trailerKey.isNullOrBlank() || !launchTvTrailer(context, trailerKey)) {
                                    TvNotificationQueue.post(
                                        context.getString(R.string.tv_notification_trailer_unavailable),
                                        NotificationType.ERROR,
                                    )
                                }
                            }
                        },
                        isInWatchlist = heroInWatchlist,
                        onWatchlistToggle = {
                            heroItem?.let {
                                watchlistViewModel.toggleWatchlist(it)
                            }
                        },
                        logoLookupInFlight = heroLogoLookupInFlight,
                        allowLogoArtwork = heroArtworkReady,
                        topPadding = when (contentTopRoute) {
                            TvRoutes.JELLYFIN -> 12.dp
                            TvRoutes.LIBRARY -> 12.dp
                            else -> 24.dp
                        },
                        compact = contentTopRoute == TvRoutes.LIBRARY,
                    )
                }

                /* ── Layer 1a: Home ──────────────────────────────────────── */
                val isHomeVisible = activeTabRoute == TvRoutes.HOME && tabContentVisible
                if (activeTabRoute == TvRoutes.HOME || TvRoutes.HOME in retained) stateHolder.SaveableStateProvider(TvRoutes.HOME) {
                    DisposableEffect(Unit) {
                        onDispose { unregisterDestinationFocus(TvRoutes.HOME) }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .zIndex(if (isHomeVisible) 1f else 0f)
                            .graphicsLayer { alpha = if (isHomeVisible) 1f else 0f }
                            // Move off-screen when hidden to prevent spatial focus
                            // from finding Home content before recomposition updates
                            // the focusProperties canFocus flag.
                            .offset(x = if (isHomeVisible) 0.dp else 10000.dp)
                            .focusGroup()
                            .focusProperties {
                                if (!isHomeVisible) {
                                    canFocus = false
                                    enter = { FocusRequester.Cancel }
                                } else if (showHero && TvRoutes.HOME in heroRoutes) {
                                    heroPrimaryActionRequester?.let { up = it }
                                }
                            }
                            .then(
                                if (!isHomeVisible) Modifier.clearAndSetSemantics {} else Modifier
                            ),
                    ) {
                        val homeHeroOverlay: (@Composable () -> Unit)? =
                            when {
                                isHomeVisible && showHero -> heroOverlayContent
                                !isHomeVisible && browsing -> reservedHero
                                else -> null
                            }

                        TvHomeScreen(
                            onSkipSetup = { moveFocusToRailForRoute(TvRoutes.HOME) },
                            onOpenSetup = setup@{ action ->
                                pendingNavJob?.cancel()
                                pendingNavJob = null
                                if (action == com.torve.android.tv.screens.TvSetupAction.LIVE) {
                                    if (TvRoutes.IPTV !in topLevelRoutes) return@setup
                                    selectedTopRoute = TvRoutes.IPTV
                                    highlightedTopRoute = TvRoutes.IPTV
                                    confirmedTopRoute = TvRoutes.IPTV
                                    pendingRailEntryRoute = null
                                    requestContentFocusFromRail(TvRoutes.IPTV)
                                    return@setup
                                }
                                settingsFromHome = true
                                settingsDestination = TvSettingsDestination.MAIN
                                pendingSettingsAppLinkItemId = null
                                channelSettingsEntryItemId = if (action == com.torve.android.tv.screens.TvSetupAction.PLAYLIST)
                                    TvSettingsItemIds.LIBRARY_ADD_PLAYLIST else null
                                canonicalSettingsEntryAction = action.settingsAction
                                canonicalSettingsEntryNonce++
                                selectedTopRoute = TvRoutes.SETTINGS
                                highlightedTopRoute = TvRoutes.SETTINGS
                                confirmedTopRoute = TvRoutes.SETTINGS
                                pendingRailEntryRoute = null
                                pendingContentEntryRoute = null
                                focusRestoreTrigger++
                            },
                            onWebReplayClick = { navController.navigate("web_replay/${android.net.Uri.encode(it)}") },
                            onWebReplaySettingsClick = { navController.navigate("web_replay_settings") },
                            onWebReplaysClick = { navController.navigate("web_replays") },
                            onResumeEntry = { entry ->
                                if (TvPremiumAccess.isPremiumLocked(TvEntitledFeature.STREAM_PLAYBACK, accessTier)) {
                                    requestLifetimeUnlock(TvEntitledFeature.STREAM_PLAYBACK)
                                } else rootScope.launch {
                                    val item = withContext(Dispatchers.IO) { entry.item.resolveForTvDetails(metadataRepo) }
                                    if (item == null) {
                                        TvNotificationQueue.post("Could not open details for ${entry.item.title}.",
                                            NotificationType.ERROR)
                                    } else {
                                        pushFocusReturnEntry(TvRoutes.HOME)
                                        navController.navigateToTvDetails(item, autoPlay = true,
                                            season = entry.season, episode = entry.episode)
                                    }
                                }
                            },
                            onEpisodeClick = { next ->
                                pushFocusReturnEntry(TvRoutes.HOME)
                                if (!navController.openExtensionDetailIfNeeded(next.show, tv = true,
                                        season = next.season, episode = next.episode.episodeNumber)) {
                                    next.show.tmdbId?.let { id -> navController.navigate(TvRoutes.details("tv", id, focusEpisodes = true,
                                        season = next.season, episode = next.episode.episodeNumber)) }
                                }
                            },
                            railFocusRequester = railFocusRequester,
                            headerFocusRequester = heroPrimaryActionRequester,
                            onMediaClick = { item ->
                                rootScope.launch {
                                    if (item.id.startsWith("jf_") && item.type == MediaType.MOVIE) {
                                        pushFocusReturnEntry(TvRoutes.HOME)
                                        navController.navigateToTvDetails(item)
                                        return@launch
                                    }
                                    val resolved = withContext(Dispatchers.IO) {
                                        item.resolveForTvDetails(metadataRepo)
                                    }
                                    if (resolved == null) {
                                        TvNotificationQueue.post(
                                            "Could not open details for ${item.title}.",
                                            NotificationType.ERROR,
                                        )
                                        return@launch
                                    }
                                    pushFocusReturnEntry(TvRoutes.HOME)
                                    navController.navigateToTvDetails(resolved)
                                }
                            },
                            onPlayLocalFile = { item, absolutePath ->
                                // Single-OK path for downloaded items: jump
                                // straight to the player route, no detail
                                // detour. file:// URL goes through the same
                                // ExoPlayer flow as a remote URL.
                                pushFocusReturnEntry(TvRoutes.HOME)
                                val mediaType =
                                    if (item.type == MediaType.SERIES) "tv" else "movie"
                                navController.navigate(
                                    TvRoutes.player(
                                        url = "file://$absolutePath",
                                        fallbackUrl = "",
                                        title = item.title,
                                        mediaId = item.id,
                                        mediaType = mediaType,
                                        posterUrl = item.posterUrl.orEmpty(),
                                        backdropUrl = item.backdropUrl.orEmpty(),
                                        showTmdbId = if (mediaType == "tv") item.tmdbId else null,
                                        showImdbId = item.imdbId,
                                        // Prompt 24: if local playback fails (file moved /
                                        // codec mismatch), let PlayerScreen advance through
                                        // the chain instead of bouncing back to Home.
                                        autoSourceSelection = true,
                                    ),
                                )
                            },
                            onPlayLanRoute = { item, lanUrl ->
                                // Single-OK path for LAN-available items.
                                // PendingLanPlaybackHandoff was staged by
                                // TvHomeScreen — PlayerScreen consumes it
                                // before play() and attaches X-Torve-Lan-Auth.
                                pushFocusReturnEntry(TvRoutes.HOME)
                                val mediaType =
                                    if (item.type == MediaType.SERIES) "tv" else "movie"
                                navController.navigate(
                                    TvRoutes.player(
                                        url = lanUrl,
                                        fallbackUrl = "",
                                        title = item.title,
                                        mediaId = item.id,
                                        mediaType = mediaType,
                                        posterUrl = item.posterUrl.orEmpty(),
                                        backdropUrl = item.backdropUrl.orEmpty(),
                                        showTmdbId = if (mediaType == "tv") item.tmdbId else null,
                                        showImdbId = item.imdbId,
                                        // Prompt 24: if LAN playback fails (desktop hub
                                        // dropped, network blip), let PlayerScreen advance
                                        // to provider/redownload via trySwitchToStableSource
                                        // instead of dumping the user back to Home.
                                        autoSourceSelection = true,
                                    ),
                                )
                            },
                            onLiveChannelClick = { enriched ->
                                if (TvPremiumAccess.isPremiumLocked(
                                        TvEntitledFeature.STREAM_PLAYBACK,
                                        accessTier,
                                    )
                                ) {
                                    requestLifetimeUnlock(TvEntitledFeature.STREAM_PLAYBACK)
                                } else {
                                    navController.navigate(
                                        TvRoutes.livePlayer(
                                            channelUrl = enriched.channel.url,
                                            channelName = enriched.channel.name,
                                            groupName = enriched.channel.groupTitle.orEmpty(),
                                        ),
                                    ) { launchSingleTop = true }
                                }
                            },
                            isActive = isHomeVisible,
                            menuFocused = isRailFocused,
                            onBackdrop = { homeBackdrop = it },
                            onFirstContentRequester = { registerFirstContentFocus(TvRoutes.HOME, it) },
                            onContentFocused = { markContentFocused(TvRoutes.HOME, it) },
                            registerFocusHandle = { handle -> registerTopLevelFocusHandle(TvRoutes.HOME, handle) },
                            onMediaFocused = if (isHomeVisible) onBrowseMediaFocused else null,
                            progressResolver = ::resolvedProgress,
                            contextMenuActionsForItem = contextMenuActionsForItem,
                            onContextMenuAction = onContextMenuAction,
                            onSeeAll = { railKey, title ->
                                if (railKey == "up_next") {
                                    pushFocusReturnEntry(TvRoutes.HOME)
                                    navController.navigate(TvRoutes.WATCHING_HUB)
                                } else {
                                val mt = when {
                                    railKey.startsWith("upcoming_schedule") -> "tv"
                                    railKey.contains("movie") -> "movie"
                                    railKey.contains("show") || railKey.contains("tv") -> "tv"
                                    else -> "movie"
                                }
                                navigateToSeeAll(railKey, title, mt)
                                }
                            },
                            heroOverlay = homeHeroOverlay,
                            browseLayout = TvBrowseLayout.POSTER_ONLY,
                            shouldAutoFocus = pendingContentEntryRoute == TvRoutes.HOME,
                        )
                    }
                }

                /* ── Layer 1b: Active destination ─────────────────────────── */
                val destinations = if (browsing) browseRoutes else listOf(activeTabRoute)
                destinations.filter { it != TvRoutes.HOME && it in topLevelRoutes &&
                    (it == activeTabRoute || it in retained) }.forEach { tabRoute -> key(tabRoute) {
                    val isTabVisible = tabRoute == activeTabRoute && tabContentVisible
                    stateHolder.SaveableStateProvider(tabRoute) {
                        DisposableEffect(tabRoute) {
                            onDispose { unregisterDestinationFocus(tabRoute) }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .zIndex(if (isTabVisible) 1f else 0f)
                                .graphicsLayer { alpha = if (isTabVisible) 1f else 0f }
                                .offset(x = if (isTabVisible) 0.dp else 10000.dp)
                                .focusGroup()
                                .focusProperties {
                                    if (!isTabVisible) {
                                        canFocus = false
                                        enter = { FocusRequester.Cancel }
                                    }
                                    if (showHero && tabRoute in heroRoutes) {
                                        heroPrimaryActionRequester?.let { up = it }
                                    }
                                }
                                .then(
                                    if (!isTabVisible) Modifier.clearAndSetSemantics {} else Modifier,
                                ),
                        ) {
                            val tabHeroOverlay: (@Composable () -> Unit)? =
                                when {
                                    isTabVisible && showHero && tabRoute in heroRoutes -> heroOverlayContent
                                    !isTabVisible && browsing && tabRoute == TvRoutes.MOVIES && settingsState.moviesHeroEnabled -> reservedHero
                                    !isTabVisible && browsing && tabRoute == TvRoutes.SHOWS && settingsState.showsHeroEnabled -> reservedHero
                                    else -> null
                                }

                            when (tabRoute) {
                                    TvRoutes.MOVIES -> TvMoviesScreen(
                                        railFocusRequester = railFocusRequester,
                                        headerFocusRequester = heroPrimaryActionRequester,
                                        heroOverlay = tabHeroOverlay,
                                        onMediaClick = { item ->
                                            pushFocusReturnEntry(TvRoutes.MOVIES)
                                            navController.navigateToTvDetails(item)
                                        },
                                        onFirstContentRequester = { registerFirstContentFocus(TvRoutes.MOVIES, it) },
                                        onContentFocused = { markContentFocused(TvRoutes.MOVIES, it) },
                                        registerFocusHandle = { handle -> registerTopLevelFocusHandle(TvRoutes.MOVIES, handle) },
                                        onMediaFocused = { item ->
                                            if (isTabVisible) onBrowseMediaFocused(item)
                                        },
                                        onClearMediaFocus = {
                                            if (isTabVisible) focusedMediaItem = null
                                        },
                                        progressResolver = ::resolvedProgress,
                                        contextMenuActionsForItem = contextMenuActionsForItem,
                                        onContextMenuAction = onContextMenuAction,
                                        onSeeAll = { railKey, title -> navigateToSeeAll(railKey, title, "movie") },
                                        initialSearchQuery = searchSeedQuery.takeIf { selectedTopRoute == TvRoutes.MOVIES },
                                        browseLayout = TvBrowseLayout.POSTER_ONLY,
                                        shouldAutoFocus = isTabVisible && pendingContentEntryRoute == TvRoutes.MOVIES,
                                        autoFocusRequestNonce = contentEntryRequestNonce,
                                    )

                                    TvRoutes.SHOWS -> TvShowsScreen(
                                        railFocusRequester = railFocusRequester,
                                        headerFocusRequester = heroPrimaryActionRequester,
                                        heroOverlay = tabHeroOverlay,
                                        onMediaClick = { item ->
                                            pushFocusReturnEntry(TvRoutes.SHOWS)
                                            navController.navigateToTvDetails(item)
                                        },
                                        onFirstContentRequester = { registerFirstContentFocus(TvRoutes.SHOWS, it) },
                                        onContentFocused = { markContentFocused(TvRoutes.SHOWS, it) },
                                        registerFocusHandle = { handle -> registerTopLevelFocusHandle(TvRoutes.SHOWS, handle) },
                                        onMediaFocused = { item ->
                                            if (isTabVisible) onBrowseMediaFocused(item)
                                        },
                                        onClearMediaFocus = {
                                            if (isTabVisible) focusedMediaItem = null
                                        },
                                        progressResolver = ::resolvedProgress,
                                        contextMenuActionsForItem = contextMenuActionsForItem,
                                        onContextMenuAction = onContextMenuAction,
                                        onSeeAll = { railKey, title -> navigateToSeeAll(railKey, title, "tv") },
                                        initialSearchQuery = searchSeedQuery.takeIf { selectedTopRoute == TvRoutes.SHOWS },
                                        browseLayout = TvBrowseLayout.POSTER_ONLY,
                                        shouldAutoFocus = isTabVisible && pendingContentEntryRoute == TvRoutes.SHOWS,
                                        autoFocusRequestNonce = contentEntryRequestNonce,
                                    )

                                    TvRoutes.SEARCH -> TvSearchScreen(
                                        drawBackground = false,
                                        isScreenActive = isTabVisible,
                                        contextMenuActionsForItem = contextMenuActionsForItem,
                                        onContextMenuAction = onContextMenuAction,
                                        railFocusRequester = railFocusRequester,
                                        onMediaClick = { item ->
                                            pushFocusReturnEntry(TvRoutes.SEARCH)
                                            navController.navigateToTvDetails(item)
                                        },
                                        onFirstContentRequester = { registerFirstContentFocus(TvRoutes.SEARCH, it) },
                                        onContentFocused = { markContentFocused(TvRoutes.SEARCH, it) },
                                        initialQuery = searchSeedQuery.orEmpty(),
                                        shouldAutoFocus = pendingContentEntryRoute == TvRoutes.SEARCH &&
                                            lastFocusedContentByRoute[TvRoutes.SEARCH] == null,
                                        registerFocusHandle = { handle -> registerTopLevelFocusHandle(TvRoutes.SEARCH, handle) },
                                    )

                                    TvRoutes.IPTV -> {
                                        val channelsViewModel = remember { channelScreen.get() }
                                        val openChannelSettings: (String) -> Unit = { itemId ->
                                            channelSettingsEntryItemId = itemId
                                            openSettingsToChannels = true
                                            pendingSettingsAppLinkItemId = null
                                            Log.i("TvSettingsFocus", "channel_link_open item=$itemId")
                                            settingsDestination = TvSettingsDestination.MAIN
                                            // An explicit shortcut owns the new focus position. Clear the
                                            // old row before scrolling can virtualize it and queue a repair.
                                            settingsFocusStateMachine.beginCategorySwitch(TvSettingsCategory.LIBRARY)
                                            pendingNavJob?.cancel()
                                            pendingNavJob = null
                                            selectedTopRoute = TvRoutes.SETTINGS
                                            highlightedTopRoute = TvRoutes.SETTINGS
                                            confirmedTopRoute = TvRoutes.SETTINGS
                                            pendingRailEntryRoute = null
                                            pendingContentEntryRoute = null
                                            focusRestoreTrigger++
                                        }
                                        Box(Modifier.fillMaxSize()) {
                                        TvIptvScreen(
                                            previewAllowed = !TvPremiumAccess.isPremiumLocked(TvEntitledFeature.STREAM_PLAYBACK, accessTier),
                                            drawBackground = false,
                                            viewModel = channelsViewModel,
                                            railFocusRequester = railFocusRequester,
                                            isSignedIn = isSignedIn,
                                            onChannelPlay = { channel ->
                                                if (TvPremiumAccess.isPremiumLocked(TvEntitledFeature.STREAM_PLAYBACK, accessTier)) {
                                                    requestLifetimeUnlock(TvEntitledFeature.STREAM_PLAYBACK)
                                                } else if (!ActivePlaybackState.retuneLive(channel)) {
                                                    navController.navigate(
                                                        TvRoutes.livePlayer(
                                                            channelUrl = channel.url,
                                                            channelName = channel.name,
                                                            groupName = channel.groupTitle.orEmpty(),
                                                        ),
                                                    ) {
                                                        launchSingleTop = true
                                                    }
                                                }
                                            },
                                            onProgrammePlayFromBeginning = { channel, programme, replayUrl ->
                                                if (TvPremiumAccess.isPremiumLocked(TvEntitledFeature.STREAM_PLAYBACK, accessTier)) {
                                                    requestLifetimeUnlock(TvEntitledFeature.STREAM_PLAYBACK)
                                                } else {
                                                    ActivePlaybackState.stopAndClear()
                                                    navController.navigate(
                                                        TvRoutes.livePlayer(
                                                            channelUrl = channel.url,
                                                            channelName = channel.name,
                                                            groupName = channel.groupTitle.orEmpty(),
                                                            replayUrl = replayUrl,
                                                            replayStartMs = programme.startTime,
                                                            replayEndMs = programme.endTime,
                                                            replayTitle = programme.title,
                                                        ),
                                                    ) {
                                                        launchSingleTop = true
                                                    }
                                                }
                                            },
                                            onOpenEpgSettings = {
                                                openChannelSettings(TvSettingsItemIds.LIBRARY_MANAGE_CHANNELS)
                                            },
                                            onAddPlaylist = {
                                                openChannelSettings(TvSettingsItemIds.LIBRARY_ADD_PLAYLIST)
                                            },
                                            onOpenChannelSources = {
                                                val playlistId = channelsViewModel.state.value.selectedPlaylistId
                                                    ?: channelsViewModel.state.value.playlists.firstOrNull()?.id
                                                openChannelSettings(playlistId?.let { "settings/library/playlist/$it" }
                                                    ?: TvSettingsItemIds.LIBRARY_CHANNELS)
                                            },
                                            onOpenAccountSettings = {
                                                openSettingsToChannels = false
                                                pendingSettingsAppLinkItemId = TvSettingsItemIds.ACCOUNT_AUTH_EMAIL
                                                settingsDestination = TvSettingsDestination.MAIN
                                                settingsFocusStateMachine.selectedCategory = TvSettingsCategory.ACCOUNT
                                                settingsFocusStateMachine.requestRestore(
                                                    itemId = TvSettingsItemIds.ACCOUNT_AUTH_EMAIL,
                                                    reason = "channels_sign_in",
                                                )
                                                pendingNavJob?.cancel()
                                                pendingNavJob = null
                                                selectedTopRoute = TvRoutes.SETTINGS
                                                highlightedTopRoute = TvRoutes.SETTINGS
                                                confirmedTopRoute = TvRoutes.SETTINGS
                                                pendingRailEntryRoute = null
                                                pendingContentEntryRoute = TvRoutes.SETTINGS
                                                focusRestoreTrigger++
                                            },
                                            onFirstContentRequester = { registerFirstContentFocus(TvRoutes.IPTV, it) },
                                            onContentFocused = { markContentFocused(TvRoutes.IPTV, it) },
                                            shouldAutoFocus = pendingContentEntryRoute == TvRoutes.IPTV && !showCredentialTransferNudge,
                                            autoFocusRequestNonce = contentEntryRequestNonce,
                                            isActive = isTabVisible,
                                            isSubRouteActive = isSubRouteActive,
                                            playbackReturnChannel = iptvPlaybackReturnChannel,
                                            onPlaybackReturnHandled = { iptvPlaybackReturnChannel = null },
                                            isRailFocused = isRailFocused,
                                            isRailExpanded = isRailExpanded,
                                            onCollapseRail = { isRailExpanded = false },
                                            onNavigateUp = {
                                                moveFocusToRailForRoute(TvRoutes.IPTV)
                                            },
                                        )
                                        }
                                    }

                                    TvRoutes.JELLYFIN -> com.torve.android.tv.screens.TvServerLibraryScreen(
                                        rail = railFocusRequester,
                                        onSetup = { navController.navigate(TvRoutes.SETTINGS) },
                                        onFirst = { registerFirstContentFocus(TvRoutes.JELLYFIN, it) },
                                        onFocused = { markContentFocused(TvRoutes.JELLYFIN, it) },
                                        register = { registerTopLevelFocusHandle(TvRoutes.JELLYFIN, it) },
                                        autoFocus = pendingContentEntryRoute == TvRoutes.JELLYFIN,
                                        onPerson = { id -> pushFocusReturnEntry(TvRoutes.JELLYFIN); navController.navigate("tv_person/$id") },
                                        onPlay = { url, title, item ->
                                            pushFocusReturnEntry(TvRoutes.JELLYFIN)
                                            navController.navigate(TvRoutes.player(url = url, fallbackUrl = "", title = title,
                                                mediaId = item?.id.orEmpty(), mediaType = if (item?.type == MediaType.SERIES) "series" else "movie",
                                                posterUrl = item?.posterUrl.orEmpty(), backdropUrl = item?.backdropUrl.orEmpty()))
                                        },
                                    )

                                    TvRoutes.LIBRARY -> TvLibraryScreen(
                                        onFindTitle = {
                                            selectedTopRoute = TvRoutes.SEARCH
                                            highlightedTopRoute = TvRoutes.SEARCH
                                            confirmedTopRoute = TvRoutes.SEARCH
                                            pendingContentEntryRoute = TvRoutes.SEARCH
                                            focusRestoreTrigger++
                                        },
                                        onOpenEpisode = { item, season, episode ->
                                            pushFocusReturnEntry(TvRoutes.LIBRARY)
                                            if (!navController.openExtensionDetailIfNeeded(item, tv = true, season = season, episode = episode)) {
                                                val id = item.tmdbId ?: item.id.removePrefix("tmdb:").toIntOrNull()
                                                if (id != null) navController.navigate(TvRoutes.details(if (item.type == MediaType.SERIES) "tv" else "movie", id, season = season ?: -1, episode = episode ?: -1))
                                                else navController.navigateToTvDetails(item)
                                            }
                                        },
                                        onOpenLibraryTool = { tool ->
                                            pushFocusReturnEntry(TvRoutes.LIBRARY)
                                            when (tool) {
                                                "favorites", "history", "cloud", "requests" -> navController.navigate("tv_library_collection/$tool")
                                                "mdblist" -> navController.navigate("tv_mdblist")
                                                "collections" -> navController.navigate("tv_collections")
                                                "jellyfin" -> {
                                                    val destination = TvRoutes.JELLYFIN
                                                    selectedTopRoute = destination; highlightedTopRoute = destination; confirmedTopRoute = destination
                                                    pendingContentEntryRoute = destination; focusRestoreTrigger++
                                                }
                                                "receive" -> navController.navigate("transfer_receive_tv")
                                            }
                                        },
                                        onOpenFiles = { pushFocusReturnEntry(TvRoutes.LIBRARY); navController.navigate(TvRoutes.FILES) },
                                        onOpenCalendar = {
                                            pushFocusReturnEntry(TvRoutes.LIBRARY)
                                            navController.navigate(TvRoutes.WATCHING_HUB + "?calendar=true")
                                        },
                                        onOpenWatchingHub = { pushFocusReturnEntry(TvRoutes.LIBRARY); navController.navigate(TvRoutes.WATCHING_HUB) },
                                        onOpenCatalogGroups = { pushFocusReturnEntry(TvRoutes.LIBRARY); navController.navigate(TvRoutes.CATALOG_GROUPS) },
                                        onOpenTraktLists = { pushFocusReturnEntry(TvRoutes.LIBRARY); navController.navigate(TvRoutes.traktLists()) },
                                        onOpenProfiles = { pushFocusReturnEntry(TvRoutes.LIBRARY); navController.navigate(TvRoutes.PROFILES) },
                                        railFocusRequester = railFocusRequester,
                                        headerFocusRequester = heroPrimaryActionRequester,
                                        favoriteMediaItems = favoriteMediaItems,
                                        heroOverlay = tabHeroOverlay,
                                        onMediaClick = { item ->
                                            pushFocusReturnEntry(TvRoutes.LIBRARY)
                                            navController.navigateToTvDetails(item)
                                        },
                                        onFirstContentRequester = { registerFirstContentFocus(TvRoutes.LIBRARY, it) },
                                        onContentFocused = { markContentFocused(TvRoutes.LIBRARY, it) },
                                        registerFocusHandle = { handle -> registerTopLevelFocusHandle(TvRoutes.LIBRARY, handle) },
                                        onMediaFocused = onBrowseMediaFocused,
                                        progressResolver = ::resolvedProgress,
                                        contextMenuActionsForItem = contextMenuActionsForItem,
                                        onContextMenuAction = onContextMenuAction,
                                        onSeeAll = { railKey, title ->
                                            val mt = if (railKey.contains("movie")) "movie" else "tv"
                                            navigateToSeeAll(railKey, title, mt)
                                        },
                                        shouldAutoFocus = pendingContentEntryRoute == TvRoutes.LIBRARY,
                                        isActive = isTabVisible,
                                        onVodItemPlay = { channel, item ->
                                            if (TvPremiumAccess.isPremiumLocked(TvEntitledFeature.STREAM_PLAYBACK, accessTier)) {
                                                requestLifetimeUnlock(TvEntitledFeature.STREAM_PLAYBACK)
                                            } else {
                                                pushFocusReturnEntry(TvRoutes.LIBRARY)
                                                navController.navigate(
                                                    com.torve.android.tv.nav.TvRoutes.player(
                                                        url = channel.url,
                                                        fallbackUrl = "",
                                                        title = item.title,
                                                        mediaId = item.id,
                                                        mediaType = if (item.type == MediaType.SERIES) "tv" else "movie",
                                                        posterUrl = item.posterUrl.orEmpty(),
                                                        backdropUrl = item.backdropUrl.orEmpty(),
                                                        restoreVodPoster = true,
                                                    ),
                                                ) { launchSingleTop = true }
                                            }
                                        },
                                        onVodSeriesOpen = { channel, item ->
                                            pushFocusReturnEntry(TvRoutes.LIBRARY)
                                            val seriesId = channel.kodiProps["vod_series_id"]
                                                ?: channel.url.hashCode().toString()
                                            val cacheKey = "vod_series_${channel.playlistId}_${seriesId}_${System.currentTimeMillis()}"
                                            TvScreenCache.put(cacheKey, TvVodSeriesDetailsArgs(channel, item))
                                            navController.navigate(TvRoutes.vodSeriesDetails(cacheKey)) {
                                                launchSingleTop = true
                                            }
                                        },
                                    )

                                    TvRoutes.SETTINGS -> com.torve.android.tv.components.TvSettingsStyle(
                                        enabled = com.torve.android.BuildConfig.FLAVOR.startsWith("amazon", true)
                                    ) {
                                    when (settingsDestination) {
                                        TvSettingsDestination.PAIRED_DEVICES -> {
                                            TvPairedDevicesScreen(
                                                onBack = {
                                                    val returnItemId = pendingSettingsDestinationReturnItemId
                                                        ?: TvSettingsItemIds.ACCOUNT_PAIRED_DEVICES
                                                    Log.d("TvSettingsFocus", "route_return item=$returnItemId reason=route_return")
                                                    settingsFocusStateMachine.requestRestore(
                                                        itemId = returnItemId,
                                                        reason = "route_return",
                                                    )
                                                    settingsDestination = TvSettingsDestination.MAIN
                                                    pendingSettingsDestinationReturnItemId = null
                                                    pendingContentEntryRoute = null
                                                },
                                                backButtonRequester = pairedDevicesFocusRequester,
                                                onFirstContentRequester = {},
                                                onContentFocused = {},
                                            )
                                        }
                                        TvSettingsDestination.ACTIVATED_DEVICES -> {
                                            TvManageDevicesScreen(
                                                onBack = {
                                                    val returnItemId = pendingSettingsDestinationReturnItemId
                                                        ?: TvSettingsItemIds.ACCOUNT_ACTIVATED_DEVICES
                                                    Log.d("TvSettingsFocus", "route_return item=$returnItemId reason=route_return")
                                                    settingsFocusStateMachine.requestRestore(
                                                        itemId = returnItemId,
                                                        reason = "route_return",
                                                    )
                                                    settingsDestination = TvSettingsDestination.MAIN
                                                    pendingSettingsDestinationReturnItemId = null
                                                    pendingContentEntryRoute = null
                                                },
                                                backButtonRequester = activatedDevicesFocusRequester,
                                                onFirstContentRequester = {},
                                                onContentFocused = {},
                                            )
                                        }
                                        TvSettingsDestination.MAIN -> {
                                            settingsMainState.SaveableStateProvider("settings-main:$signedInUserId:$activeProfileId") {
                                            TvSettingsScreen(
                                                entryAction = canonicalSettingsEntryAction,
                                                providerAttentionEntryNonce = attentionShortcutNonce,
                                                entryNonce = canonicalSettingsEntryNonce,
                                                onEntryConsumed = { canonicalSettingsEntryAction = null },
                            onWebReplaySettingsClick = { navController.navigate("web_replay_settings") },
                            onMdbListManageClick = { navController.navigate("tv_mdblist") },
                            onCommunityAppearanceClick = { navController.navigate("tv_appearance_refinements") },
                            onSavedCollectionsClick = { navController.navigate("tv_collections") },
                            onCollectionMediaClick = { item ->
                                pushFocusReturnEntry(TvRoutes.SETTINGS)
                                navController.navigateToTvDetails(item)
                            },
                            onCloudBackupClick = { navController.navigate("tv_cloud_backup") },
                            onProfilesClick = { navController.navigate(TvRoutes.PROFILES) },
                            onProfileChanged = {
                                selectedTopRoute = TvRoutes.HOME
                                highlightedTopRoute = TvRoutes.HOME
                                confirmedTopRoute = TvRoutes.HOME
                                pendingContentEntryRoute = TvRoutes.HOME
                            },
                            onJellyfinClick = {
                                selectedTopRoute = TvRoutes.JELLYFIN; highlightedTopRoute = TvRoutes.JELLYFIN; confirmedTopRoute = TvRoutes.JELLYFIN
                                pendingContentEntryRoute = TvRoutes.JELLYFIN; focusRestoreTrigger++
                            },
                                                railFocusRequester = railFocusRequester,
                                                onFirstContentRequester = { requester ->
                                                    registerFirstContentFocus(TvRoutes.SETTINGS, requester)
                                                },
                                                onContentFocused = { markContentFocused(TvRoutes.SETTINGS, it) },
                                                onMoveFocusToRail = {
                                                    suppressBackToHome = true
                                                    selectedTopRoute = TvRoutes.SETTINGS
                                                    highlightedTopRoute = TvRoutes.SETTINGS
                                                    confirmedTopRoute = TvRoutes.SETTINGS
                                                    pendingContentEntryRoute = null
                                                    pendingRailEntryRoute = TvRoutes.SETTINGS
                                                },
                                                mainEntryFocusRequester = settingsMainEntryFocusRequester,
                                                homeLayoutFocusRequester = settingsHomeLayoutCardRequester,
                                                ratingsFocusRequester = settingsRatingsCardRequester,
                                                onNavigateToHomeLayout = {
                                                    pendingSettingsSubpageEntryRoute = TvRoutes.HOME_LAYOUT
                                                    pendingContentEntryRoute = TvRoutes.HOME_LAYOUT
                                                    focusedSettingsSubpageEntryRoute = null
                                                    navController.navigate(TvRoutes.HOME_LAYOUT)
                                                },
                                                onNavigateToRatings = {
                                                    pendingSettingsSubpageEntryRoute = TvRoutes.RATINGS_SETTINGS
                                                    pendingContentEntryRoute = TvRoutes.RATINGS_SETTINGS
                                                    focusedSettingsSubpageEntryRoute = null
                                                    navController.navigate(TvRoutes.RATINGS_SETTINGS)
                                                },
                                                onNavigateToPandaSetup = {
                                                    pendingPandaSetupReturnSettingsItemId = settingsFocusStateMachine.focusedItemId
                                                        ?: TvSettingsItemIds.ADVANCED_PANDA
                                                    navController.navigate(TvRoutes.PANDA_SETUP)
                                                },
                                                onNavigateToAutomationAdmin = {
                                                    navController.navigate(TvRoutes.AUTOMATION_ADMIN)
                                                },
                                                onNavigateToAutomationConnections = { attentionTarget ->
                                                    pendingAutomationConnectionReturnItemId = settingsFocusStateMachine.focusedItemId
                                                    navController.navigate(TvRoutes.automationConnections(attentionTarget))
                                                },
                                                onNavigateToSendCredentials = {
                                                    navController.navigate("transfer_send_tv")
                                                },
                                                onNavigateToReceiveCredentials = {
                                                    navController.navigate("transfer_receive_tv")
                                                },
                                                onNavigateToTransferDiagnostics = {
                                                    navController.navigate("transfer_diagnostics_tv")
                                                },
                                                onNavigateToReportIssue = {
                                                    navController.navigate("bug_report_tv")
                                                },
                                                onNavigateToWatchStats = {
                                                    navController.navigate(TvRoutes.WATCH_STATS)
                                                },
                                                onNavigateToPairingSignIn = {
                                                    navController.navigate("pairing_signin_tv")
                                                },
                                                onNavigateToPairedDevices = { itemId ->
                                                    pendingSettingsDestinationReturnItemId = itemId
                                                    settingsDestination = TvSettingsDestination.PAIRED_DEVICES
                                                    pendingContentEntryRoute = TvRoutes.SETTINGS
                                                    focusRestoreTrigger++
                                                },
                                                onNavigateToActivatedDevices = { itemId ->
                                                    pendingSettingsDestinationReturnItemId = itemId
                                                    settingsDestination = TvSettingsDestination.ACTIVATED_DEVICES
                                                    pendingContentEntryRoute = TvRoutes.SETTINGS
                                                    focusRestoreTrigger++
                                                },
                                                onAuthSuccess = {
                                                    pendingNavJob?.cancel()
                                                    pendingNavJob = null
                                                    suppressBackToHome = true
                                                    settingsDestination = TvSettingsDestination.MAIN
                                                    settingsFocusStateMachine.selectedCategory = TvSettingsCategory.ACCOUNT
                                                    settingsFocusStateMachine.requestRestore(
                                                        itemId = TvSettingsItemIds.ACCOUNT_AUTH_ACCOUNT,
                                                        reason = "auth_success",
                                                    )
                                                    selectedTopRoute = TvRoutes.SETTINGS
                                                    highlightedTopRoute = TvRoutes.SETTINGS
                                                    confirmedTopRoute = TvRoutes.SETTINGS
                                                    pendingRailEntryRoute = null
                                                    pendingContentEntryRoute = TvRoutes.SETTINGS
                                                    focusRestoreTrigger++
                                                },
                                                onRequestLifetimeUnlock = requestLifetimeUnlock,
                                                openToChannelsTab = openSettingsToChannels,
                                                channelSettingsEntryItemId = channelSettingsEntryItemId,
                                                onChannelSettingsBack = if (channelSettingsEntryItemId == null && !settingsFromHome) null else {
                                                    {
                                                        Log.i("TvSettingsFocus", "channel_link_return")
                                                        pendingNavJob?.cancel()
                                                        pendingNavJob = null
                                                        settingsFocusStateMachine.clearPendingRestore()
                                                        settingsFocusStateMachine.clearPendingFocusRepair()
                                                        channelSettingsEntryItemId = null
                                                        pendingSettingsAppLinkItemId = null
                                                        openSettingsToChannels = false
                                                        val caller = if (settingsFromHome) TvRoutes.HOME else TvRoutes.IPTV
                                                        settingsFromHome = false
                                                        selectedTopRoute = caller
                                                        highlightedTopRoute = caller
                                                        confirmedTopRoute = caller
                                                        pendingRailEntryRoute = null
                                                        pendingContentEntryRoute = caller
                                                        focusRestoreTrigger++
                                                    }
                                                },
                                                onChannelsTabConsumed = { openSettingsToChannels = false },
                                                openToSubscriptionSection = openSettingsToSubscription,
                                                onSubscriptionSectionConsumed = { openSettingsToSubscription = false },
                                                pairedDevicesFocusRequester = settingsPairedDevicesCardRequester,
                                                activatedDevicesFocusRequester = settingsActivatedDevicesCardRequester,
                                                settingsFocusController = settingsFocusStateMachine,
                                                isActive = isTabVisible,
                                                isRailFocused = isRailFocused,
                                            )
                                            }
                                        }
                                    }
                                    }
                                }
                        }
                    }
                }

                }

                /* ── Layer 2: Sub-route NavHost (details, player, see-all, sub-screens) ── */
                // When no sub-route is active, block focus from entering the empty NavHost
                // so it cannot steal focus from the keep-alive tab screens.
                val exposeSubRouteLayer = isSubRouteActive || ActivePlaybackState.session != null
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(if (exposeSubRouteLayer) 2f else -1f)
                        .alpha(if (exposeSubRouteLayer) 1f else 0f)
                        .offset(x = if (exposeSubRouteLayer) 0.dp else 10000.dp)
                        .focusProperties {
                            if (!exposeSubRouteLayer) {
                                enter = { FocusRequester.Cancel }
                            }
                        },
                ) {
                    com.torve.android.tv.components.TvSettingsStyle(enabled = selectedTopRoute == TvRoutes.SETTINGS) {
                    TvNavHost(
                        compactPlaybackBar = selectedTopRoute == TvRoutes.IPTV && !isSubRouteActive,
                        personalScopeKey = "$signedInUserId:$activeProfileId",
                        navController = navController,
                        railFocusRequester = railFocusRequester,
                        contextMenuActionsForItem = contextMenuActionsForItem,
                        onContextMenuAction = onContextMenuAction,
                        onSeeAllBack = {
                            pendingFocusBackRestore = popFocusReturnEntry()
                            pendingContentEntryRoute = null
                            pendingRailEntryRoute = null
                            navController.popBackStack()
                        },
                        onBackToFocusOrigin = {
                            pendingFocusBackRestore = popFocusReturnEntry()
                            navController.popBackStack()
                        },
                        onPairingSignInSuccess = {
                            focusReturnStack.clear()
                            pendingFocusBackRestore = null
                            pendingNavJob?.cancel()
                            pendingNavJob = null
                            suppressBackToHome = true
                            navController.popBackStack(TvRoutes.SUB_NAV_START, inclusive = false)
                            settingsDestination = TvSettingsDestination.MAIN
                            settingsFocusStateMachine.selectedCategory = TvSettingsCategory.ACCOUNT
                            settingsFocusStateMachine.requestRestore(
                                itemId = TvSettingsItemIds.ACCOUNT_AUTH_ACCOUNT,
                                reason = "phone_sign_in_success",
                            )
                            selectedTopRoute = TvRoutes.SETTINGS
                            highlightedTopRoute = TvRoutes.SETTINGS
                            confirmedTopRoute = TvRoutes.SETTINGS
                            pendingRailEntryRoute = null
                            pendingContentEntryRoute = TvRoutes.SETTINGS
                            focusRestoreTrigger++
                        },
                        onBeforeDetailsNavigateFromSeeAll = {
                            pushFocusReturnEntry(TvRoutes.SEE_ALL)
                        },
                        onVoiceSearchQuery = { query ->
                            focusReturnStack.clear()
                            pendingFocusBackRestore = null
                            searchSeedQuery = query
                            TvNotificationQueue.post(context.getString(R.string.tv_notification_search_query, query))
                            selectedTopRoute = TvRoutes.MOVIES
                            highlightedTopRoute = TvRoutes.MOVIES
                            confirmedTopRoute = TvRoutes.MOVIES
                            pendingContentEntryRoute = TvRoutes.MOVIES
                            navController.popBackStack(TvRoutes.SUB_NAV_START, inclusive = false)
                        },
                        onSettingsClick = {
                            focusReturnStack.clear()
                            pendingFocusBackRestore = null
                            navController.popBackStack(TvRoutes.SUB_NAV_START, inclusive = false)
                            selectedTopRoute = TvRoutes.SETTINGS
                            highlightedTopRoute = TvRoutes.SETTINGS
                            confirmedTopRoute = TvRoutes.SETTINGS
                            pendingContentEntryRoute = null
                        },
                        onHomeLayoutBack = {
                            Log.d("TvSettingsFocus", "route_return item=home_layout reason=route_return")
                            pendingSettingsSubpageEntryRoute = null
                            settingsFocusStateMachine.requestRestore(
                                itemId = TvSettingsItemIds.APPEARANCE_HOME_LAYOUT,
                                reason = "route_return",
                            )
                            navController.popBackStack()
                        },
                        onRatingsBack = {
                            Log.d("TvSettingsFocus", "route_return item=ratings reason=route_return")
                            pendingSettingsSubpageEntryRoute = null
                            settingsFocusStateMachine.requestRestore(
                                itemId = TvSettingsItemIds.APPEARANCE_RATINGS,
                                reason = "route_return",
                            )
                            navController.popBackStack()
                        },
                        onWatchStatsBack = {
                            Log.d("TvSettingsFocus", "route_return item=watch_stats reason=route_return")
                            pendingSettingsSubpageEntryRoute = null
                            settingsFocusStateMachine.selectedCategory = TvSettingsCategory.ABOUT
                            settingsFocusStateMachine.requestRestore(
                                itemId = TvSettingsItemIds.ABOUT_STATS,
                                reason = "route_return",
                            )
                            navController.popBackStack()
                        },
                        onPandaSetupBack = {
                            val returnItemId = pendingPandaSetupReturnSettingsItemId
                            if (returnItemId != null) {
                                Log.d("TvSettingsFocus", "route_return item=$returnItemId reason=panda_setup_return")
                                settingsDestination = TvSettingsDestination.MAIN
                                selectedTopRoute = TvRoutes.SETTINGS
                                highlightedTopRoute = TvRoutes.SETTINGS
                                confirmedTopRoute = TvRoutes.SETTINGS
                                pendingContentEntryRoute = TvRoutes.SETTINGS
                                settingsFocusStateMachine.requestRestore(
                                    itemId = returnItemId,
                                    reason = "panda_setup_return",
                                )
                                pendingPandaSetupReturnSettingsItemId = null
                                focusRestoreTrigger++
                            }
                            navController.popBackStack()
                        },
                        onAutomationConnectionsBack = {
                            pendingAutomationConnectionReturnItemId?.let { itemId ->
                                providerHealthEntries.firstOrNull {
                                    com.torve.android.tv.screens.providerAttentionItemId(it) == itemId
                                }?.let { providerHealthCoordinator.runCheck(it.providerKey) }
                                settingsFocusStateMachine.requestRestore(itemId, "provider_attention_return")
                                pendingContentEntryRoute = TvRoutes.SETTINGS
                                focusRestoreTrigger++
                            }
                            pendingAutomationConnectionReturnItemId = null
                            navController.popBackStack()
                        },
                        onRequestLifetimeUnlock = requestLifetimeUnlock,
                        onWatchedStatusChanged = { item, watched ->
                            updateWatchedProgressHint(item, watched)
                        },
                        onProfileSwitched = {
                            selectedTopRoute = TvRoutes.HOME
                            highlightedTopRoute = TvRoutes.HOME
                            confirmedTopRoute = TvRoutes.HOME
                            pendingContentEntryRoute = TvRoutes.HOME
                        },
                        isStreamPlaybackLocked = TvPremiumAccess.isPremiumLocked(
                            TvEntitledFeature.STREAM_PLAYBACK,
                            accessTier,
                        ),
                        onPlaybackFocusRestoreRequest = { returnDestinationRoute ->
                            pendingPlaybackFocusRestoreRoute = playbackReturnFocusRoute(
                                returnDestinationRoute = returnDestinationRoute,
                                selectedTopRoute = selectedTopRoute,
                            )
                            playbackFocusRestoreRequestNonce += 1
                        },
                        onLivePlaybackReturn = { channel ->
                            if (selectedTopRoute == TvRoutes.IPTV) iptvPlaybackReturnChannel = channel
                        },
                        playbackFocusRestoreRequestId = if (
                            pendingPlaybackFocusRestoreRoute == TvRoutes.DETAILS
                        ) {
                            playbackFocusRestoreRequestNonce
                        } else {
                            0
                        },
                        onFirstContentRequester = { route, req ->
                            registerFirstContentFocus(route, req)
                        },
                        onContentFocused = { route, req ->
                            lastFocusedContentByRoute[route] = req
                            focusedContentRoute = route
                            subRouteFocusEpoch += 1
                            if (pendingPlaybackFocusRestoreRoute == route) {
                                pendingPlaybackFocusRestoreRoute = null
                                pendingContentEntryRoute = null
                            }
                        },
                        onDetailsContentFocusStateChanged = { hasFocus ->
                            detailsContentHasFocus = hasFocus
                        },
                        registerSeeAllFocusHandle = { handle ->
                            if (handle == null) {
                                focusHandlesByRoute.remove(TvRoutes.SEE_ALL)
                            } else {
                                focusHandlesByRoute[TvRoutes.SEE_ALL] = handle
                                val pending = pendingFocusBackRestore
                                val origin = pending?.origin
                                if (
                                    pending?.route == TvRoutes.SEE_ALL &&
                                    origin != null &&
                                    currentSubRoute?.startsWith("tv_see_all/") == true
                                ) {
                                    pendingContentEntryRoute = TvRoutes.SEE_ALL
                                    handle.requestRestore(origin, "back_stack")
                                    pendingFocusBackRestore = null
                                }
                            }
                        },
                        homeLayoutEntryFocusRequester = homeLayoutEntryFocusRequester,
                        onHomeLayoutEntryReadyChanged = { isReady ->
                            homeLayoutEntryReady = isReady
                            if (isReady) {
                                firstContentFocusByRoute[TvRoutes.HOME_LAYOUT] = homeLayoutEntryFocusRequester
                            }
                        },
                        onHomeLayoutEntryFocused = {
                            focusedSettingsSubpageEntryRoute = TvRoutes.HOME_LAYOUT
                            lastFocusedContentByRoute[TvRoutes.HOME_LAYOUT] = homeLayoutEntryFocusRequester
                        },
                        ratingsEntryFocusRequester = ratingsEntryFocusRequester,
                        onRatingsEntryReadyChanged = { isReady ->
                            ratingsEntryReady = isReady
                            if (isReady) {
                                firstContentFocusByRoute[TvRoutes.RATINGS_SETTINGS] = ratingsEntryFocusRequester
                            }
                        },
                        onRatingsEntryFocused = {
                            focusedSettingsSubpageEntryRoute = TvRoutes.RATINGS_SETTINGS
                            lastFocusedContentByRoute[TvRoutes.RATINGS_SETTINGS] = ratingsEntryFocusRequester
                        },
                    )
                    }
                }

            }
        },
    )

    /* ── Notification overlay — above everything (hero, rail, content) ──────── */
    pendingUnlockFeature?.let { feature ->
        TvLifetimeUnlockDialog(
            feature = feature,
            onUnlock = {
                pendingUnlockFeature = null
                openSettingsToSubscription = true
                settingsDestination = TvSettingsDestination.MAIN
                settingsFocusStateMachine.selectedCategory = TvSettingsCategory.ACCOUNT
                settingsFocusStateMachine.requestRestore(
                    itemId = TvSettingsItemIds.ACCOUNT_SUBSCRIPTION_MONTHLY,
                    reason = "premium_unlock_redirect",
                )
                if (isSubRouteActive) {
                    navController.popBackStack(TvRoutes.SUB_NAV_START, inclusive = false)
                }
                selectedTopRoute = TvRoutes.SETTINGS
                highlightedTopRoute = TvRoutes.SETTINGS
                confirmedTopRoute = TvRoutes.SETTINGS
                pendingContentEntryRoute = TvRoutes.SETTINGS
                focusRestoreTrigger++
            },
            onDismiss = { pendingUnlockFeature = null },
        )
    }

    // Restore status matches iOS: browsing and remote focus remain available.
    if (restoreProgress.isImporting) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(200f)
                .padding(24.dp),
            contentAlignment = Alignment.TopEnd,
        ) {
            androidx.compose.foundation.layout.Column(
                modifier = Modifier.width(340.dp).background(Charcoal.copy(alpha = .94f), RoundedCornerShape(18.dp)).padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                androidx.compose.material3.CircularProgressIndicator(
                    modifier = Modifier.padding(8.dp).fillMaxWidth(0.06f),
                    color = com.torve.android.ui.theme.Amber,
                    strokeWidth = 3.dp,
                )
                androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 16.dp))
                Text(
                    text = restoreProgress.message.ifBlank {
                        context.getString(R.string.tv_restore_account_data)
                    },
                    style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                    color = Snow,
                )
                if (restoreProgress.totalPlaylists > 0) {
                    Text(
                        text = context.getString(
                            R.string.tv_restore_playlists_count,
                            restoreProgress.restoredPlaylists,
                            restoreProgress.totalPlaylists,
                        ),
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                        color = com.torve.android.ui.theme.Silver,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
    }

    val countrySetup by remember {
        org.koin.java.KoinJavaComponent.getKoin().get<com.torve.presentation.channels.CountryImport>()
    }.setup.collectAsState()
    countrySetup?.takeIf { !isPlayerRoute }?.let { setup ->
        val channels = remember { channelScreen.get() }
        com.torve.android.tv.screens.TvPlaylistCountriesDialog(
            setup = setup,
            onToggle = channels::toggleSetupCountry,
            onConfirm = { everything ->
                TvScreenCache.clearAccountScoped()
                channels.confirmCountrySetup(everything)
            },
            onDismiss = channels::dismissCountrySetup,
        )
    }

    if (showRail && !isPlayerRoute) {
        TvBackgroundWorkOverlay(
            status = backgroundWorkStatus,
            loadingHome = selectedTopRoute == TvRoutes.HOME && recommendationState.isLoading,
            loadingAccount = syncState.isAuthenticated && syncState.isLoading,
        )
    }

    if (showCredentialTransferNudge) {
        TvCredentialTransferNudge(
            onGoToSettings = {
                showCredentialTransferNudge = false
                credentialNudgeDismissed = true
                pendingNavJob?.cancel()
                pendingNavJob = null
                pendingSettingsAppLinkItemId = TvSettingsItemIds.ACCOUNT_IMPORT_SETUP
                settingsDestination = TvSettingsDestination.MAIN
                settingsFocusStateMachine.selectedCategory = TvSettingsCategory.ACCOUNT
                if (isSubRouteActive) {
                    navController.popBackStack(TvRoutes.SUB_NAV_START, inclusive = false)
                }
                selectedTopRoute = TvRoutes.SETTINGS
                highlightedTopRoute = TvRoutes.SETTINGS
                confirmedTopRoute = TvRoutes.SETTINGS
                pendingContentEntryRoute = TvRoutes.SETTINGS
                pendingRailEntryRoute = null
                focusRestoreTrigger++
            },
            onDismiss = {
                showCredentialTransferNudge = false
                credentialNudgeDismissed = true
            },
        )
    }

    TvUpdateDialog(updatePrompt) { update ->
        runCatching {
            context.startActivity(AppUpdateActivity.createIntent(context, update))
        }.onFailure {
            TvNotificationQueue.post(
                context.getString(R.string.app_update_download_failed),
                NotificationType.ERROR,
            )
        }
    }

    activeNotification?.let { notification ->
        val borderColor = when (notification.type) {
            NotificationType.SUCCESS -> Emerald
            NotificationType.ERROR -> Ruby
            NotificationType.INFO -> AmberSubtle
        }
        Box(
            modifier = Modifier
                .zIndex(100f)
                .padding(top = 18.dp, end = 20.dp)
                .align(Alignment.TopEnd)
                .background(Charcoal.copy(alpha = 0.85f), RoundedCornerShape(12.dp))
                .border(1.dp, borderColor, RoundedCornerShape(12.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text(text = localizedUiText(notification.message), color = Snow)
        }
    }
    } // end rootHasFocus Box
    } // ScreenPart
}

@Composable
internal fun rememberTvUpdatePrompt(): TvUpdatePromptState {
    val deferredCode = rememberSaveable { mutableStateOf<Long?>(null) }
    return remember { TvUpdatePromptState(deferredCode) }
}

internal class TvUpdatePromptState(private val deferredCode: MutableState<Long?>) {
    var availableAppUpdate by mutableStateOf<AvailableAppUpdate?>(null)
        private set

    suspend fun offer(update: AvailableAppUpdate?, record: suspend (AvailableAppUpdate) -> Unit) {
        if (update == null || update.versionCode == deferredCode.value ||
            update.versionCode == availableAppUpdate?.versionCode) return
        record(update)
        availableAppUpdate = update
    }

    fun defer() {
        deferredCode.value = availableAppUpdate?.versionCode
        availableAppUpdate = null
    }
}

@Composable
internal fun TvUpdateDialog(prompt: TvUpdatePromptState, onDownload: (AvailableAppUpdate) -> Unit) {
    val context = LocalContext.current
    prompt.availableAppUpdate?.let { update ->
        AlertDialog(
            onDismissRequest = prompt::defer,
            title = {
                Text(context.getString(R.string.app_update_notification_title, update.version))
            },
            text = {
                com.torve.android.remote.TorveRemoteInputSurface(prompt::defer)
                Text(stringResource(R.string.app_update_notification_body))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        prompt.defer()
                        onDownload(update)
                    },
                ) {
                    Text(stringResource(R.string.app_update_download_install))
                }
            },
            dismissButton = {
                TextButton(onClick = prompt::defer) {
                    Text(stringResource(R.string.app_update_later))
                }
            },
        )
    }
}

private data class TvBackgroundWorkStatus(
    val visible: Boolean = false,
    val label: String = "",
)

@Composable
private fun TvCredentialTransferNudge(
    onGoToSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val receiveRequester = remember { FocusRequester() }
    var receiveFocused by remember { mutableStateOf(false) }
    var closeFocused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        repeat(8) {
            withFrameNanos { }
            delay(40L)
            runCatching { receiveRequester.requestFocus() }
            if (receiveFocused) return@LaunchedEffect
        }
    }

    Popup(
        alignment = Alignment.TopEnd,
        onDismissRequest = onDismiss,
        properties = PopupProperties(
            focusable = true,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .padding(top = 22.dp, end = 22.dp)
                .focusGroup()
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Back) {
                        onDismiss()
                        true
                    } else {
                        false
                    }
                },
        ) {
            Surface(
                modifier = Modifier.width(380.dp),
                color = Charcoal.copy(alpha = 0.94f),
                shape = RoundedCornerShape(14.dp),
                tonalElevation = 0.dp,
            ) {
                Column(
                    modifier = Modifier
                        .border(1.dp, AmberSubtle, RoundedCornerShape(14.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.recovery_card_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = Snow,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.recovery_card_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Snow.copy(alpha = 0.82f),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        OutlinedButton(
                            modifier = Modifier
                                .onFocusChanged { closeFocused = it.isFocused },
                            onClick = onDismiss,
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (closeFocused) Snow.copy(alpha = 0.14f) else Charcoal.copy(alpha = 0.2f),
                                contentColor = if (closeFocused) Snow else Snow.copy(alpha = 0.82f),
                            ),
                        ) {
                            Text(stringResource(R.string.common_close))
                        }
                        Spacer(Modifier.width(10.dp))
                        Button(
                            modifier = Modifier
                                .focusRequester(receiveRequester)
                                .onFocusChanged { receiveFocused = it.isFocused },
                            onClick = onGoToSettings,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (receiveFocused) Snow else AmberSubtle,
                                contentColor = if (receiveFocused) Charcoal else Snow,
                            ),
                        ) {
                            Text(stringResource(R.string.credential_transfer_nudge_go_to_settings))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberTvBackgroundWorkStatus(
    context: Context,
): androidx.compose.runtime.State<TvBackgroundWorkStatus> {
    return produceState(initialValue = TvBackgroundWorkStatus(), context) {
        (context.applicationContext as? com.torve.android.TorveApp)?.tvUiReady?.await()
        delay(1_000L)
        val manager = withContext(Dispatchers.IO) { androidx.work.WorkManager.getInstance(context.applicationContext) }
        manager.getWorkInfosByTagFlow(BackgroundWork.TAG_HEAVY_PRELOAD).collect { infos ->
            val runningInfo = infos.firstOrNull { it.state == androidx.work.WorkInfo.State.RUNNING }
            value = if (runningInfo == null) {
                TvBackgroundWorkStatus()
            } else {
                TvBackgroundWorkStatus(
                    visible = true,
                    label = runningInfo.progress.getString(BackgroundWork.KEY_LABEL)
                        ?: "Preparing cached content",
                )
            }
        }
    }
}

@Composable
private fun TvBackgroundWorkOverlay(status: TvBackgroundWorkStatus, loadingHome: Boolean, loadingAccount: Boolean) {
    val live by EpgWarmupWorker.liveRefreshes.collectAsState()
    // Keep silent maintenance separate from the import completion handler:
    // observing a guide update must not itself trigger another reload.
    val label = when {
        status.visible -> localizedUiText(status.label)
        EpgWarmupWorker.LiveStage.CHANNELS in live.values -> localizedUiText("Refreshing channel groups...")
        EpgWarmupWorker.LiveStage.GUIDE in live.values -> stringResource(R.string.tv_settings_refresh_epg_loading)
        loadingAccount -> stringResource(R.string.tv_settings_account_syncing)
        loadingHome -> localizedUiText("Loading catalogue…")
        else -> return
    }
    // The timer survives a change of phase, but is cancelled when work ends.
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(1_500); show = true }
    if (!show) return
    Box(
        modifier = Modifier.fillMaxSize().zIndex(250f).padding(top = 52.dp, end = 28.dp),
        contentAlignment = Alignment.TopEnd,
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 260.dp)
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                .background(Charcoal.copy(alpha = 0.94f), RoundedCornerShape(16.dp))
                .padding(horizontal = 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Deliberately still: a spinner redraws the whole screen for as long as the import runs.
            Box(Modifier.size(8.dp).background(com.torve.android.ui.theme.Amber, androidx.compose.foundation.shape.CircleShape))
            Text(label, color = Snow, style = MaterialTheme.typography.labelMedium,
                maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}

private const val TV_PREF_KEY_MEDIA_FAVORITES = "tv_media_favorites"
private const val TV_CONTEXT_DEFAULT_DURATION_MS = 120L * 60L * 1000L
private const val TV_CONTEXT_RESUME_THRESHOLD = 0.03f
private const val TV_CONTEXT_WATCHED_THRESHOLD = 0.9f
private const val TV_DEVICE_ACCESS_MONITOR_INTERVAL_MS = 30_000L
private const val TV_CHANNEL_RELOAD_DEDUPE_MS = 4_000L

private const val TV_CONTEXT_ACTION_PLAY = "play"
private const val TV_CONTEXT_ACTION_RESUME_OR_START_OVER = "resume_or_start_over"
private const val TV_CONTEXT_ACTION_TOGGLE_WATCHLIST = "toggle_watchlist"
private const val TV_CONTEXT_ACTION_TOGGLE_FAVORITES = "toggle_favorites"
private const val TV_CONTEXT_ACTION_TOGGLE_WATCHED = "toggle_watched"
private const val TV_CONTEXT_ACTION_MORE_LIKE_THIS = "more_like_this"
private const val TV_CONTEXT_ACTION_VIEW_DETAILS = "view_details"
private const val TV_CONTEXT_ACTION_TRAILER = "trailer"
private const val TV_CONTEXT_ACTION_CHOOSE_SOURCE = "choose_source"
private const val TV_CONTEXT_ACTION_GO_TO_SEASONS = "go_to_seasons"
private const val TV_CONTEXT_ACTION_UNLOCK_LIFETIME = "unlock_lifetime"

private fun isRemoteDeviceRevocationReason(reason: String?): Boolean {
    return when (reason?.trim()?.lowercase()) {
        "device_removed",
        "device_revoked",
        "device_deactivated",
        "device_inactive",
        "removed_from_active_devices",
        "active_device_removed",
        -> true
        else -> false
    }
}

private data class LegacyFavoriteMediaRef(
    val type: MediaType,
    val tmdbId: Int,
)

private fun String.toLegacyFavoriteMediaRefOrNull(): LegacyFavoriteMediaRef? {
    val typeRaw = substringBefore(":", missingDelimiterValue = "")
    val tmdbId = substringAfter(":", missingDelimiterValue = "").toIntOrNull() ?: return null
    val type = runCatching { MediaType.valueOf(typeRaw) }.getOrNull() ?: return null
    if (type != MediaType.MOVIE && type != MediaType.SERIES) return null
    return LegacyFavoriteMediaRef(type = type, tmdbId = tmdbId)
}
