package com.torve.data.channels

import com.torve.domain.model.ChannelContentType.VOD_MOVIE
import com.torve.domain.model.ChannelContentType.VOD_SERIES
import com.torve.domain.repository.PlaylistCountryChoice
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaylistCountriesTest {
    private val host = "https://fixture.invalid"
    private fun countries(block: suspend PlaylistRefreshGuardTest.Fixture.(ChannelRepositoryImpl) -> Unit) = runBlocking {
        val fixture = PlaylistRefreshGuardTest().Fixture()
        try {
            fixture.reply("get_live_categories", """[{"category_id":"1","category_name":"DE| NEWS"},
                {"category_id":"2","category_name":"FR| NEWS"},{"category_id":"3","category_name":"EVENTS"}]""")
            fixture.reply("get_vod_categories", """[{"category_id":"10","category_name":"DE| FILME"},{"category_id":"11","category_name":"FR| FILMS"}]""")
            fixture.reply("get_series_categories", """[{"category_id":"20","category_name":"DE| SERIEN"}]""")
            fixture.reply("get_live_streams", """[{"stream_id":"1","name":"Berlin","category_id":"1"},
                {"stream_id":"2","name":"Paris","category_id":"2"},{"stream_id":"3","name":"Fight","category_id":"3"},
                {"stream_id":"4","name":"Loose","category_id":"99"}]""")
            fixture.reply("get_vod_streams", """[{"stream_id":"90","name":"Everything","category_id":"10"}]""")
            fixture.reply("get_vod_streams/10", """[{"stream_id":"50","name":"Film","category_id":"10"}]""")
            fixture.reply("get_series/20", """[{"series_id":"60","name":"Serie","category_id":"20"}]""")
            withTimeout(20_000) { fixture.block(fixture.repository(ask = true)) }
        } finally {
            fixture.client.close()
            fixture.driver.close()
        }
    }

    private suspend fun PlaylistRefreshGuardTest.Fixture.add(repo: ChannelRepositoryImpl) =
        repo.addXtreamPlaylist("List", host, "reader", "first", id = "A", epgUrl = "$host/guide")

    @Test fun newListAsksBeforeImportingAnything() = countries { repo ->
        assertEquals(0, add(repo).channelCount)
        val offer = repo.getPlaylistCountries("A")!!
        assertTrue(offer.needsChoice)
        assertEquals(listOf("DE", "FR", "OTHER"), offer.countries.map { it.code })
        val germany = offer.countries.first()
        assertEquals(listOf(1, 1, 1), listOf(germany.channelGroups, germany.movieGroups, germany.seriesGroups))
        repo.refreshPlaylistCatalog("A")
        assertTrue(repo.getChannels("A").isEmpty(), "A background refresh must not import before the answer")
    }

    @Test fun onlyChosenCountriesAreSaved() = countries { repo ->
        add(repo)
        repo.choosePlaylistCountries("A", PlaylistCountryChoice(setOf("DE")))
        repo.refreshPlaylistCatalog("A")
        assertEquals(listOf("Berlin"), repo.getChannels("A").map { it.name })
        assertFalse(repo.getPlaylistCountries("A")!!.needsChoice)
        repo.choosePlaylistCountries("A", PlaylistCountryChoice(setOf("FR", "OTHER")))
        repo.refreshPlaylistCatalog("A")
        assertEquals(setOf("Paris", "Fight", "Loose"), repo.getChannels("A").map { it.name }.toSet())
    }

    @Test fun filmsAndSeriesLoadWhenOpenedAndSurviveARefresh() = countries { repo ->
        add(repo)
        repo.choosePlaylistCountries("A", PlaylistCountryChoice(setOf("DE")))
        repo.refreshPlaylistCatalog("A")
        val groups = repo.getVodCategoryTypeCounts("A")
        assertEquals(setOf("VOD: DE| FILME", "VOD: DE| SERIEN"), groups.map { it.groupTitle }.toSet())
        assertTrue(groups.none { it.opened })

        assertEquals(listOf("Film"), repo.getChannelsForCategoryContentType("A", "VOD: DE| FILME", VOD_MOVIE, 50).map { it.name })
        assertEquals(listOf("Serie"), repo.getChannelsForCategoryContentType("A", "VOD: DE| SERIEN", VOD_SERIES, 50).map { it.name })
        repo.refreshPlaylistCatalog("A")
        reply("get_vod_streams/10", "[]", HttpStatusCode.InternalServerError)
        assertEquals(listOf("Film"), repo.getChannelsForCategoryContentType("A", "VOD: DE| FILME", VOD_MOVIE, 50).map { it.name })
        val after = repo.getVodCategoryTypeCounts("A")
        assertTrue(after.size == 2 && after.all { it.opened && it.count == 1L }, "$after")

        repo.choosePlaylistCountries("A", PlaylistCountryChoice(setOf("FR")))
        repo.refreshPlaylistCatalog("A")
        assertEquals(listOf("VOD: FR| FILMS"), repo.getVodCategoryTypeCounts("A").map { it.groupTitle })
    }

    @Test fun failedGroupCanBeOpenedAgain() = countries { repo ->
        add(repo)
        repo.choosePlaylistCountries("A", PlaylistCountryChoice(setOf("DE")))
        repo.refreshPlaylistCatalog("A")
        reply("get_vod_streams/10", "[]", HttpStatusCode.InternalServerError)
        assertTrue(runCatching { repo.getChannelsForCategoryContentType("A", "VOD: DE| FILME", VOD_MOVIE, 50) }.isFailure)
        reply("get_vod_streams/10", """[{"stream_id":"51","name":"Later","category_id":"10"}]""")
        assertEquals(listOf("Later"), repo.getChannelsForCategoryContentType("A", "VOD: DE| FILME", VOD_MOVIE, 50).map { it.name })
    }

    @Test fun emptyProviderAnswerKeepsTheChosenChannels() = countries { repo ->
        add(repo)
        repo.choosePlaylistCountries("A", PlaylistCountryChoice(setOf("DE")))
        repo.refreshPlaylistCatalog("A")
        reply("get_live_streams", "[]")
        assertTrue(runCatching { repo.refreshPlaylistCatalog("A") }.isFailure)
        assertEquals(listOf("Berlin"), repo.getChannels("A").map { it.name })
    }

    @Test fun wholeListStillLoadsEverything() = countries { repo ->
        add(repo)
        repo.choosePlaylistCountries("A", PlaylistCountryChoice(all = true))
        reply("get_series", "[]")
        repo.refreshPlaylistCatalog("A")
        assertEquals(setOf("Berlin", "Paris", "Fight", "Loose", "Everything"), repo.getChannels("A").map { it.name }.toSet())
    }

    @Test fun existingListsAndAppsWithoutTheScreenAreUnchanged() = countries { repo ->
        reply("get_series", "[]")
        val plain = repository()
        plain.addXtreamPlaylist("List", host, "reader", "first", id = "A", epgUrl = "$host/guide")
        assertEquals(5, plain.getChannels("A").size)
        repo.refreshPlaylistCatalog("A")
        assertEquals(5, repo.getChannels("A").size)
        assertFalse(repo.getPlaylistCountries("A")!!.needsChoice)
    }
}
