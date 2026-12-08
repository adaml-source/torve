package com.torve.data.metadata

import com.torve.data.network.HttpClientFactory
import com.torve.data.network.sanitizeNetworkDiagnosticText
import com.torve.platform.torveVerboseLog
import com.torve.domain.model.extractTmdbIdOrNull
import com.torve.domain.model.extractImdbIdOrNull
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import io.ktor.http.appendPathSegments
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.datetime.Clock
import kotlin.time.TimeSource

data class TmdbRequestDiagnostic(
    val requestId: String,
    val category: String,
    val host: String,
    val resolvedHost: String? = null,
    val endpoint: String,
    val params: String,
    val requestTimeoutMs: Long,
    val connectTimeoutMs: Long,
    val socketTimeoutMs: Long,
    val queuedAtMs: Long,
    val startedAtMs: Long? = null,
    val completedAtMs: Long? = null,
    val queueDelayMs: Long? = null,
    val activeRequestMs: Long? = null,
    val outcome: String,
    val executed: Boolean,
    val statusCode: Int? = null,
    val failureKind: String? = null,
    val exceptionType: String? = null,
    val exceptionMessage: String? = null,
) {
    fun toLogLine(): String {
        return buildString {
            append("TMDB_REQUEST ")
            append("request_id=").append(requestId)
            append("outcome=").append(outcome)
            append(" category=").append(category)
            append(" host=").append(host)
            resolvedHost?.let { append(" resolved_host=").append(it) }
            append(" endpoint=").append(endpoint)
            append(" params=").append(params)
            append(" request_timeout_ms=").append(requestTimeoutMs)
            append(" connect_timeout_ms=").append(connectTimeoutMs)
            append(" socket_timeout_ms=").append(socketTimeoutMs)
            append(" queued_at_ms=").append(queuedAtMs)
            startedAtMs?.let { append(" started_at_ms=").append(it) }
            completedAtMs?.let { append(" completed_at_ms=").append(it) }
            queueDelayMs?.let { append(" queue_delay_ms=").append(it) }
            activeRequestMs?.let { append(" active_request_ms=").append(it) }
            append(" executed=").append(executed)
            statusCode?.let { append(" status=").append(it) }
            failureKind?.let { append(" failureKind=").append(it) }
            exceptionType?.let { append(" exceptionType=").append(it) }
            exceptionMessage?.let { append(" exceptionMessage=").append(it) }
        }
    }
}

class MetadataHttpException(val statusCode: Int) : IllegalStateException("Metadata request failed (HTTP $statusCode)")

class TmdbApiClient(
    private val httpClient: HttpClient,
    private val apiKeyProvider: suspend () -> String = { tmdbApiKey() },
    private val resolvedHostProvider: (String) -> List<String>? = ::lookupHostAddresses,
    private val diagnostics: (TmdbRequestDiagnostic) -> Unit = { diagnostic ->
        torveVerboseLog { diagnostic.toLogLine() }
    },
    /** Returns a TMDB language tag (e.g. "de", "es", "fr") or null for the TMDB default (English). */
    private val languageProvider: () -> String? = { null },
    private val requestAllowed: suspend (String) -> Boolean = { true },
    private val baseUrl: String = platformMetadataBackendBaseUrl() ?: BASE_URL,
    private val allowPersonalCatalogueOnApple: Boolean = false,
) {

    val usesTorveBackend: Boolean get() = baseUrl != BASE_URL
    private val metadataHost: String get() = io.ktor.http.Url(baseUrl).host

    private suspend fun isCatalogueRequestAllowed(endpoint: String): Boolean =
        (!com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly ||
            (allowPersonalCatalogueOnApple && !usesTorveBackend)) && requestAllowed(endpoint)

    companion object {
        const val BASE_URL = "https://api.themoviedb.org/3"
        const val BASE_HOST = "api.themoviedb.org"
        const val IMAGE_BASE = "https://image.tmdb.org/t/p"
        internal const val MAX_CONCURRENT_REQUESTS = 3

        private val requestLimiter = Semaphore(MAX_CONCURRENT_REQUESTS)
        private val applePresentationLimiter = Semaphore(2)
        private val appleCachedBatchLimiter = Semaphore(2)
        private val appleSeasonLimiter = Semaphore(1)
        private val appleRatingsLimiter = Semaphore(1)
        private val appleDetailLimiter = Semaphore(2)
    }

    private var resolvedHostCache: String? = null

    /** Mutable language override. Set by SettingsViewModel when the user changes language. */
    var contentLanguage: String? = null

    fun resolvedContentLanguage(): String = (contentLanguage ?: languageProvider()).orEmpty().ifBlank { "en" }

    /** Native provider ratings are already merged and cached by the Apple backend. */
    suspend fun getBackendRatings(items: List<com.torve.domain.model.MediaItem>): List<BackendCatalogRating> {
        if (com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly || !usesTorveBackend || items.isEmpty()) return emptyList()
        val keys = items.mapNotNull { item ->
            val id = item.tmdbId ?: item.id.extractTmdbIdOrNull()
            val identity = id?.takeIf { it > 0 }?.toString()
                ?: item.imdbId?.extractImdbIdOrNull() ?: item.id.extractImdbIdOrNull()
            identity?.let { (if (item.type == com.torve.domain.model.MediaType.SERIES) "tv" else "movie") + ":$it" }
        }.distinct()
        return keys.chunked(12).flatMap { batch ->
            get<BackendCatalogRatings>("/ratings", "metadata.native_ratings", baseParams() + listOf("ids" to batch.joinToString(","))).items
        }
    }

    /** Base params included in every TMDB call: API key + language (if set). */
    private suspend fun baseParams(language: String? = null): List<Pair<String, Any>> = buildList {
        if (!usesTorveBackend) add("api_key" to apiKeyProvider())
        val lang = language ?: contentLanguage ?: languageProvider()
        torveVerboseLog { "TMDB_BASE_PARAMS contentLanguage=$contentLanguage languageProvider=${languageProvider()} resolved=$lang" }
        lang?.takeIf { it.isNotBlank() && (language != null || it != "en") }?.let {
            add("language" to it)
        }
    }

    private fun imageLanguageParam(language: String? = null): String {
        val lang = language ?: contentLanguage ?: languageProvider()
        return listOf(lang, "en", "null")
            .mapNotNull { it?.takeIf(String::isNotBlank) }
            .distinct()
            .joinToString(",")
    }

    private fun videoLanguageParam(language: String? = null): String {
        val lang = language ?: contentLanguage ?: languageProvider()
        return listOf(lang, "en")
            .mapNotNull { it?.takeIf(String::isNotBlank) }
            .distinct()
            .joinToString(",")
    }

    suspend fun getTrending(
        type: String = "all",
        page: Int = 1,
        requestCategory: String = "tmdb.trending.$type",
    ): TmdbResponse<TmdbMovie> {
        return get(
            endpoint = "/trending/$type/week",
            requestCategory = requestCategory,
            parameters = baseParams() + listOf(
                "page" to page,
            ),
        )
    }

    suspend fun getPopular(
        type: String,
        page: Int = 1,
        requestCategory: String = "tmdb.popular.$type",
    ): TmdbResponse<TmdbMovie> {
        return get(
            endpoint = "/$type/popular",
            requestCategory = requestCategory,
            parameters = baseParams() + listOf(
                "page" to page,
            ),
        )
    }

    suspend fun getTopRated(
        type: String,
        page: Int = 1,
        requestCategory: String = "tmdb.top_rated.$type",
    ): TmdbResponse<TmdbMovie> {
        return get(
            endpoint = "/$type/top_rated",
            requestCategory = requestCategory,
            parameters = baseParams() + listOf(
                "page" to page,
            ),
        )
    }

    suspend fun getUpcoming(
        page: Int = 1,
        requestCategory: String = "tmdb.upcoming.movie",
    ): TmdbResponse<TmdbMovie> {
        return get(
            endpoint = "/movie/upcoming",
            requestCategory = requestCategory,
            parameters = baseParams() + listOf(
                "page" to page,
            ),
        )
    }

    suspend fun getNowPlaying(
        page: Int = 1,
        requestCategory: String = "tmdb.now_playing.movie",
    ): TmdbResponse<TmdbMovie> {
        return get(
            endpoint = "/movie/now_playing",
            requestCategory = requestCategory,
            parameters = baseParams() + listOf(
                "page" to page,
            ),
        )
    }

    suspend fun getAiringToday(
        page: Int = 1,
        requestCategory: String = "tmdb.airing_today.tv",
    ): TmdbResponse<TmdbTv> {
        return get(
            endpoint = "/tv/airing_today",
            requestCategory = requestCategory,
            parameters = baseParams() + listOf(
                "page" to page,
            ),
        )
    }

    suspend fun searchMulti(query: String, page: Int = 1): TmdbResponse<TmdbMultiResult> {
        return get(
            endpoint = "/search/multi",
            requestCategory = "tmdb.search.multi",
            parameters = baseParams() + listOf(
                "query" to query,
                "page" to page,
            ),
        )
    }

    internal suspend fun titleCompletions(query: String): List<TitleCompletion> {
        if (usesTorveBackend) return emptyList()
        // Use the same explicit catalogue permission as normal text search.
        if (com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly || !requestAllowed("/search/multi")) throw TmdbExtensionDisabledException()
        val value = query.trim().lowercase().take(160)
        if (value.length < 2) return emptyList()
        return httpClient.get("https://v3.sg.media-imdb.com") {
            url { appendPathSegments("suggestion", "titles", "x", "$value.json", encodeSlash = true) }
        }.body<TitleCompletionResponse>().d
            .filter { it.id.matches(Regex("tt[0-9]+")) && it.mediaType != null }
            .distinctBy { it.id }.take(6)
    }

    /**
     * Adult-permissive movie search. Used by the desktop "Adult" catalog;
     * gated behind a Settings toggle and intended for users who source
     * playback from Usenet indexers that handle adult content.
     */
    suspend fun searchMoviesAdult(query: String, page: Int = 1): TmdbResponse<TmdbMovie> {
        return get(
            endpoint = "/search/movie",
            requestCategory = "tmdb.search.movie.adult",
            parameters = baseParams() + listOf(
                "query" to query,
                "page" to page,
                "include_adult" to true,
            ),
        )
    }

    /**
     * Adult-permissive popular discover. Surfaces TMDB's adult catalog
     * for the dedicated desktop "Adult" page entry point. Sorted by
     * popularity descending.
     */
    suspend fun discoverAdultMovies(page: Int = 1): TmdbResponse<TmdbMovie> {
        return get(
            endpoint = "/discover/movie",
            requestCategory = "tmdb.discover.movie.adult",
            parameters = baseParams() + listOf(
                "page" to page,
                "include_adult" to true,
                "sort_by" to "popularity.desc",
            ),
        )
    }

    suspend fun findByImdbId(imdbId: String, language: String? = null): TmdbFindResponse {
        return get(
            endpoint = "/find/$imdbId",
            requestCategory = "tmdb.find.imdb",
            parameters = baseParams(language) + listOf(
                "external_source" to "imdb_id",
            ),
        )
    }

    /** Resolve only YouTube trailers for the requested identity and language. */
    internal suspend fun personalTrailer(item: com.torve.domain.model.MediaItem, language: String): String? {
        val series = item.type == com.torve.domain.model.MediaType.SERIES
        val type = if (series) "tv" else "movie"
        val id = item.tmdbId?.takeIf { it > 0 } ?: run {
            val imdb = (item.imdbId ?: item.id).takeIf { it.matches(Regex("tt[0-9]+")) } ?: return null
            val found = findByImdbId(imdb, language)
            if (series) found.tvResults.singleOrNull()?.id else found.movieResults.singleOrNull()?.id
        } ?: return null
        val preferred = language.substringBefore('-').ifBlank { "en" }
        for (locale in listOf(preferred, "en").distinct()) {
            val videos = get<TmdbVideos>("/$type/$id/videos", "tmdb.trailers.$type", baseParams(locale)).results
            val selected = TmdbMappers.pickBestTrailer(videos.filter { it.key.matches(Regex("[A-Za-z0-9_-]{11}")) })
            if (selected != null) return selected.key
        }
        return null
    }

    /** Small, explicitly scoped presentation lookups also repair imported library cards. */
    suspend fun getMoviePresentation(id: Int, language: String, includeCast: Boolean = false): TmdbMovie = get(
        endpoint = "/movie/$id", requestCategory = if (usesTorveBackend && includeCast) "tmdb.detail.movie" else "tmdb.presentation.movie",
        parameters = baseParams(language) + listOf(
            "append_to_response" to if (includeCast) "images,credits" else "images",
            "include_image_language" to listOf(language, "en", "null").distinct().joinToString(","),
        ),
    )

    suspend fun cachedMoviePresentations(ids: List<Int>, language: String): TmdbResponse<TmdbMovie> = get(
        endpoint = "/presentations/movie", requestCategory = "metadata.cached_presentations.movie",
        parameters = baseParams(language) + listOf("ids" to ids.distinct().take(12).joinToString(","), "artwork_fallback" to "true", "preview_scope" to "primary"),
    )
    suspend fun cachedTvPresentations(ids: List<Int>, language: String): TmdbResponse<TmdbTv> = get(
        endpoint = "/presentations/tv", requestCategory = "metadata.cached_presentations.tv",
        parameters = baseParams(language) + listOf("ids" to ids.distinct().take(12).joinToString(","), "artwork_fallback" to "true", "preview_scope" to "primary"),
    )

    suspend fun getTvPresentation(id: Int, language: String, includeCast: Boolean = false): TmdbTv = get(
        endpoint = "/tv/$id", requestCategory = if (usesTorveBackend && includeCast) "tmdb.detail.tv" else "tmdb.presentation.tv",
        parameters = baseParams(language) + listOf(
            "append_to_response" to if (includeCast) "images,credits" else "images",
            "include_image_language" to listOf(language, "en", "null").distinct().joinToString(","),
        ),
    )

    suspend fun getAgeCertifications(item: com.torve.domain.model.MediaItem): List<com.torve.domain.model.AgeCertification> = familyCertificationProof(item).second

    internal suspend fun familyCertificationProof(item: com.torve.domain.model.MediaItem): Pair<Int?, List<com.torve.domain.model.AgeCertification>> {
        val id = item.tmdbId ?: item.id.toIntOrNull() ?: item.imdbId?.let {
            val found = findByImdbId(it)
            if (item.type == com.torve.domain.model.MediaType.MOVIE) found.movieResults.firstOrNull()?.id else found.tvResults.firstOrNull()?.id
        } ?: item.id.takeIf { it.startsWith("tt") }?.let {
            val found = findByImdbId(it)
            if (item.type == com.torve.domain.model.MediaType.MOVIE) found.movieResults.firstOrNull()?.id else found.tvResults.firstOrNull()?.id
        } ?: return null to emptyList()
        return id to if (item.type == com.torve.domain.model.MediaType.MOVIE) {
            val response: TmdbReleaseDates = get(endpoint = "/movie/$id/release_dates", requestCategory = "family.certification.movie", parameters = baseParams())
            response.results.flatMap { country -> country.releases.mapNotNull { release ->
                release.certification.takeIf { it.isNotBlank() }?.let { com.torve.domain.model.AgeCertification(country.country, it) }
            } }
        } else {
            val response: TmdbContentRatings = get(endpoint = "/tv/$id/content_ratings", requestCategory = "family.certification.tv", parameters = baseParams())
            response.results.filter { it.rating.isNotBlank() }.map { com.torve.domain.model.AgeCertification(it.country, it.rating) }
        }
    }

    suspend fun getMovieDetail(id: Int, language: String? = null): TmdbMovie {
        return get(
            endpoint = "/movie/$id",
            requestCategory = "tmdb.detail.movie",
            parameters = baseParams(language) + listOf(
                "append_to_response" to "credits,videos,similar,external_ids,images,release_dates",
                "include_image_language" to imageLanguageParam(language),
                // Fetch trailers in the user's language and English as a
                // fallback so the trailer mapper has options. TMDB returns
                // every video for the title regardless when no filter is
                // set; we constrain to two locales to keep payloads small.
                "include_video_language" to videoLanguageParam(language),
            ),
        )
    }

    suspend fun getTvDetail(id: Int, language: String? = null): TmdbTv {
        return get(
            endpoint = "/tv/$id",
            requestCategory = "tmdb.detail.tv",
            parameters = baseParams(language) + listOf(
                "append_to_response" to "credits,videos,similar,external_ids,images,content_ratings",
                "include_image_language" to imageLanguageParam(language),
                "include_video_language" to videoLanguageParam(language),
            ),
        )
    }

    suspend fun getImages(type: String, id: Int, language: String? = null): TmdbImages {
        return get(
            endpoint = "/$type/$id/images",
            requestCategory = "tmdb.images.$type",
            parameters = baseParams(language) + listOf(
                "include_image_language" to imageLanguageParam(language),
            ),
        )
    }

    suspend fun getMovieExternalIds(id: Int): TmdbExternalIds {
        return get(
            endpoint = "/movie/$id/external_ids",
            requestCategory = "tmdb.external_ids.movie",
            parameters = baseParams(),
        )
    }

    suspend fun getTvExternalIds(id: Int): TmdbExternalIds {
        return get(
            endpoint = "/tv/$id/external_ids",
            requestCategory = "tmdb.external_ids.tv",
            parameters = baseParams(),
        )
    }

    suspend fun getSimilar(type: String, id: Int, page: Int = 1): TmdbResponse<TmdbMovie> {
        return get(
            endpoint = "/$type/$id/similar",
            requestCategory = "tmdb.similar.$type",
            parameters = baseParams() + listOf(
                "page" to page,
            ),
        )
    }

    suspend fun getTrendingTv(
        page: Int = 1,
        requestCategory: String = "tmdb.trending.tv",
    ): TmdbResponse<TmdbTv> {
        return get(
            endpoint = "/trending/tv/week",
            requestCategory = requestCategory,
            parameters = baseParams() + listOf(
                "page" to page,
            ),
        )
    }

    suspend fun getPopularTv(
        page: Int = 1,
        requestCategory: String = "tmdb.popular.tv",
    ): TmdbResponse<TmdbTv> {
        return get(
            endpoint = "/tv/popular",
            requestCategory = requestCategory,
            parameters = baseParams() + listOf(
                "page" to page,
            ),
        )
    }

    suspend fun getTopRatedTv(
        page: Int = 1,
        requestCategory: String = "tmdb.top_rated.tv",
    ): TmdbResponse<TmdbTv> {
        return get(
            endpoint = "/tv/top_rated",
            requestCategory = requestCategory,
            parameters = baseParams() + listOf(
                "page" to page,
            ),
        )
    }

    suspend fun getSimilarTv(id: Int, page: Int = 1): TmdbResponse<TmdbTv> {
        return get(
            endpoint = "/tv/$id/similar",
            requestCategory = "tmdb.similar.tv",
            parameters = baseParams() + listOf(
                "page" to page,
            ),
        )
    }

    suspend fun getRecommendations(type: String, id: Int, page: Int = 1): TmdbResponse<TmdbMovie> {
        return get(
            endpoint = "/$type/$id/recommendations",
            requestCategory = "tmdb.recommendations.$type",
            parameters = baseParams() + listOf(
                "page" to page,
            ),
        )
    }

    suspend fun getRecommendationsTv(id: Int, page: Int = 1): TmdbResponse<TmdbTv> {
        return get(
            endpoint = "/tv/$id/recommendations",
            requestCategory = "tmdb.recommendations.tv",
            parameters = baseParams() + listOf(
                "page" to page,
            ),
        )
    }

    suspend fun getPopularPeople(page: Int = 1): TmdbResponse<TmdbPersonSummary> {
        return get(
            endpoint = "/person/popular",
            requestCategory = "tmdb.person.popular",
            parameters = baseParams() + listOf(
                "page" to page,
            ),
        )
    }

    suspend fun searchPerson(query: String, page: Int = 1): TmdbResponse<TmdbPersonSummary> {
        return get(
            endpoint = "/search/person",
            requestCategory = "tmdb.search.person",
            parameters = baseParams() + listOf(
                "query" to query,
                "page" to page,
            ),
        )
    }

    suspend fun getCollection(id: Int): TmdbCollection = get(
        endpoint = "/collection/$id", requestCategory = "tmdb.collection", parameters = baseParams())

    suspend fun searchCollections(query: String): TmdbResponse<TmdbCollection> = get(
        endpoint = "/search/collection", requestCategory = "tmdb.collection.search",
        parameters = baseParams() + listOf("query" to query, "include_adult" to false))

    suspend fun getMovieLists(id: Int, page: Int): TmdbResponse<TmdbCuratedList> = get(
        endpoint = "/movie/$id/lists", requestCategory = "tmdb.collection.choices",
        parameters = baseParams() + listOf("page" to page))

    suspend fun getCuratedList(id: Int, page: Int): TmdbCuratedList = get(
        endpoint = "/list/$id", requestCategory = "tmdb.collection.list",
        parameters = baseParams() + listOf("page" to page))

    suspend fun getPersonCredits(personId: Int): TmdbPersonCredits {
        return get(
            endpoint = "/person/$personId/combined_credits",
            requestCategory = "tmdb.person.credits",
            parameters = baseParams(),
        )
    }

    suspend fun getPersonDetail(personId: Int): TmdbPerson {
        return get(
            endpoint = "/person/$personId",
            requestCategory = "tmdb.person.detail",
            parameters = baseParams(),
        )
    }

    suspend fun discoverByGenre(type: String, genreId: Int, page: Int = 1): TmdbResponse<TmdbMovie> {
        return get(
            endpoint = "/discover/$type",
            requestCategory = "tmdb.discover_genre.$type",
            parameters = baseParams() + listOf(
                "with_genres" to genreId,
                "sort_by" to "popularity.desc",
                "page" to page,
            ),
        )
    }

    suspend fun discoverMovies(
        page: Int = 1,
        sortBy: String = "popularity.desc",
        withGenres: String? = null,
        minRating: Float? = null,
        year: Int? = null,
        yearTo: Int? = null,
        runtimeGte: Int? = null,
        runtimeLte: Int? = null,
        originCountries: String? = null,
        originalLanguage: String? = null,
        certification: String? = null,
        certificationGte: String? = null,
        certificationLte: String? = null,
        certificationCountry: String? = null,
        withCast: String? = null,
        withCrew: String? = null,
        withWatchProviders: String? = null,
        watchRegion: String? = null,
        withKeywords: String? = null,
        withCompanies: String? = null,
        requestCategory: String = "tmdb.discover.movie",
        minimumVoteCount: Int? = null,
    ): TmdbResponse<TmdbMovie> {
        return get(
            endpoint = "/discover/movie",
            requestCategory = requestCategory,
            parameters = buildList {
                addAll(baseParams())
                add("page" to page)
                add("sort_by" to sortBy)
                withGenres?.let { add("with_genres" to it) }
                minRating?.let { add("vote_average.gte" to it) }
                year?.let { add("primary_release_date.gte" to "$it-01-01") }
                yearTo?.let { add("primary_release_date.lte" to "$it-12-31") }
                runtimeGte?.let { add("with_runtime.gte" to it) }
                runtimeLte?.let { add("with_runtime.lte" to it) }
                originCountries?.let { add("with_origin_country" to it) }
                originalLanguage?.let { add("with_original_language" to it) }
                certificationCountry?.let { add("certification_country" to it) }
                certification?.let { add("certification" to it) }
                certificationGte?.let { add("certification.gte" to it) }
                certificationLte?.let { add("certification.lte" to it) }
                withCast?.let { add("with_cast" to it) }
                withCrew?.let { add("with_crew" to it) }
                withWatchProviders?.let { add("with_watch_providers" to it) }
                if (!withWatchProviders.isNullOrBlank()) add("with_watch_monetization_types" to "flatrate|free|ads")
                watchRegion?.let { add("watch_region" to it) }
                withKeywords?.let { add("with_keywords" to it) }
                withCompanies?.let { add("with_companies" to it) }
                // Rating-sorted discovery is otherwise dominated by lightly
                // voted titles and requires excessive external verification.
                add("vote_count.gte" to (minimumVoteCount ?: if (sortBy == "vote_average.desc") 500 else 100))
            },
        )
    }

    suspend fun discoverTv(
        page: Int = 1,
        sortBy: String = "popularity.desc",
        withGenres: String? = null,
        minRating: Float? = null,
        year: Int? = null,
        yearTo: Int? = null,
        runtimeGte: Int? = null,
        runtimeLte: Int? = null,
        originCountries: String? = null,
        originalLanguage: String? = null,
        withCast: String? = null,
        withCrew: String? = null,
        withWatchProviders: String? = null,
        watchRegion: String? = null,
        withKeywords: String? = null,
        withCompanies: String? = null,
        requestCategory: String = "tmdb.discover.tv",
        minimumVoteCount: Int? = null,
    ): TmdbResponse<TmdbTv> {
        return get(
            endpoint = "/discover/tv",
            requestCategory = requestCategory,
            parameters = buildList {
                addAll(baseParams())
                add("page" to page)
                add("sort_by" to sortBy.replace("primary_release_date", "first_air_date"))
                withGenres?.let { add("with_genres" to it) }
                minRating?.let { add("vote_average.gte" to it) }
                year?.let { add("first_air_date.gte" to "$it-01-01") }
                yearTo?.let { add("first_air_date.lte" to "$it-12-31") }
                runtimeGte?.let { add("with_runtime.gte" to it) }
                runtimeLte?.let { add("with_runtime.lte" to it) }
                originCountries?.let { add("with_origin_country" to it) }
                originalLanguage?.let { add("with_original_language" to it) }
                withCast?.let { add("with_cast" to it) }
                withCrew?.let { add("with_crew" to it) }
                withWatchProviders?.let { add("with_watch_providers" to it) }
                if (!withWatchProviders.isNullOrBlank()) add("with_watch_monetization_types" to "flatrate|free|ads")
                watchRegion?.let { add("watch_region" to it) }
                withKeywords?.let { add("with_keywords" to it) }
                // The TV filter exposes networks (Netflix, HBO, etc.); TMDB's
                // equivalent discovery parameter is with_networks rather than
                // the movie endpoint's with_companies.
                withCompanies?.let { add("with_networks" to it) }
                add("vote_count.gte" to (minimumVoteCount ?: if (sortBy == "vote_average.desc") 500 else 100))
            },
        )
    }

    suspend fun getTvSeasonDetail(tvId: Int, seasonNumber: Int, language: String? = null): TmdbSeasonDetail {
        return get(
            endpoint = "/tv/$tvId/season/$seasonNumber",
            requestCategory = "tmdb.season.detail.tv",
            parameters = baseParams(language) + if (usesTorveBackend) listOf("progressive" to "true") else emptyList(),
        )
    }

    suspend fun searchKeywords(query: String): TmdbResponse<TmdbKeyword> {
        return get(
            endpoint = "/search/keyword",
            requestCategory = "tmdb.search.keyword",
            parameters = baseParams() + listOf(
                "query" to query,
            ),
        )
    }

    suspend fun getWatchProviders(type: String = "movie", region: String? = "US"): TmdbWatchProvidersResponse {
        return get(
            endpoint = "/watch/providers/$type",
            requestCategory = "tmdb.watch_providers.$type",
            parameters = baseParams() + listOfNotNull(
                region?.takeIf { it.isNotBlank() }?.let { "watch_region" to it },
            ),
        )
    }

    suspend fun getTitleWatchProviders(type: String, id: Int): TmdbTitleWatchProvidersResponse {
        return get(
            endpoint = "/$type/$id/watch/providers",
            requestCategory = "tmdb.title_watch_providers.$type",
            parameters = baseParams(),
        )
    }

    suspend fun getWatchProviderLogosFromBackend(
        baseUrl: String,
        type: String,
        region: String,
    ): Map<Int, String> {
        if (com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly || !requestAllowed("/watch/providers/$type")) throw TmdbExtensionDisabledException()
        val response: Map<String, String> = httpClient.get(baseUrl) {
            url { appendPathSegments("tmdb", "providers", "logos") }
            parameter("type", type)
            parameter("region", region)
        }.body()
        return response.mapNotNull { (key, value) ->
            key.toIntOrNull()?.let { it to value }
        }.toMap()
    }

    private suspend inline fun <reified T> get(
        endpoint: String,
        requestCategory: String,
        parameters: List<Pair<String, Any?>>,
    ): T {
        // Check before DNS, queueing or HTTP, and again after waiting for a permit.
        if (!isCatalogueRequestAllowed(endpoint)) throw TmdbExtensionDisabledException()
        val queuedAtMs = Clock.System.now().toEpochMilliseconds()
        val queueMark = TimeSource.Monotonic.markNow()
        val requestId = "$requestCategory@$queuedAtMs"
        val resolvedHost = resolvedHostCache ?: resolvedHostProvider(metadataHost)
            ?.joinToString(",")
            ?.also { resolvedHostCache = it }
        diagnostics(
            TmdbRequestDiagnostic(
                requestId = requestId,
                category = requestCategory,
                host = metadataHost,
                resolvedHost = resolvedHost,
                endpoint = endpoint,
                params = sanitizeParameters(parameters),
                requestTimeoutMs = if (usesTorveBackend) 90_000L else HttpClientFactory.DEFAULT_REQUEST_TIMEOUT_MS,
                connectTimeoutMs = HttpClientFactory.DEFAULT_CONNECT_TIMEOUT_MS,
                socketTimeoutMs = if (usesTorveBackend) 90_000L else HttpClientFactory.DEFAULT_SOCKET_TIMEOUT_MS,
                queuedAtMs = queuedAtMs,
                outcome = "queued",
                executed = false,
            ),
        )

        var startedAtMs: Long? = null
        try {
            // Card repairs cannot occupy the lanes needed by a selected season.
            val limiter = when {
                usesTorveBackend && requestCategory.startsWith("metadata.cached_presentations.") -> appleCachedBatchLimiter
                usesTorveBackend && requestCategory.startsWith("tmdb.season.") -> appleSeasonLimiter
                usesTorveBackend && requestCategory.startsWith("tmdb.presentation.") -> applePresentationLimiter
                usesTorveBackend && requestCategory == "metadata.native_ratings" -> appleRatingsLimiter
                usesTorveBackend && requestCategory.startsWith("tmdb.detail.") -> appleDetailLimiter
                else -> requestLimiter
            }
            return limiter.withPermit {
                if (!isCatalogueRequestAllowed(endpoint)) throw TmdbExtensionDisabledException()
                val startedMs = Clock.System.now().toEpochMilliseconds()
                startedAtMs = startedMs
                val runMark = TimeSource.Monotonic.markNow()
                val queuedMs = queueMark.elapsedNow().inWholeMilliseconds
                diagnostics(
                    TmdbRequestDiagnostic(
                        requestId = requestId,
                        category = requestCategory,
                        host = metadataHost,
                        resolvedHost = resolvedHost,
                        endpoint = endpoint,
                        params = sanitizeParameters(parameters),
                        requestTimeoutMs = if (usesTorveBackend) 90_000L else HttpClientFactory.DEFAULT_REQUEST_TIMEOUT_MS,
                        connectTimeoutMs = HttpClientFactory.DEFAULT_CONNECT_TIMEOUT_MS,
                        socketTimeoutMs = if (usesTorveBackend) 90_000L else HttpClientFactory.DEFAULT_SOCKET_TIMEOUT_MS,
                        queuedAtMs = queuedAtMs,
                        startedAtMs = startedMs,
                        queueDelayMs = queuedMs,
                        outcome = "start",
                        executed = true,
                    ),
                )
                try {
                    val response = request(endpoint, parameters)
                    val statusCode = response.status.value
                    if (!response.status.isSuccess()) throw MetadataHttpException(statusCode)
                    // Ktor resumes body conversion on the caller's dispatcher.
                    // Large season responses must never decode on the UI thread.
                    val body = withContext(Dispatchers.Default) { response.body<T>() }
                    diagnostics(
                        TmdbRequestDiagnostic(
                            requestId = requestId,
                            category = requestCategory,
                            host = metadataHost,
                            resolvedHost = resolvedHost,
                            endpoint = endpoint,
                            params = sanitizeParameters(parameters),
                            requestTimeoutMs = if (usesTorveBackend) 90_000L else HttpClientFactory.DEFAULT_REQUEST_TIMEOUT_MS,
                            connectTimeoutMs = HttpClientFactory.DEFAULT_CONNECT_TIMEOUT_MS,
                            socketTimeoutMs = if (usesTorveBackend) 90_000L else HttpClientFactory.DEFAULT_SOCKET_TIMEOUT_MS,
                            queuedAtMs = queuedAtMs,
                            startedAtMs = startedMs,
                            completedAtMs = Clock.System.now().toEpochMilliseconds(),
                            queueDelayMs = queuedMs,
                            activeRequestMs = runMark.elapsedNow().inWholeMilliseconds,
                            outcome = if (response.status.isSuccess()) "success" else "http_non_success",
                            executed = true,
                            statusCode = statusCode,
                        ),
                    )
                    body
                } catch (throwable: Throwable) {
                    if (throwable is CancellationException) {
                        diagnostics(
                            TmdbRequestDiagnostic(
                                requestId = requestId,
                                category = requestCategory,
                                host = metadataHost,
                                resolvedHost = resolvedHost,
                                endpoint = endpoint,
                                params = sanitizeParameters(parameters),
                                requestTimeoutMs = if (usesTorveBackend) 90_000L else HttpClientFactory.DEFAULT_REQUEST_TIMEOUT_MS,
                                connectTimeoutMs = HttpClientFactory.DEFAULT_CONNECT_TIMEOUT_MS,
                                socketTimeoutMs = if (usesTorveBackend) 90_000L else HttpClientFactory.DEFAULT_SOCKET_TIMEOUT_MS,
                                queuedAtMs = queuedAtMs,
                                completedAtMs = Clock.System.now().toEpochMilliseconds(),
                                queueDelayMs = queueMark.elapsedNow().inWholeMilliseconds,
                                outcome = "failure",
                                executed = false,
                                failureKind = classifyFailure(throwable),
                                exceptionType = throwable::class.simpleName ?: throwable::class.toString(),
                                exceptionMessage = sanitizeNetworkDiagnosticText(throwable.message),
                            ),
                        )
                        throw throwable
                    }
                    diagnostics(
                        TmdbRequestDiagnostic(
                            requestId = requestId,
                            category = requestCategory,
                            host = metadataHost,
                            resolvedHost = resolvedHost,
                            endpoint = endpoint,
                            params = sanitizeParameters(parameters),
                            requestTimeoutMs = if (usesTorveBackend) 90_000L else HttpClientFactory.DEFAULT_REQUEST_TIMEOUT_MS,
                            connectTimeoutMs = HttpClientFactory.DEFAULT_CONNECT_TIMEOUT_MS,
                            socketTimeoutMs = if (usesTorveBackend) 90_000L else HttpClientFactory.DEFAULT_SOCKET_TIMEOUT_MS,
                            queuedAtMs = queuedAtMs,
                            startedAtMs = startedMs,
                            completedAtMs = Clock.System.now().toEpochMilliseconds(),
                            queueDelayMs = queuedMs,
                            activeRequestMs = runMark.elapsedNow().inWholeMilliseconds,
                            outcome = "failure",
                            executed = true,
                            failureKind = classifyFailure(throwable),
                            exceptionType = throwable::class.simpleName ?: throwable::class.toString(),
                            exceptionMessage = sanitizeNetworkDiagnosticText(throwable.message),
                        ),
                    )
                    throw throwable
                }
            }
        } catch (throwable: Throwable) {
            if (startedAtMs == null) {
                diagnostics(
                    TmdbRequestDiagnostic(
                        requestId = requestId,
                        category = requestCategory,
                        host = metadataHost,
                        resolvedHost = resolvedHost,
                        endpoint = endpoint,
                        params = sanitizeParameters(parameters),
                        requestTimeoutMs = if (usesTorveBackend) 90_000L else HttpClientFactory.DEFAULT_REQUEST_TIMEOUT_MS,
                        connectTimeoutMs = HttpClientFactory.DEFAULT_CONNECT_TIMEOUT_MS,
                        socketTimeoutMs = if (usesTorveBackend) 90_000L else HttpClientFactory.DEFAULT_SOCKET_TIMEOUT_MS,
                        queuedAtMs = queuedAtMs,
                        completedAtMs = Clock.System.now().toEpochMilliseconds(),
                        queueDelayMs = queueMark.elapsedNow().inWholeMilliseconds,
                        outcome = "failure",
                        executed = false,
                        failureKind = classifyFailure(throwable),
                        exceptionType = throwable::class.simpleName ?: throwable::class.toString(),
                        exceptionMessage = sanitizeNetworkDiagnosticText(throwable.message),
                    ),
                )
            }
            throw throwable
        }
    }

    private suspend fun request(
        endpoint: String,
        parameters: List<Pair<String, Any?>>,
    ): HttpResponse {
        suspend fun send(): HttpResponse = httpClient.get("$baseUrl$endpoint") {
            if (usesTorveBackend) header("X-Torve-Platform", "apple")
            parameters.forEach { (name, value) ->
                if (value != null && (!usesTorveBackend || name != "api_key")) {
                    parameter(name, value)
                }
            }
        }
        val first = send()
        if (!usesTorveBackend || first.status.value != 429) return first
        val waitSeconds = first.headers["Retry-After"]?.toLongOrNull()?.coerceAtLeast(1) ?: 1
        if (waitSeconds > 10) return first
        first.bodyAsText() // Consume the small backend error before reusing its connection.
        delay(waitSeconds * 1_000)
        if (!isCatalogueRequestAllowed(endpoint)) throw TmdbExtensionDisabledException()
        return send() // One bounded recovery attempt; never a retry loop.
    }

    private fun sanitizeParameters(parameters: List<Pair<String, Any?>>): String {
        return parameters
            .filter { (name, value) -> name != "api_key" && value != null }
            .joinToString("&") { (name, value) -> "$name=$value" }
            .ifBlank { "-" }
    }

    private fun classifyFailure(throwable: Throwable): String {
        return when (throwable) {
            is HttpRequestTimeoutException -> "timeout"
            is CancellationException -> "cancelled"
            is MetadataHttpException -> "http_${throwable.statusCode}"
            else -> "exception"
        }
    }
}
