package com.torve.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MediaIdParsersTest {

    @Test
    fun extractTmdbId_supportsLegacyAndPrefixedFormats() {
        assertEquals(12345, "12345".extractTmdbIdOrNull())
        assertEquals(12345, "movie_12345".extractTmdbIdOrNull())
        assertEquals(12345, "tmdb:12345".extractTmdbIdOrNull())
        assertEquals(12345, "series:tmdb:12345".extractTmdbIdOrNull())
        assertEquals(12345, "movie-tmdb:12345".extractTmdbIdOrNull())
    }

    @Test
    fun playlistVodDoesNotBorrowCatalogIdsFromYearsOrProviderKeys() {
        for (key in listOf(
            "vod:movie:die wannseekonferenz:2022",
            "vod:series:2022",
            "vod_source:playlist:MOVIE:2022",
            "vod:movie:8561:vod_source:playlist:MOVIE:2022",
            "vod_source:-162729",
            " VOD:movie:tt1234567:2022 ",
        )) {
            assertNull(key.extractTmdbIdOrNull(), key)
            assertNull(key.extractImdbIdOrNull(), key)
        }
        assertEquals(2022, "tmdb:2022".extractTmdbIdOrNull())
        assertEquals(910365, "movie:tmdb:910365".extractTmdbIdOrNull())
        assertEquals("tt1234567", "tt1234567:2:4".extractImdbIdOrNull())
    }

    @Test
    fun extractTmdbId_rejectsUnsupportedFormats() {
        assertNull("".extractTmdbIdOrNull())
        assertNull("tt12345".extractTmdbIdOrNull())
        assertNull("series:imdb:tt12345".extractTmdbIdOrNull())
    }
}
