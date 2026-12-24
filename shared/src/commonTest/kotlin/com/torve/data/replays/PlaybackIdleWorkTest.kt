package com.torve.data.replays

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackIdleWorkTest {
    @Test fun overlappingPresentationsDeferWorkUntilTheLastOwnerReleases() = runTest {
        val first = Any(); val second = Any()
        val sessions = MutableStateFlow(setOf(first, second))
        var calls = 0
        val result = async { whenPlaybackIdle(sessions) { ++calls } }
        runCurrent()
        assertEquals(0, calls)
        sessions.value = setOf(second); runCurrent()
        assertFalse(result.isCompleted)
        sessions.value = emptySet(); runCurrent()
        assertEquals(1, result.await())
        sessions.value = setOf(first); sessions.value = emptySet(); runCurrent()
        assertEquals(1, calls, "Completed work must not run again")
    }

    @Test fun returningToBrowsingResumesWorkWhileThePreviewDecoderIsRetained() = runTest {
        val decoder = Any(); val presentation = Any()
        ReplayPlaybackActivity.retain(decoder)
        ReplayPlaybackActivity.setPresentationActive(presentation, true)
        try {
            var calls = 0
            val result = async { whenPlaybackIdle { ++calls } }
            runCurrent()
            assertEquals(0, calls)
            ReplayPlaybackActivity.setPresentationActive(presentation, false)
            runCurrent()
            assertEquals(1, result.await())
            assertTrue(ReplayPlaybackActivity.isActive, "Browse work must not wait for preview teardown")
        } finally {
            ReplayPlaybackActivity.setPresentationActive(presentation, false)
            ReplayPlaybackActivity.release(decoder)
        }
    }

    @Test fun playbackCancelsAnInFlightRebuildAndRestartsItAfterRelease() = runTest {
        val sessions = MutableStateFlow(emptySet<Any>())
        val cancelled = CompletableDeferred<Unit>()
        var starts = 0
        val result = async { whenPlaybackIdle(sessions) {
            starts++
            if (starts == 1) try { awaitCancellation() } finally { cancelled.complete(Unit) }
            "ready"
        } }
        runCurrent()
        sessions.value = setOf(Any()); runCurrent()
        assertTrue(cancelled.isCompleted)
        assertFalse(result.isCompleted)
        sessions.value = emptySet(); runCurrent()
        assertEquals("ready", result.await())
        assertEquals(2, starts)
    }

    @Test fun replacingPendingRequestsRunsOnlyTheNewestRefreshAndDisposalCancelsTheWait() = runTest {
        val sessions = MutableStateFlow(setOf(Any()))
        val values = mutableListOf<Int>()
        var pending = launch { whenPlaybackIdle(sessions) { values += 0 } }
        repeat(20) { value ->
            pending.cancelAndJoin()
            pending = launch { whenPlaybackIdle(sessions) { values += value } }
            runCurrent()
        }
        assertTrue(values.isEmpty())
        sessions.value = emptySet(); runCurrent(); pending.join()
        assertEquals(listOf(19), values)
        sessions.value = setOf(Any())
        val disposed = launch { whenPlaybackIdle(sessions) { values += 99 } }
        runCurrent(); disposed.cancelAndJoin()
        sessions.value = emptySet(); runCurrent()
        assertEquals(listOf(19), values)
    }
}
