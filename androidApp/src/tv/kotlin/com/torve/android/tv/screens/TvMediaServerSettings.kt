package com.torve.android.tv.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import com.torve.android.tv.components.LocalFireForm
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.torve.android.tv.components.tvSettingsLabel
import com.torve.android.ui.community.LocalEmbeddedSettingsControls
import com.torve.android.ui.community.SettingsPaneAction
import com.torve.android.ui.community.SettingsPaneDialog
import com.torve.android.ui.community.SettingsPaneField
import com.torve.android.ui.settings.EmbyConnectionFields
import com.torve.android.ui.settings.JellyfinServerSettings
import com.torve.android.ui.settings.PlexServerSettings
import com.torve.presentation.settings.SettingsUiState
import com.torve.presentation.settings.SettingsViewModel
import kotlinx.coroutines.flow.first

@Composable
internal fun TvMediaServerSettings(provider: String, settings: SettingsUiState, model: SettingsViewModel, signIn: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(if (LocalFireForm.current) 18.dp else 12.dp)) {
        when (provider) {
            "Jellyfin" -> {
                JellyfinServerSettings(settings, model)
                TvJellyfinLibrarySettings(settings, model)
            }
            "Emby" -> EmbyConnectionFields(settings, model)
            "Plex" -> PlexServerSettings(settings, model)
        }
        if (provider != "Jellyfin" && settings.personalDataUserId == null) {
            SettingsPaneAction("Sign in to Torve", navigates = true, onClick = signIn)
        }
    }
}

@Composable
private fun TvJellyfinLibrarySettings(settings: SettingsUiState, model: SettingsViewModel) {
    val pane = checkNotNull(LocalEmbeddedSettingsControls.current)
    val serverField = remember { FocusRequester() }
    val disconnectRow = remember { FocusRequester() }
    var confirming by remember { mutableStateOf(false) }
    var returnFocus by remember { mutableStateOf<FocusRequester?>(null) }
    val window = LocalWindowInfo.current
    LaunchedEffect(confirming, returnFocus) {
        if (!confirming) returnFocus?.let { target ->
            snapshotFlow { window.isWindowFocused }.first { it }
            withFrameNanos { }
            runCatching { target.requestFocus() }.onFailure { runCatching { serverField.requestFocus() } }
            returnFocus = null
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(if (LocalFireForm.current) 1.dp else 8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = if (LocalFireForm.current) 13.dp else 0.dp, vertical = 6.dp)) {
            Text(tvSettingsLabel("Jellyfin browsing and account connection"), Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(tvSettingsLabel(if (settings.jellyfinConnected) "Connected" else "Not connected"),
                style = MaterialTheme.typography.bodyMedium, color = if (settings.jellyfinConnected)
                    androidx.compose.ui.graphics.Color(0xFF81D9B7) else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SettingsPaneField(settings.jellyfinServerUrl, model::setJellyfinServerUrl, "Server URL",
            modifier = Modifier.focusRequester(serverField))
        SettingsPaneField(settings.jellyfinApiKey, model::updateJellyfinApiKeyInput, "API key", secure = true)
        SettingsPaneAction(if (settings.jellyfinBusy) "Checking connection…" else "Save & test connection",
            enabled = !settings.jellyfinBusy && settings.jellyfinServerUrl.isNotBlank() && settings.jellyfinApiKey.isNotBlank()) {
            model.saveAndTestJellyfinConnection()
        }
        if (settings.jellyfinSaved) {
            SettingsPaneAction("Disconnect Jellyfin", enabled = !settings.jellyfinBusy,
                modifier = Modifier.focusRequester(disconnectRow), navigates = true) { confirming = true }
        }
        settings.jellyfinStatusMessage?.let { Text(tvSettingsLabel(it), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (settings.jellyfinProfiles.isNotEmpty()) {
            val profiles = listOf("" to "All users") + settings.jellyfinProfiles.map { it.id to it.name }
            val selected = settings.selectedJellyfinUserId.orEmpty()
            pane.Choice("Library profile", profiles.firstOrNull { it.first == selected }?.second ?: "All users",
                selected, profiles) { model.selectJellyfinProfile(it.ifBlank { null }) }
        }
    }
    if (confirming) {
        SettingsPaneDialog("Disconnect Jellyfin?", {
            returnFocus = disconnectRow
            confirming = false
        }, confirmLabel = "Disconnect", onConfirm = {
            returnFocus = serverField
            confirming = false
            model.disconnectJellyfin()
        }) {
            Text(tvSettingsLabel("If this connection is synced, disconnecting removes it from your Torve profile."))
        }
    }
}
