package com.torve.presentation.detail

/** Watch-history refreshes can update Watch now, but must not retarget an active source search. */
internal fun DetailUiState.sourceEpisodeAfterPreferredRefresh(
    preferred: NextEpisodeInfo,
    pinned: Pair<Int, Int>?,
): Pair<Int, Int> {
    val sourceSessionActive = showStreamPicker || isLoadingStreams || isLoadingMoreSources ||
        isResolving || preparing != null
    if (sourceSessionActive && streamContextSeason != null && streamContextEpisode != null) {
        return streamContextSeason to streamContextEpisode
    }
    return pinned?.takeUnless { (season, episode) -> episodeKey(season, episode) in watchedEpisodes }
        ?: (preferred.season to preferred.episode)
}
