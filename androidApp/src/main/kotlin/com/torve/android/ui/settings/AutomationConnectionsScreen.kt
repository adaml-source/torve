package com.torve.android.ui.settings

import com.torve.android.ui.community.parityLabel as localizedUiText

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.torve.android.ui.theme.Amber
import com.torve.android.ui.theme.Emerald
import com.torve.android.ui.theme.Gunmetal
import com.torve.android.ui.theme.Obsidian
import com.torve.android.ui.theme.Ruby
import com.torve.android.ui.theme.Silver
import com.torve.android.ui.theme.Snow
import com.torve.android.ui.community.LocalEmbeddedSettingsControls
import com.torve.android.ui.community.SettingsPaneAction
import com.torve.android.ui.community.SettingsPaneField
import com.torve.data.auth.AuthClient
import com.torve.domain.integrations.AutomationInstance
import com.torve.domain.integrations.AutomationInstanceRole
import com.torve.domain.integrations.AutomationServiceType
import com.torve.domain.integrations.IntegrationSecretKey
import com.torve.domain.integrations.IntegrationSecretStore
import com.torve.domain.integrations.IntegrationStorageMode
import com.torve.presentation.integrations.AutomationSettingsViewModel
import com.torve.presentation.settings.SettingsViewModel
import kotlinx.coroutines.delay
import org.koin.compose.koinInject

@Composable
fun AutomationConnectionsScreen(
    onBack: () -> Unit,
    initialFocusRequester: FocusRequester? = null,
    attentionTarget: String? = null,
    attentionMessage: String? = null,
    viewModel: AutomationSettingsViewModel = koinInject(),
    settingsViewModel: SettingsViewModel = koinInject(),
    authClient: AuthClient = koinInject(),
    secretStore: IntegrationSecretStore = koinInject(),
    embedded: Boolean = false,
    onEmbeddedFocus: ((FocusRequester) -> Unit)? = null,
) {
    val state by viewModel.state.collectAsState()
    val settingsState by settingsViewModel.state.collectAsState()
    val authUser by authClient.authUserFlow.collectAsState()
    val family: com.torve.data.profile.FamilyControls = koinInject()
    val familyAccess by family.state.collectAsState()
    val guestOwner = settingsState.personalDataUserId?.takeIf { !familyAccess.needsUnlock && !familyAccess.isKids }
    var pendingRemoval by remember { mutableStateOf<AutomationInstance?>(null) }
    val tvBackFocusRequester = remember { FocusRequester() }
    val saveFocusRequester = remember { FocusRequester() }
    val seerrSaveFocusRequester = remember { FocusRequester() }
    val attentionArrFocusRequester = remember { FocusRequester() }
    val attentionInstance = state.instances.firstOrNull {
        it.enabled && attentionMessage?.contains(serviceLabel(it.serviceType), ignoreCase = true) == true
    } ?: state.instances.firstOrNull { it.enabled }
    val isTvFocusMode = initialFocusRequester != null
    val showSeerr = !isTvFocusMode || attentionTarget == "seerr"
    val showArr = !isTvFocusMode || !showSeerr
    val pane = LocalEmbeddedSettingsControls.current
    if (showArr && pane != null) {
        EmbeddedAutomationConnections(state, viewModel)
        return
    }
    var showArrForm by remember { mutableStateOf(!isTvFocusMode) }
    var showSeerrApi by remember { mutableStateOf(!isTvFocusMode) }
    val arrFormFocus = remember { FocusRequester() }
    val seerrApiFocus = remember { FocusRequester() }
    var initialFocusApplied by remember(initialFocusRequester, attentionTarget) { mutableStateOf(false) }
    var wasBusy by remember { mutableStateOf(false) }
    var wasSeerrBusy by remember { mutableStateOf(false) }
    var seerrStorageMode by remember { mutableStateOf(IntegrationStorageMode.DEVICE_ONLY) }

    // A TV sub-page must own the remote Back button. Relying only on the
    // focusable arrow left users trapped when focus was further down the form.
    BackHandler(enabled = isTvFocusMode && !embedded && pendingRemoval == null, onBack = onBack)

    LaunchedEffect(authUser) {
        val hasSavedKey = secretStore.get(IntegrationSecretKey.SEERR_API_KEY).isNullOrBlank().not()
        seerrStorageMode = if (hasSavedKey) {
            secretStore.getStorageMode(IntegrationSecretKey.SEERR_API_KEY)
        } else if (authUser != null) {
            IntegrationStorageMode.ACCOUNT
        } else {
            IntegrationStorageMode.DEVICE_ONLY
        }
    }

    LaunchedEffect(initialFocusRequester, attentionTarget, attentionInstance?.id) {
        if (embedded || initialFocusApplied) return@LaunchedEffect
        (if (isTvFocusMode && showArr && attentionInstance != null) attentionArrFocusRequester else initialFocusRequester)?.let { requester ->
            delay(120)
            initialFocusApplied = runCatching { requester.requestFocus() }.isSuccess
        }
    }

    LaunchedEffect(showArrForm) {
        if (isTvFocusMode && showArrForm) {
            delay(80)
            runCatching { arrFormFocus.requestFocus() }
        }
    }

    LaunchedEffect(showSeerrApi) {
        if (isTvFocusMode && showSeerrApi) {
            delay(80)
            runCatching { seerrApiFocus.requestFocus() }
        }
    }

    LaunchedEffect(state.isBusy) {
        if (isTvFocusMode && wasBusy && !state.isBusy) {
            delay(80)
            runCatching { saveFocusRequester.requestFocus() }
        }
        wasBusy = state.isBusy
    }

    LaunchedEffect(settingsState.seerrLoading) {
        if (isTvFocusMode && wasSeerrBusy && !settingsState.seerrLoading) {
            delay(80)
            runCatching { seerrSaveFocusRequester.requestFocus() }
        }
        wasSeerrBusy = settingsState.seerrLoading
    }

    Box(
        modifier = Modifier.fillMaxSize().then(
            if (embedded && initialFocusRequester != null) {
                Modifier.onFocusChanged { if (it.hasFocus) onEmbeddedFocus?.invoke(initialFocusRequester) }.focusGroup()
            } else {
                Modifier.background(MaterialTheme.colorScheme.background)
            },
        ),
        contentAlignment = if (embedded) Alignment.TopStart else Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .then(if (isTvFocusMode && pane == null) Modifier.widthIn(max = 760.dp) else Modifier)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .then(if (pane != null && embedded) Modifier.padding(bottom = 40.dp)
                    else if (embedded) Modifier.padding(start = 4.dp, end = 8.dp, bottom = 24.dp)
                    else Modifier.padding(horizontal = 24.dp, vertical = if (isTvFocusMode) 30.dp else 18.dp)),
            verticalArrangement = Arrangement.spacedBy(if (pane != null) 4.dp else 12.dp),
        ) {
            if (!embedded) Row(
                modifier = if (isTvFocusMode) Modifier.focusGroup() else Modifier,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                com.torve.android.ui.components.BackButton(onClick = onBack, modifier = if (isTvFocusMode) {
                        Modifier
                            .focusRequester(tvBackFocusRequester)
                            .focusProperties {
                                right = initialFocusRequester
                                down = initialFocusRequester
                            }
                    } else {
                        Modifier
                    })
                Column(Modifier.weight(1f)) {
                    val title = when {
                        !isTvFocusMode -> "Media automation"
                        showSeerr -> "Seerr requests"
                        else -> "*Arr connections"
                    }
                    Text(localizedUiText(title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    if (isTvFocusMode && showArr) {
                        Text(
                            localizedUiText("Manage Sonarr, Radarr, Prowlarr, Bazarr and Tdarr. For movie and show requests, use Seerr."),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }

            if (showSeerr) {
                guestOwner?.let { owner ->
                    SeerrRequestSites(
                        owner = owner,
                        settings = settingsState,
                        onSave = settingsViewModel::saveSeerrRequestSite,
                        onUpdate = settingsViewModel::updateSeerrRequestSite,
                        onLink = settingsViewModel::setSeerrRequestSiteLink,
                        urlFieldModifier = if (initialFocusRequester != null && pane == null) {
                            Modifier.focusRequester(initialFocusRequester).focusProperties { if (!embedded) up = tvBackFocusRequester }
                        } else Modifier,
                    )
                }

                if (pane != null) {
                    if (guestOwner != null) {
                        SettingsPaneAction(
                            if (showSeerrApi) "Hide Seerr API settings" else "Seerr administrator setup",
                            detail = localizedUiText(if (settingsState.seerrConnected) "Connected" else "For administrators using their Seerr instance API key."),
                            navigates = !showSeerrApi,
                        ) { showSeerrApi = !showSeerrApi }
                    }
                    if (showSeerrApi || guestOwner == null) {
                        attentionMessage?.let { ProviderAttentionMessage(it) }
                        SettingsPaneField(settingsState.seerrServerUrl, settingsViewModel::setSeerrServerUrl, "Seerr server URL",
                            modifier = Modifier.focusRequester(seerrApiFocus))
                        SettingsPaneField(settingsState.seerrApiKey, settingsViewModel::updateSeerrApiKeyInput, "Seerr API key", secure = true)
                        if (settingsState.seerrServerUrl.contains("localhost", ignoreCase = true) ||
                            settingsState.seerrServerUrl.contains("127.0.0.1")) {
                            Text(localizedUiText("Use the server computer's LAN address. localhost points back to this Fire TV."),
                                color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 18.dp))
                        }
                        val storage = buildList {
                            if (authUser != null) add(IntegrationStorageMode.ACCOUNT.name to "Sync with my account")
                            add(IntegrationStorageMode.DEVICE_ONLY.name to "Only on this device")
                        }
                        pane.Choice("Where should this Seerr setup be kept?", storage.firstOrNull { it.first == seerrStorageMode.name }
                            ?.second ?: storage.last().second, seerrStorageMode.name, storage) {
                            seerrStorageMode = IntegrationStorageMode.valueOf(it)
                        }
                        SettingsPaneAction(if (settingsState.seerrLoading) "Testing connection…" else "Save and test Seerr API",
                            enabled = !settingsState.seerrLoading && settingsState.seerrServerUrl.isNotBlank() && settingsState.seerrApiKey.isNotBlank(),
                            modifier = Modifier.focusRequester(seerrSaveFocusRequester),
                        ) { settingsViewModel.saveAndTestSeerrConnection(seerrStorageMode) }
                        if (settingsState.seerrConnected) SettingsPaneAction("Disconnect", onClick = settingsViewModel::disconnectSeerr)
                        val status = settingsState.seerrStatusMessage ?: if (settingsState.seerrConnected)
                            "Connected · Download to library is enabled on title pages" else null
                        status?.let { Text(localizedUiText(it), Modifier.padding(horizontal = 18.dp),
                            color = if (settingsState.seerrConnected) Emerald else MaterialTheme.colorScheme.error) }
                    }
                } else {
                if (isTvFocusMode && guestOwner != null) {
                    OutlinedButton(onClick = { showSeerrApi = !showSeerrApi }) {
                        val label = when {
                            showSeerrApi -> "Hide Seerr API settings"
                            settingsState.seerrConnected -> "Manage Seerr API connection"
                            else -> "Seerr administrator setup"
                        }
                        Text(localizedUiText(label))
                    }
                }
                if (showSeerrApi || guestOwner == null) Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(localizedUiText("Seerr API connection"), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        if (attentionTarget == "seerr" && attentionMessage != null) {
                            ProviderAttentionMessage(attentionMessage)
                        }
                        Text(
                            localizedUiText("For administrators using their Seerr instance API key."),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        OutlinedTextField(
                            value = settingsState.seerrServerUrl,
                            onValueChange = settingsViewModel::setSeerrServerUrl,
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (isTvFocusMode) {
                                        Modifier
                                            .focusRequester(if (guestOwner == null) initialFocusRequester!! else seerrApiFocus)
                                            .focusProperties { if (!embedded) up = tvBackFocusRequester }
                                    } else {
                                        Modifier
                                    },
                                ),
                            label = { Text(localizedUiText("Seerr server URL")) },
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = settingsState.seerrApiKey,
                            onValueChange = settingsViewModel::updateSeerrApiKeyInput,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(localizedUiText("Seerr API key")) },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                        )
                        if (
                            settingsState.seerrServerUrl.contains("localhost", ignoreCase = true) ||
                            settingsState.seerrServerUrl.contains("127.0.0.1")
                        ) {
                            Text(
                                localizedUiText("Use the server computer's LAN address. localhost points back to this Fire TV."),
                                color = Ruby,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Text(localizedUiText("Where should this Seerr setup be kept?"), color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
                        Row(
                            modifier = Modifier.fillMaxWidth().focusGroup().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = { seerrStorageMode = IntegrationStorageMode.ACCOUNT },
                                enabled = authUser != null,
                                colors = adminConnectionChoiceButtonColors(seerrStorageMode == IntegrationStorageMode.ACCOUNT),
                            ) { Text(localizedUiText("Sync with my account")) }
                            OutlinedButton(
                                onClick = { seerrStorageMode = IntegrationStorageMode.DEVICE_ONLY },
                                colors = adminConnectionChoiceButtonColors(seerrStorageMode == IntegrationStorageMode.DEVICE_ONLY),
                            ) { Text(localizedUiText("Only on this device")) }
                        }
                        Text(
                            localizedUiText(when {
                                seerrStorageMode == IntegrationStorageMode.ACCOUNT ->
                                    "The URL and API key are encrypted in your Torve account and restored on your other devices."
                                authUser == null ->
                                    "Sign in to Torve to sync this connection, or keep it only on this Fire TV."
                                else ->
                                    "The URL and API key stay only on this Fire TV."
                            }),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(modifier = Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { settingsViewModel.saveAndTestSeerrConnection(seerrStorageMode) },
                                modifier = if (isTvFocusMode) Modifier.focusRequester(seerrSaveFocusRequester) else Modifier,
                                enabled = !settingsState.seerrLoading &&
                                    settingsState.seerrServerUrl.isNotBlank() &&
                                    settingsState.seerrApiKey.isNotBlank(),
                                colors = adminConnectionButtonColors(),
                            ) {
                                if (settingsState.seerrLoading) {
                                    CircularProgressIndicator(Modifier.size(18.dp), color = Obsidian, strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(localizedUiText(if (isTvFocusMode) "Save and test Seerr API" else "Save and test"))
                            }
                            if (settingsState.seerrConnected) {
                                OutlinedButton(onClick = settingsViewModel::disconnectSeerr) {
                                    Text(localizedUiText("Disconnect"), color = Ruby)
                                }
                            }
                        }
                        settingsState.seerrStatusMessage?.let { message ->
                            Text(localizedUiText(message), color = if (settingsState.seerrConnected) Emerald else Ruby)
                        }
                        if (settingsState.seerrConnected && settingsState.seerrStatusMessage == null) {
                            Text(localizedUiText("Connected · Download to library is enabled on title pages"), color = Emerald)
                        }
                    }
                }
                }

            }

            if (showArr) {
                if (isTvFocusMode) {
                    if (state.instances.isEmpty()) {
                        Text(localizedUiText("No *Arr connections saved"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (!showArrForm) {
                        Button(
                            onClick = { showArrForm = true },
                            modifier = if (embedded || attentionInstance == null) Modifier.focusRequester(initialFocusRequester!!) else Modifier,
                            colors = adminConnectionButtonColors(),
                        ) { Text(localizedUiText("Add *Arr connection")) }
                        state.message?.let { Text(localizedUiText(it), color = Emerald) }
                    }
                }
                if (state.instances.any { it.storageMode == IntegrationStorageMode.DEVICE_ONLY }) {
                    OutlinedButton(
                        onClick = viewModel::syncAllWithAccount,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !state.isBusy,
                        colors = adminConnectionChoiceButtonColors(false),
                    ) {
                        Text(localizedUiText("Sync all existing connections with my account"))
                    }
                }

                if (attentionTarget == "automation" && attentionMessage != null) {
                    ProviderAttentionMessage(attentionMessage)
                }
                state.instances.forEachIndexed { index, instance ->
                    key(instance.id) {
                        Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().focusGroup().padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(instance.name, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                                Text("${serviceLabel(instance.serviceType)} · ${instance.serverUrl}", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                                Text(
                                    localizedUiText(if (instance.storageMode == IntegrationStorageMode.ACCOUNT) "Restores with your Torve account" else "This device only"),
                                    color = if (instance.storageMode == IntegrationStorageMode.ACCOUNT) Amber else Silver,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                            OutlinedButton(
                                onClick = { viewModel.edit(instance); showArrForm = true },
                                modifier = if (isTvFocusMode && instance.id == attentionInstance?.id) {
                                    Modifier.focusRequester(attentionArrFocusRequester)
                                } else Modifier,
                            ) { Text(localizedUiText("Edit"), color = Amber) }
                            Spacer(Modifier.width(8.dp))
                            OutlinedButton(onClick = { pendingRemoval = instance }) { Text(localizedUiText("Remove"), color = Ruby) }
                        }
                        }
                    }
                }

                if (showArrForm) key("connection-form") {
                    Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.86f)),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(localizedUiText(if (state.editingId == null) "Add connection" else "Edit connection"), color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                        Row(
                            modifier = Modifier.fillMaxWidth().focusGroup().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AutomationServiceType.entries.forEachIndexed { index, type ->
                                OutlinedButton(
                                    onClick = { viewModel.selectService(type) },
                                    modifier = if (isTvFocusMode && index == 0) Modifier.focusRequester(arrFormFocus) else Modifier,
                                    colors = adminConnectionChoiceButtonColors(state.serviceType == type),
                                ) { Text(serviceLabel(type)) }
                            }
                        }
                        OutlinedTextField(
                            value = state.name,
                            onValueChange = viewModel::updateName,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(localizedUiText(if (isTvFocusMode) "Connection name (optional)" else "Connection name")) },
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = state.serverUrl,
                            onValueChange = viewModel::updateServerUrl,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(localizedUiText("Server URL, including http(s) and port")) },
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = state.apiKey,
                            onValueChange = viewModel::updateApiKey,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(localizedUiText(if (state.serviceType == AutomationServiceType.TDARR) "Optional API key" else "API key")) },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                        )
                        Text(localizedUiText("Where should this setup be kept?"), color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
                        Row(
                            modifier = Modifier.fillMaxWidth().focusGroup().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = { viewModel.selectStorageMode(IntegrationStorageMode.ACCOUNT) },
                                colors = adminConnectionChoiceButtonColors(state.storageMode == IntegrationStorageMode.ACCOUNT),
                            ) { Text(localizedUiText("Sync with my account")) }
                            OutlinedButton(
                                onClick = { viewModel.selectStorageMode(IntegrationStorageMode.DEVICE_ONLY) },
                                colors = adminConnectionChoiceButtonColors(state.storageMode == IntegrationStorageMode.DEVICE_ONLY),
                            ) { Text(localizedUiText("Only on this device")) }
                        }
                        Text(
                            localizedUiText(if (state.storageMode == IntegrationStorageMode.ACCOUNT) {
                                "The URL and API key are encrypted in your Torve account and restored on your other signed-in devices."
                            } else {
                                "The URL and API key stay on this device and are not sent to Torve."
                            }),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (state.serviceType == AutomationServiceType.SONARR || state.serviceType == AutomationServiceType.RADARR) {
                            Row(
                                modifier = Modifier.fillMaxWidth().focusGroup().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                AutomationInstanceRole.entries.forEach { role ->
                                    val label = if (role == AutomationInstanceRole.UHD) "4K" else "Standard"
                                    OutlinedButton(
                                        onClick = { viewModel.selectRole(role) },
                                        colors = adminConnectionChoiceButtonColors(state.role == role),
                                    ) { Text(localizedUiText(label)) }
                                }
                            }
                            OutlinedButton(
                                onClick = { viewModel.setDefault(!state.isDefault) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Checkbox(checked = state.isDefault, onCheckedChange = null)
                                Text(localizedUiText("Default for this quality role"), color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                        Row(modifier = Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { if (!state.isBusy) viewModel.saveAndTest() },
                                modifier = if (isTvFocusMode) Modifier.focusRequester(saveFocusRequester) else Modifier,
                                enabled = isTvFocusMode || !state.isBusy,
                                colors = adminConnectionButtonColors(),
                            ) {
                                if (state.isBusy) {
                                    CircularProgressIndicator(Modifier.size(18.dp), color = Obsidian, strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(localizedUiText("Save and test"))
                            }
                            if (isTvFocusMode || state.editingId != null) {
                                OutlinedButton(onClick = {
                                    viewModel.cancelEdit()
                                    if (isTvFocusMode) showArrForm = false
                                }) { Text(localizedUiText("Cancel"), color = MaterialTheme.colorScheme.onSurface) }
                            }
                        }
                        state.message?.let { Text(localizedUiText(it), color = Emerald) }
                        state.error?.let { Text(localizedUiText(it), color = Ruby) }
                    }
                    }
                }
            }
            Spacer(Modifier.height(32.dp))
        }

    }

    pendingRemoval?.let { instance ->
        AlertDialog(
            onDismissRequest = { pendingRemoval = null },
            title = { Text(localizedUiText("Remove ${instance.name}?")) },
            text = {
                Text(
                    localizedUiText(if (instance.storageMode == IntegrationStorageMode.ACCOUNT) {
                        "This removes the connection from your Torve account and all devices after their next refresh."
                    } else {
                        "The connection metadata and encrypted API key will be deleted from this device."
                    }),
                )
            },
            dismissButton = { TextButton(onClick = { pendingRemoval = null }) { Text(localizedUiText("Cancel")) } },
            confirmButton = {
                TextButton(onClick = {
                    pendingRemoval = null
                    viewModel.remove(instance)
                }) { Text(localizedUiText("Remove"), color = Ruby) }
            },
        )
    }
}

@Composable
private fun ProviderAttentionMessage(message: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(Ruby, CircleShape))
        Text(localizedUiText(message), color = Ruby, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun adminConnectionButtonColors() = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Obsidian)

@Composable
private fun adminConnectionChoiceButtonColors(selected: Boolean) = ButtonDefaults.outlinedButtonColors(
    containerColor = if (selected) Amber else androidx.compose.ui.graphics.Color.Transparent,
    contentColor = if (selected) Obsidian else Snow,
)

internal fun serviceLabel(type: AutomationServiceType): String =
    type.name.lowercase().replaceFirstChar { it.uppercase() }
