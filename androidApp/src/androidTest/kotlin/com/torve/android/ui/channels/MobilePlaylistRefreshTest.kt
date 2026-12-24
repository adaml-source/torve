package com.torve.android.ui.channels

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.torve.android.R
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.ui.theme.TorveTheme
import com.torve.domain.model.Channel
import com.torve.domain.model.ChannelContentType
import com.torve.domain.model.ChannelPlaylist
import com.torve.domain.model.EnrichedChannel
import com.torve.domain.model.EpgData
import com.torve.domain.model.EpgProgramme
import com.torve.domain.repository.ChannelRepository
import com.torve.domain.repository.PlaylistAddProgress
import com.torve.domain.repository.PreferencesRepository
import com.torve.presentation.channels.ChannelsViewModel
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class MobilePlaylistRefreshTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()
    private val source = RefreshSource()
    private val model = ChannelsViewModel(source, object : PreferencesRepository {
        override suspend fun getString(key: String): String? = null
        override suspend fun setString(key: String, value: String) = Unit
        override suspend fun remove(key: String) = Unit
    })

    @After fun stop() {
        compose.runOnIdle { model.stopBackgroundUpdates() }
    }

    private fun openLive() {
        compose.setContent { TorveTheme { ChannelsScreen(onChannelPlay = {}, viewModel = model) } }
        waitForStation("West")
        retry().assertDoesNotExist()
    }

    private fun waitForStation(name: String) {
        compose.waitUntil(5_000) {
            val state = model.state.value
            !state.isLoadingChannels && state.categories.singleOrNull()?.channels?.singleOrNull()?.channel?.name == name
        }
        compose.onNodeWithText(name).assertIsDisplayed().assertHasClickAction()
    }

    private fun refresh() {
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.channels_refresh)).performClick()
        compose.waitUntil(5_000) { source.requests.isNotEmpty() }
    }

    private fun retry() = compose.onNodeWithText(compose.activity.getString(R.string.common_retry))
    private fun failure() = compose.onNodeWithText(compose.activity.getString(R.string.error_network_failure))

    private fun finishFailedRefresh() {
        source.firstAttempt.complete(Unit)
        compose.waitUntil(5_000) { !model.state.value.isLoadingChannels }
    }

    @Test fun failedRefreshKeepsStationAndRetryReloadsTheSamePlaylistOnce() {
        openLive()
        refresh()
        finishFailedRefresh()
        waitForStation("West")
        failure().assertIsDisplayed().assert(
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        )
        compose.onNodeWithText("InertMarker", substring = true, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("InertMarker", substring = true, useUnmergedTree = true).assertDoesNotExist()
        retry().assertIsDisplayed().assertHasClickAction().performClick()
        waitForStation("West HD")
        assertEquals(listOf("A", "A"), source.requests.toList())
        failure().assertDoesNotExist()
        retry().assertDoesNotExist()
    }

    @Test fun switchingPlaylistsDropsTheNoticeAndAGroupReadCannotRecreateIt() {
        openLive()
        refresh()
        finishFailedRefresh()
        retry().assertIsDisplayed()
        compose.onNodeWithText("List B").performClick()
        waitForStation("East")
        failure().assertDoesNotExist()
        retry().assertDoesNotExist()
        compose.runOnIdle { model.loadCategoryChannels("Missing") }
        compose.waitUntil(5_000) { model.state.value.error != null && !model.state.value.isLoadingChannels }
        retry().assertDoesNotExist()
        assertEquals(listOf("A"), source.requests.toList())
    }

    @Test fun lateRefreshFailureDoesNotBecomeAnAddError() {
        openLive()
        refresh()
        // Settings opens the same Add dialog while the request is in flight.
        compose.runOnIdle { model.showAddPlaylistDialog() }
        compose.onNodeWithText(compose.activity.getString(R.string.channels_add_title)).assertIsDisplayed()
        finishFailedRefresh()
        assertNull(model.state.value.error)
        failure().assertDoesNotExist()
        retry().assertDoesNotExist()
    }
}

/** Only repository I/O is substituted. No account, HTTP, persistent storage or real media. */
private class RefreshSource : ChannelRepository {
    val requests = CopyOnWriteArrayList<String>()
    val firstAttempt = CompletableDeferred<Unit>()
    @Volatile private var west = "West"

    override suspend fun getPlaylists() = listOf("A", "B").map {
        ChannelPlaylist(it, "List $it", "fixture:$it", channelCount = 1, lastUpdated = System.currentTimeMillis())
    }
    override suspend fun refreshPlaylist(playlistId: String) {
        requests.add(playlistId)
        if (requests.size == 1) {
            firstAttempt.await()
            error("network InertMarker")
        }
        west = "West HD"
    }
    override suspend fun getChannels(playlistId: String) = listOf(
        Channel(if (playlistId == "A") west else "East", "fixture:$playlistId", groupTitle = "News",
            playlistId = playlistId, contentType = ChannelContentType.LIVE)
    )
    override suspend fun getChannelsForCategory(playlistId: String, categoryName: String): List<Channel> {
        if (categoryName == "Missing") error("group read failed")
        return getChannels(playlistId)
    }
    override suspend fun getChannelsByGroup(playlistId: String) = mapOf("News" to getChannels(playlistId))
    override suspend fun getEnrichedChannels(playlistId: String) = getChannels(playlistId).map { EnrichedChannel(it) }
    override suspend fun getChannelsByContentType(playlistId: String, type: ChannelContentType) =
        getEnrichedChannels(playlistId).filter { it.channel.contentType == type }
    override suspend fun getLiveCategoryCounts(playlistId: String) = listOf("News" to 1L)
    override suspend fun getCategoryCounts(playlistId: String) = getLiveCategoryCounts(playlistId)
    override suspend fun getVodCategoryCounts(playlistId: String) = emptyList<Pair<String, Long>>()
    override suspend fun getTotalChannelCount(playlistId: String) = 1L
    override suspend fun searchChannels(query: String) = emptyList<Channel>()
    override suspend fun getFavorites() = emptyList<Channel>()
    override suspend fun getRecentlyViewedChannels(limit: Long) = emptyList<Channel>()
    override suspend fun getEpg(playlistId: String) = EpgData()
    override suspend fun getEpgLoadError(playlistId: String): String? = null
    override suspend fun getProgrammes(channelId: String) = emptyList<EpgProgramme>()
    override suspend fun refreshEpg(playlistId: String, hiddenChannelIds: Set<String>) = Unit
    override suspend fun updatePlaylistEpgUrl(playlistId: String, epgUrl: String?) = Unit
    override suspend fun addFavorite(channel: Channel) = Unit
    override suspend fun removeFavorite(channelId: String) = Unit
    override suspend fun isFavorite(channelId: String) = false
    override suspend fun recordChannelViewed(channel: Channel) = Unit
    override suspend fun clearRecentlyViewedChannels() = Unit
    override suspend fun clearAll() = Unit
    override suspend fun removePlaylist(id: String) = Unit
    override fun syncHiddenChannelsToDb(hiddenIds: Set<String>) = Unit
    override fun getHiddenChannelIds() = emptySet<String>()
    override suspend fun addPlaylist(name: String, url: String, epgUrl: String?, id: String?,
        onProgress: ((PlaylistAddProgress) -> Unit)?): ChannelPlaylist = error("Unexpected import")
    override suspend fun addXtreamPlaylist(name: String, server: String, username: String,
        password: String, id: String?, epgUrl: String?): ChannelPlaylist = error("Unexpected import")
}
