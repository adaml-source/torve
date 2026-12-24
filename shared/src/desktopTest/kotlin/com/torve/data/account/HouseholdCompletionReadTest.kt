package com.torve.data.account

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import kotlin.test.*

class HouseholdCompletionReadTest {
    private val key = "household_v1:default:progress:film"

    private fun read(body: suspend (SyncEndpoint, SyncFixture) -> Unit) = runBlocking {
        val server = SyncEndpoint()
        try {
            SyncFixture(server).use { client ->
                client.signIn()
                body(server, client)
            }
        } finally { server.client.close() }
    }

    private fun record(at: Long, flag: JsonElement, position: Long = 91000) = buildJsonObject {
        put("id", "film")
        put("profile", "default")
        put("kind", "progress")
        put("changedAt", at)
        put("verifiedWatched", flag)
        put("data", buildJsonObject {
            put("mediaType", "movie")
            put("title", "Film")
            put("duration", 180000)
            put("position", position)
            put("updatedAt", at)
        })
    }

    @Test fun storedMalformedVerdictKeepsHigherRevisionAndDoesNotTriggerAnUpload() = read { server, client ->
        val q = client.db.torveQueries
        q.upsertProgress("alice", "film", "movie", "Film", null, null, 45000, 180000, null, null, null, 300)
        server.values = mapOf(key to record(500, JsonArray(emptyList()), 101000).toString())
        repeat(2) { assertTrue(client.household.refresh(force = true)) }
        val row = q.getInProgress("alice", 10).executeAsList().single()
        assertEquals(101000L, row.position_ms)
        assertEquals(500L, row.updated_at)
        assertNull(row.verified_completed)
        assertEquals(0, server.writes)
    }

    @Test fun invalidOptionalVerdictCannotHideANewerDeletion() = read { server, client ->
        val q = client.db.torveQueries
        server.values = mapOf(key to record(300, JsonPrimitive(false), 75000).toString())
        assertTrue(client.household.refresh(force = true))
        assertEquals(75000L, q.getInProgress("alice", 10).executeAsList().single().position_ms)
        val deletion = JsonObject(record(500, JsonArray(emptyList())) - "data" + ("deleted" to JsonPrimitive(true)))
        server.values = mapOf(key to deletion.toString())
        repeat(2) { assertTrue(client.household.refresh(force = true)) }
        assertNull(q.getProgress("alice", "film").executeAsOneOrNull())
        assertNull(q.getPlaybackCoverage("alice", "film", "movie", -1, -1).executeAsOneOrNull())
        assertEquals(0, server.writes)
    }

    @Test fun quotedBooleanCannotMarkARecordWatched() = read { server, client ->
        server.values = mapOf(key to record(500, JsonPrimitive("true")).toString())
        assertTrue(client.household.refresh(force = true))
        val row = client.db.torveQueries.getInProgress("alice", 10).executeAsList().single()
        assertNull(row.verified_completed)
    }

    @Test fun onlyJsonBooleansSupplyAVerdict() = read { server, client ->
        val cases = listOf(
            JsonPrimitive(1) to null, JsonPrimitive("true") to null, JsonPrimitive("false") to null,
            JsonPrimitive("invalid") to null, JsonObject(emptyMap()) to null, JsonArray(emptyList()) to null,
            JsonNull to null, JsonPrimitive(true) to 1L, JsonPrimitive(false) to 0L,
        )
        for ((i, pair) in cases.withIndex()) {
            val (flag, expected) = pair
            server.values = mapOf(key to record(500L + i, flag).toString())
            assertTrue(client.household.refresh(force = true))
            val row = client.db.torveQueries.getAllProgressWithCoverage("alice").executeAsList().single()
            assertEquals(91000L, row.position_ms)
            assertEquals(500L + i, row.updated_at)
            assertEquals(expected, row.verified_completed, flag.toString())
        }
        assertEquals(0, server.writes)
    }

    @Test fun malformedEssentialFieldsAndWrongOwnerAreStillRejected() = read { server, client ->
        val stored = record(500, JsonArray(emptyList()))
        val faulty = listOf(
            "changedAt" to JsonPrimitive("bad"), "profile" to JsonPrimitive("child"),
            "id" to JsonPrimitive("other"), "kind" to JsonPrimitive("history"),
            "data" to JsonArray(emptyList()), "deleted" to JsonPrimitive(1),
        )
        for (replacement in faulty) {
            server.values = mapOf(key to JsonObject(stored + replacement).toString())
            assertTrue(client.household.refresh(force = true))
            assertTrue(client.db.torveQueries.getAllProgress("alice").executeAsList().isEmpty())
            assertEquals(0, server.writes)
        }
    }

    @Test fun malformedVerdictsRemainInvalidInStrictBackups() = read { _, client ->
        client.db.torveQueries.insertProfile("alice", "default", "Default", 0, 1, null, null, 1)
        val valid = Json.parseToJsonElement(client.household.exportLibraryBackup("alice")).jsonObject
        val records = JsonArray(valid.getValue("records").jsonArray + record(500, JsonArray(emptyList())))
        val bad = JsonObject(valid + ("records" to records)).toString()
        assertFailsWith<IllegalArgumentException> { client.household.restoreLibraryBackup(bad, "alice") }
        assertNull(client.db.torveQueries.getProgress("alice", "film").executeAsOneOrNull())
    }
}
