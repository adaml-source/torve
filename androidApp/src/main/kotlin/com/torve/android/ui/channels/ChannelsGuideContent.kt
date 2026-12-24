package com.torve.android.ui.channels

import com.torve.android.ui.community.parityLabel as localizedUiText

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import com.torve.domain.model.stableChannelId
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.torve.android.ui.components.TorveSearchField
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.ScrollState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.torve.android.R
import com.torve.android.ui.theme.Amber
import com.torve.android.ui.theme.Torve
import com.torve.domain.model.programmesForEpgChannel
import com.torve.domain.model.EnrichedChannel
import com.torve.domain.model.EpgProgramme
import com.torve.domain.model.Channel
import com.torve.domain.model.supportsCatchupArchive

private val CHANNEL_COL_WIDTH = 100.dp
private val ROW_HEIGHT = 64.dp
private val TIME_HEADER_HEIGHT = 32.dp
private const val PIXELS_PER_MINUTE = 3f // 3dp per minute = 180dp per hour

@Composable
fun ChannelsGuideContent(
    channels: List<EnrichedChannel>,
    guideProgrammes: Map<String, List<EpgProgramme>>,
    isLoading: Boolean,
    onChannelPlay: (Channel) -> Unit,
    canReplayProgramme: (Channel, EpgProgramme) -> Boolean = { _, _ -> false },
    onProgrammePlay: ((Channel, EpgProgramme) -> Unit)? = null,
    modifier: Modifier = Modifier,
    playingUrl: String? = null,
    returnGroup: String? = null,
    groupPicker: (@Composable (Modifier) -> Unit)? = null,
) {
    if (isLoading) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                modifier = Modifier.size(40.dp),
                color = Amber,
                strokeWidth = 3.dp,
            )
        }
        return
    }

    if (channels.isEmpty()) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Rounded.LiveTv,
                    contentDescription = null,
                    modifier = Modifier.size(48.dp),
                    tint = Torve.colors.textHint,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.channels_no_epg_data),
                    style = MaterialTheme.typography.titleMedium,
                    color = Torve.colors.textPrimary,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.channels_no_epg_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = Torve.colors.textTertiary,
                )
            }
        }
        return
    }

    val now by androidx.compose.runtime.produceState(System.currentTimeMillis()) {
        while (true) { kotlinx.coroutines.delay(60_000); value = System.currentTimeMillis() }
    }
    val range = remember(guideProgrammes, now / GUIDE_HALF_HOUR) {
        mobileGuideRange(guideProgrammes.values, now)
    }
    val baseTime = range.start
    val scale = PIXELS_PER_MINUTE * LocalDensity.current.density
    val timelineWidthDp = (range.minutes * PIXELS_PER_MINUTE).dp
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    var priorBase by rememberSaveable { mutableStateOf<Long?>(null) }
    var priorScale by rememberSaveable { mutableStateOf(scale) }
    fun offsetOf(time: Long) = ((time - baseTime) / 60_000f * scale).toInt().coerceAtLeast(0)
    androidx.compose.runtime.LaunchedEffect(baseTime, scale, guideProgrammes.isEmpty()) {
        // Keep the absolute time across an earlier import, rotation or a Live/Guide round trip.
        val anchor = priorBase?.let { it + (scrollState.value / priorScale * 60_000).toLong() }
        scrollState.scrollTo(offsetOf(anchor ?: (now - 3 * 60_000)))
        priorBase = baseTime.takeIf { guideProgrammes.isNotEmpty() }
        priorScale = scale
    }
    val halfHour by remember(scrollState, scale) { derivedStateOf { (scrollState.value / (30 * scale)).toInt() } }
    val visibleStart = baseTime + halfHour * GUIDE_HALF_HOUR
    val visibleEnd = visibleStart + GUIDE_HALF_HOUR * (2 + (scrollState.viewportSize / (30 * scale)).toInt())
    val day = remember(visibleStart) { java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.getDefault()).format(visibleStart) }

    // In-screen search filters the channel list locally by name.
    // Pure client-side — no VM call — so it stays responsive even on
    // playlists with thousands of channels.
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    val filteredChannels = remember(channels, searchQuery) {
        if (searchQuery.isBlank()) channels
        else {
            val needle = searchQuery.trim().lowercase()
            channels.filter { it.channel.name.lowercase().contains(needle) }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (searching) {
                TorveSearchField(value = searchQuery, onValueChange = { searchQuery = it },
                    placeholder = stringResource(R.string.channels_guide_search_placeholder), modifier = Modifier.weight(1f))
            } else {
                groupPicker?.invoke(Modifier.weight(1f).padding(end = 8.dp))
                Text(day, modifier = (if (groupPicker == null) Modifier.weight(1f) else Modifier).testTag("guide_date"), style = MaterialTheme.typography.titleSmall,
                    color = Torve.colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = { scope.launch { scrollState.scrollTo(offsetOf(System.currentTimeMillis() - 3 * 60_000)) } },
                    modifier = Modifier.testTag("guide_now")) {
                    Text(localizedUiText("Now"), color = Amber, fontWeight = FontWeight.SemiBold)
                }
            }
            IconButton(onClick = { searching = !searching; if (!searching) searchQuery = "" }) {
                Icon(if (searching) Icons.Rounded.Close else Icons.Rounded.Search,
                    contentDescription = if (searching) stringResource(R.string.common_close) else stringResource(R.string.channels_guide_search_placeholder),
                    tint = Torve.colors.textSecondary)
            }
        }

        // Time header row
        Row(modifier = Modifier.fillMaxWidth()) {
            // Channel column header
            Box(
                modifier = Modifier
                    .width(CHANNEL_COL_WIDTH)
                    .height(TIME_HEADER_HEIGHT)
                    .background(if (playingUrl != null) Color(0xFF171B22) else MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.channels_channel_header),
                    style = MaterialTheme.typography.labelSmall,
                    color = Torve.colors.textTertiary,
                    fontWeight = FontWeight.Bold,
                )
            }

            // Scrollable time header
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(TIME_HEADER_HEIGHT)
                    .horizontalScroll(scrollState),
            ) {
                TimeHeaderRow(baseTime, timelineWidthDp, now, visibleStart, minOf(range.end, visibleEnd), scrollState)
            }
        }

        HorizontalDivider(
            color = Torve.colors.border.copy(alpha = 0.3f),
            thickness = 0.5.dp,
        )

        if (filteredChannels.isEmpty() && searchQuery.isNotBlank()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.channels_no_channels_matching, searchQuery),
                    color = Torve.colors.textSecondary,
                )
            }
            return@Column
        }

        // Channel rows with timeline
        val initialStation = remember(playingUrl, filteredChannels) {
            filteredChannels.indexOfFirst { it.channel.url == playingUrl }.coerceAtLeast(0)
        }
        val vertical = androidx.compose.foundation.lazy.rememberLazyListState(initialStation)
        // Restoring a raw scroll offset can leave the chosen station beneath a new player bar.
        // Consume this once on re-entry. Never follow the player while the user is browsing.
        var playedIndex by rememberSaveable { mutableStateOf(-1) }
        var playedKey by rememberSaveable { mutableStateOf<String?>(null) }
        fun anchor(channel: Channel) = returnGroup + ":" + stableChannelId(channel)
        val currentGroup by rememberUpdatedState(returnGroup)
        val currentChannels by rememberUpdatedState(filteredChannels)
        androidx.compose.runtime.LaunchedEffect(vertical) {
            val index = playedIndex
            val key = playedKey
            playedIndex = -1
            playedKey = null
            val station = filteredChannels.getOrNull(index) ?: return@LaunchedEffect
            if (returnGroup == null || key != anchor(station.channel)) return@LaunchedEffect
            val layout = snapshotFlow { vertical.layoutInfo }.first { it.visibleItemsInfo.isNotEmpty() }
            val row = layout.visibleItemsInfo.firstOrNull { it.index == index }
            if (row == null) {
                vertical.scrollToItem(index)
            } else if (row.offset < layout.viewportStartOffset) {
                vertical.scrollBy((row.offset - layout.viewportStartOffset).toFloat())
            } else if (row.offset + row.size > layout.viewportEndOffset) {
                vertical.scrollBy((row.offset + row.size - layout.viewportEndOffset).toFloat())
            }

            // NavGraph reserves the dock's measured height on the next layout. Recheck only
            // the first resize, and abandon this return as soon as the viewer moves on.
            val top = vertical.firstVisibleItemIndex
            val offset = vertical.firstVisibleItemScrollOffset
            val size = layout.viewportSize
            val next = snapshotFlow {
                if (vertical.isScrollInProgress || vertical.firstVisibleItemIndex != top ||
                    vertical.firstVisibleItemScrollOffset != offset || playedIndex >= 0 ||
                    currentGroup != returnGroup || currentChannels.getOrNull(index)?.channel != station.channel
                ) null else vertical.layoutInfo
            }.first { it?.viewportSize != size } ?: return@LaunchedEffect
            if (next.viewportSize.width != size.width || next.viewportSize.height >= size.height) return@LaunchedEffect
            // The new viewport can be published during measurement. Schedule the adjustment
            // instead of forcing a nested measure with scrollBy.
            val selected = next.visibleItemsInfo.firstOrNull { it.index == index }
            if (selected == null) {
                vertical.requestScrollToItem(index)
            } else if (selected.offset + selected.size > next.viewportEndOffset) {
                vertical.requestScrollToItem(index, minOf(0, selected.size - next.viewportEndOffset))
            }
        }
        LazyColumn(modifier = Modifier.fillMaxSize(), state = vertical) {
            itemsIndexed(filteredChannels, key = { _, item -> "guide_${item.channel.playlistId}_${item.channel.url}" }) { index, enriched ->
                val playStation = {
                    if (returnGroup != null) {
                        playedIndex = index
                        playedKey = anchor(enriched.channel)
                    }
                    onChannelPlay(enriched.channel)
                }
                val progs = remember(enriched.channel, guideProgrammes) {
                    programmesForEpgChannel(guideProgrammes, enriched.channel.playlistId, enriched.channel)
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(ROW_HEIGHT)
                        .background(if (enriched.channel.url == playingUrl) Amber.copy(alpha=.10f) else androidx.compose.ui.graphics.Color.Transparent),
                ) {
                    // Fixed channel column
                    ChannelCell(
                        enriched = enriched,
                        onPlay = playStation,
                    )

                    // Scrollable programme timeline
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .horizontalScroll(scrollState),
                    ) {
                        ProgrammeTimeline(
                            channel = enriched.channel,
                            scroll = scrollState,
                            programmes = progs,
                            baseTime = baseTime,
                            endTime = range.end,
                            visibleStart = visibleStart,
                            visibleEnd = visibleEnd,
                            now = now,
                            totalWidth = timelineWidthDp,
                            onPlay = playStation,
                            canReplayProgramme = canReplayProgramme,
                            onProgrammePlay = onProgrammePlay,
                        )
                    }
                }

                HorizontalDivider(
                    color = Torve.colors.border.copy(alpha = 0.15f),
                    thickness = 0.5.dp,
                )
            }

            // The embedded guide already clears the measured playback bar.
            // A trailing 80 dp spacer could scroll the last station off a short screen.
            if (returnGroup == null) item { Spacer(Modifier.height(80.dp)) }
        }
    }
}

@Composable
private fun TimeHeaderRow(baseTime: Long, totalWidth: Dp, now: Long, first: Long, last: Long, scroll: ScrollState) {
    val nowLineColor = Amber
    val nowOffset = ((now - baseTime) / 60000f * PIXELS_PER_MINUTE).dp
    Box(modifier = Modifier.width(totalWidth).height(TIME_HEADER_HEIGHT)) {
        for (hourTime in first until last step GUIDE_HALF_HOUR) {
            val offsetDp = ((hourTime - baseTime) / 60_000f * PIXELS_PER_MINUTE).dp
            val isNowHour = now in hourTime until hourTime + GUIDE_HALF_HOUR
            val label = remember(hourTime) {
                val cal = java.util.Calendar.getInstance().apply { timeInMillis = hourTime }
                String.format("%02d:%02d", cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE))
            }

            Text(
                text = localizedUiText(label),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (isNowHour) FontWeight.Bold else FontWeight.Normal,
                color = if (isNowHour) Amber else Torve.colors.textTertiary,
                modifier = Modifier
                    .offset(x = offsetDp + 4.dp)
                    .layout { child, constraints ->
                        val label = child.measure(constraints)
                        layout(label.width, label.height) {
                            val start = offsetDp.roundToPx()
                            val marker = nowOffset.roundToPx()
                            val badge = maxOf(scroll.value, marker - 24.dp.roundToPx())
                            val clear = marker !in scroll.value..(scroll.value + scroll.viewportSize) ||
                                start + label.width < badge || start > badge + 50.dp.roundToPx()
                            if (start >= scroll.value - 4.dp.roundToPx() && clear) label.placeRelative(0,0)
                        }
                    }
                    .padding(top = 8.dp),
            )
        }

        // The label stays inside the viewport when the line is at the left edge.
        Text(
            text = remember(now / 60_000L) {
                java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(now)
            },
            color = Color.Black,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.layout { child, constraints ->
                val label = child.measure(constraints)
                layout(label.width, label.height) {
                    val edge = scroll.value
                    val marker = nowOffset.roundToPx()
                    if (marker in edge..(edge + scroll.viewportSize)) {
                        label.placeRelative((marker-label.width/2).coerceIn(edge,maxOf(edge,edge+scroll.viewportSize-label.width)), 2.dp.roundToPx())
                    }
                }
            }.background(Amber, RoundedCornerShape(6.dp)).padding(horizontal=6.dp,vertical=2.dp)
        )
        Box(
            modifier = Modifier
                .offset(x = nowOffset)
                .width(2.dp)
                .padding(top = 22.dp)
                .fillMaxHeight()
                .background(nowLineColor),
        )
    }
}

@Composable
private fun ChannelCell(
    enriched: EnrichedChannel,
    onPlay: () -> Unit,
) {
    val channel = enriched.channel

    Row(
        modifier = Modifier
            .width(CHANNEL_COL_WIDTH)
            .fillMaxHeight()
            .clickable(onClick = onPlay)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Small logo
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Torve.colors.inputBackground),
            contentAlignment = Alignment.Center,
        ) {
            if (channel.tvgLogo != null) {
                AsyncImage(
                    model = channel.tvgLogo,
                    contentDescription = channel.name,
                    modifier = Modifier.size(32.dp),
                    contentScale = ContentScale.Fit,
                )
            } else {
                Text(
                    text = channel.name.take(2).uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = Amber,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        Spacer(Modifier.width(4.dp))

        val hasCatchup = channel.supportsCatchupArchive
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = channel.name,
                style = MaterialTheme.typography.labelSmall,
                color = Torve.colors.textPrimary,
                maxLines = if (hasCatchup) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (hasCatchup) {
                Icon(
                    imageVector = Icons.Filled.History,
                    contentDescription = localizedUiText("Timeshift available"),
                    tint = Amber,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun ProgrammeTimeline(
    channel: Channel,
    scroll: ScrollState,
    programmes: List<EpgProgramme>,
    baseTime: Long,
    endTime: Long,
    visibleStart: Long,
    visibleEnd: Long,
    now: Long,
    totalWidth: Dp,
    onPlay: () -> Unit,
    canReplayProgramme: (Channel, EpgProgramme) -> Boolean,
    onProgrammePlay: ((Channel, EpgProgramme) -> Unit)?,
) {
    val nowLineColor = Amber
    val density = LocalDensity.current

    Box(
        modifier = Modifier
            .width(totalWidth)
            .fillMaxHeight()
            .drawBehind {
                // The translucent blocks would let a full-height rule cross both
                // text lines. Keep the time anchor at the edges and in the header.
                val nowX = ((now - baseTime) / 60000f * PIXELS_PER_MINUTE * density.density)
                val tickHeight = 2.dp.toPx()
                drawLine(nowLineColor, Offset(nowX, 0f), Offset(nowX, tickHeight),
                    strokeWidth = 2.dp.toPx(), alpha = 0.6f)
                drawLine(nowLineColor, Offset(nowX, size.height - tickHeight), Offset(nowX, size.height),
                    strokeWidth = 2.dp.toPx(), alpha = 0.6f)

                // Draw hour grid lines
                for (tick in visibleStart until visibleEnd step GUIDE_HALF_HOUR) {
                    val x = (tick - baseTime) / 60_000f * PIXELS_PER_MINUTE * density.density
                    drawLine(
                        color = nowLineColor.copy(alpha = 0.1f),
                        start = Offset(x, 0f),
                        end = Offset(x, size.height),
                        strokeWidth = 1f,
                    )
                }
            },
    ) {
        val slots = remember(programmes, baseTime, endTime) {
            mobileGuideProgrammeSlots(programmes, baseTime, endTime)
        }
        val visibleProgrammes = remember(slots, visibleStart, visibleEnd) {
            slots.filter { it.endTime > visibleStart && it.startTime < visibleEnd }
        }
        if (visibleProgrammes.isEmpty()) {
            // No programme data — show placeholder
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(vertical = 4.dp, horizontal = 2.dp)
                    .background(Torve.colors.inputBackground.copy(alpha=.55f), RoundedCornerShape(8.dp))
                    .clickable(onClick = onPlay),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = stringResource(R.string.channels_no_programme),
                    style = MaterialTheme.typography.labelSmall,
                    color = Torve.colors.textHint,
                    modifier = Modifier.offset { androidx.compose.ui.unit.IntOffset(scroll.value, 0) }
                        .padding(horizontal = 8.dp),
                )
            }
        } else {
            // Programme blocks
            Box(Modifier.fillMaxSize().padding(vertical = 3.dp)) {
                visibleProgrammes.forEach { slot ->
                    val prog = slot.programme
                    val startOffset = ((slot.startTime - baseTime) / 60000f * PIXELS_PER_MINUTE).dp
                    val durationMin = (slot.endTime - slot.startTime) / 60000f
                    val blockWidth = (durationMin * PIXELS_PER_MINUTE).dp

                    val isCurrent = slot.isCurrentAt(now)
                    val isPast = slot.schedule.endTime <= now
                    val canReplay = isPast && canReplayProgramme(channel, prog)
                    var detailsOpen by remember(prog, channel) { mutableStateOf(false) }

                    val bgColor = when {
                        isCurrent -> Amber.copy(alpha = 0.15f)
                        isPast -> Torve.colors.inputBackground.copy(alpha = 0.3f)
                        else -> Torve.colors.inputBackground.copy(alpha = 0.7f)
                    }

                    Box(
                        modifier = Modifier
                            .offset(x = startOffset)
                            .width(blockWidth)
                            .testTag("guide_programme_${prog.startTime}")
                            .fillMaxHeight()
                            .padding(end = 3.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(bgColor)
                            .drawBehind {
                                if (isCurrent) {
                                    val progress = ((now-slot.startTime).toFloat()/(slot.endTime-slot.startTime).coerceAtLeast(1)).coerceIn(0f,1f)
                                    drawLine(Amber, Offset(0f,size.height),Offset(progress*size.width,size.height),4.dp.toPx())
                                }
                                // Left border accent for current programme
                                if (isCurrent) {
                                    drawRect(
                                        color = nowLineColor,
                                        size = size.copy(width = 3f * density.density),
                                    )
                                }
                            }
                            .clickable(
                                onClick = {
                                    val labelFits = with(density) {
                                        programmeFragmentWidth(startOffset.roundToPx() - scroll.value,
                                            blockWidth.roundToPx(), scroll.viewportSize) >= 92.dp.roundToPx()
                                    }
                                    when {
                                        !labelFits -> detailsOpen = true
                                        canReplay && onProgrammePlay != null -> onProgrammePlay(channel, prog)
                                        else -> onPlay()
                                    }
                                },
                            )
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        // Keep the text inside the visible part of a programme. Reading scroll
                        // during measurement avoids recomposing every visible row on each drag.
                        Column(Modifier.layout { child, constraints ->
                            val left = startOffset.roundToPx() - scroll.value
                            val cut = (-left).coerceAtLeast(0)
                            val boundedInset = cut.coerceAtMost(constraints.maxWidth)
                            val visible = minOf(constraints.maxWidth - boundedInset,
                                scroll.viewportSize - maxOf(0, left) - 12.dp.roundToPx()).coerceAtLeast(0)
                            val label = child.measure(constraints.copy(minWidth = 0, maxWidth = visible))
                            layout(constraints.maxWidth, label.height) {
                                if (visible >= 26.dp.roundToPx()) label.placeRelative(boundedInset, 0)
                            }
                        }) {
                            if (canReplay) {
                                Text(
                                    text = localizedUiText("Replay"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Amber,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                            }
                            Text(
                                text = prog.title,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                color = if (isCurrent) Amber else Torve.colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val timeText = remember(slot.schedule) {
                                val startCal = java.util.Calendar.getInstance().apply { timeInMillis = slot.schedule.startTime }
                                val endCal = java.util.Calendar.getInstance().apply { timeInMillis = slot.schedule.endTime }
                                String.format(
                                    "%02d:%02d-%02d:%02d",
                                    startCal.get(java.util.Calendar.HOUR_OF_DAY),
                                    startCal.get(java.util.Calendar.MINUTE),
                                    endCal.get(java.util.Calendar.HOUR_OF_DAY),
                                    endCal.get(java.util.Calendar.MINUTE),
                                )
                            }
                            if (detailsOpen) {
                                androidx.compose.material3.AlertDialog(
                                    onDismissRequest = { detailsOpen = false },
                                    title = { Text(prog.title) },
                                    text = { Text(listOfNotNull(channel.name, timeText, prog.description).joinToString("\n")) },
                                    confirmButton = {
                                        TextButton(onClick = {
                                            detailsOpen = false
                                            if (canReplay && onProgrammePlay != null) onProgrammePlay(channel, prog)
                                            else onPlay()
                                        }) {
                                            Text(if (canReplay) localizedUiText("Replay") else stringResource(R.string.common_play))
                                        }
                                    },
                                    dismissButton = {
                                        TextButton(onClick = { detailsOpen = false }) { Text(stringResource(R.string.common_close)) }
                                    },
                                )
                            }
                            Text(
                                text = timeText,
                                style = MaterialTheme.typography.labelSmall,
                                color = Torve.colors.textSecondary,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}
