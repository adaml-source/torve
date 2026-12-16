package com.torve.data.history

import app.cash.sqldelight.Query
import com.torve.db.TorveDatabase
import com.torve.domain.model.WatchHistoryEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Share one immutable history read across Home, Watching and recommendations. */
internal class HistoryReadCache(database: TorveDatabase) {
    private class Snapshot(val person: String, val rows: List<WatchHistoryEntry>) {
        val byMedia by lazy { rows.groupBy { it.mediaId } }
    }
    private val lock = Mutex()
    private val revision = MutableStateFlow(0L)
    private val snapshot = MutableStateFlow<Snapshot?>(null)

    init {
        // SQLDelight observes the table, including changes made by household sync.
        database.torveQueries.getAllHistory("").addListener(Query.Listener {
            revision.update { it + 1 }
            snapshot.value = null
        })
    }

    /** A miss in a complete snapshot needs no per-title SQL query. */
    fun cachedForMedia(person: String, mediaId: String): List<WatchHistoryEntry>? {
        val current = snapshot.value?.takeIf { it.person == person } ?: return null
        return current.byMedia[mediaId].orEmpty()
    }

    suspend fun read(person: String, load: () -> List<WatchHistoryEntry>): List<WatchHistoryEntry> = lock.withLock {
        snapshot.value?.takeIf { it.person == person }?.let { return@withLock it.rows }
        snapshot.value = null
        val before = revision.value
        val rows = load()
        if (rows.size <= 10_000) {
            snapshot.value = Snapshot(person, rows)
            // A transaction may have committed between starting and publishing this read.
            if (revision.value != before) snapshot.value = null
        }
        rows
    }
}
