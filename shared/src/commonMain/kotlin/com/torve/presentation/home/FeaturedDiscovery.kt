package com.torve.presentation.home

import com.torve.domain.model.CatalogShelf
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.model.stableKey
import com.torve.presentation.catalog.CatalogUiState
import kotlinx.datetime.Clock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** Ranks catalogue titles already loaded for the active profile. No network calls are needed. */
object FeaturedDiscovery {
    fun home(state: HomeUiState, allowBuiltIn: Boolean, mediaType: MediaType?): List<MediaItem> =
        fromShelves(sources(state, allowBuiltIn), state, mediaType)

    fun fromShelves(shelves: List<CatalogShelf>, state: HomeUiState, mediaType: MediaType?): List<MediaItem> =
        rank(shelves, state, mediaType, today())

    fun catalogue(state: HomeUiState, catalogue: CatalogUiState, allowBuiltIn: Boolean, mediaType: MediaType): List<MediaItem> {
        val discovery = if (allowBuiltIn) listOf(
            CatalogShelf("trending", "Trending", catalogue.trendingItems),
            CatalogShelf("popular", "Popular", catalogue.popularItems),
            CatalogShelf("catalogue", "Catalogue", catalogue.items),
        ) else emptyList()
        return fromShelves(discovery + sources(state, allowBuiltIn), state, mediaType)
    }

    private fun sources(state: HomeUiState, allowBuiltIn: Boolean): List<CatalogShelf> {
        val builtIn = if (allowBuiltIn) state.shelves + listOf(
            CatalogShelf("featured", "Featured", listOfNotNull(state.heroItem)),
        ) else emptyList()
        return builtIn + state.addonShelves.filter { state.addonShelfVisibility[it.id] != false } + state.mdbListShelves
    }

    internal fun rank(shelves: List<CatalogShelf>, state: HomeUiState, mediaType: MediaType?, date: LocalDate): List<MediaItem> {
        val watched = state.recentlyWatched.distinctBy { it.stableKey() }.take(40)
        val available = shelves.flatMap { it.items }.associateBy { it.stableKey() }
        val scopedHistory = watched.filter { mediaType == null || it.type == mediaType }.ifEmpty { watched }
        val history = scopedHistory.map { item ->
            val metadata = available[item.stableKey()]
            item.copy(
                year = item.year ?: metadata?.year,
                genres = item.genres.ifEmpty { metadata?.genres.orEmpty() },
                genreIds = item.genreIds.ifEmpty { metadata?.genreIds.orEmpty() },
            )
        }
        val genreAffinity = mutableMapOf<String, Int>()
        val decadeAffinity = mutableMapOf<Int, Int>()
        history.forEachIndexed { index, item ->
            val weight = when (index) { in 0..7 -> 3; in 8..23 -> 2; else -> 1 }
            genreKeys(item).forEach { genre -> genreAffinity[genre] = (genreAffinity[genre] ?: 0) + weight }
            item.year?.let { year -> decadeAffinity[year / 10] = (decadeAffinity[year / 10] ?: 0) + weight }
        }
        val watchedKeys = watched.mapTo(mutableSetOf()) { it.stableKey() }
        val maxGenre = genreAffinity.values.maxOrNull()?.coerceAtLeast(6) ?: 6
        val maxDecade = decadeAffinity.values.maxOrNull()?.coerceAtLeast(6) ?: 6
        val candidates = linkedMapOf<String, Candidate>()
        shelves.forEach { shelf ->
            val weight = shelfWeight(shelf, date) ?: return@forEach
            val source = shelf.id.substringAfter("::source=", shelf.id)
            shelf.items.forEachIndexed { index, item ->
                if ((mediaType == null || item.type == mediaType) && !item.isContentPlaceholder && item.catalogueNotice == null) {
                    val key = item.stableKey()
                    val genre = genreKeys(item).maxOfOrNull { genreAffinity[it] ?: 0 } ?: 0
                    val decade = item.year?.let { decadeAffinity[it / 10] } ?: 0
                    val score = weight + 16 - index.coerceAtMost(16) + 24 * genre / maxGenre + 12 * decade / maxDecade +
                        (if (item.backdropUrl.isNullOrBlank()) 0 else 4) - (if (key in watchedKeys) 35 else 0)
                    val candidate = Candidate(item, score, source)
                    if (score > (candidates[key]?.score ?: Int.MIN_VALUE)) candidates[key] = candidate
                }
            }
        }
        val selected = mutableListOf<MediaItem>()
        val sourceCounts = mutableMapOf<String, Int>()
        val typeCounts = mutableMapOf<MediaType, Int>()
        val yearCounts = mutableMapOf<Int, Int>()
        while (candidates.isNotEmpty() && selected.size < 7) {
            val (key, pick) = candidates.maxBy { (_, candidate) ->
                // Several trending rows can otherwise fill the entire carousel with one release year.
                val repeats = candidate.item.year?.let { yearCounts[it] } ?: 0
                candidate.score - 14 * (sourceCounts[candidate.source] ?: 0) - 3 * (typeCounts[candidate.item.type] ?: 0) -
                    18 * (repeats - 1).coerceAtLeast(0)
            }
            candidates.remove(key)
            val (item, _, source) = pick
            selected += item
            sourceCounts[source] = (sourceCounts[source] ?: 0) + 1
            typeCounts[item.type] = (typeCounts[item.type] ?: 0) + 1
            item.year?.let { yearCounts[it] = (yearCounts[it] ?: 0) + 1 }
        }
        return selected
    }

    private data class Candidate(val item: MediaItem, val score: Int, val source: String)

    private fun genreKeys(item: MediaItem): Set<String> = buildSet {
        (item.genreIds + item.genres.map { it.id }).filter { it > 0 }.forEach { add(it.toString()) }
        item.genres.map { it.name.trim().lowercase() }.filter { it.isNotEmpty() }.forEach { add(it) }
    }

    private fun shelfWeight(shelf: CatalogShelf, date: LocalDate): Int? {
        val name = (shelf.title + " " + shelf.id.substringBefore("::source=")).lowercase()
        val month = date.monthNumber
        val day = date.dayOfMonth
        val inSeason = when {
            "thanksgiving" in name -> month == 11 && day >= 15
            "halloween" in name -> month == 10 && day >= 15
            "christmas" in name || "weihnacht" in name -> (month == 11 && day >= 25) || month == 12 || (month == 1 && day <= 7)
            "easter" in name || "osterfilme" in name -> month in 3..4
            "valentine" in name || "valentin" in name -> month == 2 && day <= 16
            "holiday" in name || "festive" in name -> month in 11..12 || (month == 1 && day <= 7)
            else -> null
        }
        return when {
            inSeason == true -> 58
            inSeason == false -> null
            "featured" in name || "trending" in name || "editor" in name -> 68
            "popular" in name || "tmdb.top" in name -> 12
            else -> 25
        }
    }

    private fun today(): LocalDate = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
}
