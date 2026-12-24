package com.torve.presentation.search

import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaRatings
import com.torve.domain.model.MediaType
import com.torve.presentation.catalog.SortOption
import kotlin.test.Test
import kotlin.test.assertEquals

class SearchRatingsProjectionTest {
    private val movie = MediaItem(id = "7", type = MediaType.MOVIE, title = "Movie", ratings = MediaRatings(imdbScore = 7f))
    private val show = movie.copy(type = MediaType.SERIES, title = "Show", ratings = MediaRatings(imdbScore = 5f))

    @Test
    fun settledTorveScoreReordersButDoesNotReorderTiesOrRelevance() {
        val filter = SearchFilter(sortBy = SortOption.TORVE_SCORE_DESC)
        assertEquals(listOf(movie, show), filter.projectRatings(listOf(movie, show)))
        val high = show.copy(ratings = MediaRatings(imdbScore = 9f))
        assertEquals(listOf(high, movie), filter.projectRatings(listOf(movie, high)))
        val tie = show.copy(ratings = movie.ratings)
        assertEquals(listOf(tie, movie), filter.projectRatings(listOf(tie, movie)))
        assertEquals(listOf(movie, high), SearchFilter().projectRatings(listOf(movie, high)))
    }

    @Test
    fun updatedRatingStillHasToMeetTheSelectedFloor() {
        val rows = listOf(movie, show)
        assertEquals(listOf(movie), SearchFilter(minImdbScore = 7f).projectRatings(rows))
        assertEquals(listOf(movie), SearchFilter(minTorveScore = 70f).projectRatings(rows))
        assertEquals(listOf(movie), SearchFilter(minTmdbScore = 8f).projectRatings(
            listOf(movie.copy(rating = 8.0), show)).map { it.copy(rating = null) })
    }
}
