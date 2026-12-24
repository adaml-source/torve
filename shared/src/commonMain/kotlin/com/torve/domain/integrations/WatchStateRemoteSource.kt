package com.torve.domain.integrations

import com.torve.domain.model.MediaType
import com.torve.domain.model.WatchProgress

/** Reports can refine an existing bookmark. The household ledger owns creation and deletion. */
interface WatchStateRemoteSource {
    val currentOwner: String?
    suspend fun getLatest(target: WatchStateTarget): RemoteWatchState?
}

/** Only an identified movie or episode with a known running time is suitable for handoff. */
data class WatchStateTarget private constructor(
    val owner: String,
    val mediaId: String,
    val type: MediaType,
    val season: Int?,
    val episode: Int?,
    val durationMs: Long,
) {
    companion object {
        fun from(owner: String?, progress: WatchProgress?): WatchStateTarget? {
            if (owner.isNullOrBlank() || progress == null || progress.mediaId.isBlank() || progress.durationMs <= 0) return null
            val season = progress.seasonNumber
            val episode = progress.episodeNumber
            when (progress.mediaType) {
                MediaType.MOVIE -> if (season != null || episode != null) return null
                MediaType.SERIES -> if (season == null || season < 0 || episode == null || episode < 1) return null
            }
            return WatchStateTarget(owner, progress.mediaId, progress.mediaType, season, episode, progress.durationMs)
        }
    }
}

data class RemoteWatchState(
    val target: WatchStateTarget,
    val positionMs: Long,
    val reportedAtMs: Long,
    val deviceId: String? = null,
) {
    fun matches(owner: String?, local: WatchProgress): Boolean =
        target == WatchStateTarget.from(owner, local) && positionMs in 1..local.durationMs &&
            reportedAtMs > local.updatedAt && !local.isWatched()
}
