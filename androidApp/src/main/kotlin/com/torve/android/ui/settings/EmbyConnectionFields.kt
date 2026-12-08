package com.torve.android.ui.settings

import com.torve.android.ui.community.parityLabel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.torve.android.ui.community.LocalEmbeddedSettingsControls
import com.torve.data.profile.FamilyControls
import com.torve.presentation.settings.SettingsUiState
import com.torve.presentation.settings.SettingsViewModel
import org.koin.compose.koinInject

@Composable
internal fun EmbyConnectionFields(settings: SettingsUiState, viewModel: SettingsViewModel) {
    val family: FamilyControls = koinInject()
    val access by family.state.collectAsState()
    val owner = settings.personalDataUserId
    if (owner == null || !access.loaded || access.needsUnlock || access.isKids) {
        Text(parityLabel("Emby connections are available to signed-in adult profiles."))
        return
    }
    var server by remember(owner) { mutableStateOf("") }
    var name by remember(owner) { mutableStateOf("") }
    var username by remember(owner) { mutableStateOf("") }
    var password by remember(owner) { mutableStateOf("") }
    val enabled = !settings.embyBusy
    LaunchedEffect(owner, settings.embyConnectionRevision) {
        if (settings.embyStatusMessage == "Connected to Emby.") {
            server = ""; name = ""; username = ""
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (settings.embyServers.isNotEmpty() && LocalEmbeddedSettingsControls.current == null) {
            Text(parityLabel("Saved servers"), style = MaterialTheme.typography.titleMedium)
        }
        for (connection in settings.embyServers) {
            SavedMediaServerSetting(connection.name, connection.url, enabled) { viewModel.disconnectEmby(connection.url) }
        }
        if (LocalEmbeddedSettingsControls.current != null) {
            Text(parityLabel("Add a server"), style = MaterialTheme.typography.titleMedium)
        }
        MediaServerSettingsField(server, { server = it }, "Emby server URL", enabled = enabled)
        MediaServerSettingsField(name, { name = it.take(80) }, "Server name (optional)", enabled = enabled)
        MediaServerSettingsField(username, { username = it }, "Username", enabled = enabled)
        MediaServerSettingsField(password, { password = it }, "Password", secret = true, enabled = enabled)
        MediaServerSettingsAction("Save Emby server", enabled = enabled && server.isNotBlank() && username.isNotBlank()) {
            viewModel.connectEmby(server, username, password, name)
            password = ""
        }
        if (!enabled) Text(parityLabel("Updating Emby connection…"))
        settings.embyStatusMessage?.let { Text(parityLabel(it)) }
    }
}
