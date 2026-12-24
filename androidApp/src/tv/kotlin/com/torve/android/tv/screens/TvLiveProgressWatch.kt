package com.torve.android.tv.screens

private const val SOFT_STALL_MS = 5_000L
private const val HARD_STALL_MS = 8_000L
private const val RECOVERY_COOLDOWN_MS = 20_000L
private const val MIN_PROGRESS_MS = 400L
private const val RUBBERBAND_THRESHOLD_MS = 2_500L
private const val RUBBERBAND_SAMPLES = 2
private const val MIN_ENDED_POSITION_MS = 5_000L

/**
 * Decides whether live playback is really moving.
 *
 * Player positions are relative to the start of the live window, and that window
 * slides forward with every playlist refresh. With segments as short as the sample
 * interval both move together, so a healthy stream appears to stand still. Progress
 * is therefore measured on the media clock: window start plus position.
 */
internal class TvLiveProgressWatch(startedAtMs: Long) {
    private var lastWindowStartMs: Long? = null
    private var lastClockMs: Long? = null
    private var lastBufferedClockMs: Long? = null
    private var peakClockMs = Long.MIN_VALUE
    private var sawClockAdvance = false
    private var lastProgressAtMs = startedAtMs
    private var lastSoftRecoveryAtMs: Long? = null
    private var lastHardRecoveryAtMs: Long? = null

    var peakPositionMs = 0L
        private set
    var rubberbandSamples = 0
        private set

    fun stalledForMs(nowMs: Long): Long = nowMs - lastProgressAtMs

    /** Playback is stopped on purpose or already failed. */
    fun hold(nowMs: Long) {
        lastProgressAtMs = nowMs
    }

    /** Nothing is expected to move yet, for example before the tune is confirmed. */
    fun rest(nowMs: Long, windowStartMs: Long, positionMs: Long, bufferedPositionMs: Long?) {
        followWindow(windowStartMs)
        lastProgressAtMs = nowMs
        lastClockMs = windowStartMs + positionMs
        lastBufferedClockMs = bufferedPositionMs?.let { windowStartMs + it }
        rubberbandSamples = 0
    }

    fun observe(nowMs: Long, windowStartMs: Long, positionMs: Long, bufferedPositionMs: Long?) {
        followWindow(windowStartMs)
        val clockMs = windowStartMs + positionMs
        val bufferedClockMs = bufferedPositionMs?.let { windowStartMs + it }
        val previousClockMs = lastClockMs
        val previousBufferedClockMs = lastBufferedClockMs
        val clockAdvanced = previousClockMs == null || clockMs >= previousClockMs + MIN_PROGRESS_MS
        val bufferedBeforeClock = !sawClockAdvance && bufferedClockMs != null &&
            previousBufferedClockMs != null && bufferedClockMs >= previousBufferedClockMs + MIN_PROGRESS_MS

        if (previousClockMs != null && clockAdvanced) sawClockAdvance = true
        if (clockAdvanced || bufferedBeforeClock) {
            lastProgressAtMs = nowMs
            rubberbandSamples = 0
        }

        peakPositionMs = maxOf(peakPositionMs, positionMs)
        peakClockMs = maxOf(peakClockMs, clockMs)
        if (clockMs + RUBBERBAND_THRESHOLD_MS < peakClockMs) {
            rubberbandSamples += 1
        } else if (clockMs + MIN_PROGRESS_MS >= peakClockMs) {
            rubberbandSamples = 0
        }
        lastClockMs = clockMs
        lastBufferedClockMs = bufferedClockMs
    }

    /** An end of stream only counts once this channel has actually played. */
    fun hasPlayed(positionMs: Long): Boolean =
        sawClockAdvance || maxOf(peakPositionMs, positionMs) >= MIN_ENDED_POSITION_MS

    fun takeLiveEdgeRecovery(nowMs: Long): Boolean {
        val needed = stalledForMs(nowMs) >= SOFT_STALL_MS || rubberbandSamples >= RUBBERBAND_SAMPLES
        if (!needed || !cooledDown(lastSoftRecoveryAtMs, nowMs)) return false
        lastSoftRecoveryAtMs = nowMs
        return true
    }

    fun takeRestart(nowMs: Long): Boolean {
        if (stalledForMs(nowMs) < HARD_STALL_MS || !cooledDown(lastHardRecoveryAtMs, nowMs)) return false
        lastHardRecoveryAtMs = nowMs
        return true
    }

    private fun cooledDown(previousMs: Long?, nowMs: Long) =
        previousMs == null || nowMs - previousMs >= RECOVERY_COOLDOWN_MS

    /**
     * A live window never moves backwards. If it does, the source was prepared again
     * and its media clock restarted, so earlier readings are not comparable.
     */
    private fun followWindow(windowStartMs: Long) {
        val previous = lastWindowStartMs
        if (previous != null && windowStartMs < previous) {
            lastClockMs = null
            lastBufferedClockMs = null
            peakClockMs = Long.MIN_VALUE
            rubberbandSamples = 0
        }
        lastWindowStartMs = windowStartMs
    }
}
