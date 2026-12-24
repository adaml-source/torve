package com.torve.data.addon

import com.torve.domain.model.DeviceCodecCaps
import com.torve.domain.model.SourceLanguageMatchMode
import com.torve.domain.model.StreamPreferences
import com.torve.domain.model.StreamQuality
import com.torve.domain.model.UnknownSourceMetadataPolicy
import com.torve.domain.model.WatchNowQuality
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SourceSelectionRegressionTest {
    private val selector = StreamSelector(StreamScorer())
    private val caps = DeviceCodecCaps.SAFE_BASELINE
    private val preferences = StreamPreferences()
    private val first = ParsedStream("Fixture", "1080p", "Example S01 Complete", infoHash = "a".repeat(40),
        fileIdx = 1, codec = "H264", size = "2 GB", isCached = true)

    @Test
    fun distinctPackFilesRemainAvailableAfterCodecFailure() {
        val alternate = first.copy(fileIdx = 2, quality = "720p")
        val duplicate = first.copy(infoHash = first.infoHash?.uppercase())
        val choices = deduplicateStreams(listOf(first, duplicate, alternate, first.copy(fileIdx = null)))
        assertEquals(listOf(1, 2, null), choices.map { it.fileIdx })
        try {
            val next = selector.selectFallbackAfterCodecError(first, listOf(first, duplicate, alternate), preferences, caps)
            assertEquals(2, next?.fileIdx)
            assertNull(selector.selectFallbackAfterCodecError(first, listOf(first, duplicate), preferences, caps))
            assertTrue(selector.rankPlayableVariants(choices, preferences.copy(excludeSeasonPacks = true), caps).isEmpty())
        } finally {
            StreamRuntimeTelemetry.clearForTest()
        }
    }

    @Test
    fun explicitEpisodeMismatchAndAmbiguousPacksDoNotWinAutomaticSelection() {
        val target = StreamEpisodeTarget(1, 2)
        val pack = first.copy(episodeTarget = target, fileIdx = null)
        for (name in listOf("S01E03", "1x03", "Episode 3", "S01E01E03", "unknown")) {
            val wrong = pack.copy(fileName = "Show.$name.mkv")
            assertTrue(selector.rankPlayableVariants(listOf(wrong), preferences, caps).isEmpty(), name)
        }
        val tagged = pack.copy(fileName = "Show.S01E02.mkv")
        val indexed = pack.copy(fileIdx = 2)
        assertEquals(2, selector.rankPlayableVariants(listOf(tagged, indexed), preferences, caps).size)
        assertTrue(selector.rankPlayableVariants(listOf(indexed.copy(fileName = "Show.S01E03.mkv")), preferences, caps).isEmpty())
        assertEquals(false, target.matchesFile("Episode 3.mkv"))
        assertEquals(false, target.matchesFile("Show.S01E01E03.mkv"))
        assertEquals(true, target.matchesFile("Show.S01E01E02.mkv"))
        assertNull(target.matchesFile("unknown.mkv"))
    }

    @Test
    fun unknownResolutionCannotSatisfyAnExplicitFloor() {
        val source = StreamParser.parse(StremioStream(title = "Example", url = "https://example.invalid/video"))
        assertEquals(StreamQuality.UNKNOWN, StreamQuality.fromString(source.quality))
        assertTrue(selector.rankPlayableVariants(listOf(source), preferences.copy(minQuality = StreamQuality.FHD_1080P), caps).isEmpty())
        assertTrue(selector.rankPlayableVariants(listOf(source), preferences, caps).isNotEmpty())
    }

    @Test
    fun decimalSizeAgreesAcrossExtractionAndHourlyAndFileLimits() {
        val floor = preferences.copy(minSourceSizePerHourBytes = 2L * 1024 * 1024 * 1024,
            unknownSourceSizePolicy = UnknownSourceMetadataPolicy.REJECT)
        for (size in listOf("1,5 GB", "1.5 GB", "1,5 GiB", "1536 MiB")) {
            val parsed = StreamParser.parse(StremioStream(title = "Example 1080p\n💾 $size"))
            val candidate = first.copy(size = parsed.size)
            assertEquals(1536 * 1048576L, parseStreamSizeBytes(parsed.size), size)
            assertFalse(WatchNowQuality(minMb = 2048).withinSizeRange(candidate))
            assertTrue(WatchNowQuality(minMb = 1536, maxMb = 1536).withinSizeRange(candidate))
            assertEquals(StreamRejectionReason.BELOW_MINIMUM_SIZE_PER_HOUR,
                StreamAutoSelectionPolicy.evaluate(candidate, floor, StreamSelectionContext(3_600_000L)).rejectionReason)
            assertTrue(StreamAutoSelectionPolicy.evaluate(candidate, floor, StreamSelectionContext(2_700_000L)).eligible)
        }
        assertEquals(StreamRejectionReason.UNKNOWN_SIZE,
            StreamAutoSelectionPolicy.evaluate(first.copy(size = null), floor, StreamSelectionContext(3_600_000L)).rejectionReason)
        assertNull(parseStreamSizeBytes("1,2.3 GB"))
    }

    @Test
    fun languageBreaksSaturatedScoreTiesInEitherOrder() {
        val en = ParsedStream("english", "1080p", "Example 1080p", directUrl = "https://english.invalid/a",
            codec = "H264", size = "2 GB", isCached = true, languages = listOf("en"))
        val de = en.copy(addonName = "german", directUrl = "https://german.invalid/a", languages = listOf("de"))
        val pref = preferences.copy(preferredAudioLanguages = listOf("de"))
        for (rows in listOf(listOf(en, de), listOf(de, en))) {
            assertEquals("german", selector.rankPlayableVariants(rows, pref, caps).first().addonName)
            assertEquals("german", selector.rankPlayableVariants(rows,
                pref.copy(sourceLanguageMatchMode = SourceLanguageMatchMode.REQUIRE), caps).single().addonName)
            assertEquals(rows.first().addonName, selector.rankPlayableVariants(rows, preferences, caps).first().addonName)
        }
    }
}
