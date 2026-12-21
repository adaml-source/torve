package com.torve.android.player

import com.torve.data.integrations.ServerLibraryTrack
import org.junit.Assert.*
import org.junit.Test

class PlexQualityPolicyTest {
    private val policy = PlexQualityPolicy(2160, listOf(PlexTier(2160, false),
        PlexTier(1080, false), PlexTier(720, true)))

    @Test fun startupWaitsLongerThanARebuffer() {
        assertNull(policy.stalled(0, true, true, false))
        assertNull(policy.stalled(17_999, true, true, false))
        assertEquals(1080, policy.stalled(18_000, true, true, false))
        policy.selected(1080, locked = false, automaticStep = true)
        assertNull(policy.stalled(20_000, true, true, true))
        assertNull(policy.stalled(29_999, true, true, true))
        assertEquals(720, policy.stalled(30_000, true, true, true))
    }

    @Test fun interruptionOrDisabledSettingRequiresANewContinuousStall() {
        assertNull(policy.stalled(0, true, true, true))
        assertNull(policy.stalled(9_000, true, false, true))
        assertNull(policy.stalled(11_000, true, true, true))
        assertNull(policy.stalled(22_000, false, true, true))
        assertNull(policy.stalled(28_000, true, true, true))
        assertEquals(1080, policy.stalled(38_000, true, true, true))
    }

    @Test fun manualChoiceSurvivesBufferingUntilAutomaticIsSelected() {
        policy.selected(1080, locked = true)
        assertNull(policy.lower())
        assertNull(policy.stalled(0, true, true, true))
        assertNull(policy.stalled(100_000, true, true, true))
        policy.selected(policy.initial, locked = false)
        assertEquals(1080, policy.lower())
    }

    @Test fun prioritizesFilesOverMoreExpensiveConversionsAndNeverClimbs() {
        val options = PlexQualityPolicy(2160, listOf(PlexTier(2160, false),
            PlexTier(1080, true), PlexTier(720, false)))
        assertEquals(720, options.lower())
        options.selected(720, locked = false, automaticStep = true)
        assertNull(options.lower())
    }

    @Test fun rollbackCannotLoopBackToARejectedVersion() {
        policy.rejected(1080)
        assertEquals(720, policy.lower())
        policy.selected(720, false, automaticStep = true)
        policy.selected(2160, false, automaticStep = true)
        policy.rejected(720)
        assertNull(policy.lower())
        policy.selected(2160, false)
        assertEquals(1080, policy.lower())
    }

    @Test fun scopedRequestsRejectCrossOriginAndUserInfo() {
        val host = "https://plex.example:443/media/file.mkv"
        assertTrue(plexSameOrigin(host, "https://plex.example/video/1.m3u8"))
        listOf("https://plex.example:32400/", "http://plex.example/", "https://plex.example.invalid/",
            "https://user@plex.example/", "file:///tmp/other", "broken").forEach {
            assertFalse(plexSameOrigin(host, it))
        }
    }

    @Test fun resolvesLanguageAcrossDifferentTrackOrdersAndIgnoresUnplayableTracks() {
        val tracks = listOf(ServerLibraryTrack("7", "German", "deu", null, false),
            ServerLibraryTrack("3", "English", "eng", 0, true),
            ServerLibraryTrack("9", "German", "ger", 2, false))
        assertEquals(2, tracks.indexForLanguage("de"))
        assertEquals(0, tracks.indexForLanguage("en"))
        assertNull(tracks.indexForLanguage("fr"))
        assertNull(tracks.indexForLanguage(null))
    }
}
