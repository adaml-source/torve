package com.torve.data.download

import com.torve.data.addon.StreamSelector
import com.torve.data.addon.ParsedStream
import com.torve.domain.model.DebridServiceType
import com.torve.domain.model.DeviceCodecCaps
import com.torve.domain.model.Download
import com.torve.domain.model.DownloadStatus
import com.torve.domain.model.InstalledAddon
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.model.StreamPreferences
import com.torve.domain.repository.AddonRepository
import com.torve.domain.repository.DownloadRepository
import com.torve.domain.repository.StreamRepository
import com.torve.domain.player.MediaIdentityFactory
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.Clock

data class BulkDownloadProgress(
    val isActive: Boolean = false,
    val totalEpisodes: Int = 0,
    val completedEpisodes: Int = 0,
    val currentEpisodeLabel: String = "",
    val groupId: String? = null,
)

data class EpisodeTarget(val seasonNumber: Int, val episodeNumber: Int)

class BulkDownloadManager(
    private val streamRepo: StreamRepository,
    private val streamSelector: StreamSelector,
    private val addonRepo: AddonRepository,
    private val downloadRepo: DownloadRepository,
) {
    private val _progress = MutableStateFlow(BulkDownloadProgress())
    private val batchLock = Mutex()
    val progress: StateFlow<BulkDownloadProgress> = _progress.asStateFlow()

    /**
     * Resolves and enqueues a download for each episode target sequentially.
     * Returns the list of successfully enqueued download IDs.
     */
    suspend fun enqueueBulk(
        mediaItem: MediaItem,
        episodes: List<EpisodeTarget>,
        debridProvider: DebridServiceType,
        debridApiKey: String,
        debridAccounts: Map<DebridServiceType, String>,
        preferences: StreamPreferences,
        deviceCaps: DeviceCodecCaps,
        selectedAddon: InstalledAddon? = null,
        onEnqueued: ((String) -> Unit)? = null,
    ): List<String> = batchLock.withLock {
        val groupId = "bulk_${Clock.System.now().toEpochMilliseconds()}"
        val enqueuedIds = mutableListOf<String>()
        val addons = selectedAddon?.let { listOf(it) } ?: addonRepo.getInstalledAddons()
        val imdbId = mediaItem.imdbId ?: mediaItem.id
        val existingKeys = downloadRepo.getAllDownloads()
            .filter { it.mediaId == mediaItem.id && it.status != DownloadStatus.FAILED }
            .mapNotNull { existing ->
                val seasonNumber = existing.seasonNumber ?: return@mapNotNull null
                val episodeNumber = existing.episodeNumber ?: return@mapNotNull null
                seasonNumber to episodeNumber
            }
            .toSet()

        _progress.value = BulkDownloadProgress(
            isActive = true,
            totalEpisodes = episodes.size,
            completedEpisodes = 0,
            currentEpisodeLabel = "",
            groupId = groupId,
        )

        try {
            for ((index, target) in episodes.withIndex()) {
                val label = "S${target.seasonNumber.toString().padStart(2, '0')}E${target.episodeNumber.toString().padStart(2, '0')}"
                _progress.value = _progress.value.copy(
                    completedEpisodes = index,
                    currentEpisodeLabel = label,
                )

                if ((target.seasonNumber to target.episodeNumber) in existingKeys) {
                    continue
                }

                try {
                    // 1. Fetch streams for this specific episode
                    val streams = streamRepo.fetchStreamsWithFeedback(
                        type = mediaItem.type,
                        imdbId = imdbId,
                        contentId = mediaItem.tmdbId?.let { "tmdb:$it" },
                        title = mediaItem.title,
                        season = target.seasonNumber,
                        episode = target.episodeNumber,
                        addons = addons,
                        debridAccounts = debridAccounts,
                        preferences = preferences,
                    ).streams.filter { selectedAddon == null || it.configuredNzb == null }
                    if (streams.isEmpty()) continue

                    // 2. Pick the best stream
                    val best = streamSelector.selectBestPlayableVariant(
                        streams = streams,
                        preferences = preferences,
                        deviceCaps = deviceCaps,
                    ) ?: streams.first()

                    if (selectedAddon != null) {
                        val savedId = withTimeoutOrNull(35_000L) {
                            for (candidate in listOf(best) + streams.filterNot { it == best }) {
                                val saved = try {
                                    enqueueSource(mediaItem, target, candidate, debridProvider, debridApiKey, groupId)
                                } catch (cancelled: CancellationException) { throw cancelled }
                                catch (_: Exception) { continue }
                                return@withTimeoutOrNull saved
                            }
                            null
                        }
                        savedId?.let { enqueuedIds.add(it); onEnqueued?.invoke(it) }
                        continue
                    }

                    // 3. Resolve via debrid
                    val resolved = streamRepo.resolveStream(
                        stream = best,
                        provider = debridProvider,
                        apiKey = debridApiKey,
                    )

                    // 4. Extract download URL
                    val downloadUrl = resolved.transcodeUrls?.mp4
                        ?: resolved.transcodeUrls?.hls
                        ?: resolved.url

                    // 5. Enqueue download
                    val downloadId = "${mediaItem.id}_s${target.seasonNumber}_e${target.episodeNumber}_${Clock.System.now().toEpochMilliseconds()}"
                    val download = Download(
                        id = downloadId,
                        mediaId = mediaItem.id,
                        mediaType = mediaItem.type,
                        title = "${mediaItem.title} $label",
                        posterUrl = mediaItem.posterUrl,
                        streamUrl = downloadUrl,
                        status = DownloadStatus.PENDING,
                        seasonNumber = target.seasonNumber,
                        episodeNumber = target.episodeNumber,
                        bulkGroupId = groupId,
                    )
                    downloadRepo.enqueueDownload(download)
                    enqueuedIds.add(downloadId)
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) {
                    // Per-episode error isolation — continue with remaining episodes
                }
            }
            _progress.value = _progress.value.copy(completedEpisodes = episodes.size)
        } finally {
            _progress.value = _progress.value.copy(isActive = false, currentEpisodeLabel = "")
        }

        enqueuedIds
    }

    suspend fun enqueueSource(mediaItem: MediaItem, target: EpisodeTarget?, stream: ParsedStream,
        debridProvider: DebridServiceType, debridApiKey: String, groupId: String? = null): String {
        require(mediaItem.type != MediaType.SERIES || target != null)
        val id = "source-${MediaIdentityFactory.stableHash("${mediaItem.id}|$target")}"
        downloadRepo.getDownload(id)?.takeIf { it.status != DownloadStatus.FAILED }?.let { return it.id }
        val resolved = streamRepo.resolveStream(stream, debridProvider, debridApiKey)
        val url = sequenceOf(resolved.url, resolved.transcodeUrls?.mp4).filterNotNull().firstOrNull { value ->
            val address = runCatching { Url(value) }.getOrNull() ?: return@firstOrNull false
            address.protocol.name in setOf("http", "https") &&
                !address.encodedPath.lowercase().let { it.endsWith(".m3u8") || it.endsWith(".mpd") || it.endsWith(".nzb") } &&
                !(value == resolved.url && resolved.mimeType.orEmpty().lowercase().let { "mpegurl" in it || "dash+xml" in it })
        } ?: error("This source does not provide a downloadable file.")
        return downloadRepo.enqueueDownload(Download(
            id = id, mediaId = mediaItem.id, mediaType = mediaItem.type, title = mediaItem.title,
            posterUrl = mediaItem.posterUrl, streamUrl = url,
            fileSizeBytes = resolved.fileSize.takeIf { url == resolved.url },
            seasonNumber = target?.seasonNumber, episodeNumber = target?.episodeNumber,
            bulkGroupId = groupId,
        )).id
    }

    fun buildSeasonTargets(seasonNumber: Int, episodeCount: Int): List<EpisodeTarget> {
        return (1..episodeCount).map { ep -> EpisodeTarget(seasonNumber, ep) }
    }

    fun buildAllSeasonsTargets(mediaItem: MediaItem): List<EpisodeTarget> {
        return mediaItem.seasons
            .filter { it.seasonNumber > 0 }
            .flatMap { season ->
                season.episodes.takeIf { it.isNotEmpty() }
                    ?.map { EpisodeTarget(season.seasonNumber, it.episodeNumber) }
                    ?: buildSeasonTargets(season.seasonNumber, season.episodeCount)
            }
    }
}
