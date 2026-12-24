package com.torve.android.tv.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.torve.android.R
import com.torve.android.epg.EpgWarmupWorker
import com.torve.android.tv.components.tvSettingsLabel as tr
import com.torve.android.tv.tvSafeArea
import com.torve.domain.model.*
import com.torve.presentation.channels.*
import kotlinx.coroutines.*
import java.text.SimpleDateFormat
import java.util.*

private typealias Listings = Map<String, List<EpgProgramme>>

internal fun playingSchedule(station: Channel, playlist: String, vararg sources: Listings): List<EpgProgramme> {
    val id = station.playlistId.ifBlank { playlist }
    return sources.flatMap { programmesForEpgChannel(it, id, station) }
        .filter { it.endTime > it.startTime }.distinctBy { it.startTime }.sortedBy { it.startTime }
}

internal fun EnrichedChannel.atTime(entries: List<EpgProgramme>, now: Long) = copy(
    currentProgramme = entries.firstOrNull { now in it.startTime until it.endTime }
        ?: currentProgramme?.takeIf { now in it.startTime until it.endTime },
    nextProgramme = entries.firstOrNull { it.startTime > now }
        ?: nextProgramme?.takeIf { it.startTime > now },
)

@Composable
internal fun playerClock(): Long {
    val time by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(60_000L - System.currentTimeMillis() % 60_000L)
            value = System.currentTimeMillis()
        }
    }
    return time
}

@Composable
private fun ProgressLine(show: EpgProgramme, now: Long, modifier: Modifier, selected: Boolean = true) {
    val pct = ((now - show.startTime).toFloat() / (show.endTime - show.startTime).coerceAtLeast(1)).coerceIn(0f,1f)
    Box(modifier.height(3.dp).background(Color.White.copy(alpha=.21f), RoundedCornerShape(2.dp))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(pct).background(if (selected) liveGold else liveGray, RoundedCornerShape(2.dp)))
    }
}

@Composable
private fun Hints(vararg keys: Pair<String, String>) {
    val translated = keys.map { (key, action) -> tr(key) to tr(action) }
    ResolvedHints(*translated.toTypedArray())
}

@Composable
private fun ResolvedHints(vararg keys: Pair<String, String>) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        keys.forEach { (key, action) ->
            LiveText(key, 11, modifier = Modifier.background(liveRule, RoundedCornerShape(4.dp)).padding(6.dp,2.dp), bold = true)
            LiveText(action, 11, liveGray, Modifier.padding(end=8.dp))
        }
    }
}

@Composable
internal fun PlayerStationBanner(item: EnrichedChannel, number: Int, now: Long, replay: Boolean, loading: Boolean) {
    val safe = tvSafeArea()
    val show = item.currentProgramme
    val station = remember(item.channel) { tvChannelPresentation(item.channel) }
    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .43f to Color.Transparent,
        .72f to liveBase.copy(alpha=.86f), 1f to liveBase)).padding(
            horizontal = maxOf(36.dp, safe.horizontal), vertical = maxOf(22.dp, safe.vertical)),
        verticalArrangement = Arrangement.Bottom) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                LiveLogo(item.channel, station.title)
                LiveText((item.channel.channelNumber ?: number).toString(),13,liveGray,Modifier.padding(top=6.dp))
            }
            Column(Modifier.weight(2f).padding(horizontal=20.dp)) {
                LiveText(listOfNotNull(station.title, station.format, if (replay) stringResource(R.string.ui_text_c8dae6371b33) else null).joinToString("   ·   "),16,liveGold,bold=true)
                LiveText(show?.title ?: if (loading) stringResource(R.string.tv_iptv_loading_epg) else "No listing available",25,bold=true)
                (show?.subTitle?.takeIf(String::isNotBlank) ?: show?.description)?.let { LiveText(it,14,liveGray) }
            }
            if (!replay) item.nextProgramme?.let {
                Spacer(Modifier.size(1.dp,65.dp).background(Color.White.copy(alpha=.25f)))
                Column(Modifier.weight(1f).padding(start=20.dp)) {
                    LiveText("Up next",13,liveGray,bold=true)
                    LiveText(it.title,17,bold=true)
                    LiveText(it.rangeLabel(),13,liveGray)
                }
            }
        }
        Spacer(Modifier.height(17.dp))
        if (show != null && !replay) {
            ProgressLine(show,now,Modifier.fillMaxWidth())
            BoxWithConstraints(Modifier.fillMaxWidth().padding(top=6.dp)) {
                val fraction=((now-show.startTime).toFloat()/(show.endTime-show.startTime).coerceAtLeast(1)).coerceIn(0f,1f)
                LiveText(liveClock(show.startTime),12,liveGray)
                if (fraction in 0.10f..0.74f) LiveText(liveClock(now),12,liveGold,Modifier.offset(x=maxWidth*fraction-15.dp),true)
                val timing = if (now >= show.endTime) stringResource(R.string.ui_text_7804f7a79a9e) else show.relativeTime(now)
                LiveText(timing + "   ·   " + liveClock(show.endTime),12,liveGray,Modifier.align(Alignment.TopEnd))
            }
        }
        Spacer(Modifier.height(15.dp))
        // The first channel change must not build the settings translation
        // catalogs on the UI thread. Resolve the same fixed labels directly.
        ResolvedHints(
            "↑ ↓" to stringResource(R.string.ui_text_716970972267),
            stringResource(R.string.ui_text_565339bc4d33) to "Controls",
            "Hold OK" to stringResource(R.string.parity_4c8906cf76f5),
            "→" to stringResource(R.string.ui_text_8dd65d0952ed),
            stringResource(R.string.tv_browse_back) to stringResource(R.string.common_hide),
        )
    }
}

private enum class Pane { ROWS, GROUPS, TOOLS }

@Composable
internal fun PlayerBrowser(
    vm: ChannelsViewModel, state: ChannelsUiState, tuned: EnrichedChannel, groupName: String,
    initialRows: List<EnrichedChannel>, shelves: Map<String, LiveShelfLoad>, now: Long,
    guide: Boolean, changePage: (Boolean) -> Unit, close: () -> Unit,
    tune: (Channel, String) -> Unit, replay: (Channel,EpgProgramme) -> Unit,
    canReplay: (Channel,EpgProgramme) -> Boolean, singleStation: () -> Unit,
) {
    val playlist = tuned.channel.playlistId.ifBlank { state.selectedPlaylistId.orEmpty() }
    val updates by EpgWarmupWorker.liveUpdates.collectAsState()
    val revision = updates[playlist]
    val favorites = stringResource(R.string.tv_iptv_favorites)
    val recent = stringResource(R.string.tv_iptv_recently_viewed)
    val groups = remember(state.categories, state.xxxEnabled, state.hiddenCategories, state.selectedCountries,
        playlist, state.favorites, state.recentlyViewedChannels, groupName, favorites, recent) {
        fun personal(label: String, list: List<Channel>): ChannelCategory {
            val rows = list.filter { (it.playlistId.isBlank() || it.playlistId == playlist) &&
                (state.xxxEnabled || !CategoryNameCleaner.isAdultChannel(it)) &&
                channelMatchesCountryFilter(it,state.selectedCountries) }.map { EnrichedChannel(it) }
            return ChannelCategory(label, rows.size, channels=rows)
        }
        val visible = state.categories.filter { it.name !in state.hiddenCategories &&
            !it.name.startsWith("VOD:",true) && !it.name.equals("VOD",true) &&
            (state.xxxEnabled || !CategoryNameCleaner.isAdultCategory(it.name)) }
        buildList<ChannelCategory> {
            add(personal(favorites,state.favorites))
            add(personal(recent,state.recentlyViewedChannels))
            addAll(visible)
            if (none { categoryMatchesGroup(it,groupName) }) add(ChannelCategory(groupName, initialRows.size))
        }.distinctBy { it.name }
    }
    var selected by remember(playlist,groupName) { mutableStateOf(groups.firstOrNull { categoryMatchesGroup(it,groupName) }?.name ?: groupName) }
    val category = groups.firstOrNull { it.name == selected } ?: groups.first()
    val personal = category.name == recent || category.name == favorites
    val shelf = shelves[category.name]
    val original = categoryMatchesGroup(category,groupName) || category.name == groupName
    var reload by remember { mutableIntStateOf(0) }
    var reading by remember(playlist,category.name) { mutableStateOf(!personal) }
    var fetched by remember(playlist,category.name,state.xxxEnabled) { mutableStateOf<List<EnrichedChannel>>(emptyList()) }
    LaunchedEffect(playlist,category.name,revision,personal,state.xxxEnabled,reload) {
        if (personal || playlist.isBlank() || (category.channels.isNotEmpty() && category.channels.size>=category.channelCount && reload==0)) { reading=false; return@LaunchedEffect }
        reading=true
        try {
            delay(100)
            fetched = withContext(Dispatchers.IO) {
                vm.getChannelsForCategoryDirect(playlist,category.name)
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Keep the last readable group and allow Retry. */ }
        finally { reading=false }
    }
    val rows = remember(category, shelf, fetched, initialRows, state.xxxEnabled, playlist, state.selectedCountries) {
        val raw = if (personal) category.channels else fetched.ifEmpty { category.channels }
            .ifEmpty { shelf?.channels.orEmpty() }.ifEmpty { if (original) initialRows else emptyList() }
        raw.filter { (it.channel.playlistId.isBlank() || it.channel.playlistId == playlist) &&
            (state.xxxEnabled || !CategoryNameCleaner.isAdultChannel(it.channel)) &&
            isPlayableLiveChannel(it.channel) }.distinctBy { tvChannelBrowseKey(it.channel) }
    }
    var cursor by remember(selected) { mutableStateOf(tuned.channel.url) }
    val index = remember(rows,cursor) { rows.indexOfFirst { it.channel.url == cursor }.coerceAtLeast(0) }
    val row = rows.getOrNull(index)
    var pane by remember { mutableStateOf(Pane.ROWS) }
    var groupIndex by remember { mutableIntStateOf(0) }
    var tool by remember { mutableIntStateOf(0) }
    var actions by remember { mutableStateOf<Pair<Channel,EpgProgramme?>?>(null) }
    var day by remember { mutableStateOf(false) }
    val batch = if(rows.size<=120) 0 else index / IPTV_GUIDE_BATCH
    var checking by remember(selected) { mutableStateOf(false) }
    var direct by remember(playlist,selected, state.xxxEnabled) { mutableStateOf<Listings>(emptyMap()) }
    LaunchedEffect(rows,batch,revision,reload,playlist,state.epgState) {
        if (rows.isEmpty() || playlist.isBlank()) { checking=false; return@LaunchedEffect }
        checking=true
        try {
            val slice = rows.slice(listingRange(rows.size,batch))
            val near = rows.subList((index-7).coerceAtLeast(0), (index+8).coerceAtMost(rows.size))
            val first = vm.getProgrammesForChannelsDirect(playlist,near)
            ensureActive()
            val keys = slice.mapNotNullTo(mutableSetOf()) { canonicalEpgChannelKey(playlist,it.channel) }
            direct = direct.filterKeys { it in keys } + first
            val rest = slice - near.toSet()
            if (rest.isNotEmpty()) direct = first + vm.getProgrammesForChannelsDirect(playlist,rest)
        } finally { checking=false }
    }
    val schedules by key(playlist,selected,state.xxxEnabled) { produceState<Listings>(emptyMap(), playlist, state.guideProgrammes, shelf, direct,rows,batch) {
        value = withContext(Dispatchers.Default) {
            val listings = shelf?.programmes.orEmpty()
            buildMap {
                for (i in listingRange(rows.size,batch)) {
                    currentCoroutineContext().ensureActive()
                    val channel = rows[i].channel
                    val key = canonicalEpgChannelKey(playlist,channel) ?: continue
                    val entries = playingSchedule(channel,playlist,direct,state.guideProgrammes,listings)
                    if (entries.isNotEmpty()) put(key,entries)
                }
            }
        }
    }
    }
    val anchor = alignedHalfHour(now)
    var time by remember(selected) { mutableStateOf<Long?>(null) }
    val target = time ?: now
    val bounds = remember(schedules,anchor) {
        val entries = schedules.values
        tvGuideBounds(anchor, entries.minOfOrNull { it.first().startTime }, entries.maxOfOrNull { it.last().endTime })
    }
    var origin by remember(selected) { mutableStateOf<Long?>(null) }
    val start = (origin ?: anchor).coerceIn(bounds)
    val end = start + PAGE_DURATION_MS
    val entries = row?.let { programmesForEpgChannel(schedules,playlist,it.channel) }.orEmpty()
    val cells = remember(entries,start,end) { buildWindowCells(entries,start,end) }
    val col = cells.indexOfFirst { target in it.startMs until it.endMs }.coerceAtLeast(0)
    val show = cells.getOrNull(col)?.programme
    fun openGroups() { groupIndex=groups.indexOf(category).coerceAtLeast(0); pane=Pane.GROUPS }
    fun go(wantGuide: Boolean) { pane=Pane.ROWS; time=null; origin=null; changePage(wantGuide) }
    fun choose(station: Channel) { if (station.url==tuned.channel.url) close() else tune(station,category.name) }
    fun move(dx: Int) {
        val next = cells.getOrNull(col+dx)
        if (next != null) time=next.startMs
        else {
            val shifted=(start+dx*PAGE_DURATION_MS).coerceIn(bounds)
            if (shifted==start) { if (dx<0) go(false) else { tool=4;pane=Pane.TOOLS };return }
            origin=shifted
            time=if(dx>0) end.coerceAtMost(shifted+PAGE_DURATION_MS-1) else start-1
        }
    }
    val tools = listOf("Channels","Guide",category.name.ifBlank { "Groups" },"Now","Tonight","Date","Schedule","Refresh guide")
    val requester = remember { FocusRequester() }
    var confirmClear by remember { mutableStateOf(false) }
    val dialog = confirmClear || day || actions!=null
    val inGrid = guide && pane==Pane.ROWS && rows.isNotEmpty()
    val list = rememberLazyListState()
    val groupList = rememberLazyListState()
    val shownGroup = groupIndex.coerceIn(groups.indices)
    LaunchedEffect(inGrid,pane,dialog) {
        if (!dialog && !inGrid) { withFrameNanos {}; requester.requestFocus() }
    }
    LaunchedEffect(index,rows.size,guide) {
        if (!guide && rows.isNotEmpty()) list.scrollToItem((index-3).coerceIn(0,(rows.size-7).coerceAtLeast(0)))
    }
    LaunchedEffect(shownGroup,pane) {
        if (pane==Pane.GROUPS) groupList.scrollToItem((shownGroup-4).coerceIn(0,(groups.size-8).coerceAtLeast(0)))
    }
    fun back() {
        when {
            pane!=Pane.ROWS -> pane=Pane.ROWS
            guide -> go(false)
            else -> close()
        }
    }
    BackHandler(!dialog) { back() }
    fun vertical(d: Int) {
        if (index+d<0) { pane=Pane.TOOLS;tool=if(guide) 1 else 0 }
        else rows.getOrNull(index+d)?.let { cursor=it.channel.url }
    }
    fun select() {
        when(pane) {
            Pane.GROUPS -> { selected=groups[shownGroup].name; pane=Pane.ROWS }
            Pane.TOOLS -> when(tool) {
                0,1 -> go(tool==1)
                2 -> openGroups()
                3 -> go(true)
                4 -> {
                    go(true)
                    val dinner = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY,20);set(Calendar.MINUTE,0) }
                    origin = alignedHalfHour(dinner.timeInMillis); time=origin
                }
                5 -> day=true
                6 -> singleStation()
                else -> { vm.ensureEpgLoaded(true); reload++;pane=Pane.ROWS }
            }
            Pane.ROWS -> if (row!=null) choose(row.channel) else openGroups()
        }
    }
    // Full-screen playback sits outside TvScaffold. Keep artwork full bleed and
    // reserve the same five percent only for labels, focus borders and progress.
    val safe = tvSafeArea()
    val edge = maxOf(32.dp, safe.horizontal)
    val top = if (guide) liveBase else Color.Transparent
    Column(Modifier.fillMaxSize().background(if (guide) Brush.horizontalGradient(0f to top,.48f to top,.78f to Color.Transparent)
        else Brush.horizontalGradient(listOf(Color.Transparent,Color.Transparent)))
        .onPreviewKeyEvent { e ->
            if (dialog) return@onPreviewKeyEvent false
            val down=e.type==KeyEventType.KeyDown
            if (e.key==Key.Back) { if(down && e.nativeKeyEvent.repeatCount==0) back(); return@onPreviewKeyEvent true }
            if(inGrid) return@onPreviewKeyEvent false
            val delta = if(e.key==Key.DirectionDown || e.key==Key.DirectionRight) 1 else -1
            when(e.key) {
                Key.DirectionUp,Key.DirectionDown -> if(down) when(pane) {
                    Pane.ROWS -> vertical(delta)
                    Pane.GROUPS -> groupIndex=(shownGroup+delta).coerceIn(groups.indices)
                    Pane.TOOLS -> if(delta>0) pane=Pane.ROWS
                }
                Key.DirectionLeft,Key.DirectionRight -> if(down) when(pane) {
                    Pane.ROWS -> if(delta<0) openGroups() else go(true)
                    Pane.GROUPS -> if(delta>0) select() else pane=Pane.ROWS
                    Pane.TOOLS -> tool=(tool+delta).coerceIn(0,if(guide) 7 else 2)
                }
                Key.DirectionCenter,Key.Enter,Key.NumPadEnter -> if(!down) select()
                Key.Menu -> if(down) {
                    if(pane==Pane.ROWS && row!=null) actions=row.channel to row.atTime(entries,now).currentProgramme
                    else if(pane==Pane.GROUPS && groups[shownGroup].name==recent) confirmClear=true
                    else { pane=Pane.TOOLS;tool=if(guide) 7 else 2 }
                }
                else -> return@onPreviewKeyEvent false
            }
            true
        }.focusRequester(requester).focusable(!inGrid && !dialog).semantics {
            stateDescription=when(pane) {
                Pane.ROWS -> listOfNotNull(row?.channel?.name,row?.atTime(entries,now)?.currentProgramme?.title).joinToString(", ")
                Pane.GROUPS -> groups[shownGroup].name
                Pane.TOOLS -> tools[tool]
            }
            onClick { select();true }
        }) {
        @Composable fun bar(indices:IntRange) {
            Row(Modifier.fillMaxWidth().heightIn(min = if (indices.first == 0) 36.dp else 34.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(19.dp)) {
                for (i in indices) {
                    val focus=pane==Pane.TOOLS && i==tool
                    val active=i==(if(guide) 1 else 0)
                    val color=if(focus) liveBase else if(active) liveGold else Color.White
                    Column(Modifier.background(if(focus) liveGold else Color.Transparent,RoundedCornerShape(6.dp)).padding(6.dp)) {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            if(i<=2) Icon(when(i){0->Icons.Default.List;1->Icons.Default.DateRange;else->Icons.Default.KeyboardArrowDown},null,Modifier.size(17.dp),color)
                            LiveText(if(i==2) tools[i] else tr(tools[i]),14,color,Modifier.widthIn(max=if(i==2) 196.dp else 140.dp),active)
                        }
                        if(active && !focus) Box(Modifier.size(62.dp,2.dp).background(liveGold))
                    }
                }
                Spacer(Modifier.weight(1f))
                if (indices.first==0) LiveText(if(guide) tr("Live") else liveClock(now),16,bold=true)
                else LiveText(SimpleDateFormat("EEE, d MMM",Locale.getDefault()).format(Date(start)),13,liveGray)
            }
        }
        Box(Modifier.padding(start = edge, end = edge, top = safe.vertical)) { bar(0..2) }
        if (guide) {
            Column(Modifier.fillMaxWidth().height(114.dp).background(Brush.verticalGradient(listOf(Color.Transparent,liveBase))).padding(horizontal = maxOf(34.dp, edge)),
                verticalArrangement=Arrangement.Center) {
                row?.let {
                    LiveText(listOfNotNull(tvChannelPresentation(it.channel).title,show?.rangeLabel(),show?.relativeTime(now)).joinToString("    ·    "),14,liveGold,Modifier.fillMaxWidth(.65f),true)
                    LiveText(show?.title ?: tr(if(reading || checking) "Loading guide…" else "No listing available"),25,modifier=Modifier.fillMaxWidth(.65f),bold=true)
                    LiveText(show?.subTitle?.takeIf(String::isNotBlank) ?: show?.description.orEmpty(),13,liveGray,Modifier.fillMaxWidth(.63f),lines=2)
                }
            }
            Column(Modifier.fillMaxWidth().weight(1f).background(liveBase).padding(horizontal = edge)) {
                bar(3..7)
                if (row!=null) TvEpgGrid(rows,schedules,playlist,start,end,now,true,false,checking,
                    remember(state.favorites){state.favorites.mapTo(mutableSetOf()){stableChannelId(it)}},
                    index,col,0,inGrid && !dialog,{},::vertical,::move,::choose,{ ch,p -> actions=ch to p },Modifier.weight(1f))
                else LiveText(tr(if(reading) "Loading channels…" else "No channels in this group"),16,liveGray)
            }
        } else {
            Row(Modifier.fillMaxWidth().weight(1f).padding(horizontal = edge)) {
                Column(Modifier.fillMaxWidth(.485f)) {
                    Row(Modifier.height(43.dp),verticalAlignment=Alignment.CenterVertically) {
                        LiveText(tr("Channel"),12,liveGray,Modifier.width(189.dp).padding(start=10.dp))
                        LiveText(tr("On now"),12,liveGray)
                    }
                    if(rows.isEmpty()) LiveText(tr(if(reading) "Loading channels…" else "No channels in this group"),16)
                    LazyColumn(state=list, userScrollEnabled=false) {
                        itemsIndexed(rows,key={ _,r -> tvChannelBrowseKey(r.channel) }) { i,r ->
                            val current=r.atTime(programmesForEpgChannel(schedules,playlist,r.channel),now).currentProgramme
                            val focus=i==index && pane==Pane.ROWS
                            val playing=r.channel.url==tuned.channel.url
                            val display=remember(r.channel){tvChannelPresentation(r.channel)}
                            val shape=RoundedCornerShape(7.dp)
                            Row(Modifier.fillMaxWidth().height(52.dp).padding(bottom=2.dp)
                                .then(if(focus) Modifier.background(Color(0xff302a1f),shape).border(2.dp,liveGold,shape) else Modifier)
                                .padding(horizontal=9.dp),verticalAlignment=Alignment.CenterVertically) {
                                if (playing) Icon(Icons.Default.VolumeUp,null,Modifier.width(38.dp).height(17.dp),liveGold)
                                else LiveText((r.channel.channelNumber ?: i+1).toString(),11,liveGray,Modifier.width(38.dp))
                                LiveLogo(r.channel,display.title,Modifier.width(39.dp))
                                Column(Modifier.width(92.dp).padding(start=8.dp)) {
                                    LiveText(display.title,13,bold=true,lines=if (display.format==null) 2 else 1)
                                    display.format?.let { LiveText(it,10,liveGray) }
                                }
                                Spacer(Modifier.size(1.dp,31.dp).background(Color.White.copy(alpha=.21f)))
                                Column(Modifier.padding(start=10.dp)) {
                                    LiveText(current?.title ?: tr(if(checking) "Loading guide…" else "No listing available"),13,if(focus)liveGold else Color.White,bold=focus)
                                    if (current!=null) Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                                        LiveText(current.rangeLabel(),11,liveGray)
                                        ProgressLine(current,now,Modifier.weight(1f),focus || playing)
                                        LiveText(tr(current.relativeTime(now)),11,liveGray)
                                    } else if (focus) LiveText(tr("Watch live"),11,liveGray)
                                }
                            }
                            Box(Modifier.fillMaxWidth().height(1.dp).background(liveRule))
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                Column(Modifier.fillMaxWidth(.93f).fillMaxHeight(),verticalArrangement=Arrangement.Bottom) {
                    val onAir=tuned.currentProgramme
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Icon(Icons.Default.VolumeUp,null,Modifier.size(17.dp),liveGold)
                        LiveText(tvChannelPresentation(tuned.channel).title,15, liveGold, Modifier.padding(start=6.dp),true)
                    }
                    LiveText(onAir?.title ?: tr("No listing available"),23,bold=true)
                    if(onAir!=null) {
                        LiveText(onAir.subTitle?.takeIf(String::isNotBlank) ?: onAir.description.orEmpty(),13,liveGray,lines=2)
                        ProgressLine(onAir,now,Modifier.padding(top=10.dp).fillMaxWidth())
                        LiveText(onAir.rangeLabel()+"    ·    "+tr(onAir.relativeTime(now)),13,liveGray,Modifier.padding(top=8.dp))
                    }
                    Spacer(Modifier.height(18.dp))
                }
            }
        }
        Row(Modifier.fillMaxWidth().background(liveBase).padding(start = edge, end = edge, bottom = safe.vertical).heightIn(min = 26.dp),verticalAlignment=Alignment.CenterVertically) {
            if(pane==Pane.TOOLS) Hints("OK" to "Select","Back" to "Return")
            else if(guide) Hints("OK" to (if(show!=null && now !in show.startTime until show.endTime) "Options" else "Watch live"),"← →" to "Browse time","Menu" to "Options","Back" to "Channels")
            else Hints("OK" to "Watch live","←" to "Groups","→" to "Guide","Menu" to "Options","Back" to "Full screen")
            Spacer(Modifier.weight(1f))
            if(rows.isNotEmpty()) LiveText((index+1).toString()+" / "+rows.size,12,liveGray)
        }
    }
    if(pane==Pane.GROUPS) Column(Modifier.fillMaxSize().background(Color.Black.copy(alpha=.48f))) {
        Column(Modifier.fillMaxHeight().width(345.dp).background(liveBase)
            .padding(start = edge, end = 28.dp, top = maxOf(28.dp, safe.vertical), bottom = maxOf(28.dp, safe.vertical))) {
            LiveText(tr("Groups"),23,bold=true)
            Spacer(Modifier.height(16.dp))
            LazyColumn(state=groupList,modifier=Modifier.weight(1f),userScrollEnabled=false) {
                itemsIndexed(groups){ i,c ->
                    Row(Modifier.fillMaxWidth().height(46.dp).background(if(i==shownGroup)liveGold else Color.Transparent,RoundedCornerShape(6.dp)).padding(horizontal=9.dp),
                        verticalAlignment=Alignment.CenterVertically) {
                        LiveText(c.name,14,if(i==shownGroup)liveBase else Color.White,Modifier.weight(1f))
                        LiveText(c.channelCount.toString(),12,if(i==shownGroup)liveBase else liveGray)
                    }
                }
            }
            if (groups[shownGroup].name==recent && state.recentlyViewedChannels.isNotEmpty())
                LiveText("Menu   "+tr("Clear recent channels"),12,liveGray)
        }
    }
    if(confirmClear) androidx.compose.material3.AlertDialog(
        onDismissRequest={confirmClear=false},title={LiveText(tr("Clear recent channels"),17)},
        containerColor=liveBase,confirmButton={ androidx.compose.material3.TextButton(onClick={vm.clearRecentlyViewed();confirmClear=false}) {LiveText(tr("Clear"),14,liveGold)} },
        dismissButton={ androidx.compose.material3.TextButton(onClick={confirmClear=false}) {LiveText(tr("Cancel"),14)} })
    if(day) TvChannelGuideDayPicker(now,{ ms-> go(true);origin=ms;time=ms;day=false },{ day=false })
    actions?.let { (station,entry) ->
        TvGuideProgrammeActionOverlay(station,entry,entry!=null && canReplay(station,entry),
            onWatchLive={actions=null;choose(station)},onStartFromBeginning={actions=null;if(entry!=null) replay(station,entry)},
            onDismiss={actions=null}, isFavorite=state.favorites.any { it.url==station.url },
            onToggleFavorite={vm.toggleFavorite(station);actions=null},
            currentProgramme=entries.firstOrNull { now in it.startTime until it.endTime })
    }
}
