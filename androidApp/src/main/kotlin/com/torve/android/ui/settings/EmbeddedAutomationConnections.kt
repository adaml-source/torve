package com.torve.android.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.torve.android.ui.community.LocalEmbeddedSettingsControls
import com.torve.android.ui.community.SettingsPaneAction
import com.torve.android.ui.community.SettingsPaneField
import com.torve.android.ui.community.parityLabel
import com.torve.domain.integrations.AutomationInstance
import com.torve.domain.integrations.AutomationInstanceRole
import com.torve.domain.integrations.AutomationServiceType
import com.torve.domain.integrations.IntegrationStorageMode
import com.torve.presentation.integrations.AutomationSettingsUiState
import com.torve.presentation.integrations.AutomationSettingsViewModel

@Composable
internal fun EmbeddedAutomationConnections(state: AutomationSettingsUiState, model: AutomationSettingsViewModel) {
    val pane = checkNotNull(LocalEmbeddedSettingsControls.current)
    val add = remember { FocusRequester() }
    val service = remember { FocusRequester() }
    var origin by remember { mutableStateOf<FocusRequester?>(null) }
    var restore by remember { mutableStateOf<FocusRequester?>(null) }
    var editorOpen by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var removal by remember { mutableStateOf<AutomationInstance?>(null) }

    fun closeEditor() {
        // Move focus while the editor's focused row is still attached.
        runCatching { add.requestFocus() }
        editorOpen = false
        restore = origin ?: add
        origin = null
    }
    fun cancelEditor() {
        if (!state.isBusy) {
            model.cancelEdit()
            closeEditor()
        }
    }
    BackHandler(enabled = editorOpen && removal == null, onBack = ::cancelEditor)
    LaunchedEffect(editorOpen, restore) {
        withFrameNanos { }
        if (editorOpen) runCatching { service.requestFocus() }
        else restore?.let { target ->
            if (runCatching { target.requestFocus() }.isFailure) runCatching { add.requestFocus() }
            restore = null
        }
    }
    LaunchedEffect(state.isBusy, state.error, state.message) {
        if (saving && !state.isBusy && (state.error != null || state.message != null)) {
            saving = false
            if (state.error == null) closeEditor()
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SettingsPaneAction(
            if (!editorOpen) "Add *Arr connection" else if (state.editingId == null) "New *Arr connection" else "Edit connection",
            if (!editorOpen && state.instances.isEmpty()) "No *Arr connections saved" else null,
            modifier = Modifier.focusRequester(add).testTag("settings.arr.add"),
            navigates = !editorOpen,
        ) {
            if (editorOpen) service.requestFocus()
            else if (!state.isBusy) {
                model.cancelEdit()
                origin = add
                editorOpen = true
            }
        }
        if (editorOpen) {
            pane.Choice("Service", serviceLabel(state.serviceType), state.serviceType.name,
                AutomationServiceType.entries.map { it.name to serviceLabel(it) }, !state.isBusy,
                Modifier.focusRequester(service).testTag("settings.arr.service")) { model.selectService(AutomationServiceType.valueOf(it)) }
            SettingsPaneField(state.serverUrl, model::updateServerUrl, "Server URL", enabled = !state.isBusy,
                modifier = Modifier.testTag("settings.arr.server"))
            SettingsPaneField(state.apiKey, model::updateApiKey,
                if (state.serviceType == AutomationServiceType.TDARR) "Optional API key" else "API key", secure = true, enabled = !state.isBusy)
            SettingsPaneField(state.name, model::updateName, "Connection name (optional)", enabled = !state.isBusy)
            val storage = listOf(IntegrationStorageMode.ACCOUNT.name to "Sync with my account",
                IntegrationStorageMode.DEVICE_ONLY.name to "Only on this device")
            pane.Choice("Store connection", storage.first { it.first == state.storageMode.name }.second,
                state.storageMode.name, storage, !state.isBusy) { model.selectStorageMode(IntegrationStorageMode.valueOf(it)) }
            if (state.serviceType == AutomationServiceType.SONARR || state.serviceType == AutomationServiceType.RADARR) {
                val roles = AutomationInstanceRole.entries.map { it.name to if (it == AutomationInstanceRole.UHD) "4K" else "Standard" }
                pane.Choice("Quality role", roles.first { it.first == state.role.name }.second, state.role.name, roles,
                    !state.isBusy) { model.selectRole(AutomationInstanceRole.valueOf(it)) }
                SettingsPaneAction("Default for this quality role", if (state.isDefault) "On" else "Off", enabled = !state.isBusy) {
                    model.setDefault(!state.isDefault)
                }
            }
            SettingsPaneAction(if (state.isBusy) "Testing connection…" else "Save and test", enabled = !state.isBusy) {
                saving = true
                model.saveAndTest()
            }
            SettingsPaneAction("Cancel", enabled = !state.isBusy, onClick = ::cancelEditor)
            val edited = state.instances.firstOrNull { it.id == state.editingId }
            if (edited != null) SettingsPaneAction("Remove connection", enabled = !state.isBusy, navigates = true) { removal = edited }
        }
        if (state.isBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.error?.let { Text(parityLabel(it), Modifier.padding(horizontal = 18.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.error) }
        state.message?.let { Text(parityLabel(it), Modifier.padding(horizontal = 18.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }

        if (state.instances.isNotEmpty()) {
            Text(parityLabel("Saved connections"), Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.titleMedium)
            for (instance in state.instances) key(instance.id) {
                val row = remember { FocusRequester() }
                val storage = parityLabel(if (instance.storageMode == IntegrationStorageMode.ACCOUNT)
                    "Restores with your Torve account" else "This device only")
                SettingsPaneAction(instance.name, "${serviceLabel(instance.serviceType)} · ${instance.serverUrl}\n$storage",
                    modifier = Modifier.focusRequester(row), navigates = true) {
                    if (!state.isBusy && !editorOpen) {
                        model.edit(instance)
                        origin = row
                        editorOpen = true
                    }
                }
            }
            if (state.instances.any { it.storageMode == IntegrationStorageMode.DEVICE_ONLY }) {
                SettingsPaneAction("Sync all existing connections with my account", enabled = !state.isBusy && !editorOpen,
                    onClick = model::syncAllWithAccount)
            }
        }
    }

    removal?.let { instance ->
        AlertDialog(onDismissRequest = { removal = null }, title = { Text(parityLabel("Remove ${instance.name}?")) },
            text = { Text(parityLabel(if (instance.storageMode == IntegrationStorageMode.ACCOUNT)
                "This removes the connection from your Torve account and all devices after their next refresh."
            else "The connection metadata and encrypted API key will be deleted from this device.")) },
            dismissButton = { TextButton(onClick = { removal = null }) { Text(parityLabel("Cancel")) } },
            confirmButton = { TextButton(onClick = {
                removal = null
                origin = add
                closeEditor()
                model.remove(instance)
            }) { Text(parityLabel("Remove")) } })
    }
}
