package com.torve.android.tv.screens

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

private const val ZAP_REPEAT_INTERVAL_MS = 180L

/** Independent presses always move the selection. Only a held key emits repeats. */
internal class TvLiveZapThrottle {
    private var lastAcceptedMs: Long? = null
    private var repeatKey = 0
    var sustainedStep = false
        private set
    private var released: CompletableDeferred<Unit>? = null
    private var lastRepeatMs: Long? = null
    var repeating = false
        private set

    fun accept(repeatCount: Int, nowMs: Long, keyCode: Int = 0): Boolean {
        // Even a throttled repeat tells the pending tune this is a held key.
        repeating = repeatCount > 0
        if (!repeating || repeatKey != keyCode) release(repeatKey)
        repeatKey = keyCode
        if (repeating) lastRepeatMs = nowMs
        val last = lastAcceptedMs
        if (repeatCount > 0 && last != null && nowMs - last < ZAP_REPEAT_INTERVAL_MS) return false
        // The first step and a stray repeat still get the normal input window.
        // After another accepted step the gesture itself has covered that window.
        sustainedStep = repeatCount > 1 && last != null
        lastAcceptedMs = nowMs
        return true
    }

    fun release(keyCode: Int = 0) {
        if (keyCode != repeatKey) return
        lastRepeatMs = null
        released?.complete(Unit)
        released = null
    }

    // Only the pending tune waits. KeyUp can wake it immediately once its
    // normal tune window has elapsed, even if a repeat extended that window.
    suspend fun awaitRelease(timeoutMs: Long) {
        if (lastRepeatMs == null || timeoutMs <= 0L) return
        val signal = released ?: CompletableDeferred<Unit>().also { released = it }
        withTimeoutOrNull(timeoutMs) { signal.await() }
    }

    // A throttled repeat still signals that the viewer is scrolling. Stop
    // deferring on release, or after a quiet interval if KeyUp was lost.
    fun remainingHoldMs(nowMs: Long): Long {
        val last = lastRepeatMs ?: return 0L
        return (ZAP_REPEAT_INTERVAL_MS - (nowMs - last)).coerceIn(0L, ZAP_REPEAT_INTERVAL_MS)
    }
}
