package com.torve.android.tv.screens

import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.espresso.Espresso
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.ui.theme.TorveTheme
import com.torve.presentation.settings.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
class FireTvHomeLayoutReentryTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()

    @Test
    fun reorderBackAndReopenFromSettings() {
        assumeTrue(fireSettings)
        compose.setContent {
            TorveTheme(themeMode = ThemeMode.DARK) {
                TvAlignedSettingsPanel(
                    rail = remember { FocusRequester() }, entry = null, isActive = true, railFocused = false,
                    publish = {}, contentFocused = {}, moveToRail = {}, home = {}, ratings = {},
                    profiles = {}, receive = {}, legacyForm = { _, _, _, _, _ -> },
                )
            }
        }
        val row = compose.onNodeWithTag("settings.item.home_layout")
        val editor = hasAnyAncestor(hasTestTag("settings.form.home_layout")) and isFocused()
        fun key(key: Key) = compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        fun title() = compose.onNode(editor).fetchSemanticsNode().config[SemanticsProperties.Text].first().text
        fun checkEditor() {
            compose.waitForIdle()
            compose.onNode(editor).assertIsDisplayed()
        }
        compose.onNodeWithTag("settings.category.appearance").performClick()
        row.performClick()
        checkEditor()
        repeat(9) { key(Key.DirectionDown) }
        val moved = title()
        key(Key.DirectionDown)
        val neighbour = title()
        assertNotEquals(moved, neighbour)
        key(Key.DirectionUp)
        key(Key.DirectionRight)
        key(Key.DirectionDown)
        key(Key.DirectionCenter)
        checkEditor()
        assertEquals(moved, title())
        Espresso.pressBack()
        row.assertIsFocused()
        key(Key.DirectionCenter)
        checkEditor()
        assertEquals(moved, title())
        key(Key.DirectionUp)
        assertEquals(neighbour, title())
        key(Key.DirectionDown)
        Espresso.pressBack()
        row.assertIsFocused()
        key(Key.DirectionRight)
        checkEditor()
        assertEquals(moved, title())
    }
}
