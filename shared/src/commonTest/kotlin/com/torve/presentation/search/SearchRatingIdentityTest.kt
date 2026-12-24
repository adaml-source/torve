package com.torve.presentation.search

import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaRatings
import com.torve.domain.model.MediaType
import kotlin.test.Test
import kotlin.test.assertEquals

class SearchRatingIdentityTest {
    @Test
    fun identicalNumericMovieAndSeriesIdsKeepIndependentScoresAndClassifications() {
        val movie = MediaItem("42", type = MediaType.MOVIE, title = "Movie")
        val series = movie.copy(title = "Show", type = MediaType.SERIES)
        val snapshot = CommittedSearchSlice(listOf(ClassifiedMediaItem(movie, false), ClassifiedMediaItem(series, true)))
        val rows = listOf(
            movie.copy(title = "Ignore", ratings = MediaRatings(imdbScore = 7f)),
            series.copy(title = "Ignore", ratings = MediaRatings(imdbScore = 9f)),
        )
        for (batch in listOf(rows, rows.reversed())) {
            val result = snapshot.withSearchRatings(batch)
            assertEquals(listOf(7f, 9f), result.ordered.map { it.item.ratings?.imdbScore })
            assertEquals(listOf("Movie", "Show"), result.ordered.map { it.item.title })
            assertEquals(listOf(false, true), result.ordered.map { it.isSensitive })
        }
    }
}
