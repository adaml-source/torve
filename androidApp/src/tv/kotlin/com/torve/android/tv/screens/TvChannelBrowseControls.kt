package com.torve.android.tv.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.torve.android.R
import com.torve.android.tv.components.tvSettingsLabel as localizedUiText
import com.torve.domain.model.ChannelPlaylist
import com.torve.presentation.channels.ChannelsFilterType
import com.torve.presentation.channels.EpgState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class BrowsePage(val heading: String) {
    MAIN(""), QUALITY("Quality"), COUNTRY("Country"), EVENTS("Events"), SORT("Sort by"), SOURCE("Channel source")
}

internal data class BrowseItem(
    val label: String,
    val value: String? = null,
    val page: Enum<*>? = null,
    val toggle: Boolean? = null,
    val chosen: Boolean? = null,
    val divider: Boolean = false,
    val refresh: Boolean = false,
    val action: () -> Unit,
)

@Composable
internal fun TvChannelBrowseOptions(
    more: Boolean,
    contextLabel: String,
    previews: Boolean, muted: Boolean,
    onTogglePreviews: () -> Unit, onToggleMute: () -> Unit,
    quality: ChannelsFilterType,
    country: String?,
    countries: List<String>,
    eventFilter: TvChannelEventFilter,
    sort: TvChannelBrowseSort,
    playlists: List<ChannelPlaylist>,
    selectedPlaylistId: String?,
    epgState: EpgState,
    showAdultChannels: Boolean,
    onQuality: (ChannelsFilterType) -> Unit,
    onCountry: (String?) -> Unit,
    onEvents: (TvChannelEventFilter) -> Unit,
    onSort: (TvChannelBrowseSort) -> Unit,
    onShowAdultChannels: (Boolean) -> Unit,
    onPlaylist: (String) -> Unit,
    onRetryGuide: () -> Unit,
    onManageSources: () -> Unit,
    onManageGroups: () -> Unit,
    onDismiss: () -> Unit,
) {
    var page by remember { mutableStateOf(BrowsePage.MAIN) }
    var origin by remember { mutableStateOf(BrowsePage.MAIN) }
    val playlistName = playlists.firstOrNull { it.id == selectedPlaylistId }?.name
    val adultLabel = stringResource(R.string.tv_live_show_adult)
    val context = remember { contextLabel.ifBlank { playlistName.orEmpty() } }
    fun open(target: BrowsePage) { origin = target; page = target }
    fun back() { if (page == BrowsePage.MAIN) onDismiss() else page = BrowsePage.MAIN }
    fun qualityLabel(q: ChannelsFilterType) = if (q == ChannelsFilterType.ALL) "All qualities" else filterLabel(q)
    fun countryLabel(code: String?) = if (code == null) "All countries" else resolveCountryName(code) ?: code
    val entries = when (page) {
        BrowsePage.QUALITY -> listOf(ChannelsFilterType.ALL, ChannelsFilterType.HD, ChannelsFilterType.FHD, ChannelsFilterType.UHD)
            .map { q -> BrowseItem(qualityLabel(q), chosen = q == quality) { onQuality(q); back() } }
        BrowsePage.COUNTRY -> (listOf<String?>(null) + countries.sortedBy { countryLabel(it) }).map { code ->
            BrowseItem(countryLabel(code), chosen = code.equals(country, true)) { onCountry(code); back() }
        }
        BrowsePage.EVENTS -> TvChannelEventFilter.entries.map { e ->
            BrowseItem(e.label, chosen = e == eventFilter) { onEvents(e); back() }
        }
        BrowsePage.SORT -> TvChannelBrowseSort.entries.map { order ->
            BrowseItem(order.label, chosen = order == sort) { onSort(order); back() }
        }
        BrowsePage.SOURCE -> playlists.map { source ->
            BrowseItem(source.name, chosen = source.id == selectedPlaylistId) {
                if (source.id != selectedPlaylistId) { onPlaylist(source.id); onDismiss() } else back()
            }
        }
        BrowsePage.MAIN -> buildList {
            if (more) {
                add(BrowseItem("Channel previews", toggle = previews, action = onTogglePreviews))
                if (previews) add(BrowseItem("Mute previews", toggle = muted, action = onToggleMute))
                if (playlists.isNotEmpty()) add(BrowseItem("Channel source", playlistName, BrowsePage.SOURCE,
                    divider = true) { open(BrowsePage.SOURCE) })
                if (epgState != EpgState.NotConfigured && epgState != EpgState.Loading)
                    add(BrowseItem("Refresh guide", refresh = true) { onRetryGuide(); onDismiss() })
                add(BrowseItem("Manage groups", action = onManageGroups))
                add(BrowseItem("Sources and guide", action = onManageSources))
                add(BrowseItem(adultLabel, toggle = showAdultChannels, divider = true) { onShowAdultChannels(!showAdultChannels) })
            } else {
                add(BrowseItem("Quality", qualityLabel(quality), BrowsePage.QUALITY) { open(BrowsePage.QUALITY) })
                add(BrowseItem("Country", countryLabel(country), BrowsePage.COUNTRY) { open(BrowsePage.COUNTRY) })
                add(BrowseItem("Events", eventFilter.label, BrowsePage.EVENTS) { open(BrowsePage.EVENTS) })
                add(BrowseItem("Sort by", sort.label, BrowsePage.SORT) { open(BrowsePage.SORT) })
                add(BrowseItem("Reset filters", divider = true, refresh = true) {
                    onQuality(ChannelsFilterType.ALL)
                    onCountry(null)
                    onEvents(TvChannelEventFilter.ACTIVE)
                    onSort(TvChannelBrowseSort.RECOMMENDED)
                })
            }
        }
    }
    val root = page == BrowsePage.MAIN
    val heading = if (!root) page.heading else if (more) "More" else "Filters"
    BrowsePanel(heading, context, entries, root, entries.indexOfFirst { if (root) it.page == origin else it.chosen == true },
        onBack = ::back)
}

@Composable
internal fun TvChannelGuideDayPicker(nowMs: Long, onDay: (Long?) -> Unit, onDismiss: () -> Unit) {
    val format = remember { SimpleDateFormat("EEE d MMM", Locale.getDefault()) }
    val choices = listOf(BrowseItem("Now", chosen = true) { onDay(null) }) + (-2..3).map { offset ->
        val start = tvGuideDayStart(nowMs, offset)
        val day = format.format(Date(start))
        val label = when (offset) { -1 -> "Yesterday"; 0 -> "Today"; 1 -> "Tomorrow"; else -> day }
        BrowseItem(label, day.takeUnless { it == label }, chosen = false) { onDay(start) }
    }
    BrowsePanel("Date", localizedUiText("Programme guide"), choices, true, 0, onBack = onDismiss)
}

@Composable
internal fun BrowsePanel(title: String, context: String, entries: List<BrowseItem>, root: Boolean,
    initial: Int, compact: Boolean = false, onBack: () -> Unit) {
    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
            key(title) {
                val start = remember { initial.coerceIn(0, entries.lastIndex.coerceAtLeast(0)) }
                val first = remember { FocusRequester() }
                var focusPending by remember { mutableStateOf(true) }
                var focused by remember { mutableIntStateOf(start) }
                val state = rememberLazyListState(initialFirstVisibleItemIndex = if (compact && entries.size <= 9) 0 else (start - 3).coerceAtLeast(0))
                Column(Modifier.width(338.dp).fillMaxHeight().background(Color(0xFF151820))
                    .onPreviewKeyEvent {
                        when (it.key) {
                            Key.DirectionLeft, Key.Menu -> {
                                if (it.type == KeyEventType.KeyUp) onBack()
                                true
                            }
                            Key.DirectionRight -> {
                                if (it.type == KeyEventType.KeyUp && entries.getOrNull(focused)?.page != null)
                                    entries[focused].action()
                                true
                            }
                            else -> false
                        }
                    }.padding(horizontal = 19.dp)) {
                    Spacer(Modifier.height(32.dp))
                    LiveText(localizedUiText(title), 23, modifier = Modifier.padding(start = 11.dp), bold = true)
                    Spacer(Modifier.height(7.dp))
                    LiveText(context, 13, liveGray, Modifier.padding(horizontal = 11.dp))
                    Spacer(Modifier.height(15.dp))
                    PanelRule()
                    Spacer(Modifier.height(9.dp))
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        val limit = if (compact && !root) Modifier.heightIn(max = 351.dp) else Modifier
                        LazyColumn(Modifier.fillMaxWidth().then(limit), state = state) {
                            itemsIndexed(entries) { index, item ->
                                if (item.divider) {
                                    Spacer(Modifier.height(5.dp))
                                    PanelRule()
                                    Spacer(Modifier.height(5.dp))
                                }
                                PanelOption(item, if (index == start) Modifier.focusRequester(first) else Modifier, compact) {
                                    focused = index
                                }
                                // A dialog can start its effects before the lazy list attaches this row.
                                // Request once per page, never when the row scrolls back into view.
                                if (index == start && focusPending) {
                                    LaunchedEffect(first) {
                                        first.requestFocus()
                                        focusPending = false
                                    }
                                }
                            }
                        }
                    }
                    PanelRule()
                    val toggle = entries.getOrNull(focused)?.toggle != null
                    Row(Modifier.height(60.dp).padding(start = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                        PanelHint("OK", if (toggle) "Toggle" else "Choose")
                        Spacer(Modifier.width(29.dp))
                        PanelHint("Back", if (root) "Close" else "Return")
                    }
                }
            }
        }
    }
}

@Composable
private fun PanelRule() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 11.dp).height(1.dp).background(Color(0xFF30343D)))
}

@Composable
internal fun PanelHint(key: String, action: String) {
    val keyLabel = localizedUiText(key)
    val actionLabel = localizedUiText(action)
    LiveText(keyLabel, 10, Color.White, Modifier.background(Color(0xFF2C303A), RoundedCornerShape(4.dp))
        .padding(horizontal = 6.dp, vertical = 2.dp))
    if (keyLabel != actionLabel && !(key == "Back" && action == "Return")) LiveText(actionLabel, 11, liveGray, Modifier.padding(start = 7.dp))
}

@Composable
private fun PanelOption(item: BrowseItem, modifier: Modifier, compact: Boolean, onFocus: () -> Unit) {
    var active by remember { mutableStateOf(false) }
    val focusShape = RoundedCornerShape(6.dp)
    val labelColor = if (active) liveGold else Color(0xFFF4F4F7)
    val valueColor = if (active) liveGold else liveGray
    Row(modifier.fillMaxWidth().height(if (compact) 39.dp else 48.dp).padding(vertical = 1.dp)
        .onFocusChanged { active = it.isFocused; if (active) onFocus() }
        .then(if (active) Modifier.background(Color(0xFF302A1D), focusShape).border(1.5.dp, liveGold, focusShape) else Modifier)
        .semantics {
            item.chosen?.let { selected = it }
            item.toggle?.let { role = Role.Switch; toggleableState = ToggleableState(it) }
        }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = item.action)
        .padding(horizontal = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        LiveText(localizedUiText(item.label), 15, labelColor, Modifier.weight(1f).padding(end = 4.dp), active, 2)
        item.value?.let { LiveText(localizedUiText(it), 13, valueColor, Modifier.widthIn(max = 132.dp), lines = 2) }
        when {
            item.toggle != null -> {
                Box(Modifier.size(32.dp, 18.dp).background(if (item.toggle) Color(0xFFF1C15C) else Color(0xFF474C57), CircleShape)
                    .padding(horizontal = 2.dp), contentAlignment = if (item.toggle) Alignment.CenterEnd else Alignment.CenterStart) {
                    Box(Modifier.size(13.dp).background(if (item.toggle) Color(0xFF221F19) else Color(0xFFDBDEE5), CircleShape))
                }
            }
            item.refresh -> Icon(Icons.Default.Refresh, null, Modifier.size(15.dp), valueColor)
            item.chosen == true -> Icon(Icons.Default.Check, null, Modifier.size(16.dp), liveGold)
            item.chosen == null -> Icon(Icons.Default.ChevronRight, null, Modifier.padding(start = 6.dp).size(14.dp), valueColor)
        }
    }
}
