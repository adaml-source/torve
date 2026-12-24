package com.torve.data.account

import com.torve.data.auth.profileDataUserId
import com.torve.domain.player.PlaybackViewingCoverage
import com.torve.domain.player.ViewedRange
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import kotlin.test.*

class HouseholdCompletionTest {
    private val key = "household_v1:default:progress:film"

    private fun devices(body: suspend (SyncEndpoint, SyncFixture, SyncFixture) -> Unit) = runBlocking {
        val endpoint = SyncEndpoint()
        try {
            SyncFixture(endpoint).use { a ->
                SyncFixture(endpoint).use { b ->
                    a.signIn()
                    b.signIn()
                    body(endpoint, a, b)
                }
            }
        } finally { endpoint.client.close() }
    }

    private suspend fun SyncFixture.sync() = assertTrue(household.refresh(force = true))

    // Seed independent SQLite libraries. Completion comes from measured intervals, never the bookmark.
    private fun SyncFixture.play(position: Long, at: Long, viewed: Long? = position,
                                 episode: Long? = null, duration: Long = 180000) {
        val owner = profileDataUserId("alice", profile)
        val type = if (episode == null) "movie" else "series"
        val season = episode?.let { 1L }
        val q = db.torveQueries
        if (viewed != null) {
            val evidence = PlaybackViewingCoverage(duration, duration, listOf(ViewedRange(0, viewed)))
            q.upsertPlaybackCoverage(owner, "film", type, season ?: -1, episode ?: -1, duration, duration,
                Json.encodeToString(evidence.ranges), if (evidence.complete) 1 else 0)
        }
        q.upsertProgress(owner, "film", type, "Fixture", null, null, position, duration, season, episode, null, at)
    }

    private fun SyncFixture.coverage(episode: Long? = null, owner: String = "alice") =
        db.torveQueries.getPlaybackCoverage(owner, "film", if (episode == null) "movie" else "series",
            if (episode == null) -1 else 1, episode ?: -1).executeAsOneOrNull()

    private fun SyncFixture.offer() = db.torveQueries.getInProgress("alice", 10).executeAsList().singleOrNull()?.position_ms
    private fun SyncEndpoint.remote() = Json.parseToJsonElement(values.getValue(key)!!).jsonObject

    @Test fun nearEndSeekStaysResumableWithoutCopyingViewedRangesOrPublishingArtwork() = devices { server, a, b ->
        a.play(161000, 100, viewed = 3000)
        assertEquals(161000L, a.offer())
        a.sync()
        b.sync()
        assertEquals(161000L, b.offer())
        assertEquals("[]", b.coverage()?.ranges_json)
        assertEquals(JsonPrimitive(false), server.remote()["verifiedWatched"])
        assertFalse("verifiedWatched" in server.remote().getValue("data").jsonObject)
        b.db.torveQueries.backfillProgressArtwork("poster", null, "alice", "film")
        b.sync()
        assertEquals(1, server.writes)
        assertEquals(100L, server.remote().getValue("changedAt").jsonPrimitive.long)
    }

    @Test fun remoteDeletionClearsCurrentEpisodeOnlyAndFreshPlaybackWins() = devices { server, a, b ->
        a.play(40000, 50, episode = 1)
        a.play(165000, 100, episode = 2)
        val q = a.db.torveQueries
        val child = profileDataUserId("alice", "child")
        q.upsertPlaybackCoverage(child, "film", "series", 1, 2, 180000, 180000, "[]", 0)
        a.sync()
        b.sync()
        b.db.torveQueries.deletePlaybackCoverage("alice", "film")
        b.db.torveQueries.deleteProgressByMediaId("alice", "film")
        b.sync()
        a.sync()
        assertNull(a.coverage(2))
        assertNotNull(a.coverage(1))
        assertNotNull(a.coverage(2, child))
        assertFalse("verifiedWatched" in server.remote())
        b.play(33000, 300, episode = 2)
        b.sync()
        a.sync()
        assertEquals(33000L, a.offer())
        assertEquals("[]", a.coverage(2)?.ranges_json)
    }

    @Test fun completionOverridesPartialEvenWhenViewerRewindsBeforeExiting() = devices { server, a, b ->
        a.play(31000, 100)
        a.sync()
        b.sync()
        b.play(50000, 200, viewed = 165000)
        b.sync()
        a.sync()
        assertNull(a.offer())
        assertEquals(1L, a.coverage()?.completed)
        SyncFixture(server).use { c ->
            c.signIn()
            c.sync()
            assertNull(c.offer())
            assertEquals("[]", c.coverage()?.ranges_json)
        }
    }

    @Test fun replayAfterCompletionStartsWithNoOldRanges() = devices { _, a, b ->
        a.play(165000, 100)
        a.sync()
        b.sync()
        b.play(41000, 200)
        b.sync()
        a.sync()
        assertEquals(41000L, a.offer())
        assertEquals("[]", a.coverage()?.ranges_json)
    }

    @Test fun ordinaryUpdatePreservesLocalViewingButDifferentDurationCannotInheritIt() = devices { _, a, b ->
        a.play(50000, 100)
        val evidence = assertNotNull(a.coverage())
        a.sync()
        b.sync()
        b.play(75000, 200)
        b.sync()
        a.sync()
        assertEquals(75000L, a.offer())
        assertEquals(evidence, a.coverage())
        b.play(80000, 300, duration = 300000)
        b.sync()
        a.sync()
        assertEquals(300000L, a.coverage()?.duration_ms)
        assertEquals("[]", a.coverage()?.ranges_json)
    }

    @Test fun legacyEntryKeepsThresholdAndUpgradeDoesNotClaimNewPlayback() = devices { server, a, b ->
        a.play(161000, 100, viewed = null)
        a.sync()
        b.sync()
        assertNull(b.offer())
        assertNull(b.coverage())
        assertFalse("verifiedWatched" in server.remote())
        a.play(161000, 100, viewed = 3000)
        a.db.torveQueries.backfillProgressArtwork("poster", null, "alice", "film")
        a.sync()
        assertEquals(1, server.writes)
        assertEquals(161000L, a.offer())
    }

    @Test fun equalPlaybackRevisionAdoptsExplicitServerVerdictWithoutRepublishing() = devices { server, a, b ->
        a.play(161000, 100, viewed = null)
        a.sync()
        b.sync()
        server.values += key to JsonObject(server.remote() + ("verifiedWatched" to JsonPrimitive(false))).toString()
        b.sync()
        b.sync()
        assertEquals(161000L, b.offer())
        assertEquals(1, server.writes)
    }

    @Test fun legacyBackupRestoresWithoutStaleCompletionAndOmitsSyncMetadata() = devices { _, a, _ ->
        a.db.torveQueries.insertProfile("alice", "default", "Default", 0, 1, null, null, 1)
        val empty = a.household.exportLibraryBackup("alice")
        a.play(33000, 100)
        val backup = a.household.exportLibraryBackup("alice")
        assertFalse("verifiedWatched" in backup)
        a.play(165000, 200)
        a.household.restoreLibraryBackup(backup, "alice")
        assertEquals(33000L, a.offer())
        assertNull(a.coverage())
        a.play(165000, 300)
        a.household.restoreLibraryBackup(empty, "alice")
        assertNull(a.coverage())
        assertNull(a.db.torveQueries.getProgress("alice", "film").executeAsOneOrNull())
    }
}
