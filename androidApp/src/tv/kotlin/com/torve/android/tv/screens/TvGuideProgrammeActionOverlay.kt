package com.torve.android.tv.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import com.torve.android.tv.components.tvSettingsLabel as localizedUiText
import com.torve.domain.model.Channel
import com.torve.domain.model.EpgProgramme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
internal fun TvGuideProgrammeActionOverlay(
    channel: Channel,
    programme: EpgProgramme?,
    canStartFromBeginning: Boolean,
    onWatchLive: () -> Unit,
    onStartFromBeginning: () -> Unit,
    onRecord: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    isFavorite: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    onSearchChannels: (() -> Unit)? = null,
    currentProgramme: EpgProgramme? = null,
    muted: Boolean = false,
    onToggleMute: (() -> Unit)? = null,
) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        val first = remember { FocusRequester() }
        val display = remember(channel) { tvChannelPresentation(channel) }
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(channel, programme) {
            first.requestFocus()
            while (true) {
                delay(60_000L - System.currentTimeMillis() % 60_000L)
                now = System.currentTimeMillis()
            }
        }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(.18f)).onPreviewKeyEvent {
            when (it.key) {
                Key.Menu, Key.DirectionLeft -> { if (it.type == KeyEventType.KeyDown) onDismiss(); true }
                Key.DirectionRight -> true
                else -> false
            }
        }, contentAlignment = Alignment.CenterEnd) {
            Column(Modifier.fillMaxHeight().fillMaxWidth(.39f).background(Color(0xFF13161C))
                .padding(horizontal = 32.dp, vertical = 22.dp).focusGroup().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    LiveLogo(channel, display.title)
                    LiveText(display.title, 15, bold = true)
                }
                Spacer(Modifier.height(9.dp))
                if (programme != null) {
                    val date = remember { SimpleDateFormat("EEE d MMM", Locale.getDefault()) }
                    val day = date.format(Date(programme.startTime))
                    LiveText((if (day == date.format(Date(now))) localizedUiText("Today") else day) +
                        "  ·  " + programme.rangeLabel(), 13, liveGray)
                    LiveText(programme.title, 22, bold = true, lines = 2)
                    LiveText(localizedUiText(programme.relativeTime(now)), 14, liveGold)
                } else {
                    LiveText(display.detail ?: localizedUiText("No listings"), 16, lines = 2)
                }
                Box(Modifier.padding(vertical = 8.dp).height(1.dp).fillMaxWidth().background(liveRule))
                if (currentProgramme != null && currentProgramme != programme && now in currentProgramme.startTime until currentProgramme.endTime) {
                    LiveText(localizedUiText("On now") + "  ·  " + currentProgramme.rangeLabel(), 12, liveGray)
                    LiveText(currentProgramme.title, 16, bold = true, lines = 2)
                }
                Spacer(Modifier.height(4.dp))
                if (canStartFromBeginning) GuideActionButton(localizedUiText(
                    if (programme != null && programme.endTime <= now) "Play replay" else "Start from beginning"),
                    Icons.Default.Replay, Modifier.focusRequester(first), onStartFromBeginning)
                GuideActionButton(localizedUiText("Watch " + display.title + " live"), Icons.Default.PlayArrow,
                    if (canStartFromBeginning) Modifier else Modifier.focusRequester(first), onWatchLive)
                onRecord?.let { GuideActionButton(localizedUiText("Record"), Icons.Default.RadioButtonChecked, Modifier, it) }
                onToggleFavorite?.let {
                    GuideActionButton(localizedUiText(if (isFavorite) "Remove from Favorites" else "Add channel to favorites"),
                        if (isFavorite) Icons.Default.Star else Icons.Default.StarBorder, Modifier, it)
                }
                onToggleMute?.let {
                    GuideActionButton(localizedUiText(if (muted) "Unmute previews" else "Mute previews"),
                        if (muted) Icons.Default.VolumeUp else Icons.Default.VolumeOff, Modifier, it)
                }
                onSearchChannels?.let { GuideActionButton(localizedUiText("Search channels"), Icons.Default.Search, Modifier, it) }
                programme?.description?.takeIf(String::isNotBlank)?.let { LiveText(it, 12, liveGray, lines = 3) }
                GuideActionButton(localizedUiText("Back to guide"), Icons.Default.ArrowBack, Modifier, onDismiss)
            }
        }
    }
}

@Composable
private fun GuideActionButton(label: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    var focus by remember { mutableStateOf(false) }
    val color = if (focus) liveBase else Color.White
    Row(modifier.fillMaxWidth().height(40.dp).onFocusChanged { focus = it.isFocused }
        .background(if (focus) liveGold else Color.Transparent, RoundedCornerShape(6.dp))
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, null, Modifier.size(17.dp), color)
        LiveText(label, 14, color, bold = focus)
    }
}
