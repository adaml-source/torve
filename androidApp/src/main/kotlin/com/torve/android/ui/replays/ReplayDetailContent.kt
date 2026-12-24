package com.torve.android.ui.replays

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import com.torve.android.R
import com.torve.android.ui.community.parityLabel as tr
import com.torve.data.replays.*

internal enum class ReplayIssue(val label: String) {
    Unavailable("This replay is unavailable in this profile."),
    Empty("No playable recording was found."),
    Lookup("Couldn’t load replay sources."),
    Timeout("The replay request timed out."),
    Playback("Couldn’t start the replay. Choose another source or try again."),
    Website("Couldn’t open the website on this device.")
}

private val gold = Color(0xFFFFCF61)
private val ink = Color(0xFF0B0D12)
private val muted = Color(0xFFBCC0C9)
internal fun replayArtwork(event: ReplayEvent): Int = when (ReplayPresentation.art(event)) {
    "gridiron" -> com.torve.android.R.drawable.replay_gridiron
    "soccer" -> com.torve.android.R.drawable.replay_soccer
    "mma" -> com.torve.android.R.drawable.replay_mma
    "boxing" -> com.torve.android.R.drawable.replay_boxing
    "court" -> com.torve.android.R.drawable.replay_court
    "circuit" -> com.torve.android.R.drawable.replay_circuit
    else -> com.torve.android.R.drawable.replay_arena
}

private enum class Panel { Sources, More }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReplayDetailContent(
    event: ReplayEvent?, isTv: Boolean, games: List<ReplayGame>, game: ReplayGame?,
    source: ReplaySourceOption?, related: List<ReplayEvent>,
    busy: Boolean, resolving: Boolean, issue: ReplayIssue?, progress: ReplayProgress?,
    onBack: () -> Unit, onPlay: (Boolean) -> Unit, onHighlights: () -> Unit, onRefresh: () -> Unit,
    onGame: (ReplayGame) -> Unit, onSource: (ReplaySourceOption) -> Unit,
    onRelated: (String) -> Unit, onOpenWebsite: () -> Unit,
) {
    var panel by remember { mutableStateOf<Panel?>(null) }
    val main = remember { FocusRequester() }
    val versions = remember { FocusRequester() }
    val more = remember { FocusRequester() }
    var restore by remember { mutableStateOf<FocusRequester?>(null) }
    var lastTile by rememberSaveable { mutableStateOf<String?>(null) }
    val previousTile = remember { FocusRequester() }
    val row = rememberLazyListState()
    fun closePanel() { panel = null }
    fun open(value: Panel, origin: FocusRequester) { restore = origin; panel = value }
    fun goToPlay() { lastTile = null; restore = main; closePanel() }
    val hasGames = games.size > 1
    val hasRecording = game != null && source != null
    val current = collegeLabel(event, game?.name, game?.label ?: event?.let { ReplayPresentation.title(it, null) }.orEmpty())
    val eventArt = remember(event, game?.name, hasGames) {
        event?.let {
            replayEventArt(it, game?.name) ?: if (!hasGames && game?.name != null) replayEventArt(it) else null
        }
    }
    val fight = eventArt as? EventArt.Fight
    val race = eventArt as? EventArt.Race
    val headingTitle = if (race != null) {
        val place = race.track?.let { tr(it.country) } ?: current
        listOfNotNull(place.takeIf { it != race.session }, race.session?.let { tr(it) }).joinToString(" · ")
    } else if (fight != null) fight.athletes.joinToString(" vs ") { it.first } else current
    val waiting = busy && !hasRecording
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(waiting, panel, restore, hasRecording) {
        if (!isTv || panel != null || waiting) return@LaunchedEffect
        val target = restore
        if (!entered || target != null) {
            val index = if (!entered && !hasGames) related.indexOfFirst { it.id == lastTile } else -1
            if (index >= 0) row.scrollToItem(index)
            withFrameNanos { }
            val moved = runCatching { (target ?: if (index >= 0) previousTile else main).requestFocus() }.isSuccess
            if (!moved) runCatching { main.requestFocus() }
            entered = true
            restore = null
        }
    }
    BackHandler(enabled = panel == null) { onBack() }
    BoxWithConstraints(Modifier.fillMaxSize().background(ink).onPreviewKeyEvent {
        if (isTv && it.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_MENU && event != null) {
            if (it.nativeKeyEvent.action == KeyEvent.ACTION_DOWN && it.nativeKeyEvent.repeatCount == 0) open(Panel.More, more)
            true
        } else false
    }) {
        val wide = maxWidth >= 740.dp || isTv
        val compact = !wide && maxHeight < 500.dp
        val pad = if (isTv) maxWidth * .044f else if (wide) 32.dp else 20.dp
        val artwork = remember(event) { event?.let(::replayArtwork) }
        val hasArt = artwork != null
        val hasShelf = hasGames || related.isNotEmpty()
        val crests = game?.badges ?: remember(event) { event?.let { ReplayPresentation.badges(it, null) }.orEmpty() }
        val titleSize = if (wide) (maxWidth.value * .042f).coerceIn(32f,64f) else 32f
        val heroHeight = if (!hasArt || compact) 0.dp else if (wide) (maxHeight * (if (hasShelf) .54f else .88f)).coerceAtLeast(266.dp) else 348.dp
        val heroWidth = maxWidth
        val sourceCount = game?.options?.size ?: 0
        Column(Modifier.fillMaxSize().then(if (isTv) Modifier else Modifier.safeDrawingPadding())) {
            val pageScroll = rememberScrollState()
            LaunchedEffect(entered, isTv) {
                if (entered && isTv && lastTile == null) pageScroll.scrollTo(0)
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(pageScroll)) {
                Box(Modifier.fillMaxWidth().heightIn(min = heroHeight)) {
                    Box(Modifier.matchParentSize().testTag("replay.hero")) {
                        if (artwork != null) AsyncImage(artwork, null, Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                            alignment = Alignment.Center)
                        if (fight != null && fight.athletes.any { it.second != null }) {
                            Box(Modifier.fillMaxSize().background(ink.copy(alpha = .63f)))
                            FightHero(fight, Modifier.align(if (wide) Alignment.BottomEnd else Alignment.TopCenter)
                                .fillMaxWidth(if (wide) .50f else .86f)
                                .fillMaxHeight(if (wide) .92f else .53f)
                                .padding(top = if (wide) 12.dp else 22.dp, end = if (wide) pad * .65f else 0.dp))
                        }
                        if (wide) Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
                            0f to ink, .24f to ink.copy(.89f), .59f to ink.copy(.1f), 1f to Color.Transparent)))
                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                            0f to ink.copy(.72f), .35f to Color.Transparent, .55f to ink.copy(if (wide) .06f else .68f), .99f to ink)))
                    }
                    Column(Modifier.fillMaxWidth().padding(horizontal = pad).padding(top = if (isTv) 16.dp else 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (isTv) {
                                Image(painterResource(R.drawable.torve_wordmark), "Torve", Modifier.width(88.dp).height(26.dp))
                                Box(Modifier.height(18.dp).width(1.dp).background(Color.White.copy(.35f)))
                            } else IconButton(onBack, Modifier.testTag("replay.back")) {
                                Icon(Icons.Default.ArrowBack, tr("Back"), tint = Color.White)
                            }
                            Text(tr("Sports Replays"), color = Color.White, fontSize = 16.sp, modifier = Modifier.weight(1f))
                            if (isTv) androidx.compose.ui.viewinterop.AndroidView(
                                factory = { android.widget.TextClock(it).apply { textSize = 15f; setTextColor(android.graphics.Color.WHITE) } })
                        }
                        if (event != null) {
                            Spacer(Modifier.height(when {
                                !hasArt -> 20.dp
                                wide -> (heroHeight * (if (hasShelf) .047f else .18f)).coerceAtLeast(12.dp)
                                compact -> 8.dp
                                else -> 132.dp
                            }))
                            val league = ReplayPresentation.competition(event)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (league.isNotBlank()) Text(league, color = gold, fontWeight = FontWeight.SemiBold,
                                    fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = heroWidth * .48f))
                                if (event.date.isNotBlank()) Text((if (league.isBlank()) "" else "   ·   ") + replayDate(event.date),
                                    color = Color.White, fontSize = 15.sp)
                            }
                            Spacer(Modifier.height(8.dp))
                            val logoHeight = if (wide) (heroWidth * (if (hasShelf) .105f else .13f)).coerceIn(86.dp, 175.dp) else 106.dp
                            Box(Modifier.testTag("replay.title")
                                .heightIn(min = if (crests.size == 2) logoHeight else 0.dp),
                                contentAlignment = Alignment.CenterStart) {
                                ReplayBadges(crests, current, Modifier.height(logoHeight).aspectRatio(1.55f)) {
                                    val display = if (headingTitle.length > 21) headingTitle.replace(" vs ", "\nvs ") else headingTitle
                                    Text(display, Modifier.fillMaxWidth(if (wide && hasArt) .56f else 1f),
                                        color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = titleSize.sp,
                                        lineHeight = (titleSize * 1.1f).sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Spacer(Modifier.height(if (isTv && hasShelf) 10.dp else 18.dp))
                        }
                        if (crests.size == 2 && current.contains('#')) {
                            Text(current, Modifier.padding(bottom = 8.dp), color = Color.White, fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        if (issue != null) Text(tr(issue.label), Modifier.padding(bottom = 12.dp).testTag("replay.issue"),
                            color = Color.White, fontSize = 16.sp)
                        if (waiting) {
                            LinearProgressIndicator(Modifier.width(180.dp).height(3.dp), color = gold)
                            Text(tr("Finding replay sources…"), Modifier.padding(vertical = 12.dp), color = muted)
                        } else {
                            val retry = issue == ReplayIssue.Playback || issue == ReplayIssue.Timeout || !hasRecording
                            val playText = when {
                                resolving -> tr("Preparing replay…")
                                retry -> tr("Retry")
                                progress != null -> tr("Resume") + "  " + ReplayPresentation.clock(progress.positionMs)
                                else -> tr("Play replay")
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                ReplayButton(playText, if (retry) Icons.Default.Refresh else Icons.Default.PlayArrow,
                                    Modifier.focusRequester(main).testTag("replay.play").then(if (!wide) Modifier.fillMaxWidth() else Modifier),
                                    primary = true, fraction = progress?.let { it.positionMs.toFloat() / it.durationMs.coerceAtLeast(1) }) {
                                    if (!busy) { if (hasRecording) onPlay(false) else { entered = false; onRefresh() } }
                                }
                                if (event != null) {
                                    ReplayButton(tr("Highlights"), Icons.Default.Slideshow, Modifier.testTag("replay.highlights"), onClick = onHighlights)
                                    ReplayButton(tr("More"), Icons.Default.MoreHoriz, Modifier.focusRequester(more).testTag("replay.more")) {
                                        open(Panel.More, more)
                                    }
                                } else ReplayButton(tr("Back"), Icons.Default.ArrowBack, onClick = onBack)
                            }
                            if (source != null) {
                                val detail = ReplayPresentation.info(source)
                                val label = listOf(ReplayPresentation.host(source), detail,
                                    if (sourceCount > 1) "$sourceCount " + tr("Sources") else "").filter { it.isNotBlank() }.joinToString("  ·  ")
                                ReplayButton(label, Icons.Default.Layers, Modifier.padding(top = 1.dp)
                                    .focusRequester(versions).testTag("replay.versions")
                                    .widthIn(max = heroWidth * if (wide) .73f else 1f), quiet = true, tv = isTv) {
                                    open(Panel.Sources, versions)
                                }
                            }
                        }
                    }
                }
                if (hasGames || related.isNotEmpty()) {
                    val heading = if (hasGames) tr(when {
                        fight != null -> "Fights"
                        race != null -> "Sessions"
                        else -> "Games"
                    }) else tr("More") + " " + (event?.let { ReplayPresentation.competition(it) } ?: "")
                    Text(heading, Modifier.padding(start = pad, top = 5.dp, bottom = 4.dp),
                        color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 20.sp)
                    LazyRow(state = row, contentPadding = PaddingValues(horizontal = pad, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        val tileWidth = if (wide) ((heroWidth - pad*2 - 42.dp) / 4) else 208.dp
                        if (hasGames) items(games, key = { it.mediaId }) { entry ->
                            ReplayTile(entry.label, null, entry.badges, entry == game, event?.date.orEmpty(),
                                Modifier.width(tileWidth).testTag("replay.game." + entry.name), event = event, bout = entry.name) {
                                if (!busy) { onGame(entry); goToPlay() }
                            }
                        } else items(related, key = { it.id }) { item ->
                            ReplayTile(ReplayPresentation.title(item, null), replayArtwork(item), ReplayPresentation.badges(item, null), false, item.date,
                                Modifier.width(tileWidth).then(if (lastTile == item.id) Modifier.focusRequester(previousTile) else Modifier), event = item) {
                                if (!busy) { lastTile = item.id; onRelated(item.id) }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            if (isTv) Row(Modifier.fillMaxWidth().padding(horizontal = pad).padding(vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                listOf("OK" to "Select", "Menu" to "Options", "Back" to "Return").forEach { (key, action) ->
                    Text(tr(key) + "   " + tr(action), color = muted, fontSize = 13.sp)
                }
            }
        }
        if (panel != null && event != null) ReplayPanel(isTv, panel == Panel.Sources, current, game, source, busy,
            progress != null, ::closePanel, onSelect = { onSource(it); goToPlay() },
            onRestart = { goToPlay(); onPlay(true) }, onVersions = { panel = Panel.Sources },
            onRefresh = { goToPlay(); entered = false; onRefresh() }, onWebsite = { closePanel(); onOpenWebsite() })
    }
}

@Composable internal fun replayDate(value: String): String {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    return remember(value, locale) {
        runCatching {
            val date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).apply { isLenient = false }.parse(value)
            java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM, locale).format(requireNotNull(date))
        }.getOrDefault(value)
    }
}

// Paint the pair atomically. Partial and missing crests always leave a readable matchup.
@Composable private fun ReplayBadges(urls: List<String>, title: String, modifier: Modifier, card: Boolean = false, fallback: @Composable () -> Unit) {
    if (urls.size != 2) { fallback(); return }
    key(urls) {
        val first = rememberAsyncImagePainter(urls[0])
        val second = rememberAsyncImagePainter(urls[1])
        val a by first.state.collectAsState()
        val b by second.state.collectAsState()
        val back = (a as? AsyncImagePainter.State.Success)?.painter
        val front = (b as? AsyncImagePainter.State.Success)?.painter
        if (back == null || front == null) {
            fallback()
        } else if (card) {
            val names = remember(title) { title.split(" vs ") }
            BoxWithConstraints(modifier.semantics { contentDescription = title }.testTag("replay.card.crests")) {
                val labelSize = (maxWidth.value * .063f).coerceIn(11f, 18f)
                val logoHeight = maxHeight * .51f
                val top = maxHeight * .10f
                val labelArea = maxHeight * .34f
                Row(Modifier.fillMaxWidth().padding(top = top)) {
                    listOf(back, front).forEachIndexed { index, logo ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Image(logo, null, Modifier.size(logoHeight), contentScale = ContentScale.Fit)
                            Box(Modifier.fillMaxWidth(.94f).height(labelArea), contentAlignment = Alignment.Center) {
                                Text(names[index], color = Color.White, fontWeight = FontWeight.SemiBold,
                                    fontSize = labelSize.sp, lineHeight = (labelSize * 1.13f).sp, textAlign = TextAlign.Center,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                Box(Modifier.fillMaxWidth().padding(top = top).height(logoHeight), contentAlignment = Alignment.Center) {
                    Text("VS.", color = Color.White.copy(.84f), fontSize = (labelSize * .91f).sp, fontWeight = FontWeight.SemiBold)
                }
            }
        } else Box(modifier.semantics { contentDescription = title }.testTag("replay.crests")) {
            listOf(back, front).forEachIndexed { index, painter ->
                Box(Modifier.align(if (index == 0) Alignment.TopStart else Alignment.BottomEnd)
                    .fillMaxWidth(.564f).aspectRatio(1f)
                    .graphicsLayer { rotationZ = if (index == 0) -2f else 2f }) {
                    Image(painter, null, Modifier.fillMaxSize().offset((-2).dp, 3.dp).blur(4.dp, BlurredEdgeTreatment.Unbounded),
                        colorFilter = ColorFilter.tint(Color.Black.copy(.55f)))
                    Image(painter, null, Modifier.fillMaxSize())
                }
            }
        }
    }
}

@Composable private fun collegeLabel(event: ReplayEvent?, game: String?, fallback: String): String {
    if (event == null || " vs " !in fallback || !ReplayPresentation.competition(event).startsWith("NCAA ")) return fallback
    val catalogue: WebReplayCatalogue = org.koin.compose.koinInject()
    return key(event, game) {
        produceState(fallback, event, game) {
            value = catalogue.rankedTitle(event, game)
        }.value
    }
}

@Composable private fun CrestTile(urls: List<String>, title: String) {
    val colors = remember(urls) {
        urls.map { Color(ReplayPresentation.crestColor(it) or 0xff000000.toInt()).copy(.38f) }
    }
    Box(Modifier.fillMaxSize().background(ink).background(Brush.horizontalGradient(colors)), contentAlignment = Alignment.Center) {
        ReplayBadges(urls, title, Modifier.fillMaxSize(), card = true) {
            Text(title, Modifier.padding(12.dp), color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable internal fun replayCaption(event: ReplayEvent): String =
    listOf(ReplayPresentation.competition(event), replayDate(event.date)).filter(String::isNotBlank).joinToString(" · ")

@Composable internal fun ReplayCardArtwork(event: ReplayEvent) {
    ReplayCardArtwork(event, remember(event) { ReplayPresentation.badges(event, null) })
}

@Composable internal fun ReplayCardArtwork(event: ReplayEvent, badges: List<String>) {
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9)) {
        val special = remember(event) { replayEventArt(event) }
        if (badges.size == 2) CrestTile(badges, collegeLabel(event, null, ReplayPresentation.title(event, null)))
        else if (special != null) ReplayEventArt(event, special)
        else {
            AsyncImage(replayArtwork(event), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            if (com.torve.android.device.DeviceFormFactor.isTv(androidx.compose.ui.platform.LocalContext.current)) {
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .92f)))),
                    contentAlignment = Alignment.BottomStart) {
                    Text(ReplayPresentation.title(event, null), Modifier.padding(12.dp), color = Color.White,
                        fontSize = 15.sp, lineHeight = 18.sp, maxLines = 3, fontWeight = FontWeight.SemiBold, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable private fun ReplayTile(title: String, artwork: Int?, badges: List<String>, selected: Boolean, date: String,
    modifier: Modifier, event: ReplayEvent? = null, bout: String? = null, onClick: () -> Unit) {
    val special = remember(event, bout) {
        event?.let { replayEventArt(it, bout) }?.takeUnless { bout != null && it is EventArt.League }
    }
    var focus by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    Column(modifier.onFocusChanged { focus = it.isFocused }.clickable(onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2.07f).clip(shape).background(Color(0xFF202530))
            .then(if (focus || selected) Modifier.border(if (focus) 3.dp else 1.dp, if (focus) Color.White else gold, shape) else Modifier),
            contentAlignment = Alignment.Center) {
            when {
                badges.size == 2 -> CrestTile(badges, collegeLabel(event, bout, title))
                event != null && special != null -> ReplayEventArt(event, special)
                artwork != null -> AsyncImage(artwork, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else -> Text(title, Modifier.padding(12.dp), color = Color.White, fontWeight = FontWeight.SemiBold,
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        if (badges.size != 2 && artwork != null && special == null) {
            Text(title, Modifier.padding(top = 6.dp), color = if (focus) gold else Color.White, fontSize = 15.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (selected || date.isNotBlank()) Row(Modifier.padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selected) Icon(Icons.Default.Check, null, tint = gold, modifier = Modifier.size(19.dp))
            if (date.isNotBlank()) Text(replayDate(date), fontSize = 13.sp, color = if (selected || focus) gold else muted, maxLines = 1)
        }
    }
}

@Composable private fun ReplayButton(label: String, icon: ImageVector, modifier: Modifier = Modifier,
    primary: Boolean = false, quiet: Boolean = false, tv: Boolean = false, fraction: Float? = null, onClick: () -> Unit) {
    var focus by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    val color = when { primary -> ink; focus -> gold; quiet -> muted; else -> Color.White }
    Row(modifier.onFocusChanged { focus = it.isFocused }
        .then(if (focus) Modifier.border(2.dp, if (primary) Color.White else gold, shape) else Modifier)
        .padding(3.dp).clip(RoundedCornerShape(7.dp))
        .background(when { primary -> gold; focus -> Color(0xFF30291D); quiet -> Color.Transparent; else -> Color(0xFF262932) })
        .clickable(onClick = onClick).heightIn(min = if (quiet && tv) 32.dp else 44.dp)
        .padding(horizontal = if (quiet) 6.dp else 14.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(19.dp), tint = color)
        Column(Modifier.weight(1f, fill = false).width(IntrinsicSize.Max)) {
            Text(label, color = color, fontSize = if (quiet) 15.sp else 16.sp, lineHeight = 19.sp,
                fontWeight = if (quiet) FontWeight.Normal else FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (fraction != null) Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(3.dp).background(Color.Black.copy(.18f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f,1f)).background(ink))
            }
        }
        if (quiet) Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(20.dp), tint = color)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable private fun ReplayPanel(isTv: Boolean, sources: Boolean, title: String, game: ReplayGame?,
    selected: ReplaySourceOption?, busy: Boolean, resume: Boolean, close: () -> Unit,
    onSelect: (ReplaySourceOption) -> Unit, onRestart: () -> Unit, onVersions: () -> Unit,
    onRefresh: () -> Unit, onWebsite: () -> Unit) {
    val first = remember(sources) { FocusRequester() }
    val reveal = remember(sources) { BringIntoViewRequester() }
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(.5f)), contentAlignment = if (isTv) Alignment.CenterEnd else Alignment.BottomCenter) {
            Column(Modifier.then(if (isTv) Modifier.fillMaxHeight().fillMaxWidth(.42f)
                else Modifier.fillMaxHeight(.85f).widthIn(max = 620.dp).fillMaxWidth().clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)))
                .background(Color(0xFF15181F)).safeDrawingPadding().padding(24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr(if (sources) "Replay source" else "More"), Modifier.weight(1f), color = Color.White, fontSize = 26.sp)
                    if (!isTv) IconButton(close) { Icon(Icons.Default.Close, tr("Close"), tint = Color.White) }
                }
                Text(title, Modifier.padding(top = 8.dp, bottom = 16.dp), color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                HorizontalDivider(color = Color.White.copy(.14f))
                key(sources) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
                        if (sources) {
                            game?.options?.forEachIndexed { index, option ->
                                val name = ReplayPresentation.host(option)
                                val duplicate = game.options.count { ReplayPresentation.host(it) == name } > 1
                                val detail = ReplayPresentation.info(option)
                                ReplayPanelRow(if (duplicate) "$name · " + (index + 1) else name, detail,
                                    if (selected == option) Icons.Default.Check else null, !busy,
                                    Modifier.testTag("replay.source." + option.id).then(if (selected == option) Modifier.focusRequester(first).bringIntoViewRequester(reveal) else Modifier)) {
                                    onSelect(option)
                                }
                            }
                            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = Color.White.copy(.14f))
                        } else {
                            if (resume) ReplayPanelRow(tr("Start over"), "", Icons.Default.Replay, !busy,
                                Modifier.focusRequester(first), onRestart)
                            if (selected != null) ReplayPanelRow(tr("Choose source"), ReplayPresentation.host(selected),
                                Icons.Default.KeyboardArrowRight, !busy, if (!resume) Modifier.focusRequester(first) else Modifier, onVersions)
                        }
                        ReplayPanelRow(tr("Refresh sources"), "", Icons.Default.Refresh, !busy,
                            Modifier.testTag("replay.refresh").then(if (selected == null) Modifier.focusRequester(first) else Modifier), onRefresh)
                        ReplayPanelRow(tr("Open website"), tr("The website may show results"), Icons.Default.OpenInNew, true, Modifier, onWebsite)
                    }
                    val focused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
                    if (isTv) LaunchedEffect(busy, focused, selected?.id) {
                        if (!busy && focused) {
                            withFrameNanos { }
                            if (sources && selected != null) reveal.bringIntoView()
                            first.requestFocus()
                        }
                    }
                }
                if (isTv) Text(tr("OK") + "   " + tr("Select") + "        " + tr("Back") + "   " + tr("Close"), color = muted, fontSize = 14.sp)
            }
        }
    }
}

@Composable private fun ReplayPanelRow(title: String, detail: String, icon: ImageVector?, enabled: Boolean,
    modifier: Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(9.dp)
    Row(modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.clip(shape)
        .then(if (focused) Modifier.background(Color(0xFF30291D)).border(2.dp, gold, shape) else Modifier)
        .clickable(enabled = enabled, onClick = onClick).heightIn(min = 54.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (focused) gold else if (enabled) Color.White else muted, fontSize = 17.sp)
            if (detail.isNotEmpty()) Text(detail, color = muted, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (icon != null) Icon(icon, null, tint = if (focused || icon == Icons.Default.Check) gold else muted)
    }
}
