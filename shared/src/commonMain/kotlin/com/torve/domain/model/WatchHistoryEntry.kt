package com.torve.domain.model

data class WatchHistoryEntry(
    val id: String,
    val mediaId: String,
    val mediaType: String,
    val title: String,
    val posterUrl: String?,
    val backdropUrl: String?,
    val watchedAt: Long,
    val durationWatchedMs: Long,
    val seasonNumber: Int?,
    val episodeNumber: Int?,
    val showTitle: String?,
    val isContentPlaceholder: Boolean = false,
)

/** Older Android builds wrote a timestamped history row as soon as the player opened. */
fun WatchHistoryEntry.isPlaybackStart(): Boolean {
    val suffix = if (seasonNumber != null && episodeNumber != null) "_s${seasonNumber}e${episodeNumber}" else ""
    return durationWatchedMs == 0L && id == "${mediaId}${suffix}_${watchedAt}"
}

fun WatchHistoryEntry.countsAsWatchedEpisode(): Boolean =
    seasonNumber != null && episodeNumber != null && !isPlaybackStart()
