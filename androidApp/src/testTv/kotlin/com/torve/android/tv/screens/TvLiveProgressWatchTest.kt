package com.torve.android.tv.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvLiveProgressWatchTest {
    private val opened = 1_000_000L

    /** Samples like the player screen: a 12 second grace period, then every 2 seconds. */
    private fun run(
        seconds: Int,
        segmentMs: Long,
        refreshDelayMs: Long = 200L,
        media: (Long) -> Long = { it },
        windowStart: (Long) -> Long = { t -> ((t - refreshDelayMs).coerceAtLeast(0L) / segmentMs) * segmentMs },
    ): List<Pair<String, Long>> {
        val watch = TvLiveProgressWatch(opened)
        val actions = mutableListOf<Pair<String, Long>>()
        var t = 12_000L
        while (t < seconds * 1_000L) {
            t += 2_008L
            val start = windowStart(t)
            val position = (20_000L + media(t) - start).coerceAtLeast(0L)
            watch.observe(opened + t, start, position, position + 4_000L)
            if (watch.takeLiveEdgeRecovery(opened + t)) actions += "live-edge" to t
            if (watch.takeRestart(opened + t)) actions += "restart" to t
        }
        return actions
    }

    @Test
    fun healthyChannelIsLeftAloneForEverySegmentLength() {
        for (segmentMs in listOf(1_000L, 2_000L, 3_000L, 4_000L, 6_000L, 10_000L)) {
            for (delayMs in listOf(50L, 200L, 900L, 1_700L)) {
                assertEquals("segment=$segmentMs delay=$delayMs", emptyList<Any>(), run(180, segmentMs, delayMs))
            }
        }
    }

    /** Readings from the Fire TV run that restarted a playing channel, window refreshed every 2 s. */
    @Test
    fun recordedFireTvPlaybackIsNotStalled() {
        val watch = TvLiveProgressWatch(opened)
        val media = listOf(7_201_043L, 7_203_157L, 7_205_278L, 7_207_372L, 7_209_454L, 7_211_539L, 7_213_611L, 7_215_689L)
        media.forEachIndexed { i, clock ->
            val now = opened + 14_000L + i * 2_051L
            val start = 7_180_000L + i * 2_000L
            watch.observe(now, start, clock - start, null)
            assertFalse("sample $i", watch.takeLiveEdgeRecovery(now) || watch.takeRestart(now))
        }
    }

    @Test
    fun realFreezeIsStillRecoveredWhileTheWindowKeepsSliding() {
        for (segmentMs in listOf(2_000L, 4_000L, 6_000L)) {
            val actions = run(60, segmentMs, media = { minOf(it, 30_000L) })
            assertEquals("live-edge", actions.first().first)
            val restart = actions.first { it.first == "restart" }.second
            assertTrue("restart at $restart", restart in 37_000L..41_000L)
        }
    }

    @Test
    fun freezeWithoutALiveWindowIsStillRecovered() {
        assertEquals(emptyList<Any>(), run(60, 2_000L, windowStart = { 0L }))
        assertTrue(run(60, 2_000L, media = { minOf(it, 30_000L) }, windowStart = { 0L }).any { it.first == "restart" })
    }

    @Test
    fun preparingTheSourceAgainDoesNotLookLikeAJumpBack() {
        val actions = run(
            90, 4_000L,
            media = { if (it < 40_000L) it else it - 40_000L },
            windowStart = { t -> ((if (t < 40_000L) t else t - 40_000L) / 4_000L) * 4_000L },
        )
        assertEquals(emptyList<Any>(), actions)
    }

    @Test
    fun streamThatKeepsJumpingBackReturnsToLiveOncePerCooldown() {
        val actions = run(60, 4_000L, media = { if (it < 30_000L) it else 10_000L + (it % 2_000L) }, windowStart = { 0L })
        assertEquals("live-edge", actions.first().first)
        assertTrue(actions.filter { it.first == "live-edge" }.zipWithNext().all { (a, b) -> b.second - a.second >= 20_000L })
    }

    @Test
    fun pauseAndUnconfirmedTuneDoNotCountAsAStall() {
        val watch = TvLiveProgressWatch(opened)
        watch.observe(opened, 0L, 20_000L, null)
        watch.hold(opened + 60_000L)
        watch.observe(opened + 62_000L, 0L, 20_000L, null)
        assertFalse(watch.takeLiveEdgeRecovery(opened + 62_000L))
        watch.rest(opened + 90_000L, 0L, 20_000L, null)
        assertFalse(watch.takeRestart(opened + 92_000L))
    }

    @Test
    fun endOfStreamCountsOnlyAfterPlayback() {
        val watch = TvLiveProgressWatch(opened)
        watch.observe(opened, 7_000_000L, 0L, null)
        assertFalse(watch.hasPlayed(0L))
        assertTrue(watch.hasPlayed(5_000L))
        watch.observe(opened + 2_000L, 7_002_000L, 0L, null)
        assertTrue(watch.hasPlayed(0L))
    }
}
