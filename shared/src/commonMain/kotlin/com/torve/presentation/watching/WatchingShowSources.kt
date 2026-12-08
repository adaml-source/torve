package com.torve.presentation.watching

import com.torve.domain.model.*
import com.torve.data.addon.StremioMeta
import com.torve.presentation.apple.AppleCatalogueDetail
import kotlinx.coroutines.CancellationException

internal fun watchingShowKey(show: MediaItem): String = show.tmdbId?.takeIf { it > 0 }?.let { "tmdb:$it" }
    ?: show.imdbId?.let { "imdb:$it" } ?: show.id

internal fun watchingShowAliases(show: MediaItem): Set<String> = buildSet {
    add(show.id)
    show.tmdbId?.takeIf { it > 0 }?.let { add("tmdb:$it") }
    show.imdbId?.let { add("imdb:$it") }
}

internal data class WatchingShowSeed(val show: MediaItem, val mediaIds: Set<String>, val activityAt: Long)

/** Keep provider IDs and bridge their saved TMDB aliases before grouping episode history. */
internal fun watchingShowSeeds(progress: List<WatchProgress>, history: List<WatchHistoryEntry>,
    watchlist: List<WatchlistItem>): List<WatchingShowSeed> {
    val saved = watchlist.filter { it.mediaType == MediaType.SERIES }
    val aliases = saved.mapNotNull { row -> (row.imdbId ?: row.mediaId.extractImdbIdOrNull())
        ?.let { it to row.tmdbId.takeIf { id -> id > 0 } } }.toMap()
    class Accumulator(var show: MediaItem, val mediaIds: MutableSet<String>, var activityAt: Long)
    val shows = linkedMapOf<String, Accumulator>()
    fun add(id: String, title: String, poster: String?, backdrop: String?, at: Long, tmdb: Int? = null, imdb: String? = null) {
        val external = imdb ?: id.extractImdbIdOrNull()
        val numeric = tmdb?.takeIf { it > 0 } ?: external?.let { aliases[it] } ?: id.extractTmdbIdOrNull()
        val key = numeric?.takeIf { it > 0 }?.let { "tmdb:$it" } ?: external?.let { "imdb:$it" } ?: id
        val prior = shows[key]
        val firstImdb = prior?.show?.imdbId ?: external
        val firstPoster = prior?.show?.posterUrl ?: poster?.takeIf(String::isNotBlank)
        val firstBackdrop = prior?.show?.backdropUrl ?: backdrop?.takeIf(String::isNotBlank)
        // Imported history can contain thousands of episodes per show. Retain one
        // accumulator instead of constructing and grouping a MediaItem for every episode.
        if (prior == null || at > prior.activityAt) {
            val show = MediaItem(id = external ?: id, type = MediaType.SERIES, title = title,
                tmdbId = numeric, imdbId = firstImdb, posterUrl = firstPoster, backdropUrl = firstBackdrop)
            if (prior == null) shows[key] = Accumulator(show, mutableSetOf(id), at)
            else { prior.show = show; prior.activityAt = at; prior.mediaIds += id }
        } else {
            prior.mediaIds += id
            if (prior.show.imdbId != firstImdb || prior.show.posterUrl != firstPoster || prior.show.backdropUrl != firstBackdrop)
                prior.show = prior.show.copy(imdbId = firstImdb, posterUrl = firstPoster, backdropUrl = firstBackdrop)
        }
    }
    progress.forEach {
        if (it.mediaType == MediaType.SERIES && !it.isContentPlaceholder && it.mediaId.isCatalogPlaybackIdentity())
            add(it.mediaId, it.showTitle ?: it.title, it.posterUrl, it.backdropUrl, it.updatedAt)
    }
    history.forEach {
        if ((it.mediaType.equals("series", true) || it.mediaType.equals("tv", true)) && !it.isContentPlaceholder && it.mediaId.isCatalogPlaybackIdentity())
            add(it.mediaId, it.showTitle ?: it.title, it.posterUrl, it.backdropUrl, it.watchedAt)
    }
    saved.forEach {
        if (it.mediaId.isCatalogPlaybackIdentity())
            add(it.mediaId, it.title, it.posterUrl, it.backdropUrl, it.addedAt, it.tmdbId, it.imdbId)
    }
    return shows.values.map { WatchingShowSeed(it.show, it.mediaIds.toSet(), it.activityAt) }.sortedByDescending { it.activityAt }
}

internal data class WatchingSchedule(val episodes: List<WatchingEpisode>, val failedSeasons: Set<Int>)

/** One unavailable season must not discard a show's other schedules or resume point. */
internal suspend fun watchingSchedule(show: MediaItem, seasonDetail: suspend (Int, Int) -> Season): WatchingSchedule {
    val failures = mutableSetOf<Int>()
    val episodes = show.seasons.filter { it.seasonNumber > 0 }.flatMap { season ->
        val full = if (season.episodes.isNotEmpty()) season else try {
            val id = show.tmdbId ?: error("Schedule unavailable")
            seasonDetail(id, season.seasonNumber)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { failures += season.seasonNumber; null }
        full?.episodes.orEmpty().map { episode -> WatchingEpisode(show, season.seasonNumber, episode,
            episode.airDate?.let { runCatching { kotlinx.datetime.LocalDate.parse(it.take(10)) }.getOrNull() }) }
    }
    return WatchingSchedule(episodes, failures)
}

internal fun savedWatchingResume(show: MediaItem, progress: WatchProgress?, watched: Set<Pair<Int, Int>> = emptySet()): WatchingEpisode? {
    if (progress == null || progress.isWatched() || progress.positionMs <= 0) return null
    val season = progress.seasonNumber?.takeIf { it > 0 } ?: return null
    val episode = progress.episodeNumber?.takeIf { it > 0 } ?: return null
    if (season to episode in watched) return null
    return WatchingEpisode(show, season, Episode(episode), date = null, resume = true,
        positionMs = progress.positionMs, progressPercent = progress.progressPercent)
}

/** Resolve through selected metadata extensions; TMDB remains an explicit optional provider. */
internal suspend fun resolveWatchingMetadata(seed: MediaItem, addons: List<InstalledAddon>,
    fetchMeta: suspend (InstalledAddon, String, String) -> StremioMeta?,
    tmdbAllowed: Boolean, fetchTmdb: suspend (MediaItem) -> MediaItem?): MediaItem =
    AppleCatalogueDetail.resolve(seed.copy(id = seed.imdbId ?: seed.id), addons, fetchMeta,
        enrich = { if (tmdbAllowed && !com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly) fetchTmdb(it) else null },
        extensionAuthoritative = com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly)
