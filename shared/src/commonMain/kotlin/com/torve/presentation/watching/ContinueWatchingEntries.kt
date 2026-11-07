package com.torve.presentation.watching

import com.torve.domain.model.*

data class ContinueWatchingEntry(
    val item: MediaItem,
    val season: Int? = null,
    val episode: Int? = null,
    val progressPercent: Float? = null,
    val positionMs: Long? = null,
    val activityAt: Long = 0,
    val remainingAired: Int = 0,
)

/** An unfinished file and a started series' next unwatched episode belong to the same rail. */
fun continueWatchingEntries(progress: List<WatchProgress>, upNext: List<WatchingEpisode>,
    hiddenKeys: Set<String> = emptySet()): List<ContinueWatchingEntry> {
    val entries = progress.filter { !it.isContentPlaceholder && it.mediaId.isCatalogPlaybackIdentity() &&
        it.positionMs > 0 && !it.isWatched() }.map { value ->
        ContinueWatchingEntry(MediaItem(value.mediaId, tmdbId = value.mediaId.extractTmdbIdOrNull(),
            imdbId = value.mediaId.extractImdbIdOrNull(), type = value.mediaType, title = value.showTitle ?: value.title,
            posterUrl = value.posterUrl, backdropUrl = value.backdropUrl), value.seasonNumber, value.episodeNumber,
            value.progressPercent, value.positionMs, value.updatedAt)
    }.toMutableList()
    upNext.filter { it.started || it.resume }.forEach { next ->
        val aliases = next.show.continueWatchingIdentityKeys()
        val matches = entries.filter { it.item.continueWatchingIdentityKeys().any(aliases::contains) }
        // A freshly saved playback position wins over a schedule that has not refreshed yet.
        if (matches.none { it.activityAt > next.activityAt }) {
            entries.removeAll(matches.toSet())
            entries += ContinueWatchingEntry(next.show, next.season, next.episode.episodeNumber,
                next.progressPercent, next.positionMs, next.activityAt, next.remainingAired)
        }
    }
    return entries.filterNot { it.item.isHiddenFromContinueWatching(hiddenKeys) }
        .sortedByDescending { it.activityAt }
}
