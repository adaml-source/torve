package com.torve.data.integrations

import com.torve.data.PersonalDeviceFixture
import com.torve.domain.integrations.IntegrationSecretKey
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.TestScope
import kotlinx.serialization.json.Json
import kotlin.test.*

class ServerLibrarySearchTest {
    private val headers = headersOf(HttpHeaders.ContentType, "application/json")
    private fun TestScope.client(handler: MockRequestHandler) = HttpClient(plexMockEngine(handler)) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
    }

    @Test fun plexSearchIncludesMoviesAndShowsAcrossLibrariesAndKeepsTheServerCursor() = runTest {
        val offsets = mutableListOf<String?>()
        val http = client { request ->
            assertEquals("plex.test", request.url.host)
            assertEquals("/library/all", request.url.encodedPath)
            assertEquals("server-token", request.headers["X-Plex-Token"])
            assertNull(request.url.parameters["X-Plex-Token"])
            assertEquals("Olsen", request.url.parameters["title"])
            assertEquals("1,2", request.url.parameters["type"])
            offsets += request.headers["X-Plex-Container-Start"]
            respond(if (offsets.size == 1) """{"MediaContainer":{"totalSize":3,"Metadata":[{"ratingKey":"10","title":"Olsen","type":"movie","librarySectionID":1},{"ratingKey":"20","title":"Olsen TV","type":"show","librarySectionID":3}]}}"""
                else """{"MediaContainer":{"totalSize":3,"Metadata":[{"ratingKey":"30","title":"Olsen 4K","type":"movie","librarySectionID":2}]}}""", headers = headers)
        }
        PersonalDeviceFixture(http).use { device ->
            device.signIn(); device.preferences.setString("plex_server_url", "https://plex.test")
            device.secrets.put(IntegrationSecretKey.PLEX_ACCESS_TOKEN, "server-token")
            val plex = PlexLibraryOverlayService(http, device.preferences, device.secrets)
            val first = assertNotNull(plex.libraryQueryPage("1", null, 0, ServerLibraryQuery(text = "Olsen"), "https://plex.test"))
            assertEquals(listOf("movie", "show"), first.entries.map { it.type }); assertEquals(2, first.nextOffset)
            val next = assertNotNull(plex.libraryQueryPage("1", null, first.nextOffset!!, ServerLibraryQuery(text = "Olsen"), "https://plex.test"))
            assertEquals("Olsen 4K", next.entries.single().title); assertNull(next.nextOffset)
            assertEquals(listOf<String?>("0", "2"), offsets)
        }
    }

    @Test fun jellyfinAndEmbySearchAllUserLibrariesWithoutAParentConstraint() = runTest {
        for (provider in listOf("jellyfin", "emby")) {
            val c = ServerLibraryApiConnection(provider, "https://server.test", "https://server.test${if (provider == "emby") "/emby" else ""}", "user1", mapOf("X-Emby-Token" to "server-token"))
            val http = client { request ->
                assertEquals("server.test", request.url.host)
                assertTrue(request.url.encodedPath.endsWith("/Users/user1/Items"))
                assertEquals("server-token", request.headers["X-Emby-Token"])
                val q = request.url.parameters
                assertNull(q["ParentId"]); assertEquals("true", q["Recursive"])
                assertEquals("Movie,Series", q["IncludeItemTypes"])
                assertEquals("Olsen", q["SearchTerm"]); assertEquals("60", q["StartIndex"])
                respond("""{"Items":[{"Id":"standard","Name":"Olsen","Type":"Movie","ParentId":"movies"},{"Id":"uhd","Name":"Olsen","Type":"Movie","ParentId":"movies4k"},{"Id":"show","Name":"Olsen TV","Type":"Series","ParentId":"tv"}],"TotalRecordCount":63}""", headers = headers)
            }
            try {
                val page = RestServerLibrary(http).page(c, "movies", false, 60, ServerLibraryQuery(text = "Olsen"))
                assertEquals(listOf("standard", "uhd", "show"), page.entries.map { it.id })
                assertEquals(listOf("movie", "movie", "show"), page.entries.map { it.type })
                assertNull(page.nextOffset)
            } finally { http.close() }
        }
    }

    @Test fun browsingAndEpisodeSearchKeepTheirParentScope() = runTest {
        val http = client { request ->
            assertEquals("selected", request.url.parameters["ParentId"])
            respond("""{"Items":[],"TotalRecordCount":0}""", headers = headers)
        }
        try {
            val c = ServerLibraryApiConnection("jellyfin", "https://server.test", "https://server.test", "user1", emptyMap())
            val rest = RestServerLibrary(http)
            rest.page(c, "selected", false, 0, ServerLibraryQuery())
            rest.page(c, "selected", true, 0, ServerLibraryQuery(text = "Pilot"))
        } finally { http.close() }
    }
}
