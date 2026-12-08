package com.torve.android.ui.detail

import android.app.Activity
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Build
import android.view.WindowManager.LayoutParams
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.torve.android.R
import com.torve.android.device.DeviceFormFactor
import com.torve.android.remote.TorveRemoteDialog
import com.torve.android.ui.community.parityLabel
import com.torve.android.ui.replays.ReplayYouTubeBrowser
import com.torve.android.ui.replays.ReplayYouTubeEmbed
import com.torve.android.util.findActivity
import kotlinx.coroutines.delay

@Composable
internal fun rememberTrailerOrientation(): TrailerOrientation {
    val context = LocalContext.current
    val activity = context.findActivity().takeUnless { DeviceFormFactor.isTv(context) }
    val orientation = remember(activity) { TrailerOrientation(activity) }
    DisposableEffect(orientation) { onDispose { orientation.release() } }
    return orientation
}

/** Keep the handset in portrait until the title surface that opened the trailer is left. */
internal class TrailerOrientation(private val activity: Activity?) {
    private var previousOrientation: Int? = null
    private var lastRequested: Int? = null

    fun enterFullscreen() {
        val activity = activity ?: return
        if (previousOrientation == null) previousOrientation = activity.requestedOrientation
        lastRequested = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    fun exitFullscreen() {
        val activity = activity ?: return
        if (lastRequested != ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE ||
            activity.requestedOrientation != lastRequested) return
        lastRequested = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }

    fun release() {
        val previous = previousOrientation ?: return
        val activity = activity ?: return
        if (activity.requestedOrientation == lastRequested) activity.requestedOrientation = previous
        previousOrientation = null
        lastRequested = null
    }
}

@Composable
internal fun TrailerPlayerDialog(youtubeKey: String, orientation: TrailerOrientation, onDismiss: () -> Unit) {
    val validKey = remember(youtubeKey) { youtubeKey.matches(Regex("[A-Za-z0-9_-]{11}")) }
    var ready by remember(youtubeKey) { mutableStateOf(false) }
    var playing by remember(youtubeKey) { mutableStateOf(false) }
    var useWatchPage by remember(youtubeKey) { mutableStateOf(false) }
    var fullscreen by remember(youtubeKey) { mutableStateOf(false) }

    if (useWatchPage) {
        val url = remember(youtubeKey) {
            Uri.parse("https://www.youtube.com/watch").buildUpon().appendQueryParameter("v", youtubeKey).build().toString()
        }
        ReplayYouTubeBrowser(
            url,
            trailerFullscreen = fullscreen,
            trailerOrientation = orientation,
            onTrailerFullscreenChange = { fullscreen = it },
            onDismiss = onDismiss,
        )
        return
    }

    LaunchedEffect(youtubeKey, validKey, ready) {
        if (validKey && !ready) {
            delay(15_000)
            useWatchPage = true
        }
    }
    TrailerVideoDialog(fullscreen, { fullscreen = it }, onDismiss, orientation, canEnterFullscreen = validKey) {
        if (validKey) {
            ReplayYouTubeEmbed(
                youtubeKey,
                Modifier.fillMaxSize().testTag(if (playing) "detail.trailer.playing" else "detail.trailer.embed"),
                onReady = { ready = true },
                onState = { state ->
                    playing = state == 1
                    if (state == 0) onDismiss()
                },
                onError = { useWatchPage = true },
            )
        } else {
            Text(parityLabel("This video is no longer available"), Modifier.padding(16.dp), color = Color.White)
        }
    }
}

@Composable
internal fun TrailerVideoDialog(
    fullscreen: Boolean,
    onFullscreenChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    orientation: TrailerOrientation,
    canEnterFullscreen: Boolean = true,
    content: @Composable () -> Unit,
) {
    val closeOrExit = { if (fullscreen) onFullscreenChange(false) else onDismiss() }
    TorveRemoteDialog(
        onDismissRequest = closeOrExit,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false),
    ) {
        BackHandler(onBack = closeOrExit)
        if (fullscreen) TrailerFullscreenWindow(orientation)
        Box(Modifier.fillMaxSize().background(Color.Black).then(if (fullscreen) Modifier else Modifier.safeDrawingPadding())) {
            // Resize the existing player in place, keeping playback position on rotation.
            Box(Modifier.fillMaxSize().padding(top = if (fullscreen) 0.dp else 48.dp)) {
                content()
            }
            if (fullscreen) {
                Row(Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(12.dp)
                    .background(Color.Black.copy(alpha = 0.8f), RoundedCornerShape(12.dp)).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = closeOrExit, modifier = Modifier.testTag("detail.trailer.exitFullscreen")) {
                        Icon(Icons.Rounded.FullscreenExit, stringResource(R.string.common_back), tint = Color.White)
                    }
                    TextButton(onClick = onDismiss, modifier = Modifier.testTag("detail.trailer.closeFullscreen")) {
                        Text(stringResource(R.string.common_close), color = Color.White)
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically) {
                    if (canEnterFullscreen) {
                        IconButton(onClick = { onFullscreenChange(true) }, modifier = Modifier.testTag("detail.trailer.fullscreen")) {
                            Icon(Icons.Rounded.Fullscreen, parityLabel("Fullscreen"), tint = Color.White)
                        }
                    }
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close), color = Color.White) }
                }
            }
        }
    }
}

@Composable
private fun TrailerFullscreenWindow(orientation: TrailerOrientation) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    DisposableEffect(window, orientation) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val behavior = controller.systemBarsBehavior
        val bars = WindowInsetsCompat.Type.systemBars()
        val originalWidth = window.attributes.width
        val originalHeight = window.attributes.height
        val originalCutout = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) window.attributes.layoutInDisplayCutoutMode else null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else {
                    LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        }
        window.setLayout(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        orientation.enterFullscreen()
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(bars)
        onDispose {
            controller.show(bars)
            controller.systemBarsBehavior = behavior
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && originalCutout != null) {
                window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = originalCutout }
            }
            window.setLayout(originalWidth, originalHeight)
            orientation.exitFullscreen()
        }
    }
}
