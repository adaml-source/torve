package com.torve.data.addon

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MagnetPackRetryTest {
    private val hash = "a".repeat(40)
    private val first = ParsedStream("Fixture", "1080p", "Series.S01E02",
        magnetUrl = "magnet:?xt=urn:btih:$hash&tr=one", fileName = "Series.S01E02.H264.mkv")
    private val reordered = first.copy(magnetUrl = "magnet:?tr=two&xt=urn:btih:${hash.uppercase()}")

    @Test
    fun failedMagnetFileKeepsItsSiblingWithoutAnExplicitHashOrIndex() {
        val alternate = first.copy(fileName = "Series.S01E02.HEVC.mkv")
        val merged = deduplicateStreams(listOf(first, alternate))
        assertEquals(2, merged.size)
        val plan = ContinuationRetryPlan(merged)
        plan.markFailed(first)
        assertEquals(alternate, plan.nextCandidate())
        assertNull(plan.nextCandidate())
    }

    @Test
    fun trackerAndParameterOrderDoNotRetryTheSameTorrentFile() {
        assertEquals(first.playbackFileKey(), reordered.playbackFileKey())
        val plan = ContinuationRetryPlan(listOf(first, reordered))
        plan.markFailed(first)
        assertNull(plan.nextCandidate())
    }

    @Test
    fun differentTorrentsWithTheSameFilenameRemainDistinct() {
        val other = first.copy(magnetUrl = "magnet:?xt=urn:btih:" + "b".repeat(40))
        assertEquals(2, ContinuationRetryPlan(listOf(first, other)).remainingCount())
    }

    @Test
    fun serviceBackedAndMixedRoutesPreserveTheirPreviousKey() {
        assertEquals("memory", continuationSourceKey(first.copy(accelerationMemoryId = "memory")))
        assertEquals("service", continuationSourceKey(first.copy(accelerationSourceKey = "service")))
        assertEquals(first.magnetUrl, continuationSourceKey(first.copy(directUrl = "https://example.invalid/file")))
    }
}
