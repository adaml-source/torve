package com.torve.android.player

/**
 * Surround sound uses a direct output, and Fire OS closes one about 50 ms after its track is
 * released. A skip served from the buffer opens the next track sooner, gets the same output back
 * while it is still paused, and stays silent. The picture follows the sound, so both freeze.
 * Waiting for the close makes Fire OS open a fresh output.
 *
 * Used on the playback thread only.
 */
internal class OutputCloseGate(private val waitMs: Long = 200L, private val clock: () -> Long) {
    var direct = false
    private var open = false
    private var closedAtMs: Long? = null

    fun opened() { open = true; closedAtMs = null }

    fun closed() {
        if (open) closedAtMs = clock()
        open = false
    }

    fun isClosing(): Boolean {
        val since = closedAtMs ?: return false
        return direct && clock() - since < waitMs
    }
}

/** Decides when a player that should be playing needs waking because its clock stands still. */
internal class FrozenClock(private val afterMs: Long = 1_500L, private val maximum: Int = 2) {
    private var position: Long? = null
    private var sinceMs = 0L
    private var wakes = 0

    /** True when playback should be paused and resumed once to restart the sound output. */
    fun sample(nowMs: Long, playing: Boolean, positionMs: Long): Boolean {
        if (!playing || position != positionMs) {
            // A wake pauses for a moment without moving the clock. That is still the same freeze.
            if (position != positionMs) wakes = 0
            position = positionMs
            sinceMs = nowMs
            return false
        }
        if (wakes >= maximum || nowMs - sinceMs < afterMs) return false
        wakes++
        sinceMs = nowMs
        return true
    }
}
