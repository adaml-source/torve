package com.torve.android.tv.components

import androidx.compose.runtime.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.tv.screens.buildTvHomeRails
import com.torve.android.ui.theme.TorveTheme
import com.torve.domain.model.*
import com.torve.presentation.home.HomeUiState
import com.torve.presentation.watching.WatchingEpisode
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class TvContinueWatchingManagementTest {
    @get:Rule val rule = createAndroidComposeRule<TorveTestHostActivity>()

    @Test fun longPressCanRemoveAndRestoreAStartedSeriesWithoutRemovingItsSavedCard() {
        val show = MediaItem("tt5875444", tmdbId = 95480, imdbId = "tt5875444", type = MediaType.SERIES, title = "Slow Horses")
        val next = WatchingEpisode(show, 3, Episode(3), null, remainingAired = 4, started = true)
        var hidden by mutableStateOf(emptySet<String>())
        rule.setContent {
            val rails = buildTvHomeRails(HomeUiState(watchlistItems = listOf(show)),
                listOf(HomeSectionConfig(HomeSection.CONTINUE_WATCHING, true, 0), HomeSectionConfig(HomeSection.WATCHLIST, true, 1)),
                emptyList(), emptyList(), upNext = listOf(next), hiddenContinueWatchingKeys = hidden)
            TorveTheme {
                TvMediaRails(rails, remember { FocusRequester() }, {}, {}, {},
                    contextMenuActionsForItem = { item, _ -> listOf(TvMediaContextMenuAction("continue_watching_visibility",
                        if (item.isHiddenFromContinueWatching(hidden)) "Show in Continue Watching" else "Remove from Continue Watching")) },
                    onContextMenuAction = { item, _, _ -> hidden = if (item.isHiddenFromContinueWatching(hidden)) emptySet() else item.continueWatchingIdentityKeys() })
            }
        }
        rule.onNodeWithTag("catalog_rail_section:continue_watching").assertExists()
        rule.onNodeWithTag("catalog_backdrop_card:tt5875444").performTouchInput { longClick() }
        rule.onNodeWithTag("media_context_action:continue_watching_visibility").assertTextContains("Remove from Continue Watching").performClick()
        rule.onNodeWithTag("catalog_rail_section:continue_watching").assertDoesNotExist()
        rule.onNodeWithTag("catalog_rail_section:watchlist").assertExists()
        rule.onAllNodesWithTag("catalog_poster_card:tt5875444")[0].performTouchInput { longClick() }
        rule.onNodeWithTag("media_context_action:continue_watching_visibility").assertTextContains("Show in Continue Watching").performClick()
        rule.onNodeWithTag("catalog_rail_section:continue_watching").assertExists()
        // The existing Home dedupe policy displays the title in its first rail.
        rule.onNodeWithTag("catalog_backdrop_card:tt5875444").assertExists()
        rule.onNodeWithTag("catalog_backdrop_card:tt5875444").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        rule.onNodeWithTag("catalog_backdrop_card:tt5875444").performKeyInput { pressKey(Key.Menu) }
        rule.onNodeWithTag("media_context_action:continue_watching_visibility").assertTextContains("Remove from Continue Watching")
    }
}
