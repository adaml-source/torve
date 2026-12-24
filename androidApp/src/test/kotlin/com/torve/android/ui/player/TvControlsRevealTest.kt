package com.torve.android.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvControlsRevealTest {
    @Test fun firstOkOnlyRevealsAndSecondOkReachesTheButton() {
        for (key in listOf(23, 66, 160)) {
            val root = TvControlsReveal()
            var reveals = 0
            assertTrue(root.consume(key, true, false, true) { reveals++ })
            assertTrue(root.consume(key, true, true, false) { reveals++ })
            assertTrue(root.consume(key, false, false, false) { reveals++ })
            assertFalse(root.consume(key, true, false, false) { reveals++ })
            assertFalse(root.consume(key, false, false, false) { reveals++ })
            assertEquals(1, reveals)
        }
    }

    @Test fun visibleControlsAndDialogsKeepTheirOwnGesturesEvenAfterALostRelease() {
        val root = TvControlsReveal()
        assertTrue(root.consume(23, true, false, true) {})
        assertFalse(root.consume(66, false, false, false) { error("unexpected activation") })
        assertFalse(root.consume(23, true, false, false) { error("unexpected activation") })
        assertFalse(root.consume(23, false, false, false) { error("unexpected activation") })
    }
}
