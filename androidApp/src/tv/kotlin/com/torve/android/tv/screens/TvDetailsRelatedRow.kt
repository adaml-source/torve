package com.torve.android.tv.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import com.torve.android.tv.components.TvFocusPreviewGrid
import com.torve.android.tv.components.tvRailItemKey
import com.torve.android.tv.focus.TvFocusOrigin
import com.torve.android.tv.focus.TvScreenFocusHandle
import com.torve.android.ui.components.mediaItemLazyKey
import com.torve.domain.model.MediaItem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Save only the clicked title on this back stack entry. Requesters belong to the new composition. */
internal class RelatedReturn(private val savedKey: MutableState<String?>) {
    var pending by mutableStateOf(savedKey.value)
        private set
    fun open(item: MediaItem) { savedKey.value = item.tvRailItemKey() }
    fun finish() {
        if (savedKey.value == pending) savedKey.value = null
        pending = null
    }
}

@Composable
internal fun rememberRelatedReturn(screenId: String): RelatedReturn {
    val key = rememberSaveable(screenId) { mutableStateOf<String?>(null) }
    return remember(screenId) { RelatedReturn(key) }
}

@Composable
internal fun RestoreRelatedRow(
    target: RelatedReturn, active: Boolean, list: LazyListState, rowIndex: Int,
    items: List<MediaItem>, loading: Boolean, primary: FocusRequester,
) {
    val key = target.pending
    val hasTarget = key != null && items.any { it.tvRailItemKey() == key }
    LaunchedEffect(key, active, rowIndex, hasTarget, loading, items.isEmpty()) {
        if (!active || key == null) return@LaunchedEffect
        if (hasTarget) {
            list.scrollToComposedTvDetailsRow(rowIndex)
            return@LaunchedEffect
        }
        // Selection stubs arrive before recommendations. A removed or filtered title
        // must never redirect focus to a different poster at its old index.
        if (loading || items.isEmpty()) kotlinx.coroutines.delay(2500)
        list.scrollToItem(0)
        withFrameNanos { }
        runCatching { primary.requestFocus() }
        target.finish()
    }
}

@Composable
internal fun TvDetailsRelatedRow(
    items: List<MediaItem>, screenId: String, preview: Boolean, active: Boolean,
    target: RelatedReturn, rail: FocusRequester, onContentFocused: (FocusRequester) -> Unit,
    onExitUp: () -> Unit, onClick: (MediaItem) -> Unit,
) {
    val key = target.pending.takeIf { active }
    val index = items.indexOfFirst { it.tvRailItemKey() == key }
    val entry = remember { FocusRequester() }
    fun open(item: MediaItem) {
        target.open(item)
        onClick(item)
    }
    if (preview) {
        var handle by remember { mutableStateOf<TvScreenFocusHandle?>(null) }
        val register = remember { { value: TvScreenFocusHandle? -> handle = value } }
        TvFocusPreviewGrid(
            items = items, screenId = screenId, columns = 6, singleRow = true,
            railFocusRequester = rail, entryRequester = entry,
            modifier = Modifier.fillMaxWidth().height(430.dp), onContentFocused = onContentFocused,
            registerFocusHandle = register, onExitUp = onExitUp, onClick = ::open,
        )
        LaunchedEffect(handle, key, index) {
            val control = handle ?: return@LaunchedEffect
            if (key == null || index < 0) return@LaunchedEffect
            val origin = TvFocusOrigin(screenId, "$screenId:row:0", key, 0, index, "card",
                null, null, android.os.SystemClock.elapsedRealtime(), 0L, "related")
            control.requestRestore(origin, "related")
            withTimeoutOrNull(2000) { snapshotFlow { control.isOriginFocused(origin) }.first { it } }
            target.finish()
        }
    } else {
        val row = rememberLazyListState()
        LazyRow(
            state = row,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(start = 8.dp, end = 16.dp),
            modifier = Modifier.padding(bottom = 16.dp),
        ) {
            itemsIndexed(items, key = { i, item -> mediaItemLazyKey(item, i) }) { i, similar ->
                val requester = remember { FocusRequester() }
                TvSimilarCard(
                    item = similar,
                    modifier = Modifier.then(if (index == i) Modifier.focusRequester(entry) else Modifier)
                        .focusRequester(requester).onFocusChanged {
                            if (it.isFocused) onContentFocused(requester)
                        },
                    onClick = { open(similar) },
                )
            }
        }
        LaunchedEffect(key, index) {
            if (key == null || index < 0) return@LaunchedEffect
            if (row.layoutInfo.visibleItemsInfo.none { it.index == index }) row.scrollToItem(index)
            withFrameNanos { }
            runCatching { entry.requestFocus() }
            target.finish()
        }
    }
}
