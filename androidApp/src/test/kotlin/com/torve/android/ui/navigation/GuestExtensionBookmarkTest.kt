package com.torve.android.ui.navigation

import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.model.WatchProgress
import com.torve.presentation.detail.DetailUiState
import org.junit.Assert.assertEquals
import org.junit.Test

class GuestExtensionBookmarkTest {
    private val item = MediaItem("ext:clock", type = MediaType.MOVIE, title = "Clockwork")
    private val progress = WatchProgress(item.id, item.type, item.title, positionMs = 75_000L, durationMs = 180_000L)
    private val detail = DetailUiState(mediaItem = item, watchProgress = progress)

    @Test fun exactOffsetForTheMovieOnTheGuestDetail() {
        for (seconds in listOf(10, 15, 74, 75, 93, 105)) {
            val position = seconds * 1_000L
            val state = detail.copy(watchProgress = progress.copy(positionMs = position))
            assertEquals(position, state.guestExtensionStartMs(item.id, true, null, null))
        }
    }

    @Test fun anotherMovieCanReuseTheSameLocalExtensionId() {
        val unrelated = item.copy(title = "Other film", metadataSourceKey = "fixture-b")
        val other = detail.copy(mediaItem = unrelated)
        assertEquals(0L, other.guestExtensionStartMs(item.id, true, null, null))
        assertEquals(null, other.guestMoviePresentation(true).watchProgress)
        assertEquals(progress, other.guestMoviePresentation(false).watchProgress)
        assertEquals(progress, detail.guestMoviePresentation(true).watchProgress)
        val episode = progress.copy(mediaType = MediaType.SERIES, seasonNumber = 1, episodeNumber = 2)
        assertEquals(null, detail.copy(watchProgress = episode).guestMoviePresentation(true).watchProgress)
        assertEquals(75_000L, detail.copy(mediaItem = item.copy(title = " CLOCKWORK ")).guestExtensionStartMs(item.id, true, null, null))
    }

    @Test fun neverTransferBookmarkToOtherRoutesOrOwners() {
        assertEquals(0L, detail.guestExtensionStartMs(null, true, null, null))
        assertEquals(0L, detail.guestExtensionStartMs(item.id, false, null, null))
        assertEquals(0L, detail.guestExtensionStartMs("ext:other", true, null, null))
        assertEquals(0L, detail.guestExtensionStartMs(item.id, true, 1, 1))
        assertEquals(0L, detail.copy(mediaItem = item.copy(type = MediaType.SERIES))
            .guestExtensionStartMs(item.id, true, null, null))
        for (other in listOf(null, progress.copy(mediaId = "other"), progress.copy(verifiedWatched = true),
            progress.copy(mediaType = MediaType.SERIES), progress.copy(seasonNumber = 1),
            progress.copy(positionMs = 180_000L), progress.copy(positionMs = 0L), progress.copy(durationMs = 0L))) {
            assertEquals(0L, detail.copy(watchProgress = other).guestExtensionStartMs(item.id, true, null, null))
        }
    }
}
