package com.torve.android.ui.detail

import com.torve.android.ui.community.parityLabel as localizedUiText

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.torve.android.ui.components.MultiRatingPills
import com.torve.domain.model.*
import com.torve.util.FormatUtil

internal val RatingDisplayPrefs.phoneDetailScoreEnabled: Boolean
    get() = showRatingsOnDetailPage && showTorveScoreOnDetailPage && RatingSource.TORVE in enabledProviders

// Enabling one surface must not restore a latent default on the other surface.
internal fun RatingDisplayPrefs.withPhoneDetailScore(enabled: Boolean) = copy(
    showTorveScoreOnDetailPage = enabled,
    showTorveScoreOnCards = showTorveScoreOnCards && RatingSource.TORVE in enabledProviders,
    enabledProviders = if (enabled && RatingSource.TORVE !in enabledProviders)
        enabledProviders + RatingSource.TORVE else enabledProviders,
)

internal fun RatingDisplayPrefs.withPhoneCardScore(enabled: Boolean) = copy(
    showTorveScoreOnCards = enabled,
    showTorveScoreOnDetailPage = showTorveScoreOnDetailPage && RatingSource.TORVE in enabledProviders,
    enabledProviders = if (enabled && RatingSource.TORVE !in enabledProviders)
        enabledProviders + RatingSource.TORVE else enabledProviders,
)

/** Metadata and source ratings travel together, wrapping naturally on narrow phones. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MobileDetailMetadata(item: MediaItem, ratings: MediaRatings?, prefs: RatingDisplayPrefs,
    plexAvailability: PhonePlexAvailability? = null, jellyfinAvailable: Boolean? = null, embyAvailable: Boolean? = null) {
    FlowRow(Modifier.fillMaxWidth().testTag("detail_top_metadata"),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val centered = Modifier.align(Alignment.CenterVertically)
        item.year?.let { Text(it.toString(), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = centered.testTag("detail_metadata_year")) }
        item.runtime?.takeIf { it > 0 }?.let { Text(FormatUtil.formatRuntime(it),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = centered.testTag("detail_metadata_runtime")) }
        if (prefs.showRatingsOnDetailPage && ratings != null) {
            val showSources = ratings.hasAnyEnabledDisplayValue(prefs)
            // Card preferences must never add a second score to Details.
            if (showSources) {
                MultiRatingPills(ratings, centered.testTag("detail_top_ratings"), prefs.copy(
                    showTorveScoreOnCards = false,
                    maxRatingsOnCard = prefs.enabledProviders.size.coerceAtLeast(1)))
            }
            val score = if (prefs.phoneDetailScoreEnabled) {
                calculateTorveScore(ratings, prefs.torveWeights.filterKeys { ratings.hasValueFor(it) })
            } else null
            if (score != null) {
                Text(localizedUiText("Torve ${"%.0f".format(score)}"), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary, modifier = centered.testTag("detail_torve_score"))
            }
            if (showSources || score != null) {
                DetailRatingsAttribution(ratings, prefs.copy(showTorveScoreOnDetailPage = score != null), centered)
            }
        }
        if (plexAvailability != null) PhonePlexBadge(plexAvailability, centered)
        if (jellyfinAvailable != null) PhoneJellyfinBadge(jellyfinAvailable, centered)
        if (embyAvailable != null) PhoneEmbyBadge(embyAvailable, centered)
    }
}
