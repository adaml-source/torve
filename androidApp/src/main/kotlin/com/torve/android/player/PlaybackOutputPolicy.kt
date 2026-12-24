package com.torve.android.player

import com.torve.domain.player.LiveTuneState
import com.torve.domain.player.PlayerState

internal enum class PlaybackFailure {
    UNSUPPORTED, NETWORK, STALLED, PLAYBACK;

    companion object {
        // Never echo a decoder exception, URL, track label or provider message.
        fun from(message: String): PlaybackFailure = entries.firstOrNull { it.name == message } ?: PLAYBACK
    }
}

internal fun PlayerState.hasConfirmedOutput(): Boolean =
    liveTuneState == LiveTuneState.PLAYING_CONFIRMED && !isIdle && !isBuffering &&
        (isVideoReady || (isAudioExpected && isAudioReady))

internal fun PlayerState.canRetainPlayback(failed: Boolean): Boolean =
    !failed && !isIdle && (isVideoReady || (isAudioExpected && isAudioReady)) &&
        liveTuneState == LiveTuneState.PLAYING_CONFIRMED

/** One allowance per item. Media3 may deliver the same fatal error again after prepare. */
internal class OutputRetryBudget(private val maximum: Int, private val windowMs: Long) {
    private var firstAttempt: Long? = null
    private var attempts = 0

    fun take(nowMs: Long): Boolean {
        val start = firstAttempt ?: nowMs.also { firstAttempt = it }
        if (attempts >= maximum || nowMs - start >= windowMs) return false
        attempts++
        return true
    }
}

/**
 * Sample on the main looper independently of Player callbacks. A growing
 * buffer or media clock cannot replace advancing rendered video frames.
 * A retained audio session without a surface still needs a moving clock.
 */
internal class OutputWatchdog(private val timeoutMs: Long = 15_000L) {
    private var lastPosition: Long? = null
    private var lastFrameCount: Int? = null
    private var lastClockMs: Long? = null
    private var lastPictureMs: Long? = null
    private var openingMs: Long? = null

    fun reset() {
        lastPosition = null
        lastFrameCount = null
        lastClockMs = null
        lastPictureMs = null
        openingMs = null
    }

    fun sample(
        now: Long, playIntent: Boolean, confirmed: Boolean, position: Long,
        videoRequired: Boolean, renderedFrames: Int?,
    ): Boolean {
        if (!playIntent) {
            reset()
            return false
        }
        if (confirmed) openingMs = null else if (openingMs == null) openingMs = now
        if (lastPosition != position) lastClockMs = now
        lastPosition = position
        if (!videoRequired || lastPictureMs == null || renderedFrames != null && renderedFrames != lastFrameCount) {
            lastPictureMs = now
        }
        lastFrameCount = renderedFrames
        return now - (openingMs ?: now) >= timeoutMs ||
            now - (lastClockMs ?: now) >= timeoutMs ||
            now - (lastPictureMs ?: now) >= timeoutMs
    }
}
