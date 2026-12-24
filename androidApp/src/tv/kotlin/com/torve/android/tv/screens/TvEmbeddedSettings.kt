package com.torve.android.tv.screens

import androidx.compose.foundation.focusGroup
import com.torve.android.tv.components.LocalFireForm
import com.torve.android.tv.components.fireFormRow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.torve.android.remote.TorveRemoteDialog
import com.torve.android.tv.components.TvClickToEditOutlinedTextField
import com.torve.android.tv.components.TvSettingsDialogSurface
import com.torve.android.tv.components.TvSettingsStyle
import com.torve.android.tv.components.tvLiquidGlass
import com.torve.android.tv.components.tvSettingsLabel
import com.torve.android.ui.community.EmbeddedSettingsControls
import com.torve.android.ui.community.ExtensionsScreen
import com.torve.android.ui.community.LocalEmbeddedSettingsControls
import com.torve.android.ui.community.SettingsPaneDialog
import kotlinx.coroutines.flow.first

@Composable
internal fun TvEmbeddedSettings(entry: FocusRequester, onFocus: (FocusRequester) -> Unit, content: @Composable () -> Unit) {
    val controls = remember(entry) { TvEmbeddedSettingsControls(entry) }
    Box(Modifier.fillMaxSize().focusRequester(entry)
        .onFocusChanged { if (it.hasFocus) onFocus(entry) }.focusGroup()) {
        CompositionLocalProvider(LocalEmbeddedSettingsControls provides controls, content = content)
    }
}

@Composable
internal fun TvExtensionsScreen(onBack: () -> Unit) {
    val entry = remember { FocusRequester() }
    TvSettingsStyle {
        TvEmbeddedSettings(entry, {}) { ExtensionsScreen(onBack = onBack, isTv = true) }
    }
}

@Composable
internal fun TvMediaServerSettingsDialog(title: String, entry: FocusRequester, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val controls = remember(entry) { TvEmbeddedSettingsControls(entry) }
    TvSettingsStyle {
        CompositionLocalProvider(LocalEmbeddedSettingsControls provides controls) {
            SettingsPaneDialog(title, onDismiss, dismissLabel = "Close") { content() }
        }
    }
}

private class TvEmbeddedSettingsControls(private val entry: FocusRequester) : EmbeddedSettingsControls {
    @Composable
    override fun Action(title: String, detail: String?, enabled: Boolean, modifier: Modifier, navigates: Boolean, onClick: () -> Unit) {
        TvSettingsActionRow(title, detail, enabled, modifier, navigates = navigates,
            checked = if (navigates) null else when (detail) { "On" -> true; "Off" -> false; else -> null },
            onClick = onClick)
    }

    @Composable
    override fun Field(value: String, onChange: (String) -> Unit, label: String, secure: Boolean, enabled: Boolean, modifier: Modifier) {
        val transformation = if (secure) PasswordVisualTransformation() else VisualTransformation.None
        if (enabled) TvClickToEditOutlinedTextField(value, onChange, { Text(tvSettingsLabel(label)) }, true,
            modifier = modifier.fillMaxWidth(), visualTransformation = transformation)
        else if (LocalFireForm.current) {
            Row(modifier.fillMaxWidth().heightIn(min = 45.dp).fireFormRow(false).padding(horizontal = 13.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(tvSettingsLabel(label), Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (value.isNotEmpty()) Text(if (secure) "••••••" else value, Modifier.weight(1f), textAlign = TextAlign.End)
            }
        } else OutlinedTextField(value, onChange, modifier = modifier.fillMaxWidth(), enabled = false, singleLine = true,
            label = { Text(tvSettingsLabel(label)) }, visualTransformation = transformation)
    }

    @Composable
    override fun SectionTab(title: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
        var focused by remember { mutableStateOf(false) }
        Surface(onClick = onClick, shape = RoundedCornerShape(if (LocalFireForm.current) 6.dp else 16.dp), color = Color.Transparent,
            contentColor = if (LocalFireForm.current && (focused || selected)) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = modifier.semantics { role = Role.Tab; this.selected = selected }
                .onFocusChanged { focused = it.isFocused }.tvLiquidGlass(focused, selected, cornerRadius = 16.dp)) {
            Box(Modifier.heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                Text(tvSettingsLabel(title), style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
            }
        }
    }

    @Composable
    override fun Dialog(title: String, onDismiss: () -> Unit, dismissLabel: String, confirmLabel: String?,
        confirmEnabled: Boolean, onConfirm: () -> Unit, initialFocus: FocusRequester?,
        content: @Composable ColumnScope.() -> Unit) {
        TorveRemoteDialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            val window = LocalWindowInfo.current
            val cancel = remember { FocusRequester() }
            val panel = LocalFireForm.current
            val shape = RoundedCornerShape(if (panel) 0.dp else 20.dp)
            val bounds = if (panel) Modifier.fillMaxHeight().width(390.dp) else
                Modifier.padding(20.dp).width(460.dp).heightIn(max = 460.dp).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            Box(Modifier.fillMaxSize(), contentAlignment = if (panel) Alignment.CenterEnd else Alignment.Center) {

                Surface(shape = shape, color = TvSettingsDialogSurface, contentColor = MaterialTheme.colorScheme.onSurface,
                    modifier = bounds) {
                    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(tvSettingsLabel(title), style = MaterialTheme.typography.headlineSmall)
                        if (panel) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Column(Modifier.weight(1f, fill = panel).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
                        if (panel) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        if (confirmLabel != null) Action(confirmLabel, null, confirmEnabled, Modifier, false, onConfirm)
                        Action(dismissLabel, null, true, Modifier.focusRequester(cancel), false, onDismiss)
                    }
                }
            }
            LaunchedEffect(initialFocus) {
                snapshotFlow { window.isWindowFocused }.first { it }
                withFrameNanos { }
                runCatching { (initialFocus ?: cancel).requestFocus() }.onFailure { runCatching { cancel.requestFocus() } }
            }
        }
    }

    @Composable
    override fun Choice(title: String, detail: String, selected: String, options: List<Pair<String, String>>,
        enabled: Boolean, modifier: Modifier, onSelect: (String) -> Unit) {
        val origin = remember { FocusRequester() }
        var choice by remember { mutableStateOf(false) }
        var restore by remember { mutableStateOf(false) }
        Action(title, detail, enabled, modifier.focusRequester(origin), true) { choice = true }
        if (choice) TvSettingsChoiceDialog(TvSettingsChoice(title, selected, options, onSelect)) {
            restore = true
            choice = false
        }
        val window = LocalWindowInfo.current
        LaunchedEffect(choice, restore) {
            if (!choice && restore) {
                snapshotFlow { window.isWindowFocused }.first { it }
                withFrameNanos { }
                if (runCatching { origin.requestFocus() }.isFailure) runCatching { entry.requestFocus() }
                restore = false
            }
        }
    }
}
