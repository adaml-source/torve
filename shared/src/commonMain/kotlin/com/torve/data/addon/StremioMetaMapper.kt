package com.torve.data.addon

import com.torve.domain.model.Genre
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.model.Season
import com.torve.domain.model.Episode
import com.torve.domain.model.CastMember

private const val TMDB_ADDON = "tmdb-addon"
private val imdbTitle = Regex("tt[0-9]{5,12}")
private val imdbTitleLink = Regex("""https://(?:(?:www|m)\.)?imdb\.com/title/(tt[0-9]{5,12})/?(?:[?#][^\s]*)?""")

internal fun String.imdbTitleOrNull(): String? = takeIf { imdbTitle.matches(it) }
internal fun String.tmdbNumberOrNull(): Int? =
    takeIf { it.length in 1..10 && it.all { c -> c in '0'..'9' } }?.toIntOrNull()?.takeIf { it > 0 }

private fun List<StremioLink>.linkedImdbTitle(): String? {
    var match: String? = null
    for (link in this) {
        val candidate = imdbTitleLink.matchEntire(link.url)?.groupValues?.get(1) ?: continue
        if (match != null && match != candidate) return null
        match = candidate
    }
    return match
}

/**
 * Maps Stremio catalog meta objects to the app's MediaItem domain model.
 */
fun StremioMeta.toCatalogueMediaItem(manifestId: String): MediaItem {
    val item = toMediaItem(manifestId)
    // TMDB Addon 3.x parseMedia puts TMDB vote_average in imdbRating.
    // Its /meta response also falls back to vote_average if the IMDb lookup
    // fails. Only the extension's explicit torve_ratings separates those scores.
    return if (manifestId == TMDB_ADDON && nativeRatings == null) item.copy(
        ratings = item.rating?.takeIf { it > 0 && it <= 10 }?.let {
            com.torve.domain.model.MediaRatings(tmdbScore = it.toFloat())
        }) else item
}

internal fun StremioMeta.toExtensionDetail(manifestId: String): MediaItem =
    if (manifestId == TMDB_ADDON) copy(imdbRating = null).toMediaItem(manifestId)
    else toMediaItem(manifestId)

fun StremioMeta.toMediaItem(): MediaItem = toMediaItem(manifestId = null)

private fun StremioMeta.toMediaItem(manifestId: String?): MediaItem {
    val notice = catalogueNoticeOrNull()
    val mediaType = when (type.lowercase()) {
        "movie" -> MediaType.MOVIE
        "series", "tv" -> MediaType.SERIES
        else -> MediaType.MOVIE
    }

    val parsedYear = releaseInfo?.take(4)?.toIntOrNull()
        ?: year?.take(4)?.toIntOrNull()

    val parsedRating = if (manifestId == TMDB_ADDON && nativeRatings != null) nativeRatings.tmdbScore?.toDouble()
        else imdbRating?.toDoubleOrNull()?.takeIf { it > 0 && it <= 10 }

    // Keep id untouched for playback. Only the known TMDB addon has a
    // numeric ID namespace. Other providers must declare typed identities.
    val sourceTmdb = when {
        id.startsWith("tmdb:") -> id.removePrefix("tmdb:").tmdbNumberOrNull()
        manifestId == TMDB_ADDON -> id.tmdbNumberOrNull()
        else -> null
    }
    val sourceImdb = id.removePrefix("imdb:").imdbTitleOrNull()
    val declaredTmdb = tmdbId?.takeIf { it > 0 }
    val declaredImdb = imdbId?.imdbTitleOrNull()
    val conflict = (sourceTmdb != null && declaredTmdb != null && sourceTmdb != declaredTmdb) ||
        (sourceImdb != null && declaredImdb != null && sourceImdb != declaredImdb)

    val credits = (appExtras?.cast.orEmpty() + cast.map { StremioAppCast(name = it) })
        .map { it.copy(name = it.name.trim()) }.filter { it.name.isNotEmpty() }.distinctBy { it.name.lowercase() }

    val genreObjects = genres.map { name ->
        val known = (com.torve.data.metadata.TmdbGenres.MOVIE_GENRES + com.torve.data.metadata.TmdbGenres.TV_GENRES)
            .entries.firstOrNull { it.value.equals(name.trim(), ignoreCase = true) }?.key
        Genre(id = known ?: name.hashCode(), name = name)
    }

    return MediaItem(
        id = id,
        tmdbId = sourceTmdb ?: if (conflict) null else declaredTmdb,
        imdbId = sourceImdb ?: if (conflict) null else declaredImdb ?: links.linkedImdbTitle(),
        type = mediaType,
        title = name,
        catalogueNotice = notice,
        isContentPlaceholder = notice != null,
        year = parsedYear,
        overview = description,
        posterUrl = poster,
        backdropUrl = background ?: poster,
        rating = parsedRating,
        ratings = nativeRatings ?: parsedRating?.let { com.torve.domain.model.MediaRatings(imdbScore = it.toFloat()) },
        presentationPending = presentationPending,
        genres = genreObjects,
        genreIds = genreObjects.map { it.id },
        releaseDate = releaseInfo,
        director = director.firstOrNull(),
        // A positional ID aliases different actors across titles and artwork caches.
        // These stable, negative identities remain separate from provider person IDs.
        cast = credits.map { credit ->
            CastMember(id = extensionPersonId(credit.name), name = credit.name, character = credit.character, profileUrl = credit.photo)
        },
        logoUrl = logo,
        trailerKey = (trailerStreams + trailers).firstNotNullOfOrNull { trailer ->
            val value = trailer.ytId ?: trailer.source
            val key = when {
                value.startsWith("https://youtu.be/") -> value.substringAfter("youtu.be/").substringBefore('?')
                value.startsWith("https://www.youtube.com/watch?") || value.startsWith("https://youtube.com/watch?") ->
                    value.substringAfter("v=", "").substringBefore('&')
                else -> value
            }
            key.takeIf { it.matches(Regex("[A-Za-z0-9_-]{6,64}")) }
        },
        runtime = runtime?.substringBefore(' ')?.toIntOrNull(),
        seasons = videos.filter { (it.season ?: 0) > 0 && (it.episode ?: 0) > 0 }
            .groupBy { it.season!! }.toList().sortedBy { it.first }.map { (number, entries) ->
                Season(seasonNumber = number, episodeCount = entries.maxOf { it.episode!! },
                    episodes = entries.distinctBy { it.episode }.sortedBy { it.episode }.map {
                        Episode(episodeNumber = it.episode!!, name = it.title, overview = it.overview.orEmpty(),
                            stillUrl = it.thumbnail, airDate = it.released)
                    })
            },
    )
}

internal fun extensionPersonId(name: String): Int =
    -(("extension-person:" + name.trim().lowercase()).hashCode() and Int.MAX_VALUE).coerceAtLeast(1)

/** Providers sometimes return a configuration error using the movie metadata shape. */
fun StremioMeta.catalogueNoticeOrNull(): String? {
    if (id.matches(Regex("tt[0-9]+")) || id.toIntOrNull() != null) return null
    val label = name.trim().lowercase()
    val errorLabel = label in setOf("ai error", "error", "configuration error", "api error", "invalid api key", "rate limit exceeded")
    if (!errorLabel || description.isNullOrBlank()) return null
    return description.trim().takeIf { text ->
        label == "ai error" || Regex("(?i)\\b(model|api|quota|invalid|configuration|key|failed|unavailable)\\b").containsMatchIn(text)
    }
}
