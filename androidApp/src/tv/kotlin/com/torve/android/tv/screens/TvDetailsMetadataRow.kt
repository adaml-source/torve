package com.torve.android.tv.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.torve.android.ui.components.getRatingValue
import com.torve.android.ui.components.ratingSourceIconRes
import com.torve.domain.model.MediaItem
import com.torve.domain.model.RatingDisplayPrefs
import com.torve.domain.model.RatingSource
import com.torve.domain.model.deriveProvidersToRender
import com.torve.domain.model.withFallbackTmdbScore

/** Year, runtime and correctly labelled provider scores share the line above actions. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TvDetailsMetadataRow(item: MediaItem, prefs: RatingDisplayPrefs, modifier: Modifier = Modifier) {
    val ratings = item.ratings.withFallbackTmdbScore(item.rating)
    val selected = prefs.enabledProviders.filterNot { it == RatingSource.TORVE }
    val providers = deriveProvidersToRender(selected, prefs.providerOrder,
        maxRatingsOnCard = selected.size.coerceAtLeast(1),
        fallbackToTmdbWhenNoneSelected = prefs.enabledProviders.isEmpty())
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val metadata = listOfNotNull(item.year?.toString(), item.runtime?.takeIf { it > 0 }?.let {
            val h = it / 60
            val min = it % 60
            listOfNotNull(if (h > 0) "${h}h" else null, if (min > 0) "${min}m" else null).joinToString(" ")
        }).joinToString(" · ")
        if (metadata.isNotBlank()) Text(metadata, fontSize = 14.sp,
            color = Color.White, modifier = Modifier.align(Alignment.CenterVertically))
        if (prefs.showRatingsOnDetailPage && ratings != null) providers.forEach { source ->
            getRatingValue(source, ratings, prefs)?.let { value ->
                TvRatingChip(source.displayName, value, ratingSourceIconRes(source, ratings))
            }
        }
        if (item.genres.isNotEmpty()) Text(
            item.genres.take(3).joinToString(", ") { it.name },
            color = Color(0xffe0e1e6), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.CenterVertically)
        )
    }
}
