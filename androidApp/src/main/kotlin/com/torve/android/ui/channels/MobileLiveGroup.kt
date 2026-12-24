package com.torve.android.ui.channels

import com.torve.domain.model.ChannelCategory
import com.torve.presentation.channels.ChannelsSubTab
import com.torve.presentation.channels.ChannelsUiState

internal fun ChannelsUiState.initialMobileLiveGroup(
    visibleCategories: List<ChannelCategory>,
    collapsedPlaylists: Set<String>,
): String? {
    if (selectedSubTab != ChannelsSubTab.LIVE || expandedCategories.isNotEmpty() ||
        selectedPlaylistId == null || selectedPlaylistId in collapsedPlaylists
    ) return null

    return visibleCategories.firstOrNull { it.channelCount > 0 && it.name == selectedGroup }?.name
        ?: visibleCategories.firstOrNull { it.channelCount > 0 }?.name
}
