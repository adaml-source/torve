package com.torve.android.ui.detail

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.ui.auth.AccountEntryContent
import com.torve.android.ui.community.*
import com.torve.android.ui.components.PreferredRatingPills
import com.torve.android.ui.theme.Torve
import com.torve.android.ui.theme.TorveTheme
import com.torve.domain.model.*
import com.torve.presentation.settings.ThemeMode
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhoneVisualPassTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()

    // Opt-in captures contain only the synthetic fixtures in this class.
    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("phoneRenders") != "yes") return
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File(compose.activity.cacheDir, "visual-$name.png").outputStream().use {
            assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    @Test fun pinnedControlsKeepTheLastEpisodeReachable() {
        val pinned = mutableStateOf(false)
        compose.setContent {
            TorveTheme(ThemeMode.DARK) {
                val scroll = androidx.compose.foundation.rememberScrollState()
                Box(Modifier.size(340.dp, 520.dp)) {
                    Column(Modifier.fillMaxSize().phoneDetailViewport(scroll, pinned.value)) {
                        repeat(12) { Text("Episode $it", Modifier.height(72.dp)) }
                    }
                    if (pinned.value) {
                        PhoneDetailHeader("Series title", Modifier.align(androidx.compose.ui.Alignment.TopCenter))
                        Box(Modifier.align(androidx.compose.ui.Alignment.BottomCenter)
                            .navigationBarsPadding().height(PhoneDetailFooter).fillMaxWidth()
                            .testTag("fixture_footer"))
                    }
                }
            }
        }
        compose.runOnIdle { pinned.value = true }
        compose.onNodeWithText("Episode 11").performScrollTo().assertIsDisplayed()
        val last = compose.onNodeWithText("Episode 11").fetchSemanticsNode().boundsInRoot
        val footer = compose.onNodeWithTag("fixture_footer").fetchSemanticsNode().boundsInRoot
        assertTrue(last.bottom <= footer.top)
        compose.onNodeWithText("Series title").assertIsDisplayed()
    }

    @Test fun directOptInIsReversibleAndDoesNotSetCards() {
        val prefs = RatingDisplayPrefs()
        assertFalse(prefs.phoneDetailScoreEnabled)
        val enabled = prefs.withPhoneDetailScore(true)
        assertTrue(enabled.phoneDetailScoreEnabled)
        assertFalse(enabled.showTorveScoreOnCards)
        assertEquals(enabled, enabled.withPhoneDetailScore(true))
        assertFalse(enabled.withPhoneDetailScore(false).phoneDetailScoreEnabled)
        assertTrue(enabled.copy(showTorveScoreOnCards = true).withPhoneDetailScore(false).showTorveScoreOnCards)
    }

    @Test fun changingOneSurfaceDoesNotEnableTheOther() {
        val cardsOnly = RatingDisplayPrefs().withPhoneCardScore(true)
        assertFalse(cardsOnly.phoneDetailScoreEnabled)
        assertTrue(cardsOnly.showTorveScoreOnCards)
        val stale = RatingDisplayPrefs(showTorveScoreOnCards = true)
        assertFalse(stale.withPhoneDetailScore(true).showTorveScoreOnCards)
        assertTrue(cardsOnly.withPhoneDetailScore(true).withPhoneCardScore(false).phoneDetailScoreEnabled)
    }

    @Test fun posterShowsOneExplicitScoreAndHonorsTheLimit() {
        val prefs = mutableStateOf(RatingDisplayPrefs(maxRatingsOnCard = 1).withPhoneCardScore(true))
        compose.setContent {
            TorveTheme {
                com.torve.android.ui.components.PosterCard(
                    item = MediaItem("fixture", type = MediaType.MOVIE, title = "Clockwork Trial",
                        ratings = MediaRatings(imdbScore = 7.2f)),
                    onClick = {}, cardStyle = CardStyle(ratingPrefs = prefs.value),
                )
            }
        }
        val chip = compose.onNodeWithTag("rating_chip_TORVE", useUnmergedTree = true)
        val imdb = compose.onNodeWithTag("rating_chip_IMDB", useUnmergedTree = true)
        chip.assertIsDisplayed()
        imdb.assertDoesNotExist()
        compose.runOnIdle { prefs.value = prefs.value.withPhoneCardScore(false) }
        chip.assertDoesNotExist()
        imdb.assertIsDisplayed()
    }

    @Test fun fallbackPosterRequiresExplicitChoice() {
        val prefs = mutableStateOf(RatingDisplayPrefs(enabledProviders = listOf(RatingSource.IMDB)))
        compose.setContent {
            TorveTheme { PreferredRatingPills(MediaRatings(metacriticScore = 72), prefs = prefs.value) }
        }
        val chip = compose.onNodeWithTag("rating_chip_TORVE", useUnmergedTree = true)
        chip.assertDoesNotExist()
        compose.runOnIdle { prefs.value = prefs.value.withPhoneDetailScore(true) }
        chip.assertDoesNotExist()
        compose.runOnIdle { prefs.value = prefs.value.copy(showTorveScoreOnCards = true) }
        chip.assertIsDisplayed()
    }

    @Test fun phoneThemesHaveReadableSettingsAndDetailText() {
        val light = mutableStateOf(false)
        val scale = mutableStateOf(1f)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale.value)) {
                TorveTheme(if (light.value) ThemeMode.LIGHT else ThemeMode.DARK) {
                    val colors = MaterialTheme.colorScheme
                    val thumb = colors.outline.luminance()
                    val track = colors.surfaceContainerHighest.luminance()
                    assertTrue((maxOf(thumb, track) + .05f) / (minOf(thumb, track) + .05f) >= 3f)
                    for (bg in listOf(colors.surface, colors.surfaceVariant)) {
                        for (fg in listOf(colors.onSurface, colors.onSurfaceVariant, colors.primary, Torve.colors.textTertiary)) {
                            val x = bg.luminance()
                            val y = fg.luminance()
                            assertTrue((maxOf(x, y) + .05f) / (minOf(x, y) + .05f) >= 4.5f)
                        }
                    }
                    Surface {
                        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            val movie = MediaItem("demo", type = MediaType.MOVIE, title = "Clockwork Trial", year = 2023, runtime = 3)
                            Text(movie.title, style = MaterialTheme.typography.headlineSmall)
                            MobileDetailMetadata(movie, MediaRatings(imdbScore = 7.2f, tmdbScore = 7.2f),
                                RatingDisplayPrefs().withPhoneDetailScore(true))
                        }
                    }
                }
            }
        }
        compose.onNodeWithTag("detail_torve_score").assertIsDisplayed()
        capture("detail")
        compose.runOnIdle { light.value = true; scale.value = 1.5f }
        compose.onNodeWithTag("detail_torve_score").assertIsDisplayed()
        capture("detail-light-large")
    }

    @Test fun browseAndDirectoryScaleWithoutLosingActions() {
        var route = ""
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                TorveTheme(ThemeMode.LIGHT) {
                    Surface(Modifier.width(320.dp)) {
                        Column {
                            PhoneHomeSelector("movies") { route = it }
                            PhoneSettingsDirectory { route = it }
                        }
                    }
                }
            }
        }
        compose.onNodeWithTag("home_content_tv_shows").performClick()
        compose.runOnIdle { assertEquals("tv_shows", route) }
        capture("directory-light")
        compose.onNodeWithTag("settings.directory").performScrollToNode(hasTestTag("settings.group.advanced"))
        compose.onNodeWithTag("settings.group.advanced").performClick()
        compose.runOnIdle { assertEquals("advanced", route) }
    }

    @Test fun guestSignInAtLargeType() {
        var chosen = ""
        compose.setContent { TorveTheme(ThemeMode.DARK) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.35f)) {
                AccountEntryContent(listOf("apple", "google"), "google", false, null, false,
                    onProvider = { chosen = it }, onCancel = {}, onEmail = {}, onSkip = {})
            }
        } }
        compose.onNodeWithText(compose.activity.getString(com.torve.android.R.string.phone_google))
            .performScrollTo().performClick()
        compose.runOnIdle { assertEquals("google", chosen) }
        capture("login")
    }
}
