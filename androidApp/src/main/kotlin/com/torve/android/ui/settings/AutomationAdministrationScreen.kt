package com.torve.android.ui.settings

import com.torve.android.ui.community.parityLabel as localizedUiText

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.torve.android.ui.theme.Amber
import com.torve.android.ui.theme.Emerald
import com.torve.android.ui.theme.Gunmetal
import com.torve.android.ui.theme.Obsidian
import com.torve.android.ui.theme.Ruby
import com.torve.android.ui.theme.Silver
import com.torve.android.ui.theme.Snow
import com.torve.domain.integrations.AutomationCapability
import com.torve.domain.integrations.AutomationIndexer
import com.torve.domain.integrations.AutomationIndexerCreateRequest
import com.torve.domain.integrations.AutomationIndexerProtocol
import com.torve.domain.integrations.AutomationLibraryItem
import com.torve.domain.integrations.AutomationQueueItem
import com.torve.domain.integrations.AutomationRelease
import com.torve.domain.integrations.AutomationSubtitleCandidate
import com.torve.domain.integrations.AutomationSubtitleTarget
import com.torve.domain.integrations.TdarrRunAutomationRequest
import com.torve.domain.integrations.TdarrJob
import com.torve.domain.integrations.TdarrJobAction
import com.torve.domain.integrations.TdarrJobActionRequest
import com.torve.domain.integrations.TdarrScanRequest
import com.torve.domain.integrations.TdarrWorkerAction
import com.torve.domain.integrations.TdarrWorkerLimitChange
import com.torve.domain.integrations.TdarrWorkerLimitRequest
import com.torve.presentation.integrations.AutomationAdminSection
import com.torve.presentation.integrations.AutomationAdministrationUiState
import com.torve.presentation.integrations.AutomationAdministrationViewModel
import com.torve.presentation.integrations.primaryActionLabel
import com.torve.presentation.integrations.statusParts
import com.torve.presentation.integrations.AutomationConfirmationKind
import kotlinx.coroutines.delay
import org.koin.compose.koinInject

@Composable
fun AutomationAdministrationScreen(
    onBack: () -> Unit,
    onManageConnections: () -> Unit = onBack,
    initialFocusRequester: FocusRequester? = null,
    viewModel: AutomationAdministrationViewModel = koinInject(),
    embedded: Boolean = false,
    onEmbeddedFocus: ((FocusRequester) -> Unit)? = null,
) {
    val state by viewModel.state.collectAsState()
    var profileIndex by remember { mutableIntStateOf(0) }
    var rootIndex by remember { mutableIntStateOf(0) }
    val tvBackFocusRequester = remember { FocusRequester() }
    val tvRefreshFocusRequester = remember { FocusRequester() }
    val tvContentFocusRequester = remember { FocusRequester() }
    val isTvFocusMode = initialFocusRequester != null
    val pane = com.torve.android.ui.community.LocalEmbeddedSettingsControls.current
    val standalonePhone = !isTvFocusMode && !embedded && pane == null

    // Always let one remote Back press leave this TV-only administration page.
    BackHandler(enabled = isTvFocusMode && !embedded, onBack = onBack)

    LaunchedEffect(state.selectedInstanceId, state.qualityProfiles.size, state.rootFolders.size) {
        profileIndex = profileIndex.coerceIn(0, (state.qualityProfiles.size - 1).coerceAtLeast(0))
        rootIndex = rootIndex.coerceIn(0, (state.rootFolders.size - 1).coerceAtLeast(0))
    }

    LaunchedEffect(initialFocusRequester, embedded) {
        if (embedded) return@LaunchedEffect
        initialFocusRequester?.let { requester ->
            delay(120)
            runCatching { requester.requestFocus() }
        }
    }

    @Composable fun Title(modifier: Modifier) {
        Column(modifier) {
            Text(localizedUiText("*Arr media automation"), color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(localizedUiText("Sonarr, Radarr, Prowlarr, Bazarr and Tdarr"),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .then(if (pane != null) Modifier else if (embedded && initialFocusRequester != null) {
                Modifier.onFocusChanged { if (it.hasFocus) onEmbeddedFocus?.invoke(initialFocusRequester) }.focusGroup()
            } else Modifier.background(MaterialTheme.colorScheme.background))
            .then(if (standalonePhone) Modifier.statusBarsPadding().imePadding() else Modifier)
            .verticalScroll(rememberScrollState())
            .then(if (pane != null) Modifier.padding(bottom = 40.dp)
                else if (embedded) Modifier.padding(start = 4.dp, end = 8.dp, bottom = 24.dp)
                else if (standalonePhone) Modifier.padding(start = 20.dp, top = 8.dp, end = 20.dp, bottom = 16.dp)
                else Modifier.padding(horizontal = 20.dp, vertical = 16.dp)),
        verticalArrangement = Arrangement.spacedBy(if (pane != null) 4.dp else 12.dp),
    ) {
        if (standalonePhone) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                com.torve.android.ui.components.BackButton(onClick = onBack)
                Title(Modifier.weight(1f))
            }
        }
        if (pane != null) {
            pane.Action("Connections", if (state.instances.isEmpty()) "No *Arr connections saved" else "Manage *Arr connections",
                true, Modifier, true, onManageConnections)
            if (state.instances.isNotEmpty()) {
                pane.Action("Refresh", if (state.isRefreshing) "Refreshing…" else null,
                    !state.isRefreshing, Modifier, false, viewModel::refresh)
            }
        } else Row(
            modifier = if (isTvFocusMode) Modifier.focusGroup() else Modifier,
            horizontalArrangement = if (standalonePhone) Arrangement.spacedBy(8.dp) else Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!embedded && isTvFocusMode) {
                com.torve.android.ui.components.BackButton(onClick = onBack, modifier = Modifier
                        .focusRequester(tvBackFocusRequester)
                        .focusProperties {
                            right = initialFocusRequester
                            down = tvContentFocusRequester
                        }
                )
                Title(Modifier.weight(1f))
            }
            OutlinedButton(
                onClick = onManageConnections,
                modifier = initialFocusRequester
                    ?.let {
                        Modifier
                            .focusRequester(it)
                            .focusProperties {
                                if (!embedded) left = tvBackFocusRequester
                                right = tvRefreshFocusRequester
                                down = tvContentFocusRequester
                            }
                    }
                    ?: if (standalonePhone) Modifier.weight(1f) else Modifier,
            ) {
                Text(localizedUiText("Connections"), color = MaterialTheme.colorScheme.onSurface)
            }
            IconButton(
                onClick = viewModel::refresh,
                enabled = !state.isRefreshing,
                modifier = if (isTvFocusMode) {
                    Modifier
                        .focusRequester(tvRefreshFocusRequester)
                        .focusProperties {
                            left = initialFocusRequester
                            down = tvContentFocusRequester
                        }
                } else {
                    Modifier
                },
            ) {
                val accent = if (standalonePhone) MaterialTheme.colorScheme.primary else Amber
                if (state.isRefreshing) {
                    CircularProgressIndicator(Modifier.size(22.dp), color = accent, strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = localizedUiText("Refresh"), tint = accent)
                }
            }
        }

        if (state.instances.isEmpty()) {
            if (pane == null) AdminCard {
                Text(localizedUiText("No *Arr or media automation services are configured on this device."), color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = onManageConnections,
                    modifier = if (isTvFocusMode) {
                        Modifier
                            .focusRequester(tvContentFocusRequester)
                            .focusProperties { up = initialFocusRequester }
                    } else {
                        Modifier
                    },
                    colors = adminButtonColors(),
                ) { Text(localizedUiText("Add connection")) }
            }
        } else {
            val sections = supportedSections(state)
            if (pane != null) {
                val selected = state.instances.firstOrNull { it.id == state.selectedInstanceId }
                pane.Choice("Service", selected?.name.orEmpty(), state.selectedInstanceId.orEmpty(),
                    state.instances.map { it.id to it.name }) { viewModel.selectInstance(it) }
                if (sections.size > 1) pane.Choice("Section", state.section.name.lowercase().replaceFirstChar(Char::uppercase),
                    state.section.name, sections.map { it.name to it.name.lowercase().replaceFirstChar(Char::uppercase) }) {
                    viewModel.selectSection(AutomationAdminSection.valueOf(it))
                }
            } else {
            Text(localizedUiText("Service"), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier.fillMaxWidth().focusGroup().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.instances.forEachIndexed { index, instance ->
                    val selected = state.selectedInstanceId == instance.id
                    val serviceModifier = if (isTvFocusMode && index == 0) {
                        Modifier.focusRequester(tvContentFocusRequester)
                    } else {
                        Modifier
                    }
                    OutlinedButton(
                        onClick = { viewModel.selectInstance(instance.id) },
                        modifier = serviceModifier,
                        colors = adminChoiceButtonColors(selected),
                    ) {
                        Text(instance.name)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().focusGroup().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                sections.forEach { section ->
                    val label = section.name.lowercase().replaceFirstChar(Char::uppercase)
                    OutlinedButton(
                        onClick = { viewModel.selectSection(section) },
                        colors = adminChoiceButtonColors(state.section == section),
                    ) { Text(localizedUiText(label)) }
                }
            }
            }

            state.busyAction?.let { action ->
                AdminStatus(action, Amber, showSpinner = true)
            }
            state.message?.let { AdminStatus(it, Emerald) }
            state.error?.let { AdminStatus(it, Ruby) }

            when (state.section) {
                AutomationAdminSection.LIBRARY -> LibraryAdmin(
                    state = state,
                    viewModel = viewModel,
                    profileIndex = profileIndex,
                    rootIndex = rootIndex,
                    onNextProfile = { if (state.qualityProfiles.isNotEmpty()) profileIndex = (profileIndex + 1) % state.qualityProfiles.size },
                    onNextRoot = { if (state.rootFolders.isNotEmpty()) rootIndex = (rootIndex + 1) % state.rootFolders.size },
                )
                AutomationAdminSection.RELEASES -> ReleaseAdmin(state.releases, viewModel)
                AutomationAdminSection.QUEUE -> QueueAdmin(state.queue, viewModel)
                AutomationAdminSection.INDEXERS -> IndexerAdmin(state.indexers, viewModel)
                AutomationAdminSection.SUBTITLES -> SubtitleAdmin(state, viewModel)
                AutomationAdminSection.TDARR -> TdarrAdmin(state, viewModel)
            }
        }
        Spacer(Modifier.height(36.dp))
    }

    state.pendingConfirmation?.let { confirmation ->
        AlertDialog(
            onDismissRequest = viewModel::dismissConfirmation,
            title = { Text(confirmation.title) },
            text = { Text(confirmation.description) },
            dismissButton = {
                TextButton(onClick = viewModel::dismissConfirmation) { Text(localizedUiText("Cancel")) }
            },
            confirmButton = {
                Row {
                    if (confirmation.kind == AutomationConfirmationKind.REMOVE_QUEUE_ITEM) {
                        TextButton(onClick = { viewModel.confirmPendingAction(blocklistAndSearchAgain = true) }) {
                            Text(localizedUiText("Blocklist & search"), color = Amber)
                        }
                    }
                    TextButton(onClick = { viewModel.confirmPendingAction() }) {
                        Text(localizedUiText("Confirm"), color = Ruby)
                    }
                }
            },
        )
    }
}

@Composable
private fun LibraryAdmin(
    state: AutomationAdministrationUiState,
    viewModel: AutomationAdministrationViewModel,
    profileIndex: Int,
    rootIndex: Int,
    onNextProfile: () -> Unit,
    onNextRoot: () -> Unit,
) {
    AdminCard {
        Text(localizedUiText("Add a title"), color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
        Text(localizedUiText("Lookup does not add anything until you select Add."), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = state.searchQuery,
            onValueChange = viewModel::updateSearchQuery,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(localizedUiText("Movie or series")) },
            singleLine = true,
        )
        Spacer(Modifier.height(8.dp))
        Button(onClick = viewModel::lookupMedia, enabled = state.busyAction == null, colors = adminButtonColors()) {
            Text(localizedUiText("Search"))
        }
        if (state.lookupResults.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = onNextProfile, modifier = Modifier.fillMaxWidth()) {
                Text(localizedUiText("Quality: ${state.qualityProfiles.getOrNull(profileIndex)?.name ?: "Not available"}"), color = MaterialTheme.colorScheme.onSurface)
            }
            OutlinedButton(onClick = onNextRoot, modifier = Modifier.fillMaxWidth()) {
                Text(
                    localizedUiText("Folder: ${state.rootFolders.getOrNull(rootIndex)?.path ?: "Not available"}"),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    state.lookupResults.forEach { item ->
        MediaAdminRow(item, "Add") {
            viewModel.addMedia(
                item,
                state.qualityProfiles.getOrNull(profileIndex)?.id ?: 0,
                state.rootFolders.getOrNull(rootIndex)?.path.orEmpty(),
            )
        }
    }
    if (state.library.isNotEmpty()) {
        Text(localizedUiText("Managed library (${state.library.size})"), color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
        state.library.forEach { item ->
            MediaAdminRow(item, item.primaryActionLabel()) { viewModel.activateLibraryItem(item) }
        }
    }
}

@Composable
private fun MediaAdminRow(item: AutomationLibraryItem, action: String, onClick: () -> Unit) {
    AdminCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.title, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                Text(
                    item.statusParts().joinToString(" · "),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            OutlinedButton(onClick = onClick) { Text(action, color = Amber) }
        }
    }
}

@Composable
private fun ReleaseAdmin(releases: List<AutomationRelease>, viewModel: AutomationAdministrationViewModel) {
    EmptyHint(releases.isEmpty(), localizedUiText("Choose Find releases from a managed movie."))
    releases.forEach { release ->
        AdminCard {
            Text(release.title, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                localizedUiText(listOfNotNull(release.quality, release.indexer, release.seeders?.let { "$it seeders" }, release.sizeBytes?.let(::formatBytes)).joinToString(" · ")),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
            if (release.rejections.isNotEmpty()) {
                Text(release.rejections.joinToString(" · "), color = Ruby, style = MaterialTheme.typography.bodySmall, maxLines = 2)
            }
            Spacer(Modifier.height(6.dp))
            Button(onClick = { viewModel.grabRelease(release) }, colors = adminButtonColors()) { Text(localizedUiText("Grab release")) }
        }
    }
}

@Composable
private fun QueueAdmin(queue: List<AutomationQueueItem>, viewModel: AutomationAdministrationViewModel) {
    EmptyHint(queue.isEmpty(), localizedUiText("The acquisition queue is empty."))
    queue.forEach { item -> QueueRow(item, viewModel) }
}

@Composable
private fun QueueRow(item: AutomationQueueItem, viewModel: AutomationAdministrationViewModel) {
    AdminCard {
        Text(item.title, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
        Text(
            listOfNotNull(item.status, item.progressPercent?.let { "${it.toInt()}%" }, item.timeLeft, item.errorMessage).joinToString(" · "),
            color = if (item.errorMessage == null) Silver else Ruby,
            style = MaterialTheme.typography.bodySmall,
        )
        Row(modifier = Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { viewModel.retryQueueItem(item) }) { Text(localizedUiText("Retry"), color = Amber) }
            OutlinedButton(onClick = { viewModel.requestRemoveQueueItem(item) }) { Text(localizedUiText("Remove"), color = Ruby) }
        }
    }
}

@Composable
private fun IndexerAdmin(indexers: List<AutomationIndexer>, viewModel: AutomationAdministrationViewModel) {
    var name by remember { mutableStateOf("") }
    var baseUrl by remember { mutableStateOf("") }
    var apiPath by remember { mutableStateOf("/api") }
    var apiKey by remember { mutableStateOf("") }
    var protocol by remember { mutableStateOf(AutomationIndexerProtocol.TORRENT) }
    AdminCard {
        Text(localizedUiText("Add generic indexer"), color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
        Text(localizedUiText("Supports Torznab torrent and Newznab usenet endpoints."), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Row(modifier = Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AutomationIndexerProtocol.entries.forEach { choice ->
                val label = if (choice == AutomationIndexerProtocol.TORRENT) "Torznab" else "Newznab"
                OutlinedButton(
                    onClick = { protocol = choice },
                    colors = adminChoiceButtonColors(protocol == choice),
                ) { Text(localizedUiText(label)) }
            }
        }
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(localizedUiText("Name")) }, singleLine = true)
        OutlinedTextField(baseUrl, { baseUrl = it }, Modifier.fillMaxWidth(), label = { Text(localizedUiText("Base URL")) }, singleLine = true)
        OutlinedTextField(apiPath, { apiPath = it }, Modifier.fillMaxWidth(), label = { Text(localizedUiText("API path")) }, singleLine = true)
        OutlinedTextField(
            apiKey,
            { apiKey = it },
            Modifier.fillMaxWidth(),
            label = { Text(localizedUiText("Indexer API key")) },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
        )
        Button(
            onClick = {
                viewModel.createIndexer(
                    AutomationIndexerCreateRequest(
                        name = name,
                        protocol = protocol,
                        baseUrl = baseUrl,
                        apiPath = apiPath,
                        apiKey = apiKey,
                    ),
                )
            },
            enabled = name.isNotBlank() && baseUrl.isNotBlank(),
            colors = adminButtonColors(),
        ) { Text(localizedUiText("Add and enable")) }
    }
    EmptyHint(indexers.isEmpty(), localizedUiText("No indexers are attached to this service."))
    indexers.forEach { indexer ->
        AdminCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(indexer.name, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                    Text(listOfNotNull(indexer.implementation, indexer.protocol, indexer.status).joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = indexer.enabled, onCheckedChange = { viewModel.setIndexerEnabled(indexer, it) })
            }
            Row(modifier = Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { viewModel.testIndexer(indexer) }) { Text(localizedUiText("Test"), color = Amber) }
                OutlinedButton(onClick = { viewModel.requestDeleteIndexer(indexer) }) { Text(localizedUiText("Delete"), color = Ruby) }
            }
        }
    }
}

@Composable
private fun SubtitleAdmin(state: AutomationAdministrationUiState, viewModel: AutomationAdministrationViewModel) {
    EmptyHint(state.wantedSubtitles.isEmpty(), localizedUiText("Bazarr has no wanted subtitles right now."))
    state.wantedSubtitles.forEach { target -> SubtitleTargetRow(target, viewModel) }
    val target = state.selectedSubtitleTarget
    if (target != null && state.subtitleCandidates.isNotEmpty()) {
        Text(localizedUiText("Candidates for ${target.title}"), color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
        state.subtitleCandidates.forEach { candidate -> SubtitleCandidateRow(target, candidate, viewModel) }
    }
}

@Composable
private fun SubtitleTargetRow(target: AutomationSubtitleTarget, viewModel: AutomationAdministrationViewModel) {
    AdminCard {
        Text(target.title, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
        Text(localizedUiText("Missing: ${target.missingLanguages.joinToString().ifBlank { "configured languages" }}"), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Row(modifier = Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { viewModel.searchSubtitles(target) }, colors = adminButtonColors()) { Text(localizedUiText("Interactive search")) }
            OutlinedButton(onClick = { viewModel.searchMissingSubtitle(target, target.missingLanguages.firstOrNull().orEmpty()) }) {
                Text(localizedUiText("Auto search"), color = Amber)
            }
        }
    }
}

@Composable
private fun SubtitleCandidateRow(
    target: AutomationSubtitleTarget,
    candidate: AutomationSubtitleCandidate,
    viewModel: AutomationAdministrationViewModel,
) {
    AdminCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${candidate.language} · ${candidate.provider}", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                Text(localizedUiText(listOfNotNull(candidate.score?.let { "Score ${it.toInt()}" }, candidate.release).joinToString(" · ")), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 2)
            }
            Button(onClick = { viewModel.downloadSubtitle(target, candidate) }, colors = adminButtonColors()) { Text(localizedUiText("Download")) }
        }
    }
}

@Composable
private fun TdarrAdmin(state: AutomationAdministrationUiState, viewModel: AutomationAdministrationViewModel) {
    val tdarr = state.tdarr
    if (tdarr == null) {
        EmptyHint(true, localizedUiText("Connect to Tdarr and refresh to load libraries, nodes and jobs."))
        return
    }
    Text(localizedUiText("Libraries"), color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
    tdarr.libraries.forEach { library ->
        AdminCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(library.name, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                    Text(library.sourcePath.orEmpty(), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                Button(onClick = { viewModel.scanTdarrLibrary(TdarrScanRequest(library.id)) }, colors = adminButtonColors()) { Text(localizedUiText("Scan")) }
            }
        }
    }
    Text(localizedUiText("Automations"), color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
    tdarr.automations.forEach { automation ->
        AdminCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(automation.name, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                Button(
                    onClick = { viewModel.runTdarrAutomation(TdarrRunAutomationRequest(automation.id, executeImmediately = true)) },
                    colors = adminButtonColors(),
                ) { Text(localizedUiText("Run")) }
            }
        }
    }
    Text(localizedUiText("Nodes and active workers"), color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
    tdarr.nodes.forEach { node ->
        AdminCard {
            Text(localizedUiText("${node.name} · ${if (node.online) "online" else "offline"}"), color = if (node.online) Emerald else Ruby, fontWeight = FontWeight.SemiBold)
            Row(modifier = Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    viewModel.changeTdarrWorkerLimit(TdarrWorkerLimitRequest(node.id, "transcodecpu", TdarrWorkerLimitChange.DECREASE))
                }) { Text("CPU −", color = MaterialTheme.colorScheme.onSurface) }
                OutlinedButton(onClick = {
                    viewModel.changeTdarrWorkerLimit(TdarrWorkerLimitRequest(node.id, "transcodecpu", TdarrWorkerLimitChange.INCREASE))
                }) { Text("CPU +", color = Amber) }
            }
            node.workers.forEach { worker ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    Text("${worker.workerType} · ${worker.status}", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = { viewModel.requestCancelTdarrWorker(TdarrWorkerAction(node.id, worker.workerId)) }) {
                        Text(localizedUiText("Cancel"), color = Ruby)
                    }
                }
            }
        }
    }
    Text(localizedUiText("Jobs (${tdarr.jobs.size})"), color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
    tdarr.jobs.take(100).forEach { job ->
        AdminCard {
            Text(job.file.substringAfterLast('/').substringAfterLast('\\'), color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(job.status, job.progressPercent?.let { "${it.toInt()}%" }).joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            Row(
                modifier = Modifier.fillMaxWidth().focusGroup().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                tdarrJobActions(job).forEach { action ->
                    OutlinedButton(onClick = { viewModel.actOnTdarrJob(TdarrJobActionRequest(job.id, action)) }) {
                        Text(localizedUiText(action.label()), color = if (action == TdarrJobAction.SKIP) Ruby else Snow)
                    }
                }
            }
        }
    }
}

private fun tdarrJobActions(job: TdarrJob): List<TdarrJobAction> = when (job.status) {
    "transcodeSuccess", "conditionsMet" -> listOf(TdarrJobAction.ACCEPT, TdarrJobAction.REQUEUE, TdarrJobAction.SKIP)
    "copyFailed", "transcodeError", "transcodeCancelled" -> listOf(TdarrJobAction.RETRY, TdarrJobAction.ACCEPT, TdarrJobAction.REQUEUE, TdarrJobAction.SKIP)
    "requireReview" -> listOf(TdarrJobAction.REVIEWED, TdarrJobAction.SKIP)
    else -> emptyList()
}

private fun TdarrJobAction.label(): String = name.lowercase().replaceFirstChar { it.uppercase() }

@Composable
private fun AdminCard(content: @Composable ColumnScope.() -> Unit) {
    val embedded = com.torve.android.ui.community.LocalEmbeddedSettingsControls.current != null
    Card(
        modifier = Modifier.fillMaxWidth().then(if (embedded) Modifier.padding(4.dp) else Modifier),
        colors = CardDefaults.cardColors(containerColor = if (embedded) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .35f)
            else MaterialTheme.colorScheme.surface.copy(alpha = .86f)),
        shape = RoundedCornerShape(if (embedded) 20.dp else 12.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), content = content)
    }
}

@Composable
private fun AdminStatus(message: String, color: androidx.compose.ui.graphics.Color, showSpinner: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth().background(color.copy(alpha = 0.12f), RoundedCornerShape(10.dp)).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showSpinner) {
            CircularProgressIndicator(Modifier.size(18.dp), color = color, strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
        }
        Text(localizedUiText(message), color = color, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun EmptyHint(show: Boolean, text: String) {
    if (show) AdminCard { Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

@Composable
private fun adminButtonColors() = if (com.torve.android.ui.community.LocalEmbeddedSettingsControls.current != null)
    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface)
else ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Obsidian)

@Composable
private fun adminChoiceButtonColors(selected: Boolean) = ButtonDefaults.outlinedButtonColors(
    containerColor = if (selected) Amber else androidx.compose.ui.graphics.Color.Transparent,
    contentColor = if (selected) Obsidian else Snow,
)

private fun supportedSections(state: AutomationAdministrationUiState): List<AutomationAdminSection> = buildList {
    if (AutomationCapability.LIBRARY_LOOKUP in state.capabilities) add(AutomationAdminSection.LIBRARY)
    if (AutomationCapability.RELEASE_SEARCH in state.capabilities) add(AutomationAdminSection.RELEASES)
    if (AutomationCapability.QUEUE_READ in state.capabilities) add(AutomationAdminSection.QUEUE)
    if (AutomationCapability.INDEXER_READ in state.capabilities) add(AutomationAdminSection.INDEXERS)
    if (AutomationCapability.SUBTITLE_WANTED in state.capabilities) add(AutomationAdminSection.SUBTITLES)
    if (AutomationCapability.TDARR_LIBRARIES in state.capabilities) add(AutomationAdminSection.TDARR)
}

private fun formatBytes(bytes: Long): String {
    val gib = bytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
    return if (gib >= 1.0) "${(gib * 10).toInt() / 10.0} GB" else "${bytes / (1024 * 1024)} MB"
}
