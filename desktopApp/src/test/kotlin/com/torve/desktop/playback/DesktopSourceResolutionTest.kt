package com.torve.desktop.playback

import com.torve.data.addon.ParsedStream
import com.torve.data.addon.StreamEpisodeTarget
import com.torve.data.usenet.ConfiguredNzbSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopSourceResolutionTest {
    private val source = ParsedStream(
        addonName = "Fixture", quality = "1080p", title = "Series",
        infoHash = "a".repeat(40), fileName = "Series.S01E02.mkv",
        episodeTarget = StreamEpisodeTarget(1, 2),
    )

    @Test
    fun selectedSourceRetainsTheRequestedEpisodeAndFileAcrossSessionCopies() {
        val candidate = source.toDesktopSourceCandidate(1)
        val restored = candidate.copy().toParsedStream()
        assertEquals(source.episodeTarget, restored.episodeTarget)
        assertEquals(source.fileName, restored.fileName)
        assertEquals(source.infoHash, restored.infoHash)
        val sibling = source.copy(fileName = "Series.S01E03.mkv", episodeTarget = StreamEpisodeTarget(1, 3))
        val next = sibling.toDesktopSourceCandidate(2).toParsedStream()
        assertEquals(sibling.fileName, next.fileName)
        assertEquals(sibling.episodeTarget, next.episodeTarget)
    }

    @Test
    fun magnetAndProviderIdentitySurviveSelectionWithoutAppearingInDiagnostics() {
        val stream = source.copy(
            magnetUrl = "magnet:?xt=urn:btih:" + source.infoHash + "&dn=PRIVATE_MAGNET",
            fileIdx = 2, accelerationSourceKey = "PRIVATE_REFERENCE",
        )
        val candidate = stream.toDesktopSourceCandidate(0)
        val restored = candidate.toParsedStream()
        assertTrue(stream.magnetUrl == restored.magnetUrl)
        assertTrue(stream.accelerationSourceKey == restored.accelerationSourceKey)
        assertEquals(2, restored.fileIdx)
        assertFalse("PRIVATE_" in candidate.toString())
    }

    @Test
    fun savedIndexerKeepsItsOwnResolverAndOrdinaryTorrentStillRequiresDebrid() {
        val saved = source.copy(
            infoHash = null,
            configuredNzb = ConfiguredNzbSource("PRIVATE_OWNER", "https://example.invalid/PRIVATE_INDEXER", 1, 2),
        )
        val candidate = saved.toDesktopSourceCandidate(0)
        val restored = candidate.toParsedStream()
        assertTrue(saved.configuredNzb == restored.configuredNzb)
        assertFalse(restored.requiresDesktopDebridAccount())
        assertFalse("PRIVATE_" in candidate.toString())
        assertTrue(source.toDesktopSourceCandidate(1).toParsedStream().requiresDesktopDebridAccount())
    }

    @Test
    fun directAndHandoffCandidatesKeepTheirExistingEligibility() {
        val direct = source.copy(
            infoHash = null, directUrl = "https://example.invalid/PRIVATE_VIDEO", addonBaseUrl = "https://example.invalid",
        ).toDesktopSourceCandidate(1)
        assertFalse(direct.toParsedStream().requiresDesktopDebridAccount())
        val handedOff = source.copy(accelerationMemoryId = "PRIVATE_MEMORY").toDesktopSourceCandidate(2)
        assertFalse(handedOff.toParsedStream().requiresDesktopDebridAccount())
        assertFalse("PRIVATE_" in direct.toString())
        assertFalse("PRIVATE_" in handedOff.toString())
    }

    @Test
    fun manuallyConstructedDirectCandidateStillResolvesWithoutAnExtension() {
        val candidate = DesktopPlaybackSourceCandidate(
            "direct", "Library", "Movie", "original", 0, directUrl = "https://example.invalid/file",
        )
        val parsed = candidate.toParsedStream()
        assertEquals(candidate.directUrl, parsed.directUrl)
        assertEquals(null, parsed.episodeTarget)
    }
}
