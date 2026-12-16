package com.torve.data.sourceavailability

import com.torve.domain.model.DownloadStatus
import com.torve.domain.model.MediaType
import com.torve.domain.repository.DownloadRepository
import com.torve.domain.sourceavailability.SourceAvailabilityKind
import com.torve.domain.sourceavailability.SourceAvailabilityProvider
import com.torve.domain.sourceavailability.SourceProbe
import com.torve.domain.sourceavailability.SourceAvailabilityRankBoost
import com.torve.domain.sourceavailability.SourceAvailabilitySignal

/**
 * Reports `Downloaded` when at least one row in [DownloadRepository] for
 * this tmdbId has reached [DownloadStatus.COMPLETED].
 *
 * Match strategy: TMDB-driven downloads encode their tmdbId as the
 * `mediaId` string. We tolerate `mediaId == "<tmdbId>"` and
 * `mediaId == "tmdb:<tmdbId>"`. Anything else (e.g. NZB-prefixed ids
 * like `nzb_<surface>_<hash>`) is intentionally not matched here —
 * Slice A only surfaces "I can hand this exact tmdbId to the player."
 */
class LocalDownloadSourceAvailabilityProvider(
    private val downloadRepository: DownloadRepository,
) : SourceAvailabilityProvider {

    override val kind: SourceAvailabilityKind = SourceAvailabilityKind.LOCAL_DOWNLOAD

    override suspend fun probe(tmdbId: Int, mediaType: MediaType): SourceAvailabilitySignal? =
        prepareBatch()?.invoke(tmdbId, mediaType)

    override suspend fun prepareBatch(): SourceProbe? {
        val downloads = runCatching { downloadRepository.getCompletedDownloads() }.getOrNull() ?: return null
        val completed = downloads.filter { it.status == DownloadStatus.COMPLETED }
            .mapTo(mutableSetOf()) { it.mediaId to it.mediaType }
        if (completed.isEmpty()) return null
        val signal = SourceAvailabilitySignal(kind, "Downloaded", SourceAvailabilityRankBoost.LOCAL_DOWNLOAD)
        return { id, type ->
            signal.takeIf { (id.toString() to type) in completed || ("tmdb:$id" to type) in completed }
        }
    }
}
