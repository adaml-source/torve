package com.torve.data.metadata

import com.torve.data.trakt.SearchListsRepository
import com.torve.domain.discovery.filterRowItems
import com.torve.domain.model.CustomSection
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.model.PagedResult
import com.torve.domain.model.SavedCatalogueTitle
import com.torve.domain.model.stableKey
import com.torve.domain.repository.MetadataRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

internal val MediaItem.customRowMediaType: String
    get() = if (type == MediaType.SERIES) "tv" else "movie"

internal fun MediaItem.toSavedCatalogueTitle() = SavedCatalogueTitle(id, title, type, tmdbId, imdbId, metadataSourceKey)

internal suspend fun MetadataRepository.loadCustomRowCatalogue(section: CustomSection): List<MediaItem> =
    section.filters.catalogueTitles.lookupCatalogueTitles { saved ->
        if (section.mediaType != "both" && MediaType.fromString(section.mediaType) != saved.mediaType) return@lookupCatalogueTitles null
        searchMulti(saved.title).firstOrNull { item ->
            item.type == saved.mediaType && !item.isContentPlaceholder && (
                (saved.tmdbId != null && saved.tmdbId == item.tmdbId) ||
                (saved.imdbId != null && saved.imdbId == item.imdbId) ||
                (saved.id == item.id && saved.sourceKey == item.metadataSourceKey)
            )
        }
    }.let { items ->
        when (section.filters.sortBy) {
            "vote_average.desc" -> items.sortedByDescending { it.ratings?.tmdbScore ?: it.rating?.toFloat() ?: -1f }
            "primary_release_date.desc", "first_air_date.desc" -> items.sortedByDescending { it.year ?: 0 }
            "popularity.desc" -> items.sortedByDescending { it.popularity ?: -1.0 }
            else -> items
        }
    }

internal suspend fun <T> List<T>.lookupCatalogueTitles(lookup: suspend (T) -> MediaItem?): List<MediaItem> = coroutineScope {
    val concurrency = Semaphore(3)
    map { title ->
        async {
            concurrency.withPermit {
                try {
                    withTimeoutOrNull(12_000) { lookup(title) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }
        }
    }.awaitAll().filterNotNull().distinctBy { it.stableKey() }
}

suspend fun MetadataRepository.loadCustomSectionPage(
    section: CustomSection,
    page: Int,
    searchLists: SearchListsRepository? = null,
): PagedResult {
    require(page >= 1)
    val f = section.filters
    val (items, hasMore) = if (f.traktListId != null) {
        val result = searchLists?.items(f.traktListId, page, f.traktListOwned)
        result?.items.orEmpty() to (result?.hasMore == true)
    } else if (f.catalogueTitles.isNotEmpty()) {
        if (page > 1) return PagedResult(emptyList(), page, page, 0)
        f.filterRowItems(loadCustomRowCatalogue(section)) to false
    } else if (f.specificTmdbIds.isNotEmpty()) {
        if (page > 1) return PagedResult(emptyList(), page, page, 0)
        val items = f.specificTmdbIds.mapNotNull { spec ->
            try {
                getDetail(spec.mediaType, spec.tmdbId)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
        }
        f.filterRowItems(items) to false
    } else {
        val castIds = f.withCast.takeIf { it.isNotEmpty() }?.joinToString(",") { it.id.toString() }
        val crewIds = f.withCrew.takeIf { it.isNotEmpty() }?.joinToString(",") { it.id.toString() }
        val genres = f.genreIds.takeIf { it.isNotEmpty() }?.joinToString(",")
        val providers = f.withWatchProviders.takeIf { it.isNotEmpty() }?.joinToString(",")
        val keywords = f.withKeywords.takeIf { it.isNotEmpty() }
            ?.joinToString(if (f.requireAllKeywords) "," else "|")
        val types = if (section.mediaType == "both") listOf("movie", "tv") else listOf(section.mediaType)
        val results = types.mapNotNull { type ->
            try {
                discover(
                    type = type,
                    sortBy = f.sortBy,
                    withGenres = genres,
                    minRating = f.minRating,
                    year = f.yearFrom,
                    yearTo = f.yearTo,
                    runtimeGte = f.runtimeGte,
                    runtimeLte = f.runtimeLte,
                    originCountries = f.originCountries.takeIf { it.isNotEmpty() }?.joinToString("|"),
                    originalLanguage = f.originalLanguage,
                    certification = f.certification,
                    certificationGte = f.certificationGte,
                    certificationLte = f.certificationLte,
                    certificationCountry = f.certificationCountry,
                    withCast = castIds,
                    withCrew = crewIds,
                    withWatchProviders = providers,
                    watchRegion = f.watchRegion,
                    withKeywords = keywords,
                    page = page,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
        val items = results.flatMap { it.items }.distinctBy { it.stableKey() }
        val hasMore = results.any { it.page < it.totalPages }
        f.filterRowItems(items) to hasMore
    }
    return PagedResult(items, page, if (hasMore) page + 1 else page, items.size)
}
