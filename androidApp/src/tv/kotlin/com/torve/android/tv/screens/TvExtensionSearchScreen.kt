package com.torve.android.tv.screens

import com.torve.android.tv.components.tvPosterLeftBoundary

import com.torve.android.tv.components.tvSettingsLabel as localizedUiText

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.key.*
import androidx.compose.foundation.focusGroup
import com.torve.android.tv.components.TvPreviewControls
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.focus.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.torve.android.tv.components.rememberTvVisibleMetadata
import com.torve.android.ui.theme.Silver
import com.torve.android.ui.theme.Snow
import com.torve.data.addon.StremioAddonClient
import com.torve.data.addon.toMediaItem
import com.torve.data.auth.UserIdProvider
import com.torve.data.auth.withPersonalDataScope
import com.torve.data.contentpolicy.ContentPolicyRepository
import com.torve.domain.model.*
import com.torve.domain.repository.AddonRepository
import com.torve.domain.repository.MetadataRepository
import com.torve.domain.repository.WatchHistoryRepository
import com.torve.presentation.contentpolicy.ContentPolicyFilter
import com.torve.presentation.settings.SettingsViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.koin.compose.koinInject

/** All installed title searches share one TV toolbar, filter panel and result grid. */
@Composable
internal fun TvExtensionSearchScreen(
    railFocusRequester: FocusRequester,
    onMediaClick: (MediaItem) -> Unit,
    onFirstContentRequester: (FocusRequester) -> Unit,
    onContentFocused: (FocusRequester) -> Unit,
    shouldAutoFocus: Boolean,
    onManage: () -> Unit,
    initialQuery: String = "",
    initialFilterType: String? = null,
    onPosterMenuRequested: ((MediaItem, Rect?, FocusRequester) -> Unit)? = null,
    screenActive: Boolean = true,
) {
    val settings: SettingsViewModel = koinInject()
    val repository: AddonRepository = koinInject()
    val client: StremioAddonClient = koinInject()
    val ids: UserIdProvider = koinInject()
    val policy: ContentPolicyRepository = koinInject()
    val filter: ContentPolicyFilter = koinInject()
    val preferences by settings.state.collectAsState()
    val policyState by policy.state.collectAsState()
    val watchedRevision by produceState(0, filter, preferences.personalDataUserId) {
        filter.awaitProfileBoundary()
        filter.discoveryChanges().collect { value += 1 }
    }
    val model: TvExtensionSearchState = viewModel(key = "tv-extension-search:${preferences.personalDataUserId}",
        factory = remember { viewModelFactory { initializer { TvExtensionSearchState() } } })
    var sources by remember(preferences.personalDataUserId) { mutableStateOf<List<TvExtensionSearchSource>>(emptyList()) }
    LaunchedEffect(initialQuery, initialFilterType) {
        if (initialQuery.isNotBlank() && model.query != initialQuery) { model.query = initialQuery; model.revision++ }
        if (initialFilterType != null) model.filters = model.filters.copy(type = initialFilterType)
    }
    LaunchedEffect(preferences.personalDataUserId) {
        sources = withContext(Dispatchers.IO) { ids.withPersonalDataScope { tvExtensionSearchSources(repository.getEnabledAddons()) } }
        model.hasAi = sources.any { it.isAi }
        model.sourceCount = sources.count { !it.isAi }
    }
    val requestKey = "${model.query}:${model.aiMode}:${model.revision}:${sources.map { it.key }}"
    LaunchedEffect(preferences.personalDataUserId, requestKey) {
        val query = model.query.trim()
        if (query.length < 2 || sources.isEmpty() || model.loadedRequest == requestKey) return@LaunchedEffect
        val targets = sources.filter { it.isAi == model.aiMode }
        model.items = emptyList(); model.error = null; model.busy = true
        try {
            if (targets.isEmpty()) { model.error = "No title-search extension is available. Add a searchable catalogue in Extensions."; return@LaunchedEffect }
            val matcher = if (fireSearch && !model.aiMode) FireTitleMatch(query) else null
            val budget = Semaphore(3)
            val notices = mutableListOf<String>()
            supervisorScope {
                targets.map { source -> async {
                    budget.withPermit {
                        try {
                            suspend fun fetch(term: String) = withContext(Dispatchers.IO) {
                                ids.withPersonalDataScope {
                                    client.fetchCatalog(source.addon.manifestUrl.removeSuffix("/manifest.json").trimEnd('/'),
                                        source.catalog.type, source.catalog.id, search = term, failOnError = true)
                                }.metas.map { it.copy(type = it.type.ifBlank { source.catalog.type }).toMediaItem() }
                            }
                            val incoming = withTimeout(9_000) { fetch(query) }
                            notices += incoming.mapNotNull { it.catalogueNotice }
                            // Only retry a genuinely empty title search, against the same enabled extension.
                            val anchor = matcher?.anchor()
                            val valid = if (incoming.isEmpty() && matcher != null && anchor != null) {
                                val candidates = try {
                                    withTimeoutOrNull(1_500) { fetch(anchor) }.orEmpty()
                                } catch (cancelled: CancellationException) { throw cancelled }
                                catch (_: Exception) { emptyList() }
                                matcher.ranked(emptyList(), candidates.filter { it.catalogueNotice == null && !it.isContentPlaceholder })
                            } else incoming.filter { it.catalogueNotice == null && !it.isContentPlaceholder }
                            currentCoroutineContext().ensureActive()
                            model.items = (model.items + valid).groupBy { it.tvSearchStableKey() }.values
                                .map { duplicates -> duplicates.reduce(::mergeTvSearchDuplicate) }.take(180)
                        } catch (_: TimeoutCancellationException) { notices += "A search extension took too long to respond." }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { notices += "A search extension could not be reached." }
                    }
                } }.awaitAll()
            }
            if (notices.isNotEmpty()) model.error = notices.distinct().joinToString("\n\n").take(1600)
            model.loadedRequest = requestKey
        } finally { model.busy = false }
    }
    val enriched = rememberTvVisibleMetadata(model.items, "extension-search", maximumCandidates = 80,
        needsDetails = model.filters.genre != null || model.filters.fromYear != null || model.filters.throughYear != null || model.filters.runtime != null)
    @Suppress("UNUSED_VARIABLE") val visibilityVersion = watchedRevision
    val permitted = filter.filterItems(policyState, ContentAccessContext.DIRECT_SEARCH, enriched, ContentSourceType.ADDON).items
    TvExtensionSearchContent(model, permitted, railFocusRequester, onMediaClick, onFirstContentRequester,
        onContentFocused, shouldAutoFocus, onManage, onPosterMenuRequested,
        preferences.personalDataUserId, preferences.appLanguage.code, screenActive)
}

@Composable
internal fun TvExtensionSearchContent(
    model: TvExtensionSearchState,
    items: List<MediaItem>,
    rail: FocusRequester,
    onMedia: (MediaItem) -> Unit,
    publish: (FocusRequester) -> Unit,
    focused: (FocusRequester) -> Unit,
    autoFocus: Boolean,
    manage: () -> Unit,
    onPosterMenuRequested: ((MediaItem, Rect?, FocusRequester) -> Unit)? = null,
    owner: String? = null,
    language: String = "en",
    screenActive: Boolean = true,
) {
    val metadata: MetadataRepository = koinInject()
    val historyRepository: WatchHistoryRepository = koinInject()
    val toolbar = remember { List(6) { FocusRequester() } }
    val firstResult = remember { FocusRequester() }
    val firstNoticeAction = remember { FocusRequester() }
    val manageRequester = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    var filtersOpen by remember { mutableStateOf(false) }
    var restoreGrid by remember { mutableStateOf(false) }
    var gridFocused by remember { mutableStateOf(false) }
    val trailer = remember(model, owner) { TvPreviewControls() }
    var density by remember { mutableStateOf(TvSearchDensity.SHOWCASE) }
    var recent by remember { mutableStateOf(emptyList<String>()) }
    val posterScores = remember(model) { mutableStateMapOf<String, MediaRatings>() }
    val results = filterTvExtensionSearch(items.map { item ->
        posterScores[item.tvSearchStableKey()]?.let { score -> item.copy(ratings = score) } ?: item
    }, model.filters)
    val columns = density.columns
    var selectedKey by remember(model) { mutableStateOf<String?>(null) }
    val selected = results.firstOrNull { it.tvSearchStableKey() == selectedKey } ?: results.firstOrNull()
    val preview by produceState(Triple<String?, MediaItem?, Boolean>(null, null, false), model, selected?.tvSearchStableKey(), selected?.tmdbId) {
        val item = selected
        val key = item?.tvSearchStableKey()
        value = Triple(key, item, item != null && item.logoUrl.isNullOrBlank())
        if (item == null) return@produceState
        try {
            if (item.logoUrl.isNullOrBlank() || item.overview.isNullOrBlank()) {
                delay(if (fireSearch) 65L else 250L)
                val enriched = withTimeoutOrNull(7_000) { withContext(Dispatchers.IO) {
                    loadTvSearchPreviewArtwork(item,
                        presentation = { type, id -> metadata.getPresentation(type, id) },
                        logo = metadata::getLogoUrl,
                        onLogoReady = { url ->
                            if (fireSearch) withContext(Dispatchers.Main.immediate) {
                                value = Triple(key, item.copy(logoUrl = url), false)
                            }
                        },
                        findByImdb = { imdb, type -> metadata.findByImdbId(imdb, type) })
                } }
                value = Triple(key, enriched ?: value.second ?: item, false)
            } else value = Triple(key, item, false)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { value = Triple(key, item, false) }
    }
    val previewItem = selected?.let { base ->
        preview.second?.takeIf { it.tvSearchStableKey() == base.tvSearchStableKey() }?.let { enriched ->
            base.copy(tmdbId = base.tmdbId ?: enriched.tmdbId,
                logoUrl = base.logoUrl?.takeIf { it.isNotBlank() } ?: enriched.logoUrl,
                backdropUrl = base.backdropUrl?.takeIf { it.isNotBlank() } ?: enriched.backdropUrl,
                overview = base.overview?.takeIf { it.isNotBlank() } ?: enriched.overview,
                runtime = base.runtime ?: enriched.runtime)
        } ?: base
    }
    val watched by produceState<List<WatchHistoryEntry>>(emptyList(), model, selected?.id, selected?.type) {
        value = emptyList()
        val item = selected ?: return@produceState
        try { historyRepository.observeForMedia(item.id).collect { value = it } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { }
    }
    val gridState = rememberLazyGridState()
    TvSearchPosterRatingsEffect(results, gridState, model) { enriched ->
        enriched.forEach { item -> item.ratings?.let { posterScores[item.tvSearchStableKey()] = it } }
    }
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    LaunchedEffect(Unit) { publish(toolbar[0]) }
    LaunchedEffect(autoFocus) { if (autoFocus) { withFrameNanos { }; toolbar[0].requestFocus() } }
    fun moveDown() { runCatching {
        when {
            model.error != null -> firstNoticeAction.requestFocus()
            results.isNotEmpty() -> {
                val last = selectedKey?.takeIf { key -> fireSearch && gridState.layoutInfo.visibleItemsInfo.any { it.key == key } }
                (requesters[last] ?: firstResult).requestFocus()
            }
            model.sourceCount == 0 && !model.busy && model.query.isBlank() -> manageRequester.requestFocus()
        }
    } }
    fun belowNotice() { if (results.isNotEmpty()) runCatching { firstResult.requestFocus() } }
    fun closeFilters() {
        filtersOpen = false
        scope.launch {
            withFrameNanos { }
            if (restoreGrid && results.isNotEmpty()) moveDown() else toolbar[4].requestFocus()
            restoreGrid = false
        }
    }
    BackHandler(!filtersOpen && screenActive && !trailer.full) {
        if (fireSearch && gridFocused) toolbar[0].requestFocus() else rail.requestFocus()
    }
    val active = fireSearch && screenActive && gridFocused && !filtersOpen && selectedKey != null &&
        selectedKey == previewItem?.tvSearchStableKey()
    Box(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
        when {
            !fireSearch || !screenActive || filtersOpen -> false
            active && trailer.key(event.nativeKeyEvent) -> true
            event.key == Key.Menu -> {
                if (event.type == KeyEventType.KeyUp) { restoreGrid = gridFocused; filtersOpen = true }
                true
            }
            else -> false
        }
    }) {
        if (fireSearch && previewItem != null) {
            if (!trailer.started) FireSearchArtwork(previewItem, Modifier.align(Alignment.TopEnd))
            if (active) FireSearchTrailer(previewItem, owner, language, trailer, Modifier.align(Alignment.TopEnd))
        }
        Column(Modifier.fillMaxSize().padding(if (fireSearch) PaddingValues(start = 32.dp, top = 11.dp, end = 32.dp)
            else PaddingValues(start = 28.dp, top = 22.dp, end = 28.dp, bottom = 20.dp)),
            verticalArrangement = Arrangement.spacedBy(if (fireSearch) 6.dp else 14.dp)) {
            TvSearchToolbar("extension-search", model.query, model.aiMode, model.hasAi, model.filters.type,
                model.filters.count, density, recent,
                toolbar[0], toolbar[1], toolbar[2], toolbar[3], toolbar[4], toolbar[5], rail, firstResult,
                onMoveDown = ::moveDown,
                onQueryCommitted = { query -> model.query = query; model.revision++; recent = (listOf(query) + recent).filter { it.isNotBlank() }.distinct().take(8) },
                onRemoveRecent = { recent = recent - it }, onClearRecent = { recent = emptyList() },
                onToggleAi = { model.aiMode = !model.aiMode },
                onFilterTypeChange = { model.filters = model.filters.copy(type = it) },
                onOpenFilters = { filtersOpen = true }, onDensityChange = { density = it }, onContentFocused = focused,
                suggestTitles = { text ->
                    // Extension-only mode never contacts a separate metadata provider as the user types.
                    kotlinx.coroutines.flow.flowOf(if (fireSearch) FireTitleMatch(text).ranked(emptyList(), items, model.filters.type)
                        else emptyList())
                })
            if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            model.error?.let { notice ->
                Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .48f), shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().testTag("search.provider.notice")) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(localizedUiText(if (model.aiMode) "AI search extension unavailable" else "Search extension needs attention"), color = Snow, style = MaterialTheme.typography.titleMedium)
                        Text(localizedUiText(notice), color = Silver, maxLines = 5, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val actionModifier = Modifier.focusProperties { up = toolbar[0] }
                            if (model.aiMode) TvSearchToolbarButton(localizedUiText("Use title search"), actionModifier.focusRequester(firstNoticeAction),
                                onFocused = {}, onClick = { toolbar[0].requestFocus(); model.aiMode = false }, onMoveDown = ::belowNotice)
                            TvSearchToolbarButton(localizedUiText("Try again"), actionModifier.then(if (!model.aiMode) Modifier.focusRequester(firstNoticeAction) else Modifier),
                                onFocused = {}, onClick = { toolbar[0].requestFocus(); model.revision++ }, onMoveDown = ::belowNotice)
                            TvSearchToolbarButton(localizedUiText("Extensions"), Modifier.focusProperties { up = toolbar[0] }, onFocused = {}, onClick = manage, onMoveDown = ::belowNotice)
                        }
                    }
                }
            }
            Text(localizedUiText(when {
                model.query.length < 2 -> "Search movies and shows across your installed extensions. Filters are available before you search."
                model.busy && results.isEmpty() -> "Searching…"
                results.isEmpty() && model.filters.count > 0 -> "No matching titles. Try adjusting your filters."
                results.isEmpty() -> "No matching titles. Try another title."
                else -> "${results.size} titles · ${if (model.aiMode) "AI extension search" else "Title search"}"
            }), color = Silver, style = MaterialTheme.typography.bodyMedium)
            if (model.sourceCount == 0 && !model.busy && model.query.isBlank()) {
                TvSearchToolbarButton(localizedUiText("Manage extensions"), Modifier.focusRequester(manageRequester).focusProperties { up = toolbar[0]; left = rail },
                    onFocused = {}, onClick = manage, onMoveDown = {})
            }
            TvSearchResultsLayout(Modifier.fillMaxWidth().weight(1f), showPreview = previewItem != null,
                preview = { modifier ->
                    if (fireSearch && previewItem != null) FireSearchDetails(previewItem, watched.isNotEmpty(), null, trailer.started, modifier,
                        artworkLookupPending = previewItem.logoUrl.isNullOrBlank() &&
                            (preview.first != selected?.tvSearchStableKey() || preview.third))
                    else TvSearchSelectedPreviewV2(previewItem, history = watched, modifier = modifier,
                    artworkLookupPending = previewItem?.logoUrl.isNullOrBlank() &&
                        (preview.first != selected?.tvSearchStableKey() || preview.third)) }) {
                LazyVerticalGrid(GridCells.Fixed(columns),
                    Modifier.weight(1f).fillMaxHeight().testTag("search.extension.results")
                        .onFocusChanged { gridFocused = it.hasFocus }.focusGroup(), state = gridState,
                    verticalArrangement = Arrangement.spacedBy(if (fireSearch) 10.dp else 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (!fireSearch) 12.dp else if (columns >= 10) 8.dp else 14.dp),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp)) {
                    itemsIndexed(results, key = { _, item -> item.tvSearchStableKey() }) { index, item ->
                        val requester = requesters.getOrPut(item.tvSearchStableKey()) { FocusRequester() }
                        TvSearchResultCard(item, density, Modifier.fillMaxWidth().then(if (fireSearch) Modifier else Modifier.aspectRatio(2f / 3f)).focusRequester(requester)
                            .then(if (index == 0) Modifier.focusRequester(firstResult) else Modifier)
                            .testTag("search_result:${item.id}")
                            .tvSearchGridNavigation(index, results.size, columns, gridState, scope,
                                requesterAt = { targetIndex -> results.getOrNull(targetIndex)?.let { target ->
                                    requesters.getOrPut(target.tvSearchStableKey()) { FocusRequester() }
                                } }, header = toolbar[0])
                            .focusProperties { if (index < columns) up = toolbar[0]; if (index % columns == 0) left = tvPosterLeftBoundary },
                            onFocused = { selectedKey = item.tvSearchStableKey(); focused(requester) }, onClick = { onMedia(item) },
                            onContextMenuRequested = onPosterMenuRequested?.let { open -> { bounds -> open(item, bounds, requester) } })
                    }
                }
            }
            if (fireSearch) FireSearchLegend(gridFocused, trailer.started)
        }
    }
    if (filtersOpen) TvExtensionSearchFilterDialog(model.filters,
        genres = (listOf("Action", "Adventure", "Animation", "Comedy", "Crime", "Documentary", "Drama", "Family", "Fantasy", "Horror", "Mystery", "Romance", "Science Fiction", "Thriller") +
            items.flatMap { it.genres.map { genre -> genre.name } }).distinct().sorted(),
        apply = { model.filters = it; closeFilters() }, dismiss = ::closeFilters)
}
