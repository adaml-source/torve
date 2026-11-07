package com.torve.data.panda

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.Clock

/** Device-private memory only. Never persist this cache or include it in diagnostics. */
internal class PandaConfigSecretCache(private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() }) {
    private data class Key(val configId: String, val bearer: String) {
        override fun toString() = "PandaConfigSecretCache.Key(private)"
    }
    private class Entry(val secrets: PandaConfigSecrets, val at: Long)
    private val mutex = Mutex()
    private val entries = mutableMapOf<Key, Entry>()
    private val revisions = mutableMapOf<String, String?>()

    suspend fun observe(record: PandaConfigRecord) = mutex.withLock {
        val id = record.configId ?: return@withLock
        if (revisions.containsKey(id) && revisions[id] != record.updatedAt) {
            entries.keys.removeAll { it.configId == id }
        }
        if (revisions.size >= 16 && id !in revisions) {
            revisions.clear()
            entries.clear()
        }
        revisions[id] = record.updatedAt
    }

    suspend fun invalidate(configId: String) = mutex.withLock {
        entries.keys.removeAll { it.configId == configId }
        revisions.remove(configId)
    }

    suspend fun get(configId: String, bearer: String, load: suspend () -> PandaConfigSecrets): PandaConfigSecrets = mutex.withLock {
        val time = now()
        entries.entries.removeAll { time - it.value.at !in 0 until LIFETIME_MS }
        val key = Key(configId, bearer)
        entries[key]?.let { return@withLock it.secrets }
        // Serialize concurrent callers so one load, rather than a burst, consumes the quota.
        val secrets = load()
        check(secrets.configId == null || secrets.configId == configId) { "Saved Usenet credentials belong to a different configuration." }
        if (entries.size >= 8) entries.minByOrNull { it.value.at }?.key?.let(entries::remove)
        entries[key] = Entry(secrets, now())
        secrets
    }

    companion object {
        const val LIFETIME_MS = 15 * 60 * 1000L
    }
}
