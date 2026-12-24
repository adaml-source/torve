package com.torve.presentation.home

import com.torve.domain.model.CatalogShelf
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FeaturedDiscoveryTest {
    private val november = LocalDate(2026, 11, 24)

    @Test fun currentReleasesDoNotCrowdOlderFilmsOutOfTheEntireCarousel() {
        val recent = (1..15).map { film("new-$it", 2026) }
        val older = film("classic", 1984)
        val shelves = listOf(CatalogShelf("trending::source=one", "Trending", recent),
            CatalogShelf("tmdb.top::source=one", "Popular", recent + older))
        val picks = FeaturedDiscovery.rank(shelves, HomeUiState(), MediaType.MOVIE, november)
        assertEquals(recent.first(), picks.first())
        assertTrue(older in picks)
        assertEquals(7, picks.size)
    }

    @Test fun highSignalAndSeasonalSourcesComeBeforeDefaultPopularity() {
        val popular = film("popular")
        val trending = film("trending")
        val holiday = film("holiday")
        val shelves = listOf(
            CatalogShelf("top::source=one", "Popular Movies", listOf(popular)),
            CatalogShelf("weekly::source=two", "Trending", listOf(trending)),
            CatalogShelf("november::source=three", "Thanksgiving", listOf(holiday)),
        )
        assertEquals(listOf(trending, holiday, popular), FeaturedDiscovery.rank(shelves, HomeUiState(), null, november))
        assertEquals(listOf(trending, popular), FeaturedDiscovery.rank(shelves, HomeUiState(), null, LocalDate(2027, 6, 3)))
    }

    @Test fun preferenceForWatchedGenresAndDecadesCanReshuffleATrendingList() {
        val other = film("current", 2026, 18)
        val matching = film("space", 1999, 878)
        val sameGenre = film("tomorrow", 2026, 878)
        val watched = (1..5).map { film("watched-$it", 1996, 878) }
        val shelf = CatalogShelf("trending", "Trending", listOf(other, sameGenre, matching))
        assertEquals(other, FeaturedDiscovery.rank(listOf(shelf), HomeUiState(), null, november).first())
        assertEquals(matching, FeaturedDiscovery.rank(listOf(shelf), HomeUiState(recentlyWatched = watched), null, november).first())
    }

    @Test fun mixesSourcesDeduplicatesAndKeepsTypedPagesScoped() {
        val shared = film("shared")
        val show = MediaItem("show", type = MediaType.SERIES, title = "Show")
        val first = CatalogShelf("trending::source=one", "Trending", listOf(shared, film("second"), film("third")))
        val second = CatalogShelf("editor::source=two", "Editors Picks", listOf(shared, show))
        val notice = film("notice").copy(catalogueNotice = "Unavailable")
        val items = FeaturedDiscovery.rank(listOf(first, second.copy(items = second.items + notice)), HomeUiState(), null, november)
        assertEquals(listOf(shared, show), items.take(2))
        assertEquals(items.size, items.distinctBy { it.id }.size)
        assertTrue(notice !in items)
        assertEquals(listOf(show), FeaturedDiscovery.rank(listOf(first, second), HomeUiState(), MediaType.SERIES, november))
    }

    private fun film(id: String, year: Int? = null, genre: Int? = null) =
        MediaItem(id, type = MediaType.MOVIE, title = id, year = year, genreIds = listOfNotNull(genre))

}
