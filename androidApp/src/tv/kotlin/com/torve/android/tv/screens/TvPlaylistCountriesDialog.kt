package com.torve.android.tv.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.torve.android.R
import com.torve.android.ui.channels.playlistCountryName
import com.torve.android.ui.channels.playlistCountryOrder
import com.torve.android.ui.theme.Amber
import com.torve.android.ui.theme.Charcoal
import com.torve.android.ui.theme.Graphite
import com.torve.android.ui.theme.Obsidian
import com.torve.android.ui.theme.Silver
import com.torve.android.ui.theme.Snow
import com.torve.presentation.channels.PlaylistCountrySetup

/** Asks which countries to import. A dialog window keeps the remote inside the question. */
@Composable
internal fun TvPlaylistCountriesDialog(
    setup: PlaylistCountrySetup,
    onToggle: (String) -> Unit,
    onConfirm: (everything: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    val other = stringResource(R.string.playlist_countries_other)
    // Ticked countries come first, but rows must not jump while they are being ticked.
    val rows = remember(setup.playlistId, setup.countries, locale) { playlistCountryOrder(setup, locale, other) }
    val confirm = remember { FocusRequester() }
    val later = remember { FocusRequester() }
    val currentRow = remember { FocusRequester() }
    var current by remember(rows) { mutableStateOf(rows.first().code) }
    var inList by remember { mutableStateOf(false) }
    val canLoad = setup.selected.isNotEmpty()
    // Back in the list goes to the buttons first, so a long list never costs the ticks.
    Dialog(onDismissRequest = { if (inList && canLoad) confirm.requestFocus() else onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // A new window ignores focus requests until Android has made it the active one.
        val windowFocused = LocalWindowInfo.current.isWindowFocused
        var placed by remember(setup.playlistId) { mutableStateOf(false) }
        LaunchedEffect(setup.playlistId, windowFocused) {
            if (!windowFocused || placed) return@LaunchedEffect
            withFrameNanos { }
            placed = runCatching { (if (canLoad) confirm else currentRow).requestFocus() }.isSuccess
        }
        Column(
            Modifier.fillMaxSize().background(Obsidian.copy(alpha = .94f)).padding(horizontal = 56.dp, vertical = 34.dp)
                .background(Charcoal, RoundedCornerShape(16.dp)).padding(24.dp).testTag("playlist_countries"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.playlist_countries_title), color = Snow, style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.playlist_countries_subtitle), color = Silver, style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                LazyColumn(Modifier.weight(1f).fillMaxHeight().onFocusChanged { inList = it.hasFocus }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(rows, key = { it.code }) { country ->
                        val ticked = country.code in setup.selected
                        var focused by remember { mutableStateOf(false) }
                        Row(
                            Modifier.fillMaxWidth()
                                .then(if (country.code == current) Modifier.focusRequester(currentRow) else Modifier)
                                // The nearest button could be "Load everything"; one wrong OK must not import it all.
                                .focusProperties { right = if (canLoad) confirm else later }
                                .onFocusChanged { focused = it.isFocused; if (it.isFocused) current = country.code }
                                .border(2.dp, if (focused) Amber else Color.Transparent, RoundedCornerShape(10.dp))
                                .background(if (ticked) Amber.copy(alpha = .16f) else Graphite.copy(alpha = .5f), RoundedCornerShape(10.dp))
                                .semantics { selected = ticked }
                                .testTag("playlist_country_${country.code}")
                                .clickable(role = Role.Checkbox) { onToggle(country.code) }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (ticked) Icon(Icons.Default.Check, null, Modifier.size(18.dp), Amber)
                            else androidx.compose.foundation.layout.Spacer(Modifier.width(18.dp))
                            Text(playlistCountryName(country.code, locale, other), Modifier.weight(1f), color = Snow,
                                style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(R.string.playlist_countries_groups, country.channelGroups,
                                country.movieGroups + country.seriesGroups), color = Silver, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                Column(Modifier.width(230.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    CountryAction(stringResource(R.string.playlist_countries_load, setup.selected.size), canLoad,
                        Modifier.fillMaxWidth().focusRequester(confirm).focusProperties { left = currentRow }
                            .testTag("playlist_countries_load")) { onConfirm(false) }
                    CountryAction(stringResource(if (setup.firstImport) R.string.playlist_countries_later else R.string.common_cancel),
                        true, Modifier.fillMaxWidth().focusRequester(later).focusProperties { left = currentRow }
                            .testTag("playlist_countries_later"), onDismiss)
                    CountryAction(stringResource(R.string.playlist_countries_everything), true,
                        Modifier.fillMaxWidth().focusProperties { left = currentRow }
                            .testTag("playlist_countries_everything")) { onConfirm(true) }
                }
            }
        }
    }
}

@Composable
private fun CountryAction(label: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Text(
        label,
        modifier.onFocusChanged { focused = it.isFocused }
            .background(if (focused) Amber else Graphite, RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        color = when { !enabled -> Silver.copy(alpha = .5f); focused -> Obsidian; else -> Snow },
        style = MaterialTheme.typography.labelLarge,
    )
}
