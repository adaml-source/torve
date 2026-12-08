package com.torve.domain.discovery

import com.torve.data.metadata.TmdbGenres
import com.torve.domain.model.CustomSectionFilters
import com.torve.domain.model.Genre
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType

internal fun CustomSectionFilters.filterRowItems(items: List<MediaItem>): List<MediaItem> {
    val matched = items.filter { item ->
        val minimum = minRating
        val rating = item.ratings?.tmdbScore ?: item.rating?.toFloat()
        val year = item.year
        val itemGenres = item.genreIds + item.genres.map { it.id }
        (minimum == null || (rating != null && rating >= minimum)) &&
            (yearFrom == null || (year != null && year >= yearFrom)) &&
            (yearTo == null || (year != null && year <= yearTo)) &&
            itemGenres.none(excludedGenreIds::contains) &&
            ((specificTmdbIds.isEmpty() && catalogueTitles.isEmpty()) || itemGenres.containsAll(genreIds))
    }
    val mood = MoodFilter.fromChipId(moodId.orEmpty()) ?: return matched
    val stats = CandidateStats.from(matched)
    val scorer = MoodFilterScorer()
    return matched.filter { item ->
        val names = if (item.type == MediaType.SERIES) TmdbGenres.TV_GENRES else TmdbGenres.MOVIE_GENRES
        val genres = item.genres + item.genreIds.mapNotNull { id -> names[id]?.let { Genre(id, it) } }
        scorer.score(item.copy(genres = genres), mood, stats).matches
    }
}
