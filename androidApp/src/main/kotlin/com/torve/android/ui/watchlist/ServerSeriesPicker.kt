package com.torve.android.ui.watchlist

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.torve.android.ui.community.parityLabel
import com.torve.data.integrations.*
import com.torve.presentation.library.*
import kotlinx.coroutines.flow.first
import org.koin.mp.KoinPlatform

@Composable internal fun ServerSeriesHeading(show: String, selection: String, tv: Boolean, selectable: Boolean, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().testTag("library.server.seriesHeading"), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(show, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center, modifier = Modifier.testTag("library.server.showTitle"))
        if (selectable) ServerLibraryAction(selection, onClick, tv, Icons.Rounded.KeyboardArrowDown, tag = "library.server.seriesSelector")
        else Text(selection, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun ServerSeriesPicker(entry: ServerLibraryEntry, connection: ServerLibraryConnection, owner: String,
    tv: Boolean, onDismiss: () -> Unit, onSelect: (ServerLibraryEntry) -> Unit) {
    val controller = remember { KoinPlatform.getKoin().get<ServerLibraryViewModel>() }
    val state by controller.state.collectAsState()
    var seasons by remember { mutableStateOf(entry.type == "season") }
    val parent = if (seasons) entry.showEntry() else entry.seasonEntry()
    DisposableEffect(controller) { onDispose { controller.close() } }
    LaunchedEffect(parent?.id) { parent?.let { controller.open(connection.provider, connection.url, it.id, null, owner) } }
    val content: @Composable () -> Unit = {
        ServerSeriesPickerContent(entry, state, seasons, owner, tv, { seasons = true }, { value ->
            onSelect(parent?.let { value.withParent(it) } ?: value)
        }, { entry.showEntry()?.let(onSelect) }, controller::reload, controller::loadMore)
    }
    if (tv) AlertDialog(onDismissRequest = onDismiss, title = { Text(entry.showEntry()?.title ?: parityLabel("Seasons & Episodes")) },
        text = content, confirmButton = { TextButton(onClick = onDismiss) { Text(parityLabel("Done")) } })
    else ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background) {
        Text(entry.showEntry()?.title ?: parityLabel("Seasons & Episodes"), style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.fillMaxWidth().padding(16.dp), textAlign = TextAlign.Center)
        content(); Spacer(Modifier.height(20.dp))
    }
}

@Composable internal fun ServerSeriesPickerContent(entry: ServerLibraryEntry, state: ServerLibraryUiState, seasons: Boolean,
    owner: String, tv: Boolean, chooseSeason: () -> Unit, onSelect: (ServerLibraryEntry) -> Unit, goToShow: () -> Unit,
    retry: () -> Unit = {}, more: () -> Unit = {}) {
    val initial = remember { FocusRequester() }
    val selectedId = if (seasons) entry.seasonEntry()?.id else entry.id
    val focusId = selectedId?.takeIf { id -> state.entries.any { it.id == id } } ?: state.entries.firstOrNull()?.id
    val window = LocalWindowInfo.current
    LaunchedEffect(tv, focusId) {
        if (tv && focusId != null) { snapshotFlow { window.isWindowFocused }.first { it }; withFrameNanos { }; runCatching { initial.requestFocus() } }
    }
    Column(Modifier.fillMaxWidth().testTag("library.server.seriesPicker"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!seasons) ServerLibraryAction(entry.seasonEntry()?.title ?: parityLabel("Choose season"), chooseSeason, tv,
            Icons.Rounded.KeyboardArrowDown, tag = "library.server.picker.chooseSeason")
        Column(Modifier.fillMaxWidth().heightIn(max = if (tv) 340.dp else 480.dp).verticalScroll(rememberScrollState())) {
            state.entries.forEach { item ->
                var focused by remember(item.id) { mutableStateOf(false) }
                Row((if (item.id == focusId) Modifier.focusRequester(initial) else Modifier).fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused }.clip(MaterialTheme.shapes.medium)
                    .border(if (tv && focused) 2.dp else 0.dp, if (focused) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent, MaterialTheme.shapes.medium)
                    .selectable(item.id == selectedId, role = Role.RadioButton) { onSelect(item) }
                    .testTag("library.server.picker.item.${item.id}").padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    ServerArtwork(item.poster ?: item.backdrop, owner, Modifier.width(if (seasons) 42.dp else 104.dp)
                        .height(if (seasons) 63.dp else 59.dp).clip(MaterialTheme.shapes.small))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(item.title, style = MaterialTheme.typography.bodyMedium)
                        val caption = if (seasons) item.childCount?.let { "$it ${parityLabel(if (it == 1) "Episode" else "Episodes")}" } else item.index?.let { "E$it" }
                        caption?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    if (item.id == selectedId) Icon(Icons.Rounded.CheckCircle, parityLabel("Selected"), tint = MaterialTheme.colorScheme.primary)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .4f))
            }
            if (state.isLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (state.error != null) ServerLibraryAction(parityLabel("Try again"), retry, tv)
            else if (!state.isLoading && state.entries.isEmpty()) Text(parityLabel("No items are available on this server."), Modifier.padding(16.dp))
            if (state.nextOffset != null) ServerLibraryAction(parityLabel("Load more"), more, tv, enabled = !state.isLoading)
        }
        if (entry.showEntry() != null) ServerLibraryAction(parityLabel("Go to Show"), goToShow, tv,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), tag = "library.server.picker.goToShow")
    }
}
