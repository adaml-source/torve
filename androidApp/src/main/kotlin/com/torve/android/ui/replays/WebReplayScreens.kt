package com.torve.android.ui.replays

import com.torve.android.ui.community.parityLabel as localizedUiText

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Check
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.torve.android.R
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.testTag
import com.torve.android.tv.components.tvSettingsFocusFrame
import com.torve.android.tv.components.TvClickToEditOutlinedTextField
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import coil3.compose.AsyncImage
import com.torve.data.auth.UserIdProvider
import com.torve.data.replays.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/** All entry points use these same destinations and the one shared configuration. */
fun NavGraphBuilder.webReplayRoutes(nav: NavHostController, isTv: Boolean,
    onPlay: (ReplayEvent, ResolvedReplay, Long) -> Unit) {
    composable("web_replays") {
        WebReplayBrowser(isTv, { nav.popBackStack() },
            { nav.navigate("web_replay_settings") }, { nav.navigate("web_replay/${Uri.encode(it)}") })
    }
    composable("web_replay_settings") {
        WebReplaySettings(isTv, { nav.popBackStack() }, { nav.navigate("web_replays") })
    }
    composable("web_replay/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
        WebReplayDetail(entry.arguments?.getString("id").orEmpty(), isTv, { nav.popBackStack() }, onPlay,
            onRelated = { nav.navigate("web_replay/" + Uri.encode(it)) })
    }
}

@Composable private fun replayState(catalogue: WebReplayCatalogue): WebReplayState {
    val state by catalogue.state.collectAsState()
    val ids: UserIdProvider = koinInject()
    return state.takeIf { it.owner == ids.currentDataUserId() } ?: WebReplayState()
}

internal enum class ReplayActionTone { STANDARD, PLAY, HIGHLIGHTS }

@Composable internal fun ReplayAction(label: String, modifier: Modifier = Modifier, enabled: Boolean = true,
    tone: ReplayActionTone = ReplayActionTone.STANDARD, icon: ImageVector? = null, detail: String? = null,
    onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val pane = com.torve.android.ui.community.LocalEmbeddedSettingsControls.current
    if (pane != null && com.torve.android.tv.components.LocalFireForm.current) {
        pane.Action(label, detail, enabled, modifier, false, onClick)
        return
    }
    val symbol = icon ?: when (tone) {
        ReplayActionTone.PLAY -> Icons.Default.PlayArrow
        ReplayActionTone.HIGHLIGHTS -> Icons.Default.Slideshow
        else -> null
    }
    val context = LocalContext.current
    if (com.torve.android.device.DeviceFormFactor.isTv(context)) {
        ReplayGlassButton(modifier, enabled, onClick) { _ ->
            symbol?.let { image ->
                Box(Modifier.size(38.dp).background(Color.White.copy(alpha = .09f), RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
                    Icon(image, null, Modifier.size(22.dp), tint = Color.White.copy(alpha = .94f))
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(label.removePrefix("▶ "), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = .67f)) }
            }
        }
        return
    }
    OutlinedButton(onClick, enabled = enabled, border = BorderStroke(0.dp, Color.Transparent), shape = RoundedCornerShape(18.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (tone == ReplayActionTone.PLAY) .65f else .32f),
            contentColor = MaterialTheme.colorScheme.onSurface),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        modifier = modifier.heightIn(min = 56.dp).onFocusChanged { focused = it.isFocused }.tvSettingsFocusFrame(focused)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            symbol?.let { Icon(it, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary) }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(label.removePrefix("▶ "), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

@Composable private fun ReplayMetadata(values: List<String>) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        values.filter { it.isNotBlank() }.forEach { value ->
            Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.onSurface.copy(alpha = .07f)) {
                Text(value, Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable private fun ReplayControl(text: String, modifier: Modifier = Modifier,
    selected: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    var focus by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(9.dp)
    val gold = Color(0xFFFFCE60)
    Row(modifier.heightIn(min = 40.dp).onFocusChanged { focus = it.isFocused }
        .background(if (focus) gold else if (selected) gold.copy(alpha = .14f) else Color.White.copy(alpha = .065f), shape)
        .clip(shape).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 13.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (selected) Icon(Icons.Default.Check, null, Modifier.size(16.dp), tint = if (focus) Color.Black else gold)
        Text(text, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, maxLines = 1,
            overflow = TextOverflow.Ellipsis, color = when {
                focus -> Color.Black
                selected -> gold
                !enabled -> Color.LightGray
                else -> Color.White
            })
    }
}

@Composable internal fun ReplayTopBar(title: String, isTv: Boolean, onBack: () -> Unit, backModifier: Modifier = Modifier,
    requestInitialFocus: Boolean = true, trailing: @Composable () -> Unit = {}) {
    val focus = remember { FocusRequester() }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        com.torve.android.ui.components.BackButton(onClick = onBack, modifier = Modifier.focusRequester(focus).then(backModifier))
        Text(title, Modifier.weight(1f), color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        trailing()
    }
    LaunchedEffect(isTv, requestInitialFocus) { if (isTv && requestInitialFocus) focus.requestFocus() }
}

@Composable private fun ReplayCard(event: ReplayEvent, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    OutlinedCard(onClick, modifier.onFocusChanged { focused = it.hasFocus }.tvSettingsFocusFrame(focused),
        shape = RoundedCornerShape(20.dp), border = BorderStroke(0.dp, Color.Transparent),
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .28f))) {
        val badges = remember(event) { ReplayPresentation.badges(event, null) }
        ReplayCardArtwork(event, badges)
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (badges.size != 2) Text(ReplayPresentation.title(event, null), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold)
            Text(listOf(ReplayPresentation.competition(event), replayDate(event.date)).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable fun WebReplayRail(onEvent: (String) -> Unit, onBrowse: () -> Unit, onSettings: () -> Unit, title: String,
    catalogue: WebReplayCatalogue = koinInject()) {
    val state = replayState(catalogue)
    if (!state.enabled) return
    Column(Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(3.dp).height(24.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)))
            Spacer(Modifier.width(10.dp))
            Text(localizedUiText(title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            IconButton(onSettings) { Icon(Icons.Default.Settings, localizedUiText("Replay websites")) }
            TextButton(onBrowse) { Text(localizedUiText("See all")) }
        }
        if (state.events.isNotEmpty()) LazyRow(contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(state.events.take(20), key = { it.id }) { event -> ReplayCard(event, Modifier.width(260.dp)) { onEvent(event.id) } }
        } else Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(localizedUiText(if (state.websites.none { it.enabled }) "Add a replay website to get started." else if (state.loading)
                "Finding replays…" else "Browse your websites or refresh to find replays."))
            ReplayAction(localizedUiText(if (state.websites.isEmpty()) "Add website" else "Browse replays"), onClick = if (state.websites.isEmpty()) onSettings else onBrowse)
        }
    }
}

@Composable fun WebReplaySettings(isTv: Boolean, onBack: () -> Unit, onBrowse: () -> Unit,
    catalogue: WebReplayCatalogue = koinInject(), embedded: Boolean = false,
    entryFocus: FocusRequester? = null, onFocused: (FocusRequester) -> Unit = {}) {
    if (com.torve.android.ui.profile.FamilySettingsLocked()) return
    val state = replayState(catalogue)
    val scope = rememberCoroutineScope()
    var url by rememberSaveable(state.owner) { mutableStateOf("") }
    var name by rememberSaveable(state.owner) { mutableStateOf("") }
    var busy by remember(state.owner) { mutableStateOf(false) }
    val copyProfiles by produceState<List<com.torve.domain.model.UserProfile>>(emptyList(), state.owner) { value = catalogue.copyProfiles() }
    var message by remember(state.owner) { mutableStateOf<String?>(null) }
    fun update(operation: suspend () -> Unit) {
        if (busy) return
        busy = true; message = null
        scope.launch {
            try { operation() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { message = "Check the website address and try again." }
            finally { busy = false }
        }
    }
    var addDialog by rememberSaveable(state.owner) { mutableStateOf(false) }
    var copyDialog by rememberSaveable(state.owner) { mutableStateOf(false) }
    var selectedSite by remember(state.owner) { mutableStateOf<ReplayWebsite?>(null) }
    val homeFocus = entryFocus ?: remember { FocusRequester() }
    val addFocus = remember { FocusRequester() }
    val copyFocus = remember { FocusRequester() }
    val siteFocus = remember(state.websites.map { it.id }) { state.websites.associate { it.id to FocusRequester() } }
    val scopeModifier = if (embedded) Modifier else Modifier.background(MaterialTheme.colorScheme.background).safeDrawingPadding().imePadding()
    @Composable fun setting(title: String, detail: String, requester: FocusRequester, enabled: Boolean = true, click: () -> Unit) {
        var focused by remember { mutableStateOf(false) }
        val pane = com.torve.android.ui.community.LocalEmbeddedSettingsControls.current
        if (pane != null && com.torve.android.tv.components.LocalFireForm.current) {
            pane.Action(title, detail, enabled, Modifier.focusRequester(requester)
                .onFocusChanged { if (it.isFocused) onFocused(requester) }, requester != homeFocus, click)
            return
        }
        OutlinedCard(click, modifier = Modifier.fillMaxWidth().focusRequester(requester)
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocused(requester) }
            .tvSettingsFocusFrame(focused),
            enabled = enabled, shape = RoundedCornerShape(20.dp), border = BorderStroke(0.dp, Color.Transparent),
            colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .3f))) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    @Composable fun dialog(title: String, dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
        Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = !isTv)) {
            Surface(shape = RoundedCornerShape(if (com.torve.android.tv.components.LocalFireForm.current) 6.dp else 24.dp),
                color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.widthIn(max = if (isTv) 760.dp else 560.dp).fillMaxWidth(if (isTv) .9f else 1f).heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    content()
                }
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize().then(scopeModifier).testTag("replays.settings"),
        contentPadding = PaddingValues(horizontal = if (embedded) 0.dp else if (isTv) 48.dp else 20.dp,
            vertical = if (embedded) 0.dp else 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!embedded) item { ReplayTopBar(localizedUiText("Sports Replays"), isTv, onBack) }
        item { setting(localizedUiText("Show on Home"), localizedUiText(if (state.enabled) "On · Your replays appear in a Home row" else "Off · Your websites stay saved"),
            homeFocus, state.loaded && !busy) { update { catalogue.configure(!state.enabled) } } }
        item {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(localizedUiText("Your websites"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text("${state.websites.size} / 12", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item { setting(localizedUiText("Add website"), localizedUiText("Enter a replay page or competition address"), addFocus, !busy && state.websites.size < 12) {
            message = null; addDialog = true
        } }
        if (state.websites.isEmpty()) item {
            Text(localizedUiText("Add a website to keep its games and replay sources together."),
                modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(state.websites, key = { it.id }) { site ->
            setting(site.name, localizedUiText("${if (site.enabled) "Enabled" else "Disabled"} · ${Uri.parse(site.url).host.orEmpty()}"),
                siteFocus.getValue(site.id), !busy) { selectedSite = site }
        }
        item { Text(localizedUiText("Across your devices"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp)) }
        item { Text(localizedUiText("Websites sync with the same account and profile. Viewing progress stays separate for each profile."),
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
        if (copyProfiles.isNotEmpty()) item { setting(localizedUiText("Copy websites to profile"), localizedUiText("Add these websites to another profile"), copyFocus,
            !busy && state.websites.isNotEmpty()) { copyDialog = true } }
        item { message?.let { Text(localizedUiText(it), color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        if (!embedded) item { ReplayAction(localizedUiText("Browse replays"), enabled = state.enabled, onClick = onBrowse) }
        item { Spacer(Modifier.height(if (isTv) 28.dp else 88.dp)) }
    }
    if (addDialog) dialog(localizedUiText("Add replay website"), { addDialog = false; addFocus.requestFocus() }) {
        val first = remember { FocusRequester() }
        Text(localizedUiText("Use a page with replay cards, such as a sport or competition page."), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (isTv) {
            TvClickToEditOutlinedTextField(url, { url = it }, { Text(localizedUiText("Website address")) }, true,
                Modifier.fillMaxWidth().focusRequester(first).testTag("replays.website.address"))
            TvClickToEditOutlinedTextField(name, { name = it }, { Text(localizedUiText("Name (optional)")) }, true, Modifier.fillMaxWidth())
            Text(localizedUiText("Press OK to edit a field. Press Back to finish typing."), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text(localizedUiText("Website address")) }, singleLine = true)
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(localizedUiText("Name (optional)")) }, singleLine = true)
        }
        message?.let { Text(localizedUiText(it)) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ReplayAction(localizedUiText(if (busy) "Adding…" else "Add website"), enabled = url.isNotBlank() && !busy) {
                update { catalogue.addWebsite(url, name); url = ""; name = ""; addDialog = false; addFocus.requestFocus() }
            }
            ReplayAction(localizedUiText("Cancel"), enabled = !busy) { addDialog = false; addFocus.requestFocus() }
        }
        LaunchedEffect(isTv) { if (isTv) { withFrameNanos { }; first.requestFocus() } }
    }
    if (copyDialog) dialog(localizedUiText("Copy websites to profile"), { copyDialog = false; copyFocus.requestFocus() }) {
        val first = remember { FocusRequester() }
        Text(localizedUiText("Existing websites are kept. Each profile keeps its own replay progress."), color = MaterialTheme.colorScheme.onSurfaceVariant)
        copyProfiles.forEachIndexed { index, profile ->
            ReplayAction(profile.name, if (index == 0) Modifier.fillMaxWidth().focusRequester(first) else Modifier.fillMaxWidth(), enabled = !busy) {
                update { catalogue.copyToProfile(profile.id); copyDialog = false; message = "Websites copied to ${profile.name}."; copyFocus.requestFocus() }
            }
        }
        ReplayAction(localizedUiText("Cancel"), enabled = !busy) { copyDialog = false; copyFocus.requestFocus() }
        LaunchedEffect(isTv) { if (isTv) { withFrameNanos { }; first.requestFocus() } }
    }
    selectedSite?.let { site -> dialog(site.name, { selectedSite = null; siteFocus[site.id]?.requestFocus() }) {
        val first = remember { FocusRequester() }
        Text(site.url, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ReplayAction(localizedUiText(if (site.enabled) "Disable website" else "Enable website"), Modifier.fillMaxWidth().focusRequester(first), !busy) {
            update { catalogue.setWebsiteEnabled(site.id, !site.enabled); selectedSite = null; siteFocus[site.id]?.requestFocus() }
        }
        ReplayAction(localizedUiText("Remove website"), Modifier.fillMaxWidth(), !busy) {
            update { catalogue.removeWebsite(site.id); selectedSite = null; addFocus.requestFocus() }
        }
        ReplayAction(localizedUiText("Done"), Modifier.fillMaxWidth(), !busy) { selectedSite = null; siteFocus[site.id]?.requestFocus() }
        LaunchedEffect(isTv) { if (isTv) { withFrameNanos { }; first.requestFocus() } }
    } }
}

@Composable fun WebReplayBrowser(isTv: Boolean, onBack: () -> Unit, onSettings: () -> Unit, onEvent: (String) -> Unit,
    catalogue: WebReplayCatalogue = koinInject()) {
    val state = replayState(catalogue)
    ReplayBrowserContent(state, isTv, onBack, onSettings, onEvent, catalogue::refresh, catalogue::reload, catalogue::loadMore)
}

@Composable internal fun ReplayBrowserContent(state: WebReplayState, isTv: Boolean,
    onBack: () -> Unit, onSettings: () -> Unit, onEvent: (String) -> Unit, refresh: () -> Unit,
    onReload: () -> Unit, onMore: () -> Unit) {
    // Capture once on re-entry. A tap before navigation must not steal focus on the way out.
    var opened by rememberSaveable(state.owner) { mutableStateOf<String?>(null) }
    var openedIndex by rememberSaveable(state.owner) { mutableIntStateOf(0) }
    val returning = remember(state.owner) { opened }
    LaunchedEffect(state.owner) {
        if (returning == null || !state.loaded) refresh()
    }
    var query by rememberSaveable(state.owner) { mutableStateOf("") }
    var site by rememberSaveable(state.owner) { mutableStateOf("") }
    var sport by rememberSaveable(state.owner) { mutableStateOf("") }
    val events = remember(state.events, query, site, sport) {
        val term = query.trim()
        state.events.filter { event ->
            (site.isBlank() || site == event.websiteId) &&
                (sport.isBlank() || if (sport == "NFL") ReplayPresentation.competition(event) == sport
                    else sport == ReplayPresentation.sport(event)) &&
                (term.isEmpty() || event.title.contains(term, true) || event.competition.contains(term, true) ||
                    ReplayPresentation.competition(event).contains(term, true))
        }
    }
    if (!isTv) {
        MobileReplayBrowserContent(state, query, site, sport, { query = it }, { site = it }, { sport = it },
            onBack, onSettings, onReload, onEvent, onMore)
        return
    }
    var filters by remember(state.owner) { mutableStateOf(false) }
    var search by rememberSaveable(state.owner) { mutableStateOf(query.isNotBlank()) }
    val count = listOf(site, sport).count { it.isNotBlank() }
    val grid = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    val card = remember { FocusRequester() }
    var cardFocused by remember { mutableStateOf(false) }
    val back = remember { FocusRequester() }
    var pending by remember(state.owner) { mutableStateOf(returning) }
    val criteria = Triple(query, site, sport)
    var previous by remember(state.owner) { mutableStateOf(criteria) }
    LaunchedEffect(criteria) {
        if (previous != criteria) {
            previous = criteria
            pending = null
            opened = null
            grid.scrollToItem(0)
        }
    }
    val target = remember(events, pending, state.loaded, state.loading) {
        if (pending == null) -1 else events.indexOfFirst { it.id == pending }.let {
            if (it >= 0 || !state.loaded || state.loading) it else minOf(openedIndex, events.lastIndex)
        }
    }
    val targetId = events.getOrNull(target)?.id
    LaunchedEffect(pending, target, targetId, state.loaded, state.loading) {
        if (pending == null || (target < 0 && (!state.loaded || state.loading))) return@LaunchedEffect
        if (target >= 0) {
            // Navigation Compose restores both the grid index and the pixel offset.
            // Only reposition if the refreshed catalogue moved the event out of view.
            withFrameNanos { }
            if (grid.layoutInfo.visibleItemsInfo.none { it.key == targetId }) grid.scrollToItem(target)
            repeat(8) {
                withFrameNanos { }
                runCatching { card.requestFocus() }
                if (cardFocused) {
                    pending = null
                    opened = null
                    return@LaunchedEffect
                }
            }
        }
        pending = null
        opened = null
        back.requestFocus()
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().imePadding()
        .padding(horizontal = 32.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ReplayTopBar(localizedUiText("Sports Replays"), true, onBack,
            backModifier = Modifier.focusRequester(back), requestInitialFocus = returning == null) {
            ReplayControl(localizedUiText("Search"), selected = search) {
                search = !search
                if (!search) query = ""
            }
            ReplayControl(localizedUiText("Filters") + when {
                sport == "NFL" && count == 1 -> "  ·  NFL"
                count > 0 -> "  ·  $count"
                else -> ""
            }, selected = count > 0) { filters = true }
            ReplayControl(localizedUiText(if (state.loading) "Updating…" else "Refresh"), enabled = !state.loading) { onReload() }
            ReplayControl(localizedUiText("Websites"), onClick = onSettings)
        }
        if (search) {
            TvClickToEditOutlinedTextField(query, { query = it }, { Text(localizedUiText("Find a replay")) }, true, Modifier.fillMaxWidth())
        }
        val websiteIssue = state.error?.takeIf { !state.loading && state.enabled && it.isNotBlank() }
        if (websiteIssue != null) {
            Text(localizedUiText(websiteIssue), color = Color(0xFFFFCE60), style = MaterialTheme.typography.bodyMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (events.isEmpty() && websiteIssue == null) {
            Text(localizedUiText(if (!state.enabled) "Enable Sports Replays in Websites to begin." else if (state.loading) "Finding replays…"
                else if (query.isNotBlank() || count > 0) "No replays match these filters." else "Your websites may need to open in a browser. You can refresh or manage them in Websites."))
        }
        LazyVerticalGrid(GridCells.Fixed(4), Modifier.weight(1f).testTag("replay.grid"), state = grid,
            contentPadding = PaddingValues(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            gridItems(events, key = { it.id }) { event ->
                var focused by remember { mutableStateOf(false) }
                val shape = RoundedCornerShape(10.dp)
                val accent = Color(0xFFFFCE60)
                Column(Modifier.fillMaxWidth().testTag("replay.grid." + event.id)
                    .then(if (event.id == targetId) Modifier.focusRequester(card) else Modifier)
                    .onFocusChanged {
                        focused = it.isFocused
                        if (event.id == targetId) cardFocused = it.isFocused
                    }.clickable {
                        opened = event.id
                        openedIndex = events.indexOf(event).coerceAtLeast(0)
                        onEvent(event.id)
                    }) {
                    Box(Modifier.fillMaxWidth().clip(shape).then(if (focused) Modifier.border(3.dp, accent, shape) else Modifier)) {
                        ReplayCardArtwork(event)
                    }
                    Text(replayCaption(event), Modifier.padding(top = 5.dp), color = if (focused) accent else Color(0xFFC1C5CE),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, lineHeight = 17.sp)
                }
            }
            if (state.hasMore) item { ReplayControl(localizedUiText(if (state.loading) "Updating…" else "Load more replays"), enabled = !state.loading) { onMore() } }
        }
    }
    if (filters) Dialog(onDismissRequest = { filters = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val first = remember { FocusRequester() }
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.End) {
            Column(Modifier.width(350.dp).fillMaxHeight().background(Color(0xFF151820)).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(localizedUiText("Filters"), Modifier.weight(1f), color = Color.White, fontSize = 22.sp)
                    ReplayControl(localizedUiText("Done"), Modifier.focusRequester(first)) { filters = false }
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item { ReplayControl(localizedUiText("All sports"), Modifier.fillMaxWidth(), sport.isBlank()) { sport = "" } }
                    if (state.events.any { ReplayPresentation.competition(it) == "NFL" }) {
                        item { ReplayControl("NFL", Modifier.fillMaxWidth(), sport == "NFL") { sport = "NFL" } }
                    }
                    items(state.events.map { ReplayPresentation.sport(it) }.filter { it.isNotBlank() }.distinct().sorted()) { value ->
                        ReplayControl(localizedUiText(value), Modifier.fillMaxWidth(), sport == value) { sport = value }
                    }
                    item { Spacer(Modifier.height(8.dp)) }
                    item { ReplayControl(localizedUiText("All websites"), Modifier.fillMaxWidth(), site.isBlank()) { site = "" } }
                    items(state.websites.filter { it.enabled }, key = { it.id }) { value ->
                        ReplayControl(value.name, Modifier.fillMaxWidth(), site == value.id) { site = value.id }
                    }
                }
                ReplayControl(localizedUiText("Reset filters"), Modifier.fillMaxWidth()) { site = ""; sport = ""; query = "" }
            }
        }
        LaunchedEffect(Unit) { first.requestFocus() }
    }
}

@Composable fun WebReplayDetail(id: String, isTv: Boolean, onBack: () -> Unit,
    onPlay: (ReplayEvent, ResolvedReplay, Long) -> Unit, catalogue: WebReplayCatalogue = koinInject(),
    playback: ReplayPlaybackStore = koinInject(), onRelated: (String) -> Unit) {
    val state = replayState(catalogue)
    if (!state.loaded) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    key(id, state.owner, state.enabled) {
        val scope = rememberCoroutineScope()
        val context = LocalContext.current
        var event by remember { mutableStateOf<ReplayEvent?>(null) }
        var options by remember { mutableStateOf<List<ReplaySourceOption>>(emptyList()) }
        var selection by rememberSaveable { mutableStateOf<String?>(null) }
        var preferredId by rememberSaveable { mutableStateOf<String?>(null) }
        var loading by remember { mutableStateOf(true) }
        var resolving by remember { mutableStateOf(false) }
        var issue by remember { mutableStateOf<ReplayIssue?>(null) }
        var refresh by remember { mutableIntStateOf(0) }
        var highlights by remember { mutableStateOf(false) }
        val current = event
        val games = remember(current, options) { current?.let { ReplayPresentation.games(it, options) }.orEmpty() }
        val game = games.firstOrNull { it.mediaId == selection } ?: games.firstOrNull()
        val source = game?.options?.let { group -> group.firstOrNull { it.id == preferredId } ?: group.firstOrNull() }
        val related = remember(current, state.events) {
            current?.let { ReplayPresentation.recordings(it, state.events) }.orEmpty()
        }
        var progress by remember(game?.mediaId) { mutableStateOf<ReplayProgress?>(null) }
        var bookmarkReady by remember(game?.mediaId) { mutableStateOf(false) }
        LaunchedEffect(game?.mediaId) {
            if (game != null) {
                try { progress = playback.progress(game.mediaId) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { progress = null }
                bookmarkReady = true
            }
        }
        LaunchedEffect(refresh) {
            loading = true
            issue = null
            try {
                val value = if (state.enabled) catalogue.event(id) else null
                if (value != event) options = emptyList()
                event = value
                if (value == null) issue = ReplayIssue.Unavailable
                else {
                    val results = catalogue.sources(value)
                    if (selection != null && results.none { ReplayPresentation.mediaId(value, it.gameTitle) == selection }) {
                        selection = null
                        preferredId = null
                    }
                    options = results
                    if (results.isEmpty()) issue = ReplayIssue.Empty
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { issue = ReplayIssue.Lookup }
            finally { loading = false }
        }
        fun play(restart: Boolean) {
            if (current == null || game == null || source == null || resolving || loading || !bookmarkReady) return
            resolving = true
            issue = null
            scope.launch {
                try {
                    val result = catalogue.attempt(current, source, game.options)
                    val stream = result.stream
                    if (stream == null) issue = if (result.timedOut) ReplayIssue.Timeout else ReplayIssue.Playback
                    else if (catalogue.event(id) == current && catalogue.state.value.owner == state.owner) {
                        val start = if (restart) 0L else progress?.positionMs ?: 0L
                        playback.stage(stream)
                        onPlay(current.copy(id = game.mediaId, title = game.label, artwork = null), stream, start)
                    } else issue = ReplayIssue.Unavailable
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { issue = ReplayIssue.Playback }
                finally { resolving = false }
            }
        }
        ReplayDetailContent(current, isTv, games, game, source, related,
            loading || resolving || (game != null && !bookmarkReady), resolving, issue, progress, onBack,
            onPlay = ::play, onHighlights = { highlights = true }, onRefresh = { refresh++ },
            onGame = { selection = it.mediaId; preferredId = null; issue = null },
            onSource = { preferredId = it.id; issue = null }, onRelated = onRelated,
            onOpenWebsite = {
                if (current != null) runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(current.pageUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.onFailure { issue = ReplayIssue.Website }
            })
        if (highlights && current != null) ReplayHighlightsChooser(current, game?.name, isTv, catalogue) { highlights = false }
    }
}

@Composable private fun ReplayHighlightsChooser(event: ReplayEvent, game: String?, isTv: Boolean,
    catalogue: WebReplayCatalogue, dismiss: () -> Unit) {
    val context = LocalContext.current
    var videos by remember(event.id, game) { mutableStateOf<List<ReplayHighlight>>(emptyList()) }
    var loading by remember(event.id, game) { mutableStateOf(true) }
    var browsingUrl by remember { mutableStateOf<String?>(null) }
    var playingHighlight by remember(event.id, game) { mutableStateOf<ReplayHighlight?>(null) }
    val closeFocus = remember { FocusRequester() }
    LaunchedEffect(event.id, game) {
        try { videos = catalogue.highlights(event, game) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { videos = emptyList() }
        finally { loading = false }
    }
    fun open(url: String) {
        browsingUrl = url
    }
    Dialog(dismiss, properties = DialogProperties(usePlatformDefaultWidth = !isTv)) {
        val secondary = if (isTv) Color.White.copy(alpha = .72f) else MaterialTheme.colorScheme.onSurfaceVariant
        Box(if (isTv) Modifier.fillMaxSize().background(Color.Black.copy(.35f)) else Modifier, contentAlignment = Alignment.CenterEnd) {
        Surface(shape = RoundedCornerShape(if (isTv) 0.dp else 24.dp),
            modifier = if (isTv) Modifier.fillMaxHeight().fillMaxWidth(.49f) else Modifier,
            color = if (isTv) Color(0xFF15181F) else MaterialTheme.colorScheme.surface,
            contentColor = if (isTv) Color.White else MaterialTheme.colorScheme.onSurface) {
            Column(Modifier.widthIn(max = 900.dp).fillMaxWidth().heightIn(max = if (isTv) 480.dp else 700.dp).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(localizedUiText("Highlights"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                        Text(ReplayPresentation.title(event, game), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            color = secondary)
                    }
                    ReplayAction(localizedUiText("Close"), Modifier.focusRequester(closeFocus), icon = Icons.Default.Close, onClick = dismiss)
                }
                ReplayMetadata(listOf(ReplayHighlights.channelName(event), event.date))
                LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (loading) item { Text(localizedUiText("Finding highlights…"), color = secondary) }
                    items(videos, key = { it.id }) { video ->
                        ReplayHighlightChoice(video, isTv) { playingHighlight = video }
                    }
                    if (!loading && videos.isEmpty()) item {
                        Text(localizedUiText(if (game == null && event.title.contains("replays", true)) "Choose Game highlights beside a matchup, or browse the official channel below."
                            else "No highlight could be confirmed for this matchup and date yet."), color = secondary)
                    }
                }
                ReplayAction(localizedUiText(if (ReplayHighlights.channelName(event) == "YouTube") "Search YouTube" else "Browse official ${ReplayHighlights.channelName(event)} highlights"),
                    Modifier.fillMaxWidth(), icon = Icons.Default.Slideshow, detail = localizedUiText("YouTube browsing may reveal scores or results")) { open(ReplayHighlights.searchUrl(event, game)) }
                Text(if (isTv) stringResource(R.string.replay_highlight_tv_playback) else
                    localizedUiText("Matchup, coverage and runtime are shown without scores or results. Highlights play inside Torve."), style = MaterialTheme.typography.bodySmall,
                    color = secondary)
            }
        }
        LaunchedEffect(isTv) { if (isTv) { withFrameNanos { }; closeFocus.requestFocus() } }
    }
    }
    playingHighlight?.let { video ->
        ReplayHighlightPlayer(video, onDismiss = { playingHighlight = null }, onOpenExternal = { playingHighlight = null; open(video.url) }, isTv = isTv)
    }
    browsingUrl?.let { url -> ReplayYouTubeBrowser(url) { browsingUrl = null } }
}


@Composable internal fun ReplayHighlightChoice(video: ReplayHighlight, isTv: Boolean, onPlay: () -> Unit) {
    if (isTv) {
        ReplayGlassButton(Modifier.fillMaxWidth().testTag("highlight.choice.${video.id}"), onClick = onPlay) { _ ->
            Box(Modifier.size(54.dp).background(Color.White.copy(alpha = .1f), RoundedCornerShape(18.dp)), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.PlayArrow, null, Modifier.size(30.dp), tint = Color.White)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(ReplayPresentation.matchup(video.matchupLabel).ifBlank { video.contentLabel }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(video.contentLabel, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = .9f))
                Text(localizedUiText(listOf(localizedUiText(if (video.isOfficial) "Official channel" else "YouTube creator"), video.contextLabel)
                    .filter { it.isNotBlank() }.joinToString(" · ")), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = .65f),
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Surface(shape = RoundedCornerShape(12.dp), color = Color.White.copy(alpha = .12f), contentColor = Color.White) {
                Text(video.durationLabel, Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
        }
        return
    }
    var focused by remember { mutableStateOf(false) }
    OutlinedCard(onPlay, Modifier.fillMaxWidth().onFocusChanged { focused = it.hasFocus }.tvSettingsFocusFrame(focused),
        shape = RoundedCornerShape(20.dp), border = BorderStroke(0.dp, Color.Transparent),
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .35f))) {
        Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(if (isTv) 64.dp else 48.dp).clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.PlayArrow, null, Modifier.size(28.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(ReplayPresentation.matchup(video.matchupLabel).ifBlank { video.contentLabel }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("${video.contentLabel} · ${video.durationLabel}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                if (video.contextLabel.isNotBlank()) Text(video.contextLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(localizedUiText(listOf(if (video.isOfficial) "Official channel" else "YouTube creator").filter { it.isNotBlank() }.joinToString(" · ")),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Default.PlayArrow, localizedUiText("Play highlights"), Modifier.size(30.dp), tint = MaterialTheme.colorScheme.primary)
        }
    }
}
