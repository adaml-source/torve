package com.torve.android.tv.nav

import com.torve.domain.model.MediaType
import com.torve.domain.model.WatchProgress
import org.junit.Assert.assertEquals
import org.junit.Test

class TvResumeControlTest {
    private val film = WatchProgress("ext:clock", MediaType.MOVIE, "Clockwork", positionMs = 30_000L, durationMs = 180_000L)

    @Test fun popupEligibleBookmarksKeepTheirPosition() {
        for (position in listOf(20_000L, 30_000L, 54_000L, 93_000L)) {
            assertEquals(position, film.copy(positionMs = position).validTvResumePositionMs(null, null))
        }
        assertEquals(0L, film.copy(positionMs = 19_999L).validTvResumePositionMs(null, null))
        assertEquals(0L, film.copy(verifiedWatched = true).validTvResumePositionMs(null, null))
        assertEquals(0L, film.copy(durationMs = 0).validTvResumePositionMs(null, null))
    }

    @Test fun episodeBoundaryIsPreserved() {
        val episode = film.copy(mediaType = MediaType.SERIES, seasonNumber = 2, episodeNumber = 7)
        assertEquals(30_000L, episode.validTvResumePositionMs(2, 7))
        assertEquals(0L, episode.validTvResumePositionMs(1, 7))
        assertEquals(0L, episode.validTvResumePositionMs(2, 8))
    }
}
