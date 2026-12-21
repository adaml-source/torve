package com.torve.data.debrid

import com.torve.data.acceleration.AccelerationApi
import com.torve.data.acceleration.HashAvailabilityObservationDto
import com.torve.data.acceleration.extractInventoryItems
import com.torve.data.addon.StreamEpisodeTarget
import com.torve.domain.model.DebridServiceType
import com.torve.domain.model.ResolvedStream
import com.torve.domain.model.TranscodeUrls
import com.torve.domain.model.apiValue
import com.torve.domain.diagnostics.DiagnosticsRedactor
import com.torve.platform.TorveRuntimeDebug
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Parameters
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * Callback to refresh an expired RD OAuth token.
 * Returns the new access token, or null if refresh is not possible.
 */
class RdAuthException(message: String) : Exception(message)
class DebridMissingException(message: String) : Exception(message)
class DebridNeedsReconnectException(message: String) : Exception(message)
class DebridNoCachedStreamException(message: String) : Exception(message)
class DebridServiceUnavailableException(message: String) : Exception(message)
class DebridSourceBlockedException(message: String) : Exception(message)

data class DebridCloudFile(val id: String, val name: String, val size: Long, val ready: Boolean)
data class DebridCloudFolder(val id: String, val name: String, val status: String, val size: Long)
data class DebridCloudInventory(val folders: List<DebridCloudFolder>, val notice: String? = null)

fun interface RdTokenRefresher {
    suspend fun refresh(): String?
}

class DebridClient(
    internal val httpClient: HttpClient,
    internal val json: Json,
    private val accelerationApi: AccelerationApi? = null,
    var rdTokenRefresher: RdTokenRefresher? = null,
) {
    /** Read-only cloud browsing; opening an existing file never creates another torrent. */
    suspend fun cloudFolders(provider: DebridServiceType, key: String): List<DebridCloudFolder> = cloudInventory(provider, key).folders
    suspend fun cloudInventory(provider: DebridServiceType, key: String): DebridCloudInventory {
        if (provider != DebridServiceType.REAL_DEBRID) return additionalInventory(provider, key)
        return DebridCloudInventory(readCloudFolders("$RD_BASE/torrents", key))
    }
    internal suspend fun readCloudFolders(endpoint: String, key: String, prefix: String = ""): List<DebridCloudFolder> {
        val response = httpClient.get(endpoint) { header("Authorization", "Bearer $key") }
        check(response.status.value in 200..299) { "Could not read the cloud account. Check the connection." }
        val body = json.parseToJsonElement(response.bodyAsText())
        check((body as? JsonObject)?.get("success")?.jsonPrimitive?.booleanOrNull != false) { "Could not read the cloud account. Check the connection." }
        val items = extractInventoryItems(body)
        return items.mapNotNull { item ->
            fun value(name: String) = item[name]?.jsonPrimitive?.content.orEmpty()
            value("id").takeIf { it.isNotBlank() }?.let { id -> DebridCloudFolder(prefix + id,
                value("filename").ifBlank { value("name").ifBlank { "Cloud download" } },
                value("status").ifBlank { value("download_state") },
                value("bytes").toLongOrNull() ?: value("size").toLongOrNull() ?: 0) }
        }
    }
    suspend fun cloudFiles(provider: DebridServiceType, key: String, folder: String): List<DebridCloudFile> = when (provider) {
        DebridServiceType.REAL_DEBRID -> rdGetTorrentInfo(key, folder).let { info ->
            info.files.map { DebridCloudFile(it.id.toString(), it.path.removePrefix("/"), it.bytes,
                info.status == "downloaded" && it.selected == 1 && info.links.isNotEmpty()) }
        }
        else -> additionalFiles(provider, key, folder)
    }
    suspend fun playCloudFile(provider: DebridServiceType, key: String, folder: String, fileId: String): String = when (provider) {
        DebridServiceType.REAL_DEBRID -> {
            val info = rdGetTorrentInfo(key, folder)
            check(info.status == "downloaded") { "This download is not ready yet." }
            val index = info.files.filter { it.selected == 1 }.indexOfFirst { it.id.toString() == fileId }
            val link = info.links.getOrNull(index) ?: error("This file is not selected in the cloud download.")
            rdUnrestrictLink(key, link).download
        }
        else -> playAdditionalFile(provider, key, folder, fileId)
    }
    private data class CacheCheckEntry(
        val cached: Boolean,
        val observedAt: Long,
    )

    private val cacheCheckMemory = mutableMapOf<String, CacheCheckEntry>()

    internal inline fun debridDebugLog(message: () -> String) {
        if (TorveRuntimeDebug.verboseLoggingEnabled) {
            println(DiagnosticsRedactor.redact(message()))
        }
    }

    companion object {
        const val RD_BASE = "https://api.real-debrid.com/rest/1.0"
        const val RD_OAUTH = "https://api.real-debrid.com/oauth/v2"
        const val AD_BASE = "https://api.alldebrid.com/v4"

        const val RD_CLIENT_ID = "X245A4XAIBGVM"
        const val AD_AGENT = "torve"
        const val CACHE_CHECK_POSITIVE_TTL_MS = 30 * 60 * 1000L
        const val CACHE_CHECK_NEGATIVE_TTL_MS = 10 * 60 * 1000L
        val VIDEO_EXTENSIONS = setOf("mkv", "mp4", "avi", "m4v", "mov", "webm", "ts")
        val DEFAULT_TORRENT_TRACKERS = listOf(
            "udp://tracker.opentrackr.org:1337/announce",
            "udp://open.stealth.si:80/announce",
            "udp://tracker.openbittorrent.com:6969/announce",
            "udp://exodus.desync.com:6969/announce",
        )
    }

    private fun normalizeInfoHash(infoHash: String): String {
        val normalized = infoHash
            .trim()
            .removePrefix("urn:btih:")
            .removePrefix("btih:")
            .substringBefore('&')
            .substringBefore('?')
            .trim()
            .lowercase()
        if (!normalized.matches(Regex("^[a-f0-9]{40}$"))) {
            throw IllegalArgumentException("Invalid torrent hash.")
        }
        return normalized
    }

    private fun buildHashOnlyMagnet(infoHash: String, displayName: String?): String {
        val params = mutableListOf("xt=urn:btih:$infoHash")
        displayName
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.let { params += "dn=${it.encodeURLParameter()}" }
        DEFAULT_TORRENT_TRACKERS.forEach { tracker ->
            params += "tr=${tracker.encodeURLParameter()}"
        }
        return "magnet:?" + params.joinToString("&")
    }

    // -------------------------------------------------------------------------
    // Unified API
    // -------------------------------------------------------------------------

    suspend fun verifyApiKey(
        provider: DebridServiceType,
        apiKey: String,
    ): DebridResult {
        if (apiKey.isBlank()) return DebridResult(success = false, error = "API key is required")
        return when (provider) {
            DebridServiceType.REAL_DEBRID -> rdVerifyApiKey(apiKey)
            DebridServiceType.ALL_DEBRID -> adVerifyApiKey(apiKey)
            else -> verifyAdditionalKey(provider, apiKey)
        }
    }

    fun supportsDeviceAuth(provider: DebridServiceType): Boolean {
        return provider == DebridServiceType.REAL_DEBRID ||
            provider == DebridServiceType.ALL_DEBRID ||
            provider.hasAdditionalDeviceAuth()
    }

    suspend fun getDeviceCode(provider: DebridServiceType): DeviceCodeInfo? {
        return when (provider) {
            DebridServiceType.REAL_DEBRID -> rdGetDeviceCode()
            DebridServiceType.ALL_DEBRID -> adGetDeviceCode()
            else -> additionalDeviceCode(provider)
        }
    }

    suspend fun pollDeviceAuth(
        provider: DebridServiceType,
        deviceCode: String,
        userCode: String,
    ): DevicePollResult {
        return when (provider) {
            DebridServiceType.REAL_DEBRID -> {
                val creds = rdPollDeviceCode(deviceCode)
                if (creds != null) {
                    val tokens = rdExchangeToken(deviceCode, creds.first, creds.second)
                    DevicePollResult(done = true, apiKey = tokens.accessToken, oauthTokens = tokens)
                } else {
                    DevicePollResult(done = false)
                }
            }
            DebridServiceType.ALL_DEBRID -> {
                val key = adPollDeviceCode(userCode, deviceCode)
                if (key != null) DevicePollResult(done = true, apiKey = key)
                else DevicePollResult(done = false)
            }
            else -> pollAdditionalAuth(provider, deviceCode)
        }
    }

    /**
     * Batch check whether infoHashes are cached on the debrid service.
     * Returns a map of infoHash -> isCached.
     */
    suspend fun checkCache(
        provider: DebridServiceType,
        apiKey: String,
        infoHashes: List<String>,
    ): Map<String, Boolean> {
        if (infoHashes.isEmpty() || apiKey.isBlank()) return emptyMap()
        val normalizedHashes = infoHashes
            .mapNotNull { runCatching { normalizeInfoHash(it) }.getOrNull() }
            .distinct()
        if (normalizedHashes.isEmpty()) return emptyMap()
        val now = currentTimeMillis()
        val credentialKey = apiKey.hashCode()
        val cachedResults = mutableMapOf<String, Boolean>()
        val misses = normalizedHashes.filter { hash ->
            val key = cacheCheckKey(provider, credentialKey, hash)
            val entry = cacheCheckMemory[key]
            val ttl = if (entry?.cached == true) CACHE_CHECK_POSITIVE_TTL_MS else CACHE_CHECK_NEGATIVE_TTL_MS
            if (entry != null && now - entry.observedAt <= ttl) {
                cachedResults[hash] = entry.cached
                false
            } else {
                true
            }
        }
        if (misses.isEmpty()) return cachedResults
        return try {
            val result = when (provider) {
                DebridServiceType.REAL_DEBRID -> rdCheckCache(apiKey, misses)
                DebridServiceType.ALL_DEBRID -> adCheckCache(apiKey, misses)
                else -> additionalCache(provider, apiKey, misses)
            }
            result.forEach { (hash, cached) ->
                val normalized = runCatching { normalizeInfoHash(hash) }.getOrNull() ?: return@forEach
                cacheCheckMemory[cacheCheckKey(provider, credentialKey, normalized)] = CacheCheckEntry(
                    cached = cached,
                    observedAt = now,
                )
                cachedResults[normalized] = cached
            }
            // User-managed source searches use the provider directly. Optional
            // acceleration reporting must not consume the cache-check deadline.
            if (!com.torve.data.addon.ExtensionRuntimePolicy.userManagedOnly) accelerationApi?.reportHashes(
                providerType = provider.apiValue,
                observations = result.map { (infoHash, isCached) ->
                    HashAvailabilityObservationDto(
                        infohash = infoHash,
                        isCached = isCached,
                    )
                },
            )
            cachedResults
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            if (e is RdAuthException || e is DebridNeedsReconnectException || e is DebridServiceUnavailableException) {
                throw e
            }
            cachedResults
        }
    }

    suspend fun getInventoryItems(
        provider: DebridServiceType,
        apiKey: String,
    ): List<JsonObject> {
        if (apiKey.isBlank()) return emptyList()
        return try {
            when (provider) {
                DebridServiceType.REAL_DEBRID -> rdGetInventory(apiKey)
                else -> additionalItems(provider, apiKey)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Resolve a torrent infoHash to playable URLs via the chosen debrid service.
     */
    suspend fun resolveStream(
        provider: DebridServiceType,
        apiKey: String,
        infoHash: String,
        fileIdx: Int? = null,
        magnetUrl: String? = null,
        displayName: String? = null,
        season: Int? = null,
        episode: Int? = null,
    ): ResolvedStream {
        val normalizedHash = normalizeInfoHash(infoHash)
        val hashOnlyMagnet = buildHashOnlyMagnet(normalizedHash, displayName)
        val magnet = magnetUrl
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: hashOnlyMagnet
        val magnetMode = if (magnetUrl.isNullOrBlank()) "hash_only" else "full_magnet"
        val episodeTarget = if (season != null && episode != null) StreamEpisodeTarget(season, episode) else null
        return when (provider) {
            DebridServiceType.REAL_DEBRID -> {
                try {
                    rdResolveStream(apiKey, normalizedHash, magnet, magnetMode, fileIdx, episodeTarget)
                } catch (e: RdAuthException) {
                    // Token expired — try refresh and retry once
                    val newKey = rdTokenRefresher?.refresh()
                    if (newKey != null) {
                        debridDebugLog { "TORVE_RD: token refreshed, retrying resolve" }
                        rdResolveStream(newKey, normalizedHash, magnet, magnetMode, fileIdx, episodeTarget)
                    } else {
                        throw DebridNeedsReconnectException("Real-Debrid needs reconnecting. Open Panda settings.")
                    }
                }
            }
            DebridServiceType.ALL_DEBRID -> adResolveStream(apiKey, normalizedHash, magnet, magnetMode, fileIdx, episodeTarget)
            else -> resolveAdditional(provider, apiKey, normalizedHash, magnet, magnetMode, fileIdx, episodeTarget)
        }
    }

    /**
     * Unrestrict a direct hoster URL.
     */
    suspend fun unrestrictUrl(
        provider: DebridServiceType,
        apiKey: String,
        url: String,
    ): ResolvedStream {
        return when (provider) {
            DebridServiceType.REAL_DEBRID -> {
                try {
                    rdUnrestrictUrlInternal(apiKey, url, provider)
                } catch (e: RdAuthException) {
                    val newKey = rdTokenRefresher?.refresh()
                    if (newKey != null) {
                        debridDebugLog { "TORVE_RD: token refreshed, retrying unrestrict" }
                        rdUnrestrictUrlInternal(newKey, url, provider)
                    } else {
                        throw DebridNeedsReconnectException("Real-Debrid needs reconnecting. Open Panda settings.")
                    }
                }
            }
            DebridServiceType.ALL_DEBRID -> {
                val resp: AdResponse<AdUnlockData> = httpClient.get("$AD_BASE/link/unlock") {
                    parameter("agent", AD_AGENT)
                    parameter("apikey", apiKey)
                    parameter("link", url)
                }.body()
                val data = resp.data ?: throw Exception("Service unlock failed")
                ResolvedStream(
                    url = data.link,
                    service = provider,
                    fileName = data.filename,
                )
            }
            else -> unrestrictAdditional(provider, apiKey, url)
        }
    }

    /**
     * Refresh an expired RD OAuth access token.
     */
    suspend fun rdRefreshAccessToken(
        refreshToken: String,
        clientId: String,
        clientSecret: String,
    ): RdOAuthTokens {
        val rawResp = httpClient.submitForm(
            url = "$RD_OAUTH/token",
            formParameters = Parameters.build {
                append("client_id", clientId)
                append("client_secret", clientSecret)
                append("code", refreshToken)
                append("grant_type", "http://oauth.net/grant_type/device/1.0")
            },
        )
        val bodyText = rawResp.bodyAsText()
        debridDebugLog { "TORVE_RD: token refresh HTTP ${rawResp.status.value}" }
        if (rawResp.status.value !in 200..299) {
            throw Exception("Token refresh failed (${rawResp.status.value}).")
        }
        val resp: RdTokenResponse = json.decodeFromString(bodyText)
        return RdOAuthTokens(
            accessToken = resp.accessToken,
            refreshToken = resp.refreshToken.ifEmpty { refreshToken },
            clientId = clientId,
            clientSecret = clientSecret,
            expiresAt = currentTimeMillis() + resp.expiresIn * 1000L,
        )
    }

    // -------------------------------------------------------------------------
    // Real-Debrid
    // -------------------------------------------------------------------------

    private suspend fun rdVerifyApiKey(apiKey: String): DebridResult {
        return try {
            val response = httpClient.get("$RD_BASE/user") {
                header("Authorization", "Bearer $apiKey")
            }
            // The shared HTTP client does not throw on non-2xx responses.
            // An error JSON otherwise decodes to an empty, default RdUserResponse.
            if (!response.status.isSuccess()) {
                return DebridResult(success = false, error = "Real-Debrid verification failed (HTTP ${response.status.value}).")
            }
            val user: RdUserResponse = response.body()
            if (user.username.isBlank() || user.type.isBlank()) {
                return DebridResult(success = false, error = "Real-Debrid did not return a valid account.")
            }
            DebridResult(
                success = true,
                user = DebridUser(
                    username = user.username,
                    email = user.email,
                    premium = user.type == "premium",
                    expiresAt = user.expiration,
                    points = user.points,
                ),
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            DebridResult(success = false, error = extractError(e, "Real-Debrid"))
        }
    }

    private suspend fun rdGetDeviceCode(): DeviceCodeInfo {
        val resp: RdDeviceCodeResponse = httpClient.get("$RD_OAUTH/device/code") {
            parameter("client_id", RD_CLIENT_ID)
            parameter("new_credentials", "yes")
        }.body()
        return DeviceCodeInfo(
            deviceCode = resp.deviceCode,
            userCode = resp.userCode,
            verificationUrl = resp.verificationUrl,
            interval = resp.interval,
            expiresIn = resp.expiresIn,
        )
    }

    private suspend fun rdPollDeviceCode(deviceCode: String): Pair<String, String>? {
        return try {
            val resp: RdCredentialsResponse = httpClient.get("$RD_OAUTH/device/credentials") {
                parameter("client_id", RD_CLIENT_ID)
                parameter("code", deviceCode)
            }.body()
            if (resp.clientId != null && resp.clientSecret != null) {
                Pair(resp.clientId, resp.clientSecret)
            } else null
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun rdExchangeToken(
        deviceCode: String,
        clientId: String,
        clientSecret: String,
    ): RdOAuthTokens {
        val resp: RdTokenResponse = httpClient.submitForm(
            url = "$RD_OAUTH/token",
            formParameters = Parameters.build {
                append("client_id", clientId)
                append("client_secret", clientSecret)
                append("code", deviceCode)
                append("grant_type", "http://oauth.net/grant_type/device/1.0")
            },
        ).body()
        return RdOAuthTokens(
            accessToken = resp.accessToken,
            refreshToken = resp.refreshToken,
            clientId = clientId,
            clientSecret = clientSecret,
            expiresAt = currentTimeMillis() + resp.expiresIn * 1000L,
        )
    }

    private suspend fun rdAddMagnet(apiKey: String, magnet: String): String {
        val rawResp = httpClient.submitForm(
            url = "$RD_BASE/torrents/addMagnet",
            formParameters = Parameters.build { append("magnet", magnet) },
        ) {
            header("Authorization", "Bearer $apiKey")
        }
        val bodyText = rawResp.bodyAsText()
        debridDebugLog { "TORVE_RD: addMagnet HTTP ${rawResp.status.value}" }
        if (rawResp.status.value == 401) {
            throw RdAuthException("Session token expired (HTTP 401)")
        }
        if (rawResp.status.value !in 200..299) {
            val rdError = runCatching { json.decodeFromString<RdErrorResponse>(bodyText) }.getOrNull()
            val errorName = rdError?.error.orEmpty()
            val errorCode = rdError?.errorCode
            if (rawResp.status.value == 451 || errorCode == 35 || errorName.equals("infringing_file", ignoreCase = true)) {
                throw DebridSourceBlockedException("Real-Debrid blocked this source. Try another source.")
            }
            if (rawResp.status.value in 500..599) {
                throw DebridServiceUnavailableException("Real-Debrid is unavailable right now. Try again later.")
            }
            throw Exception("Real-Debrid rejected this source (HTTP ${rawResp.status.value}). Try another source.")
        }
        val resp: RdAddMagnetResponse = json.decodeFromString(bodyText)
        return resp.id.takeIf { it.isNotBlank() }
            ?: throw Exception("Real-Debrid did not return a torrent id. Try another source.")
    }

    /**
     * Internal Real-Debrid hoster-URL unrestrict path. Lifted out of
     * [unrestrictUrl] so the auth-retry wrapper can call this twice
     * (once with the original key, once with a refreshed key) on 401.
     */
    private suspend fun rdUnrestrictUrlInternal(
        apiKey: String,
        url: String,
        provider: DebridServiceType,
    ): ResolvedStream {
        val file = rdUnrestrictLink(apiKey, url)
        val transcode = if (file.streamable) rdGetTranscodeUrls(apiKey, file.id) else null
        return ResolvedStream(
            url = file.download,
            service = provider,
            fileName = file.filename,
            mimeType = file.mimeType,
            transcodeUrls = transcode,
        )
    }

    private suspend fun rdSelectFiles(apiKey: String, torrentId: String, files: String = "all") {
        val rawResp = httpClient.submitForm(
            url = "$RD_BASE/torrents/selectFiles/$torrentId",
            formParameters = Parameters.build { append("files", files) },
        ) {
            header("Authorization", "Bearer $apiKey")
        }
        if (rawResp.status.value == 401) {
            throw RdAuthException("Session token expired (HTTP 401, selectFiles)")
        }
    }

    private suspend fun rdGetTorrentInfo(apiKey: String, torrentId: String): RdTorrentInfoResponse {
        if (torrentId.isBlank()) {
            throw Exception("Real-Debrid did not return a torrent id. Try another source.")
        }
        val rawResp = httpClient.get("$RD_BASE/torrents/info/$torrentId") {
            header("Authorization", "Bearer $apiKey")
        }
        if (rawResp.status.value == 401) {
            throw RdAuthException("Session token expired (HTTP 401, torrentInfo)")
        }
        val bodyText = rawResp.bodyAsText()
        if (rawResp.status.value !in 200..299) {
            if (rawResp.status.value in 500..599) {
                throw DebridServiceUnavailableException("Real-Debrid is unavailable right now. Try again later.")
            }
            throw Exception("Real-Debrid torrent lookup failed (HTTP ${rawResp.status.value}). Try another source.")
        }
        return json.decodeFromString(bodyText)
    }

    private suspend fun rdUnrestrictLink(apiKey: String, link: String): UnrestrictedFile {
        val rawResp = httpClient.submitForm(
            url = "$RD_BASE/unrestrict/link",
            formParameters = Parameters.build { append("link", link) },
        ) {
            header("Authorization", "Bearer $apiKey")
        }
        if (rawResp.status.value == 401) {
            throw RdAuthException("Session token expired (HTTP 401, unrestrictLink)")
        }
        val resp: RdUnrestrictResponse = json.decodeFromString(rawResp.bodyAsText())
        return UnrestrictedFile(
            id = resp.id,
            filename = resp.filename,
            mimeType = resp.mimeType,
            download = resp.download,
            streamable = resp.streamable == 1,
        )
    }

    private suspend fun rdGetTranscodeUrls(apiKey: String, fileId: String): TranscodeUrls? {
        // Don't swallow 401 here: it must propagate so the caller's
        // refresh-retry wrapper can do its job. Other errors (404 for
        // non-streamable files, transient 5xx, etc.) are still treated
        // as "no transcode available" since transcode is optional.
        val rawResp = try {
            httpClient.get("$RD_BASE/streaming/transcode/$fileId") {
                header("Authorization", "Bearer $apiKey")
            }
        } catch (_: Exception) {
            return null
        }
        if (rawResp.status.value == 401) {
            throw RdAuthException("Session token expired (HTTP 401, transcode)")
        }
        return try {
            val resp: RdTranscodeResponse = json.decodeFromString(rawResp.bodyAsText())
            TranscodeUrls(
                mp4 = resp.liveMP4?.full,
                hls = resp.apple?.full,
                webm = resp.h264WebM?.full,
            )
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun rdResolveStream(
        apiKey: String,
        infoHash: String,
        magnet: String,
        magnetMode: String,
        fileIdx: Int?,
        episodeTarget: StreamEpisodeTarget?,
    ): ResolvedStream {
        debridDebugLog { "TORVE_RD: resolve hash=${infoHash.redactedHash()} fileIdx=$fileIdx magnetMode=$magnetMode" }
        if (magnetMode == "hash_only") {
            val cached = try {
                rdCheckCache(apiKey, listOf(infoHash))[infoHash]
            } catch (e: Exception) {
                if (e is RdAuthException || e is DebridServiceUnavailableException) throw e
                debridDebugLog { "TORVE_RD: hashOnlyCacheCheck unknown hash=${infoHash.redactedHash()} reason=${e::class.simpleName}" }
                null
            }
            debridDebugLog { "TORVE_RD: hashOnlyCacheCheck hash=${infoHash.redactedHash()} cached=${cached ?: "unknown"}" }
            if (cached == false) {
                rdResolveExistingTorrentByHash(apiKey, infoHash, fileIdx, episodeTarget)?.let { return it }
                throw DebridNoCachedStreamException("Not cached on Real-Debrid.")
            }
            rdResolveExistingTorrentByHash(apiKey, infoHash, fileIdx, episodeTarget)?.let { return it }
        }

        // 1. Add magnet
        val torrentId = try {
            rdAddMagnet(apiKey, magnet)
        } catch (e: DebridSourceBlockedException) {
            rdResolveExistingTorrentByHash(apiKey, infoHash, fileIdx, episodeTarget)?.let { return it }
            throw e
        }
        debridDebugLog { "TORVE_RD: addMagnet accepted fileIdx=$fileIdx" }

        return rdResolveTorrentId(apiKey, torrentId, fileIdx, episodeTarget, origin = "addMagnet")
    }

    private suspend fun rdResolveExistingTorrentByHash(
        apiKey: String,
        infoHash: String,
        fileIdx: Int?,
        episodeTarget: StreamEpisodeTarget?,
    ): ResolvedStream? {
        val existingId = rdFindExistingTorrentId(apiKey, infoHash) ?: return null
        debridDebugLog { "TORVE_RD: existingTorrent match hash=${infoHash.redactedHash()}" }
        return rdResolveTorrentId(apiKey, existingId, fileIdx, episodeTarget, origin = "inventory")
    }

    private suspend fun rdResolveTorrentId(
        apiKey: String,
        torrentId: String,
        fileIdx: Int?,
        episodeTarget: StreamEpisodeTarget?,
        origin: String,
    ): ResolvedStream {
        // Get torrent info to find file IDs, then select the target file
        val initialInfo = rdGetTorrentInfo(apiKey, torrentId)
        debridDebugLog { "TORVE_RD: initialInfo origin=$origin status=${initialInfo.status} files=${initialInfo.files.size} links=${initialInfo.links.size}" }

        val episodeFile = episodeTarget?.let {
            selectEpisodeVideoFile(initialInfo.files, fileIdx, it, RdTorrentFile::path, RdTorrentFile::bytes)
        }
        val filesToSelect = if (episodeFile != null) {
            episodeFile.id.toString()
        } else if (fileIdx != null && initialInfo.files.isNotEmpty()) {
            // RD file IDs are 1-based; fileIdx from addons is typically 0-based
            val rdFileId = initialInfo.files.getOrNull(fileIdx)?.id
                ?: (fileIdx + 1) // Fallback: assume 1-based offset
            rdFileId.toString()
        } else if (initialInfo.files.isNotEmpty()) {
            // No fileIdx — select the largest video file
            selectLargestVideoFile(initialInfo.files)?.id?.toString() ?: "all"
        } else {
            "all"
        }
        debridDebugLog { "TORVE_RD: selectFiles_count=${filesToSelect.split(',').size}" }
        rdSelectFiles(apiKey, torrentId, filesToSelect)

        // 3. Poll until ready
        var playbackLink: String? = null
        for (attempt in 0 until 30) {
            val info = rdGetTorrentInfo(apiKey, torrentId)
            debridDebugLog { "TORVE_RD: poll #$attempt status=${info.status} links=${info.links.size}" }
            if (info.status == "downloaded" && info.links.isNotEmpty()) {
                playbackLink = if (episodeFile == null || episodeTarget == null) {
                    info.links.first()
                } else {
                    val selected = info.files.filter { it.selected == 1 }
                    val index = selected.indexOfFirst { it.id == episodeFile.id }
                    when {
                        selected.isEmpty() -> info.links.singleOrNull()
                        selected.size == info.links.size -> info.links.getOrNull(index)
                        else -> null
                    } ?: throw episodeTarget.unavailable()
                }
                break
            }
            if (info.status in listOf("error", "dead", "magnet_error")) {
                throw Exception("Download failed: ${info.status}")
            }
            // Cached torrents transition to "downloaded" within a few seconds of
            // file selection. Staying in "downloading" means RD is fetching it from
            // scratch — fail fast so the caller can try the next source rather than
            // blocking for up to 60 seconds per stream.
            if (attempt >= 3 && info.status == "downloading") {
                throw Exception("Not cached on Real-Debrid — try a different source.")
            }
            delay(2000)
        }

        val file = rdUnrestrictLink(apiKey, playbackLink ?: error("Download timed out — no links available"))
        episodeTarget?.requireCompatibleFile(file.filename)
        debridDebugLog { "TORVE_RD: unrestricted hasFileName=${file.filename.isNotBlank()} streamable=${file.streamable}" }

        // 5. Get transcode URLs
        val transcode = if (file.streamable) rdGetTranscodeUrls(apiKey, file.id) else null

        return ResolvedStream(
            url = file.download,
            service = DebridServiceType.REAL_DEBRID,
            fileName = file.filename,
            mimeType = file.mimeType,
            transcodeUrls = transcode,
        )
    }

    private fun selectLargestVideoFile(files: List<RdTorrentFile>): RdTorrentFile? {
        return files
            .filter { file -> isVideoFile(file.path) && !isJunkVideoFile(file.path) }
            .maxByOrNull { it.bytes }
    }

    internal fun <T> selectEpisodeVideoFile(
        files: List<T>,
        fileIdx: Int?,
        target: StreamEpisodeTarget,
        path: (T) -> String,
        size: (T) -> Long,
    ): T {
        val indexedFile = fileIdx?.let(files::getOrNull)?.takeIf { file ->
            isVideoFile(path(file)) && !isJunkVideoFile(path(file))
        }
        val match = files.asSequence()
            .filter { file -> isVideoFile(path(file)) && !isJunkVideoFile(path(file)) }
            .filter { file -> target.matchesFile(path(file)) == true }
            .maxByOrNull(size)
        return indexedFile?.takeIf { target.matchesFile(path(it)) == true }
            ?: match
            ?: indexedFile?.takeIf { target.matchesFile(path(it)) == null }
            ?: throw target.unavailable()
    }

    private fun isVideoFile(path: String): Boolean {
        val lower = path.lowercase()
        return VIDEO_EXTENSIONS.any { ext -> lower.endsWith(".$ext") }
    }

    private fun isJunkVideoFile(path: String): Boolean {
        val lower = path.lowercase()
        return listOf("sample", "trailer", "extras", "featurette", "behind.the.scenes", "behind-the-scenes")
            .any { token -> lower.contains(token) }
    }

    // -------------------------------------------------------------------------
    // AllDebrid
    // -------------------------------------------------------------------------

    private suspend fun adVerifyApiKey(apiKey: String): DebridResult {
        return try {
            val resp: AdResponse<AdUserData> = httpClient.get("$AD_BASE/user") {
                parameter("agent", AD_AGENT)
                parameter("apikey", apiKey)
            }.body()
            if (resp.status == "success" && resp.data?.user != null) {
                val u = resp.data.user!!
                DebridResult(
                    success = true,
                    user = DebridUser(
                        username = u.username,
                        email = u.email,
                        premium = u.isPremium,
                        expiresAt = if (u.premiumUntil > 0) {
                            kotlinx.datetime.Instant.fromEpochSeconds(u.premiumUntil).toString()
                        } else null,
                    ),
                )
            } else {
                DebridResult(success = false, error = "Unknown AllDebrid error")
            }
        } catch (e: Exception) {
            DebridResult(success = false, error = extractError(e, "AllDebrid"))
        }
    }

    private suspend fun adGetDeviceCode(): DeviceCodeInfo {
        val resp: AdResponse<AdPinGetData> = httpClient.get("$AD_BASE/pin/get") {
            parameter("agent", AD_AGENT)
        }.body()
        val data = resp.data ?: throw Exception("Device code request failed")
        return DeviceCodeInfo(
            deviceCode = data.check,
            userCode = data.pin,
            verificationUrl = data.userUrl,
            interval = 5,
            expiresIn = data.expiresIn,
        )
    }

    private suspend fun adPollDeviceCode(pin: String, check: String): String? {
        return try {
            val resp: AdResponse<AdPinCheckData> = httpClient.get("$AD_BASE/pin/check") {
                parameter("agent", AD_AGENT)
                parameter("pin", pin)
                parameter("check", check)
            }.body()
            if (resp.data?.activated == true && resp.data.apikey != null) {
                resp.data.apikey
            } else null
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun adResolveStream(
        apiKey: String,
        infoHash: String,
        magnet: String,
        magnetMode: String,
        fileIdx: Int?,
        episodeTarget: StreamEpisodeTarget?,
    ): ResolvedStream {
        debridDebugLog { "TORVE_AD: resolve hash=${infoHash.redactedHash()} fileIdx=$fileIdx magnetMode=$magnetMode" }
        if (magnetMode == "hash_only") {
            try {
                val cached = adCheckCache(apiKey, listOf(infoHash))[infoHash] == true
                debridDebugLog { "TORVE_AD: hashOnlyCacheCheck hash=${infoHash.redactedHash()} cached=$cached" }
            } catch (e: Exception) {
                debridDebugLog { "TORVE_AD: hashOnlyCacheCheck skipped hash=${infoHash.redactedHash()} reason=${e::class.simpleName}: ${DiagnosticsRedactor.redact(e.message)}" }
            }
        }

        // 1. Upload magnet
        val uploadResp: AdResponse<AdMagnetUploadData> = httpClient.get("$AD_BASE/magnet/upload") {
            parameter("agent", AD_AGENT)
            parameter("apikey", apiKey)
            parameter("magnets[]", magnet)
        }.body()

        val magnetId = uploadResp.data?.magnets?.firstOrNull()?.id
            ?: throw Exception("Upload failed")

        // 2. Poll status
        var links: List<AdLinkInfo> = emptyList()
        for (attempt in 0 until 30) {
            val statusResp: AdResponse<AdMagnetStatusData> =
                httpClient.get("$AD_BASE/magnet/status") {
                    parameter("agent", AD_AGENT)
                    parameter("apikey", apiKey)
                    parameter("id", magnetId)
                }.body()

            val info = statusResp.data?.magnets
            if (info != null && info.status == "Ready" && info.links.isNotEmpty()) {
                links = info.links
                break
            }
            delay(2000)
        }

        if (links.isEmpty()) throw Exception("Download timed out")

        // 3. Unlock the link
        val targetLink = if (episodeTarget != null) {
            selectEpisodeVideoFile(
                links.filter { it.link.isNotBlank() }, null, episodeTarget, AdLinkInfo::filename, AdLinkInfo::size,
            )
        } else fileIdx?.let(links::getOrNull) ?: links.first()
        val unlockResp: AdResponse<AdUnlockData> = httpClient.get("$AD_BASE/link/unlock") {
            parameter("agent", AD_AGENT)
            parameter("apikey", apiKey)
            parameter("link", targetLink.link)
        }.body()

        val data = unlockResp.data ?: throw Exception("Service unlock failed")
        episodeTarget?.requireCompatibleFile(data.filename)
        return ResolvedStream(
            url = data.link,
            service = DebridServiceType.ALL_DEBRID,
            fileName = data.filename,
            fileSize = data.size,
        )
    }

    // -------------------------------------------------------------------------
    // Cache Check Implementations
    // -------------------------------------------------------------------------

    private suspend fun rdCheckCache(apiKey: String, hashes: List<String>): Map<String, Boolean> {
        // RD /torrents/instantAvailability/{hash1}/{hash2}/...
        val hashPath = hashes.joinToString("/")
        val rawResp = httpClient.get("$RD_BASE/torrents/instantAvailability/$hashPath") {
            header("Authorization", "Bearer $apiKey")
        }
        if (rawResp.status.value == 401) {
            throw RdAuthException("Session token expired (HTTP 401, instantAvailability)")
        }
        if (rawResp.status.value !in 200..299) {
            if (rawResp.status.value in 500..599) {
                throw DebridServiceUnavailableException("Real-Debrid is unavailable right now. Try again later.")
            }
            throw Exception("Real-Debrid cache check failed (HTTP ${rawResp.status.value}).")
        }
        val respText = rawResp.bodyAsText()

        val result = mutableMapOf<String, Boolean>()
        val parsed = json.parseToJsonElement(respText)
        if (parsed is kotlinx.serialization.json.JsonObject) {
            for (hash in hashes) {
                val entry = parsed[hash.lowercase()]
                    ?: parsed[hash.uppercase()]
                    ?: parsed[hash]
                // If there's a non-empty "rd" array, the hash is cached
                val isCached = if (entry is kotlinx.serialization.json.JsonObject) {
                    val rd = entry["rd"]
                    rd is kotlinx.serialization.json.JsonArray && rd.isNotEmpty()
                } else false
                result[hash] = isCached
            }
        }
        return result
    }

    private suspend fun rdGetInventory(apiKey: String): List<JsonObject> {
        val raw = httpClient.get("$RD_BASE/torrents") {
            header("Authorization", "Bearer $apiKey")
        }.bodyAsText()
        return extractInventoryItems(json.parseToJsonElement(raw))
    }

    private suspend fun rdFindExistingTorrentId(apiKey: String, infoHash: String): String? {
        return try {
            val normalized = normalizeInfoHash(infoHash).lowercase()
            rdGetInventory(apiKey).firstNotNullOfOrNull { item ->
                val hash = item["hash"]?.jsonPrimitive?.content?.let(::normalizeInfoHash)?.lowercase()
                if (hash == normalized) {
                    item["id"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            if (e is RdAuthException || e is DebridServiceUnavailableException) throw e
            debridDebugLog { "TORVE_RD: inventory lookup skipped hash=${infoHash.redactedHash()} reason=${e::class.simpleName}: ${DiagnosticsRedactor.redact(e.message)}" }
            null
        }
    }

    private suspend fun adCheckCache(apiKey: String, hashes: List<String>): Map<String, Boolean> {
        // AD /magnet/instant — magnets[]=hash1&magnets[]=hash2
        val respText = httpClient.get("$AD_BASE/magnet/instant") {
            parameter("agent", AD_AGENT)
            parameter("apikey", apiKey)
            hashes.forEach { parameter("magnets[]", it) }
        }.bodyAsText()

        val result = mutableMapOf<String, Boolean>()
        val parsed = json.parseToJsonElement(respText)
        if (parsed is kotlinx.serialization.json.JsonObject) {
            val data = parsed["data"]
            if (data is kotlinx.serialization.json.JsonObject) {
                val magnets = data["magnets"]
                if (magnets is kotlinx.serialization.json.JsonArray) {
                    magnets.forEachIndexed { index, element ->
                        if (index < hashes.size && element is kotlinx.serialization.json.JsonObject) {
                            val instant = element["instant"]
                            result[hashes[index]] = instant is kotlinx.serialization.json.JsonPrimitive && instant.content == "true"
                        }
                    }
                }
            }
        }
        return result
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    internal fun extractError(e: Exception, provider: String): String {
        val message = e.message ?: "Unknown error"
        return when {
            "401" in message || "403" in message -> "Invalid API key \u2014 please check your credentials"
            "timeout" in message.lowercase() -> "Cannot reach streaming service \u2014 check your connection"
            else -> "Could not connect to the service. Please try again."
        }
    }

    internal fun currentTimeMillis(): Long = kotlinx.datetime.Clock.System.now().toEpochMilliseconds()

    private fun cacheCheckKey(
        provider: DebridServiceType,
        credentialKey: Int,
        infoHash: String,
    ): String = "${provider.name}:$credentialKey:$infoHash"
}

internal fun String.redactedHash(): String {
    return if (length <= 10) "<hash>" else "${take(6)}...${takeLast(4)}"
}

internal expect suspend fun DebridClient.additionalInventory(provider: DebridServiceType, key: String): DebridCloudInventory

internal expect suspend fun DebridClient.additionalFiles(provider: DebridServiceType, key: String, folder: String): List<DebridCloudFile>

internal expect suspend fun DebridClient.playAdditionalFile(provider: DebridServiceType, key: String, folder: String, fileId: String): String

internal expect suspend fun DebridClient.verifyAdditionalKey(provider: DebridServiceType, apiKey: String): DebridResult

internal expect fun DebridServiceType.hasAdditionalDeviceAuth(): Boolean

internal expect suspend fun DebridClient.additionalDeviceCode(provider: DebridServiceType): DeviceCodeInfo?

internal expect suspend fun DebridClient.pollAdditionalAuth(provider: DebridServiceType, deviceCode: String): DevicePollResult

internal expect suspend fun DebridClient.additionalCache(provider: DebridServiceType, apiKey: String, misses: List<String>): Map<String, Boolean>

internal expect suspend fun DebridClient.additionalItems(provider: DebridServiceType, apiKey: String): List<JsonObject>

internal expect suspend fun DebridClient.resolveAdditional(provider: DebridServiceType, apiKey: String, normalizedHash: String, magnet: String, magnetMode: String, fileIdx: Int?, episodeTarget: StreamEpisodeTarget?): ResolvedStream

internal expect suspend fun DebridClient.unrestrictAdditional(provider: DebridServiceType, apiKey: String, url: String): ResolvedStream
