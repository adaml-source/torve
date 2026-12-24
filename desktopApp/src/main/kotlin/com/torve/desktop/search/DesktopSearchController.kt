package com.torve.desktop.search

import com.torve.data.mdblist.MdbListApi
import com.torve.data.mdblist.RatingsEnricher
import com.torve.domain.integrations.IntegrationSecretKey
import com.torve.domain.integrations.IntegrationSecretStore
import com.torve.domain.integrations.MediaLifecycleRequest
import com.torve.domain.integrations.MediaLifecycleService
import com.torve.domain.integrations.MediaLifecycleState
import com.torve.domain.integrations.MediaLifecycleStatus
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.model.Season
import com.torve.domain.model.Episode
import com.torve.domain.model.withSelectedImdbRating
import com.torve.domain.repository.MetadataRepository
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// TMDB lists specials as season zero. Keep explicitly selected specials
// and resume targets, but start ordinary browsing with a regular season.
internal fun List<Season>.desktopDefaultSeason(): Season? =
    filter { it.seasonNumber > 0 }.minByOrNull { it.seasonNumber } ?: firstOrNull()

data class DesktopSearchDetailUiState(
    val selectedResult: MediaItem? = null,
    val detailItem: MediaItem? = null,
    val similarItems: List<MediaItem> = emptyList(),
    val isLoadingDetail: Boolean = false,
    val detailError: String? = null,
    val actionMessage: String? = null,
    val selectedSeasonNumber: Int? = null,
    val selectedSeason: Season? = null,
    val selectedEpisodeNumber: Int? = null,
    val isLoadingSeason: Boolean = false,
    val mediaLifecycleStatus: MediaLifecycleStatus? = null,
    val isLoadingMediaLifecycle: Boolean = false,
    val mediaLifecycleMessage: String? = null,
    val mediaLifecycleError: String? = null,
)

class DesktopSearchController(
    private val metadataRepository: MetadataRepository,
    private val ratingsEnricher: RatingsEnricher? = null,
    private val integrationSecretStore: IntegrationSecretStore? = null,
    private val mediaLifecycleService: MediaLifecycleService? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val started = AtomicBoolean(false)
    private var selectionRevision = 0L
    private var seasonRevision = 0L
    private val detailCache = object : LinkedHashMap<String, DesktopSearchDetailUiState>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, DesktopSearchDetailUiState>?): Boolean = size > 8
    }

    private val _state = MutableStateFlow(DesktopSearchDetailUiState())
    val state: StateFlow<DesktopSearchDetailUiState> = _state.asStateFlow()

    fun start() {
        started.compareAndSet(false, true)
    }

    fun dispose() {
        scope.cancel()
    }

    fun reset() {
        selectionRevision++
        seasonRevision++
        detailCache.clear()
        scope.coroutineContext.cancelChildren()
        _state.value = DesktopSearchDetailUiState()
    }

    fun onResultsChanged(results: List<MediaItem>) {
        val selectedId = _state.value.selectedResult?.id
        when {
            results.isEmpty() -> {
                _state.value = DesktopSearchDetailUiState()
            }

            selectedId == null -> {
                selectResult(results.first())
            }

            results.none { it.id == selectedId } -> {
                selectResult(results.first())
            }
        }
    }

    fun selectResult(
        item: MediaItem,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
    ) {
        val previous = _state.value
        val key = "${item.type}:${item.id}"
        previous.selectedResult?.let { old ->
            if (!previous.isLoadingDetail && previous.detailError == null) detailCache["${old.type}:${old.id}"] = previous
        }
        selectionRevision++
        seasonRevision++
        scope.coroutineContext.cancelChildren()
        val revision = selectionRevision
        detailCache[key]?.let { cached ->
            _state.value = cached.copy(selectedResult = item, detailItem = cached.detailItem?.withSelectedImdbRating(item))
            if (seasonNumber != null) {
                if (cached.selectedSeasonNumber == seasonNumber && cached.selectedSeason != null) {
                    _state.update { it.copy(selectedEpisodeNumber = episodeNumber ?: it.selectedEpisodeNumber) }
                } else selectSeason(seasonNumber, episodeNumber)
            }
            return
        }
        _state.update {
            it.copy(
                selectedResult = item,
                detailItem = item,
                isLoadingDetail = true,
                detailError = null,
                actionMessage = null,
                selectedSeasonNumber = null,
                selectedSeason = null,
                selectedEpisodeNumber = null,
                isLoadingSeason = false,
                similarItems = emptyList(),
                mediaLifecycleStatus = null,
                isLoadingMediaLifecycle = false,
                mediaLifecycleMessage = null,
                mediaLifecycleError = null,
            )
        }

        scope.launch {
            val tmdbId = item.tmdbId ?: item.id.toIntOrNull()
            if (tmdbId == null) {
                if (revision != selectionRevision || !isCurrentSelection(item)) return@launch
                _state.update {
                    it.copy(
                        detailItem = item,
                        isLoadingDetail = false,
                        detailError = "This result has no TMDB identifier yet, so richer detail could not be loaded.",
                    )
                }
                return@launch
            }

            val type = item.type.toTmdbType()
            val rawDetail = runCatching { metadataRepository.getDetail(type, tmdbId) }.getOrElse { error ->
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (revision != selectionRevision || !isCurrentSelection(item)) return@launch
                _state.update {
                    it.copy(
                        detailItem = item,
                        isLoadingDetail = false,
                        detailError = error.message ?: "Failed to load detail metadata.",
                    )
                }
                return@launch
            }

            val rawSimilar = com.torve.presentation.detail.relatedTitles(
                recommended = { metadataRepository.getRecommendations(type, tmdbId) },
                similar = { metadataRepository.getSimilar(type, tmdbId) },
            ).distinctBy { it.id }.filterNot { it.tmdbId == tmdbId }.take(20)

            // Phase 1: hydrate from local ratings cache so the user sees
            // multi-pill ratings on first paint when they're cached.
            val detail = (ratingsEnricher?.hydrateFromCache(rawDetail) ?: rawDetail).withSelectedImdbRating(item)
            val similar = ratingsEnricher?.hydrateListFromCache(rawSimilar) ?: rawSimilar
            val initialSeason = seasonNumber ?: detail.seasons.desktopDefaultSeason()?.seasonNumber

            if (revision != selectionRevision || !isCurrentSelection(item)) return@launch
            _state.update {
                it.copy(
                    detailItem = detail,
                    similarItems = similar,
                    isLoadingDetail = false,
                    detailError = null,
                    selectedSeasonNumber = initialSeason,
                    selectedSeason = null,
                    selectedEpisodeNumber = episodeNumber,
                )
            }

            // Phase 2: async enrich via MDBList/OMDB/Trakt. Until this
            // commit the desktop detail page never enriched at all -- it
            // only ever showed TMDB pills because DesktopSearchController
            // was constructed with just the metadata repo, no enricher.
            launchEnrich(detail, similar)
            loadMediaLifecycle(detail, initialSeason)
            initialSeason?.let { resolvedSeason ->
                selectSeason(
                    seasonNumber = resolvedSeason,
                    preferredEpisodeNumber = episodeNumber,
                )
            }
        }
    }

    private fun isCurrentSelection(item: MediaItem): Boolean =
        _state.value.selectedResult?.let { it.id == item.id && it.type == item.type } == true

    fun refreshSelectedDetail() {
        val current = state.value
        current.selectedResult?.let { item -> reset(); selectResult(item, current.selectedSeasonNumber, current.selectedEpisodeNumber) }
    }

    fun selectSeason(
        seasonNumber: Int,
        preferredEpisodeNumber: Int? = null,
    ) {
        val detail = _state.value.detailItem ?: return
        val tmdbId = detail.tmdbId ?: return
        val revision = ++seasonRevision
        val selection = selectionRevision
        _state.update {
            it.copy(
                selectedSeasonNumber = seasonNumber,
                selectedSeason = null,
                selectedEpisodeNumber = null,
                isLoadingSeason = true,
                detailError = null,
            )
        }
        scope.launch {
            val season = runCatching {
                metadataRepository.getSeasonDetail(tmdbId, seasonNumber)
            }.getOrElse { error ->
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (revision != seasonRevision || selection != selectionRevision) return@launch
                _state.update {
                    it.copy(
                        isLoadingSeason = false,
                        detailError = error.message ?: "Failed to load season metadata.",
                    )
                }
                return@launch
            }
            _state.update {
                if (revision != seasonRevision || selection != selectionRevision || it.detailItem?.id != detail.id) return@update it
                it.copy(
                    selectedSeasonNumber = seasonNumber,
                    selectedSeason = season,
                    selectedEpisodeNumber = preferredEpisodeNumber ?: season.episodes.firstOrNull()?.episodeNumber,
                    isLoadingSeason = false,
                )
            }
            loadMediaLifecycle(detail, seasonNumber)
        }
    }

    fun selectEpisode(
        episodeNumber: Int,
    ) {
        _state.update { it.copy(selectedEpisodeNumber = episodeNumber) }
    }

    fun clearActionMessage() {
        _state.update { it.copy(actionMessage = null) }
    }

    /** Request a permanent copy without interrupting the normal stream-now path. */
    fun requestPermanentCopy() {
        val service = mediaLifecycleService ?: return
        val item = _state.value.detailItem ?: return
        val tmdbId = item.tmdbId ?: return
        if (_state.value.isLoadingMediaLifecycle) return
        val seasons = if (item.type == MediaType.SERIES) {
            listOfNotNull(_state.value.selectedSeasonNumber)
        } else {
            emptyList()
        }
        scope.launch {
            _state.update {
                it.copy(
                    isLoadingMediaLifecycle = true,
                    mediaLifecycleMessage = null,
                    mediaLifecycleError = null,
                )
            }
            val status = runCatching {
                val current = _state.value.mediaLifecycleStatus
                val retryRequestId = current?.requestId
                if (current?.canRetry == true && retryRequestId != null) {
                    service.retry(retryRequestId)
                } else {
                    service.request(
                        MediaLifecycleRequest(
                            tmdbId = tmdbId,
                            mediaType = item.type,
                            seasons = seasons,
                        ),
                    )
                }
            }.getOrElse {
                _state.update {
                    it.copy(
                        isLoadingMediaLifecycle = false,
                        mediaLifecycleError = "Could not add this title. Check the Seerr connection in Settings and try again.",
                    )
                }
                return@launch
            }
            if (_state.value.detailItem?.id == item.id) {
                _state.update {
                    it.copy(
                        mediaLifecycleStatus = status,
                        isLoadingMediaLifecycle = false,
                        mediaLifecycleMessage = when (item.type) {
                            MediaType.MOVIE -> "Movie requested. You can stream it now while your library copy is prepared."
                            MediaType.SERIES -> "Season requested. You can keep watching while it is prepared."
                        },
                    )
                }
            }
        }
    }

    private fun loadMediaLifecycle(item: MediaItem, seasonNumber: Int?) {
        val service = mediaLifecycleService ?: return
        val tmdbId = item.tmdbId ?: return
        val seasons = if (item.type == MediaType.SERIES) listOfNotNull(seasonNumber) else emptyList()
        scope.launch {
            _state.update { current ->
                if (current.detailItem?.id == item.id) {
                    current.copy(isLoadingMediaLifecycle = true, mediaLifecycleError = null)
                } else current
            }
            val status = runCatching { service.getStatus(tmdbId, item.type, seasons) }
                .getOrElse {
                    MediaLifecycleStatus(tmdbId, item.type, MediaLifecycleState.UNKNOWN)
                }
            _state.update { current ->
                if (current.detailItem?.id == item.id &&
                    (item.type != MediaType.SERIES || current.selectedSeasonNumber == seasonNumber)
                ) {
                    current.copy(mediaLifecycleStatus = status, isLoadingMediaLifecycle = false)
                } else current
            }
        }
    }

    /**
     * Background MDBList/OMDB/Trakt enrichment for the detail item and
     * its Related rail. The phase-1 cache hydrate already happened in
     * selectResult; this fires a fresh API pass so newly-discovered
     * items get full pill coverage instead of TMDB-only.
     *
     * Best-effort: failures are swallowed, the user just keeps the
     * cache-hydrate state if the API doesn't respond.
     */
    private fun launchEnrich(detail: MediaItem, similar: List<MediaItem>) {
        val enricher = ratingsEnricher ?: return
        scope.launch {
            val apiKey = runCatching {
                integrationSecretStore?.get(IntegrationSecretKey.MDBLIST_API_KEY)
                    ?: MdbListApi.DEFAULT_API_KEY
            }.getOrDefault(MdbListApi.DEFAULT_API_KEY)

            // Detail item — single enrich. Swap into state when done so
            // the header pills update without flicker.
            launch {
                runCatching { enricher.enrichSingle(detail, apiKey) }
                    .getOrNull()
                    ?.let { enriched ->
                        // Only overwrite if the user is still on the same item.
                        if (_state.value.detailItem?.id == detail.id) {
                            _state.update { it.copy(detailItem = enriched.withSelectedImdbRating(it.selectedResult)) }
                        }
                    }
            }
            // Similar list — bulk enrich, single state update at the end.
            if (similar.isNotEmpty()) {
                launch {
                    runCatching { enricher.enrichList(similar, apiKey) }
                        .getOrNull()
                        ?.let { enriched ->
                            if (_state.value.detailItem?.id == detail.id) {
                                _state.update { it.copy(similarItems = enriched) }
                            }
                        }
                }
            }
        }
    }
}

private fun MediaType.toTmdbType(): String = when (this) {
    MediaType.MOVIE -> "movie"
    MediaType.SERIES -> "tv"
}
