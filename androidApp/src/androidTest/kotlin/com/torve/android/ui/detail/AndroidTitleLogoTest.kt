package com.torve.android.ui.detail

import androidx.test.platform.app.InstrumentationRegistry
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.torve.data.metadata.TmdbImageItem
import com.torve.data.metadata.TmdbImages
import com.torve.data.metadata.TmdbMappers
import com.torve.data.metadata.TmdbMovie
import com.torve.data.metadata.TmdbTv
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AndroidTitleLogoTest {
    private val untagged = TmdbImages(logos = listOf(
        TmdbImageItem("/original.png", width = 500, height = 141, voteAverage = 3.33, voteCount = 1),
        TmdbImageItem("/other.png", width = 600, height = 160),
    ))
    private val film = TmdbMovie(45745, title = "Sintel", originalTitle = "Sintel",
        originalLanguage = "en", images = untagged)

    @Test fun matchingOriginalTitleCanUseRatedArtWhenNoTaggedArtExists() {
        assertTrue(TmdbMappers.movieToMediaItem(film, "en-US").logoUrl?.endsWith("/original.png") == true)
        val show = TmdbTv(1, name = "Serie", originalName = "Serie", originalLanguage = "de", images = untagged)
        assertTrue(TmdbMappers.tvToMediaItem(show, "de-DE").logoUrl?.endsWith("/original.png") == true)
    }

    @Test fun missingLanguageIsNotPermissionToReplaceTranslatedOrUnknownTitles() {
        assertNull(TmdbMappers.bestLogoPath(untagged))
        assertNull(TmdbMappers.movieToMediaItem(film.copy(originalTitle = "Different")).logoUrl)
        assertNull(TmdbMappers.movieToMediaItem(film.copy(originalLanguage = null)).logoUrl)
        assertNull(TmdbMappers.movieToMediaItem(film.copy(originalLanguage = "ko")).logoUrl)
        assertNull(TmdbMappers.movieToMediaItem(film.copy(images = TmdbImages(logos = untagged.logos.drop(1)))).logoUrl)
        val mixed = untagged.copy(logos = untagged.logos + TmdbImageItem("/foreign.png", "ko"))
        assertNull(TmdbMappers.movieToMediaItem(film.copy(images = mixed)).logoUrl)
        val tagged = untagged.copy(logos = untagged.logos + TmdbImageItem("/tagged.png", "en"))
        assertTrue(TmdbMappers.movieToMediaItem(film.copy(images = tagged)).logoUrl?.endsWith("/tagged.png") == true)
    }

    @Test fun selectedSeriesVectorCanBeDecodedByTheApplicationLoader() = runBlocking {
        val images = TmdbImages(logos = listOf(
            TmdbImageItem("/best.svg", "en", voteAverage = 8.6, voteCount = 7),
            TmdbImageItem("/second.png", "en", voteAverage = 3.33, voteCount = 1),
        ))
        val series = TmdbTv(5920, name = "The Mentalist", images = images)
        val url = TmdbMappers.tvToMediaItem(series).logoUrl
        assertTrue(url?.endsWith("/best.svg") == true)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="500" height="66" viewBox="0 0 500 66"><path fill="#ffffff" d="M0 0h500v66H0z"/></svg>"""
        val response = SingletonImageLoader.get(context).execute(ImageRequest.Builder(context)
            .data(svg.encodeToByteArray()).size(500, 66).build())
        assertTrue("The app image loader must decode the selected vector", response is SuccessResult)
    }
}
