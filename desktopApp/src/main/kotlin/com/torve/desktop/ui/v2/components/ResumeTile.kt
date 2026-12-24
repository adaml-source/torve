package com.torve.desktop.ui.v2.components

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.torve.desktop.ui.l10n.ds
import com.torve.desktop.ui.theme.TorveDesktopThemeTokens
import com.torve.domain.model.*

internal fun WatchProgress.resumeItem() = MediaItem(
    id = mediaId, tmdbId = mediaId.extractTmdbIdOrNull(), type = mediaType,
    title = showTitle?.takeIf { it.isNotBlank() } ?: title,
    posterUrl = posterUrl, backdropUrl = backdropUrl,
)

internal fun WatchProgress.remainingMinutes(): Long? =
    if (positionMs >= 0 && durationMs > positionMs) (durationMs - positionMs - 1) / 60_000 + 1 else null

@Composable
internal fun ContinueWatchingTile(
    progress: WatchProgress, ratings: MediaRatings?, onResume: (MediaItem, Int?, Int?) -> Unit,
    onDetails: (MediaItem) -> Unit, style: CardStyle = CardStyle(),
) {
    val item = progress.resumeItem()
    val episode = if (progress.seasonNumber != null && progress.episodeNumber != null)
        "S${progress.seasonNumber} E${progress.episodeNumber}" else null
    val time = progress.remainingMinutes()?.let { "$it " + ds("min left") }
        ?: progress.positionMs.takeIf { it > 0 }?.let { "${it/60000}:${(it/1000%60).toString().padStart(2, '0')}" }
    val completeEpisode = progress.mediaType == MediaType.MOVIE || episode != null
    val resume = completeEpisode && !progress.isContentPlaceholder
    ResumeTile(
        title = item.title, artwork = item.backdropUrl, poster = item.posterUrl,
        subtitle = listOfNotNull(episode, time).joinToString("  ·  "),
        fraction = progress.progressPercent, ratings = ratings, style = style,
        action = ds(if (resume) "Resume" else "Details"),
        open = {
            if (resume) onResume(item, progress.seasonNumber, progress.episodeNumber)
            else onDetails(item)
        },
        details = if (resume) ({ onDetails(item) }) else null,
    )
}

@Composable
internal fun ResumeTile(
    title: String, artwork: String?, poster: String?, subtitle: String, fraction: Float?,
    action: String, open: () -> Unit, details: (() -> Unit)? = null, ratings: MediaRatings? = null,
    style: CardStyle = CardStyle(),
) {
    val colors = TorveDesktopThemeTokens.colors
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    val highlighted = hovered || focused
    val customSize = style.size != CardSizePrefs()
    val portrait = customSize && style.size.orientation == CardOrientation.PORTRAIT
    val width = if (customSize) style.size.resolvedWidthDp().dp else 284.dp
    val primary = if (portrait) poster else artwork
    val fallback = if (portrait) artwork else poster
    val art = rememberCachedBitmap(primary) ?: if (primary != fallback) rememberCachedBitmap(fallback) else null
    val shape = RoundedCornerShape(style.appearance.cornerRadiusDp.dp)
    val prefs = LocalRatingDisplayPrefs.current
    Column(Modifier.width(width)) {
        Box(Modifier.fillMaxWidth().aspectRatio(if (customSize) style.size.resolvedAspectRatio() else 16f / 9f)
            .clip(shape).background(colors.fieldSurface)
            .then(if (highlighted) Modifier.border(2.dp, colors.accent, shape) else Modifier)
            .hoverable(source).clickable(source, indication = null, onClickLabel = action, onClick = open)) {
            if (art != null) {
                Image(art, title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Text(title, Modifier.align(Alignment.Center).padding(12.dp), color = colors.textPrimary,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                0.4f to Color.Transparent, 1f to Color.Black.copy(alpha = .7f))))
            if (prefs.pillPosition == RatingPillPosition.INSIDE && ratings != null)
                DesktopRatingPills(ratings, Modifier.align(Alignment.TopStart).padding(8.dp))
            if (details != null)
                Icon(Icons.Filled.PlayArrow, action, Modifier.align(Alignment.BottomStart).padding(12.dp)
                    .background(if (highlighted) colors.accent else Color.Black.copy(alpha = .65f), CircleShape)
                    .size(32.dp).padding(6.dp), tint = if (highlighted) Color.Black else Color.White)
            if (fraction != null && fraction > 0f)
                Box(Modifier.fillMaxWidth().height(4.dp).align(Alignment.BottomStart).background(Color.White.copy(alpha = .26f))) {
                    Box(Modifier.fillMaxWidth(fraction.coerceAtMost(1f)).fillMaxHeight().background(colors.accent))
                }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable(onClickLabel = action, onClick = open),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (style.appearance.titlePosition != CardTitlePosition.HIDDEN)
                    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (highlighted) colors.accent else colors.textPrimary)
                if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (details != null) IconButton(onClick = details, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Filled.Info, ds("Details"), tint = colors.textSecondary, modifier = Modifier.size(18.dp))
            }
        }
        if (prefs.pillPosition == RatingPillPosition.OUTSIDE && ratings != null) DesktopRatingPills(ratings)
    }
}
