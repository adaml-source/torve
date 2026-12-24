package com.torve.data.metadata

import com.torve.domain.model.CastMember
import com.torve.domain.model.Genre
import com.torve.domain.model.MediaCompany
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaRatings
import com.torve.domain.model.MediaType
import com.torve.domain.model.PersonSummary
import com.torve.domain.model.Season

object TmdbMappers {

    private fun imageUrl(path: String?, size: String): String? {
        val normalized = path?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (platformMetadataBackendBaseUrl() != null && !normalized.startsWith("https://")) return null
        return if (normalized.startsWith("http://") || normalized.startsWith("https://")) {
            normalized
        } else {
            val rootedPath = if (normalized.startsWith('/')) normalized else "/$normalized"
            "${TmdbApiClient.IMAGE_BASE}/$size$rootedPath"
        }
    }

    fun posterUrl(path: String?, size: String = "w500"): String? =
        imageUrl(path, size)

    fun backdropUrl(path: String?, size: String = "w1280"): String? =
        imageUrl(path, size)

    fun profileUrl(path: String?, size: String = "w185"): String? =
        imageUrl(path, size)

    fun logoUrl(path: String?, size: String = "w500"): String? =
        imageUrl(path, size)

    /** Title logos contain language-specific text, even when their language tag is missing. */
    fun bestLogoPath(images: TmdbImages?, preferredLanguage: String = "en"): String? {
        val language = preferredLanguage.substringBefore('-').substringBefore('_').lowercase()
        // Unlike a scene backdrop, an untagged logo is not proof of neutral artwork.
        // TMDB can return a foreign title graphic tagged null (for example Korean
        // Spider-Man lettering). Keep only the requested language and English;
        // callers render the localized text title when neither is available.
        return bestImagePath(images?.logos.orEmpty().filter {
            it.iso6391 == language || it.iso6391 == "en"
        }, language)
    }

    // A detail response can establish a matching original title. Standalone
    // image queries cannot, so bestLogoPath keeps rejecting untagged lettering.
    private fun detailLogoPath(
        images: TmdbImages?, preferredLanguage: String, title: String,
        originalTitle: String?, originalLanguage: String?,
    ): String? {
        bestLogoPath(images, preferredLanguage)?.let { return it }
        val logos = images?.logos.orEmpty()
        if (logos.isEmpty() || logos.any { !it.iso6391.isNullOrBlank() }) return null
        val language = preferredLanguage.substringBefore('-').substringBefore('_').lowercase()
        if (title.isBlank() || title.trim() != originalTitle?.trim() ||
            originalLanguage.isNullOrBlank() || (originalLanguage != language && originalLanguage != "en")
        ) return null
        return bestImagePath(logos.filter { it.voteCount > 0 && it.voteAverage > 0 }, language)
    }

    /** Localized backdrops often contain the title; only neutral scenes can sit behind a logo. */
    private fun titlelessBackdropPath(images: TmdbImages?): String? =
        bestImagePath(images?.backdrops.orEmpty().filter { it.iso6391.isNullOrBlank() }, "en")

    /** Prefer localized artwork over a higher-rated image in another language. */
    internal fun bestImagePath(images: List<TmdbImageItem>, preferredLanguage: String): String? {
        val logos = images.filter { it.filePath.isNotBlank() }
        if (logos.isEmpty()) return null
        val ranked = logos.sortedWith(
            compareByDescending<TmdbImageItem> { it.voteAverage * it.voteCount }
                .thenByDescending { it.voteCount }
                .thenByDescending { it.width },
        )
        val language = preferredLanguage.substringBefore('-').substringBefore('_').lowercase()
        val best = ranked.firstOrNull { it.iso6391 == language }
            ?: ranked.firstOrNull { it.iso6391.isNullOrBlank() }
            ?: ranked.firstOrNull { it.iso6391 == "en" }
            ?: ranked.firstOrNull()
        return best?.filePath
    }

    fun movieToMediaItem(m: TmdbMovie, preferredLanguage: String = "en"): MediaItem {
        val trailer = pickBestTrailer(m.videos?.results, preferredLanguage)
        val director = m.credits?.crew?.firstOrNull { it.job == "Director" }
        val selectedPoster = posterUrl(bestImagePath(m.images?.posters.orEmpty(), preferredLanguage) ?: m.posterPath)
        val selectedBackdrop = backdropUrl(titlelessBackdropPath(m.images) ?: bestImagePath(m.images?.backdrops.orEmpty(), preferredLanguage) ?: m.backdropPath)
        return MediaItem(
            id = m.id.toString(),
            tmdbId = m.id,
            imdbId = m.imdbId,
            type = MediaType.MOVIE,
            title = m.title,
            collectionId = m.collection?.id,
            collectionName = m.collection?.name,
            adult = m.adult,
            ageCertifications = m.releaseDates?.results.orEmpty().flatMap { c -> c.releases.filter { it.certification.isNotBlank() }.map { com.torve.domain.model.AgeCertification(c.country, it.certification) } },
            year = m.releaseDate?.take(4)?.toIntOrNull(),
            overview = m.overview,
            posterUrl = selectedPoster,
            posterPreviewBase64 = m.posterPreviewBase64?.takeIf { selectedPoster == m.posterPreviewPath && it.length <= 48_000 },
            presentationPending = m.presentationPending,
            backdropUrl = selectedBackdrop,
            artworkPreviews = m.artworkPreviews.filter { (path, value) -> path in listOfNotNull(selectedPoster, selectedBackdrop) && value.length <= 48_000 },
            titlelessBackdropUrl = backdropUrl(titlelessBackdropPath(m.images)),
            logoUrl = logoUrl(detailLogoPath(m.images, preferredLanguage, m.title, m.originalTitle, m.originalLanguage)),
            logoCandidates = m.logoCandidates.take(2),
            rating = m.voteAverage,
            voteCount = m.voteCount,
            runtime = m.runtime,
            genres = m.genres?.map { Genre(it.id, it.name) } ?: emptyList(),
            genreIds = m.genreIds,
            cast = (m.credits?.cast ?: emptyList()).take(20).map { c ->
                CastMember(
                    id = c.id,
                    name = c.name,
                    character = c.character,
                    profileUrl = profileUrl(c.profilePath),
                )
            },
            director = director?.name,
            directorId = director?.id,
            directorProfileUrl = profileUrl(director?.profilePath),
            studios = m.productionCompanies.toMediaCompanies(),
            releaseDate = m.releaseDate,
            status = m.status,
            trailerKey = trailer?.key,
            tagline = m.tagline,
            popularity = m.popularity,
            ratings = m.nativeRatings ?: m.voteAverage?.let { MediaRatings(tmdbScore = it.toFloat()) },
        )
    }

    fun tvToMediaItem(t: TmdbTv, preferredLanguage: String = "en"): MediaItem {
        val trailer = pickBestTrailer(t.videos?.results, preferredLanguage)
        val director = t.credits?.crew?.firstOrNull { it.job == "Director" }
        val selectedPoster = posterUrl(bestImagePath(t.images?.posters.orEmpty(), preferredLanguage) ?: t.posterPath)
        val selectedBackdrop = backdropUrl(titlelessBackdropPath(t.images) ?: bestImagePath(t.images?.backdrops.orEmpty(), preferredLanguage) ?: t.backdropPath)
        return MediaItem(
            id = t.id.toString(),
            tmdbId = t.id,
            imdbId = t.externalIds?.imdbId,
            type = MediaType.SERIES,
            title = t.name,
            adult = t.adult,
            ageCertifications = t.contentRatings?.results.orEmpty().filter { it.rating.isNotBlank() }.map { com.torve.domain.model.AgeCertification(it.country, it.rating) },
            year = t.firstAirDate?.take(4)?.toIntOrNull(),
            overview = t.overview,
            posterUrl = selectedPoster,
            posterPreviewBase64 = t.posterPreviewBase64?.takeIf { selectedPoster == t.posterPreviewPath && it.length <= 48_000 },
            presentationPending = t.presentationPending,
            backdropUrl = selectedBackdrop,
            artworkPreviews = t.artworkPreviews.filter { (path, value) -> path in listOfNotNull(selectedPoster, selectedBackdrop) && value.length <= 48_000 },
            titlelessBackdropUrl = backdropUrl(titlelessBackdropPath(t.images)),
            logoUrl = logoUrl(detailLogoPath(t.images, preferredLanguage, t.name, t.originalName, t.originalLanguage)),
            logoCandidates = t.logoCandidates.take(2),
            rating = t.voteAverage,
            voteCount = t.voteCount,
            genres = t.genres?.map { Genre(it.id, it.name) } ?: emptyList(),
            genreIds = t.genreIds,
            cast = (t.credits?.cast ?: emptyList()).take(20).map { c ->
                CastMember(
                    id = c.id,
                    name = c.name,
                    character = c.character,
                    profileUrl = profileUrl(c.profilePath),
                )
            },
            director = director?.name,
            directorId = director?.id,
            directorProfileUrl = profileUrl(director?.profilePath),
            studios = t.networks.toMediaCompanies(),
            releaseDate = t.firstAirDate,
            status = t.status,
            trailerKey = trailer?.key,
            tagline = t.tagline,
            popularity = t.popularity,
            seasons = t.seasons?.map { s ->
                Season(
                    seasonNumber = s.seasonNumber,
                    episodeCount = s.episodeCount,
                    name = s.name,
                    posterUrl = posterUrl(s.posterPath),
                    overview = s.overview,
                    airDate = s.airDate,
                )
            } ?: emptyList(),
            ratings = t.nativeRatings ?: t.voteAverage?.let { MediaRatings(tmdbScore = it.toFloat()) },
        )
    }

    private fun List<TmdbCompany>.toMediaCompanies(): List<MediaCompany> =
        filter { it.id > 0 && it.name.isNotBlank() }
            .distinctBy { it.id }
            .map { MediaCompany(it.id, it.name, logoUrl(it.logoPath, size = "w154")) }

    fun personCreditToMediaItem(c: TmdbPersonCastCredit): MediaItem {
        val date = c.releaseDate ?: c.firstAirDate
        return MediaItem(
            id = c.id.toString(),
            tmdbId = c.id,
            type = if (c.mediaType == "tv") MediaType.SERIES else MediaType.MOVIE,
            title = c.title ?: c.name ?: "",
            creditCharacter = c.character,
            year = date?.take(4)?.toIntOrNull(),
            posterUrl = posterUrl(c.posterPath),
            backdropUrl = backdropUrl(c.backdropPath),
            rating = c.voteAverage,
            releaseDate = date,
            popularity = c.popularity,
            genreIds = c.genreIds,
            voteCount = c.voteCount,
            ratings = c.nativeRatings ?: c.voteAverage?.let { MediaRatings(tmdbScore = it.toFloat()) },
        )
    }

    fun personSummaryToDomain(p: TmdbPersonSummary): PersonSummary = PersonSummary(
        id = p.id,
        name = p.name,
        profileUrl = profileUrl(p.profilePath),
        knownForDepartment = p.knownForDepartment,
    )

    fun personCrewCreditToMediaItem(c: TmdbPersonCrewCredit): MediaItem {
        val date = c.releaseDate ?: c.firstAirDate
        return MediaItem(
            id = c.id.toString(),
            tmdbId = c.id,
            type = if (c.mediaType == "tv") MediaType.SERIES else MediaType.MOVIE,
            title = c.title ?: c.name ?: "",
            creditJob = c.job,
            creditIsCrew = true,
            year = date?.take(4)?.toIntOrNull(),
            posterUrl = posterUrl(c.posterPath),
            backdropUrl = backdropUrl(c.backdropPath),
            rating = c.voteAverage,
            releaseDate = date,
            popularity = c.popularity,
            genreIds = c.genreIds,
            voteCount = c.voteCount,
            ratings = c.nativeRatings ?: c.voteAverage?.let { MediaRatings(tmdbScore = it.toFloat()) },
        )
    }

    fun multiToMediaItem(r: TmdbMultiResult): MediaItem {
        val date = r.releaseDate ?: r.firstAirDate
        return MediaItem(
            id = r.id.toString(),
            tmdbId = r.id,
            imdbId = r.imdbId,
            type = if (r.mediaType == "tv") MediaType.SERIES else MediaType.MOVIE,
            title = r.title ?: r.name ?: "",
            adult = r.adult,
            year = date?.take(4)?.toIntOrNull(),
            overview = r.overview,
            posterUrl = posterUrl(r.posterPath),
            backdropUrl = backdropUrl(r.backdropPath),
            rating = r.voteAverage,
            voteCount = r.voteCount,
            genreIds = r.genreIds,
            releaseDate = date,
            popularity = r.popularity,
            ratings = r.nativeRatings ?: r.voteAverage?.let { MediaRatings(tmdbScore = it.toFloat()) },
        )
    }

    /** Match the requested language before considering English. Prefer official uploads within each language. */
    fun pickBestTrailer(videos: List<TmdbVideo>?, preferredLanguage: String? = null): TmdbVideo? {
        val trailers = videos.orEmpty().filter { it.site == "YouTube" && it.type == "Trailer" && it.key.isNotBlank() }
        val language = preferredLanguage?.substringBefore('-')?.substringBefore('_')?.lowercase()
        if (!language.isNullOrBlank()) {
            for (locale in listOf(language, "en").distinct()) {
                val matches = trailers.filter { it.language.equals(locale, ignoreCase = true) }
                if (matches.isNotEmpty()) return matches.firstOrNull { it.official } ?: matches.first()
            }
            return trailers.firstOrNull { it.language.isNullOrBlank() }
        }
        // Single-language responses (the personal trailer endpoint) may omit the locale.
        return trailers.firstOrNull { it.official } ?: trailers.firstOrNull()
    }
}
