package com.torve.desktop.ui.onboarding

import com.torve.desktop.ui.l10n.ds

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.torve.desktop.ui.components.TorveBanner
import com.torve.desktop.ui.components.TorveBannerTone
import com.torve.desktop.ui.components.TorveGhostButton
import com.torve.desktop.ui.components.TorvePrimaryButton
import com.torve.desktop.ui.theme.TorveDesktopThemeTokens

/** Outcome-first onboarding which keeps implementation-specific service names
 * behind the guided connection routes. */
@Composable
fun DesktopSetupIntentHub(
    onSetUpStreamingSources: () -> Unit,
    onAddFolders: () -> Unit,
    onConnectPersonalLibrary: () -> Unit,
    onAddLiveTv: () -> Unit,
    onSkipForNow: () -> Unit,
    onShowQrReceive: () -> Unit,
    isCompleting: Boolean = false,
    completionError: String? = null,
    modifier: Modifier = Modifier,
) {
    val colors = TorveDesktopThemeTokens.colors

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = ds("Where’s your media?"),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = colors.textPrimary,
        )
        Text(
            text = ds("Choose one to start. Add more any time in Sources."),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )

        completionError?.let {
            TorveBanner(
                title = "Setup couldn't continue",
                description = it,
                tone = TorveBannerTone.Error,
            )
        }

        Spacer(Modifier.height(8.dp))

        TorvePrimaryButton(ds("Media server"), onConnectPersonalLibrary, Modifier.fillMaxWidth(), !isCompleting)
        Text(ds("Plex, Jellyfin or Emby"), color = colors.textSecondary)
        TorveGhostButton(ds("Folders and drives"), onAddFolders, Modifier.fillMaxWidth(), !isCompleting)
        TorveGhostButton(ds("Live TV"), onAddLiveTv, Modifier.fillMaxWidth(), !isCompleting)
        Text(ds("M3U or Xtream playlist"), color = colors.textSecondary)
        TorveGhostButton(ds("Streaming services"), onSetUpStreamingSources, Modifier.fillMaxWidth(), !isCompleting)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TorveGhostButton(
                text = "Skip and explore",
                onClick = onSkipForNow,
                enabled = !isCompleting,
            )
            TorveGhostButton(
                text = "Receive from another device",
                onClick = onShowQrReceive,
                enabled = !isCompleting,
            )
        }

        if (isCompleting) {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    modifier = Modifier.height(24.dp).widthIn(max = 24.dp),
                    strokeWidth = 2.dp,
                    color = colors.accent,
                )
            }
        }
    }
}
