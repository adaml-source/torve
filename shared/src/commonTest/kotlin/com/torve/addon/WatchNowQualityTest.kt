package com.torve.addon

import com.torve.data.addon.*
import com.torve.domain.model.*
import kotlin.test.*

class WatchNowQualityTest {
    private val caps = DeviceCodecCaps(true, true, true, true, true)
    private val selector = StreamSelector(StreamScorer())
    private val rules = WatchNowQuality(2160, 1080, 512, 10 * 1024)
    private val preferences = StreamPreferences(allow4kAuto = true, watchNowQuality = rules)
    private fun source(resolution: String, size: String?, name: String = "Torrentio") =
        ParsedStream(name, resolution, "Example", size = size, isCached = true)

    @Test fun orderCanBeChangedForTorrentsWithoutChangingRegularStreams() {
        val sources = listOf(source("4K", "9 GB"), source("1080p", "4 GB"))
        assertEquals("1080p", selector.rankPlayableVariants(sources, preferences, caps).first().quality)
        assertEquals("4K", selector.rankPlayableVariants(sources.map { it.copy(addonName = "Video") }, preferences, caps).first().quality)
        assertEquals("1080p", selector.rankPlayableVariants(sources, preferences.copy(maxQuality = StreamQuality.FHD_1080P), caps).first().quality)
    }

    @Test fun boundsAreInclusiveAndUnknownFilesStayManualEvenForBestAvailable() {
        val files = listOf("511 MB", "512 MB", "10 GB", "10.1 GB", "10,4 GB", null, "Unknown", "0 MB").map { source("1080p", it) }
        val allowed = selector.rankWithPresetFallback(files, preferences.copy(sourceFallbackPolicy = SourceFallbackPolicy.BEST_AVAILABLE), caps)
        assertEquals(setOf("512 MB", "10 GB"), allowed.map { it.size }.toSet())
        assertTrue(files.all { StreamAutoSelectionPolicy.evaluate(it, preferences, StreamSelectionContext(automatic = false)).eligible })
        assertTrue(rules.withinSizeRange(source("1080p", "90 GB", "Video")))
        assertTrue(rules.withinSizeRange(source("1080p", null, "Usenet")))
        assertTrue(WatchNowQuality().withinSizeRange(source("1080p", null)))
    }

    @Test fun malformedSavedValuesAndReversedBoundsFallBackToAutomatic() {
        assertEquals(rules, WatchNowQuality.decode(rules.encoded()))
        assertEquals(WatchNowQuality(), WatchNowQuality.decode("2160,0,500,40"))
        assertEquals(WatchNowQuality(), WatchNowQuality.decode("bad"))
    }

    @Test fun exactThenSmallerThenLargerThenUnknown() {
        val hd = WatchNowQuality(1080)
        val labels = listOf("Unknown", "4K HDR", "720p", "1080p H264")
        assertEquals(labels.reversed(), labels.sortedBy { hd.rank(it) })
        assertEquals(0, rules.rank("3840x2160"))
        assertEquals(0, hd.rank("FHD"))
    }
}
