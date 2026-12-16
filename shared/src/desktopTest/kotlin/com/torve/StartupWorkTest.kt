package com.torve

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.torve.data.debrid.torBoxInventory
import com.torve.data.history.HistoryReadCache
import com.torve.data.history.importWatchedSeriesState
import com.torve.data.mdblist.RatingsCacheRepository
import com.torve.data.progress.PreferencesRepositoryImpl
import com.torve.data.progress.readPreferenceBatch
import com.torve.data.auth.UserIdProvider
import com.torve.data.trakt.*
import com.torve.data.profile.HouseholdRecord
import com.torve.data.profile.compareHouseholdRecords
import com.torve.db.TorveDatabase
import com.torve.domain.model.*
import com.torve.presentation.watching.WatchingEpisode
import com.torve.presentation.watching.continueWatchingEntries
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import kotlin.test.*

class StartupWorkTest {
    private fun withDb(block: suspend (TorveDatabase) -> Unit) = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            TorveDatabase.Schema.create(driver)
            block(TorveDatabase(driver))
        } finally {
            driver.close()
        }
    }

    @Test
    fun preferenceBatchesRespectOwnersLimitsAndLegacyFallback() = withDb { db ->
        val q = db.torveQueries
        val large = "é🎬".repeat(12_000)
        q.setPreference("a", "lang", "de")
        q.setPreference("b", "lang", "en")
        q.setPreference("a", "large", large)
        q.setPreference("a", "empty", "")
        assertEquals(mapOf<String, String?>("lang" to "de", "large" to large, "empty" to ""),
            q.readPreferenceBatch("a", listOf("lang", "large", "empty", "missing")))
        val repo = PreferencesRepositoryImpl(db, UserIdProvider { error("Device reads must work before sign-in") })
        q.setPreference("", "auth_user_id", "legacy")
        q.setPreference("__torve_device_local__", "auth_user_id", "current")
        q.setPreference("", "auth_display_name", "legacy name")
        val keys = (1..300).map { "auth_unused_$it" } + listOf("auth_user_id", "auth_display_name")
        val values = repo.getStrings(keys)
        assertEquals(keys.size, values.size)
        assertNull(values.getValue("auth_unused_1"))
        assertEquals("current", values["auth_user_id"])
        assertEquals("legacy name", values["auth_display_name"])
        assertTrue(repo.getStrings(emptyList()).isEmpty())
    }

    @Test
    fun ratingBatchMatchesSingleReadsAcrossChunksAndRejectsPartialOrExpiredRows() = withDb { db ->
        val cache = RatingsCacheRepository(db)
        val value = MediaRatings(imdbScore = 7.5f, imdbVotes = 100)
        cache.put("SERIES:42", value)
        cache.put("MOVIE:42", MediaRatings(imdbScore = 9f))
        cache.put("MOVIE:300", value)
        db.torveQueries.upsertRating("expired", 8.0, 100, null, null, null, null, null, null, null, null, 0)
        val keys = listOf("SERIES:42", "SERIES:42", "expired") + (1..300).map { "MOVIE:$it" }
        val saved = cache.getCachedBatch(keys)
        assertEquals(setOf("SERIES:42", "MOVIE:300"), saved.keys)
        assertEquals(cache.getCached("SERIES:42"), saved["SERIES:42"])
        assertEquals(value, saved["MOVIE:300"])
        cache.clearAll()
        assertTrue(cache.getCachedBatch(keys).isEmpty())
    }

    @Test
    fun progressBatchRespectsCoverageIdentityAndLegacyFallback() = withDb { db ->
        val q = db.torveQueries
        q.upsertProgress("a", "42", "movie", "Film", null, null, 99, 100, null, null, null, 3)
        q.upsertProgress("a", "43", "series", "Show", null, null, 25, 100, 1, 2, null, 2)
        q.upsertProgress("a", "44", "series", "Other", null, null, 24, 100, 1, 2, null, 1)
        q.upsertPlaybackCoverage("a", "42", "movie", -1, -1, 100, 100, "[]", 0)
        q.upsertPlaybackCoverage("a", "43", "series", 1, 2, 100, 100, "[]", 1)
        q.upsertPlaybackCoverage("b", "44", "series", 1, 2, 100, 100, "[]", 1)
        q.upsertPlaybackCoverage("a", "44", "series", 1, 1, 100, 100, "[]", 1)
        assertEquals(listOf(0L, 1L, null), q.getAllProgressWithCoverage("a").executeAsList().map { it.verified_completed })
        assertEquals(listOf("42", "44"), q.getInProgress("a", 20).executeAsList().map { it.media_id })
        assertEquals(0L, q.getInProgress("a", 1).executeAsOne().verified_completed)
    }

    @Test
    fun historyIndexReusesOrderedRowsOnlyForTheCurrentSnapshot() = withDb { db ->
        val cache = HistoryReadCache(db)
        val movie = WatchHistoryEntry("a", "42", "movie", "Title", null, null, 2, 1, null, null, null)
        val earlier = movie.copy(id = "b", watchedAt = 1)
        assertNull(cache.cachedForMedia("owner", "42"))
        cache.read("owner") { listOf(movie, movie.copy(mediaId = "43"), earlier) }
        assertEquals(listOf(movie, earlier), cache.cachedForMedia("owner", "42"))
        assertEquals(emptyList(), cache.cachedForMedia("owner", "44"))
        assertNull(cache.cachedForMedia("other", "42"))
        db.torveQueries.insertHistory("owner", "new", "42", "movie", "Title", null, null, 3, 1, null, null, null)
        assertNull(cache.cachedForMedia("owner", "42"))
    }

    @Test
    fun historyIsSharedOnlyUntilProfileSwitchOrCommit() = withDb { db ->
        val cache = HistoryReadCache(db)
        val queries = db.torveQueries
        var loads = 0
        suspend fun read(person: String) = cache.read(person) { loads++; emptyList() }
        read("a")
        read("a")
        assertEquals(1, loads)
        read("b")
        read("a")
        assertEquals(3, loads)
        queries.transaction {
            queries.insertHistory("a", "trakt_9", "42", "movie", "Title", null, null, 10, 0, null, null, null)
        }
        read("a")
        read("a")
        assertEquals(4, loads)
        val ids = listOf("trakt_9", "trakt_10")
        assertEquals(listOf("trakt_9"), queries.existingTraktHistoryIds("a", ids).executeAsList())
        assertTrue(queries.existingTraktHistoryIds("b", ids).executeAsList().isEmpty())
    }

    @Test
    fun unchangedSeriesAvoidWritesAndOnlyStaleTraktMarkersAreRemoved() = withDb { db ->
        val queries = db.torveQueries
        val episode = TraktWatchedEpisode(number = 1, plays = 1)
        val show = TraktWatchedShowResponse(
            lastWatchedAt = "2026-01-01T10:00:00Z",
            show = TraktWatchedShowMedia("Series", ids = TraktIds(tmdb = 42, trakt = 9)),
            seasons = listOf(TraktWatchedSeason(1, listOf(episode, episode.copy(number = 2)))),
        )
        queries.insertHistory("a", "local", "42", "series", "Local", null, null, 10, 4, 1, 3, null)
        db.importWatchedSeriesState("a", listOf(show), emptyMap())
        db.importWatchedSeriesState("b", listOf(show), emptyMap())
        var changes = 0
        queries.getAllHistory("a").addListener(app.cash.sqldelight.Query.Listener { changes++ })
        db.importWatchedSeriesState("a", listOf(show), emptyMap())
        assertEquals(0, changes)
        db.importWatchedSeriesState("a", listOf(show), mapOf(42 to mapOf((1 to 2) to false)))
        assertEquals("trakt_watched_9_1_1", queries.importedTraktSeriesHistory("a").executeAsOne().id)
        val newer = show.copy(lastWatchedAt = "2026-01-02T10:00:00Z")
        db.importWatchedSeriesState("a", listOf(newer), emptyMap())
        assertTrue(queries.importedTraktSeriesHistory("a").executeAsList().all {
            it.watched_at == newer.latestEpisodeMarker()?.watchedAtMs
        })
        db.importWatchedSeriesState("a", emptyList(), emptyMap())
        assertEquals("local", queries.getAllHistory("a").executeAsOne().id)
        assertEquals(2, queries.importedTraktSeriesHistory("b").executeAsList().size)
    }

    @Test
    fun onlyFinishedTraktImportsWithRuntimeCanSkipMetadata() = withDb { db ->
        val queries = db.torveQueries
        fun insert(id: String, runtime: Long?, source: String = "TRAKT", status: String = "IMPORTED_COMPLETED") {
            queries.insertOrReplaceWatchSession(id, "a", "42", "MOVIE", "Title", null, null, null,
                null, null, null, 42, null, 123, 123, source, status, runtime, 0, 0, 1.0, 0.85, "ESTIMATED", 123, 123)
        }
        insert("completed", 60000)
        insert("missing", null)
        insert("zero", 0)
        insert("other", 60000, source = "SIMKL")
        insert("partial", 60000, status = "PARTIAL")
        val ids = listOf("completed", "missing", "zero", "other", "partial")
        val completed = queries.completedTraktSessions("a", ids).executeAsList()
        assertEquals("completed", completed.single().id)
        assertEquals(123L, completed.single().started_at)
        assertTrue(queries.completedTraktSessions("b", ids).executeAsList().isEmpty())
    }

    @Test
    fun hiddenPreferenceLookupIsCaseSensitiveAndScoped() = withDb { db ->
        val queries = db.torveQueries
        queries.setPreference("a", "hidden_42", "true")
        queries.setPreference("a", "Hidden_42", "true")
        queries.setPreference("a", "hiddenx42", "true")
        queries.setPreference("b", "hidden_1", "true")
        assertEquals(listOf("hidden_42"), queries.matchingPreferenceKeys("a", "hidden_*").executeAsList())
    }

    @Test
    fun inventoryIgnoresFileTreesAndKeepsProviderIdentifiers() {
        val item = """{"id":17,"hash":"abc","name":"example","size":12345678901,"files":[{"path":"private"}]}"""
        for (envelope in listOf("[$item]", """{"data":[$item]}""", """{"data":{"items":[$item]}}""")) {
            val row = torBoxInventory(envelope).single()
            assertEquals(setOf("id", "hash", "name", "size"), row.keys)
            assertEquals(JsonPrimitive(17), row["id"])
            assertEquals(JsonPrimitive(12345678901L), row["size"])
            assertEquals(JsonPrimitive("abc"), row["hash"])
        }
    }

    @Test
    fun syncTiesRespectDeletionAndIgnoreFieldOrder() {
        val first = HouseholdRecord("a", "history", "1", 10, data = buildJsonObject { put("a", 1); put("b", 2) })
        val same = first.copy(data = buildJsonObject { put("b", 2); put("a", 1) })
        assertEquals(0, compareHouseholdRecords(first, same))
        assertTrue(compareHouseholdRecords(first.copy(deleted = true), same) > 0)
        assertTrue(compareHouseholdRecords(first, same.copy(changedAt = 11)) < 0)
    }

    @Test
    fun scheduleJoinsBookmarksAcrossAliasesWithoutHidingOtherMediaTypes() {
        val bookmark = WatchProgress("42", MediaType.SERIES, "Show", positionMs = 10, durationMs = 100, updatedAt = 2)
        val progress = listOf(bookmark, bookmark.copy(mediaId = "tt1234567"), bookmark.copy(mediaType = MediaType.MOVIE))
        val show = MediaItem("provider", 42, "tt1234567", MediaType.SERIES, "Show")
        val next = WatchingEpisode(show, 1, Episode(4), null, started = true, activityAt = 3)
        val merged = continueWatchingEntries(progress, listOf(next))
        assertEquals(listOf("provider", "42"), merged.map { it.item.id })
        assertEquals(4, merged.first().episode)
        assertEquals(3, continueWatchingEntries(progress, listOf(next.copy(activityAt = 1))).size)
        assertEquals(MediaType.MOVIE, continueWatchingEntries(progress, listOf(next), setOf("SERIES:tmdb:42")).single().item.type)
    }
}
