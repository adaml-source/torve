package com.torve.data.integrations

import com.torve.domain.model.MediaItem
import com.torve.domain.player.MediaIdentityFactory
import kotlinx.serialization.Serializable

/** One content contract and one presentation for Plex, Jellyfin and Emby. */
@Serializable
data class ServerLibrarySection(val key: String, val title: String, val type: String)

data class ServerLibraryEntry(
    val id: String, val title: String, val type: String, val year: Int?,
    val poster: ServerLibraryArtwork? = null, val backdrop: ServerLibraryArtwork? = null,
    val quality: String? = null, val index: Int? = null, val watched: Boolean = false,
    val childCount: Int? = null, val summary: String = "", val premiereDate: String? = null,
    val parentId: String? = null, val parentTitle: String? = null,
    val showId: String? = null, val showTitle: String? = null, val seasonNumber: Int? = null,
    val presentation: ServerLibraryPresentation? = null,
    val fileSizeBytes: Long? = null,
) {
    val isSeriesChild: Boolean get() = type == "season" || type == "episode"
    fun withParent(parent: ServerLibraryEntry): ServerLibraryEntry = when {
        type == "season" && parent.type == "show" -> copy(parentId = parent.id, parentTitle = parent.title,
            showId = parent.id, showTitle = parent.title, seasonNumber = index)
        type == "episode" && parent.type == "season" -> copy(parentId = parent.id, parentTitle = parent.title,
            showId = parent.showId ?: parent.parentId, showTitle = parent.showTitle ?: parent.parentTitle, seasonNumber = parent.index)
        else -> this
    }
    fun withNavigationFrom(seed: ServerLibraryEntry): ServerLibraryEntry = if (id != seed.id || type != seed.type) this else
        copy(parentId = parentId ?: seed.parentId, parentTitle = parentTitle ?: seed.parentTitle,
            showId = showId ?: seed.showId, showTitle = showTitle ?: seed.showTitle, seasonNumber = seasonNumber ?: seed.seasonNumber)
    fun showEntry(): ServerLibraryEntry? {
        if (type == "show") return this
        if (!isSeriesChild) return null
        val root = showId ?: parentId?.takeIf { type == "season" } ?: return null
        return ServerLibraryEntry(root, showTitle?.takeIf { it.isNotBlank() } ?: parentTitle?.takeIf { type == "season" && it.isNotBlank() } ?: "Show", "show", null, backdrop = backdrop)
    }
    fun seasonEntry(): ServerLibraryEntry? {
        if (type == "season") return this
        if (type != "episode") return null
        return parentId?.let { ServerLibraryEntry(it, parentTitle?.takeIf { it.isNotBlank() } ?: seasonNumber?.let { number -> "Season $number" } ?: "Season", "season", null,
            backdrop = backdrop, index = seasonNumber, parentId = showId, parentTitle = showTitle,
            showId = showId, showTitle = showTitle, seasonNumber = seasonNumber) }
    }
}

/** Already returned with a browse row; native detail pages render this before making another request. */
data class ServerLibraryPresentation(val mediaItem: MediaItem, val contentRating: String = "",
    val rating: Double? = null, val audienceRating: Double? = null, val logo: ServerLibraryArtwork? = null,
    val audioLanguages: List<String> = emptyList(), val filteredImdbScore: Float? = null)

/** A credential-free URL. Fetch with these headers, without redirects or a shared disk cache. */
class ServerLibraryArtwork internal constructor(val url: String, private val headers: Map<String, String>, val originalUrl: String? = null) {
    fun requestHeaders(): Map<String, String> = headers.toMap()
}

data class ServerLibraryPerson(val name: String, val role: String, val photo: ServerLibraryArtwork? = null, val id: String? = null)
data class ServerLibraryTrack(val id: String, val title: String, val language: String?, val playbackIndex: Int?, val selected: Boolean)
data class ServerLibraryVersion(val id: String, val title: String, val audio: List<ServerLibraryTrack>,
    val subtitles: List<ServerLibraryTrack>)
data class ServerLibraryTrailer(val id: String, val title: String, val image: ServerLibraryArtwork?, val videoKey: String? = null)
data class ServerLibraryShelf(val title: String, val entries: List<ServerLibraryEntry>)

data class ServerLibraryDetail(
    val entry: ServerLibraryEntry, val summary: String, val tagline: String,
    val durationMs: Long?, val contentRating: String, val rating: Double?, val audienceRating: Double?,
    val genres: List<String>, val directors: List<String>, val cast: List<ServerLibraryPerson>,
    val video: String?, val audioTracks: List<String>, val subtitleTracks: List<String>,
    val audioOptions: List<ServerLibraryTrack> = emptyList(), val subtitleOptions: List<ServerLibraryTrack> = emptyList(),
    val logo: ServerLibraryArtwork? = null, val mediaItem: MediaItem? = null,
    val userRating: Double? = null, val watched: Boolean = false,
    val trailers: List<ServerLibraryTrailer> = emptyList(), val related: List<ServerLibraryShelf> = emptyList(),
    val supportsServerRating: Boolean = true,
    val versions: List<ServerLibraryVersion> = emptyList(),
)

data class ServerLibraryPage(val entries: List<ServerLibraryEntry>, val nextOffset: Int?, val totalCount: Int? = null,
    val imdbChecked: Int = 0, val imdbUnrated: Int = 0)
data class ServerLibraryConnection(val provider: String, val url: String, val name: String) {
    val key: String get() = "$provider:${MediaIdentityFactory.stableHash(url)}"
    val title: String get() = when (provider) { "plex" -> "Plex"; "jellyfin" -> "Jellyfin"; else -> "Emby" }
}
data class ServerLibraryTitle(val connection: ServerLibraryConnection, val detail: ServerLibraryDetail) {
    val key: String get() = "${connection.key}:${detail.entry.id}"
    fun preferredVersion(quality: com.torve.domain.model.WatchNowQuality): ServerLibraryVersion? =
        if (quality.preferred == 0) null else detail.versions.minByOrNull { quality.rank(it.title) }
    fun preferenceRank(quality: com.torve.domain.model.WatchNowQuality) =
        quality.rank(preferredVersion(quality)?.title ?: detail.video)
}

data class ServerLibraryQuery(val text: String = "", val sort: String = "title", val watched: String = "all",
    val type: String = "all", val personId: String? = null, val filters: ServerLibraryFilters = ServerLibraryFilters())

data class ServerLibraryGenre(val key: String, val title: String)
data class ServerLibraryFilterOptions(val years: List<Int> = emptyList(), val genres: List<ServerLibraryGenre> = emptyList())

/** IMDb is an external score; a server's critic/community rating must never substitute for it. */
data class ServerLibraryFilters(val fromYear: Int? = null, val throughYear: Int? = null,
    val genre: String? = null, val minImdbScore: Double? = null) {
    val activeCount: Int get() = (if (fromYear != null || throughYear != null) 1 else 0) +
        (if (genre != null) 1 else 0) + (if (minImdbScore != null) 1 else 0)
    fun normalized(): ServerLibraryFilters {
        val first = fromYear?.takeIf { it in 1800..2200 }
        val last = throughYear?.takeIf { it in 1800..2200 }
        return copy(fromYear = if (first != null && last != null) minOf(first, last) else first,
            throughYear = if (first != null && last != null) maxOf(first, last) else last,
            genre = genre?.trim()?.takeIf { it.isNotEmpty() && it.length <= 160 && it.none(Char::isISOControl) },
            minImdbScore = minImdbScore?.takeIf { it.isFinite() && it in 0.5..10.0 })
    }
}

internal fun ServerLibraryPage.withImdbFilter(minimum: Double, ratedEntries: List<ServerLibraryEntry>): ServerLibraryPage {
    fun score(entry: ServerLibraryEntry) = entry.presentation?.mediaItem?.ratings?.imdbScore
        ?.takeIf { it.isFinite() && it in 0.1f..10f }
    val matches = ratedEntries.mapNotNull { entry ->
        val imdb = score(entry)?.takeIf { it.toDouble() + 0.000001 >= minimum } ?: return@mapNotNull null
        entry.copy(presentation = entry.presentation?.copy(filteredImdbScore = imdb))
    }
    return copy(entries = matches,
        totalCount = null, imdbChecked = ratedEntries.size, imdbUnrated = ratedEntries.count { score(it) == null })
}

class ServerLibraryPlayback internal constructor(val connection: ServerLibraryConnection,
    val url: String, val title: String, private val headers: Map<String, String>,
    val initialAudioIndex: Int? = null, val initialSubtitleIndex: Int? = null, val subtitlesEnabled: Boolean? = null,
    val nativeFallback: PlexPlaybackFallback? = null, internal val isPlexUhd: Boolean = false,
    val qualityPlan: PlexPlaybackQuality? = null) {
    fun requestHeadersForPlayer(): Map<String, String> = headers.toMap()
}

/** Credentials stay inside the adapter and never enter navigation, image URLs or resume records. */
internal class ServerLibraryApiConnection(val provider: String, val serverUrl: String, val apiBase: String,
    val userId: String, private val headers: Map<String, String>) {
    fun requestHeaders() = headers.toMap()
    fun matches(other: ServerLibraryApiConnection?) = other != null && provider == other.provider &&
        serverUrl == other.serverUrl && apiBase == other.apiBase && userId == other.userId && headers == other.headers
}
