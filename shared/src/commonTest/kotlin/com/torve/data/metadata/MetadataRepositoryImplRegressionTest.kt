package com.torve.data.metadata

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MetadataRepositoryImplRegressionTest {
    @Test
    fun posterRepairFetchesImagesOnlyAndKeepsFullDetailsSeparate() = runTest {
        val requested = mutableListOf<String?>()
        val http = HttpClient(MockEngine { request ->
            requested += request.url.parameters["append_to_response"]
            respond(
                """{"id":42,"title":"Fixture","poster_path":"/poster.jpg"}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        try {
            val repo = MetadataRepositoryImpl(TmdbApiClient(http, apiKeyProvider = { "fixture" },
                resolvedHostProvider = { emptyList() }, diagnostics = {}))
            repeat(2) { assertTrue(repo.getPresentation("movie", 42).posterUrl.orEmpty().endsWith("/poster.jpg")) }
            repo.getDetail("movie", 42)
            assertEquals(2, requested.size)
            assertEquals("images", requested.first())
            assertTrue("credits" in requested.last().orEmpty())
        } finally {
            http.close()
        }
    }

    @Test
    fun availabilityResolvesOnlyExternalIdsOncePerTypeAndFallsBackOnMissingIds() = runTest {
        val paths = mutableListOf<String>()
        val http = HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            paths += path
            val body = when (path) {
                "/3/movie/42/external_ids" -> """{"imdb_id":"tt0000042"}"""
                "/3/tv/42/external_ids" -> """{"imdb_id":"tt1000042"}"""
                "/3/movie/23/external_ids" -> "{}"
                "/3/movie/23" -> """{"id":23,"title":"Fixture","imdb_id":"tt0000023"}"""
                else -> error("Unexpected request")
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        try {
            val repo = MetadataRepositoryImpl(TmdbApiClient(http, apiKeyProvider = { "fixture" },
                resolvedHostProvider = { emptyList() }, diagnostics = {}))
            repeat(2) { assertEquals("tt0000042", repo.availabilityImdbId("movie", 42)) }
            assertEquals("tt1000042", repo.availabilityImdbId("tv", 42))
            assertEquals("tt0000023", repo.availabilityImdbId("movie", 23))
            assertEquals(listOf("/3/movie/42/external_ids", "/3/tv/42/external_ids",
                "/3/movie/23/external_ids", "/3/movie/23"), paths)
        } finally {
            http.close()
        }
    }

    @Test fun artworkPreviewsCannotCrossTheSelectedPosterOrNeutralBackdrop() {
        val poster="https://api.torve.app/apple-metadata/v1/images/poster"
        val neutral="https://api.torve.app/apple-metadata/v1/images/neutral"
        val foreign="https://api.torve.app/apple-metadata/v1/images/foreign"
        val images=TmdbImages(backdrops=listOf(TmdbImageItem(filePath=neutral,iso6391=null),TmdbImageItem(filePath=foreign,iso6391="ru")))
        val previews=mapOf(poster to "poster-preview",neutral to "neutral-preview",foreign to "wrong-preview")
        val movie=TmdbMappers.movieToMediaItem(TmdbMovie(1,title="Deutsch",posterPath=poster,images=images,artworkPreviews=previews),"de")
        val tv=TmdbMappers.tvToMediaItem(TmdbTv(1,name="Deutsch",posterPath=poster,images=images,artworkPreviews=previews),"de")
        for(item in listOf(movie,tv)) {
            assertEquals(setOf(poster,neutral),item.artworkPreviews.keys)
            assertEquals(neutral,item.backdropUrl)
            assertEquals("neutral-preview",item.artworkPreviews[neutral])
        }
    }
    @Test fun previewCannotBeAppliedToADifferentPosterOrLanguageSelection() {
        val url="https://api.torve.app/apple-metadata/v1/images/de"
        val movie=TmdbMovie(101,title="Deutsch",posterPath=url,posterPreviewBase64="preview",posterPreviewPath=url)
        assertEquals("preview",TmdbMappers.movieToMediaItem(movie,"de").posterPreviewBase64)
        kotlin.test.assertNull(TmdbMappers.movieToMediaItem(movie.copy(posterPreviewPath="https://fixture.test/other"),"de").posterPreviewBase64)
        val tv=TmdbTv(101,name="Deutsch",posterPath=url,posterPreviewBase64="preview",posterPreviewPath=url)
        assertEquals("preview",TmdbMappers.tvToMediaItem(tv,"de").posterPreviewBase64)
        kotlin.test.assertNull(TmdbMappers.tvToMediaItem(tv.copy(posterPreviewPath="https://fixture.test/other"),"de").posterPreviewBase64)
    }
    @Test fun backendBatchIsScopedToRequestedIdsAndReusesTheNormalPresentationCache() = runTest {
        var calls=0
        val http=HttpClient(MockEngine { request -> calls++
            assertEquals("/apple-metadata/v1/presentations/movie",request.url.encodedPath)
            assertEquals("de",request.url.parameters["language"])
            assertEquals("101,202",request.url.parameters["ids"])
            assertTrue(request.url.parameters["api_key"]==null)
            respond("""{"page":1,"total_pages":1,"total_results":2,"results":[{"id":101,"title":"Deutsch","poster_path":"https://api.torve.app/apple-metadata/v1/images/example"},{"id":999,"title":"Unexpected"}]}""",headers=headersOf(HttpHeaders.ContentType,"application/json"))
        }) { install(ContentNegotiation) { json(jsonConfig()) } }
        try {
            val api=TmdbApiClient(http,resolvedHostProvider={null},baseUrl="https://api.torve.app/apple-metadata/v1")
            val repo=MetadataRepositoryImpl(api)
            assertEquals(listOf(101),repo.cachedPresentations("movie",listOf(101,202),"de").map { it.tmdbId })
            assertEquals("Deutsch",repo.getPresentation("movie",101,"de").title)
            assertEquals(1,calls)
        } finally { http.close() }
    }
    @Test fun failedLogoRequestDoesNotPoisonTheArtworkCache() = runTest {
        var requests = 0
        val http = HttpClient(MockEngine {
            requests++
            if (requests == 1) throw IllegalStateException("Temporary connection failure")
            respond("""{"logos":[{"file_path":"/recovered.png","iso_639_1":"en"}]}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json(jsonConfig()) } }
        try {
            val repo = MetadataRepositoryImpl(TmdbApiClient(http, apiKeyProvider = { "fixture" }, resolvedHostProvider = { null }))
            kotlin.test.assertNull(repo.getLogoUrl("movie", 42))
            assertTrue(repo.getLogoUrl("movie", 42)!!.endsWith("/recovered.png"))
            assertEquals(2, requests)
        } finally { http.close() }
    }

    @Test
    fun cancellingOneMetadataConsumerDoesNotCancelAnotherOrPoisonTheCache() = runTest {
        var requests = 0
        val started = CompletableDeferred<Unit>()
        val http = HttpClient(MockEngine {
            requests++
            if (requests == 1) { started.complete(Unit); awaitCancellation() }
            respond(movieResponse("Recovered movie"), headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        }) { install(ContentNegotiation) { json(jsonConfig()) } }
        try {
            val repo = MetadataRepositoryImpl(TmdbApiClient(http, resolvedHostProvider = { listOf("127.0.0.1") }))
            val leavingScreen = async { repo.getTrending("movie", 1) }
            started.await()
            val visibleScreen = async { repo.getTrending("movie", 1) }
            runCurrent()
            leavingScreen.cancelAndJoin()
            assertEquals("Recovered movie", visibleScreen.await().single().title)
            assertEquals("Recovered movie", repo.getTrending("movie", 1).single().title)
            assertEquals(2, requests)
        } finally { http.close() }
    }

    @Test
    fun homeLoadsContentWhenTmdbResponsesSucceed() = kotlinx.coroutines.runBlocking {
        val repo = MetadataRepositoryImpl(
            api = TmdbApiClient(
                httpClientWithRoutes(successRoutes = true),
                resolvedHostProvider = { listOf("127.0.0.1") },
            ),
        )

        val shelves = repo.getHomeShelves()

        assertTrue(shelves.isNotEmpty())
        assertTrue(shelves.any { it.id == "trending-movies" })
        assertTrue(shelves.any { it.id == "trending-tv" })
    }

    @Test
    fun homeLoaderSurfacesErrorWhenAllBackendRequestsFail() = kotlinx.coroutines.runBlocking {
        val repo = MetadataRepositoryImpl(
            api = TmdbApiClient(
                httpClientWithRoutes(successRoutes = false),
                resolvedHostProvider = { listOf("127.0.0.1") },
            ),
        )

        val error = assertFailsWith<HomeShelvesUnavailableException> {
            repo.getHomeShelves()
        }
        assertTrue(error.failedSegments.isNotEmpty())
        assertTrue(error.message?.contains("Home content is unavailable") == true)
    }

    @Test
    fun oneHomeSegmentFailureDoesNotMarkAllSegmentsFailed() = kotlinx.coroutines.runBlocking {
        val repo = MetadataRepositoryImpl(
            api = TmdbApiClient(
                httpClientWithRoutes(
                    successRoutes = true,
                    failingPaths = setOf("/3/trending/movie/week"),
                ),
                resolvedHostProvider = { listOf("127.0.0.1") },
            ),
        )

        val shelves = repo.getHomeShelves()

        assertTrue(shelves.isNotEmpty())
        assertTrue(shelves.none { it.id == "trending-movies" })
        assertTrue(shelves.any { it.id == "trending-tv" })
        assertTrue(shelves.any { it.id == "popular-movies" })
    }

    @Test
    fun repeatedIdenticalMetadataRequestUsesMemoryCache() = runTest {
        var requests = 0
        val repo = MetadataRepositoryImpl(
            api = TmdbApiClient(
                HttpClient(
                    MockEngine {
                        requests++
                        respond(
                            content = movieResponse("Cached Movie"),
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    },
                ) {
                    install(ContentNegotiation) {
                        json(jsonConfig())
                    }
                },
                resolvedHostProvider = { listOf("127.0.0.1") },
            ),
        )

        repo.getTrending("movie", page = 1)
        repo.getTrending("movie", page = 1)

        assertEquals(1, requests)
    }

    @Test
    fun concurrentIdenticalMetadataRequestsJoinInFlightFetch() = runTest {
        var requests = 0
        val repo = MetadataRepositoryImpl(
            api = TmdbApiClient(
                HttpClient(
                    MockEngine {
                        requests++
                        delay(50)
                        respond(
                            content = movieResponse("Coalesced Movie"),
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    },
                ) {
                    install(ContentNegotiation) {
                        json(jsonConfig())
                    }
                },
                resolvedHostProvider = { listOf("127.0.0.1") },
            ),
        )

        val first = async { repo.getTrending("movie", page = 1) }
        val second = async { repo.getTrending("movie", page = 1) }
        first.await()
        second.await()

        assertEquals(1, requests)
    }

    @Test
    fun discoverySendsGlobalMovieStudioFilterToTmdb() = runTest {
        var requestedCompanies: String? = null
        val repo = MetadataRepositoryImpl(
            api = TmdbApiClient(
                HttpClient(
                    MockEngine { request ->
                        requestedCompanies = request.url.parameters["with_companies"]
                        respond(
                            content = movieResponse("Studio result"),
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    },
                ) {
                    install(ContentNegotiation) { json(jsonConfig()) }
                },
                resolvedHostProvider = { listOf("127.0.0.1") },
            ),
        )

        repo.discover(type = "movie", withCompanies = "2|420")

        assertEquals("2|420", requestedCompanies)
    }

    @Test
    fun discoveryMapsTvStudioFilterToTmdbNetworks() = runTest {
        var requestedNetworks: String? = null
        val repo = MetadataRepositoryImpl(
            api = TmdbApiClient(
                HttpClient(
                    MockEngine { request ->
                        requestedNetworks = request.url.parameters["with_networks"]
                        respond(
                            content = tvResponse("Network result"),
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    },
                ) {
                    install(ContentNegotiation) { json(jsonConfig()) }
                },
                resolvedHostProvider = { listOf("127.0.0.1") },
            ),
        )

        repo.discover(type = "tv", withCompanies = "49|213")

        assertEquals("49|213", requestedNetworks)
    }

    private fun httpClientWithRoutes(
        successRoutes: Boolean,
        failingPaths: Set<String> = emptySet(),
    ): HttpClient {
        return HttpClient(
            MockEngine { request ->
                if (!successRoutes) {
                    return@MockEngine respond(
                        content = "backend down",
                        status = HttpStatusCode.InternalServerError,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Text.Plain.toString()),
                    )
                }

                val path = request.url.encodedPath
                if (path in failingPaths) {
                    return@MockEngine respond(
                        content = "segment down",
                        status = HttpStatusCode.InternalServerError,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Text.Plain.toString()),
                    )
                }
                val body = when (path) {
                    "/3/trending/movie/week",
                    "/3/movie/now_playing",
                    "/3/movie/popular",
                    "/3/movie/upcoming",
                    "/3/movie/top_rated",
                    -> movieResponse("Movie")
                    "/3/trending/tv/week",
                    "/3/tv/popular",
                    "/3/tv/airing_today",
                    -> tvResponse("Show")
                    else -> error("Unexpected path: $path")
                }

                respond(
                    content = body,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            },
        ) {
            install(ContentNegotiation) {
                json(
                    jsonConfig(),
                )
            }
        }
    }

    private fun jsonConfig(): Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        explicitNulls = false
    }

    private fun movieResponse(title: String): String {
        return """
            {
              "page": 1,
              "results": [
                {
                  "id": 101,
                  "title": "$title",
                  "overview": "Overview",
                  "poster_path": "/poster.jpg",
                  "backdrop_path": "/backdrop.jpg",
                  "vote_average": 7.8,
                  "vote_count": 100,
                  "release_date": "2025-01-01",
                  "genre_ids": [28],
                  "popularity": 120.0
                }
              ],
              "total_pages": 1,
              "total_results": 1
            }
        """.trimIndent()
    }

    private fun tvResponse(title: String): String {
        return """
            {
              "page": 1,
              "results": [
                {
                  "id": 202,
                  "name": "$title",
                  "overview": "Overview",
                  "poster_path": "/poster.jpg",
                  "backdrop_path": "/backdrop.jpg",
                  "vote_average": 8.1,
                  "vote_count": 150,
                  "first_air_date": "2025-01-01",
                  "genre_ids": [10765],
                  "popularity": 99.0
                }
              ],
              "total_pages": 1,
              "total_results": 1
            }
        """.trimIndent()
    }
}
