package com.torve.presentation.detail

import kotlin.test.Test
import kotlin.test.assertEquals

class DetailSourceEpisodeTargetTest {
    private val preferred = NextEpisodeInfo(4, 6, mode = NextEpisodeMode.RESUME_IN_PROGRESS)
    private val selected = DetailUiState(streamContextSeason = 3, streamContextEpisode = 3)

    @Test fun preferredEpisodeCannotRetargetAnOpenEmptyOrPopulatedSourcePicker() {
        assertEquals(3 to 3, selected.copy(showStreamPicker = true).sourceEpisodeAfterPreferredRefresh(preferred, null))
        assertEquals(3 to 3, selected.copy(isLoadingStreams = true).sourceEpisodeAfterPreferredRefresh(preferred, null))
        assertEquals(3 to 3, selected.copy(isLoadingMoreSources = true).sourceEpisodeAfterPreferredRefresh(preferred, null))
    }

    @Test fun resolutionRetainsTheEpisodeThatProducedTheSelectedSource() {
        assertEquals(3 to 3, selected.copy(isResolving = true).sourceEpisodeAfterPreferredRefresh(preferred, 4 to 6))
    }

    @Test fun closedSourcesCanFollowWatchHistoryOrAnExplicitEntryTarget() {
        assertEquals(4 to 6, selected.sourceEpisodeAfterPreferredRefresh(preferred, null))
        assertEquals(2 to 1, selected.sourceEpisodeAfterPreferredRefresh(preferred, 2 to 1))
    }

    @Test fun movieOrUninitialisedSourcesDoNotKeepAnIncompleteEpisode() {
        assertEquals(4 to 6, DetailUiState(showStreamPicker = true).sourceEpisodeAfterPreferredRefresh(preferred, null))
    }

    @Test fun finishedPinnedEpisodeAdvancesWatchAndRetainsAnOpenPicker() {
        val watched = selected.copy(watchedEpisodes = setOf("s3e3"))
        assertEquals(4 to 6, watched.sourceEpisodeAfterPreferredRefresh(preferred, 3 to 3))
        assertEquals(3 to 3, watched.copy(showStreamPicker = true).sourceEpisodeAfterPreferredRefresh(preferred, 3 to 3))
    }
}
