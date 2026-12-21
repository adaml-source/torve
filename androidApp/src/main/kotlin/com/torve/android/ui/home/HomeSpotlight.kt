package com.torve.android.ui.home

import com.torve.domain.model.MediaItem
import com.torve.presentation.watching.ContinueWatchingEntry

/** Only the promotional pages are limited. Keep every queue and watchlist entry intact. */
internal fun homeSpotlight(discovery: List<MediaItem>, queue: List<ContinueWatchingEntry>): List<MediaItem> {
    fun key(item: MediaItem) = item.type to (item.tmdbId?.toString() ?: item.id)
    val playing = queue.mapTo(hashSetOf()) { key(it.item) }
    return discovery.asSequence()
        .filter { !it.isStubDetail && !it.isContentPlaceholder && !it.backdropUrl.isNullOrBlank() }
        .filter { key(it) !in playing }
        .distinctBy(::key)
        .take(4).toList()
}
