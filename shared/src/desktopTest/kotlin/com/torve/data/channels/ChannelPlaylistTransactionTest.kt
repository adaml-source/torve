package com.torve.data.channels

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.sun.net.httpserver.HttpServer
import com.torve.data.auth.AuthClient
import com.torve.data.auth.UserIdProvider
import com.torve.db.TorveDatabase
import com.torve.domain.model.stableChannelId
import com.torve.domain.repository.DeviceLocalSettingsRepository
import com.torve.domain.repository.PlaylistAddProgress
import com.torve.domain.security.SecureStorage
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ChannelPlaylistTransactionTest {
    @Test
    fun validateBeforePublishingAndReopenFromDisk() = runBlocking {
        val body = AtomicReference("not a playlist")
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/feed") { request ->
            val bytes = body.get().encodeToByteArray()
            request.sendResponseHeaders(if (bytes.isEmpty()) 404 else 200, bytes.size.toLong())
            request.responseBody.use { it.write(bytes) }
        }
        server.start()
        val url = "http://127.0.0.1:${server.address.port}/feed"
        val file = Files.createTempFile("channel-import-", ".db")
        val client = HttpClient(MockEngine { error("Unexpected account request") })
        val settings = object : SecureStorage, DeviceLocalSettingsRepository {
            override suspend fun putString(key: String, value: String) = Unit
            override suspend fun getString(key: String): String? = null
            override suspend fun setString(key: String, value: String) = Unit
            override suspend fun remove(key: String) = Unit
        }
        val auth = AuthClient(settings, settings, client, { error("Unexpected account lookup") }, { error("Unexpected registration") })
        var profile = "default"
        val user = UserIdProvider({ profile }) { auth }
        fun repository(driver: JdbcSqliteDriver) = ChannelRepositoryImpl(
            TorveDatabase(driver), client, M3uParser(), EpgParser(), XtreamClient(client, Json),
            settings, user, driver,
        )
        val feed = "#EXTM3U\n#EXTINF:-1,West\nhttps://unit.invalid/live0.ts?channel=1&token=TEMP\n" +
            "#EXTINF:-1,East\nhttps://unit.invalid/live0.ts?channel=2\n#EXTINF:-1,Plain\nhttps://unit.invalid/live1.ts"
        val labels = listOf("West", "East", "Plain")
        val jdbc = "jdbc:sqlite:${file.toAbsolutePath()}"
        try {
            withTimeout(30_000) {
                val driver = JdbcSqliteDriver(jdbc)
                try {
                    TorveDatabase.Schema.create(driver)
                    val repo = repository(driver)
                    assertFailsWith<PlaylistImportException> { repo.addPlaylist("A", url, id = "A") }
                    assertTrue(repo.getPlaylists().isEmpty())
                    body.set("#EXTM3U" + "\n# comment".repeat(50_000))
                    assertTrue(assertFailsWith<PlaylistImportException> { repo.addPlaylist("A", url, id = "A") }.tooLarge)
                    assertTrue(repo.getPlaylists().isEmpty())
                    body.set(feed)
                    assertEquals(3, repo.addPlaylist("A", url, id = "A").channelCount)
                    val first = repo.getChannels("A")
                    assertEquals(labels, first.map { it.name })
                    repo.addFavorite(first.first())
                    repo.recordChannelViewed(first.first())
                    body.set(feed.replace("TEMP", "NEXT"))
                    repo.refreshPlaylistCatalog("A")
                    assertEquals(first.map(::stableChannelId), repo.getChannels("A").map(::stableChannelId))
                    body.set(feed + "\n#EXTINF:-1,Incomplete")
                    assertFailsWith<PlaylistImportException> { repo.refreshPlaylistCatalog("A") }
                    body.set("")
                    assertFailsWith<IllegalStateException> { repo.refreshPlaylistCatalog("A") }
                    body.set(feed.replace("West", "Cancelled"))
                    val interrupted = launch {
                        repo.addPlaylist("A", url, id = "A") {
                            if (it.phase == PlaylistAddProgress.Phase.SAVING) cancel()
                        }
                    }
                    interrupted.join()
                    assertTrue(interrupted.isCancelled)
                    assertFailsWith<CancellationException> {
                        repo.addPlaylist("A", url, id = "A") {
                            if (it.phase == PlaylistAddProgress.Phase.SAVING) profile = "other"
                        }
                    }
                    assertTrue(repo.getPlaylists().isEmpty())
                    profile = "default"
                    assertEquals(labels, repo.getChannels("A").map { it.name })
                } finally {
                    // File-based SQLDelight 2.0.2 keeps connections per thread.
                    // Explicitly release this one before reopening the file.
                    driver.closeConnection(driver.getConnection())
                    driver.close()
                }
                val reopened = JdbcSqliteDriver(jdbc)
                try {
                    val repo = repository(reopened)
                    assertEquals(labels, repo.getChannels("A").map { it.name })
                    assertEquals(3L, repo.getLiveCategoryCounts("A").single().second)
                    val west = repo.getFavorites().single()
                    assertEquals("West", west.name)
                    assertTrue(west.url.endsWith("channel=1&token=NEXT"))
                    assertEquals(west.url, repo.getRecentlyViewedChannels(10).single().url)
                    repo.removePlaylist("A")
                    assertTrue(repo.getPlaylists().isEmpty())
                    assertTrue(repo.getFavorites().isEmpty())
                    assertTrue(repo.getRecentlyViewedChannels(10).isEmpty())

                    body.set("#EXTM3U\n#EXTINF:-1,East\nhttps://unit.invalid/live/east/hd/99.ts\n" +
                        "#EXTINF:-1,West\n#KODIPROP:label=West\nhttps://unit.invalid/live/west/hd/99.ts")
                    repo.addPlaylist("A", url, id = "A")
                    val stations = repo.getChannels("A")
                    assertEquals(2, stations.size)
                    repo.addFavorite(stations.last())
                    repo.recordChannelViewed(stations.last())
                    val db = TorveDatabase(reopened)
                    val q = db.torveQueries
                    val uid = user.currentDataUserId()
                    val generation = q.getPreference(uid, "channel_active_generation_A").executeAsOne().toLong()
                    db.transaction {
                        stations.forEach { station ->
                            val oldKey = com.torve.domain.model.previousStableChannelId(station)
                            q.upgradeChannelKey(oldKey, uid, "A", generation, stableChannelId(station))
                            q.upgradeFavoriteKey(oldKey, uid, "A", stableChannelId(station))
                            q.upgradeRecentKey(oldKey, uid, "A", stableChannelId(station))
                        }
                        reopened.execute(null, "UPDATE iptv_channel SET kodi_props='label=West' WHERE playlist_id='A'", 0)
                        q.deletePreference(uid, channelKeyVersionPreference("A"))
                    }
                    val restored = repository(reopened)
                    assertEquals(stations.map(::stableChannelId), restored.getChannels("A").map(::stableChannelId))
                    assertEquals("West", restored.getFavorites().single().name)
                    assertEquals("West", restored.getRecentlyViewedChannels(10).single().name)
                    assertEquals("West", restored.getChannels("A").last().kodiProps["label"])
                } finally {
                    reopened.closeConnection(reopened.getConnection())
                    reopened.close()
                }
            }
        } finally {
            client.close()
            server.stop(0)
            Files.deleteIfExists(file)
        }
    }
}
