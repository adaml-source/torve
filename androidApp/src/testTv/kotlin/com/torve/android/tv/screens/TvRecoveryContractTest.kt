package com.torve.android.tv.screens

import com.torve.android.ui.community.SettingsMenus
import com.torve.domain.model.HomeSection
import com.torve.domain.model.HomeSectionConfig
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.presentation.home.HomeUiState
import com.torve.presentation.settings.OptionalAppFeatures
import com.torve.presentation.watching.ContinueWatchingEntry
import org.junit.Assert.*
import org.junit.Test

class TvRecoveryContractTest {
    @Test fun listAndGuideKeepTheFocusedRowFullyInsideTheMeasuredPage() {
        for (total in listOf(1, 6, 8, 24_999)) {
            for (capacity in 1..7) {
                val last = total - 1
                val first = tvGuideFirstRow(last, 0, total, capacity)
                assertEquals((total - capacity).coerceAtLeast(0), first)
                assertTrue(last in first until first + capacity)
                assertEquals(0, tvGuideFirstRow(0, first, total, capacity))
            }
        }
        assertEquals(4, tvGuideFirstRow(selected = 5, first = 0, total = 8, capacity = 2))
        assertEquals(1, tvGuideFirstRow(selected = 5, first = 4, total = 8, capacity = 7))
    }

    @Test fun firstUseAndUnavailableConfiguredCatalogueHaveDifferentActions() {
        val firstUse = tvSetupActions(OptionalAppFeatures(), configured = false)
        assertEquals(listOf(TvSetupAction.PLAYLIST, TvSetupAction.SERVERS, TvSetupAction.EXTENSION,
            TvSetupAction.CATALOGUE, TvSetupAction.SKIP), firstUse)
        val configured = tvSetupActions(OptionalAppFeatures(), configured = true)
        assertEquals(listOf(TvSetupAction.REFRESH) + firstUse, configured)
        assertEquals(listOf(TvSetupAction.EXTENSION, TvSetupAction.CATALOGUE, TvSetupAction.SKIP),
            tvSetupActions(OptionalAppFeatures(channels = false, jellyfin = false), configured = false))
    }

    @Test fun everySetupChoiceFindsTheRightSettingsPageInBothMenus() {
        for (menu in listOf(tvSettingsGroups, fireSettingsGroups.withFireForms())) {
            val pages = tvSetupActions(OptionalAppFeatures(), configured = false)
                .filter { it != TvSetupAction.SKIP }
                .map { requireNotNull(tvSettingsEntry(menu, it.settingsAction)) }
            assertEquals(listOf("channels", "servers", "manifest", "catalogue"), pages.map { it.id })
            assertEquals(listOf("Channels", null, "manifest", "catalogue"), pages.map { it.action })
            assertTrue(pages[1].children.map { it.action }.containsAll(listOf("Jellyfin", "Plex", "Emby")))
            assertEquals("extensions", SettingsMenus.parent(menu, "catalogue")?.id)
            assertNull(tvSettingsEntry(menu, "missing"))
            assertNull(tvSettingsEntry(menu, TvSetupAction.SKIP.settingsAction))
        }
    }

    @Test fun mergedResumeRowHasEpisodeIdentityEvenWithoutASynopsisOrLogo() {
        val series = MediaItem(id = "s", type = MediaType.SERIES, title = "Station", posterUrl = "/s.jpg")
        val film = MediaItem(id = "m", type = MediaType.MOVIE, title = "Film", posterUrl = "/m.jpg")
        val row = buildTvHomeRails(
            HomeUiState(), listOf(HomeSectionConfig(HomeSection.CONTINUE_WATCHING, true, 0)),
            emptyList(), emptyList(), queue = listOf(
                ContinueWatchingEntry(series, season = 2, episode = 9, progressPercent = .33f, positionMs = 93000),
                ContinueWatchingEntry(film, positionMs = 15000),
            ),
        ).single { it.key == "continue_watching" }
        assertEquals(mapOf("s" to "S2 E9"), row.episodeCodeByMediaId)
        assertEquals("Station", row.items.first { it.id == "s" }.title)
        assertEquals(.33f, row.progressByMediaId["s"])
        assertTrue(row.episodeSynopsisByMediaId.isEmpty())
    }
}
