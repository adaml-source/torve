package com.torve.data.usenet

import com.torve.data.addon.isUsenetStream
import com.torve.data.panda.NzbIndexerRow
import com.torve.domain.model.MediaType
import com.torve.domain.model.StreamPreferences
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlin.test.*

class ConfiguredUsenetSourcesTest {
    @Test fun indexerOnlyDiscoveryAndSelectedReleaseUseSeparateCredentials() = runTest {
        var requests = 0
        var opened = 0
        var enabled = false
        var present = true
        val client = HttpClient(MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                requests++
                assertEquals("first.example", request.url.host)
                assertFalse(request.url.toString().contains("login-password"))
                respond(rss())
            }
        }))
        try {
            fun settings() = UsenetSourceConfiguration("alice", enabled, if (present) rows.take(1) else emptyList(), "none", "")
            val sources = IndexedUsenetSources(NewznabClient(client), playback = { config, _, url, checkOwner ->
                checkOwner()
                assertEquals("login-password", config.newsServer?.password)
                assertTrue(url.contains("first.example"))
                opened++
                com.torve.domain.model.ResolvedStream("http://127.0.0.1:1234/fixture.mp4")
            }, readSettings = { settings() }, currentOwner = { "alice" }, showDisabledHint = true,
                playbackSettings = { UsenetSourceConfiguration("alice", enabled, settings().indexers, "none", "",
                    NewsServerSettings("news.example", 563, true, "login", "login-password", 3)) })
            suspend fun search() = sources.search(MediaType.MOVIE, "tt1234567", null, null, StreamPreferences(cachedOnly = true))
            assertTrue(search().sourceErrors.single().contains("off"))
            assertEquals(0, requests)
            enabled = true
            val stream = search().streams.single()
            assertEquals(1, requests)
            assertFalse(stream.isCached)
            assertEquals(0, opened)
            assertTrue(sources.resolve(stream).url.endsWith("fixture.mp4"))
            assertEquals(1, opened)
            present = false
            assertFailsWith<IllegalStateException> { sources.resolve(stream) }
            assertEquals(1, opened)
        } finally { client.close() }
    }

    @Test fun titleFallbackRetainsEpisodeAndImdbContradictionChecks() = runTest {
        val requests = mutableListOf<Url>()
        val client = HttpClient(MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                requests += request.url
                if (request.url.parameters["q"] == null) respond("<rss><channel/></rss>")
                else {
                    assertEquals("Slow Horses", request.url.parameters["q"])
                    assertEquals("6", request.url.parameters["season"])
                    assertEquals("3", request.url.parameters["ep"])
                    respond(rss("Slow.Horses.S06E03.GERMAN.1080p", "right") +
                        rss("Slow.Horses.S06E04.GERMAN.1080p", "wrong-episode") +
                        rss("Other.Show.S06E03.GERMAN.1080p", "wrong-show").replace("</item>",
                            """<newznab:attr name="imdb" value="7654321"/></item>"""))
                }
            }
        }))
        try {
            val provider = ConfiguredUsenetSources(NewznabClient(client), TorBoxUsenetClient(client),
                { config(rows.take(1)) }, { "alice" })
            val result = provider.search(MediaType.SERIES, "tt5875444", 6, 3, StreamPreferences(), title = "Slow Horses")
            assertEquals(2, requests.size)
            assertEquals("Slow.Horses.S06E03.GERMAN.1080p", result.streams.single().fileName)
            assertEquals(ConfiguredNzbSource("alice", "https://first.example", 6, 3), result.streams.single().configuredNzb)
        } finally { client.close() }
    }

    @Test fun connectionQuotaFailureExplainsTheProblemWithoutReenteringCredentials() = runTest {
        val client = HttpClient(MockEngine { error("A rate-limited connection must not start an indexer request") })
        try {
            val provider = ConfiguredUsenetSources(NewznabClient(client), TorBoxUsenetClient(client),
                { throw com.torve.data.panda.PandaApiException("rate_limited", "Too many secret reads", 429) }, { "alice" })
            val result = provider.search(MediaType.SERIES, "tt1234567", 3, 2, StreamPreferences())
            assertTrue(result.streams.isEmpty())
            assertEquals(listOf("Saved Usenet connections are temporarily rate-limited. Try again later."), result.sourceErrors)
        } finally { client.close() }
    }
    private val rows = listOf(NzbIndexerRow("custom", "https://first.example", "first-key"),
        NzbIndexerRow("custom", "https://videothek.example/api", "second-key"))
    private fun config(indexers: List<NzbIndexerRow> = rows, owner: String = "alice") =
        UsenetSourceConfiguration(owner, true, indexers, "torbox", "torbox-key")
    private fun rss(title: String = "Movie.2026.1080p.WEB-DL", id: String = "one") =
        """<rss><channel><item><title>$title</title><guid>$id</guid><link>/details/$id</link><enclosure url="/api?t=get&amp;id=$id" length="1000000"/></item></channel></rss>"""

    @Test fun bothIndexersAreQueriedWithoutAnExtensionEvenWhenTheFirstHasResults() = runTest {
        val requests = mutableListOf<Url>()
        val client = HttpClient(MockEngine(MockEngineConfig().apply { dispatcher = StandardTestDispatcher(testScheduler); addHandler { request ->
            requests += request.url
            assertEquals(NewznabClient.USER_AGENT, request.headers[HttpHeaders.UserAgent])
            assertEquals("movie", request.url.parameters["t"])
            assertEquals("1234567", request.url.parameters["imdbid"])
            assertEquals(if (request.url.host == "first.example") "first-key" else "second-key", request.url.parameters["apikey"])
            respond(rss())
        } }))
        try {
            val provider = ConfiguredUsenetSources(NewznabClient(client), TorBoxUsenetClient(client), { config() }, { "alice" })
            val result = provider.search(MediaType.MOVIE, "tt1234567", null, null, StreamPreferences())
            assertEquals(setOf("first.example", "videothek.example"), requests.map { it.host }.toSet())
            assertTrue(requests.all { it.encodedPath == "/api" }, "Never append /api twice")
            assertEquals(2, result.streams.size, "Source errors: ${result.sourceErrors}")
            assertTrue(result.streams.all { it.isUsenetStream() && it.configuredNzb != null && !it.isCached })
            assertTrue(result.streams.all { Url(it.directUrl!!).parameters["apikey"]?.isNotBlank() == true })
        } finally { client.close() }
    }

    @Test fun deniedFirstIndexerDoesNotHideTheSecondOrLeakItsKey() = runTest {
        val client = HttpClient(MockEngine(MockEngineConfig().apply { dispatcher = StandardTestDispatcher(testScheduler); addHandler { request ->
            if (request.url.host == "first.example") respond("denied", HttpStatusCode.Forbidden) else respond(rss())
        } }))
        try {
            val provider = ConfiguredUsenetSources(NewznabClient(client), TorBoxUsenetClient(client), { config() }, { "alice" })
            val result = provider.search(MediaType.MOVIE, "tt1234567", null, null, StreamPreferences())
            assertEquals(1, result.streams.size)
            assertEquals("videothek.example", result.streams.single().source)
            assertTrue(result.providerStats.single { it.provider == "first.example" }.failed)
            assertTrue(result.sourceErrors.single().contains("allowed tools"))
            assertFalse(result.sourceErrors.joinToString().contains("first-key"))
        } finally { client.close() }
    }

    @Test fun timeoutIsIsolatedAndProfileChangesCancelTheLookup() = runTest {
        var owner = "alice"
        val client = HttpClient(MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                if (request.url.host == "first.example") awaitCancellation()
                respond(rss())
            }
        }))
        try {
            val provider = ConfiguredUsenetSources(NewznabClient(client), TorBoxUsenetClient(client), { config() }, { owner })
            val result = provider.search(MediaType.MOVIE, "tt1234567", null, null, StreamPreferences())
            assertEquals(1, result.streams.size)
            assertEquals(12_000L, testScheduler.currentTime)
            owner = "bob"
            assertFailsWith<IllegalStateException> { provider.resolve(result.streams.single()) }
            assertFailsWith<CancellationException> {
                provider.search(MediaType.MOVIE, "tt1234567", null, null, StreamPreferences())
            }
        } finally { client.close() }
    }

    @Test fun episodeLookupRejectsWrongEpisodesAndUploadsOnlyTheSelectedNzb() = runTest {
        var uploads = 0
        val calls = mutableListOf<String>()
        val client = HttpClient(MockEngine(MockEngineConfig().apply { dispatcher = StandardTestDispatcher(testScheduler); addHandler { request ->
            calls += request.url.host + request.url.encodedPath
            when {
                request.url.host == "videothek.example" && request.url.parameters["t"] == "tvsearch" -> {
                    assertEquals("2", request.url.parameters["season"])
                    assertEquals("3", request.url.parameters["ep"])
                    respond(rss("Show.S02E03.1080p") + rss("Show.S02E04.1080p", "wrong"))
                }
                request.url.host == "videothek.example" -> {
                    assertEquals("get", request.url.parameters["t"])
                    assertEquals(NewznabClient.USER_AGENT, request.headers[HttpHeaders.UserAgent])
                    respond("<?xml version=\"1.0\"?><nzb xmlns=\"http://www.newzbin.com/DTD/2003/nzb\"><file/></nzb>")
                }
                request.url.encodedPath.endsWith("createusenetdownload") -> {
                    uploads++
                    assertEquals("Bearer torbox-key", request.headers[HttpHeaders.Authorization])
                    respond("""{"success":true,"data":{"usenetdownload_id":42}}""")
                }
                request.url.encodedPath.endsWith("mylist") -> respond("""{"data":[{"id":41,"download_state":"failed"},{"id":42,"download_state":"completed","progress":100,"files":[{"id":1,"name":"Show.S02E04.mkv","size":9000},{"id":2,"name":"Show.S02E03.mkv","size":1000}]}]}""")
                request.url.encodedPath.endsWith("requestdl") -> {
                    assertEquals("2", request.url.parameters["file_id"])
                    respond("""{"data":{"data":"https://cdn.example/episode.mkv"}}""")
                }
                else -> error("Unexpected request")
            }
        } }))
        try {
            val provider = ConfiguredUsenetSources(NewznabClient(client), TorBoxUsenetClient(client), { config(rows.takeLast(1)) }, { "alice" })
            val result = provider.search(MediaType.SERIES, "tt1234567", 2, 3, StreamPreferences())
            assertEquals(1, result.streams.size, "Source errors: ${result.sourceErrors}")
            assertEquals(0, uploads, "Browsing must never start downloads")
            assertEquals("https://cdn.example/episode.mkv", provider.resolve(result.streams.single()).url)
            assertEquals(1, uploads)
        } finally { client.close() }
    }

    @Test fun xmlPermissionErrorIsNeverUploadedAsAnNzb() = runTest {
        val hosts = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            hosts += request.url.host
            respond("""<error code="100" description="Tool not approved"/>""")
        })
        try {
            val result = TorBoxUsenetClient(client).resolve("https://videothek.example/api?t=get", "torbox-key") {}
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull()?.message?.contains("Tool not approved") == true)
            assertEquals(listOf("videothek.example"), hosts)
        } finally { client.close() }
    }

    @Test fun profileChangeWhileFetchingNzbStopsBeforeTorBoxUpload() = runTest {
        var owner = "alice"
        var uploads = 0
        val client = HttpClient(MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                when {
                    request.url.parameters["t"] == "movie" -> respond(rss())
                    request.url.host == "first.example" -> {
                        owner = "bob"
                        respond("<nzb><file/></nzb>")
                    }
                    else -> { uploads++; error("Must not upload after a profile change") }
                }
            }
        }))
        try {
            val provider = ConfiguredUsenetSources(NewznabClient(client), TorBoxUsenetClient(client),
                { config(rows.take(1)) }, { owner })
            val stream = provider.search(MediaType.MOVIE, "tt1234567", null, null, StreamPreferences()).streams.single()
            assertFailsWith<CancellationException> { provider.resolve(stream) }
            assertEquals(0, uploads)
        } finally { client.close() }
    }
}
