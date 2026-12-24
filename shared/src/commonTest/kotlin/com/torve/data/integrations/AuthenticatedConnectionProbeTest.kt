package com.torve.data.integrations

import com.torve.domain.integrations.*
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.providerhealth.*
import com.torve.domain.repository.PreferencesRepository
import com.torve.presentation.providerhealth.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.*

internal fun TestScope.plexMockEngine(handler: MockRequestHandler) = MockEngine(MockEngineConfig().apply {
    dispatcher = StandardTestDispatcher(testScheduler)
    addHandler(handler)
})

class AuthenticatedConnectionProbeTest {
    private val prefs = object : PreferencesRepository {
        override suspend fun getString(key: String): String? = when (key) {
            "plex_server_url" -> "https://plex.test"
            "jellyfin_server_url" -> "https://jellyfin.test"
            else -> null
        }
        override suspend fun setString(key: String, value: String) = Unit
        override suspend fun remove(key: String) = Unit
    }
    private val secrets = object : IntegrationSecretStore {
        override suspend fun get(key: IntegrationSecretKey, subKey: String?): String? = when (key) {
            IntegrationSecretKey.PLEX_ACCESS_TOKEN -> "plex-private-token".takeIf { subKey == null }
            IntegrationSecretKey.JELLYFIN_API_KEY -> "jellyfin-private-token"
            else -> null
        }
        override suspend fun put(key: IntegrationSecretKey, value: String, subKey: String?) = Unit
        override suspend fun remove(key: IntegrationSecretKey, subKey: String?) = Unit
        override suspend fun setStorageMode(key: IntegrationSecretKey, mode: IntegrationStorageMode) = Unit
        override suspend fun getStorageMode(key: IntegrationSecretKey) = IntegrationStorageMode.DEVICE_ONLY
        override suspend fun clearAllSecrets() = Unit
        override suspend fun getSubKeys(key: IntegrationSecretKey) = emptyList<String>()
    }
    private fun client(status: HttpStatusCode) = HttpClient(MockEngine { respond("", status) })

    @Test fun plexUsesAuthenticatedLibraryRouteRatherThanPublicIdentity() = runTest {
        val paths = mutableListOf<String>()
        val http = HttpClient(MockEngine { req ->
            paths += req.url.encodedPath
            assertEquals("plex-private-token", req.headers["X-Plex-Token"])
            respond("", HttpStatusCode.OK)
        })
        assertTrue(PlexLibraryOverlayService(http, prefs, secrets).testConnection("https://plex.test", "plex-private-token"))
        assertEquals(listOf("/library/sections"), paths); http.close()
    }
    @Test fun rejectedPlexTokenIsNotAServerOutage() = runTest {
        val http = client(HttpStatusCode.Unauthorized)
        assertEquals(ConnectionProbeResult.AUTH_REJECTED, PlexLibraryOverlayService(http, prefs, secrets).probeConnection("https://plex.test", "token"))
        http.close()
    }

    @Test fun plexCatalogueMatchRequiresAnExactIdAndMediaType() = runTest {
        val paths = mutableListOf<String>()
        val http = HttpClient(plexMockEngine { request ->
            assertEquals("plex-private-token", request.headers["X-Plex-Token"])
            assertNull(request.url.parameters["X-Plex-Token"])
            paths += request.url.encodedPath
            val body = when (request.url.encodedPath) {
                "/hubs/search" -> {
                    assertEquals("Same Title", request.url.parameters["query"])
                    """{"Hub":[{"Metadata":[{"ratingKey":"10","title":"Same Title","type":"movie","Guid":[{"id":"tmdb://31"}]}],"Directory":[{"ratingKey":"11","title":"Same Title","type":"show","Guid":[{"id":"tmdb://32"}]}]}]}"""
                }
                else -> error("Unexpected URL path")
            }
            respond("""{"MediaContainer":$body}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        val plex = PlexLibraryOverlayService(http, prefs, secrets)
        val movie = MediaItem(id = "31", tmdbId = 31, type = MediaType.MOVIE, title = "Same Title")
        assertNull(plex.catalogMatch(movie.copy(tmdbId = 32)))
        assertEquals("11", plex.catalogMatch(movie.copy(tmdbId = 32, type = MediaType.SERIES))?.ratingKey)
        assertEquals(listOf("/hubs/search", "/hubs/search"), paths)
        http.close()
    }

    @Test fun plexSharedLibraryListsVideoSectionsAndPaginatesTitles() = runTest {
        val http = HttpClient(MockEngine { request ->
            assertEquals("plex-private-token", request.headers["X-Plex-Token"])
            val body = when (request.url.encodedPath) {
                "/library/sections" -> """{"Directory":[{"key":"4","title":"Cinema","type":"movie"},{"key":"5","title":"Music","type":"artist"}]}"""
                "/library/sections/4/all" -> {
                    assertEquals("60", request.headers["X-Plex-Container-Size"])
                    when (request.headers["X-Plex-Container-Start"]) {
                        "0" -> """{"totalSize":2,"Metadata":[{"ratingKey":"101","title":"First","type":"movie","year":2025}]}"""
                        "1" -> """{"totalSize":2,"Metadata":[{"ratingKey":"102","title":"Second","type":"movie"}]}"""
                        else -> error("Unexpected offset")
                    }
                }
                else -> error("Unexpected URL path")
            }
            respond("""{"MediaContainer":$body}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        val plex = PlexLibraryOverlayService(http, prefs, secrets)
        assertEquals(listOf("Cinema"), plex.librarySections()?.map { it.title })
        val first = assertNotNull(plex.libraryPage("4", 0))
        assertEquals(2025, first.entries.single().year)
        val second = assertNotNull(plex.libraryPage("4", assertNotNull(first.nextOffset)))
        assertEquals("Second", second.entries.single().title)
        assertNull(second.nextOffset)
        http.close()
    }

    @Test fun plexPlaybackResolvesTheRequestedEpisodeAndOnlyProbesOneByte() = runTest {
        val paths = mutableListOf<String>()
        val http = HttpClient(plexMockEngine { request ->
            assertEquals("plex.test", request.url.host)
            assertEquals("plex-private-token", request.headers["X-Plex-Token"])
            assertNull(request.url.parameters["X-Plex-Token"])
            val path = request.url.encodedPath
            paths += path
            val body = when (path) {
                "/hubs/search" -> """{"Hub":[{"Directory":[{"ratingKey":"11","type":"show","Guid":[{"id":"tmdb://32"}]}]}]}"""
                "/library/metadata/11/children" -> """{"Metadata":[{"type":"season","ratingKey":"21","index":1},{"type":"season","ratingKey":"22","index":2}]}"""
                "/library/metadata/22/children" -> """{"Metadata":[{"type":"episode","ratingKey":"83","index":3},{"type":"episode","ratingKey":"84","index":4}]}"""
                "/library/metadata/84" -> """{"Metadata":[{"type":"episode","ratingKey":"84","title":"The Fourth Episode","Media":[
                    {"Part":[{"key":"https://external.test/file.mkv","Stream":[{"streamType":2,"languageCode":"fra"}]}]},
                    {"Part":[{"key":"/library/parts/891/1234/file.mkv","exists":true,"Stream":[
                        {"streamType":2,"languageTag":"en"}, {"streamType":2,"languageCode":"ger"},
                        {"streamType":2,"languageCode":"eng"}, {"streamType":2,"languageCode":"und"},
                        {"streamType":3,"languageCode":"jpn"}
                    ]}]}
                ]}]}"""
                "/library/parts/891/1234/file.mkv" -> {
                    assertEquals("bytes=0-0", request.headers[HttpHeaders.Range])
                    assertEquals("test-client", request.headers["X-Plex-Client-Identifier"])
                    return@plexMockEngine respond("!", HttpStatusCode.PartialContent)
                }
                else -> error("Unexpected URL path")
            }
            respond("""{"MediaContainer":$body}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        val plex = PlexLibraryOverlayService(http, prefs, secrets)
        val show = MediaItem(id = "32", tmdbId = 32, type = MediaType.SERIES, title = "Same Title")
        val match = assertNotNull(plex.catalogMatch(show))
        assertNull(plex.catalogAudioLanguages(show, match, 2, 8))
        assertEquals(listOf("en", "de"), plex.catalogAudioLanguages(show, match, 2, 4))
        assertFalse(paths.any { it.startsWith("/library/parts/") })
        assertNull(plex.catalogPlayback(show, match, 2, 8, "test-client"))
        val route = assertNotNull(plex.catalogPlayback(show, match, 2, 4, "test-client"))
        assertEquals(listOf("en", "de"), route.audioLanguages)
        assertEquals("https://plex.test/library/parts/891/1234/file.mkv", route.url)
        assertEquals("plex-private-token", route.headers["X-Plex-Token"])
        assertEquals(1, paths.count { it == "/hubs/search" })
        http.close()
    }

    @Test fun plexSeasonLooksUpAudioInOneBatchAndDistinguishesMissingFromUnverifiedEpisodes() = runTest {
        val paths = mutableListOf<String>()
        val http = HttpClient(plexMockEngine { request ->
            assertEquals("plex-private-token", request.headers["X-Plex-Token"])
            val path = request.url.encodedPath
            paths += path
            val body = when (path) {
                "/hubs/search" -> """{"Hub":[{"Directory":[{"ratingKey":"11","type":"show","Guid":[{"id":"tmdb://32"}]}]}]}"""
                "/library/metadata/11/children" -> """{"Metadata":[{"type":"season","ratingKey":"22","index":2}]}"""
                "/library/metadata/22/children" -> """{"Metadata":[{"type":"episode","ratingKey":"81","index":1},
                    {"type":"episode","ratingKey":"82","index":2},{"type":"episode","ratingKey":"83","index":3},
                    {"type":"episode","ratingKey":"85","index":5}]}"""
                "/library/metadata/81,82,83,85" -> {
                    assertEquals("1", request.url.parameters["checkFileAvailability"])
                    """{"Metadata":[{"type":"episode","ratingKey":"81","Media":[{"Part":[{"key":"/library/parts/81/file.mkv",
                        "Stream":[{"streamType":2,"languageCode":"ger"},{"streamType":3,"languageCode":"eng"}]}]}]},
                        {"type":"episode","ratingKey":"82","Media":[{"Part":[{"key":"/library/parts/82/file.mkv","exists":false}]}]},
                        {"type":"episode","ratingKey":"85","Media":[{"Part":[{"key":"/library/parts/85/file.mkv"}]}]}]}"""
                }
                else -> error("Unexpected Plex route $path")
            }
            respond("""{"MediaContainer":$body}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        val plex = PlexLibraryOverlayService(http, prefs, secrets)
        val show = MediaItem(id = "32", tmdbId = 32, type = MediaType.SERIES, title = "Fixture Show")
        val match = assertNotNull(plex.catalogMatch(show))
        val episodes = plex.catalogSeasonAudioLanguages(show, match, 2, setOf(1, 2, 3, 4, 5))
        assertEquals(mapOf(1 to listOf("de"), 2 to null, 4 to null, 5 to emptyList()), episodes)
        assertEquals(4, paths.size)
        http.close()
    }

    @Test fun plexUsesAnAuthenticatedHlsRouteWhenTheServerNeedsAConversion() = runTest {
        var partStatus = HttpStatusCode.ServiceUnavailable
        val http = HttpClient(MockEngine { request ->
            assertEquals("plex.test", request.url.host)
            assertEquals("plex-private-token", request.headers["X-Plex-Token"])
            when (request.url.encodedPath) {
                "/library/metadata/12" -> respond(
                    """{"MediaContainer":{"Metadata":[{"type":"movie","ratingKey":"12","Media":[{"Part":[{"key":"/library/parts/123/file.mp4"}]}]}]}}""",
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
                "/library/parts/123/file.mp4" -> respond("", partStatus)
                else -> error("Unexpected URL path")
            }
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        val plex = PlexLibraryOverlayService(http, prefs, secrets)
        val route = assertNotNull(plex.libraryPlayback("12", "test-client"))
        assertEquals("/video/:/transcode/universal/start.m3u8", Url(route.url).encodedPath)
        assertEquals("/library/metadata/12", Url(route.url).parameters["path"])
        assertNull(Url(route.url).parameters["X-Plex-Token"])
        assertEquals("plex-private-token", route.headers["X-Plex-Token"])
        partStatus = HttpStatusCode.Forbidden
        assertFailsWith<IllegalStateException> { plex.libraryPlayback("12", "test-client") }
        http.close()
    }
    @Test fun rejectedJellyfinTokenHasAnAuthenticationRepair() = runTest {
        val http = client(HttpStatusCode.Forbidden)
        val checker = PlexJellyfinProviderHealthChecker({ "https://jellyfin.test" }, { "private" }, JellyfinLibraryOverlayService(http, prefs, secrets))
        val entry = checker.check().copy(lastCheckedAt = 1)
        assertEquals(ProviderHealthFailure.AUTH_REJECTED, entry.failure)
        assertEquals(ProviderActionKind.REENTER, ProviderStatusMapper.map(entry).primaryActionKind)
        assertFalse(entry.message.orEmpty().contains("private")); http.close()
    }
    @Test fun serverOutageOffersRetryInsteadOfCredentialReplacement() = runTest {
        val http = client(HttpStatusCode.ServiceUnavailable)
        val checker = PlexJellyfinProviderHealthChecker({ "https://jellyfin.test" }, { "token" }, JellyfinLibraryOverlayService(http, prefs, secrets))
        val entry = checker.check().copy(lastCheckedAt = 1)
        assertEquals(ProviderHealthFailure.UNREACHABLE, entry.failure)
        assertEquals(ProviderActionKind.REFRESH, ProviderStatusMapper.map(entry).primaryActionKind); http.close()
    }
    @Test fun wrongServerEndpointRequiresConfiguration() = runTest {
        val http = client(HttpStatusCode.NotFound)
        assertEquals(ConnectionProbeResult.SETUP_INCOMPLETE, PlexLibraryOverlayService(http, prefs, secrets).probeConnection("https://plex.test", "token")); http.close()
    }
    @Test fun transportFailureDoesNotExposeCredentialOrUrl() = runTest {
        val http = HttpClient(MockEngine { error("failed https://private-host/?token=private-token") })
        val entry = PlexJellyfinProviderHealthChecker({ "https://private-host" }, { "private-token" }, PlexLibraryOverlayService(http, prefs, secrets)).check()
        assertEquals(ProviderHealthFailure.UNREACHABLE, entry.failure)
        assertFalse(entry.message.orEmpty().contains("private-host")); assertFalse(entry.message.orEmpty().contains("private-token")); http.close()
    }
    @Test fun cancellationRemainsCancellation() = runTest {
        val http = HttpClient(MockEngine { throw CancellationException("cancelled") })
        assertFailsWith<CancellationException> { JellyfinLibraryOverlayService(http, prefs, secrets).probeConnection("https://jellyfin.test", "token") }
        http.close()
    }
    @Test fun incompleteCredentialsMakeNoNetworkRequest() = runTest {
        var calls = 0
        val http = HttpClient(MockEngine { calls++; error("No request expected") })
        assertEquals(ConnectionProbeResult.SETUP_INCOMPLETE, PlexLibraryOverlayService(http, prefs, secrets).probeConnection("https://plex.test", ""))
        assertEquals(ConnectionProbeResult.SETUP_INCOMPLETE, JellyfinLibraryOverlayService(http, prefs, secrets).probeConnection("", "token"))
        assertEquals(0, calls); http.close()
    }
    @Test fun compositeProbesOnlyTheMatchingSavedServerAndToken() = runTest {
        val paths = mutableListOf<String>()
        val http = HttpClient(MockEngine { req ->
            paths += "${req.url.host}${req.url.encodedPath}"
            assertEquals("jellyfin-private-token", req.headers["X-Emby-Token"])
            assertNull(req.headers["X-Plex-Token"])
            respond("", HttpStatusCode.OK)
        })
        val service = CompositeLibraryOverlayService(JellyfinLibraryOverlayService(http, prefs, secrets), PlexLibraryOverlayService(http, prefs, secrets), prefs, secrets)
        assertEquals(ConnectionProbeResult.CONNECTED, service.probeConnection("https://jellyfin.test", "jellyfin-private-token"))
        assertEquals(listOf("jellyfin.test/System/Info"), paths); http.close()
    }
    @Test fun seerrAuthRejectionDoesNotProbeArrOrRequestMedia() = runTest {
        val paths = mutableListOf<String>()
        val http = HttpClient(MockEngine { req -> paths += req.url.encodedPath; respond("", HttpStatusCode.Unauthorized) })
        val service = SeerrMediaLifecycleService(http, prefs, secrets)
        val entry = SeerrProviderHealthChecker({ "https://seerr.test" }, { "secret-key" }, service).check().copy(lastCheckedAt = 1)
        assertEquals(ProviderHealthFailure.AUTH_REJECTED, entry.failure)
        assertEquals(ProviderActionKind.REENTER, ProviderStatusMapper.map(entry).primaryActionKind)
        assertEquals(listOf("/api/v1/auth/me"), paths); http.close()
    }
    @Test fun expectSuccessClientsPreserveHttpEvidence() = runTest {
        val http = HttpClient(MockEngine { respond("", HttpStatusCode.Unauthorized) }) { expectSuccess = true }
        assertEquals(ConnectionProbeResult.AUTH_REJECTED, SeerrMediaLifecycleService(http, prefs, secrets).probeConnection("https://seerr.test", "key")); http.close()
    }
    @Test fun rateLimitAndServerErrorsKeepCredentialsAndOfferRetry() {
        listOf(408, 429, 500, 502, 503).forEach { assertEquals(ConnectionProbeResult.UNREACHABLE, connectionResult(HttpStatusCode.fromValue(it))) }
        assertEquals(ConnectionProbeResult.UNKNOWN_FAILURE, connectionResult(HttpStatusCode.BadRequest))
    }
}
