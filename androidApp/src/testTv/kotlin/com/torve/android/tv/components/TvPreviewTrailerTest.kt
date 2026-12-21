package com.torve.android.tv.components

import com.torve.android.tv.withResolvedTvTitle
import com.torve.android.tv.withFullTvSynopsis
import com.torve.data.metadata.TmdbVideo
import com.torve.data.metadata.TmdbMappers
import com.torve.android.ui.replays.replayYouTubeHtml
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TvPreviewTrailerTest {
    private val movie = MediaItem("tmdb:42", type = MediaType.MOVIE, title = "Movie")
    private val key = "aBcd1234_-5"

    private class Lookup(val result: MediaItem) : TvPreviewLookup {
        val requests = mutableListOf<String>()
        var failure: Exception? = null
        override suspend fun find(imdb: String, type: String): MediaItem {
            requests += "find $imdb $type"
            return result.copy(trailerKey = null)
        }
        override suspend fun detail(type: String, id: Int): MediaItem {
            requests += "detail $type $id"
            failure?.let { throw it }
            return result
        }
        override suspend fun search(title: String): Nothing = error("No fuzzy matches")
        override suspend fun logo(type: String, id: Int): Nothing = error("No artwork lookups")
    }

    @Test fun cachedTrailerPlaysWithoutMetadataRequest() = runBlocking {
        val lookup = Lookup(movie)
        assertEquals(key, resolveTvTrailer(movie.copy(trailerKey = key), lookup))
        assertTrue(lookup.requests.isEmpty())
    }

    @Test fun sparseMovieAndImdbOnlyShowResolveTheExactTitle() = runBlocking {
        val lookup = Lookup(movie.copy(trailerKey = key))
        assertEquals(key, resolveTvTrailer(movie, lookup))
        assertEquals(listOf("detail movie 42"), lookup.requests)
        val show = MediaItem("tt1234567", type = MediaType.SERIES, title = "Series")
        val shows = Lookup(show.copy(id = "86", imdbId = show.id, trailerKey = key))
        assertEquals(key, resolveTvTrailer(show, shows))
        assertEquals(listOf("find tt1234567 tv", "detail tv 86"), shows.requests)
    }

    @Test fun unrelatedCardsCannotOpenThePlayer() {
        for (id in listOf("person:42", "web-replay:42", "sports:42", "direct:42", "webdav:42")) {
            assertFalse(movie.copy(id = id, trailerKey = key).canRequestTvTrailer())
        }
        assertFalse(movie.copy(id = "trakt:42").canRequestTvTrailer())
        assertFalse(movie.copy(isContentPlaceholder = true).canRequestTvTrailer())
    }

    @Test fun mismatchesAndInvalidVideoIdsKeepTheArtwork() = runBlocking {
        val valid = movie.copy(trailerKey = key)
        for (detail in listOf(valid.copy(id = "12"), valid.copy(type = MediaType.SERIES),
            valid.copy(imdbId = "tt9876543"), valid.copy(trailerKey = "bad/url"), movie)) {
            assertNull(resolveTvTrailer(movie.copy(imdbId = "tt1234567"), Lookup(detail)))
        }
    }

    @Test fun interruptedLookupDoesNotSurviveFocusLoss() = runBlocking {
        val lookup = Lookup(movie)
        lookup.failure = IllegalStateException()
        assertNull(resolveTvTrailer(movie, lookup))
        lookup.failure = CancellationException()
        try {
            resolveTvTrailer(movie, lookup)
            fail("Cancellation must propagate")
        } catch (_: CancellationException) {
            // The focused card has left composition.
        }
    }

    @Test fun onlyPreviewMutesBeforePlaybackAndHandlesAutoplayDenial() {
        val normal = replayYouTubeHtml(key, "https://example.test")
        val preview = replayYouTubeHtml(key, "https://example.test", mutedPreview = true)
        assertTrue(normal.contains("autoplay:1"))
        assertFalse(normal.contains("mute()"))
        assertTrue(preview.contains("autoplay:0"))
        assertTrue(preview.contains("e.target.mute();e.target.playVideo()"))
        assertTrue(preview.contains("onAutoplayBlocked"))
    }

    @Test fun preparingAnInlineTrailerDoesNotPlayUntilTheVisibleCardStartsIt() {
        for (muted in listOf(true, false)) {
            val html = replayYouTubeHtml(key, "https://example.test", mutedPreview = muted, inlinePreview = true)
            val ready = html.substringAfter("events:{onReady:function(e){").substringBefore("},")
            assertTrue(html.contains("autoplay:0"))
            assertTrue(ready.contains("preparePreview(e)"))
            assertFalse(ready.contains("playVideo("))
            assertFalse(ready.contains("loadVideoById("))
            assertTrue(html.contains("window.startPreview=null"))
        }
    }

    @Test fun previewFillsModernAspectAndPreservesLegacyOrFullScreen() {
        val frame = 16f / 9
        assertEquals(1f to 1f, previewScale(frame, frame, false))
        assertEquals(.75f to 1f, previewScale(4f / 3, frame, false))
        assertEquals(1.35f, previewScale(2.4f, frame, false).first, .001f)
        assertEquals(frame / 2.4f, previewScale(2.4f, frame, true).second, .001f)
    }

    @Test fun localizedLookupOverridesStaleEmbeddedKeyOnlyWhenAvailable() = runBlocking {
        val item = movie.copy(trailerKey = key)
        assertEquals("abcdefghijk", resolveTvTrailer(item, Lookup(movie.copy(trailerKey = "abcdefghijk")), true))
        assertEquals(key, resolveTvTrailer(item, Lookup(movie), true))
    }

    @Test fun languageThenEnglishAndOfficialWithinLocale() {
        fun clip(code: String, official: Boolean) = TmdbVideo(key, "YouTube", "Trailer", language = code, official = official)
        val clips = listOf(clip("en", true), clip("pt", false), clip("pt", true), clip("ja", false))
        assertEquals(clips[2], TmdbMappers.pickBestTrailer(clips, "pt-BR"))
        assertEquals(clips[3], TmdbMappers.pickBestTrailer(clips, "ja_JP"))
        assertEquals(clips[0], TmdbMappers.pickBestTrailer(clips, "de"))
        assertNull(TmdbMappers.pickBestTrailer(clips.drop(1), "ko"))
    }

    @Test fun repairOnlyRankLabelsAndTruncatedMatchingPlots() {
        assertEquals("Pulp Fiction", "TOP - 01".withResolvedTvTitle("Pulp Fiction"))
        assertEquals("Top Gun", "Top Gun".withResolvedTvTitle("Pulp Fiction"))
        assertEquals("A longer plot", "A long…".withFullTvSynopsis("A longer plot"))
        assertEquals("Episode…", "Episode…".withFullTvSynopsis("Series overview"))
    }

    @Test fun inlineControlsOffAndSoundOptInLeaveManualControlsAvailable() {
        val preview = replayYouTubeHtml(key, "https://example.test", inlinePreview = true)
        assertTrue(preview.contains("controls:0"))
        assertTrue(preview.contains("e.target.unMute();e.target.playVideo()"))
        assertTrue(replayYouTubeHtml(key, "https://example.test").contains("controls:1"))
    }
}
