package com.torve.data.integrations

import com.torve.data.auth.UserIdProvider
import com.torve.data.auth.checkPersonalScope
import com.torve.data.auth.withPersonalDataScope
import com.torve.domain.device.DeviceIdProvider
import com.torve.domain.integrations.IntegrationSecretKey
import com.torve.domain.integrations.IntegrationSecretStore
import com.torve.presentation.settings.SettingsRefreshNotifier
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import io.ktor.util.hex
import io.ktor.util.sha1
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.Clock
import kotlinx.serialization.Serializable

/** Plex authorization stays with the Torve profile that started it. */
class PlexAccountSignIn internal constructor(
    val authorizationUrl: String, val code: String,
    internal val pinId: Long, internal val clientId: String,
    internal val expiresAt: Long, internal val owner: String,
) {
    private val cancelled = MutableStateFlow(false)
    fun cancel() { cancelled.value = true }
    internal fun checkActive() {
        if (cancelled.value) throw CancellationException("Plex sign-in cancelled.")
    }
}

/** Account tokens go only to Plex. A shared server receives its resource-specific token. */
class PlexAccountConnection(
    client: HttpClient, private val secrets: IntegrationSecretStore,
    private val users: UserIdProvider, private val device: DeviceIdProvider,
    private val library: PlexLibraryOverlayService, private val notifier: SettingsRefreshNotifier,
) {
    private val http = client.config {
        followRedirects = false
        expectSuccess = false
        install(Logging) { level = LogLevel.NONE }
    }
    private val lock = Mutex()
    private val refreshTimes = mutableMapOf<String, Long>()

    suspend fun connected(): Boolean = users.withPersonalDataScope { accountToken() != null }

    suspend fun startSignIn(): PlexAccountSignIn = users.withPersonalDataScope {
        val owner = requireNotNull(users.currentDataUserIdOrNull()) { "Sign in to Torve first." }
        val clientId = clientId()
        val response = withTimeoutOrNull(15_000L) {
            http.post("$API/pins") {
                parameter("strong", "false")
                header(HttpHeaders.Accept, ContentType.Application.Json)
                header("X-Plex-Product", "Torve")
                header("X-Plex-Client-Identifier", clientId)
            }
        } ?: error("Couldn’t reach Plex. Try again.")
        check(response.status.isSuccess()) { "Couldn’t start Plex sign-in. Try again." }
        val pin = response.body<PlexAccountPin>()
        check(pin.id > 0 && pin.code.length == 4 && pin.code.all { it.isLetterOrDigit() }) { "Plex returned an invalid sign-in code." }
        PlexAccountSignIn("https://plex.tv/link/?pin=${pin.code.encodeURLParameter()}", pin.code, pin.id,
            clientId, Clock.System.now().toEpochMilliseconds() + pin.expiresIn.coerceIn(10, 600) * 1_000L, owner)
    }

    suspend fun finishSignIn(attempt: PlexAccountSignIn): Int = users.withPersonalDataScope {
        check(users.currentDataUserIdOrNull() == attempt.owner) { "Your profile changed. Start Plex sign-in again." }
        val remaining = attempt.expiresAt - Clock.System.now().toEpochMilliseconds()
        check(remaining > 0) { "The Plex code expired. Start sign-in again." }
        val token = withTimeoutOrNull(remaining) {
            while (true) {
                attempt.checkActive(); users.checkPersonalScope()
                val response = http.get("$API/pins/${attempt.pinId}") {
                    header(HttpHeaders.Accept, ContentType.Application.Json)
                    header("X-Plex-Client-Identifier", attempt.clientId)
                }
                check(response.status.isSuccess()) { "The Plex code expired. Start sign-in again." }
                val token = response.body<PlexAccountPin>().authToken?.trim()?.takeIf { it.isNotEmpty() }
                if (token != null) return@withTimeoutOrNull token
                delay(1_500)
            }
            @Suppress("UNREACHABLE_CODE") null
        } ?: error("The Plex code expired. Start sign-in again.")
        lock.withLock {
            val servers = discover(token)
            attempt.checkActive(); users.checkPersonalScope()
            secrets.put(IntegrationSecretKey.PLEX_ACCESS_TOKEN, token, ACCOUNT_SLOT)
            library.replaceAccountServers(servers)
            changed()
            servers.size
        }
    }

    suspend fun refresh(): Int = users.withPersonalDataScope {
        lock.withLock {
            val token = accountToken() ?: error("Sign in with Plex to find your servers.")
            val servers = discover(token)
            users.checkPersonalScope()
            library.replaceAccountServers(servers)
            changed()
            servers.size
        }
    }

    /** Library opening refreshes discovery at most once every ten minutes per profile. */
    suspend fun refreshIfNeeded() = users.withPersonalDataScope {
        lock.withLock {
            val owner = users.currentDataUserIdOrNull() ?: return@withLock
            val now = Clock.System.now().toEpochMilliseconds()
            if (now - (refreshTimes[owner] ?: 0L) < 600_000L) return@withLock
            val token = accountToken() ?: return@withLock
            // A failed background refresh leaves the last successful server list usable.
            refreshTimes[owner] = now
            try {
                val servers = discover(token)
                users.checkPersonalScope()
                library.replaceAccountServers(servers)
                changed()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { }
        }
    }

    suspend fun disconnect() = users.withPersonalDataScope {
        lock.withLock {
            library.accountServerCredentials().filter { it.plexAccountServerId != null }.forEach { library.removeServer(it.url) }
            secrets.remove(IntegrationSecretKey.PLEX_ACCESS_TOKEN, ACCOUNT_SLOT)
            refreshTimes.remove(users.currentDataUserId())
            notifier.notifyRefresh(Clock.System.now().toEpochMilliseconds())
        }
    }

    private suspend fun accountToken() = secrets.get(IntegrationSecretKey.PLEX_ACCESS_TOKEN, ACCOUNT_SLOT)?.takeIf { it.isNotBlank() }
    private suspend fun clientId() = hex(sha1("torve-plex\n${device.getDeviceId()}\n${users.currentDataUserId()}".encodeToByteArray()))
    private fun changed() {
        val now = Clock.System.now().toEpochMilliseconds()
        refreshTimes[users.currentDataUserId()] = now
        notifier.notifyRefresh(now)
    }

    private suspend fun discover(token: String): List<LibraryServerCredentials> {
        val response = withTimeoutOrNull(15_000L) {
            http.get("$API/resources") {
                parameter("includeHttps", 1); parameter("includeRelay", 1); parameter("includeIPv6", 1)
                header(HttpHeaders.Accept, ContentType.Application.Json)
                header("X-Plex-Product", "Torve")
                header("X-Plex-Client-Identifier", clientId())
                header("X-Plex-Token", token)
            }
        } ?: error("Couldn’t reach Plex. Your saved servers are still available.")
        check(response.status != HttpStatusCode.Unauthorized && response.status != HttpStatusCode.Forbidden) { "Plex authorization expired. Sign in with Plex again." }
        check(response.status.isSuccess()) { "Couldn’t load your Plex servers. Try again." }
        val resources = response.body<List<PlexAccountResource>>().filter {
            "server" in it.provides.split(',').map(String::trim) && it.clientIdentifier.isNotBlank()
        }.distinctBy { it.clientIdentifier }
        val previous = library.accountServerCredentials()
        val probes = Semaphore(4)
        return coroutineScope {
            resources.map { resource -> async {
                val serverToken = resource.accessToken?.trim()?.takeIf { it.isNotEmpty() } ?: return@async null
                val candidates = resource.connections.mapNotNull { connection ->
                    normalizePlexServerUrl(connection.uri)?.let { it to connection }
                }.distinctBy { it.first }.sortedWith(compareBy<Pair<String, PlexAccountEndpoint>>(
                    { it.second.relay }, { !it.second.local }, { !it.first.startsWith("https://") }))
                if (candidates.isEmpty()) return@async null
                val old = previous.firstOrNull { it.plexAccountServerId == resource.clientIdentifier || candidates.any { candidate -> candidate.first == it.url } }
                val results = candidates.map { (url, _) -> async { probes.withPermit {
                    val available = withTimeoutOrNull(2_500L) {
                        try { library.testConnection(url, serverToken) }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { false }
                    } == true
                    url to available
                } } }.awaitAll()
                val reachable = results.filter { it.second }.map { it.first }
                val url = old?.url?.takeIf { it in reachable } ?: reachable.firstOrNull()
                    // An offline server still belongs in the list. Prefer a secure address for the next attempt.
                    ?: old?.url?.takeIf { value -> candidates.any { it.first == value } }
                    ?: candidates.firstOrNull { it.first.startsWith("https://") }?.first ?: candidates.first().first
                LibraryServerCredentials(url, serverToken, libraryServerName(url, resource.name), resource.clientIdentifier,
                    candidates.map { it.first })
            } }.awaitAll().filterNotNull()
        }
    }

    companion object {
        private const val API = "https://plex.tv/api/v2"
        internal const val ACCOUNT_SLOT = "account_v1"
    }
}

@Serializable private class PlexAccountPin(val id: Long, val code: String = "", val expiresIn: Int = 120, val authToken: String? = null)
@Serializable private class PlexAccountResource(
    val name: String = "", val provides: String = "", val clientIdentifier: String = "",
    val accessToken: String? = null, val connections: List<PlexAccountEndpoint> = emptyList(),
)
@Serializable private class PlexAccountEndpoint(val uri: String = "", val local: Boolean = false, val relay: Boolean = false)
