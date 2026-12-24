package com.torve.data.progress

import com.torve.data.PersonalDeviceFixture
import com.torve.data.metadata.TmdbApiClient
import com.torve.data.simkl.SimklClient
import com.torve.data.trakt.TraktClient
import com.torve.data.trakt.api.TraktAuthorizedApi
import com.torve.data.trakt.auth.TraktTokenStore
import com.torve.data.trakt.repo.TraktSyncRepositoryImpl
import com.torve.domain.model.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.*

class ContinueWatchingVisibilityTest {
    private val show = MediaItem("tt5875444", tmdbId = 95480, imdbId = "tt5875444", type = MediaType.SERIES, title = "Slow Horses")
    private suspend fun fixture(check: suspend (PersonalDeviceFixture, WatchProgressRepositoryImpl, () -> WatchProgressRepositoryImpl) -> Unit) {
        val json = Json { ignoreUnknownKeys = true }
        val http = HttpClient(MockEngine { respond("{}", headers = headersOf(HttpHeaders.ContentType, "application/json")) }) {
            install(ContentNegotiation) { json(json) }
        }
        PersonalDeviceFixture(http).use { device ->
            device.signIn()
            val tokens = TraktTokenStore(device.secrets, json)
            val trakt = TraktAuthorizedApi(TraktClient(http, json), tokens)
            fun repository() = WatchProgressRepositoryImpl(device.database, trakt, TmdbApiClient(http,
                apiKeyProvider = { "fixture-key" }, resolvedHostProvider = { emptyList() }, diagnostics = {}),
                TraktSyncRepositoryImpl(device.database, trakt, tokens, json, device.ids::currentDataUserId), SimklClient(http), device.secrets, device.ids)
            check(device, repository(), ::repository)
        }
    }
    @Test fun removingAndRestoringPreservesResumeAndWatchedEpisodesAcrossRepositoryRestart() = runTest {
        fixture { device, repo, reopen ->
            val progress = WatchProgress(show.id, MediaType.SERIES, show.title, positionMs = 20, durationMs = 100,
                seasonNumber = 3, episodeNumber = 3, verifiedWatched = false)
            repo.saveBookmark(progress)
            device.database.torveQueries.insertHistory(device.ids.currentDataUserId(), "episode2", show.id, "series", show.title,
                null, null, 1, 100, 3, 2, show.title)
            val before = repo.getProgress(show.id)
            repo.setContinueWatchingHidden(show, true)
            val restarted = reopen()
            assertTrue(show.isHiddenFromContinueWatching(restarted.getContinueWatchingHiddenKeys()))
            assertEquals(before, restarted.getProgress(show.id))
            assertEquals(1L, device.database.torveQueries.getHistoryCount(device.ids.currentDataUserId()).executeAsOne())
            restarted.saveBookmark(progress.copy(positionMs = 30))
            assertTrue(show.isHiddenFromContinueWatching(restarted.getContinueWatchingHiddenKeys()))
            restarted.setContinueWatchingHidden(show, false)
            assertTrue(restarted.getContinueWatchingHiddenKeys().isEmpty())
            assertEquals(30L, restarted.getProgress(show.id)?.positionMs)
        }
    }
    @Test fun removalIsScopedToTheCurrentProfileAndMediaType() = runTest {
        fixture { device, repo, _ ->
            repo.setContinueWatchingHidden(show, true)
            assertFalse(show.copy(type = MediaType.MOVIE).isHiddenFromContinueWatching(repo.getContinueWatchingHiddenKeys()))
            device.database.torveQueries.insertProfile(PersonalDeviceFixture.ACCOUNT, "other", "Other", 1, 0, null, null, 2)
            device.select("other")
            assertTrue(repo.getContinueWatchingHiddenKeys().isEmpty())
            device.select("default")
            assertTrue(show.isHiddenFromContinueWatching(repo.getContinueWatchingHiddenKeys()))
        }
    }

    @Test fun newlyResolvedAliasesStayHiddenAfterImportedProgressAndRepositoryRestart() = runTest {
        fixture { device, repo, reopen ->
            repo.setContinueWatchingHidden(show.copy(tmdbId = null), true)
            repo.retainContinueWatchingHiddenAliases(show)
            device.database.torveQueries.upsertProgress(device.ids.currentDataUserId(), "95480", "series", show.title,
                null, null, 30, 100, 3, 3, show.title, 20)
            val restarted = reopen()
            val hidden = restarted.getContinueWatchingHiddenKeys()
            assertTrue(show.copy(id = "95480", imdbId = null).isHiddenFromContinueWatching(hidden))
            assertTrue(com.torve.presentation.watching.continueWatchingEntries(restarted.getInProgress(), emptyList(), hidden).isEmpty())
            assertEquals(30L, restarted.getProgress("95480")?.positionMs)
            restarted.setContinueWatchingHidden(show, false)
            assertTrue(restarted.retainContinueWatchingHiddenAliases(show).isEmpty(), "late metadata must not hide an explicitly restored show")
        }
    }
}
