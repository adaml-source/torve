package com.torve.data.integrations

import com.torve.data.PersonalDeviceFixture
import com.torve.domain.integrations.IntegrationSecretKey
import com.torve.domain.model.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.*

class ServerLibraryFiltersTest {
    private val headers = headersOf(HttpHeaders.ContentType, "application/json")
    private fun kotlinx.coroutines.test.TestScope.client(handler: MockRequestHandler) = HttpClient(plexMockEngine(handler)) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
    }
    private suspend fun plex(device: PersonalDeviceFixture): PlexLibraryOverlayService {
        device.signIn(); device.preferences.setString("plex_server_url", "https://plex.test")
        device.secrets.put(IntegrationSecretKey.PLEX_ACCESS_TOKEN, "private-token")
        return PlexLibraryOverlayService(device.http, device.preferences, device.secrets)
    }
    @Test fun plexFacetsUseTheWholeSelectedLibraryAndKeepServerGenreIds() = runTest {
        val paths = mutableSetOf<String>()
        val http = client { request ->
            paths += request.url.encodedPath
            assertEquals("private-token", request.headers["X-Plex-Token"])
            assertNull(request.url.parameters["X-Plex-Token"])
            assertEquals("2", request.url.parameters["type"])
            respond(if (request.url.encodedPath.endsWith("/genre"))
                """{"MediaContainer":{"Directory":[{"key":"17","title":"Drama"},{"key":"/library/sections/4/all?genre=8","title":"Action"},{"key":"17","title":"Drama"},{"key":"https://other.test/all?genre=3","title":"Ignore"}]}}"""
                else """{"MediaContainer":{"Directory":[{"key":"2000","title":"2000"},{"key":2026,"title":"2026"},{"key":"oops"},{"key":"2000"}]}}""", headers = headers)
        }
        PersonalDeviceFixture(http).use { device ->
            val values = plex(device).libraryFilterOptions("4", "https://plex.test", "show")
            assertEquals(setOf("/library/sections/4/genre", "/library/sections/4/year"), paths)
            assertEquals(listOf(2026, 2000), values.years)
            assertEquals(listOf(ServerLibraryGenre("8", "Action"), ServerLibraryGenre("17", "Drama")), values.genres)
        }
    }
    @Test fun plexCombinesInclusiveYearsGenreSearchAndWatchStatusWithoutSubstitutingServerRating() = runTest {
        val http = client { request ->
            val q = request.url.parameters
            assertEquals("2001", q["year>"]); assertEquals("2020", q["year<"])
            assertEquals("8", q["genre"]); assertEquals("space", q["title"]); assertEquals("1", q["unwatched"])
            assertNull(q["rating>"]); assertNull(q["audienceRating>"]); assertNull(q["minImdbScore"])
            respond("""{"MediaContainer":{"totalSize":100,"Metadata":[{"ratingKey":"10","type":"movie","title":"A","rating":9.5,"ratingImage":"rottentomatoes://image.rating.ripe","audienceRating":6.5,"audienceRatingImage":"imdb://image.rating"}]}}""", headers = headers)
        }
        PersonalDeviceFixture(http).use { device ->
            val query = ServerLibraryQuery(text = "space", watched = "unwatched", filters = ServerLibraryFilters(2001, 2020, "8", 7.0))
            val page = assertNotNull(plex(device).libraryQueryPage("4", null, 0, query, "https://plex.test"))
            assertEquals(6.5f, page.entries.single().presentation?.mediaItem?.ratings?.imdbScore)
            assertTrue(page.withImdbFilter(7.0, page.entries).entries.isEmpty())
            assertEquals(1, page.nextOffset)
        }
    }
    @Test fun restFacetsAndCombinedFiltersAreScopedAndEncodedForBothProviders() = runTest {
        for (provider in listOf("jellyfin", "emby")) {
            val base = "https://server.test" + if (provider == "emby") "/emby" else ""
            val c = ServerLibraryApiConnection(provider, "https://server.test", base, "user1", mapOf("X-Emby-Token" to "private-token"))
            val http = client { request ->
                val q = request.url.parameters
                assertEquals("private-token", request.headers["X-Emby-Token"])
                if (request.url.encodedPath.endsWith("/Filters")) {
                    assertEquals("library1", q["ParentId"])
                    assertEquals("user1", q["UserId"]); assertEquals("Movie", q["IncludeItemTypes"])
                    respond("""{"Years":[2026,2001,2026],"Genres":["Drama","Action & Adventure","Drama"]}""", headers = headers)
                } else {
                    assertNull(q["ParentId"])
                    assertEquals("2001,2002,2003", q["Years"]); assertEquals("Action & Adventure", q["Genres"])
                    assertEquals("space", q["SearchTerm"]); assertEquals("true", q["IsPlayed"])
                    assertEquals("60", q["StartIndex"])
                    assertNull(q["MinCommunityRating"]); assertNull(q["MinCriticRating"])
                    respond("""{"Items":[],"TotalRecordCount":60}""", headers = headers)
                }
            }
            try {
                val rest = RestServerLibrary(http)
                val options = rest.filterOptions(c, "library1", "movie")
                assertEquals(listOf(2026, 2001), options.years)
                assertEquals(listOf("Action & Adventure", "Drama"), options.genres.map { it.title })
                rest.page(c, "library1", false, 60, ServerLibraryQuery(text = "space", watched = "watched", filters = ServerLibraryFilters(2001, 2003, "Action & Adventure", 7.0)))
            } finally { http.close() }
        }
    }
    @Test fun imdbThresholdNeverUsesTmdbOrCriticScoresAndPreservesTheRawServerCursor() {
        fun item(id: String, imdb: Float?) = ServerLibraryEntry(id, id, "movie", 2020,
            presentation = ServerLibraryPresentation(MediaItem(id, type = MediaType.MOVIE, title = id,
                rating = 9.9, ratings = MediaRatings(imdbScore = imdb, tmdbScore = 9.9f, rottenTomatoesScore = 99)), rating = 9.9))
        val rows = listOf(item("below", 6.9f), item("cutoff", 7f), item("above", 8.2f), item("missing", null), item("nan", Float.NaN), item("invalid", 11f))
        val page = ServerLibraryPage(rows, 120, 29175).withImdbFilter(7.0, rows)
        assertEquals(listOf("cutoff", "above"), page.entries.map { it.id })
        assertEquals(listOf(7f, 8.2f), page.entries.map { it.presentation?.filteredImdbScore })
        assertEquals(120, page.nextOffset); assertNull(page.totalCount)
        assertEquals(6, page.imdbChecked); assertEquals(3, page.imdbUnrated)
    }
    @Test fun invalidInputsCannotCreateUnboundedYearsOrFakeRatingThresholds() {
        assertEquals(ServerLibraryFilters(1990, 2020, "Drama", 7.5), ServerLibraryFilters(2020, 1990, " Drama ", 7.5).normalized())
        assertEquals(ServerLibraryFilters(), ServerLibraryFilters(-1, 9999, "\n", Double.NaN).normalized())
        assertEquals(3, ServerLibraryFilters(2000, 2020, "Drama", 7.0).activeCount)
    }
}
