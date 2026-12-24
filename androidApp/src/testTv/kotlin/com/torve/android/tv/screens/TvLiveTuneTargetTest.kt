package com.torve.android.tv.screens

import com.torve.domain.model.Channel
import com.torve.domain.player.LiveTuneState
import com.torve.domain.player.PlayerState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvLiveTuneTargetTest {
    private val channel = Channel("A", "station-a", tvgId = "shared", playlistId = "one", userAgent = "first")
    private val a = channel.toTvLiveTuneTarget(null, 0)
    private val b = channel.copy(url = "station-b").toTvLiveTuneTarget(null, 0)
    private val playing = PlayerState(
        isIdle = false, isPlaying = true, liveTuneState = LiveTuneState.PLAYING_CONFIRMED, isVideoReady = true,
    )

    @Test
    fun returnDuringCoalescingKeepsAOnlyUntilAnotherInputActuallyStarts() {
        assertFalse(b.canContinue(a, playing, false))
        val returned = channel.copy(isFavorite = true).toTvLiveTuneTarget(null, 0)
        assertTrue(returned.canContinue(a, playing, false))
        assertFalse(returned.canContinue(b, playing, false))
        assertFalse(returned.canContinue(null, playing, false))
    }

    @Test
    fun reloadOrReplayCannotInheritTheLiveCommit() {
        val replay = channel.toTvLiveTuneTarget(channel.url, 0)
        assertFalse(replay.canContinue(a, playing, false))
        assertFalse(a.canContinue(replay, playing, false))
        assertFalse(replay.canContinue(replay, playing, false))
        assertFalse(channel.toTvLiveTuneTarget(null, 1).canContinue(a, playing, false))
    }

    @Test
    fun sameGuideIdCannotMaskChangedMediaOrOwner() {
        for (replacement in listOf(
            channel.copy(url = "station-c"),
            channel.copy(playlistId = "two"),
            channel.copy(userAgent = "second"),
            channel.copy(vlcOptions = listOf("http-origin=lab")),
        )) {
            assertFalse(replacement.toTvLiveTuneTarget(null, 0).canContinue(a, playing, false))
        }
    }

    @Test
    fun onlyVerifiedLiveInputCanBeReattached() {
        assertTrue(a.canReattach(channel, true, playing, false))
        assertFalse(a.canReattach(null, true, playing, false))
        assertFalse(a.canReattach(channel.copy(playlistId = "two"), true, playing, false))
        assertFalse(a.canReattach(channel.copy(url = "replay"), true, playing, false))
        assertFalse(a.canReattach(channel, false, playing, false))
        assertFalse(a.canReattach(channel, true, playing, true))
        assertFalse(channel.toTvLiveTuneTarget(null, 1).canReattach(channel, true, playing, false))
        assertFalse(channel.toTvLiveTuneTarget("archive", 0).canReattach(channel, true, playing, false))
    }

    @Test
    fun preservePausedAndStartingSessionsButAllowFailuresAndRecoveryToRetune() {
        assertTrue(a.canContinue(a, playing.copy(isPlaying = false), false))
        val starting = PlayerState(isIdle = false, isBuffering = true, liveTuneState = LiveTuneState.OPENING_MEDIA)
        assertTrue(a.canContinue(a, starting, false))
        assertFalse(a.canContinue(a, playing, true))
        assertFalse(a.canContinue(a, playing.copy(isIdle = true), false))
        assertFalse(a.canContinue(a, playing.copy(isEngineFallbackAllowed = true), false))
        for (status in listOf(
            LiveTuneState.IDLE, LiveTuneState.FAILED_EXOPLAYER, LiveTuneState.FALLBACK_ALLOWED,
            LiveTuneState.AUDIO_RECOVERY_RETRY,
        )) {
            assertFalse(a.canContinue(a, playing.copy(liveTuneState = status), false))
        }
    }
}
