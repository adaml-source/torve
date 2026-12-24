package com.torve.android.tv.screens

import com.torve.android.tv.components.ScreenPart
import com.torve.android.tv.components.tvSettingsLabel as localizedUiText

import com.torve.android.tv.components.tvLiquidGlass

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key as compositionKey
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import com.torve.android.R
import com.torve.android.tv.NotificationType
import com.torve.android.tv.TV_PAGE_BOTTOM_GUTTER
import com.torve.android.tv.TV_PAGE_CONTENT_GUTTER
import com.torve.android.tv.TvNotificationQueue
import com.torve.android.catalog.LiveBootstrapJson
import com.torve.android.catalog.LiveBootstrapShelf
import com.torve.android.catalog.liveDisplayShelfBootstrapKey
import com.torve.android.tv.TvScreenCache
import com.torve.android.ui.theme.Amber
import com.torve.android.ui.theme.Charcoal
import com.torve.android.ui.theme.Graphite
import com.torve.android.ui.theme.Obsidian
import com.torve.android.ui.theme.Silver
import com.torve.android.ui.theme.Snow
import com.torve.android.ui.theme.Steel
import com.torve.data.auth.AuthClient
import com.torve.domain.model.Channel
import com.torve.domain.model.ChannelCategory
import com.torve.domain.model.ChannelContentType
import com.torve.domain.model.EnrichedChannel
import com.torve.domain.model.EpgProgramme
import com.torve.domain.model.canonicalEpgChannelKey
import com.torve.android.epg.EpgWarmupWorker
import com.torve.domain.model.epgChannelLookupKeys
import com.torve.domain.model.programmesForEpgChannel
import com.torve.domain.model.stableChannelId
import com.torve.domain.repository.DeviceLocalSettingsRepository
import com.torve.presentation.channels.EpgState
import com.torve.presentation.channels.userMessage
import com.torve.presentation.channels.ChannelsViewModel
import com.torve.domain.model.channelIdentityCandidates
import com.torve.presentation.channels.CategoryNameCleaner
import com.torve.presentation.channels.ChannelsFilterType
import com.torve.android.ui.player.ActivePlaybackState
import com.torve.presentation.tvhome.TvHomeOutcomeViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.decodeFromString
import org.koin.compose.koinInject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val IPTV_CATEGORY_PANEL_WIDTH = 179.dp
internal const val PAGE_DURATION_MS = IPTV_EPG_WINDOW_HOURS * 60L * 60L * 1000L
private const val IPTV_SCREEN_CACHE_KEY = "tv_iptv_screen_state"
private const val IPTV_STARTUP_LOG_TAG = "TvStartupRecovery"
internal const val IPTV_GUIDE_BATCH = 24

internal fun listingRange(size: Int, batch: Int): IntRange {
    if (size <= 120) return 0 until size
    val start = ((batch - 1) * IPTV_GUIDE_BATCH).coerceIn(0, size - 1)
    return start until ((batch + 2) * IPTV_GUIDE_BATCH).coerceIn(start + 1, size)
}


/** Half-hour-aligned window origins. Include Now even if today's listing is incomplete. */
internal fun tvGuideBounds(now: Long, first: Long?, last: Long?): LongRange {
    val tick = 30 * 60_000L
    val horizon = 7 * 24 * 60 * 60_000L
    val start = (first ?: now).coerceIn(now - horizon, now)
    val end = (last ?: now).coerceIn(now, now + horizon)
    return alignedHalfHour(start)..maxOf(now, alignedHalfHour(end + tick - 1) - PAGE_DURATION_MS)
}

private class LiveChannelPage(
    val name: String, val source: List<EnrichedChannel>, val rows: List<EnrichedChannel>,
)

private class IptvGuideProjection(
    val channels: List<EnrichedChannel>,
    val programmes: Map<String, List<EpgProgramme>>,
    val coverageCount: Int,
    val earliest: Long?,
    val latest: Long?,
)
private val iptvHeaderDateFormat = SimpleDateFormat("EEE, d MMM", Locale.getDefault())

private enum class FocusZone {
    CHANNEL_LIST,
    EPG_GRID,
    GUIDE_TOOLS,
}

private enum class LeftFocusTarget {
    SEARCH,
    MANAGE,
    OPTIONS,
    CATEGORY,
}

private data class GuideProgrammeActionTarget(
    val channel: Channel,
    val programme: EpgProgramme?,
    val replayUrl: String?,
)

private data class TvIptvScreenCacheState(
    val focusedChannelId: String? = null,
    val selectedChannelId: String? = null,
    val focusedZone: String = FocusZone.CHANNEL_LIST.name,
    val leftFocusTarget: String = LeftFocusTarget.CATEGORY.name,
    val focusedChannelIndex: Int = 0,
    val lastGridRowIndex: Int = 0,
    val lastGridColIndex: Int = 0,
    val windowPageOffset: Int = 0,
    val guideAnchorMs: Long? = null,
    val guideMode: String = TvChannelGuideMode.AUTO.name,
    val eventFilter: String = TvChannelEventFilter.ACTIVE.name,
    val quality: String = ChannelsFilterType.ALL.name,
    val country: String? = null,
    val sort: String = TvChannelBrowseSort.RECOMMENDED.name,
)

private data class UnifiedIptvSearchResult(
    val query: String,
    val playlistNameMatches: Boolean,
    val channels: List<EnrichedChannel>,
)

private fun unifiedIptvSearch(
    query: String,
    selectedPlaylistId: String?,
    playlists: List<com.torve.domain.model.ChannelPlaylist>,
    channels: List<EnrichedChannel>,
    repositoryMatches: List<Channel>,
    programmesByChannelKey: Map<String, List<EpgProgramme>>,
): UnifiedIptvSearchResult {
    val needle = query.trim()
    val activeChannels = (channels + repositoryMatches.map { channel -> EnrichedChannel(channel = channel) })
        .filter { enriched ->
            val playlistId = enriched.channel.playlistId
            selectedPlaylistId.isNullOrBlank() || playlistId.isBlank() || playlistId == selectedPlaylistId
        }
        .filter { isPlayableTvBrowseChannel(it.channel) }
        .distinctBy { tvChannelBrowseKey(it.channel) }
    if (needle.isBlank()) {
        return UnifiedIptvSearchResult(needle, playlistNameMatches = false, channels = activeChannels)
    }

    val playlistNameMatches = playlists
        .firstOrNull { it.id == selectedPlaylistId }
        ?.name
        ?.contains(needle, ignoreCase = true) == true
    if (playlistNameMatches) {
        return UnifiedIptvSearchResult(needle, playlistNameMatches = true, channels = activeChannels)
    }

    val matches = activeChannels.filter { enriched ->
        val channel = enriched.channel
        channel.name.contains(needle, ignoreCase = true) ||
            channel.tvgName?.contains(needle, ignoreCase = true) == true ||
            channel.groupTitle?.contains(needle, ignoreCase = true) == true ||
            programmesForEpgChannel(
                programmesByChannelKey = programmesByChannelKey,
                playlistId = channel.playlistId.ifBlank { selectedPlaylistId.orEmpty() },
                channel = channel,
            ).any { programme -> programme.matchesIptvSearch(needle) }
    }
    return UnifiedIptvSearchResult(needle, playlistNameMatches = false, channels = matches)
}

private fun EpgProgramme.matchesIptvSearch(query: String): Boolean =
    title.contains(query, ignoreCase = true) ||
        subTitle?.contains(query, ignoreCase = true) == true ||
        description?.contains(query, ignoreCase = true) == true ||
        category?.contains(query, ignoreCase = true) == true

@Composable
private fun TvEmptyChannelsAction(
    label: String,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
    onFocused: () -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .width(220.dp)
            .height(54.dp)
            .then(
                if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier,
            )
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (focused) Amber.copy(alpha = 0.20f) else Graphite.copy(alpha = 0.90f),
            )
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) Amber else Steel.copy(alpha = 0.55f),
                shape = RoundedCornerShape(16.dp),
            )
            .onFocusChanged { state ->
                focused = state.isFocused
                if (state.isFocused) onFocused()
            }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = localizedUiText(label),
            color = if (focused) Snow else Silver,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

internal val tvIptvBackgroundBrush = Brush.linearGradient(listOf(liveBase, liveBase))

@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
fun TvIptvScreen(
    railFocusRequester: FocusRequester,
    heroOverlay: (@Composable () -> Unit)? = null,
    onChannelPlay: (Channel) -> Unit,
    onProgrammePlayFromBeginning: (Channel, EpgProgramme, String) -> Unit,
    onOpenEpgSettings: () -> Unit = {},
    onOpenChannelSources: () -> Unit = onOpenEpgSettings,
    onAddPlaylist: () -> Unit = onOpenChannelSources,
    onOpenAccountSettings: () -> Unit = {},
    isSignedIn: Boolean = true,
    onFirstContentRequester: (FocusRequester) -> Unit,
    onContentFocused: (FocusRequester) -> Unit,
    viewModel: ChannelsViewModel = koinInject(),
    outcomeViewModel: TvHomeOutcomeViewModel = koinInject(),
    localSettingsRepo: DeviceLocalSettingsRepository = koinInject(),
    shouldAutoFocus: Boolean = true,
    autoFocusRequestNonce: Int = 0,
    isActive: Boolean = true,
    isSubRouteActive: Boolean = false,
    isRailFocused: Boolean = false,
    isRailExpanded: Boolean = false,
    onCollapseRail: () -> Unit = {},
    onNavigateUp: () -> Unit = {},
    drawBackground: Boolean = true,
    previewAllowed: Boolean = false,
    playbackReturnChannel: Channel? = null,
    onPlaybackReturnHandled: () -> Unit = {},
) {
    val state by viewModel.state.collectAsState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(viewModel, outcomeViewModel) {
        outcomeViewModel.attachChannels(viewModel)
    }

    val cachedScreenState = remember {
        TvScreenCache.get<TvIptvScreenCacheState>(IPTV_SCREEN_CACHE_KEY) ?: TvIptvScreenCacheState()
    }

    var focusedChannelId by rememberSaveable { mutableStateOf(cachedScreenState.focusedChannelId) }
    var selectedChannelId by rememberSaveable { mutableStateOf(cachedScreenState.selectedChannelId) }
    var focusedChannel by remember { mutableStateOf<EnrichedChannel?>(null) }
    var focusedProgramme by remember { mutableStateOf<EpgProgramme?>(null) }
    var windowPageOffset by rememberSaveable { mutableIntStateOf(cachedScreenState.windowPageOffset) }
    var guideAnchorMs by rememberSaveable { mutableStateOf(cachedScreenState.guideAnchorMs) }
    var guideMode by rememberSaveable { mutableStateOf(runCatching { TvChannelGuideMode.valueOf(cachedScreenState.guideMode) }.getOrDefault(TvChannelGuideMode.AUTO)) }
    var eventFilter by rememberSaveable { mutableStateOf(runCatching { TvChannelEventFilter.valueOf(cachedScreenState.eventFilter) }.getOrDefault(TvChannelEventFilter.ACTIVE)) }
    var browseQuality by rememberSaveable { mutableStateOf(runCatching { ChannelsFilterType.valueOf(cachedScreenState.quality) }.getOrDefault(ChannelsFilterType.ALL)) }
    var browseCountry by rememberSaveable { mutableStateOf(cachedScreenState.country) }
    var browseSort by rememberSaveable { mutableStateOf(runCatching { TvChannelBrowseSort.valueOf(cachedScreenState.sort) }.getOrDefault(TvChannelBrowseSort.RECOMMENDED)) }
    val tuner = remember { GuideTuner() }
    var previewPreferencesLoaded by remember { mutableStateOf(false) }
    var previews by remember { mutableStateOf(true) }
    var muted by remember { mutableStateOf(false) }
    LaunchedEffect(localSettingsRepo) {
        val values = withContext(Dispatchers.IO) {
            (localSettingsRepo.getString("live_guide_previews") != "false") to
                (localSettingsRepo.getString("live_guide_muted") == "true")
        }
        previews = values.first
        muted = values.second
        previewPreferencesLoaded = true
    }
    fun toggleMute() {
        muted = !muted
        val value = muted.toString()
        scope.launch(Dispatchers.IO) { localSettingsRepo.setString("live_guide_muted", value) }
    }
    var moreOptions by remember { mutableStateOf(false) }
    val groupsTool = remember { FocusRequester() }
    val scheduleTool = remember { FocusRequester() }
    var showBrowseOptions by remember { mutableStateOf(false) }
    var showGuideDayPicker by remember { mutableStateOf(false) }
    var leftPanelFocusToken by remember { mutableIntStateOf(0) }
    val guideToolbarFocusRequester = remember { FocusRequester() }
    val guideDayFocusRequester = remember { FocusRequester() }
    var lastGuideToolRequester by remember { mutableStateOf(guideToolbarFocusRequester) }
    var lastLeftFocusTarget by rememberSaveable {
        mutableStateOf(
            runCatching { LeftFocusTarget.valueOf(cachedScreenState.leftFocusTarget) }
                .getOrDefault(LeftFocusTarget.CATEGORY),
        )
    }
    var focusedZone by rememberSaveable {
        mutableStateOf(
            runCatching { FocusZone.valueOf(cachedScreenState.focusedZone) }
                .getOrDefault(FocusZone.CHANNEL_LIST),
        )
    }
    var pendingGroupFocusReturn by remember { mutableStateOf(false) }
    var actualFocusedGroupName by remember { mutableStateOf<String?>(null) }
    val currentScreenActive by rememberUpdatedState(isActive)
    val currentRailFocused by rememberUpdatedState(isRailFocused)
    var focusedChannelIndex by rememberSaveable { mutableIntStateOf(cachedScreenState.focusedChannelIndex) }
    var lastGridRowIndex by rememberSaveable { mutableIntStateOf(cachedScreenState.lastGridRowIndex) }
    var lastGridColIndex by rememberSaveable { mutableIntStateOf(cachedScreenState.lastGridColIndex) }
    var gridFocusRequestToken by rememberSaveable { mutableIntStateOf(0) }
    var guideProgrammeActionTarget by remember { mutableStateOf<GuideProgrammeActionTarget?>(null) }
    var modalReturnZone by remember { mutableStateOf(FocusZone.CHANNEL_LIST) }
    var modalReturnLeftTarget by remember { mutableStateOf(LeftFocusTarget.CATEGORY) }
    var modalReturnGuideRequester by remember { mutableStateOf(guideToolbarFocusRequester) }
    var pendingLeftFocusTarget by remember { mutableStateOf<LeftFocusTarget?>(null) }
    var wasActive by remember { mutableStateOf(false) }

    val sidebarFocusRequester = remember { FocusRequester() }
    val searchFocusRequester = remember { FocusRequester() }
    val manageFocusRequester = remember { FocusRequester() }
    val optionsFocusRequester = remember { FocusRequester() }
    val sidebarListState = rememberLazyListState()
    var groupFocusMovePending by remember { mutableStateOf(false) }
    var screenCenterY by remember { mutableFloatStateOf(0f) }
    var groupViewportTop by remember { mutableFloatStateOf(0f) }
    var groupViewportHeight by remember { mutableFloatStateOf(0f) }
    val groupCenter = (screenCenterY - groupViewportTop).coerceIn(0f, groupViewportHeight)
    val groupBringIntoViewSpec = remember(groupCenter) { TvChannelCenterBringIntoViewSpec(groupCenter.takeIf { it > 0f }) }
    var openSearchEditor by remember { mutableStateOf(false) }
    val iptvSearchEditing = openSearchEditor
    val liveUpdates by EpgWarmupWorker.liveUpdates.collectAsState()
    val liveRevision = liveUpdates[state.selectedPlaylistId] ?: 0L
    val liveShelfSessionCacheKey = remember(state.selectedPlaylistId, state.xxxEnabled, liveRevision) {
        liveShelvesCacheKey(state.selectedPlaylistId, state.xxxEnabled)
    }
    var loadedShelvesByCategory by remember(liveShelfSessionCacheKey) {
        mutableStateOf(TvScreenCache.get<Map<String, LiveShelfLoad>>(liveShelfSessionCacheKey).orEmpty())
    }
    var visibleDirectProgrammes by remember(liveShelfSessionCacheKey) {
        mutableStateOf<Map<String, List<EpgProgramme>>>(emptyMap())
    }
    var pendingGridEntryName by remember { mutableStateOf<String?>(null) }
    var requestedListFocusCatalogKey by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var failedGroup by remember(liveShelfSessionCacheKey) { mutableStateOf<String?>(null) }
    var toolbarFromGroups by rememberSaveable { mutableStateOf(false) }
    val showCategoryPanel = isRailFocused || focusedZone == FocusZone.CHANNEL_LIST || pendingGroupFocusReturn ||
        (focusedZone == FocusZone.GUIDE_TOOLS && toolbarFromGroups)
    LaunchedEffect(
        focusedChannelId,
        selectedChannelId,
        focusedZone,
        lastLeftFocusTarget,
        focusedChannelIndex,
        lastGridRowIndex,
        lastGridColIndex,
        windowPageOffset,
        guideAnchorMs, guideMode, eventFilter, browseQuality, browseCountry, browseSort,
    ) {
        TvScreenCache.put(
            IPTV_SCREEN_CACHE_KEY,
            TvIptvScreenCacheState(
                focusedChannelId = focusedChannelId,
                selectedChannelId = selectedChannelId,
                focusedZone = focusedZone.name,
                leftFocusTarget = lastLeftFocusTarget.name,
                focusedChannelIndex = focusedChannelIndex,
                lastGridRowIndex = lastGridRowIndex,
                lastGridColIndex = lastGridColIndex,
                windowPageOffset = windowPageOffset,
                guideAnchorMs = guideAnchorMs,
                guideMode = guideMode.name,
                eventFilter = eventFilter.name,
                quality = browseQuality.name,
                country = browseCountry,
                sort = browseSort.name,
            ),
        )
    }
    DisposableEffect(isActive) {
        onDispose {
            if (isActive) {
                TvIptvRailState.hideRail.value = false
                TvIptvRailState.guideDate.value = null
            }
        }
    }

    LaunchedEffect(state.playlists) {
        if (state.playlists.isNotEmpty() && state.selectedPlaylistId == null) {
            viewModel.selectPlaylist(state.playlists.first().id)
        }
    }

    if (!state.isLoading && !state.isLoadingChannels && state.playlists.isEmpty()) {
        val syncFailure = LocalContext.current.getString(R.string.error_channel_load_failed)
        val primaryActionRequester = remember(isSignedIn) { FocusRequester() }
        // Publish the requester on every composition so the root never retains
        // the detached normal-sidebar requester while this empty state is shown.
        onFirstContentRequester(primaryActionRequester)
        LaunchedEffect(primaryActionRequester, isActive, isSubRouteActive, shouldAutoFocus, autoFocusRequestNonce) {
            if (isActive && !isSubRouteActive && shouldAutoFocus) {
                withFrameNanos { }
                runCatching { primaryActionRequester.requestFocus() }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 60.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.tv_iptv_no_playlists_title),
                style = MaterialTheme.typography.headlineMedium,
                color = Snow,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(
                    if (isSignedIn) {
                        R.string.tv_iptv_no_playlists_subtitle
                    } else {
                        R.string.tv_guest_playlist_hint
                    },
                ),
                style = MaterialTheme.typography.bodyLarge,
                color = Silver,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                TvEmptyChannelsAction(
                    label = stringResource(R.string.tv_settings_add_playlist_action),
                    focusRequester = primaryActionRequester,
                    onFocused = { onContentFocused(primaryActionRequester) },
                    onClick = onAddPlaylist,
                )
                val restore = remember { FocusRequester() }
                TvEmptyChannelsAction(
                    label = stringResource(
                        when {
                            !isSignedIn -> R.string.tv_iptv_sign_in_action
                            state.isSyncingSavedPlaylists -> R.string.integrations_syncing
                            else -> R.string.tv_iptv_sync_sources
                        },
                    ),
                    focusRequester = restore,
                    onFocused = { onContentFocused(restore) },
                    onClick = {
                        if (isSignedIn) {
                            viewModel.syncSavedPlaylists {
                                TvNotificationQueue.post(syncFailure, NotificationType.ERROR)
                            }
                        } else {
                            onOpenAccountSettings()
                        }
                    },
                )
                if (isSignedIn) {
                    TvEmptyChannelsAction(
                        label = stringResource(R.string.tv_iptv_manage_sources),
                        onClick = onOpenEpgSettings,
                    )
                }
            }
        }
        return
    }

    if (state.countrySetupPending && !state.isLoadingChannels && state.categories.isEmpty()) {
        val chooseRequester = remember { FocusRequester() }
        onFirstContentRequester(chooseRequester)
        LaunchedEffect(chooseRequester, isActive, isSubRouteActive, shouldAutoFocus, autoFocusRequestNonce) {
            if (isActive && !isSubRouteActive && shouldAutoFocus) {
                withFrameNanos { }
                runCatching { chooseRequester.requestFocus() }
            }
        }
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 60.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.playlist_countries_pending),
                style = MaterialTheme.typography.headlineMedium,
                color = Snow,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(24.dp))
            TvEmptyChannelsAction(
                label = stringResource(R.string.playlist_countries_setting),
                focusRequester = chooseRequester,
                onFocused = { onContentFocused(chooseRequester) },
                onClick = viewModel::openCountrySetup,
            )
        }
        return
    }

    val hasRenderableCatalog = state.channels.isNotEmpty() ||
        state.categories.isNotEmpty() ||
        state.favorites.isNotEmpty() ||
        state.recentlyViewedChannels.isNotEmpty()

    if ((state.isLoading || state.isLoadingChannels) && !hasRenderableCatalog) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(color = Amber)
        }
        return
    }

    val allChannelsLabel = stringResource(R.string.tv_iptv_all_channels)
    val favoritesLabel = stringResource(R.string.tv_iptv_favorites)
    val recentlyViewedLabel = stringResource(R.string.tv_iptv_recently_viewed)

    var iptvSearchQuery by rememberSaveable { mutableStateOf("") }
    // Keep result updates and their focus restoration out of the keyboard session.
    var iptvSearchDraft by remember { mutableStateOf(iptvSearchQuery) }
    val requestedSearch = iptvSearchQuery.trim()
    val searchPlaylistId = state.selectedPlaylistId
    val repositoryMatches by compositionKey(searchPlaylistId, requestedSearch) {
        produceState(emptyList<Channel>()) {
            if (searchPlaylistId == null || requestedSearch.length < 2) return@produceState

            delay(300L)
            try {
                value = viewModel.searchLiveChannels(searchPlaylistId, requestedSearch)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                // Cached categories and guide matches are still available.
            }
        }
    }

    val baseDisplayCategories = remember(
        state.categories,
        state.favorites,
        state.recentlyViewedChannels,
        state.selectedCountries,
        state.selectedPlaylistId,
        state.xxxEnabled,
        browseCountry, browseQuality, eventFilter,
        allChannelsLabel,
        favoritesLabel,
        recentlyViewedLabel,
    ) {
        val actualCategories = state.categories
            .filter { it.channels.isNotEmpty() || it.channelCount > 0 }
            .filterNot { it.name.startsWith("VOD:", ignoreCase = true) || it.name.equals("VOD", ignoreCase = true) }
            .filter { state.xxxEnabled || !CategoryNameCleaner.isAdultCategory(it.name) }
            .filter { browseCountry == null || CategoryNameCleaner.categoryCountryCode(it)?.let(::tvNormalizeCountry) == browseCountry }
            .sortedWith(compareBy<ChannelCategory>({ (it.countryCode ?: "ZZZ").uppercase() }, { it.name.lowercase() }))

        fun personalChannels(channels: List<Channel>) = tvBrowseChannels(
            channels.filter {
                (it.playlistId.isBlank() || it.playlistId == state.selectedPlaylistId) &&
                    (state.xxxEnabled || !CategoryNameCleaner.isAdultChannel(it)) &&
                    channelMatchesCountryFilter(it, state.selectedCountries)
            }.map { EnrichedChannel(it) },
            eventFilter = eventFilter, quality = browseQuality, country = browseCountry, preserveOrder = true,
        )
        val filteredFavorites = personalChannels(state.favorites)
        val filteredRecentlyViewed = personalChannels(state.recentlyViewedChannels)

        buildList {
            add(ChannelCategory(name = favoritesLabel, channelCount = filteredFavorites.size,
                channels = filteredFavorites, countryCode = "\u2764"))
            add(ChannelCategory(name = recentlyViewedLabel, channelCount = filteredRecentlyViewed.size,
                channels = filteredRecentlyViewed, countryCode = "\u23F2"))
            val totalChannelCount = actualCategories.sumOf { if (it.channels.isNotEmpty()) it.channels.size else it.channelCount }
            if (totalChannelCount > 0) {
                add(
                    ChannelCategory(
                        name = allChannelsLabel,
                        channelCount = totalChannelCount,
                        channels = emptyList(), // loaded on demand when selected
                    ),
                )
            }
            addAll(actualCategories)
        }
    }

    // Provider playlists can contain tens of thousands of channels. Building
    // the cross-category/EPG projection on the Compose thread made each remote
    // keystroke concatenate, hash, deduplicate and scan the complete catalog
    // before a frame could be drawn. Keep cached categories immediate and do
    // the cancellable projection away from the UI thread.
    val searchedDisplayCategories by produceState(
        initialValue = baseDisplayCategories,
        requestedSearch,
        baseDisplayCategories,
        repositoryMatches,
        state.playlists,
        state.selectedPlaylistId,
        state.channels,
        state.guideChannels,
        state.categories,
        state.guideProgrammes,
        loadedShelvesByCategory,
    ) {
        if (requestedSearch.isBlank()) {
            value = baseDisplayCategories
            return@produceState
        }

        delay(120L)
        value = withContext(Dispatchers.Default) {
            val search = unifiedIptvSearch(
                query = requestedSearch,
                selectedPlaylistId = state.selectedPlaylistId,
                playlists = state.playlists,
                channels = state.channels +
                    state.guideChannels +
                    state.categories.flatMap { it.channels } +
                    loadedShelvesByCategory.values.flatMap { it.channels },
                repositoryMatches = repositoryMatches,
                programmesByChannelKey = state.guideProgrammes,
            )
            if (search.query.isBlank()) {
                baseDisplayCategories
            } else if (search.playlistNameMatches) {
                baseDisplayCategories
            } else {
                val matchingIds = search.channels.mapTo(mutableSetOf()) { stableChannelId(it.channel) }
                val matchedCategories = baseDisplayCategories.mapNotNull { category ->
                    val groupMatches = category.name.contains(search.query, ignoreCase = true)
                    val matchingChannels = category.channels.filter {
                        stableChannelId(it.channel) in matchingIds
                    }
                    when {
                        groupMatches -> category
                        matchingChannels.isNotEmpty() -> category.copy(
                            channelCount = matchingChannels.size,
                            channels = matchingChannels,
                        )
                        else -> null
                    }
                }
                val representedIds = matchedCategories
                    .flatMap { it.channels }
                    .mapTo(mutableSetOf()) { stableChannelId(it.channel) }
                val unmatched = search.channels.filter {
                    stableChannelId(it.channel) !in representedIds
                }
                if (unmatched.isEmpty()) {
                    matchedCategories
                } else {
                    listOf(
                        ChannelCategory(
                            name = "Search results",
                            channelCount = unmatched.size,
                            channels = unmatched,
                        ),
                    ) + matchedCategories
                }
            }
        }
    }

    // The unfiltered catalog is already cheap and ready. Read it directly so a
    // one-frame-old search projection cannot briefly select an empty pinned row.
    val displayCategories = if (iptvSearchQuery.isBlank()) baseDisplayCategories else searchedDisplayCategories

    LaunchedEffect(hasRenderableCatalog, state.isLoading, state.isLoadingChannels, state.selectedPlaylistId) {
        if (hasRenderableCatalog) {
            android.util.Log.d(
                IPTV_STARTUP_LOG_TAG,
                "Rendered local-first IPTV catalog playlist=${state.selectedPlaylistId.orEmpty()} " +
                    "channels=${state.channels.size} categories=${displayCategories.size} " +
                    "favorites=${state.favorites.size} recents=${state.recentlyViewedChannels.size} " +
                    "loading=${state.isLoading} loadingChannels=${state.isLoadingChannels}",
            )
        }
    }

    val maxCategoryIndex = (displayCategories.lastIndex).coerceAtLeast(0)

    LaunchedEffect(displayCategories, hasRenderableCatalog) {
        // Pinned personal groups exist before the first catalog arrives. They
        // must not replace the saved group while that initial load is pending.
        if (!hasRenderableCatalog) return@LaunchedEffect
        if (displayCategories.isEmpty()) {
            focusedChannelId = null
            selectedChannelId = null
            focusedChannelIndex = 0
            return@LaunchedEffect
        }
        focusedChannelIndex = focusedChannelIndex.coerceIn(0, maxCategoryIndex)
        val focusedCurrent = focusedChannelId
        val persistedGroupName = state.selectedGroup
            ?.let { persisted -> displayCategories.firstOrNull { it.name.equals(persisted, ignoreCase = true) }?.name }
        if (focusedCurrent == null || displayCategories.none { it.name == focusedCurrent }) {
            focusedChannelId = persistedGroupName ?: displayCategories.firstOrNull {
                it.channelCount > 0 && it.name != allChannelsLabel
            }?.name ?: displayCategories[focusedChannelIndex].name
        }
        val current = selectedChannelId
        if (current == null || displayCategories.none { it.name == current }) {
            selectedChannelId = persistedGroupName ?: focusedChannelId
        }
        focusedChannelId?.let { restoredGroup ->
            val restoredIndex = displayCategories.indexOfFirst { it.name == restoredGroup }
            if (restoredIndex >= 0) {
                focusedChannelIndex = restoredIndex
                android.util.Log.d(
                    IPTV_STARTUP_LOG_TAG,
                    "Restored persisted TV group selection group=$restoredGroup index=$restoredIndex",
                )
            }
        }
    }

    val focusedGroupIndex = remember(displayCategories, focusedChannelId, focusedChannelIndex, state.selectedGroup) {
        if (displayCategories.isEmpty()) {
            -1
        } else {
            displayCategories.indexOfFirst { it.name == (focusedChannelId ?: state.selectedGroup) }.takeIf { it >= 0 }
                ?: focusedChannelIndex.coerceIn(0, maxCategoryIndex)
        }
    }

    val selectedGroupIndex = remember(displayCategories, selectedChannelId, focusedGroupIndex) {
        if (displayCategories.isEmpty()) {
            -1
        } else {
            displayCategories.indexOfFirst { it.name == selectedChannelId }.takeIf { it >= 0 }
                ?: focusedGroupIndex.coerceIn(0, maxCategoryIndex)
        }
    }

    val focusedCategory = displayCategories.getOrNull(focusedGroupIndex)
    val categoryRequesterKeys = remember(displayCategories) {
        displayCategories.mapIndexed { index, category -> "$index:${category.name}" }
    }
    val categoryFocusRequesters = remember(categoryRequesterKeys) {
        categoryRequesterKeys.map { FocusRequester() }
    }

    fun categoryRequesterAt(index: Int): FocusRequester {
        return categoryFocusRequesters.getOrNull(index) ?: sidebarFocusRequester
    }

    fun focusedCategoryRequester(): FocusRequester {
        val targetIndex = displayCategories.indexOfFirst { it.name == (focusedChannelId ?: state.selectedGroup) }.takeIf { it >= 0 }
            ?: focusedChannelIndex.coerceIn(0, maxCategoryIndex)
        return categoryRequesterAt(targetIndex)
    }

    fun leftEntryRequester(): FocusRequester = when {
        displayCategories.isEmpty() || lastLeftFocusTarget == LeftFocusTarget.SEARCH -> searchFocusRequester
        lastLeftFocusTarget == LeftFocusTarget.OPTIONS -> optionsFocusRequester
        lastLeftFocusTarget == LeftFocusTarget.MANAGE -> manageFocusRequester
        else -> focusedCategoryRequester()
    }

    SideEffect { onFirstContentRequester(leftEntryRequester()) }

    LaunchedEffect(state.selectedPlaylistId, liveRevision) {
        if (!state.selectedPlaylistId.isNullOrBlank()) {
            viewModel.hydrateCachedEpgOnly()
        }
    }

    LaunchedEffect(displayCategories, focusedGroupIndex, lastLeftFocusTarget) {
        if (displayCategories.isEmpty()) {
            lastLeftFocusTarget = LeftFocusTarget.SEARCH
            if (isActive && !isRailFocused && !iptvSearchEditing) {
                delay(32)
                if (!iptvSearchEditing) {
                    runCatching { searchFocusRequester.requestFocus() }
                }
            }
        }
    }

    // ScreenPart: see its comment. The contents are not indented, to keep the history readable.
    ScreenPart {
    val activePlaylistId = state.selectedPlaylistId.orEmpty()
    val eligibleGroups = remember(state.categories, state.xxxEnabled, state.hiddenCategories, state.selectedCountries) {
        state.categories.filter { (state.xxxEnabled || !CategoryNameCleaner.isAdultCategory(it.name)) &&
            !it.name.startsWith("VOD:", true) && !it.name.equals("VOD", true) }.map { it.name }
    }
    // All is scoped to the current account's visible groups and never enters
    // the in-player shelf cache. A previous group may be shown, but never played,
    // while a new selection resolves.
    var allShelf by remember(liveShelfSessionCacheKey, eligibleGroups) { mutableStateOf<LiveShelfLoad?>(null) }
    val shelf = focusedCategory?.let { if (it.name == allChannelsLabel) allShelf else loadedShelvesByCategory[it.name] }
    val rawChannelsInGroup = focusedCategory?.channels.orEmpty().ifEmpty { shelf?.channels.orEmpty() }
    val needsRead = focusedCategory != null && focusedCategory.channelCount > 0 &&
        focusedCategory.channels.isEmpty() && shelf == null
    val readFailed = needsRead && failedGroup == focusedCategory?.name
    LaunchedEffect(isActive, liveShelfSessionCacheKey, focusedCategory?.name, needsRead, eligibleGroups, retry) {
        if (!isActive || !needsRead || focusedCategory == null || activePlaylistId.isBlank()) return@LaunchedEffect
        val name = focusedCategory.name
        failedGroup = null
        // Coalesce remote repeats. Leave the group rail interactive throughout.
        delay(120)
        try {
            val result = withContext(Dispatchers.IO) {
                val restored = if (name == allChannelsLabel) {
                    LiveShelfLoad(viewModel.getAllLiveChannelsForBrowse(activePlaylistId, eligibleGroups), emptyMap())
                } else {
                    val user = localSettingsRepo.getString(AuthClient.KEY_AUTH_USER_ID)
                    user?.let { readLiveBootstrapShelf(localSettingsRepo, it, activePlaylistId, name) }
                        ?.takeIf { it.channels.isNotEmpty() } ?: LiveShelfLoad(
                        viewModel.getChannelsForCategoryDirect(activePlaylistId, name, includeAdult = true), emptyMap())
                }
                ensureActive()
                restored.filterAdult(state.xxxEnabled)
            }
            ensureActive()
            if (name == allChannelsLabel) allShelf = result
            else {
                loadedShelvesByCategory = loadedShelvesByCategory + (name to result)
                TvScreenCache.put(liveShelfSessionCacheKey, loadedShelvesByCategory)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            failedGroup = name
            pendingGridEntryName = null
        }
    }

    val projectionScope = remember(liveShelfSessionCacheKey, state.hiddenCategories, state.hiddenChannels,
        state.selectedCountries, browseCountry, browseQuality, eventFilter, browseSort, requestedSearch, eligibleGroups) { Any() }
    val browseProjectionKey = focusedCategory?.name.orEmpty()
    val browseProjection by compositionKey(projectionScope) {
        produceState<LiveChannelPage?>(null, browseProjectionKey, rawChannelsInGroup, needsRead) {
            if (needsRead) return@produceState
            val rows = withContext(Dispatchers.Default) {
                val categoryCountry = focusedCategory?.let(CategoryNameCleaner::categoryCountryCode)
                val hiddenGroups = state.hiddenCategories.map(String::lowercase).toSet()
                val visible = mutableMapOf<Pair<String?, String?>, Boolean>()
                val allowed = rawChannelsInGroup.filter { (channel) ->
                    ensureActive()
                    (state.xxxEnabled || !CategoryNameCleaner.isAdultChannel(channel)) &&
                        (state.hiddenChannels.isEmpty() || channelIdentityCandidates(channel).none(state.hiddenChannels::contains)) &&
                        visible.getOrPut(channel.groupTitle to channel.tvgCountry) {
                            channelMatchesCountryFilter(channel, state.selectedCountries, categoryCountry) &&
                                (hiddenGroups.isEmpty() || CategoryNameCleaner.clean(channel.groupTitle ?: "Ungrouped").name.lowercase() !in hiddenGroups) &&
                                (browseCountry == null || tvChannelMatchesCountry(channel, browseCountry!!, categoryCountry))
                        }
                }
                tvBrowseChannels(allowed, eventFilter, browseQuality, sort = browseSort,
                    preserveOrder = browseProjectionKey in listOf(favoritesLabel, recentlyViewedLabel))
            }
            value = LiveChannelPage(browseProjectionKey, rawChannelsInGroup, rows)
        }
    }
    val isBrowseProjectionReady = !needsRead && browseProjection?.let {
        it.name == browseProjectionKey && it.source == rawChannelsInGroup
    } == true
    val loadingGroup = !isBrowseProjectionReady && !readFailed
    val channelsInGroup = if (isBrowseProjectionReady) browseProjection?.rows.orEmpty() else emptyList()
    val visibleRows = if (loadingGroup) browseProjection?.rows.orEmpty() else channelsInGroup
    // Recompute the anchor at the start of each minute.
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L - System.currentTimeMillis() % 60_000L)
            nowMs = System.currentTimeMillis()
        }
    }
    val currentWindowAnchorMs = remember(nowMs) { alignedHalfHour(nowMs) }
    val windowAnchorMs = guideAnchorMs ?: currentWindowAnchorMs
    val shelfProgrammes = shelf?.programmes.orEmpty()
    val listingBatch = if (channelsInGroup.size <= 120) 0 else lastGridRowIndex / IPTV_GUIDE_BATCH
    val guideProjection by compositionKey(activePlaylistId) {
        val cachedProgrammes = state.guideProgrammes
        val directProgrammes = visibleDirectProgrammes
        produceState<IptvGuideProjection?>(null, channelsInGroup, cachedProgrammes, shelfProgrammes, directProgrammes, listingBatch) {
            value = withContext(Dispatchers.Default) {
                val programmes = mergeEpgProgrammeMaps(
                    primary = mergeEpgProgrammeMaps(cachedProgrammes, shelfProgrammes),
                    secondary = directProgrammes,
                )
                var first = Long.MAX_VALUE
                var last = Long.MIN_VALUE
                // Only small groups report full coverage. Follow the same window as the
                // database for larger groups instead of normalizing the whole playlist per scroll.
                val range = listingRange(channelsInGroup.size, listingBatch)
                val coverage = if (programmes.isEmpty()) 0 else channelsInGroup.subList(range.first, range.last + 1).count { enriched ->
                    ensureActive()
                    val channel = enriched.channel
                    val schedule = epgChannelLookupKeys(channel.playlistId.ifBlank { activePlaylistId }, channel)
                        .firstNotNullOfOrNull { key -> programmes[key]?.takeIf { it.isNotEmpty() } }.orEmpty()
                    for (entry in schedule) {
                        if (entry.endTime <= entry.startTime) continue
                        first = minOf(first, entry.startTime)
                        last = maxOf(last, entry.endTime)
                    }
                    schedule.isNotEmpty()
                }
                IptvGuideProjection(channelsInGroup, programmes, coverage,
                    first.takeIf { it < last }, last.takeIf { it > first })
            }
        }
    }
    val effectiveProgrammes = guideProjection?.programmes.orEmpty()
    val currentGuideProjection = guideProjection?.takeIf { it.channels === channelsInGroup }
    val bounds = tvGuideBounds(currentWindowAnchorMs, currentGuideProjection?.earliest, currentGuideProjection?.latest)
    val windowStartMs = (windowAnchorMs + windowPageOffset * PAGE_DURATION_MS).coerceIn(bounds)
    val windowEndMs = windowStartMs + PAGE_DURATION_MS
    val guideCoverageCount = currentGuideProjection?.coverageCount ?: 0
    val isGuideLoading = state.epgState is EpgState.Loading ||
        (state.epgState != EpgState.NotConfigured && currentGuideProjection == null)
    val sparse = channelsInGroup.isNotEmpty() && !isGuideLoading && guideCoverageCount * 5 < channelsInGroup.size &&
        channelsInGroup.size <= 120 && guideMode == TvChannelGuideMode.AUTO && !showCategoryPanel
    val showGuide = !showCategoryPanel && channelsInGroup.isNotEmpty() &&
        (guideMode == TvChannelGuideMode.GUIDE || (guideMode == TvChannelGuideMode.AUTO && !sparse &&
            guideCoverageCount > 0 && channelsInGroup.size <= 120))
    val showSidebar = !showGuide && !sparse
    val modalOpen = showBrowseOptions || showGuideDayPicker || guideProgrammeActionTarget != null || openSearchEditor
    SideEffect {
        if (isActive) {
            TvIptvRailState.guideDate.value = if (showGuide && !isSubRouteActive)
                iptvHeaderDateFormat.format(Date(windowStartMs)) else null
            TvIptvRailState.hideRail.value = false
        }
    }
    val favoriteIds = remember(state.favorites) { state.favorites.mapTo(mutableSetOf()) { stableChannelId(it) } }
    val availableBrowseCountries = remember(state.availableCountries, state.categories) {
        (state.availableCountries + state.categories.mapNotNull(CategoryNameCleaner::categoryCountryCode))
            .filter { it.length in 2..3 && it.all(Char::isLetter) }.map(::tvNormalizeCountry).distinct().sorted()
    }

    LaunchedEffect(isActive, activePlaylistId, channelsInGroup, state.epgState, liveRevision) {
        if (!isActive || activePlaylistId.isBlank() || channelsInGroup.isEmpty()) return@LaunchedEffect
        if (state.epgState is EpgState.NotConfigured) return@LaunchedEffect
        // Populate rows before reading schedules. Large playlists use a moving,
        // bounded window. Do not query thousands of stations to render seven.
        snapshotFlow { if (channelsInGroup.size <= 120) 0 else lastGridRowIndex / IPTV_GUIDE_BATCH }.collectLatest { batch ->
            val range = listingRange(channelsInGroup.size, batch)
            val start = range.first
            val end = range.last + 1
            val slice = channelsInGroup.subList(start, end)
            val first = lastGridRowIndex.coerceIn(start, end - 1)
            val nearby = channelsInGroup.subList((first - 6).coerceAtLeast(start), (first + 12).coerceAtMost(end))
            val initial = viewModel.getProgrammesForChannelsDirect(activePlaylistId, nearby)
            ensureActive()
            visibleDirectProgrammes = initial
            if (slice.size > nearby.size) {
                val remaining = withContext(Dispatchers.Default) { slice - nearby.toSet() }
                val all = initial + viewModel.getProgrammesForChannelsDirect(activePlaylistId, remaining)
                ensureActive()
                visibleDirectProgrammes = all
            }
        }
    }

    fun focusOffscreenGroup(targetIndex: Int, direction: Int) {
        if (groupFocusMovePending || targetIndex !in displayCategories.indices) return
        groupFocusMovePending = true
        scope.launch {
            try {
                val layout = sidebarListState.layoutInfo
                val edge = if (direction > 0) layout.visibleItemsInfo.lastOrNull() else layout.visibleItemsInfo.firstOrNull()
                if (edge != null) {
                    val distance = if (direction > 0) edge.offset + edge.size * 2 - layout.viewportEndOffset
                    else edge.offset - edge.size - layout.viewportStartOffset
                    sidebarListState.scrollBy(distance.toFloat())
                }
                delay(48)
                if (sidebarListState.layoutInfo.visibleItemsInfo.none { it.index == targetIndex }) {
                    sidebarListState.scrollToItem(targetIndex)
                    delay(48)
                }
                if (focusedZone == FocusZone.CHANNEL_LIST && !showBrowseOptions && !showGuideDayPicker && guideProgrammeActionTarget == null) {
                    runCatching { categoryRequesterAt(targetIndex).requestFocus() }
                }
            } finally {
                groupFocusMovePending = false
            }
        }
    }

    suspend fun requestListFocus(reason: String, allowRailFocus: Boolean = false) {
        if (!hasRenderableCatalog || iptvSearchEditing) return
        if (showBrowseOptions || showGuideDayPicker || guideProgrammeActionTarget != null) return
        if (isRailFocused && !allowRailFocus) return
        if (displayCategories.isEmpty()) return
        // Allow the persisted group restoration effect to commit before the first
        // request can turn the initial Favorites fallback into a user selection.
        if (focusedChannelId == null) delay(48)
        val itemIndex = (displayCategories.indexOfFirst { it.name == (focusedChannelId ?: state.selectedGroup) }.takeIf { it >= 0 }
            ?: focusedChannelIndex).coerceIn(0, maxCategoryIndex)
        val targetCategory = displayCategories.getOrNull(itemIndex)
        val targetRequester = categoryRequesterAt(itemIndex)
        val lazyItemIndex = itemIndex
        val visibleItemIndexes = sidebarListState.layoutInfo.visibleItemsInfo.map { it.index }
        if (lazyItemIndex !in visibleItemIndexes) {
            runCatching { sidebarListState.scrollToItem(lazyItemIndex) }
        }
        // The animated panel may still be composing or have zero width. Keep the
        // return intent until its real group target accepts focus, rather than
        // treating a non-throwing focus request as a successful handoff.
        repeat(32) {
            if (!currentScreenActive || (currentRailFocused && !allowRailFocus) ||
                showBrowseOptions || showGuideDayPicker || guideProgrammeActionTarget != null ||
                (reason == "focus_list_zone" && !pendingGroupFocusReturn) ||
                (focusedZone != FocusZone.CHANNEL_LIST && !pendingGroupFocusReturn)) return
            withFrameNanos { }
            if (sidebarListState.layoutInfo.visibleItemsInfo.any { it.index == lazyItemIndex }) {
                runCatching { targetRequester.requestFocus() }
                if (targetCategory != null && actualFocusedGroupName == targetCategory.name) {
                    Log.d("TvIptvFocus", "requestListFocus reason=$reason index=$itemIndex success=true")
                    return
                }
            }
        }
        Log.w("TvIptvFocus", "requestListFocus not accepted reason=$reason target=${targetCategory?.name}")
        runCatching {
            if (allowRailFocus) searchFocusRequester.requestFocus() else sidebarFocusRequester.requestFocus()
        }
    }

    suspend fun requestLeftPanelFocus(
        reason: String,
        target: LeftFocusTarget = lastLeftFocusTarget,
        allowRailFocus: Boolean = false,
    ) {
        if (!hasRenderableCatalog) return
        if (showBrowseOptions || showGuideDayPicker || guideProgrammeActionTarget != null) return
        if (isRailFocused && !allowRailFocus) return
        when (target) {
            LeftFocusTarget.SEARCH -> {
                delay(32)
                if (iptvSearchEditing) return
                lastLeftFocusTarget = target
                runCatching { searchFocusRequester.requestFocus() }
                    .onFailure { Log.w("TvIptvFocus", "requestSearchFocus failed reason=$reason: ${it.message}") }
            }
            LeftFocusTarget.MANAGE -> {
                delay(32)
                lastLeftFocusTarget = target
                runCatching { manageFocusRequester.requestFocus() }
                    .onFailure { Log.w("TvIptvFocus", "requestManageFocus failed reason=$reason: ${it.message}") }
            }
            LeftFocusTarget.OPTIONS -> {
                delay(48)
                lastLeftFocusTarget = target
                val result = runCatching { optionsFocusRequester.requestFocus() }
                Log.d("TvIptvFocus", "requestOptionsFocus reason=$reason success=${result.getOrDefault(false)}")
            }
            LeftFocusTarget.CATEGORY -> {
                lastLeftFocusTarget = target
                if (displayCategories.isEmpty()) {
                    lastLeftFocusTarget = LeftFocusTarget.SEARCH
                    delay(32)
                    runCatching { searchFocusRequester.requestFocus() }
                } else {
                    requestListFocus(reason, allowRailFocus)
                }
            }
        }
    }

    LaunchedEffect(leftPanelFocusToken) {
        if (leftPanelFocusToken > 0 && isActive && !modalOpen) {
            requestLeftPanelFocus("explicit_return", pendingLeftFocusTarget ?: lastLeftFocusTarget)
            pendingLeftFocusTarget = null
        }
    }

    LaunchedEffect(isActive, isSubRouteActive, isRailFocused, shouldAutoFocus, autoFocusRequestNonce,
        displayCategories, focusedGroupIndex, hasRenderableCatalog, modalOpen) {
        if (!isActive || isSubRouteActive || !isRailFocused || !shouldAutoFocus || modalOpen || iptvSearchEditing) return@LaunchedEffect
        focusedZone = FocusZone.CHANNEL_LIST
        if (hasRenderableCatalog) {
            requestLeftPanelFocus("rail_entry", allowRailFocus = true)
        } else {
            withFrameNanos { }
            runCatching { searchFocusRequester.requestFocus() }
        }
    }

    LaunchedEffect(focusedZone, lastLeftFocusTarget, shouldAutoFocus, hasRenderableCatalog) {
        if (!isActive || isRailFocused) return@LaunchedEffect
        if (!shouldAutoFocus) return@LaunchedEffect
        if (focusedZone == FocusZone.CHANNEL_LIST && lastLeftFocusTarget == LeftFocusTarget.CATEGORY) {
            requestListFocus("group_mode_visible")
        }
    }

    fun focusListZone() {
        pendingGridEntryName = null
        pendingGroupFocusReturn = true
        actualFocusedGroupName = null
        focusedZone = FocusZone.CHANNEL_LIST
        lastLeftFocusTarget = LeftFocusTarget.CATEGORY
        onContentFocused(focusedCategoryRequester())
        scope.launch {
            try {
                requestListFocus("focus_list_zone")
            } finally {
                pendingGroupFocusReturn = false
            }
        }
    }

    fun focusGridZone() {
        if (displayCategories.isEmpty()) return
        val selectedIndex = (focusedGroupIndex.takeIf { it >= 0 } ?: focusedChannelIndex).coerceIn(0, maxCategoryIndex)
        val targetCategory = displayCategories[selectedIndex]
        focusedChannelId = targetCategory.name
        val selectionChanged = selectedChannelId != targetCategory.name
        selectedChannelId = targetCategory.name
        if (selectionChanged) {
            windowPageOffset = 0
            guideAnchorMs = null
            lastGridRowIndex = 0
            lastGridColIndex = -1
        } else if (targetCategory.channelCount > 0) {
            lastGridRowIndex = lastGridRowIndex.coerceIn(0, targetCategory.channelCount - 1)
        }
        if (targetCategory.channelCount == 0) return
        if (!isBrowseProjectionReady) {
            if (readFailed) retry++
            pendingGridEntryName = targetCategory.name
            return
        }
        if (channelsInGroup.isEmpty()) return
        actualFocusedGroupName = null
        focusedZone = FocusZone.EPG_GRID
        onContentFocused(focusedCategoryRequester())
        gridFocusRequestToken += 1
    }

    fun rememberModalReturnFocus() {
        modalReturnZone = focusedZone
        modalReturnLeftTarget = lastLeftFocusTarget
        modalReturnGuideRequester = lastGuideToolRequester
    }

    fun openBrowseOptions(more: Boolean = false) {
        moreOptions = more
        rememberModalReturnFocus()
        showBrowseOptions = true
    }

    fun searchChannels() {
        if (!modalOpen) rememberModalReturnFocus()
        showBrowseOptions = false
        guideProgrammeActionTarget = null
        pendingGridEntryName = null
        iptvSearchDraft = iptvSearchQuery
        openSearchEditor = true
    }

    fun openProgrammeActions(channel: Channel, programme: EpgProgramme?) {
        rememberModalReturnFocus()
        val resolvedReplayUrl = programme?.let { viewModel.resolveCatchupUrl(channel, it) }
        guideProgrammeActionTarget = GuideProgrammeActionTarget(channel, programme,
            resolvedReplayUrl.takeIf { TvLivePlaybackPolicy.canOfferReplay(programme, resolvedReplayUrl, System.currentTimeMillis()) })
    }

    fun restoreBrowseFocus() {
        focusedZone = modalReturnZone
        if (modalReturnZone == FocusZone.EPG_GRID) {
            if (channelsInGroup.isNotEmpty()) gridFocusRequestToken += 1
            else focusListZone()
        } else if (modalReturnZone == FocusZone.GUIDE_TOOLS) {
            val requester = modalReturnGuideRequester
            scope.launch { delay(60); runCatching { requester.requestFocus() } }
        } else {
            pendingLeftFocusTarget = modalReturnLeftTarget
            leftPanelFocusToken += 1
        }
    }

    fun guideCells(row: Int, start: Long): List<EpgWindowCell> {
        val station = channelsInGroup.getOrNull(row)?.channel ?: return emptyList()
        return buildWindowCells(programmesForEpgChannel(effectiveProgrammes,
            station.playlistId.ifBlank { activePlaylistId }, station), start, start + PAGE_DURATION_MS)
    }

    fun jumpGuide(startMs: Long?) {
        guideAnchorMs = startMs?.coerceIn(bounds)
        windowPageOffset = 0
        lastGridColIndex = -1
        if (focusedZone == FocusZone.EPG_GRID) gridFocusRequestToken += 1
    }

    fun pageGuide(delta: Int, fromGrid: Boolean = false) {
        // Keep one hour of context on remote movement. The toolbar skips a whole window.
        val step = if (fromGrid) PAGE_DURATION_MS / 2 else PAGE_DURATION_MS
        val next = (windowStartMs + delta * step).coerceIn(bounds)
        if (next == windowStartMs) return
        val row = lastGridRowIndex
        val target = if (delta > 0) windowEndMs else windowStartMs - 1
        jumpGuide(next)
        if (fromGrid) lastGridColIndex = guideCells(row, next).indexOfFirst { target in it.startMs until it.endMs }
    }

    LaunchedEffect(channelsInGroup, isBrowseProjectionReady, modalOpen) {
        if (isActive && !isRailFocused && !modalOpen && focusedZone == FocusZone.EPG_GRID &&
            (isBrowseProjectionReady || readFailed) && channelsInGroup.isEmpty()) {
            focusListZone()
        }
    }

    BackHandler(enabled = isActive && !modalOpen) {
        when {
            focusedZone == FocusZone.EPG_GRID -> focusListZone()
            focusedZone == FocusZone.CHANNEL_LIST && !isRailFocused && displayCategories.isNotEmpty() -> {
                pendingGroupFocusReturn = false
                groupsTool.requestFocus()
            }
            else -> { pendingGroupFocusReturn = false; onNavigateUp() }
        }
    }

    LaunchedEffect(pendingGridEntryName, isBrowseProjectionReady, focusedCategory?.name, modalOpen, isActive, isRailFocused) {
        val name = pendingGridEntryName ?: return@LaunchedEffect
        if (!isActive || isRailFocused || modalOpen || name != focusedCategory?.name) {
            pendingGridEntryName = null
        } else if (isBrowseProjectionReady) {
            pendingGridEntryName = null
            if (channelsInGroup.isNotEmpty()) focusGridZone()
        }
    }

    LaunchedEffect(isActive, isRailFocused, state.selectedPlaylistId, displayCategories.size, focusedGroupIndex, focusedZone, shouldAutoFocus, hasRenderableCatalog) {
        val focusKey = "${state.selectedPlaylistId.orEmpty()}:${displayCategories.size}"
        if (
            isActive &&
            !isRailFocused &&
            shouldAutoFocus &&
            hasRenderableCatalog &&
            displayCategories.isNotEmpty() &&
            focusedZone == FocusZone.CHANNEL_LIST &&
            !iptvSearchEditing &&
            requestedListFocusCatalogKey != focusKey
        ) {
            requestedListFocusCatalogKey = focusKey
            delay(90)
            requestLeftPanelFocus("catalog_ready")
        }
    }

    LaunchedEffect(channelsInGroup, focusedChannelId, state.selectedChannel, loadingGroup) {
        if (channelsInGroup.isEmpty()) {
            if (loadingGroup) return@LaunchedEffect
            focusedChannel = null
            focusedProgramme = null
            lastGridRowIndex = 0
            lastGridColIndex = -1
            return@LaunchedEffect
        }
        lastGridRowIndex = lastGridRowIndex.coerceIn(0, channelsInGroup.lastIndex)
        val currentFocused = focusedChannel?.channel?.url
        val stillVisible = channelsInGroup.firstOrNull { it.channel.url == currentFocused }
        val persistedSelectedChannel = state.selectedChannel
        val restoredFocused = persistedSelectedChannel?.let { persisted ->
            channelsInGroup.firstOrNull { tvChannelBrowseKey(it.channel) == tvChannelBrowseKey(persisted) }
                ?: channelsInGroup.firstOrNull { stableChannelId(it.channel) == stableChannelId(persisted) }
        }
        // The selected channel can arrive after the locally cached group. While
        // the user is still in the sidebar, let that saved selection replace the
        // initial first-row preview. Once browsing rows, preserve their focus.
        val nextFocused = if (focusedZone == FocusZone.CHANNEL_LIST && restoredFocused != null) {
            restoredFocused
        } else {
            stillVisible ?: restoredFocused ?: channelsInGroup[lastGridRowIndex]
        }
        lastGridRowIndex = channelsInGroup.indexOf(nextFocused).coerceAtLeast(0)
        restoredFocused?.let { restored ->
            android.util.Log.d(
                IPTV_STARTUP_LOG_TAG,
                "Restored persisted TV channel selection channel=${restored.channel.name} group=${focusedChannelId.orEmpty()} row=$lastGridRowIndex",
            )
        }
        focusedChannel = nextFocused
    }

    LaunchedEffect(windowStartMs, channelsInGroup, guideProjection, lastGridColIndex, lastGridRowIndex, showGuide, nowMs) {
        val row = channelsInGroup.getOrNull(lastGridRowIndex) ?: return@LaunchedEffect
        val schedule = programmesForEpgChannel(effectiveProgrammes, row.channel.playlistId.ifBlank { activePlaylistId }, row.channel)
        val current = schedule.firstOrNull { nowMs in it.startTime until it.endTime }
        focusedChannel = row.copy(currentProgramme = current, nextProgramme = schedule.firstOrNull { it.startTime > nowMs })
        if (showGuide) {
            val cells = buildWindowCells(schedule, windowStartMs, windowEndMs)
            lastGridColIndex = if (lastGridColIndex < 0 || (focusedProgramme == null && current != null &&
                nowMs in windowStartMs until windowEndMs && cells.getOrNull(lastGridColIndex)?.programme != null)) cells.indexOfFirst { nowMs in it.startMs until it.endMs }.coerceAtLeast(0)
                else lastGridColIndex.coerceAtMost(cells.lastIndex)
            focusedProgramme = cells[lastGridColIndex].programme
        } else focusedProgramme = current
    }

    LaunchedEffect(isActive) {
        if (!isActive) {
            wasActive = isActive
            return@LaunchedEffect
        }

        if (!wasActive && !isRailFocused && shouldAutoFocus && playbackReturnChannel == null) {
            delay(60)
            if (focusedZone == FocusZone.EPG_GRID && channelsInGroup.isNotEmpty()) {
                gridFocusRequestToken += 1
            } else if (focusedZone == FocusZone.CHANNEL_LIST) {
                focusedZone = FocusZone.CHANNEL_LIST
                requestLeftPanelFocus("screen_active")
            }
        }
        wasActive = true
    }

    // Let navigation restore its focus first, then scroll to the tuned channel.
    val playbackReturnGroup by rememberUpdatedState(focusedCategory?.name)
    val playbackReturnRows by rememberUpdatedState(
        channelsInGroup.takeIf { isBrowseProjectionReady },
    )
    var wasSubRouteActive by remember { mutableStateOf(isSubRouteActive) }
    LaunchedEffect(isSubRouteActive, isActive, playbackReturnChannel) {
        val returning = wasSubRouteActive && !isSubRouteActive
        wasSubRouteActive = isSubRouteActive
        if (!isActive || isSubRouteActive || (!returning && playbackReturnChannel == null)) return@LaunchedEffect
        delay(120)

        if (playbackReturnChannel != null) {
            val watched = playbackReturnChannel
            val target = focusedCategory?.takeIf { tvPlaybackReturnRow(rawChannelsInGroup, watched) >= 0 }
                ?: displayCategories.firstOrNull {
                    it.channelCount > 0 && categoryMatchesGroup(it, watched.groupTitle.orEmpty()) &&
                        (it.channels.isEmpty() || tvPlaybackReturnRow(it.channels, watched) >= 0)
                }
                ?: displayCategories.firstOrNull { tvPlaybackReturnRow(it.channels, watched) >= 0 }
            if (target != null) {
                if (focusedChannelId != target.name) {
                    focusedChannelId = target.name
                    focusedChannelIndex = displayCategories.indexOf(target)
                    selectedChannelId = target.name
                    windowPageOffset = 0
                    guideAnchorMs = null
                }
                val rows = withTimeoutOrNull(1_500L) {
                    snapshotFlow { playbackReturnRows.takeIf { playbackReturnGroup == target.name } }
                        .filterNotNull().first()
                }
                val row = tvPlaybackReturnRow(rows.orEmpty(), watched)
                if (row >= 0) {
                    focusedChannel = rows?.get(row)
                    focusedProgramme = null
                    lastGridRowIndex = row
                    lastGridColIndex = -1
                    pendingGroupFocusReturn = false
                    actualFocusedGroupName = null
                    focusedZone = FocusZone.EPG_GRID
                    gridFocusRequestToken += 1
                    onPlaybackReturnHandled()
                    return@LaunchedEffect
                }
            }
            onPlaybackReturnHandled()
        }

        if (focusedZone == FocusZone.EPG_GRID && playbackReturnRows.orEmpty().isNotEmpty()) {
            gridFocusRequestToken += 1
        } else {
            requestLeftPanelFocus("sub_route_return")
        }
    }

    // When the PersistentPlaybackBar is dismissed via Stop, it clears the session
    // but TvRoot's generic focus restore is suppressed while a sub-route is active.
    // Watch the session directly so we can reclaim focus ourselves.
    val activePlaybackSession = ActivePlaybackState.session
    var prevSessionNonNull by remember { mutableStateOf(activePlaybackSession != null) }
    LaunchedEffect(activePlaybackSession) {
        val hasSession = activePlaybackSession != null
        if (prevSessionNonNull && !hasSession && isActive && !isRailFocused) {
            delay(80)
            Log.d("TvIptv", "Playback session stopped: restoring focus to zone=$focusedZone")
            if (focusedZone == FocusZone.EPG_GRID && channelsInGroup.isNotEmpty()) {
                gridFocusRequestToken += 1
            } else {
                requestLeftPanelFocus("session_stopped")
            }
        }
        prevSessionNonNull = hasSession
    }

    val category = focusedCategory
    val groupName = category?.let(::liveGroupLabel).orEmpty()
    val countryName = category?.let { CategoryNameCleaner.categoryCountryCode(it) }?.let { resolveCountryName(it) }
    val groupLabel = if (showGuide) listOfNotNull(countryName, groupName).joinToString(" · ")
        else countryName ?: localizedUiText("Channel groups")
    val hasFilters = browseCountry != null || browseQuality != ChannelsFilterType.ALL ||
        eventFilter != TvChannelEventFilter.ACTIVE || browseSort != TvChannelBrowseSort.RECOMMENDED
    val header = (showGuide || sparse) && focusedChannel != null
    val targetIsDetails = tvProgrammeNeedsDetails(focusedProgramme, nowMs) ||
        focusedChannel?.channel?.let { tvChannelPresentation(it).status == TvChannelEventStatus.FINISHED } == true
    val guideStatus = when {
        loadingGroup || readFailed || category == null -> ""
        state.epgState == EpgState.Loading -> localizedUiText(state.epgRefreshProgress?.userMessage() ?: "Updating programme guide…")
        state.epgState is EpgState.Error -> localizedUiText("Guide unavailable. Retry in More.")
        showGuide && state.epgState == EpgState.NotConfigured -> localizedUiText("Programme guide not configured")
        (showGuide || sparse) && channelsInGroup.size <= 120 ->
            localizedUiText("$guideCoverageCount of " + channelsInGroup.size + " channels have listings")
        else -> localizedUiText("$groupName  ·  " + channelsInGroup.size + " of " + category.channelCount + " shown")
    }

    // ScreenPart: see its comment. The contents are not indented, to keep the history readable.
    ScreenPart {
    Box(Modifier.fillMaxSize()
        .then(if (drawBackground) Modifier.background(tvIptvBackgroundBrush) else Modifier)
        .testTag("channels-browser")
        .onGloballyPositioned { screenCenterY = it.boundsInRoot().center.y }) {
        // The narrowest existing gutter is the 26dp group panel. The measured
        // dock already includes the lower safe area when playback is active.
        val safe = com.torve.android.tv.tvSafeArea()
        val extra = (safe.horizontal - 26.dp).coerceAtLeast(0.dp)
        Column(Modifier.fillMaxSize().padding(start = extra, end = extra,
            bottom = safe.vertical)) {
            if (header) TvEpgPreviewPanel(
                focusedChannel, focusedProgramme, isActive && !isSubRouteActive, state.epgState,
                groupName, channelsInGroup.size, nowMs,
                preview = showGuide && previewPreferencesLoaded && previews && previewAllowed &&
                    !modalOpen && focusedZone == FocusZone.EPG_GRID && !isRailFocused &&
                    focusedChannel?.channel?.url == channelsInGroup.getOrNull(lastGridRowIndex)?.channel?.url,
                muted = muted, tuner = tuner,
            )
            LiveToolbar(
                guide = showGuide, groups = groupLabel, query = requestedSearch, filters = hasFilters,
                enabled = isActive && !modalOpen, group = groupsTool,
                channels = guideToolbarFocusRequester, schedule = scheduleTool, date = guideDayFocusRequester,
                search = searchFocusRequester, options = optionsFocusRequester, more = manageFocusRequester,
                onFocused = { requester ->
                    if (!modalOpen && !pendingGroupFocusReturn) {
                        pendingGridEntryName = null
                        if (focusedZone != FocusZone.GUIDE_TOOLS) toolbarFromGroups = focusedZone == FocusZone.CHANNEL_LIST
                        focusedZone = FocusZone.GUIDE_TOOLS
                        lastGuideToolRequester = requester
                        onContentFocused(requester)
                    }
                },
                onDown = { if (toolbarFromGroups || lastGuideToolRequester == groupsTool || channelsInGroup.isEmpty()) focusListZone() else focusGridZone() },
                onUp = onNavigateUp, onGroups = ::focusListZone,
                onList = { toolbarFromGroups = false; guideMode = TvChannelGuideMode.LIST; lastGridColIndex = -1 },
                onGuide = { toolbarFromGroups = false; guideMode = TvChannelGuideMode.GUIDE; lastGridColIndex = -1 },
                onNow = { jumpGuide(null) }, onTonight = { jumpGuide(tvGuideTonightStart(System.currentTimeMillis())) },
                onDay = { rememberModalReturnFocus(); showGuideDayPicker = true },
                onSearch = ::searchChannels, onFilters = { openBrowseOptions() }, onMore = { openBrowseOptions(true) },
            )
            Box(Modifier.padding(horizontal = 32.dp).height(1.dp).fillMaxWidth().background(if (header) Color.Transparent else liveRule))
            Row(Modifier.weight(1f).fillMaxWidth().then(if (showSidebar)
                Modifier.padding(start = 26.dp, end = 29.dp, top = 6.dp) else Modifier.padding(horizontal = 32.dp)),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (showSidebar) Column(
                    Modifier.width(IPTV_CATEGORY_PANEL_WIDTH).fillMaxHeight()
                        .background(Color(0xFF171A22), RoundedCornerShape(7.dp)).padding(horizontal = 6.dp)
                        .focusRequester(sidebarFocusRequester)
                        .focusProperties { enter = { leftEntryRequester() } }
                        .focusGroup()
                        .onPreviewKeyEvent { e ->
                            if (!isActive || modalOpen || e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (e.key) {
                                Key.DirectionRight -> { focusGridZone(); true }
                                Key.Menu -> { openBrowseOptions(); true }
                                Key.DirectionLeft -> { groupsTool.requestFocus(); true }
                                else -> false
                            }
                        },
                ) {
                    Box(Modifier.height(34.dp).padding(start = 2.dp), contentAlignment = Alignment.CenterStart) {
                        LiveText(localizedUiText("Groups"), 12, liveGray)
                    }
                    CompositionLocalProvider(LocalBringIntoViewSpec provides groupBringIntoViewSpec) {
                        LazyColumn(state = sidebarListState,
                            modifier = Modifier.fillMaxWidth().weight(1f).clipToBounds().testTag("channels-groups")
                                .onGloballyPositioned { groupViewportTop = it.positionInRoot().y; groupViewportHeight = it.size.height.toFloat() }) {
                            itemsIndexed(displayCategories, key = { index, _ -> categoryRequesterKeys[index] }) { index, item ->
                                if (index > 0 && displayCategories[index - 1].name == allChannelsLabel) {
                                    Box(Modifier.padding(vertical = 5.dp).fillMaxWidth().height(1.dp).background(liveRule))
                                }
                                val requester = categoryRequesterAt(index)
                                IptvCategoryItem(
                                    category = item, isSelected = index == selectedGroupIndex, allChannels = item.name == allChannelsLabel,
                                    modifier = Modifier.focusRequester(requester).focusProperties {
                                        left = FocusRequester.Cancel
                                        up = if (index > 0) categoryRequesterAt(index - 1) else groupsTool
                                        down = if (index < displayCategories.lastIndex) categoryRequesterAt(index + 1) else FocusRequester.Cancel
                                        canFocus = focusedZone == FocusZone.CHANNEL_LIST || pendingGroupFocusReturn
                                    }.onFocusChanged {
                                        if (!it.isFocused && actualFocusedGroupName == item.name) actualFocusedGroupName = null
                                    }.onPreviewKeyEvent { e ->
                                        if (e.type != KeyEventType.KeyDown || focusedZone != FocusZone.CHANNEL_LIST) return@onPreviewKeyEvent false
                                        val direction = when (e.key) { Key.DirectionDown -> 1; Key.DirectionUp -> -1; else -> 0 }
                                        val target = index + direction
                                        if (direction != 0 && target in displayCategories.indices &&
                                            sidebarListState.layoutInfo.visibleItemsInfo.none { it.index == target }) {
                                            focusOffscreenGroup(target, direction)
                                            true
                                        } else false
                                    },
                                    onFocused = {
                                        actualFocusedGroupName = item.name
                                        lastLeftFocusTarget = LeftFocusTarget.CATEGORY
                                        focusedChannelIndex = index
                                        if (focusedChannelId != item.name) {
                                            pendingGridEntryName = null
                                            lastGridRowIndex = 0
                                            lastGridColIndex = -1
                                            guideMode = TvChannelGuideMode.AUTO
                                            windowPageOffset = 0
                                            guideAnchorMs = null
                                        }
                                        focusedChannelId = item.name
                                        selectedChannelId = item.name
                                        focusedZone = FocusZone.CHANNEL_LIST
                                        pendingGroupFocusReturn = false
                                        onContentFocused(requester)
                                    },
                                    onClick = ::focusGridZone,
                                )
                            }
                        }
                    }
                }
                if (showSidebar) Box(Modifier.fillMaxHeight().width(1.dp).background(Color(0xFF404553)))
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    TvEpgGrid(
                        channels = visibleRows, guideProgrammes = effectiveProgrammes, playlistId = activePlaylistId,
                        windowStartMs = windowStartMs, windowEndMs = windowEndMs, now = nowMs,
                        isGuideLoading = isGuideLoading, focusRowIndex = lastGridRowIndex, focusColIndex = lastGridColIndex,
                        focusRequestToken = gridFocusRequestToken,
                        isFocusEnabled = focusedZone == FocusZone.EPG_GRID && isActive && !isSubRouteActive &&
                            !isRailFocused && isBrowseProjectionReady,
                        showGuide = showGuide, sparse = sparse, favoriteIds = favoriteIds, onGridFocusRequester = onContentFocused,
                        onMoveHorizontal = { delta ->
                            if (!showGuide) {
                                if (delta < 0) focusListZone()
                            } else {
                                val cells = guideCells(lastGridRowIndex, windowStartMs)
                                val next = lastGridColIndex + delta
                                when {
                                    next in cells.indices -> lastGridColIndex = next
                                    delta < 0 && windowStartMs == bounds.first -> focusListZone()
                                    else -> pageGuide(delta, fromGrid = true)
                                }
                            }
                        },
                        onMoveVertical = { delta ->
                            if (delta < 0 && lastGridRowIndex == 0) {
                                (if (showGuide) scheduleTool else guideToolbarFocusRequester).requestFocus()
                            } else {
                                val target = (lastGridRowIndex + delta).coerceIn(0, channelsInGroup.lastIndex.coerceAtLeast(0))
                                if (target != lastGridRowIndex) {
                                    if (showGuide) {
                                        val slot = guideCells(lastGridRowIndex, windowStartMs).getOrNull(lastGridColIndex)
                                        val time = if (slot == null || slot.isCurrentAt(nowMs)) nowMs else slot.startMs
                                        lastGridColIndex = guideCells(target, windowStartMs).indexOfFirst { time in it.startMs until it.endMs }
                                    }
                                    lastGridRowIndex = target
                                }
                            }
                        },
                        onChannelPlay = { channel ->
                            tuner.stop()
                            viewModel.recordChannelViewed(channel)
                            onChannelPlay(channel)
                        },
                        onProgrammeActions = ::openProgrammeActions,
                        modifier = Modifier.fillMaxSize(),
                        loadingHeader = if (!loadingGroup) null else ({
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                CircularProgressIndicator(Modifier.size(14.dp), color = liveGold, strokeWidth = 2.dp)
                                LiveText(localizedUiText("Loading $groupName"), 13, bold = true, modifier = Modifier.weight(1f))
                                if (visibleRows.isNotEmpty()) LiveText(localizedUiText("Showing " + browseProjection?.name.orEmpty() + " while you wait"),
                                    11, liveGray, Modifier.weight(1.3f))
                                category?.let { LiveText(localizedUiText(it.channelCount.toString() + " in playlist"), 11, liveGray) }
                            }
                        }),
                    )
                    if (loadingGroup && visibleRows.isNotEmpty()) Box(Modifier.fillMaxSize().padding(top = 39.dp).background(liveBase.copy(alpha = .46f)))
                    if (visibleRows.isEmpty() && !loadingGroup) {
                        Column(Modifier.align(Alignment.Center).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            LiveText(localizedUiText(when {
                                readFailed -> "Could not load this channel group"
                                requestedSearch.isNotBlank() -> "No matching channels"
                                category?.name == favoritesLabel -> "Your favorite channels appear here"
                                category?.name == recentlyViewedLabel -> "Channels you watch appear here"
                                else -> "No channels match these filters"
                            }), 16, bold = true)
                            LiveText(localizedUiText(when {
                                readFailed -> "Press OK to retry"
                                requestedSearch.isNotBlank() -> "Edit or clear your search"
                                category?.name == favoritesLabel -> "Open a channel’s Menu and choose Add to Favorites."
                                else -> "Press Menu to change filters"
                            }), 12, liveGray)
                        }
                    }
                }
            }
            Box(Modifier.padding(horizontal = 32.dp)) {
                LiveFooter(guideStatus, loadingGroup, focusedZone == FocusZone.CHANNEL_LIST, targetIsDetails,
                    inToolbar = focusedZone == FocusZone.GUIDE_TOOLS, returnToGroups = toolbarFromGroups,
                    besidePlaybackBar = activePlaybackSession != null)
            }
        }

        // ScreenPart: see its comment. The contents are not indented, to keep the history readable.
        ScreenPart {
        if (openSearchEditor) {
            fun closeSearch(apply: Boolean) {
                if (apply) iptvSearchQuery = iptvSearchDraft.trim()
                openSearchEditor = false
                if (apply) focusListZone() else restoreBrowseFocus()
            }
            Dialog(onDismissRequest = { closeSearch(false) }) {
                val input = remember { FocusRequester() }
                LaunchedEffect(Unit) { input.requestFocus() }
                com.torve.android.ui.components.TorveSearchField(
                    value = iptvSearchDraft, onValueChange = { iptvSearchDraft = it },
                    placeholder = stringResource(R.string.tv_iptv_search_hint),
                    onSubmit = { closeSearch(true) },
                    onMoveDownFromEdit = { closeSearch(true) },
                    showFocusRing = true, showClearButton = true,
                    modifier = Modifier.width(420.dp).height(50.dp).focusRequester(input),
                )
            }
        }

        heroOverlay?.invoke()

        if (showBrowseOptions) {
            TvChannelBrowseOptions(
                more = moreOptions, previews = previews, muted = muted,
                contextLabel = listOfNotNull(countryName, groupName.takeIf(String::isNotBlank)).joinToString("   /   "),
                onToggleMute = ::toggleMute,
                onTogglePreviews = {
                    previews = !previews
                    val value = previews.toString()
                    scope.launch(Dispatchers.IO) { localSettingsRepo.setString("live_guide_previews", value) }
                },
                quality = browseQuality, country = browseCountry, countries = availableBrowseCountries,
                eventFilter = eventFilter, sort = browseSort, playlists = state.playlists,
                selectedPlaylistId = state.selectedPlaylistId, epgState = state.epgState,
                showAdultChannels = state.xxxEnabled, onShowAdultChannels = viewModel::setXxxEnabled,
                onQuality = { browseQuality = it }, onCountry = { browseCountry = it },
                onEvents = { eventFilter = it }, onSort = { browseSort = it },
                onPlaylist = { id -> focusedChannelId = null; selectedChannelId = null; lastGridRowIndex = 0; viewModel.selectPlaylist(id) },
                onRetryGuide = { viewModel.retryGuideLoad() },
                onManageSources = { showBrowseOptions = false; lastLeftFocusTarget = LeftFocusTarget.MANAGE; onOpenChannelSources() },
                onManageGroups = { showBrowseOptions = false; lastLeftFocusTarget = LeftFocusTarget.MANAGE; onOpenEpgSettings() },
                onDismiss = { showBrowseOptions = false; restoreBrowseFocus() },
            )
        }
        if (showGuideDayPicker) {
            TvChannelGuideDayPicker(nowMs = System.currentTimeMillis(),
                onDay = { start -> jumpGuide(start); showGuideDayPicker = false; restoreBrowseFocus() },
                onDismiss = { showGuideDayPicker = false; restoreBrowseFocus() })
        }

        guideProgrammeActionTarget?.let { target ->
            TvGuideProgrammeActionOverlay(
                channel = target.channel,
                programme = target.programme,
                currentProgramme = focusedChannel?.currentProgramme,
                muted = muted,
                onToggleMute = if (showGuide && previews && previewAllowed) ::toggleMute else null,
                canStartFromBeginning = !target.replayUrl.isNullOrBlank(),
                onWatchLive = {
                    guideProgrammeActionTarget = null
                    viewModel.recordChannelViewed(target.channel)
                    tuner.stop()
                    onChannelPlay(target.channel)
                },
                onStartFromBeginning = {
                    val programme = target.programme
                    val replayUrl = target.replayUrl
                    guideProgrammeActionTarget = null
                    if (programme != null && !replayUrl.isNullOrBlank()) {
                        viewModel.recordChannelViewed(target.channel)
                        onProgrammePlayFromBeginning(target.channel, programme, replayUrl)
                    } else {
                        gridFocusRequestToken += 1
                    }
                },
                // Android TV recording is exposed only when a platform recording
                // service is configured. No such service is bound in this build.
                onRecord = null,
                onSearchChannels = ::searchChannels,
                isFavorite = stableChannelId(target.channel) in favoriteIds,
                onToggleFavorite = { viewModel.toggleFavorite(target.channel) },
                onDismiss = {
                    guideProgrammeActionTarget = null
                    restoreBrowseFocus()
                },
            )
        }
        } // ScreenPart
    }
    } // ScreenPart
    } // ScreenPart
}

internal data class LiveShelfLoad(
    val channels: List<EnrichedChannel>,
    val programmes: Map<String, List<EpgProgramme>>,
)

/** Cache key used by both [TvIptvScreen] and the in-player overlay to share loaded shelves. */
internal fun liveShelvesCacheKey(playlistId: String?, xxxEnabled: Boolean): String =
    "tv_iptv_live_shelves:${playlistId.orEmpty()}:$xxxEnabled:" +
        (EpgWarmupWorker.liveUpdates.value[playlistId] ?: 0L)

internal suspend fun readLiveBootstrapShelf(
    localSettingsRepo: DeviceLocalSettingsRepository,
    userId: String,
    playlistId: String,
    categoryName: String,
): LiveShelfLoad? {
    val cached = localSettingsRepo.getString(liveDisplayShelfBootstrapKey(userId, playlistId, categoryName))
        ?: return null
    return runCatching {
        val changedAt = localSettingsRepo.getString(EpgWarmupWorker.snapshotKey(playlistId))?.toLongOrNull() ?: 0L
        LiveBootstrapJson.decodeFromString<LiveBootstrapShelf>(cached)
            .takeIf { it.storedAtMs >= changedAt }?.toLiveShelfLoad(playlistId)
    }.getOrNull()
}

private fun LiveBootstrapShelf.toLiveShelfLoad(playlistId: String): LiveShelfLoad {
    val channels = entries.map { entry ->
        EnrichedChannel(
            channel = entry.channel,
            currentProgramme = entry.currentProgramme,
            nextProgramme = entry.nextProgramme,
        )
    }
    val programmes = entries.mapNotNull { entry ->
        val key = canonicalEpgChannelKey(playlistId = playlistId, channel = entry.channel)
            ?: return@mapNotNull null
        key to entry.programmes
    }.toMap()
    return LiveShelfLoad(channels = channels, programmes = programmes)
}

private suspend fun mergeEpgProgrammeMaps(
    primary: Map<String, List<EpgProgramme>>,
    secondary: Map<String, List<EpgProgramme>>,
): Map<String, List<EpgProgramme>> {
    if (primary.isEmpty()) return secondary
    if (secondary.isEmpty()) return primary
    if (primary === secondary) return primary

    val context = currentCoroutineContext()
    val merged = linkedMapOf<String, List<EpgProgramme>>()
    primary.forEach { (key, primaryProgrammes) ->
        context.ensureActive()
        val secondaryProgrammes = secondary[key].orEmpty()
        val programmes = when {
            primaryProgrammes.isEmpty() -> secondaryProgrammes
            secondaryProgrammes.isEmpty() -> primaryProgrammes
            else -> (primaryProgrammes + secondaryProgrammes)
                .distinctBy { programme ->
                    "${programme.channelId}|${programme.startTime}|${programme.endTime}|${programme.title}"
                }
                .sortedWith(compareBy<EpgProgramme> { it.startTime }.thenBy { it.endTime })
        }
        if (programmes.isNotEmpty()) {
            merged[key] = programmes
        }
    }
    secondary.forEach { (key, programmes) ->
        context.ensureActive()
        if (key !in primary && programmes.isNotEmpty()) merged[key] = programmes
    }
    return merged
}

internal fun LiveShelfLoad.filterAdult(allowAdult: Boolean): LiveShelfLoad {
    if (allowAdult) return this
    val filteredChannels = channels.filterNot { CategoryNameCleaner.isAdultChannel(it.channel) }
    if (filteredChannels.size == channels.size) return this
    if (programmes.isEmpty()) return LiveShelfLoad(filteredChannels, emptyMap())
    val visibleKeys = filteredChannels.flatMap { enriched ->
        epgChannelLookupKeys(
            playlistId = enriched.channel.playlistId,
            channel = enriched.channel,
        )
    }.toSet()
    return LiveShelfLoad(
        channels = filteredChannels,
        programmes = programmes.filterKeys(visibleKeys::contains),
    )
}
