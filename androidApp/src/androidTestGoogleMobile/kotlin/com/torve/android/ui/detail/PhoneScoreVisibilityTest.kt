package com.torve.android.ui.detail

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.ui.theme.TorveTheme
import com.torve.domain.model.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PhoneScoreVisibilityTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()
    private val movie = MediaItem("fixture", type = MediaType.MOVIE, title = "Clockwork Trial", year = 2023, runtime = 3)
    private val enabled = RatingDisplayPrefs(enabledProviders = listOf(RatingSource.IMDB, RatingSource.TORVE))
    private val score get() = compose.onNodeWithText("Torve 72")
    private val chip get() = compose.onNodeWithTag("rating_chip_TORVE", useUnmergedTree = true)
    private val info get() = compose.onNodeWithTag("ratings_about", useUnmergedTree = true)

    private fun render(prefs: RatingDisplayPrefs, item: MediaItem = movie, large: Boolean = false): MutableState<RatingDisplayPrefs> {
        val state = mutableStateOf(prefs)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, if (large) 1.65f else 1f)) {
                TorveTheme {
                    Box(Modifier.width(if (large) 266.dp else 360.dp)) {
                        MobileDetailMetadata(item, MediaRatings(imdbScore = 7.2f), state.value)
                    }
                }
            }
        }
        return state
    }

    @Test fun guestAndRestoredAccountFollowProviderAndDetailSettings() {
        val prefs = render(RatingDisplayPrefs())
        score.assertDoesNotExist()
        compose.onNodeWithTag("rating_chip_IMDB", useUnmergedTree = true).assertIsDisplayed()
        compose.runOnIdle { prefs.value = enabled }
        score.assertIsDisplayed()
        compose.runOnIdle { prefs.value = enabled.copy(showRatingsOnDetailPage = false) }
        score.assertDoesNotExist()
        info.assertDoesNotExist()
        compose.runOnIdle { prefs.value = enabled.copy(torveWeights = emptyMap()) }
        score.assertDoesNotExist()
    }

    @Test fun cardSwitchCannotOverrideDetailOrDuplicateScore() {
        val prefs = render(enabled.copy(showTorveScoreOnCards = true), movie.copy(type = MediaType.SERIES))
        score.assertIsDisplayed()
        chip.assertDoesNotExist()
        compose.runOnIdle { prefs.value = prefs.value.copy(showTorveScoreOnDetailPage = false) }
        score.assertDoesNotExist()
        chip.assertDoesNotExist()
        info.performClick()
        compose.onNodeWithText("Torve", substring = true).assertDoesNotExist()
    }

    @Test fun scoreAlignedWithYearAndAccessibleInfoAction() {
        render(enabled)
        score.assertIsDisplayed()
        val year = compose.onNodeWithTag("detail_metadata_year").fetchSemanticsNode().boundsInRoot
        val label = score.fetchSemanticsNode().boundsInRoot
        assertEquals(year.center.y, label.center.y, 2f)
        info.assertHeightIsAtLeast(48.dp)
    }

    @Test fun largeTypeSoleScoreHasAttributionAndFitsPhone() {
        render(enabled.copy(enabledProviders = listOf(RatingSource.TORVE)), large = true)
        score.assertIsDisplayed()
        info.assertIsDisplayed()
        val label = score.fetchSemanticsNode().boundsInRoot
        val row = compose.onNodeWithTag("detail_top_metadata").fetchSemanticsNode().boundsInRoot
        assertTrue(label.left >= row.left && label.right <= row.right)
        info.performClick()
        compose.onNodeWithText("IMDb", substring = true).assertIsDisplayed()
    }
}
