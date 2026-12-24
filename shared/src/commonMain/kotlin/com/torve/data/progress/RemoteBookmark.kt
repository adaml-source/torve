package com.torve.data.progress

import com.torve.db.TorveDatabase
import com.torve.domain.integrations.RemoteWatchState
import com.torve.domain.model.MediaType
import com.torve.domain.model.WatchProgress

/** Keep the reported revision and local artwork. A network response is not a new local play. */
internal fun TorveDatabase.applyRemoteBookmark(
    activeOwner: String?,
    expected: WatchProgress,
    report: RemoteWatchState,
): Boolean = transactionWithResult {
    if (activeOwner == null || !report.matches(activeOwner, expected)) return@transactionWithResult false
    val current = torveQueries.getProgress(activeOwner, expected.mediaId).executeAsOneOrNull()
        ?: return@transactionWithResult false
    if (current.updated_at != expected.updatedAt || current.position_ms != expected.positionMs ||
        current.duration_ms != expected.durationMs || MediaType.fromString(current.media_type) != expected.mediaType ||
        current.season_number != expected.seasonNumber?.toLong() || current.episode_number != expected.episodeNumber?.toLong()
    ) return@transactionWithResult false
    torveQueries.upsertProgress(activeOwner, current.media_id, current.media_type, current.title,
        current.poster_url, current.backdrop_url, report.positionMs, current.duration_ms,
        current.season_number, current.episode_number, current.show_title, report.reportedAtMs)
    true
}
