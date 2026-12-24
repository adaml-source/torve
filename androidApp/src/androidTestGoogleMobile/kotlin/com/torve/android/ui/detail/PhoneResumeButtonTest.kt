package com.torve.android.ui.detail

import android.content.res.Configuration
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material3.Icon
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.torve.android.R
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.ui.components.MobileGlassButton
import com.torve.android.ui.theme.TorveTheme
import com.torve.presentation.settings.ThemeMode
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.Locale

class PhoneResumeButtonTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()

    @Test fun resumeTimeStaysVisibleBesideSecondaryActions() {
        data class Case(val width: Int, val scale: Float, val language: String, val time: String)
        // The signed 411 dp phone leaves 371 dp after the detail page's side insets.
        val cases = listOf(
            Case(371, 1f, "en", "0:35"),
            Case(320, 1.3f, "de", "1:23:45"),
            Case(280, 1f, "tr", "1:23:45"),
        )
        val scenario = mutableStateOf(cases.first())
        var clicks = 0
        fun label(case: Case): String {
            val activity = compose.activity
            val config = Configuration(activity.resources.configuration).apply { setLocale(Locale(case.language)) }
            return activity.createConfigurationContext(config).getString(R.string.detail_resume_position, case.time)
        }
        val labels = cases.associateWith(::label)
        compose.setContent {
            val case = scenario.value
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, case.scale)) {
                TorveTheme(ThemeMode.DARK) {
                    DetailSecondaryActions(
                        title = "Fixture", actions = emptyList(), modifier = Modifier.width(case.width.dp),
                        onTrailer = {}, onDownload = {},
                        watchlistAction = DetailSecondaryActionSpec("Watchlist", Icons.Rounded.BookmarkBorder,
                            Color.Transparent, Color.White, onClick = {}),
                        primaryContent = {
                            MobileGlassButton(onClick = { clicks++ }, accented = true,
                                modifier = Modifier.weight(1f).testTag("primary"),
                                contentPadding = PaddingValues(horizontal = 12.dp)) {
                                Icon(Icons.Default.PlayArrow, null, Modifier.size(22.dp))
                                Spacer(Modifier.width(8.dp))
                                DetailPlaybackButtonLabel(labels.getValue(case))
                            }
                        },
                    )
                }
            }
        }
        cases.forEach { case ->
            compose.runOnIdle { scenario.value = case }
            val full = labels.getValue(case)
            val results = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(full, useUnmergedTree = true).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            val layout = results.single()
            val last = layout.lineCount - 1
            assertFalse("Ellipsis in $case", (0..last).any { layout.isLineEllipsized(it) })
            assertEquals("Incomplete label in $case", full.length, layout.getLineEnd(last, visibleEnd = true))
            val start = full.indexOf(case.time)
            assertEquals("Split timestamp in $case", layout.getLineForOffset(start),
                layout.getLineForOffset(start + case.time.length - 1))
            compose.onNodeWithTag("primary").assertTextEquals(full).performClick()
            compose.onNodeWithContentDescription("Watchlist").assertIsDisplayed().assertHasClickAction()
            listOf("detail_trailer_button", "detail_download", "detail_more").forEach {
                compose.onNodeWithTag(it).assertIsDisplayed().assertHasClickAction()
            }
        }
        compose.runOnIdle { assertEquals(cases.size, clicks) }
    }
}
