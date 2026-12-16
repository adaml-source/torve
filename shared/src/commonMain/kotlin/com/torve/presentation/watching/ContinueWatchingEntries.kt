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
    // Index every identity once. One schedule can join several older bookmarks.
    class Row(val entry: ContinueWatchingEntry, val aliases: Set<String>)
    val entries = linkedSetOf<Row>()
    val byAlias = mutableMapOf<String, MutableSet<Row>>()
    fun add(entry: ContinueWatchingEntry, aliases: Set<String> = entry.item.continueWatchingIdentityKeys()) {
        val row = Row(entry, aliases)
        entries += row
        aliases.forEach { byAlias.getOrPut(it) { mutableSetOf() }.add(row) }
    }
    progress.filter { !it.isContentPlaceholder && it.mediaId.isCatalogPlaybackIdentity() &&
        it.positionMs > 0 && !it.isWatched() }.forEach { value ->
        add(ContinueWatchingEntry(MediaItem(value.mediaId, tmdbId = value.mediaId.extractTmdbIdOrNull(),
            imdbId = value.mediaId.extractImdbIdOrNull(), type = value.mediaType, title = value.showTitle ?: value.title,
            posterUrl = value.posterUrl, backdropUrl = value.backdropUrl), value.seasonNumber, value.episodeNumber,
            value.progressPercent, value.positionMs, value.updatedAt))
    }
    upNext.filter { it.started || it.resume }.forEach { next ->
        val aliases = next.show.continueWatchingIdentityKeys()
        val matches = aliases.flatMapTo(mutableSetOf()) { byAlias[it].orEmpty() }
        // A freshly saved playback position wins over a schedule that has not refreshed yet.
        if (matches.none { it.entry.activityAt > next.activityAt }) {
            for (row in matches) {
                entries.remove(row)
                row.aliases.forEach { byAlias[it]?.remove(row) }
            }
            add(ContinueWatchingEntry(next.show, next.season, next.episode.episodeNumber,
                next.progressPercent, next.positionMs, next.activityAt, next.remainingAired), aliases)
        }
    }
    return entries.filterNot { it.aliases.any(hiddenKeys::contains) }.map { it.entry }
        .sortedByDescending { it.activityAt }
}
