package com.torve.android.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.torve.android.R
import com.torve.data.subtitles.OpenSubtitlesClient
import com.torve.presentation.settings.OpenSubtitlesKeySaveResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal enum class OpenSubtitlesKeyCheck(val message: Int) {
    VERIFIED(R.string.opensubtitles_key_verified),
    REJECTED(R.string.opensubtitles_key_rejected),
    RATE_LIMITED(R.string.opensubtitles_key_rate_limited),
    UNAVAILABLE(R.string.opensubtitles_key_test_failed),
}

internal suspend fun testMobileOpenSubtitlesKey(client: OpenSubtitlesClient): OpenSubtitlesKeyCheck {
    val result = withTimeoutOrNull(12_000L) { client.searchSubtitlesPage(imdbId = "tt0111161", languages = "en") }
    return when {
        result == null -> OpenSubtitlesKeyCheck.UNAVAILABLE
        result.failure == null -> OpenSubtitlesKeyCheck.VERIFIED
        result.failure == "HTTP 401" || result.failure == "HTTP 403" -> OpenSubtitlesKeyCheck.REJECTED
        result.failure == "HTTP 429" -> OpenSubtitlesKeyCheck.RATE_LIMITED
        else -> OpenSubtitlesKeyCheck.UNAVAILABLE
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MobileOpenSubtitlesSettings(
    saved: Boolean,
    synced: Boolean,
    saveKey: suspend (String) -> OpenSubtitlesKeySaveResult,
    testKey: suspend () -> OpenSubtitlesKeyCheck,
) {
    var draft by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var storageMessage by remember { mutableStateOf<Int?>(null) }
    var connectionMessage by remember { mutableStateOf<OpenSubtitlesKeyCheck?>(null) }
    val scope = rememberCoroutineScope()

    fun run(save: String? = null) {
        if (busy) return
        busy = true
        storageMessage = null
        connectionMessage = null
        scope.launch {
            try {
                if (save != null) {
                    val result = saveKey(save)
                    storageMessage = when (result) {
                        OpenSubtitlesKeySaveResult.DEVICE_ONLY -> R.string.opensubtitles_key_device
                        OpenSubtitlesKeySaveResult.SYNCED -> R.string.opensubtitles_key_synced
                        OpenSubtitlesKeySaveResult.SYNC_FAILED -> R.string.opensubtitles_key_sync_failed
                        OpenSubtitlesKeySaveResult.REMOVED -> R.string.opensubtitles_key_removed
                        OpenSubtitlesKeySaveResult.REMOVE_SYNC_FAILED -> R.string.opensubtitles_key_remove_failed
                    }
                    if (result == OpenSubtitlesKeySaveResult.REMOVE_SYNC_FAILED) return@launch
                    draft = ""
                    if (result == OpenSubtitlesKeySaveResult.REMOVED) return@launch
                }
                connectionMessage = try {
                    testKey()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    OpenSubtitlesKeyCheck.UNAVAILABLE
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                storageMessage = R.string.opensubtitles_key_save_failed
            } finally {
                busy = false
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val status = storageMessage ?: when {
            !saved -> R.string.opensubtitles_key_missing
            synced -> R.string.opensubtitles_key_synced
            else -> R.string.opensubtitles_key_device
        }
        Text(stringResource(status),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("mobile.opensubtitles.storage"),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(
            draft, { draft = it; connectionMessage = null; storageMessage = null },
            modifier = Modifier.fillMaxWidth().testTag("mobile.opensubtitles.key"),
            label = { Text(stringResource(R.string.settings_api_key)) }, singleLine = true, enabled = !busy,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { run(draft.trim()) }, enabled = draft.isNotBlank() && !busy,
                modifier = Modifier.testTag("mobile.opensubtitles.save")) {
                Text(stringResource(R.string.integrations_save_test))
            }
            if (saved) {
                OutlinedButton(onClick = { run() }, enabled = !busy) {
                    Text(stringResource(R.string.opensubtitles_key_test_saved))
                }
                TextButton(onClick = { run("") }, enabled = !busy) {
                    Text(stringResource(R.string.opensubtitles_key_remove))
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        connectionMessage?.let { result ->
            Text(stringResource(result.message),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("mobile.opensubtitles.connection"),
                color = if (result == OpenSubtitlesKeyCheck.VERIFIED) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.error)
        }
    }
}
