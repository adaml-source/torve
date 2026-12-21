package com.torve.presentation.apple

import com.torve.domain.model.*
import com.torve.presentation.home.HomeUiState
import com.torve.presentation.watching.*

object AppleTvContinueWatching {
    fun entries(home: HomeUiState, watching: WatchingHubState, owner: String, type: MediaType? = null): List<ContinueWatchingEntry> {
        if (watching.personalDataUserId != owner) return emptyList()
        return continueWatchingEntries(home.continueWatching, watching.upNext, watching.hiddenContinueWatchingKeys)
            .filter { type == null || it.item.type == type }
    }

    fun row(entry: ContinueWatchingEntry, ratings: List<AppleTvRating> = emptyList()): AppleTvRow {
        val item = entry.item
        val type = if (item.type == MediaType.SERIES) "tv" else "movie"
        val resuming = (entry.positionMs ?: 0) > 0
        val subtitle = listOfNotNull(entry.season?.let { "S$it E${entry.episode}" },
            if (resuming) entry.minutesLeft()?.let { "$it min left" } ?: "Resume" else "Next episode").joinToString(" · ")
        return AppleTvRow("$type:${item.id}", item.title, subtitle, item.posterUrl ?: item.backdropUrl, type,
            entry.season ?: 0, entry.episode ?: 0, entry.progressPercent ?: 0f, targetId = item.id,
            backdrop = item.backdropUrl, logo = item.logoUrl, overview = item.overview, ratings = ratings,
            year = item.year, remainingEpisodes = entry.remainingAired, status = "continue")
    }
}
