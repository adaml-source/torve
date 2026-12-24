package com.torve.presentation.library

import com.torve.data.PersonalDeviceFixture
import com.torve.data.integrations.*
import com.torve.data.profile.FamilyControls
import com.torve.domain.repository.PreferencesRepository
import com.torve.presentation.settings.SettingsRefreshNotifier
import io.ktor.client.HttpClient
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlin.test.*

class ServerLibraryFiltersViewModelTest {
    private class Prefs : PreferencesRepository {
        private val values = mutableMapOf<String, String>()
        override suspend fun getString(key: String) = values[key]
        override suspend fun setString(key: String, value: String) { values[key] = value }
        override suspend fun remove(key: String) { values.remove(key) }
    }
    private class Browser : ServerLibraryBrowser {
        val servers = listOf(ServerLibraryConnection("plex", "https://plex.test", "Plex"), ServerLibraryConnection("emby", "https://emby.test", "Home"))
        val calls = mutableListOf<Pair<Int, ServerLibraryQuery>>()
        var emptyImdbPages = false
        var delayPlexOptions = false
        override suspend fun connections() = servers
        override suspend fun sections(provider: String, serverUrl: String) = listOf(ServerLibrarySection("one", "Movies", "movie"), ServerLibrarySection("two", "Shows", "show"))
        override suspend fun filterOptions(provider: String, serverUrl: String, section: String?, parentId: String?, type: String): ServerLibraryFilterOptions {
            if (provider == "plex" && delayPlexOptions) withContext(NonCancellable) { delay(1000) }
            return ServerLibraryFilterOptions(listOf(2020), listOf(ServerLibraryGenre(provider, provider)))
        }
        override suspend fun page(provider: String, serverUrl: String, section: String?, parentId: String?, offset: Int, query: ServerLibraryQuery): ServerLibraryPage {
            calls += offset to query
            val imdb = query.filters.minImdbScore != null
            val rows = if (imdb && emptyImdbPages && offset < 180) emptyList() else listOf(ServerLibraryEntry("$provider:$offset", "Title", "movie", 2020))
            return ServerLibraryPage(rows, (offset + 60).takeIf { offset < 180 }, 240,
                imdbChecked = if (imdb) 60 else 0, imdbUnrated = if (imdb && rows.isEmpty()) 4 else 0)
        }
    }
    private suspend fun TestScope.fixture(block: suspend TestScope.(Browser, ServerLibraryViewModel) -> Unit) {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            PersonalDeviceFixture(HttpClient(plexMockEngine { error("Unexpected network") })).use { device ->
                device.signIn()
                val family = FamilyControls(device.preferences, device.secure, device.ids, SettingsRefreshNotifier(), lookup = { emptyList() }, scope = backgroundScope)
                family.initialize()
                val browser = Browser(); val vm = ServerLibraryViewModel(browser, device.ids, family, Prefs())
                try { vm.open("", null, null, null); runCurrent(); block(browser, vm) }
                finally { vm.close() }
            }
        } finally { Dispatchers.resetMain() }
    }
    @Test fun applyingSeveralFiltersMakesOneQueryAndSurvivesSearchSortAndPaging() = runTest { fixture { browser, vm ->
        val filters = ServerLibraryFilters(2000, 2020, "8", 7.0)
        val count = browser.calls.size
        vm.setFilters(filters, "unwatched", "movie"); runCurrent()
        assertEquals(count + 1, browser.calls.size); assertEquals(0, browser.calls.last().first)
        assertEquals(filters, browser.calls.last().second.filters)
        vm.setSearch("space"); advanceTimeBy(301); runCurrent(); vm.setSort("year"); runCurrent()
        vm.loadMore(); runCurrent()
        assertEquals(60, browser.calls.last().first); assertEquals(filters, browser.calls.last().second.filters)
        assertEquals("space", browser.calls.last().second.text); assertEquals("unwatched", browser.calls.last().second.watched)
        assertNull(vm.state.value.totalCount); assertEquals(120, vm.state.value.imdbChecked)
        vm.clearFilters(); runCurrent()
        assertEquals(ServerLibraryFilters(), vm.state.value.query.filters)
        assertEquals("space", vm.state.value.query.text); assertEquals("year", vm.state.value.query.sort)
    } }
    @Test fun emptyRatingPagesAreBoundedAndLoadMoreCanFindUnloadedMatches() = runTest { fixture { browser, vm ->
        browser.emptyImdbPages = true
        val start = browser.calls.size
        vm.setFilters(ServerLibraryFilters(minImdbScore = 9.0), "all", "all"); runCurrent()
        assertEquals(listOf(0, 60, 120), browser.calls.drop(start).map { it.first })
        assertTrue(vm.state.value.entries.isEmpty()); assertEquals(180, vm.state.value.nextOffset)
        assertFalse(vm.state.value.isLoading); assertNull(vm.state.value.totalCount)
        assertEquals(180, vm.state.value.imdbChecked); assertEquals(12, vm.state.value.imdbUnrated)
        vm.loadMore(); runCurrent()
        assertEquals("plex:180", vm.state.value.entries.single().id)
        assertNull(vm.state.value.nextOffset); assertEquals(1, vm.state.value.totalCount)
    } }
    @Test fun lateFacetResponsesCannotCrossServersAndChangingLibrariesClearsGenreIds() = runTest { fixture { browser, vm ->
        browser.delayPlexOptions = true
        vm.loadFilterOptions(); runCurrent()
        vm.selectConnection(browser.servers.last())
        assertTrue(vm.state.value.filterOptions.genres.isEmpty())
        runCurrent(); vm.loadFilterOptions(); runCurrent()
        assertEquals("emby", vm.state.value.filterOptions.genres.single().key)
        advanceTimeBy(1001); runCurrent()
        assertEquals("emby", vm.state.value.filterOptions.genres.single().key)
        vm.setFilters(ServerLibraryFilters(2000, 2020, "emby", 7.0), "all", "all"); runCurrent()
        vm.selectSection("two"); runCurrent()
        assertEquals(ServerLibraryFilters(), vm.state.value.query.filters)
        assertTrue(vm.state.value.filterOptions.genres.isEmpty())
    } }
}
