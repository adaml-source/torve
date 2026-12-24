package com.torve.android.ui.player

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.torve.android.util.findActivity

/** Scoped to one player, including stream changes and periods with no visible controls. */
internal class MobilePlaybackOrientation(
    private val phone: Boolean,
    private val original: Int,
    private val request: (Int) -> Unit,
) {
    var locked by mutableStateOf(false)
        private set
    private var rotatingFrom: Int? = null
    private val unlocked = if (phone) ActivityInfo.SCREEN_ORIENTATION_FULL_USER else original

    fun enter() {
        if (phone) request(unlocked)
    }

    fun changeLock(value: Boolean) {
        rotatingFrom = null
        locked = value
        // LOCKED preserves the physical direction, including reverse landscape.
        request(if (value) ActivityInfo.SCREEN_ORIENTATION_LOCKED else unlocked)
    }

    fun rotate(current: Int) {
        if (locked || !phone) return
        rotatingFrom = current
        request(
            if (current == Configuration.ORIENTATION_LANDSCAPE) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
        )
    }

    fun onOrientationChanged(current: Int) {
        val from = rotatingFrom ?: return
        if (locked || current == from) return
        rotatingFrom = null
        request(unlocked)
    }

    fun exit() {
        rotatingFrom = null
        if (phone || locked) request(original)
    }
}

@Composable
internal fun rememberMobilePlaybackOrientation(isTv: Boolean, phone: Boolean): MobilePlaybackOrientation? {
    if (isTv) return null
    val activity = LocalContext.current.findActivity() ?: return null
    val original = remember(activity) { activity.requestedOrientation }
    val control = remember(activity, phone) {
        MobilePlaybackOrientation(phone, original) { activity.requestedOrientation = it }
    }
    DisposableEffect(control) {
        control.enter()
        onDispose { control.exit() }
    }
    val orientation = LocalConfiguration.current.orientation
    LaunchedEffect(control, orientation) { control.onOrientationChanged(orientation) }
    return control
}
