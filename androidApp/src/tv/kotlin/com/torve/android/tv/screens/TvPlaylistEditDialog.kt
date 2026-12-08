package com.torve.android.tv.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.torve.android.R
import com.torve.android.remote.TorveRemoteDialog
import com.torve.android.tv.components.TvClickToEditOutlinedTextField
import com.torve.android.tv.components.TvSettingsDialogSurface
import com.torve.android.tv.components.tvSettingsLabel
import com.torve.domain.model.ChannelPlaylist
import com.torve.domain.model.PlaylistType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
internal fun TvPlaylistEditDialog(
    playlist: ChannelPlaylist,
    onDismiss: () -> Unit,
    onSave: suspend (name: String, address: String, username: String?, newPassword: String?) -> Unit,
    errorMessage: (Exception) -> String,
) {
    val isXtream = playlist.type == PlaylistType.XTREAM
    var name by remember(playlist.id) { mutableStateOf(playlist.name) }
    var address by remember(playlist.id) { mutableStateOf(if (isXtream) playlist.server.orEmpty() else playlist.url) }
    var username by remember(playlist.id) { mutableStateOf(playlist.username.orEmpty()) }
    var password by remember(playlist.id) { mutableStateOf("") }
    var saving by remember(playlist.id) { mutableStateOf(false) }
    var error by remember(playlist.id) { mutableStateOf<String?>(null) }
    val valid = name.isNotBlank() && address.isNotBlank() &&
        (!isXtream || (username.isNotBlank() && (password.isNotEmpty() || !playlist.password.isNullOrEmpty())))
    val initialFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()

    TorveRemoteDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val window = LocalWindowInfo.current
        Surface(
            modifier = Modifier.width(540.dp).heightIn(max = 470.dp).testTag("settings.playlist.edit"),
            shape = RoundedCornerShape(20.dp),
            color = TvSettingsDialogSurface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.tv_settings_playlist_edit), style = MaterialTheme.typography.headlineSmall)
                TvClickToEditOutlinedTextField(name, { name = it },
                    { Text(stringResource(R.string.tv_settings_playlist_name)) }, true,
                    Modifier.fillMaxWidth().focusRequester(initialFocus).testTag("settings.playlist.name"))
                val addressLabel = if (isXtream) R.string.tv_settings_xtream_server else R.string.tv_settings_playlist_url
                TvClickToEditOutlinedTextField(address, { address = it },
                    { Text(stringResource(addressLabel)) }, true, Modifier.fillMaxWidth())
                if (isXtream) {
                    TvClickToEditOutlinedTextField(username, { username = it },
                        { Text(stringResource(R.string.tv_settings_xtream_username)) }, true, Modifier.fillMaxWidth())
                    TvClickToEditOutlinedTextField(password, { password = it },
                        { Text(stringResource(R.string.tv_settings_playlist_new_password)) }, true,
                        Modifier.fillMaxWidth(), visualTransformation = PasswordVisualTransformation())
                    if (!playlist.password.isNullOrEmpty()) {
                        Text(stringResource(R.string.tv_settings_playlist_keep_password), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                error?.let { Text(tvSettingsLabel(it), color = MaterialTheme.colorScheme.error) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss, enabled = !saving) { Text(stringResource(R.string.common_cancel)) }
                    Button(enabled = valid && !saving, onClick = {
                        val editedName = name
                        val editedAddress = address
                        val editedUsername = username.takeIf { isXtream }
                        val editedPassword = password.takeIf { it.isNotEmpty() }
                        saving = true
                        error = null
                        scope.launch {
                            try {
                                onSave(editedName, editedAddress, editedUsername, editedPassword)
                                onDismiss()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                error = errorMessage(failure)
                            } finally {
                                saving = false
                            }
                        }
                    }) {
                        Text(stringResource(if (saving) R.string.tv_settings_playlist_saving else R.string.tv_settings_playlist_save))
                    }
                }
            }
        }
        LaunchedEffect(Unit) {
            snapshotFlow { window.isWindowFocused }.first { it }
            withFrameNanos { }
            initialFocus.requestFocus()
        }
    }
}
