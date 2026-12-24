package com.torve.android.tv.screens

import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.torve.android.R
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.tv.focus.rememberTvSettingsFocusStateMachine
import com.torve.android.ui.theme.TorveTheme
import com.torve.presentation.channels.ChannelsViewModel
import com.torve.presentation.settings.ThemeMode
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.koin.mp.KoinPlatform

/** Isolated empty or populated guest. The inert marker is never submitted. */
class PlaylistPrivacyTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()

    @Test fun providerInputIsPrivateAndClosingInlineFormDiscardsIt() {
        val model = KoinPlatform.getKoin().get<ChannelsViewModel>()
        val context = compose.activity
        val add = context.getString(R.string.tv_settings_add_playlist_action)
        // Empty profiles show a text card. Existing playlists use a labelled plus icon.
        val addAction = hasText(add) or hasContentDescription(add)
        val provider = context.getString(R.string.tv_settings_playlist_type_xtream)
        val password = context.getString(R.string.tv_settings_xtream_password)
        val username = context.getString(R.string.tv_settings_xtream_username)
        val isPrivate = SemanticsMatcher.keyIsDefined(SemanticsProperties.Password)
        compose.setContent {
            TorveTheme(themeMode = ThemeMode.DARK) {
                TvSettingsScreen(
                    railFocusRequester = remember { FocusRequester() },
                    onFirstContentRequester = {}, onContentFocused = {},
                    embeddedCategory = TvSettingsCategory.LIBRARY,
                    settingsFocusController = rememberTvSettingsFocusStateMachine(
                        "privacy_test", TvSettingsCategory.LIBRARY),
                    channelsViewModel = model,
                )
            }
        }
        compose.onNodeWithTag("tv_settings_list").performScrollToKey("active_playlist")
        compose.onNode(addAction).performScrollTo().performClick()
        compose.runOnIdle { assertTrue(model.state.value.showAddPlaylist) }
        compose.onNodeWithText(provider).performScrollTo().performClick()
        val field = compose.onNodeWithText(password)
        fun assertOnlyPasswordIsPrivate() {
            // A populated settings list scrolls when the provider form grows and its label moves.
            field.performScrollTo().assertIsDisplayed()
            compose.waitForIdle()
            val nodes = compose.onAllNodes(isPrivate, useUnmergedTree = true).fetchSemanticsNodes()
            val bounds = nodes.map { it.boundsInRoot }.distinct()
            // The navigation wrapper and the read-only editor may both carry Password.
            // They must describe one field, never an adjacent public input.
            val target = field.fetchSemanticsNode().boundsInRoot
            assertTrue("Password nodes $bounds, expected field $target",
                bounds.size == 1 && bounds.single().contains(target.center))
        }
        assertOnlyPasswordIsPrivate()
        compose.runOnIdle { model.setNewXtreamPassword("EXAMPLE") }
        assertOnlyPasswordIsPrivate()
        compose.onNodeWithText(username).performScrollTo().assert(isPrivate.not())
        compose.onNodeWithTag("tv_settings_list").performScrollToKey("active_playlist")
        compose.onNode(addAction).performScrollTo().performClick()
        compose.runOnIdle {
            assertTrue(!model.state.value.showAddPlaylist)
            assertTrue(model.state.value.newXtreamPassword.isEmpty())
        }
    }
}
