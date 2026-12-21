package com.torve.presentation.apple

import com.torve.domain.model.*
import com.torve.presentation.watching.*

/** Swift uses the same projection and exact episode target as the Android rails. */
object AppleContinueWatching {
    fun entries(progress: List<WatchProgress>, upNext: List<WatchingEpisode>, hiddenKeys: Set<String>) =
        continueWatchingEntries(progress, upNext, hiddenKeys)

    fun scopedEntries(progress: List<WatchProgress>, watching: WatchingHubState,
        progressOwner: String?, currentOwner: String): List<ContinueWatchingEntry> {
        if (progressOwner != currentOwner || watching.personalDataUserId != currentOwner) return emptyList()
        return entries(progress, watching.upNext, watching.hiddenContinueWatchingKeys)
    }

    fun homeQueue(progress: List<WatchProgress>, watching: WatchingHubState,
        progressOwner: String?, currentOwner: String, includeUpcoming: Boolean): List<ContinueWatchingEntry> {
        if (progressOwner != currentOwner || watching.personalDataUserId != currentOwner) return emptyList()
        return homeViewingQueue(scopedEntries(progress, watching, progressOwner, currentOwner),
            if (includeUpcoming) watching.upNext else emptyList(), watching.hiddenContinueWatchingKeys)
    }

    fun episode(entry: ContinueWatchingEntry): WatchingEpisode? {
        if (entry.item.type != MediaType.SERIES) return null
        val season = entry.season ?: return null
        val episode = entry.episode ?: return null
        return WatchingEpisode(entry.item, season, Episode(episode), date = null,
            remainingAired = entry.remainingAired, resume = (entry.positionMs ?: 0) > 0,
            positionMs = entry.positionMs, progressPercent = entry.progressPercent,
            started = true, activityAt = entry.activityAt)
    }
}
