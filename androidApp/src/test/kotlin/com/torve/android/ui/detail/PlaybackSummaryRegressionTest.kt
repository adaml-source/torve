package com.torve.android.ui.detail

import com.torve.data.addon.ParsedStream
import com.torve.data.addon.SourceTrackLanguagePolicy
import com.torve.data.addon.playbackFileKey
import com.torve.domain.model.CandidateProvenance
import com.torve.domain.model.CandidateProvenanceKind
import com.torve.domain.model.ReadinessState
import com.torve.domain.model.StartupCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSummaryRegressionTest {
    private val failed = ParsedStream("Fixture", "720p", "Failed", directUrl = "https://example.invalid/a", score = 95)
    private val verified = failed.copy(title = "Verified", directUrl = "https://example.invalid/b",
        score = 75, trackLanguagesVerified = true)

    private fun ready(row: ParsedStream) = StartupCandidate(
        streamKey = row.playbackFileKey(), title = row.title, qualityLabel = row.quality,
        addonName = row.addonName, readinessState = ReadinessState.READY_NOW,
        provenance = CandidateProvenance(CandidateProvenanceKind.STARTUP_FETCH),
    )

    private fun summary(rows: List<ParsedStream>, candidates: List<StartupCandidate> = emptyList()): DetailPlaybackSummary {
        return summarizePlaybackOptions(rows, candidates) {
            SourceTrackLanguagePolicy.canRecommend(it, readable = true)
        }
    }

    @Test
    fun readableButUnverifiedRowsAreNeitherFastStartNorBestFit() {
        val result = summary(listOf(failed), listOf(ready(failed)))
        assertEquals(0, result.fastStart)
        assertEquals(0, result.recommended)
        assertEquals(0, result.readyNow)
        assertEquals(1, result.more)
    }

    @Test
    fun verifiedScore75CountsAsBestFitWithNoStartupEntry() {
        val result = summary(listOf(verified))
        assertEquals(1, result.recommended)
        assertEquals(1, result.readyNow)
        assertEquals(0, result.more)
    }

    @Test
    fun absentStartupEntriesCannotReduceMoreOptions() {
        val result = summary(listOf(verified.copy(score = 69)), listOf(ready(failed)))
        assertEquals(1, result.more)
        assertEquals(0, result.fastStart)
    }

    @Test
    fun everyVisibleOptionIsCountedInExactlyOnePickerGroup() {
        val fast = verified.copy(directUrl = "https://example.invalid/c", score = 98)
        val result = summary(listOf(failed, fast, verified), listOf(ready(fast), ready(failed)))
        assertEquals(1, result.fastStart)
        assertEquals(1, result.recommended)
        assertEquals(1, result.more)
        assertEquals(result.total, result.fastStart + result.recommended + result.more)
    }

    @Test
    fun tvRowIdsAreStableAcrossSortingAndDoNotContainTheLocator() {
        val row = verified.copy(directUrl = "https://example.invalid/fixture-marker", fileIdx = 1)
        val sameFile = row.copy(score = 99, trackLanguagesVerified = false)
        val sibling = row.copy(fileIdx = 2)
        assertTrue("fixture-marker" !in row.streamRowId())
        assertEquals(row.streamRowId(), sameFile.streamRowId())
        assertTrue(row.streamRowId() != sibling.streamRowId())
    }

    @Test
    fun pickerMatchesPlayerAcrossDirectAndAcceleratedKeys() {
        for (row in listOf(verified, verified.copy(accelerationMemoryId = "fixture"),
            verified.copy(directUrl = null, accelerationSourceKey = "candidate"),
            verified.copy(infoHash = "abc", fileIdx = 1))) {
            assertTrue(row.streamUiKey() == row.playbackFileKey())
        }
    }
}
