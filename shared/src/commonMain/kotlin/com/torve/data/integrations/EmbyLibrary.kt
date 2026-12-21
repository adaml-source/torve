package com.torve.data.integrations

import com.torve.data.auth.UserIdProvider
import com.torve.data.auth.checkPersonalScope
import com.torve.data.auth.withPersonalDataScope
import com.torve.data.profile.FamilyControls
import com.torve.domain.device.DeviceIdProvider
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.security.SecureStorage
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.encodedPath
import io.ktor.http.URLBuilder
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.util.hex
import io.ktor.util.sha1
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class EmbyAvailability(val titleAvailable: Boolean, val episodeKeys: Set<String>, val complete: Boolean = true) {
    val titleStatus: Boolean? get() = if (titleAvailable) true else false.takeIf { complete }
    fun episodeStatus(key: String): Boolean? = if (key in episodeKeys) true else false.takeIf { complete }
}
class EmbyPlayback internal constructor(val url: String, val headers: Map<String, String>, val owner: String,
    val server: LibraryServer)
data class EmbyLibraryEntry(val id: String, val title: String, val type: String, val year: Int?, val folder: Boolean)
data class EmbyLibraryPage(val entries: List<EmbyLibraryEntry>, val nextOffset: Int?)

/** Emby sessions belong to the Torve profile, device, and server that issued the token. */
class EmbyLibrary(
    client: HttpClient,
    private val secrets: SecureStorage,
    private val users: UserIdProvider,
    private val family: FamilyControls,
    private val device: DeviceIdProvider,
) {
    private val http = client.config {
        followRedirects = false
        expectSuccess = false
        install(Logging) { level = LogLevel.NONE }
    }
    private val json = Json { ignoreUnknownKeys = true }
    private val sessionLock = Mutex()

    private fun storageKey() = "emby_session_" + hex(sha1(users.currentDataUserId().encodeToByteArray()))

    fun allowed(): Boolean = users.currentDataUserIdOrNull() != null &&
        family.state.value.let { it.loaded && !it.needsUnlock && !it.isKids }

    private suspend fun sessions(): List<EmbySession> = secrets.getString(storageKey())?.let { stored ->
        runCatching { json.decodeFromString<List<EmbySession>>(stored) }
            .getOrElse { listOf(json.decodeFromString<EmbySession>(stored)) }
    }.orEmpty()

    suspend fun servers(): List<LibraryServer> = users.withPersonalDataScope {
        if (users.currentDataUserIdOrNull() == null) emptyList() else sessions().map(EmbySession::summary)
    }

    internal suspend fun serverLibraryConnection(serverUrl: String): ServerLibraryApiConnection? {
        if (!allowed()) return null
        val session = sessions().firstOrNull { it.serverUrl == serverUrl } ?: return null
        return ServerLibraryApiConnection("emby", serverUrl, session.apiBase, session.userId,
            mapOf(HttpHeaders.Authorization to session.authorization, "X-Emby-Token" to session.token))
    }

    /** Use the current user's endpoint. Public server info cannot validate a session. */
    suspend fun probeSavedServers(): com.torve.domain.integrations.ConnectionProbeResult? = users.withPersonalDataScope {
        if (!allowed()) return@withPersonalDataScope null
        val current = sessions()
        for (session in current) {
            val result = authenticatedProbe {
                http.get("${session.apiBase}/Users/${session.userId.safeId()}") {
                    header(HttpHeaders.Authorization, session.authorization)
                    header("X-Emby-Token", session.token)
                }.status
            }
            users.checkPersonalScope()
            if (!allowed() || current != sessions()) return@withPersonalDataScope null
            if (result != com.torve.domain.integrations.ConnectionProbeResult.CONNECTED) return@withPersonalDataScope result
        }
        com.torve.domain.integrations.ConnectionProbeResult.CONNECTED.takeIf { current.isNotEmpty() }
    }

    suspend fun serverUrl(): String? = servers().firstOrNull()?.url

    suspend fun libraryPage(serverUrl: String, parentId: String?, offset: Int): EmbyLibraryPage? = users.withPersonalDataScope {
        if (!allowed()) return@withPersonalDataScope null
        require(offset >= 0)
        val current = sessions()
        val connected = current.firstOrNull { it.serverUrl == serverUrl } ?: return@withPersonalDataScope null
        val response = http.get("${connected.apiBase}/Users/${connected.userId.safeId()}/Items") {
            header(HttpHeaders.Authorization, connected.authorization); header("X-Emby-Token", connected.token)
            parentId?.let { parameter("ParentId", it.safeId()) }
            parameter("StartIndex", offset); parameter("Limit", 100); parameter("Recursive", false)
            parameter("SortBy", "SortName"); parameter("SortOrder", "Ascending")
            parameter("IsPlaceHolder", false); parameter("IsMissing", false)
        }
        check(response.status.isSuccess()) { "Could not load the Emby library." }
        val page = response.body<EmbyItems>()
        users.checkPersonalScope()
        if (!allowed() || current != sessions()) return@withPersonalDataScope null
        val entries = page.items.filter { !it.missing && !it.placeholder && it.name.isNotBlank() }.map {
            EmbyLibraryEntry(it.id, it.name, it.type, it.year, it.folder || it.type in setOf("Series", "Season", "CollectionFolder", "Folder", "BoxSet"))
        }
        EmbyLibraryPage(entries, (offset + page.items.size).takeIf { page.items.isNotEmpty() && it < page.total })
    }

    suspend fun libraryPlayback(serverUrl: String, itemId: String): LibraryServerPlayback? = users.withPersonalDataScope {
        if (!allowed()) return@withPersonalDataScope null
        val current = sessions()
        val connected = current.firstOrNull { it.serverUrl == serverUrl } ?: return@withPersonalDataScope null
        val response = http.get("${connected.apiBase}/Users/${connected.userId.safeId()}/Items/${itemId.safeId()}") {
            header(HttpHeaders.Authorization, connected.authorization); header("X-Emby-Token", connected.token)
        }
        check(response.status.isSuccess()) { "Could not open this Emby item." }
        val item = response.body<EmbyItem>()
        if (item.id != itemId || item.missing || item.placeholder || item.type !in setOf("Movie", "Episode", "Video")) return@withPersonalDataScope null
        val playback = playbackItem(connected, itemId)
        users.checkPersonalScope()
        if (!allowed() || current != sessions()) return@withPersonalDataScope null
        LibraryServerPlayback(playback.server, playback.url, playback.headers, "Emby")
    }

    @Throws(Exception::class)
    suspend fun connect(serverUrl: String, username: String, password: String, name: String = ""): String = users.withPersonalDataScope {
        check(allowed()) { "Emby is unavailable for this profile." }
        require(username.isNotBlank()) { "Enter your Emby username." }
        val base = requireNotNull(normalizeLibraryServerUrl(serverUrl)) { "Enter a valid Emby server URL." }
        val apiBase = if (Url(base).encodedPath.endsWith("/emby", ignoreCase = true)) base else "$base/emby"
        val deviceId = hex(sha1("torve-emby\n${device.getDeviceId()}\n${users.currentDataUserId()}".encodeToByteArray()))
        val auth = "Emby Client=\"Torve\", Device=\"Torve\", DeviceId=\"$deviceId\", Version=\"1.0\""
        sessionLock.withLock {
            users.checkPersonalScope()
            val response = http.post("$apiBase/Users/AuthenticateByName") {
                header(HttpHeaders.Authorization, auth)
                contentType(ContentType.Application.Json)
                setBody(EmbyLogin(username.trim(), password))
            }
            check(response.status.isSuccess()) {
                if (response.status == HttpStatusCode.Unauthorized || response.status == HttpStatusCode.Forbidden)
                    "Emby rejected the sign-in. Check your account and server access."
                else "Couldn’t sign in to Emby. Check the server URL."
            }
            val login = response.body<EmbyLoginResult>()
            check(login.accessToken.isNotBlank() && login.user.id.isNotBlank()) { "Emby didn’t return a user session." }
            users.checkPersonalScope()
            check(allowed()) { "Emby is unavailable for this profile." }
            val userId = login.user.id.safeId()
            val authorizedUser = "$auth, UserId=\"$userId\""
            val current = sessions().toMutableList()
            val index = current.indexOfFirst { it.apiBase == apiBase }
            val saved = EmbySession(base, apiBase, userId, login.accessToken, authorizedUser, libraryServerName(base, name))
            if (index == -1) current.add(saved) else current[index] = saved
            secrets.putString(storageKey(), json.encodeToString(current))
        }
        base
    }

    suspend fun disconnect(serverUrl: String? = null) = users.withPersonalDataScope {
        check(allowed()) { "Emby is unavailable for this profile." }
        sessionLock.withLock {
            val current = sessions()
            val connected = current.firstOrNull { serverUrl == null || it.serverUrl == serverUrl } ?: return@withLock
            users.checkPersonalScope()
            val remaining = current - connected
            if (remaining.isEmpty()) secrets.remove(storageKey())
            else secrets.putString(storageKey(), json.encodeToString(remaining))
            try {
                kotlinx.coroutines.withTimeoutOrNull(3_000L) {
                    http.post("${connected.apiBase}/Sessions/Logout") {
                        header(HttpHeaders.Authorization, connected.authorization)
                        header("X-Emby-Token", connected.token)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Local disconnection also succeeds while the server is offline.
            }
        }
    }

    suspend fun availability(item: MediaItem): EmbyAvailability? = users.withPersonalDataScope {
        if (!allowed() || !item.canCheckPersonalLibrary()) return@withPersonalDataScope null
        val current = sessions()
        val results = current.checkLibraryServers { availability(it, item) }
        users.checkPersonalScope()
        if (!allowed() || current != sessions() || results.all { it == null }) return@withPersonalDataScope null
        val checked = results.filterNotNull()
        EmbyAvailability(checked.any { it.titleAvailable }, checked.flatMap { it.episodeKeys }.toSet(),
            complete = checked.size == current.size)
    }

    private suspend fun availability(connected: EmbySession, item: MediaItem): EmbyAvailability {
        val match = findItem(connected, item) ?: return EmbyAvailability(false, emptySet())
        val keys = if (item.type == MediaType.SERIES) episodes(connected, match.id).mapNotNull { episode ->
            val season = episode.season ?: return@mapNotNull null
            val number = episode.index ?: return@mapNotNull null
            "s${season}e$number"
        }.toSet() else emptySet()
        return EmbyAvailability(true, keys)
    }

    suspend fun playback(item: MediaItem, season: Int?, episode: Int?, serverUrl: String? = null): EmbyPlayback? =
        playbackOptions(item, season, episode, serverUrl).firstOrNull()

    suspend fun playbackOptions(item: MediaItem, season: Int?, episode: Int?, serverUrl: String? = null): List<EmbyPlayback> =
        users.withPersonalDataScope {
            if (!allowed() || !item.canCheckPersonalLibrary()) return@withPersonalDataScope emptyList()
            val current = sessions()
            val candidates = current.filter { serverUrl == null || it.serverUrl == serverUrl }
            val results = candidates.checkLibraryServers { playback(it, item, season, episode) }
            users.checkPersonalScope()
            if (allowed() && current == sessions()) results.filterNotNull() else emptyList()
        }

    suspend fun serverPlaybackOptions(item: MediaItem, season: Int?, episode: Int?, serverUrl: String? = null): List<LibraryServerPlayback> =
        playbackOptions(item, season, episode, serverUrl).map { LibraryServerPlayback(it.server, it.url, it.headers, "Emby") }

    private suspend fun playback(connected: EmbySession, item: MediaItem, season: Int?, episode: Int?): EmbyPlayback? {
        if (item.type == MediaType.SERIES && (season == null || episode == null)) return null
        return catalogItemId(connected, item, season, episode)?.let { playbackItem(connected, it) }
    }

    internal suspend fun catalogItemId(item: MediaItem, season: Int?, episode: Int?, serverUrl: String): String? {
        if (!allowed()) return null
        val connection = sessions().firstOrNull { it.serverUrl == serverUrl } ?: return null
        return catalogItemId(connection, item, season, episode)
    }

    private suspend fun catalogItemId(connected: EmbySession, item: MediaItem, season: Int?, episode: Int?): String? {
        val match = findItem(connected, item) ?: return null
        if (item.type != MediaType.SERIES || season == null && episode == null) return match.id
        if (season == null || episode == null) return null
        return episodes(connected, match.id, season).firstOrNull { it.season == season && it.index == episode }?.id
    }

    private suspend fun playbackItem(connected: EmbySession, id: String): EmbyPlayback {
        val info = http.get("${connected.apiBase}/Items/${id.safeId()}/PlaybackInfo") {
            header(HttpHeaders.Authorization, connected.authorization)
            header("X-Emby-Token", connected.token)
            parameter("UserId", connected.userId)
        }
        check(info.status.isSuccess()) { "Emby could not open this video." }
        val playback = info.body<EmbyPlaybackInfo>()
        val source = playback.mediaSources.firstOrNull { it.supportsDirectPlay && it.id.isNotBlank() }
            ?: error("Emby did not provide a direct-play version of this video.")
        val url = URLBuilder("${connected.apiBase}/Videos/${id.safeId()}/stream").apply {
            parameters.append("Static", "true")
            parameters.append("MediaSourceId", source.id)
            parameters.append("PlaySessionId", playback.sessionId)
        }.buildString()
        return EmbyPlayback(url, mapOf(HttpHeaders.Authorization to connected.authorization, "X-Emby-Token" to connected.token),
            users.currentDataUserId(), connected.summary())
    }

    private suspend fun findItem(session: EmbySession, item: MediaItem): EmbyItem? {
        val type = if (item.type == MediaType.SERIES) "Series" else "Movie"
        val tmdb = item.tmdbId?.takeIf { it > 0 }?.toString()
        val imdb = item.libraryImdbId()
        val ids = listOfNotNull(tmdb?.let { "tmdb.$it" }, imdb?.let { "imdb.$it" })
        if (ids.isEmpty()) return null
        val response = http.get("${session.apiBase}/Items") {
            header(HttpHeaders.Authorization, session.authorization)
            header("X-Emby-Token", session.token)
            parameter("UserId", session.userId)
            parameter("IncludeItemTypes", type)
            parameter("AnyProviderIdEquals", ids.joinToString(","))
            parameter("Fields", "ProviderIds")
            parameter("Recursive", true)
            parameter("IsPlaceHolder", false)
        }
        check(response.status.isSuccess()) { "Couldn’t check the Emby library." }
        return response.body<EmbyItems>().items.firstOrNull { entry ->
            if (!entry.type.equals(type, true) || entry.placeholder || entry.missing) return@firstOrNull false
            val providers = entry.providers.mapKeys { it.key.lowercase() }
            (tmdb != null && providers["tmdb"] == tmdb) ||
                ((tmdb == null || providers["tmdb"].isNullOrBlank()) && imdb != null && providers["imdb"] == imdb)
        }
    }

    private suspend fun episodes(session: EmbySession, id: String, season: Int? = null): List<EmbyItem> {
        val response = http.get("${session.apiBase}/Shows/${id.safeId()}/Episodes") {
            header(HttpHeaders.Authorization, session.authorization)
            header("X-Emby-Token", session.token)
            parameter("UserId", session.userId)
            season?.let { parameter("Season", it) }
            parameter("IsPlaceHolder", false)
            parameter("IsMissing", false)
        }
        check(response.status.isSuccess()) { "Couldn’t check episodes on Emby." }
        return response.body<EmbyItems>().items.filter { it.type.equals("Episode", true) && !it.placeholder && !it.missing }
    }
}

private fun String.safeId(): String = also { require(it.isNotEmpty() && it.all { ch -> ch.isLetterOrDigit() || ch in "-_" }) }

@Serializable private data class EmbySession(val serverUrl: String, val apiBase: String, val userId: String,
    val token: String, val authorization: String, val name: String = "") {
    fun summary() = LibraryServer(serverUrl, libraryServerName(serverUrl, name))
}
@Serializable private data class EmbyLogin(@SerialName("Username") val username: String, @SerialName("Pw") val password: String)
@Serializable private data class EmbyLoginResult(@SerialName("AccessToken") val accessToken: String, @SerialName("User") val user: EmbyUser)
@Serializable private data class EmbyUser(@SerialName("Id") val id: String)
@Serializable private data class EmbyItems(@SerialName("Items") val items: List<EmbyItem>, @SerialName("TotalRecordCount") val total: Int = 0)
@Serializable private data class EmbyItem(
    @SerialName("Id") val id: String, @SerialName("Type") val type: String = "",
    @SerialName("Name") val name: String = "", @SerialName("ProductionYear") val year: Int? = null,
    @SerialName("IsFolder") val folder: Boolean = false,
    @SerialName("ProviderIds") val providers: Map<String, String> = emptyMap(),
    @SerialName("ParentIndexNumber") val season: Int? = null, @SerialName("IndexNumber") val index: Int? = null,
    @SerialName("IsMissing") val missing: Boolean = false, @SerialName("IsPlaceHolder") val placeholder: Boolean = false,
)
@Serializable private data class EmbyPlaybackInfo(@SerialName("PlaySessionId") val sessionId: String,
    @SerialName("MediaSources") val mediaSources: List<EmbyMediaSource>)
@Serializable private data class EmbyMediaSource(@SerialName("Id") val id: String,
    @SerialName("SupportsDirectPlay") val supportsDirectPlay: Boolean = false)
