package com.torve.android.ui.navigation

import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.model.WatchProgress
import com.torve.domain.model.extractImdbIdOrNull
import com.torve.domain.model.extractTmdbIdOrNull

/** Use the same extension detail resolver as Search, with the original content ID. */
internal fun WatchProgress.extensionMovieSeed(catalogueEnabled: Boolean): MediaItem? {
    if (catalogueEnabled || mediaType != MediaType.MOVIE || title.isBlank() ||
        seasonNumber != null || episodeNumber != null || isContentPlaceholder) return null
    if (mediaId.isBlank() || mediaId.contains("://") ||
        listOf("jf_", "plex_", "emby_", "webdav:", "local:", "lan:", "download:").any { mediaId.startsWith(it) }) return null
    return MediaItem(
        id = mediaId, type = mediaType, title = title, posterUrl = posterUrl, backdropUrl = backdropUrl,
        imdbId = mediaId.extractImdbIdOrNull(), tmdbId = mediaId.extractTmdbIdOrNull(),
    )
}
