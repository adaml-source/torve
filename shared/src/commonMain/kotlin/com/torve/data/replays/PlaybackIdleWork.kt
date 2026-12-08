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
