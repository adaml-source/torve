package com.torve.data.account

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.torve.data.progress.applyRemoteBookmark
import com.torve.db.TorveDatabase
import com.torve.domain.integrations.RemoteWatchState
import com.torve.domain.integrations.WatchStateTarget
import com.torve.domain.model.MediaType
import com.torve.domain.model.WatchProgress
import kotlin.test.*

class RemoteBookmarkTest {
    private val local = WatchProgress("fixture", MediaType.SERIES, "Fixture", positionMs = 50000,
        durationMs = 180000, seasonNumber = 1, episodeNumber = 2, updatedAt = 100)
    private val report = RemoteWatchState(WatchStateTarget.from("alice", local)!!, 10000, 200)
    private fun exercise(block: TorveDatabase.() -> Unit) {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            TorveDatabase.Schema.create(driver)
            val db = TorveDatabase(driver)
            db.torveQueries.upsertProgress("alice", "fixture", "series", "Fixture", "poster", null,
                50000, 180000, 1, 2, null, 100)
            db.block()
        } finally { driver.close() }
    }

    @Test fun matchingNewerRewindKeepsItsOwnRevision() = exercise {
        assertTrue(applyRemoteBookmark("alice", local, report))
        val row = torveQueries.getProgress("alice", "fixture").executeAsOne()
        assertEquals(10000L, row.position_ms)
        assertEquals(200L, row.updated_at)
        assertEquals("poster", row.poster_url)
        assertFalse(applyRemoteBookmark("alice", local, report))
    }

    @Test fun neverResurrectOrTransfer() = exercise {
        assertFalse(applyRemoteBookmark("alice::profile:child", local, report))
        assertFalse(applyRemoteBookmark("bob", local, report))
        assertFalse(applyRemoteBookmark(null, local, report))
        torveQueries.deleteProgressByMediaId("alice", "fixture")
        assertFalse(applyRemoteBookmark("alice", local, report))
        assertNull(torveQueries.getProgress("alice", "fixture").executeAsOneOrNull())
    }

    @Test fun newerLocalEditOrAnotherEpisodeWinsDuringRequest() = exercise {
        for ((episode, revision) in listOf(3L to 100L, 2L to 250L)) {
            torveQueries.upsertProgress("alice", "fixture", "series", "Fixture", "poster", null,
                50000, 180000, 1, episode, null, revision)
            assertFalse(applyRemoteBookmark("alice", local, report))
            assertEquals(50000L, torveQueries.getProgress("alice", "fixture").executeAsOne().position_ms)
        }
    }
}
