package com.torve.data.channels

import com.torve.data.auth.UserIdProvider
import com.torve.db.Iptv_channel
import com.torve.db.Iptv_playlist
import com.torve.db.TorveDatabase
import com.torve.domain.model.EnrichedChannel
import com.torve.domain.model.EpgData
import com.torve.domain.model.EpgChannel
import com.torve.domain.model.EpgProgramme
import com.torve.domain.model.Channel
import com.torve.domain.model.ChannelContentType
import com.torve.domain.model.ChannelPlaylist
import com.torve.domain.model.PlaylistType
import com.torve.domain.model.asM3uVodEpisode
import com.torve.domain.model.channelIdentityCandidates
import com.torve.domain.model.channelMatchesIdentity
import com.torve.domain.model.canonicalEpgChannelKey
import com.torve.domain.model.epgChannelLookupKeys
import com.torve.domain.model.m3uVodEpisode
import com.torve.domain.model.stableChannelId
import com.torve.domain.diagnostics.DiagnosticsRedactor
import com.torve.domain.repository.ChannelRepository
import com.torve.domain.repository.ChannelPlaylistSummary
import com.torve.domain.repository.PlaylistAddProgress
import com.torve.domain.repository.PlaylistCountries
import com.torve.domain.repository.PlaylistCountryChoice
import com.torve.domain.repository.PlaylistEditException
import com.torve.domain.repository.PlaylistEditResult
import com.torve.domain.repository.EpgRefreshProgress
import com.torve.domain.repository.VodCategoryTypeCount
import com.torve.domain.repository.VodCountryFilter
import com.torve.data.network.HttpClientFactory
import com.torve.platform.torveVerboseLog
import com.torve.util.ioDispatcher
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.QueryResult
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.contentLength
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import kotlinx.datetime.Clock
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import io.ktor.http.Url
import kotlin.time.TimeSource
import com.torve.presentation.settings.OptionalAppFeature
import com.torve.presentation.settings.isAppFeatureEnabled

// Readers never take the import lock. Publish immutable snapshots scoped to the active profile.
private class PlaylistScopedCache<T>(private val owner: () -> String) {
    private val entries = MutableStateFlow<Map<Pair<String, String>, T>>(emptyMap())
    operator fun get(id: String): T? = entries.value[owner() to id]
    operator fun set(id: String, value: T) = put(owner(), id, value)
    fun put(user: String, id: String, value: T, onlyIfAbsent: Boolean = false) {
        val key = user to id
        entries.update { if (onlyIfAbsent && key in it) it else it + (key to value) }
    }
    fun remove(id: String, user: String = owner()) {
        val key = user to id
        entries.update { it - key }
    }
    fun clear() { entries.value = emptyMap() }
}

internal suspend fun parseWithEpgWindowFallback(
    requestedEnd: Long,
    now: Long,
    rowLimit: Int,
    parse: suspend (Long) -> EpgStreamIngestResult?,
): EpgStreamIngestResult? {
    var end = requestedEnd
    var result = parse(end) ?: return null
    for (hours in listOf(24, 12, 6)) {
        // Never retry malformed inputs, transport errors or the XML scanner safety limit.
        if (!result.stats.abortedByGlobalCap || result.stats.programmesKept < rowLimit) break
        val next = now + hours * 3_600_000L
        if (next >= end) continue
        end = next
        result = parse(end) ?: return null
    }
    return result
}

class ChannelRepositoryImpl(
    private val database: TorveDatabase,
    private val httpClient: HttpClient,
    private val m3uParser: M3uParser,
    private val epgParser: EpgParser,
    private val xtreamClient: XtreamClient,
    private val secureStorage: com.torve.domain.security.SecureStorage,
    private val userIdProvider: UserIdProvider,
    private val sqlDriver: SqlDriver,
    private val featurePreferences: com.torve.domain.repository.PreferencesRepository? = null,
    private val playlistGuides: PlaylistGuideStore? = null,
    /** Only for apps with a country screen: a new list then waits for the answer before importing. */
    private val askForCountries: Boolean = false,
) : ChannelRepository {
    private val countryStore = PlaylistCountryStore(database)
    private val openGroupLock = Mutex()

    private fun uid(): String = userIdProvider.currentDataUserId()

    companion object {
        private const val EPG_CONNECT_TIMEOUT_MS = 20_000L
        private const val EPG_REQUEST_TIMEOUT_MS = 120_000L
        private const val EPG_SOCKET_TIMEOUT_MS = 120_000L
        private const val EPG_MAX_FETCH_ATTEMPTS = 3
        private const val EPG_MAX_DOWNLOAD_BYTES = 100L * 1024L * 1024L
        // Streaming byte guard, not a memory allocation. Real-world aggregate
        // XMLTV feeds can exceed 400MB after gzip expansion while retaining a
        // small, windowed result set in memory/database.
        private const val EPG_MAX_UNCOMPRESSED_PARSE_BYTES = 768L * 1024L * 1024L
        private const val EPG_OVERALL_IMPORT_TIMEOUT_MS = 10L * 60L * 1000L
        private const val EPG_FORCE_IDENTITY_ACCEPT_ENCODING = true
        private const val EPG_MAX_PROGRAMMES_PER_CHANNEL_INGEST = 240
        private const val EPG_MAX_PROGRAMMES_TOTAL_INGEST = 150_000
        private const val EPG_MAX_PROGRAMMES_PER_CHANNEL_IN_MEMORY = 240
        private const val EPG_MAX_PROGRAMMES_TOTAL_IN_MEMORY = 4_000
        private const val EPG_MAX_CHANNELS_IN_MEMORY = 160
        private const val PREF_EPG_WINDOW_HOURS_AHEAD = "epg_window_hours_ahead"
        private const val PREF_EPG_WINDOW_HOURS_BEHIND = "epg_window_hours_behind"
        private const val PREF_EPG_LOAD_STATE_PREFIX = "epg_load_state_"
        private const val PREF_EPG_ACTIVE_GENERATION_PREFIX = "epg_active_generation_"
        private const val PREF_CHANNEL_ACTIVE_GENERATION_PREFIX = "channel_active_generation_"
        private const val PREF_CHANNEL_LAST_SYNC_PREFIX = "channel_last_sync_"
        private const val PREF_CHANNEL_STAGED_GENERATION_PREFIX = "channel_staged_generation_"
        private const val PREF_CHANNEL_SNAPSHOT_SIGNATURE_PREFIX = "channel_snapshot_signature_"
        internal const val DEFAULT_EPG_WINDOW_HOURS_AHEAD = 48
        private const val DEFAULT_EPG_WINDOW_HOURS_BEHIND = 1
        private const val MAX_EPG_WINDOW_HOURS_BEHIND = 18
        private const val EPG_STATE_IDLE = "IDLE"
        private const val EPG_STATE_LOADING = "LOADING"
        private const val EPG_STATE_READY = "READY"
        private const val EPG_STATE_ERROR = "ERROR"
        private const val EPG_DEBUG_LOG_ENABLED = false
        private const val CHANNEL_DEBUG_LOG_ENABLED = false
        private const val PLAYLIST_CACHE_MAX_CHANNELS = 10_000
        private const val CHANNEL_INSERT_BIND_COUNT = 24
        private const val CHANNEL_INSERT_BATCH_SIZE = 40
        // On a Fire TV Stick, committing 2,000 rows at a time saved about 2.6 times as fast as 40.
        private const val CHANNEL_COMMIT_SIZE = 2_000
        private const val CHANNEL_DELETE_STEP = 500
        private const val OPENED_GROUP_SORT_BASE = 10_000_000
        private const val OPENED_GROUP_FRESH_MS = 24 * 3_600_000L
        private const val BULK_CHANNEL_INSERT_QUERY_ID = 1_947_204_611
        private const val M3U_MAX_BODY_BYTES = 32 * 1024 * 1024
        private const val M3U_INITIAL_BODY_BUFFER_BYTES = 256 * 1024
        private const val M3U_READ_CHUNK_BYTES = 64 * 1024
    }

    // ── Secure Xtream password storage ────────────────────────
    // Match SQLite's (data owner, playlist ID) key. Length framing keeps
    // delimiters in either identifier unambiguous. Sign-out clears xtream_pwd_.
    private fun xtreamPasswordKey(owner: String, playlistId: String) =
        "xtream_pwd_v2:${owner.length}:$owner:$playlistId"

    private val xtreamCredentialLock = Mutex()

    private fun requireCurrentOwner(owner: String) {
        if (owner != uid()) throw CancellationException("The active profile changed")
    }

    // Run before adding or removing a possible claimant. A shared old value
    // must not suddenly look attributable after one of the rows disappears.
    private suspend fun migrateLegacyXtreamKey(owner: String, playlistId: String) {
        if (playlistId.startsWith("v2:")) return // never use another scoped key as a legacy key
        val legacyKey = "xtream_pwd_$playlistId"
        val legacy = secureStorage.getString(legacyKey) ?: return
        requireCurrentOwner(owner)
        val rows = sqlDriver.executeQuery(
            null, "SELECT user_id, server, username FROM iptv_playlist WHERE id = ? AND type = 'xtream'",
            { cursor ->
                QueryResult.Value(buildList {
                    while (cursor.next().value) {
                        add(Triple(cursor.getString(0).orEmpty(), cursor.getString(1), cursor.getString(2)))
                    }
                })
            },
            1,
        ) { bindString(0, playlistId) }.value
        // Profiles of one account that use the same provider login all shared this value.
        val sameLogin = rows.isNotEmpty() && !rows.first().second.isNullOrBlank() &&
            !rows.first().third.isNullOrBlank() &&
            rows.distinctBy { Triple(it.first.substringBefore("::profile:"), it.second, it.third) }.size == 1
        // Quarantine an unowned or ambiguous value outside all readable owner
        // slots. A fresh authenticated edit can supply the missing credential.
        val targets = if (rows.size == 1 || sameLogin) rows.map { xtreamPasswordKey(it.first, playlistId) }
            else listOf("xtream_pwd_v2:unassigned:$playlistId")
        for (target in targets) {
            if (secureStorage.getString(target) != null) continue
            requireCurrentOwner(owner)
            secureStorage.putString(target, legacy)
            check(secureStorage.getString(target) == legacy) { "Could not migrate playlist credentials" }
        }
        requireCurrentOwner(owner)
        secureStorage.remove(legacyKey)
    }

    private suspend fun saveXtreamPassword(owner: String, playlistId: String, password: String) =
        xtreamCredentialLock.withLock {
            secureStorage.putString(xtreamPasswordKey(owner, playlistId), password)
        }

    private suspend fun loadXtreamPassword(owner: String, playlistId: String): String? =
        xtreamCredentialLock.withLock {
            requireCurrentOwner(owner)
            migrateLegacyXtreamKey(owner, playlistId)
            requireCurrentOwner(owner)
            secureStorage.getString(xtreamPasswordKey(owner, playlistId)).also {
                requireCurrentOwner(owner)
            }
        }

    private suspend fun removeXtreamPassword(owner: String, playlistId: String) =
        xtreamCredentialLock.withLock {
            secureStorage.remove(xtreamPasswordKey(owner, playlistId))
        }

    /** Migrate any plaintext passwords from SQLite to secure storage. Idempotent. */
    private suspend fun migrateXtreamPasswords(owner: String) {
        val playlists = database.torveQueries.getAllPlaylists(userId = owner).executeAsList()
        for (row in playlists) {
            if (row.type == "xtream" && !row.password.isNullOrBlank()) {
                val existing = loadXtreamPassword(owner, row.id)
                if (existing == null) {
                    saveXtreamPassword(owner, row.id, row.password)
                    check(loadXtreamPassword(owner, row.id) == row.password) { "Could not migrate playlist credentials" }
                }
                // Null out plaintext password in SQLite
                requireCurrentOwner(owner)
                if (database.torveQueries.getPlaylist(owner, row.id).executeAsOneOrNull() != row) continue
                database.torveQueries.insertPlaylist(
                    user_id = owner,
                    id = row.id,
                    name = row.name,
                    url = row.url,
                    epg_url = row.epg_url,
                    channel_count = row.channel_count,
                    last_updated = row.last_updated,
                    type = row.type,
                    server = row.server,
                    username = row.username,
                    password = null,
                )
            }
        }
    }

    // In-memory cache of parsed playlists and EPG data
    private val playlistCache = PlaylistScopedCache<List<Channel>>(::uid)
    // Readers may recover a crashed import, but must never delete a live writer's stage.
    private val activeCatalogWrites = kotlinx.coroutines.flow.MutableStateFlow<Map<String, Int>>(emptyMap())
    private fun beginCatalogWrite(key: String) {
        activeCatalogWrites.update { it + (key to ((it[key] ?: 0) + 1)) }
    }
    private fun endCatalogWrite(key: String) {
        activeCatalogWrites.update { counts ->
            val remaining = (counts[key] ?: 1) - 1
            if (remaining > 0) counts + (key to remaining) else counts - key
        }
    }
    private val epgCache = PlaylistScopedCache<EpgData>(::uid)
    private val epgErrorCache = PlaylistScopedCache<String?>(::uid)
    private val epgProgressCache = PlaylistScopedCache<EpgBatchProgress>(::uid)

    private suspend fun repairDuplicatePlaylistsForCurrentUser(owner: String = uid()): DuplicatePlaylistRepairResult {
        val result = repairDuplicatePlaylistsForUser(
            database = database,
            userId = owner,
            loadXtreamPassword = { loadXtreamPassword(owner, it) },
            saveXtreamPassword = { id, password -> saveXtreamPassword(owner, id, password) },
            removeXtreamPassword = { removeXtreamPassword(owner, it) },
        )
        requireCurrentOwner(owner)
        (result.removedPlaylistIds + result.touchedPlaylistIds).forEach { playlistId ->
            playlistCache.remove(playlistId)
            epgCache.remove(playlistId)
            epgErrorCache.remove(playlistId)
            epgProgressCache.remove(playlistId)
        }
        return result
    }

    private fun findExistingM3uPlaylist(
        url: String,
        excludedId: String? = null,
    ): Iptv_playlist? {
        val identity = m3uPlaylistIdentity(url) ?: return null
        return database.torveQueries.getAllPlaylists(userId = uid())
            .executeAsList()
            .firstOrNull { row ->
                row.id != excludedId &&
                    playlistIdentityFor(
                        type = row.type,
                        url = row.url,
                        server = row.server,
                        username = row.username,
                    ) == identity
            }
    }

    private fun findExistingXtreamPlaylist(
        server: String,
        username: String,
        excludedId: String? = null,
    ): Iptv_playlist? {
        val identity = xtreamPlaylistIdentity(server, username) ?: return null
        return database.torveQueries.getAllPlaylists(userId = uid())
            .executeAsList()
            .firstOrNull { row ->
                row.id != excludedId &&
                    playlistIdentityFor(
                        type = row.type,
                        url = row.url,
                        server = row.server,
                        username = row.username,
                    ) == identity
            }
    }

    private fun mergeDuplicateM3uMetadataIfUseful(
        existing: Iptv_playlist,
        epgUrl: String?,
    ): Iptv_playlist {
        val normalizedEpg = epgUrl?.trim()?.takeIf { it.isNotEmpty() }
        if (existing.epg_url.isNullOrBlank() && normalizedEpg != null) {
            database.torveQueries.insertPlaylist(
                user_id = uid(),
                id = existing.id,
                name = existing.name,
                url = existing.url,
                epg_url = normalizedEpg,
                channel_count = existing.channel_count,
                last_updated = Clock.System.now().toEpochMilliseconds(),
                type = existing.type,
                server = existing.server,
                username = existing.username,
                password = null,
            )
            return database.torveQueries.getPlaylist(userId = uid(), playlistId = existing.id)
                .executeAsOneOrNull()
                ?: existing
        }
        return existing
    }

    // Secure storage is independent of SQLite. The store can throw after
    // persisting the new value, including while a profile is changing.
    private suspend fun <T> withXtreamPassword(
        owner: String,
        playlistId: String,
        password: String,
        commit: suspend (previous: String?) -> T,
    ): T {
        val context = currentCoroutineContext()
        fun checkOwner() {
            context.ensureActive()
            if (owner != uid()) throw CancellationException("The active profile changed")
        }
        checkOwner()
        val account = userIdProvider.currentUserId()
        val previous = loadXtreamPassword(owner, playlistId)
        checkOwner()
        if (previous == password) return commit(previous)
        try {
            saveXtreamPassword(owner, playlistId, password)
            checkOwner()
            return commit(previous)
        } catch (failure: Throwable) {
            withContext(NonCancellable) {
                try {
                    xtreamCredentialLock.withLock {
                        val key = xtreamPasswordKey(owner, playlistId)
                        // Sign-out may already have cleared this write. A subsequent
                        // save may have superseded it. Neither belongs to this rollback.
                        if (secureStorage.getString(key) != password) return@withLock
                        val saved = database.torveQueries.getPlaylist(owner, playlistId).executeAsOneOrNull()
                        // A profile switch retains the account and its playlist.
                        // A write that completed after logout or deletion must go.
                        if (previous != null && userIdProvider.currentUserId() == account && saved?.type == "xtream") {
                            secureStorage.putString(key, previous)
                        } else {
                            secureStorage.remove(key)
                        }
                    }
                } catch (rollback: Throwable) {
                    failure.addSuppressed(rollback)
                }
            }
            throw failure
        }
    }

    private suspend fun mergeDuplicateXtreamMetadataIfUseful(
        owner: String,
        existing: Iptv_playlist,
        password: String,
        epgUrl: String?,
    ): ChannelPlaylist = refreshPlaylistMutexFor(existing.id).withLock {
        val q = database.torveQueries
        fun checkCurrent() {
            if (owner != uid() || q.getPlaylist(owner, existing.id).executeAsOneOrNull() != existing) {
                throw CancellationException("Playlist or profile changed")
            }
        }
        checkCurrent()
        withXtreamPassword(owner, existing.id, password) { previous ->
            val guide = epgUrl ?: if (previous != null && existing.server != null && existing.username != null &&
                existing.epg_url == buildXtreamEpgUrl(existing.server, existing.username, previous)
            ) buildXtreamEpgUrl(existing.server, existing.username, password) else null
            database.transactionWithResult {
                checkCurrent()
                if (guide == null || guide == existing.epg_url) return@transactionWithResult existing
                val now = Clock.System.now().toEpochMilliseconds()
                q.updatePlaylistEpgUrl(guide, now, owner, existing.id)
                existing.copy(epg_url = guide, last_updated = now)
            }
        }.toDomainPlaylist(password)
    }

    private suspend fun Iptv_playlist.toDomainPlaylist(knownPassword: String? = null): ChannelPlaylist {
        return ChannelPlaylist(
            id = id,
            name = name,
            url = url,
            epgUrl = epg_url,
            channelCount = channel_count.toInt(),
            lastUpdated = last_updated,
            type = PlaylistType.fromString(type),
            server = server,
            username = username,
            password = if (type == "xtream") knownPassword ?: loadXtreamPassword(user_id, id) else null,
        )
    }

    // A guide can be opened while the system worker is also downloading it.
    private val refreshEpgMutexes = MutableStateFlow<Map<String, Mutex>>(emptyMap())
    private fun refreshEpgMutexFor(playlistId: String): Mutex {
        refreshEpgMutexes.update { if (playlistId in it) it else it + (playlistId to Mutex()) }
        return refreshEpgMutexes.value.getValue(playlistId)
    }
    private val refreshPlaylistMutexes = MutableStateFlow<Map<String, Mutex>>(emptyMap())
    private fun refreshPlaylistMutexFor(playlistId: String): Mutex {
        refreshPlaylistMutexes.update { if (playlistId in it) it else it + (playlistId to Mutex()) }
        return refreshPlaylistMutexes.value.getValue(playlistId)
    }
    private val catalogRefreshCoalescer = InFlightRefreshCoalescer()
    private val epgHttpClient: HttpClient by lazy {
        HttpClientFactory.createEpgStreamingClient(
            forceIdentityEncoding = EPG_FORCE_IDENTITY_ACCEPT_ENCODING,
        )
    }
    private val playlistHttpClient: HttpClient by lazy {
        HttpClientFactory.createEpgStreamingClient(
            forceIdentityEncoding = false,
        )
    }

    private data class EpgChannelMapping(
        val byXmltvId: Map<String, String>,
        val byNormalizedName: Map<String, String>,
        val allowedCanonicalKeys: Set<String>,
        val variants: EpgVariants = EpgVariants(),
    )

    private data class DownloadedEpg(
        val download: EpgDownloadResult,
        val contentEncoding: String,
        val contentLength: Long?,
        val downloadMs: Long,
    )

    override suspend fun addPlaylist(
        name: String,
        url: String,
        epgUrl: String?,
        id: String?,
        onProgress: ((PlaylistAddProgress) -> Unit)?,
    ): ChannelPlaylist {
        val owner = uid()
        val existing = findExistingM3uPlaylist(url = url, excludedId = id)
        if (existing != null && existing.channel_count > 0) {
            return mergeDuplicateM3uMetadataIfUseful(existing, epgUrl).toDomainPlaylist()
        }
        // A previous rejected import may have left an empty named source.
        // Revalidate the feed on retry and reuse that source only after success.
        val id = existing?.id ?: id ?: "ch_${Clock.System.now().toEpochMilliseconds()}"
        val previous = database.torveQueries.getPlaylist(owner, id).executeAsOneOrNull()
        // Type changes go through removePlaylist first, while all original
        // claimants of a legacy Xtream credential can still be identified.
        if (previous?.type.equals("xtream", ignoreCase = true)) throw PlaylistImportException()
        val now = Clock.System.now().toEpochMilliseconds()

        // Stream the M3U body so the UI can show real byte-level progress even
        // on large playlists. Falls back to bodyAsText for trivially small
        // responses where streaming overhead isn't worth it.
        val m3uContent = playlistHttpClient.prepareGet(url).execute { response ->
            readM3uResponseAsText(response, onProgress)
        }

        onProgress?.invoke(PlaylistAddProgress(m3uContent.length.toLong(), m3uContent.length.toLong(), PlaylistAddProgress.Phase.PARSING))
        val parsed = m3uParser.parse(m3uContent, id).requireValidSnapshot()
        val resolvedEpgUrl = epgUrl ?: previous?.epg_url ?: parsed.epgUrl

        onProgress?.invoke(PlaylistAddProgress(m3uContent.length.toLong(), m3uContent.length.toLong(), PlaylistAddProgress.Phase.SAVING))
        refreshPlaylistMutexFor(id).withLock {
            persistPlaylistSnapshot(
                owner = owner,
                previous = previous,
                playlistId = id,
                playlistName = name,
                playlistUrl = url,
                epgUrl = resolvedEpgUrl,
                playlistType = "m3u",
                server = null,
                username = null,
                password = null,
                channels = parsed.channels,
                updatedAt = now,
            )
        }
        if (owner != uid()) throw CancellationException("The active profile changed")
        refreshEpgForPlaylist(id, resolvedEpgUrl, owner = owner)

        return ChannelPlaylist(
            id = id,
            name = name,
            url = url,
            epgUrl = resolvedEpgUrl,
            channelCount = parsed.channels.size,
            lastUpdated = now,
            type = PlaylistType.M3U,
        )
    }

    private suspend fun readM3uResponseAsText(
        response: HttpResponse,
        onProgress: ((PlaylistAddProgress) -> Unit)? = null,
    ): String {
        if (response.status.value == 206 || response.headers["Content-Range"] != null) throw PlaylistImportException()
        if (!response.status.isSuccess()) {
            throw IllegalStateException("M3U playlist request failed with HTTP ${response.status.value}")
        }
        val declaredLength = response.contentLength()
        if (declaredLength != null && declaredLength > M3U_MAX_BODY_BYTES) {
            throw PlaylistImportException(tooLarge = true)
        }

        val channel = response.bodyAsChannel()
        val chunk = ByteArray(M3U_READ_CHUNK_BYTES)
        var bytes = ByteArray(minOf(M3U_INITIAL_BODY_BUFFER_BYTES, M3U_MAX_BODY_BYTES))
        var total = 0
        onProgress?.invoke(PlaylistAddProgress(0L, declaredLength, PlaylistAddProgress.Phase.DOWNLOADING))
        while (true) {
            val remainingBeforeLimit = M3U_MAX_BODY_BYTES + 1 - total
            if (remainingBeforeLimit <= 0) {
                throw PlaylistImportException(tooLarge = true)
            }
            val read = channel.readAvailable(chunk, 0, minOf(chunk.size, remainingBeforeLimit))
            if (read <= 0) break
            val newTotal = total + read
            if (newTotal > M3U_MAX_BODY_BYTES) {
                throw PlaylistImportException(tooLarge = true)
            }
            if (newTotal > bytes.size) {
                var newSize = bytes.size
                while (newSize < newTotal && newSize < M3U_MAX_BODY_BYTES) {
                    newSize = minOf(M3U_MAX_BODY_BYTES, newSize * 2)
                }
                if (newSize < newTotal) {
                    throw PlaylistImportException(tooLarge = true)
                }
                bytes = bytes.copyOf(newSize)
            }
            chunk.copyInto(bytes, destinationOffset = total, startIndex = 0, endIndex = read)
            total = newTotal
            onProgress?.invoke(PlaylistAddProgress(total.toLong(), declaredLength, PlaylistAddProgress.Phase.DOWNLOADING))
        }
        // Compressed Content-Length describes encoded bytes, not the decoded stream.
        if (declaredLength != null && response.headers["Content-Encoding"].isNullOrBlank() &&
            total.toLong() < declaredLength
        ) throw PlaylistImportException()
        return bytes.decodeToString(0, total)
    }

    override suspend fun saveM3uPlaylistConfig(
        name: String,
        url: String,
        epgUrl: String?,
        id: String?,
    ): ChannelPlaylist = withContext(ioDispatcher) {
        val owner = uid()
        findExistingM3uPlaylist(url = url, excludedId = id)?.let { existing ->
            return@withContext mergeDuplicateM3uMetadataIfUseful(existing, epgUrl).toDomainPlaylist()
        }
        val playlistId = id ?: "ch_${Clock.System.now().toEpochMilliseconds()}"
        val now = Clock.System.now().toEpochMilliseconds()
        val normalizedEpgUrl = epgUrl?.trim()?.takeIf { it.isNotEmpty() }
        refreshPlaylistMutexFor(playlistId).withLock {
            requireCurrentOwner(owner)
            persistPlaylistConfigOnly(
                owner = owner,
                playlistId = playlistId,
                playlistName = name,
                playlistUrl = url,
                epgUrl = normalizedEpgUrl,
                playlistType = "m3u",
                server = null,
                username = null,
                password = null,
                updatedAt = now,
            )
        }
        ChannelPlaylist(
            id = playlistId,
            name = name,
            url = url,
            epgUrl = normalizedEpgUrl,
            channelCount = 0,
            lastUpdated = now,
            type = PlaylistType.M3U,
        )
    }

    override suspend fun addXtreamPlaylist(
        name: String,
        server: String,
        username: String,
        password: String,
        id: String?,
        epgUrl: String?,
    ): ChannelPlaylist {
        val owner = uid()
        val normalizedServer = normalizeXtreamServer(server) ?: server.normalizeHttpSchemeWhitespace().trimEnd('/')
        val explicitEpgUrl = epgUrl?.trim()?.takeIf { it.isNotEmpty() }
        val xtreamEpgUrl = explicitEpgUrl
            ?: buildXtreamEpgUrl(normalizedServer, username, password)
        val duplicate = findExistingXtreamPlaylist(
            server = normalizedServer,
            username = username,
            excludedId = id,
        )
        // The identity excludes the password. A duplicate still has to sign in
        // before it can change an existing account or reach the backup path.
        requireActiveXtreamAccount(xtreamClient.authenticate(normalizedServer, username, password))
        currentCoroutineContext().ensureActive()
        if (owner != uid()) throw CancellationException("The active profile changed")
        if (duplicate != null) {
            return mergeDuplicateXtreamMetadataIfUseful(owner, duplicate, password, explicitEpgUrl)
        }

        val id = id ?: "xtream_${Clock.System.now().toEpochMilliseconds()}"
        val now = Clock.System.now().toEpochMilliseconds()

        val (liveCategories, vodCategories, seriesCategories) = coroutineScope {
            val live = async { xtreamClient.getLiveCategories(normalizedServer, username, password) }
            val vod = async {
                runCatching { xtreamClient.getVodCategories(normalizedServer, username, password) }
                    .onFailure { channelDebugLog("Xtream VOD category fetch failed for playlist $id: ${it.message}") }
                    .getOrDefault(emptyList())
            }
            val series = async {
                runCatching { xtreamClient.getSeriesCategories(normalizedServer, username, password) }
                    .onFailure { channelDebugLog("Xtream series category fetch failed for playlist $id: ${it.message}") }
                    .getOrDefault(emptyList())
            }
            Triple(live.await(), vod.await(), series.await())
        }

        currentCoroutineContext().ensureActive()
        if (owner != uid()) throw CancellationException("The active profile changed")
        val groups = providerGroups(liveCategories, vodCategories, seriesCategories)
        if (askForCountries && groups.byCountry().size > 1) {
            val saved = saveXtreamPlaylistConfig(name, server, username, password, id, explicitEpgUrl)
            countryStore.saveGroups(owner, saved.id, groups)
            return saved
        }
        val (liveCount, _) = refreshPlaylistMutexFor(id).withLock {
            withXtreamPassword(owner, id, password) {
                persistXtreamChannelsStreaming(
                    ownerId = owner,
                    playlistId = id,
                    playlistName = name,
                    playlistUrl = "$normalizedServer/player_api.php",
                    epgUrl = xtreamEpgUrl,
                    server = normalizedServer,
                    username = username,
                    password = password,
                    liveCategories = liveCategories,
                    vodCategories = vodCategories,
                    seriesCategories = seriesCategories,
                    updatedAt = now,
                )
            }
        }
        refreshEpgForPlaylist(id, xtreamEpgUrl, owner = owner)

        return ChannelPlaylist(
            id = id,
            name = name,
            url = "$normalizedServer/player_api.php",
            epgUrl = xtreamEpgUrl,
            channelCount = liveCount,
            lastUpdated = now,
            type = PlaylistType.XTREAM,
            server = normalizedServer,
            username = username,
            password = password, // in-memory only for immediate use
        )
    }

    override suspend fun saveXtreamPlaylistConfig(
        name: String,
        server: String,
        username: String,
        password: String,
        id: String?,
        epgUrl: String?,
    ): ChannelPlaylist = withContext(ioDispatcher) {
        val owner = uid()
        val normalizedServer = normalizeXtreamServer(server) ?: server.normalizeHttpSchemeWhitespace().trimEnd('/')
        val explicitEpgUrl = epgUrl?.trim()?.takeIf { it.isNotEmpty() }
        val normalizedEpgUrl = explicitEpgUrl
            ?: buildXtreamEpgUrl(normalizedServer, username, password)
        findExistingXtreamPlaylist(
            server = normalizedServer,
            username = username,
            excludedId = id,
        )?.let { existing ->
            return@withContext mergeDuplicateXtreamMetadataIfUseful(owner, existing, password, explicitEpgUrl)
        }

        val playlistId = id ?: "xtream_${Clock.System.now().toEpochMilliseconds()}"
        val now = Clock.System.now().toEpochMilliseconds()
        refreshPlaylistMutexFor(playlistId).withLock {
            withXtreamPassword(owner, playlistId, password) {
                persistPlaylistConfigOnly(
                    owner = owner,
                    playlistId = playlistId,
                    playlistName = name,
                    playlistUrl = "$normalizedServer/player_api.php",
                    epgUrl = normalizedEpgUrl,
                    playlistType = "xtream",
                    server = normalizedServer,
                    username = username,
                    password = null,
                    updatedAt = now,
                )
            }
        }
        ChannelPlaylist(
            id = playlistId,
            name = name,
            url = "$normalizedServer/player_api.php",
            epgUrl = normalizedEpgUrl,
            channelCount = 0,
            lastUpdated = now,
            type = PlaylistType.XTREAM,
            server = normalizedServer,
            username = username,
            password = password,
        )
    }

    private fun providerGroups(live: List<XtreamCategory>, vod: List<XtreamCategory>, series: List<XtreamCategory>) =
        listOf(ChannelContentType.LIVE to live, ChannelContentType.VOD_MOVIE to vod, ChannelContentType.VOD_SERIES to series)
            .flatMap { (type, categories) ->
                categories.filter { it.categoryId.isNotBlank() }.map { ProviderGroup(it.categoryId, it.categoryName, type) }
            }

    private fun needsCountryChoice(owner: String, playlistId: String): Boolean =
        askForCountries && countryStore.choice(owner, playlistId) == null &&
            database.torveQueries.getPreference(owner, channelActiveGenerationPrefKey(playlistId)).executeAsOneOrNull() == null &&
            countryStore.groups(owner, playlistId).byCountry().size > 1

    override suspend fun getPlaylistCountries(playlistId: String): PlaylistCountries? = withContext(ioDispatcher) {
        val owner = uid()
        val playlist = database.torveQueries.getPlaylist(owner, playlistId).executeAsOneOrNull()
        val server = playlist?.server
        val username = playlist?.username
        if (playlist?.type != "xtream" || server == null || username == null) return@withContext null
        if (countryStore.groups(owner, playlistId).isEmpty()) {
            val password = loadXtreamPassword(owner, playlistId) ?: throw XtreamAccountRejected(inactive = false)
            val live = xtreamClient.getLiveCategories(server, username, password)
            suspend fun optional(load: suspend () -> List<XtreamCategory>) = try {
                load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            val vod = optional { xtreamClient.getVodCategories(server, username, password) }
            val series = optional { xtreamClient.getSeriesCategories(server, username, password) }
            requireCurrentOwner(owner)
            countryStore.saveGroups(owner, playlistId, providerGroups(live, vod, series))
        }
        PlaylistCountries(
            playlistId, countryStore.groups(owner, playlistId).byCountry(),
            countryStore.choice(owner, playlistId), needsCountryChoice(owner, playlistId),
        )
    }

    override suspend fun awaitsCountryChoice(playlistId: String) = withContext(ioDispatcher) { needsCountryChoice(uid(), playlistId) }

    override suspend fun choosePlaylistCountries(playlistId: String, choice: PlaylistCountryChoice) = withContext(ioDispatcher) {
        require(choice.all || choice.countries.isNotEmpty()) { "Choose at least one country" }
        val owner = uid()
        checkNotNull(database.torveQueries.getPlaylist(owner, playlistId).executeAsOneOrNull()) { "Playlist not found" }
        countryStore.saveChoice(owner, playlistId, choice)
    }

    /** Film and series groups of the chosen countries whose contents have not been loaded yet. */
    private fun unopenedGroups(playlistId: String): List<ProviderGroup> {
        val owner = uid()
        val limit = countryStore.choice(owner, playlistId).limited() ?: return emptyList()
        val opened = countryStore.opened(owner, playlistId).keys
        return countryStore.groups(owner, playlistId)
            .filter { it.type != ChannelContentType.LIVE && limit.includes(it.name) && countryStore.openedKey(it.type, it.title) !in opened }
            .distinctBy { it.type to it.title }
    }

    private suspend fun openGroupIfNeeded(playlistId: String, title: String, type: ChannelContentType) {
        if (type != ChannelContentType.VOD_MOVIE && type != ChannelContentType.VOD_SERIES) return
        val owner = uid()
        val limit = countryStore.choice(owner, playlistId).limited() ?: return
        val key = countryStore.openedKey(type, title)
        fun openedAt(): Long? = countryStore.opened(owner, playlistId)[key]
        fun fresh() = openedAt()?.let { Clock.System.now().toEpochMilliseconds() - it in 0 until OPENED_GROUP_FRESH_MS } == true
        if (fresh()) return
        openGroupLock.withLock {
            if (fresh()) return
            requireCurrentOwner(owner)
            val groups = countryStore.groups(owner, playlistId).filter { it.type == type && it.title == title && limit.includes(it.name) }
            val playlist = database.torveQueries.getPlaylist(owner, playlistId).executeAsOneOrNull() ?: return
            val server = playlist.server ?: return
            val username = playlist.username ?: return
            if (groups.isEmpty()) return
            try {
                val password = loadXtreamPassword(owner, playlistId) ?: throw XtreamAccountRejected(inactive = false)
                val channels = LinkedHashMap<String, Channel>()
                for (group in groups) {
                    val names = mapOf(group.id to XtreamCategory(categoryId = group.id, categoryName = group.name))
                    if (type == ChannelContentType.VOD_MOVIE) {
                        xtreamClient.streamVodStreams(server, username, password, categoryId = group.id) { stream ->
                            channels[stream.streamId] = xtreamClient.mapVodStreamToChannel(
                                stream.copy(categoryId = group.id), names, server, username, password, playlistId)
                        }
                    } else {
                        xtreamClient.streamSeries(server, username, password, categoryId = group.id) { series ->
                            channels[series.seriesId] = xtreamClient.mapSeriesStreamToChannel(
                                series.copy(categoryId = group.id), names, server, username, password, playlistId)
                        }
                    }
                }
                val now = Clock.System.now().toEpochMilliseconds()
                database.transaction {
                    requireCurrentOwner(owner)
                    // A refresh that finishes meanwhile keeps this group, because it copies whatever is active then.
                    val active = getActiveChannelGeneration(playlistId) ?: return@transaction
                    sqlDriver.execute(null, """DELETE FROM iptv_channel WHERE user_id = ? AND playlist_id = ?
                        AND generation_id = ? AND content_type = ? AND group_title = ?""", 5) {
                        bindString(0, owner); bindString(1, playlistId); bindLong(2, active)
                        bindString(3, type.name); bindString(4, title)
                    }
                    insertChannelGroupAllRaw(owner, playlistId, active, channels.values.toList(), OPENED_GROUP_SORT_BASE, now)
                    countryStore.saveOpened(owner, playlistId, countryStore.opened(owner, playlistId) + (key to now))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // An older copy of this group is better than an error.
                if (openedAt() == null) throw failure
            }
        }
    }

    /** Moves the opened film and series groups into the new import, unless the account or the choice changed. */
    private fun keepOpenedGroups(owner: String, playlistId: String, from: Long?, to: Long, limit: PlaylistCountryChoice?,
        server: String, credentials: String) {
        val opened = countryStore.opened(owner, playlistId)
        if (opened.isEmpty()) return
        val kept = if (limit == null || from == null) emptyMap() else opened.filterKeys { key ->
            val type = key.substringBefore('|')
            val title = key.substringAfter('|')
            val path = if (type == ChannelContentType.VOD_MOVIE.name) "movie" else "series"
            val prefix = "$server/$path/$credentials/"
            limit.includes(title.removePrefix("VOD: ")) && sqlDriver.execute(null, """UPDATE iptv_channel SET generation_id = ?
                WHERE user_id = ? AND playlist_id = ? AND generation_id = ? AND content_type = ? AND group_title = ?
                AND substr(stream_url, 1, ?) = ?""", 8) {
                bindLong(0, to); bindString(1, owner); bindString(2, playlistId); bindLong(3, from)
                bindString(4, type); bindString(5, title); bindLong(6, prefix.length.toLong()); bindString(7, prefix)
            }.value > 0L
        }
        if (kept != opened) countryStore.saveOpened(owner, playlistId, kept)
    }

    private suspend fun fetchXtreamLiveChannels(
        server: String,
        username: String,
        password: String,
        playlistId: String,
        liveCategories: List<XtreamCategory>,
        writer: BoundedChannelBatchWriter,
        requireComplete: Boolean = false,
        choice: PlaylistCountryChoice? = null,
    ): Int {
        val categoryMap = liveCategories.associateBy { it.categoryId }
        val accepted = choice.limited()?.let { limit ->
            liveCategories.filter { limit.includes(it.categoryName) }.mapTo(HashSet()) { it.categoryId }
        }
        val acceptUnknown = choice.limited()?.includes("") ?: true
        var received = 0
        try {
            xtreamClient.streamLiveStreams(server, username, password) { stream ->
                received++
                if (accepted != null && stream.categoryId !in accepted &&
                    !(acceptUnknown && stream.categoryId !in categoryMap)) return@streamLiveStreams
                val key = stream.streamId.ifBlank { "${stream.name.orEmpty()}:${stream.categoryId.orEmpty()}" }
                writer.add(key, xtreamClient.mapLiveStreamToChannel(stream, categoryMap, server, username, password, playlistId))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: ChannelBatchWriteException) {
            throw failed
        } catch (t: XtreamResponseTooLargeException) {
            if (requireComplete) throw t
            println(
                "XtreamLiveCatalog: playlistId=$playlistId mode=all-too-large " +
                    "limitBytes=${t.limitBytes} contentLength=${t.contentLength ?: -1}; keeping existing cache if present",
            )
        } catch (t: Exception) {
            if (requireComplete) throw t
            channelDebugLog("Xtream live fetch failed for playlist $playlistId: ${t.message}")
        }
        writer.flush()
        println("XtreamLiveCatalog: playlistId=$playlistId mode=${if (accepted == null) "all" else "countries"} " +
            "received=$received rows=${writer.count} categories=${accepted?.size ?: liveCategories.size}")
        return received
    }

    private suspend fun fetchXtreamVodChannels(
        server: String,
        username: String,
        password: String,
        playlistId: String,
        vodCategories: List<XtreamCategory>,
        writer: BoundedChannelBatchWriter,
        hadMovies: () -> Boolean,
        discardStagedVod: () -> Unit,
    ) {
        val categoryMap = vodCategories.associateBy { it.categoryId }
        val fetchedAll = try {
            xtreamClient.streamVodStreams(server, username, password) { stream ->
                val key = stream.streamId.ifBlank { "${stream.name.orEmpty()}:${stream.categoryId.orEmpty()}" }
                writer.add(key, xtreamClient.mapVodStreamToChannel(stream, categoryMap, server, username, password, playlistId))
            }
            println("XtreamVodCatalog: playlistId=$playlistId mode=all rows=${writer.count} categories=${vodCategories.size}")
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: ChannelBatchWriteException) {
            throw failed
        } catch (t: XtreamResponseTooLargeException) {
            println(
                "XtreamVodCatalog: playlistId=$playlistId mode=all-too-large " +
                    "limitBytes=${t.limitBytes} contentLength=${t.contentLength ?: -1}; falling back to category fetch",
            )
            false
        } catch (t: Exception) {
            channelDebugLog("Xtream VOD movie fetch failed for playlist $playlistId: ${t.message}; falling back to category fetch")
            false
        }
        if (!fetchedAll) {
            writer.reset()
            discardStagedVod()
            val complete = fetchXtreamVodChannelsByCategory(
                server, username, password, playlistId, vodCategories, categoryMap, writer,
            )
            if (!complete) {
                // Never promote the successful prefix of a failed category fetch.
                writer.reset()
                discardStagedVod()
                if (hadMovies()) throw PlaylistImportException()
            }
        }
        writer.flush()
    }

    private suspend fun fetchXtreamVodChannelsByCategory(
        server: String,
        username: String,
        password: String,
        playlistId: String,
        vodCategories: List<XtreamCategory>,
        categoryMap: Map<String, XtreamCategory>,
        writer: BoundedChannelBatchWriter,
    ): Boolean {
        if (vodCategories.isEmpty()) return false
        var failedCategories = 0
        for (category in vodCategories) {
            val categoryId = category.categoryId.takeIf { it.isNotBlank() } ?: return false
            try {
                xtreamClient.streamVodStreams(server, username, password, categoryId = categoryId) { stream ->
                    val key = stream.streamId.ifBlank { "${stream.name.orEmpty()}:${stream.categoryId.orEmpty()}" }
                    writer.add(key, xtreamClient.mapVodStreamToChannel(stream, categoryMap, server, username, password, playlistId))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: ChannelBatchWriteException) {
                throw failed
            } catch (t: XtreamResponseTooLargeException) {
                failedCategories++
                channelDebugLog(
                    "Xtream VOD category fetch too large playlist=$playlistId " +
                        "categoryId=$categoryId limitBytes=${t.limitBytes} contentLength=${t.contentLength ?: -1}",
                )
            } catch (t: Exception) {
                failedCategories++
                channelDebugLog("Xtream VOD category fetch failed playlist=$playlistId categoryId=$categoryId: ${t.message}")
            }
        }
        println(
            "XtreamVodCatalog: playlistId=$playlistId mode=category rows=${writer.count} " +
                "categories=${vodCategories.size} failedCategories=$failedCategories",
        )
        return failedCategories == 0
    }

    private suspend fun fetchXtreamSeriesChannels(
        server: String,
        username: String,
        password: String,
        playlistId: String,
        seriesCategories: List<XtreamCategory>,
        hadSeries: () -> Boolean,
    ): List<Channel> {
        val categoryMap = seriesCategories.associateBy { it.categoryId }
        // Two-pass dedup: first by seriesId, then by normalized title — choosing the richer entry each time.
        val byProviderId = linkedMapOf<String, Channel>()
        try {
            xtreamClient.streamSeries(server, username, password) { series ->
                val providerKey = series.seriesId.trim()
                    .takeIf { it.isNotBlank() && it != "0" }?.let { "series:$it" }
                    ?: "title:${series.name.normalizedSeriesKey()}:cover:${series.cover.orEmpty()}"
                val incoming = xtreamClient.mapSeriesStreamToChannel(series, categoryMap, server, username, password, playlistId)
                val existing = byProviderId[providerKey]
                byProviderId[providerKey] = if (existing == null || incoming.vodDisplayScore() > existing.vodDisplayScore()) incoming else existing
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // A failed stream may already have delivered a prefix. Never publish
            // that prefix. An unsupported endpoint is optional on live-only lists.
            if (hadSeries()) throw failure
            return emptyList()
        }
        val byTitle = linkedMapOf<String, Channel>()
        byProviderId.values.forEach { channel ->
            val titleKey = channel.name.normalizedSeriesKey().takeIf { it.isNotBlank() }
                ?: channel.kodiProps["vod_series_id"]?.trim()?.takeIf { it.isNotBlank() }
                ?: channel.tvgLogo.orEmpty()
            val existing = byTitle[titleKey]
            byTitle[titleKey] = if (existing == null || channel.vodDisplayScore() > existing.vodDisplayScore()) channel else existing
        }
        val channels = byTitle.values.toList()
        println("XtreamSeriesCatalog: playlistId=$playlistId mode=all rows=${channels.size} categories=${seriesCategories.size}")
        return channels
    }

    private fun Channel.vodDisplayScore(): Int = listOfNotNull(
        tvgLogo.takeIf { !it.isNullOrBlank() },
        kodiProps["vod_plot"].takeIf { !it.isNullOrBlank() },
        kodiProps["vod_rating"].takeIf { !it.isNullOrBlank() },
        kodiProps["vod_genre"].takeIf { !it.isNullOrBlank() },
        kodiProps["vod_backdrop"].takeIf { !it.isNullOrBlank() },
    ).size

    private inline fun <T> List<T>.dedupeByProviderId(keyOf: (T) -> String): List<T> {
        val rows = linkedMapOf<String, T>()
        forEach { row ->
            val key = keyOf(row).ifBlank { row.hashCode().toString() }
            rows[key] = row
        }
        return rows.values.toList()
    }

    private fun List<XtreamSeries>.dedupeXtreamSeries(): List<XtreamSeries> {
        val byProviderIdentity = linkedMapOf<String, XtreamSeries>()
        forEach { show ->
            val providerKey = show.seriesId
                .trim()
                .takeIf { it.isNotBlank() && it != "0" }
                ?.let { "series:$it" }
                ?: "title:${show.name.normalizedSeriesKey()}:cover:${show.cover.orEmpty()}"
            val existing = byProviderIdentity[providerKey]
            byProviderIdentity[providerKey] = chooseBetterXtreamSeries(existing, show)
        }

        val byTitle = linkedMapOf<String, XtreamSeries>()
        byProviderIdentity.values.forEach { show ->
            val titleKey = show.name.normalizedSeriesKey().takeIf { it.isNotBlank() }
                ?: show.seriesId.trim().takeIf { it.isNotBlank() }
                ?: show.cover.orEmpty()
            val existing = byTitle[titleKey]
            byTitle[titleKey] = chooseBetterXtreamSeries(existing, show)
        }
        return byTitle.values.toList()
    }

    private fun chooseBetterXtreamSeries(
        existing: XtreamSeries?,
        candidate: XtreamSeries,
    ): XtreamSeries {
        if (existing == null) return candidate
        return if (candidate.seriesDisplayScore() > existing.seriesDisplayScore()) candidate else existing
    }

    private fun XtreamSeries.seriesDisplayScore(): Int {
        return listOfNotNull(
            cover.takeIf { !it.isNullOrBlank() },
            plot.takeIf { !it.isNullOrBlank() },
            rating.takeIf { !it.isNullOrBlank() },
            genre.takeIf { !it.isNullOrBlank() },
            backdropPath.firstOrNull(),
        ).size
    }

    private fun String?.normalizedSeriesKey(): String {
        return orEmpty()
            .lowercase()
            .replace(Regex("""\(\d{4}\)|\[\d{4}]"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    override suspend fun editPlaylist(
        id: String,
        name: String,
        address: String,
        username: String?,
        newPassword: String?,
    ): PlaylistEditResult = withContext(ioDispatcher) {
        val owner = uid()
        refreshPlaylistMutexFor(id).withLock {
            if (owner != uid()) throw CancellationException("The active profile changed")
            val existing = database.torveQueries.getPlaylist(owner, id).executeAsOneOrNull()
                ?: throw PlaylistEditException("This playlist is no longer available.")
            val playlist = existing.toDomainPlaylist()
            val isXtream = playlist.type == PlaylistType.XTREAM
            val normalizedAddress = if (isXtream) normalizeXtreamServer(address).orEmpty()
                else address.normalizeHttpSchemeWhitespace()
            val parsedAddress = runCatching { Url(normalizedAddress) }.getOrNull()
            if (parsedAddress == null || parsedAddress.host.isBlank() ||
                parsedAddress.protocol.name !in setOf("http", "https") || "://" !in normalizedAddress
            ) throw PlaylistEditException("Enter a valid HTTP or HTTPS address.")
            if (name.isBlank()) throw PlaylistEditException("Enter a playlist name.")

            val server = normalizedAddress.takeIf { isXtream }
            val account = username?.trim()?.takeIf { isXtream && it.isNotEmpty() }
            val oldPassword = playlist.password ?: existing.password
            val password = if (isXtream) newPassword?.takeIf { it.isNotEmpty() } ?: oldPassword else null
            val url = if (isXtream) "$normalizedAddress/player_api.php" else normalizedAddress
            val sourceChanged = url != playlist.url || account != playlist.username || password != oldPassword
            val epgUrl = playlist.epgUrl?.takeUnless { value ->
                isXtream && playlist.server != null && playlist.username != null && oldPassword != null &&
                    value == buildXtreamEpgUrl(playlist.server, playlist.username, oldPassword)
            }
            val duplicate = if (server != null) {
                if (account == null || password.isNullOrEmpty()) {
                    throw PlaylistEditException("Enter the playlist username and password.")
                }
                findExistingXtreamPlaylist(server, account, excludedId = id)
            } else {
                findExistingM3uPlaylist(url, excludedId = id)
            }
            if (duplicate != null) throw PlaylistEditException("This source is already saved as another playlist.")
            if (sourceChanged && !isXtream) {
                val body = playlistHttpClient.prepareGet(url).execute { readM3uResponseAsText(it) }
                val parsed = m3uParser.parse(body, id).requireValidSnapshot()
                val updatedAt = Clock.System.now().toEpochMilliseconds()
                val updated = playlist.copy(
                    name = name.trim(), url = url, epgUrl = epgUrl ?: parsed.epgUrl,
                    channelCount = parsed.channels.size, lastUpdated = updatedAt,
                )
                persistPlaylistSnapshot(
                    owner = owner, previous = existing, playlistId = id, playlistName = updated.name,
                    playlistUrl = url, epgUrl = updated.epgUrl, playlistType = "m3u",
                    server = null, username = null, password = null,
                    channels = parsed.channels, updatedAt = updatedAt,
                )
                epgCache.remove(id, owner)
                epgErrorCache.remove(id, owner)
                return@withLock PlaylistEditResult(updated, sourceChanged = true)
            }
            if (sourceChanged && server != null && account != null && password != null) {
                requireActiveXtreamAccount(xtreamClient.authenticate(server, account, password))
            }

            currentCoroutineContext().ensureActive()
            if (owner != uid()) throw CancellationException("The active profile changed")
            withContext(NonCancellable) {
                fun commitEdit() {
                    database.transaction {
                        if (owner != uid() || database.torveQueries.getPlaylist(owner, id).executeAsOneOrNull() != existing) {
                            throw PlaylistEditException("This playlist is no longer available.")
                        }
                        database.torveQueries.updatePlaylistConfig(
                            name = name.trim(), url = url, epgUrl = epgUrl, server = server,
                            username = account, userId = owner, playlistId = id,
                        )
                    }
                }
                if (password != null && playlist.password != password) {
                    withXtreamPassword(owner, id, password) { commitEdit() }
                } else {
                    commitEdit()
                }
            }
            if (sourceChanged) {
                epgCache.remove(id)
                epgErrorCache.remove(id)
            }
            PlaylistEditResult(
                playlist.copy(name = name.trim(), url = url, epgUrl = epgUrl, server = server,
                    username = account, password = password),
                sourceChanged,
            )
        }
    }

    override suspend fun removePlaylist(id: String) {
        val owner = uid()
        refreshPlaylistMutexFor(id).withLock {
            if (owner != uid()) throw CancellationException("The active profile changed")
            if (database.torveQueries.getPlaylist(owner, id).executeAsOneOrNull()?.type == "xtream") {
                loadXtreamPassword(owner, id) // settle any old key before changing the owner count
            }
            database.transaction {
                database.deletePlaylistRows(owner, id)
                countryStore.remove(owner, id)
                val q = database.torveQueries
                if (q.getPreference(owner, "channels_selected_playlist").executeAsOneOrNull() == id) {
                    q.deletePreference(owner, "channels_selected_playlist")
                    q.deletePreference(owner, "channels_cached_categories")
                }
            }
            playlistCache.remove(id, owner)
            epgCache.remove(id, owner)
            epgErrorCache.remove(id, owner)
            epgProgressCache.remove(id, owner)
            removeXtreamPassword(owner, id)
        }
    }

    override suspend fun updatePlaylistEpgUrl(playlistId: String, epgUrl: String?) {
        val owner = uid()
        val playlist = database.torveQueries.getPlaylist(userId = owner, playlistId = playlistId).executeAsOneOrNull()
            ?: return
        val now = Clock.System.now().toEpochMilliseconds()
        val normalizedEpg = epgUrl?.trim()?.takeIf { it.isNotEmpty() }
        database.torveQueries.updatePlaylistEpgUrl(
            epg_url = normalizedEpg,
            last_updated = now,
            userId = owner,
            playlistId = playlistId,
        )
        epgCache.remove(playlistId)
        val fallbackXtreamEpg = if (
            normalizedEpg == null &&
            playlist.type == "xtream" &&
            playlist.server != null &&
            playlist.username != null
        ) {
            loadXtreamPassword(owner, playlistId)?.let { password ->
                buildXtreamEpgUrl(
                    server = playlist.server,
                    username = playlist.username,
                    password = password,
                )
            }
        } else {
            null
        }
        refreshEpgForPlaylist(playlistId, normalizedEpg ?: fallbackXtreamEpg, owner = owner)
        requireCurrentOwner(owner)

        database.torveQueries.insertPlaylist(
            user_id = owner,
            id = playlist.id,
            name = playlist.name,
            url = playlist.url,
            epg_url = normalizedEpg,
            channel_count = playlist.channel_count,
            last_updated = now,
            type = playlist.type,
            server = playlist.server,
            username = playlist.username,
            password = null, // never persist plaintext in SQLite
        )
    }

    private var xtreamPasswordsMigratedOwner: String? = null

    override suspend fun getPlaylists(): List<ChannelPlaylist> {
        val owner = uid()
        if (xtreamPasswordsMigratedOwner != owner) {
            migrateXtreamPasswords(owner)
            xtreamPasswordsMigratedOwner = owner
        }
        repairDuplicatePlaylistsForCurrentUser(owner)
        val guides = playlistGuides?.snapshot()
        if (owner != uid()) throw CancellationException("The active profile changed")
        return database.torveQueries.getAllPlaylists(userId = owner).executeAsList().map { row ->
            if (owner != uid()) throw CancellationException("The active profile changed")
            repairChannelCatalogIfNeeded(row.id)
            val playlist = row.toDomainPlaylist()
            if (guides == null) playlist else playlist.copy(
                useDefaultEpg = guides.playlists[playlist.id]?.useDefault ?: true,
                hasAdditionalEpg = guides.sourceUrls(playlist.id, null).isNotEmpty(),
            )
        }
    }

    override suspend fun getPlaylistSummaries(): List<ChannelPlaylistSummary> {
        repairDuplicatePlaylistsForCurrentUser()
        return database.torveQueries.getPlaylistSummaries(userId = uid()).executeAsList().map { row ->
            ChannelPlaylistSummary(
                id = row.id,
                name = row.name,
                channelCount = row.channel_count.toInt(),
                type = row.type,
            )
        }
    }

    override suspend fun refreshPlaylist(playlistId: String) {
        val owner = uid()
        refreshPlaylistMutexFor(playlistId).withLock {
            refreshPlaylistInternal(owner, playlistId, includeEpg = true)
        }
    }

    override suspend fun refreshPlaylistCatalog(playlistId: String) {
        val owner = uid()
        catalogRefreshCoalescer.run("$owner::$playlistId") {
            refreshPlaylistMutexFor(playlistId).withLock {
                refreshPlaylistInternal(owner, playlistId, includeEpg = false)
            }
        }
    }

    private suspend fun refreshPlaylistInternal(owner: String, playlistId: String, includeEpg: Boolean) {
        if (featurePreferences?.isAppFeatureEnabled(OptionalAppFeature.CHANNELS) == false) return
        if (owner != uid()) throw CancellationException("The active profile changed")
        val refreshStartedAt = TimeSource.Monotonic.markNow()
        repairChannelCatalogIfNeeded(playlistId, removeUnfinished = true)
        val playlist = database.torveQueries.getPlaylist(userId = owner, playlistId = playlistId).executeAsOneOrNull()
            ?: return

        val now = Clock.System.now().toEpochMilliseconds()

        // Load Xtream password from secure storage, not SQLite
        val xtreamPassword = if (playlist.type == "xtream") {
            loadXtreamPassword(owner, playlistId) ?: throw XtreamAccountRejected(inactive = false)
        } else null
        if (playlist.type == "xtream" && playlist.server != null && playlist.username != null && xtreamPassword != null) {
            // Xtream playlist refresh — categories fetched first (fast), then channels are
            // fetched and persisted sequentially inside persistXtreamChannelsStreaming so
            // each type's Channel objects are released before the next type is fetched.
            val categoriesStartedAt = TimeSource.Monotonic.markNow()
            val (categories, vodCategories, seriesCategories) = coroutineScope {
                val liveDeferred = async {
                    xtreamClient.getLiveCategories(playlist.server, playlist.username, xtreamPassword)
                }
                val vodDeferred = async {
                    try {
                        xtreamClient.getVodCategories(playlist.server, playlist.username, xtreamPassword)
                    } catch (t: Exception) {
                        channelDebugLog("Xtream VOD category refresh failed for playlist $playlistId: ${t.message}")
                        emptyList()
                    }
                }
                val seriesDeferred = async {
                    try {
                        xtreamClient.getSeriesCategories(playlist.server, playlist.username, xtreamPassword)
                    } catch (t: Exception) {
                        channelDebugLog("Xtream series category refresh failed for playlist $playlistId: ${t.message}")
                        emptyList()
                    }
                }
                Triple(liveDeferred.await(), vodDeferred.await(), seriesDeferred.await())
            }
            val liveCategoryMs = categoriesStartedAt.elapsedNow().inWholeMilliseconds
            val vodCategoryMs = 0L
            val seriesCategoryMs = 0L

            requireCurrentOwner(owner)
            val groups = providerGroups(categories, vodCategories, seriesCategories)
            countryStore.saveGroups(owner, playlistId, groups)
            val choice = countryStore.choice(owner, playlistId)
            if (needsCountryChoice(owner, playlistId)) return

            val xtreamEpgUrl = playlist.epg_url ?: buildXtreamEpgUrl(
                server = playlist.server,
                username = playlist.username,
                password = xtreamPassword,
            )

            val persistenceStartedAt = TimeSource.Monotonic.markNow()
            val (liveCount, totalCount) = persistXtreamChannelsStreaming(
                ownerId = owner,
                playlistId = playlist.id,
                playlistName = playlist.name,
                playlistUrl = playlist.url,
                epgUrl = xtreamEpgUrl,
                server = playlist.server,
                username = playlist.username,
                password = xtreamPassword,
                liveCategories = categories,
                vodCategories = vodCategories,
                seriesCategories = seriesCategories,
                updatedAt = now,
                choice = choice,
            )
            val persistenceMs = persistenceStartedAt.elapsedNow().inWholeMilliseconds
            println(
                "TorvePerf: iptv stages playlistId=$playlistId type=xtream " +
                    "liveCategoryMs=$liveCategoryMs vodCategoryMs=$vodCategoryMs seriesCategoryMs=$seriesCategoryMs " +
                    "streamingPersistenceMs=$persistenceMs liveCount=$liveCount catalogItemCount=$totalCount " +
                    "catalogCompleteMs=${refreshStartedAt.elapsedNow().inWholeMilliseconds}",
            )
            if (includeEpg) {
                refreshEpgForPlaylist(playlistId, xtreamEpgUrl, owner = owner)
            }
        } else {
            // M3U playlist refresh
            val requestStartedAt = TimeSource.Monotonic.markNow()
            val m3uContent = playlistHttpClient.prepareGet(playlist.url).execute { response ->
                readM3uResponseAsText(response)
            }
            val requestMs = requestStartedAt.elapsedNow().inWholeMilliseconds
            val parseStartedAt = TimeSource.Monotonic.markNow()
            val parsed = m3uParser.parse(m3uContent, playlistId).requireValidSnapshot()
            val parseMs = parseStartedAt.elapsedNow().inWholeMilliseconds
            val resolvedEpgUrl = playlist.epg_url ?: parsed.epgUrl

            val persistenceStartedAt = TimeSource.Monotonic.markNow()
            persistPlaylistSnapshot(
                owner = owner,
                previous = playlist,
                playlistId = playlist.id,
                playlistName = playlist.name,
                playlistUrl = playlist.url,
                epgUrl = resolvedEpgUrl,
                playlistType = "m3u",
                server = null,
                username = null,
                password = null,
                channels = parsed.channels,
                updatedAt = now,
            )
            val persistenceMs = persistenceStartedAt.elapsedNow().inWholeMilliseconds
            println(
                "TorvePerf: iptv stages playlistId=$playlistId type=m3u requestMs=$requestMs parseMs=$parseMs " +
                    "persistenceMs=$persistenceMs itemCount=${parsed.channels.size} " +
                    "catalogCompleteMs=${refreshStartedAt.elapsedNow().inWholeMilliseconds}",
            )

            // Refresh EPG
            if (includeEpg) {
                refreshEpgForPlaylist(playlistId, resolvedEpgUrl, owner = owner)
            }
        }
    }

    override suspend fun refreshEpg(playlistId: String, hiddenChannelIds: Set<String>) {
        refreshEpgInternal(playlistId, hiddenChannelIds, null)
    }

    override suspend fun refreshEpg(
        playlistId: String,
        hiddenChannelIds: Set<String>,
        onProgress: (EpgRefreshProgress) -> Unit,
    ) {
        refreshEpgInternal(playlistId, hiddenChannelIds, onProgress)
    }

    override suspend fun refreshLiveChannelsIfDue(playlistId: String, expectedOwner: String): Boolean {
        if (featurePreferences?.isAppFeatureEnabled(OptionalAppFeature.CHANNELS) == false) return false
        return refreshPlaylistMutexFor(playlistId).withLock {
            if (uid() != expectedOwner) return@withLock false
            val q = database.torveQueries
            val playlist = q.getPlaylist(expectedOwner, playlistId).executeAsOneOrNull() ?: return@withLock false
            val now = Clock.System.now().toEpochMilliseconds()
            if (now - (playlist.last_updated ?: 0L) in 0 until 6 * 3_600_000L) return@withLock false
            val active = getActiveChannelGeneration(playlistId) ?: return@withLock false
            val attemptKey = "live_auto_attempt_$playlistId"
            val previous = q.getPreference(expectedOwner, attemptKey).executeAsOneOrNull()?.toLongOrNull() ?: 0L
            if (now - previous in 0 until 15 * 60_000L) return@withLock false
            q.setPreference(expectedOwner, attemptKey, now.toString())
            repairChannelCatalogIfNeeded(playlistId, removeUnfinished = true)
            val stage = nextChannelSnapshotGeneration(now, active)
            val writeKey = "$expectedOwner::$playlistId"
            val job = currentCoroutineContext()
            fun checkOwner() {
                job.ensureActive()
                if (uid() != expectedOwner) throw CancellationException("The active profile changed")
            }
            beginCatalogWrite(writeKey)
            try {
                checkOwner()
                q.setPreference(expectedOwner, channelStagedGenerationPrefKey(playlistId), stage.toString())
                val writer = BoundedChannelBatchWriter(CHANNEL_COMMIT_SIZE) { batch, offset ->
                    checkOwner()
                    database.transaction {
                        insertChannelGroupAllRaw(expectedOwner, playlistId, stage, batch, offset, now)
                    }
                }
                var detectedGuide: String? = null
                if (playlist.type == "xtream") {
                    val server = requireNotNull(playlist.server)
                    val username = requireNotNull(playlist.username)
                    val password = requireNotNull(loadXtreamPassword(expectedOwner, playlistId))
                    checkOwner()
                    val categories = xtreamClient.getLiveCategories(server, username, password)
                    fetchXtreamLiveChannels(server, username, password, playlistId, categories, writer, requireComplete = true,
                        choice = countryStore.choice(expectedOwner, playlistId))
                } else {
                    val body = playlistHttpClient.prepareGet(playlist.url).execute { response ->
                        check(response.status.isSuccess()) { "Playlist unavailable" }
                        readM3uResponseAsText(response)
                    }
                    val parsed = m3uParser.parse(body, playlistId).requireValidSnapshot()
                    detectedGuide = parsed.epgUrl
                    for (channel in parsed.channels) {
                        if (channel.contentType == ChannelContentType.LIVE || channel.contentType == ChannelContentType.UNKNOWN) {
                            writer.add(stableChannelId(playlistId, channel), channel)
                        }
                    }
                    writer.flush()
                }
                checkOwner()
                check(writer.count > 0) { "Empty live lineup" }
                // Compare both directions, including replacements that leave the count unchanged.
                val changed = q.liveLineupDiffers(expectedOwner, playlistId, active, stage).executeAsOne() != 0L
                database.transaction {
                    checkOwner()
                    if (q.getPlaylist(expectedOwner, playlistId).executeAsOneOrNull() != playlist ||
                        active != getActiveChannelGeneration(playlistId)) throw CancellationException("Playlist changed")
                    if (changed) {
                        q.deleteLiveLineup(expectedOwner, playlistId, active)
                        q.publishLiveLineup(active, expectedOwner, playlistId, stage)
                        q.deletePreference(expectedOwner, channelSnapshotSignaturePrefKey(playlistId))
                        q.deletePreference(expectedOwner, "epg_complete_v2_$playlistId")
                        q.deletePreference(expectedOwner, "epg_auto_attempt_$playlistId")
                    }
                    val count = q.getTotalChannelCountForPlaylist(expectedOwner, playlistId, active).executeAsOne()
                    q.recordLiveLineup(count, now, detectedGuide, expectedOwner, playlistId)
                    q.setPreference(expectedOwner, channelLastSyncPrefKey(playlistId), now.toString())
                }
                if (changed && uid() == expectedOwner) playlistCache.remove(playlistId)
                changed
            } finally {
                try {
                    while (deleteGenerationStep(expectedOwner, playlistId, stage)) Unit
                    q.deletePreference(expectedOwner, channelStagedGenerationPrefKey(playlistId))
                } finally {
                    endCatalogWrite(writeKey)
                }
            }
        }
    }

    override suspend fun refreshEpgIfDue(playlistId: String, expectedOwner: String): Boolean {
        if (uid() != expectedOwner || !guideDue(playlistId, expectedOwner)) return false
        val hidden = featurePreferences?.getString("channels_hidden_channels")
            ?.split("|||")?.filter(String::isNotBlank)?.toSet().orEmpty()
        return refreshEpgInternal(playlistId, hidden, null, expectedOwner, automatic = true)
    }

    private fun guideDue(id: String, owner: String): Boolean {
        val now = Clock.System.now().toEpochMilliseconds()
        fun recent(key: String, interval: Long): Boolean {
            val time = database.torveQueries.getPreference(owner, key).executeAsOneOrNull()?.toLongOrNull() ?: return false
            return now - time in 0 until interval
        }
        // A separate marker gives installations with a six-hour guide one immediate refresh.
        return !recent("epg_auto_attempt_$id", 15 * 60_000L) &&
            (getActiveEpgGeneration(id) == null || !recent("epg_complete_v2_$id", 6 * 3_600_000L))
    }

    private suspend fun refreshEpgInternal(
        playlistId: String,
        hiddenChannelIds: Set<String>,
        onProgress: ((EpgRefreshProgress) -> Unit)?,
        owner: String = uid(),
        automatic: Boolean = false,
    ): Boolean {
        if (featurePreferences?.isAppFeatureEnabled(OptionalAppFeature.CHANNELS) == false || owner != uid()) return false
        val playlist = database.torveQueries.getPlaylist(userId = owner, playlistId = playlistId).executeAsOneOrNull()
            ?: return false
        // Without channels the guide would be downloaded in full and match nothing.
        if (needsCountryChoice(owner, playlistId)) return false
        val password = if (playlist.type == "xtream") loadXtreamPassword(owner, playlistId) else null
        val source = playlist.epg_url?.trim()?.takeIf { it.isNotEmpty() } ?: if (
            playlist.type == "xtream" && playlist.server != null && playlist.username != null && password != null
        ) buildXtreamEpgUrl(playlist.server, playlist.username, password) else null
        if (owner != uid()) return false
        return refreshEpgForPlaylist(playlistId, source, hiddenChannelIds, onProgress, owner, automatic)
    }

    override suspend fun getChannels(playlistId: String): List<Channel> {
        repairChannelCatalogIfNeeded(playlistId)
        return playlistCache[playlistId] ?: loadChannelsFromDatabase(playlistId).also { persisted ->
            if (persisted.isNotEmpty() && persisted.size <= PLAYLIST_CACHE_MAX_CHANNELS) {
                playlistCache[playlistId] = persisted
            }
        }
    }

    override suspend fun getChannelsByGroup(playlistId: String): Map<String, List<Channel>> {
        return getChannels(playlistId).groupBy { it.groupTitle ?: "Ungrouped" }
    }

    override suspend fun getEnrichedChannels(playlistId: String): List<EnrichedChannel> {
        val channels = getChannels(playlistId)

        // Load favorite IDs to mark channels
        val favoriteIds = database.torveQueries.getAllFavorites(userId = uid()).executeAsList()
            .map { it.channel_id }
            .toSet()

        val epg = epgCache[playlistId]
        val now = Clock.System.now().toEpochMilliseconds()
        val currentProgrammeByChannelId = mutableMapOf<String, EpgProgramme>()
        val nextProgrammeByChannelId = mutableMapOf<String, EpgProgramme>()

        epg?.programmesByChannelKey?.forEach { (epgChannelKey, channelProgrammes) ->
            channelProgrammes.forEach { programme ->
                if (programme.startTime <= now && programme.endTime > now) {
                    val existing = currentProgrammeByChannelId[epgChannelKey]
                    if (existing == null || programme.startTime > existing.startTime) {
                        currentProgrammeByChannelId[epgChannelKey] = programme
                    }
                } else if (programme.startTime > now) {
                    val existing = nextProgrammeByChannelId[epgChannelKey]
                    if (existing == null || programme.startTime < existing.startTime) {
                        nextProgrammeByChannelId[epgChannelKey] = programme
                    }
                }
            }
        }

        return channels.map { ch ->
            val markedCh = if (channelIdentityCandidates(ch).any(favoriteIds::contains)) {
                ch.copy(isFavorite = true)
            } else {
                ch
            }

            if (epg == null) return@map EnrichedChannel(markedCh)

            if ((ch.tvgShift ?: 0) != 0) {
                val shifted = com.torve.domain.model.LiveTvEpgResolver.resolveNowNext(
                    ch, playlistId, epg.programmesByChannelKey, now,
                )
                return@map EnrichedChannel(markedCh, shifted.now, shifted.next)
            }
            val epgKeys = epgChannelLookupKeys(
                playlistId = playlistId,
                channel = markedCh,
            )
            val current = epgKeys.firstNotNullOfOrNull(currentProgrammeByChannelId::get)
            val next = epgKeys.firstNotNullOfOrNull(nextProgrammeByChannelId::get)
            EnrichedChannel(markedCh, current, next)
        }
    }

    override suspend fun getLiveCategoryCounts(playlistId: String): List<Pair<String, Long>> {
        repairChannelCatalogIfNeeded(playlistId)
        val generationId = getActiveChannelGeneration(playlistId) ?: return emptyList()
        return if (database.torveQueries.countHiddenChannelIds().executeAsOne() == 0L) {
            database.torveQueries
                .getLiveCategoryCountsForPlaylistUnfiltered(userId = uid(), playlistId = playlistId, generationId = generationId)
                .executeAsList()
                .map { row -> (row.group_title ?: "Ungrouped") to row.channel_count }
        } else {
            database.torveQueries
                .getLiveCategoryCountsForPlaylist(userId = uid(), playlistId = playlistId, generationId = generationId)
                .executeAsList()
                .map { row -> (row.group_title ?: "Ungrouped") to row.channel_count }
        }
    }

    override suspend fun adoptPlaylistId(existingId: String, accountId: String): Boolean {
        if (existingId == accountId) return true
        val ownerId = uid()
        val existing = database.torveQueries
            .getPlaylist(userId = ownerId, playlistId = existingId)
            .executeAsOneOrNull()
            ?: return false
        if (database.torveQueries.getPlaylist(userId = ownerId, playlistId = accountId).executeAsOneOrNull() == null) {
            if (existing.type.equals("xtream", ignoreCase = true)) {
                loadXtreamPassword(ownerId, accountId) // resolve existing claims before adopting the ID
            }
            database.torveQueries.insertPlaylist(
                user_id = ownerId,
                id = accountId,
                name = existing.name,
                url = existing.url,
                epg_url = existing.epg_url,
                channel_count = 0,
                last_updated = existing.last_updated,
                type = existing.type,
                server = existing.server,
                username = existing.username,
                password = null,
            )
            if (existing.type.equals("xtream", ignoreCase = true)) {
                loadXtreamPassword(ownerId, existingId)?.takeIf(String::isNotBlank)?.let { password ->
                    saveXtreamPassword(ownerId, accountId, password)
                }
            }
        }
        requireCurrentOwner(ownerId)
        val repaired = repairDuplicatePlaylistsForUser(
            database = database,
            userId = ownerId,
            loadXtreamPassword = { loadXtreamPassword(ownerId, it) },
            saveXtreamPassword = { id, password -> saveXtreamPassword(ownerId, id, password) },
            removeXtreamPassword = { removeXtreamPassword(ownerId, it) },
            preferredPlaylistIds = setOf(accountId),
        )
        requireCurrentOwner(ownerId)
        playlistCache.remove(existingId)
        playlistCache.remove(accountId)
        return accountId in repaired.touchedPlaylistIds &&
            database.torveQueries.getPlaylist(userId = ownerId, playlistId = accountId).executeAsOneOrNull() != null
    }

    override suspend fun getVodCategoryCounts(playlistId: String): List<Pair<String, Long>> {
        repairChannelCatalogIfNeeded(playlistId)
        val generationId = getActiveChannelGeneration(playlistId) ?: return emptyList()
        val loaded = if (database.torveQueries.countHiddenChannelIds().executeAsOne() == 0L) {
            database.torveQueries
                .getVodCategoryCountsForPlaylistUnfiltered(userId = uid(), playlistId = playlistId, generationId = generationId)
                .executeAsList()
                .map { row -> (row.group_title ?: "VOD") to row.channel_count }
        } else {
            database.torveQueries
                .getVodCategoryCountsForPlaylist(userId = uid(), playlistId = playlistId, generationId = generationId)
                .executeAsList()
                .map { row -> (row.group_title ?: "VOD") to row.channel_count }
        }
        val names = loaded.mapTo(HashSet()) { it.first }
        return loaded + unopenedGroups(playlistId).map { it.title }.distinct().filter { it !in names }.map { it to 0L }
    }

    override suspend fun getVodCategoryTypeCounts(playlistId: String): List<VodCategoryTypeCount> {
        repairChannelCatalogIfNeeded(playlistId)
        val generationId = getActiveChannelGeneration(playlistId) ?: return emptyList()
        val unopened = unopenedGroups(playlistId).map { VodCategoryTypeCount(it.title, it.type, 0L, opened = false) }
        return unopened + if (database.torveQueries.countHiddenChannelIds().executeAsOne() == 0L) {
            database.torveQueries
                .getVodCategoryTypeCountsForPlaylistUnfiltered(userId = uid(), playlistId = playlistId, generationId = generationId)
                .executeAsList()
                .map { VodCategoryTypeCount(it.group_title ?: "VOD", parseContentType(it.content_type), it.channel_count, it.tvg_country) }
        } else {
            database.torveQueries
                .getVodCategoryTypeCountsForPlaylist(userId = uid(), playlistId = playlistId, generationId = generationId)
                .executeAsList()
                .map { VodCategoryTypeCount(it.group_title ?: "VOD", parseContentType(it.content_type), it.channel_count, it.tvg_country) }
        }
    }

    /**
     * Lightweight category listing — returns category names with channel counts
     * without loading any channel objects into memory.
     */
    override suspend fun getCategoryCounts(playlistId: String): List<Pair<String, Long>> {
        repairChannelCatalogIfNeeded(playlistId)
        val generationId = getActiveChannelGeneration(playlistId) ?: return emptyList()
        val results = database.torveQueries
            .getCategoryCountsForPlaylist(userId = uid(), playlistId = playlistId, generationId = generationId)
            .executeAsList()
        if (results.isNotEmpty()) {
            return results.map { row -> (row.group_title ?: "Ungrouped") to row.channel_count }
        }
        // Active generation has no data — find any generation that does.
        val rowCount = database.torveQueries
            .getTotalChannelCountForPlaylist(userId = uid(), playlistId = playlistId, generationId = generationId)
            .executeAsOne()
        channelDebugLog(
            "ChannelCatalog: category count empty playlistId=$playlistId generation=$generationId rowCount=$rowCount",
        )
        return emptyList()
    }

    // SQLite calls already in progress cannot be cancelled. Keep at most one
    // group read in flight so stale D-pad requests can cancel while queued.
    private val categoryReadMutex = Mutex()

    /**
     * Load channels for a single category only — avoids materializing the full playlist.
     */
    override suspend fun getChannelsForCategory(playlistId: String, categoryName: String): List<Channel> {
        val owner = uid()
        if (categoryName.startsWith("VOD: ")) {
            openGroupIfNeeded(playlistId, categoryName, ChannelContentType.VOD_MOVIE)
            openGroupIfNeeded(playlistId, categoryName, ChannelContentType.VOD_SERIES)
        }
        val rows = withContext(ioDispatcher) {
            categoryReadMutex.withLock {
                if (owner != uid()) return@withLock emptyList()
                repairChannelCatalogIfNeeded(playlistId)
                val generationId = getActiveChannelGeneration(playlistId) ?: return@withLock emptyList()
                if (owner != uid()) return@withLock emptyList()
                if (categoryName == "Ungrouped") {
                    database.torveQueries
                        .getChannelsForPlaylistCategoryNull(userId = owner, playlistId = playlistId, generationId = generationId)
                        .executeAsList()
                } else {
                    database.torveQueries
                        .getChannelsForPlaylistCategory(userId = owner, playlistId = playlistId, generationId = generationId, groupTitle = categoryName)
                        .executeAsList()
                }
            }
        }
        if (owner != uid()) return emptyList()
        return rows.map { row ->
            Channel(
                name = row.name,
                url = row.stream_url,
                tvgId = row.tvg_id,
                tvgName = row.tvg_name,
                tvgLogo = row.logo_url,
                groupTitle = row.group_title,
                tvgLanguage = row.tvg_language,
                tvgCountry = row.tvg_country,
                tvgShift = row.tvg_shift?.toInt(),
                channelNumber = row.channel_number?.toInt(),
                duration = row.duration.toInt(),
                catchupType = row.catchup_type,
                catchupDays = row.catchup_days?.toInt(),
                catchupSource = row.catchup_source,
                userAgent = row.user_agent,
                vlcOptions = decodeVlcOptions(row.vlc_options),
                kodiProps = decodeKodiProps(row.kodi_props),
                playlistId = playlistId,
                contentType = parseContentType(row.content_type),
            )
        }
    }

    override suspend fun getChannelsForContentType(
        playlistId: String,
        type: ChannelContentType,
        limit: Int,
    ): List<Channel> {
        repairChannelCatalogIfNeeded(playlistId)
        val generationId = getActiveChannelGeneration(playlistId) ?: return emptyList()
        return database.torveQueries
            .getChannelsForPlaylistContentTypeLimited(
                userId = uid(),
                playlistId = playlistId,
                generationId = generationId,
                contentType = type.name,
                rowLimit = limit.toLong(),
            )
            .executeAsList()
            .map { row -> row.toDomainChannel() }
    }

    override suspend fun getChannelsForCategoryContentType(
        playlistId: String,
        categoryName: String,
        type: ChannelContentType,
        limit: Int,
    ): List<Channel> {
        repairChannelCatalogIfNeeded(playlistId)
        openGroupIfNeeded(playlistId, categoryName, type)
        val generationId = getActiveChannelGeneration(playlistId) ?: return emptyList()
        val rows = if (categoryName == "Ungrouped") {
            database.torveQueries.getChannelsForPlaylistCategoryNullContentType(
                userId = uid(),
                playlistId = playlistId,
                generationId = generationId,
                contentType = type.name,
                rowLimit = limit.toLong(),
            )
        } else {
            database.torveQueries.getChannelsForPlaylistCategoryContentType(
                userId = uid(),
                playlistId = playlistId,
                generationId = generationId,
                groupTitle = categoryName,
                contentType = type.name,
                rowLimit = limit.toLong(),
            )
        }
        return rows.executeAsList().map { row -> row.toDomainChannel() }
    }

    /**
     * Get total channel count without loading any channel objects.
     */
    override suspend fun getTotalChannelCount(playlistId: String): Long {
        repairChannelCatalogIfNeeded(playlistId)
        val generationId = getActiveChannelGeneration(playlistId) ?: return 0L
        return database.torveQueries
            .getTotalChannelCountForPlaylist(userId = uid(), playlistId = playlistId, generationId = generationId)
            .executeAsOne()
    }

    override suspend fun searchChannels(query: String): List<Channel> {
        // SQL-level search with LIKE — avoids loading all channels into memory.
        val pattern = "%${query}%"
        val playlists = getPlaylists()
        return playlists.flatMap { playlist ->
            val generationId = getActiveChannelGeneration(playlist.id) ?: return@flatMap emptyList()
            database.torveQueries
                .searchChannelsForPlaylist(
                    userId = uid(),
                    playlistId = playlist.id,
                    generationId = generationId,
                    nameLike = pattern,
                    tvgNameLike = pattern,
                    groupLike = pattern,
                )
                .executeAsList()
                .map { it.toDomainChannel() }
        }
    }

    override suspend fun searchLiveChannels(playlistId: String, query: String): List<Channel> {
        val generationId = getActiveChannelGeneration(playlistId) ?: return emptyList()
        return database.torveQueries.searchLiveChannelsForPlaylist(
            userId = uid(),
            playlistId = playlistId,
            generationId = generationId,
            searchPattern = "%$query%",
        ).executeAsList().map { it.toDomainChannel() }
    }

    /**
     * Sync the hidden channel set to the iptv_hidden_channel table so browse queries
     * can exclude hidden channels at the SQL level via NOT EXISTS.
     * Migrates legacy hidden IDs to stable_id format where possible.
     */
    override fun getHiddenChannelIds(): Set<String> {
        return database.torveQueries.getAllHiddenChannelIds().executeAsList().toSet()
    }

    override fun syncHiddenChannelsToDb(hiddenIds: Set<String>) {
        val migrated = migrateLegacyHiddenIds(hiddenIds)
        database.transaction {
            database.torveQueries.clearHiddenChannels()
            for (id in migrated) {
                database.torveQueries.insertHiddenChannel(id)
            }
        }
    }

    /**
     * Migrate legacy hidden channel IDs (pre-stable_id format) to the current stable_id
     * format so they match the iptv_channel.stable_id column in SQL NOT EXISTS queries.
     *
     * Legacy format: "tvgId" or "playlistId_channelName" (no "::" separator)
     * Stable format: "playlistId::tvgId" or "playlistId::normalizedUrl" or "playlistId::normalizedName"
     *
     * Returns the migrated set. Any legacy ID that cannot be mapped is kept as-is
     * (won't match any stable_id but won't be lost either).
     */
    private fun migrateLegacyHiddenIds(hiddenIds: Set<String>): Set<String> {
        if (hiddenIds.isEmpty()) return hiddenIds
        val result = mutableSetOf<String>()
        var migrated = 0
        var unmapped = 0
        for (id in hiddenIds) {
            if (id.contains("::")) {
                // Already in stable format
                result.add(id)
                continue
            }
            // Legacy format — try to resolve to stable_id via DB lookup.
            // Case 1: bare tvg_id (e.g. "channel.epg.id")
            val byTvgId = runCatching {
                database.torveQueries.getChannelByTvgId(userId = uid(), tvgId = id).executeAsOneOrNull()
            }.getOrNull()
            if (byTvgId != null) {
                result.add(byTvgId)
                migrated++
                continue
            }
            // Case 2: "playlistId_channelName" format
            val underscoreIdx = id.indexOf('_')
            if (underscoreIdx > 0 && underscoreIdx < id.length - 1) {
                val playlistId = id.substring(0, underscoreIdx)
                val channelName = id.substring(underscoreIdx + 1)
                val byName = runCatching {
                    database.torveQueries.getChannelByPlaylistAndName(
                        userId = uid(),
                        playlistId = playlistId,
                        name = channelName,
                    )
                        .executeAsOneOrNull()
                }.getOrNull()
                if (byName != null) {
                    result.add(byName)
                    migrated++
                    continue
                }
            }
            // Cannot map — keep the legacy ID (safe but won't match stable_id in SQL).
            result.add(id)
            unmapped++
        }
        if (migrated > 0 || unmapped > 0) {
            println("HiddenChannelMigration: total=${hiddenIds.size} migrated=$migrated unmapped=$unmapped alreadyStable=${hiddenIds.size - migrated - unmapped}")
        }
        return result
    }

    override suspend fun getEpg(playlistId: String): EpgData {
        val owner = uid()
        val epg = epgCache[playlistId] ?: run {
            val generationId = getActiveEpgGeneration(playlistId) ?: return@run EpgData()
            val (windowStart, windowEnd) = resolveEpgWindowBounds()
            val dbEpg = loadEpgFromDatabase(playlistId, generationId, windowStart, windowEnd, owner)
            if (owner != uid()) throw CancellationException("The active profile changed")
            // Cache the DB result so subsequent reads don't re-query and so the
            // ViewModel sees data in the cache on the next call (prevents spurious
            // network refresh when persisted EPG already exists).
            if (dbEpg.programmesByChannelKey.isNotEmpty()) {
                epgCache.put(owner, playlistId, dbEpg, onlyIfAbsent = true)
            }
            epgCache[playlistId] ?: dbEpg
        }
        println(
            "ChannelsEPG: cache read playlistId=$playlistId state=${getEpgLoadState(playlistId)} generation=${epg.generationId ?: -1} channels=${epg.channels.size} programmes=${epg.programmes.size} groupedKeys=${epg.programmesByChannelKey.size} lastError=${epgErrorCache[playlistId]}",
        )
        return epg
    }

    override suspend fun getEpgLoadError(playlistId: String): String? {
        return epgErrorCache[playlistId]
    }

    override suspend fun getProgrammes(channelId: String): List<EpgProgramme> {
        val separatorIndex = channelId.indexOf("::")
        if (separatorIndex <= 0) return emptyList()
        val playlistId = channelId.substring(0, separatorIndex)
        epgCache[playlistId]?.programmesByChannelKey?.get(channelId)?.let { return it }
        val generationId = getActiveEpgGeneration(playlistId) ?: return emptyList()
        val (windowStart, windowEnd) = resolveEpgWindowBounds()
        return database.torveQueries
            .getEpgProgrammesForChannelWindowLimited(
                userId = uid(),
                playlistId = playlistId,
                generationId = generationId,
                epgChannelKey = channelId,
                startTime = windowStart,
                endTime = windowEnd,
                rowLimit = EPG_MAX_PROGRAMMES_PER_CHANNEL_IN_MEMORY.toLong(),
            )
            .executeAsList()
            .map { row ->
                EpgProgramme(
                    channelId = channelId,
                    startTime = row.start_time,
                    endTime = row.end_time,
                    title = row.title,
                    subTitle = row.sub_title,
                    description = row.description,
                    category = null,
                    iconUrl = row.icon_url,
                )
            }
            .take(EPG_MAX_PROGRAMMES_PER_CHANNEL_IN_MEMORY)
            .toList()
    }

    override suspend fun addFavorite(channel: Channel) {
        val now = Clock.System.now().toEpochMilliseconds()
        val channelId = stableChannelId(channel)
        val owner = uid()
        database.transaction {
            // A delayed player callback must not restore a just-deleted locator.
            if (database.torveQueries.getPlaylist(owner, channel.playlistId).executeAsOneOrNull() == null) return@transaction
            database.torveQueries.insertFavorite(
                user_id = owner,
                channel_id = channelId,
                playlist_id = channel.playlistId,
                name = channel.name,
                logo_url = channel.tvgLogo,
                group_title = channel.groupTitle,
                added_at = now,
            )
        }
    }

    override suspend fun removeFavorite(channelId: String) {
        database.torveQueries.deleteFavorite(userId = uid(), channelId = channelId)
    }

    override suspend fun getFavorites(): List<Channel> {
        return database.torveQueries.getAllFavorites(userId = uid()).executeAsList().map { row ->
            val fullChannel = resolveChannelByStoredId(row.playlist_id, row.channel_id)
            fullChannel?.copy(isFavorite = true) ?: Channel(
                name = row.name,
                url = "",
                tvgLogo = row.logo_url,
                groupTitle = row.group_title,
                isFavorite = true,
                playlistId = row.playlist_id,
            )
        }
    }

    override suspend fun isFavorite(channelId: String): Boolean {
        return database.torveQueries.isFavorite(userId = uid(), channelId = channelId).executeAsOne() > 0
    }

    override suspend fun recordChannelViewed(channel: Channel) {
        val now = Clock.System.now().toEpochMilliseconds()
        val channelId = stableChannelId(channel)
        val owner = uid()
        database.transaction {
            // A delayed player callback must not restore a just-deleted locator.
            if (database.torveQueries.getPlaylist(owner, channel.playlistId).executeAsOneOrNull() == null) return@transaction
            database.torveQueries.insertRecentChannel(
                user_id = owner,
                channel_id = channelId,
                playlist_id = channel.playlistId,
                name = channel.name,
                logo_url = channel.tvgLogo,
                group_title = channel.groupTitle,
                stream_url = channel.url,
                viewed_at = now,
            )
        }
    }

    override suspend fun getRecentlyViewedChannels(limit: Long): List<Channel> {
        return database.torveQueries.getRecentChannels(userId = uid(), limit = limit).executeAsList().map { row ->
            val fullChannel = resolveChannelByStoredId(row.playlist_id, row.channel_id)
            fullChannel ?: Channel(
                name = row.name,
                url = row.stream_url,
                tvgLogo = row.logo_url,
                groupTitle = row.group_title,
                playlistId = row.playlist_id,
            )
        }
    }

    override suspend fun clearRecentlyViewedChannels() {
        database.torveQueries.clearRecentChannels(userId = uid())
    }

    override suspend fun clearAll() {
        // Clear Xtream passwords from secure storage before deleting playlists
        val owner = uid()
        val playlists = database.torveQueries.getAllPlaylists(userId = owner).executeAsList()
        for (p in playlists) {
            if (p.type == "xtream") {
                loadXtreamPassword(owner, p.id)
                removeXtreamPassword(owner, p.id)
            }
        }
        torveVerboseLog { "[XtreamCred] Cleared ${playlists.count { it.type == "xtream" }} secure passwords on sign-out" }
        database.torveQueries.deleteAllChannels(userId = owner)
        database.torveQueries.deleteAllFavorites(userId = owner)
        database.torveQueries.clearRecentChannels(userId = owner)
        database.torveQueries.deleteAllPlaylists(userId = owner)
        database.torveQueries.deleteAllDebridAccounts(userId = owner)
        // Clear in-memory caches
        playlistCache.clear()
        epgCache.clear()
        epgErrorCache.clear()
        epgProgressCache.clear()
    }

    override suspend fun getLiveChannelsForGroups(playlistId: String, groups: List<String>): List<Channel> {
        if (groups.isEmpty()) return emptyList()
        val user = uid()
        repairChannelCatalogIfNeeded(playlistId)
        val generation = getActiveChannelGeneration(playlistId) ?: return emptyList()
        // Stay below the bind limit on older Fire OS versions. Never materialize
        // an entire multi-country provider catalog to display a single country.
        val rows = groups.distinct().chunked(800).flatMap { names ->
            database.torveQueries.getVisibleLiveChannelsForGroups(
                userId = user, playlistId = playlistId, generationId = generation, groups = names,
            ).executeAsList()
        }
        if (uid() != user) return emptyList()
        return (if (groups.size > 800) rows.sortedBy { it.sort_index } else rows).map { it.toDomainChannel() }
    }

    override suspend fun getChannelsByContentType(
        playlistId: String,
        type: ChannelContentType,
    ): List<EnrichedChannel> {
        repairChannelCatalogIfNeeded(playlistId)
        val generationId = getActiveChannelGeneration(playlistId) ?: return emptyList()
        val favoriteIds = database.torveQueries.getAllFavorites(userId = uid()).executeAsList()
            .map { it.channel_id }
            .toSet()
        return database.torveQueries
            .getChannelsForPlaylistContentType(
                userId = uid(),
                playlistId = playlistId,
                generationId = generationId,
                contentType = type.name,
            )
            .executeAsList()
            .map { row ->
                val channel = Channel(
                    name = row.name,
                    url = row.stream_url,
                    tvgId = row.tvg_id,
                    tvgName = row.tvg_name,
                    tvgLogo = row.logo_url,
                    groupTitle = row.group_title,
                    tvgLanguage = row.tvg_language,
                    tvgCountry = row.tvg_country,
                    tvgShift = row.tvg_shift?.toInt(),
                    channelNumber = row.channel_number?.toInt(),
                    duration = row.duration.toInt(),
                    catchupType = row.catchup_type,
                    catchupDays = row.catchup_days?.toInt(),
                    catchupSource = row.catchup_source,
                    userAgent = row.user_agent,
                    vlcOptions = decodeVlcOptions(row.vlc_options),
                    kodiProps = decodeKodiProps(row.kodi_props),
                    playlistId = playlistId,
                    contentType = parseContentType(row.content_type),
                )
                val markedChannel = if (channelIdentityCandidates(channel).any(favoriteIds::contains)) {
                    channel.copy(isFavorite = true)
                } else {
                    channel
                }
                EnrichedChannel(markedChannel)
            }
    }

    override suspend fun getVodChannelsForCountry(
        playlistId: String,
        type: ChannelContentType,
        filter: VodCountryFilter,
        groups: List<String>,
        query: String?,
        limit: Int,
    ): List<Channel> {
        if (query == null) groups.forEach { openGroupIfNeeded(playlistId, it, type) }
        val generation = getActiveChannelGeneration(playlistId) ?: return emptyList()
        return database.torveQueries.getVodChannelsForCountry(
            userId = uid(),
            playlistId = playlistId,
            generationId = generation,
            contentType = type.name,
            countryTags = filter.countryTags,
            untaggedGroups = filter.untaggedGroups,
            allGroups = groups.isEmpty(),
            groupNames = groups,
            searchPattern = query?.let { "%$it%" },
            rowLimit = limit.toLong(),
        ).executeAsList().map { it.toDomainChannel() }
    }

    override suspend fun getVodSeriesEpisodes(channel: Channel): List<Channel> {
        val numberedEpisode = m3uVodEpisode(channel.name, channel.tvgName)
        if (channel.contentType != ChannelContentType.VOD_SERIES &&
            (channel.contentType != ChannelContentType.VOD_MOVIE || numberedEpisode == null)
        ) return listOf(channel).filter { it.url.isNotBlank() }
        val playlist = database.torveQueries
            .getPlaylist(userId = uid(), playlistId = channel.playlistId)
            .executeAsOneOrNull()
            ?: return emptyList()
        if (playlist.type != "xtream") {
            if (channel.url.isBlank()) return emptyList()
            val selected = channel.asM3uVodEpisode(numberedEpisode)
            val generation = getActiveChannelGeneration(channel.playlistId)
            if (numberedEpisode == null || generation == null) return listOf(selected)
            val siblings = database.torveQueries.getVodEpisodesForPlaylistGroup(
                userId = uid(),
                playlistId = channel.playlistId,
                generationId = generation,
                groupTitle = channel.groupTitle,
            ).executeAsList().mapNotNull { row ->
                val episode = m3uVodEpisode(row.name, row.tvg_name)
                if (episode == null || episode.showKey != numberedEpisode.showKey || row.stream_url.isBlank()) null
                else episode to row.toDomainChannel()
            }
            return siblings
                .sortedWith(compareBy({ it.first.season }, { it.first.number }))
                .distinctBy { it.first.season to it.first.number }
                .map { (episode, link) -> link.asM3uVodEpisode(episode) }
        }
        if (channel.contentType != ChannelContentType.VOD_SERIES) return listOf(channel).filter { it.url.isNotBlank() }
        val seriesId = channel.kodiProps["vod_series_id"]?.takeIf { it.isNotBlank() } ?: return emptyList()
        if (playlist.server == null || playlist.username == null) return emptyList()
        val password = loadXtreamPassword(playlist.user_id, channel.playlistId) ?: return emptyList()
        val seriesInfo = runCatching {
            xtreamClient.getSeriesInfo(
                server = playlist.server,
                username = playlist.username,
                password = password,
                seriesId = seriesId,
            )
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            println("XtreamSeriesPlayback: failed seriesId=$seriesId playlistId=${channel.playlistId}: ${DiagnosticsRedactor.redact(error.message)}")
            return emptyList()
        }
        val episodes = seriesInfo.episodes
            .filter { it.directSource?.isNotBlank() == true || it.id.isNotBlank() }
            .sortedWith(
                compareBy<XtreamSeriesEpisode>(
                    { it.season?.takeIf { season -> season > 0 } ?: Int.MAX_VALUE },
                    { it.episodeNum?.takeIf { episodeNum -> episodeNum > 0 } ?: Int.MAX_VALUE },
                    { it.id },
                ),
            )

        return episodes.map { episode ->
            val episodeUrl = episode.directSource
                ?.takeIf { it.isNotBlank() && it.startsWith("http", ignoreCase = true) }
                ?: run {
                    val ext = episode.containerExtension
                        ?.trim()
                        ?.trimStart('.')
                        ?.takeIf { it.isNotBlank() }
                        ?: "mp4"
                    "${playlist.server.trimEnd('/')}/series/${playlist.username}/$password/${episode.id}.$ext"
                }
            val seasonNumber = episode.season?.takeIf { it > 0 }
            val episodeNumber = episode.episodeNum?.takeIf { it > 0 }
            val episodeLabel = when {
                seasonNumber != null && episodeNumber != null -> {
                    val title = episode.title?.takeIf { it.isNotBlank() }
                    "S${seasonNumber}E${episodeNumber}" + title?.let { " - $it" }.orEmpty()
                }
                !episode.title.isNullOrBlank() -> episode.title
                else -> channel.name
            }
            channel.copy(
                name = "${channel.name} - $episodeLabel",
                url = episodeUrl,
                tvgName = episodeLabel,
                tvgLogo = episode.movieImage ?: channel.tvgLogo,
                duration = episode.durationSecs ?: channel.duration,
                kodiProps = channel.kodiProps + buildMap {
                    put("vod_episode_id", episode.id)
                    episode.containerExtension?.takeIf { it.isNotBlank() }?.let { put("vod_episode_container_extension", it) }
                    seasonNumber?.let { put("vod_season_number", it.toString()) }
                    episodeNumber?.let { put("vod_episode_number", it.toString()) }
                    episode.rating?.takeIf { it > 0.0 }?.let { put("vod_episode_rating", it.toString()) }
                    episode.plot?.takeIf { it.isNotBlank() }?.let { put("vod_episode_plot", it) }
                },
                contentType = ChannelContentType.VOD_SERIES,
            )
        }
    }

    override suspend fun resolveFirstVodSeriesEpisode(channel: Channel): Channel? {
        return getVodSeriesEpisodes(channel).firstOrNull()?.also { episode ->
            println(
                "XtreamSeriesPlayback: resolved seriesId=${channel.kodiProps["vod_series_id"].orEmpty()} " +
                    "episodeId=${episode.kodiProps["vod_episode_id"].orEmpty()} " +
                    "season=${episode.kodiProps["vod_season_number"] ?: "-1"} " +
                    "episode=${episode.kodiProps["vod_episode_number"] ?: "-1"}",
            )
        }
    }

    private suspend fun persistPlaylistSnapshot(
        owner: String,
        previous: Iptv_playlist?,
        playlistId: String,
        playlistName: String,
        playlistUrl: String,
        epgUrl: String?,
        playlistType: String,
        server: String?,
        username: String?,
        password: String?,
        channels: List<Channel>,
        updatedAt: Long,
    ) {
        val context = currentCoroutineContext()
        val q = database.torveQueries
        fun checkCurrent() {
            context.ensureActive()
            if (uid() != owner || q.getPlaylist(owner, playlistId).executeAsOneOrNull() != previous) {
                throw CancellationException("Playlist or profile changed")
            }
        }
        checkCurrent()
        val signature = "v2:" + channelSnapshotSignature(channels)
        val writeKey = "$owner::$playlistId"
        beginCatalogWrite(writeKey)
        try {
            // New rows and the active pointer become visible together. An interruption
            // rolls back the entire stage, including any personal-reference updates.
            database.transaction {
                checkCurrent()
                val active = q.getPreference(owner, channelActiveGenerationPrefKey(playlistId))
                    .executeAsOneOrNull()?.toLongOrNull()
                val count = active?.let { q.countChannelsForPlaylistGeneration(owner, playlistId, it).executeAsOne() } ?: 0L
                if (!shouldAcceptIncomingChannelSnapshot(count.toInt(), channels.size)) throw PlaylistImportException()
                val unchanged = active != null && count == channels.size.toLong() &&
                    q.getPreference(owner, channelSnapshotSignaturePrefKey(playlistId)).executeAsOneOrNull() == signature
                if (!unchanged) {
                    val stage = nextChannelSnapshotGeneration(updatedAt, active)
                    q.clearChannelsForPlaylistGeneration(owner, playlistId, stage)
                    insertChannelSnapshotBatched(owner, playlistId, stage, channels, updatedAt)
                    checkCurrent()
                    if (q.countChannelsForPlaylistGeneration(owner, playlistId, stage).executeAsOne() != channels.size.toLong()) {
                        throw PlaylistImportException()
                    }
                    database.recoverLegacyFavorites(owner, playlistId, channels)
                    q.setPreference(owner, channelActiveGenerationPrefKey(playlistId), stage.toString())
                    q.setPreference(owner, channelKeyVersionPreference(playlistId), stage.toString())
                    q.setPreference(owner, channelSnapshotSignaturePrefKey(playlistId), signature)
                    q.deletePreference(owner, channelStagedGenerationPrefKey(playlistId))
                    q.deleteChannelsOlderGenerations(owner, playlistId, stage)
                }
                checkCurrent()
                q.insertPlaylist(owner, playlistId, playlistName, playlistUrl, epgUrl, channels.size.toLong(),
                    updatedAt, playlistType, server, username, password)
                q.setPreference(owner, channelLastSyncPrefKey(playlistId), updatedAt.toString())
                context.ensureActive()
            }
            if (channels.size <= PLAYLIST_CACHE_MAX_CHANNELS) {
                playlistCache.put(owner, playlistId, channels)
            } else {
                playlistCache.remove(playlistId, owner)
            }
        } finally {
            endCatalogWrite(writeKey)
        }
    }

    // Inserts channels using only raw SQL (no table-change notification). sortBase offsets
    // sort_index so multiple groups (live, VOD, series) can be written with correct ordering.
    private fun insertChannelGroupAllRaw(
        ownerId: String,
        playlistId: String,
        generationId: Long,
        channels: List<Channel>,
        sortBase: Int,
        updatedAt: Long,
    ) {
        if (channels.isEmpty()) return
        channels.withIndex().chunked(CHANNEL_INSERT_BATCH_SIZE).forEach { batch ->
            val sql = buildChannelBatchInsertSql(batch.size)
            val identifier = BULK_CHANNEL_INSERT_QUERY_ID.takeIf { batch.size == CHANNEL_INSERT_BATCH_SIZE }
            sqlDriver.execute(identifier, sql, batch.size * CHANNEL_INSERT_BIND_COUNT) {
                batch.forEachIndexed { batchIdx, (localIdx, channel) ->
                    val offset = batchIdx * CHANNEL_INSERT_BIND_COUNT
                    val sortIndex = sortBase + localIdx
                    bindString(offset, ownerId)
                    bindString(offset + 1, playlistId)
                    bindLong(offset + 2, generationId)
                    bindString(offset + 3, stableChannelId(playlistId, channel))
                    bindLong(offset + 4, sortIndex.toLong())
                    bindString(offset + 5, channel.name)
                    bindString(offset + 6, channel.url)
                    bindString(offset + 7, channel.tvgId)
                    bindString(offset + 8, channel.tvgName)
                    bindString(offset + 9, channel.tvgLogo)
                    bindString(offset + 10, channel.groupTitle)
                    bindString(offset + 11, channel.tvgLanguage)
                    bindString(offset + 12, channel.tvgCountry)
                    bindLong(offset + 13, channel.tvgShift?.toLong())
                    bindLong(offset + 14, channel.channelNumber?.toLong())
                    bindLong(offset + 15, channel.duration.toLong())
                    bindString(offset + 16, channel.catchupType)
                    bindLong(offset + 17, channel.catchupDays?.toLong())
                    bindString(offset + 18, channel.catchupSource)
                    bindString(offset + 19, channel.userAgent)
                    bindString(offset + 20, channel.vlcOptions.joinToString("\n"))
                    bindString(offset + 21, encodeKodiProps(channel.kodiProps))
                    bindString(offset + 22, channel.contentType.name)
                    bindLong(offset + 23, updatedAt)
                }
            }
        }
    }

    // Live/VOD are written while decoding, retaining at most one small batch.
    // The staged generation remains invisible until every group is complete.
    private suspend fun persistXtreamChannelsStreaming(
        ownerId: String,
        playlistId: String,
        playlistName: String,
        playlistUrl: String,
        epgUrl: String?,
        server: String,
        username: String,
        password: String,
        liveCategories: List<XtreamCategory>,
        vodCategories: List<XtreamCategory>,
        seriesCategories: List<XtreamCategory>,
        updatedAt: Long,
        choice: PlaylistCountryChoice? = null,
    ): Pair<Int, Int> {
        val limit = choice.limited()
        var received = 0
        val context = currentCoroutineContext()
        fun checkOwner() {
            context.ensureActive()
            if (ownerId != uid()) throw CancellationException("The active profile changed")
        }
        checkOwner()
        val q = database.torveQueries
        val writeKey = "$ownerId::$playlistId"
        beginCatalogWrite(writeKey)
        try {
            val existingGeneration = q.getPreference(ownerId, channelActiveGenerationPrefKey(playlistId))
                .executeAsOneOrNull()?.toLongOrNull()
            val existingChannelCount = if (existingGeneration != null) {
                database.torveQueries
                    .getTotalChannelCountForPlaylist(ownerId, playlistId, existingGeneration)
                    .executeAsOne().toInt()
            } else 0
            val newGeneration = nextChannelSnapshotGeneration(updatedAt, existingGeneration)
            q.setPreference(ownerId, channelStagedGenerationPrefKey(playlistId), newGeneration.toString())

            // lastChannelForNotify / lastSortIndexForNotify track which channel to use for the
            // iptv_channel table-change notification when series is empty.
            var lastChannelForNotify: Channel? = null
            var lastSortIndexForNotify = -1

            fun writer(sortBase: Int) = BoundedChannelBatchWriter(CHANNEL_COMMIT_SIZE) { batch, offset ->
                database.transaction {
                    checkOwner()
                    insertChannelGroupAllRaw(ownerId, playlistId, newGeneration, batch, sortBase + offset, updatedAt)
                }
            }
            // A writer's deduplication IDs are released before the next group starts.
            val liveCount = writer(0).let { live ->
                received = fetchXtreamLiveChannels(server, username, password, playlistId, liveCategories, live, requireComplete = true, choice = choice)
                lastChannelForNotify = live.last
                live.count
            }
            if (liveCount > 0) {
                lastSortIndexForNotify = liveCount - 1
            }
            // An edit can reuse this ID for another account. Only consult the
            // old generation on failure, including rows hidden by a filter.
            fun hadCatalog(type: ChannelContentType, path: String): Boolean =
                existingGeneration != null && sqlDriver.executeQuery(
                    null, """SELECT stream_url FROM iptv_channel
                        WHERE user_id = ? AND playlist_id = ? AND generation_id = ?
                        AND content_type = ? LIMIT 1""",
                    { cursor ->
                        QueryResult.Value(cursor.next().value &&
                            cursor.getString(0)?.startsWith("${server.trimEnd('/')}/$path/$username/") == true)
                    },
                    4,
                ) {
                    bindString(0, ownerId)
                    bindString(1, playlistId)
                    bindLong(2, existingGeneration)
                    bindString(3, type.name)
                }.value

            // With chosen countries, films and series are loaded when their group is opened.
            val vodCount = if (limit != null) 0 else writer(liveCount).let { vod ->
                fetchXtreamVodChannels(
                    server, username, password, playlistId, vodCategories, vod,
                    hadMovies = { hadCatalog(ChannelContentType.VOD_MOVIE, "movie") },
                ) {
                    sqlDriver.execute(null, """DELETE FROM iptv_channel
                        WHERE user_id = ? AND playlist_id = ? AND generation_id = ? AND content_type = 'VOD_MOVIE'""", 3) {
                        bindString(0, ownerId); bindString(1, playlistId); bindLong(2, newGeneration)
                    }
                }
                if (vod.count > 0) lastChannelForNotify = vod.last
                vod.count
            }
            if (vodCount > 0) {
                lastSortIndexForNotify = liveCount + vodCount - 1
            }

            // --- Series: still needs full in-memory dedup, but live+VOD are already GC-eligible ---
            var seriesChannels = if (limit != null) emptyList() else fetchXtreamSeriesChannels(server, username, password, playlistId, seriesCategories) {
                hadCatalog(ChannelContentType.VOD_SERIES, "series")
            }
            val seriesCount = seriesChannels.size
            val totalCount = liveCount + vodCount + seriesCount
            checkOwner()

            // Empty-replacement guard: don't wipe an existing playlist if the server returned nothing.
            val chosenButEmpty = limit != null && (received > 0 || existingChannelCount == 0)
            if (!chosenButEmpty && !shouldAcceptIncomingChannelSnapshot(existingChannelCount, totalCount)) {
                channelDebugLog(
                    "ChannelCatalog: streaming rejected empty replacement playlistId=$playlistId " +
                        "existing=$existingChannelCount incoming=$totalCount",
                )
                q.deletePreference(ownerId, channelStagedGenerationPrefKey(playlistId))
                while (deleteGenerationStep(ownerId, playlistId, newGeneration)) Unit
                throw PlaylistImportException()
            }

            // Finalize: insert series + activate generation in one transaction.
            val seriesBase = liveCount + vodCount
            database.transaction {
                // When series is empty but live/VOD channels were inserted via raw SQL only,
                // emit iptv_channel notification via a re-insert of the last committed row.
                if (seriesCount == 0 && lastChannelForNotify != null) {
                    val lc = lastChannelForNotify!!
                    database.torveQueries.insertChannel(
                        user_id = ownerId,
                        playlist_id = playlistId,
                        generation_id = newGeneration,
                        stable_id = stableChannelId(playlistId, lc),
                        sort_index = lastSortIndexForNotify.toLong(),
                        name = lc.name,
                        stream_url = lc.url,
                        tvg_id = lc.tvgId,
                        tvg_name = lc.tvgName,
                        logo_url = lc.tvgLogo,
                        group_title = lc.groupTitle,
                        tvg_language = lc.tvgLanguage,
                        tvg_country = lc.tvgCountry,
                        tvg_shift = lc.tvgShift?.toLong(),
                        channel_number = lc.channelNumber?.toLong(),
                        duration = lc.duration.toLong(),
                        catchup_type = lc.catchupType,
                        catchup_days = lc.catchupDays?.toLong(),
                        catchup_source = lc.catchupSource,
                        user_agent = lc.userAgent,
                        vlc_options = lc.vlcOptions.joinToString("\n"),
                        kodi_props = encodeKodiProps(lc.kodiProps),
                        content_type = lc.contentType.name,
                        updated_at = updatedAt,
                    )
                }
                if (seriesCount > 0) {
                    // All rows except last via raw SQL; last via generated query for iptv_channel notification.
                    val allButLast = seriesChannels.dropLast(1).withIndex().chunked(CHANNEL_INSERT_BATCH_SIZE)
                    allButLast.forEach { batch ->
                        val sql = buildChannelBatchInsertSql(batch.size)
                        val identifier = BULK_CHANNEL_INSERT_QUERY_ID.takeIf { batch.size == CHANNEL_INSERT_BATCH_SIZE }
                        sqlDriver.execute(identifier, sql, batch.size * CHANNEL_INSERT_BIND_COUNT) {
                            batch.forEachIndexed { batchIdx, (localIdx, channel) ->
                                val offset = batchIdx * CHANNEL_INSERT_BIND_COUNT
                                bindString(offset, ownerId)
                                bindString(offset + 1, playlistId)
                                bindLong(offset + 2, newGeneration)
                                bindString(offset + 3, stableChannelId(playlistId, channel))
                                bindLong(offset + 4, (seriesBase + localIdx).toLong())
                                bindString(offset + 5, channel.name)
                                bindString(offset + 6, channel.url)
                                bindString(offset + 7, channel.tvgId)
                                bindString(offset + 8, channel.tvgName)
                                bindString(offset + 9, channel.tvgLogo)
                                bindString(offset + 10, channel.groupTitle)
                                bindString(offset + 11, channel.tvgLanguage)
                                bindString(offset + 12, channel.tvgCountry)
                                bindLong(offset + 13, channel.tvgShift?.toLong())
                                bindLong(offset + 14, channel.channelNumber?.toLong())
                                bindLong(offset + 15, channel.duration.toLong())
                                bindString(offset + 16, channel.catchupType)
                                bindLong(offset + 17, channel.catchupDays?.toLong())
                                bindString(offset + 18, channel.catchupSource)
                                bindString(offset + 19, channel.userAgent)
                                bindString(offset + 20, channel.vlcOptions.joinToString("\n"))
                                bindString(offset + 21, encodeKodiProps(channel.kodiProps))
                                bindString(offset + 22, channel.contentType.name)
                                bindLong(offset + 23, updatedAt)
                            }
                        }
                    }
                    val last = seriesChannels.last()
                    database.torveQueries.insertChannel(
                        user_id = ownerId,
                        playlist_id = playlistId,
                        generation_id = newGeneration,
                        stable_id = stableChannelId(playlistId, last),
                        sort_index = (totalCount - 1).toLong(),
                        name = last.name,
                        stream_url = last.url,
                        tvg_id = last.tvgId,
                        tvg_name = last.tvgName,
                        logo_url = last.tvgLogo,
                        group_title = last.groupTitle,
                        tvg_language = last.tvgLanguage,
                        tvg_country = last.tvgCountry,
                        tvg_shift = last.tvgShift?.toLong(),
                        channel_number = last.channelNumber?.toLong(),
                        duration = last.duration.toLong(),
                        catchup_type = last.catchupType,
                        catchup_days = last.catchupDays?.toLong(),
                        catchup_source = last.catchupSource,
                        user_agent = last.userAgent,
                        vlc_options = last.vlcOptions.joinToString("\n"),
                        kodi_props = encodeKodiProps(last.kodiProps),
                        content_type = last.contentType.name,
                        updated_at = updatedAt,
                    )
                }
                checkOwner()
                if (q.countChannelsForPlaylistGeneration(ownerId, playlistId, newGeneration).executeAsOne() != totalCount.toLong()) {
                    throw PlaylistImportException()
                }
                keepOpenedGroups(ownerId, playlistId, existingGeneration, newGeneration, limit, "${server.trimEnd('/')}", "$username/$password")
                database.torveQueries.insertPlaylist(
                    user_id = ownerId,
                    id = playlistId,
                    name = playlistName,
                    url = playlistUrl,
                    epg_url = epgUrl,
                    // This column is presented to users as a channel count. VOD
                    // movies and series remain in the same catalog snapshot but
                    // must not inflate the number of live channels.
                    channel_count = liveCount.toLong(),
                    last_updated = updatedAt,
                    type = "xtream",
                    server = server,
                    username = username,
                    password = null,
                )
                database.torveQueries.setPreference(ownerId, channelKeyVersionPreference(playlistId), newGeneration.toString())
                q.setPreference(ownerId, channelActiveGenerationPrefKey(playlistId), newGeneration.toString())
                database.torveQueries.setPreference(user_id = ownerId, key = channelLastSyncPrefKey(playlistId), value_ = updatedAt.toString())
            }
            seriesChannels = emptyList()

            q.deletePreference(ownerId, channelStagedGenerationPrefKey(playlistId))
            runCatching { while (deleteGenerationStep(ownerId, playlistId, newGeneration, keep = true)) Unit }
            playlistCache.remove(playlistId, ownerId)
            println(
                "TorvePerf: iptv streaming persistence playlistId=$playlistId " +
                    "live=$liveCount vod=$vodCount series=$seriesCount total=$totalCount",
            )
            return liveCount to totalCount
        } finally {
            endCatalogWrite(writeKey)
        }
    }

    private fun insertChannelSnapshotBatched(
        ownerId: String,
        playlistId: String,
        generationId: Long,
        channels: List<Channel>,
        updatedAt: Long,
    ) {
        if (channels.isEmpty()) return
        val directRows = channels.dropLast(1).withIndex().toList()
        directRows.chunked(CHANNEL_INSERT_BATCH_SIZE).forEach { batch ->
            val sql = buildChannelBatchInsertSql(batch.size)
            val identifier = BULK_CHANNEL_INSERT_QUERY_ID.takeIf { batch.size == CHANNEL_INSERT_BATCH_SIZE }
            sqlDriver.execute(
                identifier = identifier,
                sql = sql,
                parameters = batch.size * CHANNEL_INSERT_BIND_COUNT,
            ) {
                batch.forEachIndexed { batchIndex, indexedChannel ->
                    val channel = indexedChannel.value
                    val offset = batchIndex * CHANNEL_INSERT_BIND_COUNT
                    bindString(offset, ownerId)
                    bindString(offset + 1, playlistId)
                    bindLong(offset + 2, generationId)
                    bindString(offset + 3, stableChannelId(playlistId, channel))
                    bindLong(offset + 4, indexedChannel.index.toLong())
                    bindString(offset + 5, channel.name)
                    bindString(offset + 6, channel.url)
                    bindString(offset + 7, channel.tvgId)
                    bindString(offset + 8, channel.tvgName)
                    bindString(offset + 9, channel.tvgLogo)
                    bindString(offset + 10, channel.groupTitle)
                    bindString(offset + 11, channel.tvgLanguage)
                    bindString(offset + 12, channel.tvgCountry)
                    bindLong(offset + 13, channel.tvgShift?.toLong())
                    bindLong(offset + 14, channel.channelNumber?.toLong())
                    bindLong(offset + 15, channel.duration.toLong())
                    bindString(offset + 16, channel.catchupType)
                    bindLong(offset + 17, channel.catchupDays?.toLong())
                    bindString(offset + 18, channel.catchupSource)
                    bindString(offset + 19, channel.userAgent)
                    bindString(offset + 20, channel.vlcOptions.joinToString("\n"))
                    bindString(offset + 21, encodeKodiProps(channel.kodiProps))
                    bindString(offset + 22, channel.contentType.name)
                    bindLong(offset + 23, updatedAt)
                }
            }
        }

        // Use the generated query for the final row so SQLDelight emits one
        // table notification after the direct batched inserts.
        val lastIndex = channels.lastIndex
        val last = channels[lastIndex]
        database.torveQueries.insertChannel(
            user_id = ownerId,
            playlist_id = playlistId,
            generation_id = generationId,
            stable_id = stableChannelId(playlistId, last),
            sort_index = lastIndex.toLong(),
            name = last.name,
            stream_url = last.url,
            tvg_id = last.tvgId,
            tvg_name = last.tvgName,
            logo_url = last.tvgLogo,
            group_title = last.groupTitle,
            tvg_language = last.tvgLanguage,
            tvg_country = last.tvgCountry,
            tvg_shift = last.tvgShift?.toLong(),
            channel_number = last.channelNumber?.toLong(),
            duration = last.duration.toLong(),
            catchup_type = last.catchupType,
            catchup_days = last.catchupDays?.toLong(),
            catchup_source = last.catchupSource,
            user_agent = last.userAgent,
            vlc_options = last.vlcOptions.joinToString("\n"),
            kodi_props = encodeKodiProps(last.kodiProps),
            content_type = last.contentType.name,
            updated_at = updatedAt,
        )
    }

    private fun buildChannelBatchInsertSql(rowCount: Int): String {
        val placeholders = List(rowCount) {
            List(CHANNEL_INSERT_BIND_COUNT) { "?" }.joinToString(prefix = "(", postfix = ")")
        }.joinToString()
        return """
            INSERT OR REPLACE INTO iptv_channel (
                user_id, playlist_id, generation_id, stable_id, sort_index, name, stream_url,
                tvg_id, tvg_name, logo_url, group_title, tvg_language, tvg_country, tvg_shift,
                channel_number, duration, catchup_type, catchup_days, catchup_source, user_agent,
                vlc_options, kodi_props, content_type, updated_at
            ) VALUES $placeholders
        """.trimIndent()
    }

    private fun persistPlaylistConfigOnly(
        playlistId: String,
        playlistName: String,
        playlistUrl: String,
        epgUrl: String?,
        playlistType: String,
        server: String?,
        username: String?,
        password: String?,
        updatedAt: Long,
        owner: String,
    ) {
        val existing = database.torveQueries
            .getPlaylist(userId = owner, playlistId = playlistId)
            .executeAsOneOrNull()
        if (playlistType == "m3u" && existing?.type.equals("xtream", ignoreCase = true)) {
            throw PlaylistImportException()
        }
        database.torveQueries.insertPlaylist(
            user_id = owner,
            id = playlistId,
            name = playlistName,
            url = playlistUrl,
            epg_url = epgUrl,
            channel_count = existing?.channel_count ?: 0L,
            last_updated = updatedAt,
            type = playlistType,
            server = server,
            username = username,
            password = password,
        )
        channelDebugLog(
            "ChannelCatalog: saved config-only playlistId=$playlistId type=$playlistType existingChannels=${existing?.channel_count ?: 0L}",
        )
    }

    private fun loadChannelsFromDatabase(playlistId: String): List<Channel> {
        val generationId = getActiveChannelGeneration(playlistId) ?: return emptyList()
        println("ChannelCatalog: startup load playlistId=$playlistId activeGeneration=$generationId")
        return loadChannelsFromGeneration(playlistId, generationId)
    }

    private fun loadChannelsFromGeneration(
        playlistId: String,
        generationId: Long,
    ): List<Channel> {
        return database.torveQueries
            .getChannelsForPlaylistGeneration(userId = uid(), playlistId = playlistId, generationId = generationId)
            .executeAsList()
            .map { row -> row.toDomainChannel() }
    }

    private fun Iptv_channel.toDomainChannel(): Channel {
        return Channel(
            name = name,
            url = stream_url,
            tvgId = tvg_id,
            tvgName = tvg_name,
            tvgLogo = logo_url,
            groupTitle = group_title,
            tvgLanguage = tvg_language,
            tvgCountry = tvg_country,
            tvgShift = tvg_shift?.toInt(),
            channelNumber = channel_number?.toInt(),
            duration = duration.toInt(),
            catchupType = catchup_type,
            catchupDays = catchup_days?.toInt(),
            catchupSource = catchup_source,
            userAgent = user_agent,
            vlcOptions = decodeVlcOptions(vlc_options),
            kodiProps = decodeKodiProps(kodi_props),
            playlistId = playlist_id,
            contentType = parseContentType(content_type),
        )
    }

    private fun resolveChannelByStoredId(
        playlistId: String,
        storedId: String,
    ): Channel? {
        val cached = playlistCache[playlistId]
        if (cached != null) {
            cached.firstOrNull { channelMatchesIdentity(it, storedId) }?.let { return it }
        }
        val generationId = getActiveChannelGeneration(playlistId) ?: return null
        return database.torveQueries
            .getChannelForPlaylistGeneration(
                userId = uid(),
                playlistId = playlistId,
                generationId = generationId,
                stableId = storedId,
            )
            .executeAsOneOrNull()
            ?.toDomainChannel()
    }

    private fun parseContentType(value: String): ChannelContentType {
        return runCatching { ChannelContentType.valueOf(value.uppercase()) }
            .getOrDefault(ChannelContentType.UNKNOWN)
    }

    private fun decodeVlcOptions(value: String): List<String> {
        return value
            .split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    private fun encodeKodiProps(value: Map<String, String>): String {
        if (value.isEmpty()) return ""
        return value.entries.joinToString("\n") { (key, entryValue) ->
            "${key.replace("=", "\\=")}=${entryValue.replace("\n", " ")}"
        }
    }

    private fun decodeKodiProps(value: String): Map<String, String> {
        if (value.isBlank()) return emptyMap()
        return buildMap {
            value.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .forEach { line ->
                    val idx = line.indexOf('=')
                    if (idx <= 0) return@forEach
                    val key = line.substring(0, idx).replace("\\=", "=")
                    val entryValue = line.substring(idx + 1)
                    put(key, entryValue)
                }
        }
    }

    private suspend fun refreshEpgForPlaylist(
        playlistId: String,
        sourceUrl: String?,
        hiddenChannelIds: Set<String> = emptySet(),
        onProgress: ((EpgRefreshProgress) -> Unit)? = null,
        owner: String = uid(),
        automatic: Boolean = false,
    ): Boolean {
        val before = getActiveEpgGeneration(playlistId)
        return refreshEpgMutexFor(playlistId).withLock {
            if (owner != uid() || getActiveEpgGeneration(playlistId) != before) return@withLock false
            if (automatic && (!guideDue(playlistId, owner) || getActiveChannelGeneration(playlistId) == null)) {
                return@withLock false
            }
            refreshLocked(owner, playlistId, sourceUrl, hiddenChannelIds, onProgress, automatic)
        }
    }

    private suspend fun refreshLocked(
        owner: String,
        playlistId: String,
        sourceUrl: String?,
        hiddenChannelIds: Set<String>,
        onProgress: ((EpgRefreshProgress) -> Unit)?,
        automatic: Boolean,
    ): Boolean {
        val urls = guideUrls(playlistId, sourceUrl)
        if (owner != uid() || (automatic && urls.isEmpty())) return false
        if (urls.isEmpty()) {
            database.transaction {
                database.torveQueries.deleteEpgProgrammesForPlaylist(userId = owner, playlistId = playlistId)
                database.torveQueries.deleteEpgChannelsForPlaylist(userId = owner, playlistId = playlistId)
                database.torveQueries.deletePreference(userId = owner, key = epgActiveGenerationPrefKey(playlistId))
            }
            epgCache.remove(playlistId)
            epgErrorCache[playlistId] = null
            epgProgressCache.remove(playlistId)
            setEpgLoadState(playlistId, EPG_STATE_IDLE)
            println("ChannelsEPG: config missing playlistId=$playlistId source=none")
            return false
        }

        if (automatic) {
            database.torveQueries.setPreference(owner, "epg_auto_attempt_$playlistId", Clock.System.now().toEpochMilliseconds().toString())
        }
        setEpgLoadState(playlistId, EPG_STATE_LOADING)
        epgErrorCache[playlistId] = null
        epgProgressCache.remove(playlistId)
        try {
            val parsedEpg = withTimeoutOrNull(EPG_OVERALL_IMPORT_TIMEOUT_MS) {
                importEpgSources(owner, playlistId, sourceUrl, urls, hiddenChannelIds, onProgress, automatic)
            }
            if (owner != uid()) return false
            if (parsedEpg != null) {
                epgCache.put(owner, playlistId, parsedEpg)
                epgErrorCache[playlistId] = null
                epgProgressCache.remove(playlistId)
                setEpgLoadState(playlistId, EPG_STATE_READY)
                println(
                    "ChannelsEPG: terminal state=success playlistId=$playlistId generation=${parsedEpg.generationId ?: -1} channels=${parsedEpg.channels.size} programmes=${parsedEpg.programmes.size} groupedKeys=${parsedEpg.programmesByChannelKey.size}",
                )
            } else {
                if (epgErrorCache[playlistId].isNullOrBlank()) {
                    epgErrorCache[playlistId] = "EPG import timed out. Check the EPG URL or try again."
                }
                epgProgressCache.remove(playlistId)
                setEpgLoadState(playlistId, EPG_STATE_ERROR)
                println("ChannelsEPG: terminal state=error playlistId=$playlistId")
            }
            if (automatic && parsedEpg == null) error("Guide update incomplete")
            return parsedEpg != null
        } catch (cancelled: CancellationException) {
            if (owner == uid()) {
                epgErrorCache[playlistId] = if (automatic) null else "EPG refresh cancelled."
                epgProgressCache.remove(playlistId)
                setEpgLoadState(playlistId, EPG_STATE_IDLE)
            }
            println("ChannelsEPG: terminal state=cancelled playlistId=$playlistId")
            throw cancelled
        }
    }

    private suspend fun guideUrls(playlistId: String, defaultUrl: String?): List<String> =
        playlistGuides?.snapshot()?.sourceUrls(playlistId, defaultUrl)
            ?: listOfNotNull(defaultUrl?.trim()?.takeIf(String::isNotEmpty))

    private suspend fun importEpgSources(
        owner: String,
        playlistId: String,
        defaultUrl: String?,
        urls: List<String>,
        hiddenChannelIds: Set<String>,
        onProgress: ((EpgRefreshProgress) -> Unit)?,
        automatic: Boolean,
    ): EpgData? = withContext(ioDispatcher) {
        val generation = maxOf(Clock.System.now().toEpochMilliseconds(), (getActiveEpgGeneration(playlistId) ?: 0L) + 1L)
        val (windowStart, windowEnd) = resolveEpgWindowBounds()
        val channelMapping = buildEpgChannelMapping(playlistId, hiddenChannelIds)
        var published = false
        var imported = false
        var complete = true
        val channelGeneration = getActiveChannelGeneration(playlistId)
        try {
            urls.forEachIndexed { index, url ->
                val stage = generation + index + 1L
                try {
                    if (uid() != owner) throw CancellationException("The active profile changed")
                    if (fetchAndStageEpg(owner, playlistId, url, stage, windowStart, windowEnd, channelMapping, onProgress)) {
                        database.transaction {
                            database.torveQueries.mergeEpgChannels(
                                targetGeneration = generation, userId = owner, playlistId = playlistId, sourceGeneration = stage,
                            )
                            database.torveQueries.mergeEpgProgrammes(
                                targetGeneration = generation, userId = owner, playlistId = playlistId, sourceGeneration = stage,
                            )
                        }
                        imported = true
                    } else {
                        complete = false
                    }
                } finally {
                    clearEpgGenerationRows(playlistId, stage, owner)
                }
            }
            val latestUrls = guideUrls(playlistId, defaultUrl)
            if (uid() != owner || latestUrls != urls) throw CancellationException("The guide sources changed")
            if (!imported || (automatic && !complete && getActiveEpgGeneration(playlistId) != null)) return@withContext null
            val guide = loadEpgFromDatabase(playlistId, generation, windowStart, windowEnd, owner)
            currentCoroutineContext().ensureActive()
            if (owner != uid() || channelGeneration != getActiveChannelGeneration(playlistId)) {
                throw CancellationException("The active guide changed")
            }
            database.transaction {
                if (complete) database.torveQueries.setPreference(owner, "epg_complete_v2_$playlistId",
                    Clock.System.now().toEpochMilliseconds().toString())
                database.torveQueries.setPreference(
                    user_id = owner, key = epgActiveGenerationPrefKey(playlistId), value_ = generation.toString(),
                )
                database.torveQueries.deleteEpgProgrammesOlderGenerations(userId = owner, playlistId = playlistId, generationId = generation)
                database.torveQueries.deleteEpgChannelsOlderGenerations(userId = owner, playlistId = playlistId, generationId = generation)
            }
            published = true
            guide
        } finally {
            if (!published) clearEpgGenerationRows(playlistId, generation, owner)
        }
    }

    private suspend fun fetchAndStageEpg(
        owner: String,
        playlistId: String,
        sourceUrl: String,
        generation: Long,
        windowStart: Long,
        windowEnd: Long,
        channelMapping: EpgChannelMapping,
        onProgress: ((EpgRefreshProgress) -> Unit)?,
    ): Boolean {
        val refreshStartedAt = TimeSource.Monotonic.markNow()
        var lastError: String? = null
        var downloaded: DownloadedEpg? = null

        for (attempt in 1..EPG_MAX_FETCH_ATTEMPTS) {
            try {
                println(
                    "ChannelsEPG: request started playlistId=$playlistId endpoint=${redactEpgEndpoint(sourceUrl)} attempt=$attempt/$EPG_MAX_FETCH_ATTEMPTS requestTimeoutMs=$EPG_REQUEST_TIMEOUT_MS",
                )
                var failedStatusCode: Int? = null
                downloaded = epgHttpClient.prepareGet(sourceUrl) {
                    timeout {
                        connectTimeoutMillis = EPG_CONNECT_TIMEOUT_MS
                        requestTimeoutMillis = EPG_REQUEST_TIMEOUT_MS
                        socketTimeoutMillis = EPG_SOCKET_TIMEOUT_MS
                    }
                }.execute { response ->
                    val statusCode = response.status.value
                    val contentType = response.headers["Content-Type"].orEmpty()
                    val contentEncoding = response.headers["Content-Encoding"].orEmpty()
                    val contentLength = response.headers["Content-Length"]?.toLongOrNull()
                    val finalUrl = response.call.request.url.toString()

                    if (!response.status.isSuccess()) {
                        failedStatusCode = statusCode
                        lastError = epgHttpErrorMessage(statusCode)
                        return@execute null
                    }
                    if (contentLength != null && contentLength > EPG_MAX_DOWNLOAD_BYTES) {
                        val mb = contentLength / (1024L * 1024L)
                        epgErrorCache[playlistId] = "EPG too large (${mb}MB). Reduce provider EPG days."
                        println(
                            "ChannelsEPG: content length guard playlistId=$playlistId sourceConfigured=true contentLength=$contentLength",
                        )
                        return@execute null
                    }

                    println(
                        "ChannelsEPG: response playlistId=$playlistId status=$statusCode finalEndpoint=${redactEpgEndpoint(finalUrl)} redirected=${redactEpgEndpoint(sourceUrl) != redactEpgEndpoint(finalUrl)} contentType=${contentType.ifBlank { "missing" }} contentEncoding=${contentEncoding.ifBlank { "missing" }} contentLength=${contentLength ?: -1}",
                    )
                    val downloadStartedAt = TimeSource.Monotonic.markNow()
                    var lastProgressBytes = -1L
                    val downloadResult = GzipSupport.downloadToTempFile(
                        response = response,
                        maxCompressedBytes = EPG_MAX_DOWNLOAD_BYTES,
                        onProgress = { bytesRead, totalBytes ->
                            if (lastProgressBytes < 0L || bytesRead - lastProgressBytes >= 512L * 1024L) {
                                lastProgressBytes = bytesRead
                                onProgress?.invoke(
                                    EpgRefreshProgress(
                                        phase = EpgRefreshProgress.Phase.DOWNLOADING,
                                        bytesRead = bytesRead,
                                        totalBytes = totalBytes,
                                    ),
                                )
                            }
                        },
                    ) ?: return@execute null
                    DownloadedEpg(
                        download = downloadResult,
                        contentEncoding = contentEncoding,
                        contentLength = contentLength,
                        downloadMs = downloadStartedAt.elapsedNow().inWholeMilliseconds,
                    )
                }

                if (downloaded != null) break
                val statusCode = failedStatusCode
                if (statusCode != null && attempt < EPG_MAX_FETCH_ATTEMPTS && shouldRetryEpgStatus(statusCode)) {
                    val retryDelayMs = epgRetryDelayMs(attempt)
                    println("ChannelsEPG: retry scheduled playlistId=$playlistId attempt=$attempt waitMs=$retryDelayMs")
                    delay(retryDelayMs)
                    continue
                }
                epgErrorCache[playlistId] = lastError ?: "EPG download failed."
                return false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                lastError = e.message ?: e::class.simpleName ?: "Failed to download EPG"
                val isTimeout = lastError.contains("timeout", ignoreCase = true)
                println(
                    "ChannelsEPG: download failed playlistId=$playlistId attempt=$attempt error=${DiagnosticsRedactor.redact(lastError)}",
                )
                if (attempt < EPG_MAX_FETCH_ATTEMPTS && isTimeout) {
                    delay(epgRetryDelayMs(attempt))
                    continue
                }
                epgErrorCache[playlistId] = classifyEpgFailure(lastError, isTimeout)
                return false
            }
        }

        val payload = downloaded ?: run {
            epgErrorCache[playlistId] = lastError ?: "EPG download failed."
            return false
        }

        val parseStartedAt = TimeSource.Monotonic.markNow()

        try {
            onProgress?.invoke(
                EpgRefreshProgress(
                    phase = EpgRefreshProgress.Phase.PARSING,
                    bytesRead = payload.download.bytesDownloaded,
                    totalBytes = payload.download.contentLength ?: payload.contentLength,
                ),
            )
            suspend fun parseFile(end: Long) = GzipSupport.parseXmlTvAutoFromFileToDbOrNull(
                tempFilePath = payload.download.tempFilePath,
                parser = epgParser,
                db = database,
                userId = owner,
                playlistId = playlistId,
                generationId = generation,
                windowStartMs = windowStart,
                windowEndMs = end,
                contentEncoding = payload.download.contentEncoding.ifBlank { payload.contentEncoding },
                contentLength = payload.download.contentLength ?: payload.contentLength,
                maxUncompressedBytes = EPG_MAX_UNCOMPRESSED_PARSE_BYTES,
                channelFilter = channelMapping.allowedCanonicalKeys.takeIf { it.isNotEmpty() },
                resolveEpgChannelKey = { xmltvId, xmltvDisplayName ->
                    channelMapping.byXmltvId[xmltvId.trim()] ?: xmltvDisplayName
                        ?.let(::normalizeEpgMatchKey)
                        ?.takeIf { it.isNotEmpty() }
                        ?.let(channelMapping.byNormalizedName::get)
                },
                batchSize = 200,
                maxProgrammesPerChannel = EPG_MAX_PROGRAMMES_PER_CHANNEL_INGEST,
                maxProgrammesTotal = EPG_MAX_PROGRAMMES_TOTAL_INGEST,
                channelMatcher = EpgChannelMatcher(
                    playlistId, channelMapping.byXmltvId, channelMapping.byNormalizedName,
                    channelMapping.variants.regionalIds, channelMapping.variants,
                ),
                onProgress = { progress ->
                    epgProgressCache[playlistId] = progress
                    onProgress?.invoke(
                        EpgRefreshProgress(
                            phase = EpgRefreshProgress.Phase.PARSING,
                            bytesRead = payload.download.bytesDownloaded,
                            totalBytes = payload.download.contentLength ?: payload.contentLength,
                            programmesParsed = progress.totalSeen,
                            programmesSaved = progress.kept,
                        ),
                    )
                },
            )
            // A large aggregate feed must not lose today's listings just because
            // the extended window hits the stored-row limit. Retry locally only,
            // with fresh matcher state and the same isolated staging generation.
            val ingestResult = parseWithEpgWindowFallback(
                windowEnd, Clock.System.now().toEpochMilliseconds(), EPG_MAX_PROGRAMMES_TOTAL_INGEST,
            ) { end ->
                if (owner != uid()) throw CancellationException("The active profile changed")
                parseFile(end)
            } ?: run {
                epgErrorCache[playlistId] = "EPG XML data could not be parsed."
                return false
            }

            val stats = ingestResult.stats
            println(
                "ChannelsEPG: matching stats playlistId=$playlistId epgChannels=${stats.channelsSeen} torveChannels=${channelMapping.allowedCanonicalKeys.size} matchedChannels=${stats.channelsMatched}",
            )
            if (stats.abortedByGlobalCap) {
                epgErrorCache[playlistId] = "EPG is too large to scan safely. Reduce provider EPG days."
                return false
            }
            if (stats.channelsSeen == 0 && stats.totalProgrammesSeen == 0) {
                epgErrorCache[playlistId] = "The EPG response did not contain XMLTV channel or programme data."
                return false
            }
            if (stats.programmesKept == 0) {
                epgErrorCache[playlistId] = "No programmes matched this playlist in the current time window. Check the guide source and channel IDs."
                return false
            }
            if (stats.totalProgrammesSeen > 0 && stats.channelsMatched == 0) {
                epgErrorCache[playlistId] = "EPG downloaded, but no channels matched. Check playlist tvg-id mappings."
                return false
            }

            onProgress?.invoke(
                EpgRefreshProgress(
                    phase = EpgRefreshProgress.Phase.MATCHING,
                    channelsParsed = stats.channelsSeen,
                    programmesParsed = stats.totalProgrammesSeen,
                    programmesSaved = stats.programmesKept,
                ),
            )
            onProgress?.invoke(
                EpgRefreshProgress(
                    phase = EpgRefreshProgress.Phase.SAVING,
                    channelsParsed = stats.channelsSeen,
                    programmesParsed = stats.totalProgrammesSeen,
                    programmesSaved = stats.programmesKept,
                ),
            )
            println(
                "TorvePerf: epg stages playlistId=$playlistId downloadMs=${payload.downloadMs} " +
                    "parseAndPersistenceMs=${parseStartedAt.elapsedNow().inWholeMilliseconds} persistenceMs=${stats.persistenceDurationMs} " +
                    "bytesDownloaded=${payload.download.bytesDownloaded} " +
                    "bytesParsed=${ingestResult.bytesParsed} gzipDetected=${ingestResult.isGzipDetected} " +
                    "decompressionReadMs=${ingestResult.decompressionAndReadDurationMs} programmesParsed=${stats.totalProgrammesSeen} " +
                    "programmeCount=${stats.programmesKept} completeMs=${refreshStartedAt.elapsedNow().inWholeMilliseconds}",
            )
            return true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (throwable: Throwable) {
            val detail = throwable.message ?: throwable::class.simpleName.orEmpty()
            epgErrorCache[playlistId] = when {
                throwable.isOutOfMemory() -> "EPG is too large for this device. Reduce provider EPG days."
                throwable is EpgStreamLimitException -> detail
                detail.contains("gzip", ignoreCase = true) || detail.contains("zip", ignoreCase = true) ->
                    "The EPG compression could not be decoded."
                detail.contains("xml", ignoreCase = true) || detail.contains("parse", ignoreCase = true) ->
                    "The EPG contains malformed XMLTV data."
                else -> "The EPG could not be saved. Try again."
            }
            println("ChannelsEPG: parse failed playlistId=$playlistId error=${DiagnosticsRedactor.redact(detail)}")
            return false
        } finally {
            GzipSupport.deleteTempFile(payload.download.tempFilePath)
        }
    }

    private fun redactEpgEndpoint(url: String): String = runCatching {
        val parsed = Url(url)
        "${parsed.protocol.name}://${parsed.host}/<redacted>"
    }.getOrDefault("<invalid>")

    private fun epgHttpErrorMessage(statusCode: Int): String = when (statusCode) {
        404 -> "EPG URL was not found (HTTP 404)."
        in 500..599 -> "EPG provider returned an error (HTTP $statusCode). Try again later."
        else -> "EPG request failed (HTTP $statusCode)."
    }

    private fun classifyEpgFailure(detail: String, isTimeout: Boolean): String = when {
        isTimeout -> "EPG download timed out. Check the EPG URL or try again."
        detail.contains("unknown host", ignoreCase = true) || detail.contains("resolve", ignoreCase = true) ->
            "The EPG server could not be reached. Check the URL and network connection."
        detail.contains("url", ignoreCase = true) -> "The EPG URL is invalid."
        detail.contains("redirect", ignoreCase = true) -> "The EPG redirect could not be resolved."
        else -> "The EPG download failed. Check the URL or try again."
    }

    private fun buildXtreamEpgUrl(server: String, username: String, password: String): String {
        val base = server.trim().trimEnd('/')
        val encodedUsername = username.encodeURLParameter()
        val encodedPassword = password.encodeURLParameter()
        return "$base/xmltv.php?username=$encodedUsername&password=$encodedPassword"
    }

    private fun shouldRetryEpgStatus(statusCode: Int): Boolean {
        return statusCode == 408 || statusCode == 429 || statusCode in 500..599
    }

    private fun epgRetryDelayMs(attempt: Int): Long {
        return when (attempt) {
            1 -> 1_500L
            2 -> 3_000L
            else -> 4_500L
        }
    }

    private fun Throwable.isOutOfMemory(): Boolean =
        toString().contains("OutOfMemory", ignoreCase = true)

    private fun resolveEpgWindowBounds(): Pair<Long, Long> {
        val hoursAhead = readWindowHoursPreference(
            key = PREF_EPG_WINDOW_HOURS_AHEAD,
            default = DEFAULT_EPG_WINDOW_HOURS_AHEAD,
            min = 1,
            max = DEFAULT_EPG_WINDOW_HOURS_AHEAD,
        )
        val hoursBehind = readWindowHoursPreference(
            key = PREF_EPG_WINDOW_HOURS_BEHIND,
            default = DEFAULT_EPG_WINDOW_HOURS_BEHIND,
            min = 0,
            max = MAX_EPG_WINDOW_HOURS_BEHIND,
        )
        val nowMs = Clock.System.now().toEpochMilliseconds()
        val start = nowMs - (hoursBehind * 60L * 60L * 1000L)
        val end = nowMs + (hoursAhead * 60L * 60L * 1000L)
        return start to end
    }

    private fun readWindowHoursPreference(
        key: String,
        default: Int,
        min: Int,
        max: Int,
    ): Int {
        val raw = database.torveQueries.getPreference(userId = uid(), key = key).executeAsOneOrNull()
        return raw?.toIntOrNull()?.coerceIn(min, max) ?: default
    }

    private fun epgLoadStatePrefKey(playlistId: String): String = "$PREF_EPG_LOAD_STATE_PREFIX$playlistId"

    private fun epgActiveGenerationPrefKey(playlistId: String): String = "$PREF_EPG_ACTIVE_GENERATION_PREFIX$playlistId"

    private fun channelActiveGenerationPrefKey(playlistId: String): String = "$PREF_CHANNEL_ACTIVE_GENERATION_PREFIX$playlistId"

    private fun channelLastSyncPrefKey(playlistId: String): String = "$PREF_CHANNEL_LAST_SYNC_PREFIX$playlistId"

    private fun channelStagedGenerationPrefKey(playlistId: String): String = "$PREF_CHANNEL_STAGED_GENERATION_PREFIX$playlistId"

    private fun channelSnapshotSignaturePrefKey(playlistId: String): String = "$PREF_CHANNEL_SNAPSHOT_SIGNATURE_PREFIX$playlistId"

    private fun setEpgLoadState(playlistId: String, state: String) {
        database.torveQueries.setPreference(user_id = uid(), key = epgLoadStatePrefKey(playlistId), value_ = state)
    }

    private fun getEpgLoadState(playlistId: String): String {
        return database.torveQueries.getPreference(userId = uid(), key = epgLoadStatePrefKey(playlistId))
            .executeAsOneOrNull()
            ?: EPG_STATE_IDLE
    }

    private fun getActiveEpgGeneration(playlistId: String): Long? {
        return database.torveQueries.getPreference(userId = uid(), key = epgActiveGenerationPrefKey(playlistId))
            .executeAsOneOrNull()
            ?.toLongOrNull()
    }

    private fun getActiveChannelGeneration(playlistId: String): Long? {
        return database.torveQueries.getPreference(userId = uid(), key = channelActiveGenerationPrefKey(playlistId))
            .executeAsOneOrNull()
            ?.toLongOrNull()
    }

    /** Deletes one small group and reports whether more may remain, so other database work can run in between. */
    private fun deleteGenerationStep(owner: String, playlistId: String, generationId: Long, keep: Boolean = false): Boolean =
        sqlDriver.execute(
            null,
            """DELETE FROM iptv_channel WHERE rowid IN (SELECT rowid FROM iptv_channel
                WHERE user_id = ? AND playlist_id = ? AND generation_id ${if (keep) "!=" else "="} ? LIMIT $CHANNEL_DELETE_STEP)""",
            3,
        ) {
            bindString(0, owner)
            bindString(1, playlistId)
            bindLong(2, generationId)
        }.value > 0L

    /**
     * Reads only see the active generation, so they never wait for an unfinished import to be removed.
     * A refresh removes it in small steps and checks again each time that it is still unfinished.
     */
    private fun repairChannelCatalogIfNeeded(playlistId: String, removeUnfinished: Boolean = false) {
        val owner = uid()
        val q = database.torveQueries
        if (!removeUnfinished) {
            val active = getActiveChannelGeneration(playlistId) ?: return
            if (q.getPreference(owner, channelKeyVersionPreference(playlistId)).executeAsOneOrNull() == active.toString()) return
            database.transaction {
                if (getActiveChannelGeneration(playlistId) == active) database.upgradeChannelKeys(owner, playlistId, active)
            }
            return
        }
        while (!removeUnfinishedStep(owner, playlistId)) Unit
    }

    private fun removeUnfinishedStep(owner: String, playlistId: String): Boolean {
        val q = database.torveQueries
        return database.transactionWithResult {
            val recovery = planChannelCatalogRecovery(
                activeGeneration = q.getPreference(owner, channelActiveGenerationPrefKey(playlistId)).executeAsOneOrNull()?.toLongOrNull(),
                stagedGeneration = q.getPreference(owner, channelStagedGenerationPrefKey(playlistId)).executeAsOneOrNull()?.toLongOrNull(),
                writeInProgress = activeCatalogWrites.value["$owner::$playlistId"] != null,
            )
            recovery.staleGenerationToDelete?.let { generationId ->
                if (deleteGenerationStep(owner, playlistId, generationId)) return@transactionWithResult false
                playlistCache.remove(playlistId, owner)
            }
            recovery.fallbackActiveGeneration?.let { database.upgradeChannelKeys(owner, playlistId, it) }
            if (recovery.clearStagedGeneration) q.deletePreference(owner, channelStagedGenerationPrefKey(playlistId))
            true
        }
    }

    private fun buildEpgChannelMapping(playlistId: String, hiddenChannelIds: Set<String> = emptySet()): EpgChannelMapping {
        val byXmltvId = mutableMapOf<String, String>()
        val byNormalizedName = mutableMapOf<String, String>()
        val ambiguousNormalizedNames = mutableSetOf<String>()
        val variants = EpgVariants()
        val allowedKeys = mutableSetOf<String>()
        var skippedHidden = 0

        fun addUniqueName(value: String?, canonical: String) {
            val normalized = normalizeEpgMatchKey(value)
            if (normalized.isEmpty() || normalized in ambiguousNormalizedNames) return
            val existing = byNormalizedName[normalized]
            if (existing == null) {
                byNormalizedName[normalized] = canonical
            } else if (existing != canonical) {
                byNormalizedName.remove(normalized)
                ambiguousNormalizedNames += normalized
            }
        }

        val generationId = getActiveChannelGeneration(playlistId) ?: return EpgChannelMapping(
            byXmltvId = emptyMap(),
            byNormalizedName = emptyMap(),
            allowedCanonicalKeys = emptySet(),
        )
        val channels = database.torveQueries
            .getEpgChannelMappingRowsForPlaylist(
                userId = uid(),
                playlistId = playlistId,
                generationId = generationId,
            )
            .executeAsList()
        channels.forEach { channel ->
            // Skip hidden channels — their EPG data won't be ingested.
            if (hiddenChannelIds.isNotEmpty() &&
                hiddenChannelIds.contains(channel.stable_id)
            ) {
                skippedHidden++
                return@forEach
            }

            val canonical = canonicalEpgChannelKey(
                playlistId = playlistId,
                tvgId = channel.tvg_id,
                name = channel.name,
            ) ?: return@forEach
            allowedKeys += canonical

            channel.tvg_id?.trim()?.takeIf { it.isNotEmpty() }?.let { tvgId ->
                if (tvgId !in byXmltvId) byXmltvId[tvgId] = canonical
            }
            addUniqueName(channel.tvg_name, canonical)
            addUniqueName(channel.name, canonical)
            variants.add(canonical, channel.name, channel.tvg_country, channel.group_title, channel.tvg_name)
        }

        if (skippedHidden > 0) {
            println("ChannelsEPG: buildEpgChannelMapping skippedHidden=$skippedHidden allowedKeys=${allowedKeys.size}")
        }

        return EpgChannelMapping(
            byXmltvId = byXmltvId,
            byNormalizedName = byNormalizedName,
            allowedCanonicalKeys = allowedKeys,
            variants = variants,
        )
    }

    private fun loadEpgFromDatabase(
        playlistId: String,
        generationId: Long,
        windowStartMs: Long,
        windowEndMs: Long,
        owner: String = uid(),
    ): EpgData {
        val startedAtMs = Clock.System.now().toEpochMilliseconds()
        val channelRows = database.torveQueries
            .getEpgChannelsForPlaylistGeneration(userId = owner, playlistId = playlistId, generationId = generationId)
            .executeAsList()
        val channelsByKey = LinkedHashMap<String, EpgChannel>(channelRows.size)
        channelRows.forEach { row ->
            val channelKey = row.epg_channel_key.trim()
            if (channelKey.isBlank()) return@forEach
            channelsByKey[channelKey] = EpgChannel(
                id = row.xmltv_channel_id?.trim()?.ifEmpty { channelKey } ?: channelKey,
                displayName = row.display_name,
                iconUrl = row.icon_url,
            )
        }

        val programmeRows = database.torveQueries
            .getEpgProgrammesForPlaylistWindowLimited(
                userId = owner,
                playlistId = playlistId,
                generationId = generationId,
                startTime = windowStartMs,
                endTime = windowEndMs,
                rowLimit = EPG_MAX_PROGRAMMES_TOTAL_IN_MEMORY.toLong(),
            )
            .executeAsList()
        val groupedMutable = LinkedHashMap<String, MutableList<EpgProgramme>>()
        val includedChannelKeys = LinkedHashSet<String>()

        var currentKey: String? = null
        var currentList: MutableList<EpgProgramme>? = null
        var skippedByPerChannelCap = 0
        var skippedByChannelCap = 0

        programmeRows.forEach { row ->
            val channelKey = row.epg_channel_key.trim()
            if (channelKey.isBlank()) return@forEach

            if (channelKey !in includedChannelKeys && includedChannelKeys.size >= EPG_MAX_CHANNELS_IN_MEMORY) {
                skippedByChannelCap++
                return@forEach
            }

            if (currentKey != channelKey) {
                currentKey = channelKey
                currentList = groupedMutable.getOrPut(channelKey) { mutableListOf() }
                includedChannelKeys += channelKey
            }
            val bucket = currentList ?: return@forEach
            if (bucket.size >= EPG_MAX_PROGRAMMES_PER_CHANNEL_IN_MEMORY) {
                skippedByPerChannelCap++
                return@forEach
            }

            val programme = EpgProgramme(
                channelId = channelKey,
                startTime = row.start_time,
                endTime = row.end_time,
                title = row.title,
                subTitle = row.sub_title,
                description = row.description,
                category = null,
                iconUrl = row.icon_url,
            )
            bucket += programme
        }

        // The global SQL limit can cut off the last schedule. Treat that one
        // as a cache miss so the guide reads the full indexed channel window.
        if (programmeRows.size == EPG_MAX_PROGRAMMES_TOTAL_IN_MEMORY) {
            groupedMutable.remove(programmeRows.last().epg_channel_key)
        }
        val programmesByKey = LinkedHashMap<String, List<EpgProgramme>>(groupedMutable.size)
        val programmes = ArrayList<EpgProgramme>(programmeRows.size)
        val schedulePrefix = xmltvSchedulePrefix(playlistId)
        val legacyKeys = channelRows.filter { it.channel_id == it.epg_channel_key }.mapTo(HashSet()) { it.epg_channel_key }
        groupedMutable.forEach { (key, value) ->
            if (!key.startsWith(schedulePrefix) || key in legacyKeys) {
                programmesByKey[key] = value
                programmes.addAll(value)
            }
        }
        for (row in channelRows) {
            val remaining = EPG_MAX_PROGRAMMES_TOTAL_IN_MEMORY - programmes.size
            if (remaining <= 0) break
            if (row.channel_id == row.epg_channel_key) continue
            val schedule = groupedMutable[row.channel_id] ?: continue
            if (schedule.size > remaining) continue
            val aliasProgrammes = schedule.map { it.copy(channelId = row.epg_channel_key) }
            programmesByKey[row.epg_channel_key] = aliasProgrammes
            programmes.addAll(aliasProgrammes)
        }

        val durationMs = Clock.System.now().toEpochMilliseconds() - startedAtMs
        debugLog(
            "ChannelsEPG: db load playlistId=$playlistId generation=$generationId channels=${channelsByKey.size} programmeRows=${programmeRows.size} groupedKeys=${programmesByKey.size} skippedByPerChannelCap=$skippedByPerChannelCap skippedByChannelCap=$skippedByChannelCap durationMs=$durationMs",
        )

        return EpgData(
            channels = channelsByKey,
            programmes = programmes,
            programmesByChannelKey = programmesByKey,
            generationId = generationId,
        )
    }

    private fun canonicalEpgChannelKey(
        playlistId: String,
        tvgId: String?,
        name: String,
    ): String? {
        val normalizedPlaylistId = playlistId.trim().ifEmpty { return null }
        tvgId?.trim()?.takeIf { it.isNotEmpty() }?.let { return "$normalizedPlaylistId::$it" }
        val normalizedName = normalizeEpgMatchKey(name)
        if (normalizedName.isEmpty()) return null
        return "$normalizedPlaylistId::$normalizedName"
    }

    private fun clearEpgGenerationRows(playlistId: String, generationId: Long, owner: String = uid()) {
        database.transaction {
            database.torveQueries.clearEpgProgrammesForPlaylistGeneration(userId = owner, playlistId = playlistId, generationId = generationId)
            database.torveQueries.clearEpgChannelsForPlaylistGeneration(userId = owner, playlistId = playlistId, generationId = generationId)
        }
    }

    private fun debugLog(message: String) {
        if (EPG_DEBUG_LOG_ENABLED) {
            println(message)
        }
    }

    private fun channelDebugLog(message: String) {
        if (CHANNEL_DEBUG_LOG_ENABLED) {
            println(message)
        }
    }
}

internal fun channelSnapshotSignature(channels: List<Channel>): String {
    var hash = -0x340d631b8c467531L
    fun mix(value: String?) {
        value.orEmpty().forEach { char ->
            hash = hash xor char.code.toLong()
            hash *= 0x100000001b3L
        }
        hash = hash xor 0xffL
        hash *= 0x100000001b3L
    }
    channels.forEachIndexed { index, channel ->
        mix(index.toString())
        mix(channel.name)
        mix(channel.url)
        mix(channel.tvgId)
        mix(channel.tvgName)
        mix(channel.tvgLogo)
        mix(channel.groupTitle)
        mix(channel.tvgLanguage)
        mix(channel.tvgCountry)
        mix(channel.tvgShift?.toString())
        mix(channel.channelNumber?.toString())
        mix(channel.duration.toString())
        mix(channel.catchupType)
        mix(channel.catchupDays?.toString())
        mix(channel.catchupSource)
        mix(channel.userAgent)
        channel.vlcOptions.forEach(::mix)
        channel.kodiProps.entries.sortedBy { it.key }.forEach { (key, value) ->
            mix(key)
            mix(value)
        }
        mix(channel.contentType.name)
    }
    return hash.toULong().toString(16)
}

internal class InFlightRefreshCoalescer {
    private val mutex = Mutex()
    private val inFlight = mutableMapOf<String, CompletableDeferred<Result<Unit>>>()

    suspend fun run(key: String, operation: suspend () -> Unit) {
        val (deferred, owner) = mutex.withLock {
            val existing = inFlight[key]
            if (existing != null) {
                existing to false
            } else {
                CompletableDeferred<Result<Unit>>().also { inFlight[key] = it } to true
            }
        }
        if (!owner) {
            deferred.await().getOrThrow()
            return
        }

        val result = runCatching { operation() }
        deferred.complete(result)
        mutex.withLock {
            if (inFlight[key] === deferred) inFlight.remove(key)
        }
        result.getOrThrow()
    }
}
