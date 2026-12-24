package com.torve.data.channels

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.torve.db.TorveDatabase
import kotlin.test.Test
import kotlin.test.assertEquals

class EpgSourceMergeTest {
    @Test
    fun keepsHigherPrioritySlotsAndAddsOnlyUncoveredProgrammes() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            TorveDatabase.Schema.create(driver)
            val queries = TorveDatabase(driver).torveQueries

            fun insert(owner: String, source: Long, channel: String, start: Long, end: Long, title: String) {
                queries.insertEpgProgrammeWithDetails(owner, "playlist", source, channel, channel, channel, start, end, title, null, null)
            }

            insert("owner", 1, "news", 30, 60, "Primary programme")
            insert("owner", 1, "news", 30, 60, "Primary programme")
            insert("owner", 2, "news", 25, 50, "Overlap from backup")
            insert("owner", 2, "news", 60, 90, "Adjacent programme")
            insert("owner", 2, "sports", 25, 50, "Additional channel")
            insert("other account", 2, "news", 120, 180, "Different account")

            queries.mergeEpgProgrammes(targetGeneration = 3, userId = "owner", playlistId = "playlist", sourceGeneration = 1)
            queries.mergeEpgProgrammes(targetGeneration = 3, userId = "owner", playlistId = "playlist", sourceGeneration = 2)

            val programmes = queries.getAllEpgProgrammeRowsForPlaylistGeneration("owner", "playlist", 3).executeAsList()
            assertEquals(listOf("Primary programme", "Adjacent programme", "Additional channel"), programmes.map { it.title })
        } finally {
            driver.close()
        }
    }
}
