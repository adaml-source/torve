package com.torve.data.replays

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Decoder ownership includes paused and retained playback, until the engine is released. */
object ReplayPlaybackActivity {
    private val owners = MutableStateFlow<Set<Any>>(emptySet())
    private val presentations = MutableStateFlow<Set<Any>>(emptySet())
    val isActive: Boolean get() = owners.value.isNotEmpty()
    internal val sessions = owners.asStateFlow()
    internal val foregroundSessions = presentations.asStateFlow()
    fun retain(engine: Any) { owners.update { it + engine } }
    fun release(engine: Any) { owners.update { it - engine } }

    /** Browse refreshes may resume after leaving full-screen video, even with a retained preview. */
    fun setPresentationActive(owner: Any, active: Boolean) {
        presentations.update { if (active) it + owner else it - owner }
    }
}
