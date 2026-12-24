package com.torve.data.integrations

import com.torve.data.PersonalDeviceFixture
import com.torve.domain.integrations.IntegrationSecretKey
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.*

class PlexLibraryPresentationTest {
    @Test fun actorQueriesRequestMoviesAndShowsWithoutFlatteningTheirEpisodes() = runTest {
        val http = HttpClient(plexMockEngine { request ->
            assertEquals("/library/all", request.url.encodedPath)
            assertEquals("123", request.url.parameters["actor"])
            assertEquals("1,2", request.url.parameters["type"])
            respond("""{"MediaContainer":{"totalSize":2,"Metadata":[{"ratingKey":"10","type":"movie","title":"Baby Driver"},
                {"ratingKey":"20","type":"show","title":"Mad Men"},{"ratingKey":"21","type":"episode","title":"Pilot"}]}}""", headers = jsonHeaders)
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { device ->
            device.signIn(); val page = assertNotNull(configured(device).libraryQueryPage(null, null, 0, ServerLibraryQuery(personId = "123"), "https://plex.test"))
            assertEquals(listOf("Baby Driver", "Mad Men"), page.entries.map { it.title })
        }
    }
    @Test fun pageCarriesArtworkAndThePlayableVersionsQualityWithoutPerTitleFetches() = runTest {
        var calls = 0
        val http = HttpClient(plexMockEngine { request ->
            calls++
            assertEquals("/library/sections/4/all", request.url.encodedPath)
            assertEquals("private-token", request.headers["X-Plex-Token"])
            assertNull(request.url.parameters["X-Plex-Token"])
            respond("""{"MediaContainer":{"totalSize":61,"Metadata":[$movie]}}""", headers = jsonHeaders)
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { device ->
            device.signIn()
            val plex = configured(device)
            val page = assertNotNull(plex.libraryPage("4", 0))
            val entry = page.entries.single()
            assertEquals(61, page.totalCount)
            assertEquals(1, page.nextOffset)
            assertEquals("4K", entry.quality)
            assertEquals(2013, entry.year)
            val poster = assertNotNull(entry.poster)
            val url = URLBuilder(poster.url).build()
            assertEquals("plex.test", url.host)
            assertEquals("/photo/:/transcode", url.encodedPath)
            assertEquals("/library/metadata/10/thumb/123", url.parameters["url"])
            assertEquals("400", url.parameters["width"])
            assertNull(url.parameters["X-Plex-Token"])
            assertEquals(mapOf("X-Plex-Token" to "private-token"), poster.requestHeaders())
            assertEquals("https://plex.test/library/metadata/10/thumb/123", poster.originalUrl)
            assertEquals("1280", URLBuilder(assertNotNull(entry.backdrop).url).build().parameters["width"])
            assertEquals(1, calls)
        }
    }

    @Test fun detailKeepsSynopsisCastAndTheSameVersionsTechnicalInformation() = runTest {
        val http = HttpClient(plexMockEngine { request ->
            assertEquals("/library/metadata/10", request.url.encodedPath)
            respond("""{"MediaContainer":{"Metadata":[$movie]}}""", headers = jsonHeaders)
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { device ->
            device.signIn()
            val detail = assertNotNull(configured(device).libraryDetail("10"))
            assertEquals("Two agents work together.", detail.summary)
            assertEquals(6_540_000L, detail.durationMs)
            assertEquals("16", detail.contentRating)
            assertEquals(6.7, detail.rating)
            assertEquals(listOf("Action", "Thriller"), detail.genres)
            assertEquals(listOf("Baltasar Kormákur"), detail.directors)
            assertEquals(listOf(PlexLibraryPerson("Denzel Washington", "Bobby Trench")), detail.cast)
            assertEquals("4K · Dolby Vision · HEVC · main 10", detail.video)
            assertEquals(listOf("English (DCA 7.1)", "Deutsch (AC3 5.1)"), detail.audioTracks)
            assertEquals(listOf("English (SRT)"), detail.subtitleTracks)
        }
    }

    @Test fun sparseMetadataDoesNotInventQualityRatingsOrStreamTracks() = runTest {
        val http = HttpClient(plexMockEngine {
            respond("""{"MediaContainer":{"Metadata":[{"ratingKey":"10","type":"movie","title":"Unknown"}]}}""", headers = jsonHeaders)
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { device ->
            device.signIn()
            val detail = assertNotNull(configured(device).libraryDetail("10"))
            assertNull(detail.entry.quality)
            assertNull(detail.entry.poster)
            assertNull(detail.rating)
            assertNull(detail.video)
            assertTrue(detail.audioTracks.isEmpty())
            assertTrue(detail.subtitleTracks.isEmpty())
        }
    }

    @Test fun externalArtworkHasNoCredentialsAndTraversalPathsAreRejected() = runTest {
        val http = HttpClient(plexMockEngine {
            respond("""{"MediaContainer":{"Metadata":[
                {"ratingKey":"1","type":"movie","thumb":"https://other.test/a.jpg","art":"//other.test/a.jpg"},
                {"ratingKey":"2","type":"movie","thumb":"/library/metadata/2/thumb/../secret","art":"/library/metadata/2/art?token=bad"},
                {"ratingKey":"3","type":"episode","grandparentThumb":"/library/metadata/99/thumb/123","Media":[{"height":1080}]}
            ]}}""", headers = jsonHeaders)
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { device ->
            device.signIn()
            val plex = configured(device)
            val entries = assertNotNull(plex.libraryPage("4", 0)).entries
            assertEquals(2, entries.size)
            assertTrue(assertNotNull(entries.first().poster).requestHeaders().isEmpty())
            assertNull(entries.first().poster?.originalUrl)
            assertNull(entries.first().backdrop)
            assertNull(entries.last().poster); assertNull(entries.last().backdrop)
            val episode = assertNotNull(plex.libraryChildren("99", 0)).entries.single()
            assertEquals("1080p", episode.quality)
            assertEquals("/library/metadata/99/thumb/123", URLBuilder(assertNotNull(episode.poster).url).build().parameters["url"])
        }
    }

    @Test fun detailAndArtworkStayOnTheSelectedServerAndRejectInvalidIds() = runTest {
        var calls = 0
        val http = HttpClient(plexMockEngine { request ->
            calls++
            assertEquals("remote.test", request.url.host)
            assertEquals("remote-token", request.headers["X-Plex-Token"])
            respond("""{"MediaContainer":{"Metadata":[$movie]}}""", headers = jsonHeaders)
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { device ->
            device.signIn()
            val plex = configured(device)
            plex.saveServer("https://remote.test", "Remote Plex", "remote-token")
            assertNull(plex.libraryDetail("../10", "https://remote.test"))
            assertNull(plex.libraryDetail("10", "https://removed.test"))
            // An endpoint returning a different title must not open that title's details.
            assertNull(plex.libraryDetail("11", "https://remote.test"))
            val detail = assertNotNull(plex.libraryDetail("10", "https://remote.test"))
            val poster = assertNotNull(detail.entry.poster)
            assertEquals("remote.test", URLBuilder(poster.url).build().host)
            assertEquals("remote-token", poster.requestHeaders()["X-Plex-Token"])
            assertEquals(2, calls)
        }
    }

    @Test fun resolutionAndHdrUseEvidenceRatherThanInferringHdrFromTenBitVideo() = runTest {
        val http = HttpClient(plexMockEngine {
            respond("""{"MediaContainer":{"Metadata":[
                {"ratingKey":"10","type":"movie","Media":[{"videoResolution":"720","videoCodec":"h264","videoProfile":"high"}]},
                {"ratingKey":"11","type":"movie","Media":[{"videoResolution":"sd"}]},
                {"ratingKey":"12","type":"movie","Media":[{"videoResolution":"4k","videoProfile":"main 10","Part":[{"Stream":[{"streamType":1,"colorTrc":"smpte2084"}]}]}]},
                {"ratingKey":"13","type":"movie","Media":[{"videoResolution":"4k","videoProfile":"main 10"}]}
            ]}}""", headers = jsonHeaders)
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { device ->
            device.signIn()
            val plex = configured(device)
            assertEquals(listOf("720p", "SD", "4K", "4K"), plex.libraryPage("4", 0)?.entries?.map { it.quality })
            assertEquals("4K · HDR10 · main 10", plex.libraryDetail("12")?.video)
            assertEquals("4K · main 10", plex.libraryDetail("13")?.video)
        }
    }

    private suspend fun configured(device: PersonalDeviceFixture): PlexLibraryOverlayService {
        device.preferences.setString("plex_server_url", "https://plex.test")
        device.secrets.put(IntegrationSecretKey.PLEX_ACCESS_TOKEN, "private-token")
        return PlexLibraryOverlayService(device.http, device.preferences, device.secrets)
    }

    companion object {
        private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
        private val movie = """{"ratingKey":"10","title":"2 Guns","type":"movie","year":2013,
            "thumb":"/library/metadata/10/thumb/123","art":"/library/metadata/10/art/456",
            "summary":"Two agents work together.","duration":6540000,"contentRating":"16","rating":6.7,
            "Genre":[{"tag":"Action"},{"tag":"Thriller"}],"Director":[{"tag":"Baltasar Kormákur"}],
            "Role":[{"tag":"Denzel Washington","role":"Bobby Trench"}],
            "Media":[
                {"videoResolution":"1080","Part":[{"key":"https://external.test/file.mkv"}]},
                {"videoResolution":"4k","videoCodec":"hevc","videoProfile":"main 10","Part":[{"key":"/library/parts/55/file.mkv",
                    "Stream":[{"streamType":1,"DOVIPresent":true},
                        {"streamType":2,"displayTitle":"English (DCA 7.1)"},{"streamType":2,"displayTitle":"Deutsch (AC3 5.1)"},
                        {"streamType":3,"displayTitle":"English (SRT)"}]}]}
            ]}"""
    }
}
