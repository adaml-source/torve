package com.torve.desktop.playback

import com.torve.data.addon.ParsedStream
import com.torve.data.addon.StreamEpisodeTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopAutomaticEpisodeTest {
    private val row = ParsedStream(
        "Fixture", "1080p", "Series", fileIdx = 1, fileName = "Series.S01E01.mkv",
        episodeTarget = StreamEpisodeTarget(1, 2), infoHash = "a".repeat(40), score = 99,
    )

    @Test
    fun higherScoringSiblingCannotStealTheRequestedEpisode() {
        val first = row.toDesktopSourceCandidate(0)
        val second = row.copy(fileName = "Series.S01E02.mkv", fileIdx = 2, score = 72).toDesktopSourceCandidate(1)
        val candidates = listOf(first, second)
        assertEquals(second.candidateId, desktopRecommendedSource(candidates)?.candidateId)
        assertEquals(2, candidates.size)
    }

    @Test
    fun incompatibleOrUnknownDirectFilesDoNotAutoplay() {
        val unknown = row.copy(infoHash = null, fileIdx = null, fileName = null, directUrl = "https://example.invalid/video.mp4")
        assertNull(desktopRecommendedSource(listOf(row.toDesktopSourceCandidate(0), unknown.toDesktopSourceCandidate(1))))
    }

    @Test
    fun movieRankingAndMultipleEligibleEncodesKeepScoreOrder() {
        val movie = row.copy(episodeTarget = null)
        val higher = movie.toDesktopSourceCandidate(0)
        val lower = movie.copy(score = 40).toDesktopSourceCandidate(1)
        assertEquals(higher, desktopRecommendedSource(listOf(lower, higher)))
        val both = row.copy(fileName = "Series.S01E01-E02.mkv").toDesktopSourceCandidate(0)
        val single = row.copy(score = 70, fileName = "Series.S01E02.mkv").toDesktopSourceCandidate(1)
        assertEquals(both, desktopRecommendedSource(listOf(single, both)))
    }
}
