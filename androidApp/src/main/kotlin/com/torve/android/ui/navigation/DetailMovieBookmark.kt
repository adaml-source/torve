package com.torve.android.ui.navigation

import com.torve.domain.model.MediaType
import com.torve.presentation.detail.DetailUiState
import com.torve.presentation.detail.primaryPlaybackTarget

/** Read the latest bookmark after source resolution, scoped to this signed-in catalogue movie. */
internal fun DetailUiState.detailMovieStartMs(
    catalogueId: Int,
    detailOwner: String?,
    currentOwner: String?,
    season: Int?,
    episode: Int?,
): Long? {
    // Null cancels stale source resolution. Zero is a valid start for a new movie.
    if (!detailOwner.isNullOrBlank() && detailOwner != currentOwner) return null
    if (detailOwner.isNullOrBlank() || season != null || episode != null) return 0L
    val movie = mediaItem ?: return 0L
    if (catalogueId <= 0 || movie.tmdbId != catalogueId || movie.type != MediaType.MOVIE || movie.id.isBlank()) return 0L
    val saved = watchProgress ?: return 0L
    if (saved.mediaId != movie.id || saved.mediaType != MediaType.MOVIE ||
        saved.seasonNumber != null || saved.episodeNumber != null
    ) return 0L
    return primaryPlaybackTarget.positionMs?.takeIf { it in 1 until saved.durationMs } ?: 0L
}
