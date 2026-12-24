package com.torve.desktop.ui.v2.sports

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import com.torve.desktop.ui.v2.components.rememberCachedBitmap
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.torve.data.replays.*
import com.torve.desktop.playback.DesktopReplayBookmark
import com.torve.desktop.ui.components.*
import com.torve.desktop.ui.l10n.ds
import kotlinx.coroutines.*
import org.koin.java.KoinJavaComponent
import java.awt.Desktop
import java.net.URI

private val ink = Color(0xff0c0d12)
private val gold = Color(0xffffce62)

@Composable
internal fun DesktopReplays(
    owner: String, selectedId: String?, selectedGame: String?,
    select: (String?) -> Unit, selectGame: (String) -> Unit,
    play: (ReplayEvent, ResolvedReplay, DesktopReplayBookmark) -> Unit,
) {
    val catalogue = remember { KoinJavaComponent.get<WebReplayCatalogue>(WebReplayCatalogue::class.java) }
    val bookmarks = remember { KoinJavaComponent.get<ReplayPlaybackStore>(ReplayPlaybackStore::class.java) }
    val state by catalogue.state.collectAsState()
    val grid = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    var sites by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(owner) { catalogue.refresh() }
    if (state.owner != owner || !state.loaded) {
        LinearProgressIndicator(Modifier.fillMaxWidth(), color = gold)
        return
    }
    val event = state.events.firstOrNull { it.id == selectedId && state.enabled }
    if (event != null) {
        key(event.id) {
            ReplayDetail(event, catalogue, bookmarks, state, selectedGame, selectGame, select, play)
        }
        return
    }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(ds("Sports Replays"), Modifier.weight(1f), fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
            TorveGhostButton(ds("Websites"), { sites = !sites })
            if (state.enabled && state.websites.isNotEmpty())
                TorveGhostButton(ds("Refresh"), catalogue::reload, enabled = !state.loading)
        }
        if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = gold)
        if (sites || !state.enabled || state.websites.isEmpty()) {
            ReplayWebsites(catalogue, state) { sites = false }
        } else {
            TorveTextField(query, { query = it }, ds("Search teams, races or events"), Modifier.fillMaxWidth())
            val visible = remember(state.events, query) {
                state.events.filter { e -> query.isBlank() || ReplayPresentation.title(e, null).contains(query.trim(), true)
                    || ReplayPresentation.competition(e).contains(query.trim(), true) }
            }
            if (state.error != null) Text(ds("Couldn’t load replays"))
            else if (!state.loading && visible.isEmpty()) Text(ds("No matching replays"))
            LazyVerticalGrid(GridCells.Adaptive(218.dp), state = grid, horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)) {
                items(visible, key = { it.id }) { item -> EventTile(item) { select(item.id) } }
                if (state.hasMore) item { TorveSecondaryButton(ds("Load more replays"), catalogue::loadMore, enabled = !state.loading) }
            }
        }
    }
}

@Composable
private fun ReplayWebsites(catalogue: WebReplayCatalogue, state: WebReplayState, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var issue by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<String?>(null) }
    fun update(action: suspend () -> Unit) {
        if (saving || state.owner != catalogue.state.value.owner) return
        saving = true
        issue = false
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { issue = true }
            finally { saving = false }
        }
    }
    Column(Modifier.widthIn(max = 760.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(ds("Sports Replays"), Modifier.weight(1f))
            Switch(state.enabled, { enabled -> update { catalogue.configure(enabled) } }, enabled = !saving)
        }
        if (!state.enabled) return@Column
        TorveTextField(url, { url = it }, ds("Website URL"), Modifier.fillMaxWidth())
        if (issue) Text(ds("Check your website address and try again."))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TorvePrimaryButton(ds("Add website"), { update { catalogue.addWebsite(url, ""); url = ""; close() } },
                enabled = !saving && url.isNotBlank())
            if (state.websites.isNotEmpty()) TorveSecondaryButton(ds("Done"), close)
        }
        state.websites.forEach { site ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(site.name, Modifier.weight(1f))
                if (removing == site.id) {
                    TorveGhostButton(ds("Cancel"), { removing = null })
                    TorveSecondaryButton(ds("Remove website"), { update { catalogue.removeWebsite(site.id); removing = null } })
                } else {
                    Switch(site.enabled, { update { catalogue.setWebsiteEnabled(site.id, !site.enabled) } }, enabled = !saving)
                    TorveGhostButton(ds("Remove"), { removing = site.id })
                }
            }
        }
    }
}

@Composable private fun ClubCrests(
    urls: List<String>, title: String, modifier: Modifier, card: Boolean = false, fallback: @Composable () -> Unit,
) {
    if (urls.size != 2) { fallback(); return }
    key(urls) {
        val first = rememberCachedBitmap(urls.first())
        val second = rememberCachedBitmap(urls.last())
        if (first == null || second == null) fallback()
        else if (card) {
            val names = remember(title) { title.split(" vs ") }
            BoxWithConstraints(modifier.semantics { contentDescription = title }) {
                val labelSize = (maxWidth.value * .063f).coerceIn(11f, 18f)
                val logoHeight = maxHeight * .51f
                val top = maxHeight * .10f
                val labelArea = maxHeight * .34f
                Row(Modifier.fillMaxWidth().padding(top = top)) {
                    listOf(first, second).forEachIndexed { index, logo ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Image(logo, null, Modifier.size(logoHeight), contentScale = ContentScale.Fit)
                            Box(Modifier.fillMaxWidth(.94f).height(labelArea), contentAlignment = Alignment.Center) {
                                Text(names[index], color = Color.White, fontWeight = FontWeight.SemiBold,
                                    fontSize = labelSize.sp, lineHeight = (labelSize * 1.13f).sp, textAlign = TextAlign.Center,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                Box(Modifier.fillMaxWidth().padding(top = top).height(logoHeight), contentAlignment = Alignment.Center) {
                    Text("VS.", color = Color.White.copy(.84f), fontSize = (labelSize * .91f).sp, fontWeight = FontWeight.SemiBold)
                }
            }
        } else Box(modifier.semantics { contentDescription = title }) {
            listOf(first, second).forEachIndexed { index, bitmap ->
                Box(Modifier.align(if (index == 0) Alignment.TopStart else Alignment.BottomEnd)
                    .fillMaxWidth(.56f).aspectRatio(1f)
                    .graphicsLayer { rotationZ = if (index == 0) -2f else 2f }) {
                    Image(bitmap, null, Modifier.fillMaxSize().offset((-2).dp, 3.dp).blur(4.dp, BlurredEdgeTreatment.Unbounded),
                        colorFilter = ColorFilter.tint(Color.Black.copy(.55f)))
                    Image(bitmap, null, Modifier.fillMaxSize())
                }
            }
        }
    }
}

@Composable private fun EventTile(event: ReplayEvent, open: () -> Unit) {
    Column(Modifier.widthIn(max = 280.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = open),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val title = remember(event) { ReplayPresentation.title(event, null) }
        val badges = remember(event) { ReplayPresentation.badges(event, null) }
        val frame = Modifier.fillMaxWidth().aspectRatio(1.86f).clip(RoundedCornerShape(10.dp))
        if (badges.size == 2) {
            val tint = badges.map { Color(ReplayPresentation.crestColor(it) or 0xff000000.toInt()).copy(.38f) }
            Box(frame.background(ink).background(Brush.horizontalGradient(tint)), contentAlignment = Alignment.Center) {
                ClubCrests(badges, title, Modifier.fillMaxSize(), card = true) {
                    Text(title, Modifier.padding(12.dp), color = Color.White, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
        } else {
            Image(painterResource("replays/replay_" + ReplayPresentation.art(event) + ".jpg"), null, frame, contentScale = ContentScale.Crop)
        }
        if (badges.size != 2) Text(title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(listOf(ReplayPresentation.competition(event), event.date).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 13.sp)
    }
}

private enum class Sheet { Sources, More, Highlights, Website }

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun ReplayDetail(
    event: ReplayEvent, catalogue: WebReplayCatalogue, bookmarks: ReplayPlaybackStore,
    state: WebReplayState, selectedGame: String?, selectGame: (String) -> Unit, select: (String?) -> Unit,
    play: (ReplayEvent, ResolvedReplay, DesktopReplayBookmark) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    var options by remember { mutableStateOf(emptyList<ReplaySourceOption>()) }
    var selected by remember(selectedGame) { mutableStateOf<String?>(null) }
    var refresh by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var issue by remember { mutableStateOf<String?>(null) }
    val games = remember(options, event) { ReplayPresentation.games(event, options) }
    val game = games.firstOrNull { it.mediaId == selectedGame } ?: games.firstOrNull()
    val source = game?.options?.firstOrNull { it.id == selected } ?: game?.options?.firstOrNull()
    val progress by produceState<ReplayProgress?>(null, game?.mediaId) {
        value = null
        if (game != null) value = bookmarks.progress(game.mediaId)
    }
    val title = game?.label ?: ReplayPresentation.title(event, null)
    val league = ReplayPresentation.competition(event)
    LaunchedEffect(event, refresh) {
        loading = true
        issue = null
        try {
            options = catalogue.sources(event)
            if (options.isEmpty()) issue = "No replay sources found"
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { issue = "Couldn’t load replay sources" }
        finally { loading = false }
    }
    fun start(restart: Boolean) {
        if (busy || loading || game == null || source == null) return
        busy = true
        issue = null
        sheet = null
        scope.launch {
            try {
                val result = catalogue.attempt(event, source, game.options)
                val stream = result.stream
                val start = if (restart) 0L else bookmarks.startPosition(game.mediaId)
                if (stream != null && catalogue.event(event.id) == event && state.owner == catalogue.state.value.owner) {
                    play(event.copy(id = game.mediaId, title = title, artwork = null), stream,
                        DesktopReplayBookmark(state.owner, game.mediaId, start, bookmarks))
                } else issue = if (result.timedOut) "The replay timed out" else "Try another source"
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { issue = "Try another source" }
            finally { busy = false }
        }
    }
    fun browse(url: String) {
        val safe = WebReplayUrls.normalize(url) ?: return
        try { Desktop.getDesktop().browse(URI(safe)) }
        catch (_: Exception) { issue = "Couldn’t open website"; sheet = null }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Box(Modifier.fillMaxWidth().heightIn(min = 408.dp).background(ink)) {
            Image(painterResource("replays/replay_" + ReplayPresentation.art(event) + ".jpg"), null,
                Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(0f to ink, .36f to ink.copy(.8f), .8f to Color.Transparent))
                .background(Brush.verticalGradient(0f to Color.Transparent, .6f to Color.Transparent, 1f to ink)))
            Column(Modifier.padding(32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                TorveGhostButton("‹  " + ds("Sports Replays"), { select(null) })
                Spacer(Modifier.height(20.dp))
                Text(listOf(league, event.date).filter { it.isNotBlank() }.joinToString("  ·  "), color = gold)
                val crests = game?.badges ?: remember(event) { ReplayPresentation.badges(event, null) }
                Box(Modifier.heightIn(min = if (crests.size == 2) 142.dp else 0.dp), contentAlignment = Alignment.CenterStart) {
                    ClubCrests(crests, title, Modifier.height(142.dp).aspectRatio(1.55f)) {
                        Text(title, Modifier.fillMaxWidth(.65f), fontSize = 38.sp, lineHeight = 43.sp, color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TorvePrimaryButton(when {
                        loading -> ds("Finding replay sources…")
                        busy -> ds("Preparing replay…")
                        source == null -> ds("Refresh sources")
                        else -> progress?.let { ds("Resume") + "  " + ReplayPresentation.clock(it.positionMs) } ?: ds("Play replay")
                    }, { if (source == null) refresh++ else start(false) }, enabled = !busy && !loading)
                    TorveSecondaryButton(ds("Highlights"), { sheet = Sheet.Highlights }, enabled = !busy)
                    TorveSecondaryButton(ds("More"), { sheet = Sheet.More }, enabled = !busy)
                }
                if (source != null && game != null) TorveGhostButton(listOf(ReplayPresentation.host(source), ReplayPresentation.info(source),
                    game.options.size.toString() + " " + ds("Sources")).filter(String::isNotBlank).joinToString("  ·  ") + "  ⌄",
                    { sheet = Sheet.Sources }, enabled = !busy && !loading)
                issue?.let { Text(ds(it), color = gold) }
            }
        }
        if (games.size > 1) {
            Text(ds("Games"), Modifier.padding(24.dp))
            LazyRow(contentPadding = PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(games, key = { it.mediaId }) { g ->
                    Column(Modifier.width(185.dp).clickable(enabled = !busy && !loading) { selectGame(g.mediaId); issue = null }) {
                        Box(Modifier.fillMaxWidth().height(90.dp).clip(RoundedCornerShape(10.dp))
                            .background(Color(0xff171d29))
                            .border(2.dp, if (g == game) gold else Color.Transparent, RoundedCornerShape(10.dp)),
                            contentAlignment = Alignment.Center) {
                            ClubCrests(g.badges, g.label, Modifier.fillMaxSize(), card = true) {
                                Text(g.label, Modifier.padding(10.dp), color = Color.White, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (event.date.isNotBlank()) Text(event.date, fontSize = 13.sp)
                    }
                }
            }
        }
        val related = ReplayPresentation.recordings(event, state.events)
        if (related.isNotEmpty()) {
            Text(ds("More") + " " + league, Modifier.padding(24.dp), fontSize = 20.sp)
            LazyRow(contentPadding = PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                items(related, key = { it.id }) { item -> EventTile(item) { select(item.id) } }
            }
        }
    }
    sheet?.let { mode ->
        AlertDialog(onDismissRequest = { sheet = null }, title = { Text(title, maxLines = 2) },
            confirmButton = { TorveGhostButton(ds("Done"), { sheet = null }) },
            text = {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when (mode) {
                        Sheet.Sources -> game?.options?.forEachIndexed { index, option ->
                            TorveGhostButton((if (option == source) "✓  " else "") + (index + 1) + "   " +
                                ReplayPresentation.host(option) + "  " + ReplayPresentation.info(option),
                                { selected = option.id; issue = null; sheet = null })
                        }
                        Sheet.Highlights -> {
                            val videos by produceState<List<ReplayHighlight>?>(null, game) {
                                try { value = catalogue.highlights(event, game?.name) }
                                catch (e: CancellationException) { throw e }
                                catch (_: Exception) { value = emptyList() }
                            }
                            if (videos == null) LinearProgressIndicator()
                            else if (videos.isNullOrEmpty()) Text(ds("No highlights found"))
                            else {
                                Text(ds("YouTube browsing may reveal scores or results"))
                                videos.orEmpty().forEach { video ->
                                    TorveGhostButton(ds(video.contentLabel) + "  ·  " + video.durationLabel, { browse(video.url) })
                                }
                            }
                        }
                        Sheet.More -> {
                            if (progress != null) TorveGhostButton(ds("Start over"), { start(true) })
                            if (source != null) TorveGhostButton(ds("Choose source"), { sheet = Sheet.Sources })
                            TorveGhostButton(ds("Refresh sources"), { sheet = null; refresh++ })
                            TorveGhostButton(ds("Open website"), { sheet = Sheet.Website })
                        }
                        Sheet.Website -> {
                            Text(ds("The website may show results"))
                            TorveSecondaryButton(ds("Open website"), { browse(event.pageUrl) })
                        }
                    }
                }
            })
    }
}

