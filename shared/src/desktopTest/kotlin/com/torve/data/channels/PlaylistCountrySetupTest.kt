package com.torve.data.channels

import com.torve.domain.repository.PreferencesRepository
import com.torve.presentation.channels.ChannelsViewModel
import com.torve.presentation.channels.CountryImport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PlaylistCountrySetupTest {
    private val host = "https://fixture.invalid"

    private class Prefs : PreferencesRepository {
        val values = mutableMapOf<String, String>()
        override suspend fun getString(key: String) = values[key]
        override suspend fun setString(key: String, value: String) { values[key] = value }
        override suspend fun remove(key: String) { values.remove(key) }
    }

    private fun setup(device: String?, prefs: Prefs = Prefs(),
        block: suspend (ChannelsViewModel, CountryImport, ChannelRepositoryImpl) -> Unit) = runBlocking {
        Dispatchers.setMain(Dispatchers.Default.limitedParallelism(1))
        val fixture = PlaylistRefreshGuardTest().Fixture()
        try {
            fixture.reply("get_live_categories", """[{"category_id":"1","category_name":"DE| NEWS"},{"category_id":"2","category_name":"FR| NEWS"}]""")
            fixture.reply("get_live_streams", """[{"stream_id":"1","name":"Berlin","category_id":"1"},{"stream_id":"2","name":"Paris","category_id":"2"}]""")
            val repo = fixture.repository(ask = true)
            repo.addXtreamPlaylist("List", host, "reader", "first", id = "A", epgUrl = "$host/guide")
            val import = CountryImport { device }
            val model = ChannelsViewModel(repo, prefs, countryImport = import)
            try {
                withTimeout(20_000) { block(model, import, repo) }
            } finally {
                // The app keeps this model for its whole life; a test must stop its work before closing the database.
                val scope = ChannelsViewModel::class.java.getDeclaredField("scope").apply { isAccessible = true }.get(model) as CoroutineScope
                scope.coroutineContext[Job]!!.cancelAndJoin()
            }
        } finally {
            fixture.client.close()
            fixture.driver.close()
            Dispatchers.resetMain()
        }
    }

    @Test fun newListAsksWithTheDeviceCountryTickedAndLoadsOnlyThat() = setup("DE") { model, import, repo ->
        model.loadPlaylists()
        val question = import.setup.first { it != null }!!
        assertEquals(setOf("DE"), question.selected)
        assertTrue(question.firstImport && repo.getChannels("A").isEmpty())
        model.confirmCountrySetup()
        assertNull(import.setup.value)
        val loaded = model.state.first { it.allCategories.isNotEmpty() }
        assertEquals(1, loaded.allCategories.sumOf { it.channelCount })
        assertEquals(listOf("Berlin"), repo.getChannels("A").map { it.name })
        assertEquals(false, loaded.countrySetupPending)
    }

    @Test fun closingTheQuestionKeepsItAvailableWithoutAskingAgain() = setup("XX") { model, import, repo ->
        model.loadPlaylists()
        assertEquals(emptySet(), import.setup.first { it != null }!!.selected)
        model.confirmCountrySetup()
        assertTrue(import.setup.value != null, "Nothing is ticked, so there is nothing to load")
        model.dismissCountrySetup()
        model.loadPlaylists()
        model.state.first { it.countrySetupPending && !it.isLoadingChannels }
        assertNull(import.setup.value)
        model.openCountrySetup()
        import.setup.first { it != null }
        model.toggleSetupCountry("FR")
        model.confirmCountrySetup()
        model.state.first { it.allCategories.isNotEmpty() }
        assertEquals(listOf("Paris"), repo.getChannels("A").map { it.name })
    }

    @Test fun closingTheFirstQuestionKeepsTheTicks() = setup("DE") { model, import, _ ->
        model.loadPlaylists()
        import.setup.first { it != null }
        model.toggleSetupCountry("FR")
        model.dismissCountrySetup()
        model.openCountrySetup()
        assertEquals(setOf("DE", "FR"), import.setup.first { it != null }!!.selected)
    }

    @Test fun aManualRefreshAsksWithTheLastAnswerTicked() = setup("DE") { model, import, repo ->
        model.loadPlaylists()
        import.setup.first { it != null }
        model.confirmCountrySetup()
        model.state.first { it.allCategories.isNotEmpty() && !it.isLoadingChannels }

        model.refreshChannelsCatalog()
        val again = import.setup.first { it != null }!!
        assertEquals(setOf("DE"), again.selected)
        assertEquals(false, again.firstImport)
        model.dismissCountrySetup()
        assertEquals(listOf("Berlin"), repo.getChannels("A").map { it.name })

        assertEquals("A", model.askCountriesBeforeRefresh())
        model.toggleSetupCountry("FR")
        model.toggleSetupCountry("DE")
        model.confirmCountrySetup()
        model.state.first { state -> state.allCategories.any { "NEWS" in it.name.uppercase() } && repo.getChannels("A").map { it.name } == listOf("Paris") }
    }

    @Test fun anOlderCountryFilterIsUsedAndThenCleared() {
        val prefs = Prefs().apply { values["channels_country_filter"] = "FR" }
        setup("DE", prefs) { model, import, _ ->
            model.state.first { it.selectedCountries.isNotEmpty() }
            model.loadPlaylists()
            assertEquals(setOf("FR"), import.setup.first { it != null }!!.selected)
            model.confirmCountrySetup()
            model.state.first { it.allCategories.isNotEmpty() }
            assertTrue(model.state.value.selectedCountries.isEmpty())
        }
    }
}
