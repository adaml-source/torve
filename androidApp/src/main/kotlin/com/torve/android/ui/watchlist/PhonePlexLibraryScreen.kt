package com.torve.android.ui.watchlist

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.torve.android.ui.community.parityLabel
import com.torve.android.ui.detail.PhonePlexConnection
import com.torve.android.ui.detail.rememberPhonePlexConnection
import com.torve.android.ui.product.ProductPage
import com.torve.data.integrations.PlexLibraryEntry
import com.torve.data.integrations.PlexLibrarySection
import com.torve.data.profile.FamilyControls
import com.torve.presentation.settings.SettingsViewModel
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@Composable
internal fun PhonePlexLibraryScreen(
    parentId: String?,
    parentTitle: String?,
    parentServer: String?,
    onBack: () -> Unit,
    onSetup: () -> Unit,
    onOpen: (PlexLibraryEntry, String) -> Unit,
    onPlay: (String, String) -> Unit,
    settings: SettingsViewModel = koinInject(),
    family: FamilyControls = koinInject(),
) {
    val state by settings.state.collectAsState()
    val profile by family.state.collectAsState()
    val connection = rememberPhonePlexConnection(settings)
    var selectedServer by remember(state.personalDataUserId, parentServer) { mutableStateOf(parentServer) }
    val serverUrl = selectedServer?.takeIf { url -> state.plexServers.any { it.url == url } }
        ?: state.plexServers.firstOrNull()?.url?.takeIf { parentServer == null }
    ProductPage(parentTitle ?: parityLabel("Plex"), onBack = onBack) {
        when {
            !profile.loaded || !state.playbackSettingsLoaded -> CircularProgressIndicator(Modifier.padding(20.dp))
            profile.needsUnlock || profile.isKids -> Text(
                parityLabel("Plex is unavailable for this profile"), Modifier.padding(20.dp),
            )
            connection == null -> Column(Modifier.padding(20.dp)) {
                Text(parityLabel("Connect a Plex server to browse its movies and shows."))
                TextButton(onClick = onSetup) { Text(parityLabel("Connect Plex")) }
            }
            serverUrl == null -> Text(parityLabel("This Plex server has been removed."), Modifier.padding(20.dp))
            else -> key(connection, parentId, serverUrl) {
                if (parentId == null && state.plexServers.size > 1) {
                    LazyRow(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(state.plexServers, key = { it.url }) { server ->
                            FilterChip(serverUrl == server.url, { selectedServer = server.url }, label = { Text(server.name) })
                        }
                    }
                }
                PlexLibraryList(connection, serverUrl, parentId, { onOpen(it, serverUrl) }, onPlay, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun PlexLibraryList(
    connection: PhonePlexConnection,
    serverUrl: String,
    parentId: String?,
    onOpen: (PlexLibraryEntry) -> Unit,
    onPlay: (String, String) -> Unit,
    modifier: Modifier,
) {
    var sections by remember { mutableStateOf<List<PlexLibrarySection>>(emptyList()) }
    var selection by remember { mutableStateOf(parentId) }
    var sectionsLoading by remember { mutableStateOf(parentId == null) }
    var sectionsError by remember { mutableStateOf(false) }
    var reloadSections by remember { mutableIntStateOf(0) }

    LaunchedEffect(reloadSections) {
        if (parentId != null) return@LaunchedEffect
        sectionsLoading = true
        val loaded = connection.query { librarySections(serverUrl) }?.getOrNull()
        sections = loaded.orEmpty()
        selection = loaded?.firstOrNull { it.key == selection }?.key ?: loaded?.firstOrNull()?.key
        sectionsError = loaded == null
        sectionsLoading = false
    }

    key(selection) {
        val scope = rememberCoroutineScope()
        var entries by remember { mutableStateOf<List<PlexLibraryEntry>>(emptyList()) }
        var nextOffset by remember { mutableStateOf<Int?>(null) }
        var requestedOffset by remember { mutableIntStateOf(0) }
        var reloadPage by remember { mutableIntStateOf(0) }
        var pageLoading by remember { mutableStateOf(selection != null) }
        var pageError by remember { mutableStateOf(false) }
        var playingEntry by remember { mutableStateOf<String?>(null) }
        var playbackError by remember { mutableStateOf(false) }
        val scroll = rememberLazyListState()

        LaunchedEffect(requestedOffset, reloadPage) {
            val section = selection ?: return@LaunchedEffect
            pageLoading = true
            pageError = false
            val page = connection.query {
                if (parentId == null) libraryPage(section, requestedOffset, serverUrl) else libraryChildren(section, requestedOffset, serverUrl)
            }?.getOrNull()
            if (page == null) pageError = true
            else {
                val known = entries.mapTo(mutableSetOf()) { it.id }
                val added = page.entries.filter { known.add(it.id) }
                entries = entries + added
                nextOffset = page.nextOffset?.takeIf { it > requestedOffset && added.isNotEmpty() }
            }
            pageLoading = false
        }

        LazyColumn(
            modifier.fillMaxWidth().navigationBarsPadding().testTag("library.plex"),
            state = scroll,
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (parentId == null) {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(sections, key = { it.key }) { section ->
                            FilterChip(
                                selected = selection == section.key, enabled = playingEntry == null,
                                onClick = { selection = section.key }, label = { Text(section.title) },
                            )
                        }
                    }
                }
            }
            items(entries, key = { "entry:${it.id}" }) { entry ->
                val folder = entry.type == "show" || entry.type == "season"
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = playingEntry == null) {
                        if (folder) onOpen(entry)
                        else {
                            playingEntry = entry.id
                            playbackError = false
                            scope.launch {
                                try {
                                    val route = connection.playLibraryItem(entry.id, serverUrl)
                                    if (route != null && connection.stage(route)) onPlay(route.url, entry.title)
                                    else playbackError = true
                                } finally {
                                    playingEntry = null
                                }
                            }
                        }
                    }.padding(vertical = 12.dp).testTag("library.plex.entry.${entry.id}"),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(entry.title, style = MaterialTheme.typography.titleMedium)
                        entry.year?.let { Text(it.toString(), style = MaterialTheme.typography.bodySmall) }
                    }
                    if (playingEntry == entry.id) CircularProgressIndicator(Modifier.size(20.dp))
                    else Icon(if (folder) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.Default.PlayArrow, null)
                }
            }
            if (sectionsLoading || pageLoading) item { CircularProgressIndicator(Modifier.padding(12.dp)) }
            if (sectionsError || pageError) item {
                Text(parityLabel("Couldn’t load Plex titles. Check your connection and try again."))
                TextButton(onClick = { if (sectionsError) reloadSections++ else reloadPage++ }) {
                    Text(parityLabel("Retry"))
                }
            } else if (!sectionsLoading && !pageLoading && entries.isEmpty()) {
                item { Text(parityLabel("No titles in this Plex library")) }
            }
            if (playbackError) item { Text(parityLabel("Couldn’t play from Plex. Check the connection and try again.")) }
            if (!pageError && nextOffset != null) item {
                TextButton(enabled = !pageLoading, onClick = { nextOffset?.let { requestedOffset = it } }) {
                    Text(parityLabel("Load more"))
                }
            }
        }
    }
}
