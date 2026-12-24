package com.torve.android.tv.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil3.compose.AsyncImage
import com.torve.android.R
import com.torve.android.tv.components.TvScrollingSynopsis
import com.torve.android.ui.components.PreferredRatingPills
import com.torve.android.ui.detail.forEpisode
import com.torve.domain.model.*
import java.text.DateFormat

internal data class DetailEpisodeFocus(
    val season: Int,
    val episode: Episode,
    val scores: MediaRatings?,
    val sources: List<String>,
)

@Composable
internal fun TvDetailBackdrop(url: String?, still: String?, list: LazyListState, reduceMotion: Boolean) {
    Box(Modifier.fillMaxSize().background(DetailInk).graphicsLayer {
        val heroHeight = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == 0 }?.size
        val ratio = if (heroHeight == null || heroHeight == 0) 1f
            else (list.firstVisibleItemScrollOffset.toFloat() / heroHeight).coerceIn(0f, 1f)
        if (!reduceMotion) translationY = -ratio * size.height * .09f
        alpha = 1f - .86f * ratio
    }) {
        val art = Modifier.align(Alignment.TopEnd).offset(x = 84.dp).fillMaxWidth(.83f).fillMaxHeight(.83f)
        AsyncImage(url, null, art, contentScale = ContentScale.Crop)
        if (still != null) {
            AsyncImage(still, null, art.offset(x = (-52).dp), contentScale = ContentScale.Crop)
        }
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            0f to DetailInk, .30f to DetailInk, .40f to DetailInk.copy(.90f),
            .54f to DetailInk.copy(.55f), .72f to Color.Transparent
        )).background(Brush.verticalGradient(
            0f to Color.Black.copy(.31f), .16f to Color.Transparent, .39f to Color.Transparent,
            .54f to DetailInk.copy(.47f), .69f to DetailInk.copy(.94f), .82f to DetailInk,
        )))
    }
}

@Composable
internal fun DetailMasthead(series: Boolean, contextTitle: String? = null) {
    Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Image(painterResource(R.drawable.torve_wordmark), "Torve", Modifier.size(76.dp, 25.dp))
        Spacer(Modifier.height(15.dp).width(1.dp).background(Color.White.copy(.28f)))
        Text(contextTitle ?: stringResource(if (series) R.string.nav_tv_shows else R.string.nav_movies),
            color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        AndroidView(factory = { context ->
            android.widget.TextClock(context).apply {
                setTextColor(android.graphics.Color.WHITE)
                textSize = 14f
                setShadowLayer(5f, 0f, 1f, android.graphics.Color.BLACK)
                isFocusable = false
            }
        })
    }
}

@Composable
internal fun DetailStory(identity: String, description: String?, lines: Int = 3) {
    if (!description.isNullOrBlank()) {
        TvScrollingSynopsis(identity, description.trim(), TextStyle(fontSize = 16.sp, lineHeight = 21.sp),
            Color(0xffeff0f4), Modifier.fillMaxWidth(.53f), lines = lines)
    }
}

@Composable
internal fun FocusedEpisodeInfo(focus: DetailEpisodeFocus, prefs: RatingDisplayPrefs, title: @Composable () -> Unit) {
    val episode = focus.episode
    val date = remember(episode.airDate, androidx.compose.ui.platform.LocalConfiguration.current) {
        episode.airDate?.let { value ->
            runCatching {
                val parsed = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).parse(value)
                parsed?.let { DateFormat.getDateInstance(DateFormat.MEDIUM).format(it) }
            }.getOrNull() ?: value
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.height(44.dp)) { title() }
        Text(episode.name.ifBlank { "S${focus.season} E${episode.episodeNumber}" }, Modifier.fillMaxWidth(.59f),
            color = Color.White, fontSize = 32.sp, lineHeight = 36.sp, fontWeight = FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(Modifier.fillMaxWidth(.64f), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(listOfNotNull("S${focus.season} E${episode.episodeNumber}",
                episode.runtime?.takeIf { it > 0 }?.let { "$it min" }, date).joinToString("  ·  "),
                color = Color.White, fontSize = 14.sp, maxLines = 1)
            focus.scores?.takeIf { prefs.showRatingsOnDetailPage && prefs.maxRatingsOnCard > 0 }?.let {
                PreferredRatingPills(ratings = it, prefs = prefs.forEpisode(it))
            }
            Text(focus.sources.joinToString(" · "), color = DetailMuted, fontSize = 13.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
        DetailStory("${focus.season}:${episode.episodeNumber}", episode.overview)
    }
}

@Composable
internal fun DetailAction(
    text: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isPrimary: Boolean = false,
    progress: Float? = null,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    var focus by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)
    val color = when {
        isPrimary -> DetailInk
        focus -> DetailGold
        else -> Color.White
    }
    val surface = when {
        isPrimary -> DetailGold
        focus -> DetailFocus
        else -> Color(0xcf262932)
    }
    Box(modifier
        .onFocusChanged { focus = it.isFocused; if (focus) onFocused() }
        .graphicsLayer { alpha = if (enabled) 1f else .68f }
        .border(2.dp, when { focus && isPrimary -> Color.White; focus -> DetailGold; else -> Color.Transparent }, RoundedCornerShape(11.dp))
        .padding(3.dp).background(surface, shape)
        .semantics { if (!enabled) disabled() }
        .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) { if (enabled) onClick() }
        .heightIn(min = 40.dp).widthIn(min = if (isPrimary) 124.dp else 0.dp, max = 270.dp)
        .padding(horizontal = 15.dp), contentAlignment = Alignment.Center) {
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(17.dp), tint = color)
            Text(text, fontSize = 15.sp, lineHeight = 19.sp, color = color, maxLines = 2,
                fontWeight = if (isPrimary) FontWeight.SemiBold else FontWeight.Medium, overflow = TextOverflow.Ellipsis)
        }
        if (progress != null && progress > 0f) {
            Canvas(Modifier.matchParentSize().padding(bottom = 4.dp)) {
                val line = androidx.compose.ui.geometry.Offset(0f, size.height)
                val width = 2.dp.toPx()
                drawLine(DetailInk.copy(.22f), line, line.copy(x = size.width), width, StrokeCap.Round)
                drawLine(DetailInk, line, line.copy(x = size.width * progress.coerceIn(0f, 1f)), width, StrokeCap.Round)
            }
        }
    }
}

@Composable
internal fun DetailHints(episode: Boolean, primary: Boolean, backToTop: Boolean) {
    Row(Modifier.fillMaxWidth().height(38.dp).background(DetailInk).padding(horizontal = 38.dp)
        .drawDetailRule(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(21.dp)) {
        RemoteHint("OK", stringResource(when {
            episode -> R.string.fire_play_episode
            primary -> R.string.tv_action_play
            else -> R.string.tv_browse_select
        }))
        RemoteHint(stringResource(R.string.tv_browse_menu), stringResource(R.string.tv_browse_options))
        RemoteHint(stringResource(R.string.common_back), stringResource(if (backToTop) R.string.fire_title else R.string.fire_return))
    }
}

private fun Modifier.drawDetailRule() = this.then(Modifier.drawBehind {
    drawLine(Color.White.copy(.12f), androidx.compose.ui.geometry.Offset.Zero,
        androidx.compose.ui.geometry.Offset(size.width, 0f), 1f)
})
