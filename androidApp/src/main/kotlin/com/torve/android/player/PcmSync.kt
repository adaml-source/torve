package com.torve.android.player

/** State belongs to the audio thread. Track samples actually dropped, even across short buffers. */
internal class PcmSync {
    private var appliedFrames = 0

    fun reset() { appliedFrames = 0 }

    /** Positive inserts silence, negative consumes input. A held key changes only the difference. */
    fun adjust(targetMs: Int, sampleRate: Int, availableFrames: Int): Int {
        val wanted = (sampleRate.toLong() * targetMs / 1000L).toInt()
        val delta = (wanted - appliedFrames).coerceAtLeast(-availableFrames)
        appliedFrames += delta
        return delta
    }
}

/** PCM can be adjusted in place. Encoded audio must switch to decoded output once. */
internal class AudioDelayRoute {
    private var restoreEncoded = false

    fun reset() { restoreEncoded = false }

    fun needsReconfigure(previous: Int, next: Int, pcm: Boolean, ready: Boolean): Boolean {
        if (previous == next) return false
        if (next == 0) {
            val restore = restoreEncoded
            restoreEncoded = false
            return restore && ready
        }
        if (pcm || !ready || restoreEncoded) return false
        restoreEncoded = true
        return true
    }
}
