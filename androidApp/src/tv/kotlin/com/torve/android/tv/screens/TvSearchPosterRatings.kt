package com.torve.android.tv.screens

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import com.torve.domain.model.MediaItem
import com.torve.android.tv.components.TvVisiblePosterRatingsEffect
import com.torve.android.tv.components.tvVisiblePosterRatingTargets

internal fun tvSearchVisibleRatingTargets(items: List<MediaItem>, visibleKeys: List<String>,
    attemptedAt: Map<String, Long>, now: Long): List<MediaItem> {
    return tvVisiblePosterRatingTargets(items, visibleKeys, attemptedAt, now, MediaItem::tvSearchStableKey)
}

/** Cover the viewport after scrolling settles, without fetching the entire catalogue. */
@Composable
internal fun TvSearchPosterRatingsEffect(items: List<MediaItem>, grid: LazyGridState,
    scopeKey: Any?, onEnriched: (List<MediaItem>) -> Unit) {
    val visibleKeys by remember(grid) {
        derivedStateOf { grid.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String } }
    }
    TvVisiblePosterRatingsEffect(items, visibleKeys, scopeKey, MediaItem::tvSearchStableKey, onEnriched)
}
