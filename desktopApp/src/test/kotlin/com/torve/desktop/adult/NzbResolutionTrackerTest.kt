package com.torve.desktop.adult

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlin.test.*

class NzbResolutionTrackerTest {
    @Test fun aFailedAttemptCanBeRetriedWhileOtherRowsKeepResolving() = runTest {
        val tracker = NzbResolutionTracker()
        assertTrue(tracker.start("first"))
        assertTrue(tracker.start("other"))
        val other = launch { tracker.run("other") { awaitCancellation() } }
        runCurrent()
        val failure = tracker.run("first") { Result.failure<String>(IllegalStateException("TorBox timeout")) }
        assertTrue(failure.isFailure)
        assertFalse(tracker.isWorking("first"))
        assertTrue(tracker.isWorking("other"))
        assertTrue(tracker.start("first"))
        assertFalse(tracker.start("first"), "A second click must not submit another NZB")
        assertEquals("ready", tracker.run("first") { "ready" })
        other.cancelAndJoin()
        assertFalse(tracker.isWorking("other"))
    }

    @Test fun cancellationAndUnexpectedQueueErrorsReleaseTheRow() = runTest {
        val tracker = NzbResolutionTracker()
        assertTrue(tracker.start("cancelled"))
        val task = launch { tracker.run("cancelled") { awaitCancellation() } }
        runCurrent()
        task.cancelAndJoin()
        assertTrue(tracker.start("cancelled"))
        assertFailsWith<IllegalStateException> {
            tracker.run("cancelled") { error("local queue unavailable") }
        }
        assertTrue(tracker.start("cancelled"))
    }
}
