package com.torve.android.tv.screens

import com.torve.domain.repository.ChannelPlaylistSummary
import com.torve.presentation.settings.OptionalAppFeatures
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TvHomeLiveContractTest {
    private val region = ChannelPlaylistSummary("region", "Region", 6, "m3u")

    @Test fun liveBecomesPrimaryAfterImportWithoutReplacingSetupOrEnablingRefresh() {
        val features = OptionalAppFeatures()
        val firstUse = tvSetupActions(features, configured = false)
        val imported = tvSetupActions(features, configured = false, hasLive = true)
        assertEquals(listOf(TvSetupAction.LIVE) + firstUse, imported)
        assertNull(imported.first().settingsAction)
        assertFalse(TvSetupAction.REFRESH in imported)
    }

    @Test fun catalogueRecoveryAndHiddenLiveKeepTheirExistingRules() {
        val features = OptionalAppFeatures()
        val retry = tvSetupActions(features, configured = true, hasLive = true)
        assertEquals(TvSetupAction.REFRESH, retry.first())
        assertEquals(1, retry.count { it == TvSetupAction.LIVE })
        val hidden = features.copy(channels = false)
        assertEquals(tvSetupActions(hidden, configured = false),
            tvSetupActions(hidden, configured = false, hasLive = true))
    }

    @Test fun onlyPopulatedLiveGroupsQualifyEvenWithoutGuideData() = runBlocking {
        assertFalse(tvHomeHasLiveChannels(emptyList()) { error("No playlist") })
        assertFalse(tvHomeHasLiveChannels(listOf(region.copy(channelCount = 0))) { error("Empty playlist") })
        assertFalse(tvHomeHasLiveChannels(listOf(region)) { emptyList() })
        assertFalse(tvHomeHasLiveChannels(listOf(region)) {
            listOf("Empty" to 0L, "VOD" to 2L, "vod:Movies" to 4L)
        })
        assertTrue(tvHomeHasLiveChannels(listOf(region.copy(id = "movies"), region)) { id ->
            if (id == "region") listOf("Signal Lab" to 6L) else emptyList()
        })
    }
}
