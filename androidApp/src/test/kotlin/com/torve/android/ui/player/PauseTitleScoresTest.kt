package com.torve.android.ui.player

import com.torve.domain.model.MediaRatings
import org.junit.Assert.assertEquals
import org.junit.Test

class PauseTitleScoresTest {
    @Test fun onlyProviderScoresAndValidRanges() {
        assertEquals(MediaRatings(), pauseProviderScores(null, MediaRatings(tmdbScore = 7.5f)))
        assertEquals(MediaRatings(), pauseProviderScores(MediaRatings(imdbScore = Float.NaN, rottenTomatoesScore = 101), null))
        assertEquals(MediaRatings(imdbScore = 8.1f, rottenTomatoesScore = 0), pauseProviderScores(
            MediaRatings(imdbScore = 8.1f), MediaRatings(imdbScore = 6f, rottenTomatoesScore = 0)))
    }
}
