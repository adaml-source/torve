package com.torve.data.addon

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AppleQueueBoundaryTest {
    private val first = ParsedStream("Fixture", "1080p", "Series", fileIdx = 0,
        directUrl = "https://example.invalid/stream?episode=1")

    @Test
    fun unrelatedIndexZeroRowsDoNotShareTheFailedEpisode() {
        val other = first.copy(directUrl = "https://other.invalid/stream?episode=1")
        val second = first.copy(directUrl = "https://example.invalid/stream?episode=2")
        val plan = ContinuationRetryPlan(listOf(first, other, second, first))
        plan.markFailed(first)
        assertEquals(other, plan.nextCandidate())
        assertEquals(second, plan.nextCandidate())
        assertNull(plan.nextCandidate())
    }

    @Test
    fun rotatingLinksDoNotRetryTheSameKnownFile() {
        val known = first.copy(infoHash = "a".repeat(40), directUrl = "https://example.invalid/file?token=first")
        val renewed = known.copy(directUrl = "https://example.invalid/file?token=second")
        val plan = ContinuationRetryPlan(listOf(known, renewed))
        plan.markFailed(known)
        assertNull(plan.nextCandidate())
    }
}
