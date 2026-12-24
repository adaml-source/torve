package com.torve.desktop.ui.v2.settings

import com.torve.desktop.ui.l10n.ds

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.torve.data.integrations.SeerrGuestRequests
import com.torve.data.integrations.SeerrGuestSignInMethod
import com.torve.data.integrations.normalizeSeerrRequestSite
import com.torve.data.profile.FamilyControls
import com.torve.domain.device.DeviceIdProvider
import com.torve.presentation.settings.SettingsUiState
import com.torve.presentation.settings.SettingsViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.mp.KoinPlatform

@Composable
internal fun DesktopPlexServerConnections(settings: SettingsUiState, model: SettingsViewModel) {
    val owner = settings.personalDataUserId ?: return
    var address by remember(owner) { mutableStateOf("") }
    var name by remember(owner) { mutableStateOf("") }
    var token by remember(owner) { mutableStateOf("") }
    var saving by remember(owner) { mutableStateOf(false) }
    var manualSetup by remember(owner) { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    LaunchedEffect(settings.plexSignIn?.authorizationUrl) {
        settings.plexSignIn?.authorizationUrl?.let { runCatching { uriHandler.openUri(it) } }
    }
    DisposableEffect(owner) { onDispose { model.cancelPlexSignIn() } }
    LaunchedEffect(settings.plexLoading, settings.plexServerRevision) {
        if (saving && !settings.plexLoading) {
            if (settings.plexError == null) { address = ""; name = ""; token = "" }
            saving = false
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(ds("Plex servers"), style = MaterialTheme.typography.titleSmall)
        Text(ds("Sign in with Plex to find your own and shared servers."), style = MaterialTheme.typography.bodyMedium)
        val attempt = settings.plexSignIn
        when {
            attempt != null -> {
                Text(ds("Open plex.tv/link and enter this code."))
                Text(attempt.code, style = MaterialTheme.typography.headlineMedium)
                TextButton(onClick = { runCatching { uriHandler.openUri(attempt.authorizationUrl) } }) { Text(ds("Open Plex sign-in")) }
                Text(ds("Waiting for Plex authorization…"))
                TextButton(onClick = model::cancelPlexSignIn) { Text(ds("Cancel")) }
            }
            settings.plexAccountConnected -> {
                Text(ds("Plex account connected"), style = MaterialTheme.typography.titleSmall)
                Button(enabled = !settings.plexLoading, onClick = model::refreshPlexServers) { Text(ds("Refresh servers")) }
                if (settings.plexError != null) TextButton(enabled = !settings.plexLoading, onClick = model::signInWithPlex) { Text(ds("Reconnect Plex account")) }
                TextButton(enabled = !settings.plexLoading, onClick = model::disconnectPlexAccount) { Text(ds("Disconnect Plex account")) }
            }
            else -> Button(enabled = !settings.plexLoading, onClick = model::signInWithPlex) { Text(ds("Sign in with Plex")) }
        }
        settings.plexAccountMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        for (server in settings.plexServers) {
            Text(server.name, style = MaterialTheme.typography.bodyMedium)
            Text(server.url, style = MaterialTheme.typography.bodySmall)
            TextButton(enabled = !settings.plexLoading, onClick = { model.removePlexServer(server.url) }) { Text(ds("Remove server")) }
        }
        TextButton(enabled = !settings.plexLoading, onClick = { manualSetup = !manualSetup }) { Text(if (manualSetup) ds("Hide manual setup") else ds("Add server manually")) }
        if (manualSetup) {
            OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), label = { Text(ds("Plex server URL")) }, singleLine = true)
            OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth(), label = { Text(ds("Server name (optional)")) }, singleLine = true)
            OutlinedTextField(token, { token = it }, Modifier.fillMaxWidth(), label = { Text(ds("Access token")) }, singleLine = true,
                visualTransformation = PasswordVisualTransformation())
            Button(enabled = !settings.plexLoading && address.isNotBlank() && token.isNotBlank(), onClick = {
                saving = true
                model.savePlexServer(address, name, token)
            }) { Text(if (settings.plexLoading) ds("Checking connection…") else ds("Save Plex server")) }
        }
        if (settings.plexLoading && attempt == null) Text(ds("Loading Plex servers…"))
        settings.plexError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
internal fun DesktopEmbyConnection(settings: SettingsUiState, model: SettingsViewModel) {
    val family = remember { KoinPlatform.getKoin().get<FamilyControls>() }
    val access by family.state.collectAsState()
    val owner = settings.personalDataUserId
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Emby", style = MaterialTheme.typography.titleSmall)
        if (owner == null || !access.loaded || access.needsUnlock || access.isKids) {
            Text(ds("Emby connections are available to signed-in adult profiles."))
            return@Column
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
        for (connection in settings.embyServers) {
            Text(connection.name)
            Text(connection.url)
            TextButton(onClick = { model.disconnectEmby(connection.url) }, enabled = enabled) { Text(ds("Remove server")) }
        }
        OutlinedTextField(server, { server = it }, Modifier.fillMaxWidth(), label = { Text(ds("Emby server URL")) }, singleLine = true, enabled = enabled)
        OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth(), label = { Text(ds("Server name (optional)")) }, singleLine = true, enabled = enabled)
        OutlinedTextField(username, { username = it }, Modifier.fillMaxWidth(), label = { Text(ds("Username")) }, singleLine = true, enabled = enabled)
        OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text(ds("Password")) },
            visualTransformation = PasswordVisualTransformation(), singleLine = true, enabled = enabled)
        Button(enabled = enabled && server.isNotBlank() && username.isNotBlank(), onClick = {
            model.connectEmby(server, username, password, name)
            password = ""
        }) { Text(ds("Save Emby server")) }
        if (!enabled) Text(ds("Updating Emby connection…"))
        settings.embyStatusMessage?.let { Text(it) }
    }
}

@Composable
internal fun DesktopJellyfinConnections(settings: SettingsUiState, model: SettingsViewModel) {
    val owner = settings.personalDataUserId ?: return
    var address by remember(owner) { mutableStateOf("") }
    var name by remember(owner) { mutableStateOf("") }
    var token by remember(owner) { mutableStateOf("") }
    var saving by remember(owner) { mutableStateOf(false) }
    LaunchedEffect(settings.jellyfinBusy, settings.jellyfinServerRevision) {
        if (saving && !settings.jellyfinBusy) {
            if (settings.jellyfinServerError == null) { address = ""; name = ""; token = "" }
            saving = false
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(ds("Jellyfin playback servers"), style = MaterialTheme.typography.titleSmall)
        for (server in settings.jellyfinServers) {
            Text(server.name, style = MaterialTheme.typography.bodyMedium)
            Text(server.url, style = MaterialTheme.typography.bodySmall)
            TextButton(enabled = !settings.jellyfinBusy, onClick = { model.removeJellyfinServer(server.url) }) { Text(ds("Remove server")) }
        }
        OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), label = { Text(ds("Jellyfin server URL")) }, singleLine = true)
        OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth(), label = { Text(ds("Server name (optional)")) }, singleLine = true)
        OutlinedTextField(token, { token = it }, Modifier.fillMaxWidth(), label = { Text(ds("API key or access token")) }, singleLine = true,
            visualTransformation = PasswordVisualTransformation())
        Button(enabled = !settings.jellyfinBusy && address.isNotBlank() && token.isNotBlank(), onClick = {
            saving = true
            model.saveJellyfinServer(address, name, token)
        }) { Text(if (settings.jellyfinBusy) ds("Checking connection…") else ds("Save Jellyfin server")) }
        settings.jellyfinServerError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DesktopSeerrRequestSites(settings: SettingsUiState, model: SettingsViewModel) {
    val family = remember { KoinPlatform.getKoin().get<FamilyControls>() }
    val profile by family.state.collectAsState()
    val owner = settings.personalDataUserId ?: return
    if (!profile.loaded || profile.needsUnlock || profile.isKids) return
    val requests = remember { KoinPlatform.getKoin().get<SeerrGuestRequests>() }
    val scope = rememberCoroutineScope()
    var address by remember(owner) { mutableStateOf("") }
    var name by remember(owner) { mutableStateOf("") }
    var editing by remember(owner) { mutableStateOf<String?>(null) }
    var linking by remember(owner) { mutableStateOf<String?>(null) }
    var signingIn by remember(owner) { mutableStateOf<String?>(null) }
    var signedIn by remember(owner) { mutableStateOf(emptySet<String>()) }
    var message by remember(owner) { mutableStateOf<String?>(null) }
    val sites = settings.seerrRequestSiteUrls
    val serverChoices = settings.seerrServerChoices
    val draft = editing ?: normalizeSeerrRequestSite(address)?.takeUnless { it in sites }
    LaunchedEffect(owner, sites) {
        signedIn = sites.filterTo(mutableSetOf()) { site ->
            try {
                requests.signedIn(site)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
        }
    }
    fun disconnect(site: String, remove: Boolean) {
        scope.launch {
            try {
                requests.signOut(site)
                signedIn = signedIn - site
                if (remove) model.updateSeerrRequestSite(site, false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = "Couldn’t update this Seerr site."
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(ds("Seerr request sites"), style = MaterialTheme.typography.titleSmall)
        if (editing == null) OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), label = { Text(ds("Seerr HTTPS URL")) }, singleLine = true)
        OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth(), label = { Text(ds("Server name (optional)")) }, singleLine = true)
        FlowRow {
            Button(enabled = draft != null, onClick = {
                draft?.let { model.saveSeerrRequestSite(it, name) }
                address = ""; name = ""; editing = null
            }) { Text(if (editing == null) ds("Add request site") else ds("Save name")) }
            if (editing != null) TextButton(onClick = { editing = null; name = "" }) { Text(ds("Cancel rename")) }
        }
        for (site in sites) {
            Text(desktopSeerrSiteLabel(site, settings.seerrRequestDestinationNames), style = MaterialTheme.typography.bodyMedium)
            FlowRow {
                if (site !in signedIn) TextButton(onClick = { signingIn = site }) { Text(ds("Sign in")) }
                else TextButton(onClick = { disconnect(site, remove = false) }) { Text(ds("Sign out")) }
                TextButton(onClick = { editing = site; name = settings.seerrRequestSiteNames[site].orEmpty() }) { Text(ds("Rename")) }
                if (serverChoices.isNotEmpty() || site in settings.seerrRequestSiteLinks) {
                    TextButton(onClick = { linking = site }) {
                        Text(if (site in settings.seerrRequestSiteLinks) ds("Change linked server") else ds("Link media server"))
                    }
                }
                TextButton(onClick = { disconnect(site, remove = true) }) { Text(ds("Remove")) }
            }
        }
        message?.let { Text(it) }
    }
    linking?.takeIf { it in sites }?.let { site ->
        val linked = settings.seerrRequestSiteLinks[site]
        AlertDialog(
            onDismissRequest = { linking = null },
            title = { Text(ds("Link a media server")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(site.removePrefix("https://"))
                    Text(ds("Choose the server this Seerr site is set up for."))
                    for (server in serverChoices) {
                        TextButton(onClick = {
                            model.setSeerrRequestSiteLink(site, server.link)
                            linking = null
                        }) {
                            val label = "${server.label} · ${server.addressLabel}"
                            Text(if (server.id == linked?.serverId) "✓ $label" else label)
                        }
                    }
                    if (linked != null) TextButton(onClick = {
                        model.setSeerrRequestSiteLink(site, null)
                        linking = null
                    }) { Text(ds("Unlink server")) }
                }
            },
            confirmButton = { TextButton(onClick = { linking = null }) { Text(ds("Close")) } },
        )
    }
    signingIn?.let { site ->
        DesktopSeerrSignIn(site, requests, onDismiss = { signingIn = null }, onSignedIn = {
            signedIn = signedIn + site
            message = "Signed in to Seerr."
            signingIn = null
        })
    }
}

internal fun desktopSeerrSiteLabel(site: String, names: Map<String, String>): String {
    val address = site.removePrefix("https://")
    return names[site]?.let { "$it · $address" } ?: address
}

@Composable
private fun DesktopSeerrSignIn(site: String, requests: SeerrGuestRequests, onDismiss: () -> Unit, onSignedIn: () -> Unit) {
    var method by remember(site) { mutableStateOf<SeerrGuestSignInMethod?>(null) }
    var pin by remember(site) { mutableStateOf<String?>(null) }
    var account by remember(site) { mutableStateOf("") }
    var password by remember(site) { mutableStateOf("") }
    var busy by remember(site) { mutableStateOf(false) }
    var error by remember(site) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val credentials = method?.takeIf { it.requiresCredentials }
    val local = credentials == SeerrGuestSignInMethod.LOCAL
    LaunchedEffect(site) {
        try {
            method = requests.preferredSignInMethod(site)
            if (method == SeerrGuestSignInMethod.PLEX) {
                val attempt = requests.startSignIn(site, KoinPlatform.getKoin().get<DeviceIdProvider>().getDeviceId())
                pin = attempt.code
                requests.finishSignIn(attempt)
                onSignedIn()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message?.takeIf { it.length < 170 } ?: "Couldn’t sign in to Seerr."
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(credentials?.provider?.let { "Sign in with ${it.displayName}" } ?: "Sign in to Seerr") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(site.removePrefix("https://"))
                if (credentials != null) {
                    OutlinedTextField(account, { account = it }, label = { Text(ds(if (local) "Email" else "Username")) }, singleLine = true, enabled = !busy)
                    OutlinedTextField(password, { password = it }, label = { Text(ds("Password")) }, singleLine = true, enabled = !busy,
                        visualTransformation = PasswordVisualTransformation())
                } else if (error == null) {
                    pin?.let { Text("Open plex.tv/link and enter $it") } ?: Text(ds("Checking request site…"))
                }
                error?.let { Text(it) }
            }
        },
        confirmButton = {
            if (credentials != null) Button(enabled = !busy && account.isNotBlank() && (!local || password.isNotEmpty()), onClick = {
                busy = true
                error = null
                scope.launch {
                    try {
                        requests.signInWithPassword(site, credentials, account, password)
                        onSignedIn()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        error = failure.message?.takeIf { it.length < 170 } ?: "Couldn’t sign in to Seerr."
                    } finally {
                        password = ""
                        busy = false
                    }
                }
            }) { Text(if (busy) ds("Signing in…") else ds("Sign in")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(ds("Close")) } },
    )
}
