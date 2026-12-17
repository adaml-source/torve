package com.torve.android.tv.screens

import com.torve.android.tv.TvWatchlistRail
import com.torve.domain.model.MediaType
import com.torve.domain.model.WatchlistItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvSeeAllCatalogQueryPolicyTest {
    @Test
    fun allWatchlistRoutesUseTheLiveListAndKeepEveryMatchingTitle() {
        val entries = (1..1201).map { id ->
            WatchlistItem(
                mediaId = "$id", tmdbId = id, title = "Title $id", addedAt = id.toLong(),
                mediaType = if (id % 2 == 0) MediaType.MOVIE else MediaType.SERIES,
            )
        }
        for ((key, type) in mapOf(
            "watchlist" to null, "watchlist_movies" to MediaType.MOVIE,
            "watchlist_tv" to MediaType.SERIES, "watchlist_shows" to MediaType.SERIES,
        )) {
            assertFalse(shouldUsePendingItemsForTvSeeAll(key))
            assertTrue(isLiveTvSeeAllRail(key))
            val rail = requireNotNull(TvWatchlistRail.fromKey(key))
            val expected = entries.filter { type == null || it.mediaType == type }
            assertEquals(expected.map { it.mediaId }, rail.cards(entries).map { it.id }.toList())
            assertFalse(rail.cards(emptyList()).any())
        }
    }

    @Test
    fun personalAndPagedHomeCollectionsIgnoreShortPreviewSeeds() {
        for (key in listOf("continue_watching", "continue_watching_tv", "recently_watched",
            "upcoming_schedule", "recommended", "mdblist:mdblist_42", "addon:films", "custom:42")) {
            assertFalse(key, shouldUsePendingItemsForTvSeeAll(key))
        }
        assertTrue(shouldUsePendingItemsForTvSeeAll("favorite_movies"))
    }

    @Test
    fun movieCatalogRailsUseGlobalTmdbQueries() {
        assertTrue(supportsGlobalTmdbSeeAllQuery("trending_movie"))
        assertTrue(supportsGlobalTmdbSeeAllQuery("popular_movie"))
        assertTrue(supportsGlobalTmdbSeeAllQuery("top_rated_movie"))
        assertTrue(supportsGlobalTmdbSeeAllQuery("genre_movie_28"))
        assertTrue(supportsGlobalTmdbSeeAllQuery("now-playing"))
        assertTrue(supportsGlobalTmdbSeeAllQuery("upcoming"))
    }

    @Test
    fun localAndPersonalRailsRemainSourceScoped() {
        assertFalse(supportsGlobalTmdbSeeAllQuery("continue_watching_movie"))
        assertFalse(supportsGlobalTmdbSeeAllQuery("watchlist_movie"))
        assertFalse(supportsGlobalTmdbSeeAllQuery("person_credits_42"))
    }

    @Test
    fun categoryGenreIsCombinedWithSelectedGenresWithoutBeingLost() {
        assertEquals("28,12|53", buildTmdbGenreQuery(28, setOf(53, 12)))
        assertEquals("28", buildTmdbGenreQuery(28, setOf(28)))
        assertEquals("12|53", buildTmdbGenreQuery(null, setOf(53, 12)))
        assertNull(buildTmdbGenreQuery(null, emptySet()))
    }
}
