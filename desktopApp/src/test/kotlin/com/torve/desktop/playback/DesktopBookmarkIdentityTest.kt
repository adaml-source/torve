package com.torve.desktop.playback

import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.model.WatchProgress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

class DesktopBookmarkIdentityTest {
    private val item = MediaItem("42", tmdbId = 42, imdbId = "tt0123456", type = MediaType.SERIES, title = "Fixture")
    private val request = DesktopPlaybackRequest("42", item.type, item.title, tmdbId = 42, sourceSurface = "home")
    private val saved = WatchProgress("42", item.type, item.title, seasonNumber = 1, episodeNumber = 4,
        positionMs = 84_000, durationMs = 420_000, updatedAt = 10, showTitle = item.title)

    @Test fun libraryStreamReopensTheStableCatalogueBookmark() = runBlocking {
        val session = buildPreResolvedDesktopPlaybackSession(
            streamUrl = "fixture-stream", title = item.title, sourceSurface = "plex", mediaItem = item,
            episodeContext = DesktopPlaybackEpisodeContext(1, 4, mode = DesktopEpisodeResolutionMode.REQUESTED),
        )
        val found = desktopSavedProgress(session) { id -> saved.takeIf { id == it.mediaId } }
        assertEquals(84_000L, desktopResumePositionMs(session.request, session.episodeContext, found))
    }

    @Test fun exactLegacyRequestAndImdbOnlyRemainUsable() = runBlocking {
        val movie = item.copy(type = MediaType.MOVIE, tmdbId = null, id = "tt0123456")
        val session = buildPreResolvedDesktopPlaybackSession(
            streamUrl = "fixture-stream", title = movie.title, sourceSurface = "emby", mediaItem = movie,
        )
        val imdb = saved.copy(mediaId = movie.id, mediaType = movie.type, episodeNumber = null, seasonNumber = null)
        val legacy = imdb.copy(mediaId = session.request.mediaId)
        for (row in listOf(legacy, imdb)) {
            val actual = desktopSavedProgress(session) { id -> row.takeIf { id == it.mediaId } }
            assertEquals(row, actual)
        }
    }

    @Test fun typedCatalogueKeyStillFindsThePlainSavedIdWithoutMetadata() = runBlocking {
        val typed = request.copy(mediaId = "series:42", tmdbId = null)
        val session = DesktopPlaybackSession(typed, item.copy(id = typed.mediaId, tmdbId = null, imdbId = null))
        assertEquals(saved, desktopSavedProgress(session) { id -> saved.takeIf { it.mediaId == id } })
    }

    @Test fun noNumericInferenceFromSyntheticStreamHashes() = runBlocking {
        val synthetic = request.copy(mediaId = "direct:42", tmdbId = null)
        val session = DesktopPlaybackSession(synthetic, item.copy(id = synthetic.mediaId, tmdbId = null, imdbId = null))
        assertNull(desktopSavedProgress(session) { id -> saved.takeIf { it.mediaId == id } })
    }

    @Test fun anotherSeriesWithSameTitleCannotSelectAnEpisode() {
        val wrong = saved.copy(mediaId = "73", episodeNumber = 9, updatedAt = 20)
        assertNull(desktopEpisodeProgress(request, item, listOf(wrong)))
        assertEquals(saved, desktopEpisodeProgress(request, item, listOf(saved, wrong)))
    }

    @Test fun mappedIdentitySurvivesRenamingAndLegacyEpisodeKeys() {
        val translated = saved.copy(mediaId = "tt0123456", showTitle = "Translated")
        val legacy = saved.copy(mediaId = "42_1_4", showTitle = null)
        for (row in listOf(legacy, translated, legacy.copy(mediaId = "42_s1e4"))) {
            assertEquals(row, desktopEpisodeProgress(request, item, listOf(row)))
        }
    }

    @Test fun canonicalAndLegacyRowsUseTheMostRecentMatchingType() = runBlocking {
        val session = DesktopPlaybackSession(request.copy(mediaId = "series:42"), item)
        val legacy = saved.copy(mediaId = session.request.mediaId, updatedAt = 8)
        val misplaced = saved.copy(mediaId = "tt0123456", mediaType = MediaType.MOVIE, updatedAt = 20)
        val rows = listOf(saved, legacy, misplaced)
        val actual = desktopSavedProgress(session) { id -> rows.firstOrNull { it.mediaId == id } }
        assertEquals(saved, actual)
    }

    private val fourth = DesktopPlaybackEpisodeContext(1, 4, mode = DesktopEpisodeResolutionMode.REQUESTED)

    @Test fun newerDifferentEpisodeCannotHideTheMatchingAlias() = runBlocking {
        val fifth = saved.copy(mediaId = "tt0123456", episodeNumber = 5, updatedAt = 25)
        val session = DesktopPlaybackSession(request, item, fourth)
        val rows = listOf(saved, fifth)
        val calls = mutableListOf<String>()
        val result = desktopSavedProgress(session) { id -> calls += id; rows.find { it.mediaId == id } }
        assertEquals(84_000L, desktopResumePositionMs(request, fourth, result))
        assertEquals(listOf("42", "tt0123456"), calls)
    }

    @Test fun explicitEpisodeFindsLegacyPositionsWhenBaseKeyHasAdvanced() = runBlocking {
        val explicit = request.copy(seasonNumber = 1, episodeNumber = 4)
        val session = DesktopPlaybackSession(explicit, item)
        for (key in listOf("42_1_4", "42_s1e4", "42_S1E4", "tt0123456_s1e4")) {
            val rows = listOf(saved.copy(episodeNumber = 5), saved.copy(mediaId = key))
            val progress = desktopSavedProgress(session) { id -> rows.find { it.mediaId == id } }
            assertEquals(84_000L, desktopResumePositionMs(explicit, null, progress), key)
        }
    }

    @Test fun automaticChoiceRestoresTheSelectedLegacyBookmark() = runBlocking {
        for (key in listOf("42_1_4", "42_s1e4", "42_S1E4")) {
            val rows = listOf(saved.copy(mediaId = key))
            val row = requireNotNull(desktopEpisodeProgress(request, item, rows))
            val resolved = row.desktopResumeEpisode()
            val session = DesktopPlaybackSession(request, item, resolved)
            val progress = desktopSavedProgress(session) { id -> rows.find { it.mediaId == id } }
            assertEquals(84_000L, desktopResumePositionMs(request, resolved, progress), key)
        }
    }

    @Test fun newerAutomaticLegacyRowWinsOverOlderSameEpisode() = runBlocking {
        val recent = saved.copy(mediaId = "42_s1e4", updatedAt = 30, positionMs = 120_000L)
        val rows = listOf(saved, recent)
        val resolved = requireNotNull(desktopEpisodeProgress(request, item, rows)).desktopResumeEpisode()
        val calls = mutableListOf<String>()
        val restored = desktopSavedProgress(DesktopPlaybackSession(request, item, resolved)) { id ->
            calls += id
            rows.find { it.mediaId == id }
        }
        assertEquals(120_000L, desktopResumePositionMs(request, resolved, restored))
        kotlin.test.assertTrue(calls.size <= 3)
    }

    @Test fun contradictoryCatalogueIdentityCannotChooseAnEpisode() {
        val imdb = request.copy(imdbId = "tt9999999")
        assertNull(desktopEpisodeProgress(imdb, item, listOf(saved)))
        assertNull(desktopEpisodeProgress(request, item.copy(id = "99", tmdbId = 99), listOf(saved)))
        assertNull(desktopEpisodeProgress(request.copy(mediaId = "series:99", tmdbId = null), item, listOf(saved)))
    }

    @Test fun conflictingIdsRejectRestoreBeforeReadingAnyRows() = runBlocking {
        for (other in listOf(request.copy(tmdbId = 99), request.copy(imdbId = "tt9999999"),
                request.copy(mediaId = "imdb:tt9999999", tmdbId = null))) {
            var calls = 0
            val progress = desktopSavedProgress(DesktopPlaybackSession(other, item, fourth)) { calls++; saved }
            assertNull(progress)
            assertEquals(0, calls)
        }
    }

    @Test fun legacySearchHasABoundedMissBudgetAndNoDuplicateReads() = runBlocking {
        val calls = mutableListOf<String>()
        val session = DesktopPlaybackSession(request.copy(mediaId = "series:42"), item.copy(id = "catalogue"), fourth)
        assertNull(desktopSavedProgress(session) { id -> calls += id; null })
        assertEquals(calls.distinct(), calls)
        kotlin.test.assertTrue(calls.size <= 16)
    }
}
