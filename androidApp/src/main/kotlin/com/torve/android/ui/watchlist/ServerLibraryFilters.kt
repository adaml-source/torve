package com.torve.android.ui.watchlist

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.torve.android.R
import com.torve.android.ui.community.parityLabel
import com.torve.data.integrations.*
import com.torve.presentation.library.ServerLibraryUiState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** One draft and one apply action; choosing several filters never starts several competing loads. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable internal fun ServerLibraryFiltersDialog(state: ServerLibraryUiState, tv: Boolean, contentFilters: Boolean,
    onApply: (ServerLibraryFilters, String, String) -> Unit, onRetryOptions: () -> Unit, onDismiss: () -> Unit) {
    var draft by remember { mutableStateOf(state.query.filters) }
    var watched by remember { mutableStateOf(state.query.watched) }
    var type by remember { mutableStateOf(state.query.type) }
    var picker by remember { mutableStateOf<String?>(null) }
    var returnIndex by remember { mutableIntStateOf(0) }
    val fields = remember { List(6) { FocusRequester() } }
    val apply = remember { FocusRequester() }
    val any = stringResource(R.string.server_library_any)
    val locale = LocalConfiguration.current.locales[0]
    fun score(value: Double) = String.format(locale, "%.1f / 10", value)
    val allGenres = parityLabel("All genres")
    val labels = mapOf("genre" to stringResource(R.string.server_library_genre),
        "from" to stringResource(R.string.server_library_year_from), "through" to stringResource(R.string.server_library_year_through),
        "imdb" to stringResource(R.string.server_library_min_imdb), "watched" to stringResource(R.string.server_library_watch_status),
        "type" to stringResource(R.string.server_library_content_type))
    val years = (state.filterOptions.years.ifEmpty { (java.time.Year.now().value + 2 downTo 1900).toList() } +
        listOfNotNull(draft.fromYear, draft.throughYear)).distinct().sortedDescending()
    val watchChoices = listOf("all" to parityLabel("All titles"), "unwatched" to parityLabel("Unwatched"), "watched" to parityLabel("Watched"))
    val typeChoices = listOf("all" to parityLabel("All types"), "movie" to parityLabel("Movies"), "show" to parityLabel("TV shows"))
    val genreName = state.filterOptions.genres.firstOrNull { it.key == draft.genre }?.title ?: allGenres
    val rows = if (contentFilters) listOf("genre", "from", "through", "imdb", "watched", "type") else listOf("watched")
    val values = mapOf("genre" to genreName, "from" to (draft.fromYear?.toString() ?: any),
        "through" to (draft.throughYear?.toString() ?: any), "imdb" to (draft.minImdbScore?.let(::score) ?: any),
        "watched" to watchChoices.first { it.first == watched }.second, "type" to typeChoices.first { it.first == type }.second)
    Dialog(onDismissRequest = { if (picker != null) picker = null else onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = !tv)) {
        val window = LocalWindowInfo.current
        Surface(Modifier.widthIn(max = 600.dp).fillMaxWidth().heightIn(max = if (tv) 480.dp else 650.dp)
            .testTag("library.server.filters.dialog"), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(picker?.let(labels::get) ?: stringResource(R.string.server_library_filters), style = MaterialTheme.typography.headlineSmall)
                if (picker == null) {
                    if (contentFilters) Text(stringResource(R.string.server_library_imdb_filter_help), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        rows.forEachIndexed { index, key ->
                            ServerLibraryAction("${labels[key]}: ${values[key]}", { returnIndex = index; picker = key }, tv, quiet = tv,
                                modifier = Modifier.fillMaxWidth().focusRequester(fields[index]).focusProperties {
                                    if (tv) { up = if (index == 0) FocusRequester.Cancel else fields[index - 1]
                                        down = if (index == rows.lastIndex) apply else fields[index + 1] }
                                }.onFocusChanged { if (it.isFocused) returnIndex = index }, tag = "library.server.filters.$key")
                        }
                        if (state.isLoadingFilters) Text(stringResource(R.string.server_library_loading_filters), style = MaterialTheme.typography.bodySmall)
                        if (state.filterOptionsError != null) {
                            Text(stringResource(R.string.server_library_filter_error), style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = onRetryOptions) { Text(parityLabel("Try again")) }
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        ServerLibraryAction(stringResource(R.string.server_library_apply_filters), { onApply(draft, watched, type) }, tv,
                            modifier = Modifier.focusRequester(apply), tag = "library.server.filters.apply")
                        TextButton(onClick = { draft = ServerLibraryFilters(); watched = "all"; type = "all" }, modifier = Modifier.testTag("library.server.filters.clear")) {
                            Text(stringResource(R.string.server_library_clear_filters))
                        }
                        TextButton(onClick = onDismiss, modifier = Modifier.testTag("library.server.filters.cancel")) { Text(parityLabel("Cancel")) }
                    }
                } else {
                    val key = picker!!
                    val selected = when (key) { "genre" -> draft.genre.orEmpty(); "from" -> draft.fromYear?.toString().orEmpty()
                        "through" -> draft.throughYear?.toString().orEmpty(); "imdb" -> draft.minImdbScore?.toString().orEmpty(); "watched" -> watched; else -> type }
                    val choices = when (key) {
                        "genre" -> listOf("" to allGenres) + state.filterOptions.genres.map { it.key to it.title }
                        "from", "through" -> listOf("" to any) + years.map { it.toString() to it.toString() }
                        "imdb" -> listOf("" to any) + (1..20).map { (it / 2.0).toString() to score(it / 2.0) }
                        "watched" -> watchChoices
                        else -> typeChoices
                    }
                    key(key) { ServerLibraryFilterChoices(choices, selected, tv) { value ->
                        when (key) {
                            "genre" -> draft = draft.copy(genre = value.takeIf(String::isNotEmpty))
                            "from" -> { val year = value.toIntOrNull(); draft = draft.copy(fromYear = year,
                                throughYear = draft.throughYear?.takeIf { year == null || it >= year }) }
                            "through" -> { val year = value.toIntOrNull(); draft = draft.copy(throughYear = year,
                                fromYear = draft.fromYear?.takeIf { year == null || it <= year }) }
                            "imdb" -> draft = draft.copy(minImdbScore = value.toDoubleOrNull())
                            "watched" -> watched = value
                            else -> type = value
                        }
                        picker = null
                    } }
                    if (key == "genre" && state.isLoadingFilters) Text(stringResource(R.string.server_library_loading_filters), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { picker = null }) { Text(stringResource(R.string.server_library_back_to_filters)) }
                    BackHandler { picker = null }
                }
                LaunchedEffect(picker, tv) {
                    if (tv && picker == null) {
                        snapshotFlow { window.isWindowFocused }.first { it }; withFrameNanos { }
                        runCatching { fields[returnIndex.coerceAtMost(rows.lastIndex)].requestFocus() }
                    }
                }
            }
        }
    }
}

@Composable private fun ServerLibraryFilterChoices(choices: List<Pair<String, String>>, selected: String, tv: Boolean, choose: (String) -> Unit) {
    val index = choices.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    val state = rememberLazyListState(initialFirstVisibleItemIndex = index)
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    val scope = rememberCoroutineScope()
    LazyColumn(Modifier.heightIn(max = 300.dp).fillMaxWidth().focusGroup().testTag("library.server.filters.choices"),
        state = state, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        itemsIndexed(choices, key = { _, value -> value.first }) { position, value ->
            val requester = requesters.getOrPut(value.first) { FocusRequester() }
            ServerLibraryAction((if (value.first == selected) "✓  " else "") + value.second, { choose(value.first) }, tv, quiet = tv,
                modifier = Modifier.fillMaxWidth().focusRequester(requester).onPreviewKeyEvent { event ->
                    val delta = when (event.key) { Key.DirectionDown -> 1; Key.DirectionUp -> -1; else -> 0 }
                    val target = position + delta
                    if (!tv || event.type != KeyEventType.KeyDown || delta == 0 || target !in choices.indices) false else {
                        scope.launch {
                            state.scrollToItem(target)
                            repeat(8) {
                                withFrameNanos { }
                                val targetRequester = requesters[choices[target].first]
                                if (targetRequester != null && runCatching { targetRequester.requestFocus() }.isSuccess) return@launch
                            }
                        }
                        true
                    }
                },
                tag = "library.server.filters.choice.${value.first.ifEmpty { "any" }}")
        }
    }
    LaunchedEffect(Unit) { if (tv) { withFrameNanos { }; runCatching { requesters[choices[index].first]?.requestFocus() } } }
}
