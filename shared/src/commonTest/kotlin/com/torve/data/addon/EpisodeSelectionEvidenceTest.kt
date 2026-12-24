package com.torve.data.addon

import com.torve.domain.model.StreamPreferences
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EpisodeSelectionEvidenceTest {
    private val source = ParsedStream(
        "Fixture", "1080p", "Series", fileIdx = 1, isCached = true,
        episodeTarget = StreamEpisodeTarget(1, 2), directUrl = "https://example.invalid/video.mp4",
    )

    private fun eligible(stream: ParsedStream) =
        StreamAutoSelectionPolicy.evaluate(stream, StreamPreferences()).eligible

    @Test
    fun indexedFileWithAnotherEpisodeCannotAutoplay() {
        assertFalse(eligible(source.copy(fileName = "Series.S01E03.mkv", title = "Series.S01E02")))
        assertFalse(eligible(source.copy(fileName = "Series.S02E02.mkv")))
        assertTrue(eligible(source.copy(fileName = "Series.S01E02.mkv")))
    }

    @Test
    fun aQueryCannotOverrideTheMediaFilename() {
        assertFalse(eligible(source.copy(directUrl = "https://example.invalid/Series%2ES01E03%2Emp4?episode=S01E02")))
        assertTrue(eligible(source.copy(directUrl = "https://example.invalid/Series.S01E02.mp4?episode=S01E03")))
    }

    @Test
    fun explicitSecondTagInADoubleEpisodeIsPlayable() {
        for (file in listOf("Series.S01E01E02.mkv", "Series.S01E01-E02.mp4", "Series.S01E01.E02.mkv")) {
            assertTrue(eligible(source.copy(fileName = file)), file)
        }
    }

    @Test
    fun doNotInferAnUnlistedMiddleEpisodeOrAnAudioLabel() {
        for (file in listOf("Series.S01E01-E03.mkv", "Series.S01E01-EAC3.mkv", "Series.S02E01-E02.mkv")) {
            assertFalse(eligible(source.copy(fileName = file)), file)
        }
    }

    @Test
    fun unidentifiedDirectUrlNeedsEvidenceForAutoplayButRemainsManuallySelectable() {
        val unknown = source.copy(fileIdx = null)
        assertFalse(eligible(unknown))
        assertTrue(StreamAutoSelectionPolicy.evaluate(unknown, StreamPreferences(), StreamSelectionContext(automatic = false)).eligible)
        assertTrue(eligible(unknown.copy(episodeTarget = null)))
        assertTrue(eligible(source))
    }
}
