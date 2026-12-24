package com.torve.android.tv

import android.view.KeyEvent
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.window.DialogProperties
import com.torve.android.remote.TorveRemoteDialog
import com.torve.android.ui.replays.ReplayYouTubeEmbed
import kotlinx.coroutines.delay

/** A single full-screen trailer. The underlying row retains its focus and scroll position. */
@Composable
internal fun TvMenuTrailer(videoId: String, onClose: () -> Unit, onUnavailable: () -> Unit) {
    val close by rememberUpdatedState(onClose)
    val fallback by rememberUpdatedState(onUnavailable)
    var started by remember(videoId) { mutableStateOf(false) }
    var failed by remember(videoId) { mutableStateOf(false) }
    LaunchedEffect(videoId, failed) {
        if (!failed) delay(20_000)
        if (failed || !started) fallback()
    }
    TorveRemoteDialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val focus = remember { FocusRequester() }
        var player by remember(videoId) { mutableStateOf<WebView?>(null) }
        // Let the window take the remote before the browser starts, so Back works at once.
        var focused by remember { mutableStateOf(false) }
        Box(
            Modifier.fillMaxSize().background(Color.Black).testTag("tv.menu.trailer")
                .focusRequester(focus)
                .onPreviewKeyEvent { event ->
                    val key = event.nativeKeyEvent
                    if (key.keyCode == KeyEvent.KEYCODE_BACK) {
                        if (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) close()
                        return@onPreviewKeyEvent true
                    }
                    val command = when (key.keyCode) {
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ->
                            "player.getPlayerState()===1?player.pauseVideo():player.playVideo()"
                        KeyEvent.KEYCODE_MEDIA_PLAY -> "player.playVideo()"
                        KeyEvent.KEYCODE_MEDIA_PAUSE -> "player.pauseVideo()"
                        KeyEvent.KEYCODE_MEDIA_STOP -> null
                        else -> return@onPreviewKeyEvent false
                    }
                    if (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) {
                        if (command == null) close()
                        else player?.evaluateJavascript("if(window.player && player.getPlayerState){$command;}", null)
                    }
                    true
                }.focusable(),
        ) {
            if (focused) ReplayYouTubeEmbed(
                videoId, Modifier.fillMaxSize(), trailer = true, onReady = {},
                onState = { state ->
                    when (state) {
                        1, 2 -> started = true
                        0 -> close()
                    }
                },
                onError = { failed = true },
                onViewReady = {
                    player = it
                    // The page must never hold the remote's focus.
                    it.isFocusableInTouchMode = false
                    it.isFocusable = false
                    it.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                },
            )
        }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            focus.requestFocus()
            withFrameNanos { }
            focused = true
        }
    }
}
