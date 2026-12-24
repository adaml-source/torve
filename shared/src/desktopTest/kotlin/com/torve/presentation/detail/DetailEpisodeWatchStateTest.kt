package com.torve.presentation.detail

import com.torve.data.PersonalDeviceFixture
import com.torve.data.addon.StreamScorer
import com.torve.data.addon.StreamSelector
import com.torve.data.history.WatchHistoryRepositoryImpl
import com.torve.data.kodi.KodiClient
import com.torve.data.mdblist.*
import com.torve.data.metadata.TmdbApiClient
import com.torve.data.progress.WatchProgressRepositoryImpl
import com.torve.data.ratings.*
import com.torve.data.simkl.SimklClient
import com.torve.data.trakt.TraktClient
import com.torve.data.trakt.api.TraktAuthorizedApi
import com.torve.data.trakt.auth.TraktTokenStore
import com.torve.data.trakt.repo.TraktSyncRepositoryImpl
import com.torve.domain.model.*
import com.torve.domain.repository.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.lang.reflect.Proxy
import kotlin.test.*

/** Exercise the API used by the iOS wrapper against durable SQLite history and progress. */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailEpisodeWatchStateTest {
    private val show = MediaItem("watch-fixture", type = MediaType.SERIES, title = "Episode controls", tmdbId = 42,
        seasons = listOf(Season(1, 1, episodes = listOf(Episode(1, "Other season"))),
            Season(22, 3, episodes = listOf(Episode(1, "First"), Episode(4, "Fourth"), Episode(7, "Seventh")))))

    @Suppress("UNCHECKED_CAST")
    private inline fun <reified T> stub(): T = Proxy.newProxyInstance(T::class.java.classLoader,
        arrayOf(T::class.java)) { _, method, _ -> error("Unexpected ${T::class.simpleName}.${method.name}") } as T

    private class Fixture(val vm: DetailViewModel, val history: WatchHistoryRepository,
        val progress: WatchProgressRepository, val sync: TraktSyncRepositoryImpl) {
        suspend fun idle() = withContext(Dispatchers.Default) {
            withTimeout(5_000) { vm.state.first { !it.isUpdatingEpisodeHistory } }
        }
    }

    private suspend fun TestScope.withDetail(
        wrapHistory: (WatchHistoryRepository) -> WatchHistoryRepository = { it },
        block: suspend Fixture.() -> Unit,
    ) {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val json = Json { ignoreUnknownKeys = true }
        val http = HttpClient(MockEngine { respond("{}", headers = headersOf(HttpHeaders.ContentType, "application/json")) }) {
            install(ContentNegotiation) { json(json) }
        }
        PersonalDeviceFixture(http).use { device ->
            device.signIn()
            val client = TraktClient(http, json)
            val tokens = TraktTokenStore(device.secrets, json)
            val trakt = TraktAuthorizedApi(client, tokens)
            val sync = TraktSyncRepositoryImpl(device.database, trakt, tokens, json, device.ids::currentDataUserId)
            val tmdb = TmdbApiClient(http, apiKeyProvider = { "fixture" }, resolvedHostProvider = { emptyList() }, diagnostics = {})
            val history = wrapHistory(WatchHistoryRepositoryImpl(device.database, trakt, tmdb, sync, SimklClient(http), device.secrets, device.ids))
            val progress = WatchProgressRepositoryImpl(device.database, trakt, tmdb, sync, SimklClient(http), device.secrets, device.ids)
            val ratings = RatingsEnricher(MdbListApi(http), tmdb, client, RatingsCacheRepository(device.database),
                OmdbClient(http, device.preferences, device.secrets),
                BackendRatingsApi(http, { "https://fixture.invalid" }, { "fixture" }), CinemetaImdbRatingsApi(http))
            val vm = DetailViewModel(stub(), stub(), progress, trakt, sync, stub(), history, stub(),
                device.preferences, stub(), StreamSelector(StreamScorer()), ratings, device.secrets, KodiClient(http), SimklClient(http))
            try {
                vm.loadExtensionDetail(Json.encodeToString(show))
                vm.selectExtensionSeason(22)
                block(Fixture(vm, history, progress, sync))
            } finally { vm.clear(); Dispatchers.resetMain() }
        }
    }

    @Test fun individualEpisodeCanBeMarkedAndUnmarkedWithoutMovingTheSelectedSeason() = runTest {
        withDetail {
            vm.toggleEpisodeWatched(22, 4); idle()
            assertNull(vm.state.value.episodeHistoryError)
            assertEquals(setOf("s22e4"), vm.state.value.watchedEpisodes)
            assertEquals("Fourth", history.getForMedia(show.id).single().title)
            vm.toggleEpisodeWatched(22, 4); idle()
            assertTrue(history.getForMedia(show.id).isEmpty())
            assertTrue(vm.state.value.watchedEpisodes.isEmpty())
            assertEquals(22, vm.state.value.selectedSeason)
            assertEquals(false, sync.pendingEpisodeHistoryChanges(42)[22 to 4])
        }
    }

    @Test fun markingAnEpisodeWatchedTargetsTheNextListedEpisode() = runTest {
        withDetail {
            progress.saveBookmark(WatchProgress(show.id, MediaType.SERIES, show.title,
                positionMs = 30_000, durationMs = 120_000, seasonNumber = 1, episodeNumber = 1))
            vm.toggleEpisodeWatched(22, 4)
            idle()
            val state = vm.state.value
            assertNull(state.episodeHistoryError)
            assertEquals(22, state.primaryPlaybackTarget.season)
            assertEquals(7, state.primaryPlaybackTarget.episode)
            assertFalse(state.primaryPlaybackTarget.isResume)
        }
    }

    @Test fun seasonUsesActualEpisodeNumbersAndCanBeUnmarkedAfterReopening() = runTest {
        withDetail {
            vm.toggleEpisodeWatched(1, 1); idle()
            vm.markSeasonWatched(22); idle()
            assertEquals(setOf("s1e1", "s22e1", "s22e4", "s22e7"), vm.state.value.watchedEpisodes)
            vm.loadExtensionDetail(Json.encodeToString(show)); vm.selectExtensionSeason(22)
            withContext(Dispatchers.Default) { withTimeout(5_000) { vm.state.first { it.watchedEpisodes.size == 4 } } }
            vm.markSeasonUnwatched(22); idle()
            assertEquals(setOf("s1e1"), vm.state.value.watchedEpisodes)
            assertEquals(listOf(1), history.getForMedia(show.id).map { it.seasonNumber })
            assertEquals(22, vm.state.value.selectedSeason)
            val removals = sync.pendingEpisodeHistoryChanges(42)
            for (number in listOf(1, 4, 7)) assertEquals(false, removals[22 to number])
        }
    }

    @Test fun partiallyWatchedSeasonCanBeClearedIncludingImportedEpisodesAbsentFromMetadata() = runTest {
        withDetail {
            vm.toggleEpisodeWatched(22, 4); idle()
            history.record(WatchHistoryEntry("imported-99", show.id, "SERIES", "Imported", watchedAt = 1,
                posterUrl = null, backdropUrl = null, showTitle = show.title,
                durationWatchedMs = 0, seasonNumber = 22, episodeNumber = 99))
            val partial = WatchProgress(show.id, MediaType.SERIES, show.title, positionMs = 30_000,
                durationMs = 120_000, seasonNumber = 22, episodeNumber = 7, verifiedWatched = false)
            progress.saveBookmark(partial)
            vm.markSeasonUnwatched(22); idle()
            assertTrue(history.getForMedia(show.id).isEmpty())
            assertEquals(30_000L, progress.getProgress(show.id)?.positionMs)
            assertEquals(false, sync.pendingEpisodeHistoryChanges(42)[22 to 99])
        }
    }

    @Test fun unmarkingAnEpisodeClearsCompletedProgressButPreservesAnotherSeasonsResume() = runTest {
        withDetail {
            vm.toggleEpisodeWatched(22, 4); idle()
            progress.saveProgress(WatchProgress(show.id, MediaType.SERIES, show.title, positionMs = 120_000,
                durationMs = 120_000, seasonNumber = 22, episodeNumber = 4, verifiedWatched = true))
            vm.toggleEpisodeWatched(22, 4); idle()
            assertNull(progress.getProgress(show.id))
            progress.saveBookmark(WatchProgress(show.id, MediaType.SERIES, show.title, positionMs = 30_000,
                durationMs = 120_000, seasonNumber = 1, episodeNumber = 1, verifiedWatched = false))
            vm.markSeasonUnwatched(22); idle()
            assertEquals(1, progress.getProgress(show.id)?.seasonNumber)
            assertEquals(30_000L, progress.getProgress(show.id)?.positionMs)
        }
    }

    @Test fun repeatedTapsAreBlockedWhileSavingAndFailedWritesCanBeRetried() = runTest {
        val gate = CompletableDeferred<Unit>()
        var writes = 0
        withDetail(wrapHistory = { real -> object : WatchHistoryRepository by real {
            override suspend fun record(entry: WatchHistoryEntry) {
                writes++
                if (writes == 1) { gate.await(); error("Fixture disk error") }
                real.record(entry)
            }
        } }) {
            vm.toggleEpisodeWatched(22, 4)
            assertTrue(vm.state.value.isUpdatingEpisodeHistory)
            vm.toggleEpisodeWatched(22, 4)
            vm.markSeasonUnwatched(22)
            gate.complete(Unit); idle()
            assertEquals(1, writes)
            assertNotNull(vm.state.value.episodeHistoryError)
            assertTrue(history.getForMedia(show.id).isEmpty())
            vm.toggleEpisodeWatched(22, 4); idle()
            assertEquals(2, writes)
            assertNull(vm.state.value.episodeHistoryError)
            assertTrue("s22e4" in vm.state.value.watchedEpisodes)
        }
    }
}
