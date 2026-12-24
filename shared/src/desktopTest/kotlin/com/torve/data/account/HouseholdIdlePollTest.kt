package com.torve.data.account

import app.cash.sqldelight.Query
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class HouseholdIdlePollTest {
    private fun SyncFixture.addHistory(id: String, title: String) = db.torveQueries.insertHistory(
        "alice", id, "film$id", "movie", title, null, null, 1_000L, 60_000L, null, null, null)

    @Test fun anUnchangedAccountIsNotReadAgainButRemoteEditsStillArrive() = runBlocking {
        val endpoint = SyncEndpoint()
        try {
            SyncFixture(endpoint).use { tv ->
                tv.signIn()
                tv.addHistory("a", "First")
                val sync = tv.trackedHousehold()
                assertTrue(sync.refresh(force = true))
                // The first idle poll sees this device's own upload and settles.
                assertTrue(sync.refresh())
                // Without the saved ledger a full pass would write it again.
                tv.db.torveQueries.deleteHouseholdLedgerChunks("alice")
                var writes = 0
                tv.db.torveQueries.getHouseholdLedgerChunks("alice").addListener(Query.Listener { writes++ })
                val sent = endpoint.writes
                repeat(3) { assertTrue(sync.refresh()) }
                assertEquals(0, writes, "An unchanged account must not rebuild the library")
                assertEquals(sent, endpoint.writes)

                SyncFixture(endpoint).use { phone ->
                    phone.signIn()
                    phone.addHistory("b", "From the phone")
                    assertTrue(phone.household.refresh(force = true))
                }
                assertTrue(sync.refresh())
                assertEquals(setOf("First", "From the phone"),
                    tv.db.torveQueries.getAllHistory("alice").executeAsList().map { it.title }.toSet())
                sync.clear()
            }
        } finally { endpoint.client.close() }
    }

    @Test fun aFailedPollIsRepeatedInFull() = runBlocking {
        val endpoint = SyncEndpoint()
        try {
            SyncFixture(endpoint).use { tv ->
                tv.signIn()
                val sync = tv.trackedHousehold()
                assertTrue(sync.refresh(force = true))
                assertTrue(sync.refresh())
                endpoint.beforeReply = { error("connection lost") }
                assertFalse(sync.refresh())
                endpoint.beforeReply = {}
                tv.addHistory("c", "Watched while offline")
                assertTrue(sync.refresh())
                assertTrue(endpoint.values.keys.any { it.endsWith(":history:c") })
                sync.clear()
            }
        } finally { endpoint.client.close() }
    }
}
