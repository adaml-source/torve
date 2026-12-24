package com.torve.data.channels

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.torve.db.TorveDatabase
import com.torve.domain.model.Channel
import com.torve.domain.model.stableChannelId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ChannelCategoryQueryTest {
    @Test
    fun oldReferencesUpgradeAtomicallyAndOnlyOnce() {
        val db = freshDb()
        val q = db.torveQueries
        val channel = Channel("playlist::news", "https://example.com/playlist::news", "news", playlistId = "playlist")
        db.insertChannel("playlist::news", "News", "LIVE", 0, "news")
        q.insertFavorite("user", "news", "playlist", channel.name, null, null, 2)
        q.insertRecentChannel("user", "playlist::news", "playlist", channel.name, null, null, channel.url, 1)
        q.setPreference("user", "channels_selected_channel_playlist", "playlist::news")
        q.insertHiddenChannel("playlist::news")
        assertFailsWith<IllegalStateException> {
            db.transaction {
                db.upgradeChannelKeys("user", "playlist", 1)
                error("interrupted")
            }
        }
        assertEquals("news", q.getAllFavorites("user").executeAsOne().channel_id)
        assertEquals("playlist::news", q.getChannelsForPlaylistGeneration("user", "playlist", 1).executeAsOne().stable_id)
        repeat(2) { db.transaction { db.upgradeChannelKeys("user", "playlist", 1) } }
        val expected = stableChannelId(channel)
        assertEquals(expected, q.getAllFavorites("user").executeAsOne().channel_id)
        assertEquals(expected, q.getAllRecentChannels("user").executeAsOne().channel_id)
        assertEquals(expected, q.getPreference("user", "channels_selected_channel_playlist").executeAsOne())
        assertEquals(expected, q.getChannelsForPlaylistGeneration("user", "playlist", 1).executeAsOne().stable_id)
        assertEquals(true, expected in q.getAllHiddenChannelIds().executeAsList())
    }

    @Test
    fun removalClearsOnlyThisProfilesPlaylistAndLocators() {
        val db = freshDb()
        val q = db.torveQueries
        for (owner in listOf("user", "other")) for (playlist in listOf("A", "B")) {
            q.insertPlaylist(owner, playlist, playlist, "unit", null, 1, 1, "m3u", null, null, null)
            q.insertFavorite(owner, "$playlist::1", playlist, "One", null, null, 1)
            q.insertRecentChannel(owner, "$playlist::1", playlist, "One", null, null, "unit", 1)
        }
        db.transaction { db.deletePlaylistRows("user", "A") }
        for (owner in listOf("user", "other")) {
            val expected = if (owner == "user") listOf("B") else listOf("A", "B")
            assertEquals(expected, q.getAllPlaylists(owner).executeAsList().map { it.id }.sorted())
            assertEquals(expected, q.getAllFavorites(owner).executeAsList().map { it.playlist_id }.sorted())
            assertEquals(expected, q.getAllRecentChannels(owner).executeAsList().map { it.playlist_id }.sorted())
        }
    }

    private fun freshDb(): TorveDatabase {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        TorveDatabase.Schema.create(driver)
        return TorveDatabase(driver)
    }

    @Test
    fun unfilteredCategoryQueriesKeepLiveAndVodCountsSeparate() {
        val db = freshDb()
        db.insertChannel("live-1", "News", "LIVE", 0)
        db.insertChannel("live-2", "News", "UNKNOWN", 1)
        db.insertChannel("vod-1", "Movies", "VOD_MOVIE", 2)
        db.insertChannel("series-1", "Series", "VOD_SERIES", 3)
        db.insertChannel("legacy-vod", "VOD: Classics", "UNKNOWN", 4)

        val live = db.torveQueries
            .getLiveCategoryCountsForPlaylistUnfiltered("user", "playlist", 1)
            .executeAsList()
        val vod = db.torveQueries
            .getVodCategoryCountsForPlaylistUnfiltered("user", "playlist", 1)
            .executeAsList()

        assertEquals(listOf("News" to 2L), live.map { it.group_title to it.channel_count })
        assertEquals(
            mapOf("Movies" to 1L, "Series" to 1L, "VOD: Classics" to 1L),
            vod.associate { requireNotNull(it.group_title) to it.channel_count },
        )
    }

    @Test
    fun hiddenChannelQueryStillExcludesHiddenStableIds() {
        val db = freshDb()
        db.insertChannel("live-visible", "News", "LIVE", 0)
        db.insertChannel("live-hidden", "News", "LIVE", 1)
        db.torveQueries.insertHiddenChannel("live-hidden")

        assertEquals(1L, db.torveQueries.countHiddenChannelIds().executeAsOne())
        val filtered = db.torveQueries
            .getLiveCategoryCountsForPlaylist("user", "playlist", 1)
            .executeAsList()
        assertEquals(listOf("News" to 1L), filtered.map { it.group_title to it.channel_count })
    }

    private fun TorveDatabase.insertChannel(
        stableId: String,
        group: String,
        contentType: String,
        sortIndex: Long,
        guideId: String? = null,
    ) {
        torveQueries.insertChannel(
            user_id = "user",
            playlist_id = "playlist",
            generation_id = 1,
            stable_id = stableId,
            sort_index = sortIndex,
            name = stableId,
            stream_url = "https://example.com/$stableId",
            tvg_id = guideId,
            tvg_name = null,
            logo_url = null,
            group_title = group,
            tvg_language = null,
            tvg_country = null,
            tvg_shift = null,
            channel_number = null,
            duration = -1,
            catchup_type = null,
            catchup_days = null,
            catchup_source = null,
            user_agent = null,
            vlc_options = "",
            kodi_props = "",
            content_type = contentType,
            updated_at = 1,
        )
    }
}
