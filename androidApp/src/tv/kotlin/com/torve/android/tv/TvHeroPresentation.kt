package com.torve.android.tv

import com.torve.domain.model.MediaItem
import kotlinx.coroutines.delay

/** Start on entry as well as after remote input. Null means the window or slides aren't ready yet. */
internal suspend fun runHomeHeroCarousel(advance: () -> Int?) {
    var waitMillis = 5_000L
    while (true) {
        delay(waitMillis)
        val plotLength = advance()
        waitMillis = if (plotLength == null) 5_000L else (plotLength / 19).coerceIn(10, 20) * 1_000L
    }
}

/** Only the same title can reuse a previously resolved logo after a sparse refresh. */
internal fun MediaItem.withRetainedHeroLogo(previous: MediaItem?): MediaItem {
    if (!logoUrl.isNullOrBlank() || previous == null || previous.logoUrl.isNullOrBlank()) return this
    if (type != previous.type || id != previous.id || id.isBlank()) return this
    if (tmdbId != null && previous.tmdbId != null && tmdbId != previous.tmdbId) return this
    if (imdbId != null && previous.imdbId != null && imdbId != previous.imdbId) return this
    return copy(logoUrl = previous.logoUrl)
}

// A playlist rank sometimes survives as the saved title. Keep all playback IDs unchanged.
private val rankLabel = Regex("""(?i)^top[\s:#.\-–—_]*0*\d{1,3}$""")
internal fun String.isTvRankLabel(): Boolean = rankLabel.matches(trim())
internal fun String.withResolvedTvTitle(canonical: String): String =
    if ((isBlank() || isTvRankLabel()) && canonical.isNotBlank() && !canonical.isTvRankLabel()) canonical else this

internal fun String?.withFullTvSynopsis(complete: String?): String? {
    val current = this?.trim().orEmpty()
    if (current.isBlank()) return complete
    val prefix = current.removeSuffix("...").removeSuffix("…").trimEnd()
    return if (prefix != current && complete != null && complete.length > current.length &&
        complete.startsWith(prefix, ignoreCase = true)) complete else this
}

/** Only presentation fields change; saved IDs and calendar episode labels remain authoritative. */
internal fun MediaItem.withTvHeroDetail(detail: MediaItem): MediaItem = copy(
    title = title.withResolvedTvTitle(detail.title),
    tmdbId = tmdbId ?: detail.tmdbId,
    imdbId = imdbId ?: detail.imdbId,
    posterUrl = posterUrl?.takeIf { it.isNotBlank() } ?: detail.posterUrl,
    backdropUrl = backdropUrl?.takeIf { it.isNotBlank() } ?: detail.backdropUrl,
    logoUrl = logoUrl?.takeIf { it.isNotBlank() } ?: detail.logoUrl,
    trailerKey = trailerKey?.takeIf { it.isNotBlank() } ?: detail.trailerKey,
    overview = overview.withFullTvSynopsis(detail.overview),
    rating = rating ?: detail.rating,
    ratings = ratings ?: detail.ratings,
    genres = genres.ifEmpty { detail.genres },
    runtime = runtime ?: detail.runtime,
    year = year ?: detail.year,
    cast = cast.ifEmpty { detail.cast },
    titlelessBackdropUrl = titlelessBackdropUrl ?: detail.titlelessBackdropUrl,
)
