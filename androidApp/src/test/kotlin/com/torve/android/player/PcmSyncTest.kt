package com.torve.android.player

import org.junit.Assert.*
import org.junit.Test

class PcmSyncTest {
    @Test fun rapidChangesDoNotAccumulateOrLoseTheOffset() {
        val sync = PcmSync()
        var inserted = 0
        for (ms in (0..2000 step 50) + (1950 downTo -2000 step 50) + (-1950..0 step 50)) {
            inserted += sync.adjust(ms, 48000, 4096)
            assertEquals(ms * 48, inserted)
        }
    }

    @Test fun onlySkipTheRemainingFramesAndResetForASeek() {
        val sync = PcmSync()
        assertEquals(-1024, sync.adjust(-50, 48000, 1024))
        assertEquals(-1024, sync.adjust(-50, 48000, 1024))
        assertEquals(-352, sync.adjust(-50, 48000, 1024))
        assertEquals(0, sync.adjust(-50, 48000, 1024))
        assertEquals(2400, sync.adjust(0, 48000, 1024))
        sync.reset()
        assertEquals(2205, sync.adjust(50, 44100, 512))
        assertEquals(0, sync.adjust(50, 44100, 512))
    }

    @Test fun changingDirectionMidBufferCompensatesOnlyForFramesAlreadyConsumed() {
        val sync = PcmSync()
        assertEquals(-512, sync.adjust(-500, 48000, 512))
        assertEquals(512, sync.adjust(0, 48000, 512))
    }

    @Test fun pcmNeverRestartsVideoAndPassthroughChangesOnlyAtBoundaries() {
        val route = AudioDelayRoute()
        assertFalse(route.needsReconfigure(0, 50, pcm = true, ready = true))
        assertFalse(route.needsReconfigure(50, -100, pcm = true, ready = true))
        assertFalse(route.needsReconfigure(-100, 0, pcm = true, ready = true))
        assertTrue(route.needsReconfigure(0, 50, pcm = false, ready = true))
        assertFalse(route.needsReconfigure(50, 100, pcm = false, ready = false))
        assertFalse(route.needsReconfigure(100, 150, pcm = true, ready = true))
        assertTrue(route.needsReconfigure(150, 0, pcm = true, ready = true))
        assertFalse(route.needsReconfigure(0, 0, pcm = false, ready = true))
        assertFalse(route.needsReconfigure(0, 100, pcm = false, ready = false))
    }
}
