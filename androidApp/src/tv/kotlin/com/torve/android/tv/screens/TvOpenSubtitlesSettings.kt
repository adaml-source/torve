package com.torve.android.tv.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.torve.android.tv.components.tvSettingsLabel
import com.torve.android.ui.community.SettingsPaneAction
import com.torve.android.ui.community.SettingsPaneField
import com.torve.data.subtitles.OpenSubtitlesClient
import com.torve.presentation.settings.OpenSubtitlesKeySaveResult
import com.torve.presentation.settings.SettingsUiState
import com.torve.presentation.settings.SettingsViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.compose.koinInject

@Composable
internal fun TvOpenSubtitlesSettings(settings: SettingsUiState, model: SettingsViewModel, client: OpenSubtitlesClient = koinInject()) {
    val savedKey = settings.opensubtitlesApiKey
    var draft by remember(savedKey) { mutableStateOf(savedKey) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tvSettingsLabel(message ?: when {
            savedKey.isBlank() -> "No API key saved"
            settings.opensubtitlesAccountSynced -> "API key saved and synced to this profile."
            else -> "API key saved on this TV."
        }),
            Modifier.padding(horizontal = 18.dp).semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SettingsPaneField(draft, { draft = it; result = null; message = null }, "API key", secure = true, enabled = !busy)
        SettingsPaneAction(when {
            busy -> "Saving and testing…"
            draft.isBlank() && savedKey.isNotEmpty() -> "Remove API key"
            else -> "Save and test API key"
        }, enabled = !busy && (draft.isNotBlank() || savedKey.isNotBlank())) {
            busy = true
            message = null
            result = null
            scope.launch {
                try {
                    val outcome = model.saveOpenSubtitlesApiKey(draft)
                    message = when (outcome) {
                        OpenSubtitlesKeySaveResult.DEVICE_ONLY -> "API key saved on this TV."
                        OpenSubtitlesKeySaveResult.SYNCED -> "API key saved and synced to this profile."
                        OpenSubtitlesKeySaveResult.SYNC_FAILED -> "API key saved on this TV. Account sync failed. Try saving again."
                        OpenSubtitlesKeySaveResult.REMOVED -> "API key removed."
                        OpenSubtitlesKeySaveResult.REMOVE_SYNC_FAILED -> "Couldn’t remove the synced key. Try again."
                    }
                    if (outcome != OpenSubtitlesKeySaveResult.REMOVED && outcome != OpenSubtitlesKeySaveResult.REMOVE_SYNC_FAILED) {
                        val test = withTimeoutOrNull(12_000L) { client.searchSubtitlesPage(imdbId = "tt0111161", languages = "en") }
                        result = when {
                            test == null -> "OpenSubtitles didn’t respond. Try again."
                            test.failure == null -> "OpenSubtitles subtitle search works."
                            test.failure in listOf("HTTP 401", "HTTP 403") -> "OpenSubtitles rejected the API key."
                            test.failure == "HTTP 429" -> "OpenSubtitles is rate limiting requests. Try again later."
                            else -> "Couldn’t test OpenSubtitles. Check the connection and try again."
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    message = "Couldn’t save the OpenSubtitles API key."
                } finally {
                    busy = false
                }
            }
        }
        result?.let {
            Text(tvSettingsLabel(it), Modifier.padding(horizontal = 18.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
