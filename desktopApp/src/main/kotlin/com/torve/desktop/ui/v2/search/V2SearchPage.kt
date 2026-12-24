package com.torve.desktop.ui.v2.search

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.torve.data.ai.AiProvider
import com.torve.desktop.ui.components.TorveBanner
import com.torve.desktop.ui.components.TorveBannerTone
import com.torve.desktop.ui.components.TorveGhostButton
import com.torve.desktop.ui.l10n.ds
import com.torve.desktop.ui.theme.TorveDesktopThemeTokens
import com.torve.desktop.ui.v2.components.CatalogueBackdrop
import com.torve.desktop.ui.v2.components.V2PosterCard
import com.torve.desktop.ui.v2.discovery.DiscoveryControls
import com.torve.desktop.ui.v2.discovery.DiscoveryDropdownKey
import com.torve.desktop.ui.v2.discovery.DiscoveryDropdownOption
import com.torve.desktop.ui.v2.discovery.DiscoveryDropdownUiModel
import com.torve.desktop.ui.v2.discovery.MoodFilterUiModel
import com.torve.desktop.ui.v2.discovery.mixedDiscoveryFilterConfig
import com.torve.domain.discovery.applyMoodFilter
import com.torve.domain.discovery.nextSelectedMoodId
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.presentation.search.SearchUiState

/**
 * Combined catalogue + AI search page.
 *
 * The AI mode is an inline toggle on the same search bar - no extra
 * window, no overlay. Pressing the toggle:
 *   * with a configured AI provider → switches the search to natural-
 *     language mode. The TMDB results pane is replaced with AI-resolved
 *     results until toggled off.
 *   * without a configured AI provider → refuses to switch, surfaces
 *     a banner with a button to open the provider settings.
 *
 * A small badge next to the toggle shows which AI provider is connected
 * (e.g. "Claude", "ChatGPT") so the user always knows what's about to
 * answer.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun V2SearchPage(
    searchState: SearchUiState,
    onQueryChange: (String) -> Unit,
    onApplyFilter: (String?) -> Unit,
    onAiModeChange: (Boolean) -> Unit,
    onSubmitSearch: () -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onDiscover: () -> Unit = {},
    resultGrid: androidx.compose.foundation.lazy.grid.LazyGridState = rememberLazyGridState(),
    onOpenDetail: (MediaItem) -> Unit,
    /** Currently configured AI provider from Settings. */
    aiProvider: AiProvider,
    /** Active API key for that provider - blank means "not set up". */
    aiApiKey: String,
    /**
     * Caller jumps the user to the AI provider section in Settings. Wired
     * by V2App; null disables the "Open Settings" affordance on the
     * not-configured banner.
     */
    onOpenAiProviderSettings: (() -> Unit)? = null,
    librarySettings: com.torve.presentation.settings.SettingsUiState = com.torve.presentation.settings.SettingsUiState(),
) {
    val colors = TorveDesktopThemeTokens.colors
    val providerConfigured = aiApiKey.isNotBlank()
    val aiMode = searchState.aiSearchEnabled
    val aiLoading = searchState.isSearching
    var ordinaryQuery by remember { mutableStateOf("") }
    var notConfiguredNotice by remember { mutableStateOf(false) }
    var filtersExpanded by remember { mutableStateOf(false) }
    var selectedMoodId by remember { mutableStateOf("all") }
    val searchMoodChips = remember {
        listOf(
            MoodFilterUiModel("all", "All moods"),
            MoodFilterUiModel("dark", "Dark"),
            MoodFilterUiModel("funny", "Funny"),
            MoodFilterUiModel("cinematic", "Cinematic"),
            MoodFilterUiModel("acclaimed", "Critically acclaimed"),
            MoodFilterUiModel("hidden", "Hidden gems"),
        )
    }

    fun exitAiMode() {
        onAiModeChange(false)
        onQueryChange(ordinaryQuery)
    }

    LaunchedEffect(providerConfigured) {
        if (!providerConfigured && aiMode) exitAiMode()
    }

    val browsing = !aiMode && searchState.query.isBlank()
    LaunchedEffect(browsing) { if (browsing) onDiscover() }
    val raw = if (browsing) searchState.discoverResults else searchState.results
    val results = remember(raw, selectedMoodId) { raw.applyMoodFilter(selectedMoodId) }
    val resetKey = Triple(searchState.query, searchState.filter, selectedMoodId)
    var previousKey by remember { mutableStateOf(resetKey) }
    LaunchedEffect(resetKey) {
        if (previousKey != resetKey) resultGrid.requestScrollToItem(0)
        previousKey = resetKey
    }
    Box(Modifier.fillMaxSize()) {
        CatalogueBackdrop((if (aiMode) searchState.displayItems else results).firstOrNull()?.backdropUrl,
            hero = false, modifier = Modifier.fillMaxSize())

        Column(
            Modifier
                .fillMaxSize()
                .padding(start = 72.dp, end = 24.dp, top = 20.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val contentTypeValue = when (searchState.filter.mediaType) {
                "movie" -> "Movies"
                "tv" -> "TV Shows"
                else -> "All"
            }
            DiscoveryControls(
                config = mixedDiscoveryFilterConfig(
                    aiAvailable = true,
                    geminiReadyAvailable = aiProvider == AiProvider.GEMINI && providerConfigured,
                    showYear = false,
                ),
                query = searchState.query,
                onQueryChange = onQueryChange,
                isGeminiReady = aiProvider == AiProvider.GEMINI && providerConfigured,
                isAiSearchEnabled = providerConfigured,
                isAiSearchActive = aiMode,
                aiLoading = aiLoading,
                onSearchSubmit = onSubmitSearch.takeIf { aiMode },
                onAiSearchClick = {
                    if (aiMode) {
                        exitAiMode()
                        notConfiguredNotice = false
                    } else if (providerConfigured) {
                        ordinaryQuery = searchState.query
                        onQueryChange("")
                        onAiModeChange(true)
                        notConfiguredNotice = false
                    } else {
                        notConfiguredNotice = true
                    }
                },
                filtersExpanded = filtersExpanded,
                activeFilterCount = listOf(searchState.filter.mediaType != null, selectedMoodId != "all").count { it },
                onFiltersClick = { filtersExpanded = !filtersExpanded },
                canReset = searchState.filter.mediaType != null ||
                    searchState.query.isNotBlank() ||
                    aiMode ||
                    selectedMoodId != "all",
                onResetClick = {
                    onApplyFilter(null)
                    onQueryChange("")
                    onAiModeChange(false)
                    selectedMoodId = "all"
                    notConfiguredNotice = false
                },
                dropdowns = listOf(
                    DiscoveryDropdownUiModel(
                        key = DiscoveryDropdownKey.ContentType,
                        label = "Type",
                        value = contentTypeValue,
                        options = listOf(
                            DiscoveryDropdownOption("All") { onApplyFilter(null) },
                            DiscoveryDropdownOption("Movies") { onApplyFilter("movie") },
                            DiscoveryDropdownOption("TV Shows") { onApplyFilter("tv") },
                        ),
                    ),
                ),
                moods = searchMoodChips,
                selectedMoodIds = setOf(selectedMoodId),
                onMoodClick = { mood ->
                    selectedMoodId = nextSelectedMoodId(selectedMoodId, mood.id)
                },
            )
            // ── Search bar with inline AI toggle + provider status ──
            if (notConfiguredNotice && !providerConfigured) {
                TorveBanner(
                    title = ds("AI search needs a provider"),
                    description = ds("Set up an AI provider (Claude, ChatGPT, Gemini, Perplexity, or DeepSeek) in Settings → Integrations → AI Provider before turning AI search on."),
                    tone = TorveBannerTone.Warning,
                )
                onOpenAiProviderSettings?.let { open ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TorveGhostButton(
                            text = ds("Open AI provider settings"),
                            onClick = {
                                notConfiguredNotice = false
                                open()
                            },
                        )
                        TorveGhostButton(
                            text = ds("Dismiss"),
                            onClick = { notConfiguredNotice = false },
                        )
                    }
                }
            }

            if (aiMode) {
                val grid = rememberLazyGridState()
                val filtered = remember(searchState.displayItems, selectedMoodId) {
                    searchState.displayItems.applyMoodFilter(selectedMoodId)
                }
                val sections = remember(filtered, searchState.filter.mediaType) {
                    if (searchState.filter.mediaType == null) listOf(
                        "Movies" to filtered.filter { it.type == MediaType.MOVIE },
                        "TV Shows" to filtered.filter { it.type == MediaType.SERIES },
                    ).filter { it.second.isNotEmpty() } else listOf(null to filtered)
                }
                if (aiLoading) CircularProgressIndicator(color = colors.accent, modifier = Modifier.align(Alignment.CenterHorizontally))
                searchState.error?.let { error ->
                    TorveBanner(title = ds("AI search failed"), description = error, tone = TorveBannerTone.Error)
                    TorveGhostButton(text = ds("Try again"), onClick = onRetry)
                }
                if (searchState.hasActiveSearch && filtered.isEmpty() && !searchState.searchHasMore && searchState.error == null) {
                    Text(ds("No matches"), color = colors.textSecondary)
                }
                val nearEnd by remember(grid) {
                    derivedStateOf {
                        val layout = grid.layoutInfo
                        val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
                        lastVisible >= 0 && lastVisible >= layout.totalItemsCount - 6
                    }
                }
                LaunchedEffect(searchState.query, searchState.filter, selectedMoodId) { grid.requestScrollToItem(0) }
                LaunchedEffect(searchState.searchPage, searchState.searchHasMore, nearEnd) {
                    if (nearEnd && searchState.searchHasMore && !searchState.isLoadingMore) onLoadMore()
                }

                LazyVerticalGrid(
                    columns = GridCells.Adaptive(148.dp),
                    state = grid,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    sections.forEach { (title, posters) ->
                        if (title != null) {
                            item(key = "media_heading:$title", span = { GridItemSpan(maxLineSpan) }) {
                                Text(ds(title), style = MaterialTheme.typography.titleMedium)
                            }
                        }
                        items(posters, key = { item -> "${item.type}:${item.id}" }) { item ->
                            V2PosterCard(
                                title = item.title, imageUrl = item.posterUrl,
                                year = item.year?.toString(), rating = item.rating?.takeIf { it > 0 }?.let { String.format("%.1f", it) },
                                backdropUrl = item.backdropUrl, overview = item.overview,
                                onClick = { onOpenDetail(item) },
                            )
                        }
                    }
                    if (searchState.searchHasMore) {
                        item(key = "search_more", span = { GridItemSpan(maxLineSpan) }) {
                            if (searchState.isLoadingMore) CircularProgressIndicator(color = colors.accent)
                            else TorveGhostButton(text = ds("Load more results"), onClick = onLoadMore)
                        }
                    }
                }
                return@Column
            }

            val loading = searchState.isSearching || (browsing && searchState.isDiscovering)
            val match = remember(results, searchState.query) {
                val query = searchState.query.trim().lowercase()
                if (query.isBlank()) return@remember null
                val exact = results.firstOrNull { it.title.trim().equals(query, ignoreCase = true) }
                val alternative = results.firstOrNull {
                    val title = it.title.trim().lowercase()
                    title != query && oneEditMatch(title, query)
                }
                // A rare exact title may also be a misspelling of a widely watched one.
                // Keep both in the results and never rewrite the user's query.
                when {
                    exact == null -> alternative
                    query.length >= 8 && alternative != null &&
                        (alternative.voteCount ?: 0) >= 1000 &&
                        (alternative.voteCount ?: 0) > 20L * (exact.voteCount ?: 0) -> alternative
                    else -> exact
                }
            }
            val more = if (browsing) searchState.discoverHasMore else searchState.searchHasMore
            val remaining = if (match == null) results else results.filterNot { it == match }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(148.dp), state = resultGrid,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                if (loading) item(span = { GridItemSpan(maxLineSpan) }) {
                    androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.accent)
                }
                if (searchState.error != null) item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(ds("Couldn’t load results"), color = colors.textSecondary)
                        TorveGhostButton(ds("Retry"), onRetry)
                    }
                }
                if (match != null) item(key = "match:${match.type}:${match.id}", span = { GridItemSpan(maxLineSpan) }) {
                    val plex = com.torve.desktop.ui.v2.detail.rememberDesktopPlex(match, librarySettings, 1, emptyList())
                    val jellyfin = com.torve.desktop.ui.v2.detail.rememberDesktopJellyfin(match, librarySettings)
                    val emby = com.torve.desktop.ui.v2.detail.rememberDesktopEmby(match, librarySettings)
                    val libraries = listOfNotNull("Plex".takeIf { plex?.titleAvailable == true },
                        "Jellyfin".takeIf { jellyfin?.titleAvailable == true }, "Emby".takeIf { emby?.titleStatus == true })
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        com.torve.desktop.ui.v2.components.rememberCachedBitmap(match.posterUrl)?.let { poster ->
                            androidx.compose.foundation.Image(poster, match.title,
                                Modifier.width(120.dp).height(180.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                                    .clickable { onOpenDetail(match) }, contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            val heading = if (match.title.trim().equals(searchState.query.trim(), ignoreCase = true)) ds("Best match") else ds("Did you mean…")
                            Text(heading + "  ·  " + (libraries.joinToString().ifEmpty { ds("Catalogue") }), color = colors.accent)
                            Text(match.title + (match.year?.let { " ($it)" } ?: ""), style = MaterialTheme.typography.headlineMedium)
                            match.overview?.takeIf { it.isNotBlank() }?.let {
                                Text(it, color = colors.textSecondary, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            }
                            com.torve.desktop.ui.components.TorvePrimaryButton(ds("Details"), { onOpenDetail(match) })
                        }
                    }
                }
                if (!loading && searchState.error == null && results.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(ds(when {
                        selectedMoodId != "all" || searchState.filter.mediaType != null -> "No matches for these filters."
                        browsing -> "Search for a movie or TV show"
                        else -> "No results"
                    }), color = colors.textSecondary)
                }
                if (remaining.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(ds(if (browsing) "Discover" else if (match != null) "More results" else "Results"),
                        style = MaterialTheme.typography.titleLarge, color = colors.textPrimary)
                }
                items(remaining) { item ->
                    V2PosterCard(title = item.title, imageUrl = item.posterUrl,
                        year = item.year?.toString(), rating = item.rating?.takeIf { it > 0 }?.let { String.format("%.1f", it) },
                        ratings = item.ratings, backdropUrl = item.backdropUrl, overview = item.overview,
                        onClick = { onOpenDetail(item) })
                }
                if (more) item(span = { GridItemSpan(maxLineSpan) }) {
                    if (searchState.isLoadingMore) CircularProgressIndicator(color = colors.accent)
                    else TorveGhostButton(ds("Load more results"), onLoadMore)
                }
            }
        }
        if (!aiMode) VerticalScrollbar(
            adapter = rememberScrollbarAdapter(resultGrid),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = 4.dp),
        )
    }
}

// Promote only an unambiguous exact title or a single typo in a longer query.
internal fun oneEditMatch(title: String, query: String): Boolean {
    if (query.length < 5 || kotlin.math.abs(title.length - query.length) > 1) return false
    val shorter = if (title.length < query.length) title else query
    val longer = if (title.length < query.length) query else title
    val i = shorter.indices.firstOrNull { shorter[it] != longer[it] } ?: return true
    if (shorter.length != longer.length) return shorter.substring(i) == longer.substring(i + 1)
    return shorter.substring(i + 1) == longer.substring(i + 1) ||
        (i + 1 < shorter.length && shorter[i] == longer[i + 1] && shorter[i + 1] == longer[i] &&
            shorter.substring(i + 2) == longer.substring(i + 2))
}
