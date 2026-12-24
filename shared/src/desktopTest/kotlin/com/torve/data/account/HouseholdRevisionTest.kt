package com.torve.data.account

import com.torve.data.profile.HouseholdRecord
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import kotlin.test.*

class HouseholdRevisionTest {
    @Test fun profileSwitchDuringFetchProtectsBothProfilesWithoutPublishingOtherInactiveItems() = runBlocking {
        val endpoint = SyncEndpoint()
        val child = com.torve.data.auth.profileDataUserId("alice", "child")
        try {
            SyncFixture(endpoint).use { first ->
                first.signIn()
                first.profile = "child"
                first.db.torveQueries.upsertProgress(child, "fixture", "movie", "Child", null, null,
                    50000, 180000, null, null, null, 200)
                assertTrue(first.household.refresh(force = true))
            }
            SyncFixture(endpoint).use { second ->
                second.signIn()
                val q = second.db.torveQueries
                q.upsertProgress(child, "other", "movie", "Other", null, null,
                    7000, 180000, null, null, null, 100)
                endpoint.beforeReply = {
                    endpoint.beforeReply = {}
                    q.upsertProgress("alice", "fixture", "movie", "Adult", null, null,
                        8000, 180000, null, null, null, 300)
                    second.profile = "child"
                    q.upsertProgress(child, "fixture", "movie", "Child", null, null,
                        5000, 180000, null, null, null, 300)
                }
                assertTrue(second.household.refresh(force = true))
                assertNull(second.household.state.value.lastSyncedAt)
                assertEquals(5000L, q.getProgress(child, "fixture").executeAsOne().position_ms)
                assertFalse("household_v1:child:progress:other" in endpoint.values)
            }
            SyncFixture(endpoint).use { reader ->
                reader.signIn()
                assertTrue(reader.household.refresh(force = true))
                val q = reader.db.torveQueries
                assertEquals(8000L, q.getProgress("alice", "fixture").executeAsOne().position_ms)
                assertEquals(5000L, q.getProgress(child, "fixture").executeAsOne().position_ms)
            }
        } finally { endpoint.client.close() }
    }

    private fun editDuringFetch(position: Long?, offline: Boolean = false, revision: Long = 300) = runBlocking {
        val endpoint = SyncEndpoint()
        val path = java.nio.file.Files.createTempFile("household-fetch", ".db")
        val key = "household_v1:default:progress:fixture"
        val expected = if (revision < 200) 50000L else position
        try {
            SyncFixture(endpoint).use { first ->
                first.signIn()
                fun advance(ms: Long, at: Long) = first.db.torveQueries.upsertProgress(
                    "alice", "fixture", "movie", "Fixture", null, null, ms, 180000, null, null, null, at)
                advance(10000, 100)
                assertTrue(first.household.refresh(force = true))
                SyncFixture(endpoint, path).use { second ->
                    second.signIn()
                    val q = second.db.torveQueries
                    assertTrue(second.household.refresh(force = true))
                    advance(50000, 200)
                    assertTrue(first.household.refresh(force = true))
                    q.backfillProgressArtwork("poster", null, "alice", "fixture")
                    // The GET response has already been assembled when the player writes.
                    endpoint.beforeReply = {
                        endpoint.beforeReply = {}
                        if (position == null) q.deleteProgressByMediaId("alice", "fixture")
                        else q.upsertProgress("alice", "fixture", "movie", "Fixture", "poster", null,
                            position, 180000, null, null, null, revision)
                        endpoint.offline = offline
                    }
                    assertEquals(!offline, second.household.refresh(force = true))
                    assertEquals(expected, q.getProgress("alice", "fixture").executeAsOneOrNull()?.position_ms)
                    if (offline) {
                        val ledger = com.torve.data.profile.HouseholdLedgerStore(second.db).read("alice")!!
                        val pending = Json.parseToJsonElement(ledger).jsonObject.getValue("pending").jsonArray
                        assertTrue(JsonPrimitive(key) in pending)
                    }
                }
            }
            endpoint.offline = false
            SyncFixture(endpoint, path, create = false).use { restarted ->
                restarted.signIn()
                assertTrue(restarted.household.refresh(force = true))
                assertEquals(expected, restarted.db.torveQueries.getProgress("alice", "fixture").executeAsOneOrNull()?.position_ms)
                assertEquals(0, restarted.household.state.value.pendingChanges)
            }
            val saved = Json.decodeFromString<HouseholdRecord>(endpoint.values.getValue(key)!!)
            assertEquals(expected == null, saved.deleted)
            if (expected == null) assertTrue(saved.changedAt > 200)
            else assertEquals(maxOf(200L, revision), saved.changedAt)
            SyncFixture(endpoint).use { reader ->
                reader.signIn()
                assertTrue(reader.household.refresh(force = true))
                assertEquals(expected, reader.db.torveQueries.getProgress("alice", "fixture").executeAsOneOrNull()?.position_ms)
            }
        } finally {
            endpoint.client.close()
            java.nio.file.Files.deleteIfExists(path)
        }
    }

    @Test fun advanceDuringFetchSurvivesRestart() = editDuringFetch(75000)
    @Test fun rewindDuringFetchSurvivesRestart() = editDuringFetch(5000)
    @Test fun deletionDuringFetchSurvivesRestart() = editDuringFetch(null)
    @Test fun rewindDuringFetchSurvivesUploadFailure() = editDuringFetch(5000, offline = true)
    @Test fun deletionDuringFetchSurvivesUploadFailure() = editDuringFetch(null, offline = true)
    @Test fun newerServerRevisionStillBeatsOlderPlayback() = editDuringFetch(75000, revision = 150)

    @Test fun childProfileEditsRewindsAndDeletionsRoundTripWithoutChangingAdultProgress() = runBlocking {
        val endpoint = SyncEndpoint()
        try {
            SyncFixture(endpoint).use { first ->
                SyncFixture(endpoint).use { second ->
                    first.signIn()
                    second.signIn()
                    val a = first.db.torveQueries
                    val b = second.db.torveQueries
                    val child = com.torve.data.auth.profileDataUserId("alice", "child")
                    a.insertProfile("alice", "child", "Child", 1, 0, null, "PG", 1)
                    a.upsertProgress("alice", "item", "movie", "Adult", null, null, 8000, 90000, null, null, null, 100)
                    suspend fun transfer(from: SyncFixture, to: SyncFixture) {
                        assertTrue(from.household.refresh(force = true))
                        assertTrue(to.household.refresh(force = true))
                    }
                    transfer(first, second)
                    assertEquals("PG", b.getProfile("alice", "child").executeAsOne().max_content_rating)
                    assertEquals("default", second.profile)
                    b.updateProfileRating("G", "alice", "child")
                    second.profile = "child"
                    b.upsertProgress(child, "item", "movie", "Child", null, null, 20000, 90000, null, null, null, 200)
                    transfer(second, first)
                    assertEquals("G", a.getProfile("alice", "child").executeAsOne().max_content_rating)
                    assertEquals(20000L, a.getProgress(child, "item").executeAsOne().position_ms)
                    first.profile = "child"
                    a.upsertProgress(child, "item", "movie", "Child", null, null, 4000, 90000, null, null, null, 300)
                    transfer(first, second)
                    assertEquals(4000L, b.getProgress(child, "item").executeAsOne().position_ms)
                    b.deleteProgressByMediaId(child, "item")
                    transfer(second, first)
                    assertNull(a.getProgress(child, "item").executeAsOneOrNull())
                    assertEquals(8000L, a.getProgress("alice", "item").executeAsOne().position_ms)
                    assertEquals(8000L, b.getProgress("alice", "item").executeAsOne().position_ms)
                }
            }
        } finally { endpoint.client.close() }
    }

    private fun exercise(editedPosition: Long?, artworkFirst: Boolean) = runBlocking {
        val endpoint = SyncEndpoint()
        try {
            SyncFixture(endpoint).use { stale ->
                stale.signIn()
                val queries = stale.db.torveQueries
                queries.upsertProgress("alice", "fixture", "movie", "Fixture", null, null,
                    10000, 180000, null, null, null, 100)
                assertTrue(stale.household.refresh(force = true))
                val key = "household_v1:default:progress:fixture"
                val original = Json.decodeFromString<HouseholdRecord>(endpoint.values.getValue(key)!!)
                assertEquals(100L, original.changedAt)
                val edit = original.copy(changedAt = 200, deleted = editedPosition == null,
                    data = if (editedPosition == null) JsonObject(emptyMap()) else JsonObject(
                        original.data + mapOf("updatedAt" to JsonPrimitive(200), "position" to JsonPrimitive(editedPosition))))
                // Writer A's edit is at 200. Writer B only fetches art, with a much later clock.
                suspend fun artwork() {
                    queries.backfillProgressArtwork("poster", "backdrop", "alice", "fixture")
                    assertEquals(100L, queries.getProgress("alice", "fixture").executeAsOne().updated_at)
                    assertTrue(stale.household.refresh(force = true))
                }
                if (artworkFirst) artwork()
                val server = Json.decodeFromString<HouseholdRecord>(endpoint.values.getValue(key)!!)
                if (server.changedAt <= edit.changedAt) endpoint.values += key to Json.encodeToString(edit)
                if (!artworkFirst) artwork()
                assertTrue(stale.household.refresh(force = true))
                if (editedPosition != null) {
                    assertEquals("poster", queries.getProgress("alice", "fixture").executeAsOne().poster_url)
                }
                SyncFixture(endpoint).use { reader ->
                    reader.signIn()
                    assertTrue(reader.household.refresh(force = true))
                    val row = reader.db.torveQueries.getProgress("alice", "fixture").executeAsOneOrNull()
                    assertEquals(editedPosition, row?.position_ms)
                    if (row != null) assertEquals(200L, row.updated_at)
                    assertTrue(reader.household.refresh(force = true))
                    assertEquals(0, reader.household.state.value.pendingChanges)
                }
                assertEquals(200L, Json.decodeFromString<HouseholdRecord>(endpoint.values.getValue(key)!!).changedAt)
            }
        } finally { endpoint.client.close() }
    }

    @Test fun advanceThenArtwork() = exercise(50000, false)
    @Test fun rewindThenArtwork() = exercise(5000, false)
    @Test fun removalThenArtwork() = exercise(null, false)
    @Test fun artworkThenAdvance() = exercise(50000, true)
    @Test fun artworkThenRewind() = exercise(5000, true)
    @Test fun artworkThenRemoval() = exercise(null, true)
    @Test fun unchangedPlayback() = exercise(10000, false)

    @Test fun twoIndependentWritersAndCleanReader() = runBlocking {
        val endpoint = SyncEndpoint()
        try {
            SyncFixture(endpoint).use { first ->
                first.signIn()
                val a = first.db.torveQueries
                a.upsertProgress("alice", "fixture", "movie", "Fixture", null, null,
                    10000, 180000, null, null, null, 100)
                assertTrue(first.household.refresh(force = true))
                SyncFixture(endpoint).use { second ->
                    second.signIn()
                    val b = second.db.torveQueries
                    assertTrue(second.household.refresh(force = true))
                    a.upsertProgress("alice", "fixture", "movie", "Fixture", null, null,
                        5000, 180000, null, null, null, 200)
                    assertTrue(first.household.refresh(force = true))
                    b.backfillProgressArtwork("poster", null, "alice", "fixture")
                    assertTrue(second.household.refresh(force = true))
                    assertEquals(5000L, b.getProgress("alice", "fixture").executeAsOne().position_ms)
                    SyncFixture(endpoint).use { third ->
                        third.signIn()
                        assertTrue(third.household.refresh(force = true))
                        assertEquals(5000L, third.db.torveQueries.getProgress("alice", "fixture").executeAsOne().position_ms)
                        a.deleteProgressByMediaId("alice", "fixture")
                        assertTrue(first.household.refresh(force = true))
                        b.backfillProgressArtwork("poster", "backdrop", "alice", "fixture")
                        assertTrue(second.household.refresh(force = true))
                        assertTrue(third.household.refresh(force = true))
                        assertNull(third.db.torveQueries.getProgress("alice", "fixture").executeAsOneOrNull())
                    }
                }
            }
        } finally { endpoint.client.close() }
    }

    @Test fun backfillRetainsRevisionAndLocalArtworkAcrossRestart() = runBlocking {
        val endpoint = SyncEndpoint()
        val path = java.nio.file.Files.createTempFile("household", ".db")
        try {
            SyncFixture(endpoint, path).use { writer ->
                writer.signIn()
                val queries = writer.db.torveQueries
                queries.upsertProgress("alice", "fixture", "movie", "Fixture", null, null,
                    10000, 180000, null, null, null, 100)
                assertTrue(writer.household.refresh(force = true))
                queries.backfillProgressArtwork("poster", "backdrop", "alice", "fixture")
                assertTrue(writer.household.refresh(force = true))
            }
            SyncFixture(endpoint, path, create = false).use { restarted ->
                restarted.signIn()
                assertTrue(restarted.household.refresh(force = true))
                val queries = restarted.db.torveQueries
                assertEquals("poster", queries.getProgress("alice", "fixture").executeAsOne().poster_url)
                assertEquals(1, endpoint.writes)
                queries.upsertProgress("alice", "fixture", "movie", "Fixture", "poster", null,
                    5000, 180000, null, null, null, 200)
                assertTrue(restarted.household.refresh(force = true))
                assertEquals(2, endpoint.writes)
                val key = "household_v1:default:progress:fixture"
                assertEquals(200L, Json.decodeFromString<HouseholdRecord>(endpoint.values.getValue(key)!!).changedAt)
            }
        } finally {
            endpoint.client.close()
            java.nio.file.Files.deleteIfExists(path)
        }
    }
}
