package com.torve.data.addon

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrackInspectionRegressionTest {
    private val rows = (1..15).map { ParsedStream("Fixture", "720p", "$it", directUrl = "https://example.invalid/$it") }

    private class Inspector(val latency: Long = 0) : SourceTrackInspector {
        val checked = mutableListOf<String>()
        val cache = mutableMapOf<String, ParsedStream>()
        override fun cached(stream: ParsedStream) = cache[stream.title] ?: stream
        override fun canInspect(stream: ParsedStream) = true
        override fun associate(stream: ParsedStream, playbackUrl: String) = Unit
        override suspend fun inspect(stream: ParsedStream): ParsedStream {
            checked.add(stream.title)
            delay(latency)
            val audio = if (stream.title == "4") listOf("DE") else listOf("EN")
            return stream.copy(languages = audio, trackLanguagesVerified = true).also { cache[stream.title] = it }
        }
    }

    @Test
    fun fourthViableSourceIsInspectedWithinBudget() = runTest {
        val inspector = Inspector()
        inspector.inspectForSelection(rows, managed = true, eligible = { it.languages.contains("DE") }) {}
        assertEquals(listOf("1", "2", "3", "4"), inspector.checked)
        assertTrue(inspector.cached(rows[3]).trackLanguagesVerified)
    }

    @Test
    fun healthyFirstBatchRetainsTheShortPathAndSkipsCachedTracks() = runTest {
        val inspector = Inspector()
        inspector.cache["1"] = rows.first().copy(trackLanguagesVerified = true, languages = listOf("EN"))
        inspector.inspectForSelection(rows, managed = true, eligible = { it.languages.contains("EN") }) {}
        assertFalse("1" in inspector.checked)
        assertTrue(inspector.checked.size <= 3)
    }

    @Test
    fun unavailableAndSlowInspectionsRemainBounded() = runTest {
        val inspector = Inspector()
        inspector.inspectForSelection(rows, managed = true, eligible = { false }) {}
        assertEquals(12, inspector.checked.size)
        val slow = Inspector(10_000)
        assertNull(withTimeoutOrNull(25_000) {
            slow.inspectForSelection(rows, managed = true, eligible = { false }) {}
        })
        assertEquals(3, slow.checked.size)
        assertFalse(slow.cached(rows[2]).trackLanguagesVerified)
    }

    @Test
    fun failedHintIsNotRecommendedAndOneUseOverrideLeavesSettingsAlone() {
        val hinted = rows.first().copy(languages = listOf("EN"))
        val untagged = rows[1].copy(trackLanguagesVerified = true)
        val tagged = rows[2].copy(trackLanguagesVerified = true, languages = listOf("EN"))
        val subtitles = rows[3].copy(trackLanguagesVerified = true, subtitleLanguages = listOf("EN"))
        fun visible(row: ParsedStream, choice: String = "EN") =
            SourceTrackLanguagePolicy.matchesForPicker(row, choice, allowSubtitles = false, readable = true)
        assertFalse(visible(hinted))
        assertFalse(visible(untagged))
        assertTrue(visible(tagged))
        assertFalse(visible(subtitles))
        assertTrue(SourceTrackLanguagePolicy.matchesForPicker(subtitles, "EN", true, true))
        assertTrue(visible(untagged, choice = ""))
        assertFalse(visible(untagged))
        assertFalse(SourceTrackLanguagePolicy.canRecommend(hinted, readable = true))
        assertTrue(SourceTrackLanguagePolicy.canRecommend(tagged, readable = true))
    }
}
