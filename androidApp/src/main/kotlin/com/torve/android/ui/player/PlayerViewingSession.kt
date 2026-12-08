package com.torve.android.ui.player

import com.torve.domain.player.PlaybackViewingCoverage
import com.torve.domain.player.PlaybackViewingTracker
import kotlin.math.abs

internal class PlayerViewingSession(private val metadataRuntimeMs: Long?) {
    private var tracker: PlaybackViewingTracker? = null
    private var sourceDurationMs = 0L

    fun observe(positionMs: Long, durationMs: Long, now: Long, playing: Boolean, ready: Boolean, rate: Double) {
        if (playing && ready && durationMs > 0 &&
            (tracker == null || abs(durationMs - sourceDurationMs) > 2_000)
        ) {
            sourceDurationMs = durationMs
            // Uncatalogued sources need a plausible duration before they can qualify as complete.
            val expected = metadataRuntimeMs ?: durationMs.takeIf { it >= 120_000 } ?: 0L
            tracker = PlaybackViewingTracker(expected)
        }
        tracker?.observe(positionMs, durationMs, now, playing, ready, rate)
    }

    fun discontinuity() {
        tracker?.discontinuity()
    }

    fun restore(coverage: PlaybackViewingCoverage) {
        tracker?.restore(coverage)
    }

    fun coverage(durationMs: Long): PlaybackViewingCoverage? =
        tracker?.takeIf { it.hasPlayed }?.snapshot()
            ?.takeIf { durationMs > 0 && abs(it.durationMs - durationMs) <= 2_000 }

    fun scrobbleStopProgress(positionMs: Long, durationMs: Long): Double {
        if (durationMs <= 0) return 0.0
        if (coverage(durationMs)?.complete == true) return 100.0
        // Trakt treats a stop at 80% or higher as a completed viewing.
        return (positionMs.toDouble() / durationMs * 100).coerceIn(0.0, 79.0)
    }
}
