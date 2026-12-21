@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.torve.android.tv.components

import com.torve.android.tv.components.tvSettingsLabel as localizedUiText
import com.torve.presentation.watching.forPresentation
import com.torve.android.tv.screens.DetailChoice
import com.torve.android.tv.screens.DetailDrawer
import com.torve.android.tv.screens.DetailEpisodeFocus
import com.torve.android.tv.screens.DetailGold
import com.torve.android.tv.screens.DetailMuted
import com.torve.android.tv.screens.DetailSelector
import androidx.compose.ui.unit.sp
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.torve.android.R
import com.torve.android.tv.focus.isTvPlaybackEpisodeFocusTargetReady
import com.torve.android.ui.components.PreferredRatingPills
import com.torve.android.ui.detail.forEpisode
import com.torve.android.ui.detail.rememberEpisodeRatings
import com.torve.android.ui.theme.*
import com.torve.domain.model.Episode
import com.torve.domain.model.MediaRatings
import com.torve.domain.model.RatingDisplayPrefs
import com.torve.domain.model.Season
import com.torve.domain.model.WatchProgress
import com.torve.domain.model.hasAnyEnabledDisplayValue
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TvEpisodePicker(
    seasons: List<Season>,
    selectedSeason: Int,
    seasonDetail: Season?,
    isLoadingSeasonDetail: Boolean,
    seasonDetailError: String? = null,
    watchedEpisodes: Set<String>,
    watchProgress: WatchProgress?,
    jellyfinCopies: com.torve.data.integrations.LibraryServerAvailability? = null,
    embyCopies: com.torve.data.integrations.EmbyAvailability? = null,
    ratingPrefs: RatingDisplayPrefs = RatingDisplayPrefs(),
    seriesBackdropUrl: String? = null,
    seriesPosterUrl: String? = null,
    railFocusRequester: FocusRequester,
    onSeasonSelected: (Int) -> Unit,
    onEpisodeSelected: (season: Int, episode: Int, choose: Boolean) -> Unit,
    onPreview: (DetailEpisodeFocus?) -> Unit,
    menuRequested: Boolean,
    onMenuOpened: () -> Unit,
    onRetrySeason: (() -> Unit)? = null,
    onToggleEpisodeWatched: (season: Int, episode: Int) -> Unit = { _, _ -> },
    onMarkSeasonWatched: (season: Int) -> Unit = {},
    onFirstContentRequester: (FocusRequester) -> Unit,
    onContentFocused: (FocusRequester) -> Unit,
    autoFocusFirstSeason: Boolean = false,
    resolvingEpisode: Pair<Int, Int>? = null,
    preferredEpisode: Pair<Int, Int>? = null,
    restoreFocusEpisode: Pair<Int, Int>? = null,
    onEpisodeFocusRestored: () -> Unit = {},
    isActive: Boolean = true,
    heroFocusRequester: FocusRequester? = null,
    onNavigateUpFromSeasonControls: (() -> Unit)? = null,
    hideUnwatchedSpoilers: Boolean = false,
    loadEpisodeRatings: (suspend (Int) -> MediaRatings?)? = null,
    plexEpisodeAudio: Map<Int, List<String>?> = emptyMap(),
    onSelectedSeasonRequester: (FocusRequester) -> Unit = {},
    onSeasonControlsFocusChanged: (Boolean) -> Unit = {},
) {
    val seasonsLabel = stringResource(R.string.tv_episodes_title)
    val seasonNumbers = remember(seasons) {
        seasons.filter { it.seasonNumber > 0 }.map { it.seasonNumber }
    }
    val selectedSeasonRequester = remember { FocusRequester() }
    androidx.compose.runtime.DisposableEffect(selectedSeasonRequester) {
        onSelectedSeasonRequester(selectedSeasonRequester)
        onDispose {
            onSeasonControlsFocusChanged(false)
            onPreview(null)
        }
    }
    val retryEpisodeRequester = remember { FocusRequester() }
    val episodesListState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var focusedEpisodeNumber by remember(selectedSeason) { mutableStateOf<Int?>(null) }
    var seasonMenu by remember { mutableStateOf(false) }
    var episodeMenu by remember(selectedSeason) { mutableStateOf<Int?>(null) }
    val selectedSeasonDetail = seasonDetail?.takeIf { it.seasonNumber == selectedSeason }
    val episodeNumbers = remember(selectedSeason, selectedSeasonDetail?.episodes) {
        selectedSeasonDetail?.episodes.orEmpty().map { it.episodeNumber }
    }
    val episodeRequesters = remember(selectedSeason, episodeNumbers) {
        episodeNumbers.associateWith { FocusRequester() }
    }
    val composedEpisodeNumbers = remember(selectedSeason) { mutableStateListOf<Int>() }
    val fallbackEpisodeRequester = remember { FocusRequester() }
    val firstEpisodeRequester = episodeNumbers.firstOrNull()
        ?.let { episodeRequesters[it] }
        ?: fallbackEpisodeRequester
    val preferredEpisodeNumber = preferredEpisode
        ?.takeIf { it.first == selectedSeason }
        ?.second
        ?.takeIf { it in episodeNumbers }
    val preferredEpisodeRequester = preferredEpisodeNumber
        ?.let { episodeRequesters[it] }
        ?: firstEpisodeRequester
    val resolvedRestoreEpisodeNumber = restoreFocusEpisode
        ?.takeIf { it.first == selectedSeason }
        ?.let { target ->
            target.second.takeIf { it in episodeNumbers }
                ?: episodeNumbers.minByOrNull { kotlin.math.abs(it - target.second) }
        }
    val selectedSeasonEpisodeCount = selectedSeasonDetail
        ?.takeIf { it.seasonNumber == selectedSeason }
        ?.episodes
        ?.size
        ?: seasons.firstOrNull { it.seasonNumber == selectedSeason }?.episodeCount
        ?: 0
    val selectedSeasonWatchedCount = remember(selectedSeason, selectedSeasonEpisodeCount, watchedEpisodes) {
        (1..selectedSeasonEpisodeCount).count { episode ->
            "s${selectedSeason}e$episode" in watchedEpisodes
        }
    }
    // Show the resolved resume/first-unwatched episode without stealing focus
    // from the detail page's current action.
    androidx.compose.runtime.LaunchedEffect(selectedSeason, preferredEpisodeNumber, episodeNumbers) {
        // A new Watch now target must not scroll the returning/focused episode
        // out of composition, including after a watched-state mutation.
        if (restoreFocusEpisode != null || focusedEpisodeNumber != null) return@LaunchedEffect
        val preferredIndex = episodeNumbers.indexOf(preferredEpisodeNumber).takeIf { it >= 0 } ?: 0
        episodesListState.requestScrollToItem(preferredIndex)
    }
    androidx.compose.runtime.LaunchedEffect(restoreFocusEpisode, selectedSeason, episodeNumbers, isLoadingSeasonDetail) {
        if (isLoadingSeasonDetail) return@LaunchedEffect
        val episodeNumber = resolvedRestoreEpisodeNumber ?: return@LaunchedEffect
        val index = episodeNumbers.indexOf(episodeNumber)
        if (index < 0) return@LaunchedEffect
        // A row from the previous season can retain its layout while loading.
        // Wait for this season's item keys before scrolling the requested card.
        snapshotFlow { episodesListState.layoutInfo }.first { layout ->
            layout.totalItemsCount > index && layout.visibleItemsInfo.any {
                (it.key as? String)?.startsWith("ep_${selectedSeason}_") == true
            }
        }
        episodesListState.requestScrollToItem(index)
    }
    val composedEpisodeSnapshot = composedEpisodeNumbers.toSet()
    androidx.compose.runtime.LaunchedEffect(
        restoreFocusEpisode,
        selectedSeason,
        resolvedRestoreEpisodeNumber,
        composedEpisodeSnapshot,
        isActive,
        isLoadingSeasonDetail,
    ) {
        if (!isActive || isLoadingSeasonDetail) return@LaunchedEffect
        val episodeNumber = resolvedRestoreEpisodeNumber ?: return@LaunchedEffect
        if (
            !isTvPlaybackEpisodeFocusTargetReady(
                requestedEpisode = restoreFocusEpisode,
                selectedSeason = selectedSeason,
                resolvedEpisodeNumber = episodeNumber,
                composedEpisodeNumbers = composedEpisodeSnapshot,
            )
        ) {
            return@LaunchedEffect
        }
        val requester = episodeRequesters[episodeNumber] ?: return@LaunchedEffect
        // Confirm focus after layout, then acknowledge once so remote input
        // is immediately free to move away from the restored episode.
        repeat(24) {
            withFrameNanos { }
            runCatching { requester.requestFocus() }
            withFrameNanos { }
            if (focusedEpisodeNumber == episodeNumber) {
                onEpisodeFocusRestored()
                return@LaunchedEffect
            }
            kotlinx.coroutines.delay(32)
        }
    }
    androidx.compose.runtime.LaunchedEffect(autoFocusFirstSeason) {
        if (autoFocusFirstSeason) {
            kotlinx.coroutines.delay(120)
            runCatching { selectedSeasonRequester.requestFocus() }
        }
    }
    fun requestEpisodeAreaFocus() {
        scope.launch {
            val preferredIndex = episodeNumbers.indexOf(preferredEpisodeNumber).takeIf { it >= 0 } ?: 0
            episodesListState.scrollToItem(preferredIndex)
            kotlinx.coroutines.delay(80)
            val target = if (!selectedSeasonDetail?.episodes.isNullOrEmpty()) {
                preferredEpisodeRequester
            } else if (seasonDetailError != null && onRetrySeason != null) {
                retryEpisodeRequester
            } else {
                null
            }
            target?.let { runCatching { it.requestFocus() } }
        }
    }
    androidx.compose.runtime.LaunchedEffect(menuRequested) {
        if (menuRequested) {
            if (focusedEpisodeNumber != null) episodeMenu = focusedEpisodeNumber else seasonMenu = true
            onMenuOpened()
        }
    }
    if (seasonMenu) {
        val options = seasonNumbers.map { number ->
            DetailChoice(stringResource(R.string.episode_season, number), checked = number == selectedSeason) {
                if (number != selectedSeason) {
                    onPreview(null)
                    onSeasonSelected(number)
                }
            }
        } + if (selectedSeasonEpisodeCount > 0 && selectedSeasonWatchedCount < selectedSeasonEpisodeCount)
            listOf(DetailChoice(stringResource(R.string.episode_mark_season_watched, selectedSeason), groupStart = true) {
                onMarkSeasonWatched(selectedSeason)
            }) else emptyList()
        DetailDrawer(seasonsLabel, stringResource(R.string.episode_season, selectedSeason), options) { seasonMenu = false }
    }
    episodeMenu?.let { number ->
        val watched = "s${selectedSeason}e$number" in watchedEpisodes
        DetailDrawer("S$selectedSeason E$number", stringResource(R.string.fire_season_actions), buildList {
            add(DetailChoice(stringResource(R.string.premium_choose_source)) { onEpisodeSelected(selectedSeason, number, true) })
            add(DetailChoice(stringResource(if (watched) R.string.tv_detail_unwatched else R.string.tv_detail_watched)) {
                onToggleEpisodeWatched(selectedSeason, number)
            })
            if (selectedSeasonWatchedCount < selectedSeasonEpisodeCount) {
                add(DetailChoice(stringResource(R.string.episode_mark_season_watched, selectedSeason)) { onMarkSeasonWatched(selectedSeason) })
            }
        }) { episodeMenu = null }
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(seasonsLabel, color = Snow, fontSize = 18.sp, fontWeight = FontWeight.Medium)
            if (selectedSeasonEpisodeCount > 0) Text(
                stringResource(R.string.fire_watched, selectedSeasonWatchedCount, selectedSeasonEpisodeCount),
                fontSize = 13.sp, color = DetailMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            ) else Spacer(Modifier.weight(1f))
            DetailSelector(stringResource(R.string.episode_season, selectedSeason), null,
                modifier = Modifier.focusRequester(selectedSeasonRequester).onPreviewKeyEvent {
                    when (it.key) {
                        Key.DirectionUp -> { if (it.type == KeyEventType.KeyDown) onNavigateUpFromSeasonControls?.invoke(); true }
                        Key.DirectionDown -> if (episodeNumbers.isNotEmpty() || seasonDetailError != null) {
                            if (it.type == KeyEventType.KeyDown) requestEpisodeAreaFocus()
                            true
                        } else false
                        else -> false
                    }
                }, onFocus = {
                    onSeasonControlsFocusChanged(it)
                    if (it) onContentFocused(selectedSeasonRequester)
                }) { seasonMenu = true }
        }
        // Episode cards
        when {
            isLoadingSeasonDetail -> {
                TvEpisodeSkeletonRow()
            }

            selectedSeasonDetail != null && selectedSeasonDetail.episodes.isNotEmpty() -> {
                LazyRow(
                    state = episodesListState,
                    modifier = Modifier.onFocusChanged { if (!it.hasFocus) onPreview(null) }.focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(vertical = 3.dp, horizontal = 2.dp),
                ) {
                    itemsIndexed(
                        items = selectedSeasonDetail.episodes,
                        key = { _, ep -> "ep_${selectedSeason}_${ep.episodeNumber}" },
                    ) { index, episode ->
                        DisposableEffect(selectedSeason, episode.episodeNumber) {
                            if (episode.episodeNumber !in composedEpisodeNumbers) {
                                composedEpisodeNumbers.add(episode.episodeNumber)
                            }
                            onDispose {
                                composedEpisodeNumbers.remove(episode.episodeNumber)
                            }
                        }
                        val episodeRequester = episodeRequesters[episode.episodeNumber]
                            ?: fallbackEpisodeRequester
                        val episodeKey = "s${selectedSeason}e${episode.episodeNumber}"
                        val isWatched = episodeKey in watchedEpisodes
                        val episodeProgress = if (
                            watchProgress?.seasonNumber == selectedSeason &&
                            watchProgress.episodeNumber == episode.episodeNumber
                        ) {
                            watchProgress.progressPercent
                        } else {
                            null
                        }

                        TvEpisodeCard(
                            episode = episode.forPresentation(hideUnwatchedSpoilers, isWatched),
                            loadRatings = loadEpisodeRatings.takeUnless { hideUnwatchedSpoilers && !isWatched },
                            seasonNumber = selectedSeason,
                            isWatched = isWatched,
                            isAvailableInJellyfin = jellyfinCopies?.contains(episodeKey),
                            isAvailableInEmby = embyCopies?.episodeStatus(episodeKey),
                            isAvailableInPlex = if (episode.episodeNumber in plexEpisodeAudio) plexEpisodeAudio[episode.episodeNumber] != null else null,
                            isResolving = resolvingEpisode == (selectedSeason to episode.episodeNumber),
                            progress = episodeProgress,
                            ratingPrefs = ratingPrefs,
                            fallbackArtworkUrl = selectedSeasonDetail.posterUrl?.takeIf { it.isNotBlank() }
                                ?: seriesBackdropUrl?.takeIf { it.isNotBlank() }
                                ?: seriesPosterUrl?.takeIf { it.isNotBlank() },
                            onClick = { onEpisodeSelected(selectedSeason, episode.episodeNumber, false) },
                            onPreview = onPreview,
                            onLongClick = { onToggleEpisodeWatched(selectedSeason, episode.episodeNumber) },
                            modifier = Modifier
                                .focusRequester(episodeRequester)
                                .onFocusChanged { focusState ->
                                    if (focusState.isFocused) {
                                        focusedEpisodeNumber = episode.episodeNumber
                                        onContentFocused(episodeRequester)
                                    } else if (focusedEpisodeNumber == episode.episodeNumber) {
                                        focusedEpisodeNumber = null
                                    }
                                }
                                .focusProperties { up = selectedSeasonRequester; if (episode.episodeNumber == episodeNumbers.firstOrNull()) left = FocusRequester.Cancel },
                        )
                    }
                }
            }

            seasonDetailError != null -> {
                TvEpisodeEmptyState(
                    title = localizedUiText("Couldn't load episodes."),
                    subtitle = localizedUiText("Check the catalog source or try again."),
                    actionLabel = "Retry",
                    onAction = onRetrySeason,
                    actionFocusRequester = retryEpisodeRequester,
                    onActionFocused = { onContentFocused(retryEpisodeRequester) },
                )
            }

            else -> {
                TvEpisodeEmptyState(
                    title = localizedUiText("Episode list unavailable."),
                    subtitle = localizedUiText("This show was found, but the provider did not return episode metadata."),
                )
            }
        }
    }
}

/** Keep the TV focus pivot on the card. Asking the plot to scroll into view as
 * its line count changes would move the entire row on horizontal D-pad input. */
@Composable
internal fun TvEpisodeSynopsis(plot: String, modifier: Modifier = Modifier, lines: Int = TV_SYNOPSIS_LINES, identity: String) {
    TvScrollingSynopsis(
        identity = identity,
        text = plot,
        style = MaterialTheme.typography.bodyLarge,
        color = Snow.copy(alpha = .92f),
        lines = lines,
        modifier = modifier.fillMaxWidth()
            .drawBehind {
                val width = 2.dp.toPx()
                drawRoundRect(Amber, size = Size(width, size.height), cornerRadius = CornerRadius(width))
            }
            .padding(start = 12.dp, end = 12.dp),
    )
}

@Composable
private fun TvEpisodeSkeletonRow() {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(start = 8.dp, end = 16.dp),
    ) {
        items(4) {
            Column(
                modifier = Modifier
                    .width(246.dp)
                    .height(138.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Gunmetal.copy(alpha = 0.64f),
                                Charcoal.copy(alpha = 0.82f),
                            ),
                        ),
                    )
                    .border(1.dp, Snow.copy(alpha = 0.08f), RoundedCornerShape(20.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.Bottom,
            ) {
                Text(
                    text = localizedUiText("Loading episodes..."),
                    style = MaterialTheme.typography.labelLarge,
                    color = Silver,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun TvEpisodeEmptyState(
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    actionFocusRequester: FocusRequester? = null,
    onActionFocused: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Charcoal.copy(alpha = 0.58f))
            .border(1.dp, Snow.copy(alpha = 0.10f), RoundedCornerShape(20.dp))
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = Snow,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = Silver,
        )
        if (actionLabel != null && onAction != null) {
            var focused by remember { mutableStateOf(false) }
            val borderColor by animateColorAsState(
                targetValue = if (focused) AmberLight else Snow.copy(alpha = 0.12f),
                label = "episodeEmptyActionBorder",
            )
            Box(
                modifier = Modifier
                    .padding(top = 6.dp)
                    .then(actionFocusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (focused) Amber.copy(alpha = 0.18f) else Gunmetal.copy(alpha = 0.70f))
                    .border(2.dp, borderColor, RoundedCornerShape(999.dp))
                    .onFocusChanged {
                        focused = it.isFocused
                        if (it.isFocused) onActionFocused?.invoke()
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onAction,
                    )
                    .padding(horizontal = 16.dp, vertical = 9.dp),
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = Snow,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun TvEpisodeCard(
    episode: Episode,
    onPreview: (DetailEpisodeFocus) -> Unit,
    loadRatings: (suspend (Int) -> MediaRatings?)?,
    seasonNumber: Int,
    isWatched: Boolean,
    isAvailableInJellyfin: Boolean?,
    isAvailableInEmby: Boolean? = null,
    isAvailableInPlex: Boolean? = null,
    isResolving: Boolean,
    progress: Float?,
    ratingPrefs: RatingDisplayPrefs,
    fallbackArtworkUrl: String?,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    var longPressHandled by remember { mutableStateOf(false) }
    val episodeRatings = rememberEpisodeRatings(episode, visible = true, load = loadRatings)
    val hasEpisodeRating = ratingPrefs.showRatingsOnDetailPage && ratingPrefs.maxRatingsOnCard > 0 &&
        episodeRatings?.hasAnyEnabledDisplayValue(ratingPrefs) == true

    androidx.compose.runtime.LaunchedEffect(focused, episode, episodeRatings, isAvailableInPlex, isAvailableInJellyfin, isAvailableInEmby) {
        if (focused) onPreview(DetailEpisodeFocus(seasonNumber, episode, episodeRatings, buildList {
            if (isAvailableInPlex == true) add("Plex")
            if (isAvailableInJellyfin == true) add("Jellyfin")
            if (isAvailableInEmby == true) add("Emby")
        }))
    }
    Column(Modifier.width(191.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(107.dp)
            .border(2.5.dp, if (focused) DetailGold else Color.Transparent, RoundedCornerShape(9.dp))
            .padding(2.5.dp)
            .clip(RoundedCornerShape(7.dp))
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { keyEvent ->
                val kc = keyEvent.nativeKeyEvent.keyCode
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_CENTER || kc == android.view.KeyEvent.KEYCODE_ENTER) {
                    when {
                        keyEvent.nativeKeyEvent.action == android.view.KeyEvent.ACTION_DOWN &&
                            keyEvent.nativeKeyEvent.repeatCount == 0 -> {
                            longPressHandled = false
                            false
                        }
                        keyEvent.nativeKeyEvent.action == android.view.KeyEvent.ACTION_DOWN &&
                            keyEvent.nativeKeyEvent.repeatCount >= 20 && !longPressHandled -> {
                            longPressHandled = true
                            onLongClick()
                            true
                        }
                        // Consume key-up after a long press so combinedClickable doesn't also fire onClick
                        keyEvent.nativeKeyEvent.action == android.view.KeyEvent.ACTION_UP && longPressHandled -> {
                            longPressHandled = false
                            true
                        }
                        else -> false
                    }
                } else false
            }
            .combinedClickable(
                enabled = !isResolving,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick,
            ),
    ) {
        val primaryImageUrl = episode.stillUrl?.takeIf { it.isNotBlank() }
        var primaryImageFailed by remember(primaryImageUrl) { mutableStateOf(false) }
        val imageUrl = if (!primaryImageFailed) {
            primaryImageUrl ?: fallbackArtworkUrl?.takeIf { it.isNotBlank() }
        } else {
            fallbackArtworkUrl?.takeIf { it.isNotBlank() }
        }
        val usesFallbackArtwork = imageUrl != null && imageUrl != primaryImageUrl
        if (imageUrl != null) {
            AsyncImage(
                model = imageUrl,
                contentDescription = episode.name,
                contentScale = ContentScale.Crop,
                onState = { state ->
                    if (imageUrl == primaryImageUrl && state is coil3.compose.AsyncImagePainter.State.Error) {
                        primaryImageFailed = true
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            if (usesFallbackArtwork) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(
                            Brush.linearGradient(
                                colors = listOf(
                                    Obsidian.copy(alpha = 0.42f),
                                    Gunmetal.copy(alpha = 0.18f),
                                    Obsidian.copy(alpha = 0.62f),
                                ),
                            ),
                        ),
                )
                Text(
                    text = "S$seasonNumber E${episode.episodeNumber}",
                    style = MaterialTheme.typography.titleLarge,
                    color = Snow.copy(alpha = 0.72f),
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(14.dp),
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                Gunmetal.copy(alpha = 0.96f),
                                Charcoal.copy(alpha = 0.98f),
                            ),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "S$seasonNumber E${episode.episodeNumber}",
                    style = MaterialTheme.typography.titleMedium,
                    color = Snow.copy(alpha = 0.72f),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        if (isResolving) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Obsidian.copy(alpha = 0.54f)),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    color = Amber,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(34.dp),
                )
            }
        }

        // Watched badge
        if (isWatched) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .background(Charcoal.copy(alpha = 0.8f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 3.dp),
            ) {
                Text(
                    text = stringResource(R.string.tv_watched),
                    style = MaterialTheme.typography.labelSmall,
                    color = AmberLight,
                )
            }
        }

        // Progress bar
        if (progress != null && progress > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .align(Alignment.BottomCenter),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(Snow.copy(alpha = 0.27f)),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction = progress.coerceIn(0f, 1f))
                        .height(3.dp)
                        .background(AmberLight),
                )
            }
        }
    }
        Row(Modifier.fillMaxWidth().padding(horizontal = 3.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${episode.episodeNumber}. ${episode.name}", Modifier.weight(1f), fontSize = 13.sp, lineHeight = 16.sp,
                color = if (focused) DetailGold else Snow, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (hasEpisodeRating && episodeRatings != null) {
                PreferredRatingPills(ratings = episodeRatings, prefs = ratingPrefs.forEpisode(episodeRatings))
            }
        }
    }
}

@Composable
private fun TvDownloadSeasonChip(
    seasonNumber: Int,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(targetValue = if (focused) 1.05f else 1f, label = "dlSeasonScale")

    Row(
        modifier = modifier
            .zIndex(if (focused) 1f else 0f)
            .scale(scale)
            .tvGlassControl(focused, selected = false, cornerRadius = 14.dp)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "\u2B07 S$seasonNumber",
            style = MaterialTheme.typography.titleMedium,
            color = if (focused) Snow else Silver,
            fontWeight = FontWeight.Normal,
        )
    }
}
