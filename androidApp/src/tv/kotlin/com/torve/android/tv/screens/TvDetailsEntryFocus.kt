package com.torve.android.tv.screens

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

/** Episode entry and playback return own their focus; metadata must not focus Play afterwards. */
@Composable
internal fun TvDetailsPrimaryEntryFocus(
    contentId: String?,
    episodeEntry: Boolean,
    sourcePickerVisible: Boolean,
    playRequester: FocusRequester,
) {
    val window = LocalWindowInfo.current
    var assigned by rememberSaveable(contentId) { mutableStateOf(false) }
    LaunchedEffect(contentId, episodeEntry, sourcePickerVisible) {
        if (contentId == null || assigned || sourcePickerVisible) return@LaunchedEffect
        if (episodeEntry) {
            assigned = true
            return@LaunchedEffect
        }
        // A preloaded title can arrive before the window or its lazy hero is ready.
        // Retry only on entry. Progress changes must never take focus back.
        snapshotFlow { window.isWindowFocused }.first { it }
        repeat(5) {
            withFrameNanos { }
            if (!window.isWindowFocused) return@LaunchedEffect
            val requested = try {
                playRequester.requestFocus()
                true
            } catch (_: IllegalStateException) {
                false // The lazy action is not attached yet.
            }
            if (requested) {
                assigned = true
                return@LaunchedEffect
            }
        }
    }
}

/** The old empty layout can still be installed when asynchronously loaded metadata arrives. */
internal suspend fun LazyListState.scrollToComposedTvDetailsRow(index: Int, animate: Boolean = false) {
    snapshotFlow { layoutInfo.totalItemsCount }.first { it > index }
    if (animate) animateScrollToItem(index) else requestScrollToItem(index)
    withFrameNanos { }
}

/** Move Down to a control in a lazy detail row, scrolling it into place if needed. */
@Composable
internal fun Modifier.tvDetailsRowEntry(
    listState: LazyListState,
    rowIndex: Int,
    scope: CoroutineScope,
    reduceMotion: Boolean = false,
    direction: Key = Key.DirectionDown,
    destinationRequester: () -> FocusRequester?,
): Modifier {
    val transition = remember(listState) { mutableStateOf<Job?>(null) }
    return onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        if (event.key != direction || rowIndex < 0) {
            transition.value?.cancel()
            return@onPreviewKeyEvent false
        }
        val requester = destinationRequester()
        if (listState.layoutInfo.visibleItemsInfo.any { it.index == rowIndex } && requester != null &&
            runCatching { requester.requestFocus() }.isSuccess
        ) {
            transition.value?.cancel()
            return@onPreviewKeyEvent true
        }
        if (transition.value?.isActive != true) {
            transition.value = scope.launch {
                listState.scrollToComposedTvDetailsRow(rowIndex, animate = !reduceMotion)
                destinationRequester()?.let { runCatching { it.requestFocus() } }
            }
        }
        true
    }
}
