@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.torve.android.tv.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.torve.android.remote.TorveRemoteDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import com.torve.android.R
import com.torve.android.tv.components.tvSettingsLabel
import com.torve.android.ui.community.parityLabel
import com.torve.android.ui.detail.PlexPlaybackSelection

internal val DetailGold = Color(0xFFFFCF5E)
internal val DetailInk = Color(0xFF0B0D12)
internal val DetailMuted = Color(0xFFBCC1CD)
internal val DetailFocus = Color(0xFF30291D)

internal data class DetailChoice(
    val label: String,
    val detail: String? = null,
    val icon: ImageVector? = null,
    val checked: Boolean = false,
    val groupStart: Boolean = false,
    val tag: String = "",
    val select: () -> Unit,
)

@Composable
internal fun DetailDrawer(
    heading: String,
    subtitle: String,
    choices: List<DetailChoice>,
    note: String? = null,
    close: () -> Unit,
) {
    if (choices.isEmpty()) {
        LaunchedEffect(Unit) { close() }
        return
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val targets = remember(choices.size) { List(choices.size) { FocusRequester() } }
        val checked = choices.indexOfFirst { it.checked }.coerceAtLeast(0)
        LaunchedEffect(targets) {
            withFrameNanos { }
            targets[checked].requestFocus()
        }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(.24f)), contentAlignment = Alignment.CenterEnd) {
            Column(Modifier.fillMaxHeight().fillMaxWidth(.39f).background(Color(0xff161920))
                .padding(start = 19.dp, end = 19.dp, top = 29.dp, bottom = 16.dp)) {
                Text(heading, Modifier.padding(horizontal = 10.dp), fontSize = 24.sp, lineHeight = 28.sp,
                    fontWeight = FontWeight.Medium, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(subtitle, Modifier.padding(horizontal = 10.dp, vertical = 7.dp), fontSize = 14.sp,
                    color = DetailMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                DetailDivider()
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                    choices.forEachIndexed { index, choice ->
                        if (choice.groupStart && index > 0) DetailDivider()
                        var focus by remember { mutableStateOf(false) }
                        val tone = if (focus) DetailGold else Color.White
                        val corner = RoundedCornerShape(7.dp)
                        Row(Modifier.fillMaxWidth().heightIn(min = 45.dp)
                            .then(if (choice.tag.isNotEmpty()) Modifier.testTag(choice.tag) else Modifier)
                            .focusRequester(targets[index])
                            .focusProperties {
                                up = targets.getOrNull(index - 1) ?: FocusRequester.Cancel
                                down = targets.getOrNull(index + 1) ?: FocusRequester.Cancel
                                left = FocusRequester.Cancel
                                right = FocusRequester.Cancel
                            }
                            .onFocusChanged { focus = it.isFocused }
                            .background(if (focus) DetailFocus else Color.Transparent, corner)
                            .border(1.5.dp, if (focus) DetailGold else Color.Transparent, corner)
                            .semantics { if (choice.checked) selected = true }
                            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) {
                                close()
                                choice.select()
                            }.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            choice.icon?.let { Icon(it, null, Modifier.size(16.dp), tint = if (focus) tone else DetailMuted) }
                            Column(Modifier.weight(1f)) {
                                Text(choice.label, fontSize = 15.sp, lineHeight = 19.sp, color = tone,
                                    maxLines = 3, overflow = TextOverflow.Ellipsis)
                                choice.detail?.takeIf(String::isNotBlank)?.let {
                                    Text(it, fontSize = 12.sp, lineHeight = 16.sp, color = DetailMuted,
                                        maxLines = 3, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (choice.checked) Icon(Icons.Rounded.Check, null, Modifier.size(18.dp), tint = DetailGold)
                        }
                        Spacer(Modifier.height(2.dp))
                    }
                    if (note != null) {
                        Text(note, Modifier.padding(12.dp), fontSize = 13.sp, lineHeight = 18.sp, color = DetailMuted)
                    }
                }
                DetailDivider()
                Row(Modifier.padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(25.dp)) {
                    RemoteHint("OK", tvSettingsLabel("Select"))
                    RemoteHint(stringResource(R.string.common_back), stringResource(R.string.common_close))
                }
            }
        }
    }
}

@Composable
private fun DetailDivider() {
    Spacer(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp).height(1.dp).background(Color.White.copy(.1f)))
}

@Composable
internal fun RemoteHint(key: String, action: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(key, color = Color.White, fontSize = 11.sp, lineHeight = 14.sp,
            modifier = Modifier.background(Color(0xff272a33), RoundedCornerShape(3.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
        Text(action, color = DetailMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun DetailSelector(
    label: String, icon: ImageVector?, modifier: Modifier = Modifier,
    onFocus: (Boolean) -> Unit = {}, onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val color = if (focused) DetailGold else Color(0xffe6e8ed)
    val corner = RoundedCornerShape(6.dp)
    Row(modifier.heightIn(min = 32.dp)
        .onFocusChanged { focused = it.isFocused; onFocus(focused) }
        .background(if (focused) DetailFocus else Color.Transparent, corner)
        .border(1.5.dp, if (focused) DetailGold else Color.Transparent, corner)
        .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClick)
        .padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        icon?.let { Icon(it, null, Modifier.size(15.dp), tint = color) }
        Text(label, Modifier.weight(1f, fill = false), color = color, fontSize = 13.sp,
            lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(14.dp), tint = color)
    }
}

@Composable
internal fun DetailPlaybackRow(
    selection: PlexPlaybackSelection,
    title: String,
    first: FocusRequester,
    last: FocusRequester,
    onLastFocus: (Boolean) -> Unit,
    onContentFocused: (FocusRequester) -> Unit,
    chooseSource: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = selection.source ?: return
    val audio = source.audioOptions
    val subs = source.subtitleOptions
    val default = parityLabel("Default")
    val off = parityLabel("Off")
    val audioLabel = stringResource(R.string.player_audio)
    val subsLabel = stringResource(R.string.player_subtitles)
    val titles = listOf(stringResource(R.string.fire_video_version), audioLabel, subsLabel)
    val audioText = audio.find { it.id == selection.audioId }?.title ?: default
    val subText = if (selection.subtitleId == "off") off else subs.find { it.id == selection.subtitleId }?.title ?: default
    val versions = remember(selection.sources) { selection.sources.map { detailVersion(it.sourceLabel) } }
    val fields = buildList {
        add(0)
        if (audio.isNotEmpty()) add(1)
        if (subs.isNotEmpty()) add(2)
    }
    val requesters = remember { List(3) { FocusRequester() } }
    var picker by remember(selection, source) { mutableStateOf<Int?>(null) }
    Row(modifier.fillMaxWidth().focusGroup(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        fields.forEachIndexed { index, field ->
            if (index > 0) Spacer(Modifier.width(1.dp).height(13.dp).background(Color.White.copy(.22f)))
            val label = when (field) {
                0 -> listOf("Plex", detailVersion(source.sourceLabel).first).distinct().joinToString(" · ")
                1 -> "$audioLabel · $audioText"
                else -> "$subsLabel · $subText"
            }
            val icon = when (field) { 1 -> Icons.Rounded.VolumeUp; 2 -> Icons.Rounded.Subtitles; else -> null }
            DetailSelector(label, icon, Modifier.widthIn(max = 244.dp)
                .testTag(listOf("detail.plex.video", "detail.plex.audio", "detail.plex.subtitles")[field])
                .then(if (index == 0) Modifier.focusRequester(first) else Modifier)
                .then(if (index == fields.lastIndex) Modifier.focusRequester(last) else Modifier)
                .focusRequester(requesters[field]).focusProperties {
                    if (index == 0) left = FocusRequester.Cancel
                    if (index == fields.lastIndex) right = FocusRequester.Cancel
                }, onFocus = { value ->
                    if (index == fields.lastIndex) onLastFocus(value)
                    if (value) onContentFocused(requesters[field])
                }) { picker = field }
        }
    }
    picker?.let { field ->
        val rows = when (field) {
            0 -> versions.mapIndexed { i, (name, info) ->
                val version = selection.sources[i]
                DetailChoice(name, info, checked = source.url == version.url, tag = "detail.plex.version.$i") {
                    selection.chooseVersion(version)
                }
            } + DetailChoice(stringResource(R.string.premium_choose_source), icon = Icons.Rounded.SwapHoriz,
                groupStart = true, select = chooseSource)
            else -> {
                val subtitles = field == 2
                val prefix = if (subtitles) "detail.plex.subtitle.track" else "detail.plex.audio.track"
                val tracks = if (subtitles) subs else audio
                val names = distinguishTracks(tracks.map { it.title })
                val selected = if (subtitles) selection.subtitleId else selection.audioId
                fun set(id: String?) {
                    if (subtitles) selection.subtitleId = id else selection.audioId = id
                }
                buildList {
                    add(DetailChoice(default, checked = selected == null, tag = "$prefix.default") { set(null) })
                    if (subtitles) add(DetailChoice(off, checked = selected == "off", tag = "$prefix.off") { set("off") })
                    tracks.forEachIndexed { index, track ->
                        val label = names[index]
                        add(DetailChoice(label.substringBefore(" ("), label.substringAfter(" (", "").removeSuffix(")"),
                            checked = selected == track.id, groupStart = index == 0, tag = "$prefix.${track.id}") { set(track.id) })
                    }
                }
            }
        }
        val hasAlternatives = field == 0 && versions.any { it.first.startsWith("4K", ignoreCase = true) || it.first.startsWith("2160") } &&
            versions.any { it.first.startsWith("1080") }
        val note = if (hasAlternatives) stringResource(R.string.fire_buffering_hint) else null
        DetailDrawer(titles[field], "$title · Plex", rows, note) { picker = null }
    }
}
