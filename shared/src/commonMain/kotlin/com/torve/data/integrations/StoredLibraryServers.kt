package com.torve.data.integrations

import com.torve.domain.integrations.IntegrationSecretKey
import com.torve.domain.integrations.IntegrationSecretStore
import com.torve.domain.repository.PreferencesRepository
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class PlexServer(val url: String, val name: String)

internal fun normalizePlexServerUrl(value: String): String? = normalizeLibraryServerUrl(value)

internal fun normalizeLibraryServerUrl(value: String): String? {
    val input = value.trim().trimEnd('/')
    if (!input.startsWith("http://", true) && !input.startsWith("https://", true)) return null
    if ('?' in input || '#' in input) return null
    val url = runCatching { Url(input) }.getOrNull() ?: return null
    if (url.protocol !in setOf(URLProtocol.HTTP, URLProtocol.HTTPS) || url.host.isBlank() ||
        url.user != null || url.password != null) return null
    return url.toString().trimEnd('/')
}

@Serializable
internal class LibraryServerCredentials(val url: String, val token: String, val name: String,
    val plexAccountServerId: String? = null, val alternateUrls: List<String> = emptyList()) {
    fun summary() = LibraryServer(url, name)
}

@Serializable
private data class SavedLibraryServers(val servers: List<LibraryServerCredentials> = emptyList(), val removedLegacyUrls: Set<String> = emptySet())

internal class StoredLibraryServers(
    private val prefs: PreferencesRepository,
    private val secrets: IntegrationSecretStore,
    private val secretKey: IntegrationSecretKey = IntegrationSecretKey.PLEX_ACCESS_TOKEN,
    private val legacyServerUrl: String = "plex_server_url",
    private val configuredKey: String? = PLEX_SERVERS_CONFIGURED,
) {
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun savedConnections(): List<LibraryServerCredentials> = lock.withLock { records().servers }

    suspend fun connections(): List<LibraryServerCredentials> = lock.withLock { readConnections() }

    suspend fun save(url: String, name: String, token: String) = lock.withLock {
        val stored = records()
        val saved = stored.servers.toMutableList()
        val record = LibraryServerCredentials(url, token, libraryServerName(url, name))
        val index = saved.indexOfFirst { it.url == url }
        if (index < 0) saved += record else saved[index] = record
        write(stored.copy(servers = saved))
    }

    /** Account discovery is one snapshot. Manual connections remain independent. */
    suspend fun replacePlexAccountServers(servers: List<LibraryServerCredentials>) = lock.withLock {
        val stored = records()
        val urls = servers.flatMap { listOf(it.url) + it.alternateUrls }.toSet()
        val manual = stored.servers.filter { it.plexAccountServerId == null && it.url !in urls }
        val legacy = legacyConnection()
        val importedUrls = (stored.servers.filter { it.plexAccountServerId != null } + servers)
            .flatMap { listOf(it.url) + it.alternateUrls }.toSet()
        val removedLegacy = if (legacy != null && legacy.url in importedUrls) stored.removedLegacyUrls + legacy.url else stored.removedLegacyUrls
        write(stored.copy(servers = manual + servers, removedLegacyUrls = removedLegacy))
    }

    suspend fun removeSavedConnection(url: String) = lock.withLock {
        val stored = records()
        val remaining = stored.servers.filterNot { it.url == url }
        if (remaining.size != stored.servers.size) write(stored.copy(servers = remaining))
    }

    suspend fun remove(url: String) = lock.withLock {
        val stored = records()
        val existing = legacyConnection()
        val removed = stored.servers.firstOrNull { it.url == url }
        val remaining = stored.servers.filterNot { it.url == url }
        val removesLegacy = existing != null && (existing.url == url || existing.url in removed?.alternateUrls.orEmpty())
        val removedLegacy = if (removesLegacy) stored.removedLegacyUrls + existing!!.url else stored.removedLegacyUrls
        if (remaining.size != stored.servers.size || removedLegacy != stored.removedLegacyUrls) {
            write(SavedLibraryServers(remaining, removedLegacy))
        }
        if (removesLegacy) {
            secrets.remove(secretKey)
            prefs.setString(legacyServerUrl, "")
        }
    }

    private suspend fun readConnections(): List<LibraryServerCredentials> {
        val stored = records()
        val saved = stored.servers
        val legacy = legacyConnection()?.takeUnless { it.url in stored.removedLegacyUrls } ?: return saved
        val current = saved.firstOrNull { it.url == legacy.url || legacy.url in it.alternateUrls } ?: legacy
        return listOf(current) + saved.filterNot { it.url == current.url }
    }

    private suspend fun legacyConnection(): LibraryServerCredentials? {
        val url = prefs.getString(legacyServerUrl)?.let(::normalizePlexServerUrl) ?: return null
        val token = secrets.get(secretKey)?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return LibraryServerCredentials(url, token, libraryServerName(url, ""))
    }

    private suspend fun records(): SavedLibraryServers =
        secrets.get(secretKey, SERVERS_SLOT)?.let {
            json.decodeFromString<SavedLibraryServers>(it)
        } ?: SavedLibraryServers()

    private suspend fun write(records: SavedLibraryServers) {
        if (records.servers.isEmpty() && records.removedLegacyUrls.isEmpty()) secrets.remove(secretKey, SERVERS_SLOT)
        else secrets.put(secretKey, json.encodeToString(records), SERVERS_SLOT)
        configuredKey?.let { prefs.setString(it, records.servers.isNotEmpty().toString()) }
    }

    companion object {
        private const val SERVERS_SLOT = "servers_v1"
    }
}

internal const val PLEX_SERVERS_CONFIGURED = "plex_servers_configured"
