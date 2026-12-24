package com.torve.presentation.providerhealth

import com.torve.domain.model.ChannelCategory
import com.torve.presentation.channels.ChannelsStateRelay
import com.torve.presentation.channels.ChannelsUiState
import com.torve.presentation.channels.EpgState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class IptvHealthRefreshTest {
    private val both = listOf("iptv:active", "iptv:epg")

    @Test
    fun checksAgainOnceChannelsArriveAndWhenTheGuideSettles() = runTest {
        val relay = ChannelsStateRelay()
        val checked = mutableListOf<String>()
        backgroundScope.launch { IptvHealthRefresh(relay.states, { checked += it }).observe() }
        val state = MutableStateFlow(ChannelsUiState(selectedPlaylistId = "p1", isLoadingChannels = true))
        relay.attach(state)
        advanceTimeBy(1_000); runCurrent()
        assertEquals(emptyList(), checked)

        state.value = state.value.copy(isLoadingChannels = false, epgState = EpgState.Loading,
            categories = listOf(ChannelCategory("News", 42)))
        advanceTimeBy(1_000); runCurrent()
        assertEquals(both, checked)

        // Browsing must not cause more checks.
        state.value = state.value.copy(categories = listOf(ChannelCategory("News", 42), ChannelCategory("Sport", 3)))
        advanceTimeBy(1_000); runCurrent()
        assertEquals(both, checked)

        state.value = state.value.copy(epgState = EpgState.Loaded("fixture", 1, 1, 1, 0))
        advanceTimeBy(1_000); runCurrent()
        assertEquals(both + both, checked)
    }
}
