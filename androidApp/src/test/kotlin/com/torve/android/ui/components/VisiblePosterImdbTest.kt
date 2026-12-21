package com.torve.android.ui.components

import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaRatings
import com.torve.domain.model.MediaType
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class VisiblePosterImdbTest {
    private val movie = MediaItem("tmdb:10", title = "Movie", type = MediaType.MOVIE,
        ratings = MediaRatings(tmdbScore = 7.4f, rottenTomatoesScore = 86))

    @Test fun onlyMissingImdbScoresNeedAnotherLookup() = runBlocking {
        val requested = mutableListOf<String>()
        val loader = VisiblePosterImdb { item ->
            requested += item.id
            item.copy(ratings = MediaRatings(imdbScore = 8.1f, imdbVotes = 120))
        }
        val saved = movie.copy(ratings = MediaRatings(imdbScore = 7f))
        assertNull(loader.load(saved))
        assertNull(loader.load(movie.copy(isContentPlaceholder = true)))
        assertNull(loader.load(movie.copy(catalogueNotice = "Notice")))
        assertNull(loader.load(movie.copy(id = "person:10")))
        assertNull(loader.load(movie.copy(id = "web-replay:10")))
        assertNull(loader.load(movie.copy(id = "trakt:10")))
        assertEquals(movie.copy(ratings = movie.ratings!!.copy(imdbScore = 8.1f, imdbVotes = 120)), loader.load(movie))
        assertEquals(listOf("tmdb:10"), requested)
    }

    @Test fun imdbOnlySeriesKeepsTheOriginalServerIdentity() = runBlocking {
        val show = movie.copy(id = "plex:99", imdbId = "tt0944947", type = MediaType.SERIES)
        val loader = VisiblePosterImdb { item ->
            assertEquals("tt0944947", item.id)
            assertNull(item.tmdbId)
            assertEquals(MediaType.SERIES, item.type)
            item.copy(ratings = MediaRatings(imdbScore = 9.2f))
        }
        val result = loader.load(show)!!
        assertEquals(show.id, result.id)
        assertEquals(9.2f, result.ratings!!.imdbScore)
    }

    @Test fun partialResponseFailureAndInvalidMatchesDoNotSuppressTheNextAttempt() = runBlocking {
        var calls = 0
        val loader = VisiblePosterImdb { item ->
            val rated = item.copy(ratings = MediaRatings(imdbScore = 7.8f))
            when (++calls) {
                1 -> item
                2 -> throw java.io.IOException()
                3 -> rated.copy(type = MediaType.SERIES)
                4 -> rated.copy(tmdbId = 12)
                5 -> rated.copy(ratings = MediaRatings(imdbScore = Float.NaN))
                else -> rated
            }
        }
        repeat(5) { assertNull(loader.load(movie)) }
        assertEquals(7.8f, loader.load(movie)!!.ratings!!.imdbScore)
    }

    @Test fun scrollingAwayCancelsQueuedWorkAndReleasesSlots() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val started = mutableListOf<String>()
        val loader = VisiblePosterImdb { item ->
            started += item.id
            if (started.size == 3) entered.complete(Unit)
            release.await()
            item.copy(ratings = MediaRatings(imdbScore = 7.5f))
        }
        withTimeout(3_000) {
            val cards = (1..5).map { id -> async { loader.load(movie.copy(id = "tmdb:$id")) } }
            entered.await()
            yield()
            assertEquals(3, started.size)
            cards.last().cancelAndJoin()
            cards.first().cancelAndJoin()
            release.complete(Unit)
            assertTrue(cards.subList(1,4).awaitAll().all { it?.ratings?.imdbScore == 7.5f })
            assertEquals(setOf("tmdb:1", "tmdb:2", "tmdb:3", "tmdb:4"), started.toSet())
        }
    }
}
