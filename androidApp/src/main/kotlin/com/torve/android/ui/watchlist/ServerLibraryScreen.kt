package com.torve.android.ui.watchlist

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.torve.android.R
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.torve.android.ui.community.parityLabel
import com.torve.android.ui.components.BackButton
import com.torve.data.auth.UserIdProvider
import com.torve.data.integrations.*
import com.torve.data.profile.FamilyControls
import com.torve.domain.model.MediaItem
import com.torve.presentation.library.ServerLibraryViewModel
import com.torve.presentation.settings.SettingsViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.koin.mp.KoinPlatform
import java.util.UUID

internal data class ServerLocation(val id: String = UUID.randomUUID().toString(), val provider: String,
    val server: String? = null, val parent: ServerLibraryEntry? = null, val person: ServerLibraryPerson? = null,
    val detail: ServerLibraryEntry? = null)

/** One phone/remote experience for all three services, including nested titles and actor pages. */
@Composable
fun ServerLibraryScreen(provider: String = "", fixedServer: String? = null, parentId: String? = null,
    parentTitle: String? = null, tv: Boolean = false, showBack: Boolean = false, modifier: Modifier = Modifier,
    onBack: () -> Unit = {}, onSetup: () -> Unit = {}, onPlay: (String, String, MediaItem?) -> Unit,
    onPerson: (Int) -> Unit = {}, railFocusRequester: FocusRequester? = null,
    onFirstContentRequester: (FocusRequester) -> Unit = {}, onContentFocused: (FocusRequester) -> Unit = {},
    shouldAutoFocus: Boolean = false, settings: SettingsViewModel = koinInject(), family: FamilyControls = koinInject(),
    users: UserIdProvider = koinInject()) {
    val prefs by settings.state.collectAsState()
    // The embedded Library tab already consumes the status bar, including its nested pages.
    val pageModifier = if (showBack && !tv) {
        modifier.windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top))
    } else modifier
    val policy by family.state.collectAsState()
    val preview = com.torve.android.tv.settings.rememberTvFocusPreviewPolicy(prefs.personalDataUserId)
    val owner = "${users.currentDataUserIdOrNull()}|${family.contentSessionKey()}|${prefs.plexServerRevision}|${prefs.jellyfinServerRevision}|${prefs.embyConnectionRevision}"
    val retained: ServerLibraryNavigationState = androidx.lifecycle.viewmodel.compose.viewModel(key = "server-library|$provider|$fixedServer|$parentId")
    val identity = "${users.currentDataUserIdOrNull()}|${family.contentSessionKey()}"
    val session = retained.session(identity) { ServerLocation(provider = provider, server = fixedServer,
        parent = parentId?.let { ServerLibraryEntry(it, parentTitle.orEmpty(), "folder", null) }) }
    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides ServerLibraryEdgeScroll,
        com.torve.android.ui.components.LocalRatingPrefs provides prefs.ratingPrefs) {
    key(session) {
        val states = rememberSaveableStateHolder()
        val controllers = session.controllers
        val pages = session.pages
        val current = pages.last()
        fun back() = session.back(onBack)
        fun switchServer(connection: ServerLibraryConnection) {
            controllers[pages.first().id]?.state?.value?.connection?.let(session::rememberRoot)
            session.switchServer(connection, provider)
        }
        BackHandler(enabled = pages.size > 1 || showBack, onBack = ::back)
        if (!policy.loaded || !prefs.playbackSettingsLoaded) {
            Box(pageModifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else if (policy.needsUnlock || policy.isKids) {
            Box(pageModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (showBack && !tv) BackButton(::back, Modifier.align(Alignment.TopStart).padding(12.dp))
                Text(parityLabel("Server libraries are unavailable for this profile."))
            }
        } else states.SaveableStateProvider(current.id) { key(current.id, owner) {
            val connection = prefs.serverLibraries.firstOrNull { it.provider == current.provider && it.url == current.server }
            if (current.detail != null && connection != null) {
                ServerLibraryDetail(current.detail, connection, owner, tv, ::back,
                    onBrowse = { session.pages = pages + ServerLocation(provider = connection.provider, server = connection.url, parent = current.detail) },
                    onActor = { person -> session.pages = pages + ServerLocation(provider = connection.provider, server = connection.url, person = person) },
                    onRelated = { item -> session.pages = pages + ServerLocation(provider = connection.provider, server = connection.url, detail = item) },
                    onPlay = onPlay, onPerson = onPerson, modifier = pageModifier, rail = railFocusRequester, onSwitchServer = ::switchServer,
                    onReplace = { item ->
                        val existing = if (item.type == "show") pages.indexOfLast { it.provider == connection.provider && it.server == connection.url && it.detail?.id == item.id && it.detail.type == "show" } else -1
                        session.pages = if (existing >= 0) pages.take(existing + 1)
                            else pages.dropLast(1) + ServerLocation(provider = connection.provider, server = connection.url, detail = item)
                    }, onFirst = onFirstContentRequester, onFocused = onContentFocused)
            } else {
                val controller = remember(current.id) { controllers.getOrPut(current.id) { KoinPlatform.getKoin().get() } }
                var optionsTarget by remember { mutableStateOf<Pair<ServerLibraryEntry, ServerLibraryConnection>?>(null) }
                var restoreOptionsFocus by remember { mutableStateOf<() -> Unit>({}) }
                ServerLibraryBrowse(current, controller, owner, tv, showBack || pages.size > 1, ::back, onSetup,
                    onOpen = { item, server -> session.pages = pages + ServerLocation(provider = server.provider, server = server.url, detail = item) },
                    railFocusRequester, onFirstContentRequester, onContentFocused, shouldAutoFocus || pages.size > 1, pageModifier, onSwitchServer = ::switchServer, focusPreview = tv && preview.enabled("mediaServers"),
                    onOptions = { item, server, restore -> optionsTarget = item to server; restoreOptionsFocus = restore },
                    posterPresentation = { item, server -> rememberServerLibraryPoster(item, server, owner) })
                optionsTarget?.let { (item, server) -> ServerLibraryQuickActions(item, server, owner,
                    onDismiss = { optionsTarget = null; restoreOptionsFocus() },
                    onDetails = { session.pages = pages + ServerLocation(provider = server.provider, server = server.url, detail = item) },
                    onChanged = controller::reload, onPlay = onPlay) }
            }
        } }
    }
    }
}

@Composable
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
internal fun ServerLibraryBrowse(location: ServerLocation, controller: ServerLibraryViewModel, owner: String, tv: Boolean,
    showBack: Boolean, onBack: () -> Unit, onSetup: () -> Unit, onOpen: (ServerLibraryEntry, ServerLibraryConnection) -> Unit,
    rail: FocusRequester?, onFirst: (FocusRequester) -> Unit, onFocus: (FocusRequester) -> Unit, autoFocus: Boolean, modifier: Modifier, onSwitchServer: ((ServerLibraryConnection) -> Unit)? = null, focusPreview: Boolean = false,
    onOptions: (ServerLibraryEntry, ServerLibraryConnection, () -> Unit) -> Unit = { _, _, _ -> },
    posterPresentation: @Composable (ServerLibraryEntry, ServerLibraryConnection) -> ServerLibraryEntry = { item, _ -> item }) {
    val state by controller.state.collectAsState()
    var search by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf<String?>(null) }
    var restoreFilterFocus by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    val firstPoster = remember(state.connection?.key, state.section, state.query) { FocusRequester() }
    val searchFocus = remember { FocusRequester() }
    val searchButtonFocus = remember { FocusRequester() }
    val filterFocus = remember { FocusRequester() }
    val sortFocus = remember { FocusRequester() }
    val serverFocus = remember { FocusRequester() }
    val clearSearchFocus = remember { FocusRequester() }
    var exitSearchEdit by remember { mutableIntStateOf(0) }
    val window = LocalWindowInfo.current
    val grid = rememberLazyGridState()
    var lastFocused by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val requesters = remember(state.connection?.key, state.section, state.query) { mutableStateMapOf<String, FocusRequester>() }
    val scope = state.connection?.let { "$owner|${it.key}" }.orEmpty()
    val columns = if (tv) if (location.parent?.type == "season") 4 else 6 else if (location.parent?.type == "season") 2 else 3
    val entryPoster = lastFocused?.takeIf { id -> state.entries.any { it.id == id } }?.let { requesters[it] } ?: firstPoster
    val coroutine = rememberCoroutineScope()
    var previewEntry by remember { mutableStateOf<(() -> Unit)?>(null) }
    val registerPreviewEntry = remember { { request: (() -> Unit)? -> previewEntry = request } }
    fun enterResults() {
        if (state.entries.isEmpty()) { runCatching { searchButtonFocus.requestFocus() }; return }
        if (tv && focusPreview) { previewEntry?.invoke(); return }
        val index = state.entries.indexOfFirst { it.id == lastFocused }.coerceAtLeast(0)
        val id = state.entries[index].id
        coroutine.launch {
            try { grid.scrollToItem(index) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: IllegalArgumentException) { return@launch }
            repeat(8) {
                withFrameNanos { }
                val target = requesters[id]
                if (target != null && runCatching { target.requestFocus() }.isSuccess) return@launch
            }
        }
    }
    var inResults by remember { mutableStateOf(false) }
    fun posterFocused(item: ServerLibraryEntry, requester: FocusRequester) {
        lastFocused = item.id
        inResults = true
        onFocus(requester)
        if (tv && state.nextOffset != null && !state.isLoading && state.error == null &&
            state.entries.takeLast(columns * 2).any { it.id == item.id }) controller.loadMore()
    }
    BackHandler(enabled = tv && inResults && menu == null) {
        runCatching { first.requestFocus() }
    }
    fun options(item: ServerLibraryEntry) {
        lastFocused = item.id
        state.connection?.let { server -> onOptions(item, server) {
            coroutine.launch { withFrameNanos { }; runCatching { requesters[item.id]?.requestFocus() } }
        } }
    }
    LaunchedEffect(state.connection?.key, state.section, state.query) {
        if (!tv || !focusPreview) grid.scrollToItem(0)
    }
    LaunchedEffect(location.id, owner) { controller.open(location.provider, location.server, location.parent?.id, location.person?.id, owner) }
    LaunchedEffect(first) { onFirst(first) }
    LaunchedEffect(autoFocus, state.connection?.key) {
        if (tv && autoFocus && state.connection != null && lastFocused == null) {
            snapshotFlow { window.isWindowFocused }.first { it }; withFrameNanos { }; runCatching { first.requestFocus() }
        }
    }
    // Appending a page must not move remote focus back to a previously selected title.
    LaunchedEffect(location.id, state.entries.isNotEmpty()) {
        val id = lastFocused ?: return@LaunchedEffect
        if (tv && state.entries.any { it.id == id }) {
            withFrameNanos { }
            val target = kotlinx.coroutines.withTimeoutOrNull(2_000) { snapshotFlow { requesters[id] }.first { it != null } }
            runCatching { (target ?: first).requestFocus() }
        }
    }
    LaunchedEffect(search) { if (search && lastFocused == null) { withFrameNanos { }; runCatching { searchFocus.requestFocus() } } }
    Column(modifier.fillMaxSize().testTag("library.server.browser").background(MaterialTheme.colorScheme.background)) {
        Row(Modifier.fillMaxWidth().onFocusChanged { if (it.hasFocus) inResults = false }.focusGroup()
            .padding(horizontal = if (tv) 30.dp else 12.dp, vertical = 4.dp)
            .onKeyEvent { event ->
                if (tv && event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown &&
                    !search && state.query.text.isBlank() && state.entries.isNotEmpty()) {
                    enterResults(); true
                } else false
            },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (tv) 10.dp else 4.dp)) {
            if (showBack && !tv) BackButton(
                onClick = onBack,
                modifier = Modifier.focusRequester(first).focusProperties { if (state.entries.isNotEmpty()) down = entryPoster },
                onFocused = { onFocus(first) },
            )
            Box(Modifier.weight(1f)) {
                val title = location.parent?.title ?: if (location.person != null) parityLabel("On this server")
                    else state.sections.firstOrNull { it.key == state.section }?.title ?: state.connection?.title ?: parityLabel("Media servers")
                ServerLibraryAction(title, { if (state.sections.size > 1) menu = "section" }, tv,
                    modifier = (if (!showBack || tv) Modifier.focusRequester(first) else Modifier)
                        .focusProperties {
                            if (rail != null) left = FocusRequester.Cancel
                            if (tv && (search || state.query.text.isNotBlank())) down = searchFocus
                            else if (state.entries.isNotEmpty()) down = entryPoster
                        }.onFocusChanged { if (it.isFocused) onFocus(first) },
                    tag = "library.server.section", maxWidth = true, quiet = tv, heading = tv,
                    trailingIcon = if (tv && state.sections.size > 1) Icons.Rounded.KeyboardArrowDown else null)
                DropdownMenu(menu == "section", { menu = null }) { state.sections.forEach { section ->
                    DropdownMenuItem(text = { Text(section.title) }, leadingIcon = { if (state.section == section.key) Icon(Icons.Rounded.Check, null) },
                        onClick = { controller.selectSection(section.key); menu = null })
                } }
            }
            if (tv) ServerLibraryServerBar(state.connection, state.connections, onSwitchServer ?: controller::selectConnection,
                modifier = Modifier.widthIn(max = 260.dp), down = if (search || state.query.text.isNotBlank()) searchFocus else if (state.entries.isNotEmpty()) entryPoster else first,
                onFocused = onFocus, rail = rail, previous = first, requester = serverFocus)
            if (!tv && location.parent == null && location.person == null && state.connections.size > 1) Box {
                ServerLibraryAction("", { menu = "server" }, false, Icons.Rounded.Storage, tag = "library.server.connection")
                DropdownMenu(menu == "server", { menu = null }) { state.connections.forEach { server ->
                    DropdownMenuItem(text = { Text(serverLibraryConnectionLabel(server, state.connections)) },
                        leadingIcon = { if (server.key == state.connection?.key) Icon(Icons.Rounded.Check, null) },
                        onClick = { (onSwitchServer ?: controller::selectConnection)(server); menu = null })
                } }
            }
            ServerLibraryAction(if (tv) parityLabel("Search") else "", {
                lastFocused = null
                if (!tv) search = !search
                else if (search || state.query.text.isNotBlank()) runCatching { searchFocus.requestFocus() }
                else search = true
            }, tv, Icons.Rounded.Search,
                modifier = Modifier.focusRequester(searchButtonFocus).focusProperties {
                    if (tv) { left = if (state.connections.size > 1) serverFocus else first; right = sortFocus }
                    if (search || state.query.text.isNotBlank()) down = searchFocus
                    else if (state.entries.isNotEmpty()) down = entryPoster
                }, tag = "library.server.search.open", quiet = tv)
            Box {
                ServerLibraryAction(if (tv) parityLabel("Sort") else "", { menu = "sort" }, tv, Icons.Rounded.Sort,
                    modifier = Modifier.focusRequester(sortFocus).focusProperties {
                        if (tv) { left = searchButtonFocus; right = filterFocus }
                        if (search || state.query.text.isNotBlank()) down = searchFocus
                        else if (state.entries.isNotEmpty()) down = entryPoster
                    }, tag = "library.server.sort", quiet = tv)
                DropdownMenu(menu == "sort", { menu = null }) {
                    listOf("title" to "Title A–Z", "title_desc" to "Title Z–A", "added" to "Recently added", "year" to "Newest year", "rating" to "Highest rating").forEach { (key, label) ->
                        DropdownMenuItem(text = { Text(parityLabel(label)) }, leadingIcon = { if (state.query.sort == key) Icon(Icons.Rounded.Check, null) },
                            onClick = { controller.setSort(key); menu = null })
                    }
                }
            }
            val activeFilters = state.query.filters.activeCount + (if (state.query.watched != "all") 1 else 0) + (if (state.query.type != "all") 1 else 0)
            ServerLibraryAction(if (tv) parityLabel("Filter") + (if (activeFilters > 0) " ($activeFilters)" else "") else "", {
                restoreFilterFocus = true; controller.loadFilterOptions(); menu = "filter"
            }, tv, Icons.Rounded.FilterList, modifier = Modifier.focusRequester(filterFocus)
                .focusProperties {
                    if (tv) left = sortFocus
                    if (search || state.query.text.isNotBlank()) down = searchFocus
                    else if (state.entries.isNotEmpty()) down = entryPoster
                }
                .onFocusChanged { if (it.isFocused) onFocus(filterFocus) }, tag = "library.server.filter", quiet = tv)

        }
        if (search || state.query.text.isNotBlank()) if (tv) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 8.dp)
                .onKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown && state.entries.isNotEmpty()) {
                        enterResults(); true
                    } else false
                },
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                val resultsFocus = if (state.entries.isNotEmpty()) entryPoster else searchButtonFocus
                com.torve.android.ui.components.TorveSearchField(
                    state.query.text, controller::setSearch, parityLabel("Search this library"),
                    modifier = Modifier.weight(1f).focusRequester(searchFocus).focusProperties {
                        right = clearSearchFocus; up = first; down = resultsFocus
                        if (rail != null) left = rail
                    }.onFocusChanged { if (it.hasFocus) { lastFocused = null; onFocus(searchFocus) } }.testTag("library.server.search"),
                    showFocusRing = true, editOnClick = true, showClearButton = false,
                    forceExitEditSignal = exitSearchEdit,
                    onSubmit = { exitSearchEdit++; enterResults() },
                    onMoveDownFromEdit = { enterResults() },
                    onMoveRightFromEdit = { runCatching { clearSearchFocus.requestFocus() } },
                )
                ServerLibraryAction("", {
                    exitSearchEdit++; controller.setSearch(""); search = false; lastFocused = null
                    runCatching { searchButtonFocus.requestFocus() }
                }, true, Icons.Rounded.Close, description = parityLabel("Clear search"),
                    modifier = Modifier.focusRequester(clearSearchFocus).focusProperties {
                        left = searchFocus; up = searchButtonFocus; down = resultsFocus
                    }, tag = "library.server.search.clear", quiet = true)
            }
        } else OutlinedTextField(state.query.text, controller::setSearch,
            placeholder = { Text(parityLabel("Search this library")) }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp).focusRequester(searchFocus).testTag("library.server.search"),
            trailingIcon = { IconButton(onClick = { controller.setSearch(""); search = false }) { Icon(Icons.Rounded.Close, parityLabel("Clear search")) } })
        if (location.person != null) Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            ServerArtwork(location.person.photo, scope, Modifier.size(if (tv) 80.dp else 64.dp).clip(CircleShape))
            Text(location.person.name, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.testTag("library.server.personHeader"))
        }
        val imdbFiltering = state.query.filters.minImdbScore != null
        if (imdbFiltering) Text(if (state.isLoading) stringResource(R.string.server_library_imdb_checking)
            else stringResource(R.string.server_library_imdb_progress, state.entries.size, state.imdbChecked),
            Modifier.padding(horizontal = 20.dp, vertical = 4.dp).testTag("library.server.filters.progress"),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (tv) HorizontalDivider(Modifier.padding(horizontal = 30.dp), color = Color.White.copy(alpha = .12f))
        if (tv && !focusPreview && !search && state.query.text.isEmpty() && location.parent == null && location.person == null) {
            val current = state.entries.firstOrNull { it.id == lastFocused } ?: state.entries.firstOrNull()
            if (current != null) {
                val entry = state.connection?.let { posterPresentation(current, it) } ?: current
                ServerLibraryBanner(entry, scope)
            }
        }
        if (!tv && !imdbFiltering) state.totalCount?.let { Text(parityLabel(if (it == 1) "1 title" else "$it titles"), Modifier.padding(horizontal = 20.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        key(state.connection?.key, state.section, state.query) {
        if (tv && focusPreview) ServerLibraryFocusPreviewGrid(state.entries, scope, columns, lastFocused,
            firstPoster, if (search || state.query.text.isNotBlank()) searchFocus else first, rail, requesters,
            Modifier.weight(1f).testTag("library.server.grid"), onFocused = ::posterFocused,
            onOpen = { item -> state.connection?.let { onOpen(item, it) } }, onOptions = ::options, registerEntry = registerPreviewEntry, presentation = { item -> state.connection?.let { posterPresentation(item, it) } ?: item }, footer = {
                if (state.isLoading) Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                if (state.error != null) Column { Text(parityLabel(state.error.orEmpty())); ServerLibraryAction(parityLabel("Try again"), controller::reload, true) }
                if (!state.isLoading && state.entries.isEmpty() && state.error == null) Text(if (imdbFiltering && state.nextOffset != null) stringResource(R.string.server_library_imdb_continue) else parityLabel("No matching titles. Try another search or filter."))
                if (state.nextOffset != null && state.entries.isEmpty() && state.error == null && !state.isLoading) ServerLibraryAction(parityLabel("Load more"), controller::loadMore, true, enabled = !state.isLoading, tag = "library.server.more")
                if (state.connection == null && !state.isLoading) ServerLibraryAction(parityLabel("Connection settings"), onSetup, true)
            })
        else LazyVerticalGrid(GridCells.Fixed(columns), state = grid, modifier = Modifier.weight(1f).testTag("library.server.grid"),
            contentPadding = PaddingValues(horizontal = if (tv) 30.dp else 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(if (tv) 14.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            itemsIndexed(state.entries, key = { _, item -> item.id }) { index, item ->
                val requester = remember(item.id) { requesters.getOrPut(item.id) { if (index == 0) firstPoster else FocusRequester() } }
                val display = state.connection?.let { posterPresentation(item, it) } ?: item
                ServerPosterTile(display, scope, tv, onOptions = if (tv) ({ options(display) }) else null, modifier = Modifier.focusRequester(requester)
                    .focusProperties {
                        if (index % columns == 0 && tv) left = FocusRequester.Cancel
                        if (tv && index < columns && (search || state.query.text.isNotBlank())) up = searchFocus
                    }
                    .onFocusChanged { if (it.isFocused) posterFocused(item, requester) }) {
                    state.connection?.let { onOpen(display, it) }
                }
            }
            if (state.isLoading) item(span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
            val needsSetup = !tv && showBack && !state.isLoading && state.connection == null && state.entries.isEmpty()
            if (needsSetup) item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    state.error?.let { Text(parityLabel(it), color = MaterialTheme.colorScheme.onSurface) }
                    Button(onClick = onSetup) { Text(parityLabel("Connection settings")) }
                    if (state.error != null) {
                        TextButton(onClick = { controller.reload() }) { Text(parityLabel("Try again")) }
                    }
                }
            } else if (state.error != null) item(span = { GridItemSpan(maxLineSpan) }) {
                Column { Text(parityLabel(state.error.orEmpty())); ServerLibraryAction(parityLabel("Try again"), controller::reload, tv) }
            }
            if (!needsSetup && !state.isLoading && state.entries.isEmpty() && state.error == null) item(span = { GridItemSpan(maxLineSpan) }) { Text(if (imdbFiltering && state.nextOffset != null) stringResource(R.string.server_library_imdb_continue) else parityLabel("No matching titles. Try another search or filter.")) }
            if (state.nextOffset != null && (!tv || (state.entries.isEmpty() && state.error == null && !state.isLoading))) item(span = { GridItemSpan(maxLineSpan) }) { ServerLibraryAction(parityLabel("Load more"), controller::loadMore, tv, enabled = !state.isLoading, tag = "library.server.more") }
            if (!needsSetup && state.connection == null && !state.isLoading) item(span = { GridItemSpan(maxLineSpan) }) { ServerLibraryAction(parityLabel("Connection settings"), onSetup, tv) }
        }
        }
        if (tv) Row(Modifier.fillMaxWidth().padding(horizontal = 30.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("OK", style = MaterialTheme.typography.labelMedium)
            Text(parityLabel("Details"), style = MaterialTheme.typography.labelMedium)
            Text(parityLabel("Menu") + "  " + parityLabel("Options"), style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.weight(1f))
            if (!imdbFiltering) state.totalCount?.let { total ->
                Text(parityLabel(if (total == 1) "1 title" else "$total titles"), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
    if (menu == "filter") ServerLibraryFiltersDialog(state, tv, location.parent == null,
        onApply = { filters, watched, type ->
            lastFocused = null
            controller.setFilters(filters, watched, type); menu = null
        }, onRetryOptions = controller::loadFilterOptions, onDismiss = { menu = null })
    LaunchedEffect(menu) {
        if (menu == null && tv && restoreFilterFocus) {
            snapshotFlow { window.isWindowFocused }.first { it }; withFrameNanos { }
            // A filter apply may dispose every focused poster. Keep the toolbar anchor alive.
            runCatching { filterFocus.requestFocus() }; restoreFilterFocus = false
        }
    }
}

@Composable
internal fun ServerLibraryAction(label: String, onClick: () -> Unit, tv: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    modifier: Modifier = Modifier, enabled: Boolean = true, tag: String? = null, maxWidth: Boolean = false, description: String? = null, quiet: Boolean = false, heading: Boolean = false,
    trailingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    val content = modifier.onFocusChanged { focused = it.isFocused }.then(if (tag != null) Modifier.testTag(tag) else Modifier)
        .then(if (tv && (!quiet || focused)) Modifier.serverLibraryGlass(focused, enabled) else Modifier.clip(shape)
            .background(if (focused) MaterialTheme.colorScheme.primary.copy(alpha = .18f) else Color.Transparent)
            .border(if (focused) 2.dp else 0.dp, if (focused) MaterialTheme.colorScheme.primary else Color.Transparent, shape))
        .clickable(enabled = enabled, onClick = onClick).heightIn(min = if (tv) 44.dp else 40.dp).padding(horizontal = if (label.isBlank()) 10.dp else 12.dp, vertical = 8.dp)
    Row(content.then(if (maxWidth) Modifier.fillMaxWidth() else Modifier),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (icon != null) Icon(icon, if (label.isBlank()) description ?: when { tag?.endsWith("connection") == true -> parityLabel("Choose server"); tag?.contains("search") == true -> parityLabel("Search"); tag?.endsWith("sort") == true -> parityLabel("Sort"); else -> parityLabel("Filter") } else null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(21.dp))
        if (label.isNotBlank()) Text(label, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = .4f),
            style = if (heading) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (trailingIcon != null) Icon(trailingIcon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
internal fun ServerPosterTile(item: ServerLibraryEntry, scope: String, tv: Boolean, modifier: Modifier = Modifier, onOptions: (() -> Unit)? = null, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val activation = rememberServerLibraryPosterActivation(onClick, onOptions)
    val visible = remember { BringIntoViewRequester() }
    LaunchedEffect(focused) { if (tv && focused) visible.bringIntoView() }
    Column(modifier.bringIntoViewRequester(visible), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(if (item.type == "episode") 16f / 9f else 2f / 3f)
            .onFocusChanged { focused = it.isFocused }.clip(RoundedCornerRadius)
            .border(if (focused) 3.dp else 0.dp, if (focused) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerRadius)
            .then(activation.keys)
            .combinedClickable(onClick = activation.click, onLongClick = activation.longClick).testTag("library.server.title.${item.id}")) {
            ServerArtwork(item.poster ?: item.backdrop, scope, Modifier.fillMaxSize())
            item.quality?.let { Text(it, Modifier.padding(6.dp).clip(RoundedCornerShape(4.dp)).background(Color.Black.copy(alpha = .8f)).padding(horizontal = 5.dp, vertical = 3.dp), color = Color.White, style = MaterialTheme.typography.labelSmall) }
            ServerLibraryPosterBadges(item)
            if (item.watched) Icon(Icons.Rounded.CheckCircle, parityLabel("Watched"), Modifier.align(Alignment.TopEnd).padding(6.dp).size(20.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Text(item.title, Modifier.padding(horizontal = 4.dp), style = if (tv) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
            maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
        Text(item.year?.toString() ?: " ", Modifier.padding(horizontal = 4.dp).padding(bottom = 4.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
private val RoundedCornerRadius = RoundedCornerShape(10.dp)
