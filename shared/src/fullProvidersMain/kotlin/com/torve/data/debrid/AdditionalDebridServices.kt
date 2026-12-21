package com.torve.data.debrid

import com.torve.data.acceleration.extractInventoryItems
import com.torve.data.addon.StreamEpisodeTarget
import com.torve.domain.model.DebridServiceType
import com.torve.domain.model.ResolvedStream
import com.torve.domain.diagnostics.DiagnosticsRedactor
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Parameters
import io.ktor.http.ParametersBuilder
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import com.torve.data.debrid.DebridClient.Companion.VIDEO_EXTENSIONS

private const val PM_BASE = "https://www.premiumize.me/api"
private const val PM_OAUTH = "https://www.premiumize.me/token"
private const val TB_BASE = "https://api.torbox.app/v1/api"
private const val PM_CLIENT_ID = "888228107"
private const val PM_OAUTH_PREFIX = "pm-oauth:"

internal actual suspend fun DebridClient.additionalInventory(provider: DebridServiceType, key: String): DebridCloudInventory {
    if (provider == DebridServiceType.TORBOX) return coroutineScope {
        suspend fun inventory(kind: String): List<DebridCloudFolder>? = try {
            readCloudFolders("$TB_BASE/$kind/mylist", key, if (kind == "usenet") "usenet:" else "torrent:")
        } catch (cancelled: CancellationException) { throw cancelled }
          catch (_: Exception) { null }
        val torrents = async { inventory("torrents") }
        val usenet = async { inventory("usenet") }
        val t = torrents.await(); val u = usenet.await()
        check(t != null || u != null) { "Could not read the TorBox account. Check the connection and try again." }
        DebridCloudInventory(t.orEmpty() + u.orEmpty(), when {
            t == null -> "TorBox torrents could not be loaded. Usenet downloads are shown. Try Refresh."
            u == null -> "TorBox Usenet downloads could not be loaded. Torrents are shown. Check Usenet access or try Refresh."
            else -> null
        })
    }
    error("Cloud browsing is available for Real-Debrid and TorBox.")
}

internal actual suspend fun DebridClient.additionalFiles(provider: DebridServiceType, key: String, folder: String): List<DebridCloudFile> = when (provider) {
    DebridServiceType.TORBOX -> {
        val info = torBoxCloudInfo(key, folder)
        info.files.map { DebridCloudFile(it.id.toString(), it.name, it.size, info.downloadFinished || info.downloadPresent || info.cached) }
    }
    else -> error("Cloud browsing is available for Real-Debrid and TorBox.")
}

internal actual suspend fun DebridClient.playAdditionalFile(provider: DebridServiceType, key: String, folder: String, fileId: String): String = when (provider) {
    DebridServiceType.TORBOX -> {
        check(cloudFiles(provider, key, folder).any { it.id == fileId && it.ready }) { "This download is not ready yet." }
        val (kind, id) = torBoxCloudLocation(folder)
        val response: TbResponse<String> = httpClient.get("$TB_BASE/$kind/requestdl") {
            header("Authorization", "Bearer $key"); parameter("token", key)
            parameter(if (kind == "usenet") "usenet_id" else "torrent_id", id); parameter("file_id", fileId)
        }.body()
        response.data?.takeIf { response.success && it.isNotBlank() } ?: error("Could not resolve this cloud file.")
    }
    else -> error("Cloud browsing is available for Real-Debrid and TorBox.")
}

internal actual suspend fun DebridClient.verifyAdditionalKey(provider: DebridServiceType, apiKey: String): DebridResult = when (provider) {
    DebridServiceType.PREMIUMIZE -> pmVerifyApiKey(apiKey)
    DebridServiceType.TORBOX -> tbVerifyApiKey(apiKey)
    else -> error("Unsupported service")
}

internal actual fun DebridServiceType.hasAdditionalDeviceAuth(): Boolean = this == DebridServiceType.PREMIUMIZE

internal actual suspend fun DebridClient.additionalDeviceCode(provider: DebridServiceType): DeviceCodeInfo? = when (provider) {
    DebridServiceType.PREMIUMIZE -> pmGetDeviceCode()
    else -> null
}

internal actual suspend fun DebridClient.pollAdditionalAuth(provider: DebridServiceType, deviceCode: String): DevicePollResult = when (provider) {
    DebridServiceType.PREMIUMIZE -> {
        val token = pmPollDeviceCode(deviceCode)
        if (token != null) DevicePollResult(done = true, apiKey = "$PM_OAUTH_PREFIX$token")
        else DevicePollResult(done = false)
    }
    else -> DevicePollResult(done = false)
}

internal actual suspend fun DebridClient.additionalCache(provider: DebridServiceType, apiKey: String, misses: List<String>): Map<String, Boolean> = when (provider) {
    DebridServiceType.PREMIUMIZE -> pmCheckCache(apiKey, misses)
    DebridServiceType.TORBOX -> tbCheckCache(apiKey, misses)
    else -> emptyMap()
}

internal actual suspend fun DebridClient.additionalItems(provider: DebridServiceType, apiKey: String): List<JsonObject> = if (provider == DebridServiceType.TORBOX) tbGetInventory(apiKey) else emptyList()

internal actual suspend fun DebridClient.resolveAdditional(provider: DebridServiceType, apiKey: String, normalizedHash: String, magnet: String, magnetMode: String, fileIdx: Int?, episodeTarget: StreamEpisodeTarget?): ResolvedStream = when (provider) {
    DebridServiceType.PREMIUMIZE -> pmResolveStream(apiKey, normalizedHash, magnet, magnetMode, episodeTarget)
    DebridServiceType.TORBOX -> tbResolveStream(apiKey, normalizedHash, magnet, magnetMode, fileIdx, episodeTarget)
    else -> error("Unsupported service")
}

internal actual suspend fun DebridClient.unrestrictAdditional(provider: DebridServiceType, apiKey: String, url: String): ResolvedStream = when (provider) {
    DebridServiceType.PREMIUMIZE -> {
        val resp: PmDirectDlResponse = httpClient.submitForm(
            url = "$PM_BASE/transfer/directdl",
            formParameters = Parameters.build {
                pmAuthorize(apiKey)
                append("src", url)
            },
        ) {
            pmAccessToken(apiKey)?.let { header("Authorization", "Bearer $it") }
        }.body()
        if (resp.status != "success" || resp.content.isEmpty()) {
            throw Exception("Failed to unrestrict link")
        }
        val file = resp.content.maxByOrNull { it.size } ?: resp.content.first()
        ResolvedStream(
            url = file.streamLink ?: file.link,
            service = provider,
            fileName = file.path.substringAfterLast('/'),
            fileSize = file.size,
        )
    }
    DebridServiceType.TORBOX -> {
        val createResp: TbResponse<TbWebDownloadData> = httpClient.submitForm(
            url = "$TB_BASE/webdl/createwebdownload",
            formParameters = Parameters.build {
                append("link", url)
            },
        ) {
            header("Authorization", "Bearer $apiKey")
        }.body()
        val downloadId = createResp.data?.id?.takeIf { it > 0 }
            ?: throw Exception(createResp.detail ?: "Download creation failed")
        // Get the download link
        val linkResp: TbResponse<String> =
            httpClient.get("$TB_BASE/webdl/requestdl") {
                header("Authorization", "Bearer $apiKey")
                parameter("token", apiKey)
                parameter("web_id", downloadId)
            }.body()
        val downloadUrl = linkResp.data?.takeIf { it.isNotBlank() }
            ?: throw Exception(linkResp.detail ?: "No download link available")
        ResolvedStream(
            url = downloadUrl,
            service = provider,
        )
    }
    else -> error("Unsupported service")
}

private fun torBoxCloudLocation(folder: String): Pair<String, String> {
    val kind = if (folder.startsWith("usenet:")) "usenet" else "torrents"
    val id = folder.removePrefix("usenet:").removePrefix("torrent:")
    check(id.isNotBlank() && id.all(Char::isDigit)) { "This cloud download is no longer available. Refresh the page." }
    return kind to id
}
private suspend fun DebridClient.torBoxCloudInfo(key: String, folder: String): TbTorrentInfoData {
    val (kind, id) = torBoxCloudLocation(folder)
    val response = httpClient.get("$TB_BASE/$kind/mylist") {
        header("Authorization", "Bearer $key"); parameter("id", id); parameter("bypass_cache", true)
    }
    check(response.status.isSuccess()) { "Could not load the cloud download. Check the connection." }
    val body = json.parseToJsonElement(response.bodyAsText()) as? JsonObject
    check(body?.get("success")?.jsonPrimitive?.booleanOrNull == true) { "Could not load the cloud download." }
    val data = body?.get("data")
    val item = (data as? JsonObject) ?: extractInventoryItems(data).firstOrNull { it["id"]?.jsonPrimitive?.content == id }
    val info = item?.let { json.decodeFromJsonElement<TbTorrentInfoData>(it) } ?: error("This cloud download is no longer available.")
    check(info.id.toString() == id) { "This cloud download is no longer available. Refresh the page." }
    return info
}

private fun pmAccessToken(credential: String): String? =
    credential.takeIf { it.startsWith(PM_OAUTH_PREFIX) }?.removePrefix(PM_OAUTH_PREFIX)

private fun HttpRequestBuilder.pmAuthorize(credential: String) {
    val accessToken = pmAccessToken(credential)
    if (accessToken != null) {
        header("Authorization", "Bearer $accessToken")
    } else {
        parameter("apikey", credential)
    }
}

private fun ParametersBuilder.pmAuthorize(credential: String) {
    if (pmAccessToken(credential) == null) {
        append("apikey", credential)
    }
}

// -------------------------------------------------------------------------
// Premiumize
// -------------------------------------------------------------------------

private suspend fun DebridClient.pmVerifyApiKey(apiKey: String): DebridResult {
    return try {
        val resp: PmAccountResponse = httpClient.get("$PM_BASE/account/info") {
            pmAuthorize(apiKey)
        }.body()
        if (resp.status == "success") {
            DebridResult(
                success = true,
                user = DebridUser(
                    username = resp.customerId?.toString() ?: "User",
                    premium = (resp.premiumUntil ?: 0) > currentTimeMillis() / 1000,
                    expiresAt = resp.premiumUntil?.let {
                        kotlinx.datetime.Instant.fromEpochSeconds(it).toString()
                    },
                    points = resp.limitUsed,
                ),
            )
        } else {
            DebridResult(success = false, error = resp.message ?: "Invalid API key")
        }
    } catch (e: Exception) {
        DebridResult(success = false, error = extractError(e, "Premiumize"))
    }
}

private suspend fun DebridClient.pmGetDeviceCode(): DeviceCodeInfo {
    val respText = httpClient.submitForm(
        url = PM_OAUTH,
        formParameters = Parameters.build {
            append("response_type", "device_code")
            append("client_id", PM_CLIENT_ID)
        },
    ).bodyAsText()
    val resp = json.decodeFromString<PmDeviceCodeResponse>(respText)
    val verificationUrl = resp.verificationUri
        ?.takeIf { it.isNotBlank() }
        ?: resp.verificationUrl?.takeIf { it.isNotBlank() }
        ?: "https://www.premiumize.me/device"
    return DeviceCodeInfo(
        deviceCode = resp.deviceCode,
        userCode = resp.userCode,
        verificationUrl = verificationUrl,
        interval = resp.interval,
        expiresIn = resp.expiresIn,
    )
}

private suspend fun DebridClient.pmPollDeviceCode(deviceCode: String): String? {
    return try {
        val respText = httpClient.submitForm(
            url = PM_OAUTH,
            formParameters = Parameters.build {
                append("grant_type", "device_code")
                append("client_id", PM_CLIENT_ID)
                append("code", deviceCode)
            },
        ).bodyAsText()
        val resp = json.decodeFromString<PmDeviceTokenResponse>(respText)
        resp.accessToken?.takeIf { it.isNotBlank() }
    } catch (_: Exception) {
        null
    }
}

private suspend fun DebridClient.pmResolveStream(
    apiKey: String,
    infoHash: String,
    magnet: String,
    magnetMode: String,
    episodeTarget: StreamEpisodeTarget?,
): ResolvedStream {
    debridDebugLog { "TORVE_PM: resolve hash=${infoHash.redactedHash()} magnetMode=$magnetMode" }
    if (magnetMode == "hash_only") {
        try {
            val cached = pmCheckCache(apiKey, listOf(infoHash))[infoHash] == true
            debridDebugLog { "TORVE_PM: hashOnlyCacheCheck hash=${infoHash.redactedHash()} cached=$cached" }
        } catch (e: Exception) {
            debridDebugLog { "TORVE_PM: hashOnlyCacheCheck skipped hash=${infoHash.redactedHash()} reason=${e::class.simpleName}: ${DiagnosticsRedactor.redact(e.message)}" }
        }
    }

    // Premiumize directdl handles cached torrents
    val resp: PmDirectDlResponse = httpClient.submitForm(
        url = "$PM_BASE/transfer/directdl",
        formParameters = Parameters.build {
            pmAuthorize(apiKey)
            append("src", magnet)
        },
    ) {
        pmAccessToken(apiKey)?.let { header("Authorization", "Bearer $it") }
    }.body()

    if (resp.status != "success" || resp.content.isEmpty()) {
        throw Exception("Failed to resolve stream")
    }

    val downloadable = resp.content.filter { it.link.isNotBlank() }
    val videoFile = if (episodeTarget != null) {
        selectEpisodeVideoFile(downloadable, null, episodeTarget, PmDirectDlContent::path, PmDirectDlContent::size)
    } else downloadable.maxByOrNull { it.size } ?: error("No downloadable files found")

    return ResolvedStream(
        url = videoFile.streamLink ?: videoFile.link,
        service = DebridServiceType.PREMIUMIZE,
        fileName = videoFile.path.substringAfterLast('/'),
        fileSize = videoFile.size,
    )
}

// -------------------------------------------------------------------------
// TorBox
// -------------------------------------------------------------------------

private suspend fun DebridClient.tbVerifyApiKey(apiKey: String): DebridResult {
    return try {
        val resp: TbResponse<TbUserData> = httpClient.get("$TB_BASE/user/me") {
            header("Authorization", "Bearer $apiKey")
        }.body()
        if (resp.success && resp.data != null) {
            DebridResult(
                success = true,
                user = DebridUser(
                    username = resp.data.email ?: "TorBox User",
                    email = resp.data.email,
                    premium = resp.data.plan > 0,
                    expiresAt = resp.data.premiumExpiresAt,
                ),
            )
        } else {
            DebridResult(success = false, error = "Invalid API key")
        }
    } catch (e: Exception) {
        DebridResult(success = false, error = extractError(e, "TorBox"))
    }
}

private suspend fun DebridClient.tbResolveStream(
    apiKey: String,
    infoHash: String,
    magnet: String,
    magnetMode: String,
    fileIdx: Int?,
    episodeTarget: StreamEpisodeTarget?,
): ResolvedStream {
    debridDebugLog { "TORVE_TB: resolve hash=${infoHash.redactedHash()} fileIdx=$fileIdx magnetMode=$magnetMode" }
    if (magnetMode == "hash_only") {
        try {
            val cached = tbCheckCache(apiKey, listOf(infoHash))[infoHash] == true
            debridDebugLog { "TORVE_TB: hashOnlyCacheCheck hash=${infoHash.redactedHash()} cached=$cached" }
        } catch (e: Exception) {
            debridDebugLog { "TORVE_TB: hashOnlyCacheCheck skipped hash=${infoHash.redactedHash()} reason=${e::class.simpleName}: ${DiagnosticsRedactor.redact(e.message)}" }
        }
    }

    // 1. Create torrent
    val createResp: TbResponse<TbTorrentData> = httpClient.submitForm(
        url = "$TB_BASE/torrents/createtorrent",
        formParameters = Parameters.build {
            append("magnet", magnet)
        },
    ) {
        header("Authorization", "Bearer $apiKey")
    }.body()

    val torrentId = createResp.data?.id?.takeIf { it > 0 }
        ?: throw Exception(createResp.detail ?: "Create download failed")

    // 2. Poll until ready
    for (attempt in 0 until 30) {
        val infoResp: TbResponse<TbTorrentInfoData> =
            httpClient.get("$TB_BASE/torrents/mylist") {
                header("Authorization", "Bearer $apiKey")
                parameter("id", torrentId)
                parameter("bypass_cache", true)
            }.body()

        val info = infoResp.data
        val ready = info != null && (
            info.downloadFinished ||
                info.downloadPresent ||
                info.cached ||
                info.downloadState.lowercase() in setOf("downloaded", "cached", "completed", "uploading")
            )
        if (info != null && ready && info.files.isNotEmpty()) {
            // 3. Get download link
            val videoFiles = info.files.filter { file ->
                file.name.substringAfterLast('.', "").lowercase() in VIDEO_EXTENSIONS
            }
            val playableFiles = videoFiles.ifEmpty { info.files }
            val targetFile = if (episodeTarget != null) {
                selectEpisodeVideoFile(info.files, null, episodeTarget, TbFileInfo::name, TbFileInfo::size)
            } else fileIdx?.let { requestedIndex ->
                playableFiles.firstOrNull { it.id == requestedIndex.toLong() }
                    ?: playableFiles.getOrNull(requestedIndex)
            } ?: playableFiles.maxByOrNull { it.size }
                ?: throw Exception("No downloadable files found")

            val linkResp: TbResponse<String> =
                httpClient.get("$TB_BASE/torrents/requestdl") {
                    header("Authorization", "Bearer $apiKey")
                    parameter("token", apiKey)
                    parameter("torrent_id", torrentId)
                    parameter("file_id", targetFile.id)
                }.body()

            val downloadUrl = linkResp.data?.takeIf { it.isNotBlank() }
                ?: throw Exception("No download link available")

            return ResolvedStream(
                url = downloadUrl,
                service = DebridServiceType.TORBOX,
                fileName = targetFile.name,
                fileSize = targetFile.size,
            )
        }
        delay(2000)
    }

    throw Exception("Download timed out")
}

private suspend fun DebridClient.pmCheckCache(apiKey: String, hashes: List<String>): Map<String, Boolean> {
    // PM /cache/check — items[]=hash1&items[]=hash2
    val resp: PmCacheCheckResponse = httpClient.get("$PM_BASE/cache/check") {
        pmAuthorize(apiKey)
        hashes.forEach { parameter("items[]", it) }
    }.body()

    val result = mutableMapOf<String, Boolean>()
    resp.response.forEachIndexed { index, cached ->
        if (index < hashes.size) {
            result[hashes[index]] = cached
        }
    }
    return result
}

private suspend fun DebridClient.tbCheckCache(apiKey: String, hashes: List<String>): Map<String, Boolean> {
    // TB /torrents/checkcached — hash=hash1,hash2,hash3
    val hashParam = hashes.joinToString(",")
    val respText = httpClient.get("$TB_BASE/torrents/checkcached") {
        header("Authorization", "Bearer $apiKey")
        parameter("hash", hashParam)
        parameter("list_files", false)
        parameter("format", "object")
    }.bodyAsText()

    val result = mutableMapOf<String, Boolean>()
    val parsed = json.parseToJsonElement(respText)
    if (parsed is kotlinx.serialization.json.JsonObject) {
        val data = parsed["data"]
        if (data is kotlinx.serialization.json.JsonObject) {
            for (hash in hashes) {
                val entry = data[hash.lowercase()] ?: data[hash]
                val isCached = when (entry) {
                    is JsonObject -> entry.isNotEmpty()
                    is kotlinx.serialization.json.JsonArray -> entry.isNotEmpty()
                    else -> false
                }
                result[hash] = isCached
            }
        }
    }
    return result
}

private suspend fun DebridClient.tbGetInventory(apiKey: String): List<JsonObject> {
    val raw = httpClient.get("$TB_BASE/torrents/mylist") {
        header("Authorization", "Bearer $apiKey")
    }.bodyAsText()
    return torBoxInventory(raw)
}
