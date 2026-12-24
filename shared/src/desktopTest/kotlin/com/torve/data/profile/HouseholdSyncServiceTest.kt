package com.torve.data.profile

import com.torve.data.PersonalDeviceFixture
import com.torve.data.account.AccountSettingsApi
import com.torve.data.auth.profileDataUserId
import com.torve.data.integrations.LEGACY_SEERR_REQUEST_SITE_LINKS_KEY
import com.torve.data.integrations.SeerrGuestProvider
import com.torve.data.integrations.SeerrServerLink
import com.torve.data.integrations.SyncedSeerrServerLink
import com.torve.data.integrations.readSeerrRequestSiteLinks
import com.torve.data.integrations.seerrRequestSiteId
import com.torve.presentation.settings.SettingsUiState
import com.torve.presentation.settings.SettingsRefreshNotifier
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.model.continueWatchingIdentityKeys
import com.torve.domain.model.isHiddenFromContinueWatching
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.*
import io.ktor.http.content.OutgoingContent
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import kotlin.test.*

class HouseholdSyncServiceTest {
    @Test fun continueWatchingRemovalAndExplicitRestoreSyncWithoutChangingProgressOrOtherProfiles() = runTest {
        val cloud = Cloud()
        val show = MediaItem("tt5875444", tmdbId = 95480, imdbId = "tt5875444", type = MediaType.SERIES, title = "Show")
        val prefix = "continue_watching_hidden_v1:"
        PersonalDeviceFixture(cloud.client()).use { first -> PersonalDeviceFixture(cloud.client()).use { second ->
            first.signIn(); second.signIn()
            var a = sync(first); var b = sync(second)
            val account = PersonalDeviceFixture.ACCOUNT
            try {
                first.database.torveQueries.insertProfile(account, "other", "Other", 1, 0, null, null, 2)
                first.select("other")
                val person = first.ids.currentDataUserId()
                first.database.torveQueries.upsertProgress(person, show.id, "series", show.title,
                    null, null, 20, 100, 1, 2, show.title, 10)
                first.database.torveQueries.insertHistory(person, "episode1", show.id, "series", show.title,
                    null, null, 1, 100, 1, 1, show.title)
                show.continueWatchingIdentityKeys().forEach { first.preferences.setString(prefix + it, "true") }
                assertTrue(a.refresh(true)); assertTrue(b.refresh(true))
                fun hidden(device: PersonalDeviceFixture) = device.database.torveQueries.getPreferenceKeys(
                    device.ids.currentDataUserId()).executeAsList().filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.toSet()
                assertTrue(hidden(second).isEmpty(), "the active default profile stays independent")
                second.select("other")
                assertTrue(show.isHiddenFromContinueWatching(hidden(second)), "removal must reach another device")
                assertTrue(show.copy(id = "95480", imdbId = null).isHiddenFromContinueWatching(hidden(second)))
                assertFalse(show.copy(type = MediaType.MOVIE).isHiddenFromContinueWatching(hidden(second)))
                assertEquals(20L, second.database.torveQueries.getProgress(person, show.id).executeAsOne().position_ms)
                assertEquals(1L, second.database.torveQueries.getHistoryCount(person).executeAsOne())
                a.clearAndJoin(); b.clearAndJoin(); a = sync(first); b = sync(second)
                assertTrue(b.refresh(true)); assertTrue(a.refresh(true))
                assertTrue(show.isHiddenFromContinueWatching(hidden(second)), "service restart must keep removal")
                show.continueWatchingIdentityKeys().forEach { second.preferences.remove(prefix + it) }
                assertTrue(b.refresh(true)); assertTrue(a.refresh(true)); assertTrue(b.refresh(true))
                assertTrue(hidden(first).isEmpty()); assertTrue(hidden(second).isEmpty())
                assertTrue(show.continueWatchingIdentityKeys().all { alias ->
                    Json.decodeFromString<HouseholdRecord>(cloud.settings.getValue("household_v1:other:continue_visibility:$alias")).deleted
                }, "explicit restore must leave records that defeat stale hidden flags")
            } finally { a.clearAndJoin(); b.clearAndJoin() }
        } }
    }

    @Test fun offlineContinueWatchingRemovalSurvivesRestartAndSyncsWhenConnectionReturns() = runTest {
        val cloud = Cloud()
        val key = "continue_watching_hidden_v1:SERIES:tmdb:95480"
        PersonalDeviceFixture(cloud.client()).use { first -> PersonalDeviceFixture(cloud.client()).use { second ->
            first.signIn(); second.signIn()
            first.preferences.setString(key, "true")
            cloud.rejectPatch = true
            val before = sync(first)
            assertFalse(before.refresh(true)); before.clearAndJoin()
            assertEquals("true", first.preferences.getString(key))
            cloud.rejectPatch = false
            val after = sync(first); val other = sync(second)
            try {
                assertTrue(after.refresh(true)); assertTrue(other.refresh(true))
                assertEquals("true", second.preferences.getString(key))
            } finally { after.clearAndJoin(); other.clearAndJoin() }
        } }
    }

    @Test fun seerrLinksSyncPerProfileAndLegacyMigrationCannotReviveAnUnlinkedServer() = runTest {
        val cloud = Cloud()
        val homeSite = "https://requests.home.test"
        val familySite = "https://requests.family.test"
        val localUrl = "http://192.168.0.11:32400"
        val oldLink = SeerrServerLink(SeerrGuestProvider.PLEX, localUrl)
        val portable = SyncedSeerrServerLink(SeerrGuestProvider.PLEX, "Home", oldLink.serverId)
        val family = SyncedSeerrServerLink(SeerrGuestProvider.EMBY, "Family")
        PersonalDeviceFixture(cloud.client()).use { first -> PersonalDeviceFixture(cloud.client()).use { second ->
            first.signIn(); second.signIn()
            val a = sync(first); val b = sync(second)
            try {
                first.database.torveQueries.insertProfile(PersonalDeviceFixture.ACCOUNT, "other", "Other", 1, 0, null, null, 2)
                first.select("other")
                first.preferences.setString(LEGACY_SEERR_REQUEST_SITE_LINKS_KEY, Json.encodeToString(mapOf(homeSite to oldLink)))
                a.migrateSeerrSiteLinks(mapOf(homeSite to portable))
                assertTrue(a.refresh(true)); assertTrue(b.refresh(true))
                assertNull(first.preferences.getString(LEGACY_SEERR_REQUEST_SITE_LINKS_KEY))
                assertTrue(second.preferences.readSeerrRequestSiteLinks().isEmpty())
                second.select("other")
                assertEquals(portable, second.preferences.readSeerrRequestSiteLinks()[homeSite])
                assertFalse(cloud.settings.values.any { localUrl in it })
                assertEquals("Home (Plex)", SettingsUiState(seerrRequestSiteLinks = second.preferences.readSeerrRequestSiteLinks())
                    .seerrRequestDestinationNames[homeSite])

                // A website edit for one site and an app edit for another share the same sync scope.
                val web = HouseholdRecord("other", SEERR_SITE_LINK_KIND, seerrRequestSiteId(familySite), 7, data = buildJsonObject {
                    put("site", familySite)
                    put("link", Json.encodeToJsonElement(family))
                })
                cloud.settings[web.key] = Json.encodeToString(web)
                a.setSeerrSiteLink(homeSite, portable.copy(name = "Main library"))
                assertTrue(a.refresh(true)); assertTrue(b.refresh(true))
                assertEquals(mapOf(homeSite to portable.copy(name = "Main library"), familySite to family),
                    second.preferences.readSeerrRequestSiteLinks())

                b.setSeerrSiteLink(homeSite, null)
                assertTrue(b.refresh(true)); assertTrue(a.refresh(true))
                a.migrateSeerrSiteLinks(mapOf(homeSite to portable))
                assertTrue(a.refresh(true))
                assertEquals(mapOf(familySite to family), first.preferences.readSeerrRequestSiteLinks())
                val tombstone = "household_v1:other:$SEERR_SITE_LINK_KIND:${seerrRequestSiteId(homeSite)}"
                assertTrue(Json.decodeFromString<HouseholdRecord>(cloud.settings.getValue(tombstone)).deleted)
            } finally { a.clearAndJoin(); b.clearAndJoin() }
        } }
    }

    @Test fun localSignOutWaitsForInFlightSyncWithoutDeletingCloudProfilesOrWebsites() = runTest {
        val cloud = Cloud()
        PersonalDeviceFixture(cloud.client()).use { first -> PersonalDeviceFixture(cloud.client()).use { second ->
            first.signIn(); second.signIn()
            val a = sync(first); val b = sync(second)
            val account = PersonalDeviceFixture.ACCOUNT
            first.database.torveQueries.insertProfile(account, "other", "Other", 1, 0, null, null, 2)
            val config = Json.encodeToString(com.torve.data.replays.ReplayConfiguration(true,
                listOf(com.torve.data.replays.ReplayWebsite("one", "League", "https://sports.example/"))))
            first.preferences.setString("web_replays_v1_settings", config)
            val started = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
            try {
                assertTrue(a.refresh(true))
                val saved = cloud.settings.toMap()
                cloud.beforeFetch = { started.complete(Unit); release.await() }
                val syncing = async { a.refresh(true) }
                started.await()
                var cleared = false
                val resetting = async(start = CoroutineStart.UNDISPATCHED) {
                    a.resetLocalAccountData {
                        first.auth.logout()
                        first.database.transaction {
                            first.database.torveQueries.deleteAllAccountPreferences()
                            first.database.torveQueries.deleteAllProfilesForAllUsers()
                        }
                        cleared = true
                    }
                }
                assertFalse(cleared)
                release.complete(Unit)
                assertTrue(syncing.await()); resetting.await()
                assertTrue(cleared); assertFalse(a.refresh(true))
                assertEquals(saved, cloud.settings)
                cloud.beforeFetch = null
                assertTrue(b.refresh(true))
                assertEquals(setOf("default", "other"), second.database.torveQueries.getAllProfiles(account).executeAsList().map { it.id }.toSet())
                assertEquals(config, second.preferences.getString("web_replays_v1_settings"))
            } finally { release.complete(Unit); a.clearAndJoin(); b.clearAndJoin() }
        } }
    }

    @Test fun replayWebsitesSyncAcrossDevicesWithoutSendingPrivateCachesOrBookmarks() = runTest {
        val cloud = Cloud()
        PersonalDeviceFixture(cloud.client()).use { first -> PersonalDeviceFixture(cloud.client()).use { second ->
            first.signIn(); second.signIn(); val a = sync(first); val b = sync(second)
            val config = com.torve.data.replays.ReplayConfiguration(true, listOf(com.torve.data.replays.ReplayWebsite("one", "League", "https://sports.example/")))
            val encoded = Json.encodeToString(config)
            try {
                first.preferences.setString("web_replays_v1_settings", encoded)
                first.preferences.setString("web_replays_v1_cache", "large-private-cache".repeat(200_000))
                first.preferences.setString("web_replays_v1_progress", "private-bookmark")
                assertTrue(a.refresh(true)); assertTrue(b.refresh(true))
                assertEquals(encoded, second.preferences.getString("web_replays_v1_settings"))
                assertNull(second.preferences.getString("web_replays_v1_cache")); assertNull(second.preferences.getString("web_replays_v1_progress"))
                assertTrue(cloud.settings.keys.any { it.endsWith(":navigation:web_replays_v1_settings") })
                assertTrue(cloud.settings.values.none { "large-private-cache" in it || "private-bookmark" in it })
                first.preferences.setString("web_replays_v1_settings", Json.encodeToString(config.copy(websites = emptyList())))
                assertTrue(a.refresh(true)); assertTrue(b.refresh(true))
                assertTrue(Json.decodeFromString<com.torve.data.replays.ReplayConfiguration>(second.preferences.getString("web_replays_v1_settings")!!).websites.isEmpty())
            } finally { a.clearAndJoin(); b.clearAndJoin() }
        } }
    }
    @Test fun copyingReplaySitesMergesDestinationAndSyncsItWithoutCopyingHistory() = runTest {
        val cloud = Cloud()
        PersonalDeviceFixture(cloud.client()).use { first -> PersonalDeviceFixture(cloud.client()).use { second ->
            first.signIn(); second.signIn(); val a = sync(first); val b = sync(second)
            val account = PersonalDeviceFixture.ACCOUNT; val person = profileDataUserId(account, "other")
            first.database.torveQueries.insertProfile(account, "other", "Other", 1, 0, null, null, 2)
            val source = com.torve.data.replays.ReplayConfiguration(true, listOf(com.torve.data.replays.ReplayWebsite("one", "League", "https://sports.example/")))
            val destination = source.copy(enabled = false, websites = listOf(com.torve.data.replays.ReplayWebsite("two", "Racing", "https://racing.example/")))
            first.database.torveQueries.setPreference(person, "web_replays_v1_settings", Json.encodeToString(destination))
            first.database.torveQueries.setPreference(person, "web_replays_v1_progress", "destination-bookmark")
            try {
                a.copyReplayWebsites("other", source); assertTrue(a.refresh(true)); assertTrue(b.refresh(true))
                val copied = Json.decodeFromString<com.torve.data.replays.ReplayConfiguration>(second.database.torveQueries.getPreference(person, "web_replays_v1_settings").executeAsOne())
                assertEquals(setOf("one", "two"), copied.websites.map { it.id }.toSet()); assertTrue(copied.enabled)
                assertEquals("destination-bookmark", first.database.torveQueries.getPreference(person, "web_replays_v1_progress").executeAsOne())
                assertEquals("default", first.ids.currentProfileId())
                assertFails { a.copyReplayWebsites("not-on-this-account", source) }
            } finally { a.clearAndJoin(); b.clearAndJoin() }
        } }
    }
    @Test fun restoreKeepsCurrentPinPolicyAndLanguageSurvivesAccountRefresh() = runTest {
        val cloud = Cloud()
        PersonalDeviceFixture(cloud.client()).use { device ->
            device.signIn(); val account = PersonalDeviceFixture.ACCOUNT
            val q = device.database.torveQueries
            q.insertProfile(account, "kids", "Kids", 1, 0, "1234", "PG", 2)
            q.setPreference(account, "app_language", "GERMAN")
            val service = sync(device)
            try {
                val backup = service.exportLibraryBackup(account)
                assertEquals("test-torve-session", device.auth.getValidAccessTokenForUser(account))
                assertNull(device.auth.getValidAccessTokenForUser("other-account"))
                q.insertProfile(account, "kids", "Kids", 1, 0, null, "PG", 2)
                cloud.settings["language"] = "en"
                service.restoreLibraryBackup(backup, account)
                assertNull(q.getProfile(account, "kids").executeAsOne().pin)
                assertEquals("de", cloud.settings["language"])
                val settings = com.torve.data.account.AccountSettingsRepositoryImpl(device.auth,
                    AccountSettingsApi(device.http, { "https://torve.test" }), device.preferences, SettingsRefreshNotifier(), device.database)
                assertNull(settings.refreshIfStale(true).error)
                assertEquals("GERMAN", device.preferences.getString("app_language"))
            } finally { service.clearAndJoin() }
        }
    }

    @Test fun missingProtectedProfileMustRecoverItsAccountPinBeforeAnyRestoreMutation() = runTest {
        val cloud = Cloud()
        PersonalDeviceFixture(cloud.client()).use { device ->
            device.signIn(); val account = PersonalDeviceFixture.ACCOUNT; val q = device.database.torveQueries
            q.insertProfile(account, "kids", "Kids", 1, 0, "1234", "PG", 2)
            q.setPreference(account, "theme_mode", "DARK")
            val service = sync(device)
            try {
                val backup = service.exportLibraryBackup(account)
                q.deleteProfile(account, "kids")
                assertFailsWith<IllegalStateException> { service.restoreLibraryBackup(backup, account) }
                assertTrue(cloud.patches.isEmpty())
                assertNull(q.getProfile(account, "kids").executeAsOneOrNull())
                cloud.pins["HOUSEHOLD_PIN:kids"] = "4567"
                service.restoreLibraryBackup(backup, account)
                assertEquals("4567", q.getProfile(account, "kids").executeAsOne().pin)
            } finally { service.clearAndJoin() }
        }
    }

    @Test fun accountSwitchDuringTokenAcquisitionStopsRestoreBeforePatch() = runTest {
        val cloud = Cloud()
        PersonalDeviceFixture(cloud.client()).use { device ->
            device.signIn(); val account = PersonalDeviceFixture.ACCOUNT
            device.database.torveQueries.setPreference(account, "theme_mode", "DARK")
            val service = sync(device)
            try {
                val backup = service.exportLibraryBackup(account)
                val started = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
                device.secure.beforeWrite = { key ->
                    if (key == "auth_access_token") { device.secure.beforeWrite = null; started.complete(Unit); release.await() }
                }
                val signIn = async { device.auth.login("other@example.test", "test-password") }
                started.await()
                val restore = async(start = CoroutineStart.UNDISPATCHED) { runCatching { service.restoreLibraryBackup(backup, account) } }
                // Wait until restore is queued behind the in-progress sign-in's auth mutex.
                while (!restore.isActive) kotlinx.coroutines.yield()
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { kotlinx.coroutines.delay(100) }
                release.complete(Unit)
                assertTrue(signIn.await().success)
                assertNull(device.auth.getValidAccessTokenForUser(account))
                assertEquals("other-account-token", device.auth.getValidAccessTokenForUser("other-account"))
                // The token read must observe the new identity before it can be used.
                assertTrue(restore.await().isFailure)
                assertTrue(cloud.patches.isEmpty())
            } finally { device.secure.beforeWrite = null; service.clearAndJoin() }
        }
    }

    @Test fun backupRestoresProfilesAndLibraryWithoutSourcesSecretsOrPinChanges() = runTest {
        val cloud = Cloud()
        PersonalDeviceFixture(cloud.client()).use { device ->
            device.signIn()
            val account = PersonalDeviceFixture.ACCOUNT
            device.database.torveQueries.insertProfile(account, "kids", "Kids", 1, 0, "1234", "PG", 2)
            episode(device, account, 1)
            episode(device, profileDataUserId(account, "kids"), 2)
            device.database.torveQueries.setPreference(account, "theme_mode", "DARK")
            device.database.torveQueries.setPreference(account, "panda_indexer_subkeys", "https://private.test/SECRET_CANARY")
            val service = sync(device)
            val backup = service.exportLibraryBackup(account)
            assertFalse("1234" in backup); assertFalse("SECRET_CANARY" in backup)
            device.database.torveQueries.clearAllHistory(account)
            episode(device, account, 3)
            service.restoreLibraryBackup(backup, account)
            assertEquals(listOf(1L), device.database.torveQueries.getAllHistory(account).executeAsList().map { it.episode_number })
            assertEquals("1234", device.database.torveQueries.getProfile(account, "kids").executeAsOne().pin)
            assertEquals(1, device.database.torveQueries.getAllHistory(profileDataUserId(account, "kids")).executeAsList().size)
            assertEquals("DARK", cloud.settings["theme_mode"])
            service.refresh(true)
            assertEquals(listOf(1L), device.database.torveQueries.getAllHistory(account).executeAsList().map { it.episode_number })
            assertFailsWith<IllegalStateException> { service.restoreLibraryBackup(backup, "another-account") }
            assertFailsWith<IllegalArgumentException> { service.restoreLibraryBackup(backup.replace("\"name\":\"Default\"", "\"name\":\"Default\",\"token\":\"evil\""), account) }
            service.clearAndJoin()
        }
    }
    @Test fun savedListsAndHomePinsSyncWithOfflineRemovalAndKeepProfilesSeparate() = runTest {
        val cloud = Cloud()
        PersonalDeviceFixture(cloud.client()).use { first -> PersonalDeviceFixture(cloud.client()).use { second ->
            first.signIn(); second.signIn()
            val a = sync(first); val b = sync(second)
            val account = PersonalDeviceFixture.ACCOUNT
            try {
                first.database.torveQueries.setPreference(account, "search_saved_lists_v1", "[{saved:1}]")
                first.database.torveQueries.setPreference(account, "custom_sections", "[{pin:1}]")
                assertTrue(a.refresh(true)); assertTrue(b.refresh(true))
                assertEquals("[{saved:1}]", second.preferences.getString("search_saved_lists_v1"))
                assertEquals("[{pin:1}]", second.preferences.getString("custom_sections"))
                first.database.torveQueries.insertProfile(account, "child", "Child", 0, 0, null, null, 3)
                assertTrue(a.refresh(true)); assertTrue(b.refresh(true))
                second.select("child");assertNull(second.preferences.getString("search_saved_lists_v1"))
                second.select("default")
                cloud.rejectPatch = true
                second.preferences.remove("search_saved_lists_v1")
                assertFalse(b.refresh(true));assertTrue(b.state.value.pendingChanges > 0)
                cloud.rejectPatch = false
                assertTrue(b.refresh(true));assertTrue(a.refresh(true))
                assertNull(first.preferences.getString("search_saved_lists_v1"))
                assertEquals("[{pin:1}]", first.preferences.getString("custom_sections"))
            } finally { a.clearAndJoin();b.clearAndJoin() }
        } }
    }
    private class Cloud {
        val settings = linkedMapOf<String, String>()
        val pins = mutableMapOf<String, String>()
        val patches = mutableListOf<Map<String, String>>()
        var rejectPatch = false
        var beforeFetch: (suspend () -> Unit)? = null
        var fetches = 0
        fun client() = HttpClient(MockEngine { request ->
            fun body() = Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
            val path = request.url.encodedPath
            var status = HttpStatusCode.OK
            val response = if (path == "/auth/login") {
                buildJsonObject {
                    put("user", buildJsonObject { put("id", "other-account"); put("email", "other@example.test"); put("is_verified", true) })
                    put("tokens", buildJsonObject { put("access_token", "other-account-token"); put("refresh_token", "other-refresh-token") })
                }
            } else if (path == "/me/account-settings") {
                if (request.method == HttpMethod.Get) { fetches++; beforeFetch?.invoke() }
                if (request.method == HttpMethod.Patch) {
                    if (rejectPatch) status = HttpStatusCode.ServiceUnavailable
                    else {
                        val patch = body().getValue("settings").jsonObject.mapValues { it.value.jsonPrimitive.content }
                        settings.putAll(patch); patches += patch
                    }
                }
                buildJsonObject { put("settings", buildJsonObject { settings.forEach { (k,v) -> put(k,v) } }) }
            } else {
                val type = path.substringAfter("/me/integrations/").substringBefore("/credentials")
                if (request.method == HttpMethod.Put) pins[type] = body().getValue("credentials").jsonObject.getValue("pin").jsonPrimitive.content
                if (request.method == HttpMethod.Delete) pins.remove(type)
                if (path.endsWith("/credentials")) {
                    if (type !in pins) status = HttpStatusCode.NotFound
                    buildJsonObject { put("credentials", buildJsonObject { pins[type]?.let { put("pin", it) } }) }
                } else buildJsonObject { put("ok", true) }
            }
            respond(response.toString(), status, headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) } }
    }
    private val serviceJobs = mutableMapOf<HouseholdSyncService, Job>()

    private fun sync(device: PersonalDeviceFixture): HouseholdSyncService {
        val job = SupervisorJob()
        return HouseholdSyncService(device.database, device.auth,
            AccountSettingsApi(device.http, { "https://torve.test" }), device.ids, SettingsRefreshNotifier(),
            scope = CoroutineScope(job + Dispatchers.IO), automatic = false)
            .also { serviceJobs[it] = job }
    }

    private suspend fun HouseholdSyncService.clearAndJoin() {
        // Refresh still reads the active profile in its finally block after cancellation.
        // Let it finish before PersonalDeviceFixture closes SQLite.
        val job = serviceJobs.remove(this) ?: return
        clear()
        withContext(NonCancellable) { job.join() }
    }

    private fun episode(device: PersonalDeviceFixture, person: String, ep: Int) {
        device.database.torveQueries.insertHistory(person, "gentlemen-s2e$ep", "236235", "series", "Episode $ep", null, null,
            1_791_324_000_000L + ep, 2_000, 2, ep.toLong(), "The Gentlemen")
    }

    @Test fun anInFlightProfileSyncCannotPublishSuccessToTheNextProfilesStatus() = runTest {
        val cloud = Cloud()
        PersonalDeviceFixture(cloud.client()).use { device ->
            device.signIn()
            device.database.torveQueries.insertProfile(PersonalDeviceFixture.ACCOUNT, "kids", "Kids", 1, 0, null, "PG", 2)
            val service = sync(device)
            try {
                assertTrue(service.refresh(true))
                assertNotNull(service.state.value.lastSyncedAt)
                cloud.beforeFetch = { device.select("kids") }
                assertTrue(service.refresh(true))
                assertEquals(device.ids.currentDataUserId(), service.state.value.personalDataUserId)
                assertNull(service.state.value.lastSyncedAt)
                assertFalse(service.state.value.syncing)
                cloud.beforeFetch = null
                assertTrue(service.refresh(true))
                assertNotNull(service.state.value.lastSyncedAt)
            } finally { service.clearAndJoin() }
        }
    }

    @Test fun fixtureWaitsForCancelledRefreshToFinishBeforeDatabaseClose() = runTest {
        val cloud = Cloud()
        val started = CompletableDeferred<Unit>()
        cloud.beforeFetch = { started.complete(Unit); awaitCancellation() }
        PersonalDeviceFixture(cloud.client()).use { device ->
            device.signIn()
            val service = sync(device)
            try {
                service.requestRefresh(true)
                started.await()
                assertTrue(service.state.value.syncing)
            } finally { service.clearAndJoin() }
            assertFalse(service.state.value.syncing)
            assertEquals(device.ids.currentDataUserId(), service.state.value.personalDataUserId)
        }
    }

    @Test fun repeatedRefreshRequestsDoNotQueueAnotherTransferWhileOneIsPending() = runTest {
        val cloud = Cloud()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        cloud.beforeFetch = { started.complete(Unit); release.await() }
        PersonalDeviceFixture(cloud.client()).use { device ->
            device.signIn()
            val service = sync(device)
            try {
                service.requestRefresh(true)
                started.await()
                repeat(3) { service.requestRefresh(true) }
                assertEquals(1, cloud.fetches)
                release.complete(Unit)
                service.state.first { !it.syncing && it.lastSyncedAt != null }
                assertEquals(1, cloud.fetches)
            } finally { release.complete(Unit); service.clearAndJoin() }
        }
    }

    @Test fun episodeCompletionAndUnwatchTombstonesReachAnotherIndependentDevice() = runTest {
        val cloud = Cloud()
        PersonalDeviceFixture(cloud.client()).use { first -> PersonalDeviceFixture(cloud.client()).use { second ->
            first.signIn(); second.signIn(); val a = sync(first); val b = sync(second)
            try {
                episode(first, PersonalDeviceFixture.ACCOUNT, 1); episode(first, PersonalDeviceFixture.ACCOUNT, 2)
                first.database.torveQueries.upsertProgress(PersonalDeviceFixture.ACCOUNT, "236235", "series", "The Gentlemen", null, null, 2_000, 2_000, 2, 2, "The Gentlemen", 1_791_324_000_002)
                assertTrue(a.refresh(true)); assertTrue(b.refresh(true))
                assertEquals(listOf(2L, 1L), second.database.torveQueries.getAllHistory(PersonalDeviceFixture.ACCOUNT).executeAsList().map { it.episode_number })
                assertEquals(2L, second.database.torveQueries.getAllProgress(PersonalDeviceFixture.ACCOUNT).executeAsList().single().episode_number)
                first.database.torveQueries.deleteHistory(PersonalDeviceFixture.ACCOUNT, "gentlemen-s2e2")
                first.database.torveQueries.deleteProgressByMediaId(PersonalDeviceFixture.ACCOUNT, "236235")
                assertTrue(a.refresh(true)); assertTrue(b.refresh(true)); assertTrue(a.refresh(true))
                assertEquals(listOf(1L), second.database.torveQueries.getAllHistory(PersonalDeviceFixture.ACCOUNT).executeAsList().map { it.episode_number })
                assertTrue(second.database.torveQueries.getAllProgress(PersonalDeviceFixture.ACCOUNT).executeAsList().isEmpty())
                assertTrue(cloud.settings.values.any { it.contains("\"deleted\":true") })
            } finally { a.clearAndJoin(); b.clearAndJoin() }
        } }
    }

    @Test fun profileDefinitionsSyncButTheActiveSelectionAndWatchStateStaySeparate() = runTest {
        val cloud = Cloud()
        PersonalDeviceFixture(cloud.client()).use { first -> PersonalDeviceFixture(cloud.client()).use { second ->
            first.signIn(); second.signIn(); val a = sync(first); val b = sync(second)
            try {
                first.database.torveQueries.insertProfile(PersonalDeviceFixture.ACCOUNT, "kids", "Kids", 2, 0, null, "PG", 2)
                assertTrue(a.refresh(true)); assertTrue(b.refresh(true)); first.select("kids")
                episode(first, profileDataUserId(PersonalDeviceFixture.ACCOUNT, "kids"), 3)
                assertTrue(a.refresh(true)); assertTrue(b.refresh(true))
                assertEquals("default", second.ids.currentProfileId())
                assertTrue(second.database.torveQueries.getAllHistory(PersonalDeviceFixture.ACCOUNT).executeAsList().isEmpty())
                second.select("kids")
                assertEquals(3L, second.database.torveQueries.getAllHistory(second.ids.currentDataUserId()).executeAsList().single().episode_number)
                assertEquals("PG", second.database.torveQueries.getProfile(PersonalDeviceFixture.ACCOUNT, "kids").executeAsOne().max_content_rating)
            } finally { a.clearAndJoin(); b.clearAndJoin() }
        } }
    }

    @Test fun failedUploadsSurviveAServiceRestartAndAreRetriedWithoutLosingTheChange() = runTest {
        val cloud = Cloud()
        PersonalDeviceFixture(cloud.client()).use { device ->
            device.signIn(); episode(device, PersonalDeviceFixture.ACCOUNT, 3)
            cloud.rejectPatch = true
            val before = sync(device)
            assertFalse(before.refresh(true)); before.clearAndJoin()
            assertTrue(HouseholdLedgerStore(device.database).read(PersonalDeviceFixture.ACCOUNT)!!.contains("gentlemen-s2e3"))
            cloud.rejectPatch = false
            val after = sync(device)
            try { assertTrue(after.refresh(true)); assertTrue(cloud.settings.keys.any { it.endsWith("gentlemen-s2e3") }) }
            finally { after.clearAndJoin() }
        }
    }

    @Test fun pinChangesUseTheEncryptedVaultAndNeverEnterAccountSettings() = runTest {
        val cloud = Cloud()
        PersonalDeviceFixture(cloud.client()).use { device ->
            device.signIn(); val service = sync(device)
            try {
                assertTrue(service.refresh(true))
                device.database.torveQueries.updateProfilePin("4321", PersonalDeviceFixture.ACCOUNT, "default")
                service.queuePinUpdate("default"); assertTrue(service.refresh(true))
                assertEquals("4321", cloud.pins["HOUSEHOLD_PIN:default"])
                assertTrue(cloud.settings.values.none { it.contains("4321") })
                val profile = Json.decodeFromString<HouseholdRecord>(cloud.settings.getValue("household_v1:default:profile:default"))
                assertTrue(profile.data.getValue("protected").jsonPrimitive.boolean)
                val originalRevision = profile.changedAt
                device.database.torveQueries.updateProfilePin("5678", PersonalDeviceFixture.ACCOUNT, "default")
                service.queuePinUpdate("default"); assertTrue(service.refresh(true))
                assertEquals("5678", cloud.pins["HOUSEHOLD_PIN:default"])
                assertTrue(Json.decodeFromString<HouseholdRecord>(cloud.settings.getValue(profile.key)).changedAt > originalRevision)
            } finally { service.clearAndJoin() }
        }
    }
}
