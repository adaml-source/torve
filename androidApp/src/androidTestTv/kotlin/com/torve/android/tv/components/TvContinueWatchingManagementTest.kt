package com.torve.android.tv.components

import androidx.compose.runtime.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.tv.screens.buildTvHomeRails
import com.torve.android.tv.screens.buildTvCatalogContinueWatchingRail
import com.torve.android.tv.screens.mergeCatalogRatingItems
import com.torve.android.ui.theme.TorveTheme
import com.torve.domain.model.*
import com.torve.presentation.home.HomeUiState
import com.torve.presentation.watching.WatchingEpisode
import com.torve.presentation.watching.WatchingHubState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class TvContinueWatchingManagementTest {
    @get:Rule val rule = createAndroidComposeRule<TorveTestHostActivity>()

    @Test fun removingAMiddleHomeCardFocusesItsNextNeighbourAfterAsyncPersistence() = checkRemovalFocus(2, 3)
    @Test fun removingTheLastHomeCardFocusesItsPreviousNeighbour() = checkRemovalFocus(4, 3)

    private fun checkRemovalFocus(remove: Int, expected: Int) {
        val bookmarks = (1..4).map { WatchProgress(it.toString(), MediaType.MOVIE, "Movie $it",
            positionMs = 20, durationMs = 100, updatedAt = (10 - it).toLong()) }
        var hidden by mutableStateOf(emptySet<String>())
        rule.setContent {
            val scope = rememberCoroutineScope()
            val rows = buildTvHomeRails(HomeUiState(continueWatching = bookmarks),
                listOf(HomeSectionConfig(HomeSection.CONTINUE_WATCHING, true, 0)),
                emptyList(), emptyList(), hiddenContinueWatchingKeys = hidden)
            TorveTheme {
                TvMediaRails(rows, remember { FocusRequester() }, {}, {}, {},
                    presentationMode = TvRailsPresentationMode.CatalogHero, focusExclusive = true,
                    contextMenuActionsForItem = { _, _ -> listOf(TvMediaContextMenuAction(
                        "continue_watching_visibility", "Remove from Continue Watching")) },
                    onContextMenuAction = { item, _, _ -> scope.launch {
                        delay(350); hidden = item.continueWatchingIdentityKeys()
                    } })
            }
        }
        val origin = rule.onNodeWithTag("catalog_backdrop_card:$remove")
        origin.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        origin.performTouchInput { longClick() }
        rule.onNodeWithTag("media_context_action:continue_watching_visibility").performClick()
        rule.waitUntil(10_000) {
            rule.onAllNodesWithTag("catalog_backdrop_card:$remove").fetchSemanticsNodes().isEmpty() &&
                runCatching { rule.onNodeWithTag("catalog_backdrop_card:$expected").assertIsFocused() }.isSuccess
        }
        rule.onNodeWithTag("catalog_backdrop_card:1").assertIsNotFocused()
    }

    @Test fun catalogRemovalSurvivesCachedRatingsAndRestoresImmediately() {
        val first = WatchProgress("123", MediaType.MOVIE, "First movie", positionMs = 20, durationMs = 100)
        val second = first.copy(mediaId = "456", title = "Second movie", updatedAt = -1)
        var hidden by mutableStateOf(emptySet<String>())
        var restore by mutableStateOf(false)
        val oldRatings = listOf(MediaItem("123", tmdbId = 123, type = MediaType.MOVIE, title = first.title,
            ratings = MediaRatings(imdbScore = 8f)))
        rule.setContent {
            val row = buildTvCatalogContinueWatchingRail(HomeUiState(continueWatching = listOf(first, second)),
                WatchingHubState(personalDataUserId = "viewer", hiddenContinueWatchingKeys = hidden),
                "viewer", "movie", "Continue Watching")
            val rows = mergeCatalogRatingItems(listOfNotNull(row), oldRatings)
            TorveTheme {
                androidx.compose.foundation.layout.Column {
                    if (restore) androidx.compose.material3.Button(onClick = { hidden = emptySet() }) {
                        androidx.compose.material3.Text("Restore removed movie")
                    }
                    TvMediaRails(rows, remember { FocusRequester() }, {}, {}, {},
                        contextMenuActionsForItem = { _, _ -> listOf(TvMediaContextMenuAction(
                            "continue_watching_visibility", "Remove from Continue Watching")) },
                        onContextMenuAction = { item, _, _ -> hidden = item.continueWatchingIdentityKeys(); restore = true })
                }
            }
        }
        rule.onNodeWithTag("catalog_poster_card:123").performTouchInput { longClick() }
        rule.onNodeWithTag("media_context_action:continue_watching_visibility").performClick()
        rule.onNodeWithTag("catalog_poster_card:123").assertDoesNotExist()
        rule.onNodeWithTag("catalog_poster_card:456").assertExists()
        rule.onNodeWithText("Restore removed movie").performClick()
        rule.onNodeWithTag("catalog_poster_card:123").assertExists()
    }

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
