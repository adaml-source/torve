package com.torve.android.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect

/**
 * Back normally acts on release, because holding it opens the app controls. Screens that only
 * step back visually can answer the press itself; holding Back still opens the controls.
 * Main thread only.
 */
internal object ImmediateBack {
    private var action: (() -> Unit)? = null

    fun set(value: () -> Unit) { action = value }
    fun clear(value: () -> Unit) { if (action === value) action = null }
    fun press(): Boolean = action?.let { it(); true } ?: false
}

@Composable
internal fun ImmediateBackHandler(enabled: Boolean, onPress: () -> Unit) {
    if (!enabled) return
    DisposableEffect(Unit) {
        val action = { onPress() }
        ImmediateBack.set(action)
        onDispose { ImmediateBack.clear(action) }
    }
}
