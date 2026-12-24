package com.torve.android.tv.screens

import androidx.compose.runtime.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.torve.android.R
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.ui.theme.TorveTheme
import com.torve.data.addon.StremioAddonClient
import com.torve.data.auth.UserIdProvider
import com.torve.data.mdblist.RatingsEnricher
import com.torve.data.metadata.LocalizedMediaRepository
import com.torve.data.replays.WebReplayCatalogue
import com.torve.data.trakt.TraktClient
import com.torve.domain.repository.AddonRepository
import com.torve.domain.repository.ChannelPlaylistSummary
import com.torve.domain.repository.ChannelRepository
import com.torve.domain.repository.MetadataRepository
import com.torve.presentation.home.HomeViewModel
import com.torve.presentation.settings.SettingsViewModel
import com.torve.presentation.settings.ThemeMode
import com.torve.presentation.watchlist.WatchlistViewModel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.koin.compose.KoinIsolatedContext
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.mp.KoinPlatform

/** Run on an empty guest TV host. Only the local playlist reads are substituted. */
@OptIn(ExperimentalTestApi::class)
class TvHomeLiveInteractionTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()

    @Test fun returningFromImportOffersLiveWithoutEnablingACatalogue() {
        val host = KoinPlatform.getKoin()
        check(!host.get<UserIdProvider>().isSignedIn())
        val channels = object : ChannelRepository by host.get<ChannelRepository>() {
            @Volatile var imported = false
            override suspend fun getPlaylistSummaries() = if (imported) {
                listOf(ChannelPlaylistSummary("region", "Region", 6, "m3u"))
            } else emptyList()
            override suspend fun getLiveCategoryCounts(playlistId: String) =
                if (playlistId == "region" && imported) listOf("Signal Lab" to 6L) else emptyList()
        }
        val graph = koinApplication {
            modules(module {
                single<ChannelRepository> { channels }
                single<UserIdProvider> { host.get() }
                single<AddonRepository> { host.get() }
                single<WebReplayCatalogue> { host.get() }
                // During startup Home briefly composes the empty poster rails.
                single<MetadataRepository> { host.get() }
                single<LocalizedMediaRepository> { host.get() }
                single<RatingsEnricher> { host.get() }
                single<StremioAddonClient> { host.get() }
                single<TraktClient> { host.get() }
                single<HomeViewModel> { host.get() }
                single<SettingsViewModel> { host.get() }
                single<WatchlistViewModel> { host.get() }
            })
        }
        var active by mutableStateOf(true)
        var requesting by mutableStateOf(true)
        val opened = mutableListOf<String>()
        compose.setContent {
            DisposableEffect(graph) { onDispose { graph.close() } }
            KoinIsolatedContext(graph) {
                TorveTheme(themeMode = ThemeMode.DARK) {
                    TvHomeScreen(
                        railFocusRequester = remember { FocusRequester() }, headerFocusRequester = null,
                        onMediaClick = {}, onSkipSetup = {}, onFirstContentRequester = {},
                        onContentFocused = { requesting = false },
                        isActive = active, shouldAutoFocus = requesting,
                        onOpenSetup = { opened.add(it.name); active = false },
                    )
                }
            }
        }
        fun focused(action: String): SemanticsNodeInteraction {
            val match = hasTestTag("home.setup.$action") and isFocused()
            compose.waitUntil("Focus on home.setup.$action after $opened", 5_000) {
                compose.onAllNodes(match).fetchSemanticsNodes().size == 1
            }
            return compose.onNode(match).assertIsDisplayed()
        }
        focused("PLAYLIST").performKeyInput { pressKey(Key.Enter) }
        compose.runOnIdle {
            assertEquals(listOf("PLAYLIST"), opened)
            channels.imported = true
            active = true
            requesting = true
        }
        val live = focused("LIVE")
        compose.recordTvFixture("home-live")
        live.assertTextEquals(compose.activity.getString(R.string.nav_live_tv))
        compose.onNodeWithText(compose.activity.getString(R.string.tv_choose_source)).assertDoesNotExist()
        compose.onNodeWithTag("home.setup.REFRESH").assertDoesNotExist()
        live.performKeyInput { pressKey(Key.DirectionRight) }
        focused("PLAYLIST").performKeyInput { pressKey(Key.DirectionLeft) }
        focused("LIVE").performKeyInput { pressKey(Key.Enter) }
        compose.runOnIdle { assertEquals(listOf("PLAYLIST", "LIVE"), opened) }
    }
}
