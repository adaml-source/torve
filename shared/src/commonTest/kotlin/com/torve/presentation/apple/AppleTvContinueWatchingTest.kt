package com.torve.presentation.apple

import com.torve.domain.model.*
import com.torve.presentation.home.HomeUiState
import com.torve.presentation.watching.*
import kotlin.test.*

class AppleTvContinueWatchingTest {
    private val show = MediaItem("tt5875444", tmdbId = 95480, type = MediaType.SERIES, title = "Slow Horses")
    private val next = WatchingEpisode(show, 3, Episode(3), null, started = true, remainingAired = 4)
    private val watching = WatchingHubState(personalDataUserId = "viewer", upNext = listOf(next))
    private val done = WatchProgress(show.id, show.type, show.title, positionMs = 100, durationMs = 100, seasonNumber = 3, episodeNumber = 2)
    private val home = HomeUiState(continueWatching = listOf(done))

    @Test fun completedEpisodeAdvancesWithoutBorrowingItsOldProgress() {
        val row = AppleTvContinueWatching.row(AppleTvContinueWatching.entries(home, watching, "viewer").single())
        assertEquals(3, row.season); assertEquals(3, row.episode)
        assertEquals(0f, row.progress); assertEquals(4, row.remainingEpisodes)
        assertEquals(show.id, row.targetId); assertEquals("continue", row.status)
    }
    @Test fun removingAndRestoringChangesEveryTvPageWithoutDeletingHistory() {
        val hidden = watching.copy(hiddenContinueWatchingKeys = setOf("SERIES:tmdb:95480"))
        assertTrue(AppleTvContinueWatching.entries(home, hidden, "viewer").isEmpty())
        assertTrue(AppleTvContinueWatching.entries(home, hidden, "viewer", MediaType.SERIES).isEmpty())
        assertEquals(1, AppleTvContinueWatching.entries(home, watching, "viewer").size)
        assertEquals(100L, home.continueWatching.single().positionMs)
    }
    @Test fun previousProfilesRowsAreRejected() {
        assertTrue(AppleTvContinueWatching.entries(home, watching, "other").isEmpty())
    }
    @Test fun movieAndTvCataloguesKeepTheirOwnContentTypes() {
        val movie = done.copy(mediaId = "123", mediaType = MediaType.MOVIE, positionMs = 20, seasonNumber = null, episodeNumber = null)
        val data = home.copy(continueWatching = listOf(movie))
        assertEquals(listOf("123"), AppleTvContinueWatching.entries(data, watching, "viewer", MediaType.MOVIE).map { it.item.id })
        assertEquals(listOf(show.id), AppleTvContinueWatching.entries(data, watching, "viewer", MediaType.SERIES).map { it.item.id })
    }
    @Test fun partialEpisodesKeepTheirResumePointAndStableFocusIdentity() {
        val data = home.copy(continueWatching = listOf(done.copy(positionMs = 20, episodeNumber = 3, updatedAt = 1)))
        val resumed = AppleTvContinueWatching.row(AppleTvContinueWatching.entries(data, watching, "viewer").single())
        val following = AppleTvContinueWatching.row(ContinueWatchingEntry(show, 3, 4))
        assertEquals(.2f, resumed.progress); assertEquals(resumed.id, following.id)
    }
}
