package com.torve.android.tv.focus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvLibraryFocusPolicyTest {
    @Test fun primaryCollectionsStayAvailableWithoutConnections() {
        val tabs = TvLibraryFocusPolicy.tabsForFeatures(com.torve.presentation.settings.OptionalAppFeatures(channels = false, arrStack = false))
        assertEquals(listOf(TvLibraryTab.WATCHLIST, TvLibraryTab.FAVORITES, TvLibraryTab.CONTINUE, TvLibraryTab.HISTORY, TvLibraryTab.VOD), tabs)
        assertEquals(TvLibraryTab.HISTORY, TvLibraryFocusPolicy.restoreCanonicalTab(3, tabs))
        assertEquals(TvLibraryTab.WATCHLIST, TvLibraryFocusPolicy.restoreTab(TvLibraryTab.REQUESTS.name, tabs))
    }
    @Test fun staleSavedIndexIsSafe() {
        assertEquals(TvLibraryTab.VOD, TvLibraryFocusPolicy.tabAt(99))
        assertEquals(TvLibraryTab.WATCHLIST, TvLibraryFocusPolicy.tabAt(-1))
    }
    @Test fun iptvVodRemainsReachableAndExistingSavedTabsKeepTheirIndices() {
        for (loaded in listOf(false, true)) {
            for (channels in listOf(false, true)) {
                val tabs = TvLibraryFocusPolicy.tabsForFeatures(
                    com.torve.presentation.settings.OptionalAppFeatures(channels = channels), loaded,
                )
                assertTrue(TvLibraryTab.VOD in tabs)
                assertEquals(TvLibraryTab.VOD, TvLibraryFocusPolicy.restoreTab("VOD", tabs))
                assertEquals(TvLibraryTab.CONTINUE, TvLibraryFocusPolicy.restoreCanonicalTab(2, tabs))
                assertEquals(TvLibraryTab.HISTORY, TvLibraryFocusPolicy.restoreCanonicalTab(3, tabs))
            }
        }
    }
    @Test
    fun clickFocusRestoresOnlyToTheSelectedTab() {
        assertTrue(TvLibraryFocusPolicy.shouldRestoreClickedTab(2, 2))
        assertFalse(TvLibraryFocusPolicy.shouldRestoreClickedTab(1, 2))
        assertFalse(TvLibraryFocusPolicy.shouldRestoreClickedTab(null, 2))
    }
}
