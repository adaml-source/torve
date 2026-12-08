package com.torve.android.ui.watchlist

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.torve.android.ui.community.parityLabel
import com.torve.data.integrations.*
import com.torve.presentation.library.ServerLibraryUiState
import com.torve.presentation.library.ServerLibraryViewModel
import org.koin.mp.KoinPlatform
import org.koin.compose.koinInject
import com.torve.data.auth.UserIdProvider
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.flow.first

@Composable internal fun ServerLibraryChildren(parent: ServerLibraryEntry, connection: ServerLibraryConnection, owner: String,
    tv: Boolean, onOpen: (ServerLibraryEntry) -> Unit, onPlay: (ServerLibraryEntry) -> Unit, modifier: Modifier = Modifier,
    focusRequest: Int = 0, onFocused: (FocusRequester) -> Unit = {}, episodesLoaded: (List<ServerLibraryEntry>) -> Unit = {}) {
    val controller = remember(parent.id, owner) { KoinPlatform.getKoin().get<ServerLibraryViewModel>() }
    val state by controller.state.collectAsState()
    DisposableEffect(controller) { onDispose { controller.close() } }
    LaunchedEffect(controller) { controller.open(connection.provider, connection.url, parent.id, null, owner) }
    val callback by rememberUpdatedState(episodesLoaded)
    val downloads = if (!tv) rememberServerOfflineDownloads(owner) else emptyList()
    val service: ServerLibrary = koinInject()
    val users: UserIdProvider = koinInject()
    LaunchedEffect(state.entries, parent) { if (parent.type == "season") callback(state.entries.map { it.withParent(parent) }) }
    ServerLibraryChildrenContent(parent.type == "season", state, parent.childCount, owner, tv, { onOpen(it.withParent(parent)) }, { onPlay(it.withParent(parent)) },
        controller::reload, controller::loadMore, modifier, focusRequest, onFocused,
        downloadEpisode = if (tv) null else { episode -> ServerLibraryDownloadControl(episode.withParent(parent), connection, owner, service, users, episodeRow = true, existingDownloads = downloads) })
}

/** This layout also serves server-provided season names, specials and partially loaded seasons. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable internal fun ServerLibraryChildrenContent(episodes: Boolean, state: ServerLibraryUiState, fallbackCount: Int?, scope: String,
    tv: Boolean, onOpen: (ServerLibraryEntry) -> Unit, onPlay: (ServerLibraryEntry) -> Unit,
    onRetry: () -> Unit, onMore: () -> Unit, modifier: Modifier = Modifier, focusRequest: Int = 0,
    onFocused: (FocusRequester) -> Unit = {}, downloadEpisode: (@Composable (ServerLibraryEntry) -> Unit)? = null) {
    val first = remember { FocusRequester() }
    var lastFocused by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val requesters = remember { mutableStateMapOf<String, FocusRequester>() }
    var appliedFocus by remember { mutableIntStateOf(0) }
    val window = LocalWindowInfo.current
    LaunchedEffect(focusRequest, state.entries.size) {
        if (tv && focusRequest > appliedFocus && state.entries.isNotEmpty()) {
            snapshotFlow { window.isWindowFocused }.first { it }; withFrameNanos { }
            if (runCatching { first.requestFocus() }.isSuccess) appliedFocus = focusRequest
        } else if (tv && lastFocused != null && state.entries.any { it.id == lastFocused }) {
            val target = kotlinx.coroutines.withTimeoutOrNull(2_000) { snapshotFlow { requesters[lastFocused] }.first { it != null } }
            if (target != null) { withFrameNanos { }; runCatching { target.requestFocus() } }
        }
    }
    val count = if (!state.isLoading && state.nextOffset == null && state.error == null) state.entries.size else state.totalCount ?: fallbackCount
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text((count?.let { "$it " } ?: "") + parityLabel(if (episodes) if (count == 1) "Episode" else "Episodes" else if (count == 1) "Season" else "Seasons"),
            style = MaterialTheme.typography.titleLarge, modifier = Modifier.testTag("library.server.contentsHeading"))
        if (episodes) {
            Column {
                state.entries.forEachIndexed { index, episode ->
                    var focused by remember(episode.id) { mutableStateOf(false) }
                    val requester = remember(episode.id) { if (index == 0) first else FocusRequester() }
                    requesters[episode.id] = requester
                    val playFocus = remember(episode.id) { FocusRequester() }
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.weight(1f).focusRequester(requester).onFocusChanged { focused = it.isFocused; if (it.isFocused) { lastFocused = episode.id; onFocused(requester) } }.clip(RoundedCornerShape(9.dp))
                            .clickable { onOpen(episode) }.testTag("library.server.episode.${episode.id}").padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(if (tv) 16.dp else 12.dp)) {
                            Box(Modifier.width(if (tv) 180.dp else 112.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(7.dp))
                                .border(if (tv && focused) 3.dp else 0.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(7.dp))) {
                                ServerArtwork(episode.poster ?: episode.backdrop, scope, Modifier.fillMaxSize())
                                episode.index?.let { number -> Text("E$number", Modifier.align(Alignment.TopEnd).padding(4.dp).clip(RoundedCornerShape(4.dp))
                                    .background(Color.Black.copy(alpha = .8f)).padding(4.dp), color = Color.White, style = MaterialTheme.typography.labelSmall) }
                                if (episode.watched) Icon(Icons.Rounded.CheckCircle, parityLabel("Watched"), Modifier.align(Alignment.BottomStart).padding(4.dp).size(18.dp), tint = MaterialTheme.colorScheme.primary)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(episode.title, style = if (tv) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                episode.premiereDate?.let { raw -> runCatching { LocalDate.parse(raw).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) }.getOrNull() }
                                    ?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                if (episode.summary.isNotBlank()) Text(episode.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        ServerLibraryAction(if (tv) parityLabel("Play") else "", { onPlay(episode) }, tv, Icons.Rounded.PlayArrow,
                            modifier = Modifier.focusRequester(playFocus).onFocusChanged { if (it.isFocused) onFocused(playFocus) },
                            tag = "library.server.episode.play.${episode.id}", description = "${parityLabel("Play")} ${episode.title}")
                        if (!tv) downloadEpisode?.invoke(episode)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = .15f))
                }
            }
        } else LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            itemsIndexed(state.entries, key = { _, it -> it.id }) { index, season ->
                var focused by remember { mutableStateOf(false) }
                val visible = remember { BringIntoViewRequester() }
                LaunchedEffect(focused) { if (tv && focused) visible.bringIntoView() }
                val requester = remember(season.id) { if (index == 0) first else FocusRequester() }
                requesters[season.id] = requester
                Column(Modifier.bringIntoViewRequester(visible).width(if (tv) 150.dp else 112.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).focusRequester(requester).onFocusChanged { focused = it.isFocused; if (it.isFocused) { lastFocused = season.id; onFocused(requester) } }
                        .clip(RoundedCornerShape(10.dp)).border(if (tv && focused) 3.dp else 0.dp, if (focused) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(10.dp))
                        .clickable { onOpen(season) }.testTag("library.server.season.${season.id}")) {
                        ServerArtwork(season.poster ?: season.backdrop, scope, Modifier.fillMaxSize())
                    }
                    Text(season.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    season.childCount?.let { Text("$it " + parityLabel(if (it == 1) "Episode" else "Episodes"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
        if (state.isLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (state.error != null) Column { Text(parityLabel(if (episodes) "Couldn’t load episodes." else "Couldn’t load seasons.")); ServerLibraryAction(parityLabel("Try again"), onRetry, tv) }
        else if (!state.isLoading && state.entries.isEmpty()) Text(parityLabel(if (episodes) "No episodes are available on this server." else "No seasons are available on this server."), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (state.nextOffset != null) ServerLibraryAction(parityLabel(if (episodes) "Load more episodes" else "Load more seasons"), onMore, tv, enabled = !state.isLoading)
    }
}
