package com.torve.android.tv.components

import android.view.ViewGroup
import android.view.TextureView
import android.graphics.Matrix
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.torve.android.files.OriginBoundDataSource
import com.torve.android.files.sameWebDavOrigin
import com.torve.data.integrations.ServerLibrary
import com.torve.data.integrations.ServerLibraryPlayback
import java.net.URI
import android.view.KeyEvent
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.platform.LocalConfiguration
import com.torve.android.tv.settings.rememberTvPreviewDelay
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.torve.android.ui.replays.ReplayYouTubeEmbed
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.model.extractImdbIdOrNull
import com.torve.domain.model.isCatalogPlaybackIdentity
import com.torve.domain.repository.MetadataRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.compose.koinInject

internal const val TV_PREVIEW_YOUTUBE = com.torve.android.tv.settings.PREVIEW_YOUTUBE_KEY
internal const val TV_PREVIEW_SOUND = "inline_trailer_sound"
internal const val TV_PREVIEW_TRAILERS = com.torve.android.tv.settings.PREVIEW_TRAILERS_KEY
internal val tvTrailerInset = 3.dp
private val minimumPlayerSize = 200.dp
internal val minimumTrailerFrame = minimumPlayerSize + tvTrailerInset * 2
private val videoKey = Regex("[A-Za-z0-9_-]{11}")
private fun MediaItem.trailerId() = trailerKey?.trim()?.takeIf(videoKey::matches)
private fun MediaItem.trailerImdb() = imdbId?.extractImdbIdOrNull() ?: id.extractImdbIdOrNull()

internal fun MediaItem.canRequestTvTrailer() = isTvPreviewTitle() && id.isCatalogPlaybackIdentity() &&
    (type == MediaType.MOVIE || type == MediaType.SERIES) &&
    (trailerId() != null || tvPreviewTmdbId() != null || trailerImdb() != null)

/** Poster results usually omit videos. Resolve only the requested title, without a fuzzy title search. */
internal suspend fun resolveTvTrailer(item: MediaItem, source: TvPreviewLookup, preferLocalized: Boolean = false): String? {
    if (!item.canRequestTvTrailer()) return null
    val saved = item.trailerId()
    if (!preferLocalized && saved != null) return saved
    val type = if (item.type == MediaType.MOVIE) "movie" else "tv"
    val imdb = item.trailerImdb()
    fun matches(candidate: MediaItem) = candidate.type == item.type &&
        (imdb == null || candidate.trailerImdb()?.let { it == imdb } != false)
    return try {
        withTimeoutOrNull(7_000) {
            val id = item.tvPreviewTmdbId() ?: imdb?.let { source.find(it, type) }
                ?.takeIf(::matches)?.tvPreviewTmdbId() ?: return@withTimeoutOrNull null
            source.detail(type, id).takeIf { matches(it) && it.tvPreviewTmdbId() == id }?.trailerId()
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    } ?: saved
}

// Keep a single player and the poster focus while the window changes size.
internal class TvPreviewControls {
    var full by mutableStateOf(false)
    var started by mutableStateOf(false)
    var web: WebView? = null
    var nativePlayer: Player? = null

    fun key(event: KeyEvent): Boolean {
        if (!started) return false
        val play = event.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || event.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY
        if (!full && !play) return false
        if (event.keyCode == KeyEvent.KEYCODE_BACK) return false // BackHandler owns the release.
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            when {
                !full -> full = true
                event.keyCode == KeyEvent.KEYCODE_MEDIA_STOP -> full = false
                play || event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER ->
                    nativePlayer?.let { it.playWhenReady = !it.playWhenReady }
                        ?: web?.evaluateJavascript("if(window.player && player.getPlayerState){if(player.getPlayerState()==1)player.pauseVideo();else player.playVideo();}", null)
                event.keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE -> nativePlayer?.pause() ?: web?.evaluateJavascript("if(window.player)player.pauseVideo();",null)
                else -> return event.keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT || event.keyCode == KeyEvent.KEYCODE_MENU
            }
        }
        return play || event.keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER ||
            event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE ||
            event.keyCode == KeyEvent.KEYCODE_MEDIA_STOP || event.keyCode == KeyEvent.KEYCODE_MENU
    }
}

private class TrailerPosition(val full: Boolean) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection,
        popupContentSize: IntSize): IntOffset = if (full) IntOffset.Zero else anchorBounds.topLeft
}

@Composable
internal fun TvPreviewTrailer(item: MediaItem, modifier: Modifier, sound: Boolean,
    controls: TvPreviewControls, owner: String?, language: String, allowYouTube: Boolean) {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    if (lifecycle != Lifecycle.State.RESUMED || !LocalWindowInfo.current.isWindowFocused) return
    val waitMs = rememberTvPreviewDelay(owner)
    val focusedAt = remember(waitMs) { android.os.SystemClock.elapsedRealtime() }
    var visible by remember { mutableStateOf(false) }
    BoxWithConstraints(modifier.onGloballyPositioned { coordinates ->
        val bounds = coordinates.boundsInWindow()
        visible = bounds.width >= coordinates.size.width * .95f && bounds.height >= coordinates.size.height * .95f
    }) {
        if (!visible || maxWidth < minimumPlayerSize || maxHeight < minimumPlayerSize) return@BoxWithConstraints
        val library: ServerLibrary = koinInject()
        val repository: MetadataRepository = koinInject()
        val latest by rememberUpdatedState(item)
        var route by remember(waitMs) { mutableStateOf<ServerLibraryPlayback?>(null) }
        var video by remember(waitMs) { mutableStateOf<String?>(null) }
        var tryYouTube by remember(waitMs) { mutableStateOf(false) }
        var due by remember(waitMs) { mutableStateOf(waitMs == 0) }
        LaunchedEffect(focusedAt, waitMs) {
            delay((focusedAt + waitMs - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L))
            due = true
        }
        LaunchedEffect(waitMs, focusedAt) {
            fun until(ms: Long) = (focusedAt + ms - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            // Pass over transient posters without contacting any provider.
            delay(until(minOf(300L, waitMs.toLong())))
            val title = withCachedTvBrowsePreviewEnrichment(latest)
            val local = async(Dispatchers.IO) {
                try {
                    withTimeoutOrNull(5_000) { library.previewTrailer(title)?.takeIf { it.validPreviewOrigin() } }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }
            // Resolve only the localized metadata in parallel. Give the
            // embedded player time to initialize without playing early.
            val fallback = if (allowYouTube) async(Dispatchers.IO) {
                resolveTvTrailer(title, RepositoryTvPreviewLookup(repository), preferLocalized = true)
            } else null
            delay(until(waitMs - 1_600L))
            // Give fast servers precedence, including for the immediate option.
            // A stalled server must not hold up an already resolved fallback.
            val preferred = if (local.isCompleted || fallback == null) local.await()
                else withTimeoutOrNull(until(1_000L)) { local.await() }
            if (preferred != null || fallback == null) {
                fallback?.cancel()
                route = preferred
            } else {
                kotlinx.coroutines.selects.select<Unit> {
                    local.onAwait { result ->
                        if (result != null) {
                            fallback.cancel()
                            route = result
                        } else video = fallback.await()
                    }
                    fallback.onAwait { result ->
                        if (result != null) {
                            local.cancel()
                            video = result
                        } else route = local.await()
                    }
                }
            }
        }
        LaunchedEffect(tryYouTube, waitMs) {
            if (tryYouTube && allowYouTube) {
                val title = withCachedTvBrowsePreviewEnrichment(latest)
                video = withContext(Dispatchers.IO) {
                    resolveTvTrailer(title, RepositoryTvPreviewLookup(repository), preferLocalized = true)
                }
            }
        }
        val server = route
        val id = video
        if (server == null && id == null) return@BoxWithConstraints
        if (server != null && !due) return@BoxWithConstraints
        LaunchedEffect(server, id, controls.started, due) {
            val elapsed = android.os.SystemClock.elapsedRealtime() - focusedAt
            val stage = if (controls.started) "playing" else if (due) "opening" else "preparing"
            val source = if (server != null) "server" else "youtube"
            android.util.Log.i("TvPreview", "inline $stage source=$source delayMs=$waitMs elapsedMs=$elapsed")
        }
        LaunchedEffect(server, id, due) {
            if (!due) return@LaunchedEffect
            delay(if (server != null) 10_000 else 16_000)
            if (!controls.started) {
                route = null
                video = null
                if (server != null) tryYouTube = allowYouTube
            }
        }
        DisposableEffect(controls, server, id) {
            onDispose { controls.started = false; controls.full = false; controls.web = null }
        }
        BackHandler(controls.full) { controls.full = false }
        com.torve.android.tv.ImmediateBackHandler(controls.full) { controls.full = false }
        val full = controls.full
        val window = LocalConfiguration.current
        val width = if (full) window.screenWidthDp.dp else maxWidth
        val height = if (full) window.screenHeightDp.dp else maxHeight
        val placement = remember(full) { TrailerPosition(full) }
        Popup(popupPositionProvider = placement,
            properties = PopupProperties(focusable = false, clippingEnabled = false)) {
            val frame = Modifier.requiredSize(width, height)
                .clip(RoundedCornerShape(if (full) 0.dp else 13.dp))
                .testTag("tv.preview.trailer").focusProperties { canFocus = false }
            if (server != null) {
                NativeTrailer(server, controls, sound, language, full, frame, allowYouTube) { failed ->
                    if (failed && !controls.started) tryYouTube = allowYouTube
                    route = null
                }
            } else if (id != null) {
                ReplayYouTubeEmbed(
                    videoId = id, modifier = frame, inlinePreview = true, mutedPreview = !sound, onReady = {},
                    showInlinePlayer = due,
                    onState = { state -> when (state) {
                        1 -> controls.started = true
                        0 -> video = null
                    } },
                    onError = { video = null },
                    onViewReady = { web ->
                        controls.web = web
                        web.isFocusableInTouchMode = false
                        web.isFocusable = false
                        web.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    },
                )
            }
        }
    }
}

private fun ServerLibraryPlayback.validPreviewOrigin(): Boolean {
    val target = URI(url)
    return target.scheme in setOf("https", "http") && !target.host.isNullOrBlank() && target.userInfo == null &&
        (sameWebDavOrigin(URI(connection.url), target) || (target.scheme == "https" && requestHeadersForPlayer().isEmpty()))
}

// Preserve narrow originals and show the whole frame in full screen. Fill modern preview cards.
internal fun previewScale(aspect: Float, frame: Float, full: Boolean): Pair<Float, Float> {
    if (aspect <= 0f || frame <= 0f) return 1f to 1f
    val fill = !full && aspect >= 1.55f
    return if ((aspect > frame) == fill) aspect / frame to 1f else 1f to frame / aspect
}

@Composable
private fun NativeTrailer(route: ServerLibraryPlayback, controls: TvPreviewControls, sound: Boolean,
    language: String, full: Boolean, modifier: Modifier, allowFallback: Boolean, finish: (Boolean) -> Unit) {
    var surface by remember { mutableStateOf<TextureView?>(null) }
    var aspect by remember { mutableFloatStateOf(0f) }
    val opacity by animateFloatAsState(if (controls.started) 1f else 0f, tween(240), label = "Trailer fade")
    AndroidView(
        modifier = modifier.alpha(opacity).background(Color.Black),
        factory = { context -> TextureView(context).also { surface = it } },
        update = { view ->
            val ratio = aspect
            view.post {
                if (view.width <= 0 || view.height <= 0) return@post
                val (x, y) = previewScale(ratio, view.width.toFloat() / view.height, full)
                view.setTransform(Matrix().apply { setScale(x, y, view.width / 2f, view.height / 2f) })
            }
        },
    )
    val view = surface ?: return
    DisposableEffect(route, view) {
        val factory = OriginBoundDataSource.Factory(route.url, route.requestHeadersForPlayer())
        val source = DefaultMediaSourceFactory(factory)
        // A server extra can point outside its authenticated origin. Keep the
        // origin check and move on immediately instead of retrying a preview.
        if (allowFallback) source.setLoadErrorHandlingPolicy(
            androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy(0),
        )
        val player = ExoPlayer.Builder(view.context).setMediaSourceFactory(source).build()
        controls.nativePlayer = player
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.height > 0) aspect = size.width * size.pixelWidthHeightRatio / size.height
            }
            override fun onRenderedFirstFrame() { controls.started = true }
            override fun onPlayerError(error: PlaybackException) { finish(true) }
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) finish(false) }
        }
        player.addListener(listener)
        player.setVideoTextureView(view)
        player.volume = if (sound) 1f else 0f
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguages(language, "en")
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        player.setMediaItem(androidx.media3.common.MediaItem.fromUri(route.url))
        player.prepare()
        player.playWhenReady = true
        onDispose {
            player.removeListener(listener)
            player.clearVideoTextureView(view)
            player.release()
            if (controls.nativePlayer === player) controls.nativePlayer = null
        }
    }
}
