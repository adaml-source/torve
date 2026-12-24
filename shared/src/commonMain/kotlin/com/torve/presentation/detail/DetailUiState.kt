package com.torve.presentation.detail

import com.torve.data.addon.ParsedStream
import com.torve.data.usenet.model.UsenetCandidateStates
import com.torve.data.usenet.model.UsenetResolvedStream
import com.torve.domain.model.AvailabilityResult
import com.torve.domain.model.Episode
import com.torve.domain.model.MediaItem
import com.torve.domain.model.ResolvedStream
import com.torve.domain.model.Season
import com.torve.domain.model.StartupCandidate
import com.torve.domain.model.WatchProgress
import com.torve.domain.integrations.MediaLifecycleStatus

/** Canonical key for episode tracking — single source of truth. */
fun episodeKey(season: Int, episode: Int): String = "s${season}e${episode}"

/** Pure selection policy shared by the detail model and regression tests. */
internal fun firstUnwatchedEpisode(
    seasons: List<Season>,
    watchedEpisodes: Set<String>,
    after: Pair<Int, Int>? = null,
): Pair<Int, Int>? {
    val unwatched = seasons.asSequence()
        .filter { it.seasonNumber > 0 }
        .sortedBy { it.seasonNumber }
        .flatMap { season ->
            val episodes = season.episodes.map { it.episodeNumber }.distinct().sorted()
                .ifEmpty { (1..season.episodeCount).toList() }
            episodes.asSequence().map { season.seasonNumber to it }
        }
        .filter { (season, episode) -> episodeKey(season, episode) !in watchedEpisodes }
    return after?.let { (lastSeason, lastEpisode) ->
        unwatched.firstOrNull { (season, episode) ->
            season > lastSeason || season == lastSeason && episode > lastEpisode
        }
    } ?: unwatched.firstOrNull()
}

/**
 * UI-facing snapshot of an in-flight "preparing" session. The VM owns the
 * retry coroutine; this state is strictly what the overlay needs to paint
 * itself. Updated on each probe tick so the attempt counter advances.
 */
data class PreparingStreamState(
    /** Release title shown in the overlay header. */
    val title: String,
    /** Epoch ms at which the flow entered preparing. Drives the elapsed-time ticker. */
    val startedAt: Long,
    /** 1-indexed attempt counter — useful for diagnostics and UI progress. */
    val attempt: Int,
    /** Display name of the upstream cloud client (e.g. "TorBox"). Fallback: "Your cloud service". */
    val serviceName: String,
    /** When false, the overlay hides the Cancel action (reserved for flows we shouldn't interrupt). */
    val canCancel: Boolean = true,
)

enum class NextEpisodeMode {
    RESUME_IN_PROGRESS,
    PLAY_FIRST_UNWATCHED,
    PLAY_FROM_START,
}

/** A background availability check must never look like a user-submitted request. */
enum class MediaLifecycleOperation {
    CHECK_AVAILABILITY,
    REQUEST,
    RETRY,
    REMOVE,
}

data class NextEpisodeInfo(
    val season: Int,
    val episode: Int,
    val title: String? = null,
    val progressPercent: Float? = null,
    val mode: NextEpisodeMode,
) {
    val label: String
        get() = when (mode) {
            NextEpisodeMode.RESUME_IN_PROGRESS -> {
                val pct = progressPercent?.let { " (${(it * 100).toInt()}%)" } ?: ""
                "Resume S${season} E${episode}$pct"
            }
            NextEpisodeMode.PLAY_FIRST_UNWATCHED -> "Play S${season} E${episode}"
            NextEpisodeMode.PLAY_FROM_START -> "Play S${season} E${episode}"
        }
}

data class DetailUiState(
    val returnToPrimaryRequestId: Int = 0,
    val hideUnwatchedSpoilers: Boolean = false,
    val isLoading: Boolean = true,
    val mediaItem: MediaItem? = null,
    val similar: List<MediaItem> = emptyList(),
    val isLoadingSimilar: Boolean = false,
    val similarError: String? = null,
    val availability: AvailabilityResult? = null,
    val isLoadingAvailability: Boolean = false,
    val availabilityError: String? = null,
    val error: String? = null,
    // Streams
    val streams: List<ParsedStream> = emptyList(),
    val sourceStatistics: List<com.torve.domain.model.ProviderSourceStat> = emptyList(),
    val startupCandidates: List<StartupCandidate> = emptyList(),
    val isLoadingStreams: Boolean = false,
    val isLoadingMoreSources: Boolean = false,
    val isInspectingSourceLanguages: Boolean = false,
    val streamsError: String? = null,
    val streamsErrorHint: String? = null,
    val streamFilterHiddenCount: Int = 0,
    val playbackStartupStatus: PlaybackStartupStatus = PlaybackStartupStatus(),
    // Resolved playback URL
    val resolvedStream: ResolvedStream? = null,
    val isResolving: Boolean = false,
    val resolveError: String? = null,
    /**
     * Non-null while an addon-hosted stream is waiting on its upstream
     * cloud download client (Panda's 504 nzb_not_ready). The VM owns a
     * retry loop that re-probes every 15s; [PreparingStreamState.attempt]
     * increments with each cycle. When the probe flips to Ready the VM
     * clears this and sets [resolvedStream], which triggers player launch.
     * While this is non-null, [resolveError] stays null — the stream is
     * not broken, just not ready.
     */
    val preparing: PreparingStreamState? = null,
    // Watch progress
    val watchProgress: WatchProgress? = null,
    // Stream picker visibility
    val showStreamPicker: Boolean = false,
    // Watched status
    val isMarkedWatched: Boolean = false,
    // Trakt user rating (1..10)
    val userRating: Int? = null,
    // Season/Episode details
    val selectedSeason: Int = 1,
    val seasonDetail: Season? = null,
    val isLoadingSeasonDetail: Boolean = false,
    val seasonDetailError: String? = null,
    // Episode tracking: keys like "s1e1", "s1e2", etc.
    val watchedEpisodes: Set<String> = emptySet(),
    val isUpdatingEpisodeHistory: Boolean = false,
    val episodeHistoryError: String? = null,
    val isInLibrary: Boolean = false,
    // Seerr -> Sonarr/Radarr permanent-library lifecycle. Kept separate from
    // stream availability because the user can Play now while this progresses.
    val mediaLifecycleStatus: MediaLifecycleStatus? = null,
    val isLoadingMediaLifecycle: Boolean = false,
    val mediaLifecycleOperation: MediaLifecycleOperation = MediaLifecycleOperation.CHECK_AVAILABILITY,
    val mediaLifecycleError: String? = null,
    val mediaLifecycleMessage: String? = null,
    // Track what we're fetching streams for (for download labeling)
    val streamContextSeason: Int? = null,
    val streamContextEpisode: Int? = null,
    // Next episode resolution — drives play button label and action
    val nextEpisode: NextEpisodeInfo? = null,
    // Auto-play
    val autoPlayStream: ParsedStream? = null,
    val autoPlayMessage: String? = null,
    val fallbackAttempt: Int = 0,
    val autoPlayFailed: Boolean = false,
    val kodiSendResult: String? = null,
    /**
     * Sidecar map of Usenet-candidate UI state, keyed by backend
     * candidate id. The source sheet reads this alongside [streams] to
     * render the simplified Ready / Preparing / Unavailable pill for
     * rows that come from the NzbDAV resolver.
     *
     * Empty map ⇒ no Usenet candidates active for this title (default).
     */
    val usenetCandidates: UsenetCandidateStates = emptyMap(),
    /**
     * Non-null when a Usenet `/resolve` call returned `ready` and the UI
     * should launch playback immediately. The UI layer reads the opaque
     * handoff URL and calls the existing `onPlayClick(url, …)`
     * entrypoint byte-for-byte, then calls back into the VM to clear
     * this field. The handoff URL is self-authenticating under the live
     * contract — no headers, no extra staging needed.
     *
     * Cleared via [DetailViewModel.consumeUsenetPlaybackIntent].
     */
    val usenetPlaybackIntent: UsenetResolvedStream? = null,
) {
    /** Use the same watched verdict as the playback session, including verified seeks. */
    val movieResumeFraction: Float?
        get() = watchProgress?.takeIf {
            mediaItem?.type == com.torve.domain.model.MediaType.MOVIE && it.mediaId == mediaItem.id &&
                it.mediaType == mediaItem.type && primaryPlaybackTarget.isResume
        }?.progressPercent

    /**
     * Play button label — derived from nextEpisode for TV shows, static for
     * movies. When the user paused mid-playback (including on another device
     * and resolved via WatchStateRemoteSource), the label includes the actual
     * timestamp so the user knows where they'll resume, not just that they'll
     * resume.
     */
    val primaryPlayLabel: String
        get() = when {
            mediaItem?.type == com.torve.domain.model.MediaType.SERIES && nextEpisode != null -> nextEpisode.label
            watchProgress != null && watchProgress.progressPercent > 0.02f && !watchProgress.isWatched() -> {
                val stamp = formatHms(watchProgress.positionMs)
                if (stamp != null) "Resume from $stamp" else "Resume"
            }
            else -> "Play"
    }
}

/** Terminal preparation failures must release every blocking playback flag. */
internal fun DetailUiState.withPreparingFailure(reason: String): DetailUiState = copy(
    preparing = null,
    isResolving = false,
    autoPlayMessage = null,
    showStreamPicker = streams.isNotEmpty(),
    resolveError = reason,
)

/** Cancel also invalidates a ready handoff that the UI has not consumed yet. */
internal fun DetailUiState.withSourceLookupCancelled(): DetailUiState = copy(
    preparing = null,
    isLoadingStreams = false,
    isLoadingMoreSources = false,
    isResolving = false,
    resolvedStream = null,
    usenetPlaybackIntent = null,
    autoPlayMessage = null,
    streamsError = null,
    streamsErrorHint = null,
    resolveError = null,
    showStreamPicker = streams.isNotEmpty(),
)

/**
 * Format a position in milliseconds as `h:mm:ss` (or `m:ss` when under an
 * hour). Returns null for zero/negative inputs so the caller can fall back
 * to the plain "Resume" label.
 */
private fun formatHms(positionMs: Long): String? {
    if (positionMs <= 0L) return null
    val totalSeconds = positionMs / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0) {
        "${hours}:${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
    } else {
        "${minutes}:${seconds.toString().padStart(2, '0')}"
    }
}

/** Leaving a detail route must not carry an open picker or a ready playback intent into its next appearance. */
internal fun DetailUiState.withSourcePresentationClosed(): DetailUiState = withSourceLookupCancelled().copy(
    showStreamPicker = false, streams = emptyList(), sourceStatistics = emptyList(), startupCandidates = emptyList(),
    streamFilterHiddenCount = 0, autoPlayStream = null, autoPlayFailed = false,
    usenetCandidates = emptyMap(), isInspectingSourceLanguages = false,
)
