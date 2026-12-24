package com.torve.android.ui.navigation

import com.torve.domain.model.MediaType
import com.torve.presentation.detail.DetailUiState
import com.torve.presentation.detail.primaryPlaybackTarget

internal fun DetailUiState.guestMoviePresentation(guestExtensionMovie: Boolean): DetailUiState {
    if (!guestExtensionMovie) return this
    val movie = mediaItem ?: return this
    val saved = watchProgress ?: return this
    return if (movie.type == MediaType.MOVIE &&
        (saved.mediaType != MediaType.MOVIE || saved.mediaId != movie.id ||
            saved.seasonNumber != null || saved.episodeNumber != null ||
            saved.title.isBlank() || !saved.title.trim().equals(movie.title.trim(), ignoreCase = true))
    ) copy(watchProgress = null) else this
}

/** This route displays local progress for a provider movie with no catalogue ID. */
internal fun DetailUiState.guestExtensionStartMs(
    seedId: String?,
    isGuest: Boolean,
    season: Int?,
    episode: Int?,
): Long {
    if (!isGuest || seedId.isNullOrBlank() || season != null || episode != null) return 0L
    val movie = mediaItem ?: return 0L
    val saved = watchProgress ?: return 0L
    if (movie.type != MediaType.MOVIE || movie.id != seedId) return 0L
    // Different extension catalogues can reuse the same local id. The legacy
    // progress record has no provider key, so reject conflicting title evidence.
    if (guestMoviePresentation(true).watchProgress == null) return 0L
    return primaryPlaybackTarget.positionMs?.takeIf { it in 1 until saved.durationMs } ?: 0L
}
