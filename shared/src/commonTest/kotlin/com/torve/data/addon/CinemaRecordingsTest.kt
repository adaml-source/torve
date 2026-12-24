package com.torve.data.addon

import com.torve.domain.model.DeviceCodecCaps
import com.torve.domain.model.SourceFallbackPolicy
import com.torve.domain.model.StreamPreferences
import com.torve.domain.model.StreamQuality
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CinemaRecordingsTest {
    private val copy = ParsedStream("Fixture", "1080p", "Example 2024 1080p WEB-DL", infoHash = "a".repeat(40),
        codec = "H264", size = "2 GB", isCached = true)
    private val recording = copy.copy(title = "Example 2024 1080p HDCAM", quality = "1080p",
        infoHash = "b".repeat(40), isCached = true, seeds = 900)

    @Test
    fun recognisesCinemaRecordings() {
        listOf("Example.2024.1080p.HDCAM.x264", "Example 2024 HD-CAM", "Example.CAMRip.2024", "Example 2024 HQCAM",
            "Example.2024.HDTS.1080p", "Example 2024 HD-TS", "Example.2024.TELESYNC.x264", "Example 2024 TSRip",
            "Example 2024 HDTC", "Example 2024 PreDVDRip", "Example.2024.1080p.CAM.x264", "Example.2024.TS.1080p.x264",
            "Example (2024) 1080p TS").forEach { assertTrue(isCinemaRecording(it), it) }
    }

    @Test
    fun leavesProperCopiesAlone() {
        listOf("Cam 2018 1080p WEB-DL", "CAM.2018.1080p.NF.WEBRip", "Cam (2018)", "CAM", "Example 2024 1080p BluRay DTS",
            "Example.2024.1080p.DTS-HD.MA.TS.BluRay", "Example.2024.1080p.ts", "EXAMPLE.2024.1080P.TS", "Example S01E02 720p HDTV.ts",
            "Camp Rock 2008 1080p", "Webcam 2024 1080p", "Example 2024 1080p x264").forEach { assertFalse(isCinemaRecording(it), it) }
    }

    @Test
    fun anyProperCopyComesBeforeACinemaRecording() {
        assertEquals(listOf(copy.title, recording.title),
            StreamScorer().scoreAll(listOf(recording, copy), StreamPreferences()).map { it.title })
        assertEquals(copy.title, StreamSelector(StreamScorer())
            .rankPlayableVariants(listOf(recording, copy), StreamPreferences(), DeviceCodecCaps.SAFE_BASELINE).first().title)
    }

    @Test
    fun bestAvailablePrefersAProperCopyBelowTheMinimumQuality() {
        val smaller = copy.copy(title = "Example 2024 720p WEB-DL", quality = "720p")
        val preferences = StreamPreferences(minQuality = StreamQuality.FHD_1080P, sourceFallbackPolicy = SourceFallbackPolicy.BEST_AVAILABLE)
        val selector = StreamSelector(StreamScorer())
        assertEquals(smaller.title, selector.rankWithPresetFallback(listOf(recording, smaller), preferences,
            DeviceCodecCaps.SAFE_BASELINE).first().title)
        assertEquals(listOf(recording.title), selector.rankWithPresetFallback(listOf(recording), preferences,
            DeviceCodecCaps.SAFE_BASELINE).map { it.title })
    }

    @Test
    fun aCinemaRecordingStaysAvailableWhenNothingElseExists() {
        assertEquals(1, StreamSelector(StreamScorer())
            .rankPlayableVariants(listOf(recording), StreamPreferences(), DeviceCodecCaps.SAFE_BASELINE).size)
    }

    @Test
    fun theFileNameCountsWhenTheTitleSaysNothing() {
        assertTrue(copy.copy(title = "Example", fileName = "Example.2024.1080p.HDCAM.mkv").isCinemaRecording())
    }
}
