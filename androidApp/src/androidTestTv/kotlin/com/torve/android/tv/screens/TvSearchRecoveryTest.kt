package com.torve.android.tv.screens

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.torve.android.R
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.ui.theme.TorveTheme
import com.torve.data.ai.KeywordSearchService
import com.torve.data.auth.UserIdProvider
import com.torve.data.mdblist.RatingsEnricher
import com.torve.data.metadata.KEY_TMDB_CATALOGUE_ENABLED
import com.torve.domain.integrations.IntegrationSecretKey
import com.torve.domain.integrations.IntegrationSecretStore
import com.torve.domain.integrations.IntegrationStorageMode
import com.torve.domain.integrations.MediaLifecycleService
import com.torve.domain.model.PagedResult
import com.torve.domain.repository.MetadataRepository
import com.torve.domain.repository.PreferencesRepository
import com.torve.domain.repository.WatchHistoryRepository
import com.torve.domain.sourceavailability.SourceAvailabilityAggregator
import com.torve.presentation.contentpolicy.ContentPolicyFilter
import com.torve.presentation.library.LibraryRequestMonitor
import com.torve.presentation.settings.SettingsRefreshNotifier
import com.torve.presentation.settings.SettingsViewModel
import com.torve.presentation.settings.ThemeMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.koin.compose.KoinIsolatedContext
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.mp.KoinPlatform
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/** V13. Only for a disposable signed-out TV test host. No live catalogue or persistent search history. */
@OptIn(ExperimentalTestApi::class)
class TvSearchRecoveryTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()

    @Test fun failedDiscoveryAllowsEntryAndRetryRepeatsOnlyTheSubmittedMovieSearch() {
        val catalogue = OfflineCatalogue()
        val graph = searchGraph(catalogue)
        // Two characters commit a real search without the Fire editor's three-character lookahead.
        val query = "Q7"
        val discovery = compose.activity.getString(R.string.tv_search_discovery_failed)
        val failure = compose.activity.getString(R.string.ui_text_23ae806319e9)
        val empty = compose.activity.getString(R.string.ui_text_562e0f007c1a, query)
        compose.setContent {
            DisposableEffect(graph) { onDispose { graph.close() } }
            TorveTheme(themeMode = ThemeMode.DARK) {
                KoinIsolatedContext(graph) {
                    TvSearchScreen(railFocusRequester = remember { FocusRequester() }, onMediaClick = {},
                        onFirstContentRequester = {}, onContentFocused = {}, initialFilterType = "movie",
                        instanceKey = "v13-fixture")
                }
            }
        }

        assertSingleStatus(discovery)
        compose.onNodeWithText(failure).assertDoesNotExist()
        compose.onNodeWithText(compose.activity.getString(R.string.tv_search_discovery_hint)).assertIsDisplayed()
        assertEquals(listOf("discover:movie:1"), catalogue.calls)
        val toolbar = hasAnyAncestor(hasTestTag("search_toolbar"))
        press(toolbar, Key.DirectionDown)
        compose.recordTvFixture("v13-discovery")
        press(hasText("Retry"), Key.DirectionRight)
        press(hasText("Edit search"), Key.Enter)
        if (!fireSearch) press(hasTestTag("search_query_input"), Key.Enter)
        val input = hasSetTextAction() and isFocused()
        waitFor(input, unmerged = true)
        val editor = compose.onNode(input, useUnmergedTree = true)
        editor.assertIsDisplayed().performTextInput(query)
        editor.assertTextContains(query).performImeAction()

        assertSingleStatus(failure)
        compose.onNodeWithText(discovery).assertDoesNotExist()
        val submitted = "search:Q7:movie:1"
        assertEquals(listOf("discover:movie:1", submitted), catalogue.calls)
        press(toolbar and hasText(query), Key.DirectionDown)
        compose.recordTvFixture("v13-query")
        catalogue.online = true
        press(hasText("Retry"), Key.Enter)

        assertSingleStatus(empty)
        compose.onNodeWithText(failure).assertDoesNotExist()
        compose.onNodeWithText("Retry").assertDoesNotExist()
        compose.onNode(toolbar and hasText(query)).assertIsDisplayed()
        assertEquals(listOf("discover:movie:1", submitted, submitted), catalogue.calls)
        compose.recordTvFixture("v13-recovered")
    }

    private fun waitFor(matcher: SemanticsMatcher, unmerged: Boolean = false) {
        compose.waitUntil(5_000L) {
            compose.onAllNodes(matcher, useUnmergedTree = unmerged).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun press(target: SemanticsMatcher, key: Key) {
        val focused = target and isFocused()
        waitFor(focused)
        compose.onNode(focused).assertIsDisplayed().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun assertSingleStatus(text: String) {
        waitFor(hasText(text), unmerged = true)
        compose.onAllNodesWithText(text, useUnmergedTree = true).assertCountEquals(1)
        val live = SemanticsProperties.LiveRegion
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(live), useUnmergedTree = true).assertCountEquals(1)
        compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(live, LiveRegionMode.Polite))
    }

    // Keep host singletons untouched. Only an isolated guest can reach this screen in this test.
    private fun searchGraph(catalogue: MetadataRepository): org.koin.core.KoinApplication {
        val host = KoinPlatform.getKoin()
        val guest = host.get<UserIdProvider>()
        check(!guest.isSignedIn()) { "Use a signed-out TV test host" }
        val prefs = object : PreferencesRepository {
            override suspend fun getString(key: String) = "true".takeIf { key == KEY_TMDB_CATALOGUE_ENABLED }
            override suspend fun setString(key: String, value: String) = Unit
            override suspend fun remove(key: String) = Unit
        }
        val store = object : IntegrationSecretStore {
            override suspend fun get(key: IntegrationSecretKey, subKey: String?): String? = null
            override suspend fun put(key: IntegrationSecretKey, value: String, subKey: String?) = error("No writes")
            override suspend fun remove(key: IntegrationSecretKey, subKey: String?) = error("No writes")
            override suspend fun setStorageMode(key: IntegrationSecretKey, mode: IntegrationStorageMode) = error("No writes")
            override suspend fun getStorageMode(key: IntegrationSecretKey) = IntegrationStorageMode.DEVICE_ONLY
            override suspend fun clearAllSecrets() = error("No writes")
        }
        val settings = SettingsViewModel(
            debridClient = host.get(), traktClient = host.get(), simklClient = host.get(), kodiClient = host.get(),
            database = host.get(), prefsRepo = prefs, syncRepo = host.get(), networkMonitor = host.get(),
            traktTokenStore = host.get(), traktAuthorizedApi = host.get(), traktSyncRepo = host.get(),
            watchlistRepo = host.get(), watchHistoryRepo = host.get(), watchProgressRepo = host.get(),
            integrationSecretStore = store, libraryOverlayService = host.get(), omdbClient = host.get(),
            aiSuggestClient = host.get(), settingsRefreshNotifier = SettingsRefreshNotifier(),
            addonRepo = host.get(), userIdProvider = guest,
        )
        runBlocking { settings.awaitPlaybackSettings() }
        check(settings.state.value.tmdbCatalogueEnabled)
        return koinApplication {
            modules(module {
                single<MetadataRepository> { catalogue }
                single<PreferencesRepository> { prefs }
                single<IntegrationSecretStore> { store }
                single { settings }
                single { ContentPolicyFilter() }
                single { host.get<MediaLifecycleService>() }
                single { host.get<LibraryRequestMonitor>() }
                single { host.get<KeywordSearchService>() }
                single { host.get<RatingsEnricher>() }
                single { host.get<WatchHistoryRepository>() }
                single { host.get<SourceAvailabilityAggregator>() }
            })
        }
    }

    private class OfflineCatalogue : MetadataRepository {
        val calls = CopyOnWriteArrayList<String>()
        @Volatile var online = false

        override suspend fun discover(
            type: String, page: Int, sortBy: String, withGenres: String?, minRating: Float?, year: Int?,
            yearTo: Int?, runtimeGte: Int?, runtimeLte: Int?, originCountries: String?, originalLanguage: String?,
            certification: String?, certificationGte: String?, certificationLte: String?, certificationCountry: String?,
            withCast: String?, withCrew: String?, withWatchProviders: String?, watchRegion: String?,
            withKeywords: String?, withCompanies: String?,
        ): PagedResult {
            calls.add("discover:$type:$page")
            throw IOException("Discovery offline")
        }

        override suspend fun searchMultiPaged(query: String, page: Int, type: String?): PagedResult {
            calls.add("search:$query:$type:$page")
            if (!online) throw IOException("Search offline")
            return PagedResult(emptyList(), 1, 1, 0)
        }

        override suspend fun getTrending(type: String, page: Int) = error("Unexpected trending query")
        override suspend fun getPopular(type: String, page: Int) = error("Unexpected popular query")
        override suspend fun getTopRated(type: String, page: Int) = error("Unexpected top rated query")
        override suspend fun getUpcoming(page: Int) = error("Unexpected upcoming query")
        override suspend fun getNowPlaying(page: Int) = error("Unexpected now playing query")
        override suspend fun getAiringToday(page: Int) = error("Unexpected airing query")
        override suspend fun searchMulti(query: String, page: Int) = error("Unexpected non-paged query")
        override suspend fun findByImdbId(imdbId: String, preferredType: String?) = error("Unexpected ID lookup")
        override suspend fun getDetail(type: String, id: Int) = error("Unexpected detail lookup")
        override suspend fun getSimilar(type: String, id: Int, page: Int) = error("Unexpected similar query")
        override suspend fun getRecommendations(type: String, id: Int, page: Int) = error("Unexpected recommendations query")
        override suspend fun getHomeShelves() = error("Unexpected Home lookup")
        override suspend fun getPersonCredits(personId: Int) = error("Unexpected credits query")
        override suspend fun getPersonDetail(personId: Int) = error("Unexpected person lookup")
        override suspend fun getSeasonDetail(tvId: Int, seasonNumber: Int) = error("Unexpected season lookup")
        override suspend fun getTrendingPaged(type: String, page: Int) = error("Unexpected trending page")
        override suspend fun getPopularPaged(type: String, page: Int) = error("Unexpected popular page")
        override suspend fun getTopRatedPaged(type: String, page: Int) = error("Unexpected top rated page")
        override suspend fun searchKeywords(query: String) = error("Unexpected keyword search")
        override suspend fun getPopularPeople(page: Int) = error("Unexpected people page")
        override suspend fun searchPerson(query: String, page: Int) = error("Unexpected person search")
        override suspend fun getWatchProviderLogos(type: String, region: String) = error("Unexpected provider lookup")
        override suspend fun getLogoUrl(type: String, tmdbId: Int) = error("Unexpected logo lookup")
    }
}
