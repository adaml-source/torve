package com.torve.android.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.SubcomposeAsyncImage
import com.torve.domain.model.MediaItem
import kotlinx.coroutines.delay
import java.util.Date
import java.util.Locale
import kotlin.math.ceil

@Composable
internal fun PausedVideoDetails(item: MediaItem?, title: String, season: Int?, episode: Int?, overview: String?,
                                position: Long, duration: Long, speed: Float, tv: Boolean) {
    val context = LocalContext.current
    val millis = ((duration - position).coerceAtLeast(0L) / speed.coerceAtLeast(.1f).toDouble()).toLong()
    val now by produceState(System.currentTimeMillis()) {
        while (true) { delay(30_000); value = System.currentTimeMillis() }
    }
    fun time(minutes: Long) = if (minutes >= 60) "%dh %02dm".format(minutes / 60, minutes % 60) else "%dm".format(minutes)
    val details = listOfNotNull(
        item?.year?.toString(),
        if (season != null && episode != null) "S$season E$episode" else null,
        duration.takeIf { it > 0 }?.let { time((it + 30_000) / 60_000) },
        (item?.ratings?.imdbScore?.toDouble() ?: item?.rating)?.takeIf { it > 0 }?.let { String.format(Locale.getDefault(), "★ %.1f", it) },
        item?.genres?.take(2)?.joinToString(", ") { it.name }?.takeIf { it.isNotBlank() }
    ).joinToString("  ·  ")
    BoxWithConstraints(Modifier.fillMaxSize().background(Brush.horizontalGradient(
        listOf(Color.Black.copy(alpha = .92f), Color.Black.copy(alpha = .60f), Color.Black.copy(alpha = .14f))
    )).safeDrawingPadding()) {
        val tight = maxHeight < 460.dp
        val showDescription = maxHeight >= 340.dp
        val width = if (maxWidth < 520.dp) maxWidth - 48.dp else maxWidth * .42f
        val heading = item?.title ?: title
        val logoFallback: @Composable () -> Unit = {
            Text(heading, color = Color.White, maxLines = 2, fontWeight = FontWeight.Bold,
                style = if (tight) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium)
        }
        Column(Modifier.align(Alignment.CenterStart).padding(start = if (tv) 46.dp else 22.dp, bottom = if (tight) 64.dp else 98.dp)
            .width(width.coerceAtLeast(1.dp)), verticalArrangement = Arrangement.spacedBy(if (tight) 4.dp else 10.dp)) {
            if (item?.logoUrl.isNullOrBlank()) logoFallback()
            else SubcomposeAsyncImage(model = item?.logoUrl, contentDescription = heading,
                contentScale = ContentScale.Fit, alignment = Alignment.CenterStart,
                modifier = Modifier.fillMaxWidth(.8f).height(if (tight) 46.dp else 80.dp),
                loading = { logoFallback() }, error = { logoFallback() })
            if (details.isNotBlank()) Text(details, color = Color.White.copy(alpha = .8f), maxLines = 1,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
            if (!overview.isNullOrBlank() && showDescription) Text(overview, color = Color.White.copy(alpha = .9f),
                maxLines = if (tight) 2 else 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            if (millis > 0) {
                val left = time(ceil(millis / 60000.0).toLong())
                val end = android.text.format.DateFormat.getTimeFormat(context).format(Date(now + millis))
                Text("$left left  ·  Ends at $end", color = Color.White, fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
