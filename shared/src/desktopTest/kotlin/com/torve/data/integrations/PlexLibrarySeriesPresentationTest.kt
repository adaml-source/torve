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

class PlexLibrarySeriesPresentationTest {
    @Test fun childQueriesUseEpisodeOrderAndPreserveSeasonArtCountsAndEpisodePreviews() = runTest {
        var calls = 0
        val http = HttpClient(plexMockEngine { request ->
            calls++; assertEquals("index:asc", request.url.parameters["sort"])
            val season = request.url.encodedPath == "/library/metadata/20/children"
            assertTrue(season || request.url.encodedPath == "/library/metadata/21/children")
            val row = if (season) """{"ratingKey":"21","type":"season","title":"Dead Lions","parentRatingKey":"20","parentTitle":"Northern Coast","index":1,"leafCount":6,"thumb":"/library/metadata/21/thumb/1"}"""
                else """{"ratingKey":"31","type":"episode","title":"Arrival","parentRatingKey":"21","parentTitle":"Dead Lions","grandparentRatingKey":"20","grandparentTitle":"Northern Coast","parentIndex":1,"index":1,"originallyAvailableAt":"2022-04-01","summary":"The team follows a new lead.","thumb":"/library/metadata/31/thumb/1"}"""
            respond("""{"MediaContainer":{"Metadata":[$row],"totalSize":1}}""", headers = headersOf(HttpHeaders.ContentType,"application/json"))
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { fixture ->
            fixture.signIn(); fixture.preferences.setString("plex_server_url", "https://plex.test"); fixture.secrets.put(IntegrationSecretKey.PLEX_ACCESS_TOKEN,"token")
            val library = PlexLibraryOverlayService(http, fixture.preferences, fixture.secrets)
            val season = library.libraryQueryPage(null,"20",0,ServerLibraryQuery(sort="index"),"https://plex.test")!!.entries.single()
            assertEquals(6,season.childCount); assertEquals("Dead Lions",season.title); assertNotNull(season.poster)
            val episode = library.libraryQueryPage(null,"21",0,ServerLibraryQuery(sort="index"),"https://plex.test")!!.entries.single()
            assertEquals(1,episode.index); assertEquals("2022-04-01",episode.premiereDate); assertEquals("The team follows a new lead.",episode.summary)
            assertEquals("20",season.showId); assertEquals("Northern Coast",season.showTitle)
            assertEquals("21",episode.parentId); assertEquals("20",episode.showEntry()?.id)
            assertEquals("Northern Coast",episode.showEntry()?.title); assertEquals("Dead Lions",episode.seasonEntry()?.title)
            assertEquals(1,episode.seasonNumber)
            val banner = URLBuilder(assertNotNull(episode.poster).url).build()
            assertEquals("/library/metadata/31/thumb/1", banner.parameters["url"])
            assertEquals("1280", banner.parameters["width"]); assertEquals("720", banner.parameters["height"])
            assertEquals(2,calls)
        }
    }
}
