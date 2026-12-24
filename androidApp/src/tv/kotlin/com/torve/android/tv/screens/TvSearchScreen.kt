package com.torve.android.tv.screens

import com.torve.android.tv.components.ScreenPart
import com.torve.android.tv.components.tvPosterLeftBoundary

import com.torve.android.ui.community.parityLabel

import com.torve.android.tv.components.tvSettingsLabel as localizedUiText

import com.torve.android.tv.components.tvGlassControl
import android.content.Context
import android.util.Log
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import com.torve.android.remote.TorveRemotePopup as Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.zIndex
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.torve.android.R
import com.torve.android.tv.TV_FILTER_ROW_NESTED_END_GUTTER
import com.torve.android.tv.TV_PAGE_BOTTOM_GUTTER
import com.torve.android.tv.TV_PAGE_CONTENT_GUTTER
import com.torve.android.tv.TV_PAGE_END_GUTTER
import com.torve.android.tv.TV_PAGE_TOP_GUTTER
import com.torve.android.tv.TvImagePrefetcher
import com.torve.android.tv.TvScreenCache
import com.torve.android.tv.components.TvMediaContextMenuAction
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import com.torve.android.tv.components.tvExternalCardRatingPrefs
import com.torve.android.tv.focus.TvFocusTargetId
import com.torve.android.tv.focus.TvScreenFocusHandle
import com.torve.android.tv.focus.rememberRegisteredTvFocusRequester
import com.torve.android.tv.focus.rememberTvModalFocusRestoreController
import com.torve.android.ui.theme.*
import com.torve.data.ai.KeywordSearchResult
import com.torve.data.ai.KeywordSearchService
import com.torve.data.mdblist.MdbListApi
import com.torve.data.mdblist.RatingsEnricher
import com.torve.domain.integrations.IntegrationSecretKey
import com.torve.domain.integrations.IntegrationSecretStore
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.model.WatchHistoryEntry
import com.torve.domain.model.RatingDisplayPrefs
import com.torve.domain.model.extractImdbIdOrNull
import com.torve.domain.model.extractTmdbIdOrNull
import com.torve.domain.model.hasExternalRatingLookupIdentity
import com.torve.domain.model.needsExternalRatingEnrichment
import com.torve.domain.model.withFallbackTmdbScore
import com.torve.domain.repository.MetadataRepository
import com.torve.domain.repository.PreferencesRepository
import com.torve.domain.repository.WatchHistoryRepository
import com.torve.domain.sourceavailability.SourceAvailabilityAggregator
import com.torve.domain.sourceavailability.SourceAvailabilityRecord
import com.torve.domain.sourceavailability.SourceAvailabilityKind
import com.torve.presentation.settings.SettingsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.catch
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.koin.compose.koinInject
import java.util.Calendar

private enum class SearchMode { STANDARD, AI }

internal enum class TvSearchDensity(val columns: Int, val label: String) {
    SHOWCASE(6, "Large"),
    RELAXED(8, "Medium"),
    BALANCED(10, "Small"),
    COMPACT(12, "Compact"),
}

internal enum class TvSearchSort(val label: String) {
    RELEVANCE("Best match"),
    IMDB_DESC("IMDb rating high"),
    IMDB_ASC("IMDb rating low"),
    ROTTEN_TOMATOES_DESC("Rotten Tomatoes high"),
    ROTTEN_TOMATOES_ASC("Rotten Tomatoes low"),
    RT_AUDIENCE_DESC("RT audience high"),
    RT_AUDIENCE_ASC("RT audience low"),
    TMDB_DESC("TMDB rating high"),
    TMDB_ASC("TMDB rating low"),
    VOTES_DESC("IMDb votes high"),
    VOTES_ASC("IMDb votes low"),
    POPULARITY_DESC("Popular"),
    POPULARITY_ASC("Least popular"),
    TITLE_ASC("A-Z"),
    TITLE_DESC("Z-A"),
}

private data class TvSearchFilterGroup(
    val key: String,
    val label: String,
    val options: List<Pair<Int, String>>,
)

private data class TvSearchFilterChipSpec(
    val groupKey: String,
    val id: Int,
    val label: String,
)

private data class TvSearchFilterVisualRow(
    val groupLabel: String?,
    val chipIndices: List<Int>,
)

private const val TV_SEARCH_DISCOVER_PAGE_COUNT = 2
private const val TV_SEARCH_RATING_DISCOVER_PAGE_COUNT = 6
private const val TV_SEARCH_MAX_RESULTS = 300
private const val TV_SEARCH_PREFETCH_RESULT_COUNT = 96
private const val TV_SEARCH_RATING_CACHE_COUNT = 180
private const val TV_SEARCH_RATING_ENRICH_COUNT = 12
private const val TV_SEARCH_RECENT_PREF_KEY = "tv_recent_searches_v1"
private const val TV_SEARCH_RECENT_LIMIT = 8
private const val TV_SEARCH_DETAIL_HYDRATE_COUNT = 12
private const val TV_SEARCH_LOAD_AHEAD_ROWS = 2
private const val TV_SEARCH_TOP_RATED_LOAD_AHEAD_ROWS = 4
private const val TV_SEARCH_RESULT_PAGE_SIZE = 40
private const val TV_SEARCH_VERIFIED_INITIAL_RESULT_COUNT = 12
private const val TV_SEARCH_VERIFIED_RESULT_INCREMENT = 12
private const val TV_SEARCH_VERIFIED_MAX_CANDIDATE_PAGES_PER_BATCH = 1
private const val TV_SEARCH_MAX_CANDIDATES = 10_000
internal const val TV_SEARCH_TOP_RATED_FILTER = -1.0
internal const val TV_SEARCH_TOP_RATED_MIN_SCORE = 7.0
internal const val TV_SEARCH_TOP_RATED_MIN_VOTES = 500
internal val TV_SEARCH_IMDB_VOTE_THRESHOLDS = listOf(1_000, 5_000, 10_000, 25_000, 50_000, 100_000)
private val TV_SEARCH_YEAR_RANGE_STARTS = listOf(2020, 2010, 2000, 1990, 1980, 1970, 0)

private data class TvSearchCandidatePage(
    val items: List<MediaItem>,
    val page: Int,
    val totalPages: Int,
)

internal data class TvAiSearchPagingPlan(
    val query: String,
    val title: String,
    val mediaType: String,
    val sortBy: String,
    val genreIds: Set<Int>,
    val keywordIds: Set<Int>,
    val yearFrom: Int?,
    val yearTo: Int?,
    val minRating: Float?,
    val personId: Int?,
    val isDirector: Boolean,
    val requestedResultCount: Int? = null,
) {
    val resultLimit: Int get() = requestedResultCount?.coerceAtMost(TV_SEARCH_MAX_CANDIDATES) ?: TV_SEARCH_MAX_CANDIDATES
}

internal data class TvAiSearchPageRequest(
    val type: String,
    val page: Int,
    val sortBy: String,
    val withGenres: String?,
    val withKeywords: String?,
    val minRating: Float?,
    val yearFrom: Int?,
    val yearTo: Int?,
    val runtimeGte: Int?,
    val runtimeLte: Int?,
    val originalLanguage: String?,
    val withWatchProviders: String?,
    val watchRegion: String?,
    val withCompanies: String?,
    val withCast: String?,
    val withCrew: String?,
    val hasEmptyYearRange: Boolean,
)

internal fun TvAiSearchPagingPlan.pageRequest(
    page: Int,
    filterType: String?,
    selectedGenreIds: Set<Int>,
    selectedStudioIds: Set<Int>,
    selectedYearFrom: Int?,
    selectedYearTo: Int?,
    runtimeGte: Int?,
    runtimeLte: Int?,
    originalLanguage: String?,
    withWatchProviders: String?,
    regionCode: String,
): TvAiSearchPageRequest {
    val effectiveYearFrom = listOfNotNull(yearFrom, selectedYearFrom).maxOrNull()
    val effectiveYearTo = listOfNotNull(yearTo, selectedYearTo).minOrNull()
    return TvAiSearchPageRequest(
        type = filterType?.takeIf { it == "movie" || it == "tv" } ?: mediaType,
        page = page.coerceAtLeast(1),
        sortBy = sortBy,
        withGenres = (genreIds + selectedGenreIds)
            .takeIf { it.isNotEmpty() }
            ?.sorted()
            ?.joinToString(","),
        withKeywords = keywordIds
            .takeIf { it.isNotEmpty() }
            ?.sorted()
            ?.joinToString("|"),
        minRating = minRating,
        yearFrom = effectiveYearFrom,
        yearTo = effectiveYearTo,
        runtimeGte = runtimeGte,
        runtimeLte = runtimeLte,
        originalLanguage = originalLanguage,
        withWatchProviders = withWatchProviders,
        watchRegion = withWatchProviders?.let { regionCode },
        withCompanies = selectedStudioIds
            .takeIf { it.isNotEmpty() }
            ?.sorted()
            ?.joinToString("|"),
        withCast = personId?.takeUnless { isDirector }?.toString(),
        withCrew = personId?.takeIf { isDirector }?.toString(),
        hasEmptyYearRange = effectiveYearFrom != null &&
            effectiveYearTo != null &&
            effectiveYearFrom > effectiveYearTo,
    )
}

private data class TvSearchVerifiedBrowseBatch(
    val candidates: List<MediaItem>,
    val results: List<MediaItem>,
    val nextPage: Int,
    val totalPages: Int,
    val canLoadMore: Boolean,
)

@Composable
internal fun TvSearchScreen(
    railFocusRequester: FocusRequester,
    onMediaClick: (MediaItem) -> Unit,
    onFirstContentRequester: (FocusRequester) -> Unit,
    onContentFocused: (FocusRequester) -> Unit,
    initialQuery: String = "",
    initialFilterType: String? = null,
    instanceKey: String = "main",
    onClose: (() -> Unit)? = null,
    shouldAutoFocus: Boolean = true,
    registerFocusHandle: ((TvScreenFocusHandle?) -> Unit)? = null,
    drawBackground: Boolean = true,
    contextMenuActionsForItem: ((MediaItem, Float?) -> List<TvMediaContextMenuAction>)? = null,
    onContextMenuAction: ((MediaItem, TvMediaContextMenuAction, Float?) -> Unit)? = null,
    isScreenActive: Boolean = true,
) {
    val metadataRepo: MetadataRepository = koinInject()
    val settingsViewModel: SettingsViewModel = koinInject()
    val keywordSearchService: KeywordSearchService = koinInject()
    val ratingsEnricher: RatingsEnricher = koinInject()
    val prefsRepo: PreferencesRepository = koinInject()
    val watchHistoryRepo: WatchHistoryRepository = koinInject()
    val secretStore: IntegrationSecretStore = koinInject()
    val availabilityAggregator: SourceAvailabilityAggregator = koinInject()
    val settingsState by settingsViewModel.state.collectAsState()
    val posterMenu = rememberTvSearchPosterMenu(settingsState.personalDataUserId,
        contextMenuActionsForItem, onContextMenuAction, isScreenActive)
    if (settingsState.tmdbExtensionsLoaded && !settingsState.tmdbCatalogueEnabled) {
        var manage by rememberSaveable { mutableStateOf(false) }
        if (manage) TvExtensionsScreen(onBack = { manage = false })
        else TvExtensionSearchScreen(
            shouldAutoFocus = shouldAutoFocus, onContentFocused = onContentFocused,
            onFirstContentRequester = onFirstContentRequester, railFocusRequester = railFocusRequester,
            onMediaClick = onMediaClick, onManage = { manage = true }, initialQuery = initialQuery, initialFilterType = initialFilterType,
            onPosterMenuRequested = posterMenu.open, screenActive = isScreenActive && !posterMenu.showing)
        return
    }

    val context = LocalContext.current
    val screenId = remember(instanceKey) { "tv_search:$instanceKey" }
    val routeCacheKey = remember(instanceKey) {
        if (instanceKey == "main") TV_SEARCH_ROUTE_CACHE_KEY
        else "$TV_SEARCH_ROUTE_CACHE_KEY:$instanceKey"
    }
    val focusRestoreController = rememberTvModalFocusRestoreController(key = screenId)
    val restoredRouteCache = remember(routeCacheKey) {
        TvScreenCache.get<TvSearchRouteCacheState>(routeCacheKey)
            ?.takeIf { it.isFresh() }
            ?.also {
                Log.d(
                    "TvSearchCache",
                    "search_cache_restore queryLength=${it.query.length} results=${it.results.size}",
                )
            }
    }
    val restoredContentCache = restoredRouteCache?.takeIf { it.results.isNotEmpty() }

    var query by rememberSaveable(instanceKey) {
        mutableStateOf(restoredContentCache?.query ?: initialQuery)
    }
    var baseResults by remember { mutableStateOf(restoredContentCache?.baseResults.orEmpty()) }
    var results by remember { mutableStateOf(restoredContentCache?.results.orEmpty()) }
    val discoveryVisibility: com.torve.presentation.contentpolicy.ContentPolicyFilter = koinInject()
    val watchedRevision by produceState(0, discoveryVisibility, settingsState.personalDataUserId) {
        discoveryVisibility.awaitProfileBoundary()
        discoveryVisibility.discoveryChanges().collect { value += 1 }
    }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var searchMode by rememberSaveable { mutableStateOf(restoredContentCache?.searchMode ?: SearchMode.STANDARD) }
    var filterType by rememberSaveable(instanceKey) {
        mutableStateOf(restoredContentCache?.filterType ?: initialFilterType)
    } // "movie", "tv", or null (all)
    var selectedGenreIds by remember { mutableStateOf(restoredContentCache?.selectedGenreIds.orEmpty()) }
    var selectedStudioIds by remember { mutableStateOf(restoredContentCache?.selectedStudioIds.orEmpty()) }
    var selectedYear by remember { mutableStateOf(restoredContentCache?.selectedYear) }
    var selectedMinRating by remember { mutableStateOf(restoredContentCache?.selectedMinRating) }
    var selectedMinImdbVotes by remember { mutableStateOf(restoredContentCache?.selectedMinImdbVotes) }
    var selectedRuntimeFilter by remember { mutableStateOf(restoredContentCache?.selectedRuntimeFilter) }
    var selectedLanguageFilter by remember { mutableStateOf(restoredContentCache?.selectedLanguageFilter) }
    var selectedAvailabilityFilter by remember { mutableStateOf(restoredContentCache?.selectedAvailabilityFilter) }
    val searchOwner = discoveryVisibility.profileOwnerKey()
    var browseRefreshNonce by remember { mutableStateOf(0) }
    var availabilityByTitle by remember(query, searchMode, selectedAvailabilityFilter, searchOwner, browseRefreshNonce) {
        mutableStateOf<Map<Pair<Int, MediaType>, SourceAvailabilityRecord>>(emptyMap())
    }
    val readyKeys = if (selectedAvailabilityFilter == TvSearchAvailabilityFilter.READY) {
        baseResults.mapNotNull { item -> item.tmdbId?.let { it to item.type } }.distinct()
    } else emptyList()
    val checkingAvailability = readyKeys.any { it !in availabilityByTitle }
    val availabilityFailed = readyKeys.any { availabilityByTitle[it]?.probeFailed == true }
    var selectedSort by remember { mutableStateOf(restoredContentCache?.selectedSort ?: TvSearchSort.RELEVANCE) }
    var sortApplyNonce by remember { mutableStateOf(0) }
    var aiResultTitle by remember { mutableStateOf(restoredContentCache?.aiResultTitle) }
    var aiFallback by remember { mutableStateOf(restoredContentCache?.aiFallback ?: false) }
    var aiResolvedQuery by remember { mutableStateOf(restoredContentCache?.aiResolvedQuery) }
    var aiPagingPlan by remember { mutableStateOf(restoredContentCache?.aiPagingPlan) }
    val searchResultLimit = aiPagingPlan?.takeIf { searchMode == SearchMode.AI && it.query == query.trim() }
        ?.resultLimit ?: TV_SEARCH_MAX_RESULTS
    val visibleResults = remember(results, searchResultLimit, watchedRevision, settingsState.hideWatched,
        selectedAvailabilityFilter, availabilityByTitle) {
        results.filter { it.matchesTvSearchAvailability(selectedAvailabilityFilter, availabilityByTitle) &&
            discoveryVisibility.discoveryAllows(it, com.torve.domain.model.ContentAccessContext.DIRECT_SEARCH) }
            .take(searchResultLimit)
    }
    var filtersVisible by rememberSaveable { mutableStateOf(restoredContentCache?.filtersVisible ?: false) }
    var showFilters by rememberSaveable { mutableStateOf(false) }
    var density by rememberSaveable(key = "tv_search_density_v2:$screenId") {
        mutableStateOf(restoredContentCache?.density ?: runCatching {
            TvSearchDensity.valueOf(context.getSharedPreferences("tv_prefs", Context.MODE_PRIVATE)
                .getString("tv_search_density_v2", TvSearchDensity.SHOWCASE.name).orEmpty())
        }.getOrDefault(TvSearchDensity.SHOWCASE))
    }
    val groupMediaTypes = searchMode == SearchMode.AI && filterType == null
    val resultSections = remember(visibleResults, groupMediaTypes) {
        if (groupMediaTypes) listOf(
            "Movies" to visibleResults.filter { it.type == MediaType.MOVIE },
            "TV Shows" to visibleResults.filter { it.type == MediaType.SERIES },
        ).filter { it.second.isNotEmpty() } else listOf(null to visibleResults)
    }
    val gridPosters = remember(resultSections) { resultSections.flatMap { it.second } }
    val gridPositions = remember(resultSections, groupMediaTypes, density.columns) {
        if (groupMediaTypes) tvSearchGridPositions(resultSections.map { it.second.size }, density.columns) else emptyList()
    }
    val searchActionScope = rememberCoroutineScope()
    var openSearchNonce by remember { mutableStateOf(0) }
    var filterOrigin by remember { mutableStateOf<String?>(null) }
    var gridFocused by remember { mutableStateOf(false) }
    val trailer = remember(screenId, settingsState.personalDataUserId) { com.torve.android.tv.components.TvPreviewControls() }
    var focusResultsAfterClosingFilters by remember { mutableStateOf(false) }
    var focusCompactFiltersAfterHide by remember { mutableStateOf(false) }
    var focusFirstFilterAfterShow by remember { mutableStateOf(false) }
    var restoreAiFocusAfterToggle by remember { mutableStateOf(false) }
    var recentSearches by remember { mutableStateOf(emptyList<String>()) }
    var selectedResultKey by remember { mutableStateOf(restoredContentCache?.selectedMediaKey) }
    val previewArtworkLookupsCompleted = remember { mutableStateMapOf<String, Boolean>() }
    var selectedResult by remember {
        mutableStateOf(
            restoredContentCache?.selectedMediaKey?.let { key ->
                restoredContentCache.results.firstOrNull { it.tvSearchStableKey() == key }
            } ?: restoredContentCache?.results?.firstOrNull(),
        )
    }
    var lastLoadedSearchStateKey by remember { mutableStateOf(restoredContentCache?.loadStateKey) }
    var nextSearchPage by remember { mutableStateOf(restoredContentCache?.nextSearchPage ?: 2) }
    var searchTotalPages by remember { mutableStateOf(restoredContentCache?.searchTotalPages ?: 1) }
    var searchCanLoadMore by remember { mutableStateOf(restoredContentCache?.searchCanLoadMore ?: false) }
    var loadingMoreResults by remember { mutableStateOf(false) }
    var pagingRetryBlockedResultKey by remember { mutableStateOf<String?>(null) }
    var loadMoreRequestNonce by remember { mutableStateOf(0) }
    var handledLoadMoreRequestNonce by remember { mutableStateOf(0) }
    var loadMoreRequestPending by remember { mutableStateOf(false) }
    var resultFocusRequestNonce by remember { mutableStateOf(0) }
    var focusedResultKey by remember { mutableStateOf(restoredContentCache?.selectedMediaKey) }
    val inputFocusRequester = remember { FocusRequester() }
    val filterToggleRequester = remember { FocusRequester() }
    val advancedFiltersRequester = remember { FocusRequester() }
    val aiModeRequester = remember { FocusRequester() }
    val closeFiltersRequester = remember { FocusRequester() }
    val clearFiltersRequester = remember { FocusRequester() }
    val allTypeRequester = remember { FocusRequester() }
    val movieTypeRequester = remember { FocusRequester() }
    val tvTypeRequester = remember { FocusRequester() }
    val sortRequester = remember { FocusRequester() }
    val firstFilterRequester = remember { FocusRequester() }
    val firstResultRequester = remember { FocusRequester() }
    val firstExploreRequester = remember { FocusRequester() }
    val firstRecentRequester = remember { FocusRequester() }
    val resultRequesters = remember { mutableMapOf<String, FocusRequester>() }
    val resultsGridState = rememberLazyGridState()
    val lastVisibleResultIndex by remember {
        derivedStateOf {
            resultsGridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
        }
    }
    val activeDensityRequester = remember { FocusRequester() }
    var lastVisibleFilterRequester by remember { mutableStateOf<FocusRequester?>(null) }
    val showRecentSearchRow = query.isBlank() && recentSearches.isNotEmpty()

    TvSearchPosterRatingsEffect(visibleResults, resultsGridState, "$screenId:${settingsState.personalDataUserId}") { enriched ->
        val scores = enriched.associateBy { it.tvSearchStableKey() }
        fun MediaItem.withVisibleImdb(): MediaItem {
            val fresh = scores[tvSearchStableKey()] ?: return this
            return mergeTvSearchEnrichment(this, fresh)
        }
        baseResults = baseResults.map { it.withVisibleImdb() }
        results = results.map { it.withVisibleImdb() }
    }

    DisposableEffect(registerFocusHandle, focusRestoreController, screenId) {
        registerFocusHandle?.invoke(
            TvScreenFocusHandle(
                captureFocusedOrigin = {
                    focusRestoreController.captureFocusedOrigin(screenId = screenId)
                },
                requestRestore = { origin, reason ->
                    focusRestoreController.requestRestore(origin = origin, reason = reason)
                },
                isOriginFocused = focusRestoreController::isOriginFocused,
            ),
        )
        onDispose {
            registerFocusHandle?.invoke(null)
        }
    }

    // ScreenPart: see its comment. The contents are not indented, to keep the history readable.
    ScreenPart {
    fun requestSearchBodyFocus(): Boolean {
        if (!showFilters && visibleResults.isNotEmpty()) {
            if (!fireSearch) focusedResultKey = null
            resultFocusRequestNonce += 1
            return true
        }
        val candidates = buildList {
            if (showFilters) {
                add(closeFiltersRequester)
                add(firstFilterRequester)
            } else if (filtersVisible) {
                selectedResultKey?.let { key -> resultRequesters[key]?.let(::add) }
                if (results.isNotEmpty()) add(firstResultRequester) else add(firstExploreRequester)
                lastVisibleFilterRequester?.let(::add)
                add(advancedFiltersRequester)
                add(allTypeRequester)
                add(filterToggleRequester)
                add(activeDensityRequester)
            } else {
                selectedResultKey?.let { key -> resultRequesters[key]?.let(::add) }
                if (results.isNotEmpty()) add(firstResultRequester) else add(firstExploreRequester)
                add(filterToggleRequester)
                add(activeDensityRequester)
            }
        }.distinct()

        candidates.forEach { requester ->
            val focused = runCatching { requester.requestFocus() }.isSuccess
            if (focused) {
                onContentFocused(requester)
                return true
            }
        }
        return false
    }

    fun requestSearchHeaderDownFocus(): Boolean = requestSearchBodyFocus()

    // A result-focus request is a one-shot response to an explicit Down press.
    // Keying this effect to results.size caused every later filter refresh or
    // paging update to replay the old request and steal focus from the chips.
    LaunchedEffect(resultFocusRequestNonce) {
        if (resultFocusRequestNonce == 0 || results.isEmpty()) return@LaunchedEffect

        repeat(8) {
            val visibleResultKeys = resultsGridState.layoutInfo.visibleItemsInfo
                .mapNotNull { it.key as? String }
                .distinct()
                .ifEmpty { listOf(results.first().tvSearchStableKey()) }
            val preferred = selectedResultKey?.takeIf { fireSearch && it in visibleResultKeys }
            for (itemKey in (listOfNotNull(preferred) + visibleResultKeys).distinct()) {
                val requester = resultRequesters[itemKey]
                    ?: firstResultRequester.takeIf { itemKey == results.first().tvSearchStableKey() }
                    ?: continue
                val requested = runCatching { requester.requestFocus() }.isSuccess
                if (requested) {
                    delay(32)
                }
                if (focusedResultKey == itemKey) {
                    onContentFocused(requester)
                    return@LaunchedEffect
                }
            }
            delay(32)
        }
    }

    val hasAiKey = settingsState.activeAiApiKey.isNotBlank()
    val availableGenres = remember(filterType) {
        tvSearchDefaultGenres(filterType)
    }
    // Keep these choices fixed while results hydrate/page. Exact years made the
    // drawer both incomplete and unstable because they were derived from only
    // the currently loaded result page.
    val availableYears = remember { TV_SEARCH_YEAR_RANGE_STARTS }

    val popularQueries = remember {
        listOf("Action", "Comedy", "Sci-Fi", "Drama", "Thriller", "Animation")
    }

    LaunchedEffect(results) {
        val resultKeys = results.map { it.tvSearchStableKey() }.toSet()
        val focusedKeyWasRemoved = focusedResultKey?.let { it !in resultKeys } == true
        resultRequesters.keys.retainAll(resultKeys)
        previewArtworkLookupsCompleted.keys.retainAll(resultKeys)
        val preferredKey = selectedResultKey ?: selectedResult?.tvSearchStableKey()
        selectedResult = preferredKey?.let { key ->
            results.firstOrNull { it.tvSearchStableKey() == key }
        } ?: results.firstOrNull()
        selectedResultKey = selectedResult?.tvSearchStableKey()
        if (focusedKeyWasRemoved && results.isNotEmpty() && !(fireSearch && showFilters)) {
            // A filter/hydration race can legitimately remove a focused row.
            // Keep focus inside the visible grid instead of allowing the root
            // navigation rail's default requester to take ownership.
            focusedResultKey = null
            resultFocusRequestNonce += 1
        }
    }

    // A selected score order follows late enrichment. Request the new visible range before
    // recomposition can dispose the focused poster. Stable grid keys keep the same node focused.
    val sortingInputs = results.associate { it.tvSearchStableKey() to (it.ratings to it.rating) }
    LaunchedEffect(selectedSort, sortApplyNonce, sortingInputs) {
        val sorted = results.sortedForTvSearch(selectedSort)
        if (sorted != results) {
            val focused = focusedResultKey
            if (gridFocused && focused != null && !showFilters) {
                val visible = sorted.filter { item -> visibleResults.any { it.tvSearchStableKey() == item.tvSearchStableKey() } }
                val posters = if (groupMediaTypes) visible.sortedBy { it.type != MediaType.MOVIE } else visible
                val index = posters.indexOfFirst { it.tvSearchStableKey() == focused }
                if (index >= 0) {
                    val destination = gridPositions.getOrNull(index)?.lazyIndex ?: index
                    if (resultsGridState.layoutInfo.visibleItemsInfo.none { it.index == destination }) {
                        resultsGridState.requestScrollToItem(destination)
                    }
                }
            }
            results = sorted
        }
    }

    LaunchedEffect(focusRestoreController.pendingRestore?.restoreToken, results.size) {
        if (results.isEmpty()) return@LaunchedEffect
        focusRestoreController.restorePendingFocus(
            screenId = screenId,
            isScreenActive = { results.isNotEmpty() },
            maxAttempts = 12,
        )
    }

    val searchWindowInfo = androidx.compose.ui.platform.LocalWindowInfo.current
    LaunchedEffect(showFilters, focusResultsAfterClosingFilters, searchWindowInfo.isWindowFocused, loading) {
        if (showFilters || !focusResultsAfterClosingFilters || !searchWindowInfo.isWindowFocused) return@LaunchedEffect
        val origin = filterOrigin
        if (fireSearch && origin != null) {
            if (loading) return@LaunchedEffect
            filterOrigin = null
            focusResultsAfterClosingFilters = false
            if (gridPosters.isNotEmpty() && error == null) {
                val index = gridPosters.indexOfFirst { it.tvSearchStableKey() == origin }.coerceAtLeast(0)
                val target = gridPosters[index].tvSearchStableKey()
                selectedResultKey = target
                if (resultsGridState.layoutInfo.visibleItemsInfo.none { it.key == target }) {
                    resultsGridState.scrollToItem(gridPositions.getOrNull(index)?.lazyIndex ?: index)
                }
                // Dialog dismissal can leave the poster focused. Re-requesting it would not
                // fire another focus event, so never clear that state to hunt through the grid.
                if (gridFocused && focusedResultKey == target) return@LaunchedEffect
                repeat(6) {
                    androidx.compose.runtime.withFrameNanos { }
                    val requester = resultRequesters[target] ?: return@repeat
                    runCatching { requester.requestFocus() }
                    if (focusedResultKey == target && gridFocused) return@LaunchedEffect
                }
            }
        }
        repeat(8) {
            androidx.compose.runtime.withFrameNanos { }
            if (runCatching { filterToggleRequester.requestFocus() }.isSuccess) {
                onContentFocused(filterToggleRequester)
                focusResultsAfterClosingFilters = false
                return@LaunchedEffect
            }
        }
    }

    LaunchedEffect(filtersVisible, focusCompactFiltersAfterHide) {
        if (filtersVisible || !focusCompactFiltersAfterHide) return@LaunchedEffect
        kotlinx.coroutines.delay(80)
        runCatching { filterToggleRequester.requestFocus() }
        focusCompactFiltersAfterHide = false
    }

    LaunchedEffect(filtersVisible, focusFirstFilterAfterShow) {
        if (!filtersVisible || !focusFirstFilterAfterShow) return@LaunchedEffect
        kotlinx.coroutines.delay(80)
        runCatching { allTypeRequester.requestFocus() }
        focusFirstFilterAfterShow = false
    }

    LaunchedEffect(searchMode, restoreAiFocusAfterToggle) {
        if (!restoreAiFocusAfterToggle) return@LaunchedEffect
        kotlinx.coroutines.delay(80)
        runCatching { aiModeRequester.requestFocus() }
        onContentFocused(aiModeRequester)
        restoreAiFocusAfterToggle = false
    }

    LaunchedEffect(showFilters) {
        if (showFilters && !fireSearch) {
            kotlinx.coroutines.delay(90)
            runCatching { firstFilterRequester.requestFocus() }
        }
    }

    val requiresImdbFilterData =
        (selectedMinRating != null && selectedMinRating != TV_SEARCH_TOP_RATED_FILTER) ||
            selectedMinImdbVotes != null
    val resultHydrationKey = remember(baseResults, results, selectedMinRating, selectedMinImdbVotes) {
        val candidates = if (requiresImdbFilterData) baseResults else results
        buildString {
            append(candidates.size)
            append('|')
            append(candidates.lastOrNull()?.tvSearchStableKey().orEmpty())
            append('|')
            append(candidates.take(TV_SEARCH_PREFETCH_RESULT_COUNT).joinToString("|") { it.tvSearchStableKey() })
        }
    }

    LaunchedEffect(resultHydrationKey, selectedMinRating, selectedMinImdbVotes) {
        if (selectedMinRating == TV_SEARCH_TOP_RATED_FILTER) return@LaunchedEffect
        if (results.isEmpty() && (!requiresImdbFilterData || baseResults.isEmpty())) return@LaunchedEffect
        var workingResults = if (requiresImdbFilterData) baseResults else results
        val cachedRatings = withContext(Dispatchers.IO) {
            ratingsEnricher.hydrateListFromCache(workingResults.take(TV_SEARCH_RATING_CACHE_COUNT))
        }
        if (cachedRatings.zip(workingResults).any { (cached, current) -> cached.ratings != current.ratings }) {
            val cachedByKey = cachedRatings.associateBy { it.tvSearchStableKey() }
            baseResults = baseResults.map { current -> cachedByKey[current.tvSearchStableKey()]?.let { mergeTvSearchEnrichment(current, it) } ?: current }
            workingResults = workingResults.map { current -> cachedByKey[current.tvSearchStableKey()]?.let { mergeTvSearchEnrichment(current, it) } ?: current }
            val filtered = workingResults.filterTvSearchItems(
                genreIds = selectedGenreIds,
                studioIds = selectedStudioIds,
                year = selectedYear,
                minRating = selectedMinRating,
                minImdbVotes = selectedMinImdbVotes,
                runtimeFilter = selectedRuntimeFilter,
                availabilityFilter = selectedAvailabilityFilter,
                availabilityByTitle = availabilityByTitle,
            )
            results = stableTvSearchProjection(results, filtered, searchResultLimit)
        }
        val targets = workingResults
            .filter { it.tmdbId != null && (it.genres.isEmpty() || it.studios.isEmpty() || it.logoUrl.isNullOrBlank()) }
            .take(TV_SEARCH_DETAIL_HYDRATE_COUNT)
        if (targets.isEmpty()) return@LaunchedEffect
        launch(Dispatchers.IO) {
            val hydrated = targets.mapNotNull { item ->
                val tmdbId = item.tmdbId ?: return@mapNotNull null
                val type = if (item.type == MediaType.SERIES) "tv" else "movie"
                val detail = runCatching { metadataRepo.getDetail(type, tmdbId) }.getOrNull()
                    ?: return@mapNotNull null
                item.tvSearchStableKey() to item.copy(
                    imdbId = item.imdbId ?: detail.imdbId,
                    genres = item.genres.ifEmpty { detail.genres },
                    genreIds = item.genreIds.ifEmpty { detail.genreIds },
                    studios = item.studios.ifEmpty { detail.studios },
                    rating = item.rating ?: detail.rating,
                    ratings = item.ratings ?: detail.ratings,
                    year = item.year ?: detail.year,
                    releaseDate = item.releaseDate ?: detail.releaseDate,
                    posterUrl = item.posterUrl?.takeIf { it.isNotBlank() }
                        ?: detail.posterUrl?.takeIf { it.isNotBlank() },
                    backdropUrl = item.backdropUrl?.takeIf { it.isNotBlank() }
                        ?: detail.backdropUrl?.takeIf { it.isNotBlank() },
                    logoUrl = item.logoUrl?.takeIf { it.isNotBlank() }
                        ?: detail.logoUrl?.takeIf { it.isNotBlank() },
                )
            }.toMap()
            if (hydrated.isEmpty()) return@launch
            withContext(Dispatchers.Main) {
                baseResults = baseResults.map { current -> hydrated[current.tvSearchStableKey()]?.let { mergeTvSearchDuplicate(current, it) } ?: current }
                val filtered = baseResults.filterTvSearchItems(
                    genreIds = selectedGenreIds,
                    studioIds = selectedStudioIds,
                    year = selectedYear,
                    minRating = selectedMinRating,
                    minImdbVotes = selectedMinImdbVotes,
                    runtimeFilter = selectedRuntimeFilter,
                    availabilityFilter = selectedAvailabilityFilter,
                    availabilityByTitle = availabilityByTitle,
                )
                results = stableTvSearchProjection(results, filtered, searchResultLimit)
            }
        }
    }

    // Enrich only the newly focused card beyond the initial visible batch.
    // The debounce prevents fast D-pad navigation from producing requests,
    // and the result is merged in place so neither focus nor poster order moves.
    val focusedResultEnrichmentKey = remember(focusedResultKey, results) {
        focusedResultKey?.let { itemKey ->
            results.firstOrNull { it.tvSearchStableKey() == itemKey }?.let { item ->
                listOf(
                    itemKey,
                    item.tmdbId,
                    item.imdbId,
                    item.ratings?.imdbScore,
                    item.ratings?.rottenTomatoesScore,
                ).joinToString("|")
            }
        }
    }
    LaunchedEffect(focusedResultEnrichmentKey) {
        val itemKey = focusedResultKey ?: return@LaunchedEffect
        delay(if (fireSearch) 85L else 320L)
        val currentItem = results.firstOrNull { it.tvSearchStableKey() == itemKey }
            ?: return@LaunchedEffect
        if (!currentItem.needsTvSearchPrimaryRatingEnrichment()) return@LaunchedEffect
        val apiKey = withContext(Dispatchers.IO) {
            runCatching {
                secretStore.get(IntegrationSecretKey.MDBLIST_API_KEY)
                    ?: prefsRepo.getString(SettingsViewModel.KEY_MDBLIST_API_KEY)
                    ?: MdbListApi.DEFAULT_API_KEY
            }.getOrDefault(MdbListApi.DEFAULT_API_KEY)
        }
        if (fireSearch) {
            val cached = withContext(Dispatchers.IO) { ratingsEnricher.hydrateFromCache(currentItem) }
            if (cached.ratings != currentItem.ratings) {
                baseResults = baseResults.map { if (it.tvSearchStableKey() == itemKey) mergeTvSearchEnrichment(it, cached) else it }
                results = results.map { if (it.tvSearchStableKey() == itemKey) mergeTvSearchEnrichment(it, cached) else it }
                if (!cached.needsTvSearchPrimaryRatingEnrichment()) return@LaunchedEffect
            }
        }
        val enriched = withContext(Dispatchers.IO) {
            ratingsEnricher.enrichList(
                items = listOf(currentItem),
                apiKey = apiKey,
                requirePrimaryProviders = true,
            ).firstOrNull()
        } ?: return@LaunchedEffect
        if (enriched.ratings == currentItem.ratings) return@LaunchedEffect
        baseResults = baseResults.map { if (it.tvSearchStableKey() == itemKey) mergeTvSearchEnrichment(it, enriched) else it }
        results = results.map { if (it.tvSearchStableKey() == itemKey) mergeTvSearchEnrichment(it, enriched) else it }
    }

    LaunchedEffect(resultHydrationKey, selectedMinRating, selectedMinImdbVotes) {
        if (selectedMinRating == TV_SEARCH_TOP_RATED_FILTER) return@LaunchedEffect
        if (results.isEmpty() && (!requiresImdbFilterData || baseResults.isEmpty())) return@LaunchedEffect
        val snapshot = (if (requiresImdbFilterData) baseResults else results).take(TV_SEARCH_RATING_ENRICH_COUNT)
        val needsRatingEnrichment = if (
            selectedMinRating == TV_SEARCH_TOP_RATED_FILTER || selectedMinImdbVotes != null
        ) {
            snapshot.any { item ->
                item.ratings?.imdbVotes == null ||
                    (selectedMinRating == TV_SEARCH_TOP_RATED_FILTER && item.ratings?.imdbScore == null)
            }
        } else {
            snapshot.needsTvSearchRatingEnrichment()
        }
        if (!needsRatingEnrichment) return@LaunchedEffect

        val apiKey = withContext(Dispatchers.IO) {
            runCatching {
                secretStore.get(IntegrationSecretKey.MDBLIST_API_KEY)
                    ?: prefsRepo.getString(SettingsViewModel.KEY_MDBLIST_API_KEY)
                    ?: MdbListApi.DEFAULT_API_KEY
            }.getOrDefault(MdbListApi.DEFAULT_API_KEY)
        }

        var current = snapshot
        repeat(3) { attempt ->
            val enriched = withContext(Dispatchers.IO) {
                ratingsEnricher.enrichList(
                    items = current,
                    apiKey = apiKey,
                    requirePrimaryProviders = true,
                )
            }
            if (tvSearchRatingsChanged(current, enriched)) {
                val enrichedByKey = current.zip(enriched).associate { (before, after) ->
                    before.tvSearchStableKey() to after
                }
                current = current.map { item -> enrichedByKey[item.tvSearchStableKey()]?.let { mergeTvSearchEnrichment(item, it) } ?: item }
                baseResults = baseResults.map { item -> enrichedByKey[item.tvSearchStableKey()]?.let { mergeTvSearchEnrichment(item, it) } ?: item }
                val filtered = baseResults.filterTvSearchItems(
                        genreIds = selectedGenreIds,
                        studioIds = selectedStudioIds,
                        year = selectedYear,
                        minRating = selectedMinRating,
                        minImdbVotes = selectedMinImdbVotes,
                        runtimeFilter = selectedRuntimeFilter,
                        availabilityFilter = selectedAvailabilityFilter,
                        availabilityByTitle = availabilityByTitle,
                    )
                results = stableTvSearchProjection(results, filtered, searchResultLimit)
            }
            val remainingMs = ratingsEnricher.rateLimitRemainingMs()
            if (remainingMs <= 0L || attempt == 2) return@LaunchedEffect
            delay(remainingMs + 2_000L)
        }
    }

    BackHandler(enabled = showFilters && !fireSearch) {
        showFilters = false
        focusResultsAfterClosingFilters = true
    }
    BackHandler(enabled = fireSearch && isScreenActive && gridFocused && !showFilters &&
        !posterMenu.showing && !trailer.full && searchWindowInfo.isWindowFocused) {
        inputFocusRequester.requestFocus()
    }
    BackHandler(enabled = onClose != null && !showFilters && (!fireSearch || !gridFocused)) {
        if (focusedResultKey != null) {
            focusedResultKey = null
            runCatching { filterToggleRequester.requestFocus() }
            onContentFocused(filterToggleRequester)
        } else {
            onClose?.invoke()
        }
    }

    LaunchedEffect(Unit) {
        onFirstContentRequester(inputFocusRequester)
    }

    LaunchedEffect(shouldAutoFocus) {
        if (shouldAutoFocus) {
            inputFocusRequester.requestFocus()
        }
    }

    LaunchedEffect(initialQuery) {
        val normalized = initialQuery.trim()
        if (normalized.isNotBlank() && normalized != query) {
            query = normalized
        }
    }

    LaunchedEffect(
        baseResults,
        selectedGenreIds,
        selectedStudioIds,
        selectedYear,
        selectedMinRating,
        selectedMinImdbVotes,
        selectedRuntimeFilter,
        selectedAvailabilityFilter,
        availabilityByTitle,
    ) {
        val filtered = baseResults.filterTvSearchItems(
            genreIds = selectedGenreIds,
            studioIds = selectedStudioIds,
            year = selectedYear,
            minRating = selectedMinRating,
            minImdbVotes = selectedMinImdbVotes,
            runtimeFilter = selectedRuntimeFilter,
            availabilityFilter = selectedAvailabilityFilter,
            availabilityByTitle = availabilityByTitle,
        )
        results = if (selectedMinRating == TV_SEARCH_TOP_RATED_FILTER) {
            val visibleLimit = maxOf(
                TV_SEARCH_RESULT_PAGE_SIZE,
                ((results.size + TV_SEARCH_RESULT_PAGE_SIZE - 1) / TV_SEARCH_RESULT_PAGE_SIZE) *
                    TV_SEARCH_RESULT_PAGE_SIZE,
            ).coerceAtMost(searchResultLimit)
            stableTvSearchProjection(results, filtered, visibleLimit)
        } else {
            stableTvSearchProjection(results, filtered, searchResultLimit)
        }
    }

    LaunchedEffect(prefsRepo) {
        recentSearches = withContext(Dispatchers.IO) {
            decodeTvRecentSearches(
                runCatching { prefsRepo.getString(TV_SEARCH_RECENT_PREF_KEY) }.getOrNull(),
            )
        }
    }

    fun saveRecentSearch(value: String) {
        val updated = addTvRecentSearch(recentSearches, value)
        if (updated == recentSearches) return
        recentSearches = updated
        searchActionScope.launch(Dispatchers.IO) {
            runCatching { prefsRepo.setString(TV_SEARCH_RECENT_PREF_KEY, encodeTvRecentSearches(updated)) }
        }
    }
    fun commitSearch(value: String) {
        query = value.trim()
        if (query.isEmpty()) {
            baseResults = emptyList()
            results = emptyList()
            selectedResult = null
            selectedResultKey = null
            searchCanLoadMore = false
            lastLoadedSearchStateKey = null
            return
        }
        if (query.equals("top rated", ignoreCase = true)) selectedMinRating = TV_SEARCH_TOP_RATED_FILTER
        else if (selectedMinRating == TV_SEARCH_TOP_RATED_FILTER) selectedMinRating = null
        saveRecentSearch(query)
    }
    fun replaceRecentSearches(updated: List<String>) {
        recentSearches = updated
        searchActionScope.launch(Dispatchers.IO) {
            runCatching { prefsRepo.setString(TV_SEARCH_RECENT_PREF_KEY, encodeTvRecentSearches(updated)) }
        }
    }
    fun clearFilters() {
        selectedGenreIds = emptySet()
        selectedStudioIds = emptySet()
        selectedYear = null
        selectedMinRating = null
        selectedMinImdbVotes = null
        selectedRuntimeFilter = null
        selectedLanguageFilter = null
        selectedAvailabilityFilter = null
        selectedSort = TvSearchSort.RELEVANCE
        filterType = null
        lastLoadedSearchStateKey = null
        browseRefreshNonce += 1
    }

    LaunchedEffect(readyKeys, query, searchMode, selectedAvailabilityFilter, searchOwner, browseRefreshNonce) {
        // Publish bounded batches as they finish. Ratings updates do not restart an identical lookup.
        for (batch in readyKeys.filterNot { it in availabilityByTitle }.chunked(12)) {
            val records = try {
                withContext(Dispatchers.IO) { availabilityAggregator.lookupForSearch(batch) }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyMap()
            }
            if (!isActive || searchOwner != discoveryVisibility.profileOwnerKey()) return@LaunchedEffect
            availabilityByTitle = availabilityByTitle + batch.associateWith { key ->
                records[key] ?: SourceAvailabilityRecord(key.first, key.second, emptyList(), probeFailed = true)
            }
        }
    }

    // Standard search
    LaunchedEffect(
        query,
        searchMode,
        filterType,
        selectedGenreIds,
        selectedStudioIds,
        selectedYear,
        selectedMinRating,
        selectedMinImdbVotes,
        selectedRuntimeFilter,
        selectedLanguageFilter,
        selectedAvailabilityFilter,
        browseRefreshNonce,
    ) {
        if (searchMode != SearchMode.STANDARD) return@LaunchedEffect
        aiResultTitle = null
        aiFallback = false
        val trimmedQuery = query.trim()
        val loadStateKey = tvSearchLoadStateKey(
            query = trimmedQuery,
            searchMode = SearchMode.STANDARD,
            filterType = filterType,
            selectedGenreIds = selectedGenreIds,
            selectedStudioIds = selectedStudioIds,
            selectedYear = selectedYear,
            selectedMinRating = selectedMinRating,
            selectedMinImdbVotes = selectedMinImdbVotes,
            selectedRuntimeFilter = selectedRuntimeFilter,
            selectedLanguageFilter = selectedLanguageFilter,
            selectedAvailabilityFilter = selectedAvailabilityFilter,
        )
        if (lastLoadedSearchStateKey == loadStateKey && (baseResults.isNotEmpty() || results.isNotEmpty())) {
            Log.d("TvSearchCache", "search_cache_restore loadKey=$loadStateKey results=${results.size}")
            loading = false
            error = null
            return@LaunchedEffect
        }
        Log.d("TvSearchCache", "search_cache_miss loadKey=$loadStateKey")
        lastLoadedSearchStateKey = null
        pagingRetryBlockedResultKey = null
        loading = true
        error = null
        try {
            delay(if (trimmedQuery.length >= 2) 250 else 80)
            val isBrowseRequest = trimmedQuery.length < 2 || selectedMinRating == TV_SEARCH_TOP_RATED_FILTER
            if (isBrowseRequest && requiresImdbFilterData) {
                val apiKey = withContext(Dispatchers.IO) {
                    runCatching {
                        secretStore.get(IntegrationSecretKey.MDBLIST_API_KEY)
                            ?: prefsRepo.getString(SettingsViewModel.KEY_MDBLIST_API_KEY)
                            ?: MdbListApi.DEFAULT_API_KEY
                    }.getOrDefault(MdbListApi.DEFAULT_API_KEY)
                }
                val batch = metadataRepo.loadVerifiedBrowseBatch(
                    ratingsEnricher = ratingsEnricher,
                    apiKey = apiKey,
                    existingCandidates = emptyList(),
                    existingResults = emptyList(),
                    startPage = 1,
                    targetResultCount = TV_SEARCH_VERIFIED_INITIAL_RESULT_COUNT,
                    filterType = filterType,
                    genreIds = selectedGenreIds,
                    studioIds = selectedStudioIds,
                    year = selectedYear,
                    minRating = selectedMinRating,
                    minImdbVotes = selectedMinImdbVotes,
                    runtimeFilter = selectedRuntimeFilter,
                    languageFilter = selectedLanguageFilter,
                    availabilityFilter = selectedAvailabilityFilter,
                    regionCode = settingsState.regionCode,
                    availabilityByTitle = availabilityByTitle,
                )
                baseResults = batch.candidates
                results = batch.results
                nextSearchPage = batch.nextPage
                searchTotalPages = batch.totalPages
                searchCanLoadMore = batch.canLoadMore
            } else {
                fun publishResults(raw: List<MediaItem>) {
                    val typed = if (filterType != null) raw.filter {
                        when (filterType) {
                            "movie" -> it.type == MediaType.MOVIE
                            "tv" -> it.type == MediaType.SERIES
                            else -> true
                        }
                    } else raw
                    baseResults = typed
                    results = typed.filterTvSearchItems(
                        genreIds = selectedGenreIds, studioIds = selectedStudioIds,
                        year = selectedYear, minRating = selectedMinRating,
                        minImdbVotes = selectedMinImdbVotes, runtimeFilter = selectedRuntimeFilter,
                        availabilityFilter = selectedAvailabilityFilter,
                        availabilityByTitle = availabilityByTitle,
                    ).take(TV_SEARCH_MAX_RESULTS)
                    loading = false
                }
                if (trimmedQuery.length >= 2) {
                    var initialKeys: Set<String>? = null
                    var pagingInitialized = false
                    searchCanLoadMore = false
                    metadataRepo.searchTvTitles(tvSearchEffectiveQuery(trimmedQuery, selectedAvailabilityFilter), filterType,
                        known = if (fireSearch) visibleResults else null) { items, page ->
                        // Preserve pages the viewer reached while completions were resolving.
                        val appended = initialKeys?.let { keys -> baseResults.filter { it.tvSearchStableKey() !in keys } }.orEmpty()
                        initialKeys = items.map { it.tvSearchStableKey() }.toSet()
                        publishResults((items + appended).distinctBy { it.tvSearchStableKey() })
                        if (page != null && !pagingInitialized) {
                            nextSearchPage = page.page + 1
                            searchTotalPages = page.totalPages
                            searchCanLoadMore = page.page < page.totalPages && page.items.isNotEmpty() && items.size < TV_SEARCH_MAX_RESULTS
                            pagingInitialized = true
                        }
                    }
                } else {
                    val page = metadataRepo.loadTvSearchBrowsePage(
                        filterType = filterType,
                        genreIds = selectedGenreIds,
                        year = selectedYear,
                        minRating = selectedMinRating,
                        minImdbVotes = selectedMinImdbVotes,
                        runtimeFilter = selectedRuntimeFilter,
                        languageFilter = selectedLanguageFilter,
                        availabilityFilter = selectedAvailabilityFilter,
                        regionCode = settingsState.regionCode,
                        page = 1,
                    )
                    nextSearchPage = page.page + 1
                    searchTotalPages = page.totalPages
                    searchCanLoadMore = page.page < page.totalPages && page.items.isNotEmpty()
                    publishResults(page.items)
                }
            }
            lastLoadedSearchStateKey = loadStateKey
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            baseResults = emptyList()
            results = emptyList()
            error = tvSearchSafeError(t)
        } finally {
            if (isActive) loading = false
        }
    }

    // AI search. Discovery results retain their TMDB query plan so changing a
    // filter restarts the remote query and focus-driven paging can continue past
    // TMDB's 20-item first page without asking the AI to interpret the text again.
    LaunchedEffect(
        query,
        searchMode,
        filterType,
        selectedGenreIds,
        selectedStudioIds,
        selectedYear,
        selectedMinRating,
        selectedMinImdbVotes,
        selectedRuntimeFilter,
        selectedLanguageFilter,
        selectedAvailabilityFilter,
        browseRefreshNonce,
    ) {
        if (searchMode != SearchMode.AI) return@LaunchedEffect
        val trimmedQuery = query.trim()
        val loadStateKey = tvSearchLoadStateKey(
            query = trimmedQuery,
            searchMode = SearchMode.AI,
            filterType = filterType,
            selectedGenreIds = selectedGenreIds,
            selectedStudioIds = selectedStudioIds,
            selectedYear = selectedYear,
            selectedMinRating = selectedMinRating,
            selectedMinImdbVotes = selectedMinImdbVotes,
            selectedRuntimeFilter = selectedRuntimeFilter,
            selectedLanguageFilter = selectedLanguageFilter,
            selectedAvailabilityFilter = selectedAvailabilityFilter,
        )
        if (lastLoadedSearchStateKey == loadStateKey && (baseResults.isNotEmpty() || results.isNotEmpty())) {
            Log.d("TvSearchCache", "search_cache_restore loadKey=$loadStateKey results=${results.size}")
            loading = false
            error = null
            return@LaunchedEffect
        }
        if (trimmedQuery.length < 2 || !hasAiKey) {
            // AI mode is only a search interpretation mode. Toggling it on
            // without a real query must not remove the browse/results surface,
            // because that detaches poster focus targets from the TV focus graph.
            loading = false
            error = null
            aiResultTitle = null
            return@LaunchedEffect
        }

        fun filteredAiItems(items: List<MediaItem>): List<MediaItem> = items
            .filter { item ->
                when (filterType) {
                    "movie" -> item.type == MediaType.MOVIE
                    "tv" -> item.type == MediaType.SERIES
                    else -> true
                }
            }
            .filterTvSearchItems(
                genreIds = selectedGenreIds,
                studioIds = selectedStudioIds,
                year = selectedYear,
                minRating = selectedMinRating,
                minImdbVotes = selectedMinImdbVotes,
                runtimeFilter = selectedRuntimeFilter,
                availabilityFilter = selectedAvailabilityFilter,
                availabilityByTitle = availabilityByTitle,
            )

        suspend fun loadFallbackFirstPage() {
            aiFallback = true
            aiPagingPlan = null
            aiResultTitle = null
            val fallbackPage = metadataRepo.searchMultiPaged(
                tvSearchEffectiveQuery(trimmedQuery, selectedAvailabilityFilter),
                1,
                filterType,
            )
            nextSearchPage = fallbackPage.page + 1
            searchTotalPages = fallbackPage.totalPages
            searchCanLoadMore = fallbackPage.page < fallbackPage.totalPages &&
                fallbackPage.items.isNotEmpty() &&
                fallbackPage.items.size < TV_SEARCH_MAX_RESULTS
            baseResults = fallbackPage.items
            results = filteredAiItems(baseResults)
        }

        suspend fun loadPlanFirstPage(plan: TvAiSearchPagingPlan) {
            aiFallback = false
            aiResultTitle = plan.title
            if (requiresImdbFilterData) {
                val apiKey = withContext(Dispatchers.IO) {
                    runCatching {
                        secretStore.get(IntegrationSecretKey.MDBLIST_API_KEY)
                            ?: prefsRepo.getString(SettingsViewModel.KEY_MDBLIST_API_KEY)
                            ?: MdbListApi.DEFAULT_API_KEY
                    }.getOrDefault(MdbListApi.DEFAULT_API_KEY)
                }
                val batch = metadataRepo.loadVerifiedBrowseBatch(
                    ratingsEnricher = ratingsEnricher,
                    apiKey = apiKey,
                    existingCandidates = emptyList(),
                    existingResults = emptyList(),
                    startPage = 1,
                    targetResultCount = minOf(TV_SEARCH_VERIFIED_INITIAL_RESULT_COUNT, plan.resultLimit),
                    resultLimit = plan.resultLimit,
                    filterType = filterType,
                    genreIds = selectedGenreIds,
                    studioIds = selectedStudioIds,
                    year = selectedYear,
                    minRating = selectedMinRating,
                    minImdbVotes = selectedMinImdbVotes,
                    runtimeFilter = selectedRuntimeFilter,
                    languageFilter = selectedLanguageFilter,
                    availabilityFilter = selectedAvailabilityFilter,
                    regionCode = settingsState.regionCode,
                    availabilityByTitle = availabilityByTitle,
                    candidatePageLoader = { requestedPage ->
                        metadataRepo.loadTvAiSearchPage(
                            plan = plan,
                            filterType = filterType,
                            selectedGenreIds = selectedGenreIds,
                            selectedStudioIds = selectedStudioIds,
                            selectedYear = selectedYear,
                            runtimeFilter = selectedRuntimeFilter,
                            languageFilter = selectedLanguageFilter,
                            availabilityFilter = selectedAvailabilityFilter,
                            regionCode = settingsState.regionCode,
                            page = requestedPage,
                        )
                    },
                )
                baseResults = batch.candidates
                results = batch.results
                nextSearchPage = batch.nextPage
                searchTotalPages = batch.totalPages
                searchCanLoadMore = batch.canLoadMore && results.size < plan.resultLimit
            } else {
                val page = metadataRepo.loadTvAiSearchPage(
                    plan = plan,
                    filterType = filterType,
                    selectedGenreIds = selectedGenreIds,
                    selectedStudioIds = selectedStudioIds,
                    selectedYear = selectedYear,
                    runtimeFilter = selectedRuntimeFilter,
                    languageFilter = selectedLanguageFilter,
                    availabilityFilter = selectedAvailabilityFilter,
                    regionCode = settingsState.regionCode,
                    page = 1,
                )
                baseResults = page.items
                results = filteredAiItems(page.items).take(plan.resultLimit)
                nextSearchPage = page.page + 1
                searchTotalPages = page.totalPages
                searchCanLoadMore = page.page < page.totalPages && page.items.isNotEmpty() && results.size < plan.resultLimit
            }
        }

        Log.d("TvSearchCache", "search_cache_miss loadKey=$loadStateKey")
        pagingRetryBlockedResultKey = null
        loading = true
        error = null
        try {
            val canReuseResolution = aiResolvedQuery == trimmedQuery
            val reusablePlan = aiPagingPlan?.takeIf { it.query == trimmedQuery }
            when {
                canReuseResolution && reusablePlan != null -> {
                    loadPlanFirstPage(reusablePlan)
                }
                canReuseResolution && aiFallback -> {
                    loadFallbackFirstPage()
                }
                canReuseResolution -> {
                    // Specific-title and full person-credit modes are finite;
                    // all their items are already in memory, so only re-filter.
                    results = filteredAiItems(baseResults).take(TV_SEARCH_MAX_RESULTS)
                    nextSearchPage = 2
                    searchTotalPages = 1
                    searchCanLoadMore = false
                }
                else -> {
                    aiFallback = false
                    aiPagingPlan = null
                    aiResultTitle = null
                    delay(300)
                    val aiResult = keywordSearchService.searchWithAi(
                        settingsState.aiProvider,
                        settingsState.activeAiApiKey,
                        trimmedQuery,
                    )
                    aiResolvedQuery = trimmedQuery
                    aiResultTitle = aiResult.title

                    val resolvedItems: List<MediaItem>? = when {
                        aiResult.mode == "specific" && aiResult.specificItems.isNotEmpty() -> {
                            aiResult.specificItems.mapNotNull { item ->
                                runCatching { metadataRepo.getDetail(item.mediaType, item.tmdbId) }.getOrNull()
                            }
                        }
                        aiResult.mode == "person_credits" && aiResult.personId != null -> {
                            metadataRepo.getPersonCredits(aiResult.personId!!)
                        }
                        aiResult.mode == "person_filtered" && aiResult.specificItems.isNotEmpty() -> {
                            aiResult.specificItems.mapNotNull { item ->
                                runCatching { metadataRepo.getDetail(item.mediaType, item.tmdbId) }.getOrNull()
                            }
                        }
                        else -> null
                    }

                    if (resolvedItems != null) {
                        if (resolvedItems.isEmpty()) {
                            loadFallbackFirstPage()
                        } else {
                            aiPagingPlan = null
                            baseResults = resolvedItems.take(TV_SEARCH_MAX_RESULTS)
                            results = filteredAiItems(baseResults).take(TV_SEARCH_MAX_RESULTS)
                            nextSearchPage = 2
                            searchTotalPages = 1
                            searchCanLoadMore = false
                        }
                    } else {
                        val plan = aiResult.toTvAiSearchPagingPlan(trimmedQuery)
                        aiPagingPlan = plan
                        loadPlanFirstPage(plan)
                        val hasUiFilters = filterType != null ||
                            selectedGenreIds.isNotEmpty() ||
                            selectedStudioIds.isNotEmpty() ||
                            selectedYear != null ||
                            selectedMinRating != null ||
                            selectedMinImdbVotes != null ||
                            selectedRuntimeFilter != null ||
                            selectedLanguageFilter != null ||
                            selectedAvailabilityFilter != null
                        if (baseResults.isEmpty() && !hasUiFilters && plan.keywordIds.isEmpty()) {
                            loadFallbackFirstPage()
                        }
                    }
                }
            }
            lastLoadedSearchStateKey = loadStateKey
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (aiPagingPlan?.takeIf { it.query == trimmedQuery }?.keywordIds?.isNotEmpty() == true) {
                nextSearchPage = 2
                searchTotalPages = 1
                searchCanLoadMore = false
                baseResults = emptyList()
                results = emptyList()
                error = tvSearchSafeError(failure)
                return@LaunchedEffect
            }
            // Keep the existing resilient behavior if either AI interpretation
            // or its first TMDB page is temporarily unavailable.
            aiResolvedQuery = trimmedQuery
            try {
                loadFallbackFirstPage()
                lastLoadedSearchStateKey = loadStateKey
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                Log.w("TvSearchInitial", "search_initial_failed loadKey=$loadStateKey", t)
                nextSearchPage = 2
                searchTotalPages = 1
                searchCanLoadMore = false
                baseResults = emptyList()
                results = emptyList()
                error = tvSearchSafeError(t)
            }
        } finally {
            if (isActive) loading = false
        }
    }

    val activeFilterCount = selectedGenreIds.size +
        selectedStudioIds.size +
        (if (selectedYear != null) 1 else 0) +
        (if (selectedMinRating != null) 1 else 0) +
        (if (selectedMinImdbVotes != null) 1 else 0) +
        (if (selectedRuntimeFilter != null) 1 else 0) +
        (if (selectedLanguageFilter != null) 1 else 0) +
        (if (selectedAvailabilityFilter != null) 1 else 0) +
        (if (fireSearch) { if (selectedSort != TvSearchSort.RELEVANCE) 1 else 0 } else if (filterType != null) 1 else 0)

    LaunchedEffect(
        selectedResultKey,
        lastVisibleResultIndex,
        checkingAvailability,
        results.size,
        baseResults.size,
        searchCanLoadMore,
        loading,
        loadingMoreResults,
        loadMoreRequestPending,
        searchMode,
        aiFallback,
        aiPagingPlan,
        query,
        filterType,
        selectedGenreIds,
        selectedStudioIds,
        selectedYear,
        selectedMinRating,
        selectedMinImdbVotes,
        selectedRuntimeFilter,
        selectedLanguageFilter,
        selectedAvailabilityFilter,
        density,
    ) {
        val activeAiPlan = aiPagingPlan?.takeIf {
            searchMode == SearchMode.AI && !aiFallback && it.query == query.trim()
        }
        val supportsPaging = searchMode == SearchMode.STANDARD ||
            (searchMode == SearchMode.AI && (activeAiPlan != null || aiFallback))
        if (!supportsPaging) return@LaunchedEffect
        if (checkingAvailability || loading || loadingMoreResults || loadMoreRequestPending || !searchCanLoadMore) return@LaunchedEffect
        if (results.size >= searchResultLimit || baseResults.size >= TV_SEARCH_MAX_CANDIDATES) return@LaunchedEffect
        val trimmedQuery = query.trim()
        val isTopRated = selectedMinRating == TV_SEARCH_TOP_RATED_FILTER
        val isBrowseRequest = activeAiPlan != null || trimmedQuery.length < 2 || isTopRated
        val focusedIndex = selectedResultKey?.let { key ->
            results.indexOfFirst { it.tvSearchStableKey() == key }
        } ?: -1
        val loadAheadRows = if (isBrowseRequest) TV_SEARCH_TOP_RATED_LOAD_AHEAD_ROWS else TV_SEARCH_LOAD_AHEAD_ROWS
        val furthestVisibleIndex = maxOf(focusedIndex, lastVisibleResultIndex)
        val nearLoadedEnd = furthestVisibleIndex >= 0 &&
            furthestVisibleIndex >= results.size - (density.columns * loadAheadRows)
        val needsFirstBrowsePage = isBrowseRequest && results.size < TV_SEARCH_RESULT_PAGE_SIZE
        val filteredToEmpty = results.isEmpty() && activeFilterCount > 0 && baseResults.isNotEmpty()
        if (!nearLoadedEnd && !needsFirstBrowsePage && !filteredToEmpty) return@LaunchedEffect
        if (pagingRetryBlockedResultKey != null && pagingRetryBlockedResultKey == selectedResultKey) {
            return@LaunchedEffect
        }

        loadMoreRequestPending = true
        loadMoreRequestNonce += 1
    }

    LaunchedEffect(
        loadMoreRequestNonce,
        searchMode,
        aiFallback,
        aiPagingPlan,
        query,
        filterType,
        selectedGenreIds,
        selectedStudioIds,
        selectedYear,
        selectedMinRating,
        selectedMinImdbVotes,
        selectedRuntimeFilter,
        selectedLanguageFilter,
        selectedAvailabilityFilter,
    ) {
        if (loadMoreRequestNonce <= handledLoadMoreRequestNonce) return@LaunchedEffect
        handledLoadMoreRequestNonce = loadMoreRequestNonce
        val trimmedQuery = query.trim()
        val activeAiPlan = aiPagingPlan?.takeIf {
            searchMode == SearchMode.AI && !aiFallback && it.query == trimmedQuery
        }
        val supportsPaging = searchMode == SearchMode.STANDARD ||
            (searchMode == SearchMode.AI && (activeAiPlan != null || aiFallback))
        if (!supportsPaging || loading) {
            loadMoreRequestPending = false
            return@LaunchedEffect
        }
        if (results.size >= searchResultLimit || baseResults.size >= TV_SEARCH_MAX_CANDIDATES) {
            loadMoreRequestPending = false
            return@LaunchedEffect
        }
        val isTopRated = selectedMinRating == TV_SEARCH_TOP_RATED_FILTER
        val isStandardBrowseRequest = searchMode == SearchMode.STANDARD &&
            (trimmedQuery.length < 2 || isTopRated)
        val usesVerifiedBrowse = requiresImdbFilterData &&
            (isStandardBrowseRequest || activeAiPlan != null)
        loadingMoreResults = true
        try {
            if (usesVerifiedBrowse) {
                val apiKey = withContext(Dispatchers.IO) {
                    runCatching {
                        secretStore.get(IntegrationSecretKey.MDBLIST_API_KEY)
                            ?: prefsRepo.getString(SettingsViewModel.KEY_MDBLIST_API_KEY)
                            ?: MdbListApi.DEFAULT_API_KEY
                    }.getOrDefault(MdbListApi.DEFAULT_API_KEY)
                }
                val targetSize = (results.size + TV_SEARCH_VERIFIED_RESULT_INCREMENT)
                    .coerceAtMost(searchResultLimit)
                val aiCandidatePageLoader: (suspend (Int) -> TvSearchCandidatePage)? =
                    activeAiPlan?.let { plan ->
                        { requestedPage ->
                            metadataRepo.loadTvAiSearchPage(
                                plan = plan,
                                filterType = filterType,
                                selectedGenreIds = selectedGenreIds,
                                selectedStudioIds = selectedStudioIds,
                                selectedYear = selectedYear,
                                runtimeFilter = selectedRuntimeFilter,
                                languageFilter = selectedLanguageFilter,
                                availabilityFilter = selectedAvailabilityFilter,
                                regionCode = settingsState.regionCode,
                                page = requestedPage,
                            )
                        }
                    }
                val batch = metadataRepo.loadVerifiedBrowseBatch(
                    ratingsEnricher = ratingsEnricher,
                    apiKey = apiKey,
                    existingCandidates = baseResults,
                    existingResults = results,
                    startPage = nextSearchPage,
                    targetResultCount = targetSize,
                    resultLimit = searchResultLimit,
                    filterType = filterType,
                    genreIds = selectedGenreIds,
                    studioIds = selectedStudioIds,
                    year = selectedYear,
                    minRating = selectedMinRating,
                    minImdbVotes = selectedMinImdbVotes,
                    runtimeFilter = selectedRuntimeFilter,
                    languageFilter = selectedLanguageFilter,
                    availabilityFilter = selectedAvailabilityFilter,
                    regionCode = settingsState.regionCode,
                    availabilityByTitle = availabilityByTitle,
                    candidatePageLoader = aiCandidatePageLoader,
                )
                baseResults = batch.candidates
                results = batch.results
                nextSearchPage = batch.nextPage
                searchTotalPages = batch.totalPages
                searchCanLoadMore = batch.canLoadMore && results.size < searchResultLimit
            } else if (activeAiPlan != null) {
                val page = withContext(Dispatchers.IO) {
                    runCatching {
                        metadataRepo.loadTvAiSearchPage(
                            plan = activeAiPlan,
                            filterType = filterType,
                            selectedGenreIds = selectedGenreIds,
                            selectedStudioIds = selectedStudioIds,
                            selectedYear = selectedYear,
                            runtimeFilter = selectedRuntimeFilter,
                            languageFilter = selectedLanguageFilter,
                            availabilityFilter = selectedAvailabilityFilter,
                            regionCode = settingsState.regionCode,
                            page = nextSearchPage,
                        )
                    }.getOrElse {
                        delay(350)
                        runCatching {
                            metadataRepo.loadTvAiSearchPage(
                                plan = activeAiPlan,
                                filterType = filterType,
                                selectedGenreIds = selectedGenreIds,
                                selectedStudioIds = selectedStudioIds,
                                selectedYear = selectedYear,
                                runtimeFilter = selectedRuntimeFilter,
                                languageFilter = selectedLanguageFilter,
                                availabilityFilter = selectedAvailabilityFilter,
                                regionCode = settingsState.regionCode,
                                page = nextSearchPage,
                            )
                        }.getOrElse {
                            delay(700)
                            metadataRepo.loadTvAiSearchPage(
                                plan = activeAiPlan,
                                filterType = filterType,
                                selectedGenreIds = selectedGenreIds,
                                selectedStudioIds = selectedStudioIds,
                                selectedYear = selectedYear,
                                runtimeFilter = selectedRuntimeFilter,
                                languageFilter = selectedLanguageFilter,
                                availabilityFilter = selectedAvailabilityFilter,
                                regionCode = settingsState.regionCode,
                                page = nextSearchPage,
                            )
                        }
                    }
                }
                val merged = (baseResults + page.items)
                    .dedupeTvSearchResults()
                    .take(TV_SEARCH_MAX_CANDIDATES)
                val filtered = merged.filterTvSearchItems(
                    genreIds = selectedGenreIds,
                    studioIds = selectedStudioIds,
                    year = selectedYear,
                    minRating = selectedMinRating,
                    minImdbVotes = selectedMinImdbVotes,
                    runtimeFilter = selectedRuntimeFilter,
                    availabilityFilter = selectedAvailabilityFilter,
                    availabilityByTitle = availabilityByTitle,
                )
                baseResults = merged
                results = stableTvSearchProjection(results, filtered, searchResultLimit)
                nextSearchPage = page.page + 1
                searchTotalPages = page.totalPages
                searchCanLoadMore = page.page < page.totalPages &&
                    page.items.isNotEmpty() &&
                    merged.size < TV_SEARCH_MAX_CANDIDATES &&
                    results.size < searchResultLimit
            } else if (isStandardBrowseRequest) {
                val page = withContext(Dispatchers.IO) {
                    runCatching {
                        metadataRepo.loadTvSearchBrowsePage(
                            filterType = filterType,
                            genreIds = selectedGenreIds,
                            year = selectedYear,
                            minRating = selectedMinRating,
                            minImdbVotes = selectedMinImdbVotes,
                            runtimeFilter = selectedRuntimeFilter,
                            languageFilter = selectedLanguageFilter,
                            availabilityFilter = selectedAvailabilityFilter,
                            regionCode = settingsState.regionCode,
                            page = nextSearchPage,
                        )
                    }.getOrElse {
                        delay(350)
                        runCatching {
                            metadataRepo.loadTvSearchBrowsePage(
                                filterType = filterType,
                                genreIds = selectedGenreIds,
                                year = selectedYear,
                                minRating = selectedMinRating,
                                minImdbVotes = selectedMinImdbVotes,
                                runtimeFilter = selectedRuntimeFilter,
                                languageFilter = selectedLanguageFilter,
                                availabilityFilter = selectedAvailabilityFilter,
                                regionCode = settingsState.regionCode,
                                page = nextSearchPage,
                            )
                        }.getOrElse {
                            delay(700)
                            metadataRepo.loadTvSearchBrowsePage(
                                filterType = filterType,
                                genreIds = selectedGenreIds,
                                year = selectedYear,
                                minRating = selectedMinRating,
                                minImdbVotes = selectedMinImdbVotes,
                                runtimeFilter = selectedRuntimeFilter,
                                languageFilter = selectedLanguageFilter,
                                availabilityFilter = selectedAvailabilityFilter,
                                regionCode = settingsState.regionCode,
                                page = nextSearchPage,
                            )
                        }
                    }
                }
                val merged = (baseResults + page.items)
                    .dedupeTvSearchResults()
                    .take(TV_SEARCH_MAX_CANDIDATES)
                val filtered = merged.filterTvSearchItems(
                    genreIds = selectedGenreIds,
                    studioIds = selectedStudioIds,
                    year = selectedYear,
                    minRating = selectedMinRating,
                    minImdbVotes = selectedMinImdbVotes,
                    runtimeFilter = selectedRuntimeFilter,
                    availabilityFilter = selectedAvailabilityFilter,
                    availabilityByTitle = availabilityByTitle,
                )
                baseResults = merged
                results = stableTvSearchProjection(results, filtered, TV_SEARCH_MAX_RESULTS)
                nextSearchPage = page.page + 1
                searchTotalPages = page.totalPages
                searchCanLoadMore = page.page < page.totalPages &&
                    page.items.isNotEmpty() &&
                    merged.size < TV_SEARCH_MAX_CANDIDATES &&
                    results.size < TV_SEARCH_MAX_RESULTS
            } else {
                val page = withContext(Dispatchers.IO) {
                    runCatching {
                        metadataRepo.searchMultiPaged(
                            tvSearchEffectiveQuery(trimmedQuery, selectedAvailabilityFilter),
                            nextSearchPage,
                            filterType,
                        )
                    }.getOrElse {
                        delay(350)
                        runCatching {
                            metadataRepo.searchMultiPaged(
                                tvSearchEffectiveQuery(trimmedQuery, selectedAvailabilityFilter),
                                nextSearchPage,
                                filterType,
                            )
                        }.getOrElse {
                            delay(700)
                            metadataRepo.searchMultiPaged(
                                tvSearchEffectiveQuery(trimmedQuery, selectedAvailabilityFilter),
                                nextSearchPage,
                                filterType,
                            )
                        }
                    }
                }
                val merged = (baseResults + page.items)
                    .dedupeTvSearchResults()
                    .take(TV_SEARCH_MAX_CANDIDATES)
                baseResults = merged
                val filtered = merged.filterTvSearchItems(
                    genreIds = selectedGenreIds,
                    studioIds = selectedStudioIds,
                    year = selectedYear,
                    minRating = selectedMinRating,
                    minImdbVotes = selectedMinImdbVotes,
                    runtimeFilter = selectedRuntimeFilter,
                    availabilityFilter = selectedAvailabilityFilter,
                    availabilityByTitle = availabilityByTitle,
                )
                results = stableTvSearchProjection(results, filtered, TV_SEARCH_MAX_RESULTS)
                nextSearchPage = page.page + 1
                searchTotalPages = page.totalPages
                searchCanLoadMore = page.page < page.totalPages &&
                    page.items.isNotEmpty() &&
                    merged.size < TV_SEARCH_MAX_CANDIDATES &&
                    results.size < TV_SEARCH_MAX_RESULTS
            }
            pagingRetryBlockedResultKey = null
        } catch (t: Throwable) {
            Log.w("TvSearchPaging", "search_next_page_failed page=$nextSearchPage", t)
            // Keep the server's has-more state. Moving focus to another item
            // retries this page instead of turning one transient failure into
            // a permanent 40-result ceiling.
            pagingRetryBlockedResultKey = selectedResultKey
        } finally {
            loadingMoreResults = false
            loadMoreRequestPending = false
        }
    }

    fun acceptLogo(key: String, url: String) {
        fun MediaItem.fillLogo() =
            if (logoUrl.isNullOrBlank() && tvSearchStableKey() == key) copy(logoUrl = url) else this
        results = results.map { it.fillLogo() }
        baseResults = baseResults.map { it.fillLogo() }
    }

    // Only the two neighbours of a settled focus get speculative work. Moving
    // cancels it, and we never replace newer data or change the grid keys.
    LaunchedEffect(isScreenActive, gridFocused, focusedResultKey, resultHydrationKey, settingsState.personalDataUserId) {
        val key = focusedResultKey ?: return@LaunchedEffect
        if (!fireSearch || !isScreenActive || !gridFocused) return@LaunchedEffect
        delay(210)
        val nearby = tvSearchNeighbours(visibleResults, key)
        if (nearby.isEmpty()) return@LaunchedEffect
        for (next in nearby) launch {
            val id = next.tmdbId ?: next.id.extractTmdbIdOrNull() ?: return@launch
            val url = next.logoUrl?.takeIf { it.isNotBlank() } ?: try {
                withContext(Dispatchers.IO) {
                    metadataRepo.getLogoUrl(if (next.type == MediaType.SERIES) "tv" else "movie", id)
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
            if (url.isNullOrBlank()) return@launch
            if (next.logoUrl.isNullOrBlank()) acceptLogo(next.tvSearchStableKey(), url)
            TvImagePrefetcher.prefetchMediaItems(context, "search_neighbour",
                listOf(next.copy(logoUrl = url, backdropUrl = null, titlelessBackdropUrl = null)), maxImages = 1)
        }
        // The initial results page is already enriched together above.
        val outside = nearby.filter { it.needsTvSearchPrimaryRatingEnrichment() && it !in results.take(TV_SEARCH_RATING_ENRICH_COUNT) }
        if (outside.isNotEmpty()) {
            try {
                val extras = ratingsEnricher.enrichList(outside, "").associateBy { it.tvSearchStableKey() }
                fun MediaItem.plusScores() = extras[tvSearchStableKey()]?.let { mergeTvSearchEnrichment(this, it) } ?: this
                results = results.map { it.plusScores() }
                baseResults = baseResults.map { it.plusScores() }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Optional, the normal focused lookup can retry. */ }
        }
    }

    LaunchedEffect(selectedResultKey, selectedResult?.tmdbId, settingsState.personalDataUserId) {
        val key = selectedResultKey ?: return@LaunchedEffect
        val item = results.firstOrNull { it.tvSearchStableKey() == key } ?: return@LaunchedEffect
        if (item.tmdbId == null && item.id.extractTmdbIdOrNull() == null &&
            item.imdbId == null && item.id.extractImdbIdOrNull() == null) return@LaunchedEffect
        if (!item.logoUrl.isNullOrBlank() && !item.overview.isNullOrBlank()) return@LaunchedEffect
        var lookupFinished = false
        try {
            delay(if (fireSearch) 65L else 250L)
            val detail = kotlinx.coroutines.withTimeoutOrNull(7_000L) {
                withContext(Dispatchers.IO) {
                    loadTvSearchPreviewArtwork(item,
                        presentation = { type, id -> metadataRepo.getPresentation(type, id) },
                        logo = metadataRepo::getLogoUrl,
                        onLogoReady = { url ->
                            if (fireSearch) withContext(Dispatchers.Main.immediate) { acceptLogo(key, url) }
                        },
                        findByImdb = { imdb, type -> metadataRepo.findByImdbId(imdb, type) })
                }
            }
            lookupFinished = true
            if (detail != null) {
                fun MediaItem.withPreviewArtwork() = copy(
                    tmdbId = tmdbId ?: detail.tmdbId,
                    logoUrl = logoUrl?.takeIf { it.isNotBlank() } ?: detail.logoUrl,
                    backdropUrl = backdropUrl?.takeIf { it.isNotBlank() } ?: detail.backdropUrl,
                    overview = overview?.takeIf { it.isNotBlank() } ?: detail.overview,
                    runtime = runtime ?: detail.runtime,
                )
                baseResults = baseResults.map { if (it.tvSearchStableKey() == key) it.withPreviewArtwork() else it }
                results = results.map { if (it.tvSearchStableKey() == key) it.withPreviewArtwork() else it }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            lookupFinished = true
        } finally {
            if (lookupFinished) previewArtworkLookupsCompleted[key] = true
        }
    }

    val selectedBackdrop = selectedResult?.backdropUrl?.takeIf { it.isNotBlank() }
        ?: selectedResult?.posterUrl?.takeIf { it.isNotBlank() }

    LaunchedEffect(resultHydrationKey, selectedBackdrop) {
        if (results.isNotEmpty()) {
            TvImagePrefetcher.prefetchMediaItems(
                context = context,
                screenName = "tv_search",
                items = results.take(TV_SEARCH_PREFETCH_RESULT_COUNT),
                maxImages = TV_SEARCH_PREFETCH_RESULT_COUNT,
                includeHeroCandidates = false,
            )
        }
    }

    LaunchedEffect(
        query,
        searchMode,
        filterType,
        selectedGenreIds,
        selectedStudioIds,
        selectedYear,
        selectedMinRating,
        selectedMinImdbVotes,
        selectedRuntimeFilter,
        selectedLanguageFilter,
        selectedAvailabilityFilter,
        selectedSort,
        filtersVisible,
        density,
        baseResults,
        results,
        selectedResultKey,
        aiResultTitle,
        aiFallback,
        aiResolvedQuery,
        aiPagingPlan,
        lastLoadedSearchStateKey,
        nextSearchPage,
        searchTotalPages,
        searchCanLoadMore,
        loading,
        error,
    ) {
        if (loading || error != null) return@LaunchedEffect
        if (baseResults.isEmpty() && results.isEmpty()) return@LaunchedEffect
        TvScreenCache.put(
            routeCacheKey,
            TvSearchRouteCacheState(
                query = query,
                searchMode = searchMode,
                filterType = filterType,
                selectedGenreIds = selectedGenreIds,
                selectedStudioIds = selectedStudioIds,
                selectedYear = selectedYear,
                selectedMinRating = selectedMinRating,
                selectedMinImdbVotes = selectedMinImdbVotes,
                selectedRuntimeFilter = selectedRuntimeFilter,
                selectedLanguageFilter = selectedLanguageFilter,
                selectedAvailabilityFilter = selectedAvailabilityFilter,
                selectedSort = selectedSort,
                filtersVisible = filtersVisible,
                density = density,
                baseResults = baseResults,
                results = results,
                selectedMediaKey = selectedResultKey,
                aiResultTitle = aiResultTitle,
                aiFallback = aiFallback,
                aiResolvedQuery = aiResolvedQuery,
                aiPagingPlan = aiPagingPlan,
                loadStateKey = lastLoadedSearchStateKey,
                nextSearchPage = nextSearchPage,
                searchTotalPages = searchTotalPages,
                searchCanLoadMore = searchCanLoadMore,
                storedAtMs = System.currentTimeMillis(),
            ),
        )
        Log.d("TvSearchCache", "search_cache_store queryLength=${query.length} results=${results.size}")
    }

    val previewItem = visibleResults.firstOrNull { it.tvSearchStableKey() == selectedResultKey }
        ?: visibleResults.firstOrNull()
    val previewActive = fireSearch && isScreenActive && gridFocused && !showFilters && !posterMenu.showing &&
        !loading && error == null && focusedResultKey != null && focusedResultKey == previewItem?.tvSearchStableKey()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(if (drawBackground || fireSearch) Modifier.background(Obsidian) else Modifier)
            .onPreviewKeyEvent { event ->
                when {
                    !fireSearch || !isScreenActive || showFilters || posterMenu.showing -> false
                    previewActive && trailer.key(event.nativeKeyEvent) -> true
                    event.key == Key.Menu -> {
                        if (event.type == KeyEventType.KeyUp) {
                            filterOrigin = focusedResultKey.takeIf { gridFocused }
                            showFilters = true
                        }
                        true
                    }
                    else -> false
                }
            },
    ) {
        if (fireSearch && previewItem != null && !loading && error == null) {
            if (!trailer.started) FireSearchArtwork(previewItem, Modifier.align(Alignment.TopEnd))
            if (previewActive) FireSearchTrailer(previewItem, settingsState.personalDataUserId,
                settingsState.appLanguage.code, trailer, Modifier.align(Alignment.TopEnd))
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = if (fireSearch) 32.dp else TV_PAGE_CONTENT_GUTTER,
                    top = if (fireSearch) 11.dp else TV_PAGE_TOP_GUTTER,
                    end = if (fireSearch) 32.dp else TV_PAGE_END_GUTTER,
                    bottom = if (fireSearch) 0.dp else TV_PAGE_BOTTOM_GUTTER,
                ),
            verticalArrangement = Arrangement.spacedBy(if (fireSearch) 6.dp else 10.dp),
        ) {
            TvSearchToolbar(
                screenId = screenId,
                query = query,
                aiMode = searchMode == SearchMode.AI,
                hasAiKey = hasAiKey,
                filterType = filterType,
                activeFilterCount = activeFilterCount,
                density = density,
                recentSearches = recentSearches,
                inputRequester = inputFocusRequester,
                allRequester = allTypeRequester,
                movieRequester = movieTypeRequester,
                tvRequester = tvTypeRequester,
                filtersRequester = filterToggleRequester,
                viewRequester = activeDensityRequester,
                railRequester = railFocusRequester,
                resultsRequester = firstResultRequester.takeIf { visibleResults.isNotEmpty() } ?: firstExploreRequester,
                openSearchNonce = openSearchNonce,
                onMoveDown = { requestSearchBodyFocus() },
                onQueryCommitted = ::commitSearch,
                suggestTitles = { text ->
                    if (fireSearch) metadataRepo.fireTitleCompletions(text, filterType, visibleResults) { item ->
                        discoveryVisibility.discoveryAllows(item, com.torve.domain.model.ContentAccessContext.DIRECT_SEARCH)
                    } else metadataRepo.titleSuggestions(text, filterType)
                },
                onRemoveRecent = { term -> replaceRecentSearches(recentSearches.filterNot { it.equals(term, true) }) },
                onClearRecent = { replaceRecentSearches(emptyList()) },
                onToggleAi = { if (hasAiKey) searchMode = if (searchMode == SearchMode.AI) SearchMode.STANDARD else SearchMode.AI },
                onFilterTypeChange = {
                    filterType = it
                    selectedStudioIds = emptySet()
                    lastLoadedSearchStateKey = null
                    browseRefreshNonce += 1
                },
                onOpenFilters = { showFilters = true },
                onDensityChange = {
                    density = it
                    context.getSharedPreferences("tv_prefs", Context.MODE_PRIVATE).edit()
                        .putString("tv_search_density_v2", it.name).apply()
                },
                onContentFocused = {
                    lastVisibleFilterRequester = it
                    focusedResultKey = null
                    onContentFocused(it)
                },
            )

            // Preserve this width when focus moves to the toolbar or another poster.
            val previewHistory by produceState<List<WatchHistoryEntry>>(emptyList(), previewItem?.id, previewItem?.type) {
                value = emptyList()
                val media = previewItem ?: return@produceState
                watchHistoryRepo.observeForMedia(media.id).catch { }.collect { value = it }
            }
            TvSearchResultsLayout(
                modifier = Modifier.fillMaxWidth().weight(1f),
                showPreview = previewItem != null,
                preview = { previewModifier ->
                    if (fireSearch && previewItem != null) {
                        FireSearchDetails(previewItem, previewHistory.isNotEmpty(),
                            previewItem.tmdbId?.let { availabilityByTitle[it to previewItem.type] },
                            trailer.started, previewModifier,
                            artworkLookupPending = previewItem.logoUrl.isNullOrBlank() &&
                                previewItem.tvSearchStableKey() == selectedResultKey &&
                                previewItem.hasExternalRatingLookupIdentity() &&
                                !previewArtworkLookupsCompleted.containsKey(previewItem.tvSearchStableKey()))
                    } else TvSearchSelectedPreviewV2(item = previewItem, history = previewHistory,
                        artworkLookupPending = previewItem?.let {
                            (it.tmdbId != null || it.id.extractTmdbIdOrNull() != null) && it.logoUrl.isNullOrBlank() &&
                                !previewArtworkLookupsCompleted.containsKey(it.tvSearchStableKey())
                        } == true,
                        availability = previewItem?.let { item -> item.tmdbId?.let { availabilityByTitle[it to item.type] } }, modifier = previewModifier)
                },
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(if (fireSearch) 5.dp else 10.dp),
                ) {
                    // Settled failures and empty results already own a headline and actions.
                    val resultTitle = when {
                        loading -> if (query.isBlank()) "Loading recommendations" else "Searching"
                        checkingAvailability -> stringResource(R.string.search_checking_sources)
                        error != null || visibleResults.isEmpty() -> null
                        aiResultTitle != null && searchMode == SearchMode.AI -> stringResource(R.string.tv_search_ai_label, aiResultTitle!!)
                        aiFallback -> stringResource(R.string.tv_search_ai_fallback)
                        query.isBlank() -> "Discover · ${visibleResults.size} titles"
                        else -> "${visibleResults.size} results · ${selectedSort.label}"
                    }
                    if (resultTitle != null) Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = resultTitle,
                            style = if (fireSearch) MaterialTheme.typography.titleMedium.copy(fontSize = 13.sp, lineHeight = 18.sp)
                                else MaterialTheme.typography.titleMedium,
                            color = Snow,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    when {
                        loading || (checkingAvailability && visibleResults.isEmpty()) -> TvSearchLoadingSkeletonGrid(columns = density.columns)
                        availabilityFailed && visibleResults.isEmpty() -> TvSearchFeedbackState(
                            title = stringResource(R.string.search_source_check_failed),
                            description = stringResource(R.string.search_source_check_recovery),
                            primaryLabel = "Retry", onPrimary = { browseRefreshNonce += 1 },
                            secondaryLabel = "Clear filters", onSecondary = { clearFilters() },
                            firstRequester = firstExploreRequester, upRequester = inputFocusRequester,
                            onContentFocused = onContentFocused,
                        )
                        error != null -> TvSearchFeedbackState(
                            title = if (query.isBlank()) stringResource(R.string.tv_search_discovery_failed)
                                else localizedUiText("Search unavailable"),
                            description = if (query.isBlank()) stringResource(R.string.tv_search_discovery_hint)
                                else error.orEmpty(),
                            primaryLabel = "Retry", onPrimary = { lastLoadedSearchStateKey = null; browseRefreshNonce += 1 },
                            secondaryLabel = "Edit search", onSecondary = { openSearchNonce += 1 },
                            firstRequester = firstExploreRequester, upRequester = inputFocusRequester,
                            onContentFocused = onContentFocused,
                        )
                        visibleResults.isEmpty() && results.isNotEmpty() && settingsState.hideWatched -> TvSearchFeedbackState(
                            title = localizedUiText("Watched titles hidden"), description = localizedUiText("Your watched-title setting hides these results."),
                            primaryLabel = "Show watched", onPrimary = { settingsViewModel.setHideWatched(false) },
                            secondaryLabel = "Edit search", onSecondary = { openSearchNonce += 1 },
                            firstRequester = firstExploreRequester, upRequester = inputFocusRequester,
                            onContentFocused = onContentFocused,
                        )
                        visibleResults.isEmpty() && query.isNotBlank() -> TvSearchFeedbackState(
                            title = localizedUiText("No results for “${query.trim()}”"),
                            description = localizedUiText(if (activeFilterCount > 0) "Try clearing your filters or editing the title." else "Check the title or try a different search."),
                            primaryLabel = if (activeFilterCount > 0) "Clear filters" else "Edit search",
                            onPrimary = { if (activeFilterCount > 0) clearFilters() else openSearchNonce += 1 },
                            secondaryLabel = "Discover", onSecondary = { clearFilters(); query = "" },
                            firstRequester = firstExploreRequester, upRequester = inputFocusRequester,
                            onContentFocused = onContentFocused,
                        )
                        visibleResults.isEmpty() -> TvSearchFeedbackState(
                            title = localizedUiText(if (activeFilterCount > 0) "No matches for these filters" else "Discover something to watch"),
                            description = localizedUiText(if (activeFilterCount > 0) "Clear your filters or edit your search." else "Open Search to enter a title or choose a recent search."),
                            primaryLabel = if (activeFilterCount > 0) "Clear filters" else "Search",
                            onPrimary = { if (activeFilterCount > 0) clearFilters() else openSearchNonce += 1 },
                            secondaryLabel = "Discover", onSecondary = { clearFilters(); query = ""; browseRefreshNonce += 1 },
                            firstRequester = firstExploreRequester, upRequester = inputFocusRequester,
                            onContentFocused = onContentFocused,
                        )
                        else -> LazyVerticalGrid(
                            columns = GridCells.Fixed(density.columns),
                            state = resultsGridState,
                            verticalArrangement = Arrangement.spacedBy(if (fireSearch) 10.dp else 18.dp),
                            horizontalArrangement = Arrangement.spacedBy(when {
                                density.columns >= 10 -> 8.dp
                                fireSearch -> 14.dp
                                else -> 12.dp
                            }),
                            contentPadding = if (fireSearch) PaddingValues(vertical = 3.dp)
                                else PaddingValues(top = 4.dp, bottom = 28.dp, start = 2.dp, end = 4.dp),
                            modifier = Modifier.fillMaxSize().onFocusChanged { gridFocused = it.hasFocus }.focusGroup(),
                        ) {
                            var sectionStart = 0
                            resultSections.forEach { (sectionTitle, posters) ->
                                val firstIndex = sectionStart
                                sectionStart += posters.size
                                if (sectionTitle != null) {
                                    item(key = "search_section:$sectionTitle", span = { GridItemSpan(maxLineSpan) }) {
                                        Text(localizedUiText(sectionTitle), style = MaterialTheme.typography.titleMedium, color = Snow)
                                    }
                                }
                                itemsIndexed(
                                    posters,
                                    key = { _, item -> item.tvSearchStableKey() },
                                ) { sectionIndex, item ->
                                    val index = firstIndex + sectionIndex
                                    val position = gridPositions.getOrNull(index)
                                    val itemKey = item.tvSearchStableKey()
                                    val activeRequester = resultRequesters.getOrPut(itemKey) { FocusRequester() }
                                    val rowIndex = position?.row ?: (index / density.columns)
                                    val focusTarget = remember(screenId, itemKey, index, rowIndex) {
                                        TvFocusTargetId(
                                            screenId = screenId,
                                            rowKey = "results",
                                            itemKey = itemKey,
                                            rowIndex = rowIndex,
                                            itemIndex = index,
                                            targetType = "result",
                                        )
                                    }
                                    val registeredRequester = rememberRegisteredTvFocusRequester(
                                        controller = focusRestoreController,
                                        target = focusTarget,
                                        externalRequester = activeRequester,
                                    )
                                    val isLastResultRow = rowIndex == (gridPositions.lastOrNull()?.row ?: (gridPosters.lastIndex / density.columns))
                                    val rowStart = position?.rowCards?.first ?: (index / density.columns * density.columns)
                                    val rowEnd = position?.rowCards?.last ?: minOf(rowStart + density.columns - 1, gridPosters.lastIndex)
                                    TvSearchResultCard(
                                        item = item,
                                        density = density,
                                        modifier = Modifier
                                            .focusRequester(registeredRequester)
                                            .then(if (index == 0) Modifier.focusRequester(firstResultRequester) else Modifier)
                                            .then(if (fireSearch) Modifier else Modifier.aspectRatio(2f / 3f))
                                            .testTag("search_result:${item.id}")
                                            .tvSearchGridNavigation(
                                                index = index, count = gridPosters.size, columns = density.columns,
                                                state = resultsGridState, scope = searchActionScope,
                                                requesterAt = { targetIndex -> gridPosters.getOrNull(targetIndex)?.let { target ->
                                                    resultRequesters.getOrPut(target.tvSearchStableKey()) {
                                                        FocusRequester()
                                                    }
                                                } },
                                                header = lastVisibleFilterRequester ?: inputFocusRequester,
                                                positions = gridPositions,
                                                onBottom = {
                                                    if (!loading && !loadingMoreResults && !loadMoreRequestPending) {
                                                        pagingRetryBlockedResultKey = null
                                                        loadMoreRequestPending = true
                                                        loadMoreRequestNonce += 1
                                                    }
                                                },
                                            )
                                            .focusProperties {
                                                if (index == rowStart) {
                                                    left = tvPosterLeftBoundary
                                                }
                                                if (rowIndex == 0) {
                                                    up = lastVisibleFilterRequester ?: inputFocusRequester
                                                }
                                                if (isLastResultRow) {
                                                    down = registeredRequester
                                                }
                                                if (index == rowEnd) {
                                                    right = registeredRequester
                                                }
                                            },
                                        onFocused = {
                                            focusRestoreController.markFocused(focusTarget)
                                            focusedResultKey = itemKey
                                            selectedResult = item
                                            selectedResultKey = itemKey
                                            onContentFocused(registeredRequester)
                                        },
                                        onClick = { saveRecentSearch(query); onMediaClick(item) },
                                        onContextMenuRequested = { bounds -> posterMenu.open(item, bounds, registeredRequester) },
                                    )
                                }
                            }
                            if (loadingMoreResults) {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 18.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = Amber,
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Text(
                                            text = localizedUiText("Loading more"),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = Silver,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (fireSearch) FireSearchLegend(gridFocused, trailer.started)
        }
        if (showFilters && fireSearch) {
            val scopeLabel = localizedUiText(when (filterType) { "movie" -> "Movies"; "tv" -> "Shows"; else -> "All" })
            val discover = localizedUiText("Discover")
            FireSearchFilters(
                context = query.ifBlank { discover } + "  /  " + scopeLabel,
                genres = availableGenres, selectedGenres = selectedGenreIds, onGenres = { selectedGenreIds = it },
                years = availableYears, year = selectedYear, onYear = { selectedYear = it },
                rating = selectedMinRating, onRating = { selectedMinRating = it },
                sort = selectedSort, onSort = { selectedSort = it; sortApplyNonce += 1 },
                votes = selectedMinImdbVotes, onVotes = { selectedMinImdbVotes = it },
                runtime = selectedRuntimeFilter, onRuntime = { selectedRuntimeFilter = it },
                language = selectedLanguageFilter, onLanguage = { selectedLanguageFilter = it },
                availability = selectedAvailabilityFilter, onAvailability = { selectedAvailabilityFilter = it },
                onReset = { clearFilters(); searchMode = SearchMode.STANDARD },
                onDismiss = { showFilters = false; focusResultsAfterClosingFilters = true },
            )
        } else if (showFilters) {
            TvSearchPopup(
                initialRequester = firstFilterRequester,
                framed = false,
                onDismiss = {
                    lastVisibleFilterRequester = advancedFiltersRequester
                    showFilters = false
                    focusResultsAfterClosingFilters = true
                },
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Obsidian.copy(alpha = 0.42f)),
                ) {
                    TvSearchAdvancedFilterDrawer(
                availableGenres = availableGenres,
                availableYears = availableYears,
                selectedGenreIds = selectedGenreIds,
                selectedStudioIds = selectedStudioIds,
                selectedYear = selectedYear,
                selectedMinRating = selectedMinRating,
                selectedMinImdbVotes = selectedMinImdbVotes,
                selectedRuntimeFilter = selectedRuntimeFilter,
                selectedLanguageFilter = selectedLanguageFilter,
                selectedAvailabilityFilter = selectedAvailabilityFilter,
                activeFilterCount = activeFilterCount,
                selectedSort = selectedSort,
                closeFiltersRequester = closeFiltersRequester,
                clearFiltersRequester = clearFiltersRequester,
                firstFilterRequester = firstFilterRequester,
                onToggleGenre = { id ->
                    selectedGenreIds = if (id in selectedGenreIds) selectedGenreIds - id else selectedGenreIds + id
                },
                onToggleStudio = { id ->
                    selectedStudioIds = if (id in selectedStudioIds) selectedStudioIds - id else selectedStudioIds + id
                },
                onSelectYear = { year -> selectedYear = if (selectedYear == year) null else year },
                onSelectRating = { rating -> selectedMinRating = if (selectedMinRating == rating) null else rating },
                onSelectMinImdbVotes = { votes -> selectedMinImdbVotes = votes },
                onSelectSort = { selectedSort = it; sortApplyNonce += 1 },
                onSelectRuntime = { filter ->
                    selectedRuntimeFilter = if (selectedRuntimeFilter == filter) null else filter
                    lastLoadedSearchStateKey = null
                    browseRefreshNonce += 1
                },
                onSelectLanguage = { filter ->
                    selectedLanguageFilter = if (selectedLanguageFilter == filter) null else filter
                    lastLoadedSearchStateKey = null
                    browseRefreshNonce += 1
                },
                onSelectAvailability = { filter ->
                    selectedAvailabilityFilter = if (selectedAvailabilityFilter == filter) null else filter
                    lastLoadedSearchStateKey = null
                    browseRefreshNonce += 1
                },
                onClearAll = {
                    selectedGenreIds = emptySet()
                    selectedStudioIds = emptySet()
                    selectedYear = null
                    selectedMinRating = null
                    selectedMinImdbVotes = null
                    selectedRuntimeFilter = null
                    selectedLanguageFilter = null
                    selectedAvailabilityFilter = null
                    selectedSort = TvSearchSort.RELEVANCE
                    filterType = null
                    searchMode = SearchMode.STANDARD
                    lastLoadedSearchStateKey = null
                    browseRefreshNonce += 1
                },
                onClose = {
                    lastVisibleFilterRequester = advancedFiltersRequester
                    showFilters = false
                    focusResultsAfterClosingFilters = true
                },
                onContentFocused = { requester ->
                    onContentFocused(requester)
                },
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
            }
        }
    }
/*
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF07101C),
                        Obsidian,
                        Color(0xFF05070D),
                    ),
                ),
            )
            .padding(
                start = 122.dp,
                top = if (resultsMode) 30.dp else 54.dp,
                end = 56.dp,
                bottom = 34.dp,
            ),
        verticalArrangement = Arrangement.spacedBy(if (resultsMode) 12.dp else 20.dp),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (resultsMode) 50.dp else 72.dp)
                    .clip(RoundedCornerShape(if (resultsMode) 16.dp else 22.dp))
                    .background(Charcoal.copy(alpha = 0.62f))
                    .border(1.dp, Snow.copy(alpha = 0.14f), RoundedCornerShape(if (resultsMode) 16.dp else 22.dp))
                    .padding(start = 18.dp, end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TvClickToEditOutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.tv_search_hint)) },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(inputFocusRequester)
                        .focusProperties {
                            left = railFocusRequester
                            right = voiceButtonFocusRequester
                            down = filterToggleRequester
                        }
                        .onFocusChanged { if (it.isFocused) onContentFocused(inputFocusRequester) },
                )
                IconButton(
                    onClick = { voiceController.launch() },
                    modifier = Modifier
                        .focusRequester(voiceButtonFocusRequester)
                        .focusProperties {
                            left = inputFocusRequester
                            down = filterToggleRequester
                        }
                        .onFocusChanged {
                            if (it.isFocused) {
                                onContentFocused(voiceButtonFocusRequester)
                            }
                        },
                ) {
                    Icon(
                        imageVector = Icons.Default.Mic,
                        contentDescription = stringResource(R.string.common_search),
                        tint = Amber,
                    )
                }
            }
            TvSearchChip(
                text = stringResource(
                    if (showFilters) R.string.tv_search_hide_filters else R.string.tv_search_show_filters,
                ),
                modifier = Modifier
                    .focusRequester(filterToggleRequester)
                    .focusProperties {
                        left = railFocusRequester
                        up = inputFocusRequester
                        down = if (showFilters) {
                            standardModeRequester
                        } else if (results.isNotEmpty()) {
                            firstResultRequester
                        } else {
                            FocusRequester.Default
                        }
                    },
                onFocused = { onContentFocused(filterToggleRequester) },
                onClick = {
                    if (showFilters) {
                        showFilters = false
                        focusResultsAfterClosingFilters = true
                    } else {
                        showFilters = true
                    }
                },
            )

            if (showFilters) {
            // Search mode toggle row
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TvSearchChip(
                    text = stringResource(R.string.tv_search_mode_standard),
                    selected = searchMode == SearchMode.STANDARD,
                    modifier = Modifier
                        .focusRequester(standardModeRequester)
                        .focusProperties {
                            left = railFocusRequester
                            right = aiModeRequester
                            up = filterToggleRequester
                            down = allTypeRequester
                        },
                    onFocused = { onContentFocused(standardModeRequester) },
                    onClick = { searchMode = SearchMode.STANDARD },
                )

                if (hasAiKey) {
                    TvSearchChip(
                        text = stringResource(R.string.tv_search_mode_ai),
                        selected = searchMode == SearchMode.AI,
                        modifier = Modifier
                            .focusRequester(aiModeRequester)
                            .focusProperties {
                                left = standardModeRequester
                                right = closeFiltersRequester
                                up = filterToggleRequester
                                down = allTypeRequester
                            },
                        onFocused = { onContentFocused(aiModeRequester) },
                        onClick = { searchMode = SearchMode.AI },
                    )
                } else {
                    TvSearchChip(
                        text = "${stringResource(R.string.tv_search_mode_ai)} (${stringResource(R.string.tv_search_ai_configure)})",
                        selected = false,
                        modifier = Modifier
                            .focusRequester(aiModeRequester)
                            .focusProperties {
                                left = standardModeRequester
                                right = closeFiltersRequester
                                up = filterToggleRequester
                                down = allTypeRequester
                            },
                        onFocused = { onContentFocused(aiModeRequester) },
                        onClick = { /* disabled â€” no API key */ },
                    )
                }
                TvSearchChip(
                    text = stringResource(R.string.common_close),
                    modifier = Modifier
                        .focusRequester(closeFiltersRequester)
                        .focusProperties {
                            left = aiModeRequester
                            up = filterToggleRequester
                            down = allTypeRequester
                        },
                    onFocused = { onContentFocused(closeFiltersRequester) },
                    onClick = {
                        showFilters = false
                        focusResultsAfterClosingFilters = true
                    },
                )
            }

            // Type filter row
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TvSearchChip(
                    text = stringResource(R.string.tv_search_all),
                    selected = filterType == null,
                    modifier = Modifier
                        .focusRequester(allTypeRequester)
                        .focusProperties {
                            left = railFocusRequester
                            right = movieTypeRequester
                            up = standardModeRequester
                            down = firstFilterRequester
                        },
                    onFocused = { onContentFocused(allTypeRequester) },
                    onClick = { filterType = null },
                )
                TvSearchChip(
                    text = stringResource(R.string.tv_search_movies),
                    selected = filterType == "movie",
                    modifier = Modifier
                        .focusRequester(movieTypeRequester)
                        .focusProperties {
                            left = allTypeRequester
                            right = tvTypeRequester
                            up = standardModeRequester
                            down = firstFilterRequester
                        },
                    onFocused = { onContentFocused(movieTypeRequester) },
                    onClick = { filterType = "movie" },
                )
                TvSearchChip(
                    text = stringResource(R.string.tv_search_tv_shows),
                    selected = filterType == "tv",
                    modifier = Modifier
                        .focusRequester(tvTypeRequester)
                        .focusProperties {
                            left = movieTypeRequester
                            up = standardModeRequester
                            down = firstFilterRequester
                        },
                    onFocused = { onContentFocused(tvTypeRequester) },
                    onClick = { filterType = "tv" },
                )
            }

            TvSearchFilterRows(
                genres = availableGenres,
                selectedGenreIds = selectedGenreIds,
                onToggleGenre = { id ->
                    selectedGenreIds = if (id in selectedGenreIds) selectedGenreIds - id else selectedGenreIds + id
                },
                studios = availableStudios,
                selectedStudioIds = selectedStudioIds,
                onToggleStudio = { id ->
                    selectedStudioIds = if (id in selectedStudioIds) selectedStudioIds - id else selectedStudioIds + id
                },
                years = availableYears,
                selectedYear = selectedYear,
                onSelectYear = { year -> selectedYear = if (selectedYear == year) null else year },
                selectedMinRating = selectedMinRating,
                onSelectRating = { rating -> selectedMinRating = if (selectedMinRating == rating) null else rating },
                railFocusRequester = railFocusRequester,
                firstFilterRequester = firstFilterRequester,
                upRequester = allTypeRequester,
                resultsRequester = firstResultRequester.takeIf { visibleResults.isNotEmpty() },
                onContentFocused = onContentFocused,
            )

            when (voiceController.uiState.value.phase) {
                VoiceInputPhase.Listening -> {
                    Text(
                        text = stringResource(R.string.tv_voice_listening),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Amber,
                    )
                }

                VoiceInputPhase.Processing -> {
                    Text(
                        text = stringResource(R.string.tv_voice_processing),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Silver,
                    )
                }

                VoiceInputPhase.Error,
                VoiceInputPhase.Unsupported,
                -> {
                    Text(
                        text = voiceController.uiState.value.message
                            ?: stringResource(R.string.tv_voice_unavailable),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Ruby,
                    )
                }

                VoiceInputPhase.Idle -> Unit
            }
            } // end showFilters (mode chips, filter chips, voice status)
        }

        if (showFilters && !resultsMode) {
        Text(
            text = stringResource(R.string.tv_section_popular_searches),
            style = MaterialTheme.typography.titleLarge,
            color = Snow,
        )

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(end = 12.dp),
        ) {
            items(popularQueries) { term ->
                val requester = remember(term) { FocusRequester() }
                TvSearchChip(
                    text = term,
                    modifier = Modifier
                        .focusRequester(requester)
                        .focusProperties { left = railFocusRequester },
                    onFocused = { onContentFocused(requester) },
                    onClick = { query = term },
                )
            }
        }
        } // end showFilters

        when {
            loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = Amber)
                }
            }

            error != null -> {
                Text(
                    text = error.orEmpty(),
                    style = MaterialTheme.typography.bodyLarge,
                    color = Ruby,
                )
            }

            results.isEmpty() -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(240.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Charcoal.copy(alpha = 0.54f))
                        .border(1.dp, Steel.copy(alpha = 0.42f), RoundedCornerShape(24.dp))
                        .padding(28.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(
                        text = parityLabel("Start typing or pick a popular search"),
                        style = MaterialTheme.typography.headlineSmall,
                        color = Snow,
                    )
                    Text(
                        text = parityLabel("Find movies, shows, channels, and addons across your sources."),
                        style = MaterialTheme.typography.bodyLarge,
                        color = Silver,
                    )
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(top = 8.dp),
                    ) {
                        items(listOf("Recently added", "Anime", "New episodes")) { term ->
                            val requester = remember(term) { FocusRequester() }
                            TvSearchChip(
                                text = term,
                                modifier = Modifier
                                    .focusRequester(requester)
                                    .focusProperties { left = railFocusRequester },
                                onFocused = { onContentFocused(requester) },
                                onClick = { query = term },
                            )
                        }
                    }
                }
            }

            else -> {
                // AI result label or fallback notice
                if (aiResultTitle != null && searchMode == SearchMode.AI) {
                    Text(
                        text = stringResource(R.string.tv_search_ai_label, aiResultTitle!!),
                        style = MaterialTheme.typography.titleLarge,
                        color = Amber,
                    )
                } else if (aiFallback) {
                    Text(
                        text = stringResource(R.string.tv_search_ai_fallback),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Silver,
                    )
                }

                LazyVerticalGrid(
                    columns = GridCells.Fixed(6),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    contentPadding = PaddingValues(top = 10.dp, bottom = 24.dp, start = 2.dp, end = 4.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    itemsIndexed(
                        results,
                        key = { index, item ->
                            item.tmdbId?.let { "s_${item.type}_$it" } ?: "${item.type}_${item.id}_$index"
                        },
                    ) { index, item ->
                        val requester = remember(item.id) { FocusRequester() }
                        val activeRequester = if (index == 0) firstResultRequester else requester
                        TvSearchResultCard(
                            item = item,
                            modifier = Modifier
                                .focusRequester(activeRequester)
                                .aspectRatio(2f / 3f)
                                .focusProperties {
                                    if (index % 6 == 0) {
                                        left = tvPosterLeftBoundary
                                    }
                                    up = if (showFilters) firstFilterRequester else inputFocusRequester
                                },
                            onFocused = {
                                onContentFocused(activeRequester)
                            },
                            onClick = { onMediaClick(item) },
                        )
                    }
                }
            }
        }
    }
*/
}
    } // ScreenPart

@Composable
private fun TvSearchHeader(
    query: String,
    onQueryChange: (String) -> Unit,
    searchMode: SearchMode,
    hasAiKey: Boolean,
    onToggleAi: () -> Unit,
    inputFocusRequester: FocusRequester,
    clearFocusRequester: FocusRequester,
    aiFocusRequester: FocusRequester,
    railFocusRequester: FocusRequester,
    downFocusRequester: FocusRequester,
    onMoveDown: () -> Boolean,
    onClearSearch: () -> Unit,
    onContentFocused: (FocusRequester) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .widthIn(max = 960.dp)
                .height(54.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            Charcoal.copy(alpha = 0.78f),
                            Gunmetal.copy(alpha = 0.66f),
                            Charcoal.copy(alpha = 0.72f),
                        ),
                    ),
                )
                .border(1.dp, Snow.copy(alpha = 0.14f), RoundedCornerShape(22.dp))
                .padding(start = 16.dp, end = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvSearchCompactInput(
                value = query,
                onValueChange = onQueryChange,
                placeholder = localizedUiText("Search movies, shows, channels"),
                onMoveDown = onMoveDown,
                restingFocusRequester = inputFocusRequester,
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(inputFocusRequester)
                    .focusProperties {
                        left = railFocusRequester
                        right = clearFocusRequester
                        down = downFocusRequester
                    }
                    .onFocusChanged { if (it.isFocused) onContentFocused(inputFocusRequester) },
            )
            TvSearchHeaderAction(
                text = localizedUiText("Clear search"),
                active = query.isNotBlank(),
                modifier = Modifier
                    .focusRequester(clearFocusRequester)
                    .focusProperties {
                        left = inputFocusRequester
                        right = aiFocusRequester
                        down = downFocusRequester
                    },
                onFocused = { onContentFocused(clearFocusRequester) },
                onMoveDown = onMoveDown,
                onClick = onClearSearch,
            )
            TvSearchAiToggle(
                active = searchMode == SearchMode.AI,
                enabled = hasAiKey,
                modifier = Modifier
                    .focusRequester(aiFocusRequester)
                    .focusProperties {
                        left = clearFocusRequester
                        right = aiFocusRequester
                        down = downFocusRequester
                    },
                onFocused = { onContentFocused(aiFocusRequester) },
                onMoveDown = onMoveDown,
                onClick = onToggleAi,
            )
        }
    }
}

internal enum class TvSearchRuntimeFilter(val label: String, val minMinutes: Int?, val maxMinutes: Int?) {
    UNDER_90("Under 90m", null, 89),
    BETWEEN_90_120("90-120m", 90, 120),
    OVER_120("2h+", 121, null),
}

internal enum class TvSearchLanguageFilter(val label: String, val code: String) {
    ENGLISH("English", "en"),
    GERMAN("German", "de"),
    SPANISH("Spanish", "es"),
    FRENCH("French", "fr"),
    JAPANESE("Japanese", "ja"),
    KOREAN("Korean", "ko"),
}

internal enum class TvSearchAvailabilityFilter(val label: String) {
    READY("Ready"),
    STREAMING("Streaming"),
}

private const val TV_SEARCH_ROUTE_CACHE_KEY = "tv_search_route_cache_v3"
private const val TV_SEARCH_ROUTE_CACHE_TTL_MS = 30 * 60 * 1000L

private data class TvSearchRouteCacheState(
    val query: String,
    val searchMode: SearchMode,
    val filterType: String?,
    val selectedGenreIds: Set<Int>,
    val selectedStudioIds: Set<Int>,
    val selectedYear: Int?,
    val selectedMinRating: Double?,
    val selectedMinImdbVotes: Int?,
    val selectedRuntimeFilter: TvSearchRuntimeFilter?,
    val selectedLanguageFilter: TvSearchLanguageFilter?,
    val selectedAvailabilityFilter: TvSearchAvailabilityFilter?,
    val selectedSort: TvSearchSort,
    val filtersVisible: Boolean,
    val density: TvSearchDensity,
    val baseResults: List<MediaItem>,
    val results: List<MediaItem>,
    val selectedMediaKey: String?,
    val aiResultTitle: String?,
    val aiFallback: Boolean,
    val aiResolvedQuery: String?,
    val aiPagingPlan: TvAiSearchPagingPlan?,
    val loadStateKey: String?,
    val nextSearchPage: Int,
    val searchTotalPages: Int,
    val searchCanLoadMore: Boolean,
    val storedAtMs: Long,
) {
    fun isFresh(nowMs: Long = System.currentTimeMillis()): Boolean =
        nowMs - storedAtMs <= TV_SEARCH_ROUTE_CACHE_TTL_MS
}

@Composable
internal fun TvSearchCompactInput(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    onMoveDown: () -> Boolean,
    restingFocusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    onSubmit: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val textFieldRequester = remember { FocusRequester() }
    val focusScope = rememberCoroutineScope()
    var focused by remember { mutableStateOf(false) }
    var editMode by remember { mutableStateOf(false) }
    val iconTint by animateColorAsState(
        targetValue = if (focused || editMode) Amber else Silver.copy(alpha = 0.70f),
        label = "searchInputIconTint",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            editMode -> AmberLight
            focused -> Amber.copy(alpha = 0.92f)
            else -> Color.Transparent
        },
        label = "searchInputBorder",
    )
    val fillColor by animateColorAsState(
        targetValue = when {
            editMode -> Charcoal.copy(alpha = 0.38f)
            focused -> Gunmetal.copy(alpha = 0.44f)
            else -> Color.Transparent
        },
        label = "searchInputFill",
    )

    fun showKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
    }

    fun hideKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(view.windowToken, 0)
    }

    LaunchedEffect(editMode) {
        if (editMode) {
            runCatching { textFieldRequester.requestFocus() }
            delay(50)
            showKeyboard()
        }
    }

    fun leaveEditMode(restoreRestingFocus: Boolean = false) {
        if (editMode) {
            editMode = false
            hideKeyboard()
            if (restoreRestingFocus) {
                focusScope.launch {
                    kotlinx.coroutines.yield()
                    runCatching { restingFocusRequester.requestFocus() }
                }
            }
        }
    }

    fun handleKey(eventKey: Key): Boolean =
        when (eventKey) {
            Key.DirectionDown -> {
                leaveEditMode()
                onMoveDown()
                true
            }

            Key.Enter, Key.NumPadEnter -> {
                if (editMode && onSubmit != null) {
                    leaveEditMode()
                    onSubmit()
                } else {
                    editMode = true
                }
                true
            }

            Key.DirectionCenter -> {
                if (!editMode) {
                    editMode = true
                    true
                } else {
                    false
                }
            }

            Key.Back -> {
                if (editMode) {
                    leaveEditMode(restoreRestingFocus = true)
                    true
                } else {
                    false
                }
            }

            else -> false
        }

    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(18.dp))
            .background(fillColor)
            .border(if (focused || editMode) 1.5.dp else 1.dp, borderColor, RoundedCornerShape(18.dp))
            .onFocusChanged {
                focused = it.isFocused || it.hasFocus
                if (!it.hasFocus && editMode) {
                    leaveEditMode()
                }
            }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                handleKey(event.key)
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { editMode = true },
            )
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicTextField(
            value = value,
            onValueChange = { if (editMode) onValueChange(it) },
            readOnly = !editMode,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { leaveEditMode(); onSubmit?.invoke() }),
            cursorBrush = SolidColor(Amber),
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = Snow),
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(textFieldRequester)
                .focusProperties { canFocus = editMode }
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    handleKey(event.key)
                },
            decorationBox = { innerTextField ->
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(24.dp),
                    )
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (value.isBlank()) {
                            Text(
                                text = placeholder,
                                style = MaterialTheme.typography.bodyLarge,
                                color = Silver,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        innerTextField()
                    }
                }
            },
        )
    }
}

@Composable
private fun TvSearchHeaderAction(
    text: String,
    active: Boolean,
    modifier: Modifier,
    onFocused: () -> Unit,
    onMoveDown: () -> Boolean,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .height(40.dp)
            .tvGlassControl(focused, selected = active, cornerRadius = 14.dp)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .onPreviewKeyEvent { event ->
                when {
                    event.key == Key.DirectionDown && event.type == KeyEventType.KeyDown -> {
                        onMoveDown()
                        true
                    }
                    event.key == Key.DirectionDown && event.type == KeyEventType.KeyUp -> true
                    else -> false
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = when {
                focused -> AmberLight
                active -> Snow
                else -> Silver.copy(alpha = 0.48f)
            },
            maxLines = 1,
        )
    }
}

@Composable
private fun TvSearchAiToggle(
    active: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit,
    onMoveDown: () -> Boolean,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.06f else 1f,
        label = "searchAiScale",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            focused -> AmberLight
            active -> Amber.copy(alpha = 0.42f)
            else -> Snow.copy(alpha = 0.12f)
        },
        label = "searchAiBorder",
    )
    val fillColor by animateColorAsState(
        targetValue = when {
            focused -> Amber.copy(alpha = 0.26f)
            active -> Amber.copy(alpha = 0.18f)
            else -> Obsidian.copy(alpha = 0.34f)
        },
        label = "searchAiFill",
    )

    Row(
        modifier = modifier
            .width(78.dp)
            .height(38.dp)
            .scale(scale)
            .clip(RoundedCornerShape(999.dp))
            .background(fillColor)
            .border(if (focused) 2.dp else 1.dp, borderColor, RoundedCornerShape(999.dp))
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .onPreviewKeyEvent { event ->
                when {
                    event.key == Key.DirectionDown && event.type == KeyEventType.KeyDown -> {
                        onMoveDown()
                        true
                    }
                    event.key == Key.DirectionDown && event.type == KeyEventType.KeyUp -> true
                    else -> false
                }
            }
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = localizedUiText("AI"),
            style = MaterialTheme.typography.labelLarge,
            color = when {
                focused -> AmberLight
                enabled -> Snow
                else -> Silver.copy(alpha = 0.46f)
            },
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        Box(
            modifier = Modifier
                .width(28.dp)
                .height(16.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(if (active) Amber.copy(alpha = 0.32f) else Snow.copy(alpha = 0.10f))
                .padding(2.dp),
            contentAlignment = if (active) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (active) AmberLight else Silver.copy(alpha = 0.68f)),
            )
        }
    }
}

@Composable
private fun TvSearchRefinementArea(
    filterType: String?,
    onFilterTypeChange: (String?) -> Unit,
    selectedGenreIds: Set<Int>,
    selectedYear: Int?,
    selectedMinRating: Double?,
    selectedSort: TvSearchSort,
    onSelectSort: (TvSearchSort) -> Unit,
    onQuickDiscovery: (String) -> Unit,
    filtersVisible: Boolean,
    advancedFiltersOpen: Boolean,
    activeFilterCount: Int,
    onToggleFilterVisibility: () -> Unit,
    onToggleAdvancedFilters: () -> Unit,
    allTypeRequester: FocusRequester,
    movieTypeRequester: FocusRequester,
    tvTypeRequester: FocusRequester,
    sortRequester: FocusRequester,
    filterToggleRequester: FocusRequester,
    advancedFiltersRequester: FocusRequester,
    inputFocusRequester: FocusRequester,
    bodyTopRequester: FocusRequester,
    railFocusRequester: FocusRequester,
    onMoveDown: (() -> Unit)?,
    onFilterFocused: (FocusRequester) -> Unit,
    onContentFocused: (FocusRequester) -> Unit,
) {
    var sortOptionsVisible by remember { mutableStateOf(false) }
    var restoreSortFocus by remember { mutableStateOf(false) }

    LaunchedEffect(sortOptionsVisible, restoreSortFocus) {
        if (sortOptionsVisible || !restoreSortFocus) return@LaunchedEffect
        restoreSortFocus = false
        kotlinx.coroutines.yield()
        runCatching { sortRequester.requestFocus() }
        onContentFocused(sortRequester)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!filtersVisible) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                TvSearchChip(
                    text = localizedUiText(if (activeFilterCount > 0) "Filters · $activeFilterCount active" else "Filters"),
                    selected = activeFilterCount > 0,
                    modifier = Modifier
                        .focusRequester(filterToggleRequester)
                        .focusProperties {
                            left = railFocusRequester
                            up = inputFocusRequester
                            down = bodyTopRequester
                    },
                onFocused = {
                    onFilterFocused(filterToggleRequester)
                    onContentFocused(filterToggleRequester)
                },
                onClick = onToggleFilterVisibility,
            )
            }
            return@Column
        }
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            verticalAlignment = Alignment.CenterVertically,
            contentPadding = PaddingValues(end = TV_FILTER_ROW_NESTED_END_GUTTER),
            modifier = Modifier
                .fillMaxWidth()
                .onPreviewKeyEvent { event ->
                    when {
                        onMoveDown != null &&
                            event.key == Key.DirectionDown &&
                            event.type == KeyEventType.KeyDown -> {
                            onMoveDown()
                            true
                        }
                        onMoveDown != null &&
                            event.key == Key.DirectionDown &&
                            event.type == KeyEventType.KeyUp -> true
                        else -> false
                    }
                },
        ) {
            item("all") {
            TvSearchChip(
                text = stringResource(R.string.tv_search_all),
                selected = filterType == null,
                modifier = Modifier
                    .focusRequester(allTypeRequester)
                    .focusProperties {
                        left = railFocusRequester
                        right = movieTypeRequester
                        up = inputFocusRequester
                        down = bodyTopRequester
                    },
                onFocused = {
                    onFilterFocused(allTypeRequester)
                    onContentFocused(allTypeRequester)
                },
                onClick = {
                    onFilterTypeChange(null)
                },
            )
            }
            item("movies") {
            TvSearchChip(
                text = stringResource(R.string.tv_search_movies),
                selected = filterType == "movie",
                modifier = Modifier
                    .focusRequester(movieTypeRequester)
                    .focusProperties {
                        left = allTypeRequester
                        right = tvTypeRequester
                        up = inputFocusRequester
                        down = bodyTopRequester
                    },
                onFocused = {
                    onFilterFocused(movieTypeRequester)
                    onContentFocused(movieTypeRequester)
                },
                onClick = {
                    onFilterTypeChange(if (filterType == "movie") null else "movie")
                },
            )
            }
            item("tv") {
            TvSearchChip(
                text = stringResource(R.string.tv_search_tv_shows),
                selected = filterType == "tv",
                modifier = Modifier
                    .focusRequester(tvTypeRequester)
                    .focusProperties {
                        left = movieTypeRequester
                        up = inputFocusRequester
                        down = bodyTopRequester
                    },
                onFocused = {
                    onFilterFocused(tvTypeRequester)
                    onContentFocused(tvTypeRequester)
                },
                onClick = {
                    onFilterTypeChange(if (filterType == "tv") null else "tv")
                },
            )
            }
            item("separator") {
                Box(
                    modifier = Modifier
                        .height(32.dp)
                        .width(1.dp)
                        .background(Snow.copy(alpha = 0.16f)),
                )
            }
            val quicks = listOf(
                "trending" to "Trending",
                "top_rated" to "Top Rated",
                "new" to "New",
            )
            items(quicks, key = { it.first }) { (key, label) ->
                val requester = remember(key) { FocusRequester() }
                val selected = when (key) {
                    "top_rated" -> selectedMinRating == TV_SEARCH_TOP_RATED_FILTER
                    "new" -> selectedYear == Calendar.getInstance().get(Calendar.YEAR)
                    else -> false
                }
                TvSearchChip(
                    text = label,
                    selected = selected,
                    modifier = Modifier
                        .focusRequester(requester)
                        .focusProperties {
                            up = inputFocusRequester
                            down = bodyTopRequester
                        },
                    onFocused = {
                        onFilterFocused(requester)
                        onContentFocused(requester)
                    },
                    onClick = { onQuickDiscovery(key) },
                )
            }
            item("sort") {
                TvSearchChip(
                    text = localizedUiText("Sort · ${selectedSort.label}"),
                    selected = sortOptionsVisible || selectedSort != TvSearchSort.RELEVANCE,
                    modifier = Modifier
                        .focusRequester(sortRequester)
                        .focusProperties {
                            up = inputFocusRequester
                            down = bodyTopRequester
                        },
                    onFocused = {
                        onFilterFocused(sortRequester)
                        onContentFocused(sortRequester)
                    },
                    onClick = {
                        sortOptionsVisible = !sortOptionsVisible
                    },
                )
            }
            if (sortOptionsVisible) {
                items(TvSearchSort.entries, key = { "sort-option:${it.name}" }) { option ->
                    val requester = remember(option) { FocusRequester() }
                    TvSearchChip(
                        text = option.label,
                        selected = selectedSort == option,
                        modifier = Modifier
                            .focusRequester(requester)
                            .focusProperties {
                                up = inputFocusRequester
                                down = bodyTopRequester
                            },
                        onFocused = {
                            onFilterFocused(requester)
                            onContentFocused(requester)
                        },
                        onClick = {
                            onSelectSort(option)
                            sortOptionsVisible = false
                            restoreSortFocus = true
                        },
                    )
                }
            }
            item("advanced") {
                TvSearchChip(
                    text = localizedUiText(if (advancedFiltersOpen) {
                        "Close filters"
                    } else if (activeFilterCount > 0) {
                        "Advanced · $activeFilterCount"
                    } else {
                        "Advanced"
                    }),
                    selected = advancedFiltersOpen || activeFilterCount > 0,
                    modifier = Modifier
                        .focusRequester(advancedFiltersRequester)
                        .focusProperties {
                            up = inputFocusRequester
                            down = bodyTopRequester
                        },
                    onFocused = {
                        onFilterFocused(advancedFiltersRequester)
                        onContentFocused(advancedFiltersRequester)
                    },
                    onClick = onToggleAdvancedFilters,
                )
            }
            item("hide") {
                TvSearchChip(
                    text = localizedUiText("Hide filters"),
                    selected = false,
                    modifier = Modifier
                        .focusRequester(filterToggleRequester)
                        .focusProperties {
                            up = inputFocusRequester
                            down = bodyTopRequester
                        },
                    onFocused = {
                        onFilterFocused(filterToggleRequester)
                        onContentFocused(filterToggleRequester)
                    },
                    onClick = onToggleFilterVisibility,
                )
            }
        }
    }
}

@Composable
private fun TvSearchGroupLabel(text: String) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = Silver,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = Modifier.padding(end = 2.dp),
    )
}

@Composable
internal fun TvSearchDensityControl(
    density: TvSearchDensity,
    onDensityChange: (TvSearchDensity) -> Unit,
    densityRequesters: Map<TvSearchDensity, FocusRequester>,
    upRequester: FocusRequester,
    downRequester: FocusRequester,
    onMoveDown: () -> Unit,
    onContentFocused: (FocusRequester) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TvSearchDensity.entries.forEachIndexed { index, option ->
            val requester = densityRequesters.getValue(option)
            val previousRequester = TvSearchDensity.entries.getOrNull(index - 1)?.let { densityRequesters.getValue(it) }
            val nextRequester = TvSearchDensity.entries.getOrNull(index + 1)?.let { densityRequesters.getValue(it) }
            TvSearchChip(
                text = option.label,
                selected = density == option,
                modifier = Modifier
                    .focusRequester(requester)
                    .onPreviewKeyEvent { event ->
                        when {
                            event.key == Key.DirectionUp && event.type == KeyEventType.KeyDown -> {
                                runCatching { upRequester.requestFocus() }
                                onContentFocused(upRequester)
                                true
                            }
                            event.key == Key.DirectionUp && event.type == KeyEventType.KeyUp -> true
                            event.key == Key.DirectionDown && event.type == KeyEventType.KeyDown -> {
                                onMoveDown()
                                true
                            }
                            event.key == Key.DirectionDown && event.type == KeyEventType.KeyUp -> true
                            else -> false
                        }
                    }
                    .focusProperties {
                        left = previousRequester ?: requester
                        right = nextRequester ?: requester
                        up = upRequester
                        down = downRequester
                    },
                onFocused = { onContentFocused(requester) },
                onClick = { onDensityChange(option) },
            )
        }
    }
}

@Composable
private fun TvSearchAdvancedFilterDrawer(
    availableGenres: List<Pair<Int, String>>,
    availableYears: List<Int>,
    selectedGenreIds: Set<Int>,
    selectedStudioIds: Set<Int>,
    selectedYear: Int?,
    selectedMinRating: Double?,
    selectedMinImdbVotes: Int?,
    selectedRuntimeFilter: TvSearchRuntimeFilter?,
    selectedLanguageFilter: TvSearchLanguageFilter?,
    selectedAvailabilityFilter: TvSearchAvailabilityFilter?,
    selectedSort: TvSearchSort,
    activeFilterCount: Int,
    closeFiltersRequester: FocusRequester,
    clearFiltersRequester: FocusRequester,
    firstFilterRequester: FocusRequester,
    onToggleGenre: (Int) -> Unit,
    onToggleStudio: (Int) -> Unit,
    onSelectYear: (Int) -> Unit,
    onSelectRating: (Double) -> Unit,
    onSelectMinImdbVotes: (Int?) -> Unit,
    onSelectSort: (TvSearchSort) -> Unit,
    onSelectRuntime: (TvSearchRuntimeFilter?) -> Unit,
    onSelectLanguage: (TvSearchLanguageFilter?) -> Unit,
    onSelectAvailability: (TvSearchAvailabilityFilter?) -> Unit,
    onClearAll: () -> Unit,
    onClose: () -> Unit,
    onContentFocused: (FocusRequester) -> Unit,
    modifier: Modifier = Modifier,
) {
    val drawerScrollState = rememberScrollState()
    val ratingFirstRequester = remember { FocusRequester() }
    val sortingFirstRequester = remember { FocusRequester() }
    val votesFirstRequester = remember { FocusRequester() }
    val runtimeFirstRequester = remember { FocusRequester() }
    val languageFirstRequester = remember { FocusRequester() }
    val availabilityFirstRequester = remember { FocusRequester() }
    // Results are allowed to update while the drawer is open, but its controls
    // must not reorder or disappear underneath the user's focus.
    val stableDrawerGenres = remember { availableGenres }
    val stableDrawerYears = remember { availableYears }
    val focusManager = LocalFocusManager.current
    val focusScope = rememberCoroutineScope()
    var retainedFocusRequester by remember { mutableStateOf<FocusRequester?>(null) }
    var drawerHadFocus by remember { mutableStateOf(false) }

    fun retainFocus(requester: FocusRequester) {
        retainedFocusRequester = requester
        onContentFocused(requester)
        focusScope.launch {
            repeat(4) { attempt ->
                if (attempt == 0) kotlinx.coroutines.yield() else delay(36)
                runCatching { requester.requestFocus() }
            }
        }
    }

    // Search/result updates can recompose the content behind this drawer after
    // a filter click. Reassert the clicked chip after the new filter state is
    // committed so focus never escapes the modal.
    LaunchedEffect(
        selectedGenreIds,
        selectedStudioIds,
        selectedYear,
        selectedMinRating,
        selectedMinImdbVotes,
        selectedRuntimeFilter,
        selectedLanguageFilter,
        selectedAvailabilityFilter,
        selectedSort,
    ) {
        val requester = retainedFocusRequester ?: return@LaunchedEffect
        repeat(3) { attempt ->
            if (attempt == 0) kotlinx.coroutines.yield() else delay(48)
            runCatching { requester.requestFocus() }
        }
    }

    LaunchedEffect(Unit) {
        // The drawer can be composed while the underlying results/grid is also
        // settling. A single early request is unreliable on Fire TV, so keep
        // asserting the entry target during that short composition window.
        focusManager.clearFocus(force = true)
        repeat(8) { attempt ->
            delay(if (attempt == 0) 40L else 35L)
            runCatching { firstFilterRequester.requestFocus() }
        }
    }

    Column(
        modifier = modifier
            .width(720.dp)
            .heightIn(max = 470.dp)
            .onFocusChanged { focusState ->
                if (focusState.hasFocus) {
                    drawerHadFocus = true
                } else if (drawerHadFocus) {
                    focusScope.launch {
                        delay(24)
                        val requester = retainedFocusRequester ?: firstFilterRequester
                        repeat(3) {
                            runCatching { requester.requestFocus() }
                            delay(32)
                        }
                    }
                }
            }
            .focusGroup()
            .clip(RoundedCornerShape(26.dp))
            .background(Charcoal.copy(alpha = 0.90f))
            .border(1.dp, Snow.copy(alpha = 0.14f), RoundedCornerShape(26.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = localizedUiText("Advanced filters"),
                    style = MaterialTheme.typography.titleMedium,
                    color = Snow,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Text(
                    text = localizedUiText(if (activeFilterCount > 0) "$activeFilterCount active filters" else "Genre, year, rating, sorting, IMDb votes, runtime, availability"),
                    style = MaterialTheme.typography.labelMedium,
                    color = Silver,
                    maxLines = 1,
                )
            }
            TvSearchChip(
                text = localizedUiText("Clear all"),
                selected = activeFilterCount > 0,
                modifier = Modifier
                    .focusRequester(clearFiltersRequester)
                    .focusProperties {
                        left = closeFiltersRequester
                        right = closeFiltersRequester
                        up = clearFiltersRequester
                        down = firstFilterRequester
                    },
                onFocused = { onContentFocused(clearFiltersRequester) },
                onClick = {
                    retainFocus(clearFiltersRequester)
                    onClearAll()
                },
            )
            TvSearchChip(
                text = localizedUiText("Close"),
                modifier = Modifier
                    .focusRequester(closeFiltersRequester)
                    .focusProperties {
                        left = clearFiltersRequester
                        right = closeFiltersRequester
                        up = closeFiltersRequester
                        down = firstFilterRequester
                    },
                onFocused = { onContentFocused(closeFiltersRequester) },
                onClick = onClose,
            )
        }
        Box {
            Column(
                modifier = Modifier
                    .heightIn(max = 378.dp)
                    .verticalScroll(drawerScrollState)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TvSearchFilterRows(
                    genres = stableDrawerGenres,
                    selectedGenreIds = selectedGenreIds,
                    onToggleGenre = onToggleGenre,
                    studios = emptyList(),
                    selectedStudioIds = selectedStudioIds,
                    onToggleStudio = onToggleStudio,
                    years = stableDrawerYears.take(14),
                    selectedYear = selectedYear,
                    onSelectYear = onSelectYear,
                    selectedMinRating = selectedMinRating,
                    onSelectRating = onSelectRating,
                    railFocusRequester = firstFilterRequester,
                    firstFilterRequester = firstFilterRequester,
                    upRequester = closeFiltersRequester,
                    resultsRequester = null,
                    lastFilterRowRequester = ratingFirstRequester,
                    bottomRequester = sortingFirstRequester,
                    onContentFocused = onContentFocused,
                    onFilterActivated = ::retainFocus,
                )
                TvSearchDrawerChoiceSection(
                    title = localizedUiText("Sort by"),
                    labels = TvSearchSort.entries.map { it.label },
                    selectedIndex = TvSearchSort.entries.indexOf(selectedSort),
                    firstRequester = sortingFirstRequester,
                    upRequester = ratingFirstRequester,
                    downRequester = votesFirstRequester,
                    onContentFocused = onContentFocused,
                    onChoiceActivated = ::retainFocus,
                    onSelectIndex = { onSelectSort(TvSearchSort.entries[it]) },
                )
                TvSearchDrawerChoiceSection(
                    title = localizedUiText("Minimum IMDb votes"),
                    labels = listOf("Default") + TV_SEARCH_IMDB_VOTE_THRESHOLDS.map { it.tvSearchCompactCount() + "+" },
                    selectedIndex = selectedMinImdbVotes?.let { TV_SEARCH_IMDB_VOTE_THRESHOLDS.indexOf(it) + 1 } ?: 0,
                    firstRequester = votesFirstRequester,
                    upRequester = sortingFirstRequester,
                    downRequester = runtimeFirstRequester,
                    onContentFocused = onContentFocused,
                    onChoiceActivated = ::retainFocus,
                    onSelectIndex = { index ->
                        onSelectMinImdbVotes(TV_SEARCH_IMDB_VOTE_THRESHOLDS.getOrNull(index - 1))
                    },
                )
                TvSearchDrawerChoiceSection(
                    title = localizedUiText("Runtime"),
                    labels = listOf("Any") + TvSearchRuntimeFilter.entries.map { it.label },
                    selectedIndex = selectedRuntimeFilter?.let { TvSearchRuntimeFilter.entries.indexOf(it) + 1 } ?: 0,
                    firstRequester = runtimeFirstRequester,
                    upRequester = votesFirstRequester,
                    downRequester = languageFirstRequester,
                    onContentFocused = onContentFocused,
                    onChoiceActivated = ::retainFocus,
                    onSelectIndex = { index ->
                        onSelectRuntime(TvSearchRuntimeFilter.entries.getOrNull(index - 1))
                    },
                )
                TvSearchDrawerChoiceSection(
                    title = localizedUiText("Language"),
                    labels = listOf("Any") + TvSearchLanguageFilter.entries.map { it.label },
                    selectedIndex = selectedLanguageFilter?.let { TvSearchLanguageFilter.entries.indexOf(it) + 1 } ?: 0,
                    firstRequester = languageFirstRequester,
                    upRequester = runtimeFirstRequester,
                    downRequester = availabilityFirstRequester,
                    onContentFocused = onContentFocused,
                    onChoiceActivated = ::retainFocus,
                    onSelectIndex = { index ->
                        onSelectLanguage(TvSearchLanguageFilter.entries.getOrNull(index - 1))
                    },
                )
                TvSearchDrawerChoiceSection(
                    title = localizedUiText("Availability"),
                    labels = listOf("Any source") + TvSearchAvailabilityFilter.entries.map { it.label },
                    selectedIndex = selectedAvailabilityFilter?.let { TvSearchAvailabilityFilter.entries.indexOf(it) + 1 } ?: 0,
                    firstRequester = availabilityFirstRequester,
                    upRequester = languageFirstRequester,
                    downRequester = closeFiltersRequester,
                    onContentFocused = onContentFocused,
                    onChoiceActivated = ::retainFocus,
                    onSelectIndex = { index ->
                        onSelectAvailability(TvSearchAvailabilityFilter.entries.getOrNull(index - 1))
                    },
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(46.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Charcoal.copy(alpha = 0.95f)),
                        ),
                    ),
            )
        }
    }
}

@Composable
private fun TvSearchDrawerChoiceSection(
    title: String,
    labels: List<String>,
    selectedIndex: Int,
    firstRequester: FocusRequester,
    upRequester: FocusRequester,
    downRequester: FocusRequester,
    onContentFocused: (FocusRequester) -> Unit,
    onChoiceActivated: (FocusRequester) -> Unit,
    onSelectIndex: (Int) -> Unit,
) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        color = Silver,
        modifier = Modifier.padding(top = 4.dp),
    )
    val chipRequesters = remember(title, labels, firstRequester) {
        labels.mapIndexed { index, _ -> if (index == 0) firstRequester else FocusRequester() }
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(count = labels.size, key = { index -> labels[index] }) { index ->
            val label = labels[index]
            val requester = chipRequesters[index]
            TvSearchChip(
                text = label,
                selected = index == selectedIndex,
                modifier = Modifier
                    .focusRequester(requester)
                    .focusProperties {
                        left = chipRequesters.getOrNull(index - 1) ?: requester
                        right = chipRequesters.getOrNull(index + 1) ?: requester
                        up = upRequester
                        down = downRequester
                    },
                onFocused = { onContentFocused(requester) },
                onClick = {
                    onChoiceActivated(requester)
                    onSelectIndex(index)
                },
            )
        }
    }
}

private data class TvSearchProviderRatingCardData(
    val provider: String,
    val value: String,
    val detail: String?,
    val iconRes: Int? = null,
)

@Composable
internal fun TvSearchSelectedPreviewV2(
    item: MediaItem?,
    history: List<WatchHistoryEntry> = emptyList(),
    availability: SourceAvailabilityRecord? = null,
    modifier: Modifier = Modifier,
    artworkLookupPending: Boolean = false,
) {
    if (item == null) return
    Column(modifier.padding(top = 4.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val artUrl = item.backdropUrl?.takeIf { it.isNotBlank() } ?: item.posterUrl?.takeIf { it.isNotBlank() }
        if (artUrl != null) {
            AsyncImage(model = artUrl, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)))
        }
        TvSearchTitleArtwork(item, artworkLookupPending)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(item.tvSearchPreviewMetadataLine(), color = Silver, style = MaterialTheme.typography.bodyMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (item.type == MediaType.MOVIE && history.isNotEmpty()) {
                Icon(Icons.Default.Check, contentDescription = localizedUiText("Watched"), tint = AmberLight,
                    modifier = Modifier.size(16.dp).testTag("search_preview_watched"))
            }
        }
        TvSearchProviderRatingCards(item)
        availability?.signals?.filter { it.kind != SourceAvailabilityKind.WATCH_HISTORY }
            ?.distinctBy { it.badge }?.take(2)?.joinToString(" · ") { it.badge }
            ?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = Silver, style = MaterialTheme.typography.labelMedium, maxLines = 2)
            }
        Text(localizedUiText(item.overview?.takeIf { it.isNotBlank() } ?: "Open details to learn more."),
            color = Silver, style = MaterialTheme.typography.bodyMedium,
            maxLines = 8, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("search_preview_summary"))
        Text(localizedUiText("OK to open details"), color = Silver, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun TvSearchTitleArtwork(item: MediaItem, artworkLookupPending: Boolean) {
    val titleHeight = with(androidx.compose.ui.platform.LocalDensity.current) {
        (MaterialTheme.typography.titleLarge.lineHeight * 2).toDp()
    }.coerceAtLeast(44.dp)
    com.torve.android.tv.components.TvTitleArtworkOrText(
        item = item,
        textStyle = MaterialTheme.typography.titleLarge,
        artworkLookupPending = artworkLookupPending,
        modifier = Modifier.fillMaxWidth().height(titleHeight).testTag("search_title_artwork"),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TvSearchProviderRatingCards(item: MediaItem, inline: Boolean = false) {
    val ratings = item.ratings.withFallbackTmdbScore(item.rating)
    val cards = buildList {
        ratings?.imdbScore?.takeIf { it.isFinite() && it > 0f && it <= 10f }?.let { score ->
            add(
                TvSearchProviderRatingCardData(
                    provider = "IMDb",
                    value = "%.1f/10".format(score),
                    detail = ratings.imdbVotes?.takeIf { it > 0 }?.let { it.tvSearchCompactCount() },
                    iconRes = R.drawable.tv_search_logo_imdb,
                ),
            )
        }
        ratings?.rottenTomatoesScore?.takeIf { it in 0..100 }?.let { score ->
            add(
                TvSearchProviderRatingCardData(
                    provider = "Rotten Tomatoes",
                    value = "$score%",
                    detail = "Critics",
                    iconRes = when {
                        score >= 75 -> R.drawable.tv_search_logo_rt_certified_fresh
                        score >= 60 -> R.drawable.tv_search_logo_rt_fresh
                        else -> R.drawable.tv_search_logo_rt_rotten
                    },
                ),
            )
        }
        ratings?.rtAudienceScore?.takeIf { it in 0..100 }?.let { score ->
            add(
                TvSearchProviderRatingCardData(
                    provider = "Audience",
                    value = "$score%",
                    detail = "Audience",
                    iconRes = if (score >= 60) {
                        R.drawable.tv_search_logo_rt_audience_fresh
                    } else {
                        R.drawable.tv_search_logo_rt_audience_rotten
                    },
                ),
            )
        }
        ratings?.tmdbScore?.takeIf { cardsScore ->
            isEmpty() && cardsScore.isFinite() && cardsScore > 0f && cardsScore <= 10f
        }?.let { score ->
            add(
                TvSearchProviderRatingCardData(
                    provider = "TMDB",
                    value = "%.1f/10".format(score),
                    detail = item.voteCount?.takeIf { it > 0 }?.let { it.tvSearchCompactCount() },
                    iconRes = R.drawable.tv_search_logo_tmdb,
                ),
            )
        }
    }
    if (inline) {
        val genres = item.genres.flatMap { it.name.tvSearchSplitGenreName() }.distinct().take(2)
        if (cards.isNotEmpty() || genres.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                cards.forEach { card ->
                    card.iconRes?.let { Image(painterResource(it), card.provider, modifier = Modifier.size(19.dp)) }
                    LiveText(card.value.removeSuffix("/10"), 14, Snow, bold = true)
                    if (cards.size == 1 && card.detail != null && card.provider in listOf("IMDb", "TMDB"))
                        LiveText(card.detail + " " + localizedUiText("votes"), 12, Silver)
                }
                if (genres.isNotEmpty()) LiveText(genres.joinToString(" · "), 12, Silver, Modifier.weight(1f))
            }
        }
        return
    }
    if (cards.isEmpty()) {
        Text(
            text = localizedUiText("No rating yet"),
            style = MaterialTheme.typography.labelMedium,
            color = Silver,
            maxLines = 1,
        )
        return
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        cards.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                row.forEach { card -> TvSearchProviderRatingCard(card, Modifier.weight(1f)) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun TvSearchProviderRatingCard(card: TvSearchProviderRatingCardData, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.heightIn(min = 28.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        card.iconRes?.let { iconRes ->
            Image(
                painter = painterResource(id = iconRes),
                contentDescription = card.provider,
                contentScale = ContentScale.Fit,
                modifier = Modifier.width(26.dp).height(23.dp),
            )
        }
        Column(
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = card.value,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, lineHeight = 14.sp),
                color = Snow,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            card.detail?.let { detail ->
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp),
                    color = Silver,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun TvSearchPreviewGenreRow(item: MediaItem) {
    val genres = item.genres
        .flatMap { it.name.tvSearchSplitGenreName() }
        .filter { it.isNotBlank() }
        .distinct()
    if (genres.isEmpty()) return
    val visibleGenres = genres.take(5)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(32.dp)
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        visibleGenres.forEach { genre ->
            TvSearchMetaBadge(genre)
        }
        if (genres.size > visibleGenres.size) {
            TvSearchMetaBadge("+${genres.size - visibleGenres.size}")
        }
    }
}

private fun String.tvSearchSplitGenreName(): List<String> =
    split(Regex("\\s+(?:&|/)\\s+"))
        .map { it.trim() }
        .filter { it.isNotBlank() }

internal fun Int.tvSearchCompactCount(): String =
    when {
        this >= 1_000_000 -> "%.1fM".format(this / 1_000_000f)
        this >= 1_000 -> "${this / 1_000}K"
        else -> toString()
    }

@Composable
private fun TvSearchSelectedPreview(
    item: MediaItem?,
    ratingPrefs: RatingDisplayPrefs,
    resultCount: Int,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Gunmetal.copy(alpha = 0.72f),
                        Charcoal.copy(alpha = 0.86f),
                        Obsidian.copy(alpha = 0.90f),
                    ),
                ),
            )
            .border(1.dp, Snow.copy(alpha = 0.13f), RoundedCornerShape(24.dp)),
    ) {
        if (item == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = localizedUiText("Explore"),
                    style = MaterialTheme.typography.headlineSmall,
                    color = Snow,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = localizedUiText("Browse trending picks, refine by mood, or ask AI for something specific."),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Silver,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = localizedUiText("$resultCount results"),
                    style = MaterialTheme.typography.labelLarge,
                    color = Amber,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            return
        }

        val artUrl = item.backdropUrl?.takeIf { it.isNotBlank() } ?: item.posterUrl?.takeIf { it.isNotBlank() }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(214.dp),
        ) {
            if (!artUrl.isNullOrBlank()) {
                AsyncImage(
                    model = artUrl,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Gunmetal.copy(alpha = 0.84f)),
                )
            }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Obsidian.copy(alpha = 0.58f),
                                Obsidian.copy(alpha = 0.94f),
                            ),
                        ),
                    ),
            )
            item.logoUrl?.takeIf { it.isNotBlank() }?.let { logo ->
                AsyncImage(
                    model = logo,
                    contentDescription = item.title,
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.BottomStart,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(14.dp)
                        .fillMaxWidth(0.72f)
                        .heightIn(min = 36.dp, max = 66.dp),
                )
            } ?: Text(
                text = item.title,
                style = MaterialTheme.typography.headlineSmall,
                color = Snow,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(14.dp),
            )
        }

        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            val meta = item.tvSearchMetadataLine()
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelLarge,
                    color = Silver,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TvSearchPreviewRatings(item)
            item.genres.takeIf { it.isNotEmpty() }?.let { genres ->
                Text(
                    text = genres.take(2).joinToString(" · ") { it.name },
                    style = MaterialTheme.typography.labelMedium,
                    color = AmberLight,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TvSearchBadgeRow(item)
            val descriptionScroll = rememberScrollState()
            Text(
                text = localizedUiText(item.overview?.takeIf { it.isNotBlank() } ?: "Focus a poster to see title details, ratings, and source context."),
                style = MaterialTheme.typography.bodyMedium,
                color = Snow.copy(alpha = 0.82f),
                modifier = Modifier
                    .heightIn(min = 70.dp, max = 126.dp)
                    .verticalScroll(descriptionScroll),
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = localizedUiText("OK for Details"),
                style = MaterialTheme.typography.labelLarge,
                color = Amber,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun TvSearchBadgeRow(item: MediaItem) {
    val badges = buildList {
        item.tvSearchPreferredRatingLabel()?.let { add(it) }
        item.runtime?.takeIf { it > 0 }?.let { add("${it}m") }
        if (item.type == MediaType.SERIES && item.seasons.isNotEmpty()) {
            add("${item.seasons.size} season${if (item.seasons.size == 1) "" else "s"}")
        }
        item.voteCount?.takeIf { it > 0 }?.let { add("${it} votes") }
    }.take(4)
    if (badges.isEmpty()) return
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(end = 8.dp),
    ) {
        items(badges, key = { it }) { label ->
            TvSearchMetaBadge(label)
        }
    }
}

@Composable
private fun TvSearchPreviewRatings(item: MediaItem) {
    val ratings = item.ratings.withFallbackTmdbScore(item.rating)
    val chips = buildList {
        ratings?.imdbScore?.takeIf { it > 0f }?.let { score ->
            val votes = ratings.imdbVotes?.takeIf { it > 0 }?.let { " · ${it / 1000}K" }.orEmpty()
            add("IMDb ${"%.1f".format(score)}$votes")
        }
        ratings?.rottenTomatoesScore?.takeIf { it in 1..100 }?.let { add("RT $it%") }
        ratings?.rtAudienceScore?.takeIf { it in 1..100 }?.let { add("Audience $it%") }
        if (isEmpty()) {
            ratings?.tmdbScore?.takeIf { it > 0f }?.let { add("TMDB ${"%.1f".format(it)}") }
        }
    }
    if (chips.isEmpty()) return
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        contentPadding = PaddingValues(end = 8.dp),
    ) {
        items(chips, key = { it }) { label ->
            TvSearchRatingBadge(label)
        }
    }
}

@Composable
private fun TvSearchRatingBadge(label: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Obsidian.copy(alpha = 0.72f))
            .border(1.dp, Amber.copy(alpha = 0.28f), RoundedCornerShape(8.dp))
            .padding(horizontal = 9.dp, vertical = 6.dp),
    ) {
        Text(
            text = localizedUiText(label),
            style = MaterialTheme.typography.labelMedium,
            color = Snow,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun TvSearchMetaBadge(label: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Obsidian.copy(alpha = 0.70f))
            .border(1.dp, Snow.copy(alpha = 0.10f), RoundedCornerShape(999.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(
            text = localizedUiText(label),
            style = MaterialTheme.typography.labelSmall,
            color = Snow.copy(alpha = 0.86f),
            maxLines = 1,
        )
    }
}

@Composable
private fun TvSearchLoadingSkeletonGrid(columns: Int = 10) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns.coerceIn(6, 12)),
        verticalArrangement = Arrangement.spacedBy(18.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 4.dp, bottom = 26.dp, start = 2.dp, end = 8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(18) {
            Box(
                modifier = Modifier
                    .aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Gunmetal.copy(alpha = 0.82f),
                                Charcoal.copy(alpha = 0.92f),
                            ),
                        ),
                    )
                    .border(1.dp, Snow.copy(alpha = 0.08f), RoundedCornerShape(16.dp)),
            )
        }
    }
}

@Composable
private fun TvSearchEmptyState(
    title: String,
    subtitle: String,
    quickTerms: List<String>,
    onQuickTerm: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Charcoal.copy(alpha = 0.54f))
            .border(1.dp, Snow.copy(alpha = 0.10f), RoundedCornerShape(24.dp))
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = Snow,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyLarge,
            color = Silver,
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(top = 4.dp),
        ) {
            items(quickTerms) { term ->
                val requester = remember(term) { FocusRequester() }
                TvSearchChip(
                    text = term,
                    modifier = Modifier.focusRequester(requester),
                    onFocused = {},
                    onClick = { onQuickTerm(term) },
                )
            }
        }
    }
}

@Composable
internal fun TvSearchRecentRow(
    searches: List<String>,
    firstFocusRequester: FocusRequester,
    upRequester: FocusRequester,
    downRequester: FocusRequester,
    onSearchSelected: (String) -> Unit,
    onContentFocused: (FocusRequester) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = localizedUiText("Recent"),
            style = MaterialTheme.typography.labelLarge,
            color = Silver,
            fontWeight = FontWeight.SemiBold,
        )
        LazyRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(start = 2.dp, end = 16.dp, top = 2.dp, bottom = 2.dp),
        ) {
            items(searches, key = { "recent-row:$it" }) { term ->
                val requester = if (term == searches.first()) {
                    firstFocusRequester
                } else {
                    remember(term) { FocusRequester() }
                }
                TvSearchChip(
                    text = term,
                    modifier = Modifier
                        .focusRequester(requester)
                        .focusProperties {
                            up = upRequester
                            down = downRequester
                        },
                    onFocused = { onContentFocused(requester) },
                    onClick = {
                        // The query removes this row; transfer focus before it leaves composition.
                        downRequester.requestFocus()
                        onContentFocused(downRequester)
                        onSearchSelected(term)
                    },
                )
            }
        }
    }
}

@Composable
private fun TvSearchExploreState(
    title: String,
    subtitle: String,
    recentSearches: List<String>,
    firstFocusRequester: FocusRequester,
    upRequester: FocusRequester,
    onContentFocused: (FocusRequester) -> Unit,
    onQuickTerm: (String) -> Unit,
) {
    val suggestions = listOf("Trending movies", "New series", "Family night", "Sci-fi worlds", "Feel-good comedy")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(
                Brush.horizontalGradient(
                    colors = listOf(
                        Charcoal.copy(alpha = 0.70f),
                        Gunmetal.copy(alpha = 0.58f),
                        Charcoal.copy(alpha = 0.64f),
                    ),
                ),
            )
            .border(1.dp, Snow.copy(alpha = 0.11f), RoundedCornerShape(26.dp))
            .padding(26.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = Snow,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyLarge,
            color = Silver,
        )
        if (recentSearches.isNotEmpty()) {
            Text(
                text = localizedUiText("Recent searches"),
                style = MaterialTheme.typography.labelLarge,
                color = Silver,
                fontWeight = FontWeight.SemiBold,
            )
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(top = 2.dp, end = 16.dp),
            ) {
                items(recentSearches, key = { "recent:$it" }) { term ->
                    val requester = if (term == recentSearches.first()) {
                        firstFocusRequester
                    } else {
                        remember(term) { FocusRequester() }
                    }
                    TvSearchChip(
                        text = term,
                        modifier = Modifier
                            .focusRequester(requester)
                            .focusProperties { up = upRequester },
                        onFocused = { onContentFocused(requester) },
                        onClick = { onQuickTerm(term) },
                    )
                }
            }
            Text(
                text = localizedUiText("Explore"),
                style = MaterialTheme.typography.labelLarge,
                color = Silver,
                fontWeight = FontWeight.SemiBold,
            )
        }
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(top = 4.dp, end = 16.dp),
        ) {
            items(suggestions, key = { "suggestion:$it" }) { term ->
                val requester = if (recentSearches.isEmpty() && term == suggestions.first()) {
                    firstFocusRequester
                } else {
                    remember(term) { FocusRequester() }
                }
                TvSearchChip(
                    text = term,
                    modifier = Modifier
                        .focusRequester(requester)
                        .focusProperties { up = upRequester },
                    onFocused = { onContentFocused(requester) },
                    onClick = { onQuickTerm(term) },
                )
            }
        }
    }
}

@Composable
private fun TvSearchChip(
    text: String,
    modifier: Modifier,
    selected: Boolean = false,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(targetValue = if (focused) 1.03f else 1f, label = "chipScale")
    Box(
        modifier = modifier
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .zIndex(if (focused) 1f else 0f)
            .scale(scale)
            .tvGlassControl(focused, selected, cornerRadius = 16.dp)
            .padding(horizontal = 13.dp, vertical = 7.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = if (focused && selected) Snow else if (selected) Amber else Snow,
        )
    }
}

@Composable
private fun TvSearchFilterRows(
    genres: List<Pair<Int, String>>,
    selectedGenreIds: Set<Int>,
    onToggleGenre: (Int) -> Unit,
    studios: List<Pair<Int, String>>,
    selectedStudioIds: Set<Int>,
    onToggleStudio: (Int) -> Unit,
    years: List<Int>,
    selectedYear: Int?,
    onSelectYear: (Int) -> Unit,
    selectedMinRating: Double?,
    onSelectRating: (Double) -> Unit,
    railFocusRequester: FocusRequester,
    firstFilterRequester: FocusRequester,
    upRequester: FocusRequester,
    resultsRequester: FocusRequester?,
    lastFilterRowRequester: FocusRequester? = null,
    bottomRequester: FocusRequester? = resultsRequester,
    onContentFocused: (FocusRequester) -> Unit,
    onFilterActivated: (FocusRequester) -> Unit = {},
) {
    val columns = 5
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val groups = remember(genres, studios, years) {
            buildList {
                if (genres.isNotEmpty()) add(TvSearchFilterGroup("genre", "Genre", genres))
                if (studios.isNotEmpty()) add(TvSearchFilterGroup("studio", "Network / Studio", studios))
                if (years.isNotEmpty()) {
                    add(TvSearchFilterGroup("year", "Year", years.map { it to tvSearchYearRangeLabel(it) }))
                }
                add(TvSearchFilterGroup("rating", "Rating", listOf(7 to "7+", 8 to "8+", 9 to "9+")))
            }
        }
        val chips = remember(groups) {
            groups.flatMap { group ->
                group.options.map { (id, label) -> TvSearchFilterChipSpec(group.key, id, label) }
            }
        }
        val visualRows = remember(groups) {
            val rows = mutableListOf<TvSearchFilterVisualRow>()
            var chipIndex = 0
            groups.forEach { group ->
                group.options.chunked(columns).forEachIndexed { chunkIndex, chunk ->
                    rows += TvSearchFilterVisualRow(
                        groupLabel = group.label.takeIf { chunkIndex == 0 },
                        chipIndices = List(chunk.size) { offset -> chipIndex + offset },
                    )
                    chipIndex += chunk.size
                }
            }
            rows
        }
        val chipKeys = remember(chips) { chips.map { "${it.groupKey}:${it.id}" } }
        val chipRequesters = remember(chipKeys, firstFilterRequester, lastFilterRowRequester) {
            List(chipKeys.size) { index ->
                when {
                    index == 0 -> firstFilterRequester
                    chips[index].groupKey == "rating" && chips.getOrNull(index - 1)?.groupKey != "rating" ->
                        lastFilterRowRequester ?: FocusRequester()
                    else -> FocusRequester()
                }
            }
        }

        visualRows.forEachIndexed { rowIndex, row ->
            row.groupLabel?.let { label ->
                Text(
                    text = localizedUiText(label),
                    style = MaterialTheme.typography.labelMedium,
                    color = Silver,
                    modifier = Modifier.padding(top = if (rowIndex == 0) 0.dp else 4.dp),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.chipIndices.forEachIndexed { columnIndex, chipIndex ->
                    val chip = chips[chipIndex]
                    val requester = chipRequesters[chipIndex]
                    val previousInRow = row.chipIndices.getOrNull(columnIndex - 1)?.let { chipRequesters[it] }
                    val nextInRow = row.chipIndices.getOrNull(columnIndex + 1)?.let { chipRequesters[it] }
                    val previousRow = visualRows.getOrNull(rowIndex - 1)
                        ?.chipIndices
                        ?.let { indices -> indices.getOrNull(columnIndex) ?: indices.lastOrNull() }
                        ?.let { chipRequesters[it] }
                    val nextRow = visualRows.getOrNull(rowIndex + 1)
                        ?.chipIndices
                        ?.let { indices -> indices.getOrNull(columnIndex) ?: indices.lastOrNull() }
                        ?.let { chipRequesters[it] }
                    val selected = when (chip.groupKey) {
                        "genre" -> chip.id in selectedGenreIds
                        "studio" -> chip.id in selectedStudioIds
                        "year" -> selectedYear == chip.id
                        "rating" -> selectedMinRating?.toInt() == chip.id
                        else -> false
                    }
                TvSearchChip(
                    text = chip.label,
                    selected = selected,
                    modifier = Modifier
                        .focusRequester(requester)
                        .focusProperties {
                            left = previousInRow ?: requester
                            right = nextInRow ?: requester
                            up = previousRow ?: upRequester
                            down = nextRow ?: bottomRequester ?: requester
                        },
                    onFocused = { onContentFocused(requester) },
                    onClick = {
                        onFilterActivated(requester)
                        when (chip.groupKey) {
                            "genre" -> onToggleGenre(chip.id)
                            "studio" -> onToggleStudio(chip.id)
                            "year" -> onSelectYear(chip.id)
                            "rating" -> onSelectRating(chip.id.toDouble())
                        }
                    },
                )
                }
            }
        }
    }
}

@Composable
internal fun TvSearchResultCard(
    item: MediaItem,
    density: TvSearchDensity,
    modifier: Modifier,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    onContextMenuRequested: ((Rect?) -> Unit)? = null,
) {
    if (fireSearch) {
        FireSearchPoster(item, density, modifier, onFocused, onClick, onContextMenuRequested)
        return
    }
    var focused by remember { mutableStateOf(false) }
    var anchorBounds by remember { mutableStateOf<Rect?>(null) }
    val scale by animateFloatAsState(targetValue = if (focused) 1.025f else 1f, label = "resultScale")
    val metadataStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = when { density.columns >= 10 -> 8.sp; density.columns >= 8 -> 9.sp; else -> 11.sp },
        lineHeight = when { density.columns >= 10 -> 10.sp; density.columns >= 8 -> 11.sp; else -> 14.sp },
        shadow = androidx.compose.ui.graphics.Shadow(Color.Black, blurRadius = 5f),
    )
    Box(
        modifier = modifier
            .semantics { contentDescription = item.title }
            .onGloballyPositioned { anchorBounds = it.boundsInWindow() }
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocused() }
            .onPreviewKeyEvent { event ->
                if (event.key != Key.Menu || onContextMenuRequested == null) false
                else {
                    if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                        onContextMenuRequested(anchorBounds)
                    }
                    true
                }
            }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .zIndex(if (focused) 1f else 0f).scale(scale)
            .border(if (focused) 2.dp else 1.dp,
                if (focused) AmberLight else Steel.copy(alpha = 0.30f), RoundedCornerShape(10.dp))
            .clip(RoundedCornerShape(10.dp)).background(Charcoal),
    ) {
        val imageUrl = item.posterUrl?.takeIf { it.isNotBlank() } ?: item.backdropUrl?.takeIf { it.isNotBlank() }
        if (imageUrl != null) AsyncImage(model = imageUrl, contentDescription = null,
            contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        val compact = density.columns >= 8
        val footer = Modifier.align(Alignment.BottomStart).fillMaxWidth()
            .testTag("search_footer:${item.id}")
            .padding(horizontal = if (compact) 3.dp else 4.dp, vertical = if (compact) 3.dp else 5.dp)
        val year: @Composable (Modifier) -> Unit = { yearModifier ->
            Text(item.year?.toString().orEmpty(), color = Snow, style = metadataStyle, maxLines = 1,
                modifier = yearModifier.testTag("search_year:${item.id}"))
        }
        val imdb: @Composable () -> Unit = {
            Row(modifier = if (compact) Modifier.fillMaxWidth() else Modifier,
                horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                val score = item.ratings?.imdbScore?.takeIf { it.isFinite() && it > 0f && it <= 10f }
                Image(painterResource(R.drawable.tv_search_logo_imdb), contentDescription = "IMDb",
                    contentScale = ContentScale.Fit, modifier = Modifier.width(if (density.columns >= 10) 13.dp else 19.dp).height(10.dp))
                Text(score?.let { "%.1f".format(java.util.Locale.US, it) } ?: "—", color = Snow, style = metadataStyle,
                    fontWeight = FontWeight.SemiBold, maxLines = 1,
                    modifier = (if (compact) Modifier.weight(1f) else Modifier).testTag("search_imdb_score:${item.id}"))
            }
        }
        if (compact) {
            Column(footer) { year(Modifier.fillMaxWidth()); imdb() }
        } else {
            Row(footer, horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                year(Modifier.weight(1f)); imdb()
            }
        }
    }
}

internal fun addTvRecentSearch(
    existing: List<String>,
    query: String,
    limit: Int = TV_SEARCH_RECENT_LIMIT,
): List<String> {
    val normalized = query.trim().replace(Regex("\\s+"), " ")
    if (normalized.length < 2 || limit <= 0) return existing.take(limit.coerceAtLeast(0))
    return buildList {
        add(normalized)
        existing.forEach { item ->
            val cleaned = item.trim().replace(Regex("\\s+"), " ")
            if (cleaned.length >= 2 && none { it.equals(cleaned, ignoreCase = true) }) {
                add(cleaned)
            }
        }
    }.take(limit)
}

internal fun encodeTvRecentSearches(searches: List<String>): String =
    Json.encodeToString(searches)

internal fun decodeTvRecentSearches(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return emptyList()
    val decoded = runCatching { Json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
    return decoded.asReversed().fold(emptyList()) { accumulated, item ->
        addTvRecentSearch(accumulated, item, TV_SEARCH_RECENT_LIMIT)
    }
}

internal fun MediaItem.tvSearchStableKey(): String {
    // `id` belongs to the result row and survives metadata/rating hydration.
    // tmdbId/imdbId can appear later; using them first changes the LazyGrid key,
    // destroys the focused node, and lets the navigation rail steal focus.
    val sourceId = id.trim().takeIf { it.isNotEmpty() }
    val sourceTmdbId = sourceId?.extractTmdbIdOrNull()
    val sourceImdbId = sourceId?.extractImdbIdOrNull()
    val imdb = imdbId?.takeIf { it.isNotBlank() }
    return when {
        sourceTmdbId != null -> "${type.name}:tmdb:$sourceTmdbId"
        sourceImdbId != null -> "${type.name}:imdb:${sourceImdbId.lowercase()}"
        sourceId != null -> "${type.name}:id:${sourceId.lowercase()}"
        tmdbId != null -> "${type.name}:tmdb:$tmdbId"
        imdb != null -> "${type.name}:imdb:${imdb.lowercase()}"
        else -> "${type.name}:title:${title.tvSearchNormalizeTitle()}:${year ?: 0}"
    }
}

private fun tvSearchLoadStateKey(
    query: String,
    searchMode: SearchMode,
    filterType: String?,
    selectedGenreIds: Set<Int>,
    selectedStudioIds: Set<Int>,
    selectedYear: Int?,
    selectedMinRating: Double?,
    selectedMinImdbVotes: Int?,
    selectedRuntimeFilter: TvSearchRuntimeFilter?,
    selectedLanguageFilter: TvSearchLanguageFilter?,
    selectedAvailabilityFilter: TvSearchAvailabilityFilter?,
): String = listOf(
    "mode=${searchMode.name}",
    "query=${query.trim().lowercase()}",
    "type=${filterType ?: "all"}",
    "genres=${selectedGenreIds.sorted().joinToString(",")}",
    "studios=${selectedStudioIds.sorted().joinToString(",")}",
    "year=${selectedYear ?: "-"}",
    "rating=${selectedMinRating ?: "-"}",
    "imdbVotes=${selectedMinImdbVotes ?: "-"}",
    "runtime=${selectedRuntimeFilter?.name ?: "-"}",
    "language=${selectedLanguageFilter?.name ?: "-"}",
    "availability=${selectedAvailabilityFilter?.name ?: "-"}",
).joinToString("|")

private fun tvSearchEffectiveQuery(
    query: String,
    availabilityFilter: TvSearchAvailabilityFilter?,
): String {
    return query.trim()
}

private fun List<MediaItem>.needsTvSearchRatingEnrichment(): Boolean =
    any { item -> item.needsExternalRatingEnrichment() }

internal fun MediaItem.needsTvSearchPrimaryRatingEnrichment(): Boolean =
    hasExternalRatingLookupIdentity() &&
        (ratings?.imdbScore == null || ratings?.rottenTomatoesScore == null)

private fun tvSearchRatingsChanged(
    before: List<MediaItem>,
    after: List<MediaItem>,
): Boolean {
    if (before.size != after.size) return true
    return before.zip(after).any { (left, right) ->
        left.tmdbId != right.tmdbId ||
            left.imdbId != right.imdbId ||
            left.ratings != right.ratings
    }
}

private fun String.tvSearchNormalizeTitle(): String =
    lowercase()
        .replace(Regex("[^a-z0-9]+"), "")
        .trim()

private fun MediaItem.tvSearchMetadataLine(): String {
    val parts = buildList {
        year?.let { add(it.toString()) }
        add(if (type == MediaType.SERIES) "Series" else "Movie")
        runtime?.takeIf { it > 0 }?.let { add("${it}m") }
        if (type == MediaType.SERIES && seasons.isNotEmpty()) {
            add("${seasons.size} season${if (seasons.size == 1) "" else "s"}")
        }
        voteCount?.takeIf { it > 0 }?.let { add("$it votes") }
    }
    return parts.joinToString(" · ")
}

private fun MediaItem.tvSearchPreviewMetadataLine(): String {
    val parts = buildList {
        year?.let { add(it.toString()) }
        add(if (type == MediaType.SERIES) "TV Series" else "Movie")
        runtime?.takeIf { it > 0 }?.let { add("${it}m") }
        if (type == MediaType.SERIES && seasons.isNotEmpty()) {
            add("${seasons.size} season${if (seasons.size == 1) "" else "s"}")
        }
        if (adult == true) add("18+")
    }
    return parts.joinToString(" · ")
}

private fun MediaItem.tvSearchShortMetadata(): String {
    val parts = buildList {
        year?.let { add(it.toString()) }
        add(if (type == MediaType.SERIES) "Series" else "Movie")
        tvSearchPreferredRatingLabel()?.let { add(it) }
    }
    return parts.joinToString(" · ")
}

private fun MediaItem.tvSearchPreferredRatingLabel(): String? {
    ratings?.imdbScore?.takeIf { it > 0f }?.let { score ->
        return "IMDb ${"%.1f".format(score)}"
    }
    ratings?.rottenTomatoesScore?.takeIf { it in 1..100 }?.let { score ->
        return "RT $score%"
    }
    return null
}

internal fun mergeTvSearchDuplicate(primary: MediaItem, other: MediaItem): MediaItem =
    primary.copy(
        tmdbId = primary.tmdbId ?: other.tmdbId,
        imdbId = primary.imdbId ?: other.imdbId,
        year = primary.year ?: other.year,
        overview = primary.overview ?: other.overview,
        posterUrl = primary.posterUrl?.takeIf { it.isNotBlank() }
            ?: other.posterUrl?.takeIf { it.isNotBlank() },
        backdropUrl = primary.backdropUrl?.takeIf { it.isNotBlank() }
            ?: other.backdropUrl?.takeIf { it.isNotBlank() },
        logoUrl = primary.logoUrl?.takeIf { it.isNotBlank() }
            ?: other.logoUrl?.takeIf { it.isNotBlank() },
        rating = primary.rating ?: other.rating,
        voteCount = primary.voteCount ?: other.voteCount,
        runtime = primary.runtime ?: other.runtime,
        genres = primary.genres.ifEmpty { other.genres },
        genreIds = primary.genreIds.ifEmpty { other.genreIds },
        studios = primary.studios.ifEmpty { other.studios },
        seasons = primary.seasons.ifEmpty { other.seasons },
        ratings = primary.ratings ?: other.ratings,
        popularity = primary.popularity ?: other.popularity,
    )

/** A late ratings response may carry an older item that predates its title artwork. */
internal fun mergeTvSearchEnrichment(current: MediaItem, enriched: MediaItem): MediaItem =
    mergeTvSearchDuplicate(current, enriched).copy(ratings = enriched.ratings?.let { fresh ->
        fresh.copy(imdbScore = fresh.imdbScore ?: current.ratings?.imdbScore,
            imdbVotes = fresh.imdbVotes ?: current.ratings?.imdbVotes,
            rottenTomatoesScore = fresh.rottenTomatoesScore ?: current.ratings?.rottenTomatoesScore)
    } ?: current.ratings)

internal fun tvSearchNeighbours(visible: List<MediaItem>, focusedKey: String): List<MediaItem> {
    val index = visible.indexOfFirst { it.tvSearchStableKey() == focusedKey }
    if (index < 0) return emptyList()
    return listOfNotNull(visible.getOrNull(index + 1), visible.getOrNull(index - 1))
}

private fun List<MediaItem>.dedupeTvSearchResults(): List<MediaItem> {
    val byKey = LinkedHashMap<String, MediaItem>()
    for (item in this) {
        val key = item.tvSearchStableKey()
        val existing = byKey[key]
        byKey[key] = if (existing == null) item else mergeTvSearchDuplicate(existing, item)
    }
    return byKey.values.toList()
}

internal fun stableTvSearchProjection(
    existing: List<MediaItem>,
    available: List<MediaItem>,
    limit: Int,
): List<MediaItem> {
    val availableByKey = available.associateByTo(LinkedHashMap()) { it.tvSearchStableKey() }
    val retained = existing.mapNotNull { item ->
        availableByKey.remove(item.tvSearchStableKey())
    }
    return (retained + availableByKey.values).take(limit)
}

internal fun KeywordSearchResult.toTvAiSearchPagingPlan(query: String): TvAiSearchPagingPlan =
    TvAiSearchPagingPlan(
        query = query.trim(),
        title = title,
        mediaType = mediaType?.takeIf { it == "movie" || it == "tv" } ?: "both",
        sortBy = sortBy,
        genreIds = genreIds.toSet(),
        keywordIds = keywordIds.toSet(),
        yearFrom = yearFrom,
        yearTo = yearTo,
        minRating = minRating,
        personId = personId.takeIf { mode == "person_filtered" },
        isDirector = isDirector,
        requestedResultCount = requestedResultCount,
    )

private suspend fun MetadataRepository.loadTvAiSearchPage(
    plan: TvAiSearchPagingPlan,
    filterType: String?,
    selectedGenreIds: Set<Int>,
    selectedStudioIds: Set<Int>,
    selectedYear: Int?,
    runtimeFilter: TvSearchRuntimeFilter?,
    languageFilter: TvSearchLanguageFilter?,
    availabilityFilter: TvSearchAvailabilityFilter?,
    regionCode: String,
    page: Int,
): TvSearchCandidatePage {
    val request = plan.pageRequest(
        page = page,
        filterType = filterType,
        selectedGenreIds = selectedGenreIds,
        selectedStudioIds = selectedStudioIds,
        selectedYearFrom = selectedYear.tvSearchYearFromForApi(),
        selectedYearTo = selectedYear.tvSearchYearToForApi(),
        runtimeGte = runtimeFilter?.minMinutes,
        runtimeLte = runtimeFilter?.maxMinutes,
        originalLanguage = languageFilter?.code,
        withWatchProviders = tvSearchWatchProvidersFor(availabilityFilter),
        regionCode = regionCode,
    )
    if (request.hasEmptyYearRange ||
        (plan.requestedResultCount != null && plan.mediaType != "both" && request.type != plan.mediaType)
    ) {
        return TvSearchCandidatePage(emptyList(), request.page, request.page)
    }
    suspend fun fetch(type: String) = discover(
        type = type,
        page = request.page,
        sortBy = request.sortBy,
        withGenres = request.withGenres,
        withKeywords = request.withKeywords,
        minRating = request.minRating,
        year = request.yearFrom,
        yearTo = request.yearTo,
        runtimeGte = request.runtimeGte,
        runtimeLte = request.runtimeLte,
        originalLanguage = request.originalLanguage,
        withWatchProviders = request.withWatchProviders,
        watchRegion = request.watchRegion,
        withCompanies = request.withCompanies,
        withCast = request.withCast,
        withCrew = request.withCrew,
    )
    if (request.type == "both") {
        val (movies, shows) = coroutineScope {
            listOf(async { fetch("movie") }, async { fetch("tv") }).awaitAll()
        }
        return TvSearchCandidatePage(
            items = movies.items + shows.items,
            page = request.page,
            totalPages = maxOf(movies.totalPages, shows.totalPages),
        )
    }
    val result = fetch(request.type)
    return TvSearchCandidatePage(
        items = result.items,
        page = result.page,
        totalPages = result.totalPages,
    )
}

private suspend fun MetadataRepository.loadTvSearchBrowsePage(
    filterType: String?,
    genreIds: Set<Int>,
    year: Int?,
    minRating: Double?,
    minImdbVotes: Int?,
    runtimeFilter: TvSearchRuntimeFilter?,
    languageFilter: TvSearchLanguageFilter?,
    availabilityFilter: TvSearchAvailabilityFilter?,
    regionCode: String,
    page: Int,
): TvSearchCandidatePage {
    val types = when (filterType) {
        "movie" -> listOf("movie")
        "tv" -> listOf("tv")
        else -> listOf("movie", "tv")
    }
    val genres = genreIds.takeIf { it.isNotEmpty() }?.joinToString(",")
    val hasRatingCriteria = minRating != null || minImdbVotes != null
    val sortBy = if (hasRatingCriteria) "vote_average.desc" else "popularity.desc"
    val watchProviders = tvSearchWatchProvidersFor(availabilityFilter)
    val useTopRatedEndpoint = minRating == TV_SEARCH_TOP_RATED_FILTER &&
        genres == null && year == null && runtimeFilter == null &&
        languageFilter == null && watchProviders == null
    val pages = types.map { type ->
        if (useTopRatedEndpoint) {
            getTopRatedPaged(type, page)
        } else {
            discover(
                type = type,
                page = page,
                sortBy = sortBy,
                withGenres = genres,
                minRating = null,
                year = year.tvSearchYearFromForApi(),
                yearTo = year.tvSearchYearToForApi(),
                runtimeGte = runtimeFilter?.minMinutes,
                runtimeLte = runtimeFilter?.maxMinutes,
                originalLanguage = languageFilter?.code,
                withWatchProviders = watchProviders,
                watchRegion = watchProviders?.let { regionCode },
            )
        }
    }
    return TvSearchCandidatePage(
        items = pages.flatMap { it.items }.dedupeTvSearchResults(),
        page = page,
        totalPages = pages.maxOfOrNull { it.totalPages } ?: page,
    )
}

private suspend fun MetadataRepository.loadTvSearchBrowseResults(
    filterType: String?,
    genreIds: Set<Int>,
    year: Int?,
    minRating: Double?,
    minImdbVotes: Int?,
    runtimeFilter: TvSearchRuntimeFilter?,
    languageFilter: TvSearchLanguageFilter?,
    availabilityFilter: TvSearchAvailabilityFilter?,
    regionCode: String,
): List<MediaItem> {
    val hasRatingCriteria = minRating != null || minImdbVotes != null
    val pageRange = 1..if (hasRatingCriteria) {
        TV_SEARCH_RATING_DISCOVER_PAGE_COUNT
    } else {
        TV_SEARCH_DISCOVER_PAGE_COUNT
    }
    return pageRange
        .flatMap { page ->
            runCatching {
                loadTvSearchBrowsePage(
                    filterType = filterType,
                    genreIds = genreIds,
                    year = year,
                    minRating = minRating,
                    minImdbVotes = minImdbVotes,
                    runtimeFilter = runtimeFilter,
                    languageFilter = languageFilter,
                    availabilityFilter = availabilityFilter,
                    regionCode = regionCode,
                    page = page,
                ).items
            }.getOrDefault(emptyList())
        }
        .distinctBy { it.tvSearchStableKey() }
        .take(TV_SEARCH_MAX_RESULTS)
}

private suspend fun MetadataRepository.loadVerifiedBrowseBatch(
    ratingsEnricher: RatingsEnricher,
    apiKey: String,
    existingCandidates: List<MediaItem>,
    existingResults: List<MediaItem>,
    startPage: Int,
    targetResultCount: Int,
    filterType: String?,
    genreIds: Set<Int>,
    studioIds: Set<Int>,
    year: Int?,
    minRating: Double?,
    minImdbVotes: Int?,
    runtimeFilter: TvSearchRuntimeFilter?,
    languageFilter: TvSearchLanguageFilter?,
    availabilityFilter: TvSearchAvailabilityFilter?,
    regionCode: String,
    availabilityByTitle: Map<Pair<Int, MediaType>, SourceAvailabilityRecord>,
    resultLimit: Int = TV_SEARCH_MAX_RESULTS,
    candidatePageLoader: (suspend (Int) -> TvSearchCandidatePage)? = null,
): TvSearchVerifiedBrowseBatch {
    suspend fun loadCandidatePage(requestedPage: Int): TvSearchCandidatePage =
        candidatePageLoader?.invoke(requestedPage) ?: loadTvSearchBrowsePage(
            filterType = filterType,
            genreIds = genreIds,
            year = year,
            minRating = minRating,
            minImdbVotes = minImdbVotes,
            runtimeFilter = runtimeFilter,
            languageFilter = languageFilter,
            availabilityFilter = availabilityFilter,
            regionCode = regionCode,
            page = requestedPage,
        )

    var candidates = existingCandidates
    var verified = candidates.filterTvSearchItems(
        genreIds = genreIds,
        studioIds = studioIds,
        year = year,
        minRating = minRating,
        minImdbVotes = minImdbVotes,
        runtimeFilter = runtimeFilter,
        availabilityFilter = availabilityFilter,
        availabilityByTitle = availabilityByTitle,
    ).take(resultLimit)
    var page = startPage.coerceAtLeast(1)
    var totalPages = Int.MAX_VALUE
    var lastPageHadItems = true
    var pageLoadFailed = false
    var candidatePagesLoaded = 0
    val target = targetResultCount.coerceIn(1, resultLimit)
    var visible = stableTvSearchProjection(existingResults, verified, target)

    while (
        visible.size < target &&
        page <= totalPages &&
        candidates.size < TV_SEARCH_MAX_CANDIDATES &&
        candidatePagesLoaded < TV_SEARCH_VERIFIED_MAX_CANDIDATE_PAGES_PER_BATCH
    ) {
        val candidatePageAttempt = runCatching {
            runCatching {
                loadCandidatePage(page)
            }.getOrElse {
                delay(350)
                runCatching {
                    loadCandidatePage(page)
                }.getOrElse {
                    delay(700)
                    loadCandidatePage(page)
                }
            }
        }
        val candidatePage = candidatePageAttempt.getOrNull()
        if (candidatePage == null) {
            pageLoadFailed = true
            Log.w(
                "TvSearchPaging",
                "verified_candidate_page_failed page=$page; returning ${visible.size} partial results",
                candidatePageAttempt.exceptionOrNull(),
            )
            break
        }
        totalPages = candidatePage.totalPages
        lastPageHadItems = candidatePage.items.isNotEmpty()
        if (!lastPageHadItems) break
        candidatePagesLoaded += 1

        val cached = withContext(Dispatchers.IO) {
            ratingsEnricher.hydrateListFromCache(candidatePage.items)
        }
        val enriched = ratingsEnricher.enrichImdbList(cached, apiKey)
        candidates = (candidates + enriched)
            .dedupeTvSearchResults()
            .take(TV_SEARCH_MAX_CANDIDATES)
        verified = candidates.filterTvSearchItems(
            genreIds = genreIds,
            studioIds = studioIds,
            year = year,
            minRating = minRating,
            minImdbVotes = minImdbVotes,
            runtimeFilter = runtimeFilter,
            availabilityFilter = availabilityFilter,
            availabilityByTitle = availabilityByTitle,
        ).take(resultLimit)
        visible = stableTvSearchProjection(existingResults, verified, target)
        page = candidatePage.page + 1
    }

    val visibleKeys = visible.mapTo(mutableSetOf()) { it.tvSearchStableKey() }

    return TvSearchVerifiedBrowseBatch(
        candidates = candidates,
        results = visible,
        nextPage = page,
        totalPages = if (totalPages == Int.MAX_VALUE) page else totalPages,
        canLoadMore = !pageLoadFailed &&
            (verified.any { it.tvSearchStableKey() !in visibleKeys } ||
            (lastPageHadItems &&
                page <= totalPages &&
                candidates.size < TV_SEARCH_MAX_CANDIDATES &&
                verified.size < resultLimit)),
    )
}

private fun tvSearchWatchProvidersFor(availabilityFilter: TvSearchAvailabilityFilter?): String? =
    when (availabilityFilter) {
        TvSearchAvailabilityFilter.STREAMING -> "8|9|337|350|15|384|531|1899"
        else -> null
    }

private fun tvSearchSafeError(error: Throwable): String {
    val message = error.message.orEmpty().lowercase()
    return when {
        "gzip" in message ||
            "exhausting source" in message ||
            "unexpected end" in message ||
            "timeout" in message ||
            "failed to connect" in message -> "Couldn't load search results. Please try again."
        else -> "Search failed. Please try again."
    }
}

private fun tvSearchDefaultGenres(filterType: String?): List<Pair<Int, String>> {
    val movie = listOf(
        28 to "Action",
        12 to "Adventure",
        16 to "Animation",
        35 to "Comedy",
        80 to "Crime",
        99 to "Documentary",
        18 to "Drama",
        14 to "Fantasy",
        27 to "Horror",
        9648 to "Mystery",
        10749 to "Romance",
        878 to "Science Fiction",
        53 to "Thriller",
        37 to "Western",
    )
    val tv = listOf(
        10759 to "Action & Adventure",
        16 to "Animation",
        35 to "Comedy",
        80 to "Crime",
        99 to "Documentary",
        18 to "Drama",
        10751 to "Family",
        10762 to "Kids",
        9648 to "Mystery",
        10764 to "Reality",
        10765 to "Sci-Fi & Fantasy",
        10766 to "Soap",
        10767 to "Talk",
        10768 to "War & Politics",
    )
    return when (filterType) {
        "movie" -> movie
        "tv" -> tv
        else -> (movie + tv).distinctBy { it.first to it.second }
    }
}

private fun List<MediaItem>.availableTvSearchGenres(): List<Pair<Int, String>> =
    flatMap { item ->
        item.genres.map { it.id to it.name }
            .ifEmpty { item.genreIds.mapNotNull { id -> tvSearchGenreLabel(id)?.let { id to it } } }
    }
        .filter { it.first > 0 && it.second.isNotBlank() }
        .groupingBy { it }
        .eachCount()
        .entries
        .sortedByDescending { it.value }
        .map { it.key }

private fun List<MediaItem>.availableTvSearchStudios(): List<Pair<Int, String>> =
    flatMap { it.studios }
        .filter { it.id > 0 && it.name.isNotBlank() }
        .groupingBy { it.id to it.name }
        .eachCount()
        .entries
        .sortedByDescending { it.value }
        .map { it.key }

internal fun List<MediaItem>.sortedForTvSearch(sort: TvSearchSort): List<MediaItem> = when (sort) {
    TvSearchSort.RELEVANCE -> this
    TvSearchSort.IMDB_DESC -> sortedByDescending { it.ratings?.imdbScore ?: -1f }
    TvSearchSort.IMDB_ASC -> sortedBy { it.ratings?.imdbScore ?: Float.MAX_VALUE }
    TvSearchSort.ROTTEN_TOMATOES_DESC -> sortedByDescending { it.ratings?.rottenTomatoesScore ?: -1 }
    TvSearchSort.ROTTEN_TOMATOES_ASC -> sortedBy { it.ratings?.rottenTomatoesScore ?: Int.MAX_VALUE }
    TvSearchSort.RT_AUDIENCE_DESC -> sortedByDescending { it.ratings?.rtAudienceScore ?: -1 }
    TvSearchSort.RT_AUDIENCE_ASC -> sortedBy { it.ratings?.rtAudienceScore ?: Int.MAX_VALUE }
    TvSearchSort.TMDB_DESC -> sortedByDescending {
        it.ratings?.tmdbScore ?: it.rating?.toFloat() ?: -1f
    }
    TvSearchSort.TMDB_ASC -> sortedBy {
        it.ratings?.tmdbScore ?: it.rating?.toFloat() ?: Float.MAX_VALUE
    }
    TvSearchSort.VOTES_DESC -> sortedByDescending { it.ratings?.imdbVotes ?: -1 }
    TvSearchSort.VOTES_ASC -> sortedBy { it.ratings?.imdbVotes ?: Int.MAX_VALUE }
    TvSearchSort.POPULARITY_DESC -> sortedByDescending { it.popularity ?: -1.0 }
    TvSearchSort.POPULARITY_ASC -> sortedBy { it.popularity ?: Double.MAX_VALUE }
    TvSearchSort.TITLE_ASC -> sortedBy { it.title.lowercase() }
    TvSearchSort.TITLE_DESC -> sortedByDescending { it.title.lowercase() }
}

private fun MediaItem.tvSearchBestAvailableRating(): Double? =
    ratings?.imdbScore?.takeIf { it > 0f }?.toDouble()
        ?: ratings?.tmdbScore?.takeIf { it > 0f }?.toDouble()
        ?: rating?.takeIf { it > 0.0 }

private fun List<MediaItem>.filterTvSearchItems(
    genreIds: Set<Int>,
    studioIds: Set<Int>,
    year: Int?,
    minRating: Double?,
    minImdbVotes: Int?,
    runtimeFilter: TvSearchRuntimeFilter?,
    availabilityFilter: TvSearchAvailabilityFilter?,
    availabilityByTitle: Map<Pair<Int, MediaType>, SourceAvailabilityRecord>,
): List<MediaItem> =
    filter { item ->
            (genreIds.isEmpty() || item.genreIds.any { it in genreIds } || item.genres.any { it.id in genreIds }) &&
            (studioIds.isEmpty() || item.studios.any { it.id in studioIds }) &&
            item.matchesTvSearchYear(year) &&
            item.matchesTvSearchMinRating(minRating, minImdbVotes) &&
            item.matchesTvSearchRuntime(runtimeFilter) &&
            item.matchesTvSearchAvailability(availabilityFilter, availabilityByTitle)
        }
        .dedupeTvSearchResults()

private fun MediaItem.matchesTvSearchYear(selectedYear: Int?): Boolean {
    selectedYear ?: return true
    val itemYear = year ?: return false
    return when (selectedYear) {
        2020 -> itemYear >= 2020
        2010, 2000, 1990, 1980, 1970 -> itemYear in selectedYear..(selectedYear + 9)
        0 -> itemYear < 1970
        else -> itemYear == selectedYear
    }
}

internal fun tvSearchYearRangeLabel(start: Int): String = when (start) {
    2020 -> "2020+"
    0 -> "Before 1970"
    else -> "${start}–${start + 9}"
}

private fun Int?.tvSearchYearFromForApi(): Int? = when (this) {
    0, null -> null
    else -> this
}

private fun Int?.tvSearchYearToForApi(): Int? = when (this) {
    null, 2020 -> null
    0 -> 1969
    2010, 2000, 1990, 1980, 1970 -> this + 9
    else -> this
}

internal fun MediaItem.matchesTvSearchMinRating(minRating: Double?, minImdbVotes: Int?): Boolean {
    if (minRating == TV_SEARCH_TOP_RATED_FILTER) {
        val score = tvSearchBestAvailableRating() ?: return false
        val votes = ratings?.imdbVotes ?: voteCount ?: return false
        return score >= TV_SEARCH_TOP_RATED_MIN_SCORE && votes >= TV_SEARCH_TOP_RATED_MIN_VOTES
    }
    val imdbVotes = ratings?.imdbVotes
    val requiredVotes = minImdbVotes
    if (requiredVotes != null && (imdbVotes == null || imdbVotes < requiredVotes)) return false
    minRating ?: return true
    val imdbRating = ratings?.imdbScore?.takeIf { it > 0f }?.toDouble()
    if (minRating >= 9.0) return imdbRating?.let { it >= minRating } ?: false
    val externalRating = imdbRating
        ?: ratings?.tmdbScore?.takeIf { it > 0f }?.toDouble()
        ?: ratings?.letterboxdScore?.takeIf { it > 0f }?.times(2f)?.toDouble()
    if (externalRating != null) return externalRating >= minRating
    return minRating < 9.0 && (rating ?: 0.0) >= minRating
}

internal fun MediaItem.matchesTvSearchRuntime(filter: TvSearchRuntimeFilter?): Boolean {
    filter ?: return true
    val value = runtime ?: return false
    val min = filter.minMinutes
    val max = filter.maxMinutes
    return (min == null || value >= min) && (max == null || value <= max)
}

internal fun MediaItem.matchesTvSearchAvailability(
    filter: TvSearchAvailabilityFilter?,
    availabilityByTitle: Map<Pair<Int, MediaType>, SourceAvailabilityRecord>,
): Boolean {
    if (filter != TvSearchAvailabilityFilter.READY) return true
    val id = tmdbId ?: return false
    val record = availabilityByTitle[id to type] ?: return false
    return record.tmdbId == id && record.mediaType == type && record.isAvailable
}

private fun tvSearchGenreLabel(id: Int): String? = when (id) {
    28 -> "Action"
    12 -> "Adventure"
    16 -> "Animation"
    35 -> "Comedy"
    80 -> "Crime"
    99 -> "Documentary"
    18 -> "Drama"
    10751 -> "Family"
    14 -> "Fantasy"
    36 -> "History"
    27 -> "Horror"
    10402 -> "Music"
    9648 -> "Mystery"
    10749 -> "Romance"
    878 -> "Science Fiction"
    10770 -> "TV Movie"
    53 -> "Thriller"
    10752 -> "War"
    37 -> "Western"
    10759 -> "Action & Adventure"
    10762 -> "Kids"
    10763 -> "News"
    10764 -> "Reality"
    10765 -> "Sci-Fi & Fantasy"
    10766 -> "Soap"
    10767 -> "Talk"
    10768 -> "War & Politics"
    else -> null
}
