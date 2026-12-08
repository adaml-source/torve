package com.torve.android.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.torve.android.ui.community.LocalEmbeddedSettingsControls
import com.torve.android.ui.community.parityLabel

@Composable
internal fun MediaServerSettingsAction(
    title: String, modifier: Modifier = Modifier, enabled: Boolean = true, secondary: Boolean = false,
    detail: String? = null, navigates: Boolean = false, onClick: () -> Unit,
) {
    val pane = LocalEmbeddedSettingsControls.current
    if (pane != null) pane.Action(title, detail, enabled, modifier, navigates, onClick)
    else if (secondary) TextButton(onClick, modifier, enabled) { Text(parityLabel(title)) }
    else Button(onClick, modifier, enabled) { Text(parityLabel(title)) }
}

@Composable
internal fun MediaServerSettingsField(
    value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier,
    secret: Boolean = false, enabled: Boolean = true,
) {
    val pane = LocalEmbeddedSettingsControls.current
    if (pane != null) pane.Field(value, onChange, label, secret, enabled, modifier)
    else OutlinedTextField(value, onChange, modifier.fillMaxWidth(), label = { Text(parityLabel(label)) },
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        singleLine = true, enabled = enabled)
}

@Composable
internal fun SavedMediaServerSetting(
    name: String, url: String, enabled: Boolean, modifier: Modifier = Modifier, onRemove: () -> Unit,
) {
    if (LocalEmbeddedSettingsControls.current != null) {
        Text(name, style = MaterialTheme.typography.titleSmall)
        MediaServerSettingsAction("Remove server", modifier, enabled, secondary = true, detail = url, onClick = onRemove)
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            MediaServerSettingsAction("Remove server", modifier, enabled, secondary = true, onClick = onRemove)
        }
    }
}
