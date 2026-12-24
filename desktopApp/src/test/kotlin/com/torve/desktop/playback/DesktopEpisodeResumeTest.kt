package com.torve.desktop.playback

import com.torve.domain.model.MediaType
import com.torve.domain.model.WatchProgress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopEpisodeResumeTest {
    private val request = DesktopPlaybackRequest(
        mediaId = "42", mediaType = MediaType.SERIES, title = "Fixture",
        seasonNumber = 1, episodeNumber = 1, sourceSurface = "details",
    )
    private val saved = WatchProgress(
        "42", MediaType.SERIES, "Fixture", positionMs = 84_000L, durationMs = 420_000L,
        seasonNumber = 1, episodeNumber = 4,
    )

    private fun episode(season: Int, number: Int) = DesktopPlaybackEpisodeContext(
        season, number, mode = DesktopEpisodeResolutionMode.REQUESTED,
    )

    @Test fun fourthEpisodeNeverSeeksThePilot() {
        assertNull(desktopResumePositionMs(request, episode(1, 1), saved))
    }

    @Test fun sameNumberInAnotherSeasonDoesNotMatch() {
        assertNull(desktopResumePositionMs(request.copy(seasonNumber = 2, episodeNumber = 4), episode(2, 4), saved))
    }

    @Test fun sameEpisodeResumesWithExplicitOrResolvedContext() {
        val explicit = request.copy(episodeNumber = 4)
        assertEquals(84_000L, desktopResumePositionMs(explicit, episode(1, 4), saved))
        assertEquals(84_000L, desktopResumePositionMs(explicit, null, saved))
        val automatic = request.copy(seasonNumber = null, episodeNumber = null)
        assertEquals(84_000L, desktopResumePositionMs(automatic, episode(1, 4), saved))
    }

    @Test fun missingEpisodeIdentityDoesNotLeakAcrossTheShow() {
        assertNull(desktopResumePositionMs(request, null, saved.copy(episodeNumber = null)))
        assertNull(desktopResumePositionMs(request.copy(seasonNumber = null, episodeNumber = null), null, saved))
    }

    @Test fun specialsUseTheirActualSeasonZero() {
        val special = request.copy(seasonNumber = 0, episodeNumber = 4)
        assertNull(desktopResumePositionMs(special, episode(0, 4), saved))
        assertEquals(84_000L, desktopResumePositionMs(special, episode(0, 4), saved.copy(seasonNumber = 0)))
    }

    @Test fun equalNumericMovieAndSeriesIdsAreDistinct() {
        val movie = request.copy(mediaType = MediaType.MOVIE, seasonNumber = null, episodeNumber = null)
        assertNull(desktopResumePositionMs(movie, null, saved))
    }

    @Test fun movieResumeAndCompletionThresholdRemainUnchanged() {
        val movie = request.copy(mediaType = MediaType.MOVIE, seasonNumber = null, episodeNumber = null)
        val bookmark = saved.copy(mediaType = MediaType.MOVIE, seasonNumber = null, episodeNumber = null)
        assertEquals(84_000L, desktopResumePositionMs(movie, null, bookmark))
        assertNull(desktopResumePositionMs(movie, null, bookmark.copy(positionMs = 399_000L)))
        assertNull(desktopResumePositionMs(movie, null, bookmark.copy(positionMs = 0L)))
        assertNull(desktopResumePositionMs(movie, null, null))
    }
}
