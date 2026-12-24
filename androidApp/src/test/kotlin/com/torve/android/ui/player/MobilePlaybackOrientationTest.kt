package com.torve.android.ui.player

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MobilePlaybackOrientationTest {
    @Test fun lockingCancelsAnInFlightManualRotationAndRejectsLateCallbacks() {
        val requests = mutableListOf<Int>()
        val original = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        val control = MobilePlaybackOrientation(true, original) { requests += it }
        control.enter()
        control.rotate(Configuration.ORIENTATION_PORTRAIT)
        control.changeLock(true)
        control.onOrientationChanged(Configuration.ORIENTATION_LANDSCAPE)
        control.rotate(Configuration.ORIENTATION_LANDSCAPE)
        assertTrue(control.locked)
        assertEquals(listOf(ActivityInfo.SCREEN_ORIENTATION_FULL_USER, ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
            ActivityInfo.SCREEN_ORIENTATION_LOCKED), requests)
        control.changeLock(false)
        control.onOrientationChanged(Configuration.ORIENTATION_LANDSCAPE)
        assertFalse(control.locked)
        assertEquals(4, requests.size)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_FULL_USER, requests.last())
        control.changeLock(true)
        control.exit()
        assertEquals(original, requests.last())
    }

    @Test fun tabletUnlockAndExitRestoreTheOriginalPolicyWithoutForcedRotation() {
        val requests = mutableListOf<Int>()
        val original = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        val control = MobilePlaybackOrientation(false, original) { requests += it }
        control.enter()
        control.rotate(Configuration.ORIENTATION_PORTRAIT)
        assertTrue(requests.isEmpty())
        control.changeLock(true)
        control.changeLock(false)
        control.changeLock(true)
        control.exit()
        assertEquals(listOf(ActivityInfo.SCREEN_ORIENTATION_LOCKED, original,
            ActivityInfo.SCREEN_ORIENTATION_LOCKED, original), requests)
    }

    @Test fun unlockedManualRotationReturnsToTheUserPolicyOnce() {
        val requests = mutableListOf<Int>()
        val control = MobilePlaybackOrientation(true, ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) { requests += it }
        control.rotate(Configuration.ORIENTATION_LANDSCAPE)
        control.onOrientationChanged(Configuration.ORIENTATION_LANDSCAPE)
        control.onOrientationChanged(Configuration.ORIENTATION_PORTRAIT)
        control.onOrientationChanged(Configuration.ORIENTATION_LANDSCAPE)
        assertEquals(listOf(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, ActivityInfo.SCREEN_ORIENTATION_FULL_USER), requests)
    }
}
