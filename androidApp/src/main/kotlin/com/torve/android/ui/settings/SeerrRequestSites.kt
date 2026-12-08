package com.torve.android.ui.settings

import com.torve.android.ui.community.parityLabel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField as PhoneOutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import com.torve.android.R
import com.torve.android.ui.community.LocalEmbeddedSettingsControls
import com.torve.android.ui.community.SettingsPaneAction
import com.torve.android.ui.community.SettingsPaneDialog
import com.torve.android.ui.community.SettingsPaneField
import com.torve.data.integrations.SeerrGuestRequests
import com.torve.data.integrations.SeerrGuestSignIn
import com.torve.data.integrations.SeerrGuestSignInMethod
import com.torve.data.integrations.normalizeSeerrRequestSite
import com.torve.domain.device.DeviceIdProvider
import com.torve.data.integrations.SeerrServerLink
import com.torve.presentation.settings.SettingsUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import org.koin.compose.koinInject

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SeerrRequestSites(
    owner: String,
    settings: SettingsUiState,
    onSave: (String, String) -> Unit,
    onUpdate: (String, Boolean) -> Unit,
    onLink: (String, SeerrServerLink?) -> Unit,
    urlFieldModifier: Modifier = Modifier,
    requests: SeerrGuestRequests = koinInject(),
    device: DeviceIdProvider = koinInject(),
) {
    val sites = settings.seerrRequestSiteUrls
    val names = settings.seerrRequestSiteNames
    val destinations = settings.seerrRequestDestinationNames
    val serverChoices = settings.seerrServerChoices
    val tvSettings = LocalEmbeddedSettingsControls.current != null
    val scope = rememberCoroutineScope()
    var input by remember(owner) { mutableStateOf("") }
    var name by remember(owner) { mutableStateOf("") }
    var renaming by remember(owner) { mutableStateOf<String?>(null) }
    var linking by remember(owner) { mutableStateOf<String?>(null) }
    var signingIn by remember(owner) { mutableStateOf<String?>(null) }
    var signedIn by remember(owner) { mutableStateOf(emptySet<String>()) }
    var message by remember(owner) { mutableStateOf<String?>(null) }
    var managedSite by remember(owner) { mutableStateOf<String?>(null) }
    var adding by remember(owner) { mutableStateOf(false) }
    var dialogOrigin by remember(owner) { mutableStateOf<FocusRequester?>(null) }
    val addRow = remember(owner) { FocusRequester() }
    val addUrl = remember(owner) { FocusRequester() }
    val window = LocalWindowInfo.current
    val address = normalizeSeerrRequestSite(input)
    LaunchedEffect(renaming, linking, signingIn) {
        if (renaming == null && linking == null && signingIn == null) dialogOrigin?.let { origin ->
            snapshotFlow { window.isWindowFocused }.first { it }
            withFrameNanos { }
            runCatching { origin.requestFocus() }
            dialogOrigin = null
        }
    }
    LaunchedEffect(adding) {
        if (adding) {
            withFrameNanos { }
            runCatching { addUrl.requestFocus() }
        }
    }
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
                if (remove) onUpdate(site, false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = "Couldn’t update this Seerr site."
            }
        }
    }
    fun saveSite() {
        address?.let { onSave(it, name) }
        input = ""
        name = ""
    }
    if (tvSettings) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(parityLabel("Seerr request sites"), Modifier.padding(start = 18.dp, top = 6.dp),
                style = MaterialTheme.typography.titleMedium)
            for (site in sites) androidx.compose.runtime.key(site) {
                val addressLabel = site.removePrefix("https://")
                val label = destinations[site] ?: addressLabel
                val status = parityLabel(if (site in signedIn) "Signed in" else "Sign-in required")
                val siteRow = remember { FocusRequester() }
                val signInRow = remember { FocusRequester() }
                val renameRow = remember { FocusRequester() }
                val linkRow = remember { FocusRequester() }
                LaunchedEffect(managedSite == site) {
                    if (managedSite == site) {
                        withFrameNanos { }
                        runCatching { signInRow.requestFocus() }
                    }
                }
                SettingsPaneAction(label, if (label == addressLabel) status else "$addressLabel · $status",
                    modifier = Modifier.focusRequester(siteRow), navigates = true) {
                    managedSite = if (managedSite == site) null else site
                }
                if (managedSite == site) {
                    Column(Modifier.padding(start = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        SettingsPaneAction(if (site in signedIn) "Sign out of this site" else "Sign in",
                            modifier = Modifier.focusRequester(signInRow), navigates = site !in signedIn) {
                            if (site in signedIn) disconnect(site, remove = false)
                            else { dialogOrigin = signInRow; signingIn = site }
                        }
                        SettingsPaneAction("Rename", modifier = Modifier.focusRequester(renameRow), navigates = true) {
                            dialogOrigin = renameRow
                            renaming = site
                        }
                        if (serverChoices.isNotEmpty() || site in settings.seerrRequestSiteLinks) {
                            SettingsPaneAction(if (site in settings.seerrRequestSiteLinks) "Change linked server" else "Link media server",
                                modifier = Modifier.focusRequester(linkRow), navigates = true) {
                                dialogOrigin = linkRow
                                linking = site
                            }
                        }
                        SettingsPaneAction("Remove") {
                            runCatching { addRow.requestFocus() }
                            managedSite = null
                            disconnect(site, remove = true)
                        }
                    }
                }
            }
            SettingsPaneAction("Add request site", modifier = Modifier.focusRequester(addRow), navigates = !adding) {
                if (adding) runCatching { addUrl.requestFocus() } else adding = true
            }
            if (adding) {
                SettingsPaneField(input, { input = it }, "Seerr HTTPS URL", modifier = Modifier.focusRequester(addUrl))
                SettingsPaneField(name, { name = it.take(80) }, "Server name (optional)")
                SettingsPaneAction("Save", enabled = address != null && address !in sites) {
                    runCatching { addRow.requestFocus() }
                    saveSite()
                    adding = false
                }
                SettingsPaneAction("Cancel") {
                    runCatching { addRow.requestFocus() }
                    adding = false
                }
            }
            message?.let { Text(it, Modifier.padding(horizontal = 18.dp), style = MaterialTheme.typography.bodySmall) }
        }
    } else Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(parityLabel("Seerr request sites"), style = MaterialTheme.typography.titleMedium)
            Text(parityLabel("Request sites and linked server names sync with this Torve profile. Sign in to each site on this device."),
                style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(input, { input = it }, modifier = urlFieldModifier.fillMaxWidth(),
                label = { Text(parityLabel("Seerr HTTPS URL")) }, singleLine = true)
            OutlinedTextField(name, { name = it.take(80) }, modifier = Modifier.fillMaxWidth(),
                label = { Text(parityLabel("Server name (optional)")) }, singleLine = true)
            Button(
                enabled = address != null && address !in sites,
                onClick = ::saveSite,
            ) { Text(parityLabel("Add request site")) }
            for (site in sites) {
                val addressLabel = site.removePrefix("https://")
                Text(destinations[site] ?: addressLabel, style = MaterialTheme.typography.titleSmall)
                if (site in destinations) Text(addressLabel, style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (site in signedIn) {
                        OutlinedButton(onClick = { disconnect(site, remove = false) }) { Text(parityLabel("Sign out of this site")) }
                    } else {
                        Button(onClick = { signingIn = site }) { Text(parityLabel("Sign in")) }
                    }
                    OutlinedButton(onClick = { renaming = site }) { Text(parityLabel("Rename")) }
                    if (serverChoices.isNotEmpty() || site in settings.seerrRequestSiteLinks) {
                        OutlinedButton(onClick = { linking = site }) {
                            Text(if (site in settings.seerrRequestSiteLinks) parityLabel("Change linked server") else parityLabel("Link media server"))
                        }
                    }
                    OutlinedButton(onClick = { disconnect(site, remove = true) }) { Text(parityLabel("Remove")) }
                }
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
    linking?.takeIf { it in sites }?.let { site ->
        val linked = settings.seerrRequestSiteLinks[site]
        if (tvSettings) SettingsPaneDialog("Link a media server", { linking = null }, dismissLabel = "Close") {
            Text(site.removePrefix("https://"), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            for (server in serverChoices) {
                SettingsPaneAction(server.label, server.addressLabel) { onLink(site, server.link); linking = null }
            }
            if (linked != null) SettingsPaneAction("Unlink server") { onLink(site, null); linking = null }
        } else AlertDialog(
            onDismissRequest = { linking = null },
            title = { Text(parityLabel("Link a media server")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(site.removePrefix("https://"))
                    Text(parityLabel("Choose the server this Seerr site is set up for."))
                    for (server in serverChoices) {
                        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
                            onLink(site, server.link)
                            linking = null
                        }) {
                            val label = "${server.label} · ${server.addressLabel}"
                            Text(if (server.id == linked?.serverId) "✓ $label" else label)
                        }
                    }
                    if (linked != null) TextButton(onClick = {
                        onLink(site, null)
                        linking = null
                    }) { Text(parityLabel("Unlink server")) }
                }
            },
            confirmButton = { TextButton(onClick = { linking = null }) { Text(parityLabel("Close")) } },
        )
    }
    renaming?.let { site ->
        var draft by remember(owner, site) { mutableStateOf(names[site].orEmpty()) }
        if (tvSettings) {
            val field = remember { FocusRequester() }
            SettingsPaneDialog("Name this request site", { renaming = null }, confirmLabel = "Save",
                onConfirm = { onSave(site, draft); renaming = null }, initialFocus = field) {
                SettingsPaneField(draft, { draft = it.take(80) }, "Server name", modifier = Modifier.focusRequester(field))
            }
        } else AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(parityLabel("Name this request site")) },
            text = { OutlinedTextField(draft, { draft = it.take(80) }, label = { Text(parityLabel("Server name")) }, singleLine = true) },
            confirmButton = { TextButton(onClick = { onSave(site, draft); renaming = null }) { Text(parityLabel("Save")) } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text(parityLabel("Cancel")) } },
        )
    }
    signingIn?.let { site -> androidx.compose.runtime.key(owner, site) {
        var plexAttempt by remember(owner, site) { mutableStateOf<SeerrGuestSignIn?>(null) }
        var error by remember(owner, site) { mutableStateOf<String?>(null) }
        var method by remember { mutableStateOf<SeerrGuestSignInMethod?>(null) }
        var account by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        var submitting by remember { mutableStateOf(false) }
        val signInScope = rememberCoroutineScope()
        val uriHandler = LocalUriHandler.current
        val browserError = stringResource(R.string.seerr_sign_in_open_failed)
        val credentials = method?.takeIf { it.requiresCredentials }
        val local = credentials == SeerrGuestSignInMethod.LOCAL
        val accountField = remember { FocusRequester() }
        fun completeSignIn() {
            signedIn = signedIn + site
            message = "Signed in to Seerr."
            signingIn = null
        }
        LaunchedEffect(owner, site) {
            try {
                method = requests.preferredSignInMethod(site)
                if (method != SeerrGuestSignInMethod.PLEX) return@LaunchedEffect
                val attempt = requests.startSignIn(site, device.getDeviceId())
                plexAttempt = attempt
                requests.finishSignIn(attempt)
                completeSignIn()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message?.takeIf { it.length < 170 } ?: "Couldn’t sign in to Seerr."
            }
        }
        val title = credentials?.provider?.let { "Sign in with ${it.displayName}" } ?: "Sign in to Seerr"
        val canSubmit = credentials != null && account.isNotBlank() && (!local || password.isNotEmpty()) && !submitting
        fun submit() {
            val selectedMethod = credentials ?: return
            submitting = true
            error = null
            signInScope.launch {
                try {
                    requests.signInWithPassword(site, selectedMethod, account, password)
                    completeSignIn()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    error = failure.message?.takeIf { it.length < 170 } ?: "Couldn’t sign in to Seerr."
                } finally {
                    password = ""
                    submitting = false
                }
            }
        }
        if (tvSettings) SettingsPaneDialog(title, { signingIn = null }, confirmLabel = credentials?.let {
            if (submitting) "Signing in…" else "Sign in"
        }, dismissLabel = if (error != null && credentials == null) "Close" else "Cancel",
            confirmEnabled = canSubmit, onConfirm = ::submit, initialFocus = accountField.takeIf { credentials != null }) {
            Text(site.removePrefix("https://"), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (credentials != null) {
                SettingsPaneField(account, { account = it }, if (local) "Email" else "Username", enabled = !submitting,
                    modifier = Modifier.focusRequester(accountField))
                SettingsPaneField(password, { password = it }, "Password", secure = true, enabled = !submitting)
            } else if (error == null) {
                val pin = plexAttempt?.code
                if (pin != null) {
                    Text(parityLabel("On your phone, open plex.tv/link and enter this code."))
                    Text(pin, style = MaterialTheme.typography.headlineMedium)
                } else Text(parityLabel(if (method == null) "Checking request site…" else "Getting a Plex sign-in code…"))
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } else AlertDialog(
            onDismissRequest = { signingIn = null },
            title = {
                Text(credentials?.provider?.let { stringResource(R.string.seerr_sign_in_provider, it.displayName) }
                    ?: stringResource(R.string.seerr_sign_in_site))
            },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(site.removePrefix("https://"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val attempt = plexAttempt
                    when {
                        credentials != null -> {
                            Text(if (local) stringResource(R.string.seerr_sign_in_email_help)
                                else stringResource(R.string.seerr_sign_in_provider_help, credentials.displayName))
                            PhoneOutlinedTextField(account, { account = it }, label = {
                                Text(if (local) stringResource(R.string.login_email) else parityLabel("Username"))
                            }, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !submitting,
                                keyboardOptions = KeyboardOptions(keyboardType = if (local) KeyboardType.Email else KeyboardType.Text))
                            PhoneOutlinedTextField(password, { password = it }, label = { Text(parityLabel("Password")) },
                                modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !submitting,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                            error?.let { Text(parityLabel(it), color = MaterialTheme.colorScheme.error) }
                        }
                        error != null -> Text(parityLabel(error.orEmpty()), color = MaterialTheme.colorScheme.error)
                        attempt != null -> {
                            Text(attempt.code, style = MaterialTheme.typography.headlineMedium)
                            Button(onClick = {
                                runCatching { uriHandler.openUri(attempt.authorizationUrl) }
                                    .onFailure { error = browserError }
                            }) { Text(parityLabel("Open Plex sign-in")) }
                        }
                        else -> Text(if (method == null) parityLabel("Checking request site…") else parityLabel("Getting a Plex sign-in code…"))
                    }
                    if (credentials == null && error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                if (credentials != null) TextButton(enabled = canSubmit, onClick = ::submit) {
                    Text(if (submitting) parityLabel("Signing in…") else parityLabel("Sign in"))
                }
            },
            dismissButton = { TextButton(onClick = { signingIn = null }) { Text(if (error != null && credentials == null) parityLabel("Close") else parityLabel("Cancel")) } },
        )
    } }
}
