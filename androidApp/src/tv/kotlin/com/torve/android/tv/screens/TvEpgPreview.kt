package com.torve.android.tv.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import coil3.compose.AsyncImage
import com.torve.android.player.TorvePlayerView
import com.torve.android.player.clearPlayerSafely
import com.torve.android.player.setPlayerSafely
import com.torve.android.tv.components.tvSettingsLabel as localizedUiText
import com.torve.android.ui.player.ActivePlaybackState
import com.torve.domain.model.EnrichedChannel
import com.torve.domain.model.EpgProgramme
import com.torve.presentation.channels.EpgState

@Composable
internal fun TvEpgPreviewPanel(
    focusedChannel: EnrichedChannel?,
    focusedProgramme: EpgProgramme?,
    isActive: Boolean,
    epgState: EpgState,
    groupName: String,
    count: Int,
    now: Long,
    preview: Boolean,
    muted: Boolean,
    tuner: GuideTuner,
) {
    val channel = focusedChannel?.channel ?: return
    val display = remember(channel) { tvChannelPresentation(channel) }
    val entry = focusedProgramme
    val player = if (isActive && ActivePlaybackState.isLiveSession) ActivePlaybackState.retainedLivePlayer() else null
    val art = entry?.iconUrl?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
    val onNow = focusedChannel.currentProgramme
    val upcoming = entry != null && entry.startTime > now
    val other = if (upcoming) onNow else focusedChannel.nextProgramme
    val title = entry?.title.orEmpty()
    val episode = remember(title) { Regex("""^(.+?)\s+\((\d+)\)\s+[-–]\s+(.+)$""").matchEntire(title) }
    val description = when {
        upcoming && onNow != null && (preview || art != null) -> localizedUiText("On now") + "  ·  " + onNow.title
        entry != null -> entry.subTitle?.takeIf(String::isNotBlank) ?: entry.description?.takeIf(String::isNotBlank)
            ?: episode?.let { "(" + it.groupValues[2] + ") · " + it.groupValues[3] }
            ?: entry.category ?: display.detail.orEmpty()
        display.detail != null -> display.detail
        else -> localizedUiText(when (epgState) {
            EpgState.NotConfigured -> "Programme guide not configured"
            EpgState.Loading -> "Updating programme guide…"
            is EpgState.Error -> "Guide unavailable. Retry in More."
            is EpgState.Loaded -> "No programme times for this channel. Press OK to watch live."
        })
    }
    val session = ActivePlaybackState.session
    val canTune = preview && isActive && session == null && display.status != TvChannelEventStatus.FINISHED
    val hasPlayer = player != null && session?.url?.substringBefore('|') == channel.url.substringBefore('|')
    Box(Modifier.fillMaxWidth().height(100.dp)) {
        val backdrop = Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(.45f)
        var loaded by remember(art) { mutableStateOf(false) }
        if (player != null && hasPlayer) {
            GuideBackdrop(backdrop) {
                AndroidView(factory = { TorvePlayerView(it).apply {
                    useController = false
                    resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                } },
                    update = { it.setPlayerSafely(player, "tv_iptv_retained_preview_update") },
                    onRelease = { it.clearPlayerSafely("tv_iptv_retained_preview_release") },
                    modifier = Modifier.fillMaxSize())
            }
        } else {
            if (art != null) GuideBackdrop(backdrop) {
                key(art) {
                    AsyncImage(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                        onSuccess = { loaded = true }, onError = { loaded = false })
                }
            }
            if (!loaded && other != null && other != entry && !(upcoming && canTune)) {
                Column(Modifier.align(Alignment.CenterEnd).fillMaxWidth(.31f).padding(end = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    LiveText(localizedUiText(if (upcoming) "On now" else "Up next"), 12, liveGray)
                    LiveText(other.title, 17, bold = true)
                    LiveText(other.rangeLabel(), 13, liveGray)
                }
            }
        }
        if (canTune) LiveGuidePreview(channel, muted, tuner, backdrop)
        Column(Modifier.align(Alignment.CenterStart).padding(start = 32.dp).fillMaxWidth(if (loaded || canTune || hasPlayer) .56f else .65f),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LiveText(if (entry == null) groupName else display.title, 13, liveGold, Modifier.widthIn(max = 230.dp), bold = true)
                LiveText(if (entry == null) "$count " + localizedUiText("channels") else entry.rangeLabel(), 13)
                if (entry != null) LiveText(localizedUiText(entry.relativeTime(now)), 13, liveGray)
            }
            LiveText(episode?.groupValues?.get(1) ?: title.ifBlank { display.title }, 24, bold = true,
                lines = if (description.isBlank()) 2 else 1)
            if (description.isNotBlank()) LiveText(description, 13, Color(0xFFDFE1E5))
        }
    }
}
