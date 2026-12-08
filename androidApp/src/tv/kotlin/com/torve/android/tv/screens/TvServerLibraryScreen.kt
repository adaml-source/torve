package com.torve.android.tv.screens

import androidx.compose.runtime.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalWindowInfo
import com.torve.android.tv.focus.TvFocusOrigin
import com.torve.android.tv.focus.TvScreenFocusHandle
import com.torve.android.ui.watchlist.ServerLibraryScreen
import com.torve.domain.model.MediaItem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Keeps the focused server control through player and actor navigation. */
@Composable internal fun TvServerLibraryScreen(rail: FocusRequester, autoFocus: Boolean,
    onFirst: (FocusRequester) -> Unit, onFocused: (FocusRequester) -> Unit,
    register: (TvScreenFocusHandle?) -> Unit, onSetup: () -> Unit,
    onPerson: (Int) -> Unit, onPlay: (String, String, MediaItem?) -> Unit) {
    var last by remember { mutableStateOf<FocusRequester?>(null) }
    val scope = rememberCoroutineScope()
    val window = LocalWindowInfo.current
    val handle = remember {
        TvScreenFocusHandle(captureFocusedOrigin = {
            last?.let { TvFocusOrigin("server_libraries", "content", "last", -1, -1, "control", null, null, System.currentTimeMillis(), 0, "server navigation") }
        }, requestRestore = { _, _ -> scope.launch {
            snapshotFlow { window.isWindowFocused }.first { it }; withFrameNanos { }; runCatching { last?.requestFocus() }
        } })
    }
    DisposableEffect(handle) { register(handle); onDispose { register(null) } }
    ServerLibraryScreen(tv = true, railFocusRequester = rail, shouldAutoFocus = autoFocus,
        onSetup = onSetup, onPerson = onPerson, onPlay = onPlay,
        onFirstContentRequester = { if (last == null) last = it; onFirst(it) },
        onContentFocused = { last = it; onFocused(it) })
}
