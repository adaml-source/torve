package com.torve.android.tv.components

import com.torve.android.tv.components.tvSettingsLabel as localizedUiText

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.torve.android.remote.TorveRemoteDialog as Dialog
import com.torve.android.tv.TV_PAGE_CONTENT_GUTTER
import com.torve.android.tv.TV_PAGE_END_GUTTER
import com.torve.android.tv.TV_PAGE_TOP_GUTTER
import com.torve.android.ui.theme.*

/** A shared physical boundary keeps scrolling titles and posters below the menu. */
@Composable
internal fun TvLibraryPage(header: @Composable () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        header()
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().testTag("library.content")) { content() }
    }
}

/** Library actions share the same baseline and focus treatment as the tabs. */
@Composable
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
internal fun TvLibraryHeader(
    labels: List<String>, selectedIndex: Int, toolsRequester: FocusRequester,
    tabRequesters: List<FocusRequester>, railRequester: FocusRequester,
    onTools: () -> Unit, onTab: (Int) -> Unit,
    onFocused: (FocusRequester) -> Unit, modifier: Modifier = Modifier,
    onFirstRequester: (FocusRequester) -> Unit = {},
    yourShowsRequester: FocusRequester? = null, onYourShows: (() -> Unit)? = null,
    onSearch: () -> Unit, searchRequester: FocusRequester, searchActive: Boolean,
    yourShowsSelected: Boolean = false,
    selectedTabDownRequester: FocusRequester? = null,
    onCalendar: (() -> Unit)? = null,
) {
    val calendarRequester = androidx.compose.runtime.remember { FocusRequester() }.takeIf { onCalendar != null }
    Row(modifier.fillMaxWidth().testTag("library_header")
        .padding(start = TV_PAGE_CONTENT_GUTTER, end = TV_PAGE_END_GUTTER, top = TV_PAGE_TOP_GUTTER),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        LazyRow(Modifier.weight(1f).focusGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically, contentPadding = PaddingValues(vertical = 4.dp)) {
            labels.forEachIndexed { index, label ->
                val requester = tabRequesters[index]
                // VOD follows Your shows. Screen state still uses canonical tab IDs.
                if (index == labels.lastIndex && yourShowsRequester != null && onYourShows != null) item("your_shows") {
                    LibraryHeaderChip(localizedUiText("Your shows"), yourShowsSelected, yourShowsRequester,
                        Modifier.testTag("library_your_shows"), { onFocused(yourShowsRequester) }, onYourShows)
                }
                if (index == labels.lastIndex && calendarRequester != null && onCalendar != null) item("calendar") {
                    LibraryHeaderChip(androidx.compose.ui.res.stringResource(com.torve.android.R.string.nav_calendar),
                        false, calendarRequester, Modifier.testTag("library_calendar"),
                        { onFocused(calendarRequester) }, onCalendar, Icons.Filled.DateRange, iconOnly = true)
                }
                item("tab_$index") {
                    if (index == 0) SideEffect { onFirstRequester(requester) }
                    LibraryHeaderChip(label, index == selectedIndex, requester,
                        Modifier.testTag("library_tab_$index").onPreviewKeyEvent { event ->
                            index == selectedIndex && selectedTabDownRequester != null &&
                                event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown &&
                                runCatching { selectedTabDownRequester.requestFocus() }.isSuccess
                        }.focusProperties {
                            if (index == 0) left = FocusRequester.Cancel
                            if (index == labels.lastIndex) right = searchRequester
                            up = railRequester
                        }, { onFocused(requester) }, { onTab(index) })
                }
            }
        }
        LibraryHeaderChip(localizedUiText("Search"), searchActive, searchRequester,
            Modifier.testTag("library_search_button").focusProperties { right = toolsRequester },
            { onFocused(searchRequester) }, onSearch, Icons.Filled.Search)
        LibraryHeaderChip(localizedUiText("More"), false, toolsRequester,
            Modifier.testTag("library_tools_button").focusProperties { left = searchRequester; right = FocusRequester.Cancel },
            { onFocused(toolsRequester) }, onTools, Icons.Filled.MoreHoriz)
    }
    androidx.compose.material3.HorizontalDivider(Modifier.padding(horizontal = TV_PAGE_CONTENT_GUTTER),
        color = Color.White.copy(alpha = .11f))
}

@Composable
private fun LibraryHeaderChip(label: String, selected: Boolean, requester: FocusRequester,
    modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit, icon: ImageVector? = null, iconOnly: Boolean = false) {
    var focused by remember { mutableStateOf(false) }
    val tint = when { focused -> Color(0xFFFFDE8A); selected -> Color(0xFFFFCE5B); else -> Snow }
    val shape = RoundedCornerShape(6.dp)
    Box(modifier.height(36.dp).focusRequester(requester).onFocusChanged {
        focused = it.isFocused; if (it.isFocused) onFocused()
    }.then(if (focused) Modifier.background(Color(0xFF302A1D), shape).border(1.5.dp, tint, shape) else Modifier)
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .width(IntrinsicSize.Max)) {
        Row(Modifier.align(Alignment.Center).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (icon != null) Icon(icon, if (iconOnly) label else null, tint = tint, modifier = Modifier.size(16.dp))
            if (!iconOnly) Text(label, color = tint, style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected || focused) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
        }
        if (selected && !focused) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp).background(tint))
    }
}
