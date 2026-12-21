package com.torve.android.tv.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import com.torve.android.ui.detail.DetailArtwork
import com.torve.android.ui.detail.DetailArtworkBackground
import com.torve.android.ui.detail.DetailArtworkColors
import com.torve.android.ui.theme.Obsidian

/** Artwork follows the measured foreground so logos or large text cannot
 * squeeze action labels out of the header. Series stay compact when they fit. */
@Composable
internal fun TvDetailsHeroLayout(
    isSeries: Boolean,
    background: @Composable BoxScope.() -> Unit = {},
    foreground: @Composable ColumnScope.() -> Unit,
) {
    Box(Modifier.fillMaxWidth()) {
        background()
        Column(
            modifier = Modifier.fillMaxWidth()
                .heightIn(min = if (isSeries) 250.dp else 330.dp)
                .padding(horizontal = 24.dp, vertical = if (isSeries) 16.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(if (isSeries) 8.dp else 10.dp, Alignment.Bottom),
            content = foreground,
        )
    }
}

@Composable
internal fun TvDetailsArtworkLayer(
    url: String?,
    listState: LazyListState,
    useArtworkColors: Boolean,
    modifier: Modifier = Modifier,
) {
    var colors by remember(url) { mutableStateOf<DetailArtworkColors?>(null) }
    BoxWithConstraints(modifier) {
        if (useArtworkColors) DetailArtworkBackground(Obsidian, colors, Modifier.matchParentSize())
        DetailArtwork(
            url = url,
            modifier = Modifier.fillMaxWidth().height(maxHeight),
            widescreen = true,
            artworkLayer = {
                val hero = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == 0 }
                val heroHeight = (hero?.size?.toFloat() ?: size.height).coerceAtLeast(1f)
                val scroll = if (listState.firstVisibleItemIndex == 0) listState.firstVisibleItemScrollOffset else heroHeight.toInt()
                translationY = -scroll * .28f
                alpha = (1f - scroll / heroHeight).coerceIn(0f, 1f)
            },
            onColors = if (useArtworkColors) { palette -> colors = palette } else null,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TvDetailsScrollViewport(
    listState: LazyListState,
    contentPadding: PaddingValues,
    reduceMotion: Boolean = false,
    seasonControlsHaveFocus: () -> Boolean = { false },
    content: LazyListScope.(Modifier) -> Unit,
) {
    val headerFocused = remember(listState) { mutableStateOf(false) }
    val ordinaryScroll = LocalBringIntoViewSpec.current
    val currentSeasonFocus by rememberUpdatedState(seasonControlsHaveFocus)
    val scroll = remember(headerFocused, ordinaryScroll) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                if (headerFocused.value || currentSeasonFocus()) {
                    return when {
                        offset < 0f -> offset
                        offset + size > containerSize -> offset + size - containerSize
                        else -> 0f
                    }
                }
                return ordinaryScroll.calculateScrollDistance(offset, size, containerSize)
            }
        }
    }
    LaunchedEffect(listState, headerFocused.value || currentSeasonFocus(), reduceMotion) {
        if (!headerFocused.value && !currentSeasonFocus()) return@LaunchedEffect
        withFrameNanos { }
        if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
            if (reduceMotion) listState.scrollToItem(0) else listState.animateScrollToItem(0)
        }
    }
    val headerFocus = Modifier.onFocusChanged { headerFocused.value = it.hasFocus }.focusGroup()
    CompositionLocalProvider(LocalBringIntoViewSpec provides scroll) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(bottom = 38.dp), contentPadding = contentPadding) {
            content(headerFocus)
        }
    }
}
