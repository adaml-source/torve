package com.torve.data.addon

import com.torve.domain.model.DeviceCodecCaps
import com.torve.domain.model.StartupConfidenceReasonCode
import com.torve.domain.model.StreamPreferences
import com.torve.domain.model.StreamQuality
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecoveryBoundaryTest {
    private val selector = StreamSelector(StreamScorer())
    private val caps = DeviceCodecCaps(supportsHevc = true)
    private val original = ParsedStream("Fixture", "1080p", "Show", directUrl = "https://example.invalid/a", codec = "HEVC")
    private val lower = original.copy(quality = "720p", directUrl = "https://example.invalid/b")
    private val lowest = lower.copy(quality = "480p", directUrl = "https://example.invalid/c")
    private val ceiling = StreamPreferences(maxQuality = StreamQuality.SD_480P)

    @AfterTest
    fun clearHistory() = StreamRuntimeTelemetry.clearForTest()

    @Test
    fun steppingDownFrom1080pCannotRaiseAnExplicit480pCeiling() {
        assertNull(selector.selectFallbackAfterCodecError(original, listOf(lower), ceiling, caps))
        assertEquals("480p", selector.selectFallbackAfterCodecError(original, listOf(lower, lowest), ceiling, caps)?.quality)
    }

    @Test
    fun explicitRecoveryCapAlsoIntersectsTheUserLimit() {
        val avc = lower.copy(codec = "H264")
        assertNull(selector.selectFallbackAfterCodecError(original, listOf(avc), ceiling, caps, StreamQuality.HD_720P))
        assertNull(selector.selectFallbackAfterCodecError(original, listOf(lower), StreamPreferences(), caps, StreamQuality.SD_480P))
    }

    @Test
    fun allowedRecoveryStillPrefersSafeCodecAndStepsDownWhenUnrestricted() {
        val any = StreamPreferences(maxQuality = StreamQuality.UNKNOWN)
        val avc = lowest.copy(codec = "H264")
        assertEquals("H264", selector.selectFallbackAfterCodecError(original, listOf(lower, avc), any, caps)?.codec)
        assertEquals("720p", selector.selectFallbackAfterCodecError(original, listOf(lower), any, caps)?.quality)
    }

    @Test
    fun unknownDirectEpisodeNeedsEvidenceForAutoplayButRemainsSelectable() {
        val row = original.copy(fileName = "unknown.mkv", episodeTarget = StreamEpisodeTarget(1, 2))
        val preferences = StreamPreferences()
        assertTrue(StreamAutoSelectionPolicy.evaluate(row, preferences, StreamSelectionContext(automatic = false)).eligible)
        assertFalse(StreamAutoSelectionPolicy.evaluate(row, preferences).eligible)
        assertTrue(selector.rankPlayableVariants(listOf(row), preferences, caps).isEmpty())
    }

    @Test
    fun directFileEvidenceIsCheckedWithoutTreatingQueryAsEpisodeMetadata() {
        val wanted = StreamEpisodeTarget(1, 2)
        val stream = original.copy(title = "Show.S01E02", episodeTarget = wanted)
        fun eligible(value: ParsedStream) = StreamAutoSelectionPolicy.evaluate(value, StreamPreferences()).eligible
        val wrongFile = stream.copy(directUrl = "https://example.invalid/Show%2ES01E03%2Emkv?tag=S01E02")
        assertFalse(eligible(wrongFile))
        assertFalse(eligible(wrongFile.copy(fileIdx = 1)))
        assertTrue(eligible(stream.copy(title = "Show", directUrl = "https://example.invalid/Show.S01E02.mkv?tag=S01E03#S01E03")))
        assertTrue(eligible(stream.copy(directUrl = "https://example.invalid/video.mp4?tag=S01E03")))
        assertFalse(eligible(stream.copy(title = "Show.S01E03", fileName = "unknown.mkv")))
    }

    @Test
    fun ordinaryMovieAndIdentifiedEpisodesKeepAutomaticPlayback() {
        val row = original.copy(fileName = "unknown.mkv", episodeTarget = StreamEpisodeTarget(1, 2))
        val evidence = row.copy(accelerationConfidenceReasons = listOf(StartupConfidenceReasonCode.EXACT_EPISODE_MATCH))
        for (stream in listOf(original, row.copy(title = "Show.S01E02"), row.copy(fileName = "1x02.mkv"),
            row.copy(fileIdx = 0), evidence)) {
            assertEquals(1, selector.rankPlayableVariants(listOf(stream), StreamPreferences(), caps).size)
        }
        assertFalse(StreamAutoSelectionPolicy.evaluate(evidence.copy(fileName = "Show.S01E03.mkv"), StreamPreferences()).eligible)
    }
}
