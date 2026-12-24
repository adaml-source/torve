package com.torve.android.ui.player

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MobileSeekSlider(
    value: Float,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    var thumbWidth by remember { mutableIntStateOf(0) }
    val direction = LocalLayoutDirection.current
    val commit by rememberUpdatedState<(Float) -> Unit> { fraction ->
        if (enabled) {
            onValueChange(fraction)
            onValueChangeFinished()
        }
    }
    Slider(
        value = value,
        enabled = enabled,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        interactionSource = interactions,
        thumb = {
            SliderDefaults.Thumb(interactions, enabled = enabled, modifier = Modifier.onSizeChanged { thumbWidth = it.width })
        },
        modifier = modifier.pointerInput(direction) {
            detectMobileSeekTaps(direction, { thumbWidth }) { commit(it) }
        },
    )
}

// Material 1.3.1 can dispatch a tap before its press coroutine has stored the down position.
// Only consume a successful tap's up event. Material still handles drags, keys and accessibility.
internal suspend fun PointerInputScope.detectMobileSeekTaps(
    direction: LayoutDirection,
    thumbWidth: () -> Int,
    commit: (Float) -> Unit,
) = awaitEachGesture {
    val down = awaitFirstDown(pass = PointerEventPass.Initial)
    val thumb = thumbWidth()
    val width = size.width - thumb
    val up = waitForUpOrCancellation(PointerEventPass.Initial) ?: return@awaitEachGesture
    // Even an ambiguous handoff must not fall through to Material's stale tap offset.
    up.consume()
    if (width <= 0 || up.id != down.id) return@awaitEachGesture
    val fraction = ((down.position.x - thumb / 2f) / width).coerceIn(0f, 1f)
    commit(if (direction == LayoutDirection.Rtl) 1f - fraction else fraction)
}
