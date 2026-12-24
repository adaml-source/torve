package com.torve.presentation.providerhealth

import com.torve.presentation.channels.ChannelsUiState
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map

/**
 * Checks the playlist and guide rows again once channels have arrived or the guide has settled. A check
 * made during the first import finds no channels, and its warning would otherwise stay until a restart.
 */
class IptvHealthRefresh(
    private val states: Flow<ChannelsUiState>,
    private val recheck: suspend (String) -> Unit,
    private val debounceMs: Long = 500L,
) {
    @OptIn(FlowPreview::class)
    suspend fun observe() {
        states.map(::loadedCatalogue).distinctUntilChanged().debounce(debounceMs).filterNotNull().collect {
            recheck("iptv:active")
            recheck("iptv:epg")
        }
    }

    private fun loadedCatalogue(state: ChannelsUiState): Any? {
        val hasChannels = state.channels.isNotEmpty() || state.categories.isNotEmpty() ||
            state.groupedChannels.isNotEmpty() || state.categoryChannels.isNotEmpty() ||
            state.playlists.any { it.id == state.selectedPlaylistId && it.channelCount > 0 }
        return if (hasChannels && !state.isLoadingChannels) state.selectedPlaylistId to state.epgState::class else null
    }
}
