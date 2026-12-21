package com.torve.presentation.home

import com.torve.domain.model.HomeSection
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.model.WatchlistItem

// These sections have an uncapped, policy-filtered source in loadAllPersonalSectionItems.
internal val fullPersonalSections = listOf(
    HomeSection.RECENTLY_WATCHED, HomeSection.UPCOMING_SCHEDULE, HomeSection.RECOMMENDED,
).associateBy { "personal:${it.name}" }

internal fun personalSeeAllRoute(section: HomeSection?): String? =
    WatchlistSection.forSection(section)?.route ?: fullPersonalSections.entries.firstOrNull { it.value == section }?.key

/** Keep both provider identities when constructing the lightweight saved row. */
internal fun WatchlistItem.toHomeWatchlistItem() = MediaItem(
    id = mediaId, tmdbId = tmdbId.takeIf { it > 0 }, imdbId = imdbId,
    title = title, posterUrl = posterUrl, backdropUrl = backdropUrl,
    rating = rating, year = year, type = mediaType,
)

/** A saved collection has its own source even when the metadata catalogue is disabled. */
internal enum class WatchlistSection(val section: HomeSection, val route: String, val type: MediaType?) {
    ALL(HomeSection.WATCHLIST, "watchlist", null),
    MOVIES(HomeSection.WATCHLIST_MOVIES, "watchlist_movies", MediaType.MOVIE),
    SHOWS(HomeSection.WATCHLIST_TV, "watchlist_tv", MediaType.SERIES);

    fun cards(items: List<WatchlistItem>): Sequence<MediaItem> =
        items.asSequence().filter { type == null || it.mediaType == type }.map { it.toHomeWatchlistItem() }

    companion object {
        fun forSection(section: HomeSection?) = entries.firstOrNull { it.section == section }
        fun forRoute(route: String) = entries.firstOrNull {
            route == it.route || route == "shelf:section:${it.section.name}"
        }
    }
}
