package com.torve.desktop.ui.v2.nzbmovies

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.torve.desktop.adult.IndexerIssue
import com.torve.desktop.ui.l10n.ds
import com.torve.desktop.ui.theme.TorveDesktopThemeTokens

@Composable
internal fun IndexerNotice(issue: IndexerIssue, retry: () -> Unit) {
    val colors = TorveDesktopThemeTokens.colors
    Row(Modifier.fillMaxWidth().padding(start = 72.dp, end = 24.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(ds(issue.label), Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
        TextButton(onClick = retry) { Text(ds("Retry"), color = colors.accent) }
    }
}
