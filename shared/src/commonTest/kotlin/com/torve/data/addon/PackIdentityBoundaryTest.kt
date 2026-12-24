package com.torve.data.addon

import kotlin.test.Test
import kotlin.test.assertEquals

class PackIdentityBoundaryTest {
    private val source = ParsedStream("Fixture", "720p", "Season 1 complete", infoHash = "a".repeat(40))

    @Test
    fun distinctUnindexedDirectAlternativesRetainTheirOwnPlaybackRoute() {
        val east = source.copy(directUrl = "https://example.invalid/a")
        val west = source.copy(directUrl = "https://example.invalid/b")
        val variants = listOf(east, east, west)
        assertEquals(2, deduplicateStreams(variants).size)
        assertEquals(2, variants.distinctBy { it.playbackFileKey() }.size)
    }

    @Test
    fun indexedFilesRemainDistinctWhenOnlyTheServiceRouteIsKnown() {
        for (row in listOf(
            source.copy(infoHash = null, accelerationMemoryId = "pack"),
            source.copy(infoHash = null, accelerationSourceKey = "pack"),
            source.copy(infoHash = null, directUrl = "https://example.invalid/pack"),
        )) {
            val files = listOf(row.copy(fileIdx = 1), row.copy(fileIdx = 2), row.copy(fileIdx = 2))
            assertEquals(2, deduplicateStreams(files).size)
            assertEquals(2, files.distinctBy { it.playbackFileKey() }.size)
        }
    }

    @Test
    fun indexedTorrentCanUseMoreThanOneProviderEndpoint() {
        val one = source.copy(fileIdx = 1, directUrl = "https://one.invalid")
        val two = one.copy(directUrl = "https://two.invalid")
        assertEquals(1, deduplicateStreams(listOf(one, two)).size)
    }
}
