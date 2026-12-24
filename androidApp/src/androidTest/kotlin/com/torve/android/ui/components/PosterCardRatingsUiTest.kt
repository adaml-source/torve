package com.torve.android.ui.components

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import com.torve.android.test.TorveTestHostActivity
import com.torve.domain.model.CardStyle
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaRatings
import com.torve.domain.model.MediaType
import com.torve.domain.model.RatingDisplayPrefs
import com.torve.domain.model.RatingPillPosition
import com.torve.domain.model.RatingSource
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PosterCardRatingsUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<TorveTestHostActivity>()

    // Inspect the children of the single accessible, clickable poster.
    @Test
    fun posterCard_rendersInsidePills_withProviderFilterAndMaxLimit() {
        composeRule.setContent {
            PosterCard(
                item = testItem(),
                onClick = {},
                showTitle = false,
                cardStyle = CardStyle(
                    ratingPrefs = RatingDisplayPrefs(
                        enabledProviders = listOf(
                            RatingSource.IMDB,
                            RatingSource.TMDB,
                            RatingSource.ROTTEN_TOMATOES,
                            RatingSource.METACRITIC,
                        ),
                        providerOrder = listOf(
                            RatingSource.TMDB,
                            RatingSource.IMDB,
                            RatingSource.ROTTEN_TOMATOES,
                            RatingSource.METACRITIC,
                        ),
                        maxRatingsOnCard = 2,
                        pillPosition = RatingPillPosition.INSIDE,
                    ),
                ),
            )
        }

        composeRule.onNodeWithTag("poster_ratings_inside", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("poster_ratings_outside", useUnmergedTree = true).fetchSemanticsNodes().size)
        // Available external ratings take precedence over the TMDB fallback.
        composeRule.onNodeWithTag("rating_chip_TMDB", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("rating_chip_IMDB", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("rating_chip_ROTTEN_TOMATOES", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("rating_chip_METACRITIC", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun posterCard_rendersOutsidePills_whenOutsidePositionSelected() {
        composeRule.setContent {
            PosterCard(
                item = testItem(),
                onClick = {},
                showTitle = false,
                cardStyle = CardStyle(
                    ratingPrefs = RatingDisplayPrefs(
                        enabledProviders = listOf(RatingSource.IMDB, RatingSource.TMDB),
                        providerOrder = listOf(RatingSource.IMDB, RatingSource.TMDB),
                        maxRatingsOnCard = 2,
                        pillPosition = RatingPillPosition.OUTSIDE,
                    ),
                ),
            )
        }

        assertEquals(0, composeRule.onAllNodesWithTag("poster_ratings_inside", useUnmergedTree = true).fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("poster_ratings_outside", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("rating_chip_IMDB", useUnmergedTree = true).assertIsDisplayed()
        // Available external ratings take precedence over the TMDB fallback.
        composeRule.onNodeWithTag("rating_chip_TMDB", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun tmdbAppearsWhenItIsTheOnlyRatedProvider() {
        composeRule.setContent {
            PosterCard(
                item = testItem().copy(ratings = MediaRatings(tmdbScore = 7.4f)),
                onClick = {},
                showTitle = false,
                cardStyle = CardStyle(ratingPrefs = RatingDisplayPrefs(
                    enabledProviders = listOf(RatingSource.IMDB, RatingSource.TMDB),
                    pillPosition = RatingPillPosition.OUTSIDE,
                )),
            )
        }
        composeRule.onNodeWithTag("poster_ratings_outside", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("rating_chip_TMDB", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("rating_chip_IMDB", useUnmergedTree = true).assertDoesNotExist()
    }

    private fun testItem(): MediaItem = MediaItem(
        id = "ui_test_1",
        type = MediaType.MOVIE,
        title = "UI Test Item",
        ratings = MediaRatings(
            imdbScore = 7.8f,
            tmdbScore = 7.4f,
            rottenTomatoesScore = 84,
            metacriticScore = 71,
        ),
        rating = 7.8,
    )
}
