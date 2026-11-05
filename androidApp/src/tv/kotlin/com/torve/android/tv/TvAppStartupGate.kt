package com.torve.android.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.torve.android.R
import com.torve.android.ui.theme.Amber
import com.torve.android.ui.theme.Obsidian
import com.torve.android.ui.theme.Snow
import kotlinx.coroutines.delay

/** Prepare and measure the real interface without exposing its menu or input. */
@Composable
internal fun TvAppStartupGate(
    ready: Boolean,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    slowLoadingDelayMs: Long = 20_000,
    content: @Composable (visible: Boolean) -> Unit,
) {
    var revealed by remember { mutableStateOf(ready) }
    LaunchedEffect(ready) { if (ready) { withFrameNanos { }; revealed = true } }
    Box(Modifier.fillMaxSize().background(Obsidian)) {
        Box(Modifier.fillMaxSize()
            .graphicsLayer { alpha = if (revealed) 1f else 0f }
            .then(if (revealed) Modifier else Modifier.clearAndSetSemantics { })
            .onPreviewKeyEvent { !revealed && it.key != Key.Back }) {
            content(revealed)
        }
        if (!revealed) TvAppLoadingScreen(onRetry, onCancel, slowLoadingDelayMs)
    }
}

@Composable
internal fun TvAppLoadingScreen(
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    slowLoadingDelayMs: Long = 20_000,
) {
    var slow by remember { mutableStateOf(false) }
    val retry = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(slowLoadingDelayMs); slow = true }
    LaunchedEffect(slow) {
        if (slow) { withFrameNanos { }; runCatching { retry.requestFocus() } }
    }
    Box(Modifier.fillMaxSize().background(Obsidian).testTag("tv_app_loading")
        .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } },
        contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp)) {
            Text("TORVE", color = Snow, fontSize = 36.sp, fontWeight = FontWeight.Bold, letterSpacing = 5.sp)
            CircularProgressIndicator(Modifier.size(40.dp), color = Amber)
            Text(stringResource(R.string.common_loading), color = Snow, style = MaterialTheme.typography.bodyLarge)
            if (slow) Button(onClick = onRetry, modifier = Modifier.focusRequester(retry).testTag("tv_app_startup_retry")) {
                Text(stringResource(R.string.common_retry))
            }
        }
    }
    BackHandler(onBack = onCancel)
}
