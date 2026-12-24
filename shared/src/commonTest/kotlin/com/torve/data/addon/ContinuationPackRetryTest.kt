package com.torve.data.addon

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ContinuationPackRetryTest {
    private val first = ParsedStream(
        addonName = "Fixture", quality = "1080p", title = "Series.S01E02.WEB-DL",
        infoHash = "a".repeat(40), fileIdx = 1, accelerationMemoryId = "shared-pack",
    )

    @Test
    fun failureKeepsAlternateEncodeFromTheSamePackInTheRankedQueue() {
        val alternate = first.copy(fileIdx = 2, codec = "H264")
        val merged = deduplicateStreams(listOf(first, alternate, alternate))
        val ranked = StreamContinuationSelector { 0 }
            .rankSourcesForContinuation(merged, SourceProfile.from(first))
            .map { it.stream }
        assertEquals(2, ranked.size)
        val plan = ContinuationRetryPlan(ranked)
        plan.markAttempted(first)
        assertEquals(alternate, plan.nextCandidate())
        plan.markFailed(alternate)
        assertNull(plan.nextCandidate())
    }

    @Test
    fun sameFileWithDifferentServiceIdentifiersIsTriedOnlyOnce() {
        val duplicate = first.copy(accelerationMemoryId = "other", infoHash = first.infoHash?.uppercase())
        val plan = ContinuationRetryPlan(listOf(first, duplicate))
        plan.markFailed(first)
        assertEquals(0, plan.remainingCount())
    }

    @Test
    fun sourceFailureDoesNotChargeItsSiblingForMoreThanTheProviderPenalty() {
        val sibling = first.copy(fileIdx = 2)
        val independent = first.copy(infoHash = "b".repeat(40), accelerationMemoryId = "other")
        val session = SourceContinuationSession()
        val url = "https://example.invalid/fixture"
        session.stageResolvedSource(first, url, origin = ContinuationSelectionOrigin.AUTOMATIC)
        val failed = session.recordPlaybackFailure(url, ContinuationPlaybackOutcome.PLAYBACK_ERROR)
        assertEquals(first, failed)
        assertTrue(session.reliabilityAdjustment(first) < session.reliabilityAdjustment(independent))
        assertEquals(session.reliabilityAdjustment(independent), session.reliabilityAdjustment(sibling))
    }

    @Test
    fun indexedProviderMagnetAndOpaqueRoutesRetainTheSibling() {
        for (row in listOf(
            first.copy(accelerationMemoryId = null, accelerationSourceKey = "pack"),
            first.copy(infoHash = null, accelerationMemoryId = null, accelerationSourceKey = "pack"),
            first.copy(infoHash = null, accelerationMemoryId = null, magnetUrl = "magnet:?xt=urn:btih:" + "a".repeat(40)),
            first.copy(infoHash = null, accelerationMemoryId = null, directUrl = "https://example.invalid/pack"),
        )) {
            val sibling = row.copy(fileIdx = 2)
            val plan = ContinuationRetryPlan(listOf(row, sibling))
            plan.markFailed(row)
            assertEquals(sibling, plan.nextCandidate())
            assertNull(plan.nextCandidate())
        }
    }

    @Test
    fun namedUnindexedFilesAndDistinctDirectAlternativesUseTheirOwnRetrySlot() {
        val base = first.copy(fileIdx = null, accelerationMemoryId = null)
        for ((a, b) in listOf(
            base.copy(fileName = "a.mkv") to base.copy(fileName = "b.mkv"),
            base.copy(directUrl = "https://example.invalid/a") to base.copy(directUrl = "https://example.invalid/b"),
        )) {
            val plan = ContinuationRetryPlan(listOf(a, b, b))
            plan.markFailed(a)
            assertEquals(b, plan.nextCandidate())
            assertNull(plan.nextCandidate())
        }
    }

    @Test
    fun ordinaryUnindexedRoutesKeepExistingFragmentAndServiceSemantics() {
        val direct = first.copy(infoHash = null, fileIdx = null, accelerationMemoryId = null,
            directUrl = "https://example.invalid/show")
        val fragment = direct.copy(directUrl = direct.directUrl + "#track")
        assertEquals(1, ContinuationRetryPlan(listOf(direct, fragment)).remainingCount())
        val samePack = listOf(direct, fragment).map { it.copy(infoHash = first.infoHash) }
        assertEquals(1, ContinuationRetryPlan(samePack).remainingCount())
        val service = direct.copy(accelerationMemoryId = "unchanged")
        assertEquals("unchanged", continuationSourceKey(service))
    }
}
