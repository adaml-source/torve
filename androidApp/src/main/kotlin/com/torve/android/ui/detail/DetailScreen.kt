package com.torve.android.ui.detail

import com.torve.android.ui.navigation.guestMoviePresentation

import com.torve.android.ui.community.parityLabel as localizedUiText

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import com.torve.presentation.detail.primaryPlaybackTarget
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import com.torve.android.ui.components.MobileGlassButton as Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import com.torve.android.ui.components.MobileGlassIconButton as IconButton
import androidx.compose.material3.MaterialTheme
import com.torve.android.ui.components.MobileGlassOutlinedButton as OutlinedButton
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import com.torve.android.R
import com.torve.android.device.DeviceFormFactor
import com.torve.android.premium.AccessTier
import com.torve.android.premium.PremiumAccess
import com.torve.android.premium.PremiumFeature
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.torve.android.ui.components.CastAvatar
import com.torve.android.ui.components.CardSize
import com.torve.android.ui.components.FloatingBackButton
import com.torve.android.ui.components.LocalCardStyle
import com.torve.android.ui.components.LocalRatingPrefs
import com.torve.android.ui.components.MultiRatingPills
import com.torve.android.ui.components.PosterCard
import com.torve.android.ui.components.SectionHeader
import com.torve.android.ui.components.mediaItemLazyKey
import com.torve.android.ui.image.MobileImagePrefetcher
import com.torve.android.ui.theme.Amber
import com.torve.android.ui.theme.Silver
import com.torve.android.ui.theme.Graphite
import com.torve.android.ui.theme.Gunmetal
import com.torve.android.ui.theme.Obsidian
import com.torve.android.ui.theme.Ruby
import com.torve.android.ui.theme.Snow
import com.torve.android.ui.theme.Torve
import com.torve.domain.model.CandidateProvenanceKind
import org.koin.compose.koinInject
import com.torve.android.download.DownloadWorker
import com.torve.data.download.BulkDownloadManager
import com.torve.data.download.EpisodeTarget
import com.torve.data.integrations.JellyfinLibraryOverlayService
import com.torve.data.auth.withPersonalDataScope
import com.torve.data.integrations.LibraryServerPlayback
import com.torve.data.integrations.PlexMediaPlayback
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import android.content.Intent
import android.net.Uri
import com.torve.domain.model.Download
import com.torve.domain.model.DownloadStatus
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaRatings
import com.torve.domain.model.MediaType
import com.torve.domain.model.canResolveStreams
import com.torve.domain.model.favoriteMediaKey
import com.torve.domain.model.AvailabilityOffer
import com.torve.domain.model.hasAnyEnabledDisplayValue
import com.torve.domain.model.resolveCardStyle
import com.torve.domain.model.calculateTorveScore
import com.torve.domain.model.withFallbackTmdbScore
import com.torve.android.player.DeviceCodecProbe
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withTimeoutOrNull
import com.torve.domain.lanlibrary.NetworkMode
import com.torve.domain.lanlibrary.PlaybackRoute
import com.torve.domain.repository.DownloadRepository
import com.torve.domain.repository.MediaFavoritesRepository
import com.torve.platform.NetworkMonitor
import com.torve.platform.NetworkType
import com.torve.presentation.detail.DetailViewModel
import com.torve.presentation.detail.SourceLookupPresentation
import com.torve.presentation.download.DownloadViewModel
import com.torve.presentation.lanlibrary.LanLibraryConsumer
import com.torve.presentation.lanlibrary.PendingLanPlaybackHandoff
import com.torve.android.files.PendingAuthenticatedPlayback
import com.torve.presentation.settings.SettingsViewModel
import com.torve.presentation.tvhome.DetailSourcePickerLookup
import com.torve.presentation.tvhome.TvDetailsSourcePickerStateBuilder
import com.torve.presentation.tvhome.TvSourcePickerState
import com.torve.presentation.watchlist.containsMedia
import com.torve.presentation.watchlist.isMutatingMedia
import com.torve.presentation.watchlist.WatchlistViewModel
import com.torve.domain.repository.MetadataRepository
import androidx.compose.material.icons.rounded.PlaylistAdd
import com.torve.util.FormatUtil
import org.koin.compose.koinInject

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DetailScreen(
    type: String,
    id: Int,
    extensionSeedJson: String? = null,
    guestExtensionMovie: Boolean = false,
    detailSelection: MediaItem? = null,
    accessTier: AccessTier = AccessTier.FREE,
    onLockedFeatureClick: (PremiumFeature) -> Unit = {},
    onPlayClick: (url: String, fallbackUrl: String, season: Int?, episode: Int?, imdbId: String?, autoSourceSelection: Boolean) -> Unit,
    onBack: () -> Unit,
    onMediaClick: (MediaItem) -> Unit,
    onPersonClick: ((Int) -> Unit)? = null,
    onSettingsClick: (() -> Unit)? = null,
    onSeerrSetup: (() -> Unit)? = null,
    onDevicesClick: (() -> Unit)? = null,
    onWatchlistSignIn: (() -> Unit)? = null,
    onCollectionsClick: ((MediaItem) -> Unit)? = null,
    onOpenAddonCatalog: (() -> Unit)? = null,
    onOpenTraktLists: (() -> Unit)? = null,
    initialSeason: Int? = null,
    initialEpisode: Int? = null,
    playFromHome: Boolean = false,
    onHomePlayConsumed: () -> Unit = {},
    viewModel: DetailViewModel = koinInject(),
    settingsViewModel: SettingsViewModel = koinInject(),
    downloadViewModel: DownloadViewModel = koinInject(),
    watchlistViewModel: WatchlistViewModel = koinInject(),
    mediaFavoritesRepository: MediaFavoritesRepository = koinInject(),
    addonViewModel: com.torve.presentation.addon.AddonViewModel = koinInject(),
    downloadRepository: DownloadRepository = koinInject(),
    lanLibraryConsumer: LanLibraryConsumer = koinInject(),
    jellyfinLibrary: JellyfinLibraryOverlayService = koinInject(),
    networkMonitor: NetworkMonitor = koinInject(),
) {
    val bulkDownloadManager: BulkDownloadManager = koinInject()
    val metadataRepository: MetadataRepository = koinInject()
    val bulkProgress by bulkDownloadManager.progress.collectAsState()
    // Kick the LAN-library consumer once so the "Available on desktop"
    // pill resolves on first paint (instead of waiting for the next
    // background poll).
    com.torve.android.ui.components.LanAvailabilityBootstrap()
    val coroutineScope = rememberCoroutineScope()
    val collectedDetail = viewModel.state.collectAsState()
    val presentedDetail = remember(collectedDetail, guestExtensionMovie) {
        androidx.compose.runtime.derivedStateOf {
            collectedDetail.value.guestMoviePresentation(guestExtensionMovie)
        }
    }
    val state = presentedDetail.value
    var cinematicLogoUrl by remember(type, id) { mutableStateOf<String?>(null) }
    LaunchedEffect(state.mediaItem?.id, state.mediaItem?.logoUrl) {
        val item = state.mediaItem ?: return@LaunchedEffect
        val logo = item.logoUrl ?: item.tmdbId?.let { tmdbId ->
            runCatching { metadataRepository.getLogoUrl(type, tmdbId) }.getOrNull()
        }
        cinematicLogoUrl = logo
        com.torve.android.ui.components.ContentLaunchArtworkStore.clear()
    }
    val settingsState by settingsViewModel.state.collectAsState()
    val plex = rememberPhonePlexConnection(settingsViewModel)
    val plexDetail = rememberPhonePlexDetail(plex, state.mediaItem, state.selectedSeason, state.seasonDetail)
    val plexPrimary = state.primaryPlaybackTarget
    val plexTarget = state.mediaItem?.plexPlaybackTarget(plexPrimary.season, plexPrimary.episode)
    val plexPlayback = rememberPlexPlaybackSelection(plex, plexTarget, plexDetail.match != null, settingsState.watchNowQuality) {
        state.mediaItem?.let { plex?.playbackOptions(it, plexDetail.match, plexTarget?.season, plexTarget?.episode) }.orEmpty()
    }
    val family: com.torve.data.profile.FamilyControls = koinInject()
    val familyAccess by family.state.collectAsState()
    val libraryAccess = familyAccess.loaded && !familyAccess.isKids && !familyAccess.needsUnlock
    val embyLibrary: com.torve.data.integrations.EmbyLibrary = koinInject()
    val emby = rememberEmbyAvailability(embyLibrary, settingsState, state.mediaItem, libraryAccess)
    val users: com.torve.data.auth.UserIdProvider = koinInject()
    val jellyfinCopies = rememberJellyfinDetailAvailability(jellyfinLibrary, state.mediaItem, settingsState,
        libraryAccess, state.mediaLifecycleStatus?.state)
    val seerrAllowed = libraryAccess && settingsState.personalDataUserId != null
    var seerrRequestSeason by remember(type, id, settingsState.personalDataUserId, seerrAllowed) { mutableStateOf<Int?>(null) }
    val runtimeFilterFeedbackEnabled = true
    val watchlistState by watchlistViewModel.state.collectAsState()
    var showWatchlistSignIn by remember(type, id, extensionSeedJson) { mutableStateOf(false) }
    if (showWatchlistSignIn && onWatchlistSignIn != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showWatchlistSignIn = false },
            text = { Text(stringResource(R.string.watchlist_sign_in_reason)) },
            confirmButton = {
                TextButton(onClick = { showWatchlistSignIn = false; onWatchlistSignIn() }) {
                    Text(stringResource(R.string.login_sign_in))
                }
            },
            dismissButton = {
                TextButton(onClick = { showWatchlistSignIn = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
    val favoritesState by mediaFavoritesRepository.state.collectAsState()
    val addonState by addonViewModel.state.collectAsState()
    val hasEnabledStreamAddon = remember(addonState.addons) {
        addonState.addons.any { addon -> addon.canResolveStreams() }
    }
    // Settings also includes standalone saved Usenet connections. Keep the
    // fresh addon state while startup account sync is still completing.
    val canPlayStreams = settingsState.canPlayStreams || hasEnabledStreamAddon
    val isLocked: (PremiumFeature) -> Boolean = remember(accessTier) {
        { feature -> PremiumAccess.isPremiumLocked(feature, accessTier) }
    }
    val streamPlaybackLocked = isLocked(PremiumFeature.STREAM_PLAYBACK)
    val watchlistEditLocked = isLocked(PremiumFeature.WATCHLIST_EDIT)
    val favoritesEditLocked = isLocked(PremiumFeature.FAVORITES_EDIT)
    val watchedStatusLocked = isLocked(PremiumFeature.WATCHED_STATUS_EDIT)
    val traktListLocked = isLocked(PremiumFeature.TRAKT_LIST_MANAGER)
    val chooseSourceLocked = isLocked(PremiumFeature.CHOOSE_SOURCE_PREMIUM)
    var showActionSheet by remember { mutableStateOf(false) }
    var requestPlaybackOptions by remember(type, id) { mutableStateOf(false) }
    var resolvedUrl by remember { mutableStateOf("") }
    var resolvedUrlIsTemporary by remember { mutableStateOf(false) }
    var showTrailer by remember { mutableStateOf(false) }
    val trailerOrientation = rememberTrailerOrientation()
    var pendingWatchedChange by remember(type, id) { mutableStateOf<Boolean?>(null) }
    var showRatingDialog by remember(type, id) { mutableStateOf(false) }
    var sourcePickerState by remember { mutableStateOf<TvSourcePickerState?>(null) }
    var sourcePickerPlex by remember(plex) { mutableStateOf<List<PlexMediaPlayback>>(emptyList()) }
    var sourcePickerServers by remember(settingsState.personalDataUserId, settingsState.jellyfinServerRevision,
        settingsState.embyConnectionRevision) { mutableStateOf<List<LibraryServerPlayback>>(emptyList()) }

    var openingSources by remember { mutableStateOf(false) }
    var sourcePickerSeason by remember { mutableStateOf<Int?>(null) }
    var sourcePickerEpisode by remember { mutableStateOf<Int?>(null) }
    val context = LocalContext.current
    val isTvDevice = remember(context) { DeviceFormFactor.isTv(context) }
    val canDownload = !isTvDevice && libraryAccess
    val enabledDownloadAddons = addonState.addons.filter { it.canResolveStreams() }
    var showDownloadScope by remember(type, id, settingsState.personalDataUserId) { mutableStateOf(false) }
    var downloadTarget by remember(type, id, settingsState.personalDataUserId) { mutableStateOf<DetailDownloadTarget?>(null) }
    var downloadSourcePicker by remember(type, id, settingsState.personalDataUserId) { mutableStateOf(false) }
    var preparingSourceDownload by remember(type, id, settingsState.personalDataUserId) { mutableStateOf(false) }

    fun downloadSource(stream: com.torve.data.addon.ParsedStream) {
        val item = state.mediaItem ?: return
        if (!canDownload || preparingSourceDownload) return
        val season = state.streamContextSeason
        val episode = state.streamContextEpisode
        val target = if (season != null && episode != null) EpisodeTarget(season, episode) else null
        preparingSourceDownload = true
        coroutineScope.launch {
            val message = try {
                users.withPersonalDataScope {
                    val result = withTimeoutOrNull(40_000L) {
                        bulkDownloadManager.enqueueSource(item, target, stream, settingsViewModel.getDebridProvider(),
                            settingsViewModel.getDebridApiKey())
                    }
                    if (result == null) R.string.error_download_failed else {
                        DownloadWorker.enqueue(context.applicationContext, result)
                        downloadViewModel.loadDownloads()
                        R.string.action_download_queued
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { R.string.error_download_failed }
            finally { preparingSourceDownload = false }
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    val syncCoordinator: com.torve.android.sync.SyncCoordinator = koinInject()
    val syncState by syncCoordinator.state.collectAsState()
    var showTvPicker by remember(type, id) { mutableStateOf(false) }
    var tvHandoffBusy by remember(type, id) { mutableStateOf(false) }
    val tvTargets = remember(syncState.devices, syncState.deviceId) {
        syncCoordinator.targetDevices().filter { it.deviceType.contains("tv", ignoreCase = true) }
    }
    if (showTvPicker) com.torve.android.ui.sync.SyncDevicePickerDialog(
        title = stringResource(R.string.detail_play_on_tv),
        devices = tvTargets,
        onSelectDevice = { device ->
            val item = state.mediaItem
            val tmdbId = item?.tmdbId?.takeIf { it > 0 } ?: id.takeIf { it > 0 }
            showTvPicker = false
            if (item != null && tmdbId != null && !tvHandoffBusy) coroutineScope.launch {
                tvHandoffBusy = true
                try {
                    val result = syncCoordinator.sendPlaybackIntent(
                        targetDeviceId = device.id, contentId = tmdbId.toString(), providerTarget = "torve",
                        // The paired TV selects its own next episode. Do not apply a
                        // phone episode's resume offset to a different TV episode.
                        positionMs = if (item.type == MediaType.MOVIE) state.primaryPlaybackTarget.positionMs ?: 0L else 0L,
                        mediaType = if (item.type == MediaType.SERIES) "tv" else "movie",
                    )
                    android.widget.Toast.makeText(context,
                        if (result.isSuccess) context.getString(R.string.player_sent_to, device.deviceName)
                        else result.exceptionOrNull()?.message ?: context.getString(R.string.player_cannot_handoff),
                        android.widget.Toast.LENGTH_LONG).show()
                } finally { tvHandoffBusy = false }
            }
        },
        onDismiss = { showTvPicker = false },
        onManageDevices = onDevicesClick ?: onSettingsClick,
    )

    fun launchPlayback(url: String, fallback: String, season: Int?, episode: Int?, imdbId: String?, autoSource: Boolean) {
        val selected = viewModel.state.value
        val artwork = selected.mediaItem?.let { it.copy(logoUrl = it.logoUrl ?: cinematicLogoUrl) }
        com.torve.android.ui.player.PlaybackMetadataStore.stage(
            org.koin.java.KoinJavaComponent.getKoin().get<com.torve.data.auth.UserIdProvider>().currentDataUserId(),
            selected.copy(mediaItem = artwork)
        )
        viewModel.onPlaybackLaunched(season, episode)
        showActionSheet = false
        resolvedUrl = ""
        onPlayClick(url, fallback, season, episode, imdbId, autoSource)
    }

    LaunchedEffect(state.mediaItem, state.similar) {
        state.mediaItem?.let { item ->
            MobileImagePrefetcher.prefetchDetail(
                context = context,
                item = item,
                similar = state.similar,
            )
        }
    }

    fun playPlex(route: PlexMediaPlayback, item: MediaItem, season: Int?, episode: Int?): Boolean {
        if (plex?.stage(route) != true) return false
        viewModel.cancelSourceLookup()
        requestPlaybackOptions = false
        sourcePickerState = null
        sourcePickerPlex = emptyList()
        sourcePickerServers = emptyList()
        launchPlayback(route.url, "", season, episode, item.imdbId, false)
        return true
    }

    suspend fun playEmby(item: MediaItem, season: Int?, episode: Int?): Boolean {
        val route = try {
            embyLibrary.playback(item, season, episode)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return false
        if (!embyLibrary.allowed() || route.owner != users.currentDataUserId() || viewModel.state.value.mediaItem?.id != item.id) return false
        viewModel.cancelSourceLookup()
        sourcePickerState = null
        sourcePickerPlex = emptyList()
        sourcePickerServers = emptyList()
        requestPlaybackOptions = false
        PendingAuthenticatedPlayback.stage(route.url, route.owner, route.headers)
        launchPlayback(route.url, "", season, episode, item.imdbId, false)
        return true
    }

    val versionLibrary: com.torve.data.integrations.ServerLibrary = koinInject()
    fun openSourcePickerOrProvider(season: Int? = null, episode: Int? = null, preferPlex: Boolean = true) {
        val item = state.mediaItem ?: return
        if (openingSources) return
        if (season != null && episode != null) {
            viewModel.selectEpisodeForPlayback(season, episode)
        }
        openingSources = true
        val owner = users.currentDataUserId()
        coroutineScope.launch {
            try {
                val playbackTarget = item.plexPlaybackTarget(season, episode)
                val choice = plexPlayback.choiceFor(playbackTarget).takeIf { preferPlex }
                if (choice != null) {
                    val route = plex?.playbackWithTracks(choice)
                    val now = viewModel.state.value
                    val target = now.primaryPlaybackTarget
                    if (now.mediaItem?.plexPlaybackTarget(target.season, target.episode) != playbackTarget || plex?.isCurrent() != true) return@launch
                    if (route == null || !playPlex(route, item, season, episode)) {
                        android.widget.Toast.makeText(context, "Couldn’t play the selected Plex version.", android.widget.Toast.LENGTH_LONG).show()
                    }
                    return@launch
                }
                val order = com.torve.android.ui.settings.WatchOrder.read(context, owner)
                val quality = settingsState.watchNowQuality
                val automatic = preferPlex && order.mode != "Ask every time"
                val useOrder = automatic && order.mode == "My order"
                val manual = !preferPlex || order.mode == "Ask every time"
                if (useOrder && order.sources.first() == "Streaming extensions" && canPlayStreams) {
                    viewModel.fetchStreams(season = season, episode = episode)
                    return@launch
                }
                val knownPlexStatus = if (item.type == MediaType.SERIES && season == state.selectedSeason) {
                    plexDetail.episodes[episode] ?: plexDetail.title?.takeUnless { it.available }
                } else if (item.type == MediaType.MOVIE) plexDetail.title else null
                val cached = plexPlayback.sources.takeIf { plexPlayback.matches(playbackTarget) && it.isNotEmpty() && plex?.isCurrent() == true }
                val plexRoutes = cached ?: if ((!preferPlex || knownPlexStatus?.available != false) && !item.isContentPlaceholder && !item.isStubDetail &&
                    item.catalogueNotice == null && (item.type != MediaType.SERIES || (season != null && episode != null))) {
                    plex?.playbackOptions(item, plexDetail.match, season, episode).orEmpty()
                } else emptyList()
                val plexRoute = if (quality.preferred != 0) plexRoutes.minByOrNull { quality.rank(it.sourceLabel) }
                    else plexRoutes.singleOrNull()
                if (users.currentDataUserId() != owner || viewModel.state.value.mediaItem?.id != item.id) return@launch
                if (plex?.isCurrent() == true) plexPlayback.updateSources(playbackTarget, plexRoutes)
                if (automatic && !useOrder && plexRoute != null && playPlex(plexRoute, item, season, episode)) return@launch
                val serverRoutes = if ((manual || useOrder || quality.preferred != 0) && libraryAccess) users.withPersonalDataScope {
                    jellyfinLibrary.serverPlaybackOptions(item, season, episode) +
                        embyLibrary.serverPlaybackOptions(item, season, episode)
                } else emptyList()
                val picker = buildMobileDetailPickerState(
                    item = item,
                    seasonNumber = season,
                    episodeNumber = episode,
                    downloadRepository = downloadRepository,
                    jellyfinLibrary = jellyfinLibrary,
                    lanLibraryConsumer = lanLibraryConsumer,
                    networkMonitor = networkMonitor,
                    wifiOnlyForLan = settingsState.lanPlaybackWifiOnly,
                    includeJellyfin = !manual && libraryAccess && settingsState.jellyfinConfigured,
                )
                if (users.currentDataUserId() != owner || viewModel.state.value.mediaItem?.id != item.id) return@launch
                val currentPlexRoutes = plexRoutes.takeIf { plex?.isCurrent() == true }.orEmpty()
                if (automatic && (useOrder || quality.preferred > 0) && settingsViewModel.state.value.personalDataUserId == owner) {
                    val options = picker.options.map { it.route }
                    val copies = buildSet {
                        if (options.any { it is PlaybackRoute.LocalFile }) add("Downloads")
                        if (options.any { it is PlaybackRoute.LanDesktopStream }) add("Local network")
                        if (currentPlexRoutes.isNotEmpty()) add("Plex")
                        if (options.any { it is PlaybackRoute.JellyfinStream }) add("Jellyfin")
                        serverRoutes.forEach { if (it.provider.equals("emby", true)) add("Emby") else if (it.provider.equals("jellyfin", true)) add("Jellyfin") }
                        if (canPlayStreams) add("Streaming extensions")
                    }
                    val source = if (useOrder) order.choose(copies) else listOf("Plex", "Jellyfin", "Emby").firstOrNull { it in copies }
                    fun launchChosen(url: String, local: Boolean) {
                        viewModel.cancelSourceLookup()
                        launchPlayback(url, "", season, episode, item.imdbId, local)
                    }
                    when (source) {
                        "Downloads" -> options.filterIsInstance<PlaybackRoute.LocalFile>().firstOrNull()?.let {
                            launchChosen("file://" + it.absolutePath, true); return@launch
                        }
                        "Local network" -> options.filterIsInstance<PlaybackRoute.LanDesktopStream>().firstOrNull()?.let {
                            PendingLanPlaybackHandoff.stage(it); launchChosen(it.url, true); return@launch
                        }
                        "Plex" -> currentPlexRoutes.minByOrNull { quality.rank(it.sourceLabel) }?.let {
                            if (playPlex(it, item, season, episode)) return@launch
                        }
                        "Jellyfin", "Emby" -> {
                            val preferred = try {
                                versionLibrary.preferredPlayback(item, season, episode, source, quality, false)
                            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                            catch (_: Exception) { null }
                            val now = settingsViewModel.state.value
                            if (users.currentDataUserId() != owner || now.personalDataUserId != owner ||
                                viewModel.state.value.mediaItem?.id != item.id || !embyLibrary.allowed() ||
                                now.jellyfinServerRevision != settingsState.jellyfinServerRevision ||
                                now.embyConnectionRevision != settingsState.embyConnectionRevision) return@launch
                            if (preferred != null) {
                                PendingAuthenticatedPlayback.stage(preferred.url, owner, preferred.requestHeadersForPlayer(), quality = preferred.qualityPlan,
                                    tracks = com.torve.android.files.ServerInitialTracks(preferred.initialAudioIndex,
                                        preferred.initialSubtitleIndex, preferred.subtitlesEnabled))
                                launchChosen(preferred.url, false); return@launch
                            }
                            serverRoutes.firstOrNull { it.provider.equals(source, true) }?.let {
                                PendingAuthenticatedPlayback.stage(it.url, owner, it.headers)
                                launchChosen(it.url, false); return@launch
                            }
                        }
                        "Streaming extensions" -> { viewModel.fetchStreams(season = season, episode = episode); return@launch }
                        else -> Unit
                    }
                }
                val hasDirectSource = currentPlexRoutes.isNotEmpty() || serverRoutes.isNotEmpty() || picker.options.any { opt ->
                    opt.route is PlaybackRoute.LocalFile ||
                        opt.route is PlaybackRoute.JellyfinStream ||
                        opt.route is PlaybackRoute.LanDesktopStream
                }
                if (!hasDirectSource) {
                    val embyAvailable = if (item.type == MediaType.SERIES) "s${season}e$episode" in emby?.episodeKeys.orEmpty()
                        else emby?.titleAvailable == true
                    if (automatic && embyAvailable && playEmby(item, season, episode)) return@launch
                    if (canPlayStreams) {
                        viewModel.fetchStreams(season = season, episode = episode)
                    } else {
                        onOpenAddonCatalog?.invoke()
                    }
                } else {
                    sourcePickerSeason = season
                    sourcePickerEpisode = episode
                    sourcePickerPlex = currentPlexRoutes
                    sourcePickerServers = serverRoutes
                    sourcePickerState = picker
                }
            } finally {
                openingSources = false
            }
        }
    }

    // Wire download callbacks to trigger WorkManager
    LaunchedEffect(downloadViewModel) {
        downloadViewModel.onDownloadEnqueued = { downloadId ->
            android.util.Log.w("DetailScreen", "onDownloadEnqueued callback fired, downloadId=$downloadId")
            DownloadWorker.enqueue(context, downloadId)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.setSettingsProvider { settingsViewModel }
        viewModel.setDeviceCodecCaps(DeviceCodecProbe.probe())
    }
    LaunchedEffect(type, id, extensionSeedJson) {
        if (extensionSeedJson != null) {
            val seed = com.torve.presentation.apple.AppleCatalogueDetail.decode(extensionSeedJson)
            if (viewModel.state.value.mediaItem?.id != seed.id) {
                val features = com.torve.presentation.apple.AppleNativeFeatures(org.koin.mp.KoinPlatform.getKoin())
                val full = features.catalogueDetail(extensionSeedJson, settingsState.appLanguage.code)
                viewModel.loadExtensionDetailFromSelection(full, seed)
            }
        } else {
            viewModel.ensureDetailLoadedFromSelection(type, id, detailSelection)
        }
    }
    var episodeEntryApplied by androidx.compose.runtime.saveable.rememberSaveable(type, id, initialSeason, initialEpisode) { mutableStateOf(false) }
    LaunchedEffect(state.mediaItem?.tmdbId, state.isLoading, initialSeason, initialEpisode) {
        if (!episodeEntryApplied && !state.isLoading && state.mediaItem?.tmdbId == id && initialSeason != null && initialEpisode != null) {
            episodeEntryApplied = true
            viewModel.selectEpisodeForPlayback(initialSeason, initialEpisode, pinPlaybackTarget = true)
            viewModel.loadSeasonDetail(id, initialSeason)
        }
    }

    // Home uses the same access check, offline lookup and provider routing as the Play button.
    LaunchedEffect(playFromHome, state.mediaItem?.id, state.isLoading, episodeEntryApplied, streamPlaybackLocked) {
        if (!playFromHome || state.isLoading) return@LaunchedEffect
        val item = state.mediaItem ?: return@LaunchedEffect
        if (item.isStubDetail || item.isContentPlaceholder || item.id.isBlank()) return@LaunchedEffect
        if (extensionSeedJson == null && item.tmdbId != id) return@LaunchedEffect
        if (initialSeason != null && initialEpisode != null && extensionSeedJson == null && !episodeEntryApplied) return@LaunchedEffect
        onHomePlayConsumed()
        if (streamPlaybackLocked) onLockedFeatureClick(PremiumFeature.STREAM_PLAYBACK)
        else if (item.type == MediaType.SERIES && (initialSeason == null || initialEpisode == null)) viewModel.playNextEpisode()
        else openSourcePickerOrProvider(initialSeason, initialEpisode)
    }

    // Refresh watch state when returning from the player (lifecycle ON_RESUME).
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        var resumeCount = 0
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.restoreSourcesAfterPlayback()
                // Skip the initial resume — loadDetail already handles it.
                if (resumeCount++ > 0) {
                    viewModel.resumeDetail()
                    viewModel.refreshMediaLifecycleStatus()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var resolvedFallbackUrl by remember { mutableStateOf("") }
    // Usenet source sheet: fire onSourceSheetOpened exactly once per
    // false→true transition of showStreamPicker. Keyed by the boolean
    // value, not by a recompose token, so the hook doesn't re-fire on
    // unrelated state changes within the open cycle.
    LaunchedEffect(state.showStreamPicker) {
        if (state.showStreamPicker) {
            viewModel.onSourceSheetOpened()
        }
    }

    // Usenet resolve → playback intent. On `/resolve` ready, the VM sets
    // state.usenetPlaybackIntent; we hand the opaque URL byte-for-byte
    // to the existing onPlayClick entrypoint, then clear the intent in
    // the VM so a recomposition can't re-launch playback. The URL is
    // self-authenticating under the live contract — no header staging.
    LaunchedEffect(state.usenetPlaybackIntent) {
        val intent = state.usenetPlaybackIntent ?: return@LaunchedEffect
        val item = state.mediaItem
        launchPlayback(
            /* url = */ intent.url,
            /* fallbackUrl = */ "",
            /* season = */ state.streamContextSeason,
            /* episode = */ state.streamContextEpisode,
            /* imdbId = */ item?.imdbId,
            /* autoSourceSelection = */ false,
        )
        viewModel.consumeUsenetPlaybackIntent()
    }

    LaunchedEffect(state.resolvedStream) {
        state.resolvedStream?.let { resolved ->
            // For debrid streams (service != null) the direct CDN link in
            // resolved.url needs no auth — RD's transcode endpoints require a
            // web session cookie that the in-app player doesn't have, causing
            // silent 401s. For addon-hosted streams there is no direct URL so
            // the transcode candidates are used as before.
            val urlCandidates = if (resolved.service != null) {
                listOf(resolved.url, resolved.transcodeUrls?.hls, resolved.transcodeUrls?.mp4)
            } else {
                listOf(resolved.transcodeUrls?.mp4, resolved.transcodeUrls?.hls, resolved.url)
            }
            val url = urlCandidates.firstOrNull { !it.isNullOrBlank() }.orEmpty()
            val fallback = urlCandidates.firstOrNull { !it.isNullOrBlank() && it != url }.orEmpty()
            if (url.isBlank()) {
                resolvedUrl = ""
                resolvedFallbackUrl = ""
                resolvedUrlIsTemporary = false
                viewModel.clearResolvedStream()
                return@let
            }
            resolvedUrl = url
            resolvedFallbackUrl = fallback
            resolvedUrlIsTemporary = resolved.isTemporary
            viewModel.clearResolvedStream()

            if (requestPlaybackOptions) {
                requestPlaybackOptions = false
                showActionSheet = true
            } else {
                launchPlayback(url, fallback, state.streamContextSeason, state.streamContextEpisode,
                    state.mediaItem?.imdbId, resolved.isTemporary)
            }
        }
    }

    val defaultCardStyle = resolveCardStyle(
        presets = settingsState.cardStylePresets,
        presetId = null,
        globalDefaultPresetId = settingsState.globalDefaultPresetId,
    )
    val detailScrollState = rememberScrollState()
    val reduceArtworkMotion = com.torve.android.tv.settings.rememberTvReduceMotionPreference()
    val heroHeight = (LocalConfiguration.current.screenHeightDp.dp * 0.34f).coerceIn(180.dp, 330.dp)
    var primaryActionAboveViewport by remember(type, id) { mutableStateOf(false) }
    val headerHeightPx = with(LocalDensity.current) { 68.dp.roundToPx() + WindowInsets.statusBars.getTop(this) }
    val stickyPlayItem = state.mediaItem?.takeIf {
        !isTvDevice && primaryActionAboveViewport && (it.imdbId != null || it.tmdbId != null) &&
            !state.showStreamPicker && sourcePickerState == null && !showActionSheet
    }
    LaunchedEffect(state.returnToPrimaryRequestId) { if (state.returnToPrimaryRequestId > 0) detailScrollState.scrollTo(0) }


    CompositionLocalProvider(
        LocalCardStyle provides defaultCardStyle,
        LocalRatingPrefs provides settingsState.ratingPrefs,
    ) {
        // The provider content can recompose independently after extension metadata arrives.
        // Observe the projection here so this branch cannot retain the initial Loading snapshot.
        @Suppress("NAME_SHADOWING")
        val state = presentedDetail.value
        Box(modifier = Modifier.fillMaxSize()) {
            // Floating back button — always visible regardless of scroll position
            FloatingBackButton(
                onBack = onBack,
                label = stringResource(R.string.common_back_cd),
                compact = true,
                modifier = Modifier
                    .zIndex(20f)
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(start = 12.dp, top = 10.dp),
            )

        when {
            state.isLoading -> {
                val launchArtwork = com.torve.android.ui.components.ContentLaunchArtworkStore.current
                com.torve.android.ui.components.CinematicContentLoading(
                    title = launchArtwork?.title.orEmpty(),
                    backdropUrl = launchArtwork?.backdropUrl,
                    posterUrl = launchArtwork?.posterUrl,
                    logoUrl = launchArtwork?.logoUrl,
                    tmdbId = launchArtwork?.tmdbId,
                    mediaType = launchArtwork?.type,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            state.error != null -> {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = com.torve.android.error.resolveErrorKey(context, state.error) ?: stringResource(R.string.error_unknown),
                        color = MaterialTheme.colorScheme.error,
                    )
                    Button(onClick = { viewModel.loadDetail(type, id) }) {
                        Text(stringResource(R.string.common_retry))
                    }
                    onSettingsClick?.let { openSettings ->
                        TextButton(onClick = openSettings) { Text(stringResource(R.string.nav_settings)) }
                    }
                }
            }

            state.mediaItem != null -> {
                val item = state.mediaItem!!
                if (item.isStubDetail) {
                    LockedStubDetail(
                        title = stringResource(R.string.detail_stub_title),
                        body = stringResource(R.string.detail_stub_body),
                        modifier = Modifier.align(Alignment.Center),
                    )
                    return@Box
                }
                val detailRatings = remember(item.ratings, item.rating) {
                    item.ratings.withFallbackTmdbScore(item.rating)
                }
                val artworkUrl = if (item.isContentPlaceholder) null else item.titlelessBackdropUrl ?: item.backdropUrl ?: item.posterUrl
                val useArtworkColors = !com.torve.android.ui.community.LocalPersonalAppearance.current.active
                var artworkColors by remember(artworkUrl) { mutableStateOf<DetailArtworkColors?>(null) }
                if (useArtworkColors) {
                    DetailArtworkBackground(MaterialTheme.colorScheme.background, artworkColors, Modifier.matchParentSize())
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .phoneDetailViewport(detailScrollState, stickyPlayItem != null),
                ) {
                    // ── Immersive Backdrop ──
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(heroHeight),
                    ) {
                        DetailArtwork(
                            url = artworkUrl,
                            modifier = Modifier.matchParentSize(),
                            gradualFade = !isTvDevice,
                            artworkLayer = {
                                if (!isTvDevice) {
                                    val scroll = detailScrollState.value.toFloat()
                                    val motionEnabled = !reduceArtworkMotion && (android.os.Build.VERSION.SDK_INT < 26 ||
                                        android.animation.ValueAnimator.areAnimatorsEnabled())
                                    translationY = phoneDetailArtworkOffset(scroll, size.height, motionEnabled)
                                    alpha = phoneDetailArtworkOpacity(scroll, size.height)
                                }
                            },
                            onColors = if (useArtworkColors) { colors -> artworkColors = colors } else null,
                        )

                        Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = 20.dp, vertical = 10.dp)) {
                            com.torve.android.ui.product.ArtworkTitle(item, logoUrl = cinematicLogoUrl, onDarkArtwork = false)
                        }
                    }

                    // ── Content Section ──
                    Column(modifier = Modifier.align(Alignment.CenterHorizontally)
                        .widthIn(max = 960.dp).fillMaxWidth().padding(horizontal = 20.dp)) {
                        // Title


                        // LAN-library presence pill (Prompt 9C). Hidden
                        // when no desktop hub on the same account is
                        // serving this title; shown once
                        // LanLibraryConsumer's manifest cache resolves.
                        com.torve.android.ui.components.LanAvailabilityBadge(
                            title = item.title,
                            modifier = Modifier.padding(top = 6.dp),
                        )

                        Spacer(Modifier.height(8.dp))

                        // Tagline
                        item.tagline?.let { tagline ->
                            if (tagline.isNotBlank()) {
                                Spacer(Modifier.height(20.dp))
                                Text(
                                    text = tagline,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontStyle = FontStyle.Italic,
                                )
                            }
                        }



                        MobileDetailMetadata(item, detailRatings, settingsState.ratingPrefs, plexDetail.title,
                            jellyfinCopies?.titleAvailable, emby?.titleStatus)

                        Spacer(Modifier.height(8.dp))

                        if (item.genres.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                item.genres.forEach { genre -> GenrePill(genre.name) }
                            }
                        }
                        // ── Action Buttons ──
                        Spacer(Modifier.height(12.dp))
                        if (item.id.isNotBlank()) {
                            val primaryPlayback: @Composable RowScope.() -> Unit = {
                            Button(
                                accented = true,
                                onClick = {
                                    if (streamPlaybackLocked) {
                                        onLockedFeatureClick(PremiumFeature.STREAM_PLAYBACK)
                                    } else {
                                        // Always probe local download, Jellyfin, and LAN before
                                        // falling back to an online stream provider.
                                        if (item.type == MediaType.SERIES) {
                                            val ctxS = state.streamContextSeason ?: state.nextEpisode?.season
                                            val ctxE = state.streamContextEpisode ?: state.nextEpisode?.episode
                                            if (ctxS != null && ctxE != null) {
                                                openSourcePickerOrProvider(ctxS, ctxE)
                                            } else {
                                                viewModel.playNextEpisode()
                                            }
                                        } else {
                                            openSourcePickerOrProvider()
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp).testTag("detail_primary_play")
                                    .onGloballyPositioned { primaryActionAboveViewport = it.boundsInRoot().bottom <= headerHeightPx },
                                enabled = !state.isLoadingStreams && !state.isResolving && !openingSources,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary.copy(alpha = .18f),
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                    disabledContainerColor = Amber.copy(alpha = 0.4f),
                                ),
                                shape = RoundedCornerShape(24.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            ) {
                                if (state.isLoadingStreams || state.isResolving || openingSources) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        if (state.isResolving) stringResource(R.string.detail_resolving) else stringResource(R.string.detail_finding_streams),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                    )
                                } else {
                                    Icon(
                                        if (streamPlaybackLocked) Icons.Rounded.Lock else Icons.Default.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(22.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    val playLabel = if (streamPlaybackLocked) {
                                        stringResource(R.string.premium_unlock_with_lifetime)
                                    } else detailPlaybackLabel(state)
                                    DetailPlaybackButtonLabel(playLabel)
                                }
                            }

                            }
                            if (!state.showStreamPicker && (state.isLoadingStreams || state.isResolving || state.streams.isNotEmpty())) {
                                Spacer(Modifier.height(10.dp))
                                DetailPlaybackReadinessCard(
                                    streams = state.streams,
                                    startupCandidates = state.startupCandidates,
                                    startupStatus = state.playbackStartupStatus,
                                    isLoadingStreams = state.isLoadingStreams,
                                    isResolving = state.isResolving,
                                    isLoadingMoreSources = state.isLoadingMoreSources,
                                )
                            }

                            // Secondary actions row (adaptive columns to avoid cramped labels on narrow phones)
                            Spacer(Modifier.height(10.dp))
                            val isInWatchlist = state.mediaItem?.let {
                                watchlistState.containsMedia(it.id)
                            } ?: false
                            val isWatchlistUpdating = state.mediaItem?.let {
                                watchlistState.isMutatingMedia(it.id)
                            } ?: false
                            val isFavorite = state.mediaItem?.let {
                                favoritesState.favoriteKeys.contains(it.favoriteMediaKey())
                            } ?: false
                            val secondaryActions = buildList {
                                add(
                                    DetailSecondaryActionSpec(
                                        label = when {
                                            watchlistEditLocked -> stringResource(R.string.premium_unlock_with_lifetime)
                                            isWatchlistUpdating -> stringResource(R.string.common_loading)
                                            isInWatchlist -> stringResource(R.string.detail_remove_watchlist)
                                            else -> stringResource(R.string.detail_add_watchlist)
                                        },
                                        icon = when {
                                            watchlistEditLocked -> Icons.Rounded.Lock
                                            isInWatchlist -> Icons.Rounded.Bookmark
                                            else -> Icons.Rounded.BookmarkBorder
                                        },
                                        containerColor = when {
                                            watchlistEditLocked -> Amber.copy(alpha = 0.2f)
                                            isInWatchlist -> Amber.copy(alpha = 0.2f)
                                            else -> Graphite
                                        },
                                        contentColor = when {
                                            watchlistEditLocked -> Amber
                                            isInWatchlist -> Amber
                                            else -> Snow
                                        },
                                        enabled = !isWatchlistUpdating,
                                        onClick = {
                                            if (watchlistEditLocked) {
                                                onLockedFeatureClick(PremiumFeature.WATCHLIST_EDIT)
                                            } else if (onWatchlistSignIn != null && users.currentDataUserIdOrNull() == null) {
                                                showWatchlistSignIn = true
                                            } else {
                                                state.mediaItem?.let { watchlistViewModel.toggleWatchlist(it) }
                                            }
                                        },
                                    ),
                                )
                                add(
                                    DetailSecondaryActionSpec(
                                        label = when {
                                            favoritesEditLocked -> stringResource(R.string.premium_unlock_with_lifetime)
                                            isFavorite -> stringResource(R.string.detail_remove_favorites)
                                            else -> stringResource(R.string.detail_add_favorites)
                                        },
                                        icon = when {
                                            favoritesEditLocked -> Icons.Rounded.Lock
                                            isFavorite -> Icons.Rounded.Favorite
                                            else -> Icons.Rounded.FavoriteBorder
                                        },
                                        containerColor = when {
                                            favoritesEditLocked -> Amber.copy(alpha = 0.2f)
                                            isFavorite -> Amber.copy(alpha = 0.2f)
                                            else -> Graphite
                                        },
                                        contentColor = when {
                                            favoritesEditLocked -> Amber
                                            isFavorite -> Amber
                                            else -> Snow
                                        },
                                        onClick = {
                                            if (favoritesEditLocked) {
                                                onLockedFeatureClick(PremiumFeature.FAVORITES_EDIT)
                                            } else {
                                                state.mediaItem?.let { mediaFavoritesRepository.toggleFavorite(it) }
                                            }
                                        },
                                    ),
                                )

                                if (item.type == MediaType.MOVIE) onCollectionsClick?.let { open ->
                                    add(DetailSecondaryActionSpec(
                                        label = stringResource(R.string.detail_explore_collections),
                                        icon = Icons.Rounded.CollectionsBookmark,
                                        containerColor = Graphite,
                                        contentColor = Snow,
                                        testTag = "detail_collections",
                                        onClick = { open(item) },
                                    ))
                                }

                                if (settingsState.traktConnected) {
                                    if (onOpenTraktLists != null) add(DetailSecondaryActionSpec(
                                        label = "Trakt lists", icon = Icons.Rounded.PlaylistAdd,
                                        containerColor = Graphite, contentColor = Snow,
                                        onClick = { if (traktListLocked) onLockedFeatureClick(PremiumFeature.TRAKT_LIST_MANAGER) else onOpenTraktLists() },
                                    ))
                                    add(
                                        DetailSecondaryActionSpec(
                                            label = when {
                                                watchedStatusLocked -> stringResource(R.string.premium_unlock_with_lifetime)
                                                item.type == MediaType.SERIES -> stringResource(R.string.detail_mark_show_watched)
                                                state.isMarkedWatched -> stringResource(R.string.detail_mark_movie_unwatched)
                                                else -> stringResource(R.string.detail_mark_movie_watched)
                                            },
                                            icon = when {
                                                watchedStatusLocked -> Icons.Rounded.Lock
                                                state.isMarkedWatched && item.type != MediaType.SERIES -> Icons.Rounded.VisibilityOff
                                                else -> Icons.Rounded.Visibility
                                            },
                                            containerColor = if (watchedStatusLocked) Amber.copy(alpha = 0.2f) else Graphite,
                                            contentColor = if (watchedStatusLocked) Amber else Snow,
                                            onClick = {
                                                if (watchedStatusLocked) {
                                                    onLockedFeatureClick(PremiumFeature.WATCHED_STATUS_EDIT)
                                                } else {
                                                    pendingWatchedChange = item.type == MediaType.SERIES || !state.isMarkedWatched
                                                }
                                            },
                                        ),
                                    )
                                    if (item.type == MediaType.SERIES && (state.isMarkedWatched || state.watchedEpisodes.isNotEmpty())) {
                                        add(DetailSecondaryActionSpec(
                                            label = stringResource(R.string.detail_clear_show_history),
                                            icon = if (watchedStatusLocked) Icons.Rounded.Lock else Icons.Rounded.VisibilityOff,
                                            containerColor = Graphite, contentColor = Snow,
                                            onClick = {
                                                if (watchedStatusLocked) onLockedFeatureClick(PremiumFeature.WATCHED_STATUS_EDIT)
                                                else pendingWatchedChange = false
                                            },
                                        ))
                                    }
                                    add(
                                        DetailSecondaryActionSpec(
                                            label = if (traktListLocked) {
                                                stringResource(R.string.premium_unlock_with_lifetime)
                                            } else {
                                                state.userRating?.let { stringResource(R.string.detail_rated_value, it) } ?: stringResource(R.string.detail_your_rating)
                                            },
                                            icon = if (traktListLocked) Icons.Rounded.Lock else Icons.Rounded.Star,
                                            containerColor = when {
                                                traktListLocked -> Amber.copy(alpha = 0.2f)
                                                state.userRating != null -> Amber.copy(alpha = 0.2f)
                                                else -> Graphite
                                            },
                                            contentColor = when {
                                                traktListLocked -> Amber
                                                state.userRating != null -> Amber
                                                else -> Snow
                                            },
                                            onClick = {
                                                if (traktListLocked) {
                                                    onLockedFeatureClick(PremiumFeature.TRAKT_LIST_MANAGER)
                                                } else {
                                                    showRatingDialog = true
                                                }
                                            },
                                        ),
                                    )
                                }
                            }
                            val playbackOptions = DetailSecondaryActionSpec(
                                label = "Playback options", icon = Icons.Rounded.PlayArrow,
                                containerColor = Graphite, contentColor = Snow,
                                onClick = { requestPlaybackOptions = true; openSourcePickerOrProvider(state.primaryPlaybackTarget.season, state.primaryPlaybackTarget.episode, preferPlex = false) })
                            val renderSecondaryActions: @Composable (List<DetailSecondaryActionSpec>) -> Unit = { libraryActions ->
                                val target = state.primaryPlaybackTarget
                                val embyAvailable = if (item.type == MediaType.SERIES) {
                                    "s${target.season}e${target.episode}" in emby?.episodeKeys.orEmpty()
                                } else emby?.titleAvailable == true
                                val embyAction = if (embyAvailable) listOf(DetailSecondaryActionSpec(
                                    "Watch on Emby", Icons.Rounded.PlayArrow, Graphite, Snow, enabled = !openingSources,
                                    onClick = {
                                        openingSources = true
                                        coroutineScope.launch {
                                            try {
                                                if (!playEmby(item, target.season, target.episode)) {
                                                    android.widget.Toast.makeText(context, "Couldn’t play this video from Emby.",
                                                        android.widget.Toast.LENGTH_LONG).show()
                                                }
                                            } finally { openingSources = false }
                                        }
                                    },
                                )) else emptyList()
                                val guestAction = if (seerrAllowed && !item.isContentPlaceholder && !item.isStubDetail &&
                                    item.catalogueNotice == null && settingsState.seerrRequestSiteUrls.isNotEmpty()) {
                                    listOf(DetailSecondaryActionSpec("Request from Seerr", Icons.Rounded.PlaylistAdd, Graphite, Snow,
                                        onClick = { seerrRequestSeason = state.selectedSeason }))
                                } else emptyList()
                                DetailSecondaryActions(
                                    title = item.title,
                                    primaryContent = primaryPlayback,
                                    watchlistAction = secondaryActions.firstOrNull(),
                                    onPlayOnTv = if (!isTvDevice && (item.tmdbId ?: id) > 0 && !tvHandoffBusy) ({
                                        syncCoordinator.refreshDevices()
                                        showTvPicker = true
                                    }) else null,
                                    actions = libraryActions + guestAction + embyAction + secondaryActions + playbackOptions,
                                    onTrailer = if (item.trailerKey != null) ({ showTrailer = true }) else null,
                                    onDownload = if (canDownload && !item.isStubDetail && !item.isContentPlaceholder) ({
                                        if (item.type == MediaType.SERIES) showDownloadScope = true
                                        else downloadTarget = DetailDownloadTarget()
                                    }) else null,
                                    modifier = Modifier.fillMaxWidth(),
                                    libraryStatus = state,
                                )
                            }
                            if (settingsState.optionalAppFeaturesLoaded && settingsState.optionalAppFeatures.arrStack) {
                                DetailLibraryActions(
                                    state = state,
                                    isSeries = item.type == MediaType.SERIES,
                                    onRequest = { season -> viewModel.requestPermanentCopy(seasons = season?.let(::listOf)) },
                                    onRetry = viewModel::retryMediaLifecycleRequest,
                                    onDeleteRequest = viewModel::deleteMediaLifecycleRequest,
                                    onRefresh = { viewModel.refreshMediaLifecycleStatus(force = true) },
                                    content = renderSecondaryActions,
                                )
                            } else {
                                renderSecondaryActions(emptyList())
                            }

                            if (!streamPlaybackLocked) PlexPlaybackControls(plexPlayback, tv = false, modifier = Modifier.padding(top = 16.dp))
                            com.torve.android.ui.home.ContinueWatchingManagementButton(item)

                            if (state.streamsError != null && state.resolveError == null && !downloadSourcePicker) {
                                SourceLookupPresentation.notice(state.streams.size, state.streams.size,
                                    state.isLoadingStreams || state.isLoadingMoreSources || state.isResolving,
                                    state.streamFilterHiddenCount, state.streamsError, state.sourceStatistics, false
                                )?.let { notice ->
                                    val setup = onSettingsClick?.takeIf { notice.target != "retry" }
                                    Text(localizedUiText(notice.title), style = MaterialTheme.typography.titleMedium,
                                        color = Snow, modifier = Modifier.padding(top = 16.dp))
                                    Text(localizedUiText(notice.detail), color = Silver,
                                        modifier = Modifier.padding(vertical = 8.dp))
                                    Button(onClick = setup ?: {
                                        viewModel.refreshStreams(state.streamContextSeason, state.streamContextEpisode)
                                    }, colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Obsidian)) {
                                        Text(if (setup == null) stringResource(R.string.common_retry) else localizedUiText(notice.action))
                                    }
                                    if (state.sourceStatistics.isNotEmpty()) {
                                        com.torve.android.ui.community.SourceStatisticsButton(state.sourceStatistics)
                                    }
                                }
                            }
                            // Timeout branch from the preparing loop falls
                            // through to this resolveError row with the
                            // error_stream_preparing_timeout message key.
                            state.resolveError?.let { error ->
                                ErrorMessage(error, Modifier.padding(top = 8.dp))
                            }
                            if (state.resolveError != null) {
                                Row(
                                    modifier = Modifier.padding(top = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    TextButton(
                                        onClick = {
                                            viewModel.fetchStreams(
                                                season = state.streamContextSeason,
                                                episode = state.streamContextEpisode,
                                                forceManualPick = true,
                                            )
                                        },
                                    ) {
                                        Text(stringResource(R.string.common_retry), color = Amber)
                                    }
                                    onSettingsClick?.let { openSettings ->
                                        TextButton(onClick = openSettings) {
                                            Text(stringResource(R.string.nav_settings), color = Amber)
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(16.dp))
                        com.torve.android.ui.community.FullSynopsis(item)

                        Spacer(Modifier.height(20.dp))
                        WhereToWatchSection(
                            contentKey = "$type:$id",
                            offers = state.availability?.offers.orEmpty(),
                            isLoading = state.isLoadingAvailability,
                            error = com.torve.android.error.resolveErrorKey(context, state.availabilityError)
                                ?: state.availabilityError,
                            onOpenOffer = { offer ->
                                val targetUrl = offer.deeplinkUrl ?: offer.webUrl
                                if (!targetUrl.isNullOrBlank()) {
                                    runCatching {
                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl))
                                        context.startActivity(intent)
                                    }
                                }
                            },
                        )

                        // ── Director ──
                        item.director?.let { director ->
                            Spacer(Modifier.height(16.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = stringResource(R.string.detail_director),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Torve.colors.textTertiary,
                                    fontWeight = FontWeight.Medium,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = director,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Amber,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = if (item.directorId != null && onPersonClick != null) {
                                        Modifier.clickable { viewModel.leaveDetail(); onPersonClick(item.directorId!!) }
                                    } else {
                                        Modifier
                                    },
                                )
                            }
                        }

                        // ── Bulk download progress ──
                        if (bulkProgress.isActive) {
                            Spacer(Modifier.height(12.dp))
                            Column {
                                Text(
                                    text = localizedUiText("Downloading ${bulkProgress.currentEpisodeLabel} (${bulkProgress.completedEpisodes}/${bulkProgress.totalEpisodes})"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Amber,
                                )
                                Spacer(Modifier.height(4.dp))
                                LinearProgressIndicator(
                                    progress = { if (bulkProgress.totalEpisodes > 0) bulkProgress.completedEpisodes.toFloat() / bulkProgress.totalEpisodes else 0f },
                                    modifier = Modifier.fillMaxWidth(),
                                    color = Amber,
                                    trackColor = Graphite,
                                )
                            }
                        }

                        // ── Episode Selector (TV Shows) ──
                        if (item.type == MediaType.SERIES && item.seasons.isNotEmpty()) {
                            Spacer(Modifier.height(24.dp))
                            EpisodeSelector(
                                hideUnwatchedSpoilers = state.hideUnwatchedSpoilers,
                                seasons = item.seasons,
                                selectedSeason = state.selectedSeason,
                                seasonDetail = state.seasonDetail,
                                isLoadingSeasonDetail = state.isLoadingSeasonDetail,
                                watchedEpisodes = state.watchedEpisodes,
                                jellyfinCopies = jellyfinCopies,
                                embyCopies = emby,
                                plexAvailability = plexDetail.episodes,
                                loadEpisodeRatings = rememberEpisodeRatingsLoader(
                                    item, state.selectedSeason, settingsState.personalDataUserId, settingsState.ratingPrefs),
                                onSeasonSelected = { seasonNum ->
                                    if (extensionSeedJson != null) viewModel.selectExtensionSeason(seasonNum)
                                    else item.tmdbId?.let { viewModel.loadSeasonDetail(it, seasonNum) }
                                },
                                onEpisodePlay = { season, episode ->
                                    openSourcePickerOrProvider(season, episode)
                                },
                                showDownloads = canDownload,
                                onEpisodeDownload = { season, episode -> downloadTarget = DetailDownloadTarget(season, episode) },
                                onDownloadSeason = { season -> downloadTarget = DetailDownloadTarget(season) },
                                onDownloadAll = { downloadTarget = DetailDownloadTarget() },
                                onMarkSeasonWatched = { season ->
                                    if (watchedStatusLocked) {
                                        onLockedFeatureClick(PremiumFeature.WATCHED_STATUS_EDIT)
                                    } else {
                                        viewModel.markSeasonWatched(season)
                                    }
                                },
                                onToggleEpisodeWatched = { season, episode ->
                                    if (watchedStatusLocked) {
                                        onLockedFeatureClick(PremiumFeature.WATCHED_STATUS_EDIT)
                                    } else {
                                        viewModel.toggleEpisodeWatched(season, episode)
                                    }
                                },
                            )
                        }

                        if (state.sourceStatistics.isNotEmpty() && (state.streams.isNotEmpty() || state.streamsError == null || state.resolveError != null)) {
                            com.torve.android.ui.community.SourceStatisticsButton(state.sourceStatistics, state.isLoadingStreams || state.isLoadingMoreSources)
                        }
                        // ── Cast ──
                        if (item.cast.isNotEmpty()) {
                            Spacer(Modifier.height(24.dp))
                            SectionHeader(
                                title = stringResource(R.string.detail_cast),
                                contentPadding = PaddingValues(vertical = 8.dp),
                            )
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                contentPadding = PaddingValues(vertical = 4.dp),
                            ) {
                                items(item.cast.take(15)) { castMember ->
                                    CastAvatar(
                                        name = castMember.name,
                                        character = castMember.character,
                                        profileUrl = castMember.profileUrl,
                                        onClick = {
                                            if (castMember.id > 0) { viewModel.leaveDetail(); onPersonClick?.invoke(castMember.id) }
                                        },
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(24.dp))
                        com.torve.android.ui.community.ContentCommunityPanel(item)

                        // ── Similar ──
                        if (state.similar.isNotEmpty()) {
                            Spacer(Modifier.height(24.dp))
                            SectionHeader(
                                title = stringResource(R.string.detail_more_like_this),
                                contentPadding = PaddingValues(vertical = 8.dp),
                            )
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                contentPadding = PaddingValues(vertical = 4.dp),
                            ) {
                                itemsIndexed(state.similar, key = { index, item -> mediaItemLazyKey(item, index) }) { _, similar ->
                                    PosterCard(
                                        item = similar,
                                        sizeOverride = CardSize.SMALL,
                                        onClick = { onMediaClick(similar) },
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(if (stickyPlayItem != null) 12.dp else 88.dp))
                    }
                }
                if (!isTvDevice) {
                    val threshold = with(LocalDensity.current) { heroHeight.roundToPx() } - headerHeightPx
                    val showHeader by remember(detailScrollState, threshold) {
                        androidx.compose.runtime.derivedStateOf { detailScrollState.value >= threshold.coerceAtLeast(1) }
                    }
                    if (showHeader) PhoneDetailHeader(item.title,
                        Modifier.align(Alignment.TopCenter).zIndex(18f))
                }

                // Auto-play message snackbar
                state.autoPlayMessage?.let { message ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                            .align(Alignment.BottomCenter),
                    ) {
                        Snackbar(
                            containerColor = Graphite,
                            contentColor = Snow,
                            action = if (state.autoPlayFailed) {
                                {
                                    TextButton(
                                        onClick = {
                                            if (chooseSourceLocked) {
                                                onLockedFeatureClick(PremiumFeature.CHOOSE_SOURCE_PREMIUM)
                                            } else {
                                                viewModel.showManualPicker()
                                            }
                                        },
                                    ) {
                                        Text(stringResource(R.string.detail_select_manually), color = Amber)
                                    }
                                }
                            } else null,
                        ) {
                            Text(text = localizedUiText(message), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                // Watchlist snackbar
                watchlistState.snackbarMessage?.let { message ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                            .align(Alignment.BottomCenter),
                    ) {
                        Snackbar(
                            containerColor = Graphite,
                            contentColor = Snow,
                        ) {
                            Text(text = localizedUiText(message), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    LaunchedEffect(message) {
                        kotlinx.coroutines.delay(2000)
                        watchlistViewModel.clearSnackbar()
                    }
                }

                if (showDownloadScope && canDownload) DetailDownloadScopeDialog(
                    season = state.primaryPlaybackTarget.season, episode = state.primaryPlaybackTarget.episode,
                    selectedSeason = state.selectedSeason,
                    onSelect = { showDownloadScope = false; downloadTarget = it }, onDismiss = { showDownloadScope = false },
                )
                downloadTarget?.takeIf { canDownload }?.let { target ->
                    val media = state.mediaItem ?: return@let
                    DetailDownloadSourceDialog(
                        item = media, target = target, match = plexDetail.match, owner = users.currentDataUserId(),
                        addons = enabledDownloadAddons, canBrowseSources = canPlayStreams, bulkActive = bulkProgress.isActive,
                        onDismiss = { downloadTarget = null },
                        onBrowseSources = {
                            downloadTarget = null
                            downloadSourcePicker = true
                            requestPlaybackOptions = false
                            viewModel.fetchStreams(season = target.season, episode = target.episode, forceManualPick = true)
                        },
                        onQueueAddon = { addon ->
                            downloadTarget = null
                            val application = context.applicationContext as com.torve.android.TorveApp
                            val owner = users.currentDataUserId()
                            val targets = if (target.season != null) {
                                val count = media.seasons.firstOrNull { it.seasonNumber == target.season }?.episodeCount ?: 0
                                val actual = state.seasonDetail?.takeIf { it.seasonNumber == target.season }?.episodes.orEmpty()
                                if (actual.isNotEmpty()) actual.map { EpisodeTarget(target.season, it.episodeNumber) }
                                else bulkDownloadManager.buildSeasonTargets(target.season, count)
                            } else bulkDownloadManager.buildAllSeasonsTargets(media)
                            application.appScope.launch(Dispatchers.Main.immediate) {
                                try {
                                    users.withPersonalDataScope {
                                        check(owner == users.currentDataUserId())
                                        val ids = bulkDownloadManager.enqueueBulk(media, targets,
                                            settingsViewModel.getDebridProvider(), settingsViewModel.getDebridApiKey(),
                                            settingsViewModel.getDebridAccounts(), settingsViewModel.buildStreamPreferences(),
                                            DeviceCodecProbe.probe(), selectedAddon = addon,
                                            onEnqueued = { DownloadWorker.enqueue(application, it) },
                                        )
                                        downloadViewModel.loadDownloads()
                                        android.widget.Toast.makeText(application,
                                            application.getString(R.string.detail_download_batch_result, ids.size, targets.size),
                                            android.widget.Toast.LENGTH_LONG).show()
                                    }
                                } catch (cancelled: CancellationException) { throw cancelled }
                                catch (_: Exception) {
                                    android.widget.Toast.makeText(application, R.string.error_download_failed, android.widget.Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                    )
                }

                // Stream picker
                if (state.showStreamPicker && (state.streams.isNotEmpty() || downloadSourcePicker)) {
                    StreamPickerSheet(
                        onRefresh = { viewModel.refreshStreams(state.streamContextSeason, state.streamContextEpisode) },
                        isInspectingSourceLanguages = state.isInspectingSourceLanguages,
                        sourceSessionKey = "${state.mediaItem?.id}:${state.streamContextSeason}:${state.streamContextEpisode}",
                        sourceStatistics = state.sourceStatistics,
                        streams = state.streams,
                        startupCandidates = state.startupCandidates,
                        isResolving = state.isResolving || preparingSourceDownload,
                        isLoadingMoreSources = state.isLoadingMoreSources || (downloadSourcePicker && state.isLoadingStreams),
                        playbackStartupStatus = state.playbackStartupStatus,
                        hiddenByFiltersCount = if (runtimeFilterFeedbackEnabled) state.streamFilterHiddenCount else 0,
                        onStreamSelected = { stream ->
                            if (downloadSourcePicker) {
                                downloadSource(stream)
                                return@StreamPickerSheet
                            }
                            // Usenet rows go through the NzbDAV resolver; every
                            // other provenance falls through to the existing
                            // debrid/addon resolve path exactly as before.
                            if (stream.accelerationProvenanceKind == CandidateProvenanceKind.USENET_NZBDAV) {
                                viewModel.selectUsenetSource(stream)
                            } else {
                                viewModel.resolveStream(
                                    stream = stream,
                                    provider = settingsViewModel.getDebridProvider(),
                                    apiKey = settingsViewModel.getDebridApiKey(),
                                )
                            }
                        },
                        downloadOnly = downloadSourcePicker,
                        onDownload = if (canDownload) ::downloadSource else null,
                        usenetCandidates = state.usenetCandidates,
                        onDismiss = { downloadSourcePicker = false; requestPlaybackOptions = false; viewModel.cancelSourceLookup(); viewModel.dismissStreamPicker() },
                    )
                }

                sourcePickerState?.let { picker ->
                    val item = state.mediaItem
                    MobileSourcePickerSheet(
                        state = picker,
                        plexSources = sourcePickerPlex,
                        librarySources = sourcePickerServers,
                        onSelectLibrarySource = { route ->
                            val current = settingsViewModel.state.value
                            if (item != null && embyLibrary.allowed() && current.personalDataUserId == users.currentDataUserId() &&
                                current.jellyfinServerRevision == settingsState.jellyfinServerRevision &&
                                current.embyConnectionRevision == settingsState.embyConnectionRevision) {
                                viewModel.cancelSourceLookup()
                                sourcePickerState = null
                                sourcePickerPlex = emptyList()
                                sourcePickerServers = emptyList()
                                requestPlaybackOptions = false
                                PendingAuthenticatedPlayback.stage(route.url, users.currentDataUserId(), route.headers)
                                launchPlayback(route.url, "", sourcePickerSeason, sourcePickerEpisode, item.imdbId, false)
                            }
                        },
                        onSelectPlexSource = { route ->
                            if (item != null) playPlex(route, item, sourcePickerSeason, sourcePickerEpisode)
                        },
                        onSelect = { option ->
                            sourcePickerState = null
                            sourcePickerPlex = emptyList()
                            sourcePickerServers = emptyList()
                            if (item == null) return@MobileSourcePickerSheet
                            if (TvDetailsSourcePickerStateBuilder.isProviderFetchSentinel(option)) {
                                viewModel.fetchStreams(season = sourcePickerSeason, episode = sourcePickerEpisode)
                                return@MobileSourcePickerSheet
                            }
                            when (val route = option.route) {
                                is PlaybackRoute.LocalFile -> {
                                    launchPlayback(
                                        "file://${route.absolutePath}",
                                        "",
                                        sourcePickerSeason,
                                        sourcePickerEpisode,
                                        item.imdbId,
                                        true,
                                    )
                                }
                                is PlaybackRoute.JellyfinStream -> {
                                    PendingLanPlaybackHandoff.stage(route)
                                    launchPlayback(
                                        route.url,
                                        "",
                                        sourcePickerSeason,
                                        sourcePickerEpisode,
                                        item.imdbId,
                                        true,
                                    )
                                }
                                is PlaybackRoute.LanDesktopStream -> {
                                    PendingLanPlaybackHandoff.stage(route)
                                    launchPlayback(
                                        route.url,
                                        "",
                                        sourcePickerSeason,
                                        sourcePickerEpisode,
                                        item.imdbId,
                                        true,
                                    )
                                }
                                is PlaybackRoute.ProviderStream -> {
                                    viewModel.fetchStreams(season = sourcePickerSeason, episode = sourcePickerEpisode)
                                }
                                PlaybackRoute.ReDownload -> Unit
                            }
                        },
                        onDismiss = {
                            sourcePickerState = null
                            sourcePickerPlex = emptyList()
                            sourcePickerServers = emptyList()
                            sourcePickerSeason = null
                            sourcePickerEpisode = null
                        },
                    )
                }

                // Action sheet after resolution
                if (showActionSheet && resolvedUrl.isNotBlank()) {
                    val item = state.mediaItem
                    val ctxSeason = state.streamContextSeason
                    val ctxEpisode = state.streamContextEpisode
                    val dlTitle = if (ctxSeason != null && ctxEpisode != null) {
                        "${item?.title ?: ""} S${ctxSeason.toString().padStart(2, '0')}E${ctxEpisode.toString().padStart(2, '0')}"
                    } else {
                        item?.title ?: ""
                    }
                    StreamActionSheet(
                        onExternalPlaybackStarted = { viewModel.onPlaybackLaunched(ctxSeason, ctxEpisode) },
                        url = resolvedUrl,
                        title = dlTitle,
                        posterUrl = item?.posterUrl ?: "",
                        onPlayInApp = { launchPlayback(resolvedUrl, resolvedFallbackUrl, ctxSeason, ctxEpisode, item?.imdbId, resolvedUrlIsTemporary) },
                        onDownload = {
                            if (item != null) {
                                downloadViewModel.enqueueDownload(
                                    Download(
                                        id = "${item.id}_${ctxSeason ?: 0}_${ctxEpisode ?: 0}_${System.currentTimeMillis()}",
                                        mediaId = item.id,
                                        mediaType = item.type,
                                        title = dlTitle,
                                        posterUrl = item.posterUrl,
                                        streamUrl = resolvedUrl,
                                        filePath = null,
                                        fileSizeBytes = null,
                                        status = DownloadStatus.PENDING,
                                        seasonNumber = ctxSeason,
                                        episodeNumber = ctxEpisode,
                                        createdAt = System.currentTimeMillis(),
                                        completedAt = null,
                                    ),
                                )
                            }
                        },
                        onDismiss = {
                            showActionSheet = false
                            resolvedUrl = ""
                            resolvedUrlIsTemporary = false
                        },
                    )
                }

                // Trailer dialog
                if (showTrailer) {
                    state.mediaItem?.trailerKey?.let { key ->
                        TrailerPlayerDialog(
                            youtubeKey = key,
                            orientation = trailerOrientation,
                            onDismiss = { showTrailer = false },
                        )
                    }
                }
            }
        }

            val requestItem = state.mediaItem
            val requestSeason = seerrRequestSeason
            if (seerrAllowed && requestSeason != null && requestItem != null && settingsState.seerrRequestSiteUrls.isNotEmpty()) {
                SeerrGuestRequestDialog(
                    item = requestItem,
                    season = requestSeason,
                    sites = settingsState.seerrRequestSiteUrls,
                    names = settingsState.seerrRequestDestinationNames,
                    onSetup = onSeerrSetup?.let { open -> { seerrRequestSeason = null; open() } },
                    onResult = { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_LONG).show() },
                    onDismiss = { seerrRequestSeason = null },
                )
            }

            pendingWatchedChange?.let { mark ->
                DetailWatchedConfirmation(
                    isSeries = state.mediaItem?.type == MediaType.SERIES,
                    markWatched = mark,
                    onConfirm = {
                        pendingWatchedChange = null
                        if (mark) viewModel.markWatched() else viewModel.markUnwatched()
                    },
                    onDismiss = { pendingWatchedChange = null },
                )
            }
            if (showRatingDialog) {
                DetailRatingDialog(
                    currentRating = state.userRating,
                    onSave = { rating -> showRatingDialog = false; viewModel.setUserRating(rating) },
                    onDismiss = { showRatingDialog = false },
                )
            }

            // Keep the primary action reachable on long mobile detail pages.
            // The in-content button remains the explanatory first action; this
            // compact duplicate only appears once that area has scrolled away.
            if (stickyPlayItem != null) {
                Button(
                    onClick = {
                        if (streamPlaybackLocked) {
                            onLockedFeatureClick(PremiumFeature.STREAM_PLAYBACK)
                        } else if (stickyPlayItem.type == MediaType.SERIES) {
                            val season = state.streamContextSeason ?: state.nextEpisode?.season
                            val episode = state.streamContextEpisode ?: state.nextEpisode?.episode
                            if (season != null && episode != null) {
                                openSourcePickerOrProvider(season, episode)
                            } else {
                                viewModel.playNextEpisode()
                            }
                        } else {
                            openSourcePickerOrProvider()
                        }
                    },
                    modifier = Modifier
                        .zIndex(24f)
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .widthIn(max = 960.dp)
                        .fillMaxWidth()
                        .height(PhoneDetailFooter - 24.dp),
                    enabled = !state.isLoadingStreams && !state.isResolving && !openingSources,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Amber,
                        contentColor = Obsidian,
                        disabledContainerColor = Amber.copy(alpha = 0.45f),
                    ),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    if (state.isLoadingStreams || state.isResolving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = Obsidian,
                        )
                        Spacer(Modifier.width(8.dp))
                    } else {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    val stickyLabel = when {
                        state.isResolving -> stringResource(R.string.detail_resolving)
                        state.isLoadingStreams -> stringResource(R.string.detail_finding_streams)
                        streamPlaybackLocked -> stringResource(R.string.premium_unlock_with_lifetime)
                        else -> detailPlaybackLabel(state)
                    }
                    Text(
                        stickyLabel,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            // Preparing-stream overlay: blocks the detail surface while a
            // Panda cloud-client stream is still warming up. Never open the
            // player until the probe says Ready; cancelling routes through
            // the VM to stop the retry loop cleanly.
            state.preparing?.let { preparing ->
                StreamPreparingOverlay(
                    state = preparing,
                    mediaItem = state.mediaItem?.copy(logoUrl = cinematicLogoUrl ?: state.mediaItem?.logoUrl),
                    onCancel = { viewModel.cancelPreparing() },
                    modifier = Modifier.zIndex(80f),
                )
            }
            if ((state.isLoadingStreams || state.isResolving) && state.preparing == null && sourcePickerState == null) {
                val resolvingItem = state.mediaItem
                com.torve.android.ui.components.CinematicContentLoading(
                    title = resolvingItem?.title.orEmpty(),
                    backdropUrl = resolvingItem?.backdropUrl,
                    posterUrl = resolvingItem?.posterUrl,
                    logoUrl = cinematicLogoUrl ?: resolvingItem?.logoUrl,
                    tmdbId = resolvingItem?.tmdbId,
                    mediaType = resolvingItem?.type,
                    modifier = Modifier.fillMaxSize().zIndex(70f),
                )
            }
        }
    }
}

private suspend fun buildMobileDetailPickerState(
    item: MediaItem,
    seasonNumber: Int?,
    episodeNumber: Int?,
    downloadRepository: DownloadRepository,
    jellyfinLibrary: JellyfinLibraryOverlayService,
    lanLibraryConsumer: LanLibraryConsumer,
    networkMonitor: NetworkMonitor,
    wifiOnlyForLan: Boolean,
    includeJellyfin: Boolean = true,
): TvSourcePickerState {
    val mediaIds = buildSet {
        item.tmdbId?.toString()?.let(::add)
        item.id.takeIf { it.isNotBlank() }?.let(::add)
    }
    val downloads = runCatching { downloadRepository.getAllDownloads() }.getOrDefault(emptyList())
    val localFilePath = DetailSourcePickerLookup.completedLocalFilePath(
        downloads = downloads,
        mediaIds = mediaIds,
        seasonNumber = seasonNumber,
        episodeNumber = episodeNumber,
    )
    val jellyfinRoute = if (includeJellyfin) (item.tmdbId ?: 0).let { tmdbId ->
        runCatching {
            jellyfinLibrary.findPlaybackRoute(
                tmdbId = tmdbId,
                mediaType = item.type,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                imdbId = item.imdbId ?: item.id.takeIf { it.startsWith("tt") },
            )
        }.getOrNull()
    } else null
    val lanRoute = runCatching {
        lanLibraryConsumer.findLanRoute(
            title = item.title,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
        )
    }.getOrNull()
    val networkMode = when (networkMonitor.currentNetworkType()) {
        NetworkType.WIFI -> NetworkMode.WIFI
        NetworkType.CELLULAR -> NetworkMode.CELLULAR
        NetworkType.ETHERNET -> NetworkMode.ETHERNET
        NetworkType.UNKNOWN, NetworkType.NONE -> NetworkMode.UNKNOWN
    }
    return TvDetailsSourcePickerStateBuilder.build(
        localFilePath = localFilePath,
        jellyfinRoute = jellyfinRoute,
        lanRoute = lanRoute,
        providerAvailable = true,
        networkMode = networkMode,
        wifiOnlyForLan = wifiOnlyForLan,
    )
}

@Composable
private fun LockedStubDetail(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Lock,
            contentDescription = null,
            tint = Amber,
            modifier = Modifier.size(32.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = Snow,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = Torve.colors.textSecondary,
        )
    }
}

@Composable
private fun MetadataText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = Torve.colors.textTertiary,
    )
}

@Composable
private fun GenrePill(name: String) {
    Box(
        modifier = Modifier
            .background(
                Graphite,
                RoundedCornerShape(16.dp),
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.labelMedium,
            color = Torve.colors.textSecondary,
        )
    }
}

@Composable
private fun ErrorMessage(message: String, modifier: Modifier = Modifier) {
    val resolved = com.torve.android.error.resolveErrorKey(
        androidx.compose.ui.platform.LocalContext.current,
        message,
    ) ?: message
    Text(
        text = resolved,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        modifier = modifier,
    )
}

/**
 * Shown while a Panda cloud-client stream is still being prepared. Framed as
 * progress (not error): the cloud download is working, we'll auto-retry once,
 * and the user can nudge a retry manually if the auto-retry also 504s.
 */

// The pinned play button is 52 dp high with 12 dp of separation on each side.
internal val PhoneDetailFooter = 76.dp

internal fun Modifier.phoneDetailViewport(scroll: androidx.compose.foundation.ScrollState, pinned: Boolean): Modifier =
    (if (pinned) navigationBarsPadding().padding(bottom = PhoneDetailFooter).verticalScroll(scroll)
     else verticalScroll(scroll).navigationBarsPadding())

@Composable
internal fun PhoneDetailHeader(title: String, modifier: Modifier = Modifier) {
    // Surface also intercepts touches so an episode cannot be opened through the header.
    androidx.compose.material3.Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.statusBarsPadding().height(68.dp).padding(start = 72.dp, end = 16.dp),
            contentAlignment = Alignment.CenterStart) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
