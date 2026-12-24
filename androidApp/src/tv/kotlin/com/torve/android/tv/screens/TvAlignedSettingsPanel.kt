package com.torve.android.tv.screens


import com.torve.android.tv.components.tvSettingsLabel as localizedUiText

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.torve.android.R
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.disabled
import com.torve.domain.providerhealth.ProviderHealthStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.torve.android.tv.settings.*
import com.torve.android.tv.components.TV_PREVIEW_TRAILERS
import com.torve.android.tv.components.tvSettingsFocusFrame
import com.torve.android.tv.components.tvLiquidGlass
import com.torve.android.tv.components.TvClickToEditOutlinedTextField
import com.torve.android.tv.components.tvSettingsLabel as parityLabel
import com.torve.android.tv.settings.rememberTvIptvAutoReloadPreference
import com.torve.android.tv.settings.setTvIptvAutoReload
import com.torve.android.tv.settings.TvSubtitlePosition
import com.torve.android.tv.settings.setTvSubtitlePosition
import com.torve.android.tv.settings.supportsTvSubtitlePosition
import com.torve.android.tv.settings.tvSubtitlePosition
import com.torve.android.ui.community.AppearanceControls
import com.torve.android.ui.community.CloudBackupScreen
import com.torve.android.ui.community.CollectionsScreen
import com.torve.android.ui.community.MdbListManager
import com.torve.domain.model.*
import com.torve.domain.player.PlaybackLanguagePolicy
import com.torve.presentation.settings.*
import com.torve.presentation.channels.ChannelsViewModel
import com.torve.presentation.providerhealth.ProviderHealthCoordinator
import com.torve.presentation.usenet.NzbdavSetupViewModel
import com.torve.presentation.usenet.NzbdavStatus
import com.torve.presentation.usenet.NzbdavTestResult
import org.koin.compose.koinInject

/** Display the same automatic selection rules as playback without replacing the saved choices. */
internal class TvSourceLanguageRules(state: SettingsUiState) {
    private val effective = PlaybackLanguagePolicy.sourcePreferences(
        StreamPreferences(
            sourceLanguageMatchMode = state.sourceLanguageMatchMode,
            unknownSourceLanguagePolicy = state.unknownSourceLanguagePolicy,
            sourceFallbackPolicy = state.sourceFallbackPolicy,
        ),
        state.preferredAudioLanguage, state.appLanguage.code, state.allowSubtitleLanguageFallback,
    )
    val language = effective.preferredAudioLanguages.firstOrNull()
    val matchMode = effective.sourceLanguageMatchMode
    val unknownPolicy = effective.unknownSourceLanguagePolicy
    val fallback = effective.sourceFallbackPolicy
    val fallbackChoices = SourceFallbackPolicy.entries.filter { language == null || it != SourceFallbackPolicy.BEST_AVAILABLE }
}

/** One category shell for every setting. Service pages contain only that service's controls. */
@Composable
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
internal fun TvAlignedSettingsPanel(
    rail: FocusRequester, entry: FocusRequester?, isActive: Boolean, railFocused: Boolean,
    publish: (FocusRequester) -> Unit, contentFocused: (FocusRequester) -> Unit, moveToRail: () -> Unit,
    home: () -> Unit, ratings: () -> Unit, profiles: () -> Unit, receive: () -> Unit,
    legacyForm: @Composable (TvSettingsCategory, String, FocusRequester, FocusRequester, (FocusRequester) -> Unit) -> Unit,
    initialAction: String? = null, entryNonce: Int = 0, onInitialActionHandled: () -> Unit = {},
    onInitialBack: (() -> Unit)? = null,
    providerAttentionEntryNonce: Int = 0,
    webReplays: () -> Unit = {},
    report: () -> Unit = {}, watchStats: () -> Unit = {}, onProfileChanged: () -> Unit = {},
    onCollectionMediaClick: (MediaItem) -> Unit = {}, signIn: () -> Unit = {},
    channels: ChannelsViewModel = koinInject(),
    vm: SettingsViewModel = koinInject(), nzb: NzbdavSetupViewModel = koinInject(),
    health: ProviderHealthCoordinator = koinInject(),
) {
    val state by vm.state.collectAsState()
    val nzbState by nzb.state.collectAsState()
    val healthEntries by health.entries.collectAsState()
    val healthChecking by health.checking.collectAsState()
    val issues = remember(healthEntries) { providerAttentionEntries(healthEntries) }
    var selectedProvider by rememberSaveable(state.personalDataUserId) { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    val reload = if (fireSettings) rememberTvIptvAutoReloadPreference() else false
    val categoryForms = mapOf("account" to TvSettingsCategory.ACCOUNT,
        "Channels" to TvSettingsCategory.LIBRARY,
        "channel_groups" to TvSettingsCategory.LIBRARY,
        "about" to TvSettingsCategory.ABOUT).filterKeys { !fireSettings || it != "about" }
    fun openAction(action: String): Boolean = when (action) {
        "home" -> if (fireSettings) false else { home(); true }
        "ratings" -> if (fireSettings) false else { ratings(); true }
        "report" -> { report(); true }
        "stats" -> { watchStats(); true }
        "recovery" -> { setTvIptvAutoReload(ctx, !reload); true }
        "watched" -> { vm.setHideWatched(!state.hideWatched); true }
        "profiles" -> if (fireSettings) false else { profiles(); true }
        "receive" -> { receive(); true }
        else -> false
    }
    TvGroupedSettingsBrowser(rail, entry, isActive, railFocused, publish, contentFocused, moveToRail,
        ::openAction, initialAction, entryNonce, onInitialActionHandled, onInitialBack,
        issues = issues.size, firstIssue = issues.firstOrNull()?.let { fireServiceName(it, state) },
        issueTitle = healthEntries.firstOrNull { it.providerKey == selectedProvider }?.let { fireServiceName(it, state) },
        fireToggle = { when (it.id) {
            "recovery" -> reload
            "watched" -> state.hideWatched
            else -> null
        } },
        fireValue = { item -> fireSettingsValue(item, state) },
    ) { selection, first, categoryFocus, focused, openSetting, back ->
        key(selection, state.personalDataUserId) {
            val oldCategory = categoryForms[selection]
            if (fireSettings && selection == "profiles") {
                TvEmbeddedSettings(first, focused) { TvProfilesScreen(back, onProfileChanged, focused) }
            } else if (fireSettings && selection == "home") {
                TvHomeLayoutScreen(categoryFocus, back, {}, focused, first, embedded = true)
            } else if (fireSettings && selection in setOf("terms", "legal")) {
                FireLegalDocument(selection, first, back)
            } else if (oldCategory != null) {
                Box(Modifier.fillMaxSize().focusRequester(first).focusGroup()) {
                    legacyForm(oldCategory, selection, first, categoryFocus, focused)
                }
            } else if (selection == "usenet_setup") {
                TvEmbeddedSettings(first, focused) {
                    com.torve.android.ui.settings.UsenetSettingsScreen(back, isTv = true, embedded = true,
                        entryFocus = first, onFocused = focused)
                }
            } else if (selection == "epg_sources") {
                TvEmbeddedSettings(first, focused) {
                    TvEpgSourcesSettings(channels, signIn)
                }
            } else if ((!fireSettings && selection == "extensions") || selection in setOf("addons", "manifest", "catalogue")) {
                TvEmbeddedSettings(first, focused) {
                    com.torve.android.ui.community.ExtensionsScreen(onBack = back, isTv = true, embedded = true,
                        fixedSection = when (selection) { "addons" -> 3; "manifest" -> 0; "catalogue" -> 1; else -> null })
                }
            } else if (selection in setOf("MDBList", "collections", "background", "backup", "automation_connections", "automation")) {
                TvEmbeddedSettings(first, focused) {
                    when (selection) {
                        "MDBList" -> MdbListManager(onBack = back)
                        "collections" -> CollectionsScreen(onBack = back, onMediaClick = onCollectionMediaClick)
                        "background" -> AppearanceControls(onBack = back)
                        "backup" -> CloudBackupScreen(onBack = back, onSignIn = signIn, isTv = true)
                        "automation_connections" -> com.torve.android.ui.settings.AutomationConnectionsScreen(
                            onBack = back, initialFocusRequester = first, attentionTarget = "automation", embedded = true,
                        )
                        "automation" -> com.torve.android.ui.settings.AutomationControlMode(tvEnabled = true) {
                            com.torve.android.ui.settings.AutomationAdministrationScreen(onBack = back,
                                onManageConnections = { openSetting("automation_connections") }, embedded = true)
                        }
                    }
                }
            } else if (selection == "Seerr") {
                TvEmbeddedSettings(first, focused) {
                    com.torve.android.ui.settings.AutomationConnectionsScreen(
                        onBack = back,
                        initialFocusRequester = first,
                        attentionTarget = "seerr",
                        embedded = true,
                    )
                }
            } else if (selection in setOf("Jellyfin", "Emby", "Plex")) {
                TvEmbeddedSettings(first, focused) {
                    TvMediaServerSettings(selection, state, vm, signIn)
                }
            } else if (selection == "OpenSubtitles") {
                TvEmbeddedSettings(first, focused) {
                    TvOpenSubtitlesSettings(state, vm)
                }
            } else if (selection == "web_replays") {
                TvEmbeddedSettings(first, focused) {
                    com.torve.android.ui.replays.WebReplaySettings(true, {}, webReplays,
                        embedded = true, entryFocus = first, onFocused = focused)
                }
            } else Column(Modifier.fillMaxSize().focusRequester(first).focusGroup()
                .verticalScroll(rememberScrollState()).padding(bottom = 40.dp),
                verticalArrangement = Arrangement.spacedBy(if (fireSettings) 0.dp else 4.dp)) {
                var choice by remember { mutableStateOf<TvSettingsChoice?>(null) }
                var choiceOrigin by remember { mutableStateOf<FocusRequester?>(null) }
                val window = LocalWindowInfo.current
                LaunchedEffect(choice) {
                    if (choice == null) choiceOrigin?.let { origin ->
                        snapshotFlow { window.isWindowFocused }.first { it }
                        withFrameNanos { }
                        if (runCatching { origin.requestFocus() }.isFailure) first.requestFocus()
                        choiceOrigin = null
                    }
                }
                choice?.let { TvSettingsChoiceDialog(it) { choice = null } }
                var controlIndex = 0
                var savedControlIndex by rememberSaveable(selection) { mutableIntStateOf(0) }
                val entryControlIndex = remember(selection) { savedControlIndex }
                var handledAttentionNonce by rememberSaveable { mutableIntStateOf(0) }
                val requesters = remember(selection) { mutableMapOf<Int, FocusRequester>() }
                val enabledControls = mutableSetOf<Int>()
                @Composable fun next(enabled: Boolean = true): FocusRequester {
                    val index = controlIndex++
                    if (enabled) enabledControls.add(index)
                    return requesters.getOrPut(index) { FocusRequester() }
                }
                LaunchedEffect(selection, isActive, providerAttentionEntryNonce) {
                    val openAttentionRow = selection == "tests" && providerAttentionEntryNonce > handledAttentionNonce
                    if (isActive && (!railFocused || openAttentionRow)) {
                        withFrameNanos { }
                        val index = if (openAttentionRow && issues.isNotEmpty()) (if (fireSettings) 0 else 1) else entryControlIndex
                        val target = requesters[index].takeIf { index in enabledControls } ?: first
                        if (runCatching { target.requestFocus() }.isFailure) first.requestFocus()
                        if (openAttentionRow) handledAttentionNonce = providerAttentionEntryNonce
                    }
                }
                fun recordFocus(requester: FocusRequester) {
                    requesters.entries.firstOrNull { it.value === requester }?.key?.let { savedControlIndex = it }
                    focused(requester)
                }
                fun Modifier.controlNavigation(requester: FocusRequester): Modifier = focusProperties {
                    val index = requesters.entries.first { it.value === requester }.key
                    up = enabledControls.filter { it < index }.maxOrNull()?.let(requesters::get) ?: FocusRequester.Cancel
                    down = enabledControls.filter { it > index }.minOrNull()?.let(requesters::get) ?: FocusRequester.Cancel
                }
                @Composable fun action(title: String, detail: String? = null, enabled: Boolean = true,
                    status: ProviderHealthStatus? = null, navigates: Boolean = false,
                    detailMaxLines: Int = Int.MAX_VALUE, checked: Boolean? = null, onClick: () -> Unit) {
                    val requester = next(enabled)
                    TvSettingsActionRow(title, detail, enabled, Modifier.focusRequester(requester).controlNavigation(requester)
                        .onFocusChanged { if (it.isFocused) recordFocus(requester) }, status, navigates, detailMaxLines, checked) {
                        choiceOrigin = requester
                        onClick()
                    }
                }
                @Composable fun field(label: String, value: String, secure: Boolean = false, change: (String) -> Unit) {
                    val requester = next()
                    TvClickToEditOutlinedTextField(value, change, { Text(parityLabel(label)) }, true,
                        modifier = Modifier.fillMaxWidth().focusRequester(requester).controlNavigation(requester)
                            .onFocusChanged { if (it.hasFocus) recordFocus(requester) },
                        visualTransformation = if (secure) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)
                }
                @Composable fun note(text: String?) {
                    if (!text.isNullOrBlank()) Text(parityLabel(text), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 4.dp))
                }
                @Composable fun auth(title: String, url: String, code: String, polling: Boolean) {
                    TvDeviceAuthorizationPanel(parityLabel(title), url, code, parityLabel("Complete authorization on your phone"), false, polling)
                }
                @Composable fun <T> pick(title: String, selected: T, values: List<T>, name: (T) -> String, change: (T) -> Unit) {
                    action(title, name(selected), navigates = fireSettings) {
                        choice = TvSettingsChoice(title, selected.toString(), values.map { it.toString() to name(it) }) { id ->
                            values.firstOrNull { it.toString() == id }?.let(change)
                        }
                    }
                }
                @Composable fun toggle(title: String, value: Boolean, change: (Boolean) -> Unit) {
                    action(title, localizedUiText(if (value) "On" else "Off"), checked = value) { change(!value) }
                }
                when (selection) {
                    "Playback" -> {
                        pick(localizedUiText("Playback preset"), PlaybackPreset.recognize(vm.buildStreamPreferences()),
                            PlaybackPreset.entries.filter { it.isAvailable(vm.buildStreamPreferences()) }, { it.label }, vm::applyPlaybackPreset)
                        pick(localizedUiText("Automatic source selection"), state.autoSourceMode, AutoSourceMode.entries, { it.label }, vm::setAutoSourceMode)
                        if (!fireSettings) {
                        val context = LocalContext.current
                        val autoReload = rememberTvIptvAutoReloadPreference()
                        action(
                            title = stringResource(R.string.tv_settings_iptv_auto_reload),
                            detail = stringResource(
                                if (autoReload) R.string.tv_settings_iptv_auto_reload_on else R.string.tv_settings_iptv_auto_reload_off,
                            ),
                        ) { setTvIptvAutoReload(context, !autoReload) }
                        }
                        pick(localizedUiText("Maximum quality"), state.maxQuality, StreamQuality.entries, { it.label }, vm::setMaxQuality)
                        pick(localizedUiText("Minimum quality"), state.minQuality, StreamQuality.entries, { it.label }, vm::setMinQuality)
                        if (fireSettings) toggle(localizedUiText("Allow automatic 4K"), state.allow4kAuto, vm::setAllow4kAuto)
                        toggle(localizedUiText("Match frame rate"), state.matchFrameRate, vm::setMatchFrameRate)
                        pick(localizedUiText("HDR"), state.hdrMode, HdrMode.entries, { it.label }, vm::setHdrMode)
                        pick(localizedUiText("Video codec"), state.codecPreference, CodecPreference.entries, { it.label }, vm::setCodecPreference)
                        if (!fireSettings) toggle(localizedUiText("Start playback automatically"), state.autoPlayEnabled, vm::setAutoPlayEnabled)
                        if (fireSettings) action("Choose a source", if (state.autoPlayEnabled) state.autoSourceMode.label else "Manual",
                            navigates = true) { openSetting("advanced_playback") }
                        else note(localizedUiText("Additional source rules and playback controls are in Playback → Advanced playback."))
                    }
                    "Episodes" -> {
                        if (!fireSettings) toggle(localizedUiText("Autoplay next episode"), state.autoPlayNextEpisodeEnabled, vm::setAutoPlayNextEpisodeEnabled)
                        pick(localizedUiText(if (fireSettings) "Play next episode" else "Next episode starts"), state.nextEpisodeMode, NextEpisodeMode.entries, { it.label }, vm::setNextEpisodeMode)
                        val modes = com.torve.domain.player.SegmentActionMode.entries
                        pick(localizedUiText("Skip intro"), state.skipIntroMode, modes, { it.name.lowercase().replace('_', ' ').replaceFirstChar { c -> c.uppercase() } }, vm::setSkipIntroMode)
                        pick(localizedUiText("Skip recap"), state.skipRecapMode, modes, { it.name.lowercase().replace('_', ' ').replaceFirstChar { c -> c.uppercase() } }, vm::setSkipRecapMode)
                        pick(localizedUiText("During credits"), state.playNextDuringCreditsMode, modes, { it.name.lowercase().replace('_', ' ').replaceFirstChar { c -> c.uppercase() } }, vm::setPlayNextDuringCreditsMode)
                        toggle(localizedUiText("Protect post-credit scenes"), state.protectPostCreditScenes, vm::setProtectPostCreditScenes)
                        toggle(localizedUiText("Detect intros and credits"), state.smartSegmentDetectionEnabled, vm::setSmartSegmentDetectionEnabled)
                        pick(localizedUiText("Prepare next episode"), state.nextEpisodePreparationMode, NextEpisodePreparationMode.entries, { it.label }, vm::setNextEpisodePreparationMode)
                    }
                    "advanced_playback", "buffers", "remote" -> {
                        if (selection == "advanced_playback") {
                        if (fireSettings) toggle(localizedUiText("Start playback automatically"), state.autoPlayEnabled, vm::setAutoPlayEnabled)
                        toggle(localizedUiText("Cached sources only"), state.cachedOnly, vm::setCachedOnly)
                        toggle(localizedUiText("Exclude season packs"), state.excludeSeasonPacks, vm::setExcludeSeasonPacks)
                        if (!fireSettings) toggle(localizedUiText("Allow automatic 4K"), state.allow4kAuto, vm::setAllow4kAuto)
                        toggle(localizedUiText("Prefer compatible codecs"), state.preferCompatibleCodecs, vm::setPreferCompatibleCodecs)
                        pick(localizedUiText("Maximum file size"), state.maxFileSizeMb ?: 0, (listOf(0, 1024, 2048, 5120, 10240, 20480, 51200) + (state.maxFileSizeMb ?: 0)).distinct(), { if (it == 0) "No limit" else "$it MB" }) { vm.setMaxFileSizeMb(it.takeIf { v -> v > 0 }) }
                        pick(localizedUiText("Minimum size per hour"), state.minSourceSizePerHourMb, (listOf(0, 512, 1024, 2048, 4096) + state.minSourceSizePerHourMb).distinct(), { if (it == 0) "No minimum" else "$it MB" }, vm::setMinSourceSizePerHourMb)
                        val rules = TvSourceLanguageRules(state)
                        val matchTitle = localizedUiText("Match source language")
                        if (rules.language != null) {
                            val language = java.util.Locale.forLanguageTag(rules.language).displayLanguage
                            action(matchTitle, "${localizedUiText(rules.matchMode.label)} · $language", enabled = false) {}
                            note(stringResource(R.string.ui_text_f81e05170358))
                        } else {
                            pick(matchTitle, rules.matchMode, SourceLanguageMatchMode.entries, { it.label }, vm::setSourceLanguageMatchMode)
                        }
                        pick(localizedUiText("Unknown source size"), state.unknownSourceSizePolicy, UnknownSourceMetadataPolicy.entries, { it.label }, vm::setUnknownSourceSizePolicy)
                        val unknownTitle = localizedUiText("Unknown source language")
                        if (rules.language != null) {
                            action(unknownTitle, rules.unknownPolicy.label, enabled = false) {}
                        } else {
                            pick(unknownTitle, rules.unknownPolicy, UnknownSourceMetadataPolicy.entries, { it.label }, vm::setUnknownSourceLanguagePolicy)
                        }
                        pick(localizedUiText("When no source matches"), rules.fallback, rules.fallbackChoices, { it.label }, vm::setSourceFallbackPolicy)
                        }
                        if (!fireSettings || selection == "buffers") {
                        if (fireSettings) pick(localizedUiText("Prepare next episode"), state.nextEpisodePreparationMode, NextEpisodePreparationMode.entries, { it.label }, vm::setNextEpisodePreparationMode)
                        if (!fireSettings || state.nextEpisodePreparationMode == NextEpisodePreparationMode.RESOLVE_AND_BUFFER) {
                        pick(localizedUiText("Next episode buffer"), state.nextEpisodePreloadBufferSeconds, (listOf(10, 30, 60, 120) + state.nextEpisodePreloadBufferSeconds).distinct(), { "$it seconds" }, vm::setNextEpisodePreloadBufferSeconds)
                        pick(localizedUiText("Next episode buffer limit"), state.nextEpisodePreloadMaxMb, (listOf(64, 128, 256, 512) + state.nextEpisodePreloadMaxMb).distinct(), { "$it MB" }, vm::setNextEpisodePreloadMaxMb)
                        toggle(localizedUiText("Preload on Wi-Fi only"), state.nextEpisodePreloadWifiOnly, vm::setNextEpisodePreloadWifiOnly)
                        }
                        }
                        if (!fireSettings || selection == "remote") {
                        toggle(localizedUiText("Remote seek buttons"), state.tvTransportSkipEnabled, vm::setTvTransportSkipEnabled)
                        toggle(localizedUiText("Accelerate repeated skips"), state.tvProgressiveSkipEnabled, vm::setTvProgressiveSkipEnabled)
                        toggle(localizedUiText("Timeline scrubbing"), state.tvExplicitTimelineScrubEnabled, vm::setTvExplicitTimelineScrubEnabled)
                        pick(localizedUiText("Seek step"), state.seekStepSeconds, (listOf(5, 10, 15, 30, 60) + state.seekStepSeconds).distinct(), { "$it seconds" }, vm::setSeekStepSeconds)
                        }
                    }
                    "extensions" -> {
                        action("Installed extensions", "Manage", navigates = true) { openSetting("addons") }
                        action("Add extension", "Paste link", navigates = true) { openSetting("manifest") }
                        action("Built-in catalogue", if (state.tmdbCatalogueEnabled) "TMDB" else "Off", navigates = true) { openSetting("catalogue") }
                        toggle("Metadata enrichment", state.tmdbEnrichmentEnabled, vm::setTmdbEnrichmentEnabled)
                        action("Provider permissions", "Review before adding", navigates = true) { openSetting("permissions") }
                    }
                    "permissions" -> {
                        note("An extension can receive your search terms and the titles you open. Preview its manifest before installing.")
                        note("TMDB can supply missing artwork and descriptions without enabling its catalogue.")
                        action("Review installed extensions", navigates = true) { openSetting("addons") }
                        action("Preview an extension", navigates = true) { openSetting("manifest") }
                    }
                    "access" -> {
                        if (!com.torve.android.BuildConfig.HAS_BILLING) note("Torve has no subscription or paid feature tier. All product features are available.")
                        action("Sign in & devices", navigates = true) { openSetting("account") }
                    }
                    "tests", "unused" -> if (fireSettings) {
                        val listed = tvConnectionTestEntries(healthEntries)
                        @Composable fun serviceRow(service: com.torve.domain.providerhealth.ProviderHealthEntry) {
                            val name = fireServiceName(service, state)
                            action(name, if (service.providerKey in healthChecking) "Checking…" else tvConnectionStatusLabel(service.status),
                                status = service.status, navigates = true) {
                                if (service.status == ProviderHealthStatus.UNCONFIGURED) {
                                    val target = tvConnectionSettingsAction(service, state.jellyfinConfigured, fire = true)
                                    if (target != null) {
                                        openSetting(target)
                                        return@action
                                    }
                                }
                                selectedProvider = service.providerKey
                                openSetting("issue")
                            }
                        }
                        if (selection == "tests") {
                            val configured = listed.filter { it.status != ProviderHealthStatus.UNCONFIGURED }
                            if (configured.isEmpty()) {
                                note(if (healthChecking.isNotEmpty()) "Checking…" else "Connect a service to test it here.")
                            } else {
                                configured.forEach { serviceRow(it) }
                                action("Test configured connections", if (healthChecking.isEmpty()) null else "Checking…",
                                    enabled = healthChecking.isEmpty()) { health.runAll() }
                            }
                            action("Media servers", "Plex, Jellyfin, Emby", navigates = true) { openSetting("server_picker") }
                            if (listed.any { it.status == ProviderHealthStatus.UNCONFIGURED }) {
                                action("Not set up", "Show services", navigates = true) { openSetting("unused") }
                            }
                        } else {
                            listed.filter { it.status == ProviderHealthStatus.UNCONFIGURED }.forEach { serviceRow(it) }
                            action("Back to connection tests", navigates = true, onClick = back)
                        }
                    } else {
                        action(localizedUiText("Test configured connections"), localizedUiText(if (healthChecking.isEmpty()) "Check availability without changing your setup" else "${healthChecking.size} checks running"), healthChecking.isEmpty()) { health.runAll() }
                        tvConnectionTestEntries(healthEntries).forEach { service ->
                            val destination = tvConnectionSettingsAction(service, state.jellyfinConnected)
                            val status = localizedUiText(if (service.providerKey in healthChecking) "Checking…" else tvConnectionStatusLabel(service.status))
                            val reason = service.message?.trim()?.takeIf {
                                it.isNotEmpty() && service.needsTvAttention() && service.providerKey !in healthChecking
                            }?.let { localizedUiText(it) }
                            val detail = if (reason.isNullOrBlank() || reason == status) status else "$status\n$reason"
                            action(service.label, detail, status = service.status, navigates = destination != null, detailMaxLines = 3) {
                                if (destination != null) openSetting(destination) else health.runCheck(service.providerKey)
                            }
                        }
                        if (healthEntries.isEmpty()) note(localizedUiText("Configured services appear here after their first connection check."))
                    }
                    "issue" -> {
                        val service = healthEntries.firstOrNull { it.providerKey == selectedProvider }
                        if (service != null) {
                            val target = tvConnectionSettingsAction(service, state.jellyfinConfigured, fire = true,
                                plexConfigured = state.plexServers.isNotEmpty() || state.plexConnected)
                            val busy = service.providerKey in healthChecking
                            action("Retry connection", if (busy) "Checking…" else tvConnectionStatusLabel(service.status),
                                !busy, service.status) { health.runCheck(service.providerKey) }
                            if (target != null) action("Edit connection", fireServiceName(service, state), navigates = true) { openSetting(target) }
                            if (service.needsTvAttention()) note(service.message)
                        }
                        action("Open connection tests", navigates = true, onClick = back)
                    }
                    "server_picker" -> {
                        for (name in listOf("Plex", "Jellyfin", "Emby")) {
                            action(name, fireServerState(name, state), navigates = true) { openSetting(name) }
                        }
                    }
                    "live_previews" -> {
                        val repo: com.torve.domain.repository.DeviceLocalSettingsRepository = koinInject()
                        val scope = rememberCoroutineScope()
                        var enabled by remember { mutableStateOf<Boolean?>(null) }
                        var muted by remember { mutableStateOf(false) }
                        LaunchedEffect(repo) {
                            muted = repo.getString("live_guide_muted") == "true"
                            enabled = repo.getString("live_guide_previews") != "false"
                        }
                        if (enabled != null) {
                            toggle("Channel previews", enabled == true) { value ->
                                enabled = value
                                scope.launch { repo.setString("live_guide_previews", value.toString()) }
                            }
                            if (enabled == true) toggle("Mute previews", muted) { value ->
                                muted = value
                                scope.launch { repo.setString("live_guide_muted", value.toString()) }
                            }
                        }
                    }
                    "features" -> OptionalAppFeature.availableEntries.forEach { feature ->
                        val label = when(feature) { OptionalAppFeature.JELLYFIN -> "Jellyfin library"; OptionalAppFeature.CHANNELS -> "Live channels"; OptionalAppFeature.ARR_STACK -> "Library automation"; else -> feature.name }
                        toggle(label, state.optionalAppFeatures.isEnabled(feature)) { vm.setOptionalAppFeature(feature, it) }
                    }
                    "OMDb" -> {
                        field(localizedUiText("API key"), state.omdbApiKey, true, vm::updateOmdbApiKeyInput)
                        action(localizedUiText("Save & test"), enabled = !state.omdbValidating && state.omdbApiKey.isNotBlank(), onClick = vm::saveAndValidateOmdbApiKey)
                        note(state.omdbValidationResult)
                    }
                    "Kodi" -> {
                        var hostName by remember { mutableStateOf("") }; var hostIp by remember { mutableStateOf("") }; var hostPort by remember { mutableStateOf("8080") }
                        field(localizedUiText("Device name"), hostName) { hostName = it }
                        field(localizedUiText("Address"), hostIp) { hostIp = it }
                        field(localizedUiText("Port"), hostPort) { hostPort = it }
                        action(localizedUiText("Add device"), enabled = hostName.isNotBlank() && hostIp.isNotBlank() && hostPort.toIntOrNull() in 1..65535) { vm.addKodiHost(hostName, hostIp, hostPort.toInt()); hostName = ""; hostIp = "" }
                        state.kodiHosts.forEach { host ->
                            action(stringResource(R.string.tv_audit_test_device, host.name), localizedUiText(when(state.kodiTestResult[host.ip]) { true -> "Connected"; false -> "Check the address and port"; null -> host.ip })) { vm.testKodiHost(host) }
                            action(stringResource(R.string.tv_audit_remove_device, host.name)) { vm.removeKodiHost(host) }
                        }
                    }
                    "Audio & subtitles", "live_audio" -> {
                        if (!fireSettings || selection == "live_audio") {
                        val channelVm: com.torve.presentation.channels.ChannelsViewModel = koinInject()
                        val channelState by channelVm.state.collectAsState()
                        pick(localizedUiText("Live audio output"), channelState.liveAudioOutputMode, com.torve.domain.player.LiveAudioOutputMode.entries, {
                            when(it) { com.torve.domain.player.LiveAudioOutputMode.AUTO -> "Automatic"; com.torve.domain.player.LiveAudioOutputMode.PREFER_COMPATIBLE -> "Prefer compatible"; com.torve.domain.player.LiveAudioOutputMode.FORCE_STEREO_PCM -> "Stereo PCM" }
                        }, channelVm::setLiveAudioOutputMode)
                        toggle(localizedUiText("Audio passthrough"), channelState.audioPassthroughEnabled, channelVm::setAudioPassthroughEnabled)
                        toggle(localizedUiText("Prefer surround audio"), channelState.preferSurroundCodecs, channelVm::setPreferSurroundCodecs)
                        }
                        if (selection != "live_audio") {
                        val languages = remember(state.appLanguage) { listOf("" to "Automatic") + java.util.Locale.getISOLanguages()
                            .map { it to java.util.Locale(it).getDisplayLanguage(java.util.Locale.getDefault()) }.sortedBy { it.second } }
                        fun languageName(value: String) = languages.firstOrNull { it.first == value }?.second ?: value
                        val anyLanguage = stringResource(R.string.source_language_any)
                        val appLanguage = stringResource(R.string.playback_language_interface)
                        val selectedAudio = state.preferredAudioLanguage.takeUnless { it == "system" }.orEmpty()
                        val audioLanguages = listOf("", "any") + languages.drop(1).map { it.first }
                        pick(localizedUiText("Audio language"), selectedAudio,
                            (audioLanguages + selectedAudio).distinct(),
                            { when (it) { "" -> appLanguage; "any" -> anyLanguage; else -> languageName(it) } }, vm::setPreferredAudioLanguage)
                        pick(localizedUiText("Subtitle language"), state.preferredSubtitleLanguage, (languages.map { it.first } + state.preferredSubtitleLanguage).distinct(), ::languageName, vm::setPreferredSubtitleLanguage)
                        if (supportsTvSubtitlePosition) {
                            val context = LocalContext.current
                            var subtitlePosition by remember(context) { mutableStateOf(tvSubtitlePosition(context)) }
                            val topLabel = stringResource(R.string.tv_subtitle_position_top)
                            val bottomLabel = stringResource(R.string.tv_subtitle_position_bottom)
                            pick(
                                stringResource(R.string.tv_subtitle_position),
                                subtitlePosition,
                                TvSubtitlePosition.entries,
                                { if (it == TvSubtitlePosition.TOP) topLabel else bottomLabel },
                            ) { selected ->
                                setTvSubtitlePosition(context, selected)
                                subtitlePosition = selected
                            }
                        }
                        toggle(localizedUiText("Subtitles on by default"), state.subtitlesEnabledByDefault, vm::setSubtitlesEnabledByDefault)
                        toggle(stringResource(R.string.playback_language_subtitle_fallback), state.allowSubtitleLanguageFallback, vm::setAllowSubtitleLanguageFallback)
                        toggle(localizedUiText("Keep subtitles above player controls"), state.keepSubtitlesAboveControls, vm::setKeepSubtitlesAboveControls)
                        if (fireSettings) action("Live audio", "Live TV", navigates = true) { openSetting("live_audio") }
                        }
                    }
                    "Display", "motion" -> {
                        if (selection == "Display") {
                        pick(localizedUiText("Theme"), state.themeMode, ThemeMode.entries, { it.name.lowercase().replaceFirstChar { c -> c.uppercase() } }, vm::setThemeMode)
                        pick(localizedUiText("Language"), state.appLanguage, AppLanguage.entries, { it.displayName }, vm::setAppLanguage)
                        if (fireSettings) action("Motion & reading", navigates = true) { openSetting("motion") }
                        }
                        if (!fireSettings || selection == "motion") {
                        val context = androidx.compose.ui.platform.LocalContext.current
                        val reduced = com.torve.android.tv.settings.rememberTvReduceMotionPreference()
                        toggle(localizedUiText("Reduce motion"), reduced) { com.torve.android.tv.settings.setTvReduceMotionEnabled(context, it) }
                        val rotateBanners = com.torve.android.tv.settings.rememberTvHomeCarouselPreference()
                        toggle(stringResource(R.string.tv_auto_rotate_home_banners), rotateBanners) {
                            com.torve.android.tv.settings.setTvHomeCarouselEnabled(context, it)
                        }
                        val scrollPlots = com.torve.android.tv.settings.rememberTvSynopsisScrollPreference()
                        toggle(stringResource(R.string.tv_auto_scroll_synopses), scrollPlots) {
                            com.torve.android.tv.settings.setTvSynopsisScrollEnabled(context, it)
                        }
                        }
                        if (selection == "Display") toggle(localizedUiText("Hide watched titles in discovery"), state.hideWatched, vm::setHideWatched)
                    }
                    "Trakt" -> {
                        TvServiceStatus("Trakt", state.traktConnected, state.traktUser?.username)
                        action(localizedUiText(if (state.traktConnected) "Sync now" else "Connect Trakt"),
                            com.torve.android.tv.components.tvSettingsLabel(if (state.traktSyncing) "Syncing your history…" else "History, ratings and lists"),
                            !state.traktLoading && !state.traktSyncing && !state.isPollingTrakt) {
                            if (state.traktConnected) vm.syncTraktNow() else vm.startTraktDeviceAuth()
                        }
                        state.traktDeviceCode?.let { auth(localizedUiText("Connect Trakt"), it.verificationUrl, it.userCode, state.isPollingTrakt) }
                        if (state.traktConnected) {
                            action(localizedUiText("Reconnect"), localizedUiText("Authorize Trakt again"), !state.traktLoading && !state.isPollingTrakt, onClick = vm::startTraktDeviceAuth)
                            action(localizedUiText("Disconnect"), localizedUiText("Remove the Trakt connection from this TV"), onClick = vm::disconnectTrakt)
                        }
                        note(if (state.traktSyncSuccess) "History is up to date." else state.traktError)
                    }
                    "SIMKL" -> {
                        TvServiceStatus("SIMKL", state.simklConnected, state.simklUser?.username)
                        action(localizedUiText(if (state.simklConnected) "Check connection" else "Connect SIMKL"), enabled = !state.simklLoading && !state.isPollingSimkl) {
                            if (state.simklConnected) vm.checkSimklConnection() else vm.startSimklDeviceAuth()
                        }
                        state.simklDeviceCode?.let { auth(localizedUiText("Connect SIMKL"), it.verificationUrl, it.userCode, state.isPollingSimkl) }
                        if (state.simklConnected) {
                            action(localizedUiText("Reconnect"), enabled = !state.simklLoading && !state.isPollingSimkl, onClick = vm::startSimklDeviceAuth)
                            action(localizedUiText("Disconnect"), onClick = vm::disconnectSimkl)
                        }
                        note(state.simklError)
                    }
                    "Connections" -> {
                        val labels = listOf("Real-Debrid", "AllDebrid", "Premiumize", "TorBox")
                        action(localizedUiText("Service"), labels[DebridServiceType.entries.indexOf(state.debridProvider)]) {
                            choice = TvSettingsChoice("Streaming service", state.debridProvider.name,
                                DebridServiceType.entries.mapIndexed { i, value -> value.name to labels[i] }) {
                                vm.setDebridProvider(DebridServiceType.valueOf(it))
                            }
                        }
                        TvServiceStatus(labels[DebridServiceType.entries.indexOf(state.debridProvider)], state.debridConnected, state.debridUser?.username)
                        if (state.debridProvider == DebridServiceType.REAL_DEBRID || state.debridProvider == DebridServiceType.ALL_DEBRID)
                            action(localizedUiText("Connect with a code"), localizedUiText("Authorize from your phone"), !state.debridLoading && !state.isPollingDebrid, onClick = vm::startDebridDeviceAuth)
                        state.debridDeviceCode?.let { auth(localizedUiText("Connect service"), it.verificationUrl, it.userCode, state.isPollingDebrid) }
                        field(localizedUiText("API key"), state.debridApiKey, true, vm::setDebridApiKey)
                        action(localizedUiText("Save & connect"), enabled = state.debridApiKey.isNotBlank() && !state.debridLoading, onClick = vm::connectDebridWithApiKey)
                        if (state.debridConnected) action(localizedUiText("Disconnect this service"), onClick = vm::disconnectDebrid)
                        note(state.debridError)
                    }
                    "AI" -> {
                        action(localizedUiText("Provider"), state.aiProvider.label) {
                            choice = TvSettingsChoice("AI Search provider", state.aiProvider.name,
                                com.torve.data.ai.AiProvider.entries.map { it.name to it.label }) { vm.setAiProvider(com.torve.data.ai.AiProvider.valueOf(it)) }
                        }
                        field(localizedUiText("API key"), state.activeAiApiKey, true, vm::updateActiveAiApiKeyInput)
                        action(localizedUiText("Save & test"), enabled = !state.aiKeyValidating && state.activeAiApiKey.isNotBlank(), onClick = vm::saveAndValidateAiApiKey)
                        note(state.aiKeyValidationResult)
                    }
                    "NzbDAV" -> {
                        val saved = nzbState.status is NzbdavStatus.Connected
                        if (fireSettings) {
                            val status = when (val current = nzbState.status) {
                                is NzbdavStatus.Connected -> if (current.degraded) "Needs attention" else "Configured"
                                NzbdavStatus.Loading -> "Checking…"
                                NzbdavStatus.NotConfigured -> "Not set up"
                                NzbdavStatus.ConnectionFailed -> when {
                                    state.personalDataUserId == null -> "Sign in to Torve"
                                    else -> "Could not check status"
                                }
                            }
                            if (!saved && state.personalDataUserId == null) action("Account setup", "Sign in to Torve", navigates = true) { openSetting("account") }
                            else action("Account setup", status, enabled = false) {}
                        }
                        field(localizedUiText("Server URL"), nzbState.baseUrl, change = nzb::updateBaseUrl)
                        field(localizedUiText("API key"), nzbState.apiKey, true, nzb::updateApiKey)
                        if (fireSettings) toggle(if (saved) "Enabled" else "Enable after setup", nzbState.enabled, nzb::setEnabled)
                        else action(localizedUiText("Enabled"), localizedUiText(if (nzbState.enabled) "On" else "Off")) { nzb.setEnabled(!nzbState.enabled) }
                        action(localizedUiText("Test connection"), enabled = !nzbState.isTesting) { nzb.test() }
                        action(localizedUiText("Save"), enabled = !nzbState.isSaving) { nzb.save() }
                        if (!fireSettings) action(localizedUiText("Remove"), enabled = !nzbState.isRemoving) { nzb.remove() }
                        else if (saved) action(localizedUiText("Remove"), enabled = !nzbState.isRemoving) {
                            choice = TvSettingsChoice("Remove NzbDAV?", "cancel", listOf("cancel" to "Cancel", "remove" to "Remove")) {
                                if (it == "remove") nzb.remove()
                            }
                        } else if (nzbState.status == NzbdavStatus.ConnectionFailed && nzbState.baseUrl.isNotBlank()) {
                            action("Retry connection", onClick = nzb::refreshStatus)
                        }
                        note(when(nzbState.lastTestResult) { NzbdavTestResult.Saved -> "Connection saved"; NzbdavTestResult.Ok -> "Connection successful"; NzbdavTestResult.DegradedOk -> "Connected with limited availability"; NzbdavTestResult.Removed -> "Connection removed"; NzbdavTestResult.MissingFields -> "Enter a server URL and API key."; null -> null; else -> "Check the server URL and API key, then test again." })
                    }
                    "about" -> {
                        val updater = next(com.torve.android.update.usesVpsReleaseUpdates(com.torve.android.BuildConfig.FLAVOR))
                        FireUpdateRow(Modifier.focusRequester(updater).controlNavigation(updater)
                            .onFocusChanged { if (it.isFocused) recordFocus(updater) })
                        action("Support", "support@torve.app", navigates = true) { openSetting("support") }
                        action("Report a problem", navigates = true, onClick = report)
                        action("Terms of use", navigates = true) { openSetting("terms") }
                        action("Privacy & legal", navigates = true) { openSetting("legal") }
                        action("Connection tests", navigates = true) { openSetting("tests") }
                    }
                    "support" -> {
                        action("Report a problem", navigates = true, onClick = report)
                        action("Connection tests", navigates = true) { openSetting("tests") }
                        action("Email support", "support@torve.app") {
                            runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_SENDTO,
                                android.net.Uri.parse("mailto:support@torve.app"))) }.onFailure {
                                android.widget.Toast.makeText(ctx, "support@torve.app", android.widget.Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                    "ratings", "providers" -> {
                        val prefs = state.ratingPrefs
                        @Composable fun provider(source: RatingSource) {
                            val on = source in prefs.enabledProviders &&
                                (source != RatingSource.TORVE || prefs.showTorveScoreOnDetailPage)
                            toggle(source.displayName, on) { enabled ->
                                val next = (prefs.enabledProviders - source) + listOfNotNull(source.takeIf { enabled })
                                vm.updateRatingPrefs(prefs.copy(enabledProviders = next,
                                    showTorveScoreOnDetailPage = if (source == RatingSource.TORVE) enabled else prefs.showTorveScoreOnDetailPage))
                            }
                        }
                        if (selection == "providers") RatingSource.entries.forEach { provider(it) }
                        else {
                            toggle("Show on details", prefs.showRatingsOnDetailPage) { vm.updateRatingPrefs(prefs.copy(showRatingsOnDetailPage = it)) }
                            toggle("Show on posters", rememberTvPosterRatingsPreference()) { setTvPosterRatingsEnabled(ctx, it) }
                            action("Rating providers", prefs.enabledProviders.filter { it != RatingSource.TORVE || prefs.showTorveScoreOnDetailPage }.joinToString { it.displayName }, navigates = true) { openSetting("providers") }
                            pick("Maximum badges", prefs.maxRatingsOnCard, (1..5).toList(), Int::toString) { vm.updateRatingPrefs(prefs.copy(maxRatingsOnCard = it)) }
                            provider(RatingSource.TORVE)
                            action("Additional data", "OMDb", navigates = true) { openSetting("OMDb") }
                            action("Reset preferences") {
                                choice = TvSettingsChoice("Reset preferences", "keep",
                                    listOf("keep" to "Cancel", "reset" to "Reset ratings and badges")) {
                                    if (it == "reset") {
                                        vm.updateRatingPrefs(RatingDisplayPrefs())
                                        setTvPosterRatingsEnabled(ctx, true)
                                    }
                                }
                            }
                        }
                    }
                    "cards" -> {
                        val context = androidx.compose.ui.platform.LocalContext.current
                        val prefs = remember { context.getSharedPreferences("tv_prefs", android.content.Context.MODE_PRIVATE) }
                        var titles by remember { mutableStateOf(prefs.getBoolean("tv_show_poster_titles", true)) }
                        toggle(localizedUiText("Poster titles"), titles) { titles = it; prefs.edit().putBoolean("tv_show_poster_titles", it).apply() }
                        val columns = com.torve.android.tv.settings.rememberTvSeeAllPosterColumnsPreference()
                        pick(localizedUiText("Posters per row in See All"), columns, com.torve.android.tv.settings.TV_SEE_ALL_POSTER_COLUMN_OPTIONS, { it.toString() }) { com.torve.android.tv.settings.setTvSeeAllPosterColumns(context, it) }
                        if (fireSettings) {
                            toggle("Ratings on posters", rememberTvPosterRatingsPreference()) { setTvPosterRatingsEnabled(ctx, it) }
                            toggle("Remaining episodes", state.showRemainingEpisodes, vm::setShowRemainingEpisodes)
                        }
                        if (state.cardStylePresets.isNotEmpty()) {
                            pick(localizedUiText("Default card preset"), state.globalDefaultPresetId ?: state.cardStylePresets.first().presetId,
                                state.cardStylePresets.map { it.presetId }, { id -> state.cardStylePresets.firstOrNull { it.presetId == id }?.name ?: id }, vm::setDefaultCardStylePreset)
                        }
                    }
                    "Browsing", "preview_pages" -> if (fireSettings) {
                        val owner = state.personalDataUserId
                        val preview = rememberTvFocusPreviewPolicy(owner)
                        if (selection == "preview_pages") {
                            TV_FOCUS_PREVIEW_PAGES.forEach { (page, title) ->
                                toggle(title, preview.enabled(page)) { setTvFocusPreview(ctx, owner, "page:$page", it) }
                            }
                        } else {
                            val enabled = preview.choices[TV_PREVIEW_TRAILERS] == true
                            toggle("Play trailers", enabled) { setTvFocusPreview(ctx, owner, TV_PREVIEW_TRAILERS, it) }
                            if (enabled) {
                                val sound = com.torve.android.tv.components.TV_PREVIEW_SOUND
                                val fallback = com.torve.android.tv.components.TV_PREVIEW_YOUTUBE
                                val now = stringResource(R.string.tv_preview_now)
                                pick("Start after", rememberTvPreviewDelay(owner), previewDelaysMs,
                                    { ms -> if (ms == 0) now else java.text.NumberFormat.getInstance().format(ms / 1000.0) + " s" },
                                    { ms -> setTvPreviewDelay(ctx, owner, ms) })
                                toggle("Preview sound", preview.choices[sound] == true) { setTvFocusPreview(ctx, owner, sound, it) }
                                toggle("Allow YouTube fallback", preview.choices[fallback] == true) { setTvFocusPreview(ctx, owner, fallback, it) }
                            }
                            toggle("Expand posters everywhere", preview.global) { setTvFocusPreview(ctx, owner, "global", it) }
                            if (!preview.global) action("Choose pages", "Individual settings", navigates = true) { openSetting("preview_pages") }
                        }
                    } else {
                        val preview = com.torve.android.tv.settings.rememberTvFocusPreviewPolicy(state.personalDataUserId)
                        val context = androidx.compose.ui.platform.LocalContext.current
                        toggle(localizedUiText("Global Focus Preview"), preview.global) {
                            com.torve.android.tv.settings.setTvFocusPreview(context, state.personalDataUserId, "global", it)
                        }
                        val trailerKey = com.torve.android.tv.components.TV_PREVIEW_TRAILERS
                        toggle(stringResource(R.string.tv_preview_trailers), preview.choices[trailerKey] == true) {
                            com.torve.android.tv.settings.setTvFocusPreview(context, state.personalDataUserId, trailerKey, it)
                        }
                        if (preview.choices[trailerKey] == true) {
                            val soundKey = com.torve.android.tv.components.TV_PREVIEW_SOUND
                            val fallbackKey = com.torve.android.tv.components.TV_PREVIEW_YOUTUBE
                            toggle(stringResource(R.string.tv_preview_youtube), preview.choices[fallbackKey] == true) {
                                com.torve.android.tv.settings.setTvFocusPreview(context, state.personalDataUserId, fallbackKey, it)
                            }
                            note(stringResource(R.string.tv_preview_source_hint))
                            val immediate = stringResource(R.string.tv_preview_now)
                            val timing = com.torve.android.tv.settings.rememberTvPreviewDelay(state.personalDataUserId)
                            pick(stringResource(R.string.tv_preview_delay), timing,
                                com.torve.android.tv.settings.previewDelaysMs,
                                { ms -> if (ms == 0) immediate else java.text.NumberFormat.getInstance().format(ms / 1000.0) + " s" },
                                { ms -> com.torve.android.tv.settings.setTvPreviewDelay(context, state.personalDataUserId, ms) })
                            toggle(stringResource(R.string.tv_preview_sound), preview.choices[soundKey] == true) {
                                com.torve.android.tv.settings.setTvFocusPreview(context, state.personalDataUserId, soundKey, it)
                            }
                        }
                        note(stringResource(R.string.tv_preview_trailers_hint))
                        note(localizedUiText(if (preview.global) "Expanding landscape on every movie and TV poster row. Your individual choices are kept."
                            else "Choose pages below. On any poster row, hold OK or press Menu to override that row. Expanded cards replace the hero while focused."))
                        if (!preview.global) {
                            com.torve.android.tv.settings.TV_FOCUS_PREVIEW_PAGES.forEach { (page, title) ->
                                toggle(title, preview.enabled(page)) {
                                    com.torve.android.tv.settings.setTvFocusPreview(context, state.personalDataUserId, "page:$page", it)
                                }
                            }
                        }
                        note(localizedUiText("Layout choices are saved for this profile on this Fire TV."))
                    }
                    "Badges" -> action(localizedUiText("Remaining episodes"), localizedUiText(if (state.showRemainingEpisodes) "Shown" else "Hidden")) { vm.setShowRemainingEpisodes(!state.showRemainingEpisodes) }
                    else -> note(localizedUiText("Choose a settings category on the left."))
                }
            }
        }
    }
}

@Composable
internal fun TvSettingsActionRow(title: String, detail: String? = null, enabled: Boolean = true,
    modifier: Modifier = Modifier, status: ProviderHealthStatus? = null, navigates: Boolean = false,
    detailMaxLines: Int = Int.MAX_VALUE, checked: Boolean? = null, onClick: () -> Unit) {
    if (fireSettings) {
        FireSettingsRow(parityLabel(title), detail?.let { parityLabel(it) }, enabled, modifier, status, navigates, checked, onClick)
        return
    }
    var focused by remember { mutableStateOf(false) }
    val statusLabel = status?.let { parityLabel(tvConnectionStatusLabel(it)) }
    val shape = RoundedCornerShape(20.dp)
    // A save/check can disable its own row. Keep its focus owner alive until
    // the viewer moves, and keep the action disabled during that interval.
    Surface({ if (enabled) onClick() }, enabled = enabled || focused, shape = shape,
        color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.fillMaxWidth().semantics { if (!enabled) disabled() }.onFocusChanged { focused = it.isFocused }
            .padding(4.dp).tvLiquidGlass(focused, enabled = enabled)) {
        Row(Modifier.heightIn(min = 60.dp).padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(parityLabel(title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                if (!detail.isNullOrBlank()) Text(parityLabel(detail), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = detailMaxLines, overflow = TextOverflow.Ellipsis)
            }
            if (status != null) Box(Modifier.padding(start = 12.dp).size(10.dp)
                .background(when (status) {
                    ProviderHealthStatus.GREEN -> Color(0xFF48C78E)
                    ProviderHealthStatus.RED -> Color(0xFFF16D78)
                    ProviderHealthStatus.YELLOW -> Color(0xFFE5AC4C)
                    else -> Color(0xFF858B9C)
                }, CircleShape).testTag("settings.status.${status.name}")
                .semantics { stateDescription = statusLabel.orEmpty() })
            if (navigates) Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.padding(start = 12.dp).size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun TvServiceStatus(name: String, connected: Boolean, account: String? = null) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .35f)) {
        Row(Modifier.fillMaxWidth().padding(18.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            val status = parityLabel(if (connected) "Connected" else "Not connected")
            Text(account?.takeIf { connected }?.let { "$status · $it" } ?: status,
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
