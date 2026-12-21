package com.torve.data.integrations

import com.torve.data.auth.UserIdProvider
import com.torve.data.auth.checkPersonalScope
import com.torve.data.auth.withPersonalDataScope
import com.torve.data.addon.ExtensionRuntimePolicy
import com.torve.data.metadata.ExtensionMetadataRepository
import com.torve.data.profile.FamilyControls
import com.torve.domain.device.DeviceIdProvider
import com.torve.domain.model.MediaItem
import com.torve.domain.repository.MetadataRepository
import com.torve.presentation.apple.AppleCatalogueDetail
import io.ktor.client.HttpClient
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

interface ServerLibraryBrowser {
    @Throws(Exception::class)
    suspend fun connections(): List<ServerLibraryConnection>
    @Throws(Exception::class)
    suspend fun sections(provider: String, serverUrl: String): List<ServerLibrarySection>
    @Throws(Exception::class)
    suspend fun page(provider: String, serverUrl: String, section: String?, parentId: String?, offset: Int, query: ServerLibraryQuery): ServerLibraryPage?
    @Throws(Exception::class)
    suspend fun filterOptions(provider: String, serverUrl: String, section: String?, parentId: String?, type: String): ServerLibraryFilterOptions = ServerLibraryFilterOptions()
}

/** Shared library behavior for every native client; provider differences stop at this boundary. */
class ServerLibrary(
    private val plex: PlexLibraryOverlayService,
    private val jellyfin: JellyfinLibraryOverlayService,
    private val emby: EmbyLibrary,
    http: HttpClient,
    private val users: UserIdProvider,
    private val family: FamilyControls,
    private val device: DeviceIdProvider,
    private val extensions: ExtensionMetadataRepository,
    private val metadata: MetadataRepository,
    private val personalRatings: com.torve.data.trakt.repo.TraktSyncRepository,
    private val plexAccount: PlexAccountConnection? = null,
    private val ratings: com.torve.data.mdblist.RatingsEnricher? = null,
    private val ratingKeys: com.torve.domain.integrations.IntegrationSecretStore? = null,
) : ServerLibraryBrowser {
    private val rest = RestServerLibrary(http)
    private val downloadSizeProbe = ServerDownloadSizeProbe(http)
    fun allowed() = users.currentDataUserIdOrNull() != null && family.state.value.let { it.loaded && !it.needsUnlock && !it.isKids }

    @Throws(Exception::class)
    override suspend fun connections(): List<ServerLibraryConnection> = users.withPersonalDataScope {
        if (!allowed()) return@withPersonalDataScope emptyList()
        plexAccount?.refreshIfNeeded()
        savedConnections()
    }
    // A selected server is already known. Opening a title, changing tracks or
    // playing must never wait for account discovery and probes of other servers.
    private suspend fun savedConnections(): List<ServerLibraryConnection> =
        buildList {
            plex.servers().forEach { add(ServerLibraryConnection("plex", it.url, it.name)) }
            jellyfin.serverLibraryConnections().forEach { add(ServerLibraryConnection("jellyfin", it.url, it.name)) }
            emby.servers().forEach { add(ServerLibraryConnection("emby", it.url, it.name)) }
        }.distinctBy { it.key }
    private suspend fun api(provider: String, url: String): ServerLibraryApiConnection? = when (provider) {
        "jellyfin" -> jellyfin.serverLibraryConnection(url)
        "emby" -> emby.serverLibraryConnection(url)
        else -> null
    }
    private suspend fun <T> bound(provider: String, url: String,
        action: suspend (ServerLibraryConnection, ServerLibraryApiConnection?) -> T): T? = users.withPersonalDataScope {
        if (!allowed()) return@withPersonalDataScope null
        val owner = family.contentSessionKey()
        val connection = savedConnections().firstOrNull { it.provider == provider && it.url == url } ?: return@withPersonalDataScope null
        val context = if (provider == "plex") null else api(provider, url) ?: return@withPersonalDataScope null
        val plexBinding = if (provider == "plex") plex.libraryBinding(url) ?: return@withPersonalDataScope null else null
        val result = action(connection, context)
        users.checkPersonalScope()
        if (!allowed() || owner != family.contentSessionKey()) return@withPersonalDataScope null
        if (provider == "plex") {
            if (plexBinding != plex.libraryBinding(url)) return@withPersonalDataScope null
        } else if (!context!!.matches(api(provider, url))) return@withPersonalDataScope null
        result
    }

    @Throws(Exception::class)
    override suspend fun sections(provider: String, serverUrl: String): List<ServerLibrarySection> = bound(provider, serverUrl) { _, c ->
        if (provider == "plex") plex.librarySections(serverUrl).orEmpty() else rest.sections(c!!)
    }.orEmpty()

    @Throws(Exception::class)
    override suspend fun page(provider: String, serverUrl: String, section: String?, parentId: String?,
        offset: Int, query: ServerLibraryQuery): ServerLibraryPage? = bound(provider, serverUrl) { _, c ->
        val normalized = query.copy(filters = query.filters.normalized())
        val page = if (provider == "plex") plex.libraryQueryPage(section, parentId, offset, normalized, serverUrl)
            else rest.page(c!!, parentId ?: section, parentId != null, offset, normalized)
        val minimum = normalized.filters.minImdbScore
        if (page == null || minimum == null) page else {
            val seeds = page.entries.mapNotNull { it.presentation?.mediaItem }
            val key = ratingKeys?.get(com.torve.domain.integrations.IntegrationSecretKey.MDBLIST_API_KEY).orEmpty()
            val enriched = ratings?.enrichLibraryImdbList(seeds, key).orEmpty().associateBy { it.type to it.id }
            page.withImdbFilter(minimum, page.entries.map { entry ->
                val presentation = entry.presentation
                val media = presentation?.mediaItem?.let { enriched[it.type to it.id] }
                if (presentation != null && media != null) entry.copy(presentation = presentation.copy(mediaItem = media)) else entry
            })
        }
    }

    @Throws(Exception::class)
    override suspend fun filterOptions(provider: String, serverUrl: String, section: String?, parentId: String?, type: String): ServerLibraryFilterOptions =
        bound(provider, serverUrl) { _, c ->
            if (provider == "plex") plex.libraryFilterOptions(section, serverUrl, type)
            else rest.filterOptions(c!!, parentId ?: section, type)
        } ?: ServerLibraryFilterOptions()

    @Throws(Exception::class)
    suspend fun detail(provider: String, serverUrl: String, id: String): ServerLibraryDetail? = bound(provider, serverUrl) { _, c ->
        if (provider == "plex") plex.libraryDetail(id, serverUrl) else rest.detail(c!!, id)
    }

    @Throws(Exception::class)
    suspend fun preview(provider: String, serverUrl: String, id: String): ServerLibraryDetail? = bound(provider, serverUrl) { _, _ ->
        if (provider == "plex") plex.libraryPreview(id, serverUrl) else null
    }

    @Throws(Exception::class)
    suspend fun coreDetail(provider: String, serverUrl: String, id: String): ServerLibraryDetail? = bound(provider, serverUrl) { _, c ->
        if (provider == "plex") plex.libraryCoreDetail(id, serverUrl) else rest.detail(c!!, id)
    }

    @Throws(Exception::class)
    suspend fun catalogueDetails(item: MediaItem, match: PlexCatalogMatch?, season: Int?, episode: Int?): List<ServerLibraryTitle> =
        users.withPersonalDataScope {
            if (!allowed() || !item.canCheckPersonalLibrary()) return@withPersonalDataScope emptyList()
            val scope = family.contentSessionKey()
            val connections = savedConnections()
            val results = connections.checkLibraryServers { server ->
                bound(server.provider, server.url) { connection, api ->
                    val details = if (server.provider == "plex") plex.catalogLibraryDetails(item, match, season, episode, server.url)
                    else {
                        val id = if (server.provider == "emby") emby.catalogItemId(item, season, episode, server.url)
                            else jellyfin.verifiedCatalogItemId(item, season, episode, server.url)
                        listOfNotNull(id?.let { rest.detail(requireNotNull(api), it) })
                    }
                    details.map { ServerLibraryTitle(connection, it) }
                }
            }
            users.checkPersonalScope()
            if (allowed() && scope == family.contentSessionKey()) results.filterNotNull().flatten() else emptyList()
        }

    /** Only a server's trailer extra is eligible. Never fall through to the feature or resume it. */
    @Throws(Exception::class)
    suspend fun previewTrailer(item: MediaItem): ServerLibraryPlayback? = users.withPersonalDataScope {
        if (!allowed()) return@withPersonalDataScope null
        val session = family.contentSessionKey()
        fun current() = allowed() && session == family.contentSessionKey()
        for ((server, detail) in catalogueDetails(item, null, null, null)) {
            if (!current()) return@withPersonalDataScope null
            val parent = detail.entry.id
            try {
                fun ServerLibraryTrailer.direct() = videoKey == null && id.isNotBlank() && id != parent &&
                    !id.startsWith("youtube:", ignoreCase = true)
                val extra = detail.trailers.firstOrNull { it.direct() }
                    ?: trailers(server.provider, server.url, parent).firstOrNull { it.direct() }
                    ?: continue
                users.checkPersonalScope()
                if (!current()) return@withPersonalDataScope null
                val route = playback(server.provider, server.url, extra.id, null, "off") ?: continue
                users.checkPersonalScope()
                return@withPersonalDataScope route.takeIf { current() }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                users.checkPersonalScope()
                // An unavailable extra on one server should not block another matched copy.
            }
        }
        null
    }

    /** Select a matched catalogue copy only. A deliberate server/track selection uses playbackVersion directly. */
    @Throws(Exception::class)
    suspend fun preferredPlayback(item: MediaItem, season: Int?, episode: Int?, provider: String,
        quality: com.torve.domain.model.WatchNowQuality, preferNativeHdr10: Boolean): ServerLibraryPlayback? {
        if (quality.preferred == 0 || (item.type == com.torve.domain.model.MediaType.SERIES && (season == null || episode == null))) return null
        val session = family.contentSessionKey()
        val target = catalogueDetails(item, null, season, episode)
            .filter { it.connection.provider.equals(provider, true) && it.detail.entry.type in setOf("movie", "episode") }
            .minByOrNull { it.preferenceRank(quality) } ?: return null
        if (session != family.contentSessionKey()) return null
        return playbackVersion(target.connection.provider, target.connection.url, target.detail.entry.id,
            target.preferredVersion(quality)?.id, null, null, preferNativeHdr10)?.takeIf { session == family.contentSessionKey() }
    }

    @Throws(Exception::class)
    suspend fun trailers(provider: String, serverUrl: String, id: String): List<ServerLibraryTrailer> = bound(provider, serverUrl) { _, c ->
        if (provider == "plex") plex.libraryDetail(id, serverUrl)?.trailers.orEmpty() else rest.extras(c!!, id)
    }.orEmpty()
    @Throws(Exception::class)
    suspend fun related(provider: String, serverUrl: String, id: String): List<ServerLibraryShelf> = bound(provider, serverUrl) { _, c ->
        if (provider == "plex") plex.libraryDetail(id, serverUrl)?.related.orEmpty() else rest.related(c!!, id)
    }.orEmpty()

    @Throws(Exception::class)
    suspend fun enrich(seed: MediaItem, language: String): MediaItem = users.withPersonalDataScope {
        if (!allowed() || seed.imdbId == null && seed.tmdbId == null) return@withPersonalDataScope seed
        val owner = family.contentSessionKey()
        val enriched = if (ExtensionRuntimePolicy.userMetadataOnly) extensions.resolve(seed, language)
            else seed.tmdbId?.let { metadata.getDetail(if (seed.type == com.torve.domain.model.MediaType.MOVIE) "movie" else "tv", it) } ?: seed
        users.checkPersonalScope()
        if (!allowed() || owner != family.contentSessionKey() || enriched.type != seed.type ||
            (seed.imdbId != null && enriched.imdbId != null && seed.imdbId != enriched.imdbId) ||
            (seed.tmdbId != null && enriched.tmdbId != null && seed.tmdbId != enriched.tmdbId)) seed
        else AppleCatalogueDetail.fillMissing(enriched, seed).copy(id = seed.id)
    }

    /** External rating lookups keep the source identity and personal-data boundary. */
    @Throws(Exception::class)
    suspend fun enrichRatings(seed: MediaItem, apiKey: String): MediaItem = users.withPersonalDataScope {
        if (!allowed() || seed.imdbId == null && seed.tmdbId == null) return@withPersonalDataScope seed
        val owner = family.contentSessionKey()
        val result = ratings?.enrichDetail(seed, apiKey) ?: seed
        users.checkPersonalScope()
        if (!allowed() || owner != family.contentSessionKey() || result.type != seed.type ||
            (seed.imdbId != null && result.imdbId != seed.imdbId) ||
            (seed.tmdbId != null && result.tmdbId != seed.tmdbId)) seed else result.copy(id = seed.id)
    }

    @Throws(Exception::class)
    suspend fun personalRating(item: MediaItem): Int? = users.withPersonalDataScope {
        if (!allowed()) null else item.tmdbId?.let { personalRatings.getUserRating(it, item.type) }
    }
    @Throws(Exception::class)
    suspend fun ratePersonal(item: MediaItem, rating: Int?) = users.withPersonalDataScope {
        check(allowed()) { "Library actions are unavailable for this profile." }
        require(rating == null || rating in 1..10)
        val tmdb = item.tmdbId?.takeIf { it > 0 } ?: error("A matching metadata identity is needed to save a personal rating.")
        personalRatings.setUserRating(tmdb, item.type, item.imdbId, rating)
    }

    @Throws(Exception::class)
    suspend fun rate(provider: String, serverUrl: String, id: String, rating: Int?) {
        check(provider == "plex") { "Personal ratings for this service are saved in Torve." }
        check(bound(provider, serverUrl) { _, _ -> plex.setLibraryRating(id, rating, serverUrl) } == true) { "The server connection changed." }
    }
    @Throws(Exception::class)
    suspend fun watched(provider: String, serverUrl: String, id: String, value: Boolean) {
        check(bound(provider, serverUrl) { _, c ->
            if (provider == "plex") check(plex.setLibraryWatched(id, value, serverUrl)) else rest.watched(c!!, id, value)
            true
        } == true) { "The server connection changed." }
    }
    @Throws(Exception::class)
    suspend fun playback(provider: String, serverUrl: String, id: String, audioId: String?, subtitleId: String?,
        preferNativeHdr10: Boolean = false): ServerLibraryPlayback? =
        playbackVersion(provider, serverUrl, id, null, audioId, subtitleId, preferNativeHdr10)

    @Throws(Exception::class)
    suspend fun playbackVersion(provider: String, serverUrl: String, id: String, versionId: String?, audioId: String?,
        subtitleId: String?, preferNativeHdr10: Boolean = false): ServerLibraryPlayback? =
        bound(provider, serverUrl) { connection, c ->
            if (provider == "plex") {
                val route = plex.libraryPlaybackWithTracks(id, device.getDeviceId(), serverUrl, audioId,
                    subtitleId?.let { if (it == "off") "0" else it }, preferNativeHdr10, versionId) ?: return@bound null
                ServerLibraryPlayback(connection, route.url, route.title, route.requestHeadersForPlayer(),
                    route.initialAudioIndex, route.initialSubtitleIndex, route.subtitlesEnabled, route.nativeFallback, isPlexUhd = route.isUhd,
                    qualityPlan = route.qualityPlan)
            } else rest.playback(c!!, connection, id, audioId, subtitleId, versionId)
        }

    @Throws(Exception::class)
    suspend fun downloadPlan(provider: String, serverUrl: String, entry: ServerLibraryEntry,
        existingDownloads: List<com.torve.domain.model.Download> = emptyList()): ServerDownloadPlan = users.withPersonalDataScope {
        check(allowed()) { "Downloads are unavailable for this profile." }
        val session = family.contentSessionKey()
        val target = coreDetail(provider, serverUrl, entry.id)?.entry?.withNavigationFrom(entry)
            ?: error("This server is unavailable. Reconnect and try again.")
        val show = target.showEntry()
        val root = if (show != null) coreDetail(provider, serverUrl, show.id)?.entry
            ?: error("Could not load the show. Try again.") else target
        val initial = ServerDownloads.plan(this, provider, serverUrl, target, root)
        val existing = existingDownloads.associateBy { it.id }
        val permits = Semaphore(4)
        val plan = coroutineScope {
            initial.copy(downloads = initial.downloads.map { download -> async {
                val saved = existing[download.id]
                if (download.fileSizeBytes != null) download
                else if ((saved?.fileSizeBytes ?: 0) > 0) download.copy(fileSizeBytes = saved!!.fileSizeBytes)
                else if (saved != null && saved.status != com.torve.domain.model.DownloadStatus.FAILED) download
                else permits.withPermit {
                    val bytes = try {
                        val ref = ServerDownloadReference.decode(download.streamUrl)
                        val metadataSize = if (ref.item == target.id) target.fileSizeBytes
                            else coreDetail(provider, serverUrl, ref.item)?.entry?.fileSizeBytes
                        metadataSize?.takeIf { it > 0 } ?: this@ServerLibrary.download(download.streamUrl)?.let { downloadSizeProbe.size(it) }
                    } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                    catch (_: Exception) { null }
                    download.copy(fileSizeBytes = bytes)
                }
            } }.awaitAll())
        }
        users.checkPersonalScope()
        check(allowed() && session == family.contentSessionKey()) { "The active profile changed." }
        plan
    }

    /** Original files, never streaming playlists or temporary transcode sessions. */
    @Throws(Exception::class)
    suspend fun download(reference: String): ServerLibraryPlayback? {
        val source = ServerDownloadReference.decode(reference)
        return bound(source.provider, source.server) { connection, c ->
            if (source.provider == "plex") {
                val route = plex.libraryDownload(source.item, source.server) ?: error("This file is unavailable for download.")
                ServerLibraryPlayback(connection, route.url, route.title, route.requestHeadersForPlayer())
            } else rest.download(c!!, connection, source.item)
        }
    }
}
