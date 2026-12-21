package com.torve.android.tv.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.torve.android.tv.components.tvSettingsLabel as label
import com.torve.android.ui.community.SettingsMenuEntry as Entry
import com.torve.android.ui.community.SettingsMenus
import com.torve.domain.providerhealth.ProviderHealthStatus

private val edge = Color(0xFF282C35)
private val secondary = Color(0xFFACB2BE)
private val gold = Color(0xFFFFD05C)
internal val issueRed = Color(0xFFFF8887)
private val corners = RoundedCornerShape(6.dp)
private fun sectionIcon(id: String) = when (id) {
    "account" -> Icons.Outlined.Person
    "connections" -> Icons.Outlined.Storage
    "live" -> Icons.Outlined.LiveTv
    "playback" -> Icons.Outlined.PlayCircleOutline
    "appearance" -> Icons.Outlined.Home
    "library" -> Icons.Outlined.LibraryBooks
    else -> Icons.Outlined.HelpOutline
}

@Composable
internal fun FireSettingsRow(
    title: String, detail: String?, enabled: Boolean, modifier: Modifier = Modifier,
    status: ProviderHealthStatus? = null, navigates: Boolean = false, checked: Boolean? = null,
    onClick: () -> Unit,
) {
    var active by remember { mutableStateOf(false) }
    val tint = when {
        active -> gold
        !enabled -> secondary
        else -> Color(0xFFF7F8FB)
    }
    val valueColor = when (status) {
        ProviderHealthStatus.RED -> issueRed
        ProviderHealthStatus.YELLOW -> gold
        ProviderHealthStatus.GREEN -> Color(0xFF81D9B7)
        else -> if (active) gold else secondary
    }
    val statusText = status?.let { label(tvConnectionStatusLabel(it)) }
    Row(modifier.fillMaxWidth().heightIn(min = 45.dp).semantics {
        if (!enabled) disabled()
        if (checked != null) {
            role = Role.Switch
            toggleableState = ToggleableState(checked)
        }
        if (statusText != null) stateDescription = statusText
    }.onFocusChanged { active = it.isFocused }
        .then(if (active) Modifier.background(Color(0xFF30291B), corners).border(2.dp, gold, corners)
            else Modifier.drawBehind {
                drawLine(edge, Offset(12.dp.toPx(), size.height), Offset(size.width - 12.dp.toPx(), size.height), 0.8.dp.toPx())
            })
        .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null, enabled = enabled || active) { if (enabled) onClick() }
        .padding(horizontal = 13.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Text(title, Modifier.weight(1f), color = tint, fontSize = 14.sp, lineHeight = 18.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium)
        if (checked != null) {
            Box(Modifier.size(30.dp, 17.dp).background(if (checked) gold else Color(0xFF535967), CircleShape).padding(2.dp),
                contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart) {
                Box(Modifier.size(13.dp).background(if (checked) Color(0xFF211B11) else Color(0xFFEBEDF1), CircleShape))
            }
        } else {
            if (!detail.isNullOrBlank()) Text(detail, Modifier.widthIn(max = 308.dp),
                color = valueColor, fontSize = 13.sp, lineHeight = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (navigates) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(16.dp), valueColor)
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun FireSettingsLayout(
    groups: List<Entry>, group: Entry, page: Entry, items: List<Entry>,
    roots: Map<String, FocusRequester>, rows: Map<String, FocusRequester>,
    entry: FocusRequester?, validEntry: FocusRequester, issues: Int, firstIssue: String?, warningPreview: Boolean,
    value: @Composable (Entry) -> String, checked: @Composable (Entry) -> Boolean?,
    open: (Entry) -> Unit, choose: (Entry) -> Unit, toRail: () -> Unit,
    onRootFocus: (Entry) -> Unit, onItemFocus: (Entry) -> Unit, onContentFocus: (Boolean) -> Unit,
    form: @Composable () -> Unit,
) {
    fun Modifier.requester(r: FocusRequester) = focusRequester(r)
        .then(if (entry != null && validEntry === r) Modifier.focusRequester(entry) else Modifier)
    val warning = issues > 0
    // Keep Down attached to Account. The shortcut previews Help only while the cog owns focus.
    val shownGroup = if (warningPreview) groups.first { it.id == "advanced" } else group
    val current = roots.getValue(group.id)
    Column(Modifier.fillMaxSize().testTag("settings.grouped").background(Color(0xFF0B0D12))
        .padding(start = 32.dp, end = 32.dp, top = 14.dp)) {
        Row(Modifier.fillMaxWidth().weight(1f)) {
            Column(Modifier.width(201.dp).fillMaxHeight().padding(end = 14.dp)
                .verticalScroll(rememberScrollState())) {
                Text(label("Settings"), Modifier.padding(start = 6.dp, bottom = 17.dp), fontSize = 20.sp,
                    lineHeight = 27.sp, fontWeight = FontWeight.SemiBold)
                groups.forEachIndexed { index, item ->
                    val r = roots.getValue(item.id)
                    var focused by remember { mutableStateOf(false) }
                    val selected = item == shownGroup
                    Row(Modifier.fillMaxWidth().padding(vertical = 1.dp).heightIn(min = 43.dp)
                        .requester(r).focusProperties {
                            up = groups.getOrNull(index - 1)?.let { roots.getValue(it.id) } ?: FocusRequester.Cancel
                            down = groups.getOrNull(index + 1)?.let { roots.getValue(it.id) } ?: FocusRequester.Cancel
                        }.onFocusChanged {
                            focused = it.isFocused
                            if (focused) onRootFocus(item)
                        }.onPreviewKeyEvent {
                            if (it.type != KeyEventType.KeyDown) false else when (it.key) {
                                Key.DirectionRight -> { choose(item); true }
                                Key.DirectionLeft -> { toRail(); true }
                                Key.DirectionUp -> if (index == 0) { toRail(); true } else false
                                else -> false
                            }
                        }.then(if (selected || focused) Modifier.background(Color(0xFF292419), corners) else Modifier)
                        .then(if (focused) Modifier.border(2.dp, gold, corners) else Modifier)
                        .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { choose(item) }.testTag("settings.category." + item.id),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(3.dp).height(25.dp).background(if (selected && !focused) gold else Color.Transparent, corners))
                        Icon(sectionIcon(item.id), null, Modifier.padding(horizontal = 9.dp).size(17.dp),
                            if (selected || focused) gold else secondary)
                        Text(label(item.title), fontSize = 14.sp, lineHeight = 17.sp, modifier = Modifier.weight(1f),
                            color = if (selected || focused) gold else Color(0xFFD4D7DE))
                    }
                }
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(edge))
            Column(Modifier.padding(start = 26.dp).weight(1f).fillMaxHeight().focusProperties {
                exit = { when (it) {
                    FocusDirection.Left -> current
                    FocusDirection.Up, FocusDirection.Down -> FocusRequester.Cancel
                    else -> FocusRequester.Default
                } }
            }.onFocusChanged { onContentFocus(it.hasFocus) }.focusGroup().testTag("settings.content")) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    val parent = SettingsMenus.parent(groups, page.id)
                    Text(if (warningPreview) listOf(label("Settings"), label(shownGroup.title), label("Connection tests")).joinToString(" / ")
                        else listOfNotNull(label("Settings"), if (page != group) label(group.title) else null,
                        parent?.takeIf { it != group }?.let { label(it.title) }).distinct().joinToString(" / "),
                        Modifier.weight(1f), color = secondary, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    if (warning) Text(if (issues == 1) label("1 issue") else "$issues " + label("issues"), color = issueRed, fontSize = 12.sp)
                    else if (page.id != "tests") {
                        Icon(Icons.Outlined.Tv, null, Modifier.size(13.dp), secondary)
                        Text(label("This Fire TV"), Modifier.padding(start = 6.dp), color = secondary, fontSize = 12.sp)
                    }
                }
                val title = if (!warningPreview) page.title else if (issues == 1) "One connection needs attention" else "Connections need attention"
                Text(label(title), Modifier.padding(top = 4.dp, bottom = 13.dp),
                    fontSize = 25.sp, lineHeight = 31.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
                HorizontalDivider(color = edge)
                Spacer(Modifier.height(6.dp))
                if (page.action != null) form()
                else key(page.id, warningPreview) {
                    val displayed = if (warningPreview) shownGroup.children else items
                    val controls = if (warningPreview) remember { displayed.associate { it.id to FocusRequester() } } else rows
                    Column(Modifier.fillMaxSize().testTag("settings.menu." + page.id).verticalScroll(rememberScrollState())) {
                        displayed.forEachIndexed { index, item ->
                            val r = controls.getValue(item.id)
                            val alert = item.id == "tests" && warning
                            val toggle = checked(item)
                            FireSettingsRow(label(item.title), if (alert) firstIssue else label(value(item)), true,
                                Modifier.requester(r).then(if (alert && warningPreview) Modifier.background(Color(0xFF1D2028), corners) else Modifier).onFocusChanged { if (it.isFocused) onItemFocus(item) }
                                    .focusProperties {
                                        left = current
                                        right = FocusRequester.Cancel
                                        up = displayed.getOrNull(index - 1)?.let { controls.getValue(it.id) } ?: FocusRequester.Cancel
                                        down = displayed.getOrNull(index + 1)?.let { controls.getValue(it.id) } ?: FocusRequester.Cancel
                                    }.onPreviewKeyEvent {
                                        if (it.key == Key.DirectionRight && toggle == null) {
                                            if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0) open(item)
                                            true
                                        } else false
                                    }.testTag("settings.item." + item.id),
                                status = if (alert) ProviderHealthStatus.RED else null,
                                navigates = toggle == null, checked = toggle) { open(item) }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        HorizontalDivider(color = edge)
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            PanelHint("OK", if (warningPreview) label("Open tests") else "Select")
            Spacer(Modifier.width(20.dp))
            PanelHint("Back", "Return")
            Spacer(Modifier.weight(1f))
            val hint = if (warningPreview) "Press Down to browse all settings." else when (page.action ?: page.id) {
                "Browsing" -> "Media servers are tried first. YouTube may take longer to start."
                "home" -> "Right to reorder. Up or Down to move. OK to finish."
                "preview_pages" -> "Hold OK on a poster to override the layout for that row."
                "advanced", "tests" -> if (warning) "Select a service to retry or edit its connection." else "Only configured services need a connection test."
                "Playback" -> "Automatic 4K requires both a 4K limit and permission. You can still choose a source manually."
                "OMDb" -> "OMDb adds ratings and plot details when available."
                "NzbDAV" -> "Test checks your details. Save applies them to your account."
                "buffers" -> "Buffer limits apply when the next episode is preloaded."
                "features" -> "Turning a feature off keeps its saved connections."
                "tracking" -> "Connected services can sync watch history and playback progress."
                "library" -> "A backup saves a version of your library. It does not replace tracking."
                "account" -> "Use a Torve account to connect devices and restore backups."
                "extensions" -> "Review an extension’s permissions before installing."
                "AI" -> "Title search and spelling suggestions work without an AI key."
                "live" -> "Preview sound is on unless you choose to mute it."
                "motion" -> "Reduce motion takes priority over automatic scrolling."
                "cards" -> "Search uses its own poster size."
                else -> ""
            }
            Text(label(hint), color = secondary, fontSize = 11.sp, lineHeight = 14.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 570.dp))
        }
    }
}
