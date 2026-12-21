package com.torve.data.integrations

import com.torve.data.addon.SourceLanguages
import com.torve.domain.integrations.IntegrationSecretStore
import com.torve.domain.integrations.LibraryOverlayService
import com.torve.domain.integrations.ConnectionProbeResult
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.model.MediaRatings
import com.torve.domain.model.Genre
import com.torve.domain.player.MediaIdentityFactory
import com.torve.domain.player.PlaybackTrackSelection
import com.torve.domain.model.WatchProgress
import com.torve.domain.repository.PreferencesRepository
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareGet
import io.ktor.client.request.put
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.encodedPath
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.datetime.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

class PlexLibraryOverlayService(
    private val httpClient: HttpClient,
    private val prefsRepo: PreferencesRepository,
    private val secretStore: IntegrationSecretStore,
) : LibraryOverlayService {
    private val mediaClient by lazy { httpClient.config {
        followRedirects = false
        expectSuccess = false
        install(Logging) { level = LogLevel.NONE }
    } }
    private val savedServers = StoredLibraryServers(prefsRepo, secretStore)
    private data class PreviewKey(val server: String, val token: String, val id: String)
    private val previewLock = Mutex()
    private val previews = linkedMapOf<PreviewKey, Pair<Long, PlexMetadataItem>>()

    private suspend fun rememberPreviews(connection: LibraryServerCredentials, items: List<PlexMetadataItem>) = previewLock.withLock {
        val now = Clock.System.now().toEpochMilliseconds()
        items.filter { it.ratingKey.isRatingKey() && it.type in setOf("movie", "show", "season", "episode") }.forEach {
            val key = PreviewKey(connection.url, connection.token, it.ratingKey)
            previews.remove(key); previews[key] = now to it
        }
        while (previews.size > 96) previews.remove(previews.keys.first())
    }

    /** Browsing already supplied this metadata; no server round trip is needed. */
    internal suspend fun libraryPreview(ratingKey: String, serverUrl: String): PlexLibraryDetail? {
        val connection = connection(serverUrl) ?: return null
        val item = previewLock.withLock {
            previews[PreviewKey(connection.url, connection.token, ratingKey)]
                ?.takeIf { Clock.System.now().toEpochMilliseconds() - it.first in 0..300_000L }?.second
        } ?: return null
        return item.toLibraryDetail(connection)
    }

    suspend fun servers(): List<PlexServer> = savedServers.connections().map { PlexServer(it.url, it.name) }

    suspend fun probeSavedServers(): ConnectionProbeResult? {
        val servers = savedServers.connections()
        if (servers.isEmpty()) return null
        val statuses = checkServers(servers) { probeConnection(it.url, it.token) }.mapNotNull { it?.getOrNull() }
        return if (ConnectionProbeResult.CONNECTED in statuses) ConnectionProbeResult.CONNECTED
        else statuses.firstOrNull() ?: ConnectionProbeResult.UNREACHABLE
    }

    internal suspend fun saveServer(url: String, name: String, token: String) = savedServers.save(url, name, token)

    internal suspend fun removeServer(url: String) = savedServers.remove(url)

    internal suspend fun accountServerCredentials() = savedServers.connections()
    internal suspend fun replaceAccountServers(servers: List<LibraryServerCredentials>) = savedServers.replacePlexAccountServers(servers)

    suspend fun librarySections(serverUrl: String? = null): List<PlexLibrarySection>? {
        val connection = connection(serverUrl) ?: return null
        return fetch<PlexSections>(connection, "/library/sections").directories
            .filter { it.type in setOf("movie", "show") && it.key.toLongOrNull() != null }
    }

    suspend fun libraryPage(section: String, offset: Int, serverUrl: String? = null): PlexLibraryPage? {
        if (!section.isRatingKey()) return null
        return browsePage("/library/sections/$section/all", offset, setOf("movie", "show"), serverUrl)
    }

    suspend fun libraryChildren(parentId: String, offset: Int, serverUrl: String? = null): PlexLibraryPage? {
        if (!parentId.isRatingKey()) return null
        return browsePage("/library/metadata/$parentId/children", offset, setOf("season", "episode"), serverUrl)
    }

    internal suspend fun libraryBinding(serverUrl: String): String? = connection(serverUrl)?.let {
        MediaIdentityFactory.stableHash(it.url + "\n" + it.token)
    }

    suspend fun libraryQueryPage(section: String?, parentId: String?, offset: Int, query: ServerLibraryQuery,
        serverUrl: String): PlexLibraryPage? {
        if (section != null && !section.isRatingKey() || parentId != null && !parentId.isRatingKey()) return null
        query.personId?.let { require(it.isRatingKey()) }
        val serverSearch = parentId == null && query.personId == null && query.text.isNotBlank()
        val path = when { parentId != null -> "/library/metadata/$parentId/children"
            section != null && !serverSearch -> "/library/sections/$section/all"; else -> "/library/all" }
        return browsePage(path, offset, if (query.personId != null || serverSearch) setOf("movie", "show") else setOf("movie", "show", "season", "episode"), serverUrl, query)
    }

    internal suspend fun libraryFilterOptions(section: String?, serverUrl: String, type: String): ServerLibraryFilterOptions {
        if (section == null) return ServerLibraryFilterOptions()
        require(section.isRatingKey())
        val connection = connection(serverUrl) ?: return ServerLibraryFilterOptions()
        suspend fun choices(field: String) = fetch<PlexFilterChoices>(connection, "/library/sections/$section/$field") {
            when (type) { "movie" -> parameter("type", 1); "show" -> parameter("type", 2) }
        }.directories
        return coroutineScope {
            val genres = async { choices("genre") }
            val years = async { choices("year") }
            ServerLibraryFilterOptions(years.await().mapNotNull { it.filterValue(section, "year")?.toIntOrNull() }
                .filter { it in 1800..2200 }.distinct().sortedDescending(),
                genres.await().mapNotNull { value -> value.filterValue(section, "genre")?.let {
                    ServerLibraryGenre(it, value.title.trim())
                } }.filter { it.title.isNotBlank() }.distinctBy { it.key }.sortedBy { it.title.lowercase() })
        }
    }

    suspend fun libraryDetail(ratingKey: String, serverUrl: String? = null): PlexLibraryDetail? =
        loadLibraryDetail(ratingKey, serverUrl, supplemental = true)

    internal suspend fun libraryCoreDetail(ratingKey: String, serverUrl: String): PlexLibraryDetail? =
        loadLibraryDetail(ratingKey, serverUrl, supplemental = false)

    private suspend fun loadLibraryDetail(ratingKey: String, serverUrl: String?, supplemental: Boolean): PlexLibraryDetail? {
        if (!ratingKey.isRatingKey()) return null
        val connection = connection(serverUrl) ?: return null
        val item = fetch<PlexItems>(connection, "/library/metadata/$ratingKey") {
            parameter("includeGuids", 1)
            if (supplemental) { parameter("includeExtras", 1); parameter("includeRelated", 1) }
        }.metadata.firstOrNull {
            it.ratingKey == ratingKey && it.type in setOf("movie", "show", "season", "episode")
        } ?: return null
        rememberPreviews(connection, listOf(item) + item.related?.hubs.orEmpty().flatMap { it.metadata })
        return item.toLibraryDetail(connection)
    }

    private fun PlexMetadataItem.toLibraryDetail(connection: LibraryServerCredentials): PlexLibraryDetail {
        val item = this
        val version = item.preferredVersion()?.value ?: item.media.firstOrNull()
        return PlexLibraryDetail(
            entry = item.libraryEntry(connection), summary = item.summary, tagline = item.tagline,
            durationMs = item.duration, contentRating = item.contentRating,
            rating = item.rating?.takeIf { it in 0.0..10.0 }, audienceRating = item.audienceRating?.takeIf { it in 0.0..10.0 },
            genres = item.genres.map { it.tag }.filter { it.isNotBlank() }.distinct(),
            directors = item.directors.map { it.tag }.filter { it.isNotBlank() }.distinct(),
            cast = item.roles.filter { it.tag.isNotBlank() }.map {
                PlexLibraryPerson(it.tag, it.role, artwork(connection, it.thumb, false), it.id?.toString())
            },
            video = version?.videoDescription(),
            audioTracks = version?.parts.orEmpty().flatMap { it.streams }.filter { it.streamType == 2 }
                .mapNotNull { it.trackDescription() }.distinct(),
            subtitleTracks = version?.parts.orEmpty().flatMap { it.streams }.filter { it.streamType == 3 }
                .mapNotNull { it.trackDescription() }.distinct(),
            audioOptions = version?.parts?.firstOrNull()?.tracks(2).orEmpty(),
            subtitleOptions = version?.parts?.firstOrNull()?.tracks(3).orEmpty(),
            logo = artwork(connection, item.images.firstOrNull { it.type == "clearLogo" }?.url ?: item.clearLogo, true),
            mediaItem = item.mediaItem(connection.url), userRating = item.userRating,
            watched = item.viewCount > 0,
            trailers = item.extras?.metadata.orEmpty().filter { it.extraType == 1 && it.ratingKey.isRatingKey() }
                .map { PlexLibraryTrailer(it.ratingKey, it.title, artwork(connection, it.thumb, true)) },
            related = item.related?.hubs.orEmpty().mapNotNull { hub ->
                val titles = hub.metadata.filter { it.ratingKey.isRatingKey() && it.type in setOf("movie", "show") }
                    .map { it.libraryEntry(connection) }.distinctBy { it.id }
                PlexLibraryShelf(hub.title, titles).takeIf { titles.isNotEmpty() && hub.title.isNotBlank() }
            },
            versions = item.playableVersions().mapNotNull { (_, media) ->
                val label = media.sourceDescription() ?: return@mapNotNull null
                val part = media.parts.first()
                ServerLibraryVersion(media.versionId(), label, part.tracks(2), part.tracks(3))
            }.distinctBy { it.id },
        )
    }

    suspend fun setLibraryRating(ratingKey: String, rating: Int?, serverUrl: String?): Boolean {
        if (!ratingKey.isRatingKey() || rating != null && rating !in 1..10) return false
        val server = connection(serverUrl) ?: return false
        val response = mediaClient.put(server.url + "/:/rate") {
            header("X-Plex-Token", server.token)
            parameter("key", ratingKey); parameter("identifier", "com.plexapp.plugins.library")
            parameter("rating", rating ?: 0)
        }
        check(response.status.isSuccess()) { "Couldn’t save the Plex rating." }
        return true
    }

    suspend fun setLibraryWatched(ratingKey: String, watched: Boolean, serverUrl: String?): Boolean {
        if (!ratingKey.isRatingKey()) return false
        val server = connection(serverUrl) ?: return false
        val response = mediaClient.get(server.url + if (watched) "/:/scrobble" else "/:/unscrobble") {
            header("X-Plex-Token", server.token)
            parameter("key", ratingKey); parameter("identifier", "com.plexapp.plugins.library")
        }
        check(response.status.isSuccess()) { "Couldn’t update the Plex watched state." }
        return true
    }

    private fun PlexMetadataItem.libraryEntry(connection: LibraryServerCredentials): PlexLibraryEntry {
        val version = preferredVersion()?.value ?: media.firstOrNull()
        return PlexLibraryEntry(ratingKey, title, type, year,
            poster = artwork(connection, thumb.ifBlank { parentThumb.ifBlank { grandparentThumb } }, type == "episode"),
            backdrop = artwork(connection, art, true), quality = version?.quality(), index = index, watched = viewCount > 0,
            childCount = if (type == "season") leafCount ?: childCount else childCount,
            summary = summary, premiereDate = originallyAvailableAt?.take(10),
            parentId = parentRatingKey.takeIf { it.isRatingKey() }, parentTitle = parentTitle.takeIf { it.isNotBlank() },
            showId = (if (type == "season") parentRatingKey else grandparentRatingKey).takeIf { it.isRatingKey() },
            showTitle = (if (type == "season") parentTitle else grandparentTitle).takeIf { it.isNotBlank() },
            seasonNumber = if (type == "season") index else parentIndex,
            presentation = ServerLibraryPresentation(mediaItem(connection.url), contentRating,
                rating?.takeIf { it in 0.0..10.0 }, audienceRating?.takeIf { it in 0.0..10.0 },
                artwork(connection, images.firstOrNull { it.type == "clearLogo" }?.url ?: clearLogo, true),
                version?.audioLanguages().orEmpty()),
            fileSizeBytes = version?.parts?.singleOrNull()?.size?.takeIf { it > 0 })
    }

    private fun artwork(connection: LibraryServerCredentials, path: String, landscape: Boolean): PlexLibraryArtwork? {
        // Metadata may contain external URLs. Credentials belong only to this saved server.
        if (!ARTWORK_PATH.matches(path)) {
            val url = runCatching { io.ktor.http.Url(path) }.getOrNull() ?: return null
            if (url.protocol.name != "https" || url.host.isBlank() || url.user != null || url.password != null ||
                url.parameters.names().any { it.equals("X-Plex-Token", true) }) return null
            return PlexLibraryArtwork(path, emptyMap())
        }
        val url = URLBuilder(connection.url + "/photo/:/transcode").apply {
            parameters.append("url", path)
            parameters.append("width", if (landscape) "1280" else "400")
            parameters.append("height", if (landscape) "720" else "600")
            parameters.append("minSize", "1")
            parameters.append("upscale", "0")
        }.buildString()
        return PlexLibraryArtwork(url, mapOf("X-Plex-Token" to connection.token), connection.url + path)
    }

    private suspend fun browsePage(path: String, offset: Int, types: Set<String>, serverUrl: String?, query: ServerLibraryQuery? = null): PlexLibraryPage? {
        if (offset < 0) return null
        val connection = connection(serverUrl) ?: return null
        val page = fetch<PlexItems>(connection, path) {
            header("X-Plex-Container-Start", offset)
            header("X-Plex-Container-Size", PAGE_SIZE)
            if (query != null) {
                query.text.trim().take(200).takeIf { it.isNotEmpty() }?.let { parameter("title", it) }
                parameter("sort", when (query.sort) { "title_desc" -> "titleSort:desc"; "added" -> "addedAt:desc"
                    "year" -> "year:desc"; "rating" -> "rating:desc"; "index" -> "index:asc"; else -> "titleSort:asc" })
                if (query.watched != "all") parameter("unwatched", if (query.watched == "unwatched") 1 else 0)
                when (query.type) { "movie" -> parameter("type", 1); "show" -> parameter("type", 2)
                    else -> if (query.personId != null || path == "/library/all" && query.text.isNotBlank()) parameter("type", "1,2") }
                query.personId?.let { parameter("actor", it) }
                val filters = query.filters.normalized()
                filters.fromYear?.let { parameter("year>", it) }
                filters.throughYear?.let { parameter("year<", it) }
                filters.genre?.let { require(it.isRatingKey()); parameter("genre", it) }
                parameter("includeGuids", 1)
            }
        }
        rememberPreviews(connection, page.metadata)
        val entries = page.metadata.filter { it.type in types && it.ratingKey.isRatingKey() }.map { item ->
            item.libraryEntry(connection)
        }.distinctBy { it.id }
        val end = offset + page.metadata.size
        val hasMore = page.metadata.isNotEmpty() && (page.totalSize?.let { end < it } ?: (page.metadata.size == PAGE_SIZE))
        return PlexLibraryPage(entries, end.takeIf { hasMore }, page.totalSize)
    }

    suspend fun catalogMatch(item: MediaItem): PlexCatalogMatch? {
        val connections = savedServers.connections()
        val checked = checkServers(connections) { findCatalogRatingKeys(it, item) }
        val keys = buildMap {
            for ((index, result) in checked.withIndex()) {
                result?.getOrNull()?.let { put(connections[index].url, it) }
            }
        }
        if (keys.values.all { it.isEmpty() }) {
            check(keys.size == connections.size) { "Couldn’t check all Plex servers." }
            return null
        }
        return PlexCatalogMatch(item.id, item.tmdbId, item.imdbId, item.type, keys)
    }

    suspend fun catalogAvailability(item: MediaItem, season: Int, episodeNumbers: List<Int>): PlexCatalogAvailability? {
        if (item.isContentPlaceholder || item.isStubDetail || item.catalogueNotice != null ||
            ((item.tmdbId ?: 0) <= 0 && !IMDB_ID.matches(item.imdbId ?: item.id)) || servers().isEmpty()) return null
        val match = catalogMatch(item)
        if (item.type == MediaType.MOVIE) {
            return PlexCatalogAvailability(match != null && catalogAudioLanguages(item, match, null, null) != null, emptySet(), emptySet())
        }
        val verified = if (match == null) episodeNumbers.associateWith { null }
            else catalogSeasonAudioLanguages(item, match, season, episodeNumbers.toSet()).orEmpty()
        return PlexCatalogAvailability(match != null, verified.keys, verified.filterValues { it != null }.keys)
    }

    private suspend fun findCatalogRatingKeys(connection: LibraryServerCredentials, item: MediaItem): List<String> {
        val tmdb = item.tmdbId?.takeIf { it > 0 }?.let { "tmdb://$it" }
        val imdbId = item.imdbId ?: item.id.takeIf { IMDB_ID.matches(it) }
        val imdb = imdbId?.takeIf { IMDB_ID.matches(it) }?.let { "imdb://$it" }
        if (item.title.isBlank() || (tmdb == null && imdb == null)) return emptyList()
        val candidates = fetch<PlexSearchContainer>(connection, "/hubs/search") {
            parameter("query", item.title)
            parameter("includeGuids", "1")
            parameter("limit", "20")
        }.hubs.flatMap { it.metadata + it.directories }
            .filter { it.type == (if (item.type == MediaType.MOVIE) "movie" else "show") && it.ratingKey.isRatingKey() }
            .distinctBy { it.ratingKey }
        fun PlexMetadataItem.matchesId(): Boolean = guids.any { it.id == tmdb || it.id == imdb } ||
            (imdb != null && guid.removePrefix("com.plexapp.agents.").substringBefore('?') == imdb)

        val verified = candidates.filter { it.matchesId() }.map { it.ratingKey }
        val exactTitles = candidates.filter {
            it.ratingKey !in verified && it.guids.isEmpty() && it.title.equals(item.title, ignoreCase = true) &&
                (item.year == null || it.year == item.year)
        }.take(3)
        val additional = coroutineScope {
            exactTitles.map { candidate -> async {
                val detail = checkServer {
                    fetch<PlexItems>(connection, "/library/metadata/${candidate.ratingKey}") {
                        parameter("includeGuids", "1")
                    }.metadata.firstOrNull { it.ratingKey == candidate.ratingKey }
                }?.getOrNull()
                candidate.ratingKey.takeIf { detail?.matchesId() == true }
            } }.mapNotNull { it.await() }
        }
        return verified + additional
    }

    suspend fun catalogPlayback(item: MediaItem, match: PlexCatalogMatch?, season: Int?, episode: Int?, clientId: String): PlexMediaPlayback? {
        if (item.type == MediaType.SERIES && (season == null || episode == null)) return null
        val servers = savedServers.connections()
        return coroutineScope {
            val attempts = servers.map { server -> async {
                checkServer { catalogPlaybackOnConnection(server, item, match, season, episode, clientId) }?.getOrNull()
            } }
            try {
                for (attempt in attempts) attempt.await()?.let { return@coroutineScope it }
                null
            } finally {
                attempts.forEach { it.cancel() }
            }
        }
    }

    suspend fun catalogPlaybackOnServer(item: MediaItem, match: PlexCatalogMatch?, season: Int?, episode: Int?,
        clientId: String, serverUrl: String): PlexMediaPlayback? {
        val server = connection(serverUrl) ?: return null
        return checkServer { catalogPlaybackOnConnection(server, item, match, season, episode, clientId) }?.getOrNull()
    }

    suspend fun catalogPlaybackOptions(item: MediaItem, match: PlexCatalogMatch?, season: Int?, episode: Int?,
        clientId: String, preferNativeHdr10: Boolean = false): List<PlexMediaPlayback> {
        if (item.type == MediaType.SERIES && (season == null || episode == null)) return emptyList()
        return checkServers(savedServers.connections()) { server ->
            val keys = catalogRatingKeys(server, item, match)
            val sources = coroutineScope {
                keys.map { key -> async {
                    checkServer {
                        val playableKey = playableRatingKey(server, item.type, key, season, episode) ?: return@checkServer emptyList()
                        val media = playableItem(server, playableKey) ?: return@checkServer emptyList()
                        coroutineScope {
                            media.playableVersions().map { version -> async {
                                checkServer { playbackVersion(server, media, version, clientId, preferNativeHdr10 = preferNativeHdr10) }
                                    ?.getOrNull()
                            } }.mapNotNull { it.await() }
                        }
                    }?.getOrNull().orEmpty()
                } }.flatMap { it.await() }
            }.distinctBy { it.url }
            val counts = sources.groupingBy { it.sourceLabel }.eachCount()
            val occurrences = mutableMapOf<String, Int>()
            sources.map { source ->
                val label = source.sourceLabel
                if (counts.getValue(label) == 1) source else {
                    val occurrence = (occurrences[label] ?: 0) + 1
                    occurrences[label] = occurrence
                    source.withLabel("$label · #$occurrence")
                }
            }
        }.flatMap { it?.getOrNull().orEmpty() }
    }

    suspend fun catalogPlaybackWithTracks(source: PlexMediaPlayback, clientId: String,
        audioId: String?, subtitleId: String?): PlexMediaPlayback? {
        val versionRef = source.versionRef ?: return null
        val server = connection(source.server.url) ?: return null
        val item = playableItem(server, versionRef.ratingKey) ?: return null
        val version = item.playableVersions().firstOrNull { it.value.parts.map(PlexMediaPart::key) == versionRef.partKeys }
            ?: return null
        return playbackVersion(server, item, version, clientId, audioId, if (subtitleId == "off") "0" else subtitleId)
    }

    private suspend fun catalogRatingKeys(server: LibraryServerCredentials, item: MediaItem, match: PlexCatalogMatch?): List<String> =
        match?.takeIf { it.matches(item) }?.ratingKeyOptions?.get(server.url) ?: findCatalogRatingKeys(server, item)

    internal suspend fun catalogLibraryDetails(item: MediaItem, match: PlexCatalogMatch?, season: Int?, episode: Int?,
        serverUrl: String): List<PlexLibraryDetail> {
        val server = connection(serverUrl) ?: return emptyList()
        val keys = catalogRatingKeys(server, item, match)
        if (item.type == MediaType.SERIES && season == null && episode == null) {
            return keys.mapNotNull { loadLibraryDetail(it, serverUrl, supplemental = false) }
        }
        return keys.mapNotNull { key ->
            val id = playableRatingKey(server, item.type, key, season, episode) ?: return@mapNotNull null
            val video = playableItem(server, id, checkFileAvailability = true) ?: return@mapNotNull null
            video.takeIf { it.playableVersions().isNotEmpty() }?.toLibraryDetail(server)
        }.distinctBy { it.entry.id }
    }

    private suspend fun catalogPlaybackOnConnection(server: LibraryServerCredentials, item: MediaItem, match: PlexCatalogMatch?,
        season: Int?, episode: Int?, clientId: String): PlexMediaPlayback? {
        for (ratingKey in catalogRatingKeys(server, item, match)) {
            val playableKey = playableRatingKey(server, item.type, ratingKey, season, episode) ?: continue
            playback(server, playableKey, clientId)?.let { return it }
        }
        return null
    }

    /** Null means no playable copy. An empty list means Plex supplied no identifiable audio languages. */
    suspend fun catalogAudioLanguages(item: MediaItem, match: PlexCatalogMatch, season: Int?, episode: Int?): List<String>? {
        if (!match.matches(item)) return null
        val connections = savedServers.connections()
        val checks = checkServers(connections) { connection ->
            check(connection.url in match.ratingKeys) { "Plex availability is unknown." }
            val versions = match.ratingKeyOptions[connection.url].orEmpty().flatMap { ratingKey ->
                val playableKey = playableRatingKey(connection, item.type, ratingKey, season, episode)
                playableKey?.let { playableItem(connection, it, checkFileAvailability = true) }?.playableVersions().orEmpty()
            }
            versions.takeIf { it.isNotEmpty() }?.flatMap { it.value.audioLanguages() }?.distinct()
        }
        val available = checks.mapNotNull { it?.getOrNull() }
        if (available.isNotEmpty()) return available.flatten().distinct()
        check(checks.all { it?.isSuccess == true }) { "Couldn’t check all Plex servers." }
        return null
    }

    /** An absent map entry is unverified. A null value means the episode has no playable Plex copy. */
    suspend fun catalogSeasonAudioLanguages(
        item: MediaItem, match: PlexCatalogMatch, season: Int, episodeNumbers: Set<Int>,
    ): Map<Int, List<String>?>? {
        if (item.type != MediaType.SERIES || episodeNumbers.isEmpty()) return emptyMap()
        if (!match.matches(item)) return null
        val connections = savedServers.connections()
        val checks = checkServers(connections) { connection ->
            if (connection.url !in match.ratingKeys) return@checkServers emptyMap()
            val ratingKey = match.ratingKeys[connection.url] ?: return@checkServers episodeNumbers.associateWith { null }
            checkSeason(connection, ratingKey, season, episodeNumbers)
        }.map { it?.getOrNull().orEmpty() }
        return buildMap {
            for (number in episodeNumbers) {
                val available = checks.mapNotNull { it[number] }
                if (available.isNotEmpty()) put(number, available.flatten().distinct())
                else if (checks.isNotEmpty() && checks.all { number in it }) put(number, null)
            }
        }
    }

    private suspend fun checkSeason(connection: LibraryServerCredentials, showKey: String, season: Int,
        episodeNumbers: Set<Int>): Map<Int, List<String>?> {
        val seasonKey = findChild(connection, showKey, "season", season)?.ratingKey
            ?: return episodeNumbers.associateWith { null }
        val keys = mutableMapOf<Int, String>()
        var offset = 0
        var exhausted = false
        for (pageIndex in 0 until 20) {
            val page = childrenPage(connection, seasonKey, offset)
            for (episode in page.metadata) {
                val number = episode.index ?: continue
                if (episode.type == "episode" && number in episodeNumbers && episode.ratingKey.isRatingKey() && number !in keys) {
                    keys[number] = episode.ratingKey
                }
            }
            offset += page.metadata.size
            exhausted = page.isLastChildPage(offset)
            if (exhausted || keys.size == episodeNumbers.size) break
        }
        val verified = mutableMapOf<Int, List<String>?>()
        if (exhausted) (episodeNumbers - keys.keys).forEach { verified[it] = null }
        // Plex supports multiple rating keys on the metadata endpoint. Get the
        // full Stream data in batches, without probing episode files over HTTP.
        for (batch in keys.entries.chunked(20)) {
            val details = fetch<PlexItems>(connection, "/library/metadata/${batch.joinToString(",") { it.value }}") {
                parameter("checkFileAvailability", 1)
            }.metadata.filter { it.type == "episode" }.associateBy { it.ratingKey }
            for ((number, ratingKey) in batch) {
                val detail = details[ratingKey] ?: continue
                verified[number] = detail.preferredVersion()?.value?.audioLanguages()
            }
        }
        return verified
    }

    private fun PlexCatalogMatch.matches(item: MediaItem): Boolean =
        id == item.id && tmdbId == item.tmdbId && imdbId == item.imdbId && type == item.type

    private suspend fun playableRatingKey(
        connection: LibraryServerCredentials, type: MediaType, ratingKey: String, season: Int?, episode: Int?,
    ): String? {
        if (type != MediaType.SERIES) return ratingKey
        if (season == null || episode == null) return null
        val seasonKey = findChild(connection, ratingKey, "season", season)?.ratingKey ?: return null
        return findChild(connection, seasonKey, "episode", episode)?.ratingKey
    }

    suspend fun libraryPlayback(ratingKey: String, clientId: String, serverUrl: String? = null): PlexMediaPlayback? {
        if (!ratingKey.isRatingKey()) return null
        val connection = connection(serverUrl) ?: return null
        return playback(connection, ratingKey, clientId)
    }

    suspend fun libraryDownload(ratingKey: String, serverUrl: String): PlexMediaPlayback? {
        if (!ratingKey.isRatingKey()) return null
        val connection = connection(serverUrl) ?: return null
        val item = playableItem(connection, ratingKey) ?: return null
        check(item.type in setOf("movie", "episode")) { "Choose a movie or episode to download." }
        val parts = item.preferredVersion()?.value?.parts.orEmpty()
        check(parts.size == 1) { "This title uses multiple files and cannot be downloaded as one video." }
        val part = parts.single()
        check(part.exists != false && part.accessible != false && part.key.startsWith("/library/parts/") && !part.key.contains("..")) {
            "This file is unavailable for download."
        }
        val url = URLBuilder(connection.url + part.key).apply { parameters.append("download", "1") }.buildString()
        return PlexMediaPlayback(url, item.title, mapOf("X-Plex-Token" to connection.token), emptyList(), PlexServer(connection.url, connection.name))
    }

    suspend fun libraryPlaybackWithTracks(ratingKey: String, clientId: String, serverUrl: String?,
        audioId: String?, subtitleId: String?, preferNativeHdr10: Boolean = false, versionId: String? = null): PlexMediaPlayback? {
        if (!ratingKey.isRatingKey()) return null
        val connection = connection(serverUrl) ?: return null
        if (versionId == null) return playback(connection, ratingKey, clientId, audioId, subtitleId, preferNativeHdr10)
        val item = playableItem(connection, ratingKey) ?: return null
        val version = item.playableVersions().firstOrNull { it.value.versionId() == versionId }
            ?: error("The video version changed. Reopen the title and choose its tracks again.")
        return playbackVersion(connection, item, version, clientId, audioId, subtitleId, preferNativeHdr10)
    }

    private suspend fun findChild(connection: LibraryServerCredentials, parent: String, type: String, index: Int): PlexMetadataItem? {
        var offset = 0
        repeat(20) {
            val page = childrenPage(connection, parent, offset)
            page.metadata.firstOrNull { it.type == type && it.index == index && it.ratingKey.isRatingKey() }?.let { return it }
            offset += page.metadata.size
            if (page.isLastChildPage(offset)) return null
        }
        return null
    }

    private suspend fun childrenPage(connection: LibraryServerCredentials, parent: String, offset: Int): PlexItems =
        fetch(connection, "/library/metadata/$parent/children") {
            header("X-Plex-Container-Start", offset)
            header("X-Plex-Container-Size", PAGE_SIZE)
        }

    private fun PlexItems.isLastChildPage(offset: Int): Boolean =
        metadata.isEmpty() || (totalSize?.let { offset >= it } ?: (metadata.size < PAGE_SIZE))

    private suspend fun playback(connection: LibraryServerCredentials, ratingKey: String, clientId: String,
        audioId: String? = null, subtitleId: String? = null, preferNativeHdr10: Boolean = false): PlexMediaPlayback? {
        val item = playableItem(connection, ratingKey) ?: return null
        val version = item.preferredVersion() ?: return null
        return playbackVersion(connection, item, version, clientId, audioId, subtitleId, preferNativeHdr10)
    }

    @OptIn(ExperimentalUuidApi::class)
    private suspend fun playbackVersion(connection: LibraryServerCredentials, item: PlexMetadataItem,
        version: IndexedValue<PlexMediaVersion>, clientId: String, audioId: String? = null, subtitleId: String? = null,
        preferNativeHdr10: Boolean = false): PlexMediaPlayback? {
        val isUhd = version.value.quality() == "4K"
        val nativeHdr10 = preferNativeHdr10 && isUhd && version.value.dynamicRange() == "HDR10"
        val label = listOfNotNull(version.value.sourceDescription(),
            item.editionTitle.takeIf { it.isNotBlank() }, connection.name).joinToString(" · ")
        val audioDescription = version.value.trackDescriptions(2)
        val subtitleDescription = version.value.trackDescriptions(3)
        val audioLanguages = version.value.audioLanguages()
        val part = version.value.parts.first()
        val audioOptions = part.tracks(2)
        val subtitleOptions = part.tracks(3)
        val versionRef = PlexVersionRef(item.ratingKey, version.value.parts.map(PlexMediaPart::key))
        val audio = audioId?.let { id -> audioOptions.firstOrNull { it.id == id }
            ?: error("The selected audio track is no longer available.") }
        val subtitle = subtitleId?.takeUnless { it == "0" }?.let { id -> subtitleOptions.firstOrNull { it.id == id }
            ?: error("The selected subtitle track is no longer available.") }
        if (audioId != null || subtitleId != null) {
            val partId = part.id ?: Regex("/library/parts/([0-9]+)/").find(part.key)?.groupValues?.get(1)?.toIntOrNull()
                ?: error("Plex did not identify this media part.")
            val response = mediaClient.put(connection.url + "/library/parts/$partId") {
                header("X-Plex-Token", connection.token)
                audio?.let { parameter("audioStreamID", it.id) }
                subtitleId?.let { parameter("subtitleStreamID", it) }
                parameter("allParts", 1)
            }
            check(response.status.isSuccess()) { "Couldn’t apply the selected Plex tracks." }
        }
        val session = Uuid.random().toString()
        val headers = mapOf(
            "X-Plex-Token" to connection.token,
            "X-Plex-Client-Identifier" to clientId,
            "X-Plex-Product" to "Torve",
            "X-Plex-Platform" to "iOS",
            "X-Plex-Session-Identifier" to session,
        )
        val onlineExtra = version.value.parts.singleOrNull()?.takeIf { item.type == "clip" && IVA_PART_PATH.matches(it.key) }
        if (onlineExtra != null) return withTimeoutOrNull(12_000) {
            resolveOnlineTrailer(connection, item, onlineExtra.key, headers, audioLanguages)
        }
        fun playlist(sessionId: String, directStream: Boolean, profile: String? = null,
            height: Int = 1080, audioStream: String? = null, subtitleStream: String? = subtitleId) =
            URLBuilder(connection.url + "/video/:/transcode/universal/start.m3u8").apply {
                parameters.append("path", "/library/metadata/${item.ratingKey}")
                parameters.append("protocol", "hls")
                parameters.append("directPlay", "0")
                parameters.append("directStream", if (directStream) "1" else "0")
                if (!directStream) {
                    parameters.append("videoResolution", if (height == 720) "1280x720" else "1920x1080")
                    parameters.append("maxVideoBitrate", if (height == 720) "4000" else "12000")
                }
                profile?.let { parameters.append("X-Plex-Client-Profile-Extra", it) }
                parameters.append("mediaIndex", version.index.toString())
                parameters.append("partIndex", if (version.value.parts.size == 1) "0" else "-1")
                parameters.append("session", sessionId)
                audioStream?.let { parameters.append("audioStreamID", it) }
                if (subtitleStream != null) {
                    if (subtitleStream != "0") parameters.append("subtitleStreamID", subtitleStream)
                    parameters.append("subtitles", if (subtitleStream == "0") "none" else "burn")
                }
            }.buildString()

        // VLC can open the original part even when the Apple route needs Plex to remux
        // HEVC into HLS. Never mix versions, skip burned subtitles or drop later parts.
        val direct = version.value.parts.singleOrNull()?.takeUnless { IVA_PART_PATH.matches(it.key) }
        val original = direct?.takeIf { subtitle == null || subtitle.playbackIndex != null }
        val hlsProfile = "add-transcode-target(type=videoProfile&context=streaming&protocol=hls&container=mpegts&videoCodec=h264&audioCodec=aac)"
        // Keep choices local to the authenticated movie or episode. Do not mix
        // other rating keys, editions, compound files or incompatible runtimes.
        // Android direct play also needs alternatives, independently of Apple HDR remuxing.
        val qualityPlan = if (original != null && item.type in setOf("movie", "episode")) {
            val current = version.value
            val height = current.playbackHeight()
            val runtime = current.duration ?: original.duration ?: item.duration
            val copies = item.playableVersions().map { it.value }.filter { candidate ->
                val single = candidate.parts.singleOrNull() ?: return@filter false
                val length = candidate.duration ?: single.duration ?: item.duration
                candidate.playbackHeight() > 0 && (runtime == null || length == null || kotlin.math.abs(runtime - length) <= 2000L)
            }
            val choices = (listOf(current) + copies).distinctBy { it.playbackHeight() }.map { media ->
                val file = media.parts.single()
                PlexQualityOption(media.playbackHeight(), false, media.bitrate ?: 0,
                    file.tracks(2), file.tracks(3)) { _, _ ->
                    PlexQualityRequest(connection.url + file.key, headers)
                }
            }.toMutableList()
            // Only request a transcode on selection. A Plex server may reject it.
            for (target in listOf(1080, 720)) {
                if (target >= height || choices.any { it.height == target }) continue
                choices += PlexQualityOption(target, true, if (target == 720) 4000 else 12000,
                    audioOptions, subtitleOptions) { audioStream, subtitleStream ->
                    val id = Uuid.random().toString()
                    PlexQualityRequest(playlist(id, false, hlsProfile, target, audioStream, subtitleStream),
                        headers + ("X-Plex-Session-Identifier" to id))
                }
            }
            if (height > 0 && choices.size > 1) PlexPlaybackQuality(height, choices.sortedByDescending { it.height }) else null
        } else null
        val nativeFallback = if (nativeHdr10) {
            val fallbackSession = Uuid.random().toString()
            PlexPlaybackFallback(playlist(fallbackSession, directStream = false,
                profile = hlsProfile),
                headers + ("X-Plex-Session-Identifier" to fallbackSession), if (audio != null) 0 else null,
                if (subtitleId != null) false else null,
                original?.let { connection.url + it.key }, audio?.playbackIndex,
                subtitle?.playbackIndex, subtitleId?.let { it != "0" })
        } else null
        if (direct != null && (!nativeHdr10 || version.value.containerName() in setOf("mp4", "m4v", "mov")) &&
            !(subtitle != null && subtitle.playbackIndex == null)) {
            val url = connection.url + direct.key
            val status = mediaClient.prepareGet(url) {
                headers.forEach { (key, value) -> header(key, value) }
                header(HttpHeaders.Range, "bytes=0-0")
            }.execute { response ->
                response.bodyAsChannel().cancel(null)
                response.status
            }
            if (status.isSuccess()) return PlexMediaPlayback(url, item.title, headers, audioLanguages, PlexServer(connection.url, connection.name),
                audio?.playbackIndex, subtitle?.playbackIndex, subtitleId?.let { it != "0" }, label,
                audioDescription, subtitleDescription, nativeFallback, audioOptions, subtitleOptions, versionRef, isUhd, qualityPlan)
            if (status == HttpStatusCode.NotFound) return null
            check(status.value in setOf(503, 509)) { "Plex playback returned HTTP ${status.value}." }
        }
        // AVPlayer needs fragmented MP4 for HEVC over HLS. Direct Stream lets Plex
        // copy the original video while converting the container or audio as needed.
        val profile = "add-transcode-target(type=videoProfile&context=streaming&protocol=hls&container=mp4&videoCodec=hevc&audioCodec=aac,ac3,eac3&replace=true)"
        val url = playlist(session, directStream = true, profile = profile.takeIf { nativeHdr10 })
        return PlexMediaPlayback(url, item.title, headers, audioLanguages, PlexServer(connection.url, connection.name),
            if (audio != null) 0 else null, null, if (subtitleId != null) false else null, label,
            audioDescription, subtitleDescription, nativeFallback, audioOptions, subtitleOptions, versionRef, isUhd, qualityPlan)
    }

    /** Resolve Plex's indirect extra before playback; saved headers never leave the server. */
    private suspend fun resolveOnlineTrailer(connection: LibraryServerCredentials, item: PlexMetadataItem,
        initialPath: String, headers: Map<String, String>, audioLanguages: List<String>): PlexMediaPlayback? {
        val origin = Url(connection.url)
        val root = URLBuilder(connection.url).apply { encodedPath = "/"; parameters.clear(); fragment = "" }
            .buildString().removeSuffix("/")
        fun sameOrigin(url: Url) = url.protocol == origin.protocol && url.host.equals(origin.host, true) && url.port == origin.port
        fun target(value: String): Url? {
            if (value.length > 8192 || value.any(Char::isISOControl)) return null
            val address = when {
                value.startsWith("//") -> origin.protocol.name + ":" + value
                value.startsWith("/") -> root + value
                else -> value
            }
            if (!address.startsWith("https://", true) && !address.startsWith("http://", true)) return null
            val url = runCatching { Url(address) }.getOrNull() ?: return null
            if (url.protocol.name !in setOf("http", "https") || url.host.isBlank() ||
                !url.user.isNullOrEmpty() || !url.password.isNullOrEmpty() || url.fragment.isNotEmpty()) return null
            if (url.parameters.names().any { it.equals("X-Plex-Token", true) || it.equals("Authorization", true) } ||
                url.parameters.entries().any { (_, values) -> connection.token in values }) return null
            return url
        }
        var current = target(connection.url + initialPath) ?: return null
        val visited = mutableSetOf<String>()
        repeat(5) {
            if (!visited.add(current.toString())) return null
            if (!sameOrigin(current)) return PlexMediaPlayback(current.toString(), item.title, emptyMap(), audioLanguages,
                PlexServer(connection.url, connection.name))
            val path = current.encodedPath + current.encodedQuery.takeIf { it.isNotEmpty() }?.let { "?$it" }.orEmpty()
            if (!IVA_PART_PATH.matches(path) && !PART_PATH.matches(path)) return null
            val isFile = PART_PATH.matches(path)
            var next: String? = null
            var direct = false
            mediaClient.prepareGet(current.toString()) {
                headers.forEach { (key, value) -> header(key, value) }
                header(HttpHeaders.Accept, "application/json")
                if (isFile) header(HttpHeaders.Range, "bytes=0-0")
            }.execute { response ->
                val channel = response.bodyAsChannel()
                try {
                    if (response.status.value in setOf(301, 302, 303, 307, 308)) next = response.headers[HttpHeaders.Location]
                    else if (response.status.isSuccess()) {
                        val type = response.headers[HttpHeaders.ContentType].orEmpty().substringBefore(';')
                        if (isFile || type.startsWith("video/") || type == "application/octet-stream") direct = true
                        else {
                            val bytes = ByteArray(512 * 1024 + 1)
                            var size = 0
                            while (size < bytes.size) {
                                val count = channel.readAvailable(bytes, size, bytes.size - size)
                                if (count < 0) break
                                size += count
                            }
                            if (size < bytes.size) next = plexIndirectTrailerTarget(bytes.decodeToString(0, size))
                        }
                    }
                } finally { channel.cancel(null) }
            }
            if (direct) return PlexMediaPlayback(current.toString(), item.title, headers, audioLanguages,
                PlexServer(connection.url, connection.name))
            current = next?.let(::target) ?: return null
        }
        return null
    }

    private suspend fun playableItem(
        connection: LibraryServerCredentials, ratingKey: String, checkFileAvailability: Boolean = false,
    ): PlexMetadataItem? =
        fetch<PlexItems>(connection, "/library/metadata/$ratingKey") {
            if (checkFileAvailability) parameter("checkFileAvailability", 1)
        }.metadata.firstOrNull {
            it.ratingKey == ratingKey && (it.type == "movie" || it.type == "episode" || it.type == "clip")
        }

    private fun PlexMetadataItem.playableVersions(): List<IndexedValue<PlexMediaVersion>> {
        val versions = media.withIndex().filter { (_, version) ->
            version.parts.isNotEmpty() && version.parts.all { it.exists != false && it.accessible != false &&
                (PART_PATH.matches(it.key) || type == "clip" && IVA_PART_PATH.matches(it.key)) }
        }
        return versions.sortedBy { it.value.parts.size != 1 }
    }

    private fun PlexMetadataItem.preferredVersion() = playableVersions().firstOrNull()

    private suspend fun connection(serverUrl: String?): LibraryServerCredentials? =
        savedServers.connections().firstOrNull { serverUrl == null || it.url == serverUrl }

    private suspend fun <T> checkServers(servers: List<LibraryServerCredentials>, read: suspend (LibraryServerCredentials) -> T): List<Result<T>?> =
        coroutineScope { servers.map { server -> async { checkServer { read(server) } } }.map { it.await() } }

    private suspend fun <T> checkServer(read: suspend () -> T): Result<T>? = withTimeoutOrNull(5_000L) {
        try {
            Result.success(read())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        }
    }

    private suspend inline fun <reified T> fetch(
        connection: LibraryServerCredentials,
        path: String,
        crossinline configure: io.ktor.client.request.HttpRequestBuilder.() -> Unit = {},
    ): T {
        val response = mediaClient.get(connection.url + path) {
            header("X-Plex-Token", connection.token)
            header("Accept", "application/json")
            configure()
        }
        check(response.status.value in 200..299) { "Plex returned HTTP ${response.status.value}." }
        return response.body<PlexMediaContainer<T>>().mediaContainer
    }

    override suspend fun testConnection(serverUrl: String, apiKey: String): Boolean =
        probeConnection(serverUrl, apiKey) == ConnectionProbeResult.CONNECTED

    override suspend fun probeConnection(serverUrl: String, apiKey: String): ConnectionProbeResult {
        val base = normalizePlexServerUrl(serverUrl) ?: return ConnectionProbeResult.SETUP_INCOMPLETE
        if (apiKey.isBlank()) return ConnectionProbeResult.SETUP_INCOMPLETE
        return authenticatedProbe {
            // /identity may be public. Library sections verify the supplied token.
            mediaClient.get("$base/library/sections") {
                header("X-Plex-Token", apiKey)
                header("Accept", "application/json")
            }.status
        }
    }

    internal suspend fun hasLibraryConnections(): Boolean = savedServers.connections().isNotEmpty()

    override suspend fun isInLibrary(tmdbId: Int, mediaType: MediaType): Boolean {
        val targetType = if (mediaType == MediaType.MOVIE) "movie" else "show"
        return checkServers(savedServers.connections()) { server ->
            val response = fetch<PlexSearchContainer>(server, "/hubs/search") {
                parameter("query", tmdbId.toString())
                parameter("includeGuids", "1")
            }
            response.hubs.flatMap { it.metadata + it.directories }.any { item ->
                item.type == targetType && extractTmdbId(item.guids) == tmdbId
            }
        }.any { it?.getOrNull() == true }
    }

    override suspend fun getContinueWatching(limit: Int): List<WatchProgress> {
        if (limit <= 0) return emptyList()
        val items = checkServers(savedServers.connections()) { server ->
            fetch<PlexOnDeck>(server, "/library/onDeck") {
                parameter("includeGuids", "1")
                parameter("X-Plex-Container-Start", "0")
                parameter("X-Plex-Container-Size", limit.toString())
            }.metadata
        }.flatMap { it?.getOrNull().orEmpty() }

        return items.mapNotNull { item ->
            val tmdbId = extractTmdbId(item.guids) ?: return@mapNotNull null
            val duration = item.duration ?: return@mapNotNull null
            val viewOffset = item.viewOffset ?: 0L
            WatchProgress(
                mediaId = tmdbId.toString(),
                mediaType = if (item.type == "movie") MediaType.MOVIE else MediaType.SERIES,
                title = item.title,
                posterUrl = null,
                backdropUrl = null,
                positionMs = viewOffset,
                durationMs = duration,
                updatedAt = Clock.System.now().toEpochMilliseconds(),
            )
        }.distinctBy { it.mediaType to it.mediaId }.take(limit)
    }

    private fun extractTmdbId(guids: List<PlexGuid>): Int? {
        return guids.firstOrNull { it.id.startsWith("tmdb://") }
            ?.id?.removePrefix("tmdb://")?.toIntOrNull()
    }

    companion object {
        private const val PAGE_SIZE = 60
        private val IMDB_ID = Regex("tt[0-9]+")
        // Only these server-owned IVA paths may resolve an online clip. External
        // media targets are returned without saved server credentials.
        private val IVA_PART_PATH = Regex("/services/iva/assets/[0-9]+/video\\.mp4(?:\\?(?:fmt|bitrate)=[0-9]+(?:&(?:fmt|bitrate)=[0-9]+)*)?")
        private val PART_PATH = Regex("/library/parts/[0-9]+/(?:[0-9]+/)?file(?:\\.[A-Za-z0-9]+)?")
        private val ARTWORK_PATH = Regex("/library/(?:metadata|people)/[0-9]+/(?:thumb|art|clearLogo)(?:/[0-9]+)?")
    }
}

typealias PlexLibrarySection = ServerLibrarySection
typealias PlexLibraryEntry = ServerLibraryEntry
typealias PlexLibraryArtwork = ServerLibraryArtwork
typealias PlexLibraryPerson = ServerLibraryPerson
typealias PlexLibraryTrack = ServerLibraryTrack
typealias PlexLibraryTrailer = ServerLibraryTrailer
typealias PlexLibraryShelf = ServerLibraryShelf
typealias PlexLibraryDetail = ServerLibraryDetail
typealias PlexLibraryPage = ServerLibraryPage

data class PlexCatalogAvailability(val titleAvailable: Boolean, val checkedEpisodes: Set<Int>, val availableEpisodes: Set<Int>) {
    fun episodeAvailability(episode: Int): Boolean? = (episode in availableEpisodes).takeIf { episode in checkedEpisodes }
}

class PlexCatalogMatch internal constructor(
    internal val id: String, internal val tmdbId: Int?, internal val imdbId: String?,
    internal val type: MediaType, internal val ratingKeyOptions: Map<String, List<String>>,
) {
    internal val ratingKeys = ratingKeyOptions.mapValues { it.value.firstOrNull() }
    internal val ratingKey: String? get() = ratingKeys.values.firstOrNull { it != null }
}

class PlexMediaPlayback internal constructor(
    val url: String, val title: String, internal val headers: Map<String, String>, val audioLanguages: List<String>, val server: PlexServer,
    val initialAudioIndex: Int? = null, val initialSubtitleIndex: Int? = null, val subtitlesEnabled: Boolean? = null,
    val sourceLabel: String = server.name,
    val audioDescription: String? = null, val subtitleDescription: String? = null,
    val nativeFallback: PlexPlaybackFallback? = null,
    val audioOptions: List<ServerLibraryTrack> = emptyList(), val subtitleOptions: List<ServerLibraryTrack> = emptyList(),
    internal val versionRef: PlexVersionRef? = null,
    internal val isUhd: Boolean = false,
    val qualityPlan: PlexPlaybackQuality? = null,
) {
    internal fun withLabel(label: String) = PlexMediaPlayback(url, title, headers, audioLanguages, server,
        initialAudioIndex, initialSubtitleIndex, subtitlesEnabled, label, audioDescription, subtitleDescription, nativeFallback,
        audioOptions, subtitleOptions, versionRef, isUhd, qualityPlan)
    /** The player must attach these headers only on the origin of [url]. */
    fun requestHeadersForPlayer(): Map<String, String> = headers.toMap()
}

/** Session-only. Neither the authenticated headers nor playable URLs belong in navigation or preferences. */
class PlexPlaybackQuality internal constructor(val initialHeight: Int, val options: List<PlexQualityOption>)

class PlexQualityRequest internal constructor(val url: String, val headers: Map<String, String>)

class PlexQualityOption internal constructor(
    val height: Int, val transcoded: Boolean, val bitrateKbps: Int,
    val audio: List<ServerLibraryTrack>, val subtitles: List<ServerLibraryTrack>,
    private val resolve: (String?, String?) -> PlexQualityRequest,
) {
    fun request(audioLanguage: String?, subtitleLanguage: String?, subtitlesOff: Boolean): PlexQualityRequest {
        fun match(tracks: List<ServerLibraryTrack>, language: String?) = language?.takeIf { it.isNotBlank() }?.let { tag ->
            tracks.firstOrNull { PlaybackTrackSelection.languageMatches(it.language, tag) }?.id
        }
        return resolve(match(audio, audioLanguage), if (subtitlesOff) "0" else match(subtitles, subtitleLanguage))
    }
}

internal data class PlexVersionRef(val ratingKey: String, val partKeys: List<String>)

class PlexPlaybackFallback internal constructor(val url: String, val headers: Map<String, String>,
    val audioIndex: Int?, val subtitlesEnabled: Boolean?,
    val originalUrl: String? = null, val originalAudioIndex: Int? = null,
    val originalSubtitleIndex: Int? = null, val originalSubtitlesEnabled: Boolean? = null)

private fun String.isRatingKey() = isNotEmpty() && all { it in '0'..'9' }

// ── Plex API response models ──


@Serializable
private data class PlexSections(@SerialName("Directory") val directories: List<PlexLibrarySection> = emptyList())

@Serializable private data class PlexFilterChoices(@SerialName("Directory") val directories: List<PlexFilterChoice> = emptyList())
@Serializable private data class PlexFilterChoice(val key: JsonPrimitive? = null, val title: String = "")
private fun PlexFilterChoice.filterValue(section: String, field: String): String? {
    val value = key?.contentOrNull ?: return null
    if (value.isRatingKey()) return value
    if (!value.startsWith("/library/sections/$section/all?")) return null
    return runCatching { URLBuilder("https://filter.invalid$value").build().parameters[field] }
        .getOrNull()?.takeIf { it.isRatingKey() }
}

@Serializable
private data class PlexItems(
    @SerialName("Metadata") val metadata: List<PlexMetadataItem> = emptyList(),
    val totalSize: Int? = null,
)

@Serializable
private data class PlexMediaContainer<T>(
    @SerialName("MediaContainer") val mediaContainer: T,
)

@Serializable
private data class PlexOnDeck(
    @SerialName("Metadata") val metadata: List<PlexMetadataItem> = emptyList(),
)

@Serializable
private data class PlexSearchContainer(
    @SerialName("Hub") val hubs: List<PlexHub> = emptyList(),
)

@Serializable
private data class PlexHub(
    val hubIdentifier: String = "",
    val title: String = "",
    @SerialName("Metadata") val metadata: List<PlexMetadataItem> = emptyList(),
    @SerialName("Directory") val directories: List<PlexMetadataItem> = emptyList(),
)

@Serializable
private data class PlexMetadataItem(
    val editionTitle: String = "",
    val title: String = "",
    val type: String = "",
    val year: Int? = null,
    val ratingKey: String = "",
    val guid: String = "",
    val index: Int? = null,
    val childCount: Int? = null,
    val leafCount: Int? = null,
    val originallyAvailableAt: String? = null,
    val duration: Long? = null,
    val viewOffset: Long? = null,
    val thumb: String = "",
    val parentThumb: String = "",
    val grandparentThumb: String = "",
    val parentRatingKey: String = "", val grandparentRatingKey: String = "",
    val parentTitle: String = "", val grandparentTitle: String = "", val parentIndex: Int? = null,
    val art: String = "",
    val summary: String = "",
    val tagline: String = "",
    val contentRating: String = "",
    val rating: Double? = null,
    val audienceRating: Double? = null,
    val ratingImage: String = "",
    val audienceRatingImage: String = "",
    val clearLogo: String = "",
    val userRating: Double? = null,
    val viewCount: Int = 0,
    val extraType: Int? = null,
    @SerialName("Rating") val ratings: List<PlexRating> = emptyList(),
    @SerialName("Image") val images: List<PlexImage> = emptyList(),
    @SerialName("Extras") val extras: PlexItems? = null,
    @SerialName("Related") val related: PlexSearchContainer? = null,
    @SerialName("Genre") val genres: List<PlexTag> = emptyList(),
    @SerialName("Director") val directors: List<PlexTag> = emptyList(),
    @SerialName("Role") val roles: List<PlexTag> = emptyList(),
    @SerialName("Guid") val guids: List<PlexGuid> = emptyList(),
    @SerialName("Media") val media: List<PlexMediaVersion> = emptyList(),
)

@Serializable
private data class PlexMediaVersion(
    val duration: Long? = null,
    val videoResolution: String = "",
    val width: Int? = null,
    val height: Int? = null,
    val videoCodec: String = "",
    val videoProfile: String = "",
    val container: String = "",
    val bitrate: Int? = null,
    @SerialName("Part") val parts: List<PlexMediaPart> = emptyList(),
) {
    fun versionId(): String = com.torve.domain.player.MediaIdentityFactory.stableHash(parts.joinToString("\n") { it.key })

    fun playbackHeight(): Int = when (quality()) {
        "4K" -> 2160
        "1080p" -> 1080
        "720p" -> 720
        "SD" -> 480
        else -> 0
    }

    fun quality(): String? = when (videoResolution.lowercase()) {
        "4k", "uhd", "2160", "2160p" -> "4K"
        "1080", "1080p", "1080i" -> "1080p"
        "720", "720p" -> "720p"
        "sd", "480", "576" -> "SD"
        else -> when {
            (width ?: 0) >= 3800 || (height ?: 0) >= 2000 -> "4K"
            (height ?: 0) >= 1000 -> "1080p"
            (height ?: 0) >= 700 -> "720p"
            (height ?: 0) > 0 -> "SD"
            else -> null
        }
    }

    fun dynamicRange(): String? {
        val video = parts.flatMap { it.streams }.firstOrNull { it.streamType == 1 }
        return when {
            video?.doviPresent?.toString() in setOf("true", "1") -> "Dolby Vision"
            video?.colorTrc == "smpte2084" -> "HDR10"
            video?.colorTrc == "arib-std-b67" -> "HLG"
            else -> null
        }
    }

    fun videoDescription(): String? =
        listOfNotNull(quality(), dynamicRange(), videoCodec.uppercase().takeIf { it.isNotBlank() },
            videoProfile.takeIf { it.isNotBlank() }).joinToString(" · ").takeIf { it.isNotBlank() }

    fun containerName(): String = container.ifBlank {
        parts.firstOrNull()?.key?.substringAfterLast('.', "").orEmpty()
    }.lowercase()

    fun sourceDescription(): String? = listOfNotNull(videoDescription(), containerName().uppercase().takeIf { it.isNotBlank() },
        bitrate?.takeIf { it > 0 }?.let { "$it kbps" })
        .joinToString(" · ").takeIf { it.isNotBlank() }

    fun trackDescriptions(type: Int): String? = parts.flatMap { it.streams }.filter { it.streamType == type }
        .mapNotNull { it.trackDescription() }.distinct().joinToString(", ").takeIf { it.isNotBlank() }

    fun audioLanguages(): List<String> = parts.map { part ->
        part.streams.filter { it.streamType == 2 }.mapNotNull { it.audioLanguage() }.distinct()
    }.reduceOrNull { languages, nextPart -> languages.filter(nextPart::contains) }.orEmpty()
}

@Serializable
private data class PlexMediaPart(
    val duration: Long? = null,
    val id: Int? = null,
    val key: String = "",
    val exists: Boolean? = null,
    val accessible: Boolean? = null,
    val size: Long? = null,
    @SerialName("Stream") val streams: List<PlexMediaStream> = emptyList(),
) {
    fun tracks(type: Int): List<PlexLibraryTrack> {
        var embeddedIndex = 0
        return streams.filter { it.streamType == type }.mapNotNull { stream ->
            val index = if (stream.key.isBlank()) embeddedIndex++ else null
            val id = stream.id ?: return@mapNotNull null
            PlexLibraryTrack(id.toString(), stream.trackDescription() ?: "Track ${index?.plus(1) ?: id}",
                stream.audioLanguage(), index, stream.selected?.toString() in setOf("true", "1"))
        }
    }
}

@Serializable
private data class PlexMediaStream(
    val id: Int? = null,
    val key: String = "",
    val selected: JsonElement? = null,
    val streamType: Int? = null,
    val languageTag: String? = null,
    val languageCode: String? = null,
    val language: String? = null,
    val displayTitle: String = "",
    val title: String = "",
    val codec: String = "",
    val channels: Int? = null,
    val colorTrc: String = "",
    @SerialName("DOVIPresent") val doviPresent: kotlinx.serialization.json.JsonElement? = null,
) {
    fun trackDescription(): String? = displayTitle.takeIf { it.isNotBlank() } ?: listOfNotNull(
        language?.takeIf { it.isNotBlank() } ?: languageTag ?: languageCode,
        title.takeIf { it.isNotBlank() }, codec.uppercase().takeIf { it.isNotBlank() },
        channels?.takeIf { it > 0 }?.let { "$it ch" },
    ).joinToString(" · ").takeIf { it.isNotBlank() }

    fun audioLanguage(): String? = sequenceOf(languageTag, languageCode, language).filterNotNull().firstNotNullOfOrNull {
        val code = it.trim().replace('_', '-').lowercase()
        SourceLanguages.normalize(code)?.lowercase() ?: code.takeIf {
            LANGUAGE_TAG.matches(it) && it.substringBefore('-') !in setOf("und", "zxx", "mul")
        }
    }

    companion object {
        private val LANGUAGE_TAG = Regex("[a-z]{2,3}(-[a-z0-9]{2,8})*")
    }
}

@Serializable
private data class PlexGuid(
    val id: String = "",
)

@Serializable
private data class PlexTag(val tag: String = "", val role: String = "", val thumb: String = "", val id: Int? = null)

@Serializable private data class PlexImage(val type: String = "", val url: String = "")
@Serializable private data class PlexRating(val image: String = "", val value: Double? = null)

private fun PlexMetadataItem.mediaItem(server: String): MediaItem {
    // Episode/season GUIDs identify those records, not a movie or their parent show.
    val identities = if (type in setOf("movie", "show"))
        guids.map { it.id } + guid.substringBefore('?').removePrefix("com.plexapp.agents.") else emptyList()
    val imdb = identities.firstOrNull { it.matches(Regex("imdb://tt[0-9]+")) }?.removePrefix("imdb://")
    val tmdb = identities.firstOrNull { it.matches(Regex("tmdb://[1-9][0-9]*")) }?.removePrefix("tmdb://")?.toIntOrNull()
    var mapped = MediaRatings()
    for ((image, value) in (listOf(PlexRating(ratingImage, rating), PlexRating(audienceRatingImage, audienceRating)) + ratings)) {
        if (value == null || !value.isFinite() || value !in 0.0..10.0) continue
        mapped = when {
            image.startsWith("imdb://") -> mapped.copy(imdbScore = value.toFloat())
            image.startsWith("themoviedb://") -> mapped.copy(tmdbScore = value.toFloat())
            image.startsWith("rottentomatoes://image.rating.upright") || image.startsWith("rottentomatoes://image.rating.spilled") -> mapped.copy(rtAudienceScore = (value * 10).toInt())
            image.startsWith("rottentomatoes://") -> mapped.copy(rottenTomatoesScore = (value * 10).toInt())
            else -> mapped
        }
    }
    val source = "plex:" + MediaIdentityFactory.stableHash(server)
    return MediaItem(id = tmdb?.toString() ?: imdb ?: "$source:$ratingKey", tmdbId = tmdb, imdbId = imdb,
        type = if (type == "movie") MediaType.MOVIE else MediaType.SERIES,
        title = title, year = year, overview = summary, tagline = tagline,
        runtime = duration?.let { (it / 60_000).toInt() },
        genres = genres.mapIndexed { index, genre -> Genre(-index - 1, genre.tag) },
        director = directors.map { it.tag }.filter(String::isNotBlank).joinToString(", ").takeIf(String::isNotBlank),
        ratings = mapped.takeIf { it != MediaRatings() }, metadataSourceKey = source)
}
