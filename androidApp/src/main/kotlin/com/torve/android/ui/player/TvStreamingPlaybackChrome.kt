package com.torve.android.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import com.torve.android.R
import com.torve.android.player.PlaybackRuntimeInfo
import com.torve.android.tv.settings.rememberTvReduceMotionPreference
import com.torve.android.ui.theme.AmberLight
import kotlinx.coroutines.launch

internal data class TvStreamingAction(
    val id: String,
    val label: String,
    val value: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
)

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
internal fun TvStreamingPlaybackChrome(
    title: String,
    runtime: PlaybackRuntimeInfo?,
    actions: List<TvStreamingAction>,
    focusCoordinator: PlaybackFocusCoordinator,
    onInteraction: () -> Unit,
    timeline: @Composable () -> Unit,
) {
    val reduceMotion = rememberTvReduceMotionPreference()
    val opacity = remember { Animatable(if (reduceMotion) 1f else 0f) }
    LaunchedEffect(reduceMotion) {
        if (reduceMotion) opacity.snapTo(1f) else opacity.animateTo(1f, tween(160))
    }
    val ids = actions.map { it.id }
    val requesters = remember(ids) { ids.associateWith { FocusRequester() } }
    RegisterFocusRegion(focusCoordinator, PlaybackFocusRegion.TransportControls) { preferred ->
        val requester = requesters[preferred] ?: requesters.getValue("play")
        runCatching { requester.requestFocus(); true }.getOrDefault(false)
    }

    BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { alpha = opacity.value }) {
        val tileWidth = when {
            maxWidth < 900.dp -> 82.dp
            maxWidth < 1_300.dp -> 92.dp
            else -> 102.dp
        }
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .62f), Color.Transparent)))
                .statusBarsPadding().padding(start = 28.dp, end = 28.dp, top = 14.dp, bottom = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(title, Modifier.weight(1f), color = Color.White, maxLines = 1,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            if (runtime != null) TvPlaybackFormatBadges(runtime)
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .58f))))
                .navigationBarsPadding().padding(top = 18.dp, bottom = 14.dp),
        ) {
            timeline()
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                actions.forEachIndexed { index, action ->
                    val reveal = remember(action.id) { BringIntoViewRequester() }
                    val scope = rememberCoroutineScope()
                    val shape = RoundedCornerShape(12.dp)
                    Surface(
                        onClick = action.onClick,
                        modifier = Modifier.width(tileWidth).height((tileWidth.value * .88f).dp)
                            .testTag("tv_streaming_${action.id}")
                            .bringIntoViewRequester(reveal).focusRequester(requesters.getValue(action.id))
                            .focusProperties {
                                left = ids.getOrNull(index - 1)?.let(requesters::getValue) ?: FocusRequester.Cancel
                                right = ids.getOrNull(index + 1)?.let(requesters::getValue) ?: FocusRequester.Cancel
                            }
                            .onFocusChanged {
                                if (it.isFocused) {
                                    focusCoordinator.reportFocusedRegion(PlaybackFocusRegion.TransportControls, action.id)
                                    onInteraction()
                                    scope.launch { reveal.bringIntoView() }
                                }
                            },
                        shape = ClickableSurfaceDefaults.shape(shape),
                        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = Color.White.copy(alpha = .08f),
                            focusedContainerColor = Color.White.copy(alpha = .13f),
                        ),
                        border = ClickableSurfaceDefaults.border(
                            border = Border(androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = .30f)), shape = shape),
                            focusedBorder = Border(androidx.compose.foundation.BorderStroke(2.dp, AmberLight), shape = shape),
                        ),
                    ) {
                        Column(
                            Modifier.fillMaxSize().padding(horizontal = 5.dp, vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                        ) {
                            Icon(action.icon, null, Modifier.size(21.dp), tint = Color.White)
                            Text(action.label, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            Text(action.value, color = Color.White.copy(alpha = .85f), maxLines = 1,
                                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TvPlaybackFormatBadges(runtime: PlaybackRuntimeInfo) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        runtime.resolutionLabel?.let { dimensions ->
            val is4k = dimensions.substringBefore('x').toIntOrNull()?.let { it in 3800..4096 } == true
            if (is4k) VideoFormatArtwork("4K", "UHD") else FormatBadge(dimensions.replace("x", " × "), null, null)
        }
        runtime.videoDynamicRange?.let { range ->
            if (range == "HDR10") VideoFormatArtwork("HDR", "10", highlightSuffix = true)
            else FormatBadge(range, null, null)
        }
        val codec = runtime.audioCodec ?: runtime.selectedAudioTrack?.formatHint
        if (!codec.isNullOrBlank()) {
            val normalized = codec.lowercase()
            val label = when (normalized) {
                "audio/eac3", "eac3", "ec-3" -> "Dolby Digital Plus"
                "audio/eac3-joc", "eac3-joc" -> "Dolby Atmos"
                "audio/ac3", "ac3", "ac-3" -> "Dolby Digital"
                "audio/true-hd", "truehd" -> "Dolby TrueHD"
                "audio/vnd.dts", "dts" -> "DTS Digital Surround"
                "audio/vnd.dts.hd", "dts-hd" -> "DTS-HD"
                "audio/mp4a-latm", "audio/aac", "aac" -> "AAC"
                "audio/flac", "flac" -> "FLAC"
                "audio/opus", "opus" -> "Opus"
                "audio/raw", "pcm" -> "PCM"
                else -> codec.removePrefix("audio/").uppercase()
            }
            val logo = when (label) {
                "Dolby Digital Plus" -> R.drawable.tv_dolby_digital_plus
                "DTS Digital Surround" -> R.drawable.tv_dts_digital_surround
                else -> null
            }
            val channels = when (val count = runtime.audioChannelCount ?: runtime.selectedAudioTrack?.channelCount) {
                1 -> "1.0"
                2 -> "2.0"
                6 -> "5.1"
                8 -> "7.1"
                else -> count?.takeIf { it > 0 }?.let { "$it ch" }
            }
            FormatBadge(label, channels, logo)
        }
    }
}

@Composable
private fun VideoFormatArtwork(label: String, suffix: String, highlightSuffix: Boolean = false) {
    val shape = RoundedCornerShape(6.dp)
    Row(
        Modifier.background(Brush.horizontalGradient(listOf(Color(0xDB33433A), Color(0xD91B241F))), shape)
            .border(1.dp, Color.White.copy(alpha = .24f), shape).padding(horizontal = 7.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        Text(
            suffix,
            modifier = if (highlightSuffix) Modifier.background(Color(0xFFE2ECDC), RoundedCornerShape(2.dp))
                .padding(horizontal = 3.dp) else Modifier,
            color = if (highlightSuffix) Color(0xFF17241D) else Color.White,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun FormatBadge(label: String, detail: String?, logo: Int?) {
    val shape = RoundedCornerShape(6.dp)
    val foreground = if (logo == null) Color.White else Color(0xFF1E2621)
    Row(
        Modifier.background(if (logo == null) Color(0xA61B241F) else Color(0xEBF5F7EF), shape)
            .border(1.dp, Color.White.copy(alpha = .24f), shape).padding(horizontal = 7.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (logo != null) {
            val width = if (logo == R.drawable.tv_dolby_digital_plus) 73.dp else 46.dp
            Image(painterResource(logo), label, Modifier.size(width, 17.dp))
        } else {
            Text(label, color = foreground, maxLines = 1, style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold)
        }
        if (detail != null) Text(detail, color = foreground, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

@Composable
internal fun BoxScope.TvAudioSyncControls(
    draft: androidx.compose.runtime.MutableIntState,
    onPreview: (Int) -> Unit,
    onDone: () -> Unit,
) {
    // Only the strip observes repeated D-pad changes. Commit preferences once on Save or Back.
    // Use the latest value even if multiple repeats arrive within one frame.
    fun step(delta: Int) {
        val next = (draft.intValue + delta).coerceIn(-2000, 2000)
        if (next != draft.intValue) {
            draft.intValue = next
            onPreview(next)
        }
    }
    TvStreamingSyncBar(
        title = androidx.compose.ui.res.stringResource(com.torve.android.R.string.player_audio_delay),
        value = draft.intValue,
        doneLabel = androidx.compose.ui.res.stringResource(com.torve.android.R.string.common_save),
        onStep = ::step,
        onDone = onDone,
    )
}

@Composable
internal fun BoxScope.TvStreamingSyncBar(
    title: String,
    value: Int,
    doneLabel: String,
    onStep: (Int) -> Unit,
    onDone: () -> Unit,
) {
    val requester = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var confirmPressed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        requester.requestFocus()
    }
    val shape = RoundedCornerShape(14.dp)
    val display = when {
        value > 0 -> "+$value ms"
        value < 0 -> "−${-value} ms"
        else -> "0 ms"
    }
    Row(
        Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(24.dp)
            .testTag("tv_delay_strip").focusRequester(requester)
            .onFocusChanged {
                focused = it.isFocused
                if (!it.isFocused) confirmPressed = false
            }
            .onPreviewKeyEvent { event ->
                if (event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter) {
                    when (event.type) {
                        KeyEventType.KeyDown -> if (event.nativeKeyEvent.repeatCount == 0) confirmPressed = true
                        KeyEventType.KeyUp -> if (confirmPressed) {
                            confirmPressed = false
                            onDone()
                        }
                    }
                    return@onPreviewKeyEvent true
                }
                val adjustment = when (event.key) {
                    Key.DirectionLeft -> -50
                    Key.DirectionRight -> 50
                    else -> return@onPreviewKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) onStep(adjustment)
                true
            }
            .background(Color(0xAD17231B), shape)
            .border(1.dp, if (focused) AmberLight else Color.White.copy(alpha = .24f), shape)
            .clickable(onClick = onDone)
            .padding(horizontal = 13.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, color = Color.White, style = MaterialTheme.typography.labelLarge)
        Box(Modifier.width(100.dp), contentAlignment = Alignment.Center) {
            Text("‹  $display  ›", Modifier.testTag("tv_delay_value").semantics { stateDescription = display },
                color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        }
        Icon(Icons.Default.Check, doneLabel, Modifier.size(17.dp), tint = AmberLight)
        Text("OK", color = Color.White, style = MaterialTheme.typography.labelMedium)
    }
}
