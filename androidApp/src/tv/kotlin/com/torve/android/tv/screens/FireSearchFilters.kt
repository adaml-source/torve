package com.torve.android.tv.screens

import androidx.compose.runtime.*
import com.torve.android.tv.components.tvSettingsLabel as label

private enum class Facet(val title: String) {
    GENRE("Genre"), YEAR("Year"), RATING("Rating"), SORT("Sort by"),
    VOTES("IMDb votes"), RUNTIME("Runtime"), LANGUAGE("Language"), AVAILABILITY("Availability"),
}

private class FilterChoices(
    val labels: List<String>,
    val selected: Set<Int>,
    val pick: (Int) -> Unit,
)

private fun <T> singleChoice(
    any: String, values: List<T>, selected: T?, format: (T) -> String, set: (T?) -> Unit,
) = FilterChoices(listOf(any) + values.map(format), setOf(values.indexOf(selected) + 1)) {
    set(values.getOrNull(it - 1))
}

@Composable
internal fun FireSearchFilters(
    context: String,
    genres: List<Pair<Int, String>>, selectedGenres: Set<Int>, onGenres: (Set<Int>) -> Unit,
    years: List<Int>, year: Int?, onYear: (Int?) -> Unit,
    rating: Double?, onRating: (Double?) -> Unit,
    sort: TvSearchSort, onSort: (TvSearchSort) -> Unit,
    votes: Int?, onVotes: (Int?) -> Unit,
    runtime: TvSearchRuntimeFilter?, onRuntime: (TvSearchRuntimeFilter?) -> Unit,
    language: TvSearchLanguageFilter?, onLanguage: (TvSearchLanguageFilter?) -> Unit,
    availability: TvSearchAvailabilityFilter?, onAvailability: (TvSearchAvailabilityFilter?) -> Unit,
    onReset: () -> Unit, onDismiss: () -> Unit,
) {
    var page by remember { mutableStateOf<Facet?>(null) }
    var origin by remember { mutableStateOf(Facet.GENRE) }
    // Snapshot the options on entry. Refreshing search results must never move a focused choice.
    val fixedGenres = remember { genres }
    val chosenGenres = fixedGenres.indices.filter { fixedGenres[it].first in selectedGenres }
        .map { it + 1 }.toSet().ifEmpty { setOf(0) }
    val choices = mapOf(
        Facet.GENRE to FilterChoices(listOf("All genres") + fixedGenres.map { it.second }, chosenGenres) { index ->
            val id = fixedGenres.getOrNull(index - 1)?.first
            onGenres(when {
                id == null -> emptySet()
                id in selectedGenres -> selectedGenres - id
                else -> selectedGenres + id
            })
        },
        Facet.YEAR to singleChoice("Any year", years, year, ::tvSearchYearRangeLabel, onYear),
        Facet.RATING to singleChoice("Any rating", listOf(7.0, 8.0, 9.0, TV_SEARCH_TOP_RATED_FILTER), rating,
            { if (it == TV_SEARCH_TOP_RATED_FILTER) "Top rated" else it.toInt().toString() + "+" }, onRating),
        Facet.SORT to FilterChoices(TvSearchSort.entries.map { it.label }, setOf(sort.ordinal)) { onSort(TvSearchSort.entries[it]) },
        Facet.VOTES to singleChoice("Any number", TV_SEARCH_IMDB_VOTE_THRESHOLDS, votes,
            { it.tvSearchCompactCount() + "+" }, onVotes),
        Facet.RUNTIME to singleChoice("Any length", TvSearchRuntimeFilter.entries, runtime, { it.label }, onRuntime),
        Facet.LANGUAGE to singleChoice("Any language", TvSearchLanguageFilter.entries, language, { it.label }, onLanguage),
        Facet.AVAILABILITY to singleChoice("All sources", TvSearchAvailabilityFilter.entries, availability, { it.label }, onAvailability),
    )
    val current = page
    val entries = if (current == null) {
        Facet.entries.map { facet ->
            val options = choices.getValue(facet)
            val summary = options.labels[options.selected.first()] +
                if (options.selected.size > 1) " +" + (options.selected.size - 1) else ""
            BrowseItem(facet.title, summary, facet, divider = facet == Facet.SORT) {
                origin = facet
                page = facet
            }
        } + BrowseItem("Reset filters", divider = true, refresh = true) { onReset(); onDismiss() }
    } else {
        val options = choices.getValue(current)
        options.labels.mapIndexed { i, text ->
            BrowseItem(text, chosen = i in options.selected) {
                options.pick(i)
                if (current != Facet.GENRE || i == 0) page = null
            }
        }
    }
    BrowsePanel(current?.title ?: "Filters", context, entries, root = current == null,
        initial = if (current == null) origin.ordinal else entries.indexOfFirst { it.chosen == true },
        compact = true, onBack = { if (page == null) onDismiss() else page = null })
}

@Composable
internal fun FireSearchView(density: TvSearchDensity, onSelect: (TvSearchDensity) -> Unit, onDismiss: () -> Unit) {
    BrowsePanel("View", label("Poster size"), TvSearchDensity.entries.map { size ->
        BrowseItem(size.label, size.columns.toString(), chosen = density == size) { onSelect(size) }
    }, root = true, initial = density.ordinal, compact = true, onBack = onDismiss)
}


private enum class ExtensionFilter(val title: String) {
    GENRE("Genre"), FROM("Release year from"), THROUGH("Release year through"),
    RATING("Minimum IMDb rating"), RUNTIME("Runtime"), SORT("Sort by"),
}

/** Extension search keeps its independent year bounds, rating increments and explicit Apply step. */
@Composable
internal fun FireExtensionFilters(
    filters: TvExtensionSearchFilters, genres: List<String>,
    apply: (TvExtensionSearchFilters) -> Unit, dismiss: () -> Unit,
) {
    var draft by remember { mutableStateOf(filters) }
    val fixedGenres = remember { genres }
    val years = remember { (java.time.Year.now().value + 2 downTo 1900).toList() }
    var page by remember { mutableStateOf<ExtensionFilter?>(null) }
    var origin by remember { mutableStateOf(ExtensionFilter.GENRE) }
    val sort = listOf("relevance", "imdb", "newest", "oldest", "title")
    val options = listOf(
        singleChoice("All genres", fixedGenres, draft.genre, { it }) { draft = draft.copy(genre = it) },
        singleChoice("Any year", years, draft.fromYear, { it.toString() }) { year ->
            draft = draft.copy(fromYear = year, throughYear = draft.throughYear?.takeIf { year == null || it >= year })
        },
        singleChoice("Any year", years, draft.throughYear, { it.toString() }) { year ->
            draft = draft.copy(throughYear = year, fromYear = draft.fromYear?.takeIf { year == null || it <= year })
        },
        singleChoice("Any rating", (1..19).map { it / 2f }, draft.minImdb, { "$it / 10" }) { draft = draft.copy(minImdb = it) },
        singleChoice("Any length", listOf("short", "medium", "long"), draft.runtime,
            { when (it) { "short" -> "Under 90 minutes"; "medium" -> "90–120 minutes"; else -> "Over 120 minutes" } }) {
                draft = draft.copy(runtime = it)
            },
        FilterChoices(listOf("Best match", "Highest IMDb rating", "Newest first", "Oldest first", "Title"),
            setOf(sort.indexOf(draft.sort).coerceAtLeast(0))) { draft = draft.copy(sort = sort[it]) }
    )
    val current = page
    val entries = if (current == null) ExtensionFilter.entries.map { key ->
        val choice = options[key.ordinal]
        BrowseItem(key.title, choice.labels[choice.selected.first()], key, divider = key == ExtensionFilter.RATING) {
            origin = key
            page = key
        }
    } + listOf(
        BrowseItem("Apply filters", divider = true, chosen = false) { apply(draft) },
        BrowseItem("Reset filters", refresh = true) { draft = TvExtensionSearchFilters(type = draft.type) },
        BrowseItem("Cancel", chosen = false, action = dismiss),
    ) else {
        val choice = options[current.ordinal]
        choice.labels.mapIndexed { i, text ->
            BrowseItem(text, chosen = i in choice.selected) { choice.pick(i); page = null }
        }
    }
    BrowsePanel(current?.title ?: "Filters", label("Extensions"), entries, root = current == null,
        initial = if (current == null) origin.ordinal else entries.indexOfFirst { it.chosen == true },
        compact = true, onBack = { if (page == null) dismiss() else page = null })
}

