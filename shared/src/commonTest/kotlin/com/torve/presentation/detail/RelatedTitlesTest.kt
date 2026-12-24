package com.torve.presentation.detail

import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RelatedTitlesTest {
    private fun titles(prefix: String, count: Int) =
        List(count) { MediaItem("$prefix$it", tmdbId = it, type = MediaType.MOVIE, title = "$prefix$it") }

    @Test
    fun aFullRowOfRecommendationsNeedsNoSimilarTitles() = runTest {
        val result = relatedTitles({ titles("r", 12) }, { error("Similar titles should not be loaded") })
        assertEquals(titles("r", 12), result)
    }

    @Test
    fun similarTitlesOnlyFillUpAShortRow() = runTest {
        assertEquals(titles("r", 3) + titles("s", 5), relatedTitles({ titles("r", 3) }, { titles("s", 5) }))
    }

    @Test
    fun oneFailingListDoesNotEmptyTheRow() = runTest {
        assertEquals(titles("s", 5), relatedTitles({ error("offline") }, { titles("s", 5) }))
        assertEquals(titles("r", 3), relatedTitles({ titles("r", 3) }, { error("offline") }))
    }

    @Test
    fun leavingThePageStopsLoading() = runTest {
        assertFailsWith<CancellationException> { relatedTitles({ throw CancellationException() }, { titles("s", 5) }) }
    }
}
