package com.torve.data.addon

import com.torve.domain.model.MediaType
import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlin.time.TimeSource
import io.ktor.client.request.prepareGet
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.http.Url
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.json.Json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Safe to display. Never put response text, request URLs or Ktor exception messages in diagnostics. */
internal class ManifestCheckFailure(val httpStatus: Int? = null, val incomplete: Boolean = false) :
    IllegalArgumentException(when (httpStatus) {
        401 -> "The extension rejected authentication (401). Check its configuration."
        403 -> "The extension denied access (403). Check its access settings."
        404, 410 -> "Extension details were not found ($httpStatus). Check the manifest URL."
        408, 504 -> "The extension timed out ($httpStatus). Try again later."
        429 -> "The extension is limiting requests (429). Try again later."
        null -> if (incomplete) "The extension returned incomplete details. Try again later."
            else "The extension did not return a valid manifest. Check its URL or try again later."
        else -> if (httpStatus in 500..599) "The extension service is unavailable ($httpStatus). Try again later."
            else "Could not load extension details (HTTP $httpStatus)."
    })

internal fun addonManifestEndpoint(address: String): String {
    val clean = address.trim().substringBefore('#')
    val path = clean.substringBefore('?').trimEnd('/').removeSuffix("/manifest.json")
    val query = clean.substringAfter('?', "")
    return "$path/manifest.json" + if (query.isBlank()) "" else "?$query"
}

private const val ADDON_MANIFEST_MAX_BYTES = 256 * 1024
private const val ADDON_STREAM_MAX_BYTES = 2 * 1024 * 1024
private const val ADDON_CATALOG_MAX_BYTES = 8 * 1024 * 1024
// Long-running shows can supply all episodes in one Stremio metadata response.
private const val ADDON_META_MAX_BYTES = 4 * 1024 * 1024
private const val ADDON_SUBTITLE_MAX_BYTES = 512 * 1024

/**
 * Generic Stremio addon client that supports any addon conforming
 * to the Stremio protocol (not just Torrentio).
 */
class StremioAddonClient(
    private val httpClient: HttpClient,
    private val json: Json,
    private val family: com.torve.data.profile.FamilyControls? = null,
    private val nativeCatalogueBaseUrl: String? = com.torve.data.metadata.platformMetadataBackendBaseUrl(),
    private val nativeCatalogueLanguage: () -> String = { "en" },
) {
    private val manifestNames = mutableMapOf<String, String>()
    // In-memory only. A successful lookup is evidence about this configuration
    // and profile alone. Never save the address to the diagnostics repository.
    private class RecentResult(val session: String?, val base: String) {
        val time = TimeSource.Monotonic.markNow()
    }
    private val recentResults = MutableStateFlow<List<RecentResult>>(emptyList())

    internal fun recentlyReturnedSources(baseUrl: String): Boolean {
        val current = family?.sessionKey()
        return recentResults.value.any { it.session == current && it.base == baseUrl.trimEnd('/') &&
            it.time.elapsedNow().inWholeMinutes < 10 }
    }

    /** Installation remains strict. Only a diagnostic may retry an empty-shaped 2xx reply. */
    suspend fun getManifest(baseUrl: String): StremioManifest = fetchManifest(baseUrl, revalidate = false)

    internal suspend fun checkManifest(baseUrl: String): StremioManifest = try {
        getManifest(baseUrl)
    } catch (failure: ManifestCheckFailure) {
        if (!failure.incomplete) throw failure
        fetchManifest(baseUrl, revalidate = true)
    }

    private suspend fun fetchManifest(baseUrl: String, revalidate: Boolean): StremioManifest {
        val response = httpClient.get(addonManifestEndpoint(baseUrl)) {
            expectSuccess = false
            if (revalidate) header("Cache-Control", "no-cache")
            header("User-Agent", "Mozilla/5.0 (Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36")
            header("Accept", "application/json,text/plain;q=0.9,*/*;q=0.8")
            header("Accept-Language", "en-US,en;q=0.9")
        }
        if (response.status.value !in 200..299) throw ManifestCheckFailure(response.status.value)
        val body = response.safeAddonBodyAsText(maxBytes = ADDON_MANIFEST_MAX_BYTES)
        val manifest = try {
            val obj = json.parseToJsonElement(body.trimStart().removePrefix("\uFEFF")) as? JsonObject
                ?: throw ManifestCheckFailure()
            if ("id" !in obj && "name" !in obj && "version" !in obj) {
                // A provider error object is never a successful manifest, even on HTTP 200.
                if ("error" in obj || "errors" in obj || "message" in obj) throw ManifestCheckFailure()
                throw ManifestCheckFailure(incomplete = true)
            }
            json.decodeFromJsonElement<StremioManifest>(obj)
        } catch (error: ManifestCheckFailure) {
            throw error
        } catch (_: IllegalArgumentException) {
            throw ManifestCheckFailure()
        }
        if (!StremioManifestCompatibility.validate(manifest).isCompatible) throw ManifestCheckFailure()
        manifestNames[baseUrl.trimEnd('/')] = manifest.name
        return manifest
    }

    /**
     * Fetch streams from any Stremio-compatible addon.
     */
    suspend fun getStreams(
        baseUrl: String,
        type: MediaType,
        imdbId: String,
        season: Int? = null,
        episode: Int? = null,
        onStreams: suspend (List<ParsedStream>) -> Unit = {},
    ): List<ParsedStream> {
        val sourceSession = family?.sessionKey()
        val stremioType = when (type) {
            MediaType.MOVIE -> "movie"
            MediaType.SERIES -> "series"
        }
        val stremioId = if (type == MediaType.SERIES && season != null && episode != null) {
            "$imdbId:$season:$episode"
        } else {
            imdbId
        }

        val url = "${baseUrl.trimEnd('/')}/stream/$stremioType/$stremioId.json"
        // CRITICAL: send the same browser-shaped headers we use for
        // /manifest.json. Some addon backends (Panda observed
        // 2026-05-04) silently return `streams: []` for /stream/
        // requests that arrive with Ktor's default Java-engine
        // User-Agent. The manifest fetch worked, the stream fetch
        // didn't, and the desktop got zero results while the
        // Android build (different Ktor engine -> different default
        // UA) worked with the same Panda config.
        return httpClient.prepareGet(url) {
            header("User-Agent", "Mozilla/5.0 (Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36")
            header("Accept", "application/x-ndjson,application/json;q=0.9")
            header("Accept-Language", "en-US,en;q=0.9")
        }
        .execute { response ->
            if (response.status.value !in 200..299) throw StreamLookupHttpFailure(response.status.value)
            val addonName = manifestNames[baseUrl.trimEnd('/')]
                ?: baseUrl.substringAfter("://").substringBefore("/")
            val origin = addonOriginForStream(baseUrl)
            fun parse(rows: List<StremioStream>) = rows.mapNotNull { row ->
                val parsed = StreamParser.parse(row, addonName, addonBaseUrl = origin)
                parsed.takeIf { it.resolvableKind() != ResolvableStreamKind.INVALID &&
                    it.directUrl?.let(::isProviderMessageVideo) != true }
            }
            parse(response.readAddonStreams(json, ADDON_STREAM_MAX_BYTES) { onStreams(parse(it)) }).also { results ->
                if (results.isNotEmpty() && sourceSession == family?.sessionKey()) {
                    val record = RecentResult(sourceSession, baseUrl.trimEnd('/'))
                    recentResults.update { history ->
                        listOf(record) + history.filter { it.session == sourceSession && it.base != record.base &&
                            it.time.elapsedNow().inWholeMinutes < 10 }.take(31)
                    }
                }
            }
        }
    }

    /**
     * Fetch streams from multiple addons in parallel-style (sequentially for simplicity).
     */
    suspend fun fetchRatingStreams(baseUrl: String, type: String, imdbId: String): List<StremioStream> {
        require(type in setOf("movie", "series") && imdbId.matches(Regex("tt[0-9]+")))
        family?.initialize()
        val source = family?.extensionSource(baseUrl)
        if (family?.state?.value?.configuration?.enabled == true && family.state.value.isKids &&
            (source == null || !family.allowsSource(source))) return emptyList()
        val stamp = family?.sessionKey()
        return httpClient.prepareGet("${baseUrl.trimEnd('/')}/stream/$type/$imdbId.json") {
            header("User-Agent", "Mozilla/5.0 (Torve; compatible Stremio client)")
            header("Accept", "application/json")
        }.execute { response ->
            if (response.status.value !in 200..299) return@execute emptyList()
            val rows = response.readAddonStreams(json, 64 * 1024) {}
            if (stamp != family?.sessionKey()) emptyList() else rows
        }
    }

    suspend fun fetchAllStreams(
        addonUrls: List<String>,
        type: MediaType,
        imdbId: String,
        season: Int? = null,
        episode: Int? = null,
    ): List<ParsedStream> {
        return addonUrls.flatMap { url ->
            try {
                getStreams(url, type, imdbId, season, episode)
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    /**
     * Fetch catalog items from a Stremio addon.
     * URL pattern: /catalog/{type}/{id}.json or /catalog/{type}/{id}/{extras}.json
     */
    suspend fun fetchCatalog(
        baseUrl: String,
        type: String,
        catalogId: String,
        skip: Int? = null,
        genre: String? = null,
        search: String? = null,
        failOnError: Boolean = false,
    ): StremioCatalogResponse = withContext(Dispatchers.Default) {
        family?.initialize()
        val familySource = family?.extensionSource(baseUrl)
        if (family?.state?.value?.configuration?.enabled == true && family.state.value.isKids && (familySource == null || !family.allowsSource(familySource))) return@withContext StremioCatalogResponse()
        val nativeId = nativeCatalogueId(baseUrl, catalogId).takeIf { nativeCatalogueBaseUrl != null }
        val native = nativeId != null
        val routedCatalogId = nativeId ?: catalogId
        val base = if (native) nativeCatalogueBaseUrl!!.trimEnd('/') + "/native" else baseUrl.trimEnd('/')
        val extras = buildList {
            genre?.let { add("genre=${it.encodeURLPathPart()}") }
            search?.let { add("search=${it.encodeURLPathPart()}") }
            skip?.let { add("skip=$it") }
        }
        val url = if (extras.isNotEmpty()) {
            "$base/catalog/$type/$routedCatalogId/${extras.joinToString("&")}.json"
        } else {
            "$base/catalog/$type/$routedCatalogId.json"
        }
        try {
            val response = httpClient.get(url) {
                header("User-Agent", "Mozilla/5.0 (Torve; compatible Stremio client)")
                if (native) parameter("language", nativeCatalogueLanguage().ifBlank { "en" })
            }
            check(response.status.value in 200..299) { "Catalogue returned HTTP ${response.status.value}" }
            val parsed = json.decodeFromString<StremioCatalogResponse>(response.safeAddonBodyAsText(maxBytes = ADDON_CATALOG_MAX_BYTES))
            if (family?.state?.value?.configuration?.enabled == true && family.state.value.isKids) {
                val visible = family.prepare(parsed.metas.map { it.toMediaItem() }, familySource ?: "unknown")
                val keys = visible.map { "${it.type.name}:${it.id}" }.toSet()
                parsed.copy(metas = parsed.metas.filter { "${com.torve.domain.model.MediaType.fromString(it.type).name}:${it.id}" in keys })
            } else parsed
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (failOnError) throw error
            StremioCatalogResponse()
        }
    }

    /**
     * Fetch detailed metadata for a single item.
     * URL pattern: /meta/{type}/{id}.json
     */
    suspend fun fetchMeta(
        baseUrl: String,
        type: String,
        id: String,
    ): StremioMetaResponse {
        family?.initialize()
        val source = family?.extensionSource(baseUrl)
        if (family?.state?.value?.configuration?.enabled == true && family.state.value.isKids && (source == null || !family.allowsSource(source))) return StremioMetaResponse()
        val stamp = family?.sessionKey()
        val url = "${baseUrl.trimEnd('/')}/meta/$type/$id.json"
        return try {
            val response = httpClient.get(url) {
                header("User-Agent", "Mozilla/5.0 (Torve; compatible Stremio client)")
            }
            val parsed = json.decodeFromString<StremioMetaResponse>(response.safeAddonBodyAsText(maxBytes = ADDON_META_MAX_BYTES))
            if (family?.state?.value?.configuration?.enabled == true && family.state.value.isKids) {
                val meta = parsed.meta ?: return StremioMetaResponse()
                if (stamp != family.sessionKey() || family.prepare(listOf(meta.toMediaItem()), source ?: "unknown").isEmpty()) StremioMetaResponse() else parsed
            } else parsed
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { StremioMetaResponse() }
    }

    /**
     * Fetch subtitles for a media item from a subtitle addon.
     * URL pattern: /subtitles/{type}/{id}.json
     */
    suspend fun fetchSubtitles(
        baseUrl: String,
        type: String,
        id: String,
    ): StremioSubtitleResponse {
        val url = "${baseUrl.trimEnd('/')}/subtitles/$type/$id.json"
        return try {
            val response = httpClient.get(url)
            json.decodeFromString(response.safeAddonBodyAsText(maxBytes = ADDON_SUBTITLE_MAX_BYTES))
        } catch (_: Exception) {
            StremioSubtitleResponse()
        }
    }
}

/** Only the explicitly migrated addon rows change provider on Apple. */
internal fun usesNativeCatalogue(baseUrl: String, catalogId: String): Boolean {
    return nativeCatalogueId(baseUrl, catalogId) != null
}

/** AIOStreams namespaces its installed TMDB catalogues with a source hash. */
internal fun nativeCatalogueId(baseUrl: String, catalogId: String): String? {
    if (ExtensionRuntimePolicy.userMetadataOnly) return null
    val supported = setOf("tmdb.year", "tmdb.language", "tmdb.top", "tmdb.trending", "tmdb.latest", "tmdb.search")
    val host = runCatching { Url(baseUrl).host.lowercase() }.getOrNull() ?: return null
    if (host.endsWith("-tmdb-addon.baby-beamup.club") || host == "tmdb-addon.baby-beamup.club") {
        return catalogId.takeIf { it in supported }
    }
    if (host.startsWith("aiostreams.")) {
        val canonical = Regex("^[a-f0-9]{7}\\.(tmdb\\.[a-z]+)$").matchEntire(catalogId)?.groupValues?.get(1)
        return canonical?.takeIf { it in supported }
    }
    return null
}

private fun addonOriginForStream(baseUrl: String): String {
    val trimmed = baseUrl.trimEnd('/')
    val scheme = trimmed.substringBefore("://", missingDelimiterValue = "")
    val host = trimmed
        .substringAfter("://", missingDelimiterValue = trimmed)
        .substringBefore("/")
        .substringBefore("?")
        .substringBefore("#")
    return if (scheme.isNotBlank() && host.isNotBlank()) {
        "$scheme://$host"
    } else {
        trimmed
    }
}
