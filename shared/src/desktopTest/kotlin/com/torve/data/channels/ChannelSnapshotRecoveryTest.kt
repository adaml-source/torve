package com.torve.data.channels

import java.nio.file.Files
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.test.*

class ChannelSnapshotRecoveryTest {
    @Test fun interveningCommitRechecksTheStagedGeneration() {
        val db = Files.createTempFile("torve-snapshot", ".sqlite")
        try {
            val url = "jdbc:sqlite:$db"
            DriverManager.getConnection(url).use { first ->
                val query = first.createStatement()
                query.execute("PRAGMA journal_mode=WAL")
                query.execute("CREATE TABLE lineup (generation INTEGER)")
                query.execute("INSERT INTO lineup VALUES (2)")
                DriverManager.getConnection(url).use { other ->
                    first.autoCommit = false
                    var attempts = 0
                    repairOnFreshSnapshot {
                        attempts++
                        try {
                            val staged = query.executeQuery("SELECT generation FROM lineup").use {
                                assertTrue(it.next())
                                it.getInt(1)
                            }
                            if (attempts == 1) other.createStatement().use { it.execute("UPDATE lineup SET generation=3") }
                            if (staged == 2) query.executeUpdate("DELETE FROM lineup")
                            first.commit()
                        } catch (e: SQLException) {
                            first.rollback()
                            throw e
                        }
                    }
                    assertEquals(2, attempts)
                    assertEquals(3, query.executeQuery("SELECT generation FROM lineup").use {
                        assertTrue(it.next())
                        it.getInt(1)
                    })
                }
            }
        } finally { Files.deleteIfExists(db) }
    }

    @Test fun repeatedContentionDefersOnlyCleanup() {
        var attempts = 0
        repairOnFreshSnapshot {
            attempts++
            throw SQLException("[SQLITE_BUSY_SNAPSHOT] database is locked")
        }
        assertEquals(2, attempts)
        assertFailsWith<SQLException> { repairOnFreshSnapshot { throw SQLException("disk error") } }
    }
}
