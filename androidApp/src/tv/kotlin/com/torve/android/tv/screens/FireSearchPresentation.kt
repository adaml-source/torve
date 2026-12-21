package com.torve.android.tv.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.torve.android.BuildConfig
import com.torve.android.R
import com.torve.android.tv.components.*
import com.torve.android.tv.components.tvSettingsLabel as label
import com.torve.android.tv.settings.rememberTvFocusPreviewPolicy
import com.torve.android.ui.theme.*
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.sourceavailability.SourceAvailabilityKind
import com.torve.domain.sourceavailability.SourceAvailabilityRecord
import java.util.Locale

internal val fireSearch = BuildConfig.FLAVOR.startsWith("amazon", ignoreCase = true)

// The preview column starts below the toolbar, while the video starts at the top of the page.
private val trailerTop = 6.dp
private val toolbarBottom = 11.dp + 36.dp + 6.dp
private val titleBelowTrailer = trailerTop + minimumTrailerFrame + 8.dp - toolbarBottom

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun FireSearchToolbar(
    query: String, filterType: String?, activeFilters: Int,
    search: FocusRequester, clear: FocusRequester, all: FocusRequester, movies: FocusRequester,
    shows: FocusRequester, filters: FocusRequester, view: FocusRequester, rail: FocusRequester,
    onMoveDown: () -> Unit, onFocus: (FocusRequester) -> Unit, onSearch: () -> Unit,
    onClear: () -> Unit, onScope: (String?) -> Unit, onFilters: () -> Unit, onView: () -> Unit,
) {
    val filled = query.isNotBlank()
    val targets = listOfNotNull(search, clear.takeIf { filled }, all, movies, shows, filters, view)
    fun Modifier.control(target: FocusRequester): Modifier {
        val i = targets.indexOf(target)
        return focusRequester(target).focusProperties {
            left = targets.getOrNull(i - 1) ?: FocusRequester.Cancel
            right = targets.getOrNull(i + 1) ?: FocusRequester.Cancel
            up = rail
        }.onPreviewKeyEvent {
            if (it.key != Key.DirectionDown) false
            else { if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0) onMoveDown(); true }
        }
    }
    Row(Modifier.fillMaxWidth(.642f).height(36.dp).testTag("search_toolbar"),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        var focused by remember { mutableStateOf(false) }
        var clearFocused by remember { mutableStateOf(false) }
        val shape = RoundedCornerShape(7.dp)
        Row(Modifier.weight(1f).fillMaxHeight().background(if (focused) Color(0xFF2A251C) else Color(0xFF1B1E26), shape)
            .then(if (focused) Modifier.border(2.dp, liveGold, shape) else Modifier),
            verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).fillMaxHeight().control(search)
                .onFocusChanged { focused = it.isFocused; if (focused) onFocus(search) }
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onSearch)
                .padding(start = 11.dp, end = 5.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val tint = if (focused) liveGold else Silver
                Icon(Icons.Default.Search, null, Modifier.size(18.dp), tint)
                LiveText(if (filled) query else label("Search movies and shows"), 14, if (filled) Snow else tint)
            }
            if (filled) {
                Icon(Icons.Default.Close, label("Clear"), Modifier.padding(end = 4.dp).size(27.dp)
                    .testTag("search_clear_query").control(clear)
                    .onFocusChanged { clearFocused = it.isFocused; if (clearFocused) onFocus(clear) }
                    .background(if (clearFocused) liveGold else Color.Transparent, RoundedCornerShape(14.dp))
                    .clickable { search.requestFocus(); onClear() }.padding(6.dp), if (clearFocused) Obsidian else Silver)
            }
        }
        @Composable
        fun tool(name: String, target: FocusRequester, icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
                 selected: Boolean = false, action: () -> Unit) {
            var active by remember { mutableStateOf(false) }
            val color = when { active -> Obsidian; selected -> liveGold; else -> Color(0xFFD8DAE1) }
            Box(Modifier.height(32.dp).widthIn(max = 94.dp).control(target)
                .semantics { this.selected = selected }
                .onFocusChanged { active = it.isFocused; if (active) onFocus(target) }
                .background(if (active) liveGold else Color.Transparent, RoundedCornerShape(5.dp))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = action)
                .padding(horizontal = 7.dp), contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (icon != null) Icon(icon, null, Modifier.size(16.dp), color)
                    LiveText(label(name), 14, color, bold = selected || active)
                }
                if (selected && !active) Box(Modifier.matchParentSize(), contentAlignment = Alignment.BottomCenter) {
                    Box(Modifier.fillMaxWidth().height(2.dp).background(liveGold))
                }
            }
        }
        tool("All", all, selected = filterType == null) { onScope(null) }
        tool("Movies", movies, selected = filterType == "movie") { onScope("movie") }
        tool("Shows", shows, selected = filterType == "tv") { onScope("tv") }
        Box(Modifier.width(1.dp).height(18.dp).background(Color(0xFF373A43)))
        tool(label("Filters") + if (activeFilters > 0) " · $activeFilters" else "", filters, Icons.Default.Tune, action = onFilters)
        tool("View", view, Icons.Default.GridView, action = onView)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FireSearchPoster(
    item: MediaItem, density: TvSearchDensity, modifier: Modifier,
    onFocused: () -> Unit, onClick: () -> Unit, options: ((Rect?) -> Unit)?,
) {
    var focus by remember { mutableStateOf(false) }
    var bounds by remember { mutableStateOf<Rect?>(null) }
    var pressed by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(6.dp)
    val image = item.posterUrl?.takeIf(String::isNotBlank) ?: item.backdropUrl
    Column(modifier.semantics { contentDescription = item.title }
        .onFocusChanged { focus = it.isFocused; if (focus) onFocused() else pressed = false }
        // Some TV remotes signal a hold with a repeated centre key before Compose's long-click timer.
        .onPreviewKeyEvent { event ->
            val key = event.nativeKeyEvent
            if (options == null || (event.key != Key.DirectionCenter && event.key != Key.Enter &&
                    event.key != Key.NumPadEnter)) return@onPreviewKeyEvent false
            if (event.type == KeyEventType.KeyDown) {
                if (key.repeatCount == 0) pressed = true
                else if (pressed) {
                    pressed = false
                    options(bounds)
                }
            } else if (event.type == KeyEventType.KeyUp && pressed) {
                pressed = false
                if (!key.isCanceled) {
                    if (key.eventTime - key.downTime >= android.view.ViewConfiguration.getLongPressTimeout())
                        options(bounds)
                    else onClick()
                }
            }
            true
        }
        .combinedClickable(interactionSource = remember { MutableInteractionSource() }, indication = null,
            onLongClick = options?.let { open -> { open(bounds) } }, onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).onGloballyPositioned { bounds = it.boundsInWindow() }
            .clip(shape).background(Charcoal)
            .then(if (focus) Modifier.border(2.5.dp, liveGold, shape) else Modifier)) {
            if (image != null) AsyncImage(image, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else LiveText(item.title, 11, Silver, Modifier.align(Alignment.Center).padding(5.dp), lines = 3)
        }
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val showTitles = remember(ctx) { ctx.getSharedPreferences("tv_prefs", android.content.Context.MODE_PRIVATE)
            .getBoolean("tv_show_poster_titles", true) }
        val showRatings = com.torve.android.tv.settings.rememberTvPosterRatingsPreference()
        val large = density == TvSearchDensity.SHOWCASE
        val compact = density.columns >= 10
        Column(Modifier.fillMaxWidth().testTag("search_footer:" + item.id).padding(top = if (large) 4.dp else 2.dp)) {
            val lines = if (large) 2 else 1
            val size = if (large) 11 else if (compact) 9 else 10
            if (showTitles) Text(item.title, color = if (focus) liveGold else Snow, fontWeight = if (focus) FontWeight.SemiBold else FontWeight.Medium,
                fontSize = size.sp, lineHeight = (size + 2).sp, minLines = lines, maxLines = lines, overflow = TextOverflow.Ellipsis)
            Row(Modifier.fillMaxWidth().height(if (large) 14.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
                val textSize = if (large) 10 else if (compact) 8 else 9
                LiveText(item.year?.toString().orEmpty(), textSize, Silver, Modifier.testTag("search_year:" + item.id))
                if (item.type == MediaType.SERIES && large)
                    Icon(Icons.Default.Tv, label("TV Shows"), Modifier.padding(start = 3.dp).size(11.dp), Silver)
                Spacer(Modifier.weight(1f))
                if (showRatings) item.ratings?.imdbScore?.takeIf { it > 0 && it <= 10 }?.let {
                    if (!compact) Image(painterResource(R.drawable.tv_search_logo_imdb), "IMDb",
                        Modifier.padding(end = 3.dp).size(if (large) 12.dp else 10.dp))
                    LiveText("%.1f".format(Locale.US, it), textSize, Color(0xFFD6D9E1),
                        Modifier.testTag("search_imdb_score:" + item.id))
                }
            }
        }
    }
}

@Composable
internal fun FireSearchArtwork(item: MediaItem, modifier: Modifier) {
    val artwork = item.backdropUrl?.takeIf(String::isNotBlank) ?: item.posterUrl ?: return
    Box(modifier.fillMaxWidth(.46f).fillMaxHeight(.60f)) {
        AsyncImage(artwork, null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            0f to Obsidian, .17f to Obsidian.copy(alpha = .98f), .28f to Obsidian.copy(alpha = .78f),
            .50f to Color.Transparent)).background(Brush.verticalGradient(
            0f to Obsidian, .24f to Color.Transparent, .43f to Color.Transparent,
            .78f to Obsidian.copy(alpha = .78f), 1f to Obsidian)))
    }
}

@Composable
internal fun FireSearchTrailer(item: MediaItem, owner: String?, language: String, controls: TvPreviewControls, modifier: Modifier) {
    // Search has a fixed preview. The page/row expansion switches only apply to poster rails.
    val policy = rememberTvFocusPreviewPolicy(owner)
    if (policy.choices[TV_PREVIEW_TRAILERS] != true || !item.canRequestTvTrailer()) return
    val sound = policy.choices[TV_PREVIEW_SOUND] == true
    val youtube = policy.choices[TV_PREVIEW_YOUTUBE] == true
    key(owner, item.type, item.id, sound, language, youtube) {
        TvPreviewTrailer(item, modifier.padding(top = trailerTop, end = 12.dp).width(328.dp).height(minimumTrailerFrame),
            sound = sound, controls = controls, owner = owner, language = language, allowYouTube = youtube)
    }
}

@Composable
internal fun FireSearchDetails(item: MediaItem, watched: Boolean, availability: SourceAvailabilityRecord?,
                               playing: Boolean, modifier: Modifier, artworkLookupPending: Boolean) {
    val info = availability?.signals?.filter { it.kind != SourceAvailabilityKind.WATCH_HISTORY }
        ?.distinctBy { it.badge }?.take(2)?.joinToString(" · ") { it.badge }.orEmpty()
    val metadata = buildList {
        item.year?.let { add(it.toString()) }
        add(label(if (item.type == MediaType.SERIES) "TV Shows" else "Movie"))
        item.runtime?.takeIf { it > 0 }?.let { n -> add(listOfNotNull(
            (n / 60).takeIf { it > 0 }?.let { it.toString() + "h" },
            (n % 60).takeIf { it > 0 }?.let { it.toString() + "m" }).joinToString(" ")) }
        if (item.type == MediaType.SERIES && item.seasons.isNotEmpty())
            add(item.seasons.size.toString() + " " + label(if (item.seasons.size == 1) "season" else "seasons"))
        if (item.adult == true) add("18+")
    }
    Column(modifier.fillMaxHeight().padding(top = if (playing) titleBelowTrailer else 80.dp),
        verticalArrangement = Arrangement.spacedBy(if (playing) 6.dp else 8.dp)) {
        var waiting by remember(item.tvSearchStableKey(), artworkLookupPending) { mutableStateOf(artworkLookupPending) }
        LaunchedEffect(item.tvSearchStableKey(), artworkLookupPending) {
            if (artworkLookupPending) {
                // Keep the title slot stable, but never leave a slow/offline lookup blank indefinitely.
                kotlinx.coroutines.delay(1_200)
                waiting = false
            }
        }
        TvTitleArtworkOrText(item, Modifier.widthIn(max = 246.dp).fillMaxWidth().height(if (playing) 38.dp else 72.dp),
            textStyle = MaterialTheme.typography.titleLarge, artworkLookupPending = waiting)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            LiveText(metadata.joinToString("  ·  "), 13, Snow, Modifier.weight(1f), lines = 2)
            if (watched && item.type == MediaType.MOVIE)
                Icon(Icons.Default.Check, label("Watched"), Modifier.size(16.dp).testTag("search_preview_watched"), liveGold)
        }
        TvSearchProviderRatingCards(item, inline = true)
        if (info.isNotBlank()) LiveText(info, 12, Silver)
        item.overview?.takeIf { it.isNotBlank() }?.let { plot ->
            TvScrollingSynopsis(item.tvSearchStableKey(), plot,
                MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 21.sp),
                Color(0xFFE0E2E9), Modifier.testTag("search_preview_summary"), lines = if (playing && info.isNotBlank()) 3 else if (playing) 4 else 5)
        }
    }
}

@Composable
internal fun FireSearchLegend(grid: Boolean, playing: Boolean) {
    Column(Modifier.fillMaxWidth().height(42.dp)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF272A32)))
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            PanelHint("OK", if (grid) "Details" else "Choose")
            Spacer(Modifier.width(20.dp))
            if (grid) PanelHint("Hold OK", "Options") else PanelHint("↓", "Results")
            Spacer(Modifier.width(20.dp))
            PanelHint("Menu", "Filters")
            if (playing) { Spacer(Modifier.width(20.dp)); PanelHint("Play", "Full screen") }
            Spacer(Modifier.weight(1f))
            PanelHint("Back", if (grid) "Search" else "Top menu")
        }
    }
}


/** A single editable focus target. Leaving the keyboard gives Down to the first suggestion. */
@Composable
internal fun FireSearchEditor(
    text: String, onChange: (String) -> Unit, input: FocusRequester, below: FocusRequester, onSubmit: () -> Unit,
) {
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val window = androidx.compose.ui.platform.LocalWindowInfo.current
    var focused by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf(false) }
    LaunchedEffect(focused, window.isWindowFocused) {
        if (opened || !focused || !window.isWindowFocused) return@LaunchedEffect
        withFrameNanos { }
        keyboard?.show()
        opened = true
    }
    val shape = RoundedCornerShape(8.dp)
    androidx.compose.foundation.text.BasicTextField(
        value = text, onValueChange = onChange, singleLine = true,
        cursorBrush = androidx.compose.ui.graphics.SolidColor(liveGold),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = Snow),
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { onSubmit() }, onDone = { onSubmit() }),
        modifier = Modifier.fillMaxWidth().height(42.dp).testTag("search_query_input").focusRequester(input)
            .onFocusChanged { focused = it.isFocused }
            .focusProperties { down = below }
            .onPreviewKeyEvent {
                when (it.key) {
                    Key.Enter, Key.NumPadEnter -> {
                        if (it.type == KeyEventType.KeyUp) onSubmit()
                        true
                    }
                    Key.DirectionDown -> {
                        if (it.type == KeyEventType.KeyDown) { keyboard?.hide(); below.requestFocus() }
                        true
                    }
                    else -> false
                }
            },
        decorationBox = { field ->
            Row(Modifier.fillMaxSize().background(Gunmetal, shape)
                .then(if (focused) Modifier.border(1.5.dp, liveGold, shape) else Modifier)
                .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Default.Search, null, Modifier.size(19.dp), if (focused) liveGold else Silver)
                Box(Modifier.weight(1f)) {
                    if (text.isEmpty()) LiveText(label("Enter a title or description"), 14, Silver)
                    field()
                }
            }
        },
    )
}

