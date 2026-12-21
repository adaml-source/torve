package com.torve.android.ui.detail

import com.torve.data.integrations.PlexMediaPlayback
import com.torve.data.integrations.PlexServer
import com.torve.domain.model.WatchNowQuality
import org.junit.Assert.*
import org.junit.Test

class PlexPlaybackSelectionTest {
    private val target = PlexPlaybackTarget("show", 1, 2)
    @Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")
    private fun copy(label: String) = PlexMediaPlayback(
        "https://plex.example/$label", "Fixture", emptyMap(), emptyList(),
        PlexServer("https://plex.example", "Fixture server"), sourceLabel = label,
    )

    @Test fun detailsSuggestTheWatchNowVersionButDoNotForceAnExplicitSelection() {
        val sources = listOf(copy("1080p"), copy("4K"), copy("720p"))
        val state = PlexPlaybackSelection(target, WatchNowQuality(preferred = 2160))
        state.updateSources(target, sources)
        assertSame(sources[1], state.source)
        assertNull(state.choiceFor(target))
        state.chooseVersion(sources.first())
        assertSame(sources.first(), state.choiceFor(target)?.source)
        assertNull(state.choiceFor(target.copy(episode = 3)))
    }

    @Test fun missingQualityPrefersTheNearestLowerFileAndNoPreferenceKeepsServerOrder() {
        val sources = listOf(copy("2160p"), copy("720p"))
        val preferred = PlexPlaybackSelection(target, WatchNowQuality(preferred = 1080))
        preferred.updateSources(target, sources)
        assertSame(sources.last(), preferred.source)
        val server = PlexPlaybackSelection(target)
        server.updateSources(target, sources)
        assertSame(sources.first(), server.source)
    }
}
