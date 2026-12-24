package com.torve.android.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.torve.android.ui.channels.ChannelsGuideContent
import com.torve.android.ui.channels.iptvDisplayName
import com.torve.android.ui.community.parityLabel as tr
import com.torve.android.ui.theme.Amber
import com.torve.android.ui.theme.LocalTorveColors
import com.torve.android.ui.theme.TorveColors
import com.torve.domain.model.Channel
import com.torve.domain.model.EnrichedChannel
import com.torve.domain.model.EpgProgramme
import com.torve.domain.model.programmesForEpgChannel
import java.util.Date

private val CanvasColor = Color(0xFF0B0D12)
// Only the embedded guide sits on the fixed dark player surface. Leave the app
// theme, system bars and standalone channel guide under their normal owner.
private val PlayerGuideColors = TorveColors(textTertiary = Color(0xFFA1A2B6), textHint = Color(0xFF9293A8))
private val QuietText = Color(0xFFBDC0C9)

private class BrowserLayout(val w:Dp, val h:Dp, guide:Boolean) {
    val wide = w > h && w >= 880.dp && h >= 580.dp
    val landscape = w > h
    val side = landscape && (!wide || !guide)
    val rail = if (wide && !guide) minOf(220.dp,w * .19f) else 0.dp
    val width = if (side) minOf(w * .39f, maxOf(112.dp,h - 128.dp) * 16/9)
        else minOf(w,h * .31f * 16/9)
    val height = width * 9/16
    val x = if (side || wide) w-width-16.dp else (w-width)/2
    val y = if (wide) 40.dp else if (side) 16.dp else 0.dp
}

/** Retain one AndroidView and its decoder while changing only the measured bounds. */
@Composable
internal fun MobileLiveViewport(open:Boolean, guide:Boolean, content:@Composable ()->Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(if (open) CanvasColor else Color.Black)) {
        val l = BrowserLayout(maxWidth,maxHeight,guide)
        val frame = if (!open) Modifier.fillMaxSize()
            else Modifier.absoluteOffset(l.x,l.y).size(l.width,l.height).clip(RoundedCornerShape(if(l.landscape) 10.dp else 0.dp))
        Box(frame) { content() }
    }
}

@Composable
internal fun BroadcastProgress(show:EpgProgramme, time:Long, modifier:Modifier=Modifier, active:Boolean=true) {
    val ratio=((time-show.startTime).toFloat()/(show.endTime-show.startTime).coerceAtLeast(1L)).coerceIn(0f,1f)
    Box(modifier.height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha=.2f))) {
        Box(Modifier.fillMaxWidth(ratio).fillMaxHeight().background(if(active) Amber else QuietText))
    }
}

@Composable
private fun clock(stamp:Long):String {
    val context=androidx.compose.ui.platform.LocalContext.current
    return remember(stamp,context) { android.text.format.DateFormat.getTimeFormat(context).format(Date(stamp)) }
}

@Composable
internal fun BroadcastSummary(station:Channel?, show:EpgProgramme?, upcoming:EpgProgramme?, time:Long, tight:Boolean) {
    if(station!=null) Text(station.iptvDisplayName(),color=Amber,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
    if (show == null) {
        Text(tr("No listing available"),color=QuietText,fontSize=14.sp)
        return
    }
    Text(show.title,color=Color.White,fontSize=if(tight) 16.sp else 20.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
        Text(clock(show.startTime)+" – "+clock(show.endTime),color=QuietText,fontSize=13.sp)
        Text(((show.endTime-time+59999)/60000).coerceAtLeast(0).toString()+" "+tr("min left"),color=QuietText,fontSize=13.sp)
    }
    BroadcastProgress(show,time,Modifier.fillMaxWidth())
    if (upcoming!=null && !tight) Text(tr("Up next")+"   "+clock(upcoming.startTime)+"   "+upcoming.title,color=QuietText,fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
}

@Composable
private fun LiveStationRows(
    rows:List<EnrichedChannel>, station:Channel?, schedules:Map<String,List<EpgProgramme>>,
    playlist:String, time:Long, play:(Channel)->Unit, favorite:(Channel)->Unit,
) {
    val index=remember(rows,station) { rows.indexOfFirst { it.channel.url == station?.url }.coerceAtLeast(0) }
    val scroll=rememberLazyListState(index)
    LazyColumn(Modifier.fillMaxSize(),state=scroll) {
        items(rows,key={it.channel.playlistId+"|"+it.channel.url}) { row ->
            val item=row.channel
            val playing=station?.url==item.url
            val now=remember(schedules,item,time/60000,row.currentProgramme) {
                programmesForEpgChannel(schedules,playlist,item).firstOrNull { time in it.startTime until it.endTime }
                    ?: row.currentProgramme?.takeIf { time in it.startTime until it.endTime }
            }
            Row(Modifier.fillMaxWidth().clickable { play(item) }.heightIn(min=70.dp).padding(start=12.dp),
                horizontalArrangement=Arrangement.spacedBy(10.dp), verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.width(42.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                    if(!item.tvgLogo.isNullOrEmpty()) AsyncImage(item.tvgLogo,null,Modifier.size(34.dp))
                    else Icon(Icons.Default.Tv,null,Modifier.size(26.dp),tint=QuietText)
                    item.channelNumber?.let {Text(it.toString(),color=QuietText,fontSize=11.sp)}
                }
                Text(item.iptvDisplayName(),Modifier.weight(.85f),color=if(playing) Amber else Color.White,
                    maxLines=2,fontSize=14.sp,lineHeight=18.sp,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.SemiBold)
                Column(Modifier.weight(1.7f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                    Text(now?.title ?: tr("No listing available"),color=if(playing) Amber else Color.White,
                        fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                    if(now!=null) {
                        Text(clock(now.startTime)+" – "+clock(now.endTime),color=QuietText,fontSize=12.sp,lineHeight=15.sp)
                        BroadcastProgress(now,time,Modifier.fillMaxWidth(),playing)
                    }
                }
                IconButton(onClick={favorite(item)}) {
                    Icon(if(item.isFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                        tr(if(item.isFavorite) "Remove favorite" else "Add favorite"),tint=if(item.isFavorite) Amber else QuietText)
                }
            }
            HorizontalDivider(Modifier.padding(horizontal=12.dp),color=Color.White.copy(alpha=.10f))
        }
    }
}

@Composable
internal fun MobileLiveBrowser(
    grid:Boolean, groups:List<String>, group:String, playlist:String, selectGroup:(String)->Unit,
    station:Channel?, current:EpgProgramme?, next:EpgProgramme?, time:Long, playing:Boolean,
    rows:List<EnrichedChannel>, schedules:Map<String,List<EpgProgramme>>, loading:Boolean, error:String?,
    switch:(Boolean)->Unit, close:()->Unit, toggle:()->Unit, retry:()->Unit,
    tune:(Channel)->Unit, favorite:(Channel)->Unit, canReplay:(Channel,EpgProgramme)->Boolean, replay:(Channel,EpgProgramme)->Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var query by remember(group) { mutableStateOf("") }
    var searching by remember(group) { mutableStateOf(false) }
    val state=key(group) { rememberSaveableStateHolder() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val l=BrowserLayout(maxWidth,maxHeight,grid)
        val base=if(l.side) 12.dp else l.y+l.height+if(l.wide) 8.dp else 122.dp
        Row(Modifier.absoluteOffset(l.x,l.y).size(l.width,l.height)
            .background(Brush.verticalGradient(listOf(Color.Transparent,Color.Transparent,Color.Black.copy(alpha=.55f)))),
            horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.Bottom) {
            IconButton(onClick=toggle) {Icon(if(playing) Icons.Default.Pause else Icons.Default.PlayArrow,tr(if(playing) "Pause" else "Play"),tint=Color.White)}
            IconButton(onClick=close) {Icon(Icons.Default.Fullscreen,tr("Full screen"),tint=Color.White)}
        }
        val infoWidth=if(l.side) l.width else if(l.wide) l.x-32.dp else l.w
        Column(Modifier.absoluteOffset(if(l.side) l.x else 0.dp, if(l.wide && grid) l.y+16.dp else l.height+l.y+8.dp)
            .width(infoWidth).padding(horizontal=12.dp),verticalArrangement=Arrangement.spacedBy(3.dp)) {
            BroadcastSummary(station,current,next,time,l.side && !l.wide)
        }
        Row(Modifier.padding(top=base,end=if(l.side) l.w-l.x+8.dp else 0.dp).fillMaxSize().navigationBarsPadding()) {
            if(l.rail>0.dp) {
                LazyColumn(Modifier.width(l.rail).fillMaxHeight().background(Color.White.copy(alpha=.045f))) {
                    item {Text(tr("Groups"),Modifier.padding(16.dp),color=QuietText)}
                    items(groups,key={it}) { name ->
                        Text(name,Modifier.fillMaxWidth().clickable {selectGroup(name)}.padding(14.dp),
                            color=if(group==name) Amber else Color.White,maxLines=2,overflow=TextOverflow.Ellipsis)
                    }
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Row(Modifier.fillMaxWidth().padding(horizontal=6.dp),verticalAlignment=Alignment.CenterVertically) {
                    listOf(false,true).forEach { mode ->
                        TextButton(onClick={switch(mode)}) {
                            Text(tr(if(mode) "Guide" else "Channels"),color=if(mode==grid) Amber else Color.White,fontWeight=FontWeight.SemiBold)
                        }
                    }
                    if(l.rail==0.dp) {
                        Box(Modifier.weight(1f)) {
                            TextButton(onClick={menu=true},enabled=groups.isNotEmpty()) {
                                Text(group.ifEmpty { tr("Groups") },maxLines=1,modifier=Modifier.weight(1f,false),overflow=TextOverflow.Ellipsis,color=QuietText)
                                Icon(Icons.Default.ArrowDropDown,null,tint=QuietText)
                            }
                            DropdownMenu(expanded=menu,onDismissRequest={menu=false},containerColor=CanvasColor) {
                                groups.forEach { name ->
                                    DropdownMenuItem(text={Text(name,color=if(group==name) Amber else Color.White)},onClick={menu=false;selectGroup(name)})
                                }
                            }
                        }
                    } else Spacer(Modifier.weight(1f))
                    if(!grid) IconButton(onClick={searching=!searching;query=""}) {
                        Icon(if(searching) Icons.Default.Close else Icons.Default.Search,tr("Search"),tint=Color.White)
                    }
                    IconButton(onClick=retry) { Icon(Icons.Default.Refresh,tr("Refresh guide"),tint=QuietText) }
                }
                HorizontalDivider(color=Color.White.copy(alpha=.12f))
                if(searching && !grid) {
                    OutlinedTextField(query,{query=it},Modifier.fillMaxWidth().padding(8.dp),singleLine=true,
                        placeholder={Text(tr("Search this group"))})
                }
                val matching=remember(rows,query) { if(query.isBlank()) rows else rows.filter { it.channel.name.contains(query,true) } }
                if(loading) LinearProgressIndicator(Modifier.fillMaxWidth(),color=Amber)
                if(error!=null) Text(tr("Unable to load channels"),Modifier.padding(12.dp),color=QuietText)
                if(!loading && rows.isEmpty()) Text(tr("No channels in this group"),Modifier.padding(12.dp),color=QuietText)
                else if(rows.isNotEmpty()) state.SaveableStateProvider(if(grid) "guide" else "list") {
                    if (grid) {
                        CompositionLocalProvider(LocalTorveColors provides PlayerGuideColors) {
                            ChannelsGuideContent(channels=rows,guideProgrammes=schedules,isLoading=false,
                                onChannelPlay=tune,canReplayProgramme=canReplay,onProgrammePlay=replay,playingUrl=station?.url)
                        }
                    } else if(matching.isEmpty()) Text(tr("No matching channels"),Modifier.padding(12.dp),color=QuietText)
                    else LiveStationRows(matching,station,schedules,playlist,time,tune,favorite)
                }
            }
        }
    }
}
