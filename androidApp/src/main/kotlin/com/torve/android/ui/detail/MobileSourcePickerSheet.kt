package com.torve.android.ui.detail

import com.torve.android.ui.community.parityLabel as localizedUiText

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import com.torve.android.ui.system.TorveModalBottomSheet as ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.torve.android.ui.theme.Amber
import com.torve.android.ui.theme.Charcoal
import com.torve.android.ui.theme.Snow
import com.torve.android.ui.theme.Torve
import com.torve.data.integrations.LibraryServerPlayback
import com.torve.data.integrations.PlexMediaPlayback
import com.torve.domain.lanlibrary.PlaybackRoute
import com.torve.presentation.tvhome.TvSourcePickerOption
import com.torve.presentation.tvhome.TvSourcePickerState
import com.torve.presentation.tvhome.TvSourceTier

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MobileSourcePickerSheet(
    state: TvSourcePickerState,
    onSelect: (TvSourcePickerOption) -> Unit,
    onDismiss: () -> Unit,
    plexAudio: List<String>? = null,
    onSelectPlex: () -> Unit = {},
    plexSources: List<PlexMediaPlayback> = emptyList(),
    onSelectPlexSource: (PlexMediaPlayback) -> Unit = {},
    librarySources: List<LibraryServerPlayback> = emptyList(),
    onSelectLibrarySource: (LibraryServerPlayback) -> Unit = {},
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Charcoal,
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 8.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = localizedUiText("Choose source"),
                style = MaterialTheme.typography.titleLarge,
                color = Snow,
                fontWeight = FontWeight.Bold,
            )
            state.providerIssue?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = Amber,
                )
            }
            if (plexSources.isEmpty() && plexAudio != null) {
                PlexSourceRow(localizedUiText("Play from Plex"), plexAudio, onClick = onSelectPlex)
            }
            for (source in plexSources) {
                PlexSourceRow(source.sourceLabel, source.audioLanguages, audioDescription = source.audioDescription,
                    subtitles = source.subtitleDescription) { onSelectPlexSource(source) }
            }
            for (source in librarySources) {
                PlexSourceRow("${source.provider} · ${source.server.name}", emptyList(), provider = source.provider) {
                    onSelectLibrarySource(source)
                }
            }
            val hasPlex = plexSources.isNotEmpty() || plexAudio != null || librarySources.isNotEmpty()
            state.options.filterNot { hasPlex && it.route == PlaybackRoute.ReDownload }.forEach { option ->
                MobileSourceRow(option = option, onClick = { onSelect(option) })
            }
            if (!state.canAutoPlay && !hasPlex) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = localizedUiText("No source is ready right now. Add a download or configure a provider."),
                    style = MaterialTheme.typography.bodySmall,
                    color = Torve.colors.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun PlexSourceRow(label: String, audio: List<String>, provider: String = "Plex",
    audioDescription: String? = null, subtitles: String? = null, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall, color = Snow)
        if (provider == "Plex") PhonePlexBadge(PhonePlexAvailability(audio))
        audioDescription?.let { PlexSourceTrackInfo("Audio", it) }
        subtitles?.let { PlexSourceTrackInfo("Subtitles", it) }
    }
}

@Composable
internal fun PlexSourceTrackInfo(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(localizedUiText(label), Modifier.width(80.dp), style = MaterialTheme.typography.bodySmall,
            color = Torve.colors.textSecondary)
        Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = Snow)
    }
}

@Composable
private fun MobileSourceRow(
    option: TvSourcePickerOption,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = "${option.label} - ${localizedUiText(option.tier.displayLabel())}",
            style = MaterialTheme.typography.titleSmall,
            color = if (option.tier == TvSourceTier.BEST) Amber else Snow,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = localizedUiText(option.hint),
            style = MaterialTheme.typography.bodySmall,
            color = Torve.colors.textSecondary,
        )
    }
}

private fun TvSourceTier.displayLabel(): String = when (this) {
    TvSourceTier.BEST -> "Best"
    TvSourceTier.FALLBACK -> "Fallback"
    TvSourceTier.RE_DOWNLOAD -> "Download to play"
}
