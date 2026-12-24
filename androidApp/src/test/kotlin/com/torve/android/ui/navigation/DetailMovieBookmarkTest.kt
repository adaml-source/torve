package com.torve.android.ui.navigation

import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.model.WatchProgress
import com.torve.presentation.detail.DetailUiState
import org.junit.Assert.assertEquals
import org.junit.Test

class DetailMovieBookmarkTest {
    private val movie = MediaItem("42", tmdbId = 42, type = MediaType.MOVIE, title = "Fixture")
    private val saved = WatchProgress(movie.id, movie.type, movie.title, positionMs = 82_000L, durationMs = 878_000L)
    private val details = DetailUiState(mediaItem = movie, watchProgress = saved)
    private fun start(state: DetailUiState = details, owner: String? = "p", current: String? = "p",
                      id: Int = 42, season: Int? = null, episode: Int? = null) =
        state.detailMovieStartMs(id, owner, current, season, episode)

    @Test fun signedMovieRetainsTheDisplayedPosition() {
        assertEquals(82_000L, start())
        assertEquals(107_000L, start(details.copy(watchProgress = saved.copy(positionMs = 107_000L))))
    }

    @Test fun requiresTheCurrentSignedInProfileAndCatalogueMovie() {
        assertEquals(0L, start(owner = null, current = null))
        assertEquals(0L, start(owner = "", current = ""))
        assertEquals(0L, start(id = 0))
        assertEquals(0L, start(id = 43))
        assertEquals(0L, start(details.copy(mediaItem = movie.copy(type = MediaType.SERIES))))
        assertEquals(0L, start(details.copy(mediaItem = movie.copy(tmdbId = null))))
        assertEquals(0L, start(season = 1))
        assertEquals(0L, start(episode = 1))
    }

    @Test fun staleSignedInResolutionCancelsInsteadOfStartingOver() {
        assertEquals(null, start(current = "other"))
        assertEquals(null, start(current = null))
    }

    @Test fun rejectsUnrelatedCompletedOrIneligibleProgress() {
        for (row in listOf(null, saved.copy(mediaId = "43"), saved.copy(mediaType = MediaType.SERIES),
            saved.copy(episodeNumber = 1), saved.copy(seasonNumber = 1), saved.copy(durationMs = 0L),
            saved.copy(verifiedWatched = true), saved.copy(positionMs = 11_000L),
            saved.copy(positionMs = saved.durationMs), saved.copy(positionMs = 0L))) {
            assertEquals(0L, start(details.copy(watchProgress = row)))
        }
    }
}
