package com.torve.android.tv.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import com.torve.android.BuildConfig
import com.torve.android.tv.components.*
import com.torve.android.tv.settings.rememberTvFocusPreviewPolicy
import com.torve.android.ui.community.SettingsMenuEntry
import com.torve.android.update.*
import com.torve.domain.providerhealth.ProviderHealthEntry
import com.torve.presentation.settings.SettingsUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun fireServerState(name: String, state: SettingsUiState): String = when {
    name == "Jellyfin" && !state.optionalAppFeatures.jellyfin -> "Off"
    name == "Jellyfin" && state.jellyfinConfigured -> "Configured"
    name == "Emby" && state.embyServers.isNotEmpty() -> "Configured"
    name == "Plex" && (state.plexConnected || state.plexServers.isNotEmpty()) -> "Configured"
    name != "Jellyfin" && state.personalDataUserId == null -> "Sign in to Torve"
    else -> "Set up"
}

internal fun fireServiceName(service: ProviderHealthEntry, state: SettingsUiState): String =
    when (service.providerKey) {
        "library:plex_jellyfin" -> when {
            state.plexServers.isNotEmpty() || state.plexConnected -> "Plex"
            state.jellyfinConfigured -> "Jellyfin"
            else -> service.label
        }
        else -> service.label
    }

@Composable
internal fun fireSettingsValue(row: SettingsMenuEntry, state: SettingsUiState): String {
    val guest = state.personalDataUserId == null
    return when (row.id) {
        "account_devices" -> if (guest) "Guest" else "Signed in"
        "account_backup", "backup" -> if (guest) "Sign in" else "Save or restore"
        "servers" -> if (state.serverLibraryConfigured) "Configured" else "Set up"
        "plex", "jellyfin", "emby" -> fireServerState(row.title, state)
        "debrid" -> if (state.debridConnected) "Connected" else "Set up"
        "source_tools" -> "Usenet, Kodi & requests"
        "video" -> state.minQuality.label + " – " + state.maxQuality.label
        "advanced_playback" -> if (state.autoPlayEnabled) state.autoSourceMode.label else "Manual"
        "episodes" -> state.nextEpisodeMode.label
        "remote" -> state.seekStepSeconds.toString() + " seconds"
        "buffers" -> state.nextEpisodePreparationMode.label
        "display" -> state.themeMode.name.lowercase().replaceFirstChar { it.uppercase() } + " · " + state.appLanguage.displayName
        "browsing_style" -> if (rememberTvFocusPreviewPolicy(state.personalDataUserId).choices[TV_PREVIEW_TRAILERS] == true) "On" else "Off"
        "tracking" -> "Trakt, SIMKL"
        "trakt" -> if (state.traktConnected) "Connected" else "Not connected"
        "simkl" -> if (state.simklConnected) "Connected" else "Not connected"
        "tests" -> "View status"
        else -> row.summary
    }
}

@Composable
internal fun FireLegalDocument(selection: String, first: FocusRequester, back: () -> Unit) {
    val terms = selection == "terms"
    val asset = if (terms) "terms.html" else "privacy.html"
    val url = "https://torve.app/$asset"
    val document = rememberTvDocumentContentState(url = url, fallbackAssetName = asset)
    TvDocumentModal(tvSettingsLabel(if (terms) "Terms of use" else "Privacy & legal"), first, back) {
        when (document) {
            TvDocumentContentState.Loading -> CircularProgressIndicator()
            is TvDocumentContentState.Ready -> Column(Modifier.fillMaxSize()) {
                val remote = document.source == TvDocumentSource.REMOTE
                if (!remote) Text(androidx.compose.ui.res.stringResource(com.torve.android.R.string.tv_settings_document_fallback_title))
                TvHtmlDocumentPane(html = document.html, baseUrl = if (remote) url else "file:///android_asset/$asset",
                    focusRequester = first, modifier = Modifier.weight(1f))
            }
            is TvDocumentContentState.Error -> Text(url)
        }
    }
}

@Composable
internal fun FireUpdateRow(modifier: Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var update by remember { mutableStateOf<AvailableAppUpdate?>(null) }
    var message by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    FireSettingsRow(tvSettingsLabel("Version"), BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")", false) {}
    if (usesVpsReleaseUpdates(BuildConfig.FLAVOR)) {
        FireSettingsRow(tvSettingsLabel(if (update == null) "Check for updates" else "Install update"),
            tvSettingsLabel(message), !checking, modifier, navigates = true) {
            val available = update
            if (available != null) {
                context.startActivity(AppUpdateActivity.createIntent(context, available))
            } else {
                checking = true
                message = "Checking…"
                scope.launch {
                    try {
                        update = AppUpdateChecker.checkForUpdate()
                        message = update?.version ?: "Up to date"
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        message = "Unable to check. Try again."
                    } finally {
                        checking = false
                    }
                }
            }
        }
    }
}
