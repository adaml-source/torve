package com.torve.android.tv.screens

import com.torve.domain.model.MediaItem
import com.torve.domain.model.PagedResult
import com.torve.domain.repository.MetadataRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private fun titleWords(text: String) = text.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }
    .joinToString("").split(' ').filter(String::isNotEmpty)

internal fun tvTitlePrefixMatches(query: String, item: MediaItem): Boolean {
    val terms = titleWords(query)
    val words = titleWords(item.title)
    return terms.isNotEmpty() && terms.all { term -> words.any { it.startsWith(term) } }
}

internal fun mergeTvTitleSearch(query: String, results: List<MediaItem>, suggestions: List<MediaItem>): List<MediaItem> =
    (suggestions.filter { tvTitlePrefixMatches(query, it) } + results)
        .distinctBy { "${it.type}:${it.tmdbId ?: it.id}" }
        .sortedWith(compareByDescending<MediaItem> { tvTitlePrefixMatches(query, it) }
            .thenByDescending { kotlin.math.ln((it.voteCount ?: 0).coerceAtLeast(0) + 1.0) }
            .thenByDescending { it.popularity ?: 0.0 })

/** Publish either source promptly; an optional completion failure cannot erase normal results. */
internal suspend fun MetadataRepository.searchTvTitles(
    query: String,
    type: String?,
    known: List<MediaItem>? = null,
    onResults: (List<MediaItem>, PagedResult?) -> Unit,
) = coroutineScope {
    var page: PagedResult? = null
    var suggestions = emptyList<MediaItem>()
    var searchFailure: Exception? = null
    val match = known?.let { FireTitleMatch(query) }
    val local = match?.ranked(emptyList(), known.orEmpty().take(120), type).orEmpty()
    fun merged() = match?.ranked(page?.items.orEmpty(), suggestions + local, type)
        ?: mergeTvTitleSearch(query, page?.items.orEmpty(), suggestions)
    fun publish() {
        val titles = merged()
        if (page != null || titles.isNotEmpty()) onResults(titles, page)
    }
    val completionJob = launch {
        try {
            withTimeoutOrNull(2_500) {
                titleSuggestions(query, type).collect { suggestions = it; publish() }
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { /* Optional source. */ }
    }
    try {
        page = searchMultiPaged(query, 1, type)
        publish()
    } catch (e: CancellationException) { throw e } catch (e: Exception) { searchFailure = e }
    completionJob.join()
    if (page == null && merged().isEmpty()) searchFailure?.let { throw it }
    // A fallback supplements the original first page. It must not change its paging cursor.
    val anchor = match?.anchor()
    if (match != null && page != null && anchor != null && merged().none { (match.rank(it.title) ?: 99) <= 3 }) {
        try {
            val candidates = withTimeoutOrNull(1_500) { searchMultiPaged(anchor, 1, type).items }.orEmpty()
            if (candidates.isNotEmpty()) { suggestions = suggestions + candidates; publish() }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* Keep the original result set. */ }
    }
}

/** One profile-scoped, cancellable query. Keep existing catalogue permissions and caches. */
internal fun MetadataRepository.fireTitleCompletions(
    text: String, type: String?, known: List<MediaItem>, allowed: (MediaItem) -> Boolean,
): kotlinx.coroutines.flow.Flow<List<MediaItem>> = kotlinx.coroutines.flow.channelFlow {
    val matcher = FireTitleMatch(text)
    val local = matcher.ranked(emptyList(), known.take(120), type)
    if (local.isNotEmpty()) send(local.filter(allowed))
    var remote = emptyList<MediaItem>()
    var page = emptyList<MediaItem>()
    fun publish() {
        val titles = matcher.ranked(emptyList(), page + remote + local, type).filter(allowed)
        if (titles.isNotEmpty()) trySend(titles)
    }
    val job = launch {
        try {
            withTimeoutOrNull(1_800) {
                titleSuggestions(text, type).collect { remote = it; publish() }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* A slow completion service never replaces a local match. */ }
    }
    try {
        // The Torve backend may have title completions disabled. Reuse its first page on submit.
        if (text.length >= 3) {
            page = searchMultiPaged(text, 1, type).items
            publish()
        }
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { /* The other source can still return suggestions. */ }
    job.join()
    val anchor = matcher.anchor()
    if (anchor != null && page.isEmpty() && remote.isEmpty() && local.isEmpty()) {
        try {
            page = withTimeoutOrNull(900) { searchMultiPaged(anchor, 1, type).items }.orEmpty()
            publish()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* A missing hint should not interrupt input. */ }
    }
}
