package com.torve.data.replays

import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Give input and the resulting layout a head start over optional background batches. */
object BrowseInput {
    private val lastInput = MutableStateFlow<TimeMark?>(null)

    fun moved() { lastInput.value = TimeSource.Monotonic.markNow() }

    internal fun forget() { lastInput.value = null }

    suspend fun yieldToNavigation() {
        val started = TimeSource.Monotonic.markNow()
        while (true) {
            val last = lastInput.value ?: return
            // Keep making progress even while a key is held down.
            val remaining = minOf(900L - last.elapsedNow().inWholeMilliseconds,
                2_000L - started.elapsedNow().inWholeMilliseconds)
            if (remaining <= 0L) return
            delay(remaining)
        }
    }

    /** Hold routine background work until the remote has been still for [quietMs], but never longer than [limitMs]. */
    suspend fun awaitPause(quietMs: Long, limitMs: Long) {
        withTimeoutOrNull(limitMs) {
            while (true) {
                val last = lastInput.value ?: break
                val remaining = quietMs - last.elapsedNow().inWholeMilliseconds
                if (remaining <= 0L) break
                delay(remaining)
            }
        }
    }
}

/** Cancel discretionary work during full-screen playback, then retry after returning to browsing. */
internal suspend fun <T> whenPlaybackIdle(
    sessions: StateFlow<Set<Any>> = ReplayPlaybackActivity.foregroundSessions,
    block: suspend CoroutineScope.() -> T,
): T = sessions.map { it.isNotEmpty() }.distinctUntilChanged().transformLatest { active ->
    if (!active) emit(coroutineScope(block))
}.first()

/** Callers retain one Job, so repeated refresh requests replace the pending work during playback. */
internal fun CoroutineScope.launchWhenPlaybackIdle(
    context: CoroutineContext = EmptyCoroutineContext,
    block: suspend CoroutineScope.() -> Unit,
): Job = launch(context) { whenPlaybackIdle(block = block) }
