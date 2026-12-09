package com.torve.android.tv.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.torve.android.R
import com.torve.android.ui.community.SettingsPaneAction
import com.torve.android.ui.community.SettingsPaneDialog
import com.torve.android.ui.community.SettingsPaneField
import com.torve.data.auth.AuthClient
import com.torve.domain.model.SavedEpgSource
import com.torve.presentation.channels.ChannelsViewModel
import kotlinx.coroutines.flow.first
import org.koin.compose.koinInject

@Composable
internal fun TvEpgSourcesSettings(
    model: ChannelsViewModel,
    signIn: () -> Unit,
    auth: AuthClient = koinInject(),
) {
    val user by auth.authUserFlow.collectAsState()
    val state by model.state.collectAsState()
    val add = remember { FocusRequester() }
    val window = LocalWindowInfo.current
    var syncFailed by remember(user?.id) { mutableStateOf(false) }
    var editorOpen by remember(user?.id) { mutableStateOf(false) }
    var editing by remember(user?.id) { mutableStateOf<SavedEpgSource?>(null) }
    var removing by remember(user?.id) { mutableStateOf<SavedEpgSource?>(null) }
    var origin by remember(user?.id) { mutableStateOf<FocusRequester?>(null) }

    fun sync() {
        syncFailed = false
        model.syncSavedPlaylists { syncFailed = true }
    }
    LaunchedEffect(auth) { if (user == null) auth.getAuthenticatedUser() }
    LaunchedEffect(model, user?.id) {
        model.loadSavedEpgSources()
        if (user != null) sync()
    }
    LaunchedEffect(editorOpen, removing) {
        if (!editorOpen && removing == null) origin?.let { requester ->
            snapshotFlow { window.isWindowFocused }.first { it }
            withFrameNanos { }
            runCatching { requester.requestFocus() }.onFailure { runCatching { add.requestFocus() } }
            origin = null
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (user == null) {
            TvSettingsActionRow(
                title = stringResource(R.string.tv_iptv_sign_in_action),
                detail = stringResource(R.string.tv_iptv_sign_in_subtitle),
                onClick = signIn,
            )
        } else {
            val sources = state.savedPlaylistGuides.sources
            for (source in sources) key(source.id) {
                val requester = remember { FocusRequester() }
                TvSettingsActionRow(
                    title = source.name,
                    modifier = Modifier.focusRequester(requester),
                    enabled = !state.isSavingPlaylistGuides,
                    navigates = true,
                ) {
                    origin = requester
                    editing = source
                    editorOpen = true
                }
            }
            if (sources.isEmpty() && !state.isSyncingSavedPlaylists && !syncFailed) {
                Text(
                    stringResource(R.string.tv_settings_no_epg_sources),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TvSettingsActionRow(
                title = stringResource(R.string.tv_settings_add_epg_source),
                modifier = Modifier.focusRequester(add),
                enabled = !state.isSavingPlaylistGuides,
                navigates = true,
            ) {
                origin = add
                editing = null
                editorOpen = true
            }
            TvSettingsActionRow(
                title = stringResource(
                    if (state.isSyncingSavedPlaylists) R.string.tv_settings_sync_channel_sources_running
                    else R.string.tv_settings_sync_channel_sources,
                ),
                enabled = !state.isSyncingSavedPlaylists && !state.isSavingPlaylistGuides,
                onClick = ::sync,
            )
            val error = state.playlistGuideError ?: if (syncFailed) {
                stringResource(R.string.tv_settings_sync_channel_sources_failed)
            } else null
            error?.let {
                Text(it, modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
            }
        }
    }

    if (editorOpen) {
        val source = editing
        var name by remember(source?.id) { mutableStateOf(source?.name.orEmpty()) }
        var url by remember(source?.id) { mutableStateOf(source?.url.orEmpty()) }
        val nameFocus = remember { FocusRequester() }
        SettingsPaneDialog(
            title = source?.name ?: stringResource(R.string.tv_settings_add_epg_source),
            onDismiss = { editorOpen = false },
            dismissLabel = stringResource(R.string.common_cancel),
            confirmLabel = stringResource(R.string.common_save),
            confirmEnabled = name.isNotBlank() &&
                (url.trim().startsWith("http://", true) || url.trim().startsWith("https://", true)),
            onConfirm = {
                editorOpen = false
                model.saveEpgSource(source?.id, name, url)
            },
            initialFocus = nameFocus,
        ) {
            SettingsPaneField(
                name, { name = it }, stringResource(R.string.channels_epg_source_name),
                modifier = Modifier.focusRequester(nameFocus),
            )
            SettingsPaneField(url, { url = it }, stringResource(R.string.channels_epg_source_url))
            if (source != null) {
                SettingsPaneAction(title = stringResource(R.string.common_remove)) {
                    editorOpen = false
                    removing = source
                }
            }
        }
    }
    removing?.let { source ->
        SettingsPaneDialog(
            title = stringResource(R.string.channels_remove_epg_source, source.name),
            onDismiss = { removing = null; editorOpen = true },
            dismissLabel = stringResource(R.string.common_cancel),
            confirmLabel = stringResource(R.string.common_remove),
            onConfirm = {
                origin = add
                removing = null
                model.removeEpgSource(source.id)
            },
        ) {
            Text(stringResource(R.string.channels_remove_epg_from_playlists))
        }
    }
}

