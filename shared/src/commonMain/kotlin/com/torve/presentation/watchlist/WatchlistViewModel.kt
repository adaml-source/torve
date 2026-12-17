package com.torve.presentation.watchlist

import com.torve.data.contentpolicy.ContentPolicyCacheInvalidationCoordinator
import com.torve.data.contentpolicy.ContentPolicyRepository
import com.torve.domain.model.ContentAccessContext
import com.torve.domain.model.ContentPolicyState
import com.torve.domain.model.ContentSourceType
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.model.WatchlistItem
import com.torve.domain.model.extractTmdbIdFromMediaId
import com.torve.domain.repository.PreferencesRepository
import com.torve.domain.repository.WatchlistRepository
import com.torve.domain.repository.WatchlistMutationResult
import com.torve.platform.torveVerboseLog
import com.torve.presentation.contentpolicy.ContentPolicyFilter
import com.torve.util.ioDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.Clock

class WatchlistViewModel(
    private val watchlistRepo: WatchlistRepository,
    private val prefsRepo: PreferencesRepository,
    private val contentPolicyRepository: ContentPolicyRepository? = null,
    private val contentPolicyFilter: ContentPolicyFilter = ContentPolicyFilter(),
    invalidationCoordinator: ContentPolicyCacheInvalidationCoordinator? = null,
    private val backgroundDispatcher: CoroutineDispatcher = ioDispatcher,
) {
    companion object {
        const val MESSAGE_ADDED = "Added to watchlist."
        const val MESSAGE_REMOVED = "Removed from watchlist."
        const val MESSAGE_CONNECT_TRAKT = "Connect Trakt to use Watchlist."
        const val MESSAGE_UPDATE_FAILED = "Could not update watchlist. Please try again."
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = contentPolicyFilter.profileState(WatchlistUiState())
    val state: StateFlow<WatchlistUiState> = _state.asStateFlow()
    private var loadJob: Job? = null
    // Keep an older local read from replacing a newly confirmed change. Network
    // requests run outside this lock, and neither path holds up the UI thread.
    private val itemsMutex = Mutex()

    init {
        scope.launch(backgroundDispatcher) {
            watchlistRepo.watchlistChanges.collectLatest {
                try {
                    contentPolicyFilter.awaitProfileBoundary()
                    readWatchlist(contentPolicyFilter.profileOwnerKey(), localFirst = false)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Retain the last good list until the next refresh.
                }
            }
        }
        loadWatchlist()
        scope.launch {
            contentPolicyFilter.profileOwners().distinctUntilChanged().drop(1).collectLatest {
                loadWatchlist()
            }
        }
        if (invalidationCoordinator != null) {
            scope.launch {
                invalidationCoordinator.events.collectLatest {
                    loadWatchlist()
                }
            }
        }
    }

    /** Navigating between watchlist surfaces shouldn't restart a running Trakt import. */
    fun refreshIfIdle() {
        if (loadJob?.isActive != true) loadWatchlist()
    }

    fun loadWatchlist() {
        loadJob?.cancel()
        loadJob = scope.launch(backgroundDispatcher) {
            var owner = contentPolicyFilter.profileOwnerKey()
            try {
                // Loading before the profile boundary settles can retain an empty
                // list even though that profile already has cached Watchlist titles.
                contentPolicyFilter.awaitProfileBoundary()
                ensureActive()
                owner = contentPolicyFilter.profileOwnerKey()
                _state.update { it.copy(isLoading = it.items.isEmpty()) }
                val cached = readWatchlist(owner, localFirst = true)
                ensureActive()
                if (owner != contentPolicyFilter.profileOwnerKey()) return@launch
                torveVerboseLog { "watchlist_sync_started" }
                val syncResult = runCatching { watchlistRepo.syncFromTrakt() }
                syncResult
                    .onSuccess { torveVerboseLog { "watchlist_sync_completed" } }
                    .onFailure {
                        if (it is CancellationException) throw it
                        torveVerboseLog { "watchlist_sync_failed_showing_cache type=${it::class.simpleName}" }
                    }

                readWatchlist(owner, localFirst = false, syncFailed = syncResult.isFailure && !cached)
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                if (owner != contentPolicyFilter.profileOwnerKey()) return@launch
                val hasCachedItems = _state.value.items.isNotEmpty()
                _state.update {
                    it.copy(
                        isLoading = false,
                        error = if (hasCachedItems) null else com.torve.presentation.error.UserFacingError.WATCHLIST_FAILED.messageKey,
                    )
                }
            }
        }
    }

    private suspend fun readWatchlist(owner: String, localFirst: Boolean, syncFailed: Boolean = false): Boolean =
        itemsMutex.withLock {
            currentCoroutineContext().ensureActive()
            if (owner != contentPolicyFilter.profileOwnerKey()) return@withLock false
            val items = applyContentPolicy(watchlistRepo.getAll())
            if (localFirst) torveVerboseLog {
                if (items.isEmpty()) "watchlist_local_first_empty" else "watchlist_local_first_hit items=${items.size}"
            }
            if (localFirst && items.isEmpty()) return@withLock false
            val ids = items.mapTo(mutableSetOf()) { it.mediaId.normalizedWatchlistMediaId() }
            currentCoroutineContext().ensureActive()
            _state.update {
                if (owner != contentPolicyFilter.profileOwnerKey()) it else it.copy(
                    items = items,
                    watchlistIds = ids,
                    isLoading = false,
                    error = if (syncFailed && items.isEmpty()) {
                        com.torve.presentation.error.UserFacingError.WATCHLIST_FAILED.messageKey
                    } else null,
                )
            }
            items.isNotEmpty()
        }

    fun isInWatchlist(mediaId: String): Boolean {
        return _state.value.containsMedia(mediaId)
    }

    fun toggleWatchlist(mediaItem: MediaItem) {
        mutateWatchlist(mediaItem, remove = isInWatchlist(mediaItem.watchlistMediaId()), syncTrakt = true, syncSimkl = false)
    }

    fun addToWatchlist(mediaItem: MediaItem, syncTrakt: Boolean, syncSimkl: Boolean) {
        mutateWatchlist(mediaItem, remove = false, syncTrakt = syncTrakt, syncSimkl = syncSimkl)
    }

    private fun mutateWatchlist(mediaItem: MediaItem, remove: Boolean, syncTrakt: Boolean, syncSimkl: Boolean) {
        val owner = contentPolicyFilter.profileOwnerKey()
        val item = mediaItem.toWatchlistItem()
        val normalizedMediaId = item.mediaId
        if (_state.value.isMutatingMedia(normalizedMediaId)) return
        if (mediaItem.isContentPlaceholder || item.title.isBlank() || (item.tmdbId <= 0 && item.imdbId.isNullOrBlank())) {
            publishMutationError(normalizedMediaId, MESSAGE_UPDATE_FAILED)
            return
        }

        _state.update {
            it.copy(
                mutationState = WatchlistMutationState.Loading(normalizedMediaId),
                snackbarMessage = null,
            )
        }
        scope.launch(backgroundDispatcher) {
            if (owner != contentPolicyFilter.profileOwnerKey()) return@launch
            try {
                val result = when {
                    remove -> watchlistRepo.removeFromTraktWatchlist(normalizedMediaId)
                    syncTrakt -> watchlistRepo.addToTraktWatchlist(item)
                    else -> {
                        watchlistRepo.add(item, syncTrakt = false, syncSimkl = syncSimkl)
                        WatchlistMutationResult.Success(normalizedMediaId, true, item)
                    }
                }
                itemsMutex.withLock {
                    if (owner != contentPolicyFilter.profileOwnerKey()) return@launch
                    applyMutationResult(result)
                }
                if (syncTrakt && syncSimkl && result is WatchlistMutationResult.Success) {
                    watchlistRepo.add(item, syncTrakt = false, syncSimkl = true)
                }
            } catch (cancelled: CancellationException) {
                if (owner == contentPolicyFilter.profileOwnerKey()) _state.update {
                    if (it.isMutatingMedia(normalizedMediaId)) it.copy(mutationState = WatchlistMutationState.Idle) else it
                }
                throw cancelled
            } catch (_: Exception) {
                if (owner == contentPolicyFilter.profileOwnerKey()) publishMutationError(normalizedMediaId, MESSAGE_UPDATE_FAILED)
            }
        }
    }

    fun clearSnackbar() {
        _state.update {
            if (it.mutationState is WatchlistMutationState.Loading) it
            else it.copy(snackbarMessage = null, mutationState = WatchlistMutationState.Idle)
        }
    }

    private fun currentPolicy(): ContentPolicyState {
        return contentPolicyRepository?.state?.value ?: ContentPolicyState.unrestricted()
    }

    private fun applyContentPolicy(items: List<WatchlistItem>): List<WatchlistItem> {
        val policy = currentPolicy()
        if (!policy.enforcementEnabled && !contentPolicyFilter.hasFamilyBoundary) return items
        return items.mapNotNull { watchlistItem ->
            val mediaItem = MediaItem(
                id = watchlistItem.mediaId,
                tmdbId = watchlistItem.tmdbId,
                imdbId = watchlistItem.imdbId,
                title = watchlistItem.title,
                posterUrl = watchlistItem.posterUrl,
                backdropUrl = watchlistItem.backdropUrl,
                rating = watchlistItem.rating,
                year = watchlistItem.year,
                type = watchlistItem.mediaType,
            )
            val filtered = contentPolicyFilter.filterItems(
                policy = policy,
                context = ContentAccessContext.LIBRARY_OR_WATCHLIST,
                items = listOf(mediaItem),
                sourceType = ContentSourceType.LOCAL_LIBRARY,
            ).items.firstOrNull()
            filtered?.let {
                watchlistItem.copy(
                    title = it.title,
                    posterUrl = it.posterUrl,
                    backdropUrl = it.backdropUrl,
                )
            }
        }
    }

    private fun MediaItem.toWatchlistItem(): WatchlistItem {
        val stableTmdbId = watchlistTmdbId()
        return WatchlistItem(
            mediaId = stableTmdbId ?: id,
            mediaType = type,
            tmdbId = stableTmdbId?.toIntOrNull() ?: 0,
            imdbId = imdbId,
            title = title,
            posterUrl = posterUrl,
            backdropUrl = backdropUrl,
            rating = rating,
            year = year,
            genres = genres.joinToString(", ") { it.name },
            addedAt = Clock.System.now().toEpochMilliseconds(),
        )
    }

    private fun applyMutationResult(result: WatchlistMutationResult) {
        when (result) {
            is WatchlistMutationResult.Success -> {
                if (result.isInWatchlist) {
                    val item = result.item ?: return publishMutationError(result.mediaId, MESSAGE_UPDATE_FAILED)
                    _state.update {
                        it.copy(
                            items = listOf(item) + it.items.filter { existing ->
                                existing.mediaId.normalizedWatchlistMediaId() != result.mediaId
                            },
                            watchlistIds = it.watchlistIds + result.mediaId,
                            snackbarMessage = MESSAGE_ADDED,
                            mutationState = WatchlistMutationState.Success(result.mediaId, true),
                        )
                    }
                } else {
                    _state.update {
                        it.copy(
                            items = it.items.filter { existing ->
                                existing.mediaId.normalizedWatchlistMediaId() != result.mediaId
                            },
                            watchlistIds = it.watchlistIds - result.mediaId,
                            snackbarMessage = MESSAGE_REMOVED,
                            mutationState = WatchlistMutationState.Success(result.mediaId, false),
                        )
                    }
                }
            }
            is WatchlistMutationResult.MissingTraktConnection ->
                publishMutationError(result.mediaId, MESSAGE_CONNECT_TRAKT)
            is WatchlistMutationResult.InsufficientMetadata ->
                publishMutationError(result.mediaId, MESSAGE_UPDATE_FAILED)
            is WatchlistMutationResult.Failed ->
                publishMutationError(result.mediaId, MESSAGE_UPDATE_FAILED)
        }
    }

    private fun publishMutationError(mediaId: String, message: String) {
        _state.update {
            it.copy(
                snackbarMessage = message,
                mutationState = WatchlistMutationState.Error(mediaId, message),
            )
        }
    }
}

private fun MediaItem.watchlistTmdbId(): String? =
    tmdbId?.takeIf { it > 0 }?.toString() ?: id.extractTmdbIdFromMediaId()

internal fun MediaItem.watchlistMediaId(): String = watchlistTmdbId() ?: id
