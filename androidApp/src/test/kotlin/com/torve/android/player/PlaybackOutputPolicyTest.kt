package com.torve.android.player

import com.torve.domain.player.LiveAudioOutputMode
import com.torve.domain.player.LiveTuneState
import com.torve.domain.player.PlayerState
import com.torve.domain.player.TrackDescription
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackOutputPolicyTest {
    @Test
    fun videoClockCannotHideMissingOrStalledPicture() {
        val watch = OutputWatchdog(timeoutMs = 1000)
        assertFalse(watch.sample(1, true, false, 0, true, 0))
        assertTrue(watch.sample(1001, true, false, 1000, true, 0))
        watch.reset()
        assertFalse(watch.sample(2000, true, true, 0, true, 10))
        assertFalse(watch.sample(2999, true, true, 999, true, 11))
        assertTrue(watch.sample(3999, true, true, 1999, true, 11))
    }

    @Test
    fun quietBufferAndSeekHaveDeadlinesButPauseAndRadioDoNotTripPictureTimer() {
        val watch = OutputWatchdog(1000)
        assertFalse(watch.sample(1, true, true, 10, true, 1))
        assertFalse(watch.sample(2001, false, false, 10, true, 1))
        assertFalse(watch.sample(9000, true, true, 10, true, 2))
        assertFalse(watch.sample(9100, true, false, 75000, true, 2))
        assertTrue(watch.sample(10100, true, false, 75000, true, 2))
        watch.reset()
        assertFalse(watch.sample(1, true, false, 0, false, null))
        assertTrue(watch.sample(1001, true, false, 0, false, null))
        watch.reset()
        repeat(30) { i ->
            val t = 500L * i
            assertFalse(watch.sample(t, true, true, t, false, null))
        }
    }

    @Test
    fun trackCallbacksCannotPostponeAQuietOpeningOrFreeze() {
        val watch = OutputWatchdog(1000)
        assertFalse(watch.sample(0, true, false, 0, true, null))
        assertFalse(watch.sample(999, true, false, 999, true, 0))
        assertTrue(watch.sample(1000, true, false, 1000, true, 1))
        watch.reset()
        repeat(20) { i ->
            val t = i * 500L
            assertFalse(watch.sample(t, true, true, t, true, i))
        }
    }

    @Test
    fun retriesBoundAcrossGenerationsThenExplicitRetryHasOwnBudget() {
        val two = OutputRetryBudget(2, 30000)
        assertTrue(two.take(10))
        assertTrue(two.take(1000))
        assertFalse(two.take(2000))
        val retry = OutputRetryBudget(2, 30000)
        assertTrue(retry.take(3000))
        assertFalse(retry.take(33000))
        val audio = OutputRetryBudget(1, 15000)
        assertTrue(audio.take(0))
        assertFalse(audio.take(10))
    }

    @Test
    fun failedPlaybackCannotBeRetainedEvenWithPlayIntent() {
        val failed = PlayerState(isPlaying = true, isIdle = true, liveTuneState = LiveTuneState.FAILED_EXOPLAYER)
        assertFalse(failed.canRetainPlayback(false))
        val opening = failed.copy(isIdle = false, isAudioExpected = true, isAudioReady = true,
            liveTuneState = LiveTuneState.BUFFERING_AV)
        assertFalse(opening.hasConfirmedOutput())
        assertFalse(opening.canRetainPlayback(false))
        val radio = opening.copy(liveTuneState = LiveTuneState.PLAYING_CONFIRMED)
        assertTrue(radio.hasConfirmedOutput())
        val healthy = radio.copy(isVideoReady = true)
        assertTrue(healthy.canRetainPlayback(false))
        assertTrue(healthy.copy(isPlaying = false).canRetainPlayback(false))
        assertFalse(healthy.canRetainPlayback(true))
    }

    @Test
    fun diagnosticProjectionDropsAllSourceAndTrackMarkers() {
        val marker = "INERT_PLAYER_MARKER"
        val track = TrackDescription(1, marker, marker, true, marker)
        val diagnostic = buildLiveAudioPathLog(
            LiveAudioPathSnapshot(
                LiveAudioClientSurface.MOBILE, LivePlayerEngineId.EXOPLAYER, marker, 1,
                track, listOf(track), false, false, LiveAudioOutputMode.PREFER_COMPATIBLE, null,
                note = marker,
            ),
        )
        assertFalse(diagnostic.contains(marker))
        assertTrue(diagnostic.contains("trackCount=1"))
        assertTrue(diagnostic.contains("surface=mobile"))
        listOf("", marker, "https://$marker.invalid/$marker?q=$marker#$marker",
            "UNSUPPORTED $marker", "Nested exception $marker").forEach {
            assertEquals(PlaybackFailure.PLAYBACK, PlaybackFailure.from(it))
        }
        assertEquals(PlaybackFailure.UNSUPPORTED, PlaybackFailure.from("UNSUPPORTED"))
        assertEquals(PlaybackFailure.NETWORK, PlaybackFailure.from("NETWORK"))
    }
}
