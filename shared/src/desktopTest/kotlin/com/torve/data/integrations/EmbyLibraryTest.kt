package com.torve.data.integrations

import com.torve.data.PersonalDeviceFixture
import com.torve.data.profile.FamilyControls
import com.torve.domain.device.DeviceIdProvider
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.presentation.settings.SettingsRefreshNotifier
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EmbyLibraryTest {
    @Test
    fun browsePagesAndSelectedPlaybackStayWithTheConfiguredProfileAndServer() = runTest {
        val calls = mutableListOf<String>()
        val headers = headersOf(HttpHeaders.ContentType, "application/json")
        val http = HttpClient(plexMockEngine { request ->
            val route = request.url.encodedPath; calls += route
            if (route.endsWith("/AuthenticateByName")) return@plexMockEngine respond("""{"AccessToken":"private-token","User":{"Id":"user1"}}""", headers = headers)
            assertEquals("private-token", request.headers["X-Emby-Token"])
            assertEquals("library.test", request.url.host)
            when (route) {
                "/emby/Users/user1/Items" -> {
                    assertEquals("100", request.url.parameters["Limit"])
                    assertEquals("series1", request.url.parameters["ParentId"])
                    respond("""{"Items":[{"Id":"season1","Name":"Season 1","Type":"Season","IsFolder":true},
                        {"Id":"missing","Name":"Unavailable","Type":"Episode","IsMissing":true},
                        {"Id":"episode1","Name":"Original episode","Type":"Episode","ProductionYear":2026}],"TotalRecordCount":4}""", headers = headers)
                }
                "/emby/Users/user1/Items/episode1" -> respond("""{"Id":"episode1","Name":"Original episode","Type":"Episode"}""", headers = headers)
                "/emby/Items/episode1/PlaybackInfo" -> respond("""{"PlaySessionId":"session1","MediaSources":[{"Id":"source1","SupportsDirectPlay":true}]}""", headers = headers)
                else -> error("Unexpected test route: $route")
            }
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { fixture ->
            fixture.signIn()
            val family = FamilyControls(fixture.preferences, fixture.secure, fixture.ids, SettingsRefreshNotifier(), lookup = { emptyList() }, scope = backgroundScope)
            family.initialize()
            val service = EmbyLibrary(http, fixture.secure, fixture.ids, family, object : DeviceIdProvider { override fun getDeviceId() = "fixture-device" })
            val server = service.connect("https://library.test", "guest", "password")
            val page = assertNotNull(service.libraryPage(server, "series1", 0))
            assertEquals(listOf("season1", "episode1"), page.entries.map { it.id })
            assertTrue(page.entries.first().folder); assertEquals(3, page.nextOffset)
            val playback = assertNotNull(service.libraryPlayback(server, "episode1"))
            assertEquals("Emby", playback.provider)
            assertFalse(playback.url.contains("private-token"))
            assertEquals("private-token", playback.headers["X-Emby-Token"])
            val count = calls.size
            assertNull(service.libraryPage("https://other.test", null, 0))
            fixture.database.torveQueries.insertProfile(PersonalDeviceFixture.ACCOUNT, "other", "Other", 0, 1, null, null, 1)
            fixture.select("other")
            assertNull(service.libraryPage(server, null, 0)); assertNull(service.libraryPlayback(server, "episode1"))
            assertEquals(count, calls.size)
        }
    }

    @Test
    fun multipleServersKeepIndependentSessionsAndMergeEpisodeAvailability() = runTest {
        var homeOffline = false
        val http = HttpClient(plexMockEngine { request ->
            val home = request.url.host == "192.168.1.12"
            val location = if (home) "home" else "remote"
            val ep = if (home) 1 else 2
            val headers = headersOf(HttpHeaders.ContentType, "application/json")
            if (request.url.encodedPath != "/emby/Users/AuthenticateByName") {
                assertEquals("$location-token", request.headers["X-Emby-Token"])
            }
            when (request.url.encodedPath) {
                "/emby/Users/AuthenticateByName" ->
                    respond("""{"AccessToken":"$location-token","User":{"Id":"$location-user"}}""", headers = headers)
                "/emby/Items" -> {
                    assertEquals("$location-user", request.url.parameters["UserId"])
                    if (home && homeOffline) respond("{}", HttpStatusCode.ServiceUnavailable, headers)
                    else respond("""{"Items":[{"Id":"series-$location","Type":"Series","ProviderIds":{"Tmdb":"3"}}]}""", headers = headers)
                }
                "/emby/Shows/series-$location/Episodes" ->
                    respond("""{"Items":[{"Id":"episode-$location","Type":"Episode","ParentIndexNumber":2,"IndexNumber":$ep}]}""", headers = headers)
                "/emby/Items/episode-$location/PlaybackInfo" ->
                    respond("""{"PlaySessionId":"playing","MediaSources":[{"Id":"$location-source","SupportsDirectPlay":true}]}""", headers = headers)
                "/emby/Sessions/Logout" -> respond("", HttpStatusCode.NoContent)
                else -> error("Unexpected request: ${request.url.encodedPath}")
            }
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }

        PersonalDeviceFixture(http).use { fixture ->
            fixture.signIn()
            val family = FamilyControls(fixture.preferences, fixture.secure, fixture.ids, SettingsRefreshNotifier(),
                lookup = { emptyList() }, scope = backgroundScope)
            family.initialize()
            val service = EmbyLibrary(http, fixture.secure, fixture.ids, family, object : DeviceIdProvider {
                override fun getDeviceId() = "fixture-device"
            })
            val item = MediaItem(id = "3", tmdbId = 3, title = "Show", type = MediaType.SERIES)
            val home = "http://192.168.1.12:8096"
            val remote = "https://remote.test/emby"
            service.connect(home, "home-user", "secret", "Home")
            service.connect(remote, "remote-user", "secret", "Family")
            assertEquals(listOf(LibraryServer(home, "Home"), LibraryServer(remote, "Family")), service.servers())
            assertEquals(EmbyAvailability(true, setOf("s2e1", "s2e2")), service.availability(item))
            assertEquals("home-token", service.playback(item, 2, 1)?.headers?.get("X-Emby-Token"))
            assertEquals("remote-token", service.playback(item, 2, 2)?.headers?.get("X-Emby-Token"))
            assertNull(service.playback(item, 2, 2, serverUrl = home))
            homeOffline = true
            val available = assertNotNull(service.availability(item))
            assertEquals(true, available.episodeStatus("s2e2"))
            assertNull(available.episodeStatus("s2e1"))
            service.disconnect(home)
            assertEquals(listOf(LibraryServer(remote, "Family")), service.servers())
            assertEquals(false, service.availability(item)?.episodeStatus("s2e1"))
        }
    }

    @Test
    fun libraryAndPlaybackUseTheSignedInEmbyAccount() = runTest {
        val calls = mutableListOf<String>()
        var offline = false
        val http = HttpClient(plexMockEngine { request ->
            val route = request.url.encodedPath
            assertEquals("library.test", request.url.host)
            calls += route
            val headers = headersOf(HttpHeaders.ContentType, "application/json")
            if (route == "/emby/Users/AuthenticateByName") {
                assertEquals(null, request.headers["X-Emby-Token"])
                assertTrue(request.headers[HttpHeaders.Authorization]?.startsWith("Emby ") == true)
                assertEquals("""{"Username":"guest","Pw":"server-password"}""", request.body.toByteArray().decodeToString())
                return@plexMockEngine respond("""{"AccessToken":"device-token","User":{"Id":"user1"}}""", headers = headers)
            }
            assertEquals("device-token", request.headers["X-Emby-Token"])
            assertTrue(request.headers[HttpHeaders.Authorization]?.contains("UserId=\"user1\"") == true)
            when (route) {
                "/emby/Items" -> {
                    assertEquals("user1", request.url.parameters["UserId"])
                    if (offline) return@plexMockEngine respond("{}", HttpStatusCode.ServiceUnavailable, headers)
                    val filter = request.url.parameters["AnyProviderIdEquals"]
                    if (filter == "tmdb.4") respond("""{"Items":[]}""", headers = headers)
                    else {
                        assertEquals("tmdb.3,imdb.tt42", filter)
                        respond("""{"Items":[{"Id":"wrong","Type":"Series","ProviderIds":{"Tmdb":"16","Imdb":"tt42"}},
                          {"Id":"series1","Type":"Series","ProviderIds":{"Tmdb":"3"}}]}""", headers = headers)
                    }
                }
                "/emby/Shows/series1/Episodes" -> respond("""{"Items":[
                    {"Id":"episode1","Type":"Episode","ParentIndexNumber":2,"IndexNumber":1},
                    {"Id":"episode2","Type":"Episode","ParentIndexNumber":2,"IndexNumber":2,"IsMissing":true}]}""", headers = headers)
                "/emby/Items/episode1/PlaybackInfo" -> respond("""{"PlaySessionId":"playing-session","MediaSources":[
                    {"Id":"source1","SupportsDirectPlay":true}]}""", headers = headers)
                "/emby/Sessions/Logout" -> respond("", HttpStatusCode.NoContent)
                else -> error("Unexpected Emby path: $route")
            }
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }

        PersonalDeviceFixture(http).use { fixture ->
            fixture.signIn()
            val family = FamilyControls(fixture.preferences, fixture.secure, fixture.ids, SettingsRefreshNotifier(),
                lookup = { emptyList() }, scope = backgroundScope)
            family.initialize()
            val service = EmbyLibrary(http, fixture.secure, fixture.ids, family, object : DeviceIdProvider {
                override fun getDeviceId() = "fixture-device"
            })
            val item = MediaItem(id = "3", tmdbId = 3, imdbId = "tt42", title = "Show", type = MediaType.SERIES)
            assertNull(service.availability(item))
            assertTrue(calls.isEmpty())
            service.connect("https://library.test", "guest", "server-password")
            assertEquals(EmbyAvailability(true, setOf("s2e1")), service.availability(item))
            assertFalse(assertNotNull(service.availability(item.copy(tmdbId = 4, imdbId = null))).titleAvailable)
            assertNull(service.playback(item, 2, 2))
            val playback = assertNotNull(service.playback(item, 2, 1))
            assertEquals("/emby/Videos/episode1/stream", Url(playback.url).encodedPath)
            assertEquals("source1", Url(playback.url).parameters["MediaSourceId"])
            assertEquals("device-token", playback.headers["X-Emby-Token"])
            assertFalse(playback.url.contains("device-token"))
            offline = true
            assertNull(service.availability(item))
            fixture.database.torveQueries.insertProfile(PersonalDeviceFixture.ACCOUNT, "other", "Other", 0, 1, null, null, 1)
            fixture.select("other")
            assertNull(service.serverUrl())
            assertNull(service.availability(item))
            fixture.select("default")
            service.disconnect()
            assertNull(service.serverUrl())
            assertNull(service.availability(item))
        }
    }
}
