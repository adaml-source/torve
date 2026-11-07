package com.torve.android.ui.home

import com.torve.domain.model.*
import com.torve.presentation.watching.ContinueWatchingEntry
import org.junit.Assert.*
import org.junit.Test

class MobileContinueWatchingTargetTest {
    private val show = MediaItem("tt5875444", imdbId = "tt5875444", type = MediaType.SERIES, title = "Slow Horses")
    private val next = ContinueWatchingEntry(show, season = 3, episode = 3, activityAt = 100, remainingAired = 4)

    @Test fun nextEpisodeKeepsTheProviderIdentityAndDoesNotResumeTheCompletedEpisode() {
        val target = requireNotNull(next.asWatchingEpisodeOrNull())
        assertEquals(show, target.show); assertEquals(3, target.season); assertEquals(3, target.episode.episodeNumber)
        assertFalse(target.resume); assertNull(target.positionMs); assertNull(target.progressPercent)
    }
    @Test fun partialEpisodeRetainsItsOwnResumePoint() {
        val target = requireNotNull(next.copy(positionMs = 12_000, progressPercent = .25f).asWatchingEpisodeOrNull())
        assertTrue(target.resume); assertEquals(12_000L, target.positionMs); assertEquals(.25f, target.progressPercent)
    }
    @Test fun aMovieUsesTheMovieResumePath() {
        assertNull(next.copy(item = show.copy(type = MediaType.MOVIE)).asWatchingEpisodeOrNull())
    }
    @Test fun missingEpisodeCoordinatesCannotInventAnEpisodeTarget() {
        assertNull(next.copy(season = null).asWatchingEpisodeOrNull())
        assertNull(next.copy(episode = null).asWatchingEpisodeOrNull())
    }
}
