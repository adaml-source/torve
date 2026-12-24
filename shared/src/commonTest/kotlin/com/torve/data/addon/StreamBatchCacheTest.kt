package com.torve.data.addon

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StreamBatchCacheTest {
    private val cache = StreamBatchCache<String>()

    @Test
    fun fullHitRefreshAndExpiry() {
        var calls = 0
        fun fetch(now: Long, refresh: Boolean = false): String {
            val lookup = cache.open("movie", "profile", now, refresh) { true }
            return lookup.hit ?: (++calls).toString().also { cache.store(lookup, it) }
        }
        assertEquals("1", fetch(0))
        assertEquals("1", fetch(1_000))
        assertEquals("1", fetch(120_000))
        assertEquals("2", fetch(120_001))
        assertEquals("3", fetch(120_002, refresh = true))
        assertEquals("3", fetch(120_003))
        assertEquals(3, calls)
    }

    @Test
    fun oldResponseCannotRefillAfterRefreshOrOwnerChange() {
        val lookup = cache.open("movie", "a", 0, false) { true }
        val refresh = cache.open("movie", "a", 1, true) { true }
        assertTrue(cache.store(refresh, "new"))
        assertFalse(cache.store(lookup, "old"))
        assertEquals("new", cache.open("movie", "a", 2, false) { true }.hit)
        val missing = cache.open("movie", "a", 3, true) { true }
        assertNull(cache.open("movie", "b", 4, false) { true }.hit)
        assertFalse(cache.store(missing, "former"))
        assertNull(cache.open("movie", "a", 5, false) { true }.hit)
    }

    @Test
    fun sweepAndCapacityIncludePendingRequests() {
        repeat(101) { i ->
            cache.store(cache.open("$i", "a", i.toLong(), false) { true }, "$i")
        }
        assertEquals(32, cache.size)
        assertNull(cache.open("100", "a", 120_101, false) { true }.hit)
        assertEquals(1, cache.size)
        repeat(101) { i -> cache.open("$i", "a", 120_102, false) { true } }
        assertEquals(32, cache.size)
        cache.remove("100")
        assertEquals(31, cache.size)
    }

    @Test
    fun changedSettingsMissAndInvalidationRejectsLateWrite() {
        val first = cache.open("movie", "a", 5, false) { true }
        cache.store(first, "old settings")
        val changed = cache.open("movie", "a", 6, false) { it == "new settings" }
        assertNull(changed.hit)
        cache.remove("movie")
        assertFalse(cache.store(changed, "new settings"))
        assertNull(cache.open("movie", "a", 7, false) { true }.hit)
    }
}
