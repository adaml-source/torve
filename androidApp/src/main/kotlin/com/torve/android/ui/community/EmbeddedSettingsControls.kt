package com.torve.android.ui.community

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation

internal interface EmbeddedSettingsControls {
    @Composable
    fun Action(title: String, detail: String?, enabled: Boolean, modifier: Modifier, navigates: Boolean, onClick: () -> Unit)

    @Composable
    fun Field(value: String, onChange: (String) -> Unit, label: String, secure: Boolean, enabled: Boolean, modifier: Modifier)

    @Composable
    fun Choice(title: String, detail: String, selected: String, options: List<Pair<String, String>>,
        enabled: Boolean = true, modifier: Modifier = Modifier, onSelect: (String) -> Unit)

    @Composable
    fun SectionTab(title: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit)

    @Composable
    fun Dialog(title: String, onDismiss: () -> Unit, dismissLabel: String, confirmLabel: String?,
        confirmEnabled: Boolean, onConfirm: () -> Unit, initialFocus: FocusRequester?,
        content: @Composable ColumnScope.() -> Unit)
}

internal val LocalEmbeddedSettingsControls = staticCompositionLocalOf<EmbeddedSettingsControls?> { null }

@Composable
internal fun SettingsPaneAction(title: String, detail: String? = null, enabled: Boolean = true,
    modifier: Modifier = Modifier, navigates: Boolean = false, onClick: () -> Unit) {
    val pane = LocalEmbeddedSettingsControls.current
    if (pane != null) pane.Action(title, detail, enabled, modifier, navigates, onClick)
    else CommunityAction(title, onClick, modifier, enabled)
}

@Composable
internal fun SettingsPaneField(value: String, onChange: (String) -> Unit, label: String,
    secure: Boolean = false, enabled: Boolean = true, modifier: Modifier = Modifier) {
    val pane = LocalEmbeddedSettingsControls.current
    if (pane != null) pane.Field(value, onChange, label, secure, enabled, modifier)
    else OutlinedTextField(value, onChange, modifier = modifier, enabled = enabled, singleLine = true,
        label = { Text(parityLabel(label)) },
        visualTransformation = if (secure) PasswordVisualTransformation() else VisualTransformation.None)
}

@Composable
internal fun SettingsPaneDialog(
    title: String, onDismiss: () -> Unit, dismissLabel: String = "Cancel", confirmLabel: String? = null,
    confirmEnabled: Boolean = true, onConfirm: () -> Unit = {}, initialFocus: FocusRequester? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val pane = LocalEmbeddedSettingsControls.current
    if (pane != null) {
        pane.Dialog(title, onDismiss, dismissLabel, confirmLabel, confirmEnabled, onConfirm, initialFocus, content)
    } else {
        AlertDialog(onDismissRequest = onDismiss, title = { Text(parityLabel(title)) }, text = { Column(content = content) },
            confirmButton = {
                if (confirmLabel != null) TextButton(onClick = onConfirm, enabled = confirmEnabled) { Text(parityLabel(confirmLabel)) }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text(parityLabel(dismissLabel)) } })
    }
}
