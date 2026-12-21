package com.torve.android.tv.screens

import com.torve.android.ui.detail.forEpisode
import com.torve.domain.model.*
import com.torve.presentation.watching.WatchingEpisode
import org.junit.Assert.*
import org.junit.Test

class TvEpisodePresentationTest {
    private val next = WatchingEpisode(
        show = MediaItem("tmdb:100", type = MediaType.SERIES, title = "Series", overview = "Series plot"),
        season = 2, episode = Episode(3, name = "Title", overview = "Episode plot"), date = null,
    )

    @Test fun synopsisFollowsSpoilerAndWatchedState() {
        assertNull(next.tvEpisodeSynopsis(hideSpoilers = true))
        assertEquals("S2 E3 · Title — Episode plot", next.tvEpisodeSynopsis(hideSpoilers = false))
        assertEquals(next.tvEpisodeSynopsis(false), next.copy(watched = true).tvEpisodeSynopsis(true))
        assertNull(next.copy(episode = Episode(4, overview = " ")).tvEpisodeSynopsis(false))
    }

    @Test fun episodeShowsBothExternalRatingsOrOnlyAvailableValues() {
        val sources = RatingDisplayPrefs(maxRatingsOnCard = 1)
        val all = MediaRatings(imdbScore = 8.3f, rottenTomatoesScore = 97, tmdbScore = 7.3f)
        val pair = sources.forEpisode(all)
        assertEquals(listOf(RatingSource.IMDB, RatingSource.ROTTEN_TOMATOES), pair.enabledProviders)
        assertEquals(2, pair.maxRatingsOnCard)
        assertEquals(listOf(RatingSource.IMDB), sources.forEpisode(all.copy(rottenTomatoesScore = null)).enabledProviders)
        assertEquals(listOf(RatingSource.TMDB), sources.forEpisode(MediaRatings(tmdbScore = 7f)).enabledProviders)
        assertEquals(listOf(RatingSource.ROTTEN_TOMATOES),
            sources.copy(enabledProviders = listOf(RatingSource.ROTTEN_TOMATOES)).forEpisode(all).enabledProviders)
    }
}
