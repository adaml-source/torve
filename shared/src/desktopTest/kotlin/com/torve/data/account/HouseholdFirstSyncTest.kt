package com.torve.data.account

import app.cash.sqldelight.Query
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class HouseholdFirstSyncTest {
    @Test fun aLargeHistoryArrivesInGroupsInsteadOfOneWritePerEntry() = runBlocking {
        val entries = 450
        val endpoint = SyncEndpoint()
        try {
            SyncFixture(endpoint).use { old ->
                old.signIn()
                old.db.transaction {
                    repeat(entries) { i ->
                        old.db.torveQueries.insertHistory("alice", "h$i", "film$i", "movie", "Fixture $i", null, null,
                            1_000L + i, 60_000L, null, null, null)
                    }
                }
                assertTrue(old.household.refresh(force = true))
            }
            SyncFixture(endpoint).use { fresh ->
                fresh.signIn()
                var saves = 0
                val history = fresh.db.torveQueries.getAllHistory("alice")
                history.addListener(Query.Listener { saves++ })
                val writes = endpoint.writes

                assertTrue(fresh.household.refresh(force = true))
                assertEquals(entries, history.executeAsList().size)
                assertEquals("Fixture 449", history.executeAsList().single { it.id == "h449" }.title)
                assertTrue(saves in 1..5, "History was saved in $saves separate steps")
                assertEquals(writes, endpoint.writes, "Received entries must not be sent back")

                assertTrue(fresh.household.refresh(force = true))
                assertEquals(writes, endpoint.writes)
            }
        } finally { endpoint.client.close() }
    }
}
