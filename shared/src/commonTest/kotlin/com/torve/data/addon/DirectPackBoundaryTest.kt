package com.torve.data.addon

import kotlin.test.Test
import kotlin.test.assertEquals

class DirectPackBoundaryTest {
    private val source = ParsedStream("Fixture", "1080p", "Series", fileIdx = 0)
    private val base = "https://example.invalid/stream"

    @Test
    fun unrelatedZeroIndicesDoNotMergeAcrossHostsOrEpisodes() {
        val first = source.copy(directUrl = "$base?episode=1")
        val second = source.copy(directUrl = "$base?episode=2")
        val third = source.copy(directUrl = "https://other.invalid/stream?episode=1")
        val rows = listOf(first, second, third, first)
        assertEquals(listOf(first, second, third), deduplicateStreams(rows))
    }

    @Test
    fun sameDirectEndpointKeepsDistinctIndices() {
        val first = source.copy(directUrl = base)
        val second = first.copy(fileIdx = 1)
        assertEquals(listOf(first, second), deduplicateStreams(listOf(first, first, second)))
    }

    @Test
    fun rotatingLinksForOneIndexedTorrentStillReferToOneFile() {
        val first = source.copy(infoHash = "a".repeat(40), directUrl = "$base?token=first")
        val renewed = first.copy(infoHash = first.infoHash?.uppercase(), directUrl = "$base?token=second")
        assertEquals(listOf(first), deduplicateStreams(listOf(first, renewed)))
    }

    @Test
    fun opaqueIndexedSourcesAreScopedByTheirServiceIdentity() {
        val first = source.copy(accelerationSourceKey = "one")
        val second = source.copy(accelerationSourceKey = "two")
        val sibling = first.copy(fileIdx = 1)
        assertEquals(listOf(first, second, sibling), deduplicateStreams(listOf(first, second, sibling, first)))
    }

    @Test
    fun unindexedPackWithKnownFilenamesKeepsAlternativeEncodes() {
        val first = source.copy(fileIdx = null, infoHash = "a".repeat(40), fileName = "a.mkv")
        val second = first.copy(fileName = "b.mkv")
        assertEquals(listOf(first, second), deduplicateStreams(listOf(first, second, first)))
    }
}
