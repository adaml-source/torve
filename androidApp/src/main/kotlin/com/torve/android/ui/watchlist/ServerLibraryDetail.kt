package com.torve.android.ui.watchlist



import androidx.compose.foundation.background

import androidx.compose.foundation.border

import androidx.compose.foundation.clickable

import androidx.compose.foundation.layout.*

import androidx.compose.foundation.lazy.LazyRow

import androidx.compose.foundation.lazy.items

import androidx.compose.foundation.rememberScrollState

import androidx.compose.foundation.shape.CircleShape

import androidx.compose.foundation.verticalScroll

import androidx.compose.foundation.selection.selectable

import androidx.compose.material.icons.Icons

import androidx.compose.material.icons.rounded.*

import androidx.compose.material3.*

import androidx.compose.runtime.*

import androidx.compose.runtime.saveable.rememberSaveable

import androidx.compose.ui.Alignment

import androidx.compose.ui.Modifier

import androidx.compose.ui.draw.clip

import androidx.compose.ui.draw.clipToBounds

import androidx.compose.ui.graphics.Brush

import androidx.compose.ui.graphics.Color

import androidx.compose.ui.graphics.graphicsLayer

import androidx.compose.ui.focus.*

import androidx.compose.ui.layout.ContentScale

import androidx.compose.ui.layout.onGloballyPositioned

import androidx.compose.ui.layout.positionInParent

import androidx.compose.ui.platform.LocalContext

import androidx.compose.ui.platform.LocalDensity

import androidx.compose.ui.platform.LocalWindowInfo

import androidx.compose.ui.semantics.Role

import androidx.compose.ui.platform.testTag

import androidx.compose.ui.unit.dp

import androidx.compose.ui.unit.sp

import com.torve.android.files.PendingAuthenticatedPlayback

import com.torve.android.files.ServerInitialTracks

import com.torve.android.ui.community.parityLabel
import com.torve.android.ui.components.MultiRatingPills

import com.torve.android.ui.detail.DetailRatingDialog

import com.torve.android.ui.detail.TrailerPlayerDialog
import com.torve.android.ui.detail.rememberTrailerOrientation

import com.torve.data.auth.UserIdProvider

import com.torve.data.integrations.*

import com.torve.domain.model.matchesMediaItemFavorite

import com.torve.domain.repository.MediaFavoritesRepository

import com.torve.domain.model.MediaItem
import com.torve.domain.model.RatingPillStyle
import com.torve.android.ui.detail.phoneDetailScoreEnabled

import com.torve.presentation.settings.SettingsViewModel

import com.torve.presentation.watchlist.WatchlistViewModel

import kotlinx.coroutines.CancellationException

import kotlinx.coroutines.launch

import kotlinx.coroutines.withTimeoutOrNull

import kotlinx.coroutines.withTimeout

import kotlinx.coroutines.flow.first

import org.koin.compose.koinInject

import java.util.Locale



@Composable
@OptIn(ExperimentalLayoutApi::class)

internal fun ServerLibraryDetail(entry: ServerLibraryEntry, connection: ServerLibraryConnection, owner: String,

    tv: Boolean, onBack: () -> Unit, onBrowse: () -> Unit, onActor: (ServerLibraryPerson) -> Unit,

    onRelated: (ServerLibraryEntry) -> Unit, onPlay: (String, String, MediaItem?) -> Unit, onPerson: (Int) -> Unit,

    modifier: Modifier = Modifier, rail: FocusRequester? = null, onSwitchServer: (ServerLibraryConnection) -> Unit = {}, onReplace: (ServerLibraryEntry) -> Unit = onRelated, onFirst: (FocusRequester) -> Unit = {}, onFocused: (FocusRequester) -> Unit = {},

    service: ServerLibrary = koinInject(), users: UserIdProvider = koinInject(),

    settings: SettingsViewModel = koinInject(), watchlist: WatchlistViewModel = koinInject(), favorites: MediaFavoritesRepository = koinInject()) {

    val prefs by settings.state.collectAsState()

    val watchState by watchlist.state.collectAsState()

    val favoriteState by favorites.state.collectAsState()

    val scope = rememberCoroutineScope()

    val context = LocalContext.current

    var detail by remember { mutableStateOf<ServerLibraryDetail?>(null) }

    var enriched by remember { mutableStateOf<MediaItem?>(null) }

    var trailers by remember { mutableStateOf<List<ServerLibraryTrailer>>(emptyList()) }

    var related by remember { mutableStateOf<List<ServerLibraryShelf>>(emptyList()) }

    var loading by remember { mutableStateOf(true) }

    var retry by remember { mutableIntStateOf(0) }

    var error by remember { mutableStateOf<String?>(null) }

    var actionBusy by remember { mutableStateOf(false) }

    var retryPlayback by remember { mutableStateOf<Triple<String, Boolean, Boolean>?>(null) }

    var audio by rememberSaveable { mutableStateOf<String?>(null) }

    var subtitle by rememberSaveable { mutableStateOf<String?>(null) }

    var versionId by rememberSaveable { mutableStateOf<String?>(null) }
    val version = detail?.versions?.firstOrNull { it.id == versionId }
    val audioOptions = version?.audio ?: detail?.audioOptions.orEmpty()
    val subtitleOptions = version?.subtitles ?: detail?.subtitleOptions.orEmpty()

    var picker by remember { mutableStateOf<String?>(null) }

    var rating by remember { mutableStateOf<Int?>(null) }

    var watched by remember { mutableStateOf(false) }

    var seasonPlayEntry by remember { mutableStateOf<ServerLibraryEntry?>(null) }

    var showMedia by remember { mutableStateOf<MediaItem?>(null) }

    var showDetail by remember { mutableStateOf<ServerLibraryDetail?>(null) }

    var expandedSynopsis by rememberSaveable { mutableStateOf(false) }

    var youtube by remember { mutableStateOf<String?>(null) }
    val trailerOrientation = rememberTrailerOrientation()

    var heroBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }

    var logoBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }

    val scroll = rememberScrollState()

    val heroHeight = if (entry.isSeriesChild) if (tv) 300.dp else 320.dp else if (tv) 370.dp else 400.dp

    val heroPixels = with(LocalDensity.current) { heroHeight.roundToPx() }

    val headerPixels = with(LocalDensity.current) { 64.dp.roundToPx() }

    var childrenOffset by remember { mutableIntStateOf(0) }

    var childrenFocusRequest by remember { mutableIntStateOf(0) }

    val collapsedHeader = scroll.value >= (heroPixels - headerPixels).coerceAtLeast(0)

    val watchFocus = remember { FocusRequester() }

    LaunchedEffect(detail?.entry?.id) {

        if (detail != null && !tv) { onFirst(watchFocus); if (tv) { withFrameNanos { }; runCatching { watchFocus.requestFocus() } } }

    }

    val media = enriched ?: detail?.mediaItem

    val displayEntry = (detail?.entry ?: entry).withNavigationFrom(entry)

    val actionMedia = if (entry.isSeriesChild) showMedia else media

    val showTitle = displayEntry.showEntry()?.title ?: entry.title

    val container = entry.type in setOf("show", "season", "collection", "folder")

    val current = prefs.serverLibraries.any { it.key == connection.key }

    val language = prefs.appLanguage.code

    val image = detail?.entry?.backdrop ?: entry.backdrop ?: detail?.entry?.poster ?: entry.poster

    val titleInArtwork = if (entry.isSeriesChild) false else rememberServerArtworkContainsTitle(heroBitmap, entry.title, owner) == true

    val loadError = parityLabel("Couldn’t load this title. Check the connection and try again.")

    val trailerError = parityLabel("Couldn’t play this trailer. Try again later.")

    val playError = parityLabel("Couldn’t start playback. Check the connection and try again.")

    val watchedError = parityLabel("Couldn’t save watched status.")

    val ratingError = parityLabel("Couldn’t save your rating.")

    val reduceMotion = android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f



    LaunchedEffect(entry.id, owner, retry) {

        loading = true; error = null

        try {

            detail = service.preview(connection.provider, connection.url, entry.id)

            detail?.let { rating = it.userRating?.toInt(); watched = it.watched }

            detail = withTimeoutOrNull(12_000) { service.coreDetail(connection.provider, connection.url, entry.id) }

                ?: error("Connection changed")

            val value = detail!!

            val selectedVersion = value.versions.firstOrNull { it.id == versionId }
                ?: com.torve.data.integrations.ServerLibraryTitle(connection, value).preferredVersion(prefs.watchNowQuality)
            versionId = selectedVersion?.id
            val availableAudio = selectedVersion?.audio ?: value.audioOptions
            val availableSubtitles = selectedVersion?.subtitles ?: value.subtitleOptions
            audio = audio?.takeIf { selected -> availableAudio.any { it.id == selected } } ?: availableAudio.firstOrNull { it.selected }?.id
            subtitle = subtitle?.takeIf { selected -> selected == "off" || availableSubtitles.any { it.id == selected } }
                ?: availableSubtitles.firstOrNull { it.selected }?.id ?: "off"

            rating = value.userRating?.toInt(); watched = value.watched

        } catch (cancelled: CancellationException) { throw cancelled }

        catch (_: Exception) { error = loadError }

        finally { loading = false }

    }

    LaunchedEffect(entry.showEntry()?.id, owner, language, prefs.mdblistApiKey.hashCode()) {

        if (entry.isSeriesChild) entry.showEntry()?.let { show ->

            try {

                showDetail = withTimeout(12_000) { service.detail(connection.provider, connection.url, show.id) }

                showMedia = showDetail?.mediaItem

                showMedia?.let { seed ->
                    showMedia = withTimeoutOrNull(10_000) { service.enrich(seed, language) } ?: seed
                    showMedia = withTimeoutOrNull(10_000) { service.enrichRatings(showMedia ?: seed, prefs.mdblistApiKey) } ?: showMedia
                }

            }

            catch (cancelled: CancellationException) { throw cancelled }

            catch (_: Exception) { }

        }

    }

    LaunchedEffect(detail?.mediaItem?.id, detail?.mediaItem?.tmdbId, detail?.mediaItem?.imdbId, language, owner) {

        detail?.mediaItem?.let { seed ->

            try { enriched = withTimeout(10_000) { service.enrich(seed, language) } }

            catch (cancelled: CancellationException) { throw cancelled }

            catch (_: Exception) { /* Core server detail remains usable. */ }

        }

    }

    LaunchedEffect(media?.tmdbId, owner) {

        if (detail?.supportsServerRating == false) media?.let { item ->

            try { rating = service.personalRating(item) } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { }

        }

    }

    LaunchedEffect(detail?.entry?.id, loading, owner) {

        val value = detail ?: return@LaunchedEffect

        if (loading || error == loadError) return@LaunchedEffect

        trailers = value.trailers; related = value.related

        if (connection.provider == "plex") {

            try {

                val supplemental = withTimeout(8_000) { service.detail(connection.provider, connection.url, entry.id) }

                trailers = supplemental?.trailers.orEmpty(); related = supplemental?.related.orEmpty()

            } catch (cancelled: CancellationException) { throw cancelled }

            catch (_: Exception) { /* Optional shelves never hold up the title or playback. */ }

        } else {

            launch { runCatching { withTimeout(8_000) { service.trailers(connection.provider, connection.url, entry.id) } }.onSuccess { trailers = (trailers + it).distinctBy { trailer -> trailer.id } } }

            launch { runCatching { withTimeout(8_000) { service.related(connection.provider, connection.url, entry.id) } }.onSuccess { related = it } }

        }

    }

    fun play(id: String = entry.id, isExtra: Boolean = false, child: Boolean = false) {

        if (actionBusy || !current) return

        if (container && !isExtra && !child) {

            if (entry.type in setOf("show", "season")) scope.launch { scroll.animateScrollTo(childrenOffset.coerceAtLeast(0)); childrenFocusRequest++ } else onBrowse()

            return

        }

        actionBusy = true; error = null; retryPlayback = null

        scope.launch {

            try {

                val route = withTimeoutOrNull(15_000) {
                    if (isExtra || child) service.playback(connection.provider, connection.url, id, null, null)
                    else service.playbackVersion(connection.provider, connection.url, id, versionId, audio, subtitle)
                } ?: error("Connection changed")

                if (!settings.state.value.serverLibraries.any { it.key == route.connection.key }) error("Connection changed")

                PendingAuthenticatedPlayback.stage(route.url, users.currentDataUserId(), route.requestHeadersForPlayer(), quality = route.qualityPlan,

                    tracks = ServerInitialTracks(route.initialAudioIndex, route.initialSubtitleIndex, route.subtitlesEnabled))

                onPlay(route.url, route.title, if (isExtra || child) null else media)

            } catch (cancelled: CancellationException) { throw cancelled }

            catch (_: Exception) {

                if (isExtra && !media?.trailerKey.isNullOrBlank()) youtube = media?.trailerKey

                else {

                    error = if (isExtra) trailerError else playError

                    retryPlayback = Triple(id, isExtra, child)

                }

            }

            finally { actionBusy = false }

        }

    }

    if (tv) {

        val d = detail

        val actions = buildList {

            actionMedia?.let { item ->

                val saved = watchState.items.any { it.tmdbId > 0 && it.tmdbId == item.tmdbId || it.imdbId != null && it.imdbId == item.imdbId }

                add(ServerTvDetailAction("watchlist", parityLabel(if (saved) "In watchlist" else if (entry.isSeriesChild) "Add show to watchlist" else "Add to watchlist"),

                    if (saved) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder) { watchlist.toggleWatchlist(item) })

                val favorite = favoriteState.items.any { it.matchesMediaItemFavorite(item) }

                add(ServerTvDetailAction("favorite", parityLabel(if (favorite) "Remove from favorites" else if (entry.isSeriesChild) "Add show to favorites" else "Add to favorites"),

                    if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder) { favorites.toggleFavorite(item) })

            }

            if (!entry.isSeriesChild && (trailers.isNotEmpty() || media?.trailerKey != null)) add(ServerTvDetailAction("trailer", parityLabel("Watch trailer"), Icons.Rounded.Movie) {

                val first = trailers.firstOrNull(); if (first?.videoKey != null) youtube = first.videoKey else if (first != null) play(first.id, true) else youtube = media?.trailerKey

            })

            if (d?.supportsServerRating == true || media?.tmdbId != null) add(ServerTvDetailAction("rate", rating?.let { "${parityLabel("Your rating")} $it/10" } ?: parityLabel("Rate"), Icons.Rounded.Star, !actionBusy && !loading) { picker = "rating" })

            if (d != null) add(ServerTvDetailAction("watched", parityLabel(if (watched) "Mark unwatched" else "Mark watched"), Icons.Rounded.CheckCircle, !actionBusy && !loading) {

                if (!actionBusy) { actionBusy = true; scope.launch {

                    try { service.watched(connection.provider, connection.url, entry.id, !watched); watched = !watched }

                    catch (cancelled: CancellationException) { throw cancelled }

                    catch (_: Exception) { error = watchedError }

                    finally { actionBusy = false }

                } }

            })

        }

        ServerTvLibraryDetail(displayEntry, detail, connection, prefs.serverLibraries, "$owner|${connection.key}", media,

            if (entry.isSeriesChild) showDetail?.logo ?: detail?.logo else detail?.logo,

            if (entry.isSeriesChild) showMedia?.logoUrl ?: media?.logoUrl else media?.logoUrl, prefs.ratingPrefs,

            loading, error, parityLabel(if (actionBusy) "Starting…" else if (entry.type == "show") "View seasons" else if (container && entry.type != "season") "Browse" else "Watch"),

            current && !actionBusy && detail != null && (entry.type != "season" || seasonPlayEntry != null),

            { if (entry.type == "season") seasonPlayEntry?.let { play(it.id, child = true) } else play() }, actions,

            audio, subtitle, { picker = "audio" }, { picker = "subtitles" }, { picker = "navigation" }, onSwitchServer,

            { person -> if (person.id != null) onActor(person) else media?.cast?.firstOrNull { it.name.equals(person.name, true) && it.id > 0 }?.let { onPerson(it.id) } },

            trailers, { trailer -> if (trailer.videoKey != null) youtube = trailer.videoKey else play(trailer.id, true) }, related, onRelated,

            { retryPlayback?.let { play(it.first, it.second, it.third) } ?: run { retry++ } }, onFirst, onFocused, rail, modifier,

            message = watchState.snackbarMessage ?: favoriteState.lastError,
            ratingValues = (if (entry.isSeriesChild) showMedia ?: media else media)?.ratings,
            ratingFallback = (if (entry.isSeriesChild) showDetail ?: detail else detail)?.rating) { focusRequest, childModifier, childFocused ->

                ServerLibraryChildren(displayEntry, connection, owner, true, onRelated, { play(it.id, child = true) },

                    childModifier, focusRequest, childFocused, episodesLoaded = { seasonPlayEntry = it.firstOrNull { episode -> !episode.watched } ?: it.firstOrNull() })

            }

    } else Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("library.server.detail")) {

        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {

            Box(Modifier.fillMaxWidth().height(heroHeight).clipToBounds().testTag("library.server.hero")) {

                ServerArtwork(image, "$owner|${connection.key}", Modifier.fillMaxSize().graphicsLayer {

                    if (!reduceMotion) translationY = scroll.value.coerceAtMost(heroHeight.roundToPx()) * .78f

                }, onBitmap = { heroBitmap = it })

                Box(Modifier.fillMaxSize().background(if (entry.isSeriesChild) Brush.verticalGradient(

                    0f to Color.Black.copy(alpha = .15f), .48f to Color.Transparent,

                    .76f to MaterialTheme.colorScheme.background.copy(alpha = .85f), 1f to MaterialTheme.colorScheme.background)

                    else Brush.verticalGradient(listOf(Color.Black.copy(alpha = .15f), Color.Transparent, MaterialTheme.colorScheme.background))))

                if (!entry.isSeriesChild && !titleInArtwork) {

                    if (detail?.logo != null) ServerArtwork(detail?.logo, owner, Modifier.align(Alignment.BottomCenter).padding(horizontal = 28.dp, vertical = 25.dp).fillMaxWidth(.8f).height(100.dp), fit = true, onBitmap = { logoBitmap = it })

                    if (logoBitmap == null) Text(entry.title, Modifier.align(Alignment.BottomStart).padding(if (tv) 32.dp else 20.dp), style = MaterialTheme.typography.displaySmall, color = Color.White)

                }

            }

            Column(Modifier.padding(horizontal = if (tv) 32.dp else 20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {

                if (entry.isSeriesChild) ServerSeriesHeading(showTitle, displayEntry.title, tv,

                    displayEntry.showEntry() != null && (entry.type == "season" || displayEntry.parentId != null)) { picker = "navigation" }

                detail?.let { d ->

                    if (entry.type != "season") {

                        val metadata = if (entry.type == "episode") listOfNotNull(

                            displayEntry.index?.let { episode -> displayEntry.seasonNumber?.let { "S$it · E$episode" } ?: "E$episode" },

                            displayEntry.premiereDate?.let { date -> runCatching { java.time.LocalDate.parse(date).format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM)) }.getOrNull() } ?: entry.year?.toString(),

                            d.durationMs?.let { "${it / 60_000}m" }, d.contentRating.takeIf { it.isNotBlank() })

                        else listOfNotNull(entry.year?.toString(), d.durationMs?.let { "${it / 3_600_000}h ${(it / 60_000) % 60}m" }, d.genres.take(3).joinToString(", ").takeIf { it.isNotBlank() }, d.contentRating.takeIf { it.isNotBlank() })

                        Text(metadata.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)

                    }

                    val r = (if (entry.isSeriesChild) showMedia ?: media else media)?.ratings

                    val ratingPrefs = prefs.ratingPrefs
                    if (r != null && (tv || ratingPrefs.showRatingsOnDetailPage)) MultiRatingPills(r, Modifier.testTag("library.server.ratings"), ratingPrefs.copy(
                        showTorveScoreOnCards = if (tv) ratingPrefs.showTorveScoreOnCards else ratingPrefs.phoneDetailScoreEnabled,
                        pillStyle = RatingPillStyle.ICON, maxRatingsOnCard = ratingPrefs.enabledProviders.size.coerceAtLeast(1),
                    ))
                    if ((tv || ratingPrefs.showRatingsOnDetailPage) && r?.imdbScore == null && r?.tmdbScore == null) d.rating?.let {
                        Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                            Row(Modifier.padding(horizontal = 7.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Icon(Icons.Rounded.Star, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                                Text("${connection.title} ${score(it)}", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }

                }

                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { if (entry.type == "season") seasonPlayEntry?.let { play(it.id, child = true) } else play() }, enabled = current && !actionBusy && detail != null && (entry.type != "season" || seasonPlayEntry != null), modifier = Modifier.focusRequester(watchFocus).onFocusChanged { if (it.isFocused) onFocused(watchFocus) }.weight(1f).height(54.dp).testTag("library.server.watch")) {

                    Icon(if (container && entry.type != "season") Icons.Rounded.VideoLibrary else Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(8.dp)); Text(parityLabel(if (actionBusy) "Starting…" else if (entry.type == "show") "View seasons" else if (entry.type == "season") "Watch" else if (container) "Browse" else "Watch"))

                }

                if (!tv && detail != null && entry.type in setOf("movie", "show", "season", "episode")) {
                    ServerLibraryDownloadControl(displayEntry, connection, owner, service, users)
                }
                }

                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())

                if (error != null) Column { Text(error!!, color = MaterialTheme.colorScheme.error); if (!loading) ServerLibraryAction(parityLabel("Try again"), { retryPlayback?.let { play(it.first, it.second, it.third) } ?: run { retry++ } }, tv) }

                detail?.let { d ->

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {

                        if (actionMedia != null) {

                            val saved = watchState.items.any { it.tmdbId > 0 && it.tmdbId == actionMedia.tmdbId || it.imdbId != null && it.imdbId == actionMedia.imdbId }

                            ServerLibraryAction(parityLabel(if (saved) "In watchlist" else "Watchlist"), { watchlist.toggleWatchlist(actionMedia) }, tv, if (saved) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder, tag = "library.server.watchlist")

                        }

                        if (actionMedia != null) {

                            val favorite = favoriteState.items.any { it.matchesMediaItemFavorite(actionMedia) }

                            ServerLibraryAction(parityLabel(if (favorite) "Favorites" else "Favorite"),

                                { favorites.toggleFavorite(actionMedia) }, tv, if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,

                                tag = "library.server.favorite")

                        }

                        if (!entry.isSeriesChild && (trailers.isNotEmpty() || media?.trailerKey != null)) { ServerLibraryAction(parityLabel("Trailer"), {

                            val first = trailers.firstOrNull(); if (first?.videoKey != null) youtube = first.videoKey else if (first != null) play(first.id, true) else youtube = media?.trailerKey

                        }, tv, Icons.Rounded.Movie, tag = "library.server.trailer") }

                        if (d.supportsServerRating || media?.tmdbId != null) ServerLibraryAction(rating?.let { "$it/10" } ?: parityLabel("Rate"), { picker = "rating" }, tv, Icons.Rounded.Star, enabled = !actionBusy, tag = "library.server.rate")

                        ServerLibraryAction(parityLabel(if (watched) "Mark unwatched" else "Mark watched"), {

                            if (!actionBusy) { actionBusy = true; scope.launch {

                                try { service.watched(connection.provider, connection.url, entry.id, !watched); watched = !watched }

                                catch (cancelled: CancellationException) { throw cancelled }

                                catch (_: Exception) { error = watchedError }

                                finally { actionBusy = false }

                            } }

                        }, tv, Icons.Rounded.CheckCircle, enabled = !actionBusy, tag = "library.server.watched")

                    }

                    (watchState.snackbarMessage ?: favoriteState.lastError)?.let { Text(parityLabel(it), style = MaterialTheme.typography.bodySmall) }

                    Column {
                        val name = if (connection.name == connection.title) connection.name else "${connection.name} · ${connection.title}"
                        ServerLibraryDetailInfo(parityLabel("Server name"), name, tv)
                        if (!container) {
                            val video = version?.title ?: d.video ?: d.versions.firstOrNull()?.title
                            if (video != null) ServerLibraryDetailInfo(parityLabel("Video"), video, tv, "library.server.video",
                                action = if (d.versions.size > 1) ({ picker = "video" }) else null)
                            if (audioOptions.isNotEmpty()) ServerLibraryDetailInfo(parityLabel("Audio"),
                                (audioOptions.firstOrNull { it.id == audio } ?: audioOptions.first()).title, tv, "library.server.audio") { picker = "audio" }
                            if (subtitleOptions.isNotEmpty()) ServerLibraryDetailInfo(parityLabel("Subtitles"),
                                subtitleOptions.firstOrNull { it.id == subtitle }?.title ?: parityLabel("Off"), tv, "library.server.subtitles") { picker = "subtitles" }
                        }
                    }

                    if (d.tagline.isNotBlank()) Text(d.tagline, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    Text(media?.overview?.takeIf { it.isNotBlank() } ?: d.summary, style = MaterialTheme.typography.bodyLarge,

                        maxLines = if (expandedSynopsis) Int.MAX_VALUE else 4, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)

                    if ((media?.overview ?: d.summary).isNotBlank()) ServerLibraryAction(parityLabel(if (expandedSynopsis) "Less" else "More"), { expandedSynopsis = !expandedSynopsis }, tv)

                    if (d.directors.isNotEmpty()) Text("${parityLabel("Directed by")} ${d.directors.joinToString(", ")}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    if (entry.type in setOf("show", "season")) ServerLibraryChildren(displayEntry, connection, owner, tv, onRelated, { play(it.id, child = true) },

                        Modifier.onGloballyPositioned { childrenOffset = heroPixels + it.positionInParent().y.toInt() - headerPixels }, childrenFocusRequest, onFocused, episodesLoaded = { seasonPlayEntry = it.firstOrNull { episode -> !episode.watched } ?: it.firstOrNull() })

                    if (d.cast.isNotEmpty()) {

                        Text(parityLabel("Cast & Crew"), style = MaterialTheme.typography.titleLarge)

                        LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) { items(d.cast, key = { "${it.id}|${it.name}" }) { person ->

                            Column(Modifier.width(if (tv) 150.dp else 112.dp).serverLibraryFocus(tv).clip(MaterialTheme.shapes.medium).clickable {

                                if (person.id != null) onActor(person) else media?.cast?.firstOrNull { it.name.equals(person.name, true) && it.id > 0 }?.let { onPerson(it.id) }

                            }.testTag("library.server.actor.${person.name}"), horizontalAlignment = Alignment.CenterHorizontally) {

                                ServerArtwork(person.photo, owner, Modifier.size(if (tv) 140.dp else 106.dp).clip(CircleShape), publicUrl = media?.cast?.firstOrNull { it.name.equals(person.name, true) }?.profileUrl)

                                Text(person.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2)

                                Text(person.role, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)

                            }

                        } }

                    }

                    if (trailers.isNotEmpty()) {

                        Text(parityLabel("Trailers & Extras"), style = MaterialTheme.typography.titleLarge)

                        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) { items(trailers, key = { it.id }) { trailer ->

                            Column(Modifier.width(if (tv) 260.dp else 230.dp).serverLibraryFocus(tv).clip(MaterialTheme.shapes.medium).clickable { if (trailer.videoKey != null) youtube = trailer.videoKey else play(trailer.id, true) }) {

                                ServerArtwork(trailer.image, owner, Modifier.fillMaxWidth().aspectRatio(16f / 9f)); Text(trailer.title, maxLines = 2)

                            }

                        } }

                    }

                    related.forEach { shelf ->

                        Text(parityLabel(shelf.title), style = MaterialTheme.typography.titleLarge)

                        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) { items(shelf.entries, key = { it.id }) { item -> ServerPosterTile(item, owner, tv, Modifier.width(if (tv) 150.dp else 112.dp)) { onRelated(item) } } }

                    }

                }

                Spacer(Modifier.height(32.dp))

            }

        }

        Row(Modifier.align(Alignment.TopStart).fillMaxWidth().background(if (collapsedHeader) MaterialTheme.colorScheme.background else Color.Transparent).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {

            ServerLibraryAction(parityLabel("Back"), onBack, tv, Icons.Rounded.Close)

            if (collapsedHeader) Text(if (entry.isSeriesChild) showTitle else entry.title, style = MaterialTheme.typography.titleMedium, maxLines = 1)

        }

    }

    if (picker == "navigation") ServerSeriesPicker(displayEntry, connection, owner, tv, { picker = null }) {

        picker = null; onReplace(it)

    }

    if (picker == "audio" || picker == "subtitles") {

        val isAudio = picker == "audio"

        ServerTrackDialog(parityLabel(if (isAudio) "Audio" else "Subtitles"),

            if (isAudio) audioOptions else subtitleOptions,

            if (isAudio) audio else subtitle, !isAudio, tv, { picker = null }) {

            if (isAudio) audio = it else subtitle = it; picker = null

        }

    }

    if (picker == "video") {
        val versions = detail?.versions.orEmpty()
        ServerLibraryChoiceDialog(parityLabel("Video"), versions.map { it.id to it.title },
            versionId ?: versions.firstOrNull()?.id, tv, { picker = null }, onSelect = { id ->
                versions.firstOrNull { it.id == id }?.let { chosen ->
                    versionId = chosen.id
                    audio = chosen.audio.firstOrNull { it.selected }?.id
                    subtitle = chosen.subtitles.firstOrNull { it.selected }?.id ?: "off"
                }
                picker = null
            }, tagPrefix = "library.server.version")
    }

    if (picker == "rating") DetailRatingDialog(rating, onSave = { value ->

        if (!actionBusy) { actionBusy = true; scope.launch {

            try {

                if (detail?.supportsServerRating == true) service.rate(connection.provider, connection.url, entry.id, value)

                else service.ratePersonal(media ?: error("Missing identity"), value)

                rating = value; picker = null

            } catch (cancelled: CancellationException) { throw cancelled }

            catch (_: Exception) { error = ratingError; picker = null }

            finally { actionBusy = false }

        } }

    }, onDismiss = { picker = null })

    youtube?.let { key -> TrailerPlayerDialog(key, trailerOrientation) { youtube = null } }

}



@Composable internal fun ServerLibraryDetailInfo(label: String, value: String, tv: Boolean, tag: String? = null,
    actionModifier: Modifier = Modifier, action: (() -> Unit)? = null) {
    if (tv) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.width(140.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (action != null) ServerLibraryAction(value, action, tv, modifier = actionModifier, tag = tag) else Text(value, style = MaterialTheme.typography.bodyMedium)
        }
    } else {
        val click = if (action != null) Modifier.clickable(role = Role.Button, onClick = action) else Modifier
        Row(Modifier.fillMaxWidth().then(if (tag != null) Modifier.testTag(tag) else Modifier).then(click)
            .heightIn(min = 44.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(.35f).padding(end = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, Modifier.weight(.65f), style = MaterialTheme.typography.bodyMedium)
            Box(Modifier.width(30.dp), contentAlignment = Alignment.CenterEnd) {
                if (action != null) Icon(Icons.Rounded.KeyboardArrowDown, null, tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable internal fun ServerTrackDialog(title: String, tracks: List<ServerLibraryTrack>, selected: String?,

    allowsOff: Boolean, tv: Boolean, onDismiss: () -> Unit, onSelect: (String) -> Unit) {

    val choices = buildList { if (allowsOff) add("off" to parityLabel("Off")); tracks.filterNot { it.id == "off" }.forEach { add(it.id to it.title) } }

    ServerLibraryChoiceDialog(title, choices, selected, tv, onDismiss, onSelect)

}

@Composable internal fun ServerLibraryChoiceDialog(title: String, choices: List<Pair<String, String>>, selected: String?,
    tv: Boolean, onDismiss: () -> Unit, onSelect: (String) -> Unit, tagPrefix: String = "library.server.track") {

    val initial = remember { FocusRequester() }

    val initialId = selected?.takeIf { value -> choices.any { it.first == value } } ?: choices.firstOrNull()?.first

    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = {

        val window = LocalWindowInfo.current

        LaunchedEffect(tv) { if (tv) { snapshotFlow { window.isWindowFocused }.first { it }; withFrameNanos { }; runCatching { initial.requestFocus() } } }

        Column(Modifier.verticalScroll(rememberScrollState())) {

            choices.forEach { (id, label) ->

                Row((if (id == initialId) Modifier.focusRequester(initial) else Modifier).fillMaxWidth().serverLibraryFocus(tv)

                    .selectable(selected == id, role = Role.RadioButton, onClick = { onSelect(id) }).testTag("$tagPrefix.$id").padding(horizontal = 8.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {

                    Text(label, Modifier.weight(1f)); RadioButton(selected == id, null)

                }

            }

        }

    }, confirmButton = { TextButton(onClick = onDismiss) { Text(parityLabel("Done")) } })

}

@Composable private fun Modifier.serverLibraryFocus(tv: Boolean): Modifier {

    var focused by remember { mutableStateOf(false) }

    return onFocusChanged { focused = it.isFocused }.border(if (tv && focused) 2.dp else 0.dp,

        if (focused) MaterialTheme.colorScheme.primary else Color.Transparent, MaterialTheme.shapes.medium)

}

private fun score(value: Double) = String.format(Locale.ROOT, "%.1f", value)
