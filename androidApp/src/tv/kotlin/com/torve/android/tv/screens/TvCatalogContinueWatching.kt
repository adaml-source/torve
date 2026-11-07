package com.torve.android.tv.screens

import com.torve.android.tv.components.TvCardStyle
import com.torve.android.tv.components.TvContentRail
import com.torve.domain.model.MediaType
import com.torve.domain.model.withEnrichedRatingsFrom
import com.torve.presentation.home.HomeUiState
import com.torve.presentation.watching.WatchingHubState
import com.torve.presentation.watching.continueWatchingEntries

/** Discovery tabs use the same current-profile visibility and episode selection as Home. */
internal fun buildTvCatalogContinueWatchingRail(
    home: HomeUiState,
    watching: WatchingHubState,
    currentOwner: String,
    mediaType: String,
    title: String,
    showRemainingEpisodes: Boolean = true,
): TvContentRail? {
    if (watching.personalDataUserId != currentOwner) return null
    val type = if (mediaType == "movie") MediaType.MOVIE else MediaType.SERIES
    val entries = continueWatchingEntries(home.continueWatching, watching.upNext,
        watching.hiddenContinueWatchingKeys).filter { it.item.type == type }.take(20)
    if (entries.isEmpty()) return null
    return TvContentRail(
        key = "continue_watching_$mediaType", title = title,
        items = entries.map { entry -> entry.item.copy(overview = entry.season?.let { season ->
            "S$season E${entry.episode} · ${entry.item.overview.orEmpty()}"
        } ?: entry.item.overview) }.withEnrichedRatingsFrom(home.continueWatchingRatings),
        cardStyle = TvCardStyle.POSTER,
        progressByMediaId = entries.associate { it.item.id to (it.progressPercent ?: 0f) },
        remainingEpisodesByMediaId = if (showRemainingEpisodes) entries.filter { it.remainingAired > 0 }
            .associate { it.item.id to it.remainingAired } else emptyMap(),
    )
}
