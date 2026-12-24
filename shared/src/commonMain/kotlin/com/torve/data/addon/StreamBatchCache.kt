package com.torve.data.addon

/**
 * Access under the repository memory mutex. A lookup reserves one of 32 slots, even before
 * the response arrives. Replacing a slot invalidates any previous writer for that key.
 */
internal class StreamBatchCache<T : Any> {
    class Lookup<T>(val key: String, val startedAt: Long, val hit: T? = null)

    private val entries = linkedMapOf<String, Lookup<T>>()
    private var owner: String? = null
    val size: Int get() = entries.size

    fun open(key: String, session: String?, now: Long, refresh: Boolean, accepts: (T) -> Boolean): Lookup<T> {
        if (owner != session) {
            entries.clear()
            owner = session
        }
        entries.entries.removeAll { now - it.value.startedAt !in 0L..120_000L }
        val previous = entries[key]
        if (!refresh && previous?.hit?.let(accepts) == true) return previous
        entries.remove(key)
        if (entries.size >= 32) entries.remove(entries.keys.first())
        return Lookup<T>(key, now).also { entries[key] = it }
    }

    fun store(lookup: Lookup<T>, value: T): Boolean {
        if (entries[lookup.key] !== lookup) return false
        entries[lookup.key] = Lookup(lookup.key, lookup.startedAt, value)
        return true
    }

    fun remove(key: String) {
        entries.remove(key)
    }
}
