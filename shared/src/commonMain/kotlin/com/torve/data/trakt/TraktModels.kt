package com.torve.data.trakt

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

data class TraktDeviceCode(
    val deviceCode: String,
    val userCode: String,
    val verificationUrl: String,
    val interval: Int,
    val expiresIn: Int,
)

data class TraktTokens(
    val accessToken: String,
    val refreshToken: String,
    val expiresIn: Int,
    val createdAt: Long,
)

sealed class TraktPollResult {
    data class Success(val tokens: TraktTokens) : TraktPollResult()
    data object Pending : TraktPollResult()
    data object SlowDown : TraktPollResult()
    data object Expired : TraktPollResult()
    data object AlreadyUsed : TraktPollResult()
    data object Denied : TraktPollResult()
    /**
     * The poll couldn't reach Trakt or Trakt returned a 5xx. Treated as a
     * retryable hiccup in the caller — DNS failures, timeouts, and transient
     * server errors happen during a 10-minute auth window, especially when
     * the device browser steals focus or the network shifts mid-flight.
     */
    data class TransientError(val message: String) : TraktPollResult()
    /**
     * A non-retryable failure: Trakt answered with an unknown/non-2xx status
     * that isn't one of the protocol-defined ones, or the 2xx body couldn't
     * be parsed. The auth flow stops and the user is shown the message.
     */
    data class Error(val message: String) : TraktPollResult()
}

data class TraktUser(
    val username: String,
    val name: String? = null,
    val vip: Boolean = false,
    val joined: String? = null,
    val avatar: String? = null,
)

// --- API response models ---

@Serializable
data class TraktDeviceCodeResponse(
    @SerialName("device_code") val deviceCode: String = "",
    @SerialName("user_code") val userCode: String = "",
    @SerialName("verification_url") val verificationUrl: String = "",
    val interval: Int = 5,
    @SerialName("expires_in") val expiresIn: Int = 600,
)

@Serializable
data class TraktTokenResponse(
    @SerialName("access_token") val accessToken: String = "",
    @SerialName("refresh_token") val refreshToken: String = "",
    @SerialName("expires_in") val expiresIn: Int = 0,
    @SerialName("created_at") val createdAt: Long = 0,
    @SerialName("token_type") val tokenType: String = "",
)

@Serializable
data class TraktUserResponse(
    val username: String = "",
    val name: String? = null,
    val vip: Boolean = false,
    @SerialName("joined_at") val joinedAt: String? = null,
    val images: TraktImages? = null,
)

@Serializable
data class TraktImages(
    val avatar: TraktImageSize? = null,
)

@Serializable
data class TraktImageSize(
    val full: String? = null,
)

@Serializable
data class TraktIds(
    val trakt: Int? = null,
    val slug: String? = null,
    val imdb: String? = null,
    val tmdb: Int? = null,
)

@Serializable
internal data class TraktTitleFacts(
    val ids: TraktIds,
    val released: String? = null,
    @kotlinx.serialization.SerialName("first_aired") val firstAired: String? = null,
    val status: String? = null,
    val runtime: Int? = null,
    val network: String? = null,
    val country: String? = null,
    val language: String? = null,
    val budget: Long? = null,
    val revenue: Long? = null,
)

@Serializable
data class TraktHistoryMovie(
    val ids: TraktIds,
)

@Serializable
data class TraktHistoryEpisodeEntry(
    val number: Int,
)

@Serializable
data class TraktHistorySeasonEntry(
    val number: Int,
    val episodes: List<TraktHistoryEpisodeEntry>,
)

@Serializable
data class TraktHistoryShow(
    val ids: TraktIds,
    val seasons: List<TraktHistorySeasonEntry>? = null,
)

@Serializable
data class TraktHistoryBody(
    val movies: List<TraktHistoryMovie>? = null,
    val shows: List<TraktHistoryShow>? = null,
)

@Serializable
data class TraktScrobbleBody(
    val movie: TraktScrobbleMovie? = null,
    val show: TraktScrobbleShow? = null,
    val episode: TraktScrobbleEpisode? = null,
    val progress: Double = 0.0,
)

@Serializable
data class TraktScrobbleMovie(
    val ids: TraktIds,
)

@Serializable
data class TraktScrobbleShow(
    val ids: TraktIds,
)

@Serializable
data class TraktScrobbleEpisode(
    val season: Int,
    val number: Int,
)

// Stats
data class TraktStats(
    val moviesWatched: Int = 0,
    val episodesWatched: Int = 0,
    val showsWatched: Int = 0,
    val minutesWatched: Int = 0,
)

@Serializable
data class TraktStatsResponse(
    val movies: TraktStatsMovies? = null,
    val episodes: TraktStatsEpisodes? = null,
    val shows: TraktStatsShows? = null,
)

@Serializable
data class TraktStatsMovies(
    val plays: Int = 0,
    val watched: Int = 0,
    val minutes: Int = 0,
)

@Serializable
data class TraktStatsEpisodes(
    val plays: Int = 0,
    val watched: Int = 0,
    val minutes: Int = 0,
)

@Serializable
data class TraktStatsShows(
    val watched: Int = 0,
)

// Remove from history
@Serializable
data class TraktRemoveHistoryBody(
    val movies: List<TraktHistoryMovie>? = null,
    val shows: List<TraktHistoryShow>? = null,
)

// Watchlist (reuses TraktHistoryMovie/Show for items)
@Serializable
data class TraktWatchlistBody(
    val movies: List<TraktHistoryMovie>? = null,
    val shows: List<TraktHistoryShow>? = null,
)

@Serializable
data class TraktRatingMovie(
    val rating: Int,
    val ids: TraktIds,
)

@Serializable
data class TraktRatingShow(
    val rating: Int,
    val ids: TraktIds,
)

@Serializable
data class TraktRatingsBody(
    val movies: List<TraktRatingMovie>? = null,
    val shows: List<TraktRatingShow>? = null,
)

// Watchlist GET response
@Serializable
data class TraktWatchlistItemResponse(
    val rank: Int = 0,
    val id: Long = 0,
    @SerialName("listed_at") val listedAt: String = "",
    val type: String = "",
    val movie: TraktWatchlistMediaResponse? = null,
    val show: TraktWatchlistMediaResponse? = null,
)

@Serializable
data class TraktWatchlistMediaResponse(
    val title: String = "",
    val year: Int? = null,
    val ids: TraktIds? = null,
)

// Watch history response
@Serializable
data class TraktHistoryResponse(
    val id: Long = 0,
    @SerialName("watched_at") val watchedAt: String = "",
    val action: String = "",
    val type: String = "",
    val movie: TraktWatchlistMediaResponse? = null,
    val show: TraktWatchlistMediaResponse? = null,
    val episode: TraktPlaybackEpisode? = null,
)

@Serializable
data class TraktRatingResponse(
    @SerialName("rated_at") val ratedAt: String = "",
    val rating: Int = 0,
    val type: String = "",
    val movie: TraktWatchlistMediaResponse? = null,
    val show: TraktWatchlistMediaResponse? = null,
)

// Playback progress (in-progress items)
@Serializable
data class TraktPlaybackResponse(
    val progress: Double = 0.0,
    @SerialName("paused_at") val pausedAt: String = "",
    val id: Long = 0,
    val type: String = "",
    val movie: TraktWatchlistMediaResponse? = null,
    val show: TraktWatchlistMediaResponse? = null,
    val episode: TraktPlaybackEpisode? = null,
)

@Serializable
data class TraktPlaybackEpisode(
    val season: Int = 0,
    val number: Int = 0,
    val title: String = "",
    val ids: TraktIds? = null,
)

/**
 * Response shape for `GET /sync/watched/shows?extended=progress`.
 *
 * Trakt stopped returning season progress by default in July 2026. Keep this
 * model separate from history events: history is a list of plays, while this
 * is the authoritative watched set used to rebuild episode state on a new
 * device.
 */
@Serializable
data class TraktWatchedShowResponse(
    val plays: Int = 0,
    @SerialName("last_watched_at") val lastWatchedAt: String = "",
    @SerialName("last_updated_at") val lastUpdatedAt: String = "",
    @SerialName("reset_at") val resetAt: String? = null,
    val show: TraktWatchedShowMedia? = null,
    val seasons: List<TraktWatchedSeason> = emptyList(),
)

@Serializable
data class TraktWatchedShowMedia(
    val title: String = "",
    val year: Int? = null,
    val runtime: Int? = null,
    val ids: TraktIds? = null,
)

@Serializable
data class TraktWatchedSeason(
    val number: Int = 0,
    val episodes: List<TraktWatchedEpisode> = emptyList(),
)

@Serializable
data class TraktWatchedEpisode(
    val number: Int = 0,
    val plays: Int = 0,
    @SerialName("last_watched_at") val lastWatchedAt: String = "",
)

/** A single show's watched set; an empty set is valid, a missing set is not. */
@Serializable
data class TraktShowWatchedProgress(
    val seasons: List<TraktShowProgressSeason>,
    @SerialName("last_watched_at") val lastWatchedAt: String? = null,
    @SerialName("reset_at") val resetAt: String? = null,
)

@Serializable
data class TraktShowProgressSeason(
    val number: Int,
    val episodes: List<TraktShowProgressEpisode>,
)

@Serializable
data class TraktShowProgressEpisode(
    val number: Int,
    val completed: Boolean,
    @SerialName("last_watched_at") val lastWatchedAt: String? = null,
)

// Public rating (no auth required — just trakt-api-key header)
@Serializable
data class TraktPublicRating(
    val rating: Float = 0f,
    val votes: Int = 0,
)

@Serializable
internal data class TraktExternalRatings(
    val imdb: ExternalScore? = null,
    @SerialName("rotten_tomatoes") val tomatoes: ExternalScore? = null,
) {
    @Serializable
    data class ExternalScore(val rating: Float? = null, val votes: Int? = null)

    fun scores(): com.torve.domain.model.MediaRatings? {
        val votes = imdb?.votes?.takeIf { it > 0 }
        val score = imdb?.rating?.takeIf { votes != null && it.isFinite() && it > 0f && it <= 10f }
        // Only the critic rating is the Tomatometer. Audience and Trakt scores are separate.
        val critics = tomatoes?.rating?.takeIf { it in 1f..100f && it % 1f == 0f }?.toInt()
        if (score == null && critics == null) return null
        return com.torve.domain.model.MediaRatings(imdbScore = score, imdbVotes = votes.takeIf { score != null },
            rottenTomatoesScore = critics)
    }
}

// Calendar
@Serializable
data class TraktCalendarEpisode(
    val showTitle: String,
    val season: Int,
    val episode: Int,
    val episodeTitle: String,
    val firstAired: String,
    val showTmdbId: Int? = null,
)

@Serializable
data class TraktCalendarResponse(
    @SerialName("first_aired") val firstAired: String = "",
    val episode: TraktCalendarEpisodeResponse? = null,
    val show: TraktCalendarShowResponse? = null,
)

@Serializable
data class TraktCalendarEpisodeResponse(
    val season: Int = 0,
    val number: Int = 0,
    val title: String = "",
)

@Serializable
data class TraktCalendarShowResponse(
    val title: String = "",
    val ids: TraktIds? = null,
)
