package com.torve.android.tv.screens

import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.torve.android.R
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.tv.settings.TvSubtitlePosition
import com.torve.android.tv.settings.setTvSubtitlePosition
import com.torve.android.tv.settings.supportsTvSubtitlePosition
import com.torve.android.tv.settings.tvSubtitlePosition
import com.torve.android.ui.theme.TorveTheme
import com.torve.presentation.settings.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class FireTvSubtitlePositionSettingsTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()

    @Test
    fun subtitlePositionCanBeChangedAndReopened() {
        assumeTrue(supportsTvSubtitlePosition)
        val context = compose.activity
        val previousPosition = tvSubtitlePosition(context)
        val title = context.getString(R.string.tv_subtitle_position)
        val top = context.getString(R.string.tv_subtitle_position_top)
        val bottom = context.getString(R.string.tv_subtitle_position_bottom)
        val inPicker = hasAnyAncestor(hasTestTag("settings.choice"))
        try {
            setTvSubtitlePosition(context, TvSubtitlePosition.BOTTOM)
            compose.setContent {
                TorveTheme(themeMode = ThemeMode.DARK) {
                    TvAlignedSettingsPanel(
                        rail = remember { FocusRequester() }, entry = null, isActive = true, railFocused = false,
                        publish = {}, contentFocused = {}, moveToRail = {}, home = {}, ratings = {},
                        profiles = {}, receive = {}, legacyForm = { _, _, _, _, _ -> },
                    )
                }
            }
            compose.onNodeWithTag("settings.category.playback").performClick()
            compose.onNodeWithTag("settings.item.audio").performClick()
            compose.onNodeWithText(title).performScrollTo().performClick()
            compose.onNode(hasText("✓  $bottom") and inPicker).assertIsDisplayed()
            compose.onNode(hasText(top) and inPicker).performClick()
            assertEquals(TvSubtitlePosition.TOP, tvSubtitlePosition(context))

            compose.onNodeWithText(title).performClick()
            compose.onNode(hasText("✓  $top") and inPicker).assertIsDisplayed()
            compose.onNode(hasText(bottom) and inPicker).performClick()
            assertEquals(TvSubtitlePosition.BOTTOM, tvSubtitlePosition(context))
        } finally {
            setTvSubtitlePosition(context, previousPosition)
        }
    }
}
