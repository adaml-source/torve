package com.torve.android.tv.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.torve.android.tv.components.tvSettingsLabel as localizedUiText
import com.torve.domain.model.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal val liveBase = Color(0xFF0B0D12)
internal val liveGold = Color(0xFFFFCD59)
internal val liveGray = Color(0xFFB7BDC8)
internal val liveRule = Color(0xFF24262E)
private val liveTime = SimpleDateFormat("HH:mm", Locale.getDefault())
internal fun liveClock(ms: Long): String = liveTime.format(Date(ms))
internal fun EpgProgramme.rangeLabel() = liveClock(startTime) + " – " + liveClock(endTime)
internal fun EpgProgramme.relativeTime(now: Long) = when {
    now < startTime -> "Starts in " + ((startTime - now + 59_999) / 60_000) + " min"
    now < endTime -> ((endTime - now + 59_999) / 60_000).toString() + " min left"
    else -> "Finished"
}

@Composable
internal fun LiveText(value: String, size: Int = 12, color: Color = Color.White,
    modifier: Modifier = Modifier, bold: Boolean = false, lines: Int = 1) {
    Text(value, modifier, color, size.sp, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        maxLines = lines, lineHeight = (size + 3).sp, overflow = TextOverflow.Ellipsis)
}

/** A channel name that scrolls sideways while its row is focused, but only if it does not fit. */
@Composable
internal fun LiveName(value: String, size: Int, color: Color, focused: Boolean, modifier: Modifier = Modifier, lines: Int = 1) {
    var cut by remember(value, size, lines) { mutableStateOf(false) }
    val scroll = focused && cut
    Text(value, if (scroll) modifier.basicMarquee(iterations = 3, initialDelayMillis = 700, velocity = 40.dp) else modifier,
        color, size.sp, fontWeight = FontWeight.SemiBold, maxLines = if (scroll) 1 else lines, lineHeight = (size + 3).sp,
        softWrap = !scroll, overflow = if (scroll) TextOverflow.Clip else TextOverflow.Ellipsis,
        onTextLayout = { if (!scroll) cut = it.hasVisualOverflow })
}

@Composable
internal fun LiveLogo(station: Channel, title: String, modifier: Modifier = Modifier) {
    val logo = station.tvgLogo?.takeIf(String::isNotBlank)
    var loaded by remember(logo) { mutableStateOf(false) }
    Box(modifier.size(46.dp, 27.dp).clip(RoundedCornerShape(5.dp))
        .background(if (loaded) Color(0xFF1A1D24) else liveRule), contentAlignment = Alignment.Center) {
        if (!loaded) LiveText(title.split(' ').mapNotNull { it.firstOrNull() }.take(3).joinToString("").uppercase(), 11, liveGray)
        if (logo != null) AsyncImage(model = logo, contentDescription = null, contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().padding(2.dp), onSuccess = { loaded = true }, onError = { loaded = false })
    }
}

@Composable
private fun LiveStation(station: Channel, display: TvChannelPresentation, number: Int, favorite: Boolean,
    sparse: Boolean, focused: Boolean, modifier: Modifier) {
    Row(modifier.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        LiveText(number.toString(), 11, liveGray, Modifier.width(38.dp).testTag("channel_number:$number"))
        LiveLogo(station, display.title)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            val label = display.format.orEmpty()
            LiveName(display.title, if (sparse) 14 else 13,
                if (sparse && focused) liveGold else Color.White, focused, lines = if (label.isBlank() && !sparse) 2 else 1)
            if (!sparse && label.isNotBlank()) LiveText(label, 10, liveGray)
        }
        if (favorite) Icon(Icons.Default.Star, localizedUiText("Favorites"), Modifier.size(12.dp), tint = liveGold)
    }
}

// Shared geometry for the header and the visible station rows.
private val listInset = 12.dp
private val listStation = 181.dp
private const val nowWeight = .62f
private fun Modifier.listColumns(sparse: Boolean, header: Boolean = false, alternate: Boolean = false) = drawBehind {
    val inset = listInset.toPx()
    val available = size.width - 2 * inset
    val station = if (sparse) available * .49f else listStation.toPx()
    val first = inset + station - 8.dp.toPx()
    val second = first + if (sparse) available * .15f else (available - station) * nowWeight
    if (header) {
        drawRoundRect(Color(0xFF191D26), cornerRadius = CornerRadius(5.dp.toPx()))
    } else {
        drawRect(Color(0xFF11141C), size = Size(first, size.height))
        if (alternate) drawRect(Color.White.copy(alpha = .038f))
    }
    val pad = if (header) 5.dp.toPx() else 0f
    fun rule(x: Float) = drawLine(if (header) Color(0xFF515661) else Color(0xFF343944),
        Offset(x, pad), Offset(x, size.height - pad), 1.dp.toPx())
    rule(first)
    rule(second)
}

@Composable
private fun LiveListRow(item: EnrichedChannel, number: Int, current: EpgProgramme?, next: EpgProgramme?,
    now: Long, sparse: Boolean, favorite: Boolean, focused: Boolean, modifier: Modifier) {
    val station = item.channel
    val display = remember(station) { tvChannelPresentation(station) }
    Row(modifier.then(if (focused) Modifier.background(liveGold.copy(alpha = .12f), RoundedCornerShape(7.dp))
        .border(2.dp, liveGold, RoundedCornerShape(7.dp)) else Modifier)
        .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        LiveStation(station, display, number, favorite, sparse, focused,
            if (sparse) Modifier.weight(.49f) else Modifier.width(listStation))
        if (sparse) {
            val country = remember(station) { tvChannelCountry(station)?.let { resolveCountryName(it) ?: it } }
            LiveText(display.format ?: "—", 12, liveGray, Modifier.weight(.15f))
            LiveText(display.detail ?: country.orEmpty(), 12, liveGray, Modifier.weight(.22f))
            Box(Modifier.weight(.14f)) {
                if (focused) Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.PlayArrow, null, Modifier.size(15.dp), liveGold)
                    LiveText(localizedUiText(if (display.status == TvChannelEventStatus.FINISHED) "Details" else "Watch live"), 12, liveGold)
                }
            }
        } else {
            Column(Modifier.weight(nowWeight).padding(end = 14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (focused && current != null) Icon(Icons.Default.PlayArrow, null, Modifier.size(15.dp), liveGold)
                    LiveText(current?.title ?: display.detail ?: display.status.label.ifBlank { "—" },
                        14, if (focused) liveGold else Color.White, bold = focused)
                }
                if (current != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    LiveText(current.rangeLabel(), 11, liveGray)
                    val progress = ((now - current.startTime).toFloat() / (current.endTime - current.startTime).coerceAtLeast(1)).coerceIn(0f,1f)
                    Box(Modifier.size(88.dp, 3.dp).background(Color.White.copy(alpha = .16f))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(if (focused) liveGold else liveGray))
                    }
                    if (focused) LiveText(localizedUiText(current.relativeTime(now)), 11, liveGray)
                }
            }
            Column(Modifier.weight(1f - nowWeight)) {
                LiveText(next?.title ?: "—", 13, Color(0xFFE0E2E6))
                if (next != null) LiveText(liveClock(next.startTime), 11, liveGray)
            }
        }
    }
}

@Composable
private fun LiveProgramme(cell: EpgWindowCell, selected: Boolean, now: Long, loading: Boolean, modifier: Modifier) {
    val current = cell.isCurrentAt(now)
    val color = when {
        selected -> liveGold
        current -> Color(0xFF292C35)
        cell.endMs <= now -> Color(0xFF14171D)
        else -> Color(0xFF1A1D25)
    }
    val fg = if (selected) liveBase else if (cell.endMs <= now) liveGray else Color.White
    val programme = cell.programme
    BoxWithConstraints(modifier.fillMaxHeight().padding(2.dp).clip(RoundedCornerShape(5.dp)).background(color)) {
        val cellWidth = maxWidth
        if (cellWidth > 22.dp) Row(Modifier.fillMaxSize().padding(horizontal = if (maxWidth > 65.dp) 8.dp else 3.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (selected && cellWidth > 83.dp && current) Icon(Icons.Default.PlayArrow, null, Modifier.size(17.dp), fg)
            Column {
                val label = programme?.title ?: localizedUiText(if (loading) "Loading schedule" else "No listings")
                val compactGap = programme == null && cellWidth < 92.dp
                LiveText(if (compactGap) "\u2014" else label, 12,
                    if (programme != null || selected) fg else liveGray,
                    if (compactGap) Modifier.clearAndSetSemantics { contentDescription = label } else Modifier,
                    bold = selected)
                if (programme != null) LiveText(if (cellWidth < 100.dp) liveClock(programme.startTime) else programme.rangeLabel(),
                    10, if (selected) liveBase else liveGray)
            }
        }
        if (current) {
            val elapsed = (now - cell.startMs).toFloat() / (cell.endMs - cell.startMs)
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(elapsed.coerceIn(0f, 1f)).height(2.dp)
                .background(if (selected) liveBase else liveGold))
        }
    }
}


/** One focus target survives schedule refreshes and row recycling. Remote input
 * updates the logical cell immediately, without per-cell focus delay or D-pad debounce. */
@Composable
internal fun TvEpgGrid(
    channels: List<EnrichedChannel>, guideProgrammes: Map<String, List<EpgProgramme>>,
    playlistId: String, windowStartMs: Long, windowEndMs: Long, now: Long,
    showGuide: Boolean, sparse: Boolean, isGuideLoading: Boolean, favoriteIds: Set<String>,
    focusRowIndex: Int, focusColIndex: Int, focusRequestToken: Int, isFocusEnabled: Boolean,
    onGridFocusRequester: (FocusRequester) -> Unit, onMoveVertical: (Int) -> Unit,
    onMoveHorizontal: (Int) -> Unit, onChannelPlay: (Channel) -> Unit,
    onProgrammeActions: (Channel, EpgProgramme?) -> Unit,
    modifier: Modifier = Modifier, loadingHeader: (@Composable () -> Unit)? = null,
) {
    val requester = remember { FocusRequester() }
    val list = rememberLazyListState()
    val row = focusRowIndex.coerceIn(0, channels.lastIndex.coerceAtLeast(0))
    val target = channels.getOrNull(row)?.channel
    val enabled = isFocusEnabled && target != null
    var focused by remember { mutableStateOf(false) }
    val current = remember(target, guideProgrammes, windowStartMs, now, focusColIndex, showGuide) {
        target?.let {
            val schedule = programmesForEpgChannel(guideProgrammes, it.playlistId.ifBlank { playlistId }, it)
            if (showGuide && focusColIndex >= 0) buildWindowCells(schedule, windowStartMs, windowEndMs)
                .getOrNull(focusColIndex)?.programme
            else schedule.firstOrNull { entry -> now in entry.startTime until entry.endTime }
        }
    }
    fun activate(options: Boolean) {
        if (!enabled || target == null) return
        if (options || tvProgrammeNeedsDetails(current, System.currentTimeMillis()) ||
            tvChannelPresentation(target).status == TvChannelEventStatus.FINISHED) onProgrammeActions(target, current)
        else onChannelPlay(target)
    }
    LaunchedEffect(enabled, focusRequestToken) {
        if (enabled && !focused) {
            withFrameNanos { }
            requester.requestFocus()
        }
    }
    Column(modifier.focusRequester(requester).onFocusChanged {
        focused = it.isFocused
        if (focused) onGridFocusRequester(requester)
    }.onPreviewKeyEvent { e ->
        if (!enabled) return@onPreviewKeyEvent false
        val down = e.type == KeyEventType.KeyDown
        when (e.key) {
            Key.DirectionUp -> if (down) onMoveVertical(-1)
            Key.DirectionDown -> if (down) onMoveVertical(1)
            Key.DirectionLeft -> if (down) onMoveHorizontal(-1)
            Key.DirectionRight -> if (down) onMoveHorizontal(1)
            Key.Menu -> if (down && e.nativeKeyEvent.repeatCount == 0) activate(true)
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> if (!down) activate(false)
            else -> return@onPreviewKeyEvent false
        }
        true
    }.semantics {
        if (enabled && target != null) {
            stateDescription = listOfNotNull(target.name, current?.title, current?.rangeLabel()).joinToString(", ")
            onClick { activate(false); true }
        }
    }.focusable(enabled)) {
        val stationWidth = 191.dp
        val span = (windowEndMs - windowStartMs).toFloat()
        val fraction = (now - windowStartMs) / span
        BoxWithConstraints(Modifier.fillMaxWidth().height(if (showGuide) 31.dp else 34.dp)
            .then(if (showGuide) Modifier else Modifier.listColumns(sparse, header = true)),
            contentAlignment = Alignment.CenterStart) {
            val width = maxWidth - stationWidth
            when {
                loadingHeader != null -> loadingHeader()
                showGuide -> {
                    LiveText(localizedUiText("Channel"), 12, liveGray)
                    val x = width * fraction
                    repeat(4) { i ->
                        val offset = width * (i / 4f)
                        if (fraction !in 0f..1f || x < offset - 26.dp || x > offset + 62.dp)
                            LiveText(liveClock(windowStartMs + i * 1_800_000L), 12, liveGray,
                                Modifier.offset(x = stationWidth + offset + 2.dp))
                    }
                    if (fraction in 0f..1f) LiveText(liveClock(now), 12, liveBase,
                        Modifier.offset(x = (stationWidth + x - 22.dp).coerceAtMost(maxWidth - 46.dp))
                            .background(liveGold, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp), true)
                }
                else -> Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    LiveText(localizedUiText("Channel"), 12, liveGray, if (sparse) Modifier.weight(.49f) else Modifier.width(listStation))
                    if (sparse) {
                        LiveText(localizedUiText("Quality"), 12, liveGray, Modifier.weight(.15f))
                        LiveText(localizedUiText("Country"), 12, liveGray, Modifier.weight(.36f))
                    } else {
                        LiveText(localizedUiText("On now"), 12, liveGray, Modifier.weight(nowWeight))
                        LiveText(localizedUiText("Up next"), 12, liveGray, Modifier.weight(1f - nowWeight))
                    }
                }
            }
        }
        if (channels.isEmpty()) return@Column
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val px = constraints.maxHeight
            val density = LocalDensity.current
            // Seven rows fit the full guide. Reserve room for two text lines
            // per row when playback controls or larger type reduce capacity.
            val rowMinPx = with(density) { (32.sp.toPx() + 2.dp.toPx()).toInt().coerceAtLeast(1) }
            val capacity = (px / rowMinPx).coerceIn(1, 7)
            LaunchedEffect(row, channels.size, capacity, sparse, showGuide) {
                val first = list.firstVisibleItemIndex
                val start = tvGuideFirstRow(row, first, channels.size, capacity)
                if (first != start || list.firstVisibleItemScrollOffset != 0) list.scrollToItem(start)
            }
            val width = maxWidth - stationWidth
            // The marker is visible through row gutters. Opaque cells protect their
            // titles, times and selected-state contrast as the marker moves.
            if (showGuide && fraction in 0f..1f) {
                val marker = (stationWidth + width * fraction - 1.5.dp).coerceIn(stationWidth, maxWidth - 3.dp)
                Box(Modifier.offset(x = marker).testTag("epg_current_time_line")
                    .fillMaxHeight().width(3.dp).background(Color.Black.copy(alpha = .4f))
                    .padding(horizontal = .6.dp).background(liveGold))
            }
            LazyColumn(state = list, userScrollEnabled = false,
                modifier = Modifier.fillMaxSize().testTag("channels-row-viewport")) {
                itemsIndexed(channels, key = { _, item -> tvChannelBrowseKey(item.channel) }) { index, item ->
                    val station = item.channel
                    val selected = focused && enabled && index == row
                    val schedule = remember(station, guideProgrammes, playlistId) {
                        programmesForEpgChannel(guideProgrammes, station.playlistId.ifBlank { playlistId }, station)
                    }
                    val number = station.channelNumber ?: index + 1
                    val favorite = stableChannelId(station) in favoriteIds
                    val height = with(density) { (px / capacity + if (index % capacity < px % capacity) 1 else 0).toDp() }
                    Box(Modifier.fillMaxWidth().height(height)) {
                        if (showGuide) {
                            val cells = remember(schedule, windowStartMs) { buildWindowCells(schedule, windowStartMs, windowEndMs) }
                            val selectedCol = if (focusColIndex < 0) cells.indexOfFirst { now in it.startMs until it.endMs }.coerceAtLeast(0)
                                else focusColIndex.coerceAtMost(cells.lastIndex)
                            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                                LiveStation(station, remember(station) { tvChannelPresentation(station) }, number,
                                    favorite, false, selected, Modifier.width(stationWidth))
                                cells.forEachIndexed { column, cell ->
                                    LiveProgramme(cell, selected && selectedCol == column, now, isGuideLoading,
                                        Modifier.weight((cell.endMs - cell.startMs).coerceAtLeast(1L).toFloat() / span))
                                }
                            }
                        } else {
                            LiveListRow(item, number, schedule.firstOrNull { now in it.startTime until it.endTime },
                                schedule.firstOrNull { it.startTime > now }, now, sparse, favorite, selected,
                                if (selected) Modifier.fillMaxSize() else Modifier.fillMaxSize().listColumns(sparse, alternate = index % 2 == 1))
                        }
                        if (!selected) Box(Modifier.align(Alignment.BottomStart)
                            .fillMaxWidth(if (showGuide) .195f else 1f).height(1.dp).background(liveRule))
                    }
                }
            }
        }
    }
}
