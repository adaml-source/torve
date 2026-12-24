package com.torve.android.tv.screens

import com.torve.domain.model.Genre
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class TvDetailPresentationTest {
    @Test fun distinguishesRepeatedTracksWithoutChangingOrder() {
        assertEquals(
            listOf("English · 1", "Deutsch", "English · 2"),
            distinguishTracks(listOf("English", "Deutsch", "English")),
        )
    }

    @Test fun keepsTheFormatInTheLabelAndLeavesSourceInformationAccessible() {
        val rate = String.format(Locale.getDefault(), "%.1f Mbps", 23.4)
        assertEquals("4K Dolby Vision" to "HEVC · MKV · $rate",
            detailVersion("4K · HEVC · Dolby Vision · MKV · 23400 kbps"))
        assertEquals("1080p" to "H264 · 790 kbps", detailVersion("1080p · H264 · 790 kbps"))
        assertEquals("Original" to "", detailVersion("Original"))
    }

    @Test fun excludesTheCurrentMovieAndPreservesProviderOrderForTies() {
        val movie = MediaItem("main", type = MediaType.MOVIE, title = "Film", tmdbId = 7,
            collectionId = 4, directorId = 9, genres = listOf(Genre(1, "Comedy")))
        val first = MediaItem("one", type = MediaType.MOVIE, title = "One")
        val second = first.copy(id = "two")
        val sequel = first.copy(id = "sequel", collectionId = 4)
        val director = first.copy(id = "director", directorId = 9)
        val genre = first.copy(id = "genre", genres = movie.genres)
        assertEquals(listOf(sequel, director, genre, first, second),
            relatedByAffinity(movie, listOf(first, genre, movie.copy(id = "alias"), second, director, sequel, movie)))
    }
}
