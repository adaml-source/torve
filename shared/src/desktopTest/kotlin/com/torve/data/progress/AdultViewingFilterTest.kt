package com.torve.data.progress

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.torve.db.TorveDatabase
import com.torve.domain.model.MediaType
import com.torve.domain.model.WatchProgress
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AdultViewingFilterTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { TorveDatabase.Schema.create(it) }
    private val db = TorveDatabase(driver)
    private val filter = AdultViewingFilter(db)
    private var row = 0

    @AfterTest fun close() = driver.close()

    private fun playlist(generation: Int = 1) {
        driver.execute(null, "INSERT OR REPLACE INTO iptv_playlist (user_id, id, name, url, type) VALUES ('me', 'p', 'P', 'u', 'xtream')", 0)
        db.torveQueries.setPreference("me", "iptv_channel_active_generation_p", generation.toString())
    }
    private fun film(name: String, group: String, generation: Int = 1, type: String = "VOD_MOVIE") {
        driver.execute(null, "INSERT INTO iptv_channel (user_id, playlist_id, generation_id, stable_id, sort_index, name, stream_url, " +
            "group_title, content_type, updated_at) VALUES ('me', 'p', $generation, 's${row}', ${row++}, '$name', 'u', '$group', '$type', 1)", 0)
    }
    private fun seen(id: String, title: String, show: String? = null) =
        WatchProgress(id, if (show == null) MediaType.MOVIE else MediaType.SERIES, title, positionMs = 1, durationMs = 9, showTitle = show)
    private fun kept(vararg items: WatchProgress, owner: String = "me") =
        runBlocking { filter.keep(owner, items.toList()) }.map { it.mediaId }

    @Test fun aProviderFilmFollowsItsCategoryNotItsTitle() {
        playlist()
        film("DE - Summer Night (2021) 1080p", "VOD: XXX | Adults")
        film("EN - Winter Night (2020)", "VOD: EN | Drama")
        assertEquals(listOf("vod:movie:winternight"),
            kept(seen("vod:movie:summernight:2021", "Summer Night"), seen("vod:movie:winternight", "Winter Night")))
    }

    @Test fun aFilmAlsoListedInAnOrdinaryCategoryStays() {
        playlist()
        film("EN - xXx (2002)", "EN | Action"); film("xXx 2002", "Adult 18+")
        assertEquals(listOf("vod:movie:xxx"), kept(seen("vod:movie:xxx", "xXx")))
    }

    @Test fun anAdultSeriesIsLeftOutByItsShowTitle() {
        playlist()
        film("FR | Late Stories", "XXX Series", type = "VOD_SERIES")
        assertEquals(emptyList(), kept(seen("vod:series:latestories", "Episode 3", show = "Late Stories")))
    }

    @Test fun aClearTitleIsEnoughWhenThePlaylistIsNotOnThisDevice() {
        assertEquals(listOf("vod:movie:normal"), kept(seen("vod:movie:a", "Porn Night"), seen("vod:movie:normal", "Normal Night")))
        // A catalogue title is not judged by its words.
        assertEquals(listOf("tmdb:57157"), kept(seen("tmdb:57157", "Young Adult")))
    }

    @Test fun theCatalogueFlagDecidesAndIsRemembered() = runBlocking {
        val item = seen("tmdb:7", "Anything")
        assertEquals(listOf(item), filter.unchecked(listOf(item, seen("vod:movie:x", "X"))))
        filter.remember(item, true)
        assertEquals(emptyList(), kept(item))
        assertEquals(emptyList(), AdultViewingFilter(db).keep("me", listOf(item)))
        assertTrue(filter.unchecked(listOf(item)).isEmpty())
        // A series with the same number is another title.
        assertEquals(listOf("tmdb:7"), kept(seen("tmdb:7", "Pilot", show = "Anything")))
    }

    @Test fun aKnownOrdinaryCatalogueFilmStaysEvenIfAnAdultFilmSharesItsName() {
        playlist()
        film("Secretary", "XXX")
        val item = seen("tmdb:11013", "Secretary")
        assertEquals(emptyList(), kept(item))
        runBlocking { filter.remember(item, false) }
        assertEquals(listOf("tmdb:11013"), kept(item))
    }

    @Test fun aRefreshedPlaylistAndAnotherPersonAreReadAgain() {
        playlist()
        film("Summer Night", "XXX")
        val item = seen("vod:movie:summernight", "Summer Night")
        assertEquals(emptyList(), kept(item))
        assertEquals(1, kept(item, owner = "someone else").size)
        film("Summer Night", "Drama", generation = 2)
        playlist(generation = 2)
        assertEquals(1, kept(item).size)
    }

    @Test fun listNamesAndSavedNamesMeet() {
        listOf("DE - Title (2020) 1080p", "EN | Title", "Title.2020.German.WEB-DL.mkv", "[4K] Title").forEach {
            assertEquals("title", viewingTitleKey(it), it)
        }
        assertEquals("it", viewingTitleKey("It")); assertEquals("1917", viewingTitleKey("1917"))
        assertEquals("ночь", viewingTitleKey("RU - Ночь"))
    }
}
