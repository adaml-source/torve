package com.torve.android.ui.watchlist

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.torve.android.files.PendingAuthenticatedPlayback
import com.torve.android.files.ServerInitialTracks
import com.torve.android.ui.community.parityLabel
import com.torve.android.ui.detail.TrailerPlayerDialog
import com.torve.android.ui.detail.rememberTrailerOrientation
import com.torve.data.auth.UserIdProvider
import com.torve.data.integrations.*
import com.torve.domain.model.MediaItem
import com.torve.domain.model.matchesMediaItemFavorite
import com.torve.domain.repository.MediaFavoritesRepository
import com.torve.presentation.settings.SettingsViewModel
import com.torve.presentation.watchlist.WatchlistViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.compose.koinInject

internal data class ServerLibraryPosterActivation(val keys: Modifier, val click: () -> Unit, val longClick: (() -> Unit)?)

/** A long OK owns its matching release; the short-click action must not run as well. */
@Composable internal fun rememberServerLibraryPosterActivation(onClick: () -> Unit, onOptions: (() -> Unit)?): ServerLibraryPosterActivation {
    var longOk by remember { mutableStateOf(false) }
    val click by rememberUpdatedState(onClick)
    val options by rememberUpdatedState(onOptions)
    val keys = if (onOptions == null) Modifier else Modifier.onPreviewKeyEvent { event ->
        val center = event.key == Key.DirectionCenter || event.key == Key.Enter
        when {
            event.key == Key.Menu -> { if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) options?.invoke(); true }
            center && event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount > 0 -> {
                if (!longOk) { longOk = true; options?.invoke() }; true
            }
            center && event.type == KeyEventType.KeyUp && longOk -> { longOk = false; true }
            center && event.type == KeyEventType.KeyDown -> { longOk = false; false }
            else -> false
        }
    }
    return ServerLibraryPosterActivation(keys, { if (longOk) longOk = false else click() },
        if (onOptions != null) ({ longOk = true; options?.invoke() }) else null)
}

internal data class ServerLibraryQuickAction(val id: String, val label: String, val icon: ImageVector, val enabled: Boolean = true)

/** The same menu is used by plain posters and Focus Preview; it never changes the browse route. */
@Composable internal fun ServerLibraryOptionsDialog(title: String, actions: List<ServerLibraryQuickAction>, message: String?,
    onDismiss: () -> Unit, onAction: (String) -> Unit) {
    val first = remember { FocusRequester() }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = {
        val window = LocalWindowInfo.current
        LaunchedEffect(Unit) {
            snapshotFlow { window.isWindowFocused }.first { it }; withFrameNanos { }
            runCatching { first.requestFocus() }
        }
        Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            actions.forEachIndexed { index, action ->
                key(action.id) { ServerLibraryAction(parityLabel(action.label), { onAction(action.id) }, true, action.icon,
                    modifier = (if (index == 0) Modifier.focusRequester(first) else Modifier).fillMaxWidth(),
                    enabled = action.enabled, quiet = true, tag = "library.server.options.${action.id}") }
            }
            message?.let { Text(parityLabel(it), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("library.server.options.message")) }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text(parityLabel("Done")) } })
}

@Composable internal fun ServerLibraryQuickActions(entry: ServerLibraryEntry, connection: ServerLibraryConnection, owner: String,
    onDismiss: () -> Unit, onDetails: () -> Unit, onChanged: () -> Unit, onPlay: (String, String, MediaItem?) -> Unit,
    service: ServerLibrary = koinInject(), settings: SettingsViewModel = koinInject(), users: UserIdProvider = koinInject(),
    watchlist: WatchlistViewModel = koinInject(), favorites: MediaFavoritesRepository = koinInject()) {
    val prefs by settings.state.collectAsState()
    val watches by watchlist.state.collectAsState()
    val hearts by favorites.state.collectAsState()
    val scope = rememberCoroutineScope()
    var media by remember { mutableStateOf(if (entry.isSeriesChild) null else entry.presentation?.mediaItem) }
    var watched by remember { mutableStateOf(entry.watched) }
    var watchedChanged by remember { mutableStateOf(false) }
    var trailers by remember { mutableStateOf<List<ServerLibraryTrailer>>(emptyList()) }
    var loadingTrailers by remember { mutableStateOf(!entry.isSeriesChild) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var youtube by remember { mutableStateOf<String?>(null) }
    val trailerOrientation = rememberTrailerOrientation()
    val current = prefs.serverLibraries.any { it.key == connection.key }
    LaunchedEffect(entry.id, owner) {
        launch {
            try {
                val target = if (entry.isSeriesChild) entry.showEntry()?.id else entry.id
                target?.let { id ->
                    val core = withTimeoutOrNull(8_000) { service.coreDetail(connection.provider, connection.url, id) }
                    if (core != null) { media = core.mediaItem; if (!entry.isSeriesChild && !watchedChanged) watched = core.watched }
                    media?.let { seed ->
                        withTimeoutOrNull(8_000) { service.enrich(seed, prefs.appLanguage.code) }?.let { media = it }
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* The browse snapshot remains usable. */ }
        }
        if (!entry.isSeriesChild) {
            try { trailers = withTimeoutOrNull(8_000) { service.trailers(connection.provider, connection.url, entry.id) }.orEmpty() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { }
            finally { loadingTrailers = false }
        }
    }
    val favorite = media?.let { item -> hearts.items.any { it.matchesMediaItemFavorite(item) } } == true
    val saved = media?.let { item -> watches.items.any { it.tmdbId > 0 && it.tmdbId == item.tmdbId || it.imdbId != null && it.imdbId == item.imdbId } } == true
    val identified = media?.let { (it.tmdbId ?: 0) > 0 || !it.imdbId.isNullOrBlank() } == true
    val actions = buildList {
        add(ServerLibraryQuickAction("details", "Open details", Icons.Rounded.Info, current))
        add(ServerLibraryQuickAction("favorite", if (favorite) "Remove from favorites" else "Add to favorites",
            if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, current && !busy && media != null))
        add(ServerLibraryQuickAction("watchlist", if (saved) "Remove from watchlist" else "Add to watchlist", Icons.Rounded.BookmarkBorder, current && !busy && identified))
        if (!entry.isSeriesChild) add(ServerLibraryQuickAction("trailer", if (loadingTrailers) "Loading trailer…" else "Watch trailer", Icons.Rounded.Movie,
            current && !busy && (trailers.isNotEmpty() || !media?.trailerKey.isNullOrBlank())))
        add(ServerLibraryQuickAction("watched", if (watched) "Mark unwatched" else "Mark watched", Icons.Rounded.CheckCircle, current && !busy))
    }
    ServerLibraryOptionsDialog(entry.title, actions, error ?: hearts.lastError ?: watches.snackbarMessage ?:
        if (!prefs.traktConnected) "Connect Trakt in Settings to use Watchlist." else null, onDismiss) { action ->
        if (!current || busy) return@ServerLibraryOptionsDialog
        when (action) {
            "details" -> { onDismiss(); onDetails() }
            "favorite" -> media?.let(favorites::toggleFavorite)
            "watchlist" -> media?.let(watchlist::toggleWatchlist)
            "watched" -> {
                busy = true; error = null
                scope.launch {
                    try { service.watched(connection.provider, connection.url, entry.id, !watched); watchedChanged = true; watched = !watched; onChanged() }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { error = "Couldn’t save watched status." }
                    finally { busy = false }
                }
            }
            "trailer" -> {
                val trailer = trailers.firstOrNull()
                if (trailer?.videoKey != null || trailer == null && media?.trailerKey != null) youtube = trailer?.videoKey ?: media?.trailerKey
                else if (trailer != null) {
                    busy = true; error = null
                    scope.launch {
                        try {
                            val route = withTimeoutOrNull(15_000) { service.playback(connection.provider, connection.url, trailer.id, null, null) }
                                ?: error("Trailer unavailable")
                            check(settings.state.value.serverLibraries.any { it.key == route.connection.key })
                            PendingAuthenticatedPlayback.stage(route.url, users.currentDataUserId(), route.requestHeadersForPlayer(), quality = route.qualityPlan,
                                tracks = ServerInitialTracks(route.initialAudioIndex, route.initialSubtitleIndex, route.subtitlesEnabled))
                            onDismiss(); onPlay(route.url, route.title, null)
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { if (media?.trailerKey != null) youtube = media?.trailerKey else error = "Couldn’t play this trailer. Try again later." }
                        finally { busy = false }
                    }
                }
            }
        }
    }
    youtube?.let { key -> TrailerPlayerDialog(key, trailerOrientation) { youtube = null } }
}
