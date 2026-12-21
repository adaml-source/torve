package com.torve.android.ui.player

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.torve.android.player.ExoPlayerEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale

@OptIn(UnstableApi::class)
@Composable
internal fun MonitorPlexQuality(session: PlexQualitySession, engine: ExoPlayerEngine, allowed: () -> Boolean,
    reduce: (Int) -> Unit, restore: () -> Unit) {
    val view = LocalView.current
    val canSwitch by rememberUpdatedState(allowed)
    val onReduce by rememberUpdatedState(reduce)
    val onRestore by rememberUpdatedState(restore)
    LaunchedEffect(session, session.active) {
        var frames = -1
        var output = false
        var recoveringSince: Long? = null
        session.lastVideoPosition = null
        while (isActive) {
            delay(500)
            val player = engine.getExoPlayer() ?: continue
            val now = SystemClock.elapsedRealtime()
            val ready = player.playbackState == Player.STATE_READY
            val busy = player.playbackState == Player.STATE_BUFFERING
            val count = player.videoDecoderCounters?.renderedOutputBufferCount
            val fresh = if (count != null) count > 0 && count != frames else ready && engine.state.isVideoReady
            frames = count ?: -1
            // A paused item may render its only frame during buffering, before READY.
            if (ready && (fresh || (!output && engine.state.isVideoReady))) {
                output = true
                session.lastVideoPosition = player.currentPosition
                session.confirmed()
            }
            val foreground = view.isShown && view.windowVisibility == android.view.View.VISIBLE && canSwitch()
            if (!foreground || !session.switching) recoveringSince = null
            else if (now - (recoveringSince ?: now.also { recoveringSince = it }) >= 18_000) {
                onRestore()
                continue
            }
            session.stalled = foreground && player.playWhenReady && !player.isPlaybackSuppressedForQuality() &&
                !session.switching && (busy || (ready && !fresh)) &&
                (player.duration <= 0 || player.duration - player.currentPosition > 3_000)
            if (!foreground) session.lastVideoPosition = null
            val lower = session.policy.stalled(now, session.autoReduce, session.stalled, output)
            if (lower != null && session.pending == null) onReduce(lower)
        }
    }
}

private fun Player.isPlaybackSuppressedForQuality() = playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE

@Composable
internal fun PlexQualityDialog(session: PlexQualitySession, isTv: Boolean, sameOwner: () -> Boolean,
    choose: (height: Int, locked: Boolean) -> Unit, dismiss: () -> Unit) {
    val context = LocalContext.current
    val initialFocus = remember { FocusRequester() }
    val gold = Color(0xffffcc56)
    Dialog(onDismissRequest = dismiss) {
        Column(Modifier.widthIn(max = 430.dp).fillMaxWidth().background(Color(0xff19191c), RoundedCornerShape(22.dp))
            .verticalScroll(rememberScrollState()).padding(18.dp).testTag("plex_quality"),
            verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("Playback quality", style = MaterialTheme.typography.titleLarge, color = Color.White)
            Text("Plex  ·  ${session.current.display}", style = MaterialTheme.typography.bodyMedium, color = gold)
            val options = listOf(null) + session.plan.options
            options.forEach { option ->
                val height = option?.height ?: session.plan.initialHeight
                val checked = if (option == null) !session.active.locked else session.active.locked && height == session.active.height
                val label = option?.display ?: "Automatic"
                val detail = when {
                    option == null -> "Starts at " + session.plan.options.first { it.height == height }.display
                    else -> listOfNotNull(
                        "Playing".takeIf { height == session.active.height },
                        if (option.transcoded) "Plex conversion" else "Original file",
                        option.bitrateKbps.takeIf { it > 0 }?.let { String.format(Locale.getDefault(), "%.1f Mbps", it / 1000.0) },
                    ).joinToString(" · ")
                }
                QualityRow(label, detail, checked, if (checked) Modifier.focusRequester(initialFocus) else Modifier) {
                    if (session.pending == null && !session.switching && sameOwner()) choose(height, option != null)
                }
            }
            HorizontalDivider(color = Color.White.copy(alpha = 0.1f))
            QualityRow("Reduce quality when buffering", if (session.autoReduce) "On · Automatic only" else "Off",
                session.autoReduce, Modifier) {
                if (sameOwner()) {
                    session.autoReduce = !session.autoReduce
                    PlexAutoReduction.write(context, session.owner, session.autoReduce)
                }
            }
            val status = when {
                session.pending != null -> "Checking the Plex stream…"
                session.switching -> "Opening ${session.current.display}…"
                else -> session.notice ?: "Choosing a quality locks it for this video. Conversion requires Plex server support."
            }
            Text(status, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = .8f))
            TextButton(onClick = dismiss, modifier = Modifier.align(Alignment.End)) { Text("Done", color = gold) }
        }
        LaunchedEffect(Unit) { if (isTv) initialFocus.requestFocus() }
    }
}

@Composable
private fun QualityRow(label: String, detail: String, checked: Boolean, modifier: Modifier, click: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val gold = Color(0xffffcc56)
    val ink = if (focused) Color.Black else Color.White
    TextButton(onClick = click, shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp).onFocusChanged { focused = it.hasFocus }
            .semantics { selected = checked },
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
        colors = ButtonDefaults.textButtonColors(containerColor = if (focused) gold else Color.White.copy(alpha = if (checked) .13f else .05f))) {
        Column(Modifier.weight(1f)) {
            Text(label, color = ink, style = MaterialTheme.typography.titleSmall)
            Text(detail, color = ink.copy(alpha = .76f), style = MaterialTheme.typography.bodySmall)
        }
        if (checked) Text("✓", color = if (focused) Color.Black else gold)
    }
}
