package com.torve.android.ui.settings

import com.torve.android.ui.community.parityLabel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalConfiguration
import android.content.res.Configuration
import com.torve.android.R
import com.torve.android.ui.community.LocalEmbeddedSettingsControls
import com.torve.presentation.settings.SettingsUiState
import com.torve.presentation.settings.SettingsViewModel

@Composable
internal fun PlexServerSettings(
    settings: SettingsUiState, viewModel: SettingsViewModel, urlModifier: Modifier = Modifier,
    entryFocusRequester: FocusRequester? = null, onFocused: (FocusRequester) -> Unit = {},
) {
    val isTv = LocalConfiguration.current.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION
    val uriHandler = LocalUriHandler.current
    LaunchedEffect(settings.plexSignIn?.authorizationUrl) {
        settings.plexSignIn?.authorizationUrl?.let { if (!isTv) runCatching { uriHandler.openUri(it) } }
    }
    DisposableEffect(settings.personalDataUserId) { onDispose { viewModel.cancelPlexSignIn() } }
    PlexServerSettingsContent(settings, isTv, viewModel::signInWithPlex, viewModel::cancelPlexSignIn,
        viewModel::refreshPlexServers, viewModel::disconnectPlexAccount, viewModel::removePlexServer,
        viewModel::savePlexServer, { url -> runCatching { uriHandler.openUri(url) }; Unit },
        urlModifier, entryFocusRequester, onFocused)
}

/** The account action stays attached while requests and server rows change. */
@Composable
internal fun PlexServerSettingsContent(
    settings: SettingsUiState, isTv: Boolean,
    onSignIn: () -> Unit, onCancel: () -> Unit, onRefresh: () -> Unit,
    onDisconnect: () -> Unit, onRemove: (String) -> Unit, onSave: (String, String, String) -> Unit,
    onOpenAuthorization: (String) -> Unit = {}, urlModifier: Modifier = Modifier,
    entryFocusRequester: FocusRequester? = null, onFocused: (FocusRequester) -> Unit = {},
) {
    val owner = settings.personalDataUserId
    if (owner == null) {
        Text(parityLabel("Sign in to save Plex servers for this profile."))
        return
    }
    val tvSettings = LocalEmbeddedSettingsControls.current != null
    val localFocus = remember(owner) { FocusRequester() }
    val accountFocus = entryFocusRequester ?: localFocus
    var address by remember(owner) { mutableStateOf("") }
    var name by remember(owner) { mutableStateOf("") }
    var token by remember(owner) { mutableStateOf("") }
    var adding by remember(owner) { mutableStateOf(false) }
    var manualSetup by remember(owner) { mutableStateOf(false) }
    var startingSignIn by remember(owner) { mutableStateOf(false) }
    val accountBusy = settings.plexLoading && (startingSignIn || settings.plexSignIn != null)
    fun restoreAccountFocus() { if (isTv) runCatching { accountFocus.requestFocus() } }
    fun signIn() { restoreAccountFocus(); startingSignIn = true; onSignIn() }
    LaunchedEffect(settings.plexLoading, settings.plexServerRevision) {
        if (!settings.plexLoading) startingSignIn = false
        if (adding && !settings.plexLoading) {
            if (settings.plexError == null) { address = ""; name = ""; token = "" }
            adding = false
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val discoveryHint = "Find your servers, including servers shared with you."
        if (!tvSettings) Text(parityLabel(discoveryHint), style = MaterialTheme.typography.bodyMedium)
        val accountTitle = when {
            accountBusy -> "Cancel sign-in"
            settings.plexLoading -> "Working…"
            settings.plexAccountConnected -> "Refresh servers"
            else -> "Sign in with Plex"
        }
        // A TV action must remain focusable while busy. Guard repeated activation
        // instead of detaching its focus node or replacing it with a different button.
        MediaServerSettingsAction(
            title = accountTitle,
            detail = when {
                settings.plexAccountConnected && !accountBusy -> "Plex account connected"
                !settings.plexLoading -> discoveryHint
                else -> null
            },
            modifier = Modifier.focusRequester(accountFocus).onFocusChanged {
                if (it.isFocused) onFocused(accountFocus)
            }.testTag("plex.account.action"),
            enabled = isTv || !settings.plexLoading || accountBusy,
            onClick = {
                when {
                    accountBusy -> onCancel()
                    !settings.plexLoading && settings.plexAccountConnected -> onRefresh()
                    !settings.plexLoading -> signIn()
                }
            },
        )
        val attempt = settings.plexSignIn
        when {
            attempt != null -> {
                if (tvSettings) {
                    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            PlexAuthorizationInstructions(attempt.code)
                        }
                    }
                } else {
                    val open = if (isTv) null else { { onOpenAuthorization(attempt.authorizationUrl) } }
                    PlexAuthorizationInstructions(attempt.code, open)
                }
            }
            settings.plexAccountConnected -> {
                if (!tvSettings) Text(parityLabel("Plex account connected"), style = MaterialTheme.typography.titleSmall)
                if (settings.plexError != null) MediaServerSettingsAction("Reconnect Plex account", enabled = !settings.plexLoading,
                    secondary = true, onClick = ::signIn)
                MediaServerSettingsAction("Disconnect Plex account", enabled = !settings.plexLoading, secondary = true) {
                    restoreAccountFocus(); onDisconnect()
                }
            }
        }
        settings.plexAccountMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        if (tvSettings && settings.plexServers.isNotEmpty()) {
            Text(parityLabel("Saved servers"), style = MaterialTheme.typography.titleMedium)
        }
        for (server in settings.plexServers) key(server.url) {
            SavedMediaServerSetting(server.name, server.url, !settings.plexLoading,
                modifier = Modifier.testTag("plex.server.remove.${server.url}")) {
                restoreAccountFocus(); onRemove(server.url)
            }
        }
        MediaServerSettingsAction(if (manualSetup) "Hide manual setup" else "Add server manually", enabled = !settings.plexLoading,
            secondary = true, navigates = !manualSetup) {
            manualSetup = !manualSetup
        }
        if (manualSetup) {
            MediaServerSettingsField(address, { address = it }, stringResource(R.string.integrations_plex_url_hint), urlModifier,
                enabled = !settings.plexLoading)
            MediaServerSettingsField(name, { name = it.take(80) }, "Server name (optional)", enabled = !settings.plexLoading)
            MediaServerSettingsField(token, { token = it }, stringResource(R.string.integrations_access_token), secret = true,
                enabled = !settings.plexLoading)
            MediaServerSettingsAction(if (settings.plexLoading) "Checking connection…" else "Save Plex server",
                enabled = !settings.plexLoading && address.isNotBlank() && token.isNotBlank()) {
                restoreAccountFocus(); adding = true; onSave(address, name, token)
            }
        }
        if (settings.plexLoading && attempt == null) Text(parityLabel("Loading Plex servers…"))
        settings.plexError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun PlexAuthorizationInstructions(code: String, openAuthorization: (() -> Unit)? = null) {
    Text(parityLabel("Open plex.tv/link and enter this code."))
    Text(code, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.testTag("plex.account.code"))
    if (openAuthorization != null) TextButton(onClick = openAuthorization) { Text(parityLabel("Open Plex sign-in")) }
    Text(parityLabel("Waiting for Plex authorization…"), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun JellyfinServerSettings(settings: SettingsUiState, viewModel: SettingsViewModel) {
    val owner = settings.personalDataUserId ?: return
    var address by remember(owner) { mutableStateOf("") }
    var name by remember(owner) { mutableStateOf("") }
    var key by remember(owner) { mutableStateOf("") }
    var saving by remember(owner) { mutableStateOf(false) }
    LaunchedEffect(settings.jellyfinBusy, settings.jellyfinServerRevision) {
        if (saving && !settings.jellyfinBusy) {
            if (settings.jellyfinServerError == null) { address = ""; name = ""; key = "" }
            saving = false
        }
    }
    val flat = com.torve.android.tv.components.LocalFireForm.current
    Column(verticalArrangement = Arrangement.spacedBy(if (flat) 1.dp else 8.dp)) {
        Text(parityLabel("Jellyfin playback servers"),
            modifier = if (flat) Modifier.padding(horizontal = 13.dp, vertical = 6.dp) else Modifier,
            color = if (flat) MaterialTheme.colorScheme.onSurfaceVariant else androidx.compose.ui.graphics.Color.Unspecified,
            style = if (LocalEmbeddedSettingsControls.current != null)
            MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall)
        for (server in settings.jellyfinServers) key(server.url) {
            SavedMediaServerSetting(server.name, server.url, !settings.jellyfinBusy) { viewModel.removeJellyfinServer(server.url) }
        }
        MediaServerSettingsField(address, { address = it }, "Jellyfin server URL")
        MediaServerSettingsField(name, { name = it.take(80) }, "Server name (optional)")
        MediaServerSettingsField(key, { key = it }, "API key or access token", secret = true)
        MediaServerSettingsAction(if (settings.jellyfinBusy && saving) "Checking connection…" else "Save Jellyfin server",
            enabled = !settings.jellyfinBusy && address.isNotBlank() && key.isNotBlank()) {
            saving = true
            viewModel.saveJellyfinServer(address, name, key)
        }
        settings.jellyfinServerError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}
