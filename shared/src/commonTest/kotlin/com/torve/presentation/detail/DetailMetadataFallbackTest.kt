package com.torve.presentation.detail

import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaRatings
import com.torve.domain.model.MediaType
import com.torve.domain.model.Season
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class DetailMetadataFallbackTest {
    private val seed = MediaItem("1399", tmdbId = 1399, type = MediaType.SERIES, title = "Game of Thrones")
    private val nativeFailure = IllegalStateException("TMDB unavailable")
    private val extensionDetail = seed.copy(metadataSourceKey = "test-provider", seasons = listOf(Season(1, 10)))

    @Test
    fun keepsNativeDetailsWhenAvailable() = runTest {
        val nativeDetail = seed.copy(overview = "Series overview")
        assertSame(nativeDetail, loadDetailWithExtensionFallback(seed, { nativeDetail }) {
            error("Extension should not be queried")
        })
    }

    @Test
    fun opensTheSameSeriesFromAnEnabledMetadataExtension() = runTest {
        val result = loadDetailWithExtensionFallback(seed, { throw nativeFailure }) { requested ->
            assertEquals(seed, requested)
            extensionDetail
        }
        assertEquals(extensionDetail, result)
    }

    @Test
    fun keepsNativeErrorWhenExtensionLacksMatchingDetails() = runTest {
        val mismatches = listOf(seed, seed.copy(ratings = MediaRatings(imdbScore = 9f)),
            extensionDetail.copy(tmdbId = 1400), extensionDetail.copy(type = MediaType.MOVIE))
        for (mismatch in mismatches) {
            val error = assertFailsWith<IllegalStateException> {
                loadDetailWithExtensionFallback(seed, { throw nativeFailure }) { mismatch }
            }
            assertSame(nativeFailure, error)
        }
    }

    @Test
    fun propagatesCancellationWithoutRequestingExtensions() = runTest {
        assertFailsWith<CancellationException> {
            loadDetailWithExtensionFallback(seed, { throw CancellationException() }) {
                error("Extension should not be queried")
            }
        }
    }
}
