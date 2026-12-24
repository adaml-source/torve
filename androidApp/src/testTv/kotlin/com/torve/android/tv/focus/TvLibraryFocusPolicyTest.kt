package com.torve.android.tv.focus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvLibraryFocusPolicyTest {
    @Test
    fun visibleTabsMatchTheLibrarySubsections() {
        assertEquals(
            listOf(
                TvLibraryTab.WATCHLIST,
                TvLibraryTab.FAVORITES,
                TvLibraryTab.CONTINUE,
                TvLibraryTab.HISTORY,
                TvLibraryTab.VOD,
            ),
            TvLibraryFocusPolicy.visibleTabs,
        )
    }

    @Test
    fun newOrderRestoresOldFavoriteAndContinueIndexesByIdentity() {
        val tabs = TvLibraryFocusPolicy.displayOrder
        assertEquals(TvLibraryFocusPolicy.visibleTabs.toSet(), tabs.toSet())
        assertEquals(TvLibraryTab.CONTINUE, tabs[1])
        assertEquals(TvLibraryTab.FAVORITES, TvLibraryFocusPolicy.restoreCanonicalTab(1, tabs))
        assertEquals(TvLibraryTab.CONTINUE, TvLibraryFocusPolicy.restoreCanonicalTab(2, tabs))
    }

    @Test
    fun previewRespectsTheProfileAndTheVodOverride() {
        val preview = com.torve.android.tv.settings.TvFocusPreviewPolicy(choices = mapOf(
            "page:library" to true, "row:library:vod" to false, "page:mediaServers" to false))
        assertTrue(preview.enabled("library", "watchlist_movies"))
        assertFalse(preview.enabled("library", "vod"))
        assertFalse(preview.enabled("mediaServers"))
        assertTrue(preview.copy(global = true).enabled("mediaServers"))
    }

    @Test
    fun staleSavedIndexClampsToLastVisibleTab() {
        assertEquals(TvLibraryTab.VOD, TvLibraryFocusPolicy.tabAt(99))
        assertEquals(TvLibraryTab.WATCHLIST, TvLibraryFocusPolicy.tabAt(-1))
    }

    @Test
    fun clickFocusRestoresOnlyToTheSelectedTab() {
        assertTrue(TvLibraryFocusPolicy.shouldRestoreClickedTab(2, 2))
        assertFalse(TvLibraryFocusPolicy.shouldRestoreClickedTab(1, 2))
        assertFalse(TvLibraryFocusPolicy.shouldRestoreClickedTab(null, 2))
    }
}
