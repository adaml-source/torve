package com.torve.presentation.library

import com.torve.data.PersonalDeviceFixture
import com.torve.data.integrations.*
import com.torve.data.profile.FamilyControls
import com.torve.presentation.settings.SettingsRefreshNotifier
import io.ktor.client.HttpClient
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlin.test.*

class ServerLibraryViewModelTest {
    private class Preferences : com.torve.domain.repository.PreferencesRepository {
        private val values = mutableMapOf<String, String>()
        override suspend fun getString(key: String) = values[key]
        override suspend fun setString(key: String, value: String) { values[key] = value }
        override suspend fun remove(key: String) { values.remove(key) }
    }
    private class Browser : ServerLibraryBrowser {
        val servers = listOf(ServerLibraryConnection("plex", "https://plex.test", "Plex"), ServerLibraryConnection("emby", "https://emby.test", "Home"))
        val queries = mutableListOf<Pair<Int, ServerLibraryQuery>>()
        val requestedSections = mutableListOf<String?>()
        var pageDelay = 0L
        override suspend fun connections() = servers
        override suspend fun sections(provider: String, serverUrl: String) = listOf(ServerLibrarySection("library", "Movies", "movie"))
        override suspend fun page(provider: String, serverUrl: String, section: String?, parentId: String?, offset: Int, query: ServerLibraryQuery): ServerLibraryPage {
            queries += offset to query
            requestedSections += section
            if (pageDelay > 0) withContext(NonCancellable) { delay(pageDelay) }
            if (query.personId != null) return ServerLibraryPage(listOf(ServerLibraryEntry("movie", "Baby Driver", "movie", 2017),
                ServerLibraryEntry("series", "Mad Men", "show", 2007), ServerLibraryEntry("episode", "Pilot", "episode", 2007)).filter { query.type == "all" || it.type == query.type }, null, 2)
            return ServerLibraryPage(listOf(ServerLibraryEntry("$provider:$offset:${query.text}", query.text.ifBlank { "Movie" }, "movie", 2026)), if (offset == 0) 60 else null, 61)
        }
    }
    @Test fun searchesAllSectionsAndRestoresTheSelectedLibraryAfterClearing() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            PersonalDeviceFixture(HttpClient(plexMockEngine { error("Unexpected network") })).use { fixture ->
                fixture.signIn()
                val family = FamilyControls(fixture.preferences, fixture.secure, fixture.ids, SettingsRefreshNotifier(), lookup = { emptyList() }, scope = backgroundScope)
                family.initialize()
                val browser = Browser(); val vm = ServerLibraryViewModel(browser, fixture.ids, family, Preferences())
                try {
                    vm.open("plex", null, null, null); runCurrent()
                    assertEquals("library", browser.requestedSections.last())
                    vm.setSearch("Hidden"); advanceTimeBy(301); runCurrent()
                    assertNull(browser.requestedSections.last())
                    assertEquals("library", vm.state.value.section)
                    vm.loadMore(); runCurrent()
                    assertEquals(60, browser.queries.last().first); assertNull(browser.requestedSections.last())
                    vm.setType("show"); runCurrent()
                    assertEquals("show", browser.queries.last().second.type); assertNull(browser.requestedSections.last())
                    vm.setSearch("  "); advanceTimeBy(301); runCurrent()
                    assertEquals("library", browser.requestedSections.last())
                } finally { vm.close() }
            }
        } finally { Dispatchers.resetMain() }
    }
    @Test fun searchDebouncesAndAlwaysQueriesTheServerIncludingUnloadedTitles() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        PersonalDeviceFixture(HttpClient(plexMockEngine { error("Unexpected network") })).use { fixture ->
            fixture.signIn(); val family = FamilyControls(fixture.preferences, fixture.secure, fixture.ids, SettingsRefreshNotifier(), lookup = { emptyList() }, scope = backgroundScope); family.initialize()
            val browser = Browser(); val prefs = Preferences(); val vm = ServerLibraryViewModel(browser, fixture.ids, family, prefs)
            try {
                vm.open("plex", null, null, null); runCurrent(); assertEquals(1, browser.queries.size)
                vm.setSearch("Hidden"); advanceTimeBy(200); vm.setSearch("Hidden movie"); advanceTimeBy(299); runCurrent(); assertEquals(1, browser.queries.size)
                advanceTimeBy(1); runCurrent(); assertEquals("Hidden movie", browser.queries.last().second.text); assertEquals(0, browser.queries.last().first)
                vm.loadMore(); runCurrent(); assertEquals(60, browser.queries.last().first); assertEquals(2, vm.state.value.entries.size)
                vm.setSort("year"); runCurrent(); assertEquals(0, browser.queries.last().first); assertEquals(1, vm.state.value.entries.size)
                vm.setWatched("unwatched"); runCurrent(); assertEquals("unwatched", browser.queries.last().second.watched)
            } finally { vm.close() }
        }
        Dispatchers.resetMain()
    }
    @Test fun changingServersDiscardsLatePagesAndPersistsTheCompactSelection() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        PersonalDeviceFixture(HttpClient(plexMockEngine { error("Unexpected network") })).use { fixture ->
            fixture.signIn(); val family = FamilyControls(fixture.preferences, fixture.secure, fixture.ids, SettingsRefreshNotifier(), lookup = { emptyList() }, scope = backgroundScope); family.initialize()
            val browser = Browser(); val prefs = Preferences(); val vm = ServerLibraryViewModel(browser, fixture.ids, family, prefs)
            try {
                vm.open("", null, null, null); runCurrent(); browser.pageDelay = 1000
                vm.loadMore(); runCurrent(); vm.selectConnection(browser.servers.last()); runCurrent(); advanceTimeBy(1001); runCurrent()
                assertEquals("emby", vm.state.value.connection?.provider); assertEquals(listOf("emby:0:"), vm.state.value.entries.map { it.id })
                val vm2 = ServerLibraryViewModel(browser, fixture.ids, family, prefs)
                try { browser.pageDelay = 0; vm2.open("", null, null, null); runCurrent(); assertEquals("emby", vm2.state.value.connection?.provider) } finally { vm2.close() }
            } finally { vm.close() }
        }
        Dispatchers.resetMain()
    }
    @Test fun actorCreditsIncludeSeriesAndReopeningKeepsTheChosenView() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        PersonalDeviceFixture(HttpClient(plexMockEngine { error("Unexpected network") })).use { fixture ->
            fixture.signIn(); val family = FamilyControls(fixture.preferences, fixture.secure, fixture.ids, SettingsRefreshNotifier(), lookup = { emptyList() }, scope = backgroundScope); family.initialize()
            val browser = Browser(); val vm = ServerLibraryViewModel(browser, fixture.ids, family, Preferences())
            try {
                vm.open("plex", null, null, "jon-hamm", "v1"); runCurrent()
                assertEquals("all", browser.queries.last().second.type)
                assertEquals(listOf("Baby Driver", "Mad Men"), vm.state.value.entries.map { it.title })
                vm.setSort("year"); vm.setWatched("unwatched"); vm.setSearch("Mad"); advanceTimeBy(301); runCurrent()
                val query = vm.state.value.query; val requests = browser.queries.size
                vm.open("plex", null, null, "jon-hamm", "v1"); runCurrent()
                assertEquals(requests, browser.queries.size); assertEquals(query, vm.state.value.query)
                vm.open("plex", null, null, "jon-hamm", "v2"); runCurrent()
                assertEquals(requests + 1, browser.queries.size); assertEquals(query, vm.state.value.query)
            } finally { vm.close() }
        }
        Dispatchers.resetMain()
    }
}
