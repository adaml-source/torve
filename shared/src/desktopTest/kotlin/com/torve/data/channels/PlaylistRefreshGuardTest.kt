package com.torve.data.channels

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.torve.data.auth.AuthClient
import com.torve.data.auth.AuthUser
import com.torve.data.auth.UserIdProvider
import com.torve.db.TorveDatabase
import com.torve.domain.repository.DeviceLocalSettingsRepository
import com.torve.domain.security.SecureStorage
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaylistRefreshGuardTest {
    internal val host = "https://fixture.invalid"
    private val original = """[{"series_id":"3","name":"Series"}]"""
    private val revised = """[{"series_id":"4","name":"Revised"}]"""
    private val goodFeed = "#EXTM3U\n#EXTINF:-1,Station\n$host/station.ts"

    internal inner class Fixture : SecureStorage, DeviceLocalSettingsRepository {
        private val store = mutableMapOf<String, String>()
        var beforeWrite: (suspend () -> Unit)? = null
        var afterWrite: (suspend () -> Unit)? = null
        var afterRead: (() -> Unit)? = null
        var profile = "default"
        override suspend fun putString(key: String, value: String) {
            beforeWrite?.let { beforeWrite = null; it() }
            store[key] = value
            afterWrite?.let { afterWrite = null; it() }
        }
        override suspend fun getString(key: String) = store[key].also {
            if (key.startsWith("xtream_pwd_")) afterRead?.let { afterRead = null; it() }
        }
        override suspend fun setString(key: String, value: String) = putString(key, value)
        override suspend fun remove(key: String) { store.remove(key) }
        override suspend fun removeByPrefix(prefix: String) { store.keys.removeAll { it.startsWith(prefix) } }
        fun hasCredential() = store.keys.any { it.startsWith("xtream_pwd_") }

        var series = original
        var status = HttpStatusCode.OK
        var live = "Live"
        var feed = goodFeed
        var auth = """{"user_info":{"auth":1,"status":"Active"}}"""
        var authStatus = HttpStatusCode.OK
        var feedRequests = 0
        val responses = mutableMapOf<String, Pair<String, HttpStatusCode>>()
        fun reply(endpoint: String, body: String, status: HttpStatusCode = HttpStatusCode.OK) {
            responses[endpoint] = body to status
        }
        val client = HttpClient(MockEngine { request ->
            val action = request.url.parameters["action"] ?: request.url.encodedPath
            val group = request.url.parameters["category_id"]
            val override = responses[if (group == null) action else "$action/$group"]
            if (override != null) return@MockEngine respond(override.first, override.second)
            when (request.url.parameters["action"]) {
                "get_live_streams" -> respond("""[{"stream_id":"1","name":"$live"}]""")
                "get_series" -> respond(series, status)
                "get_series_categories" -> respond("unsupported", HttpStatusCode.NotFound)
                "get_live_categories", "get_vod_streams", "get_vod_categories" -> respond("[]")
                else -> when (request.url.encodedPath) {
                    "/player_api.php" -> respond(auth, authStatus)
                    "/old", "/new" -> { feedRequests++; respond(feed) }
                    else -> error("Unexpected request")
                }
            }
        })
        private val authClient = AuthClient(this, this, client, { error("account") }, { error("registration") })
        internal val users = UserIdProvider({ profile }) { authClient }
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        internal val db = TorveDatabase(driver)
        init { TorveDatabase.Schema.create(driver) }
        fun signIn() {
            val field = authClient.javaClass.getDeclaredField("_authUser").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val state = field.get(authClient) as MutableStateFlow<AuthUser?>
            state.value = AuthUser("account", "fixture@unit.invalid")
        }
        suspend fun startSignOut() {
            removeByPrefix("xtream_pwd_")
            authClient.logout()
        }
        suspend fun purgeAccount() {
            startSignOut()
            db.torveQueries.deleteAllPlaylistsForAllUsers()
            repo.clearAll()
            assertTrue(users.currentUserIdOrNull() == null)
        }
        fun legacyRow(account: String, id: String = "A", plaintext: String? = null) {
            db.torveQueries.insertPlaylist(
                users.currentDataUserId(), id, "Older", "$host/player_api.php", "$host/guide",
                0L, 1L, "xtream", host, account, plaintext,
            )
        }
        suspend fun password() = repository().getPlaylists().single().password
        suspend fun save(account: String, value: String, id: String = "A") {
            repo.saveXtreamPlaylistConfig("Saved", host, account, value, id = id, epgUrl = "$host/guide")
        }
        fun generation() = db.torveQueries.getPreference(users.currentDataUserId(), "channel_active_generation_A")
            .executeAsOne()
        fun repository(ask: Boolean = false) = ChannelRepositoryImpl(
            db, client, M3uParser(), EpgParser(), XtreamClient(client, Json { ignoreUnknownKeys = true }, client), this, users, driver, askForCountries = ask,
        ).also { repo ->
            // Route the repository's dedicated M3U transport to the same offline provider.
            for (field in listOf("playlistHttpClient", "epgHttpClient")) {
                repo.javaClass.getDeclaredField("$field\$delegate").apply {
                    isAccessible = true
                    set(repo, lazyOf(client))
                }
            }
        }
        val repo = repository()
        suspend fun seed() {
            repo.saveXtreamPlaylistConfig("Saved", host, "reader", "first", id = "A", epgUrl = "$host/guide")
            repo.refreshPlaylistCatalog("A")
        }
        suspend fun names() = repository().getChannels("A").map { it.name }
    }

    private fun fixture(block: suspend Fixture.() -> Unit) = runBlocking {
        val fixture = Fixture()
        try {
            withTimeout(10_000) { fixture.block() }
        } finally {
            fixture.client.close()
            fixture.driver.close()
        }
    }

    @Test fun rejectedDuplicatePreservesAccountAndGuide() = fixture {
        seed()
        val active = generation()
        auth = """{"user_info":{"auth":0}}"""
        val failure = runCatching {
            repo.addXtreamPlaylist("Draft", "$host/player_api.php", "reader", "second", epgUrl = "$host/other")
        }.exceptionOrNull()
        val saved = repository().getPlaylists().single()
        assertTrue(saved.password == "first", "Rejected duplicate changed secure storage")
        assertTrue(saved.epgUrl == "$host/guide")
        assertEquals(active, generation())
        assertTrue(failure is XtreamAccountRejected && !failure.inactive)
    }

    @Test fun unsuccessfulHttpResponseCannotAuthorizeDuplicate() = fixture {
        seed()
        authStatus = HttpStatusCode.InternalServerError
        val failure = runCatching { repo.addXtreamPlaylist("Draft", host, "reader", "second") }.exceptionOrNull()
        assertTrue(repository().getPlaylists().single().password == "first")
        assertTrue(failure != null)
    }

    @Test fun inactiveDuplicateCannotChangeAccount() = fixture {
        seed()
        auth = """{"user_info":{"auth":1,"status":"Expired"}}"""
        val failure = runCatching { repo.addXtreamPlaylist("Draft", host, "reader", "second") }.exceptionOrNull()
        assertTrue(repository().getPlaylists().single().password == "first")
        assertTrue(failure is XtreamAccountRejected && failure.inactive)
    }

    @Test fun authenticatedDuplicateCanUpdateCredentialsOnce() = fixture {
        seed()
        val added = repo.addXtreamPlaylist("Saved", host, "reader", "second", epgUrl = "$host/other")
        assertEquals("A", added.id)
        val saved = repository().getPlaylists().single()
        assertTrue(saved.password == "second" && saved.epgUrl == "$host/other")
    }

    private fun failedSeries(body: String, http: HttpStatusCode) = fixture {
        seed()
        assertEquals(listOf("Live", "Series"), names())
        val active = generation()
        live = "New"
        series = body
        status = http
        val failure = runCatching { repo.refreshPlaylistCatalog("A") }.exceptionOrNull()
        assertEquals(listOf("Live", "Series"), names())
        assertEquals(active, generation())
        assertTrue(failure != null)
        status = HttpStatusCode.OK
        series = revised
        repo.refreshPlaylistCatalog("A")
        assertEquals(listOf("New", "Revised"), names())
    }

    @Test fun failedSeriesResponseKeepsActiveGeneration() =
        failedSeries("unavailable", HttpStatusCode.InternalServerError)

    @Test fun failedStatusOverridesPlausibleJson() =
        failedSeries(revised, HttpStatusCode.InternalServerError)

    @Test fun truncatedAfterOneSeriesKeepsActiveGeneration() =
        failedSeries(revised.dropLast(1) + ",{", HttpStatusCode.OK)

    @Test fun malformedSecondSeriesDoesNotPublishPrefix() =
        failedSeries(revised.dropLast(1) + ",{bad}]", HttpStatusCode.OK)

    @Test fun missingResponseBodyIsNotAnEmptyArray() =
        failedSeries("", HttpStatusCode.OK)

    @Test fun explicitEmptyResponseCanRemoveSeries() = fixture {
        seed()
        series = "[]"
        live = "New"
        repo.refreshPlaylistCatalog("A")
        assertEquals(listOf("New"), names())
    }

    @Test fun liveOnlyDoesNotRequireSeriesEndpointOrCategorySupport() = fixture {
        series = "unsupported"
        status = HttpStatusCode.NotFound
        seed()
        live = "New"
        repo.refreshPlaylistCatalog("A")
        assertEquals(listOf("New"), names())
    }

    @Test fun forbiddenSeriesCannotReplayAnOldOrDeniedEntitlement() = fixture {
        seed()
        status = HttpStatusCode.Forbidden
        series = revised
        live = "New"
        repo.refreshPlaylistCatalog("A")
        assertEquals(listOf("New"), names())
    }

    @Test fun changingToLiveOnlyAccountCannotKeepPreviousAccountsSeries() = fixture {
        seed()
        repo.editPlaylist("A", "Replacement", host, "other", "second")
        status = HttpStatusCode.NotFound
        series = "unsupported"
        live = "New"
        repo.refreshPlaylistCatalog("A")
        assertEquals(listOf("New"), names())
    }

    @Test fun unfinishedImportIsIgnoredByReadsAndRemovedByTheNextRefresh() = fixture {
        seed()
        val q = db.torveQueries
        val owner = users.currentDataUserId()
        val before = names()
        driver.execute(null, """WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 1200)
            INSERT INTO iptv_channel(user_id, playlist_id, generation_id, stable_id, sort_index, name, stream_url, updated_at)
            SELECT '$owner', 'A', 5, 'unfinished' || i, i, 'Unfinished', 'x', 0 FROM n""", 0)
        q.setPreference(owner, "channel_staged_generation_A", "5")
        fun unfinished() = q.countChannelsForPlaylistGeneration(owner, "A", 5).executeAsOne()

        assertEquals(before, names())
        assertEquals(before.size.toLong(), repository().getTotalChannelCount("A"))
        assertEquals(1200L, unfinished(), "Reading channels must not wait for a large removal")

        repo.refreshPlaylistCatalog("A")
        assertEquals(0L, unfinished())
        assertEquals(null, q.getPreference(owner, "channel_staged_generation_A").executeAsOneOrNull())
        assertEquals(before, names())
        val active = generation()!!.toLong()
        assertEquals(0L, q.countChannelsOlderGenerations(owner, "A", active).executeAsOne())
    }

    @Test fun invalidEditDoesNotChangeAddressNameOrChannels() = fixture {
        repo.addPlaylist("Saved", "$host/old", id = "A")
        val active = generation()
        feed = "$goodFeed\n#EXTINF:-1,Incomplete"
        val failure = runCatching { repo.editPlaylist("A", "Draft", "$host/new", null, null) }.exceptionOrNull()
        val saved = repository().getPlaylists().single()
        assertEquals("Saved", saved.name)
        assertTrue(saved.url == "$host/old")
        assertEquals(active, generation())
        assertEquals(listOf("Station"), names())
        assertTrue(failure is PlaylistImportException)
    }

    @Test fun renameWorksOfflineAndValidAddressEditActivatesOnce() = fixture {
        repo.addPlaylist("Saved", "$host/old", id = "A")
        feed = "unavailable"
        assertFalse(repo.editPlaylist("A", "Rename", "$host/old", null, null).sourceChanged)
        assertEquals(1, feedRequests)
        feed = goodFeed.replace("Station", "New") + "\n#EXTINF:-1,Next\n$host/next.ts"
        val edit = repo.editPlaylist("A", "Updated", "$host/new", null, null)
        assertTrue(edit.sourceChanged)
        assertEquals(2, feedRequests)
        assertEquals(2, edit.playlist.channelCount)
        assertEquals(listOf("New", "Next"), names())
        assertTrue(repository().getPlaylists().single().url == "$host/new")
    }

    @Test fun partialResponseCannotCreateSource() = fixture {
        reply("/old", goodFeed, HttpStatusCode.PartialContent)
        assertTrue(runCatching { repo.addPlaylist("Saved", "$host/old", id = "A") }.isFailure)
        assertTrue(repository().getPlaylists().isEmpty())
    }

    @Test fun partialResponseCannotReplaceOrEditSavedFeed() = fixture {
        feed = goodFeed + "\n#EXTINF:-1,Next\n$host/next.ts"
        repo.addPlaylist("Saved", "$host/old", id = "A")
        val active = generation()
        reply("/old", goodFeed, HttpStatusCode.PartialContent)
        reply("/new", goodFeed, HttpStatusCode.PartialContent)
        val edited = runCatching { repo.editPlaylist("A", "Draft", "$host/new", null, null) }
        val refreshed = runCatching { repo.refreshPlaylistCatalog("A") }
        assertEquals(active, generation())
        assertEquals(listOf("Station", "Next"), names())
        assertEquals("Saved", repository().getPlaylists().single().name)
        assertTrue(edited.isFailure && refreshed.isFailure)
    }

    private val movie = """[{"stream_id":"20","name":"Movie"}]"""
    private val groups = """[{"category_id":"10"},{"category_id":"11"}]"""
    private fun incomplete(endpoint: String, body: String, http: HttpStatusCode = HttpStatusCode.OK) = fixture {
        reply("get_vod_streams", movie)
        seed()
        val saved = listOf("Live", "Movie", "Series")
        assertEquals(saved, names())
        val active = generation()
        live = "New"
        reply(endpoint, body, http)
        val failed = runCatching { repo.refreshPlaylistCatalog("A") }.isFailure
        assertEquals(active, generation())
        assertEquals(saved, names())
        assertTrue(failed)
    }

    @Test fun seriesErrorEnvelopeIsNotAnEmptyList() = incomplete("get_series", """{"error":"unavailable"}""")
    @Test fun seriesErrorCannotDeclareEmptyData() = incomplete("get_series", """{"error":"unavailable","data":[]}""")
    @Test fun failedLiveRequestCannotDeclareEmptyResults() = incomplete("get_live_streams", """{"success":false,"results":[]}""")
    @Test fun seriesScalarArrayIsNotAnEmptyList() = incomplete("get_series", """["error"]""")
    @Test fun seriesPlaceholderHasNoPlayableId() = incomplete("get_series", "[{}]")
    @Test fun seriesWrapperCannotContainNullRows() = incomplete("get_series", """{"data":[null]}""")
    @Test fun liveHttpErrorIsNotAnEmptyList() = incomplete("get_live_streams", "[]", HttpStatusCode.InternalServerError)
    @Test fun malformedLiveItemCannotClearList() = incomplete("get_live_streams", "[{bad}]")
    @Test fun missingLiveDocumentIsNotAnEmptyList() = incomplete("get_live_streams", "")
    @Test fun incompleteLiveItemCannotReplaceList() = incomplete("get_live_streams", "[{}]")
    @Test fun partialLiveListIsRejected() = incomplete("get_live_streams", "[]", HttpStatusCode.PartialContent)
    @Test fun truncatedMoviesCannotClearList() = incomplete("get_vod_streams", movie.dropLast(1) + ",{")
    @Test fun moviesHttpErrorIsNotAnEmptyList() = incomplete("get_vod_streams", "[]", HttpStatusCode.InternalServerError)
    @Test fun moviesWithMissingIdCannotReplaceList() = incomplete("get_vod_streams", """[{"name":"Movie"}]""")
    @Test fun malformedMovieSeparatorsAreRejected() = incomplete("get_vod_streams", movie.dropLast(1) + ",]")

    @Test fun fallbackRequiresCompleteMovieCategories() = fixture {
        reply("get_vod_streams", movie)
        seed()
        val active = generation()
        reply("get_vod_categories", groups)
        reply("get_vod_streams", "failed", HttpStatusCode.InternalServerError)
        reply("get_vod_streams/10", """[{"stream_id":"21","name":"First"}]""")
        reply("get_vod_streams/11", "failed", HttpStatusCode.InternalServerError)
        val failed = runCatching { repo.refreshPlaylistCatalog("A") }.isFailure
        assertEquals(active, generation())
        assertTrue(failed)
        reply("get_vod_streams/11", """[{"stream_id":"22","name":"Second"}]""")
        repo.refreshPlaylistCatalog("A")
        assertEquals(listOf("Live", "First", "Second", "Series"), names())
    }

    @Test fun optionalMoviesAreNotRequiredForLiveOnlySource() = fixture {
        reply("get_vod_streams", "unsupported", HttpStatusCode.NotFound)
        reply("get_series", "unsupported", HttpStatusCode.NotFound)
        seed()
        live = "New"
        repo.refreshPlaylistCatalog("A")
        assertEquals(listOf("New"), names())
    }

    @Test fun wrappedAndExplicitlyEmptyMovieListsAreSupported() = fixture {
        reply("get_vod_streams", """{"data":$movie}""")
        reply("get_series", """{"3":{"series_id":3,"name":"Series"}}""")
        seed()
        assertEquals(listOf("Live", "Movie", "Series"), names())
        reply("get_vod_streams", """{"results":[]}""")
        repo.refreshPlaylistCatalog("A")
        assertEquals(listOf("Live", "Series"), names())
    }

    private fun interruptedCredentialWrite(switchProfile: Boolean, restore: Boolean = false) = fixture {
        seed()
        val active = generation()
        afterWrite = { if (switchProfile) profile = "other" else error("Storage failed after writing") }
        val failed = runCatching {
            if (restore) repo.saveXtreamPlaylistConfig("Draft", host, "reader", "second", id = "A", epgUrl = "$host/new")
            else repo.addXtreamPlaylist("Draft", host, "reader", "second", epgUrl = "$host/new")
        }.isFailure
        if (switchProfile) {
            assertTrue(repository().getPlaylists().isEmpty())
            profile = "default"
        }
        val saved = repository().getPlaylists().single()
        assertTrue(saved.password == "first" && saved.epgUrl == "$host/guide")
        assertEquals(active, generation())
        assertTrue(failed)
    }

    @Test fun profileSwitchDuringDuplicateWriteRollsBack() = interruptedCredentialWrite(true)
    @Test fun storageFailureAfterDuplicateWriteRollsBack() = interruptedCredentialWrite(false)
    @Test fun profileSwitchDuringConfigWriteRollsBack() = interruptedCredentialWrite(true, restore = true)

    @Test fun validDuplicateRotatesOnlyTheGeneratedGuide() = fixture {
        repo.saveXtreamPlaylistConfig("Saved", host, "reader", "first", id = "A")
        val result = repo.addXtreamPlaylist("Draft", host, "reader", "second")
        assertTrue(result.epgUrl?.endsWith("=second") == true)
        assertTrue(repository().getPlaylists().single().epgUrl == result.epgUrl)
        repo.updatePlaylistEpgUrl("A", "$host/custom")
        val next = repo.addXtreamPlaylist("Draft", host, "reader", "third")
        assertTrue(next.epgUrl == "$host/custom")
    }

    @Test fun newSourceFailureDoesNotLeaveCredential() = fixture {
        reply("get_live_streams", "[{bad")
        assertTrue(runCatching { repo.addXtreamPlaylist("Draft", host, "reader", "first", id = "A") }.isFailure)
        assertTrue(repository().getPlaylists().isEmpty())
        assertFalse(hasCredential())
    }

    @Test fun identicalIdsKeepIndependentProfileCredentialsThroughEditAndDelete() = fixture {
        save("reader", "first")
        profile = "other"
        save("alternate", "second")
        assertTrue(password() == "second")
        profile = "default"
        assertTrue(password() == "first")
        repo.editPlaylist("A", "Edited", host, "reader", "rotated")
        assertTrue(password() == "rotated")
        profile = "other"
        assertTrue(password() == "second")
        repo.removePlaylist("A")
        assertTrue(repository().getPlaylists().isEmpty())
        profile = "default"
        assertTrue(password() == "rotated")
    }

    @Test fun uniqueLegacyOwnerSurvivesFirstReadRetryAndNewProfile() = fixture {
        legacyRow("reader")
        putString("xtream_pwd_A", "first")
        assertTrue(password() == "first")
        assertTrue(getString("xtream_pwd_A") == null)
        assertTrue(password() == "first")
        profile = "other"
        save("alternate", "second")
        assertTrue(password() == "second")
        profile = "default"
        assertTrue(password() == "first")
    }

    @Test fun restoreBeforeLegacyOwnerOpensAppPreservesOriginal() = fixture {
        legacyRow("reader")
        putString("xtream_pwd_A", "first")
        profile = "other"
        save("alternate", "second")
        assertTrue(password() == "second")
        profile = "default"
        assertTrue(password() == "first")
    }

    @Test fun ambiguousLegacySecretNeverResolvesByDeletingOneProfile() = fixture {
        legacyRow("reader")
        profile = "other"
        legacyRow("alternate")
        putString("xtream_pwd_A", "unattributed")
        assertTrue(password() == null)
        profile = "default"
        assertTrue(password() == null)
        assertTrue(runCatching { repo.refreshPlaylistCatalog("A") }.exceptionOrNull() is XtreamAccountRejected)
        repo.removePlaylist("A")
        profile = "other"
        assertTrue(password() == null)
        save("alternate", "corrected")
        assertTrue(password() == "corrected")
    }

    @Test fun profilesWithTheSameProviderLoginBothKeepTheLegacyPassword() = fixture {
        legacyRow("reader")
        profile = "other"
        legacyRow("reader")
        putString("xtream_pwd_A", "shared")
        assertTrue(password() == "shared")
        assertTrue(getString("xtream_pwd_A") == null)
        repo.removePlaylist("A")
        profile = "default"
        assertTrue(password() == "shared")
    }

    @Test fun neverAssignUnattributedLegacyValueIfDeletionIsFirstAction() = fixture {
        legacyRow("reader")
        profile = "other"
        legacyRow("alternate")
        putString("xtream_pwd_A", "unattributed")
        repo.removePlaylist("A")
        profile = "default"
        assertTrue(password() == null)
        assertTrue(hasCredential(), "Unattributed value must be isolated, not destroyed")
    }

    @Test fun readInterruptedBySwitchCannotReturnPreviousProfilesPassword() = fixture {
        save("reader", "first")
        afterRead = { profile = "other" }
        val result = runCatching { repository().getPlaylists() }
        assertTrue(result.isFailure)
        assertTrue(repository().getPlaylists().isEmpty())
        profile = "default"
        assertTrue(password() == "first")
    }

    @Test fun failedLegacyCopyCanRetryAfterAWriteInterruption() = fixture {
        legacyRow("reader")
        putString("xtream_pwd_A", "first")
        afterWrite = { error("Storage failed after writing") }
        assertTrue(runCatching { password() }.isFailure)
        assertTrue(getString("xtream_pwd_A") == "first")
        assertTrue(password() == "first")
        assertTrue(getString("xtream_pwd_A") == null)
    }

    @Test fun adoptionAndDuplicateRepairCannotDeleteAnotherProfilesSlot() = fixture {
        save("reader", "first")
        profile = "other"
        save("alternate", "second")
        profile = "default"
        assertTrue(repo.adoptPlaylistId("A", "B"))
        assertTrue(password() == "first")
        profile = "other"
        assertTrue(password() == "second")
    }

    @Test fun profileClearAndSignOutHaveDistinctScopes() = fixture {
        save("reader", "first")
        profile = "other"
        save("alternate", "second")
        repo.clearAll()
        assertTrue(repository().getPlaylists().isEmpty())
        profile = "default"
        assertTrue(password() == "first")
        // AccountSessionCoordinator clears this secure prefix before purging all account rows.
        removeByPrefix("xtream_pwd_")
        assertFalse(hasCredential())
        assertTrue(password() == null)
    }

    @Test fun oldSqlPasswordsAreMigratedSeparatelyPerOwner() = fixture {
        legacyRow("reader", plaintext = "first")
        assertTrue(repo.getPlaylists().single().password == "first")
        profile = "other"
        legacyRow("alternate", plaintext = "second")
        assertTrue(repo.getPlaylists().single().password == "second")
        profile = "default"
        assertTrue(password() == "first")
    }

    private fun replaceAmbiguousId(import: Boolean) = fixture {
        legacyRow("reader")
        profile = "other"
        legacyRow("alternate")
        putString("xtream_pwd_A", "unattributed")
        val direct = runCatching {
            if (import) repo.addPlaylist("New", "$host/new", id = "A")
            else repo.saveM3uPlaylistConfig("New", "$host/new", id = "A")
        }
        profile = "default"
        assertTrue(password() == null)
        assertTrue(direct.exceptionOrNull() is PlaylistImportException)
        assertEquals(0, feedRequests)
        // Account synchronization removes a previous type before restoring its replacement.
        profile = "other"
        repo.removePlaylist("A")
        val replacement = if (import) repo.addPlaylist("New", "$host/new", id = "A")
            else repo.saveM3uPlaylistConfig("New", "$host/new", id = "A")
        assertTrue(replacement.epgUrl == null && replacement.password == null)
        profile = "default"
        assertTrue(password() == null)
    }

    @Test fun m3uImportCannotSilentlyReassignAnAmbiguousSecret() = replaceAmbiguousId(true)
    @Test fun m3uConfigCannotSilentlyReassignAnAmbiguousSecret() = replaceAmbiguousId(false)

    private fun signOutDuringWrite(edit: Boolean, before: Boolean) = fixture {
        signIn()
        save("reader", "first")
        var purged = false
        val purge: suspend () -> Unit = {
            purgeAccount()
            purged = true
        }
        if (before) beforeWrite = purge else afterWrite = purge
        val result = runCatching {
            if (edit) repo.editPlaylist("A", "Changed", host, "reader", "second")
            else save("reader", "second")
        }
        assertTrue(purged && result.isFailure)
        assertTrue(repository().getPlaylists().isEmpty())
        assertFalse(hasCredential(), "A late credential write survived account cleanup")
    }

    @Test fun configRollbackDoesNotRestoreAPurgedValue() = signOutDuringWrite(edit = false, before = false)
    @Test fun editRollbackDoesNotRestoreAPurgedValue() = signOutDuringWrite(edit = true, before = false)
    @Test fun lateConfigWriteAfterPurgeIsRemoved() = signOutDuringWrite(edit = false, before = true)
    @Test fun lateEditWriteAfterPurgeIsRemoved() = signOutDuringWrite(edit = true, before = true)

    @Test fun prefixCleanupBeforeDatabasePurgeCannotBeUndoneByRollback() = fixture {
        signIn()
        save("reader", "first")
        afterWrite = {
            removeByPrefix("xtream_pwd_")
            error("Interrupted during sign-out")
        }
        assertTrue(runCatching { save("reader", "second") }.isFailure)
        assertFalse(hasCredential())
    }

    @Test fun lateStorageCompletionAfterLogoutBeforeRowPurgeIsRemoved() = fixture {
        signIn()
        save("reader", "first")
        beforeWrite = { startSignOut() }
        assertTrue(runCatching { save("reader", "second") }.isFailure)
        assertFalse(hasCredential())
    }

    @Test fun ordinaryProfileSwitchDuringEditRollsBackForTheSurvivingOwner() = fixture {
        signIn()
        save("reader", "first")
        afterWrite = { profile = "other" }
        assertTrue(runCatching { repo.editPlaylist("A", "Changed", host, "reader", "second") }.isFailure)
        assertTrue(repository().getPlaylists().isEmpty())
        profile = "default"
        assertTrue(password() == "first")
    }
}
