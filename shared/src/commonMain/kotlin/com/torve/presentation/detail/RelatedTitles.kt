package com.torve.presentation.detail

import com.torve.domain.model.MediaItem
import kotlinx.coroutines.CancellationException

/** Enough titles to fill the More Like This row. */
internal const val RELATED_TITLES_WANTED = 12

/**
 * Titles that viewers of this one also watched come first. The similar list only matches keywords and
 * genres, which often returns unrelated films, so it just fills up a short row.
 */
suspend fun relatedTitles(
    recommended: suspend () -> List<MediaItem>,
    similar: suspend () -> List<MediaItem>,
): List<MediaItem> {
    val first = orEmpty(recommended)
    return if (first.size >= RELATED_TITLES_WANTED) first else first + orEmpty(similar)
}

private suspend fun orEmpty(load: suspend () -> List<MediaItem>): List<MediaItem> = try {
    load()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    emptyList()
}
