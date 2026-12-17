package com.torve.android.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.model.WatchlistItem
import com.torve.presentation.watchlist.WatchlistUiState
import com.torve.presentation.watchlist.WatchlistViewModel
import org.koin.compose.koinInject

/** Home, Library and See All observe the same profile-scoped, local-first Trakt import. */
@Composable
internal fun rememberTvWatchlistState(active: Boolean = true): WatchlistUiState {
    val viewModel: WatchlistViewModel = koinInject()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val resumed = active && lifecycle == Lifecycle.State.RESUMED
    LaunchedEffect(viewModel, resumed) {
        if (resumed) viewModel.refreshIfIdle()
    }
    return viewModel.state.collectAsState().value
}

internal enum class TvWatchlistRail(val key: String, val type: MediaType?) {
    ALL("watchlist", null),
    MOVIES("watchlist_movies", MediaType.MOVIE),
    SHOWS("watchlist_tv", MediaType.SERIES);

    fun cards(items: List<WatchlistItem>): Sequence<MediaItem> = items.asSequence()
        .filter { type == null || it.mediaType == type }
        .map { it.toMediaItem() }

    companion object {
        fun fromKey(key: String): TvWatchlistRail? = when (key) {
            ALL.key -> ALL
            MOVIES.key, "watchlist_movie" -> MOVIES
            SHOWS.key, "watchlist_shows" -> SHOWS
            else -> null
        }
    }
}
