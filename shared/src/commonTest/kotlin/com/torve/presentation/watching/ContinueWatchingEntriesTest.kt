package com.torve.presentation.watching

import com.torve.domain.model.*
import kotlinx.datetime.LocalDate
import kotlin.test.*

class ContinueWatchingEntriesTest {
    private val show = MediaItem("tt5875444", tmdbId = 95480, imdbId = "tt5875444", type = MediaType.SERIES, title = "Slow Horses")
    private val completed = WatchProgress("95480", MediaType.SERIES, show.title, positionMs = 100, durationMs = 100,
        seasonNumber = 3, episodeNumber = 2, updatedAt = 10)
    private fun next(episode: Int = 3) = WatchingEpisode(show, 3, Episode(episode), LocalDate(2026, 1, 1),
        remainingAired = 4, started = true, activityAt = 10)

    @Test fun homeLeadsWithResumeAndOnlyOffersOneCardPerSeries() {
        val movie = ContinueWatchingEntry(MediaItem("33", type = MediaType.MOVIE, title = "Movie"),
            positionMs = 60_000, progressPercent = .25f, activityAt = 1)
        val showEntry = ContinueWatchingEntry(show, 3, 3, activityAt = 2)
        val alias = next().copy(show = show.copy(id = "95480", imdbId = null))
        assertEquals(listOf(movie, showEntry), homeViewingQueue(listOf(showEntry, movie), listOf(alias), emptySet()))
        assertEquals(3, movie.minutesLeft())
        assertNull(showEntry.minutesLeft())
        assertEquals(1, movie.copy(positionMs = 1, progressPercent = .75f).minutesLeft())
    }

    @Test fun upcomingDoesNotRestoreHiddenOrFinishedTitles() {
        val scheduled = next().copy(started = false)
        assertEquals(3, homeViewingQueue(emptyList(), listOf(scheduled), emptySet()).single().episode)
        assertTrue(homeViewingQueue(emptyList(), listOf(scheduled), setOf("SERIES:tmdb:95480")).isEmpty())
        assertTrue(homeViewingQueue(emptyList(), listOf(scheduled.copy(watched = true)), emptySet()).isEmpty())
    }

    @Test fun completedEpisodeAdvancesStartedShowWithoutReusingItsResumePosition() {
        val entry = continueWatchingEntries(listOf(completed), listOf(next())).single()
        assertEquals(3, entry.season); assertEquals(3, entry.episode)
        assertNull(entry.positionMs); assertNull(entry.progressPercent)
        assertEquals(4, entry.remainingAired)
    }
    @Test fun aSavedButUnstartedShowDoesNotEnterContinueWatching() {
        assertTrue(continueWatchingEntries(emptyList(), listOf(next().copy(started = false))).isEmpty())
    }
    @Test fun partiallyWatchedEpisodeIsResumedAndAliasesDoNotDuplicateIt() {
        val partial = completed.copy(positionMs = 20, episodeNumber = 3)
        val entry = continueWatchingEntries(listOf(partial), listOf(next().copy(resume = true,
            positionMs = 20, progressPercent = .2f))).single()
        assertEquals(20L, entry.positionMs); assertEquals(.2f, entry.progressPercent)
        assertEquals(show.id, entry.item.id)
    }
    @Test fun newerPlaybackWinsOverAnOldSchedule() {
        val partial = completed.copy(positionMs = 20, episodeNumber = 4, updatedAt = 11)
        assertEquals(4, continueWatchingEntries(listOf(partial), listOf(next())).single().episode)
    }
    @Test fun caughtUpShowLeavesAndReturnsWhenAnotherEpisodeAirs() {
        assertTrue(continueWatchingEntries(listOf(completed), emptyList()).isEmpty())
        assertEquals(3, continueWatchingEntries(listOf(completed), listOf(next())).single().episode)
    }
    @Test fun hiddenShowStaysHiddenAcrossRefreshAndNumericAliasesButCanBeRestored() {
        val hidden = show.continueWatchingIdentityKeys()
        val partial = completed.copy(positionMs = 20)
        assertTrue(continueWatchingEntries(listOf(partial), listOf(next()), hidden).isEmpty())
        assertEquals(1, continueWatchingEntries(listOf(partial), listOf(next())).size)
    }
    @Test fun hiddenMovieRetainsProgressAndDoesNotHideAShowWithTheSameId() {
        val movie = completed.copy(mediaType = MediaType.MOVIE, positionMs = 20)
        val hidden = show.copy(id = "95480", type = MediaType.MOVIE).continueWatchingIdentityKeys()
        assertTrue(continueWatchingEntries(listOf(movie), emptyList(), hidden).isEmpty())
        assertEquals(show.id, continueWatchingEntries(listOf(movie), listOf(next()), hidden).single().item.id)
        assertEquals(20L, movie.positionMs)
    }
    @Test fun specialsAndFutureEpisodesDoNotReplaceTheNextAiredRegularEpisode() {
        val episodes = listOf(next().copy(season = 1, episode = Episode(1)), next(),
            next(4).copy(date = LocalDate(2026, 12, 1)))
        val result = chooseUpNext(episodes, setOf(1 to 1), completed, LocalDate(2026, 11, 7))
        assertEquals(3, result?.episode?.episodeNumber)
    }
}
