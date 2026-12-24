package com.torve.android.tv.screens

import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.sourceavailability.SourceAvailabilityKind
import com.torve.domain.sourceavailability.SourceAvailabilityRecord
import com.torve.domain.sourceavailability.SourceAvailabilitySignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvAvailabilityRegressionTest {
    private val movie = MediaItem(id = "movie", title = "Movie", tmdbId = 1, type = MediaType.MOVIE)
    private val series = movie.copy(id = "series", type = MediaType.SERIES)
    private val history = SourceAvailabilitySignal(SourceAvailabilityKind.WATCH_HISTORY, "Watched", 50)
    private val plex = SourceAvailabilitySignal(SourceAvailabilityKind.PLEX, "Plex", 200)
    private val ready = TvSearchAvailabilityFilter.READY
    private val previous = mapOf((1 to movie.type) to SourceAvailabilityRecord(1, movie.type, listOf(plex)))

    @Test
    fun changingFromReadyToAnyMatchesAColdSearchForDisjointTitles() {
        assertTrue(movie.matchesTvSearchAvailability(ready, previous))
        val disjoint = listOf(movie.copy(tmdbId = 2), series, movie.copy(tmdbId = null))
        for (filter in listOf(null, TvSearchAvailabilityFilter.STREAMING)) {
            val cold = disjoint.filter { it.matchesTvSearchAvailability(filter, emptyMap()) }
            assertEquals(cold, disjoint.filter { it.matchesTvSearchAvailability(filter, previous) })
            assertEquals(disjoint, cold)
        }
    }

    @Test
    fun readyRequiresAConfirmedPathForThatKind() {
        assertFalse(movie.matchesTvSearchAvailability(ready, emptyMap()))
        assertFalse(series.matchesTvSearchAvailability(ready, previous))
    }

    @Test
    fun historyOnlyIsInformational() {
        val watched = SourceAvailabilityRecord(1, series.type, listOf(history))
        assertFalse(watched.isAvailable)
        val both = previous + ((1 to series.type) to watched)
        assertFalse(series.matchesTvSearchAvailability(ready, both))
        assertTrue(movie.matchesTvSearchAvailability(ready, both))
        assertTrue(watched.copy(signals = listOf(history, plex)).isAvailable)
    }

    @Test
    fun explicitRuntimeRangeRejectsUnknownAndIncludesBothBounds() {
        val range = TvSearchRuntimeFilter.BETWEEN_90_120
        assertTrue(movie.matchesTvSearchRuntime(null))
        assertFalse(movie.matchesTvSearchRuntime(range))
        for (minutes in listOf(89, 90, 120, 121)) {
            assertEquals(minutes in 90..120, movie.copy(runtime = minutes).matchesTvSearchRuntime(range))
        }
    }
}
