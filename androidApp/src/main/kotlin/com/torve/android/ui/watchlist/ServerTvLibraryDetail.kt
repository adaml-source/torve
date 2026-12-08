package com.torve.android.ui.watchlist

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.torve.android.ui.community.parityLabel
import com.torve.android.ui.theme.Obsidian
import com.torve.data.integrations.*
import com.torve.domain.model.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal data class ServerTvDetailAction(val id: String, val label: String, val icon: ImageVector,
    val enabled: Boolean = true, val click: () -> Unit)

/** The remote layout deliberately keeps the hero, identity and primary action in one viewport. */
@OptIn(ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable internal fun ServerTvLibraryDetail(entry: ServerLibraryEntry, detail: ServerLibraryDetail?,
    connection: ServerLibraryConnection, connections: List<ServerLibraryConnection>, scopeKey: String,
    media: MediaItem?, logo: ServerLibraryArtwork?, logoUrl: String?, ratingPrefs: RatingDisplayPrefs,
    loading: Boolean, error: String?, primaryLabel: String, primaryEnabled: Boolean, onPrimary: () -> Unit,
    actions: List<ServerTvDetailAction>, audio: String?, subtitle: String?, onAudio: () -> Unit, onSubtitles: () -> Unit,
    onNavigation: () -> Unit, onSwitchServer: (ServerLibraryConnection) -> Unit,
    onActor: (ServerLibraryPerson) -> Unit, trailers: List<ServerLibraryTrailer>, onTrailer: (ServerLibraryTrailer) -> Unit,
    related: List<ServerLibraryShelf>, onRelated: (ServerLibraryEntry) -> Unit, onRetry: () -> Unit,
    onFirst: (FocusRequester) -> Unit, onFocused: (FocusRequester) -> Unit, rail: FocusRequester?, modifier: Modifier = Modifier,
    message: String? = null, ratingValues: MediaRatings? = media?.ratings, ratingFallback: Double? = detail?.rating,
    children: @Composable (Int, Modifier, (FocusRequester) -> Unit) -> Unit = { _, _, _ -> }) {
    val headerFocused = remember { mutableStateOf(true) }
    val detailScroll = remember {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
                if (headerFocused.value) 0f else ServerLibraryEdgeScroll.calculateScrollDistance(offset, size, containerSize)
        }
    }
    MaterialTheme(colorScheme = MaterialTheme.colorScheme.copy(background = Obsidian, surface = Color(0xFF1C2230),
        surfaceVariant = Color(0xFF252D3B), onSurface = Color.White, onSurfaceVariant = Color.White.copy(alpha = .75f))) {
    CompositionLocalProvider(LocalBringIntoViewSpec provides detailScroll) {
        val scroll = rememberScrollState()
        val coroutine = rememberCoroutineScope()
        val window = LocalWindowInfo.current
        val reduceMotion = com.torve.android.tv.settings.rememberTvReduceMotionPreference()
        val watch = remember { FocusRequester() }
        val server = remember { FocusRequester() }
        val selector = remember { FocusRequester() }
        val requesters = remember { mutableStateMapOf<String, FocusRequester>() }
        var lastFocus by rememberSaveable { mutableStateOf("watch") }
        var restored by remember { mutableStateOf(false) }
        var expanded by rememberSaveable { mutableStateOf(false) }
        var childrenOffset by remember { mutableIntStateOf(0) }
        var viewportTop by remember { mutableFloatStateOf(0f) }
        var childrenFocus by remember { mutableIntStateOf(0) }
        val showTitle = entry.showEntry()?.title ?: entry.title
        fun control(id: String): Modifier {
            val requester = when (id) { "watch" -> watch; "server" -> server; "selector" -> selector
                else -> requesters.getOrPut(id) { FocusRequester() } }
            requesters[id] = requester
            return Modifier.focusRequester(requester).onFocusChanged { if (it.isFocused) {
                headerFocused.value = id == "watch" || id == "selector" || id == "server"
                lastFocus = id; onFocused(requester)
            } }
        }
        LaunchedEffect(headerFocused.value) {
            if (!headerFocused.value) return@LaunchedEffect
            // The primary action sits at the bottom of the hero. Merely making
            // that button visible leaves the artwork and title above the screen.
            withFrameNanos { }
            if (reduceMotion) scroll.scrollTo(0) else scroll.animateScrollTo(0)
        }
        LaunchedEffect(detail?.entry?.id, primaryEnabled) {
            if (detail != null && primaryEnabled && !restored) {
                onFirst(watch)
                snapshotFlow { window.isWindowFocused }.first { it }; withFrameNanos { }
                if (lastFocus == "children") restored = true
                else {
                    val target = if (lastFocus == "watch") watch else kotlinx.coroutines.withTimeoutOrNull(2_000) {
                        snapshotFlow { requesters[lastFocus] }.first { it != null }
                    } ?: watch
                    restored = runCatching { target.requestFocus() }.isSuccess
                }
            }
        }
        Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("library.server.detail")) {
            if (scroll.value > 60) Row(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(showTitle, color = Color.White, style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("library.server.stickyTitle"))
            }
            Column(Modifier.weight(1f).verticalScroll(scroll).testTag("library.server.detailScroll").onGloballyPositioned { viewportTop = it.positionInRoot().y },
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                ServerLibraryHeroLayout(entry.type != "movie", background = {
                    val episode = entry.type == "episode"
                    val cleanBackdrop = if (episode) null else media?.titlelessBackdropUrl
                    val art = if (episode) detail?.entry?.poster ?: entry.poster ?: detail?.entry?.backdrop ?: entry.backdrop
                        else detail?.entry?.backdrop ?: entry.backdrop ?: detail?.entry?.poster ?: entry.poster
                    Box(Modifier.matchParentSize().clipToBounds().testTag("library.server.hero")) {
                        ServerArtwork(if (cleanBackdrop != null) null else art, scopeKey,
                            Modifier.fillMaxSize().graphicsLayer { if (!reduceMotion) translationY = scroll.value * .25f }
                                .then(if (episode) Modifier.testTag("library.server.episodeBanner") else Modifier),
                            publicUrl = cleanBackdrop, description = entry.title)
                        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = .64f), Color.Transparent))))
                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = .10f),
                            .35f to Color.Black.copy(alpha = .16f), 1f to MaterialTheme.colorScheme.background)))
                    }
                }) {
                        ServerLibraryTitleArtwork(showTitle, logo, logoUrl, scopeKey,
                            Modifier.fillMaxWidth(.70f).height(100.dp).testTag("library.server.showTitle"),
                            textStyle = MaterialTheme.typography.displaySmall)
                        if (entry.isSeriesChild) ServerLibraryAction(entry.title, onNavigation, true, Icons.Rounded.KeyboardArrowDown,
                            modifier = control("selector").focusProperties { down = watch }, tag = "library.server.seriesSelector")
                        val metadata = listOfNotNull(
                            if (entry.type == "episode") entry.index?.let { "S${entry.seasonNumber ?: 1} · E$it" } else null,
                            entry.premiereDate ?: entry.year?.toString(),
                            detail?.durationMs?.let { "${it / 60_000}m" }, detail?.contentRating?.takeIf { it.isNotBlank() })
                        if (metadata.isNotEmpty()) Text(metadata.joinToString(" · "), color = Color.White.copy(alpha = .8f), style = MaterialTheme.typography.bodyMedium)
                        if (!detail?.genres.isNullOrEmpty()) ServerLibraryGenreTags(detail!!.genres)
                        ServerLibraryRatingLogos(ratingValues, ratingPrefs,
                            ratingFallback?.let { "${connection.title} %.1f / 10".format(java.util.Locale.ROOT, it) })
                        ServerLibraryPrimaryAction(primaryLabel, primaryEnabled,
                            control("watch").focusProperties {
                                if (rail != null) left = rail
                                up = if (entry.isSeriesChild) selector else FocusRequester.Cancel
                                if (actions.isNotEmpty()) down = requesters["action.${actions.first().id}"] ?: FocusRequester.Default
                            }.testTag("library.server.watch")) {
                            if (entry.type == "show") coroutine.launch { scroll.animateScrollTo(childrenOffset); childrenFocus++ }
                            else onPrimary()
                        }
                }
                Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (error != null) Column { Text(error, color = MaterialTheme.colorScheme.error); if (!loading) ServerLibraryAction(parityLabel("Try again"), onRetry, true) }
                if (detail != null) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(actions.size, key = { actions[it].id }) { index -> val action = actions[index]
                            ServerLibraryAction(action.label, action.click, true, action.icon,
                                modifier = control("action.${action.id}").focusProperties { up = watch; if (index == 0 && rail != null) left = rail }, enabled = action.enabled,
                                tag = "library.server.${action.id}")
                        }
                    }
                    message?.let { Text(parityLabel(it), modifier = Modifier.testTag("library.server.actionMessage")) }
                    val summary = media?.overview?.takeIf { it.isNotBlank() } ?: detail.summary
                    if (detail.tagline.isNotBlank()) Text(detail.tagline, color = Color.White.copy(alpha = .8f), style = MaterialTheme.typography.titleMedium)
                    if (summary.isNotBlank()) {
                        Text(summary, color = Color.White, maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
                        ServerLibraryAction(parityLabel(if (expanded) "Less" else "More"), { expanded = !expanded }, true,
                            modifier = control("synopsis"), tag = "library.server.synopsis")
                    }
                    if (detail.directors.isNotEmpty()) Text("${parityLabel("Directed by")} ${detail.directors.joinToString(", ")}",
                        style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = .75f))
                    if (entry.type in setOf("show", "season")) children(childrenFocus,
                        Modifier.onGloballyPositioned { childrenOffset = (it.positionInRoot().y + scroll.value - viewportTop).toInt().coerceAtLeast(0) }, {
                            headerFocused.value = false; lastFocus = "children"; onFocused(it)
                        })
                    if (detail.video != null || detail.audioOptions.isNotEmpty() || detail.subtitleOptions.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.testTag("library.server.streams")) {
                            detail.video?.let { ServerTvStreamRow("Video", it) }
                            if (detail.audioOptions.isNotEmpty()) ServerTvStreamRow("Audio", detail.audioOptions.firstOrNull { it.id == audio }?.title ?: detail.audioTracks.firstOrNull().orEmpty(), control("audio"), onAudio)
                            if (detail.subtitleOptions.isNotEmpty()) ServerTvStreamRow("Subtitles", detail.subtitleOptions.firstOrNull { it.id == subtitle }?.title ?: parityLabel("Off"), control("subtitles"), onSubtitles)
                        }
                    }
                    if (detail.cast.isNotEmpty()) {
                        Text(parityLabel("Cast & Crew"), color = Color.White, style = MaterialTheme.typography.titleLarge)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                            items(detail.cast, key = { "${it.id}|${it.name}" }) { person ->
                                ServerLibraryActorTile(person, media?.cast?.firstOrNull { it.name.equals(person.name, true) }?.profileUrl,
                                    scopeKey, true, control("actor.${person.id ?: person.name}")) { onActor(person) }
                            }
                        }
                    }
                    if (trailers.isNotEmpty()) {
                        Text(parityLabel("Trailers & Extras"), color = Color.White, style = MaterialTheme.typography.titleLarge)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            items(trailers, key = { it.id }) { trailer ->
                                Column(Modifier.width(240.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Box(control("trailer.${trailer.id}").aspectRatio(16f / 9f).tvImageFocus().clickable { onTrailer(trailer) }) {
                                        ServerArtwork(trailer.image, scopeKey, Modifier.fillMaxSize())
                                    }
                                    Text(trailer.title, color = Color.White, maxLines = 2)
                                }
                            }
                        }
                    }
                    related.forEach { shelf ->
                        Text(parityLabel(shelf.title), color = Color.White, style = MaterialTheme.typography.titleLarge)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            items(shelf.entries, key = { it.id }) { item -> ServerPosterTile(item, scopeKey, true,
                                control("related.${item.id}").width(130.dp)) { onRelated(item) } }
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
    }
}

@Composable private fun ServerTvStreamRow(label: String, value: String, modifier: Modifier = Modifier, action: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 38.dp).testTag("library.server.stream.$label"), verticalAlignment = Alignment.CenterVertically) {
        Text(parityLabel(label), Modifier.width(92.dp), color = Color.White.copy(alpha = .68f), style = MaterialTheme.typography.bodyMedium)
        if (action == null) Text(value, color = Color.White, style = MaterialTheme.typography.bodyMedium)
        else {
            var focused by remember { mutableStateOf(false) }
            Row(modifier.onFocusChanged { focused = it.isFocused }.serverLibraryGlass(focused, cornerRadius = 8.dp).clickable(onClick = action)
                .padding(horizontal = 12.dp, vertical = 8.dp).testTag("library.server.select.$label"),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(value, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
                Icon(Icons.Rounded.KeyboardArrowDown, parityLabel("Choose"), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable private fun Modifier.tvImageFocus(): Modifier {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    return onFocusChanged { focused = it.isFocused }.clip(shape)
        .border(if (focused) 3.dp else 0.dp, MaterialTheme.colorScheme.primary, shape)
}
