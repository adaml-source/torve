package com.torve.android.ui.community

import com.torve.android.ui.community.localizedUiDescription

import com.torve.android.ui.community.parityLabel as localizedUiText

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import com.torve.android.tv.components.LocalFireForm
import com.torve.android.tv.components.fireFormRow
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.input.key.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.torve.android.R
import com.torve.data.addon.ExtensionLinkDecoder
import com.torve.data.addon.ExtensionLinkDocument
import com.torve.data.addon.ExtensionLinkEntry
import com.torve.data.auth.UserIdProvider
import com.torve.data.auth.withPersonalDataScope
import com.torve.data.metadata.TmdbUserCredentials
import com.torve.domain.repository.AddonRepository
import com.torve.domain.model.InstalledAddon
import com.torve.presentation.addon.AddonViewModel
import com.torve.presentation.settings.SettingsViewModel
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import io.ktor.utils.io.core.readBytes
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/** The same provider-neutral extension workflow is used by phone and TV. */
@Composable
@OptIn(ExperimentalLayoutApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
fun ExtensionsScreen(onBack: () -> Unit, isTv: Boolean = false,
    settings: SettingsViewModel = koinInject(), addons: AddonViewModel = koinInject(),
    client: HttpClient = koinInject(), repository: AddonRepository = koinInject(),
    ownerProvider: UserIdProvider = koinInject(), credentials: TmdbUserCredentials = koinInject(),
    notifier: com.torve.presentation.settings.SettingsRefreshNotifier = koinInject(),
    embedded: Boolean = false, embeddedEntry: FocusRequester? = null, fixedSection: Int? = null,
    onEmbeddedFocus: ((FocusRequester) -> Unit)? = null,
) {
    val settingsState by settings.state.collectAsState()
    val pane = LocalEmbeddedSettingsControls.current
    key(settingsState.personalDataUserId) {
        val state by addons.state.collectAsState()
        val scope = rememberCoroutineScope()
        val context = LocalContext.current
        val keyboard = LocalSoftwareKeyboardController.current
        val imeVisible = WindowInsets.isImeVisible
        val previewFocus = remember { FocusRequester() }
        val selectionFocus = remember { FocusRequester() }
        var link by remember { mutableStateOf("") }
        var document by remember { mutableStateOf<ExtensionLinkDocument?>(null) }
        var selected by remember { mutableStateOf(setOf<String>()) }
        var busy by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf<String?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        var key by remember { mutableStateOf("") }
        var personalKey by remember { mutableStateOf(false) }
        var showKey by remember { mutableStateOf(false) }
        var removeUrl by remember { mutableStateOf<String?>(null) }
        var extensionDetails by remember { mutableStateOf<InstalledAddon?>(null) }
        var dialogOrigin by remember { mutableStateOf<FocusRequester?>(null) }
        val window = LocalWindowInfo.current
        val entryFocus = if (isTv && embedded) Modifier else communityEntryFocus()
        val urlFocus = remember { FocusRequester() }
        val catalogueFocus = remember { FocusRequester() }
        val metadataFocus = remember { FocusRequester() }
        val installedFocus = remember { FocusRequester() }
        val sectionFocus = remember { List(4) { FocusRequester() } }
        val sectionLabels = listOf("Add extension", "Built-in catalogue", "Metadata", "Installed")
        var tvSection by androidx.compose.runtime.saveable.rememberSaveable(fixedSection) { mutableIntStateOf(fixedSection ?: 0) }
        var enterSection by remember { mutableStateOf(false) }
        val scroll = rememberLazyListState()
        LaunchedEffect(removeUrl, extensionDetails, dialogOrigin) {
            if (fixedSection == null && removeUrl == null && extensionDetails == null) dialogOrigin?.let { origin ->
                snapshotFlow { window.isWindowFocused }.first { it }
                withFrameNanos { }
                runCatching { origin.requestFocus() }.onFailure { sectionFocus[3].requestFocus() }
                dialogOrigin = null
            }
        }
        fun firstSectionControl(): FocusRequester = when (tvSection) {
            0 -> urlFocus; 1 -> catalogueFocus; 2 -> metadataFocus; else -> if (state.addons.isNotEmpty()) installedFocus else sectionFocus[3]
        }
        fun showSection(index: Int) { tvSection = index; enterSection = true }
        LaunchedEffect(tvSection, enterSection) {
            if (isTv && enterSection) {
                scroll.scrollToItem(0)
                withFrameNanos { }
                firstSectionControl().requestFocus()
                enterSection = false
            }
        }
        fun Modifier.nextSectionOnDown(index: Int) = if (!isTv || fixedSection != null) this else onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionDown) {
                showSection(index); true
            } else false
        }
        val owner = settingsState.personalDataUserId
        val installedManifestUrls = remember(state.addons) {
            state.addons.map { AddonViewModel.normalizeManifestUrl(it.manifestUrl) }.toSet()
        }
        val firstSelectable = document?.installableEntries(installedManifestUrls)?.firstOrNull()
        LaunchedEffect(document, busy, firstSelectable?.manifestUrl) {
            if (isTv && document != null && !busy) {
                withFrameNanos { }
                runCatching { (if (firstSelectable != null) selectionFocus else previewFocus).requestFocus() }
            }
        }
        LaunchedEffect(owner) { personalKey = credentials.read() != null; addons.loadAddons() }
        BackHandler {
            if (imeVisible) {
                keyboard?.hide()
                if (link.isNotBlank()) previewFocus.requestFocus()
            } else onBack()
        }
        fun action(block: suspend () -> Unit) {
            if (busy) return
            busy = true; error = null; message = null
            scope.launch {
                try { ownerProvider.withPersonalDataScope { block() } }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { error = "Couldn’t complete this action. Check the link or connection and try again." }
                finally { busy = false }
            }
        }
        Column(Modifier.fillMaxSize().then(if (isTv && embeddedEntry != null)
            Modifier.focusRequester(embeddedEntry)
                .onFocusChanged { if (it.hasFocus) onEmbeddedFocus?.invoke(embeddedEntry) }.focusGroup()
            else Modifier).testTag("extensions.screen")) {
        if (isTv && fixedSection == null) {
            if (!embedded) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(localizedUiText("Extensions"), style = MaterialTheme.typography.headlineMedium)
                com.torve.android.ui.components.BackButton(onClick = onBack, modifier = Modifier.focusProperties { down = sectionFocus[tvSection] })
            }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = if (embedded) 4.dp else 48.dp),
                horizontalArrangement = Arrangement.spacedBy(if (pane != null) 8.dp else 12.dp)) {
                sectionLabels.forEachIndexed { index, label ->
                    val tab = Modifier.then(if (index == tvSection) entryFocus else Modifier)
                        .focusRequester(sectionFocus[index])
                        .focusProperties {
                            sectionFocus.getOrNull(index - 1)?.let { left = it }
                            right = sectionFocus.getOrNull(index + 1) ?: FocusRequester.Cancel
                            down = if (index == tvSection) firstSectionControl() else FocusRequester.Cancel
                        }.testTag("extensions.section.$index")
                    if (pane != null) pane.SectionTab(label, tvSection == index, tab.widthIn(min = 118.dp)) { showSection(index) }
                    else FilterChip(selected = tvSection == index, onClick = { showSection(index) }, modifier = tab,
                        label = { Text(localizedUiText(label)) })
                }
            }
        }
        @Composable fun CatalogueFields() {
                ExtensionSection(if (LocalFireForm.current && fixedSection != null) "" else localizedUiText("Built-in catalogue")) {
                    if (!LocalFireForm.current) Text(localizedUiText("TMDB catalogue"), style = MaterialTheme.typography.titleMedium)
                    Text(localizedUiText("Optional movie and TV discovery, search and title details. Playback sources are not included."))
                    ExtensionToggle("Browse with TMDB", settingsState.tmdbCatalogueEnabled, settings::setTmdbCatalogueEnabled,
                        Modifier.focusRequester(catalogueFocus).focusProperties { if (isTv && fixedSection == null) up = sectionFocus[1] }.testTag("extensions.tmdb.catalogue"))
                    ExtensionAction("Personal TMDB API key", secondary = true,
                        modifier = if (!showKey) Modifier.nextSectionOnDown(2) else Modifier) { showKey = !showKey }
                    if (showKey) {
                        if (isTv) com.torve.android.tv.components.TvClickToEditOutlinedTextField(key, { key = it }, label = { Text(localizedUiText("TMDB API key (v3)")) }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                        else OutlinedTextField(key, { key = it }, label = { Text(localizedUiText("TMDB API key (v3)")) }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                        ExtensionAction("Save key & enable browsing", enabled = !busy && key.isNotBlank()) {
                            action { credentials.save(key); settings.setTmdbCatalogueEnabled(true); key = ""; personalKey = true; message = "Key saved. TMDB browsing is enabled." }
                        }
                        if (personalKey) ExtensionAction("Remove personal key", enabled = !busy, secondary = true) {
                            action { credentials.clear(); personalKey = false; message = "Personal key removed." }
                        }
                    }
                }
        }
        // The small, fixed Fire TV catalogue editor has no lazy focus pins. Enabling
        // metadata may replace Home data while this control still owns focus.
        if (fixedSection == 1) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                CatalogueFields()
            }
        } else LazyColumn(Modifier.fillMaxSize(), state = scroll,
            contentPadding = PaddingValues(horizontal = if (LocalFireForm.current && embedded) 0.dp else if (isTv && embedded) 4.dp else if (isTv) 48.dp else 20.dp, vertical = if (isTv && embedded) 12.dp else 24.dp),
            verticalArrangement = Arrangement.spacedBy(if (LocalFireForm.current && embedded) 2.dp else if (isTv && embedded) 12.dp else 18.dp)) {
            if (!isTv) item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(localizedUiText("Extensions"), style = MaterialTheme.typography.headlineMedium)
                    com.torve.android.ui.components.BackButton(onClick = onBack, modifier = if (isTv) entryFocus.focusProperties { down = urlFocus } else Modifier)
                }
            }
            if (!isTv || tvSection == 0) item {
                ExtensionSection(if (LocalFireForm.current && fixedSection != null) "" else localizedUiText("Add an extension")) {
                    Text(localizedUiText("Paste a manifest or collection link supplied by the extension provider you choose. Preview it before installing."),
                        modifier = if (LocalFireForm.current) Modifier.padding(start = 13.dp, end = 13.dp, bottom = 10.dp) else Modifier,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    if (isTv) com.torve.android.tv.components.TvClickToEditOutlinedTextField(
                        link, { link = it; document = null }, label = { Text(localizedUiText("JSON or manifest URL")) },
                        singleLine = true, modifier = Modifier.fillMaxWidth().focusRequester(urlFocus)
                            .focusProperties { up = if (fixedSection == null) sectionFocus[0] else FocusRequester.Cancel; if (link.isNotBlank() && !busy) down = previewFocus }
                            .then(if (link.isBlank() || busy) Modifier.nextSectionOnDown(1) else Modifier).testTag("extensions.url"))
                    else OutlinedTextField(link, { link = it; document = null }, label = { Text(localizedUiText("JSON or manifest URL")) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { keyboard?.hide(); if (link.isNotBlank()) previewFocus.requestFocus() }),
                        singleLine = true, modifier = Modifier.fillMaxWidth().testTag("extensions.url"))
                    ExtensionAction(if (busy) "Please wait…" else "Preview link", enabled = !busy && link.isNotBlank(), onClick = {
                        action {
                            val address = ExtensionLinkDecoder.url(link)
                            val preview = client.prepareGet(address).execute { response ->
                                require(response.status.isSuccess())
                                val finalAddress = ExtensionLinkDecoder.url(response.call.request.url.toString())
                                val bytes = response.bodyAsChannel().readRemaining((ExtensionLinkDecoder.MAX_BYTES + 1).toLong()).readBytes()
                                ExtensionLinkDecoder.decode(bytes, finalAddress)
                            }
                            document = preview
                            selected = preview.installableEntries(installedManifestUrls).map { it.manifestUrl }.toSet()
                        }
                    }, modifier = Modifier.focusRequester(previewFocus).focusProperties { if (isTv) up = urlFocus }
                        .then(if (document == null) Modifier.nextSectionOnDown(1) else Modifier).testTag("extensions.preview"))
                }
            }
            if (error != null) item { Text(localizedUiText(error!!), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("extensions.error")) }
            if (message != null) item { Text(localizedUiText(message!!), modifier = Modifier.testTag("extensions.message")) }
            document?.takeIf { !isTv || tvSection == 0 }?.let { preview ->
                item {
                    ExtensionLinkPreview(
                        preview, installedManifestUrls, selected, busy, isTv, selectionFocus,
                        onSelectionChange = { url, checked -> selected = if (checked) selected + url else selected - url },
                        onManageInstalled = { showSection(3) },
                        onConfigure = { address ->
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address))) }
                        },
                    ) { entries ->
                        action {
                            val failures = mutableListOf<String>()
                            var installedCount = 0
                            val installedUrls = repository.getInstalledAddons()
                                .map { AddonViewModel.normalizeManifestUrl(it.manifestUrl) }.toSet()
                            for (entry in entries) {
                                if (AddonViewModel.normalizeManifestUrl(entry.manifestUrl) in installedUrls) continue
                                try {
                                    require(addons.isInstallAllowed(entry.manifestUrl))
                                    repository.installAddon(entry.manifestUrl)
                                    installedCount++
                                } catch (cancelled: CancellationException) { throw cancelled }
                                catch (_: Exception) { failures += entry.name }
                            }
                            addons.loadAddons()
                            settings.refreshSettings()
                            notifier.notifyRefresh(System.currentTimeMillis())
                            message = if (installedCount == 0 && failures.isEmpty()) {
                                context.getString(R.string.extension_already_installed)
                            } else "$installedCount extension(s) installed."
                            if (failures.isNotEmpty()) {
                                error = "Couldn’t install: ${failures.joinToString()}. Check the configured links and retry."
                                }
                        }
                    }
                }
            }
            if (!isTv || tvSection == 1) item {
                CatalogueFields()
            }
            if (!isTv || tvSection == 2) item {
                ExtensionSection(localizedUiText("Built-in metadata enrichment")) {
                    ExtensionToggle("Enrich extension metadata with TMDB", settingsState.tmdbEnrichmentEnabled, settings::setTmdbEnrichmentEnabled,
                        Modifier.focusRequester(metadataFocus).focusProperties { if (isTv) up = sectionFocus[2] }.nextSectionOnDown(3).testTag("extensions.tmdb.enrichment"))
                    Text(localizedUiText("Fills missing artwork, descriptions and cast for recognised IMDb/TMDB titles. You can enable this without browsing the TMDB catalogue."))
                }
            }
            if (isTv && tvSection == 3) {
                if (state.isLoading || state.addons.isEmpty()) item {
                    if (state.isLoading) CircularProgressIndicator()
                    else if (fixedSection != null) SettingsPaneAction("No extensions installed", "Back to Extensions", onClick = onBack)
                    else Text(localizedUiText("No extensions installed. Add a link above to get started."))
                }
                state.addons.forEachIndexed { index, addon ->
                    item(key = addon.manifestUrl) {
                        val details = if (index == 0) installedFocus else remember { FocusRequester() }
                        val remove = remember { FocusRequester() }
                        TvInstalledExtensionCard(
                            name = addon.manifest.name,
                            description = addon.manifest.description,
                            isEnabled = addon.isEnabled,
                            canToggle = addons.isInstallAllowed(addon.manifestUrl),
                            detailsModifier = Modifier.focusRequester(details)
                                .focusProperties { if (index == 0 && fixedSection == null) up = sectionFocus[3] },
                            removeModifier = Modifier.focusRequester(remove),
                            onDetails = {
                                dialogOrigin = details
                                extensionDetails = addon
                            },
                            onToggle = { addons.toggleAddon(addon.manifestUrl, !addon.isEnabled) },
                            onRemove = {
                                dialogOrigin = remove
                                removeUrl = addon.manifestUrl
                            },
                        )
                    }
                }
            } else if (!isTv) item {
                ExtensionSection(localizedUiText("Installed")) {
                    if (state.isLoading) CircularProgressIndicator()
                    if (!state.isLoading && state.addons.isEmpty()) Text(localizedUiText("No extensions installed. Add a link above to get started."))
                    state.addons.forEach { addon -> key(addon.manifestUrl) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(addon.manifest.name, style = MaterialTheme.typography.titleMedium)
                            Text(addon.manifest.description, style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Switch(addon.isEnabled, { addons.toggleAddon(addon.manifestUrl, it) },
                                    enabled = addons.isInstallAllowed(addon.manifestUrl))
                                TextButton(onClick = { removeUrl = addon.manifestUrl }) { Text(localizedUiText("Remove")) }
                            }
                        }
                    } }
                }
            }
            item { Spacer(Modifier.height(if (isTv) 32.dp else 88.dp)) }
        }
        }
        extensionDetails?.let { addon ->
            SettingsPaneDialog(addon.manifest.name, { extensionDetails = null }, dismissLabel = "Close") {
                if (addon.manifest.description.isNotBlank()) Text(addon.manifest.description)
            }
        }
        removeUrl?.let { address ->
            SettingsPaneDialog("Remove extension?", { removeUrl = null }, confirmLabel = "Remove",
                onConfirm = {
                    if (isTv) dialogOrigin = sectionFocus[3]
                    addons.removeAddonOnly(address)
                    removeUrl = null
                }) {
                Text(localizedUiText("This removes its catalogues and sources from this device."))
            }
        }
    }
}

@Composable
internal fun TvInstalledExtensionCard(
    name: String,
    description: String,
    isEnabled: Boolean,
    canToggle: Boolean,
    detailsModifier: Modifier = Modifier,
    removeModifier: Modifier = Modifier,
    onDetails: () -> Unit,
    onToggle: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val flat = LocalFireForm.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(if (flat) 0.dp else 18.dp),
        color = if (flat) Color.Transparent else colors.surfaceVariant.copy(alpha = 0.35f),
        border = if (flat) null else BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Row(
            if (flat) Modifier.fillMaxWidth().fireFormRow(false).padding(start = 13.dp, top = 7.dp, bottom = 7.dp)
            else Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(if (flat) 8.dp else 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (description.isNotBlank()) {
                    Text(description, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvExtensionCompactAction("Details", modifier = detailsModifier, onClick = onDetails)
                TvExtensionCompactAction(
                    if (isEnabled) "Enabled" else "Disabled",
                    modifier = Modifier.semantics {
                        role = Role.Switch
                        toggleableState = if (isEnabled) ToggleableState.On else ToggleableState.Off
                    },
                    enabled = canToggle,
                    onClick = onToggle,
                )
                TvExtensionCompactAction("Remove", modifier = removeModifier, onClick = onRemove)
            }
        }
    }
}

@Composable
private fun TvExtensionCompactAction(title: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    if (LocalFireForm.current) {
        Surface(onClick = { if (enabled) onClick() }, enabled = enabled || focused,
            color = if (focused) colors.primaryContainer else Color.Transparent,
            shape = RoundedCornerShape(6.dp),
            border = if (focused) BorderStroke(2.dp, colors.primary) else null,
            modifier = modifier.onFocusChanged { focused = it.isFocused }.widthIn(max = 112.dp).heightIn(min = 42.dp)) {
            Box(Modifier.padding(horizontal = 9.dp, vertical = 5.dp), contentAlignment = Alignment.Center) {
                Text(localizedUiText(title), style = MaterialTheme.typography.bodyMedium, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, color = when {
                        focused -> colors.primary
                        !enabled -> colors.onSurfaceVariant.copy(alpha = .65f)
                        title == "Enabled" -> Color(0xFF81D9B7)
                        title == "Details" -> colors.onSurface
                        else -> colors.onSurfaceVariant
                    })
            }
        }
        return
    }
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.onFocusChanged { focused = it.isFocused }.heightIn(min = 44.dp),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(if (focused) 2.dp else 1.dp, if (focused) colors.primary else colors.outlineVariant),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (focused) colors.primary.copy(alpha = 0.13f) else Color.Transparent,
            contentColor = colors.onSurface,
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
    ) { Text(localizedUiText(title), maxLines = 1) }
}

private fun ExtensionLinkDocument.installableEntries(installedManifestUrls: Set<String>): List<ExtensionLinkEntry> =
    entries.filterNot { it.requiresConfiguration || AddonViewModel.normalizeManifestUrl(it.manifestUrl) in installedManifestUrls }
        .distinctBy { AddonViewModel.normalizeManifestUrl(it.manifestUrl) }

@Composable
internal fun ExtensionLinkPreview(
    preview: ExtensionLinkDocument,
    installedManifestUrls: Set<String>,
    selected: Set<String>,
    busy: Boolean,
    isTv: Boolean,
    selectionFocus: FocusRequester,
    onSelectionChange: (String, Boolean) -> Unit,
    onManageInstalled: () -> Unit,
    onConfigure: (String) -> Unit,
    onInstall: (List<ExtensionLinkEntry>) -> Unit,
) {
    val installable = preview.installableEntries(installedManifestUrls)
    val selectedEntries = installable.filter { it.manifestUrl in selected }
    val installEnabled = !busy && selectedEntries.isNotEmpty()
    val installedEntries = preview.entries.filter {
        AddonViewModel.normalizeManifestUrl(it.manifestUrl) in installedManifestUrls
    }
    val allInstalled = installedEntries.isNotEmpty() && installedEntries.size == preview.entries.size
    val showInstalled = isTv && installable.isEmpty() && installedEntries.isNotEmpty()
    val nextAction = remember { FocusRequester() }
    val lastControl = preview.entries.lastOrNull { it.configurationUrl != null || (!busy && it in installable) }

    ExtensionSection(preview.name) {
        if (allInstalled) {
            Text(
                stringResource(R.string.extension_already_installed),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("extensions.already_installed"),
                style = MaterialTheme.typography.titleSmall,
            )
        }
        if (preview.isCollection && preview.summary.isNotBlank()) Text(preview.summary)
        preview.entries.forEach { entry ->
            val installed = entry in installedEntries
            val down = if (isTv && entry == lastControl && (installEnabled || showInstalled)) {
                Modifier.focusProperties { down = nextAction }
            } else Modifier
            Row(Modifier.fillMaxWidth()) {
                if (entry in installable) {
                    Checkbox(
                        checked = entry.manifestUrl in selected,
                        onCheckedChange = { onSelectionChange(entry.manifestUrl, it) },
                        enabled = !busy,
                        modifier = down.then(if (entry == installable.firstOrNull()) Modifier.focusRequester(selectionFocus) else Modifier)
                            .semantics { contentDescription = entry.name },
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(entry.name, style = MaterialTheme.typography.titleMedium)
                    if (installed && !allInstalled) {
                        Text(stringResource(R.string.extension_already_installed), style = MaterialTheme.typography.bodySmall)
                    } else if (!installed && entry.capabilities.isNotEmpty()) {
                        Text(localizedUiText(entry.capabilities.joinToString(" · ")), style = MaterialTheme.typography.bodySmall)
                    }
                    if (entry.summary.isNotBlank()) Text(entry.summary)
                    if (entry.requiresConfiguration) Text(localizedUiText("Configure this extension with its provider, then paste the configured manifest URL."))
                    entry.configurationUrl?.let { address ->
                        ExtensionAction("Configure with provider", modifier = down, secondary = true) { onConfigure(address) }
                    }
                }
            }
        }
        if (showInstalled) {
            ExtensionAction("Manage extensions", modifier = Modifier.focusRequester(nextAction), onClick = onManageInstalled)
        } else if (installable.isNotEmpty()) {
            ExtensionAction("Install selected", enabled = installEnabled,
                modifier = Modifier.focusRequester(nextAction).testTag("extensions.install")) { onInstall(selectedEntries) }
        }
    }
}

@Composable private fun ExtensionSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    if (LocalEmbeddedSettingsControls.current != null) {
        Column(Modifier.fillMaxWidth().padding(horizontal = if (LocalFireForm.current) 0.dp else 4.dp),
            verticalArrangement = Arrangement.spacedBy(if (LocalFireForm.current) 3.dp else 8.dp)) {
            if (title.isNotBlank()) Text(localizedUiText(title), style = MaterialTheme.typography.titleMedium)
            content()
        }
    } else Surface(shape = RoundedCornerShape(20.dp), color = com.torve.android.ui.theme.menuPanelColor()) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(localizedUiText(title), style = MaterialTheme.typography.titleLarge)
            content()
        }
    }
}

@Composable
private fun ExtensionAction(title: String, modifier: Modifier = Modifier, enabled: Boolean = true,
    secondary: Boolean = false, onClick: () -> Unit) {
    if (LocalFireForm.current && LocalEmbeddedSettingsControls.current != null) {
        SettingsPaneAction(title, enabled = enabled, modifier = modifier, onClick = onClick)
    } else if (LocalEmbeddedSettingsControls.current != null) TvExtensionCompactAction(title, modifier, enabled, onClick)
    else if (secondary) TextButton(onClick = onClick, enabled = enabled, modifier = modifier) { Text(localizedUiText(title)) }
    else Button(onClick = onClick, enabled = enabled, modifier = modifier) { Text(localizedUiText(title)) }
}

@Composable
private fun ExtensionToggle(title: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier, enabled: Boolean = true) {
    if (LocalEmbeddedSettingsControls.current != null) {
        SettingsPaneAction(title, if (checked) "On" else "Off", enabled,
            modifier.semantics {
                role = Role.Switch
                toggleableState = if (checked) ToggleableState.On else ToggleableState.Off
            }) { onChange(!checked) }
    } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(localizedUiText(title), Modifier.weight(1f))
        Switch(checked, onChange, modifier.localizedUiDescription(title), enabled = enabled,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = MaterialTheme.colorScheme.primary,
                uncheckedThumbColor = MaterialTheme.colorScheme.onSurface, uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant))
    }
}
