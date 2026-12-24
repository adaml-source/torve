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

class PlexLibraryDetailInteractionTest {
    @Test fun originalPartSizeIsAvailableBeforeStartingADownload() = runTest {
        val http = HttpClient(plexMockEngine { respond(metadata.replace("\"id\":55,", "\"id\":55,\"size\":7654321000,"), headers = jsonHeaders) }) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        PersonalDeviceFixture(http).use { device ->
            device.signIn()
            assertEquals(7_654_321_000L, configured(device).libraryDetail("10")?.entry?.fileSizeBytes)
        }
    }
    @Test fun offlineDownloadUsesOriginalPartAndNeverStartsOrMutatesPlayback() = runTest {
        var calls = 0
        val http = HttpClient(plexMockEngine { request ->
            calls++
            assertEquals("/library/metadata/10", request.url.encodedPath)
            assertEquals(HttpMethod.Get, request.method)
            respond(metadata, headers = jsonHeaders)
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { device ->
            device.signIn()
            val route = assertNotNull(configured(device).libraryDownload("10", "https://plex.test"))
            assertEquals("/library/parts/55/file.mkv", Url(route.url).encodedPath)
            assertEquals("1", Url(route.url).parameters["download"])
            assertNull(Url(route.url).parameters["X-Plex-Token"])
            assertEquals("token", route.requestHeadersForPlayer()["X-Plex-Token"])
            assertEquals(1, calls)
        }
    }
    @Test fun childGuidsNeverBecomeMovieOrParentShowIdentities() = runTest {
        for (type in listOf("season", "episode", "show")) {
            val payload = metadata.replaceFirst("\"type\":\"movie\"", "\"type\":\"$type\"")
            val http = HttpClient(plexMockEngine { respond(payload, headers = jsonHeaders) }) {
                install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
            }
            PersonalDeviceFixture(http).use { device ->
                device.signIn(); val item = assertNotNull(configured(device).libraryDetail("10")?.mediaItem)
                assertEquals(com.torve.domain.model.MediaType.SERIES, item.type)
                if (type == "show") {
                    assertEquals(136400, item.tmdbId); assertEquals("tt1272878", item.imdbId)
                } else {
                    assertNull(item.tmdbId); assertNull(item.imdbId); assertTrue(item.id.startsWith("plex:"))
                }
            }
        }
    }

    @Test fun richDetailsKeepExternalIdentitiesPhotosRatingsExtrasAndSelectableTracks() = runTest {
        val http = HttpClient(plexMockEngine { request ->
            assertEquals("1", request.url.parameters["includeGuids"])
            assertEquals("1", request.url.parameters["includeExtras"])
            assertEquals("1", request.url.parameters["includeRelated"])
            respond(metadata, headers = jsonHeaders)
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { device ->
            device.signIn(); val plex = configured(device)
            val detail = assertNotNull(plex.libraryDetail("10"))
            val media = assertNotNull(detail.mediaItem)
            assertEquals("136400", media.id); assertEquals(136400, media.tmdbId); assertEquals("tt1272878", media.imdbId)
            assertEquals(6.4f, media.ratings?.imdbScore)
            assertEquals(66, media.ratings?.rtAudienceScore)
            assertNull(media.ratings?.tmdbScore)
            assertEquals(listOf("11", "12"), detail.audioOptions.map { it.id })
            assertEquals(1, detail.audioOptions.single { it.selected }.playbackIndex)
            assertEquals(listOf("21", "22", "23"), detail.subtitleOptions.map { it.id })
            assertNull(detail.subtitleOptions.last().playbackIndex)
            assertEquals("https://metadata-static.plex.tv/actor.jpg", detail.cast.single().photo?.url)
            assertTrue(assertNotNull(detail.cast.single().photo).requestHeaders().isEmpty())
            assertTrue(assertNotNull(detail.logo).requestHeaders().isEmpty())
            assertEquals(listOf("100"), detail.trailers.map { it.id })
            assertEquals("Related Movies", detail.related.single().title)
            assertEquals(listOf("40"), detail.related.single().entries.map { it.id })
            assertEquals(8.0, detail.userRating); assertTrue(detail.watched)
        }
    }

    @Test fun chosenTracksAreAppliedToPlexBeforeDirectPlaybackAndCarryNativeIndexes() = runTest {
        val calls = mutableListOf<String>()
        val http = HttpClient(plexMockEngine { request ->
            assertEquals("token", request.headers["X-Plex-Token"])
            assertNull(request.url.parameters["X-Plex-Token"])
            val path = request.url.encodedPath
            calls += "${request.method.value} $path"
            when (path) {
                "/library/metadata/10" -> respond(metadata, headers = jsonHeaders)
                "/library/parts/55" -> {
                    assertEquals(HttpMethod.Put, request.method)
                    assertEquals("12", request.url.parameters["audioStreamID"])
                    assertEquals("22", request.url.parameters["subtitleStreamID"])
                    respond("", HttpStatusCode.OK)
                }
                "/library/parts/55/file.mkv" -> respond("!", HttpStatusCode.PartialContent)
                else -> error(path)
            }
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { device ->
            device.signIn(); val route = assertNotNull(configured(device).libraryPlaybackWithTracks("10", "client", null, "12", "22"))
            assertEquals("https://plex.test/library/parts/55/file.mkv", route.url)
            assertEquals(1, route.initialAudioIndex); assertEquals(1, route.initialSubtitleIndex); assertEquals(true, route.subtitlesEnabled)
            assertEquals(listOf("GET /library/metadata/10", "PUT /library/parts/55", "GET /library/parts/55/file.mkv"), calls)
        }
    }

    @Test fun selectingAnotherVideoVersionOnlyUsesTracksFromThatVersion() = runTest {
        val secondVersion = """{"videoResolution":"1080","Part":[{"id":56,"key":"/library/parts/56/file.mkv","Stream":[{"id":31,"streamType":2,"languageCode":"spa"}]}]}"""
        val payload = metadata.replace("\"Media\":[", "\"Media\":[$secondVersion,")
        val http = HttpClient(plexMockEngine { request ->
            when (request.url.encodedPath) {
                "/library/metadata/10" -> respond(payload, headers = jsonHeaders)
                "/library/parts/56" -> {
                    assertEquals("31", request.url.parameters["audioStreamID"])
                    respond("", HttpStatusCode.OK)
                }
                "/library/parts/56/file.mkv" -> respond("!", HttpStatusCode.PartialContent)
                else -> error(request.url.encodedPath)
            }
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { device ->
            device.signIn()
            val plex = configured(device)
            val versions = assertNotNull(plex.libraryDetail("10")).versions
            val hd = versions.single { it.title.startsWith("1080p") }
            assertEquals(listOf("31"), hd.audio.map { it.id })
            assertFailsWith<IllegalStateException> { plex.libraryPlaybackWithTracks("10", "client", null, "12", null, versionId = hd.id) }
            val route = assertNotNull(plex.libraryPlaybackWithTracks("10", "client", null, "31", null, versionId = hd.id))
            assertEquals("/library/parts/56/file.mkv", Url(route.url).encodedPath)
            assertEquals(0, route.initialAudioIndex)
        }
    }

    @Test fun subtitleOffIsExplicitAndExternalSubtitlesUseServerRendering() = runTest {
        val selected = mutableListOf<String?>(); var directProbes = 0
        val http = HttpClient(plexMockEngine { request ->
            when (request.url.encodedPath) {
                "/library/metadata/10" -> respond(metadata, headers = jsonHeaders)
                "/library/parts/55" -> { selected += request.url.parameters["subtitleStreamID"]; respond("", HttpStatusCode.OK) }
                "/library/parts/55/file.mkv" -> { directProbes++; respond("!", HttpStatusCode.PartialContent) }
                else -> error(request.url.encodedPath)
            }
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { device ->
            device.signIn(); val plex = configured(device)
            val off = assertNotNull(plex.libraryPlaybackWithTracks("10", "client", null, "12", "0"))
            assertEquals(false, off.subtitlesEnabled); assertNull(off.initialSubtitleIndex)
            val external = assertNotNull(plex.libraryPlaybackWithTracks("10", "client", null, "11", "23"))
            val url = URLBuilder(external.url).build()
            assertEquals("/video/:/transcode/universal/start.m3u8", url.encodedPath)
            assertEquals("burn", url.parameters["subtitles"])
            assertEquals(false, external.subtitlesEnabled)
            assertEquals(0, external.initialAudioIndex)
            assertEquals(listOf<String?>("0", "23"), selected)
            assertEquals(1, directProbes)
        }
    }

    @Test fun staleTrackChoicesAndRejectedSelectionsNeverStartPlayback() = runTest {
        var selections = 0
        val http = HttpClient(plexMockEngine { request ->
            when (request.url.encodedPath) {
                "/library/metadata/10" -> respond(metadata, headers = jsonHeaders)
                "/library/parts/55" -> { selections++; respond("", HttpStatusCode.Unauthorized) }
                else -> error("Playback must not start after a rejected track choice")
            }
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { device ->
            device.signIn(); val plex = configured(device)
            assertFailsWith<IllegalStateException> { plex.libraryPlaybackWithTracks("10", "client", null, "999", "0") }
            assertEquals(0, selections)
            assertFailsWith<IllegalStateException> { plex.libraryPlaybackWithTracks("10", "client", null, "11", "0") }
            assertEquals(1, selections)
        }
    }

    @Test fun ratingAndWatchedActionsUseTheSelectedServerAndValidatedMetadataKey() = runTest {
        val calls = mutableListOf<String>()
        val http = HttpClient(plexMockEngine { request ->
            assertEquals("plex.test", request.url.host)
            assertEquals("token", request.headers["X-Plex-Token"])
            assertEquals("10", request.url.parameters["key"])
            assertEquals("com.plexapp.plugins.library", request.url.parameters["identifier"])
            calls += "${request.method.value} ${request.url.encodedPath} ${request.url.parameters["rating"].orEmpty()}".trim()
            respond("", HttpStatusCode.OK)
        })
        PersonalDeviceFixture(http).use { device ->
            device.signIn(); val plex = configured(device)
            assertFalse(plex.setLibraryRating("../10", 7, null)); assertFalse(plex.setLibraryRating("10", 20, null))
            assertFalse(plex.setLibraryWatched("10", true, "https://removed.test"))
            assertTrue(plex.setLibraryRating("10", 7, null)); assertTrue(plex.setLibraryRating("10", null, null))
            assertTrue(plex.setLibraryWatched("10", true, null)); assertTrue(plex.setLibraryWatched("10", false, null))
            assertEquals(listOf("PUT /:/rate 7", "PUT /:/rate 0", "GET /:/scrobble", "GET /:/unscrobble"), calls)
        }
    }

    @Test fun aPlexRatingKeyCannotBeMistakenForATmdbIdentityOrAnImdbScore() = runTest {
        val http = HttpClient(plexMockEngine {
            respond("""{"MediaContainer":{"Metadata":[{"ratingKey":"136400","type":"movie","title":"Unmatched","rating":9.2}]}}""", headers = jsonHeaders)
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { device ->
            device.signIn(); val detail = assertNotNull(configured(device).libraryDetail("136400"))
            val media = assertNotNull(detail.mediaItem)
            assertTrue(media.id.startsWith("plex:")); assertNull(media.tmdbId); assertNull(media.imdbId); assertNull(media.ratings)
            assertEquals(9.2, detail.rating)
        }
    }

    private suspend fun configured(device: PersonalDeviceFixture): PlexLibraryOverlayService {
        device.preferences.setString("plex_server_url", "https://plex.test")
        device.secrets.put(IntegrationSecretKey.PLEX_ACCESS_TOKEN, "token")
        return PlexLibraryOverlayService(device.http, device.preferences, device.secrets)
    }

    companion object {
        private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
        private val metadata = """{"MediaContainer":{"Metadata":[{"ratingKey":"10","type":"movie","title":"2 Guns","year":2013,
            "Guid":[{"id":"imdb://tt1272878"},{"id":"tmdb://136400"}],"rating":6.4,"ratingImage":"imdb://image.rating",
            "audienceRating":6.6,"audienceRatingImage":"rottentomatoes://image.rating.upright","userRating":8,"viewCount":1,
            "Role":[{"tag":"Denzel Washington","role":"Bobby","thumb":"https://metadata-static.plex.tv/actor.jpg"}],
            "Image":[{"type":"clearLogo","url":"https://metadata-static.plex.tv/logo.png"}],
            "Extras":{"Metadata":[{"ratingKey":"100","type":"clip","extraType":1,"title":"German Trailer"}]},
            "Related":{"Hub":[{"title":"Related Movies","Metadata":[{"ratingKey":"40","type":"movie","title":"Related"}]}]},
            "Media":[{"videoResolution":"4k","Part":[{"id":55,"key":"/library/parts/55/file.mkv","Stream":[
                {"id":"11","streamType":2,"displayTitle":"German DTS-HD MA 5.1","languageCode":"deu"},
                {"id":12,"streamType":2,"displayTitle":"English DCA 7.1","languageCode":"eng","selected":true},
                {"id":21,"streamType":3,"displayTitle":"German forced SRT","languageCode":"deu"},
                {"id":22,"streamType":3,"displayTitle":"English PGS","languageCode":"eng"},
                {"id":23,"streamType":3,"displayTitle":"German external SRT","key":"/library/streams/23.srt","languageCode":"deu"}
            ]}]}]}]}}"""
    }
}
