package com.torve.android.ui.channels

import com.torve.domain.model.Channel
import com.torve.domain.model.ChannelCategory
import com.torve.presentation.channels.ChannelsSubTab
import com.torve.presentation.channels.ChannelsUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MobileLiveGroupTest {
    private val lab = ChannelCategory("Signal Lab", 6)
    private val study = ChannelsUiState(
        selectedPlaylistId = "Study",
        categories = listOf(lab),
        recentlyViewedChannels = listOf(Channel("Plain", "", playlistId = "Test")),
    )

    @Test fun previousPlaylistAndItsHistoryCannotSuppressNewChannels() {
        assertEquals("Signal Lab", study.initialMobileLiveGroup(study.categories, setOf("Test")))
        assertEquals("Signal Lab", study.initialMobileLiveGroup(study.categories, emptySet()))
    }

    @Test fun deliberateCollapseSurvivesReentryToItsPlaylist() {
        assertNull(study.initialMobileLiveGroup(study.categories, setOf("Study")))
    }

    @Test fun existingExpansionIsUntouched() {
        val opened = study.copy(expandedCategories = setOf(lab.name))
        assertNull(opened.initialMobileLiveGroup(opened.categories, emptySet()))
    }

    @Test fun preferSavedGroupOnlyWhenVisibleAndPopulated() {
        val other = ChannelCategory("Other", 2)
        val saved = study.copy(selectedGroup = lab.name, categories = listOf(other, lab))
        assertEquals("Signal Lab", saved.initialMobileLiveGroup(saved.categories, emptySet()))
        assertEquals("Other", saved.initialMobileLiveGroup(listOf(other), emptySet()))
        assertEquals("Other", saved.initialMobileLiveGroup(listOf(lab.copy(channelCount = 0), other), emptySet()))
    }

    @Test fun waitForPlaylistRowsAndLiveTab() {
        assertNull(study.copy(selectedPlaylistId = null).initialMobileLiveGroup(study.categories, emptySet()))
        assertNull(study.initialMobileLiveGroup(emptyList(), emptySet()))
        assertNull(study.copy(selectedSubTab = ChannelsSubTab.GUIDE).initialMobileLiveGroup(study.categories, emptySet()))
    }
}
