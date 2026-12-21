package com.torve.android.tv.screens

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil3.compose.AsyncImage
import com.torve.android.R
import com.torve.android.tv.TV_PAGE_CONTENT_GUTTER
import com.torve.android.tv.runHomeHeroCarousel
import com.torve.android.tv.withRetainedHeroLogo
import com.torve.android.tv.components.*
import com.torve.android.tv.settings.rememberTvReduceMotionPreference
import com.torve.android.tv.settings.rememberTvHomeCarouselPreference
import com.torve.android.ui.theme.Amber
import com.torve.android.ui.theme.Obsidian
import com.torve.android.ui.theme.Snow
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.model.RatingDisplayPrefs
import com.torve.presentation.watching.ContinueWatchingEntry
import com.torve.presentation.watching.minutesLeft

// Draw behind the transparent menu, outside the scrolling list's clipped viewport.
@Composable
internal fun TvHomeBackdrop(url: String) {
    val reduceMotion = rememberTvReduceMotionPreference()
    Box(Modifier.fillMaxWidth().fillMaxHeight(.76f).background(Obsidian)) {
        if (reduceMotion) {
            AsyncImage(url.takeIf(String::isNotBlank), null, Modifier.fillMaxSize(),
                alignment = Alignment.Center, contentScale = ContentScale.Crop)
        } else Crossfade(url, animationSpec = tween(420), label = "homeArtwork") {
            if (it.isNotBlank()) AsyncImage(it, null, Modifier.fillMaxSize(), alignment = Alignment.Center, contentScale = ContentScale.Crop)
        }
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            0f to Obsidian.copy(alpha = .94f), .38f to Obsidian.copy(alpha = .68f), .8f to Color.Transparent))
            .background(Brush.verticalGradient(0f to Obsidian.copy(alpha = .74f), .24f to Color.Transparent,
                .52f to Color.Transparent, .84f to Obsidian.copy(alpha = .94f), 1f to Obsidian)))
    }
}

/** Owned by Home, outside the lazy list. A newly composed banner uses the same clock and page. */
internal class HomeHeroRotation(private val index: MutableIntState) {
    var page by index
    var inView by mutableStateOf(false)
    var selecting by mutableStateOf(false)
    var interaction by mutableIntStateOf(0)
    var plotLengths: List<Int> = emptyList()

    fun move(step: Int, count: Int) {
        page = (page.coerceIn(0, count - 1) + count + step) % count
    }
}

@Composable
internal fun rememberHomeHeroRotation(
    owner: String?, language: String, active: Boolean, atTop: State<Boolean>, count: Int,
): HomeHeroRotation {
    val index = rememberSaveable(owner, language) { mutableIntStateOf(0) }
    val rotation = remember(index) { HomeHeroRotation(index) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = LocalView.current
    // Reduce Motion controls the transition in TvHomeBackdrop. The viewer can
    // independently turn off automatic page changes and still use the arrows.
    val automatic = rememberTvHomeCarouselPreference()
    val pageCount by rememberUpdatedState(count)
    // The full banner can be visible before the remote has ever given a button focus.
    // Don't key the effect on individual slides, catalogue refreshes, or artwork updates.
    val running = active && automatic && count > 1 && (atTop.value || rotation.inView) && !rotation.selecting
    LaunchedEffect(lifecycle, view, rotation, running, rotation.interaction) {
        if (!running) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            runHomeHeroCarousel {
                if (!view.hasWindowFocus() || rotation.selecting || pageCount < 2) null else {
                    rotation.move(1, pageCount)
                    rotation.plotLengths.getOrNull(rotation.page) ?: 0
                }
            }
        }
    }
    return rotation
}

@Composable
internal fun TvHomeResumeHero(
    entry: ContinueWatchingEntry?,
    primary: FocusRequester,
    menu: FocusRequester,
    onContentFocused: (FocusRequester) -> Unit,
    discovery: List<MediaItem>,
    active: Boolean,
    bannerFocus: MutableState<Boolean>,
    rotation: HomeHeroRotation,
    owner: String?,
    language: String,
    ratingPrefs: RatingDisplayPrefs,
    onBackdrop: (String?) -> Unit,
    onPlay: (ContinueWatchingEntry) -> Unit,
    onDetails: (ContinueWatchingEntry) -> Unit,
) {
    val pages = remember(entry, discovery) { listOfNotNull(entry?.item) + discovery }
    if (pages.isEmpty()) return
    val page = rotation.page.coerceIn(pages.indices)
    val raw = pages[page]
    val resume = entry?.takeIf { page == 0 }
    val details = remember { FocusRequester() }
    val visible = active && (bannerFocus.value || rotation.inView)
    // Only the expensive focused lookup is visibility-dependent. Never replace
    // an enriched slide with the sparse playback record during a focus move.
    if (visible) {
        RememberFocusedTvPreviewDetails(raw, "homeSpotlight")
        RememberFocusedTvImdb(raw, "homeSpotlight")
    }
    val slides = rememberTvVisibleMetadata(pages, "homeSpotlight", needsOverview = true, needsDetails = true)
    val logos = remember(owner, language) { mutableMapOf<Pair<MediaType, String>, MediaItem>() }
    val identity = raw.type to raw.id
    val enriched = slides[page].withRetainedHeroLogo(logos[identity])
    SideEffect {
        rotation.plotLengths = slides.map { it.overview?.length ?: 0 }
        logos.keys.retainAll(pages.map { it.type to it.id }.toSet())
        if (!enriched.logoUrl.isNullOrBlank()) logos[identity] = enriched
    }
    // The picture, label, plot and actions are all bound to this same page.
    // Even a slide without art owns the background while the banner is visible.
    val art = enriched.titlelessBackdropUrl?.takeIf { it.isNotBlank() }
        ?: enriched.backdropUrl?.takeIf { it.isNotBlank() } ?: enriched.posterUrl.orEmpty()
    val updateBackdrop by rememberUpdatedState(onBackdrop)
    DisposableEffect(bannerFocus, rotation) {
        onDispose {
            bannerFocus.value = false
            rotation.inView = false
            rotation.selecting = false
            updateBackdrop(null)
        }
    }
    SideEffect { updateBackdrop(if (visible) art else null) }
    val plot = enriched.overview.orEmpty().trim()
    val height = (LocalConfiguration.current.screenHeightDp * .535f).coerceIn(272f, 450f).dp
    val selection = resume ?: ContinueWatchingEntry(enriched)
    Box(Modifier.fillMaxWidth().heightIn(min = height).testTag("tv.home.resume")
        .onGloballyPositioned { rotation.inView = it.boundsInWindow().height >= it.size.height * .98f }
        // While a poster owns the backdrop, hide the banner's text, buttons
        // and dots together without removing the UP focus target.
        .graphicsLayer { alpha = if (visible) 1f else 0f }
        .onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown) rotation.interaction++
            // Never swap the target between the remote's key-down and key-up.
            if (it.key == Key.DirectionCenter || it.key == Key.Enter) rotation.selecting = it.type == KeyEventType.KeyDown
            false
        }.onFocusChanged {
            if (it.hasFocus && !bannerFocus.value) rotation.interaction++
            bannerFocus.value = it.hasFocus
            if (!it.hasFocus) rotation.selecting = false
        }.focusGroup()) {
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth(.56f)
            .padding(start = TV_PAGE_CONTENT_GUTTER, top = 10.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (resume != null) stringResource(R.string.home_continue_watching).uppercase()
                else tvSettingsLabel("Featured").uppercase(), color = Amber, fontWeight = FontWeight.Bold,
                fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 1.4.sp)
            // Keep the layout nodes in the same order when a resume slide becomes
            // a discovery slide. The logo loader already resets on a new URL.
            TvTitleArtworkOrText(item = enriched.copy(title = enriched.tvPreviewShowTitle()),
                modifier = Modifier.widthIn(max = 400.dp).fillMaxWidth().height(62.dp),
                textStyle = MaterialTheme.typography.headlineSmall.copy(fontSize = 26.sp, lineHeight = 29.sp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                val facts = listOfNotNull(enriched.year?.toString(),
                    if (resume?.season != null && resume.episode != null) "S${resume.season} E${resume.episode}" else null,
                    enriched.runtime?.takeIf { it > 0 }?.let { if (it >= 60) "${it/60}h ${it%60}m" else "${it}m" })
                Text(facts.joinToString("  ·  "), color = Snow, fontSize = 13.sp, maxLines = 1)
                Box { TvPosterRatingPills(enriched, ratingPrefs.tvExternalCardRatingPrefs()) }
                val remaining = resume?.minutesLeft()
                Text(if (remaining == null) "" else stringResource(R.string.home_minutes_left, remaining),
                    color = Snow, fontSize = 13.sp, maxLines = 1)
            }
            TvScrollingSynopsis(identity = "${raw.type}:${raw.id}", text = plot,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 18.sp),
                color = Snow.copy(alpha = .94f), modifier = Modifier.fillMaxWidth().height(72.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val label = stringResource(if ((resume?.positionMs ?: 0L) > 0) R.string.player_resume else R.string.common_play)
                HeroAction(label, true, primary, details, menu, onContentFocused, pages.size > 1,
                    { rotation.move(-1, pages.size) }, { onPlay(selection) })
                HeroAction(stringResource(R.string.common_details), false, details, primary, menu, onContentFocused,
                    pages.size > 1, { rotation.move(1, pages.size) }, { onDetails(selection) })
            }
            val progress = resume?.progressPercent?.coerceIn(0f, 1f) ?: 0f
            LinearProgressIndicator(progress = { progress },
                modifier = Modifier.width(190.dp).height(3.dp)
                    .graphicsLayer { alpha = if (progress > 0f) 1f else 0f }
                    .then(if (progress > 0f) Modifier else Modifier.clearAndSetSemantics {}),
                color = Amber, trackColor = Snow.copy(alpha = .25f))
        }
        if (pages.size > 1) Row(Modifier.align(Alignment.BottomEnd).padding(end = 32.dp, bottom = 26.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            repeat(pages.size) { i ->
                Box(Modifier.size(if (i == page) 19.dp else 5.dp, 5.dp)
                    .background(if (i == page) Amber else Snow.copy(alpha = .48f), CircleShape))
            }
        }
    }
}

@Composable
private fun HeroAction(label: String, primary: Boolean, requester: FocusRequester, other: FocusRequester,
    menu: FocusRequester, onContentFocused: (FocusRequester) -> Unit, canCycle: Boolean,
    onCycle: () -> Unit, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val ink = if (focused || primary) Obsidian else Snow
    Row(Modifier.height(46.dp).focusRequester(requester)
        .onFocusChanged { focused = it.isFocused; if (focused) onContentFocused(requester) }
        .focusProperties { up = menu; if (primary) right = other else left = other }
        .onPreviewKeyEvent { event ->
            val edge = if (primary) Key.DirectionLeft else Key.DirectionRight
            if (event.key != edge || !canCycle) false else {
                if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) onCycle()
                true
            }
        }.border(2.dp, if (focused) Amber else Color.Transparent, CircleShape)
        .padding(4.dp).clip(CircleShape)
        .background(when { focused -> Snow; primary -> Amber; else -> Snow.copy(alpha = .16f) })
        .clickable(onClick = onClick).padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (primary) Icons.Filled.PlayArrow else Icons.Filled.Info, null, tint = ink, modifier = Modifier.size(18.dp))
        Text(label, color = ink, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
