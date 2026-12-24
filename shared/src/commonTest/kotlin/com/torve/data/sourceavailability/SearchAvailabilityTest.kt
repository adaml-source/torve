package com.torve.data.sourceavailability

import com.torve.domain.model.MediaType
import com.torve.domain.sourceavailability.SourceAvailabilityKind
import com.torve.domain.sourceavailability.SourceAvailabilityProvider
import com.torve.domain.sourceavailability.SourceAvailabilitySignal
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SearchAvailabilityTest {
    @Test
    fun freshMixedSearchDoesNotReuseAnotherKindsOrSessionsAvailability() = runTest {
        var enabled = true
        val provider = object : SourceAvailabilityProvider {
            override val kind = SourceAvailabilityKind.PLEX
            override suspend fun probe(tmdbId: Int, mediaType: MediaType): SourceAvailabilitySignal? {
                if (tmdbId == 99) error("test outage")
                if (!enabled || mediaType != MediaType.MOVIE) return null
                return SourceAvailabilitySignal(kind, "Plex", 200)
            }
        }
        val aggregator = DefaultSourceAvailabilityAggregator(listOf(provider))
        val movie = 1 to MediaType.MOVIE
        val series = 1 to MediaType.SERIES
        val failure = 99 to MediaType.SERIES
        val keys = (1..81).map { it to MediaType.MOVIE } + listOf(series, failure, movie)
        val results = aggregator.lookupForSearch(keys)
        assertEquals(83, results.size)
        assertTrue(results.getValue(movie).isAvailable)
        assertTrue(results.getValue(81 to MediaType.MOVIE).isAvailable)
        assertFalse(results.getValue(series).isAvailable)
        assertFalse(results.getValue(series).probeFailed)
        assertTrue(results.getValue(failure).probeFailed)
        enabled = false
        assertFalse(aggregator.lookupForSearch(listOf(movie)).getValue(movie).isAvailable)
    }
}
