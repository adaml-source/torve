package com.torve.android.tv.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.torve.android.tv.settings.rememberTvSynopsisScrollPreference
import kotlinx.coroutines.delay

internal const val TV_SYNOPSIS_LINES = 4

/** Only the text moves. The D-pad and the parent scroll position stay with the poster. */
@Composable
internal fun TvScrollingSynopsis(
    identity: String,
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    lines: Int = TV_SYNOPSIS_LINES,
) {
    // Text has its own reading preference. Keep respecting the system animation
    // setting so a disabled animator cannot jump straight to the last line.
    val animationsEnabled = android.os.Build.VERSION.SDK_INT < 26 ||
        android.animation.ValueAnimator.areAnimatorsEnabled()
    if (!rememberTvSynopsisScrollPreference() || !animationsEnabled) {
        Text(text, modifier, style = style, color = color, maxLines = lines, overflow = TextOverflow.Ellipsis)
        return
    }

    val density = LocalDensity.current
    val lineHeight = with(density) { style.lineHeight.toDp() }
    val linePixels = with(density) { lineHeight.toPx().coerceAtLeast(1f) }
    // A recycled card must start at the beginning even for two identical descriptions.
    val scroll = remember(identity, text, lines, linePixels) { ScrollState(0) }
    Text(
        text = text, style = style, color = color,
        modifier = modifier.heightIn(max = lineHeight * lines).verticalScroll(scroll, enabled = false),
    )
    val overflow = scroll.maxValue
    // Before measurement ScrollState reports Int.MAX_VALUE. Ignore rounding at the last pixel.
    if (overflow <= 1 || overflow == Int.MAX_VALUE) return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, scroll, overflow) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val duration = (overflow / linePixels * 2_800f).toInt().coerceAtLeast(1_500)
            while (true) {
                scroll.scrollTo(0)
                delay(3_500)
                scroll.animateScrollTo(overflow, tween(durationMillis = duration, easing = LinearEasing))
                delay(4_000)
            }
        }
    }
}
