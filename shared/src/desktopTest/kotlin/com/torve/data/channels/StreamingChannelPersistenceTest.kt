package com.torve.data.channels

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.torve.data.auth.AuthClient
import com.torve.data.auth.UserIdProvider
import com.torve.db.TorveDatabase
import com.torve.domain.model.ChannelContentType
import com.torve.domain.repository.DeviceLocalSettingsRepository
import com.torve.domain.repository.PlaylistEditException
import com.torve.domain.repository.VodCountryFilter
import com.torve.domain.security.SecureStorage
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.*

class StreamingChannelPersistenceTest {
    @Test fun liveOnlyUpdateSwapsChannelsWithoutTouchingVodOrFavourites() = kotlinx.coroutines.runBlocking {
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        val requests = java.util.concurrent.atomic.AtomicInteger()
        server.createContext("/live.m3u") { response ->
            val n = requests.incrementAndGet()
            val payload = (if (n == 3) "#EXTM3U" else """
                #EXTM3U
                #EXTINF:-1 group-title="DE| News",News
                https://provider.test/live/news.ts
                #EXTINF:-1 group-title="DE| Cinema",New Cinema
                https://provider.test/live/new.ts
            """.trimIndent()).toByteArray()
            response.responseHeaders.add("Content-Type", "audio/x-mpegurl")
            response.sendResponseHeaders(200, payload.size.toLong())
            response.responseBody.use { it.write(payload) }
        }
        server.start()
        try {
            fixture(truncatedVod = false).use { f ->
                f.insertM3u("""
                    #EXTM3U
                    #EXTINF:-1 group-title="DE| News",News
                    https://provider.test/live/news.ts
                    #EXTINF:-1 group-title="DE| Cinema",Removed station
                    https://provider.test/live/old.ts
                    #EXTINF:-1 group-title="DE| Movies",Sample Movie
                    https://provider.test/movie/42.mkv
                """.trimIndent())
                val q = f.database.torveQueries
                val url = "http://127.0.0.1:${server.address.port}/live.m3u"
                q.updatePlaylistConfig("Test", url, null, null, null, f.owner, "p")
                fun markDue() {
                    q.updatePlaylistEpgUrl(null, 1, f.owner, "p")
                    q.deletePreference(f.owner, "live_auto_attempt_p")
                }
                markDue()
                val news = f.repo.getChannels("p").first { it.name == "News" }
                f.repo.addFavorite(news)
                suspend fun refresh() = f.repo.refreshLiveChannelsIfDue("p", f.owner)
                suspend fun names() = f.repo.getChannels("p").map { it.name }.toSet()
                val expected = setOf("News", "New Cinema", "Sample Movie")
                assertFalse(f.repo.refreshLiveChannelsIfDue("p", "different-profile"))
                assertTrue(refresh())
                assertEquals(expected, names())
                assertEquals("News", f.repo.getFavorites().single().name)
                assertFalse(refresh())
                assertEquals(1, requests.get())
                markDue()
                assertFalse(refresh())
                markDue()
                assertFailsWith<PlaylistImportException> { refresh() }
                assertEquals(expected, names())
                assertEquals(3L, f.repo.getTotalChannelCount("p"))
                assertEquals(3, requests.get())
            }
        } finally {
            server.stop(0)
        }
    }

    @Test fun xtreamLiveSyncUsesOnlyTheLiveEndpointsAndRetainsFilms() = runTest {
        fixture(truncatedVod = true).use { f ->
            f.repo.saveXtreamPlaylistConfig("Test", "https://provider.test", "user", "password", "p")
            f.repo.refreshPlaylistCatalog("p")
            f.database.torveQueries.updatePlaylistEpgUrl(null, 1, f.owner, "p")
            f.actions.clear()
            f.repo.refreshLiveChannelsIfDue("p", f.owner)
            assertEquals(listOf("get_live_categories", "get_live_streams"), f.actions)
            assertEquals(5_003L, f.repo.getTotalChannelCount("p"))
            assertEquals(3, f.repo.getChannelsForCategory("p", "VOD: Films").size)
        }
    }

    @Test fun backgroundGuideRefreshPublishesOnlyCompleteResultsAndNeverBlocksReaders() = kotlinx.coroutines.runBlocking {
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        val requests = java.util.concurrent.atomic.AtomicInteger()
        val entered = java.util.concurrent.CountDownLatch(1)
        val resume = java.util.concurrent.CountDownLatch(1)
        val clock = java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss xx").withZone(java.time.ZoneOffset.UTC)
        val now = java.time.Instant.now()
        server.createContext("/guide.xml") { response ->
            val n = requests.incrementAndGet()
            if (n == 2) {
                entered.countDown()
                resume.await(15, java.util.concurrent.TimeUnit.SECONDS)
            }
            val xml = if (n == 3) "<tv>" else """
                <tv><channel id="localnews.de"><display-name>Local News</display-name></channel>
                <programme channel="localnews.de" start="${clock.format(now)}" stop="${clock.format(now.plusSeconds(1800))}">
                <title>News $n</title></programme></tv>
            """.trimIndent()
            val payload = xml.toByteArray()
            response.responseHeaders.add("Content-Type", "application/xml")
            response.sendResponseHeaders(200, payload.size.toLong())
            response.responseBody.use { it.write(payload) }
        }
        server.start()
        try {
            fixture(truncatedVod = false).use { f ->
                f.insertM3u("""
                    #EXTM3U
                    #EXTINF:-1 group-title="DE| News",Local News HD (720P)
                    https://provider.test/live/news.ts
                """.trimIndent())
                val q = f.database.torveQueries
                val url = "http://127.0.0.1:${server.address.port}/guide.xml"
                q.updatePlaylistEpgUrl(url, 1, f.owner, "p")
                suspend fun refresh() = f.repo.refreshEpgIfDue("p", f.owner)
                suspend fun current() = f.repo.getProgrammes("p::localnewshd720p").single().title
                fun markDue() {
                    q.deletePreference(f.owner, "epg_auto_attempt_p")
                    q.deletePreference(f.owner, "epg_complete_v2_p")
                }
                assertFalse(f.repo.refreshEpgIfDue("p", "different-profile"))
                assertTrue(refresh())
                assertEquals("News 1", current())
                assertFalse(refresh())
                assertEquals(1, requests.get())
                markDue()
                val worker = async(kotlinx.coroutines.Dispatchers.IO) { refresh() }
                assertTrue(entered.await(10, java.util.concurrent.TimeUnit.SECONDS))
                assertEquals("News 1", current())
                assertFalse(refresh())
                resume.countDown()
                assertTrue(worker.await())
                assertEquals("News 2", current())
                markDue()
                assertFailsWith<IllegalStateException> { refresh() }
                assertEquals("News 2", current())
                assertFalse(refresh())
                f.repo.refreshEpg("p")
                assertEquals("News 4", current())
                assertEquals(4, requests.get())
            }
        } finally {
            resume.countDown()
            server.stop(0)
        }
    }

    @Test fun expiredBackgroundTaskRetainsTheSavedGuide() = kotlinx.coroutines.runBlocking {
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        server.createContext("/guide.xml") { response ->
            entered.countDown()
            release.await(10, java.util.concurrent.TimeUnit.SECONDS)
            response.close()
        }
        server.start()
        try {
            fixture(truncatedVod = false).use { f ->
                f.insertM3u("#EXTM3U\n#EXTINF:-1,News\nhttps://provider.test/live/news.ts")
                val q = f.database.torveQueries
                val now = System.currentTimeMillis()
                q.updatePlaylistEpgUrl("http://127.0.0.1:${server.address.port}/guide.xml", now, f.owner, "p")
                q.setPreference(f.owner, "epg_active_generation_p", "1")
                q.insertEpgProgrammeWithDetails(f.owner, "p", 1, "p::news", "p::news", "news",
                    now, now + 3_600_000L, "Saved programme", null, null)
                val job = async(kotlinx.coroutines.Dispatchers.IO) { f.repo.refreshEpgIfDue("p", f.owner) }
                assertTrue(entered.await(10, java.util.concurrent.TimeUnit.SECONDS))
                job.cancel()
                release.countDown()
                job.join()
                assertTrue(job.isCancelled)
                assertEquals(1L, f.repo.getEpg("p").generationId)
                assertEquals("Saved programme", f.repo.getProgrammes("p::news").single().title)
                assertNull(f.repo.getEpgLoadError("p"))
            }
        } finally {
            release.countDown()
            server.stop(0)
        }
    }

    @Test fun boundedEpgSnapshotNeverMasksTheEndOfAnEveningSchedule() = runTest {
        fixture(truncatedVod = false).use { f ->
            val queries = f.database.torveQueries
            val now = System.currentTimeMillis()
            val halfHour = 1_800_000L
            f.database.transaction {
                queries.setPreference(f.owner, "epg_active_generation_p", "1")
                // 42 schedules exceed the 4,000-row snapshot partway through the final station.
                // Two variants of every station also exhaust the alias expansion budget.
                for (n in 10..51) {
                    val id = "station$n"
                    val key = xmltvSchedulePrefix("p") + id
                    for (suffix in listOf("HD", "UHD")) {
                        queries.insertEpgChannel(f.owner, "p", 1, key, "p::$id-$suffix", id, id, null, now)
                    }
                    repeat(96) { index ->
                        val start = now + index * halfHour
                        queries.insertEpgProgrammeWithDetails(f.owner, "p", 1, key, key, id, start,
                            start + halfHour, "Slot $index", null, null)
                    }
                }
            }
            val snapshot = f.repo.getEpg("p")
            assertTrue(snapshot.programmes.isNotEmpty() && snapshot.programmes.size <= 4_000)
            assertTrue(snapshot.programmesByChannelKey.values.all { it.size == 96 })
            for (n in 10..51) for (suffix in listOf("HD", "UHD")) {
                val key = "p::station$n-$suffix"
                assertEquals("Slot 95", f.repo.getProgrammes(key).lastOrNull()?.title, key)
            }
        }
    }

    @Test fun playlistEditsKeepTheExistingCatalogAndRejectAnotherPlaylistsAddress() = kotlinx.coroutines.runBlocking {
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/new.m3u") { response ->
            val payload = "#EXTM3U\n#EXTINF:-1 group-title=\"News\",Local News\nhttps://provider.test/live/news.ts".toByteArray()
            response.sendResponseHeaders(200, payload.size.toLong())
            response.responseBody.use { it.write(payload) }
        }
        server.start()
        try {
        fixture(truncatedVod = false).use { f ->
            f.insertM3u("""
                #EXTM3U
                #EXTINF:-1 group-title="News",Local News
                https://provider.test/live/news.ts
            """.trimIndent())
            f.repo.saveM3uPlaylistConfig("Other", "https://provider.test/other.m3u", id = "other")
            val edited = f.repo.editPlaylist("p", "Renamed", "http://127.0.0.1:${server.address.port}/new.m3u", null, null)
            assertTrue(edited.sourceChanged)
            assertEquals("p", edited.playlist.id)
            assertEquals("Renamed", f.repo.getPlaylists().first { it.id == "p" }.name)
            assertEquals("Local News", f.repo.getChannelsForCategory("p", "News").single().name)
            assertFailsWith<PlaylistEditException> {
                f.repo.editPlaylist("p", "Another name", "https://provider.test/other.m3u", null, null)
            }
            assertEquals(setOf("Renamed", "Other"), f.repo.getPlaylists().map { it.name }.toSet())

            val xtream = f.repo.saveXtreamPlaylistConfig("Xtream", "https://provider.test", "viewer", "saved", "x")
            val renamed = f.repo.editPlaylist(xtream.id, "Renamed Xtream", checkNotNull(xtream.server), "viewer", null)
            assertFalse(renamed.sourceChanged)
            assertEquals("saved", f.repo.getPlaylists().first { it.id == xtream.id }.password)
        }
        } finally { server.stop(0) }
    }

    @Test fun streamedCatalogPreservesEveryRowOrderingAndFirstDuplicate() = runTest {
        fixture(truncatedVod = false).use { f ->
            f.repo.saveXtreamPlaylistConfig("Test", "https://provider.test", "user", "password", "p")
            f.repo.refreshPlaylistCatalog("p")
            assertEquals(5_130L, f.repo.getTotalChannelCount("p"))
            val live = f.repo.getChannelsForCategory("p", "News")
            assertEquals(5_000, live.size)
            assertEquals("Title 0", live.first().name)
            assertEquals("Title 4999", live.last().name)
            assertEquals(130, f.repo.getChannelsForCategory("p", "VOD: Films").size)
            assertEquals(5_000L, f.database.torveQueries.getPlaylist(f.owner, "p").executeAsOne().channel_count)
        }
    }

    @Test fun truncatedAggregateDiscardsItsStagedBatchesBeforeCategoryFallback() = runTest {
        fixture(truncatedVod = true).use { f ->
            f.repo.saveXtreamPlaylistConfig("Test", "https://provider.test", "user", "password", "p")
            f.repo.refreshPlaylistCatalog("p")
            assertEquals(5_003L, f.repo.getTotalChannelCount("p"))
            assertEquals(listOf("Title 9000", "Title 9001", "Title 9002"),
                f.repo.getChannelsForCategory("p", "VOD: Films").map { it.name })
        }
    }

    @Test fun m3uSeriesLoadsNumberedEpisodesFromLocalPlaylistLinks() = runTest {
        val playlist = """
            #EXTM3U
            #EXTINF:-1 group-title="DE | Shows",Example Show S02E01 - Another Season
            https://provider.test/series/42.mkv
            #EXTINF:-1 group-title="DE | Shows",Example.Show 1x02 - Second
            https://provider.test/files/12.mp4
            #EXTINF:-1 group-title="DE | Shows",Example Show S01E01 - Pilot
            https://provider.test/series/11.mkv
            #EXTINF:-1 group-title="DE | Shows",Different Show S01E01
            https://provider.test/series/99.mkv
            #EXTINF:-1 group-title="US | Shows",Example Show S03E01
            https://provider.test/series/31.mkv
            #EXTINF:-1 group-title="DE | Shows",Unnumbered Show
            https://provider.test/series/50.mkv
        """.trimIndent()
        fixture(truncatedVod = false).use { f ->
            f.insertM3u(playlist)
            val group = f.repo.getChannelsForCategory("p", "DE | Shows")
            val selected = group.first { it.url.endsWith("/42.mkv") }
            val episodes = f.repo.getVodSeriesEpisodes(selected)
            assertEquals(listOf("11.mkv", "12.mp4", "42.mkv"), episodes.map { it.url.substringAfterLast('/') })
            assertEquals(listOf("S1E1 - Pilot", "S1E2 - Second", "S2E1 - Another Season"), episodes.map { it.tvgName })
            assertEquals(3, episodes.map { it.kodiProps["vod_episode_id"] }.distinct().size)
            val single = f.repo.getVodSeriesEpisodes(group.first { it.name == "Unnumbered Show" }).single()
            assertTrue(single.url.endsWith("/50.mkv"))
            assertFalse(single.kodiProps["vod_episode_id"].isNullOrBlank())
        }
    }

    @Test fun vodCountryFiltersRowsBeforeApplyingTheLimit() = runTest {
        val playlist = """
            #EXTM3U
            #EXTINF:-1 group-title="US | Films",Example US Film
            https://provider.test/movie/1.mkv
            #EXTINF:-1 group-title="Mixed" tvg-country="DE,AT",Example Tagged Film
            https://provider.test/movie/2.mkv
            #EXTINF:-1 group-title="DE | Films",Example German Film
            https://provider.test/movie/3.mkv
            #EXTINF:-1 group-title="DE | Films" tvg-country="US",Example Imported Film
            https://provider.test/movie/4.mkv
        """.trimIndent()
        fixture(truncatedVod = false).use { f ->
            f.insertM3u(playlist)
            val filter = VodCountryFilter(setOf("DE,AT"), setOf("DE | Films"))
            assertEquals(setOf(null, "DE,AT", "US"), f.repo.getVodCategoryTypeCounts("p").map { it.countryTag }.toSet())
            assertEquals("Example Tagged Film",
                f.repo.getVodChannelsForCountry("p", ChannelContentType.VOD_MOVIE, filter, limit = 1).single().name)
            assertEquals("Example German Film", f.repo.getVodChannelsForCountry(
                "p", ChannelContentType.VOD_MOVIE, filter, groups = listOf("DE | Films"), query = "Example", limit = 10,
            ).single().name)
        }
    }

    private fun rows(range: IntRange): String = range.joinToString(",") {
        """{"stream_id":$it,"name":"Title $it","category_id":"1"}"""
    }

    private fun fixture(truncatedVod: Boolean): Fixture {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        TorveDatabase.Schema.create(driver)
        val database = TorveDatabase(driver)
        val values = mutableMapOf<String, String>()
        val storage = object : SecureStorage {
            override suspend fun getString(key: String) = values[key]
            override suspend fun putString(key: String, value: String) { values[key] = value }
            override suspend fun remove(key: String) { values.remove(key) }
        }
        val local = object : DeviceLocalSettingsRepository {
            override suspend fun getString(key: String): String? = null
            override suspend fun setString(key: String, value: String) = Unit
            override suspend fun remove(key: String) = Unit
        }
        val actions = java.util.Collections.synchronizedList(mutableListOf<String>())
        val http = HttpClient(MockEngine { request ->
            actions += request.url.parameters["action"].orEmpty()
            val body = when (request.url.parameters["action"]) {
                "get_live_categories" -> """[{"category_id":"1","category_name":"News"}]"""
                "get_vod_categories" -> """[{"category_id":"1","category_name":"Films"}]"""
                "get_series_categories", "get_series" -> "[]"
                "get_live_streams" -> "[${rows(0..4999)},${rows(0..0)}]"
                "get_vod_streams" -> when {
                    request.url.parameters["category_id"] != null -> "[${rows(9000..9002)}]"
                    truncatedVod -> "[${rows(0..80)}" // Two batches saved before the broken response ends.
                    else -> "[${rows(0..129)}]"
                }
                else -> "{}"
            }
            respond(body)
        })
        val auth = AuthClient(local, storage, http, { "https://example.test" }, { error("Unused") })
        val ids = UserIdProvider { auth }
        val repo = ChannelRepositoryImpl(database, http, M3uParser(), EpgParser(),
            XtreamClient(http, Json { ignoreUnknownKeys = true }, streamingHttpClient = http), storage, ids, driver)
        return Fixture(driver, database, http, repo, ids.currentDataUserId(), actions)
    }

    private data class Fixture(val driver: JdbcSqliteDriver, val database: TorveDatabase,
        val http: HttpClient, val repo: ChannelRepositoryImpl, val owner: String, val actions: MutableList<String>) : AutoCloseable {
        suspend fun insertM3u(playlist: String) {
            repo.saveM3uPlaylistConfig("Test", "https://provider.test/test.m3u", id = "p")
            val channels = M3uParser().parse(playlist, "p").channels
            channels.forEachIndexed { index, channel ->
                driver.execute(null, """INSERT INTO iptv_channel
                    (user_id,playlist_id,generation_id,stable_id,sort_index,name,stream_url,group_title,tvg_country,content_type,updated_at)
                    VALUES (?, 'p', 1, ?, ?, ?, ?, ?, ?, ?, 1)""", 8) {
                    bindString(0, owner)
                    bindString(1, "source-$index")
                    bindLong(2, index.toLong())
                    bindString(3, channel.name)
                    bindString(4, channel.url)
                    bindString(5, channel.groupTitle)
                    bindString(6, channel.tvgCountry)
                    bindString(7, channel.contentType.name)
                }
            }
            database.torveQueries.setPreference(owner, "channel_active_generation_p", "1")
        }

        override fun close() { http.close(); driver.close() }
    }
}
