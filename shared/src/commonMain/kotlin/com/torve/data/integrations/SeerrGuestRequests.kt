package com.torve.data.integrations

import com.torve.data.auth.UserIdProvider
import com.torve.data.auth.checkPersonalScope
import com.torve.data.auth.withPersonalDataScope
import com.torve.domain.integrations.ConnectionProbeResult
import com.torve.domain.integrations.MediaLifecycleState
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.repository.PreferencesRepository
import com.torve.domain.security.SecureStorage
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.contentType
import io.ktor.http.encodedPath
import io.ktor.http.isSuccess
import io.ktor.http.renderCookieHeader
import io.ktor.http.setCookie
import io.ktor.util.hex
import io.ktor.util.sha1
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

fun normalizeSeerrRequestSite(site: String): String? {
    val input = site.trim()
    if (!input.startsWith("https://", ignoreCase = true) || '?' in input || '#' in input) return null
    val url = runCatching { Url(input) }.getOrNull() ?: return null
    if (url.protocol != URLProtocol.HTTPS || url.host.isBlank() || url.user != null || url.password != null) return null
    val base = url.toString().trimEnd('/')
    return if (url.encodedPath.trimEnd('/').endsWith("/login")) base.removeSuffix("/login").trimEnd('/') else base
}

internal const val SEERR_REQUEST_SITE_URLS_KEY = "seerr_request_site_urls"
internal const val SEERR_REQUEST_SITE_NAMES_KEY = "seerr_request_site_names"

internal suspend fun PreferencesRepository.readSeerrRequestSites(): List<String> =
    getString(SEERR_REQUEST_SITE_URLS_KEY)?.let { stored ->
        runCatching { Json.decodeFromString<List<String>>(stored) }.getOrNull()
            ?.mapNotNull(::normalizeSeerrRequestSite)?.distinct()
    }.orEmpty()

internal suspend fun PreferencesRepository.readSeerrRequestSiteNames(): Map<String, String> =
    getString(SEERR_REQUEST_SITE_NAMES_KEY)?.let { stored ->
        runCatching { Json.decodeFromString<Map<String, String>>(stored) }.getOrNull()
    }.orEmpty()

internal const val LEGACY_SEERR_REQUEST_SITE_LINKS_KEY = "seerr_request_site_links"
internal const val SEERR_REQUEST_SITE_LINKS_KEY = "seerr_request_site_links_v2"

fun seerrRequestSiteId(site: String): String = hex(sha1(site.encodeToByteArray()))

@Serializable
data class SeerrServerLink(val provider: SeerrGuestProvider, val serverUrl: String) {
    internal val serverId: String get() =
        hex(sha1("${provider.name}|$serverUrl".encodeToByteArray()))
}

@Serializable
data class SyncedSeerrServerLink(val provider: SeerrGuestProvider, val name: String, val serverId: String? = null) {
    val label: String get() = "$name (${provider.displayName})"

    internal fun isValid(): Boolean = name.isNotBlank() && name.length <= 80 &&
        (serverId == null || serverId.matches(Regex("[0-9a-f]{40}")))
}

data class SeerrServerChoice(val link: SeerrServerLink, val name: String) {
    val id: String get() = link.serverId
    val label: String get() = "$name (${link.provider.displayName})"
    val addressLabel: String get() = link.serverUrl.substringAfter("://")

    internal fun synced(fallbackName: String?): SyncedSeerrServerLink {
        val displayName = name.takeUnless { it == addressLabel || it == link.serverUrl }
            ?: fallbackName ?: "${link.provider.displayName} server"
        return SyncedSeerrServerLink(link.provider, displayName.trim().take(80), id)
    }
}

internal fun decodeSeerrRequestSiteLinks(raw: String?): Map<String, SyncedSeerrServerLink> =
    raw?.let { runCatching { Json.decodeFromString<Map<String, SyncedSeerrServerLink>>(it) }.getOrNull() }.orEmpty()

internal suspend fun PreferencesRepository.readSeerrRequestSiteLinks(): Map<String, SyncedSeerrServerLink> =
    decodeSeerrRequestSiteLinks(getString(SEERR_REQUEST_SITE_LINKS_KEY))

internal suspend fun PreferencesRepository.readLegacySeerrRequestSiteLinks(): Map<String, SeerrServerLink> =
    getString(LEGACY_SEERR_REQUEST_SITE_LINKS_KEY)?.let { stored ->
        runCatching { Json.decodeFromString<Map<String, SeerrServerLink>>(stored) }.getOrNull()
    }.orEmpty()

enum class SeerrGuestProvider(val displayName: String) {
    PLEX("Plex"), JELLYFIN("Jellyfin"), EMBY("Emby");

    val requiresCredentials: Boolean get() = this != PLEX
}

enum class SeerrGuestSignInMethod(val provider: SeerrGuestProvider?) {
    PLEX(SeerrGuestProvider.PLEX),
    JELLYFIN(SeerrGuestProvider.JELLYFIN),
    EMBY(SeerrGuestProvider.EMBY),
    LOCAL(null);

    val displayName: String get() = provider?.displayName ?: "Seerr"
    val requiresCredentials: Boolean get() = this != PLEX
}

/** Seerr guest sessions. The cookie is private to the Torve profile and Seerr site. */
class SeerrGuestRequests(
    client: HttpClient,
    private val prefs: PreferencesRepository,
    private val secrets: SecureStorage,
    private val users: UserIdProvider,
) {
    private val http = client.config {
        followRedirects = false
        expectSuccess = false
        install(Logging) { level = LogLevel.NONE }
    }
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private val _sessionChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val sessionChanges = _sessionChanges.asSharedFlow()

    suspend fun provider(site: String): SeerrGuestProvider = users.withPersonalDataScope {
        checkNotNull(loadPublicSettings(baseUrl(site)).signInSettings().provider) {
            "This request site must use Plex, Jellyfin or Emby."
        }
    }

    suspend fun preferredSignInMethod(site: String): SeerrGuestSignInMethod = users.withPersonalDataScope {
        val settings = loadPublicSettings(baseUrl(site)).signInSettings()
        val method = SeerrGuestSignInMethod.entries.firstOrNull {
            it.provider != null && it.provider == settings.provider && settings.allowsMediaServerLogin
        }
        method ?: if (settings.localLogin) SeerrGuestSignInMethod.LOCAL
        else error("This site has no supported Seerr sign-in method enabled.")
    }

    private suspend fun loadPublicSettings(base: String): HttpResponse {
        val response = http.get("$base/api/v1/settings/public") { header(HttpHeaders.Accept, ContentType.Application.Json) }
        check(response.status.isSuccess()) { "Couldn’t reach Seerr. Check the request site URL." }
        return response
    }

    private suspend fun HttpResponse.signInSettings(): SeerrGuestPublicSettings =
        body<SeerrGuestPublicSettings>().also { check(it.initialized) { "This Seerr site hasn’t finished setup." } }

    suspend fun signInWithJellyfin(site: String, username: String, password: String) =
        signInWithCredentials(site, SeerrGuestProvider.JELLYFIN, username, password)

    suspend fun signInWithCredentials(site: String, provider: SeerrGuestProvider, username: String, password: String) =
        signInWithPassword(site, SeerrGuestSignInMethod.entries.first { it.provider == provider }, username, password)

    suspend fun signInWithPassword(site: String, method: SeerrGuestSignInMethod, account: String, password: String): Unit = users.withPersonalDataScope {
        val base = baseUrl(site)
        val local = method == SeerrGuestSignInMethod.LOCAL
        require(method.requiresCredentials) { "Use Plex authorization to sign in to this request site." }
        require(account.isNotBlank()) { if (local) "Enter your Seerr email address." else "Enter your ${method.displayName} username." }
        require(!local || password.isNotEmpty()) { "Enter your Seerr password." }
        val publicSettings = loadPublicSettings(base)
        val settings = publicSettings.signInSettings()
        if (local) {
            check(settings.localLogin) { "Email and password sign-in is disabled on this Seerr site." }
        } else {
            check(settings.provider == method.provider) { "This request site doesn’t use ${method.displayName}." }
            check(settings.allowsMediaServerLogin) { "${method.displayName} sign-in is disabled on this Seerr site." }
        }
        users.checkPersonalScope()
        val route = if (local) "local" else "jellyfin"
        val response = http.post("$base/api/v1/auth/$route") {
            header(HttpHeaders.Accept, ContentType.Application.Json)
            contentType(ContentType.Application.Json)
            setSeerrPostHeaders(publicSettings)
            if (local) setBody(SeerrLocalLogin(account.trim(), password))
            else setBody(SeerrJellyfinLogin(account.trim(), password))
        }
        requireSignInSuccess(response, if (local) "Couldn’t sign in. Check your Seerr email address and password."
            else "Seerr rejected ${method.displayName} sign-in. Check your credentials and access to this site.")
        saveSession(base, response)
    }

    suspend fun startSignIn(site: String, clientId: String): SeerrGuestSignIn = users.withPersonalDataScope {
        val base = baseUrl(site)
        val owner = users.currentDataUserId()
        val scopedClientId = hex(sha1("torve-seerr\n$clientId\n$base".encodeToByteArray()))
        requirePlexSignIn(loadPublicSettings(base).signInSettings())
        users.checkPersonalScope()
        val pin = http.post("$PLEX_PINS") {
            parameter("strong", "false")
            header(HttpHeaders.Accept, ContentType.Application.Json)
            header("X-Plex-Product", "Torve")
            header("X-Plex-Client-Identifier", scopedClientId)
        }
        check(pin.status.isSuccess()) { "Plex sign-in could not be started." }
        val value = pin.body<SeerrPlexPin>()
        check(value.id > 0 && value.code.length == 4 && value.code.all { it.isLetterOrDigit() }) { "Plex returned an invalid sign-in code." }
        SeerrGuestSignIn("https://plex.tv/link/?pin=${value.code}", value.code, base, value.id, scopedClientId, value.expiresIn, owner)
    }

    suspend fun finishSignIn(attempt: SeerrGuestSignIn) = users.withPersonalDataScope {
        check(users.currentDataUserId() == attempt.owner) { "Your Torve profile changed. Start sign-in again." }
        val token = withTimeoutOrNull(attempt.expiresIn.coerceIn(10, 300) * 1_000L) { awaitPlexToken(attempt) }
            ?: error("The Plex code expired. Start sign-in again.")
        val publicSettings = loadPublicSettings(attempt.site)
        requirePlexSignIn(publicSettings.signInSettings())
        attempt.checkActive()
        users.checkPersonalScope()
        val response = http.post("${attempt.site}/api/v1/auth/plex") {
            header(HttpHeaders.Accept, ContentType.Application.Json)
            contentType(ContentType.Application.Json)
            setSeerrPostHeaders(publicSettings)
            setBody(SeerrPlexLogin(token))
        }
        requireSignInSuccess(response, "Seerr rejected Plex sign-in. Check that your Plex account has access to this site.")
        attempt.checkActive()
        saveSession(attempt.site, response)
    }

    private fun requirePlexSignIn(settings: SeerrGuestPublicSettings) {
        check(settings.provider == SeerrGuestProvider.PLEX) { "This request site doesn’t use Plex." }
        check(settings.allowsMediaServerLogin) { "Plex sign-in is disabled on this Seerr site." }
    }

    private fun HttpRequestBuilder.setSeerrPostHeaders(publicSettings: HttpResponse, sessionCookie: String? = null) {
        // Seerr issues this cookie and token together. Forward them only to the same site.
        val issuedCookies = publicSettings.setCookie()
        val csrfCookie = issuedCookies.firstOrNull { it.name == "_csrf" && it.value.isNotEmpty() }
        val csrfToken = issuedCookies.firstOrNull { it.name == "XSRF-TOKEN" && it.value.isNotEmpty() }
        val cookies = listOfNotNull(sessionCookie, csrfCookie?.let(::renderCookieHeader))
        if (cookies.isNotEmpty()) header(HttpHeaders.Cookie, cookies.joinToString("; "))
        if (csrfToken != null) header("X-XSRF-TOKEN", csrfToken.value)
    }

    private suspend fun saveSession(site: String, response: HttpResponse) {
        val cookie = response.setCookie().firstOrNull { it.name == "connect.sid" && it.value.isNotEmpty() }
            ?: error("Seerr didn’t return a session. Check the site’s sign-in settings.")
        users.checkPersonalScope()
        secrets.putString(cookieKey(site), renderCookieHeader(cookie))
        _sessionChanges.emit(Unit)
    }

    private suspend fun awaitPlexToken(attempt: SeerrGuestSignIn): String {
        while (true) {
            delay(2_000)
            attempt.checkActive()
            users.checkPersonalScope()
            val response = http.get("$PLEX_PINS/${attempt.pinId}") {
                header(HttpHeaders.Accept, ContentType.Application.Json)
                header("X-Plex-Client-Identifier", attempt.clientId)
            }
            check(response.status.isSuccess()) { "Plex sign-in expired or was cancelled." }
            response.body<SeerrPlexPin>().authToken?.takeIf { it.isNotBlank() }?.let { return it }
        }
    }

    suspend fun signedIn(site: String): Boolean = users.withPersonalDataScope {
        secrets.getString(cookieKey(baseUrl(site))) != null
    }

    suspend fun signOut(site: String) = users.withPersonalDataScope {
        val base = baseUrl(site)
        secrets.remove(cookieKey(base))
        _sessionChanges.emit(Unit)
    }

    /** Check the active profile's saved sessions without submitting a request. */
    suspend fun probeRequestSites(): ConnectionProbeResult? = users.withPersonalDataScope {
        val sites = prefs.readSeerrRequestSites()
        if (sites.isEmpty()) return@withPersonalDataScope null

        var firstFailure: ConnectionProbeResult? = null
        for (site in sites) {
            val cookie = secrets.getString(cookieKey(site)) ?: continue
            val result = authenticatedProbe {
                http.get("$site/api/v1/auth/me") {
                    header(HttpHeaders.Cookie, cookie)
                    header(HttpHeaders.Accept, ContentType.Application.Json)
                }.status
            }
            if (result == ConnectionProbeResult.CONNECTED) return@withPersonalDataScope result
            if (firstFailure == null) firstFailure = result
        }
        firstFailure ?: ConnectionProbeResult.SETUP_INCOMPLETE
    }

    suspend fun submit(site: String, item: MediaItem, season: Int): SeerrGuestRequest = users.withPersonalDataScope {
        val base = baseUrl(site)
        val tmdbId = item.tmdbId?.takeIf { it > 0 } ?: error("This title needs a TMDB match to request it.")
        val isSeries = item.type == MediaType.SERIES
        require(!isSeries || season >= 0) { "Choose a season to request." }
        val cookie = requireCookie(base)
        val publicSettings = loadPublicSettings(base)
        users.checkPersonalScope()
        val response = http.post("$base/api/v1/request") {
            setSeerrPostHeaders(publicSettings, cookie)
            header(HttpHeaders.Accept, ContentType.Application.Json)
            contentType(ContentType.Application.Json)
            setBody(SeerrCreateRequestDto(if (isSeries) "tv" else "movie", tmdbId, if (isSeries) listOf(season) else null))
        }
        requireSuccess(response, base)
        val result = response.body<SeerrRequestDto>()
        check(result.id > 0) { "Seerr didn’t return a request ID. Check your requests before trying again." }
        val entry = SeerrGuestRequest(base, result.id, item.title, tmdbId, item.type, season.takeIf { isSeries },
            deriveSeerrLifecycleStatus(tmdbId, item.type, result.media, result).state)
        lock.withLock { save((records().filterNot { it.key == entry.key } + entry).takeLast(64)) }
        entry
    }

    suspend fun requests(): List<SeerrGuestRequest> = users.withPersonalDataScope { lock.withLock { records().asReversed() } }

    suspend fun checkPending(): List<SeerrGuestRequest> = users.withPersonalDataScope {
        val pending = lock.withLock { records().filter { !it.terminal } }
        for (entry in pending) {
            val cookie = secrets.getString(cookieKey(entry.site)) ?: continue
            val status = try {
                status(entry, cookie)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                continue
            }
            lock.withLock {
                save(records().map { current ->
                    if (current.key == entry.key && !current.terminal) current.copy(state = status, noticePending = status == MediaLifecycleState.AVAILABLE)
                    else current
                })
            }
        }
        lock.withLock { records().filter { it.noticePending } }
    }

    private suspend fun status(entry: SeerrGuestRequest, cookie: String): MediaLifecycleState {
        val route = if (entry.mediaType == MediaType.SERIES) "tv" else "movie"
        val response = http.get("${entry.site}/api/v1/$route/${entry.tmdbId}") {
            header(HttpHeaders.Cookie, cookie)
            header(HttpHeaders.Accept, ContentType.Application.Json)
        }
        requireSuccess(response, entry.site)
        val media = response.body<SeerrDetailsDto>().mediaInfo
        if (entry.season != null && media?.seasons.orEmpty().any { it.seasonNumber == entry.season && it.status == 5 }) {
            return MediaLifecycleState.AVAILABLE
        }
        return deriveSeerrLifecycleStatus(entry.tmdbId, entry.mediaType, media, seasons = listOfNotNull(entry.season)).state
    }

    suspend fun acknowledge(key: String) = users.withPersonalDataScope {
        lock.withLock { save(records().map { if (it.key == key) it.copy(noticePending = false) else it }) }
    }

    private suspend fun records(): List<SeerrGuestRequest> = prefs.getString(RECORDS_KEY)?.let {
        runCatching { json.decodeFromString<List<SeerrGuestRequest>>(it) }.getOrNull()
    }.orEmpty()

    private suspend fun save(records: List<SeerrGuestRequest>) = prefs.setString(RECORDS_KEY, json.encodeToString(records))

    private suspend fun requireCookie(site: String) = secrets.getString(cookieKey(site)) ?: error("Sign in to this Seerr site first.")

    private suspend fun requireSignInSuccess(response: HttpResponse, rejectedMessage: String) {
        response.checkRequestProtection()
        check(response.status.isSuccess()) { rejectedMessage }
    }

    private suspend fun HttpResponse.checkRequestProtection() {
        if (status == HttpStatusCode.Forbidden && bodyAsText().contains("invalid csrf token", ignoreCase = true)) {
            error("Seerr’s request protection rejected this action. Try again.")
        }
    }

    private suspend fun requireSuccess(response: HttpResponse, authenticatedSite: String? = null) {
        response.checkRequestProtection()
        when (response.status) {
            HttpStatusCode.Unauthorized -> {
                authenticatedSite?.let { secrets.remove(cookieKey(it)) }
                error("Sign in to this Seerr site again.")
            }
            HttpStatusCode.Forbidden -> error("Your Seerr account doesn’t have permission for this action.")
            HttpStatusCode.Conflict -> error("This title has already been requested or is available on this server.")
            HttpStatusCode.BadRequest -> error("Seerr couldn’t accept this request. Check whether the title is already requested or available.")
            else -> check(response.status.isSuccess()) { "Seerr returned HTTP ${response.status.value}." }
        }
    }

    private suspend fun cookieKey(site: String): String {
        users.checkPersonalScope()
        return "seerr_guest_${hex(sha1("${users.currentDataUserId()}\n$site".encodeToByteArray()))}"
    }

    private fun baseUrl(site: String): String = requireNotNull(normalizeSeerrRequestSite(site)) {
        "Enter the HTTPS address of your Seerr site."
    }

    companion object {
        private const val PLEX_PINS = "https://clients.plex.tv/api/v2/pins"
        private const val RECORDS_KEY = "seerr_guest_requests_v1"
    }
}

class SeerrGuestSignIn internal constructor(
    val authorizationUrl: String,
    val code: String,
    internal val site: String,
    internal val pinId: Long,
    internal val clientId: String,
    internal val expiresIn: Int,
    internal val owner: String,
) {
    private val cancelled = MutableStateFlow(false)
    fun cancel() { cancelled.value = true }
    internal fun checkActive() {
        if (cancelled.value) throw CancellationException("Plex sign-in cancelled.")
    }
}

@Serializable
data class SeerrGuestRequest(
    val site: String, val requestId: Int, val title: String, val tmdbId: Int,
    val mediaType: MediaType, val season: Int?, val state: MediaLifecycleState, val noticePending: Boolean = false,
) {
    val key: String get() = "$site:$requestId"
    val terminal: Boolean get() = state in setOf(MediaLifecycleState.AVAILABLE, MediaLifecycleState.DECLINED, MediaLifecycleState.DELETED)
}

@Serializable
private data class SeerrGuestPublicSettings(
    val initialized: Boolean = false,
    val mediaServerType: Int = 0,
    val mediaServerLogin: Boolean? = null,
    val plexLogin: Boolean? = null,
    val localLogin: Boolean = false,
) {
    val allowsMediaServerLogin: Boolean get() = mediaServerLogin ?: plexLogin ?: true
    val provider: SeerrGuestProvider? get() = when (mediaServerType) {
        1 -> SeerrGuestProvider.PLEX
        2 -> SeerrGuestProvider.JELLYFIN
        3 -> SeerrGuestProvider.EMBY
        else -> null
    }
}
@Serializable private data class SeerrPlexPin(val id: Long, val code: String, val expiresIn: Int = 120, val authToken: String? = null)
@Serializable private data class SeerrPlexLogin(val authToken: String)
@Serializable private data class SeerrJellyfinLogin(val username: String, val password: String)
@Serializable private data class SeerrLocalLogin(val email: String, val password: String)
