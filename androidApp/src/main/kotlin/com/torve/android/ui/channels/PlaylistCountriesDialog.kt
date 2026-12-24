package com.torve.android.ui.channels

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.torve.android.R
import com.torve.android.ui.components.*
import com.torve.domain.repository.PlaylistCountry
import com.torve.presentation.channels.PlaylistCountrySetup
import java.util.Locale

internal fun playlistCountryName(code: String, locale: Locale, other: String): String = when {
    code == "OTHER" -> other
    code.length == 2 -> Locale.Builder().runCatching { setRegion(code).build().getDisplayCountry(locale) }.getOrNull()
        ?.ifBlank { code } ?: code
    else -> code
}

/** Ticked countries first, then by name, with unlabelled groups last. */
internal fun playlistCountryOrder(setup: PlaylistCountrySetup, locale: Locale, other: String): List<PlaylistCountry> {
    val names = java.text.Collator.getInstance(locale)
    return setup.countries.sortedWith(
        compareBy<PlaylistCountry> { it.code !in setup.selected }.thenBy { it.code == "OTHER" }
            .thenBy(names) { playlistCountryName(it.code, locale, other) },
    )
}

@Composable
internal fun PlaylistCountriesDialog(
    setup: PlaylistCountrySetup,
    onToggle: (String) -> Unit,
    onConfirm: (everything: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    val other = stringResource(R.string.playlist_countries_other)
    val rows = remember(setup.playlistId, setup.countries, locale) { playlistCountryOrder(setup, locale, other) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth().fillMaxHeight(.88f).padding(horizontal = 16.dp).testTag("playlist_countries"),
            shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.playlist_countries_title), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.playlist_countries_subtitle), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    items(rows, key = { it.code }) { country ->
                        val ticked = country.code in setup.selected
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
                            .toggleable(ticked, role = Role.Checkbox) { onToggle(country.code) }
                            .testTag("playlist_country_${country.code}"),
                            verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(ticked, onCheckedChange = null, Modifier.padding(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(playlistCountryName(country.code, locale, other), style = MaterialTheme.typography.bodyLarge)
                                Text(stringResource(R.string.playlist_countries_groups, country.channelGroups,
                                    country.movieGroups + country.seriesGroups), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                Button({ onConfirm(false) }, Modifier.fillMaxWidth().testTag("playlist_countries_load"),
                    enabled = setup.selected.isNotEmpty()) {
                    Text(stringResource(R.string.playlist_countries_load, setup.selected.size))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onDismiss) {
                        Text(stringResource(if (setup.firstImport) R.string.playlist_countries_later else R.string.common_cancel))
                    }
                    TextButton({ onConfirm(true) }, Modifier.testTag("playlist_countries_everything")) {
                        Text(stringResource(R.string.playlist_countries_everything))
                    }
                }
            }
        }
    }
}

/** Shown above an empty Live tab while the list waits for its countries. */
@Composable
internal fun PlaylistCountriesPending(onChoose: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.playlist_countries_pending), style = MaterialTheme.typography.titleMedium)
        Button(onChoose) { Text(stringResource(R.string.playlist_countries_setting)) }
    }
}
