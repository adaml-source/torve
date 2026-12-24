package com.torve.data.integrations

import com.torve.data.PersonalDeviceFixture
import com.torve.domain.device.DeviceIdProvider
import com.torve.domain.integrations.IntegrationSecretKey
import com.torve.presentation.settings.SettingsRefreshNotifier
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlexAccountConnectionTest {
    @Test fun signInDiscoversOwnAndSharedServersWithoutDroppingAnOfflineServer() = runTest {
        var resourceReads = 0
        var resources = """[
            {"name":"Redflix","provides":"server","clientIdentifier":"redflix","accessToken":"redflix-token","connections":[
                {"uri":"http://redflix.test:32400","local":true},{"uri":"https://redflix.test"}]},
            {"name":"nebula","provides":"server","owned":false,"presence":false,"clientIdentifier":"nebula","accessToken":"nebula-token","connections":[
                {"uri":"https://nebula.test"}]},
            {"name":"Phone","provides":"player","clientIdentifier":"phone","accessToken":"player-token","connections":[{"uri":"https://phone.test"}]}
        ]"""
        var failDiscovery = false
        var pinPolls = 0
        val http = client { request ->
            assertNull(request.url.parameters["X-Plex-Token"])
            when (request.url.host) {
                "plex.tv" -> when (request.url.encodedPath) {
                    "/api/v2/pins" -> {
                        assertEquals(HttpMethod.Post, request.method)
                        assertEquals("false", request.url.parameters["strong"])
                        respond("""{"id":7,"code":"ABCD","expiresIn":120}""", headers = jsonHeaders)
                    }
                    "/api/v2/pins/7" -> {
                        pinPolls++
                        respond(if (pinPolls == 1) """{"id":7,"authToken":null}""" else """{"id":7,"authToken":"account-token"}""", headers = jsonHeaders)
                    }
                    "/api/v2/resources" -> {
                        resourceReads++
                        assertEquals("account-token", request.headers["X-Plex-Token"])
                        assertEquals("1", request.url.parameters["includeRelay"])
                        respond(resources, if (failDiscovery) HttpStatusCode.ServiceUnavailable else HttpStatusCode.OK, jsonHeaders)
                    }
                    else -> error("Unexpected Plex request")
                }
                "redflix.test" -> {
                    assertEquals("redflix-token", request.headers["X-Plex-Token"])
                    respond("{}", headers = jsonHeaders)
                }
                "nebula.test" -> {
                    assertEquals("nebula-token", request.headers["X-Plex-Token"])
                    respond("", HttpStatusCode.ServiceUnavailable)
                }
                else -> error("Unexpected host: ${request.url.host}")
            }
        }
        PersonalDeviceFixture(http).use { fixture ->
            fixture.signIn()
            val library = PlexLibraryOverlayService(http, fixture.preferences, fixture.secrets)
            fixture.preferences.setString("plex_server_url", "http://redflix.test:32400")
            fixture.secrets.put(IntegrationSecretKey.PLEX_ACCESS_TOKEN, "old-manual-token")
            library.saveServer("https://manual.test", "Manual server", "manual-token")
            val account = account(fixture, library)
            val attempt = account.startSignIn()
            assertEquals("https://plex.tv/link/?pin=ABCD", attempt.authorizationUrl)
            assertEquals(2, account.finishSignIn(attempt))
            assertTrue(account.connected())
            assertEquals(setOf("Redflix", "Manual server", "nebula"), library.servers().map { it.name }.toSet())
            assertEquals(1, library.servers().count { it.name == "Redflix" })
            account.refreshIfNeeded()
            assertEquals(1, resourceReads)

            // A discovery outage must not remove either the working or offline server.
            failDiscovery = true
            assertFailsWith<IllegalStateException> { account.refresh() }
            assertEquals(3, library.servers().size)
            failDiscovery = false
            resources = """[{"name":"nebula renamed","provides":"server","clientIdentifier":"nebula","accessToken":"nebula-token","connections":[{"uri":"https://nebula.test"}]}]"""
            assertEquals(1, account.refresh())
            assertEquals(listOf("Manual server", "nebula renamed"), library.servers().map { it.name })
            // A server removed from Plex's snapshot must not be resurrected through the legacy record.
            assertFalse(library.servers().any { it.name == "Redflix" })
            account.disconnect()
            assertFalse(account.connected())
            assertEquals(listOf("Manual server"), library.servers().map { it.name })
        }
    }

    @Test fun cancellationAndProfileChangesCannotSaveAnAccountToAnotherProfile() = runTest {
        val http = client { request -> when (request.url.encodedPath) {
            "/api/v2/pins" -> respond("""{"id":7,"code":"ABCD"}""", headers = jsonHeaders)
            else -> error("Cancelled sign-in must not poll or discover")
        } }
        PersonalDeviceFixture(http).use { fixture ->
            fixture.signIn()
            val library = PlexLibraryOverlayService(http, fixture.preferences, fixture.secrets)
            val account = account(fixture, library)
            val cancelled = account.startSignIn()
            cancelled.cancel()
            assertFailsWith<CancellationException> { account.finishSignIn(cancelled) }
            assertFalse(account.connected())
            val attempt = account.startSignIn()
            fixture.database.torveQueries.insertProfile(PersonalDeviceFixture.ACCOUNT, "other", "Other", 0, 1, null, null, 1)
            fixture.select("other")
            assertFailsWith<IllegalStateException> { account.finishSignIn(attempt) }
            assertFalse(account.connected())
            assertEquals(emptyList(), library.servers())
            fixture.select("default")
            assertFalse(account.connected())
        }
    }

    @Test fun invalidOrUnusableResourcesDoNotReceiveTheAccountToken() = runTest {
        val http = client { request -> when (request.url.encodedPath) {
            "/api/v2/pins" -> respond("""{"id":7,"code":"ABCD"}""", headers = jsonHeaders)
            "/api/v2/pins/7" -> respond("""{"id":7,"authToken":"account-token"}""", headers = jsonHeaders)
            "/api/v2/resources" -> respond("""[
                {"name":"No server token","provides":"server","clientIdentifier":"one","connections":[{"uri":"https://no-token.test"}]},
                {"name":"Unsafe URL","provides":"server","clientIdentifier":"two","accessToken":"resource-token","connections":[{"uri":"https://user:password@invalid.test?X-Plex-Token=bad"}]}
            ]""", headers = jsonHeaders)
            else -> error("Invalid resource must not be probed")
        } }
        PersonalDeviceFixture(http).use { fixture ->
            fixture.signIn()
            val library = PlexLibraryOverlayService(http, fixture.preferences, fixture.secrets)
            val account = account(fixture, library)
            assertEquals(0, account.finishSignIn(account.startSignIn()))
            assertTrue(account.connected())
            assertEquals(emptyList(), library.servers())
        }
    }

    @Test fun aLateDiscoveryResponseCannotWriteAfterTheProfileChanges() = runTest {
        lateinit var fixture: PersonalDeviceFixture
        val http = client { request -> when (request.url.encodedPath) {
            "/api/v2/pins" -> respond("""{"id":7,"code":"ABCD"}""", headers = jsonHeaders)
            "/api/v2/pins/7" -> respond("""{"id":7,"authToken":"account-token"}""", headers = jsonHeaders)
            "/api/v2/resources" -> {
                fixture.select("other")
                respond("[]", headers = jsonHeaders)
            }
            else -> error("Unexpected request")
        } }
        fixture = PersonalDeviceFixture(http)
        fixture.use {
            fixture.signIn()
            fixture.database.torveQueries.insertProfile(PersonalDeviceFixture.ACCOUNT, "other", "Other", 0, 1, null, null, 1)
            val library = PlexLibraryOverlayService(http, fixture.preferences, fixture.secrets)
            val account = account(fixture, library)
            val attempt = account.startSignIn()
            assertFailsWith<CancellationException> { account.finishSignIn(attempt) }
            assertFalse(account.connected())
            assertEquals(emptyList(), library.servers())
            fixture.select("default")
            assertFalse(account.connected())
        }
    }

    private fun account(fixture: PersonalDeviceFixture, library: PlexLibraryOverlayService) = PlexAccountConnection(
        fixture.http, fixture.secrets, fixture.ids, object : DeviceIdProvider { override fun getDeviceId() = "fixture-device" },
        library, SettingsRefreshNotifier())

    private fun kotlinx.coroutines.test.TestScope.client(handler: io.ktor.client.engine.mock.MockRequestHandler) =
        HttpClient(plexMockEngine(handler)) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }

    companion object { private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json") }
}
