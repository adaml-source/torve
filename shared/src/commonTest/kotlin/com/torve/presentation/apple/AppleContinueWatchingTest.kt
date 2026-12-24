package com.torve.presentation.apple

import com.torve.domain.model.*
import com.torve.presentation.watching.*
import kotlin.test.*

class AppleContinueWatchingTest {
    private val show = MediaItem("tt5875444", tmdbId = 95480, type = MediaType.SERIES, title = "Slow Horses")
    private val next = WatchingEpisode(show, 3, Episode(3), date = null, remainingAired = 4, started = true, activityAt = 10)
    private val completed = WatchProgress("95480", MediaType.SERIES, show.title, positionMs = 100,
        durationMs = 100, seasonNumber = 3, episodeNumber = 2, updatedAt = 10)
    private fun state(owner: String = "alice", hidden: Set<String> = emptySet()) =
        WatchingHubState(upNext = listOf(next), personalDataUserId = owner, hiddenContinueWatchingKeys = hidden)

    @Test fun completedEpisodeOpensTheNextEpisodeWithoutTheOldBookmark() {
        val entry = AppleContinueWatching.scopedEntries(listOf(completed), state(), "alice", "alice").single()
        val target = assertNotNull(AppleContinueWatching.episode(entry))
        assertEquals(show.id, target.show.id)
        assertEquals(3, target.season); assertEquals(3, target.episode.episodeNumber)
        assertEquals(4, target.remainingAired); assertFalse(target.resume)
        assertNull(target.positionMs); assertNull(target.progressPercent)
    }
    @Test fun partialEpisodeKeepsItsOwnResumePoint() {
        val partial = completed.copy(positionMs = 20, episodeNumber = 3, updatedAt = 11)
        val entry = AppleContinueWatching.entries(listOf(partial), listOf(next), emptySet()).single()
        val target = assertNotNull(AppleContinueWatching.episode(entry))
        assertTrue(target.resume); assertEquals(20L, target.positionMs)
        assertEquals(3, target.episode.episodeNumber)
    }
    @Test fun hiddenSeriesCanBeRestoredWithoutChangingTheSavedProgress() {
        val hidden = show.continueWatchingIdentityKeys()
        assertTrue(AppleContinueWatching.scopedEntries(listOf(completed), state(hidden = hidden), "alice", "alice").isEmpty())
        assertEquals(1, AppleContinueWatching.scopedEntries(listOf(completed), state(), "alice", "alice").size)
        assertEquals(100L, completed.positionMs); assertEquals(2, completed.episodeNumber)
    }
    @Test fun oldProgressCannotAppearAfterSwitchingProfile() {
        assertTrue(AppleContinueWatching.scopedEntries(listOf(completed), state(), "bob", "alice").isEmpty())
    }
    @Test fun oldScheduleAndVisibilityCannotAppearAfterSwitchingProfile() {
        assertTrue(AppleContinueWatching.scopedEntries(listOf(completed), state("bob"), "alice", "alice").isEmpty())
    }
    @Test fun movieDoesNotInventAnEpisode() {
        assertNull(AppleContinueWatching.episode(ContinueWatchingEntry(show.copy(type = MediaType.MOVIE))))
    }
    @Test fun missingCoordinatesDoNotInventAnEpisode() {
        assertNull(AppleContinueWatching.episode(ContinueWatchingEntry(show, season = 3)))
    }
    @Test fun unstartedWatchlistShowIsNotAContinuation() {
        assertTrue(AppleContinueWatching.entries(emptyList(), listOf(next.copy(started = false)), emptySet()).isEmpty())
    }
}
