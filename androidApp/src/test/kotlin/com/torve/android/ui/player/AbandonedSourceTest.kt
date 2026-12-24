package com.torve.android.ui.player

import com.torve.android.player.PlaybackFailure
import com.torve.data.addon.ContinuationPlaybackOutcome
import com.torve.data.addon.ContinuationRetryPlan
import com.torve.data.addon.ContinuationSelectionOrigin
import com.torve.data.addon.ParsedStream
import com.torve.data.addon.SourceContinuationSession
import com.torve.data.addon.playbackFileKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AbandonedSourceTest {
    private val first = ParsedStream("Fixture", "1080p", "Movie", infoHash = "a".repeat(40), fileIdx = 1)
    private val sibling = first.copy(fileIdx = 2)
    private val firstUrl = "https://example.invalid/first"
    private val backup = "https://example.invalid/backup"
    private val session = SourceContinuationSession().apply {
        stageResolvedSource(first, firstUrl, listOf(backup), origin = ContinuationSelectionOrigin.AUTOMATIC)
    }

    @Test
    fun rediscoverySkipsTheFailedFileEvenIfItsUrlChanges() {
        val renewed = first.copy(directUrl = "https://example.invalid/new")
        val plan = ContinuationRetryPlan(listOf(first, renewed, sibling))
        val attempted = session.abandonPlaybackSource(firstUrl, setOf("earlier"), plan)
        assertEquals(setOf("earlier", renewed.playbackFileKey()), attempted)
        assertEquals(sibling, plan.nextCandidate())
        assertNull(plan.nextCandidate())
    }

    @Test
    fun backupCanStartBeforeItsOwnFailureAbandonsTheFile() {
        assertNotNull(session.recordPlaybackStarted(backup))
        val attempted = session.abandonPlaybackSource(backup, emptySet(), null)
        assertEquals(setOf(first.playbackFileKey()), attempted)
    }

    @Test
    fun unrelatedFailureLeavesPendingSelectionAndQueueAlone() {
        val plan = ContinuationRetryPlan(listOf(first, sibling))
        val attempted = session.abandonPlaybackSource("https://example.invalid/other", emptySet(), plan)
        assertEquals(emptySet<String>(), attempted)
        assertEquals(first, plan.nextCandidate())
        assertNotNull(session.recordPlaybackStarted(firstUrl))
    }

    @Test
    fun previouslyRecordedTimeoutUpdatesQueueWithoutChargingTheSourceTwice() {
        val failed = requireNotNull(session.recordPlaybackFailure(firstUrl, ContinuationPlaybackOutcome.STARTUP_TIMEOUT))
        val adjustment = session.reliabilityAdjustment(first)
        val plan = ContinuationRetryPlan(listOf(first, sibling))
        val keys = includeFailedPlaybackSource(failed, emptySet(), plan)
        assertEquals(setOf(first.playbackFileKey()), keys)
        assertEquals(sibling, plan.nextCandidate())
        assertEquals(adjustment, session.reliabilityAdjustment(first))
    }

    @Test
    fun onlyAStalledVodCanUseAnUntriedDistinctBackup() {
        fun eligible(
            failure: PlaybackFailure = PlaybackFailure.STALLED,
            next: String = backup,
            used: Boolean = false,
            liveOrReplay: Boolean = false,
        ) = shouldTryStalledVodBackup(failure, firstUrl, next, used, liveOrReplay)

        assertEquals(true, eligible())
        assertEquals(false, eligible(next = " "))
        assertEquals(false, eligible(next = firstUrl))
        assertEquals(false, eligible(used = true))
        assertEquals(false, eligible(liveOrReplay = true))
        assertEquals(false, eligible(failure = PlaybackFailure.NETWORK))
        assertEquals(false, eligible(failure = PlaybackFailure.PLAYBACK))
    }

    @Test
    fun stalledBackupUsesTheMediaClockEvenWhenTheControlsAreStale() {
        assertEquals(18_335L, stalledResumePositionMs(18_335L, 1_179L, 1_179L))
        assertEquals(5_100L, stalledResumePositionMs(5_100L, 20_000L, 20_000L))
        assertEquals(1_500L, stalledResumePositionMs(null, 1_500L, 1_200L))
        assertEquals(0L, stalledResumePositionMs(0L, -1L, -1L))
    }
}
