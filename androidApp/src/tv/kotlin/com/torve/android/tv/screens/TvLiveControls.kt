package com.torve.android.tv.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import com.torve.android.ui.navigation.TV_COMPACT_PLAYBACK_BAR_HEIGHT

@Composable
internal fun LiveTool(
    label: String, icon: ImageVector?, requester: FocusRequester, onFocused: (FocusRequester) -> Unit,
    modifier: Modifier = Modifier, selected: Boolean = false, onClick: () -> Unit,
) {
    var focus by remember { mutableStateOf(false) }
    val color = when { focus -> liveBase; selected -> liveGold; else -> Color(0xFFDFE1E5) }
    Box(modifier.height(32.dp).focusRequester(requester)
        .onFocusChanged { focus = it.isFocused; if (focus) onFocused(requester) }
        .background(if (focus) liveGold else Color.Transparent, RoundedCornerShape(6.dp))
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (icon != null) Icon(icon, null, Modifier.size(15.dp), color)
            LiveText(label, 12, color, bold = selected || focus)
        }
        // Do not let the underline participate in row measurement. A selected
        // variable-width filter otherwise consumes the remaining toolbar.
        if (selected && !focus) Box(Modifier.matchParentSize(), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.fillMaxWidth().height(2.dp).background(liveGold))
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun LiveToolbar(
    guide: Boolean, groups: String, query: String, filters: Boolean, enabled: Boolean,
    group: FocusRequester, channels: FocusRequester, schedule: FocusRequester, date: FocusRequester,
    search: FocusRequester, options: FocusRequester, more: FocusRequester,
    onFocused: (FocusRequester) -> Unit, onDown: () -> Unit, onUp: () -> Unit,
    onGroups: () -> Unit, onList: () -> Unit, onGuide: () -> Unit, onNow: () -> Unit,
    onTonight: () -> Unit, onDay: () -> Unit, onSearch: () -> Unit, onFilters: () -> Unit, onMore: () -> Unit,
) {
    val now = remember { FocusRequester() }
    val tonight = remember { FocusRequester() }
    Row(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 32.dp)
        .focusProperties { canFocus = enabled }
        .onPreviewKeyEvent {
            if (it.type != KeyEventType.KeyDown) false
            else when (it.key) {
                Key.DirectionDown -> { onDown(); true }
                Key.DirectionUp -> { onUp(); true }
                Key.Menu -> { onMore(); true }
                else -> false
            }
        }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        LiveTool(groups, Icons.Default.ViewSidebar, group, onFocused,
            Modifier.width(171.dp).background(if (guide) liveRule else Color.Transparent, RoundedCornerShape(6.dp))
                .focusProperties { left = FocusRequester.Cancel }, onClick = onGroups)
        Spacer(Modifier.width(10.dp))
        LiveTool(localizedUiText("Channels"), Icons.Default.List, channels, onFocused,
            Modifier.width(97.dp), !guide, onList)
        LiveTool(localizedUiText("Guide"), Icons.Default.GridView, schedule, onFocused,
            Modifier.width(80.dp), guide, onGuide)
        if (guide) {
            Spacer(Modifier.width(4.dp))
            Box(Modifier.height(18.dp).width(1.dp).background(liveGray.copy(alpha = .4f)))
            LiveTool(localizedUiText("Now"), null, now, onFocused, onClick = onNow)
            LiveTool(localizedUiText("Tonight"), null, tonight, onFocused, onClick = onTonight)
            LiveTool(localizedUiText("Date"), Icons.Default.DateRange, date, onFocused, onClick = onDay)
        }
        Spacer(Modifier.weight(1f))
        LiveTool(query.ifBlank { localizedUiText("Search") }, Icons.Default.Search, search, onFocused,
            Modifier.widthIn(max = 106.dp), query.isNotBlank(), onSearch)
        LiveTool(localizedUiText("Filters"), Icons.Default.Tune, options, onFocused, selected = filters, onClick = onFilters)
        LiveTool(localizedUiText("More"), Icons.Default.MoreHoriz, more, onFocused,
            Modifier.focusProperties { right = FocusRequester.Cancel }, onClick = onMore)
    }
}

@Composable
internal fun LiveFooter(status: String, loading: Boolean, inGroups: Boolean, details: Boolean,
    inToolbar: Boolean, returnToGroups: Boolean, besidePlaybackBar: Boolean = false) {
    // The compact playback bar sits in the right half of this line, so the listings keep their height.
    Row(Modifier.fillMaxWidth().height(if (besidePlaybackBar) TV_COMPACT_PLAYBACK_BAR_HEIGHT else 35.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        if (loading) LiveText(localizedUiText("Browse another group at any time"), 11, liveGray)
        else {
            val hints = when {
                inToolbar -> listOf("OK" to "Select", "↓" to if (returnToGroups) "Groups" else "Channels", "Back" to "Top menu")
                inGroups -> listOf("OK" to "Channels", "Menu" to "Filters", "Back" to "Toolbar")
                else -> listOf("OK" to if (details) "Details" else "Watch live", "Menu" to "Options", "Back" to "Groups")
            }
            hints.forEach { (key, action) ->
                // Menu goes to the playback bar while a channel plays in the background.
                val hint = if (besidePlaybackBar && key == "Menu") "Playback" else action
                LiveText(localizedUiText(key), 10, Color.White,
                    Modifier.background(liveRule, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
                LiveText(localizedUiText(hint), 11, liveGray, Modifier.padding(end = 9.dp))
            }
        }
        Spacer(Modifier.weight(1f))
        if (!besidePlaybackBar) LiveText(status, 11, liveGray, Modifier.widthIn(max = 390.dp))
    }
}

