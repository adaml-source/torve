package com.torve.presentation.detail

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.torve.data.addon.StreamScorer
import com.torve.data.addon.StreamSelector
import com.torve.data.auth.AuthClient
import com.torve.data.auth.UserIdProvider
import com.torve.data.history.WatchHistoryRepositoryImpl
import com.torve.data.kodi.KodiClient
import com.torve.data.mdblist.MdbListApi
import com.torve.data.mdblist.RatingsCacheRepository
import com.torve.data.mdblist.RatingsEnricher
import com.torve.data.metadata.TmdbApiClient
import com.torve.data.progress.WatchProgressRepositoryImpl
import com.torve.data.ratings.OmdbClient
import com.torve.data.simkl.SimklClient
import com.torve.data.trakt.TraktClient
import com.torve.data.trakt.api.TraktAuthorizedApi
import com.torve.data.trakt.auth.TraktTokenStore
import com.torve.db.TorveDatabase
import com.torve.domain.integrations.RemoteWatchState
import com.torve.domain.integrations.WatchStateRemoteSource
import com.torve.domain.integrations.WatchStateTarget
import com.torve.domain.model.*
import com.torve.domain.repository.PreferencesRepository
import com.torve.domain.repository.WatchHistoryRepository
import com.torve.domain.repository.WatchProgressRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import java.lang.reflect.Proxy
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Household imports commit SQL directly without a repository save or a lifecycle callback. */
@OptIn(ExperimentalCoroutinesApi::class)
class OpenDetailProgressTest {
    private inline fun <reified T> inert(detail: MediaItem? = null): T = Proxy.newProxyInstance(
        T::class.java.classLoader, arrayOf(T::class.java),
    ) { _, method, _ ->
        when (method.name.substringBefore('-')) {
            "getDetail" -> detail
            "getSeasonDetail" -> detail?.seasons?.first()
            "getSimilar", "getRecommendations", "getPopular", "getTrending" -> emptyList<MediaItem>()
            "getForMedia" -> emptyList<WatchHistoryEntry>()
            "observeForMedia" -> flowOf(emptyList<WatchHistoryEntry>())
            "refreshSeries" -> Unit
            else -> null
        }
    } as T

    @Test
    fun openDetailsFollowLocalBookmarksWithoutRetargetingSources() = exercise(native = false)

    @Test
    fun nativeSeriesFollowsImportsDuringAndAfterAnUnsuccessfulRemoteRead() = exercise(native = true)

    @Test
    fun openMovieRecoversAfterAnObserverFailureAndStopsOnOwnerChange() =
        exercise(native = false, retry = true)

    @Test
    fun clearingDetailsCancelsAPendingObserverRetry() =
        exercise(native = false, retry = true, clearDuringRetry = true)

    @Test
    fun returningFromPlaybackCannotPublishAnotherProfilesBookmark() =
        exercise(native = false, switchDuringRefresh = true)

    @Test
    fun openMovieWatchedActionFollowsCompletionHistoryAndExplicitChanges() =
        exercise(native = false, movieMarks = true)

    @Test
    fun movieFractionUsesThePlaybackDecisionAfterACompletedOrSeekedImport() {
        val film = MediaItem("film", type = MediaType.MOVIE, title = "Fixture")
        val row = WatchProgress(film.id, film.type, film.title, positionMs = 87000L, durationMs = 100000L)
        val imported = DetailUiState(mediaItem = film, watchProgress = row)
        assertEquals(null, imported.movieResumeFraction)
        assertFalse(imported.primaryPlaybackTarget.isResume)
        val seek = imported.copy(watchProgress = row.copy(positionMs = 95000L, verifiedWatched = false))
        assertEquals(.95f, seek.movieResumeFraction)
        assertTrue(seek.primaryPlaybackTarget.isResume)
        assertEquals(null, imported.copy(watchProgress = row.copy(positionMs = 35000L, verifiedWatched = true)).movieResumeFraction)
        assertEquals(null, imported.copy(watchProgress = row.copy(positionMs = 35000L, mediaId = "other")).movieResumeFraction)
    }

    private fun exercise(native: Boolean, retry: Boolean = false, clearDuringRetry: Boolean = false,
                         switchDuringRefresh: Boolean = false, movieMarks: Boolean = false) = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        TorveDatabase.Schema.create(driver)
        val db = TorveDatabase(driver)
        val q = db.torveQueries
        val requests = AtomicInteger()
        val http = HttpClient(MockEngine { requests.incrementAndGet(); error("Unexpected network call") })
        val auth = AuthClient(inert(), inert(), http, { error("unused") }, { error("unused") })
        val profile = MutableStateFlow("default")
        val ids = UserIdProvider({ profile.value }) { auth }
        val owner = ids.currentDataUserId()
        val traktClient = TraktClient(http, Json)
        val trakt = TraktAuthorizedApi(traktClient, TraktTokenStore(inert(), Json))
        val tmdb = TmdbApiClient(http, apiKeyProvider = { error("unused") },
            resolvedHostProvider = { emptyList() }, baseUrl = "https://fixture.invalid")
        val simkl = SimklClient(http)
        val repo = WatchProgressRepositoryImpl(db, trakt, tmdb, inert(), simkl, inert(), ids)
        val changes = Channel<Long?>(Channel.UNLIMITED)
        val finished = Channel<String>(Channel.UNLIMITED)
        val observers = MutableStateFlow(0)
        val subscriptions = AtomicInteger()
        val failNext = AtomicBoolean()
        val profileScans = AtomicInteger()
        val delayNextRead = AtomicBoolean()
        val snapshotTaken = CompletableDeferred<Unit>()
        val returnSnapshot = CompletableDeferred<Unit>()
        val refreshResolving = CompletableDeferred<Unit>()
        val rejectedReport = AtomicBoolean()
        val localRowRestored = CompletableDeferred<Unit>()
        val progress = object : WatchProgressRepository by repo {
            override suspend fun applyRemoteBookmark(expected: WatchProgress, report: RemoteWatchState): Boolean {
                val applied = repo.applyRemoteBookmark(expected, report)
                if (!applied) rejectedReport.set(true)
                return applied
            }
            override suspend fun getProgress(mediaId: String): WatchProgress? {
                if (switchDuringRefresh && delayNextRead.compareAndSet(true, false)) {
                    snapshotTaken.complete(Unit)
                    returnSnapshot.await()
                    return repo.getProgress(mediaId).also { refreshResolving.complete(Unit) }
                }
                val rereading = rejectedReport.compareAndSet(true, false)
                val snapshot = repo.getProgress(mediaId)
                if (rereading) localRowRestored.complete(Unit)
                if (delayNextRead.compareAndSet(true, false)) {
                    snapshotTaken.complete(Unit)
                    returnSnapshot.await()
                }
                return snapshot
            }
            override suspend fun getAllProgress(): List<WatchProgress> {
                profileScans.incrementAndGet()
                if (returnSnapshot.isCompleted) refreshResolving.complete(Unit)
                return repo.getAllProgress()
            }
            override fun observeProgress(mediaId: String) = repo.observeProgress(mediaId)
                .onStart {
                    observers.update { it + 1 }
                    subscriptions.incrementAndGet()
                }
                .onEach { if (failNext.compareAndSet(true, false)) error("Synthetic transient read failure") }
                .onEach { changes.trySend(it?.positionMs) }
                .onCompletion {
                    finished.trySend(mediaId)
                    observers.update { it - 1 }
                }
        }
        val started = Channel<WatchStateTarget>(Channel.UNLIMITED)
        val reply = Channel<RemoteWatchState?>(Channel.UNLIMITED)
        val remote = object : WatchStateRemoteSource {
            override val currentOwner get() = ids.currentDataUserId()
            override suspend fun getLatest(target: WatchStateTarget): RemoteWatchState? {
                requests.incrementAndGet()
                started.send(target)
                return reply.receive() ?: error("Simulated unavailable watch-state service")
            }
        }
        val prefs: PreferencesRepository = inert()
        val ratings = RatingsEnricher(MdbListApi(http), tmdb, traktClient,
            RatingsCacheRepository(db), OmdbClient(http, prefs, inert()))
        val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        Dispatchers.setMain(main)
        val film = MediaItem("fixture-film", type = MediaType.MOVIE, title = "Fixture")
        val series = MediaItem("fixture-series", type = MediaType.SERIES, title = "Series",
            seasons = listOf(Season(1, 4), Season(2, 6)))
        val history: WatchHistoryRepository = if (movieMarks)
            WatchHistoryRepositoryImpl(db, trakt, tmdb, inert(), simkl, inert(), ids) else inert()
        val vm = DetailViewModel(inert(series), inert(), progress, trakt, inert(), inert(), history, inert(),
            prefs, inert(), StreamSelector(StreamScorer()), ratings, inert(), KodiClient(http), simkl,
            watchStateRemoteSource = remote)
        var stamp = 100L
        fun bookmark(position: Long, id: String = film.id, user: String = owner) {
            q.upsertProgress(user, id, "movie", film.title, null, null, position, 840000L,
                null, null, null, ++stamp)
        }
        suspend fun expectBookmark(position: Long?) {
            assertEquals(position, changes.receive())
            vm.state.first { it.watchProgress?.positionMs == position }
        }
        try {
            withTimeout(6000) {
                if (native) {
                    fun episode(number: Long) {
                        q.upsertProgress(owner, series.id, "series", series.title, null, null,
                            45000L, 840000L, 1L, number, series.title, ++stamp)
                    }
                    episode(2)
                    withContext(main) { vm.loadDetail("tv", 100) }
                    val target = started.receive()
                    assertEquals(2, target.episode)
                    vm.state.first { it.nextEpisode?.episode == 2 && it.watchProgress?.episodeNumber == 2 }
                    episode(3)
                    reply.send(RemoteWatchState(target, 60000L, 500L))
                    vm.state.first { it.watchProgress?.episodeNumber == 3 }
                    val updated = withTimeoutOrNull(1500) { vm.state.first { it.nextEpisode?.episode == 3 } }
                    assertEquals(3, updated?.nextEpisode?.episode,
                        "After remote read, bookmark=${vm.state.value.watchProgress?.episodeNumber}, next=${vm.state.value.nextEpisode?.episode}")
                    // Finish the stale remote report's local reread before arming
                    // the gate for the explicit refresh. Both use getProgress().
                    localRowRestored.await()
                    // Hold an explicit refresh after its read. An ordinary position tick must
                    // update the resume label without a profile scan and win the stale read.
                    delayNextRead.set(true)
                    withContext(main) { vm.refreshWatchState(preserveSelectedSeason = true) }
                    snapshotTaken.await()
                    val scans = profileScans.get()
                    q.upsertProgress(owner, series.id, "series", series.title, null, null,
                        63000L, 840000L, 1L, 3L, series.title, ++stamp)
                    vm.state.first { it.watchProgress?.positionMs == 63000L }
                    withContext(main) {
                        assertEquals(scans, profileScans.get(), "A same-episode tick should not scan the profile")
                        assertEquals(63000f / 840000f, vm.state.value.nextEpisode?.progressPercent)
                    }
                    returnSnapshot.complete(Unit)
                    refreshResolving.await()
                    assertEquals(63000L, vm.state.value.watchProgress?.positionMs)

                    withContext(main) { vm.loadDetail("tv", 100) }
                    assertEquals(3, started.receive().episode, "The second native lookup must target the imported episode")
                    reply.send(null)
                    withContext(main) { /* let the unsuccessful GET return */ }
                    episode(4)
                    vm.state.first { it.watchProgress?.episodeNumber == 4 && it.nextEpisode?.episode == 4 }
                    assertEquals(2, requests.get())
                    return@withTimeout
                }
                withContext(main) { vm.loadExtensionDetail(Json.encodeToString(film)) }
                expectBookmark(null)
                assertFalse(vm.state.value.primaryPlaybackTarget.isResume)
                bookmark(35000)
                expectBookmark(35000)
                assertEquals(35000L, vm.state.value.primaryPlaybackTarget.positionMs)
                if (movieMarks) {
                    suspend fun expectMark(expected: Boolean, reason: String) {
                        withTimeoutOrNull(1200) { vm.state.first { it.isMarkedWatched == expected } }
                        assertEquals(expected, vm.state.value.isMarkedWatched, reason)
                    }
                    expectMark(false, "A partial bookmark is not a completion")
                    bookmark(731000)
                    expectBookmark(731000)
                    expectMark(true, "An imported completion must update the watched action")
                    bookmark(23000)
                    expectBookmark(23000)
                    expectMark(false, "A rewind clears a progress-only completion")
                    q.insertHistory(owner, "trakt_film", film.id, "movie", film.title, null, null,
                        ++stamp, 0L, null, null, null)
                    expectMark(true, "A whole-movie history import marks it watched")
                    q.deleteProgressByMediaId(owner, film.id)
                    expectBookmark(null)
                    assertTrue(vm.state.value.isMarkedWatched, "Deleting progress must preserve Trakt history")
                    q.deleteHistory(owner, "trakt_film")
                    expectMark(false, "Removing the final history mark must unwatch")
                    withContext(main) { vm.markWatched() }
                    expectMark(true, "The user's explicit mark takes effect without a TMDB ID")
                    bookmark(35000)
                    expectBookmark(35000)
                    assertTrue(vm.state.value.isMarkedWatched, "A partial import must preserve the explicit mark")
                    withContext(main) { vm.markUnwatched() }
                    expectBookmark(null)
                    expectMark(false, "Explicit unwatch must clear the mark")
                    assertEquals(0, requests.get())
                    return@withTimeout
                }
                if (switchDuringRefresh) {
                    delayNextRead.set(true)
                    withContext(main) { vm.refreshWatchState() }
                    snapshotTaken.await()
                    profile.value = "other"
                    bookmark(82000, user = ids.currentDataUserId())
                    returnSnapshot.complete(Unit)
                    refreshResolving.await()
                    withContext(main) {
                        assertEquals(35000L, vm.state.value.primaryPlaybackTarget.positionMs,
                            "Returning to Details must not publish the new profile's bookmark")
                    }
                    return@withTimeout
                }
                if (retry) {
                    suspend fun failAt(position: Long) {
                        failNext.set(true)
                        bookmark(position)
                        assertEquals(film.id, finished.receive())
                        assertEquals(position, repo.getProgress(film.id)?.positionMs)
                    }
                    failAt(54000L)
                    if (clearDuringRetry) {
                        withContext(main) { vm.clear() }
                        delay(900)
                        assertEquals(1, subscriptions.get())
                    } else {
                        // No subsequent write or lifecycle event should be needed to see the missed row.
                        val recovered = withTimeoutOrNull(2200) {
                            vm.state.first { it.watchProgress?.positionMs == 54000L }
                        }
                        assertEquals(54000L, recovered?.primaryPlaybackTarget?.positionMs,
                            "SQL has 54s, open Details still shows ${vm.state.value.watchProgress?.positionMs} ms")
                        assertEquals(54000L, changes.receive())
                        assertEquals(1, observers.value)
                        bookmark(82000)
                        expectBookmark(82000)
                        assertEquals(82000L, vm.state.value.primaryPlaybackTarget.positionMs)
                        failAt(64000L)
                        profile.value = "other"
                        delay(1400)
                        assertEquals(2, subscriptions.get(), "A retry must not subscribe as another owner")
                        assertEquals(82000L, vm.state.value.primaryPlaybackTarget.positionMs)
                    }
                    assertEquals(0, observers.value)
                    assertTrue(changes.tryReceive().isFailure)
                    assertEquals(0, requests.get())
                    return@withTimeout
                }
                bookmark(90000, "other")
                bookmark(81000, user = "other-profile")
                bookmark(23000)
                expectBookmark(23000)
                assertEquals(23000L, vm.state.value.primaryPlaybackTarget.positionMs)
                q.deleteProgressByMediaId(owner, film.id)
                expectBookmark(null)
                assertFalse(vm.state.value.primaryPlaybackTarget.isResume)

                withContext(main) { vm.loadExtensionDetail(Json.encodeToString(series)) }
                assertEquals(film.id, finished.receive())
                expectBookmark(null)
                vm.state.first { it.nextEpisode != null }
                withContext(main) {
                    vm.selectExtensionSeason(2)
                    vm.selectEpisodeForPlayback(2, 4, pinPlaybackTarget = true)
                }
                bookmark(49000)
                q.upsertProgress(owner, series.id, "series", series.title, null, null,
                    45000L, 840000L, 1L, 2L, series.title, ++stamp)
                expectBookmark(45000)
                val pinned = vm.state.first { it.nextEpisode?.mode == NextEpisodeMode.RESUME_IN_PROGRESS }
                assertEquals(2, pinned.nextEpisode?.episode)
                assertEquals(2, pinned.selectedSeason)
                assertEquals(2 to 4, pinned.streamContextSeason to pinned.streamContextEpisode)
                withContext(main) {
                    vm.selectEpisodeForPlayback(2, 3)
                    vm.showManualPicker()
                }
                q.deleteProgressByMediaId(owner, series.id)
                expectBookmark(null)
                val picker = vm.state.first { it.nextEpisode?.mode == NextEpisodeMode.PLAY_FIRST_UNWATCHED }
                assertTrue(picker.showStreamPicker)
                assertEquals(2, picker.selectedSeason)
                assertEquals(2 to 3, picker.streamContextSeason to picker.streamContextEpisode)

                profile.value = "second"
                q.upsertProgress(owner, series.id, "series", series.title, null, null,
                    69000L, 840000L, 1L, 3L, series.title, ++stamp)
                assertEquals(series.id, finished.receive())
                assertTrue(changes.tryReceive().isFailure)
                assertEquals(null, vm.state.value.watchProgress)

                val sparse = series.copy(id = "sparse", title = "Sparse", seasons = emptyList())
                withContext(main) { vm.loadExtensionDetail(Json.encodeToString(sparse)) }
                expectBookmark(null)
                suspend fun clearSparse(select: () -> Unit = {}): DetailUiState {
                    q.upsertProgress(ids.currentDataUserId(), sparse.id, "series", sparse.title, null, null,
                        40000L, 840000L, 1L, 2L, sparse.title, ++stamp)
                    expectBookmark(40000)
                    vm.state.first { it.nextEpisode?.mode == NextEpisodeMode.RESUME_IN_PROGRESS }
                    withContext(main) { select() }
                    q.deleteProgressByMediaId(ids.currentDataUserId(), sparse.id)
                    expectBookmark(null)
                    return vm.state.first { it.nextEpisode == null }
                }
                val cleared = clearSparse()
                assertFalse(cleared.primaryPlaybackTarget.isResume)
                assertEquals(DetailPlaybackTarget(), cleared.primaryPlaybackTarget,
                    "Deleting a seasonless resume must clear its automatic episode")
                assertEquals(null to null, cleared.streamContextSeason to cleared.streamContextEpisode)
                val pinnedSparse = clearSparse { vm.selectEpisodeForPlayback(1, 2, pinPlaybackTarget = true) }
                assertEquals(DetailPlaybackTarget(1, 2), pinnedSparse.primaryPlaybackTarget)
                val activeSparse = clearSparse {
                    vm.selectEpisodeForPlayback(1, 2)
                    vm.showManualPicker()
                }
                assertTrue(activeSparse.showStreamPicker)
                assertEquals(DetailPlaybackTarget(1, 2), activeSparse.primaryPlaybackTarget)
                assertEquals(0, requests.get())
            }
        } finally {
            // SQLDelight releases its listener on the IO dispatcher. Keep Main available until it returns.
            withContext(main) {
                vm.clear()
                withTimeout(2000) { observers.first { it == 0 } }
                yield()
            }
            Dispatchers.resetMain()
            main.close()
            http.close()
            driver.close()
        }
    }
}
