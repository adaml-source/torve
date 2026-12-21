package com.torve.android.ui.watchlist

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.torve.data.integrations.ServerLibraryEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Server artwork must keep its authenticated, memory-only loader. The layout follows
 * Focus Preview's landscape card, synopsis and single focus-owned horizontal anchor. */
@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun ServerLibraryFocusPreviewGrid(
    entries: List<ServerLibraryEntry>, scope: String, columns: Int, restoredId: String?,
    first: FocusRequester, header: FocusRequester, rail: FocusRequester?,
    requesters: MutableMap<String, FocusRequester>, modifier: Modifier = Modifier,
    onFocused: (ServerLibraryEntry, FocusRequester) -> Unit, onOpen: (ServerLibraryEntry) -> Unit, onOptions: (ServerLibraryEntry) -> Unit, registerEntry: ((() -> Unit)?) -> Unit,
    presentation: @Composable (ServerLibraryEntry) -> ServerLibraryEntry,
    footer: @Composable ColumnScope.() -> Unit,
) {
    val restoredIndex = entries.indexOfFirst { it.id == restoredId }.coerceAtLeast(0)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = restoredIndex / columns)
    val coroutine = rememberCoroutineScope()
    var active by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<String?>(null) }
    fun requester(index: Int) = requesters.getOrPut(entries[index].id) { if (index == 0) first else FocusRequester() }
    fun move(index: Int) {
        val item = entries.getOrNull(index) ?: return
        pending = item.id
        coroutine.launch {
            try { list.scrollToItem(index / columns) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: IllegalArgumentException) { if (pending == item.id) pending = null; return@launch }
            // The target row first measures with the requested card at its left edge.
            // Only then hand focus to its attached node, including offscreen columns.
            repeat(8) {
                withFrameNanos { }
                if (pending != item.id) return@launch
                runCatching { requester(index).requestFocus() }
                if (active == item.id) { pending = null; return@launch }
            }
            if (pending == item.id) pending = null
        }
    }
    val enter by rememberUpdatedState(newValue = { move(entries.indexOfFirst { it.id == restoredId }.coerceAtLeast(0)) })
    DisposableEffect(Unit) {
        registerEntry { enter() }
        onDispose { registerEntry(null) }
    }
    val density = LocalDensity.current
    val captionHeight = with(density) {
        MaterialTheme.typography.bodySmall.lineHeight.toDp() +
            MaterialTheme.typography.bodyMedium.lineHeight.toDp() * 3f +
            MaterialTheme.typography.labelMedium.lineHeight.toDp()
    } + 32.dp
    BoxWithConstraints(modifier.onFocusChanged { if (!it.hasFocus) active = null }) {
        val gap = 14.dp
        val available = (maxWidth - 60.dp - gap * (columns - 1)).coerceAtLeast(80.dp)
        val imageHeight = (available / (16f / 9f + (columns - 1) * 2f / 3f))
            .coerceIn(80.dp, (maxHeight - captionHeight - 28.dp).coerceAtLeast(80.dp))
        val posterWidth = imageHeight * 2f / 3f
        val previewWidth = imageHeight * 16f / 9f
        LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(18.dp),
            contentPadding = PaddingValues(vertical = 8.dp), modifier = Modifier.fillMaxSize().testTag("library.server.focusPreview")) {
            items((entries.size + columns - 1) / columns, key = { "row:$it" }) { row ->
                val start = row * columns
                val rowEntries = entries.subList(start, minOf(start + columns, entries.size))
                val initial = restoredIndex.takeIf { it / columns == row }?.rem(columns) ?: 0
                val horizontal = rememberLazyListState(initialFirstVisibleItemIndex = initial)
                val anchored = rowEntries.indexOfFirst { it.id == (pending ?: active) }.takeIf { it >= 0 }
                remember(anchored) { anchored?.let { horizontal.requestScrollToItem(it) }; Unit }
                LazyRow(state = horizontal, horizontalArrangement = Arrangement.spacedBy(gap),
                    contentPadding = PaddingValues(start = 30.dp, end = (maxWidth - previewWidth - 30.dp).coerceAtLeast(30.dp)),
                    modifier = Modifier.fillMaxWidth().height(imageHeight + captionHeight + 12.dp)) {
                    itemsIndexed(rowEntries, key = { _, item -> item.id }) { column, item ->
                        val index = start + column
                        val focus = remember(item.id) { requester(index) }
                        val expanded = active == item.id
                        val display = presentation(item)
                        ServerLibraryPreviewTile(display, scope, expanded, imageHeight, captionHeight,
                            Modifier.width(if (expanded) previewWidth else posterWidth).focusRequester(focus)
                                .onPreviewKeyEvent { event ->
                                    if (event.type != KeyEventType.KeyDown) false else when (event.key) {
                                        Key.DirectionLeft -> { if (column > 0) move(index - 1); true }
                                        Key.DirectionRight -> { if (column < rowEntries.lastIndex) move(index + 1); true }
                                        Key.DirectionUp -> { if (row == 0) header.requestFocus() else move(index - columns); true }
                                        Key.DirectionDown -> if (start + columns < entries.size) {
                                            move((index + columns).coerceAtMost(entries.lastIndex)); true
                                        } else false
                                        else -> false
                                    }
                                },
                            onFocused = { active = item.id; onFocused(item, focus) }, onOptions = { onOptions(display) }, onClick = { onOpen(display) })
                    }
                }
            }
            item(key = "footer") { Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), content = footer) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable private fun ServerLibraryPreviewTile(item: ServerLibraryEntry, scope: String, expanded: Boolean,
    imageHeight: Dp, captionHeight: Dp, modifier: Modifier, onFocused: () -> Unit, onOptions: () -> Unit, onClick: () -> Unit) {
    val visible = remember { BringIntoViewRequester() }
    val activation = rememberServerLibraryPosterActivation(onClick, onOptions)
    LaunchedEffect(expanded) { if (expanded) visible.bringIntoView() }
    val shape = RoundedCornerShape(10.dp)
    val seed = item.presentation?.mediaItem
    val cleanBackdrop = (seed?.titlelessBackdropUrl ?: seed?.backdropUrl)?.takeIf { it.startsWith("https://") }
    var cleanBackdropFailed by remember(cleanBackdrop) { mutableStateOf(false) }
    val useCleanBackdrop = expanded && cleanBackdrop != null && !cleanBackdropFailed
    Column(modifier.bringIntoViewRequester(visible), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().height(imageHeight).onFocusChanged { if (it.isFocused) onFocused() }
            .clip(shape).border(if (expanded) 3.dp else 0.dp, if (expanded) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
            .then(activation.keys).combinedClickable(onClick = activation.click, onLongClick = activation.longClick).testTag("library.server.title.${item.id}")) {
            ServerArtwork(if (useCleanBackdrop) null else if (expanded) item.backdrop ?: item.poster else item.poster ?: item.backdrop, scope,
                Modifier.fillMaxSize(), publicUrl = cleanBackdrop.takeIf { useCleanBackdrop }, description = item.title,
                onLoaded = { if (useCleanBackdrop && !it) cleanBackdropFailed = true })
            item.quality?.let { Text(it, Modifier.padding(6.dp).background(Color.Black.copy(alpha = .8f), RoundedCornerShape(4.dp))
                .padding(horizontal = 5.dp, vertical = 3.dp), color = Color.White, style = MaterialTheme.typography.labelSmall) }
            if (expanded) {
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .85f)))))
                ServerLibraryTitleArtwork(item.title, item.presentation?.logo, seed?.logoUrl, scope,
                    Modifier.align(Alignment.BottomStart).fillMaxWidth().height(80.dp).padding(10.dp),
                    textStyle = MaterialTheme.typography.titleLarge)
            }
            ServerLibraryPosterBadges(item, expanded)
        }
        if (expanded) Column(Modifier.fillMaxWidth().height(captionHeight).testTag("library.server.preview.${item.id}"),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val metadata = listOfNotNull(item.year?.toString(), seed?.runtime?.takeIf { it > 0 }?.let { "${it}m" },
                item.presentation?.contentRating?.takeIf { it.isNotBlank() }, item.quality)
            Text(metadata.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(seed?.overview?.takeIf { it.isNotBlank() } ?: item.summary, color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyMedium, minLines = 3, maxLines = 3, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("library.server.preview.synopsis.${item.id}"))
            Text(seed?.cast.orEmpty().take(6).joinToString(", ") { it.name }, color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun ServerLibraryBanner(entry: ServerLibraryEntry, scope: String) {
    val seed = entry.presentation?.mediaItem
    val background = MaterialTheme.colorScheme.background
    Box(Modifier.fillMaxWidth().height(116.dp).testTag("library.server.banner")) {
        ServerArtwork(entry.backdrop ?: entry.poster, scope, Modifier.fillMaxHeight().fillMaxWidth(.7f)
            .align(Alignment.CenterEnd), publicUrl = seed?.titlelessBackdropUrl ?: seed?.backdropUrl)
        Box(Modifier.fillMaxSize()
            .background(Brush.horizontalGradient(listOf(background, background, Color.Transparent)))
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent, background))))
        Column(Modifier.fillMaxHeight().fillMaxWidth(.63f).padding(start = 30.dp, top = 5.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ServerLibraryTitleArtwork(entry.title, entry.presentation?.logo, seed?.logoUrl, scope,
                Modifier.fillMaxWidth().height(40.dp), textStyle = MaterialTheme.typography.titleLarge)
            Text(listOfNotNull(entry.year?.toString(), entry.quality, entry.presentation?.contentRating)
                .joinToString(" · "), style = MaterialTheme.typography.bodySmall, maxLines = 1)
            Text(seed?.overview?.takeIf { it.isNotBlank() } ?: entry.summary, maxLines = 2,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
