package com.torve.android.tv.screens

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvLiveZapThrottleTest {
    @Test
    fun distinctDownPressesAllCountWithinOneTuneWindow() {
        val throttle = TvLiveZapThrottle()
        for (now in listOf(0L, 64L, 154L)) {
            assertTrue(throttle.accept(repeatCount = 0, nowMs = now))
        }
    }

    @Test
    fun heldRepeatsAreTimedFromTheLastAcceptedStep() {
        val throttle = TvLiveZapThrottle()
        assertTrue(throttle.accept(0, 0L))
        assertFalse(throttle.accept(1, 60L))
        assertFalse(throttle.accept(2, 179L))
        assertTrue(throttle.accept(3, 180L))
        assertFalse(throttle.accept(4, 359L))
        assertTrue(throttle.accept(5, 360L))
    }

    @Test
    fun aFreshPressAfterHoldingStartsItsOwnRepeatInterval() {
        val throttle = TvLiveZapThrottle()
        assertTrue(throttle.accept(0, 0L))
        assertTrue(throttle.accept(1, 180L))
        assertTrue(throttle.accept(0, 181L))
        assertFalse(throttle.accept(1, 360L))
        assertTrue(throttle.accept(2, 361L))
    }

    @Test
    fun suppressedRepeatStillMarksAHoldUntilTheNextFreshPress() {
        val throttle = TvLiveZapThrottle()
        assertFalse(throttle.repeating)
        assertTrue(throttle.accept(0, 100L))
        assertFalse(throttle.repeating)
        assertFalse(throttle.accept(1, 150L))
        assertTrue(throttle.repeating)
        assertTrue(throttle.accept(2, 280L))
        assertTrue(throttle.repeating)
        assertTrue(throttle.accept(0, 281L))
        assertFalse(throttle.repeating)
    }

    @Test
    fun suppressedRepeatKeepsScrollingAliveUntilReleaseOrSilence() {
        val throttle = TvLiveZapThrottle()
        assertTrue(throttle.accept(0, 0L))
        assertTrue(throttle.remainingHoldMs(50L) == 0L)
        assertFalse(throttle.accept(1, 135L))
        assertTrue(throttle.remainingHoldMs(180L) == 135L)
        assertTrue(throttle.accept(2, 270L))
        assertFalse(throttle.accept(3, 405L))
        assertTrue(throttle.remainingHoldMs(450L) == 135L)
        throttle.release()
        assertTrue(throttle.remainingHoldMs(450L) == 0L)
        assertTrue(throttle.accept(4, 540L))
        assertTrue(throttle.remainingHoldMs(719L) == 1L)
        assertTrue(throttle.remainingHoldMs(720L) == 0L)
    }

    @Test
    fun sustainedStepRequiresAnAcceptedRepeatAndResetsOnFreshPress() {
        val throttle = TvLiveZapThrottle()
        throttle.accept(0, 0L)
        throttle.accept(1, 100L)
        throttle.accept(2, 160L)
        assertFalse(throttle.sustainedStep)
        assertTrue(throttle.accept(3, 240L))
        assertTrue(throttle.sustainedStep)
        throttle.release()
        assertTrue(throttle.sustainedStep)
        throttle.accept(0, 265L)
        assertFalse(throttle.sustainedStep)
    }

    @Test
    fun onlyAReleaseOfTheHeldKeyCanEndTheWait() {
        val throttle = TvLiveZapThrottle()
        throttle.accept(0, 0L, 19)
        throttle.accept(1, 135L, 19)
        throttle.release(20)
        assertTrue(throttle.remainingHoldMs(180L) == 135L)
        throttle.release(19)
        assertTrue(throttle.remainingHoldMs(180L) == 0L)
    }

    @Test
    fun freshDirectionNeverInheritsARepeatDelay() {
        val throttle = TvLiveZapThrottle()
        throttle.accept(0, 0L)
        throttle.accept(1, 110L)
        assertTrue(throttle.accept(0, 120L))
        assertTrue(throttle.remainingHoldMs(120L) == 0L)
    }

    @Test
    fun aNewPlayerDoesNotInheritThePreviousPlayersThrottle() {
        assertTrue(TvLiveZapThrottle().accept(0, 500L))
        assertTrue(TvLiveZapThrottle().accept(1, 501L))
    }
}
