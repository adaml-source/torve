package com.torve.android.tv.screens

import com.torve.domain.model.*
import com.torve.presentation.home.HomeUiState
import com.torve.presentation.watching.*
import org.junit.Assert.*
import org.junit.Test

class TvCatalogContinueWatchingTest {
    private val movie = MediaItem("123", tmdbId = 123, type = MediaType.MOVIE, title = "Movie")
    private val show = MediaItem("tt5875444", tmdbId = 95480, type = MediaType.SERIES, title = "Slow Horses")
    private val bookmark = WatchProgress(movie.id, movie.type, movie.title, positionMs = 20, durationMs = 100)
    private val next = WatchingEpisode(show, 3, Episode(3), null, remainingAired = 4, started = true)
    private val watching = WatchingHubState(personalDataUserId = "viewer", upNext = listOf(next))
    private val home = HomeUiState(continueWatching = listOf(bookmark))
    private fun rail(type: String, state: WatchingHubState = watching, data: HomeUiState = home) =
        buildTvCatalogContinueWatchingRail(data, state, "viewer", type, "Continue Watching")

    @Test fun moviesDisappearAndRestoreUsingTheSavedVisibility() {
        assertEquals(listOf(movie.id), rail("movie")!!.items.map { it.id })
        assertNull(rail("movie", watching.copy(hiddenContinueWatchingKeys = movie.continueWatchingIdentityKeys())))
        assertEquals(.2f, rail("movie")!!.progressByMediaId[movie.id])
        assertEquals(20L, home.continueWatching.single().positionMs)
    }
    @Test fun startedSeriesAppearBetweenEpisodesOnTvShowsOnly() {
        val row = rail("tv")!!
        assertEquals(listOf(show.id), row.items.map { it.id })
        assertTrue(row.items.single().overview!!.startsWith("S3 E3"))
        assertEquals(0f, row.progressByMediaId[show.id])
        assertEquals(4, row.remainingEpisodesByMediaId[show.id])
        assertEquals(listOf(movie.id), rail("movie")!!.items.map { it.id })
    }
    @Test fun tvShowsHonorEveryIdentityAliasWhenRemovedAndRestored() {
        assertNull(rail("tv", watching.copy(hiddenContinueWatchingKeys = setOf("SERIES:tmdb:95480"))))
        assertNotNull(rail("tv"))
    }
    @Test fun aPreviousProfilesVisibilityAndScheduleAreNeverUsed() {
        assertNull(rail("movie", watching.copy(personalDataUserId = "previous")))
        assertNull(rail("tv", watching.copy(personalDataUserId = null)))
    }
    @Test fun cachedRatingsCannotReintroduceRemovedCardsOrOldEpisodeDetails() {
        val other = bookmark.copy(mediaId = "456", title = "Other movie", updatedAt = 2)
        val hidden = watching.copy(hiddenContinueWatchingKeys = movie.continueWatchingIdentityKeys())
        val row = rail("movie", hidden, home.copy(continueWatching = listOf(bookmark, other)))!!
        val stale = listOf(movie.copy(ratings = MediaRatings(imdbScore = 9f)),
            movie.copy(id = "456", tmdbId = 456, title = "Old title", ratings = MediaRatings(imdbScore = 8f)))
        val enriched = mergeCatalogRatingItems(listOf(row), stale).single()
        assertEquals(listOf("456"), enriched.items.map { it.id })
        assertEquals("Other movie", enriched.items.single().title)
        assertEquals(8f, enriched.items.single().ratings!!.imdbScore)
    }
    @Test fun completedBookmarksDoNotLeakTheirBarIntoTheNextEpisode() {
        val done = bookmark.copy(mediaId = show.id, mediaType = show.type, positionMs = 100,
            seasonNumber = 3, episodeNumber = 2)
        val row = rail("tv", data = home.copy(continueWatching = listOf(done)))!!
        assertEquals(0f, row.progressByMediaId[show.id])
        assertTrue(row.items.single().overview!!.startsWith("S3 E3"))
    }
}
