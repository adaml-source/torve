package com.torve.android.tv.screens

import androidx.activity.compose.BackHandler
import com.torve.android.tv.components.tvLiquidGlass
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.torve.android.ui.community.SettingsMenuEntry
import com.torve.android.ui.community.SettingsMenus
import com.torve.android.tv.components.tvSettingsLabel as parityLabel

internal val tvSettingsGroups = listOf(
    SettingsMenuEntry("account", "Account", "Sign-in, profiles and devices", children = listOf(
        SettingsMenuEntry("account_devices", "Account & devices", "Sign-in and paired devices", "account"),
        SettingsMenuEntry("profiles", "Profiles", "Manage your household", "profiles"))),
    SettingsMenuEntry("connections", "Sources", "Playback, tracking and connected libraries", children = SettingsMenus.sources(tv = true).filterNot { it.id == "lists" }.map { group ->
        // The regular Extensions page keeps all its tabs. Home can enter either
        // editor directly, using the same fixed sections as the Fire menu.
        if (group.id != "streaming") group else group.copy(children = group.children.map { item ->
            if (item.id != "extensions") item else item.copy(children = listOf(
                SettingsMenuEntry("manifest", "Add extension", action = "manifest"),
                SettingsMenuEntry("catalogue", "Built-in catalogue", action = "catalogue"),
            ))
        })
    } + listOf(
        SettingsMenuEntry("source_tools", "Additional sources", "Ratings and Kodi devices", children = listOf(
            SettingsMenuEntry("omdb", "OMDb", "Additional ratings and full plots", "OMDb"),
            SettingsMenuEntry("kodi", "Kodi devices", "Connect a Kodi player", "Kodi"))))),
    SettingsMenuEntry("playback", "Playback", "Video, audio, subtitles and episodes", children = listOf(
        SettingsMenuEntry("video", "Video & sources", "Quality, file size and automatic source selection", "Playback"),
        SettingsMenuEntry("audio", "Audio & subtitles", "Languages, subtitles and source scanning", "Audio & subtitles"),
        SettingsMenuEntry("episodes", "Episodes", "Autoplay and next-episode behaviour", "Episodes"),
        SettingsMenuEntry("advanced_playback", "Advanced playback", "Source rules, buffering and remote controls", "advanced_playback"))),
    SettingsMenuEntry("appearance", "Appearance", "Display, cards and Home layout", children = listOf(
        SettingsMenuEntry("display", "Theme & language", "Display mode and app language", "Display"),
        SettingsMenuEntry("background", "Background & spacing", "Personal background and space between rows", "background"),
        SettingsMenuEntry("home_cards", "Home & cards", "Content rows, card styles and ratings", children = listOf(
            SettingsMenuEntry("home_layout", "Home layout", "Choose and arrange your content rows", "home"),
            SettingsMenuEntry("browsing_style", "Browsing style", "Posters or expanding landscape cards", "Browsing"),
            SettingsMenuEntry("cards", "Card appearance", "Global card styles", "cards"),
            SettingsMenuEntry("ratings", "Ratings", "Providers and card badges", "ratings"),
            SettingsMenuEntry("episode_badge", "Episode badges", "Show or hide remaining episode counts", "Badges"))))),
    SettingsMenuEntry("library", "Library & sync", "Lists, collections and backups", children = listOf(
        SettingsMenuEntry("channels", "Channels", "Playlists and programme guide", "Channels"),
        SettingsMenuEntry("epg_sources", "EPG sources", "", "epg_sources"),
        SettingsMenuEntry("library_collections", "Saved collections", "Keep franchises together", "collections"),
        SettingsMenuEntry("library_mdblist", "MDBList", "Manage your lists", "MDBList"),
        SettingsMenuEntry("backup", "Cloud backup", "Save and restore library versions", "backup"))),
    SettingsMenuEntry("advanced", "Help & advanced", "Connection tests, AI Search and support", children = listOf(
        SettingsMenuEntry("tests", "Connection tests", "Check configured services", "tests"),
        SettingsMenuEntry("ai", "AI Search", "Search assistant provider and API key", "AI"),
        SettingsMenuEntry("features", "App features", "Choose which optional sections appear", "features"),
        SettingsMenuEntry("about", "About & help", "App version and support", "about"))),
)

internal fun tvSettingsEntry(menu: List<SettingsMenuEntry>, action: String?): SettingsMenuEntry? =
    if (action == "servers") SettingsMenus.find(menu, action) else SettingsMenus.leafForAction(menu, action)

/** Menu focus previews its section; Right enters it and Back restores the clicked row. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun TvGroupedSettingsBrowser(
    rail: FocusRequester, entry: FocusRequester?, isActive: Boolean, railFocused: Boolean,
    publish: (FocusRequester) -> Unit, contentFocused: (FocusRequester) -> Unit, moveToRail: () -> Unit,
    openAction: (String) -> Boolean,
    initialAction: String? = null, entryNonce: Int = 0, onInitialActionHandled: () -> Unit = {},
    onInitialBack: (() -> Unit)? = null,
    fireValue: @Composable (SettingsMenuEntry) -> String = { it.summary },
    fireToggle: @Composable (SettingsMenuEntry) -> Boolean? = { null },
    issues: Int = 0, firstIssue: String? = null, issueTitle: String? = null,
    form: @Composable (action: String, first: FocusRequester, categoryFocus: FocusRequester,
        focused: (FocusRequester) -> Unit, openSetting: (String) -> Unit, back: () -> Unit) -> Unit,
) {
    val menu = remember { if (fireSettings) fireSettingsGroups.withFireForms() else tvSettingsGroups }
    var pageId by rememberSaveable { mutableStateOf(tvSettingsEntry(menu, initialAction)?.id ?: "account") }
    var lastFocusId by rememberSaveable { mutableStateOf("root:account") }
    var focusByPage by rememberSaveable { mutableStateOf<Map<String, String>>(emptyMap()) }
    var history by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var linkedPageId by rememberSaveable { mutableStateOf<String?>(null) }
    val pageState = rememberSaveableStateHolder()
    val page = SettingsMenus.find(menu, pageId) ?: menu.first()
    val group = menu.first { it.id == page.id || SettingsMenus.find(it.children, page.id) != null }
    val leaf = page.action != null
    val entries = page.children
    val roots = remember { menu.associate { it.id to FocusRequester() } }
    val rows = remember(pageId) { entries.associate { it.id to FocusRequester() } }
    val first = remember(pageId) { FocusRequester() }
    var lastFormRequester by remember(pageId) { mutableStateOf<FocusRequester?>(null) }
    var contentHasFocus by remember { mutableStateOf(false) }
    var contentOwnedFocus by remember { mutableStateOf(false) }
    var expectedRoot by remember { mutableStateOf<String?>(null) }
    val window = LocalWindowInfo.current
    var pendingFocus by remember { mutableStateOf(!railFocused && (leaf || lastFocusId in rows)) }
    val validEntry = if (leaf) lastFormRequester ?: first else rows[lastFocusId] ?: roots[group.id]!!
    LaunchedEffect(initialAction, entryNonce) {
        tvSettingsEntry(menu, initialAction)?.let {
            history = emptyList(); pageId = it.id; lastFocusId = ""; pendingFocus = true
            lastFormRequester = null
            linkedPageId = it.id.takeIf { onInitialBack != null }
            onInitialActionHandled()
        }
    }
    LaunchedEffect(isActive, railFocused, initialAction) {
        if (isActive && railFocused && initialAction == null && !pendingFocus) {
            pageId = menu.first().id
            lastFocusId = "root:$pageId"
            history = emptyList()
            linkedPageId = null
            contentOwnedFocus = false
            expectedRoot = null
        }
    }
    LaunchedEffect(isActive, pageId, pendingFocus, validEntry, window.isWindowFocused) {
        if (isActive && window.isWindowFocused) {
            publish(validEntry)
            if (pendingFocus) {
                val target = if (leaf) lastFormRequester ?: first else rows[lastFocusId] ?: rows.values.firstOrNull() ?: roots.getValue(group.id)
                // Forms may attach their controls after this page's first
                // frame. Keep entry owned by the content while they attach.
                repeat(12) {
                    withFrameNanos { }
                    if (contentHasFocus) {
                        pendingFocus = false
                        return@LaunchedEffect
                    }
                    // Let a form restore its saved control before requesting
                    // its first child, which would scroll a restored page away.
                    if (it > 0) {
                        val fallback = if (leaf) first else rows.values.firstOrNull() ?: roots.getValue(group.id)
                        runCatching { (if (it >= 3 && it % 2 == 1) fallback else target).requestFocus() }
                    }
                }
                if (!contentHasFocus) {
                    // A removed or temporarily empty form must not hand ownership
                    // to Account, the first focusable category in the window.
                    expectedRoot = group.id; contentOwnedFocus = false
                    runCatching { roots.getValue(group.id).requestFocus() }
                }
                pendingFocus = false
            }
        }
    }
    fun toRail() { contentOwnedFocus = false; expectedRoot = null; moveToRail(); rail.requestFocus() }
    fun up() {
        val previous = history.lastOrNull()
        if (previous == null && linkedPageId == pageId && onInitialBack != null) {
            linkedPageId = null
            onInitialBack()
            return
        }
        val parent = previous?.let { SettingsMenus.find(menu, it) }
            ?: SettingsMenus.parent(menu, pageId)
        if (parent == null) toRail()
        else {
            if (previous != null) history = history.dropLast(1)
            if (parent.action == null && parent.children.any { it.id == pageId }) focusByPage = focusByPage + (parent.id to pageId)
            lastFocusId = focusByPage[parent.id].orEmpty(); pageId = parent.id
            pendingFocus = true
        }
    }
    BackHandler(isActive && !railFocused) { up() }
    fun open(item: SettingsMenuEntry) {
        lastFocusId = item.id
        focusByPage = focusByPage + (pageId to item.id)
        rows[item.id]?.let(contentFocused)
        if (item.action != null && openAction(item.action)) return
        history = history + pageId
        pageId = if (item.action == "open_automation") "automation_stack" else item.id
        lastFocusId = focusByPage[pageId].orEmpty(); pendingFocus = true
    }
    fun openSetting(action: String) {
        if (openAction(action)) return
        val target = SettingsMenus.leafForAction(menu, action) ?: return
        history = history + pageId
        pageId = target.id; lastFocusId = ""; pendingFocus = true
    }
    fun previewGroup(item: SettingsMenuEntry) {
        if (item.id != pageId) {
            // Browsing the menu changes the right pane without entering a form
            // or replaying the focus restoration of a previously opened form.
            pageId = item.id
            history = emptyList()
            linkedPageId = null
            pendingFocus = false
        }
        lastFocusId = "root:${item.id}"
    }
    fun chooseGroup(item: SettingsMenuEntry) {
        contentOwnedFocus = false; expectedRoot = item.id
        pageId = item.id
        history = emptyList()
        linkedPageId = null
        lastFocusId = ""
        pendingFocus = true
    }

    com.torve.android.tv.components.TvSettingsStyle {
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
    if (fireSettings) {
        FireSettingsLayout(
            menu, group, if (page.id == "issue" && issueTitle != null) page.copy(title = issueTitle) else page,
            entries, roots, rows, entry, validEntry, issues, firstIssue,
            railFocused && issues > 0 && !pendingFocus && page.id == "account",
            fireValue, fireToggle, ::open, ::chooseGroup, ::toRail,
            onRootFocus = { item ->
                contentOwnedFocus = false
                expectedRoot = null
                if (!pendingFocus) previewGroup(item)
                contentFocused(roots.getValue(item.id))
            },
            onItemFocus = { item ->
                contentOwnedFocus = true
                lastFocusId = item.id
                if (focusByPage[pageId] != item.id) focusByPage = focusByPage + (pageId to item.id)
                contentFocused(rows.getValue(item.id))
            },
            onContentFocus = { contentHasFocus = it },
        ) {
            pageState.SaveableStateProvider(pageId) {
                Box(Modifier.fillMaxSize().then(if (entry != null) Modifier.focusRequester(entry) else Modifier)
                    .focusGroup().testTag("settings.form.$pageId")) {
                    form(page.action!!, first, roots.getValue(group.id), { requester ->
                        contentOwnedFocus = true
                        lastFormRequester = requester
                        contentFocused(requester)
                    }, ::openSetting, ::up)
                }
            }
        }
    } else Row(Modifier.fillMaxSize().testTag("settings.grouped").padding(top = 16.dp, end = 24.dp)) {
        LazyColumn(Modifier.width(204.dp).fillMaxHeight().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item { Text(parityLabel("Settings"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(12.dp)) }
            itemsIndexed(menu, key = { _, item -> item.id }) { index, item ->
                var focused by remember { mutableStateOf(false) }
                val requester = roots.getValue(item.id)
                Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRequester(requester)
                            .then(if (entry != null && validEntry === requester) Modifier.focusRequester(entry) else Modifier)
                            .focusProperties {
                                left = rail
                                up = if (index == 0) FocusRequester.Cancel else roots.getValue(menu[index - 1].id)
                                down = if (index == menu.lastIndex) FocusRequester.Cancel else roots.getValue(menu[index + 1].id)
                            }
                            .onFocusChanged { focused = it.isFocused; if (it.isFocused) {
                                if (contentOwnedFocus && expectedRoot != item.id) {
                                    pendingFocus = true
                                } else {
                                    contentOwnedFocus = false; expectedRoot = null
                                    if (!pendingFocus) previewGroup(item)
                                    contentFocused(requester)
                                }
                            } }
                            .onPreviewKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown) false else when(event.key) {
                                    Key.DirectionRight -> { chooseGroup(item); true }
                                    Key.DirectionLeft -> { toRail(); true }
                                    Key.DirectionUp -> { expectedRoot = menu.getOrNull(index - 1)?.id; false }
                                    Key.DirectionDown -> { expectedRoot = menu.getOrNull(index + 1)?.id; false }
                                    else -> false
                                }
                            }
                            .padding(4.dp).tvLiquidGlass(focused, selected = group.id == item.id, quiet = true)
                            .clickable { chooseGroup(item) }.testTag("settings.category.${item.id}").padding(horizontal = 12.dp, vertical = 14.dp)) {
                    Icon(settingsMenuIcon(item.id), null, Modifier.size(18.dp),
                        tint = if (group.id == item.id) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(parityLabel(item.title), style = MaterialTheme.typography.titleMedium,
                        fontSize = 13.sp, lineHeight = 16.sp, maxLines = 2)
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight().padding(start = 16.dp)
            .focusProperties {
                exit = { direction ->
                    if (direction == FocusDirection.Up || direction == FocusDirection.Down) FocusRequester.Cancel
                    else FocusRequester.Default
                }
            }.onPreviewKeyEvent { event ->
                if (event.key == Key.DirectionLeft) expectedRoot = if (event.type == KeyEventType.KeyDown) group.id else null
                false
            }.onFocusChanged { contentHasFocus = it.hasFocus }.focusGroup().testTag("settings.content")) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                    if (page.id != group.id) Text(listOfNotNull(group.title,
                        SettingsMenus.parent(menu, pageId)?.takeIf { it.id != group.id }?.title)
                        .map { parityLabel(it) }.joinToString(" / "), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(parityLabel(page.title), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                    if (!leaf) Text(parityLabel(page.summary), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Spacer(Modifier.height(12.dp))
            pageState.SaveableStateProvider(pageId) {
                if (leaf) Box(Modifier.fillMaxSize().then(if (entry != null) Modifier.focusRequester(entry) else Modifier)
                    .focusProperties {
                        exit = { direction ->
                            if (direction == FocusDirection.Left) roots.getValue(group.id) else FocusRequester.Default
                        }
                    }.focusGroup().testTag("settings.form.${page.id}")) {
                    form(page.action!!, first, roots.getValue(group.id), { requester ->
                        contentOwnedFocus = true; expectedRoot = null
                        lastFormRequester = requester
                        contentFocused(requester)
                    }, ::openSetting, ::up)
                } else LazyVerticalGrid(GridCells.Fixed(2), Modifier.fillMaxSize().testTag("settings.menu.$pageId"),
                    contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    itemsIndexed(entries, key = { _, item -> item.id }) { index, item ->
                        var focused by remember { mutableStateOf(false) }
                        val requester = rows.getValue(item.id)
                        Surface(onClick = { open(item) }, shape = RoundedCornerShape(20.dp), color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.fillMaxWidth().focusRequester(requester)
                                .then(if (entry != null && validEntry === requester) Modifier.focusRequester(entry) else Modifier)
                                .focusProperties {
                                    left = if (index % 2 == 0) roots.getValue(group.id) else rows.getValue(entries[index - 1].id)
                                    right = if (index % 2 == 0 && index + 1 < entries.size) rows.getValue(entries[index + 1].id) else FocusRequester.Cancel
                                    up = if (index >= 2) rows.getValue(entries[index - 2].id) else FocusRequester.Cancel
                                    down = if (index + 2 < entries.size) rows.getValue(entries[index + 2].id) else FocusRequester.Cancel
                                }
                                .onFocusChanged { focused = it.isFocused; if (it.isFocused) {
                                    contentOwnedFocus = true; expectedRoot = null
                                    if (!pendingFocus) {
                                        lastFocusId = item.id
                                        focusByPage = focusByPage + (pageId to item.id)
                                    }
                                    contentFocused(requester)
                                } }
                                .padding(4.dp).tvLiquidGlass(focused)
                                .testTag("settings.item.${item.id}")) {
                            Column(Modifier.height(112.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Box(Modifier.size(30.dp).tvLiquidGlass(quiet = true, cornerRadius = 10.dp), contentAlignment = Alignment.Center) {
                                        Icon(settingsMenuIcon(item.id), null, Modifier.size(18.dp))
                                    }
                                    Text(parityLabel(item.title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (item.summary.isNotBlank()) Text(parityLabel(item.summary), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}
}
}

private fun settingsMenuIcon(id: String): ImageVector = when (id) {
    "account", "account_devices" -> Icons.Outlined.AccountCircle
    "profiles" -> Icons.Outlined.People
    "connections", "streaming", "debrid" -> Icons.Outlined.CloudQueue
    "extensions" -> Icons.Outlined.Extension
    "sports_replays", "web_replays" -> Icons.Outlined.PlayCircle
    "nzb", "nzbdav" -> Icons.Outlined.Storage
    "subtitles", "opensubtitles", "audio" -> Icons.Outlined.Subtitles
    "playback", "video", "episodes" -> Icons.Outlined.Tv
    "appearance", "display", "background" -> Icons.Outlined.Palette
    "library", "channels", "library_collections" -> Icons.Outlined.Folder
    "epg_sources" -> Icons.Outlined.CalendarToday
    "home_cards", "home_layout", "cards" -> Icons.Outlined.GridView
    "advanced", "about" -> Icons.Outlined.HelpOutline
    "tracking", "backup" -> Icons.Outlined.Sync
    else -> Icons.Outlined.Tune
}
