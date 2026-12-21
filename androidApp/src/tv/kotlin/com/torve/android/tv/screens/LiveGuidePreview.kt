package com.torve.android.tv.screens

import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Brush
import androidx.media3.common.VideoSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.torve.android.player.ExoPlayerEngine
import com.torve.android.tv.components.tvSettingsLabel as localizedUiText
import com.torve.android.ui.player.ActivePlaybackState
import com.torve.data.profile.FamilyControls
import com.torve.domain.model.Channel
import kotlinx.coroutines.delay
import org.koin.compose.koinInject

/** A short-lived tune, independent of watch history, retained playback and the full-screen session. */
internal class GuideTuner {
    private var engine: ExoPlayerEngine? = null
    fun attach(next: ExoPlayerEngine) {
        stop()
        engine = next
    }
    fun stop(owner: ExoPlayerEngine? = engine) {
        if (owner == null || owner !== engine) return
        engine = null
        owner.release()
    }
}

@Composable
internal fun LiveGuidePreview(
    station: Channel, muted: Boolean, tuner: GuideTuner, modifier: Modifier,
    family: FamilyControls = koinInject(),
) {
    val context = LocalContext.current.applicationContext
    val policy by family.state.collectAsState()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val request = remember(station) { station.toLivePlaybackRequest(null) }
    if (lifecycle != Lifecycle.State.RESUMED || !policy.loaded || !family.playbackAllowed(station.url) ||
        ActivePlaybackState.session != null || ActivePlaybackState.isFullScreenPlayerVisible ||
        !request.url.startsWith("http://", true) && !request.url.startsWith("https://", true)) return

    key(station.playlistId, request, policy.activeProfileId) {
        var settled by remember { mutableStateOf(false) }
        var ready by remember { mutableStateOf(false) }
        var pictureAspect by remember { mutableFloatStateOf(16f / 9f) }
        var failed by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            delay(1100L)
            settled = true
            delay(12_000L)
            if (!ready) failed = true
        }
        if (settled && !failed) {
            val engine = remember { ExoPlayerEngine(context) }
            val video = remember { TextureView(context).apply { isFocusable = false; isClickable = false } }
            DisposableEffect(engine) {
                val listener = object : Player.Listener {
                    override fun onVideoSizeChanged(videoSize: VideoSize) {
                        val aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                        if (aspect in .5f..3f) pictureAspect = aspect
                    }
                    override fun onRenderedFirstFrame() { ready = true }
                    override fun onPlayerError(error: PlaybackException) { failed = true }
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_ENDED) failed = true
                    }
                }
                tuner.attach(engine)
                try {
                    engine.setLiveBufferSize(8_000)
                    engine.initialize()
                    val player = requireNotNull(engine.getExoPlayer())
                    player.addListener(listener)
                    player.volume = if (muted) 0f else 1f
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setMaxVideoSize(854, 480).build()
                    player.setVideoTextureView(video)
                    if (request.headers.isNotEmpty()) engine.setNextRequestHeaders(request.headers)
                    engine.play(request.url)
                } catch (_: Exception) {
                    failed = true
                }
                onDispose {
                    engine.getExoPlayer()?.removeListener(listener)
                    tuner.stop(engine)
                }
            }
            SideEffect { engine.getExoPlayer()?.volume = if (muted) 0f else 1f }
            val opacity by animateFloatAsState(if (ready) 1f else 0f, tween(280), label = "Live video")
            GuideBackdrop(modifier.alpha(opacity)) {
                // Use the display aspect (including anamorphic SD broadcasts), never stretch the picture.
                BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    AndroidView(factory = { video }, modifier = Modifier.requiredSize(
                        maxOf(maxWidth, maxHeight * pictureAspect), maxOf(maxHeight, maxWidth / pictureAspect)))
                }
            }
            if (ready) Box(modifier.padding(start = 16.dp, bottom = 10.dp), contentAlignment = Alignment.BottomStart) {
                LiveText(localizedUiText(if (muted) "Live · Muted" else "Live"), 11, Color.White,
                    Modifier.alpha(opacity), true)
            }
        }
    }
}

/** Draw outside the metadata row, behind the two bars. The listing viewport never changes size. */
@Composable
internal fun GuideBackdrop(modifier: Modifier, content: @Composable () -> Unit) {
    Box(modifier.requiredHeight(182.dp).clipToBounds().background(liveBase)) {
        content()
        Box(Modifier.matchParentSize()
            .background(Brush.horizontalGradient(0f to liveBase, .12f to liveBase.copy(alpha = .92f),
                .39f to liveBase.copy(alpha = .27f), .68f to Color.Transparent))
            .background(Brush.verticalGradient(0f to liveBase, .16f to liveBase.copy(alpha = .76f),
                .32f to Color.Transparent, .62f to Color.Transparent, .78f to liveBase.copy(alpha = .58f),
                .91f to liveBase.copy(alpha = .96f), 1f to liveBase)))
    }
}
