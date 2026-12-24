package com.torve.android.ui.channels

import android.content.res.Configuration
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.torve.android.R
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.ui.settings.MobilePlaylistSettingsRow
import com.torve.android.ui.theme.TorveTheme
import com.torve.domain.model.Channel
import com.torve.domain.model.ChannelCategory
import com.torve.domain.model.ChannelPlaylist
import com.torve.domain.model.EnrichedChannel
import com.torve.presentation.channels.ChannelsViewMode
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MobileLiveDensityTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()

    @Test fun recentRailAndDockLeaveSixShortStationRowsFullyVisible() {
        val channels = (0..5).map { EnrichedChannel(Channel("Signal $it", "fixture$it", playlistId = "Study")) }
        val group = ChannelCategory("Signal Lab", channels.size, channels = channels)
        val playing = mutableStateOf(false)
        compose.setContent {
            val portrait = Configuration(LocalConfiguration.current).apply {
                orientation = Configuration.ORIENTATION_PORTRAIT
            }
            CompositionLocalProvider(LocalConfiguration provides portrait, LocalDensity provides Density(2.625f, 1f)) {
                TorveTheme {
                    ChannelsLiveContent(
                        categories = listOf(group), expandedCategories = setOf(group.name),
                        searchQuery = "", searchResults = emptyList(), isLoading = false,
                        viewMode = ChannelsViewMode.LIST,
                        onToggleCategory = {}, onSearchQueryChange = {}, onClearSearch = {}, onToggleViewMode = {},
                        onChannelPlay = { playing.value = true }, onChannelFavorite = {},
                        recentChannels = if (playing.value) listOf(channels.last().channel) else emptyList(),
                        // Approximate the Galaxy portrait viewport below tabs with a measured dock.
                        modifier = Modifier.requiredSize(411.dp, if (playing.value) 540.dp else 633.dp),
                    )
                }
            }
        }
        compose.onNodeWithText("Signal 5").performClick()
        compose.onAllNodesWithText("Signal 5").assertCountEquals(2)
        val row = compose.onAllNodesWithText("Signal 5")[1].fetchSemanticsNode()
        val bounds = row.boundsInRoot
        assertTrue("Last row clipped at $bounds", bounds.height == row.size.height.toFloat())
        assertTrue("Station requires a 48 dp target", bounds.height >= 126f)
    }

    @Test fun programmeGuideAndConfirmedRemovalAreSeparateActions() {
        val playlist = ChannelPlaylist("a", "Study", "fixture:a", channelCount = 6)
        var guides = 0
        var removals = 0
        compose.setContent {
            TorveTheme {
                MobilePlaylistSettingsRow(playlist, onGuide = { guides++ }, onRemove = { removals++ })
            }
        }
        val title = compose.activity.getString(R.string.tv_settings_remove_playlist_title, playlist.name)
        val remove = compose.onNodeWithContentDescription(title)
        val guide = compose.onNodeWithText(compose.activity.getString(R.string.channels_playlist_guide))
        guide.performClick()
        compose.runOnIdle { assertEquals(1, guides) }
        remove.performClick()
        compose.onNodeWithText(title).assertIsDisplayed()
        compose.onNodeWithText(compose.activity.getString(R.string.common_cancel)).performClick()
        compose.runOnIdle { assertEquals(0, removals) }
        remove.performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.tv_settings_remove_playlist_action)).performClick()
        compose.runOnIdle { assertEquals(1, removals) }
        compose.onNodeWithText(title).assertDoesNotExist()
    }

    @Test fun portraitShowsFourRowsAndSeparateActionsWithPlayback() {
        val channels = (1..12).map { EnrichedChannel(Channel("Test $it", "fixture$it", playlistId = "Matrix")) }
        val group = ChannelCategory("Group 1", channels.size, channels = channels)
        val height = mutableStateOf(454.dp)
        var played: Channel? = null
        var favourite: Channel? = null
        // Remaining G9 viewport below tabs, including the search row. Playback reserves 93 dp.
        compose.setContent {
            val portrait = Configuration(LocalConfiguration.current).apply {
                orientation = Configuration.ORIENTATION_PORTRAIT
            }
            CompositionLocalProvider(LocalConfiguration provides portrait, LocalDensity provides Density(2.625f, 1f)) {
                TorveTheme {
                    ChannelsLiveContent(
                        categories = listOf(group),
                        expandedCategories = setOf(group.name),
                        searchQuery = "",
                        searchResults = emptyList(),
                        isLoading = false,
                        viewMode = ChannelsViewMode.LIST,
                        onToggleCategory = {},
                        onSearchQueryChange = {},
                        onClearSearch = {},
                        onToggleViewMode = {},
                        onChannelPlay = { played = it },
                        onChannelFavorite = { favourite = it },
                        modifier = Modifier.requiredSize(411.dp, height.value),
                        recentChannels = listOf(Channel("Signal 0", "recent", playlistId = "Study")),
                    )
                }
            }
        }
        val list = compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText(group.name)))
        fun assertRows() {
            val viewport = list.fetchSemanticsNode().boundsInRoot
            for (i in 1..4) {
                val row = compose.onNode(hasText("Test $i") and hasClickAction()).fetchSemanticsNode()
                val bounds = row.boundsInRoot
                assertTrue("Test $i clipped in $viewport", bounds.height == row.size.height.toFloat())
                assertTrue(bounds.top >= viewport.top && bounds.bottom <= viewport.bottom)
                assertTrue(bounds.height >= 126f)
            }
        }
        compose.onNodeWithText("Signal 0").assertIsDisplayed()
        assertRows()
        compose.runOnIdle { height.value = 361.dp }
        list.performScrollToIndex(1) // Move only recent history offscreen.
        assertRows()
        val groupBounds = compose.onNodeWithText(group.name).fetchSemanticsNode().boundsInRoot
        assertTrue(groupBounds.height >= 126f)
        val heart = compose.onAllNodesWithContentDescription(compose.activity.getString(R.string.channels_favorite_cd))[0]
        val target = heart.fetchSemanticsNode().boundsInRoot
        assertTrue(target.width >= 126f && target.height >= 126f)
        heart.performClick()
        compose.runOnIdle {
            assertEquals(channels.first().channel, favourite)
            assertNull(played)
        }
        compose.onNodeWithText("Test 12").apply {
            list.performScrollToIndex(13)
            assertIsDisplayed().performClick()
        }
        compose.runOnIdle { assertEquals(channels.last().channel, played) }
    }
}
