package com.torve.presentation.detail

import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaRatings
import com.torve.domain.model.MediaType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class DetailRatingContinuityTest {
    private val card = MediaItem(
        id = "42", tmdbId = 42, type = MediaType.MOVIE, title = "Selected movie",
        ratings = MediaRatings(imdbScore = 8.5f, imdbVotes = 1200),
    )
    private val update = card.copy(
        imdbId = "tt1234567", rating = 7.7, voteCount = 99,
        ratings = MediaRatings(imdbScore = 8.4f, imdbVotes = 1300, rottenTomatoesScore = 97),
    )

    @Test
    fun keepsCardImdbAndVotesThroughEarlyAndFinalUpdatesOnlyForThisOpening() {
        val early = card.withDetailRatings(update, card)
        val final = early.withDetailRatings(update.copy(ratings = update.ratings!!.copy(metacriticScore = 86)), card)
        for (detail in listOf(early, final)) {
            assertEquals(8.5f, detail.ratings?.imdbScore)
            assertEquals(1200, detail.ratings?.imdbVotes)
            assertEquals(97, detail.ratings?.rottenTomatoesScore)
            assertEquals(7.7, detail.rating)
            assertEquals(99, detail.voteCount)
            assertEquals(update.imdbId, detail.imdbId)
        }
        assertEquals(86, final.ratings?.metacriticScore)
        assertEquals(8.4f, update.ratings?.imdbScore)
        assertEquals(8.4f, card.withDetailRatings(update, null).ratings?.imdbScore)
    }

    @Test
    fun incompleteSelectionNeverBorrowsAnotherSourcesVotes() {
        val withoutVotes = card.copy(ratings = MediaRatings(imdbScore = 8.5f))
        val detail = card.withDetailRatings(update, withoutVotes)
        assertEquals(8.5f, detail.ratings?.imdbScore)
        assertNull(detail.ratings?.imdbVotes)
    }

    @Test
    fun ignoresInvalidOrUnrelatedSelectionsAndAllowsMissingImdbToLoad() {
        for (other in listOf(card.copy(ratings = null), card.copy(ratings = MediaRatings(imdbScore = Float.NaN)),
            card.copy(imdbId = "tt9999999"), card.copy(tmdbId = 43), card.copy(type = MediaType.SERIES))) {
            assertEquals(update.ratings, card.withDetailRatings(update, other).ratings)
        }
    }

    @Test
    fun restrictedUpdateStaysRedacted() {
        val stub = update.copy(ratings = null, isStubDetail = true)
        assertSame(stub, card.withDetailRatings(stub, card))
        assertSame(stub, stub.withDetailRatings(update, card))
    }
}
