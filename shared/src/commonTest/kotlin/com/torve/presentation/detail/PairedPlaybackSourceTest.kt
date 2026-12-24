package com.torve.presentation.detail

import com.torve.data.addon.ParsedStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PairedPlaybackSourceTest {
    private val source = ParsedStream("Provider", "1080p", "Show S02E03", directUrl = "https://example.test/secret")

    @Test fun theSameReleaseMatchesAcrossDevicesWithDifferentUrls() {
        val phone = requireNotNull(PairedPlaybackSource.encode(source, "tv", 2, 3))
        val selection = assertNotNull(PairedPlaybackSource.decode(phone, "tv"))
        assertEquals(2, selection.season)
        assertEquals(3, selection.episode)
        assertEquals(PairedPlaybackSource.key(source.copy(directUrl = "https://example.test/different")), selection.key)
        assertNotEquals(PairedPlaybackSource.key(source.copy(addonName = "Other")), selection.key)
    }

    @Test fun movieAndEpisodeReferencesAreNotInterchangeable() {
        val movie = requireNotNull(PairedPlaybackSource.encode(source, "movie", null, null))
        assertNull(PairedPlaybackSource.decode(movie, "tv"))
        assertNull(PairedPlaybackSource.encode(source, "tv", null, null))
        assertNull(PairedPlaybackSource.decode("source-v1:https://example.test/video:2:3", "tv"))
        assertNull(PairedPlaybackSource.decode(movie, "movie")?.season)
    }
}
