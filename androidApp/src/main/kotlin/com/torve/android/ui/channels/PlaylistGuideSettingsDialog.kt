package com.torve.android.ui.channels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.torve.android.R
import com.torve.domain.model.ChannelPlaylist
import com.torve.domain.model.PlaylistGuideSelection
import com.torve.domain.model.SavedEpgSource
import com.torve.presentation.channels.ChannelsViewModel

@Composable
internal fun PlaylistGuideSettingsDialog(
    model: ChannelsViewModel,
    playlist: ChannelPlaylist? = null,
    onDismiss: () -> Unit,
) {
    val state by model.state.collectAsState()
    val sources = state.savedPlaylistGuides.sources
    val saved = state.savedPlaylistGuides.playlists[playlist?.id] ?: PlaylistGuideSelection()
    var selection by remember(playlist?.id, saved) { mutableStateOf(saved) }
    var editing by remember { mutableStateOf<SavedEpgSource?>(null) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf<SavedEpgSource?>(null) }
    val saving = state.isSavingPlaylistGuides
    LaunchedEffect(model) { model.loadSavedEpgSources() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(playlist?.name ?: stringResource(R.string.channels_saved_epg_sources)) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 330.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (playlist != null) {
                    GuideToggle(stringResource(R.string.channels_use_default_epg), selection.useDefault, !saving) {
                        selection = selection.copy(useDefault = it)
                    }
                    for (source in sources) {
                        GuideToggle(source.name, source.id in selection.sourceIds, !saving) { enabled ->
                            selection = selection.copy(
                                sourceIds = if (enabled) selection.sourceIds + source.id else selection.sourceIds - source.id,
                            )
                        }
                    }
                } else {
                    for (source in sources) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text(source.name, modifier = Modifier.weight(1f))
                            TextButton(
                                onClick = { editing = source; name = source.name; url = source.url },
                                enabled = !saving,
                            ) { Text(stringResource(R.string.channels_edit_epg_source)) }
                            TextButton(onClick = { removing = source }, enabled = !saving) {
                                Text(stringResource(R.string.common_remove))
                            }
                        }
                    }
                    OutlinedTextField(
                        name, { name = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text(stringResource(R.string.channels_epg_source_name)) }, enabled = !saving,
                    )
                    OutlinedTextField(
                        url, { url = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text(stringResource(R.string.channels_epg_source_url)) }, enabled = !saving,
                    )
                    if (editing != null) {
                        TextButton(onClick = { editing = null; name = ""; url = "" }) {
                            Text(stringResource(R.string.common_cancel))
                        }
                    }
                }
                if (playlist != null && sources.isEmpty()) Text(stringResource(R.string.channels_no_saved_epg_sources))
                state.playlistGuideError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(
                enabled = !saving && (if (playlist != null) selection != saved else name.isNotBlank() &&
                    (url.startsWith("http://", true) || url.startsWith("https://", true))),
                onClick = {
                    if (playlist != null) model.savePlaylistGuide(playlist.id, selection.useDefault, selection.sourceIds)
                    else model.saveEpgSource(editing?.id, name, url)
                },
            ) { Text(stringResource(R.string.common_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) } },
    )
    removing?.let { source ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.channels_remove_epg_source, source.name)) },
            text = { Text(stringResource(R.string.channels_remove_epg_from_playlists)) },
            confirmButton = {
                TextButton(onClick = { removing = null; model.removeEpgSource(source.id) }) {
                    Text(stringResource(R.string.common_remove))
                }
            },
            dismissButton = {
                TextButton(onClick = { removing = null }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }
}

@Composable
private fun GuideToggle(label: String, checked: Boolean, enabled: Boolean, onCheckedChange: (Boolean) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
            .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Text(label, color = if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    }
}
