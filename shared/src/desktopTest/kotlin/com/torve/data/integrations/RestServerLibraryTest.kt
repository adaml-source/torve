package com.torve.data.integrations

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

class RestServerLibraryTest {
    @Test fun alternateVersionUsesItsOwnTrackIndexesOnJellyfinAndEmby() = runTest {
        val item = """{"Id":"movie1","Name":"Film","Type":"Movie","MediaSources":[
            {"Id":"main","MediaStreams":[{"Index":0,"Type":"Video","Width":3840},{"Index":1,"Type":"Audio"}]},
            {"Id":"alternate","MediaStreams":[{"Index":0,"Type":"Video","Width":1920},{"Index":4,"Type":"Audio","Language":"spa"}]}]}"""
        for (provider in listOf("jellyfin", "emby")) {
            val c = context(provider)
            val http = client { request ->
                if (request.method == HttpMethod.Post) {
                    assertEquals("alternate", request.url.parameters["MediaSourceId"])
                    assertEquals("4", request.url.parameters["AudioStreamIndex"])
                    respond("""{"MediaSources":[{"Id":"main","SupportsDirectPlay":true},{"Id":"alternate","SupportsDirectPlay":true}]}""", headers = headers)
                } else respond(item, headers = headers)
            }
            try {
                val library = RestServerLibrary(http)
                val server = ServerLibraryConnection(provider, c.serverUrl, "Server")
                val title = ServerLibraryTitle(server, library.detail(c, "movie1"))
                val hd = requireNotNull(title.preferredVersion(com.torve.domain.model.WatchNowQuality(1080)))
                assertEquals("main", title.preferredVersion(com.torve.domain.model.WatchNowQuality(2160))?.id)
                assertEquals(null, title.preferredVersion(com.torve.domain.model.WatchNowQuality()))
                assertEquals("1080p", hd.title)
                assertEquals("4", hd.audio.single().id)
                assertFailsWith<IllegalStateException> { library.playback(c, server, "movie1", "1", null, hd.id) }
                val route = library.playback(c, server, "movie1", "4", null, hd.id)
                assertEquals("alternate", Url(route.url).parameters["MediaSourceId"])
                assertEquals(0, route.initialAudioIndex)
            } finally { http.close() }
        }
    }
    @Test fun downloadSizeUsesTheOriginalMediaSourceForJellyfinAndEmby() = runTest {
        for (provider in listOf("jellyfin", "emby")) {
            val http = client { respond("""{"Id":"movie1","Name":"Film","Type":"Movie","MediaSources":[{"Id":"original","Size":6500000000},{"Id":"alternate","Size":1000000000}]}""", headers = headers) }
            try { assertEquals(6_500_000_000L, RestServerLibrary(http).detail(context(provider), "movie1").entry.fileSizeBytes) }
            finally { http.close() }
        }
    }
    @Test fun downloadsUseTheAuthenticatedFileEndpointWithoutStartingPlayback() = runTest {
        for (provider in listOf("jellyfin", "emby")) {
            var calls = 0
            val http = client { request ->
                calls++
                assertEquals("private-token", request.headers["X-Emby-Token"])
                respond("""{"Id":"episode1","Name":"Pilot","Type":"Episode","SeriesId":"show1","ParentIndexNumber":1,"IndexNumber":1}""", headers = headers)
            }
            try {
                val route = RestServerLibrary(http).download(context(provider), ServerLibraryConnection(provider, "https://server.test", "Server"), "episode1")
                assertTrue(route.url.endsWith("/Items/episode1/Download"))
                assertFalse(route.url.contains("private-token"))
                assertEquals("private-token", route.requestHeadersForPlayer()["X-Emby-Token"])
                assertEquals(1, calls)
            } finally { http.close() }
        }
    }
    @Test fun downloadsRejectUnavailableFilesAndExplicitServerRestrictions() = runTest {
        for (body in listOf("""{"Id":"e1","Name":"Pilot","Type":"Episode","IsMissing":true}""",
            """{"Id":"e1","Name":"Pilot","Type":"Episode","CanDownload":false}""")) {
            val http = client { respond(body, headers = headers) }
            try { assertFailsWith<IllegalStateException> { RestServerLibrary(http).download(context("jellyfin"), ServerLibraryConnection("jellyfin", "https://server.test", "Server"), "e1") } }
            finally { http.close() }
        }
    }
    private val headers = headersOf(HttpHeaders.ContentType, "application/json")
    private fun context(provider: String) = ServerLibraryApiConnection(provider, "https://server.test", "https://server.test${if (provider == "emby") "/emby" else ""}", "user1", mapOf("X-Emby-Token" to "private-token"))
    private fun client(handler: MockRequestHandler) = HttpClient(MockEngine(handler)) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
    @Test fun actorQueriesUseUniformMovieAndSeriesCreditsForBothServices() = runTest {
        for (provider in listOf("jellyfin", "emby")) {
            val http = client { request ->
                assertEquals("Movie,Series", request.url.parameters["IncludeItemTypes"])
                assertEquals("person1", request.url.parameters["PersonIds"])
                respond("""{"Items":[{"Id":"movie1","Name":"Dune","Type":"Movie"},{"Id":"show1","Name":"Euphoria","Type":"Series"}],"TotalRecordCount":2}""", headers = headers)
            }
            try { assertEquals(listOf("movie", "show"), RestServerLibrary(http).page(context(provider), null, false, 0, ServerLibraryQuery(personId = "person1")).entries.map { it.type }) }
            finally { http.close() }
        }
    }
    @Test fun episodeBannersUseTheEpisodeThumbnailAtTvResolution() = runTest {
        val http = client { respond("""{"Id":"episode1","Name":"Pilot","Type":"Episode","ImageTags":{"Primary":"episode-scene"},"BackdropImageTags":["show-backdrop"]}""", headers = headers) }
        try {
            for (provider in listOf("jellyfin", "emby")) {
                val episode = RestServerLibrary(http).detail(context(provider), "episode1").entry
                val banner = Url(assertNotNull(episode.poster).url)
                assertTrue(banner.encodedPath.endsWith("/Items/episode1/Images/Primary"))
                assertEquals("1280", banner.parameters["maxWidth"])
            }
        } finally { http.close() }
    }

    @Test fun searchSortFiltersAndPagingRunOnTheSelectedServerForBothServices() = runTest {
        for (provider in listOf("jellyfin", "emby")) {
            var calls = 0
            val c = context(provider)
            val http = client { request ->
                calls++; assertEquals("${Url(c.apiBase).encodedPath}/Users/user1/Items", request.url.encodedPath)
                assertEquals("private-token", request.headers["X-Emby-Token"])
                val query = request.url.parameters
                assertEquals("60", query["StartIndex"]); assertEquals("60", query["Limit"])
                assertEquals("library1", query["ParentId"]); assertEquals("true", query["Recursive"])
                assertEquals("Hidden movie", query["SearchTerm"]); assertEquals("person1", query["PersonIds"])
                assertEquals("Movie", query["IncludeItemTypes"]); assertEquals("false", query["IsPlayed"])
                assertEquals("CommunityRating", query["SortBy"]); assertEquals("Descending", query["SortOrder"])
                respond("""{"Items":[$movie],"TotalRecordCount":62}""", headers = headers)
            }
            try {
                val result = RestServerLibrary(http).page(c, "library1", false, 60, ServerLibraryQuery(" Hidden movie ", "rating", "unwatched", "movie", "person1"))
                assertEquals(61, result.nextOffset); assertEquals(62, result.totalCount)
                assertEquals("4K", result.entries.single().quality); assertTrue(result.entries.single().watched)
                assertEquals(1, calls) // No per-poster detail/enrichment requests.
            } finally { http.close() }
        }
    }
    @Test fun detailUsesNativePeoplePhotosStreamsAndVerifiedExternalIds() = runTest {
        val http = client { respond(movie, headers = headers) }
        try { for (provider in listOf("jellyfin", "emby")) {
            val d = RestServerLibrary(http).detail(context(provider), "movie1")
            assertEquals("Actor", d.cast.single().name); assertEquals("person1", d.cast.single().id)
            assertEquals("private-token", d.cast.single().photo?.requestHeaders()?.get("X-Emby-Token"))
            assertFalse(d.cast.single().photo!!.url.contains("private-token"))
            assertEquals(listOf("1", "2"), d.audioOptions.map { it.id }); assertEquals(1, d.audioOptions.single { it.selected }.playbackIndex)
            assertEquals("0", d.subtitleOptions.single { it.selected }.id); assertEquals(0, d.subtitleOptions.first().playbackIndex)
            assertNull(d.subtitleOptions.last().playbackIndex)
            assertEquals(136400, d.mediaItem?.tmdbId); assertEquals("tt1272878", d.mediaItem?.imdbId)
            assertNull(d.mediaItem?.ratings); assertFalse(d.supportsServerRating)
            assertEquals("abcdefghijk", d.trailers.single().videoKey)
            assertEquals(6_540_000L, d.durationMs)
        } } finally { http.close() }
    }
    @Test fun subtitleIndexZeroIsARealTrackAndOffIsSeparate() = runTest {
        for (provider in listOf("jellyfin", "emby")) for (subtitle in listOf("0", "off")) {
            var prepared = false
            val http = client { request ->
                if (request.url.encodedPath.endsWith("/PlaybackInfo")) {
                    prepared = true
                    val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                    assertEquals(2, body.getValue("AudioStreamIndex").jsonPrimitive.int)
                    assertEquals(if (subtitle == "off") -1 else 0, body.getValue("SubtitleStreamIndex").jsonPrimitive.int)
                    respond("""{"PlaySessionId":"session1","MediaSources":[{"Id":"source1","SupportsDirectPlay":true}]}""", headers = headers)
                } else respond(movie, headers = headers)
            }
            try {
                val route = RestServerLibrary(http).playback(context(provider), ServerLibraryConnection(provider, "https://server.test", "Home"), "movie1", "2", subtitle)
                assertTrue(prepared); assertEquals(1, route.initialAudioIndex)
                assertEquals(subtitle != "off", route.subtitlesEnabled)
                assertEquals(if (subtitle == "off") null else 0, route.initialSubtitleIndex)
                assertFalse(route.url.contains("private-token")); assertEquals("private-token", route.requestHeadersForPlayer()["X-Emby-Token"])
            } finally { http.close() }
        }
    }
    @Test fun externalSubtitleRequiresNegotiationAndDoesNotLeakTheTokenInPlaybackUrl() = runTest {
        val http = client { request ->
            if (request.url.encodedPath.endsWith("/PlaybackInfo")) {
                val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                assertFalse(body.getValue("EnableDirectPlay").jsonPrimitive.boolean)
                respond("""{"MediaSources":[{"Id":"source1","TranscodingUrl":"/videos/movie1/master.m3u8?api_key=private-token"}]}""", headers = headers)
            } else respond(movie, headers = headers)
        }
        try {
            val route = RestServerLibrary(http).playback(context("jellyfin"), ServerLibraryConnection("jellyfin", "https://server.test", "Home"), "movie1", "2", "4")
            assertFalse(route.url.contains("private-token")); assertEquals("4", Url(route.url).parameters["SubtitleStreamIndex"])
            assertEquals("Encode", Url(route.url).parameters["SubtitleMethod"]); assertEquals(false, route.subtitlesEnabled)
        } finally { http.close() }
    }
    @Test fun staleTrackOrChangedVideoVersionCannotSilentlyPlayAnotherSelection() = runTest {
        var calls = 0
        val http = client { request -> calls++
            if (request.url.encodedPath.endsWith("/PlaybackInfo")) respond("""{"MediaSources":[{"Id":"other","SupportsDirectPlay":true}]}""", headers = headers)
            else respond(movie, headers = headers)
        }
        try {
            val service = RestServerLibrary(http); val c = context("emby"); val connection = ServerLibraryConnection("emby", c.serverUrl, "Home")
            assertFailsWith<IllegalStateException> { service.playback(c, connection, "movie1", "99", "off") }; assertEquals(1, calls)
            assertFailsWith<IllegalStateException> { service.playback(c, connection, "movie1", "2", "off") }
        } finally { http.close() }
    }
    @Test fun episodeProviderIdsNeverBecomeAParentMovieIdentity() = runTest {
        val http = client { respond(movie.replace("\"Type\":\"Movie\"", "\"Type\":\"Episode\""), headers = headers) }
        try {
            val media = RestServerLibrary(http).detail(context("emby"), "movie1").mediaItem!!
            assertNull(media.tmdbId); assertNull(media.imdbId); assertTrue(media.id.startsWith("emby:"))
        } finally { http.close() }
    }
    @Test fun seasonsAndEpisodesCarryCountsDatesAndSummariesWithoutPerRowRequests() = runTest {
        for (provider in listOf("jellyfin", "emby")) {
            var calls = 0
            val http = client { request ->
                calls++; assertEquals("false", request.url.parameters["Recursive"])
                assertEquals("ParentIndexNumber,IndexNumber,SortName", request.url.parameters["SortBy"])
                assertTrue(request.url.parameters["Fields"].orEmpty().contains("Overview"))
                val row = if (request.url.parameters["ParentId"] == "show1")
                    """{"Id":"season1","Name":"Dead Lions","Type":"Season","SeriesId":"show1","SeriesName":"Northern Coast","ParentId":"show1","IndexNumber":1,"ChildCount":6,"ImageTags":{"Primary":"season-poster"}}"""
                else """{"Id":"episode1","Name":"Arrival","Type":"Episode","SeriesId":"show1","SeriesName":"Northern Coast","SeasonId":"season1","SeasonName":"Dead Lions","ParentIndexNumber":1,"IndexNumber":1,"PremiereDate":"2022-04-01T00:00:00Z","Overview":"The team follows a new lead.","ImageTags":{"Primary":"episode-still"}}"""
                respond("""{"Items":[$row],"TotalRecordCount":1}""", headers = headers)
            }
            try {
                val library = RestServerLibrary(http); val c = context(provider)
                val season = library.page(c, "show1", true, 0, ServerLibraryQuery(sort = "index")).entries.single()
                assertEquals("Dead Lions", season.title); assertEquals(6, season.childCount); assertNotNull(season.poster)
                val episode = library.page(c, season.id, true, 0, ServerLibraryQuery(sort = "index")).entries.single()
                assertEquals(1, episode.index); assertEquals("2022-04-01", episode.premiereDate)
                assertEquals("The team follows a new lead.", episode.summary); assertNotNull(episode.poster)
                assertEquals("show1", season.showEntry()?.id); assertEquals("Northern Coast", season.showTitle)
                assertEquals("season1", episode.parentId); assertEquals("Dead Lions", episode.seasonEntry()?.title)
                assertEquals("Northern Coast", episode.showEntry()?.title); assertEquals(1, episode.seasonNumber)
                assertEquals(2, calls)
            } finally { http.close() }
        }
    }
    companion object {
        private val movie = """{"Id":"movie1","Name":"2 Guns","Type":"Movie","ProductionYear":2013,"Overview":"Two agents.",
            "RunTimeTicks":65400000000,"CommunityRating":6.7,"ImageTags":{"Primary":"poster","Logo":"logo"},"BackdropImageTags":["art"],
            "ProviderIds":{"Tmdb":"136400","Imdb":"tt1272878"},"People":[{"Id":"person1","Name":"Actor","Role":"Bobby","Type":"Actor","PrimaryImageTag":"photo"}],
            "UserData":{"Played":true},"RemoteTrailers":[{"Url":"https://www.youtube.com/watch?v=abcdefghijk"}],
            "MediaSources":[{"Id":"source1","DefaultAudioStreamIndex":2,"DefaultSubtitleStreamIndex":0,"MediaStreams":[
              {"Index":0,"Type":"Subtitle","Language":"eng","Codec":"srt"},{"Index":1,"Type":"Audio","Language":"ger","Codec":"aac"},
              {"Index":2,"Type":"Audio","Language":"eng","Codec":"aac"},{"Index":3,"Type":"Video","Width":3840,"Height":2160,"Codec":"hevc"},
              {"Index":4,"Type":"Subtitle","Language":"ger","Codec":"srt","IsExternal":true}]}]}"""
    }
}
