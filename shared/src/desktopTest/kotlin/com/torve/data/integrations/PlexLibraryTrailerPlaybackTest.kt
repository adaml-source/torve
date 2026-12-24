package com.torve.data.integrations

import com.torve.data.PersonalDeviceFixture
import com.torve.domain.integrations.IntegrationSecretKey
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.*

class PlexLibraryTrailerPlaybackTest {
    private suspend fun configured(f: PersonalDeviceFixture): PlexLibraryOverlayService {
        f.signIn(); f.preferences.setString("plex_server_url", "https://plex.test")
        f.secrets.put(IntegrationSecretKey.PLEX_ACCESS_TOKEN, "token")
        return PlexLibraryOverlayService(f.http, f.preferences, f.secrets)
    }
    @Test fun onlineTrailersResolveTheirIndirectDescriptionWithoutSendingCredentialsToTheCdn() = runTest {
        var calls = 0
        val http = HttpClient(plexMockEngine { request ->
            calls++
            assertEquals("plex.test", request.url.host)
            assertEquals("token", request.headers["X-Plex-Token"])
            when (request.url.encodedPath) {
                "/library/metadata/20" -> respond(payload("clip", iva), headers = headers)
                "/services/iva/assets/419842/video.mp4" -> respond(payload("clip", "https://cdn.test/trailer.mp4?signature=public"), headers = headers)
                else -> error("Unexpected request")
            }
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { f ->
            val route = assertNotNull(configured(f).libraryPlayback("20", "client"))
            val url = Url(route.url)
            assertEquals("cdn.test", url.host); assertEquals("/trailer.mp4", url.encodedPath)
            assertEquals("public", url.parameters["signature"])
            assertTrue(route.requestHeadersForPlayer().isEmpty())
            assertNull(url.parameters["X-Plex-Token"]); assertEquals(2, calls)
        }
    }

    @Test fun xmlIndirectMediaUnescapesItsSignedUrlAndKeepsItAnonymous() = runTest {
        val http = HttpClient(plexMockEngine { request ->
            assertEquals("plex.test", request.url.host)
            if (request.url.encodedPath == "/library/metadata/20") respond(payload("clip", iva), headers = headers)
            else respond("""<MediaContainer><Video><Media><Part key="https://cdn.test/trailer.mp4?one=1&amp;two=2&amp;headers=host;range"/></Media></Video></MediaContainer>""",
                headers = headersOf(HttpHeaders.ContentType, "application/xml"))
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { f ->
            val route = assertNotNull(configured(f).libraryPlayback("20", "client"))
            assertEquals("https://cdn.test/trailer.mp4?one=1&two=2&headers=host;range", route.url)
            assertTrue(route.requestHeadersForPlayer().isEmpty())
        }
    }

    @Test fun serviceRedirectReturnsPublicMediaWithoutFollowingItWithPlexCredentials() = runTest {
        val http = HttpClient(plexMockEngine { request ->
            assertEquals("plex.test", request.url.host)
            assertEquals("token", request.headers["X-Plex-Token"])
            if (request.url.encodedPath == "/library/metadata/20") respond(payload("clip", iva), headers = headers)
            else respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://cdn.test/trailer.mp4"))
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { f ->
            val route = assertNotNull(configured(f).libraryPlayback("20", "client"))
            assertEquals("https://cdn.test/trailer.mp4", route.url)
            assertTrue(route.requestHeadersForPlayer().isEmpty())
        }
    }

    @Test fun resolvedServerFileRetainsItsOriginBoundAuthentication() = runTest {
        val calls = mutableListOf<String>()
        val http = HttpClient(plexMockEngine { request ->
            calls += request.url.encodedPath
            assertEquals("plex.test", request.url.host)
            assertEquals("token", request.headers["X-Plex-Token"])
            when (request.url.encodedPath) {
                "/library/metadata/20" -> respond(payload("clip", iva), headers = headers)
                "/services/iva/assets/419842/video.mp4" -> respond(payload("clip", "/library/parts/55/file.mp4"), headers = headers)
                "/library/parts/55/file.mp4" -> {
                    assertEquals("bytes=0-0", request.headers[HttpHeaders.Range])
                    respond("!", HttpStatusCode.PartialContent)
                }
                else -> error("Unexpected request")
            }
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { f ->
            val route = assertNotNull(configured(f).libraryPlayback("20", "client"))
            assertEquals("https://plex.test/library/parts/55/file.mp4", route.url)
            assertEquals("token", route.requestHeadersForPlayer()["X-Plex-Token"])
            assertEquals(3, calls.size)
        }
    }

    @Test fun cyclicIndirectDescriptionsAndCredentialBearingTargetsAreRejected() = runTest {
        for (target in listOf(iva, "https://cdn.test/trailer.mp4?X-Plex-Token=token", "https://cdn.test/trailer.mp4?value=token",
            "https://user:password@cdn.test/trailer.mp4", "file:///tmp/trailer.mp4", "relative.mp4")) {
            var calls = 0
            val http = HttpClient(plexMockEngine { request ->
                calls++; assertEquals("plex.test", request.url.host)
                respond(payload("clip", if (request.url.encodedPath == "/library/metadata/20") iva else target), headers = headers)
            }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
            PersonalDeviceFixture(http).use { f ->
                assertNull(configured(f).libraryPlayback("20", "client"))
                assertEquals(2, calls)
            }
        }
    }

    @Test fun oversizedAndEntityBearingIndirectDescriptionsAreRejected() = runTest {
        for (body in listOf(" ".repeat(600_000), """<!DOCTYPE MediaContainer [<!ENTITY location SYSTEM "file:///etc/passwd">]><MediaContainer><Part key="&location;"/></MediaContainer>""")) {
            val http = HttpClient(plexMockEngine { request ->
                if (request.url.encodedPath == "/library/metadata/20") respond(payload("clip", iva), headers = headers)
                else respond(body, headers = headersOf(HttpHeaders.ContentType, "application/xml"))
            }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
            PersonalDeviceFixture(http).use { f -> assertNull(configured(f).libraryPlayback("20", "client")) }
        }
    }
    @Test fun localTrailersContinueToUseTheirDirectFile() = runTest {
        val calls = mutableListOf<String>()
        val http = HttpClient(plexMockEngine { request ->
            calls += request.url.encodedPath
            when(request.url.encodedPath) {
                "/library/metadata/20" -> respond(payload("clip", "/library/parts/55/file.mp4"), headers = headers)
                "/library/parts/55/file.mp4" -> respond("!", HttpStatusCode.PartialContent)
                else -> error("Unexpected request")
            }
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { f ->
            assertEquals("https://plex.test/library/parts/55/file.mp4", configured(f).libraryPlayback("20", "client")?.url)
            assertEquals(listOf("/library/metadata/20", "/library/parts/55/file.mp4"), calls)
        }
    }
    @Test fun onlineExtraPathsAreRestrictedToClipsAndDoNotAcceptArbitraryProxyTargets() = runTest {
        for ((type, key) in listOf("movie" to "/services/iva/assets/419842/video.mp4?fmt=4",
            "clip" to "https://external.test/video.mp4", "clip" to "/services/iva/assets/419842/video.mp4?url=https://external.test",
            "clip" to "/services/iva/assets/../video.mp4")) {
            val http = HttpClient(plexMockEngine { request ->
                assertEquals("/library/metadata/20", request.url.encodedPath)
                respond(payload(type, key), headers = headers)
            }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
            PersonalDeviceFixture(http).use { f -> assertNull(configured(f).libraryPlayback("20", "client")) }
        }
    }
    companion object {
        private const val iva = "/services/iva/assets/419842/video.mp4?fmt=4&bitrate=2500"
        private val headers = headersOf(HttpHeaders.ContentType, "application/json")
        private fun payload(type: String, key: String) = """{"MediaContainer":{"Metadata":[{"ratingKey":"20","type":"$type","title":"Trailer","extraType":1,"Media":[{"Part":[{"id":55,"key":"$key"}]}]}]}}"""
    }
}
