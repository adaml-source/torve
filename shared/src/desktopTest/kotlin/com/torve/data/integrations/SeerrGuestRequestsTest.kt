package com.torve.data.integrations

import com.torve.data.PersonalDeviceFixture
import com.torve.data.account.AccountSettingsSyncPolicy
import com.torve.presentation.settings.SettingsUiState
import com.torve.domain.integrations.ConnectionProbeResult
import com.torve.domain.integrations.MediaLifecycleState
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SeerrGuestRequestsTest {
    @Test
    fun serverChoicesCreatePortableNamesWithoutSendingUnnamedLocalAddresses() {
        val url = "http://192.168.1.12:8096"
        val settings = SettingsUiState(
            savedJellyfinServerUrl = "$url/",
            plexServers = listOf(PlexServer(url, "Home")),
            embyServers = listOf(LibraryServer("https://emby.test", "Family")),
        )
        val links = settings.seerrServerChoices.associate { it.link.provider to it.synced(null) }
        assertEquals("Home (Plex)", links.getValue(SeerrGuestProvider.PLEX).label)
        assertEquals("Jellyfin server (Jellyfin)", links.getValue(SeerrGuestProvider.JELLYFIN).label)
        assertEquals("Family (Emby)", links.getValue(SeerrGuestProvider.EMBY).label)
        assertFalse(links.getValue(SeerrGuestProvider.PLEX).serverId == links.getValue(SeerrGuestProvider.JELLYFIN).serverId)
        assertFalse(Json.encodeToString(links).contains("192.168.1.12"))
        assertFalse(AccountSettingsSyncPolicy.isSharedKey(LEGACY_SEERR_REQUEST_SITE_LINKS_KEY))
        assertFalse(AccountSettingsSyncPolicy.isSharedKey(SEERR_REQUEST_SITE_LINKS_KEY))
    }

    @Test
    fun plexBackedSiteWithLocalSignInUsesSeerrCredentialsAndRequestProtection() = runBlocking {
        val site = "https://local-requests.test"
        var publicReads = 0
        var requestError: String? = "invalid csrf token"
        val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
        val http = HttpClient(MockEngine { request ->
            assertEquals("local-requests.test", request.url.host)
            when (request.url.encodedPath) {
                "/api/v1/settings/public" -> {
                    assertEquals(HttpMethod.Get, request.method)
                    assertEquals(null, request.headers[HttpHeaders.Cookie])
                    publicReads++
                    respond(
                        """{"initialized":true,"mediaServerType":1,"mediaServerLogin":false,"localLogin":true}""",
                        headers = headersOf(
                            HttpHeaders.ContentType to listOf("application/json"),
                            HttpHeaders.SetCookie to listOf("_csrf=secret-$publicReads; Path=/; HttpOnly, XSRF-TOKEN=token-$publicReads; Path=/"),
                        ),
                    )
                }
                "/api/v1/auth/local" -> {
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals("_csrf=secret-$publicReads", request.headers[HttpHeaders.Cookie])
                    assertEquals("token-$publicReads", request.headers["X-XSRF-TOKEN"])
                    assertEquals("""{"email":"guest@example.test","password":"fixture"}""", request.body.toByteArray().decodeToString())
                    respond("{}", headers = headersOf(
                        HttpHeaders.ContentType to listOf("application/json"),
                        HttpHeaders.SetCookie to listOf("XSRF-TOKEN=next; Path=/, connect.sid=s%3Aguest; Path=/; HttpOnly"),
                    ))
                }
                "/api/v1/request" -> {
                    assertEquals("connect.sid=s%3Aguest; _csrf=secret-$publicReads", request.headers[HttpHeaders.Cookie])
                    assertEquals("token-$publicReads", request.headers["X-XSRF-TOKEN"])
                    val message = requestError
                    if (message == null) respond("""{"id":23,"status":1,"type":"movie"}""", headers = jsonHeaders)
                    else respond("""{"message":"$message"}""", HttpStatusCode.Forbidden, jsonHeaders)
                }
                else -> error("Unexpected local Seerr route: ${request.url.encodedPath}")
            }
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }

        PersonalDeviceFixture(http).use { device ->
            device.signIn()
            val service = SeerrGuestRequests(http, device.preferences, device.secure, device.ids)
            assertEquals(SeerrGuestSignInMethod.LOCAL, service.preferredSignInMethod(site))
            assertFailsWith<IllegalStateException> { service.startSignIn(site, "fixture") }
            service.signInWithPassword(site, SeerrGuestSignInMethod.LOCAL, " guest@example.test ", "fixture")
            assertTrue(service.signedIn(site))
            val item = MediaItem(id = "3", tmdbId = 3, type = MediaType.MOVIE, title = "Fixture Film")
            val csrfFailure = assertFailsWith<IllegalStateException> { service.submit(site, item, 1) }
            assertEquals("Seerr’s request protection rejected this action. Try again.", csrfFailure.message)
            requestError = "Access denied."
            val permissionFailure = assertFailsWith<IllegalStateException> { service.submit(site, item, 1) }
            assertEquals("Your Seerr account doesn’t have permission for this action.", permissionFailure.message)
            requestError = null
            assertEquals(23, service.submit(site, item, 1).requestId)
        }
    }

    @Test
    fun embyGuestsSignInAndRequestOnTheNamedSite() = runBlocking {
        val site = "https://emby-requests.test"
        val http = HttpClient(MockEngine { request ->
            assertEquals("emby-requests.test", request.url.host)
            val headers = headersOf(HttpHeaders.ContentType, "application/json")
            when (request.url.encodedPath) {
                "/api/v1/settings/public" -> respond("""{"initialized":true,"mediaServerType":3}""", headers = headers)
                "/api/v1/auth/jellyfin" -> {
                    assertEquals("""{"username":"guest","password":"fixture"}""", request.body.toByteArray().decodeToString())
                    respond("{}", headers = headersOf(
                        HttpHeaders.ContentType to listOf("application/json"),
                        HttpHeaders.SetCookie to listOf("connect.sid=emby-guest; Secure; HttpOnly"),
                    ))
                }
                "/api/v1/request" -> {
                    assertEquals("connect.sid=emby-guest", request.headers[HttpHeaders.Cookie])
                    assertEquals(null, request.headers["X-Api-Key"])
                    respond("""{"id":23,"status":1,"type":"movie","media":{"tmdbId":3,"status":2}}""", headers = headers)
                }
                else -> error("Unexpected Emby Seerr route: ${request.url.encodedPath}")
            }
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }

        PersonalDeviceFixture(http).use { device ->
            device.signIn()
            val service = SeerrGuestRequests(http, device.preferences, device.secure, device.ids)
            assertEquals(SeerrGuestProvider.EMBY, service.provider(site))
            assertFailsWith<IllegalStateException> { service.signInWithJellyfin(site, "guest", "fixture") }
            service.signInWithCredentials(site, SeerrGuestProvider.EMBY, "guest", "fixture")
            val item = MediaItem(id = "3", tmdbId = 3, type = MediaType.MOVIE, title = "Fixture Film")
            assertEquals(site, service.submit(site, item, 1).site)
        }
    }

    @Test
    fun jellyfinSignInUsesTheSelectedSiteAndKeepsItsSessionSeparate() = runBlocking {
        val jellyfin = "https://jellyfin-requests.test/requests"
        val plex = "https://plex-requests.test"
        val calls = mutableListOf<String>()
        val http = HttpClient(MockEngine { request ->
            val route = request.url.encodedPath
            val host = request.url.host
            calls += "$host$route"
            val headers = headersOf(HttpHeaders.ContentType, "application/json")
            when (route) {
                "/api/v1/settings/public" -> respond("""{"initialized":true,"mediaServerType":1}""", headers = headers)
                "/requests/api/v1/settings/public" -> respond("""{"initialized":true,"mediaServerType":2}""", headers = headers)
                "/requests/api/v1/auth/jellyfin" -> {
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals("jellyfin-requests.test", host)
                    assertEquals(null, request.headers[HttpHeaders.Cookie])
                    assertEquals("""{"username":"guest","password":"fixture"}""", request.body.toByteArray().decodeToString())
                    respond("{}", headers = headersOf(
                        HttpHeaders.ContentType to listOf("application/json"),
                        HttpHeaders.SetCookie to listOf("connect.sid=jellyfin-session; Secure; HttpOnly"),
                    ))
                }
                "/requests/api/v1/request" -> {
                    assertEquals("connect.sid=jellyfin-session", request.headers[HttpHeaders.Cookie])
                    assertEquals(null, request.headers["X-Api-Key"])
                    assertEquals("jellyfin-requests.test", host)
                    respond("""{"id":17,"status":1,"type":"movie","media":{"tmdbId":3,"status":2}}""", headers = headers)
                }
                else -> error("Unexpected Seerr route: $route")
            }
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }

        PersonalDeviceFixture(http).use { device ->
            device.signIn()
            val service = SeerrGuestRequests(http, device.preferences, device.secure, device.ids)
            val item = MediaItem(id = "3", tmdbId = 3, type = MediaType.MOVIE, title = "Fixture Film")
            assertEquals(SeerrGuestProvider.JELLYFIN, service.provider(jellyfin))
            assertFailsWith<IllegalStateException> { service.signInWithJellyfin(plex, "guest", "fixture") }
            service.signInWithJellyfin("$jellyfin/login/", " guest ", "fixture")
            assertTrue(service.signedIn(jellyfin))
            assertFalse(service.signedIn(plex))
            assertFailsWith<IllegalStateException> { service.submit(plex, item, 1) }
            assertEquals(jellyfin, service.submit(jellyfin, item, 1).site)
            assertEquals(1, calls.count { it.endsWith("/auth/jellyfin") })
            assertEquals(1, calls.count { it.endsWith("/request") })
        }
    }

    @Test
    fun guestsUseTheSelectedServerCookieAndReceiveASeasonAvailabilityNoticeOnce() = runBlocking {
        val requests = mutableListOf<String>()
        var available = false
        var rejectedHost: String? = null
        val http = HttpClient(MockEngine { request ->
            val host = request.url.host
            val route = request.url.encodedPath
            val headers = headersOf(HttpHeaders.ContentType, "application/json")
            assertEquals(null, request.headers["X-Api-Key"])
            when {
                host == "clients.plex.tv" && request.method == HttpMethod.Post -> {
                    assertEquals("false", request.url.parameters["strong"])
                    assertEquals(null, request.headers[HttpHeaders.Cookie])
                    respond("""{"id":1,"code":"AB12","expiresIn":120}""", headers = headers)
                }
                host == "clients.plex.tv" -> {
                    assertEquals(null, request.headers[HttpHeaders.Cookie])
                    respond("""{"id":1,"code":"AB12","authToken":"plex-oauth-fixture"}""", headers = headers)
                }
                route == "/api/v1/settings/public" -> respond("""{"initialized":true,"mediaServerType":1}""", headers = headers)
                route == "/api/v1/auth/plex" -> {
                    assertEquals("""{"authToken":"plex-oauth-fixture"}""", request.body.toByteArray().decodeToString())
                    respond("{}", headers = headersOf(
                        HttpHeaders.ContentType to listOf("application/json"),
                        HttpHeaders.SetCookie to listOf("connect.sid=guest-$host; Path=/; Secure; HttpOnly"),
                    ))
                }
                route == "/api/v1/auth/me" -> {
                    assertEquals("connect.sid=guest-$host", request.headers[HttpHeaders.Cookie])
                    val status = if (host == rejectedHost) HttpStatusCode.Unauthorized else HttpStatusCode.OK
                    respond("{}", status, headers)
                }
                route == "/api/v1/request" -> {
                    assertEquals("connect.sid=guest-$host", request.headers[HttpHeaders.Cookie])
                    val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                    assertEquals("\"tv\"", body["mediaType"].toString())
                    assertEquals("[2]", body["seasons"].toString())
                    assertEquals(null, body["userId"])
                    requests += host
                    respond("""{"id":17,"status":1,"type":"tv","media":{"tmdbId":3,"status":2}}""", headers = headers)
                }
                route == "/api/v1/tv/3" -> {
                    assertEquals("connect.sid=guest-$host", request.headers[HttpHeaders.Cookie])
                    val status = if (available && host == "a.test") 5 else 2
                    respond("""{"mediaInfo":{"tmdbId":3,"status":4,"seasons":[{"seasonNumber":2,"status":$status}]}}""", headers = headers)
                }
                else -> respond("{}", HttpStatusCode.NotFound, headers)
            }
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }

        PersonalDeviceFixture(http).use { device ->
            device.signIn()
            val service = SeerrGuestRequests(http, device.preferences, device.secure, device.ids)
            val first = "https://a.test"
            val second = "https://b.test"
            assertEquals(null, service.probeRequestSites())
            device.preferences.setString(SEERR_REQUEST_SITE_URLS_KEY, """["$first","$second"]""")
            assertEquals(ConnectionProbeResult.SETUP_INCOMPLETE, service.probeRequestSites())
            val item = MediaItem(id = "3", tmdbId = 3, type = MediaType.SERIES, title = "Fixture Series")
            val cancelled = service.startSignIn(first, "fixture")
            cancelled.cancel()
            assertFailsWith<CancellationException> { service.finishSignIn(cancelled) }
            assertFalse(service.signedIn(first))
            val signIn = service.startSignIn("$first/login/", "fixture")
            assertEquals("https://plex.tv/link/?pin=AB12", signIn.authorizationUrl)
            service.finishSignIn(signIn)
            assertTrue(service.signedIn(first))
            assertEquals(ConnectionProbeResult.CONNECTED, service.probeRequestSites())
            rejectedHost = "a.test"
            assertEquals(ConnectionProbeResult.AUTH_REJECTED, service.probeRequestSites())
            assertFalse(service.signedIn(second))
            assertFailsWith<IllegalStateException> { service.submit(second, item, 2) }
            service.finishSignIn(service.startSignIn(second, "fixture"))
            assertEquals(ConnectionProbeResult.CONNECTED, service.probeRequestSites())

            service.submit(first, item, 2)
            service.submit(second, item, 2)
            assertEquals(listOf("a.test", "b.test"), requests)
            assertEquals(2, service.requests().size)
            assertTrue(service.checkPending().isEmpty())

            available = true
            val notice = service.checkPending().single()
            assertEquals(first, notice.site)
            assertEquals(MediaLifecycleState.AVAILABLE, notice.state)
            service.acknowledge(notice.key)
            assertTrue(service.checkPending().isEmpty())

            device.database.torveQueries.insertProfile(PersonalDeviceFixture.ACCOUNT, "other", "Other", 0, 1, null, null, 1)
            device.select("other")
            assertFalse(service.signedIn(first))
            assertEquals(null, service.probeRequestSites())
            assertTrue(service.requests().isEmpty())
        }
    }
}
