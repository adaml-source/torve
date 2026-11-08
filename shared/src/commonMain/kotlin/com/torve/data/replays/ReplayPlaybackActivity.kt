package com.torve.data.replays

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Decoder ownership includes paused and retained playback, until the engine is released. */
object ReplayPlaybackActivity {
    private val owners = MutableStateFlow<Set<Any>>(emptySet())
    val isActive: Boolean get() = owners.value.isNotEmpty()
    internal val sessions = owners.asStateFlow()
    fun retain(engine: Any) { owners.update { it + engine } }
    fun release(engine: Any) { owners.update { it - engine } }
}
