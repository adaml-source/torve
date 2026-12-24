package com.torve.android.ui.community

import com.torve.android.ui.community.parityLabel as localizedUiText

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.torve.android.R
import com.torve.presentation.mdblist.MdbListFailure
import androidx.compose.ui.unit.dp
import com.torve.presentation.mdblist.MdbListViewModel
import com.torve.presentation.settings.SettingsViewModel
import org.koin.compose.koinInject

/** Independent actions make Add, Home visibility, and Remove unambiguous with a remote. */
@Composable
fun MdbListManager(onBack: () -> Unit, model: MdbListViewModel = koinInject(), settings: SettingsViewModel = koinInject()) {
    val state by model.state.collectAsState()
    val prefs by settings.state.collectAsState()
    var key by remember(prefs.personalDataUserId) { mutableStateOf("") }
    var section by remember(prefs.personalDataUserId) { mutableStateOf("own") }
    val pane = LocalEmbeddedSettingsControls.current
    val sections = listOf("own" to "My lists", "popular" to "Popular", "search" to "Search")
    val sectionName = sections.first { it.first == section }.second
    val sectionFailure = when (section) {
        "own" -> state.ownFailure
        "popular" -> state.popularFailure
        else -> state.searchFailure
    }
    val loading = if (section == "search") state.isSearching else state.isLoadingTop
    val backEntry = if (pane == null) communityEntryFocus() else Modifier
    LaunchedEffect(prefs.personalDataUserId) { model.reload() }
    BackHandler(enabled = pane == null, onBack = onBack)
    val content: @Composable () -> Unit = {
    LazyColumn(Modifier.fillMaxSize().then(if (pane == null) Modifier.statusBarsPadding() else Modifier),
        contentPadding = if (pane == null) PaddingValues(24.dp) else PaddingValues(bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(if (pane == null) 12.dp else 4.dp)) {
        item {
            if (pane == null) {
                CommunityAction(localizedUiText("Back"), onBack, backEntry)
                Text(localizedUiText("MDBList"), style = MaterialTheme.typography.headlineSmall)
            }
            Text(when {
                state.apiKey.isBlank() -> localizedUiText("Connect your account to search and save lists.")
                state.isLoadingTop && !state.ownVerified -> stringResource(R.string.mdb_checking)
                state.ownVerified && sectionFailure == null && state.actionFailure == null ->
                    localizedUiText("Connected · Saved lists appear as Home rows.")
                else -> stringResource(R.string.mdb_key_saved)
            })
        }
        item {
            SettingsPaneField(key, { key = it }, if (state.apiKey.isBlank()) "API key" else "Replace API key",
                secure = true, modifier = Modifier.fillMaxWidth())
        }
        item {
            SettingsPaneAction("Save connection", enabled = key.isNotBlank() && !state.isSaving) { model.saveApiKey(key); key = "" }
        }
        state.actionFailure?.let { failure -> item {
            Text(stringResource(failure.messageResource()), color = MaterialTheme.colorScheme.error)
            if (failure == MdbListFailure.LOAD_SETTINGS) SettingsPaneAction("Retry") { model.reload() }
        } }
        if (state.apiKey.isNotBlank()) {
            item { Text(localizedUiText("Saved lists"), style = MaterialTheme.typography.titleMedium) }
            items(state.savedLists, key = { "saved:${it.listId}" }) { list ->
                if (pane != null) {
                    pane.Choice(list.name, localizedUiText(if (list.enabled) "Shown on Home" else "Hidden from Home"), "",
                        listOf("visibility" to (if (list.enabled) "Hide from Home" else "Show on Home"), "remove" to "Remove"),
                        enabled = !state.isSaving) { action ->
                        if (action == "visibility") model.toggleList(list.listId, !list.enabled) else model.removeList(list.listId)
                    }
                } else Column {
                    Text(list.name, style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CommunityAction(localizedUiText(if (list.enabled) "Hide from Home" else "Show on Home"), { model.toggleList(list.listId, !list.enabled) }, enabled = !state.isSaving)
                        CommunityAction(localizedUiText("Remove"), { model.removeList(list.listId) }, enabled = !state.isSaving)
                    }
                }
            }
            item {
                if (pane != null) {
                    pane.Choice("Browse lists", sectionName, section, sections) { section = it }
                } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CommunityAction(localizedUiText("My lists"), { section = "own" })
                    CommunityAction(localizedUiText("Popular"), { section = "popular" })
                    CommunityAction(localizedUiText("Search"), { section = "search" })
                }
            }
            if (section == "search") item {
                SettingsPaneField(state.searchQuery, model::setSearchQuery, "Search lists", modifier = Modifier.fillMaxWidth())
                SettingsPaneAction("Search lists", enabled = !state.isSearching && state.searchQuery.isNotBlank(), onClick = model::search)
            }
            if (loading || state.isSaving) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            sectionFailure?.let { failure -> item {
                Text(localizedUiText(sectionName) + " · " + stringResource(failure.messageResource()),
                    color = MaterialTheme.colorScheme.error)
                if (failure != MdbListFailure.KEY_REJECTED) SettingsPaneAction("Retry", enabled = !loading) {
                    if (section == "search") model.search() else model.retryLists(popular = section == "popular")
                }
            } }
            val lists = when (section) { "own" -> state.ownLists; "popular" -> state.topLists; else -> state.searchResults }
            items(lists, key = { "result:${it.id}" }) { list ->
                val saved = state.savedLists.any { it.listId == list.id }
                if (pane != null) SettingsPaneAction(list.name, if (saved) "Saved" else "Add list",
                    enabled = !saved && !state.isSaving) { model.addList(list.id, list.name) }
                else CommunityAction(localizedUiText(if (saved) "${list.name} · Saved" else "Add ${list.name}"), { model.addList(list.id, list.name) },
                    Modifier.fillMaxWidth(), enabled = !saved && !state.isSaving)
            }
            if (!loading && lists.isEmpty() && sectionFailure == null && (section != "search" || state.searchQuery.isNotBlank()))
                item { Text(localizedUiText("No lists found."), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
    }
    if (pane == null) PersonalBackground(content) else content()
}

private fun MdbListFailure.messageResource(): Int = when (this) {
    MdbListFailure.KEY_REJECTED -> R.string.mdb_key_rejected
    MdbListFailure.FORBIDDEN -> R.string.mdb_forbidden
    MdbListFailure.RATE_LIMIT -> R.string.mdb_rate_limit
    MdbListFailure.TIMEOUT -> R.string.mdb_timeout
    MdbListFailure.NETWORK -> R.string.mdb_network
    MdbListFailure.SERVER -> R.string.mdb_server
    MdbListFailure.BAD_RESPONSE -> R.string.mdb_bad_response
    MdbListFailure.NOT_FOUND -> R.string.mdb_not_found
    MdbListFailure.REQUEST -> R.string.mdb_request
    MdbListFailure.LOAD_SETTINGS -> R.string.mdb_load_settings
    MdbListFailure.SAVE_SETTINGS -> R.string.mdb_save_settings
    MdbListFailure.UPDATE_LIST -> R.string.mdb_update_list
}
