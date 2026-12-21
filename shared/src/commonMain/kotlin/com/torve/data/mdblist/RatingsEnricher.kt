package com.torve.data.mdblist

import com.torve.data.metadata.TmdbApiClient
import com.torve.data.ratings.OmdbClient
import com.torve.data.ratings.BackendRatingsApi
import com.torve.data.trakt.TraktClient
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaRatings
import com.torve.domain.model.MediaType
import com.torve.domain.model.extractImdbIdOrNull
import com.torve.domain.model.extractTmdbIdOrNull
import com.torve.domain.model.hasExternalRatingLookupIdentity
import com.torve.domain.model.needsExternalRatingEnrichment
import com.torve.domain.model.withSelectedImdbRating
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock
import kotlin.math.abs

class RatingsEnricher(
    private val api: MdbListApi,
    private val tmdbApi: TmdbApiClient,
    private val traktClient: TraktClient,
    private val cacheRepo: RatingsCacheRepository,
    private val omdbClient: OmdbClient,
    private val backendRatingsApi: BackendRatingsApi? = null,
    private val detailImdbApi: com.torve.data.ratings.CinemetaImdbRatingsApi? = null,
    private val installedImdbRating: (suspend (MediaItem) -> MediaRatings?)? = null,
    private val externalTitleRatings: (suspend (String, Boolean) -> MediaRatings?)? = null,
) {

    private val imdbCache = mutableMapOf<String, String?>()
    private val externalImdbMutex = Mutex()
    private val externalImdbCache = linkedMapOf<Pair<MediaType, String>, Pair<Long, MediaRatings?>>()

    private suspend fun ratingImdbId(item: MediaItem, tmdbId: Int?): String? =
        item.imdbId?.extractImdbIdOrNull() ?: item.id.extractImdbIdOrNull()
        ?: tmdbId?.let { resolveImdbIdForTmdb(item.type, it) }

    private suspend fun externalScores(type: MediaType, imdbId: String): MediaRatings? {
        val provider = externalTitleRatings ?: return null
        val key = type to imdbId
        return externalImdbMutex.withLock {
            val now = Clock.System.now().toEpochMilliseconds()
            externalImdbCache[key]?.takeIf { it.first > now }?.let { return@withLock it.second }
            val rating = kotlinx.coroutines.withTimeoutOrNull(3_000) {
                try { provider(imdbId, type == MediaType.SERIES) }
                catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) { null }
            }
            externalImdbCache[key] = (now + if (rating == null) 60_000 else 3_600_000) to rating
            if (externalImdbCache.size > 256) externalImdbCache.remove(externalImdbCache.keys.first())
            rating
        }
    }

    private suspend fun currentImdbRating(item: MediaItem, imdbId: String, allowUnverifiedFallback: Boolean = true): MediaRatings? {
        val identified = item.copy(imdbId = imdbId)
        val installed = try { installedImdbRating?.invoke(identified) }
        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) { null }
        if (installed != null) return installed
        val external = externalScores(item.type, imdbId)
        if (external?.imdbScore != null && (external.imdbVotes ?: 0) >= (item.ratings?.imdbVotes ?: 0)) return external
        val fallback = detailImdbApi?.fetch(imdbId, item.type) ?: return null
        // A score-only mirror can fill a missing badge, but it has no vote
        // evidence that would justify replacing a score already on screen.
        if (!allowUnverifiedFallback && item.ratings?.imdbScore != null) return null
        if (externalTitleRatings != null && item.ratings?.imdbScore != null &&
            (fallback.votes ?: 0) <= (item.ratings.imdbVotes ?: 0)) return null
        return MediaRatings(imdbScore = fallback.score, imdbVotes = fallback.votes)
    }

    private suspend fun nativeBackendRatings(items: List<MediaItem>, refresh: Boolean = false): List<MediaItem> {
        val missing = items.filter { refresh || it.ratings?.imdbScore == null || it.ratings?.imdbVotes == null }
        val rows = try {
            tmdbApi.getBackendRatings(missing)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        val byIdentity = rows.associateBy { "${it.mediaType}:${it.id}" }
        val byImdb = rows.filter { it.imdbId != null }.associateBy { "${it.mediaType}:${it.imdbId}" }
        return items.map { item ->
            val id = item.tmdbId ?: item.id.extractTmdbIdOrNull()
            val type = if (item.type == MediaType.SERIES) "tv" else "movie"
            val imdb = item.imdbId?.extractImdbIdOrNull() ?: item.id.extractImdbIdOrNull()
            val remote = id?.let { byIdentity["$type:$it"] } ?: imdb?.let { byImdb["$type:$it"] }
            val enriched = if (remote == null) item else item.copy(
                tmdbId = item.tmdbId ?: remote.id,
                imdbId = remote.imdbId ?: item.imdbId,
                ratings = mergeFreshRatings(item.ratings, remote.ratings),
            )
            val resolvedId = enriched.tmdbId ?: id
            if (remote != null && resolvedId != null && enriched.ratings != null) {
                cacheRepo.put("${item.type.name}:$resolvedId", enriched.ratings)
            }
            enriched
        }
    }
    private val imdbCacheMutex = Mutex()
    private val primaryAttempts = mutableMapOf<String, Long>()
    private val primaryAttemptsMutex = Mutex()

    // Class-level (not per-call) so all concurrent enrichList invocations
    // across the app share the same budget. A per-call semaphore let every
    // rail spin up 6 requests independently — 10 rails = 60 in-flight =
    // instant MDBList 429 and UI jank from the flood of state updates.
    private val globalSemaphore = Semaphore(MAX_CONCURRENT_ENRICH)

    /**
     * When MDBList returns 429 we back off for a cooldown window rather than sticking
     * the flag for the whole session — a rate limit on one rail shouldn't wipe ratings
     * off every later rail.
     */
    private var rateLimitExpiresAt: Long = 0L

    private var loggedMdbListDisabled = false

    val rateLimited: Boolean
        get() = Clock.System.now().toEpochMilliseconds() < rateLimitExpiresAt

    /**
     * Milliseconds until the MDBList rate-limit cooldown expires. Zero if
     * not currently rate-limited. Callers use this to pace a retry sweep
     * after a storm of enrichment calls hit 429.
     */
    fun rateLimitRemainingMs(): Long {
        val now = Clock.System.now().toEpochMilliseconds()
        val remaining = rateLimitExpiresAt - now
        return if (remaining > 0) remaining else 0L
    }

    private fun markRateLimited() {
        rateLimitExpiresAt = Clock.System.now().toEpochMilliseconds() + RATE_LIMIT_COOLDOWN_MS
    }

    companion object {
        private const val RATE_LIMIT_COOLDOWN_MS = 60_000L
        // Cap concurrent network fan-out per rail. OMDB allows 1000/day on
        // the free tier and MDBList has its own per-minute window — 6 in
        // flight gives ~3-4× the throughput of sequential without piling
        // up requests fast enough to trigger immediate rate-limits.
        private const val MAX_CONCURRENT_ENRICH = 6
    }

    /**
     * Enriches a single MediaItem with ratings from all available tiers:
     *
     * Tier 0: Persistent SQLite cache (30 days) — return immediately if fresh
     * Tier 1: TMDB baseline — always available from item.rating
     * Tier 2: OMDB (if key configured) — IMDb, RT, Metacritic in one call
     * Tier 3: MDBList (if key configured) — full suite: all sources
     * Tier 4: Trakt public API (free, always available) — fallback
     *
     * All fetched ratings are merged and cached for 30 days.
     */
    suspend fun enrichSingle(
        item: MediaItem,
        apiKey: String,
        requirePrimaryProviders: Boolean = true,
        forceRefresh: Boolean = false,
    ): MediaItem {
        if (com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly) return item
        if (tmdbApi.usesTorveBackend) return nativeBackendRatings(listOf(item), refresh = forceRefresh).first()
        // Addon catalog items (Trending, Latest Releases, Popular, Language,
        // Year, …) arrive with namespaced ids like "tmdb:1523145" or "tt0111161"
        // while `tmdbId` / `imdbId` are left unset. Without recovering those,
        // cache lookup, OMDB, MDBList and Trakt all bail → the card renders
        // with zero rating pills.
        val tmdbId = item.tmdbId ?: item.id.extractTmdbIdOrNull()
        var trustedExisting = item.ratings?.withoutLegacyTraktImdbFallback()

        // Extract IMDB ID from item fields first (no network). Used as cache key
        // fallback when tmdbId is null (e.g. Stremio items arriving as "tt0403358").
        val quickImdbId = item.imdbId?.takeIf { it.startsWith("tt") }
            ?: item.id.extractImdbIdOrNull()

        // 1. Build cache key — prefer TMDB ID, fall back to IMDB ID so items that
        // arrive without a tmdbId still hit/populate the cache.
        val cacheKey = tmdbId?.let { "${item.type.name}:$it" }
            ?: quickImdbId?.let { "${item.type.name}:$it" }
        val attemptKey = "$cacheKey:${apiKey.hashCode()}:${omdbClient.isConfigured()}"
        val primaryCheckedRecently = primaryAttemptsMutex.withLock {
            primaryAttempts[attemptKey]?.let { Clock.System.now().toEpochMilliseconds() - it < 600_000L } == true
        }

        // 2. Check persistent SQLite cache — fresh (< 30 days)? return cached ratings
        cacheKey?.let {
            val cached = cacheRepo.getCached(it)
            if (cached != null) {
                val trustedCached = cached.withoutLegacyTraktImdbFallback()
                trustedExisting = mergeRatings(trustedExisting, trustedCached)
                if (
                    !forceRefresh && trustedCached.imdbScore != null &&
                    trustedCached.imdbVotes != null &&
                    (!requirePrimaryProviders || trustedCached.rottenTomatoesScore != null || primaryCheckedRecently)
                ) {
                    return item.copy(
                        tmdbId = tmdbId,
                        ratings = trustedExisting,
                    )
                }
            }
        }

        // Resolve IMDb ID — use the quick one already extracted, or look it up via TMDB
        val imdbId = quickImdbId
            ?: tmdbId?.let { resolveImdbIdForTmdb(item.type, it) }

        // Accumulate ratings from all tiers
        var accumulated = mergeRatings(
            trustedExisting,
            MediaRatings(tmdbScore = item.rating?.toFloat()),
        )

        // 3. Tier 2: OMDB — IMDb + RT + Metacritic (free key, 1000 calls/day)
        if (imdbId != null) {
            val omdbRatings = try {
                omdbClient.fetchRatings(imdbId)
            } catch (_: Exception) {
                null
            }
            if (omdbRatings != null) {
                accumulated = mergeFreshRatings(accumulated, omdbRatings)
            }
        }

        // 4. Tier 3: MDBList — full suite (if apiKey valid + not rate-limited)
        var mdbSucceeded = false
        // Track whether MDBList was skipped/dropped *because of* rate limiting
        // (vs. simply returning null for a title it doesn't know). Rate-
        // limited skips mean "try again later" — we must NOT cache the
        // OMDB-only partial result, otherwise the 30-day TTL pins the item
        // to incomplete data long past MDBList's cooldown.
        var mdbRateLimitSkipped = false
        var resolvedImdbId: String? = imdbId
        if (!apiKey.isUsableMdbListApiKey()) {
            logMdbListDisabled()
        } else {
            if (rateLimited) {
                mdbRateLimitSkipped = true
            }
            val mdbRatings = if (!rateLimited) try {
                when {
                    tmdbId != null && item.type == MediaType.MOVIE -> api.getRatingsByTmdbMovie(tmdbId, apiKey)
                    tmdbId != null && item.type == MediaType.SERIES -> api.getRatingsByTmdbShow(tmdbId, apiKey)
                    imdbId != null -> api.getRatings(imdbId, apiKey)
                    else -> null
                }
            } catch (e: MdbListApi.RateLimitException) {
                markRateLimited()
                mdbRateLimitSkipped = true
                null
            } catch (_: Exception) {
                null
            } else null

            if (mdbRatings != null) {
                val mdbMediaRatings = MediaRatings(
                    imdbScore = mdbRatings.ratings.find { it.source == "imdb" }?.value,
                    imdbVotes = mdbRatings.ratings.find { it.source == "imdb" }?.votes,
                    rottenTomatoesScore = mdbRatings.ratings.find { it.source == "tomatoes" }?.value?.toInt(),
                    rtAudienceScore = mdbRatings.ratings.find { it.source == "tomatoesaudience" }?.value?.toInt(),
                    tmdbScore = mdbRatings.ratings.find { it.source == "tmdb" }?.value,
                    metacriticScore = mdbRatings.ratings.find { it.source == "metacritic" }?.value?.toInt(),
                    letterboxdScore = mdbRatings.ratings.find { it.source == "letterboxd" }?.value,
                    traktScore = mdbRatings.ratings.find { it.source == "trakt" }?.value,
                    mdblistScore = mdbRatings.ratings.find { it.source == "mdblist" }?.score,
                    malScore = mdbRatings.ratings.find { it.source == "mal" }?.value,
                )
                accumulated = mergeFreshRatings(accumulated, mdbMediaRatings)
                resolvedImdbId = mdbRatings.imdbId ?: imdbId
                mdbSucceeded = true
            }
        }

        // 5. Tier 4: Trakt public API (free, always available)
        // Fire whenever we don't already have a Trakt score, even if MDBList
        // succeeded — MDBList's response leaves `trakt` null for plenty of
        // titles (especially newer/less-tracked ones) and we don't want that
        // pill to stay blank when Trakt itself has the data. Also serves as
        // the IMDB fallback when neither OMDB nor MDBList yielded one.
        if (resolvedImdbId != null && accumulated.traktScore == null) {
            val traktRating = try {
                when (item.type) {
                    MediaType.MOVIE -> traktClient.getMoviePublicRating(resolvedImdbId)
                    MediaType.SERIES -> traktClient.getShowPublicRating(resolvedImdbId)
                }
            } catch (_: Exception) {
                null
            }
            if (traktRating != null && traktRating.rating > 0f) {
                accumulated = mergeRatings(accumulated, MediaRatings(
                    traktScore = traktRating.rating * 10f, // Trakt 0-10 → percentage
                    // Trakt ratings are user-voted on an IMDB-aligned 0-10 scale.
                    // Use it as the IMDB-pill fallback when neither OMDB nor
                    // MDBList provided one.
                ))
            }
        }

        // 6. Cache and return.
        // Cache when we got *any* non-TMDB signal (OMDB, MDBList, or Trakt).
        // Skip caching when we have only the TMDB baseline — caching would
        // pin the card to TMDB-only for the 30-day TTL and block a later
        // MDBList/OMDB hit (e.g. once an unreleased title goes live).
        val hasFreshSignal = accumulated.imdbScore != null ||
            accumulated.rottenTomatoesScore != null ||
            accumulated.metacriticScore != null ||
            accumulated.rtAudienceScore != null ||
            accumulated.letterboxdScore != null ||
            accumulated.traktScore != null ||
            accumulated.mdblistScore != null ||
            accumulated.malScore != null
        // Only cache when MDBList completed (full data set) OR we explicitly
        // have OMDB-tier data. Trakt-only is fragile for unreleased titles
        // so we keep it transient — same rule as before.
        //
        // CRITICAL: skip caching if MDBList was rate-limited during this call.
        // Caching the OMDB-only partial pins the item to incomplete data for
        // the 30-day TTL — the retry pass in the viewmodel waits out the
        // cooldown and re-runs; if we cached, that retry is a no-op.
        val hasOmdbData = accumulated.rottenTomatoesScore != null ||
            accumulated.metacriticScore != null
        if (hasFreshSignal && (mdbSucceeded || hasOmdbData) && !mdbRateLimitSkipped) {
            cacheKey?.let { cacheRepo.put(it, accumulated) }
        }
        if (!mdbRateLimitSkipped && (mdbSucceeded || hasOmdbData)) primaryAttemptsMutex.withLock {
            if (primaryAttempts.size >= 2048) primaryAttempts.clear()
            primaryAttempts[attemptKey] = Clock.System.now().toEpochMilliseconds()
        }
        return item.copy(
            tmdbId = tmdbId,
            imdbId = resolvedImdbId ?: item.imdbId,
            ratings = accumulated,
        )
    }

    /** Refresh only the settled focused title, even when its saved ratings are complete.
     * Uses the same bounded, hour-cached IMDb lookup as Detail, without a rail-wide fan-out. */
    suspend fun refreshImdb(item: MediaItem): MediaItem? = withContext(Dispatchers.Default) {
        if (com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly) return@withContext item
        val tmdbId = item.tmdbId ?: item.id.extractTmdbIdOrNull()
        if (tmdbApi.usesTorveBackend) {
            val native = nativeBackendRatings(listOf(item), refresh = true).first()
            val installed = installedImdbRating?.invoke(native)
            val best = if (installed == null) native else native.withSelectedImdbRating(native.copy(ratings = installed))
            return@withContext if (installed == null && (item.ratings?.imdbVotes ?: 0) > (native.ratings?.imdbVotes ?: 0)) {
                best.withSelectedImdbRating(item)
            } else best
        }
        val imdbId = ratingImdbId(item, tmdbId) ?: return@withContext null
        val current = currentImdbRating(item, imdbId) ?: return@withContext null
        val identified = item.copy(tmdbId = tmdbId, imdbId = imdbId)
        val result = identified.withSelectedImdbRating(identified.copy(ratings = current))
        val cacheKey = "${item.type.name}:${tmdbId ?: imdbId}"
        cacheRepo.put(cacheKey, result.ratings!!)
        result
    }

    /** Refresh the opened title independently of the background catalogue providers. */
    suspend fun enrichDetail(
        item: MediaItem,
        apiKey: String,
        onUpdate: ((MediaItem) -> Unit)? = null,
        selection: MediaItem? = null,
    ): MediaItem = withContext(Dispatchers.Default) {
        if (com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly) return@withContext item
        if (tmdbApi.usesTorveBackend) {
            val result = refreshImdb(item.withSelectedImdbRating(selection)) ?: item
            onUpdate?.invoke(result)
            return@withContext result
        }
        coroutineScope {
            val hydrated = hydrateFromCache(item).withSelectedImdbRating(selection)
            val tmdbId = item.tmdbId ?: item.id.extractTmdbIdOrNull()
            val key = tmdbId?.let { "${item.type.name}:$it" }
            val providers = async {
                val backend = backendRatingsApi?.fetch(listOf(item))
                val remote = key?.let { backend?.ratings?.get(it) }
                val enriched = if (remote == null) hydrated else
                    hydrated.copy(ratings = mergeFreshRatings(hydrated.ratings, remote))
                if (remote != null) key?.let { cacheRepo.put(it, enriched.ratings!!) }
                if (apiKey.isUsableMdbListApiKey() || omdbClient.isConfigured()) {
                    enrichSingle(enriched, apiKey, forceRefresh = true)
                } else enriched
            }
            // Provider responses can themselves be stale. Refresh IMDb independently,
            // even with configured OMDb/MDBList or a newly fetched backend response.
            val imdbId = ratingImdbId(hydrated, tmdbId)
            val current = imdbId?.let { currentImdbRating(hydrated, it, allowUnverifiedFallback = selection == null) }
            // Reuse the extended response, including when a metadata extension supplied IMDb.
            val critics = current?.rottenTomatoesScore ?: if (imdbId != null && hydrated.ratings?.rottenTomatoesScore == null)
                externalScores(item.type, imdbId)?.rottenTomatoesScore else null
            fun withTitleScores(value: MediaItem): MediaItem {
                val identified = value.copy(imdbId = imdbId ?: value.imdbId)
                val rated = if (current == null) identified else
                    identified.withSelectedImdbRating(identified.copy(ratings = current))
                if (critics == null || rated.ratings?.rottenTomatoesScore != null) return rated
                return rated.copy(ratings = (rated.ratings ?: MediaRatings()).copy(rottenTomatoesScore = critics))
            }
            if (current != null || critics != null) onUpdate?.invoke(withTitleScores(hydrated))
            // Reapply after slower providers finish so their older IMDb value cannot
            // undo the early update. Other rating sources retain their own values.
            val result = withTitleScores(providers.await().withSelectedImdbRating(selection))
            val cacheKey = key ?: imdbId?.let { "${item.type.name}:$it" }
            if (current != null || critics != null) result.ratings?.let { ratings -> cacheKey?.let { cacheRepo.put(it, ratings) } }
            result
        }
    }

    /** Episode data is independent of the series cache, including specials and alternate seasons. */
    suspend fun episodeRatings(showImdbId: String, season: Int, episode: Int): MediaRatings? = withContext(Dispatchers.Default) {
        if (com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly || tmdbApi.usesTorveBackend ||
            showImdbId.extractImdbIdOrNull() != showImdbId || season < 0 || episode < 1) return@withContext null
        suspend fun lookup(block: suspend () -> MediaRatings?) = kotlinx.coroutines.withTimeoutOrNull(4_000) {
            try { block() }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { null }
        }
        val scores = lookup { traktClient.getExternalEpisodeRatings(showImdbId, season, episode) }
        if (scores?.imdbScore != null && scores.rottenTomatoesScore != null) return@withContext scores
        val extra = lookup { omdbClient.fetchEpisodeRatings(showImdbId, season, episode) } ?: return@withContext scores
        if (scores == null) extra else scores.copy(
            imdbScore = scores.imdbScore ?: extra.imdbScore,
            imdbVotes = if (scores.imdbScore == null) extra.imdbVotes else scores.imdbVotes,
            rottenTomatoesScore = scores.rottenTomatoesScore ?: extra.rottenTomatoesScore,
        )
    }

    suspend fun enrichList(
        items: List<MediaItem>,
        apiKey: String,
        requirePrimaryProviders: Boolean = true,
    ): List<MediaItem> = withContext(Dispatchers.Default) {
        if (com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly) return@withContext items
        if (items.isEmpty()) return@withContext items
        if (tmdbApi.usesTorveBackend) return@withContext nativeBackendRatings(items)
        val backend = backendRatingsApi?.fetch(items)
        var hydrated = hydrateListFromCache(items)
        if (backend != null && backend.ratings.isNotEmpty()) {
            val saved = cacheRepo.getCachedBatch(backend.ratings.keys)
            backend.ratings.forEach { (key, remote) ->
                val merged = mergeFreshRatings(saved[key], remote)
                if (merged != saved[key]) cacheRepo.put(key, merged)
            }
            hydrated = hydrated.map { item ->
                val tmdbId = item.tmdbId ?: item.id.extractTmdbIdOrNull()
                val cacheKey = tmdbId?.let { "${item.type.name}:$it" }
                val remote = cacheKey?.let(backend.ratings::get)
                if (remote == null) item else item.copy(ratings = mergeFreshRatings(item.ratings, remote))
            }
        }

        // Preserve the backend's role as the fan-out boundary. When it is
        // reachable but has no result, only continue locally when this account
        // actually configured OMDb or MDBList. Otherwise every Home/Search
        // batch would perform TMDB/Trakt fallback calls that cannot produce the
        // requested IMDb + Rotten Tomatoes pair.
        val hasConfiguredLocalProvider =
            apiKey.isUsableMdbListApiKey() || omdbClient.isConfigured()
        if (!hasConfiguredLocalProvider && (requirePrimaryProviders || backend?.reachable == true)) {
            return@withContext hydrated
        }

        // A reachable backend is transport evidence, not proof that a rating
        // provider was configured or returned every requested title. Production
        // can legitimately return an empty/partial batch (for example when the
        // operator keys are absent). Continue through the existing account/local
        // provider chain only for unresolved items instead of pinning Search to
        // the TMDB fallback forever.
        if (hydrated.none { it.needsRatingLookup(requirePrimaryProviders) }) {
            return@withContext hydrated
        }

        coroutineScope {
            hydrated.map { item ->
                async {
                    if (!item.needsRatingLookup(requirePrimaryProviders)) {
                        item
                    } else {
                        globalSemaphore.withPermit {
                            runCatching {
                                enrichSingle(
                                    item = item,
                                    apiKey = apiKey,
                                    requirePrimaryProviders = requirePrimaryProviders,
                                )
                            }.getOrDefault(item)
                        }
                    }
                }
            }.awaitAll()
        }
    }

    /** Fill missing IMDb scores for a settled, visible batch; reuse saved scores first. */
    suspend fun enrichVisibleImdbList(items: List<MediaItem>): List<MediaItem> = withContext(Dispatchers.Default) {
        if (com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly) return@withContext items
        val hydrated = hydrateListFromCache(items)
        if (detailImdbApi == null && installedImdbRating == null && externalTitleRatings == null) return@withContext hydrated
        coroutineScope {
            hydrated.map { item -> async {
                if (item.ratings?.imdbScore?.let { it.isFinite() && it > 0f && it <= 10f } == true) return@async item
                globalSemaphore.withPermit {
                    val tmdbId = item.tmdbId ?: item.id.extractTmdbIdOrNull()
                    val imdbId = ratingImdbId(item, tmdbId) ?: return@withPermit item
                    val current = currentImdbRating(item, imdbId) ?: return@withPermit item
                    val identified = item.copy(tmdbId = tmdbId, imdbId = imdbId)
                    val result = identified.withSelectedImdbRating(identified.copy(ratings = current))
                    cacheRepo.put("${item.type.name}:${tmdbId ?: imdbId}", result.ratings!!)
                    result
                }
            } }.awaitAll()
        }
    }

    /** Library filters share the poster's IMDb cache/providers, without loading title details. */
    suspend fun enrichLibraryImdbList(items: List<MediaItem>, apiKey: String): List<MediaItem> {
        if (items.isEmpty()) return items
        val cached = hydrateListFromCache(items)
        val primary = enrichImdbList(cached, apiKey)
        val unresolved = primary.filter { it.ratings?.imdbScore == null }
        val backend = if (unresolved.isEmpty() || tmdbApi.usesTorveBackend) emptyList()
            else enrichList(unresolved, apiKey, requirePrimaryProviders = false)
        val byId = backend.associateBy { it.type to it.id }
        return enrichVisibleImdbList(primary.map { byId[it.type to it.id] ?: it })
    }

    /** Fetch only the IMDb fields needed by search filters. */
    suspend fun enrichImdbList(items: List<MediaItem>, apiKey: String): List<MediaItem> = withContext(Dispatchers.Default) {
        if (com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly) return@withContext items
        if (tmdbApi.usesTorveBackend) return@withContext nativeBackendRatings(items)
        if (items.isEmpty()) return@withContext items
        coroutineScope {
            items.map { item ->
                async {
                    globalSemaphore.withPermit {
                        val hydrated = runCatching { hydrateFromCache(item) }.getOrDefault(item)
                        val cached = hydrated.ratings
                        if (cached?.imdbScore != null && cached.imdbVotes != null) {
                            return@withPermit hydrated
                        }
                        if (!apiKey.isUsableMdbListApiKey() || rateLimited) {
                            return@withPermit hydrated
                        }

                        val tmdbId = hydrated.tmdbId ?: hydrated.id.extractTmdbIdOrNull()
                            ?: return@withPermit hydrated
                        val response = try {
                            when (hydrated.type) {
                                MediaType.MOVIE -> api.getRatingsByTmdbMovie(tmdbId, apiKey)
                                MediaType.SERIES -> api.getRatingsByTmdbShow(tmdbId, apiKey)
                            }
                        } catch (_: MdbListApi.RateLimitException) {
                            markRateLimited()
                            null
                        } catch (_: Exception) {
                            null
                        } ?: return@withPermit hydrated

                        val imdb = response.ratings.find { it.source == "imdb" }
                            ?: return@withPermit hydrated
                        val merged = mergeFreshRatings(
                            cached,
                            MediaRatings(
                                imdbScore = imdb.value,
                                imdbVotes = imdb.votes,
                                tmdbScore = response.ratings.find { it.source == "tmdb" }?.value,
                            ),
                        )
                        cacheRepo.put("${hydrated.type.name}:$tmdbId", merged)
                        hydrated.copy(
                            tmdbId = tmdbId,
                            imdbId = response.imdbId ?: hydrated.imdbId,
                            ratings = merged,
                        )
                    }
                }
            }.awaitAll()
        }
    }

    /**
     * Restores persisted ratings without doing network work.
     * This is used when screens rebuild content after navigation or refresh.
     *
     * Addon items arrive with namespaced ids ("tmdb:1523145") and a null
     * tmdbId field — pull the id out so hydration still finds the cached
     * entry. Without this, pills briefly vanish on reload for every addon
     * rail until refreshRatings catches up seconds later.
     */
    fun hydrateFromCache(item: MediaItem): MediaItem {
        if (com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly) return item
        val cached = hydrationKey(item)?.let(cacheRepo::getCached) ?: return item
        return withCachedRatings(item, cached)
    }

    private fun hydrationKey(item: MediaItem): String? {
        val tmdbId = item.tmdbId ?: item.id.extractTmdbIdOrNull()
        val imdbId = item.imdbId?.takeIf { it.startsWith("tt") } ?: item.id.extractImdbIdOrNull()
        return tmdbId?.let { "${item.type.name}:$it" }
            ?: imdbId?.let { "${item.type.name}:$it" }
    }

    private fun withCachedRatings(item: MediaItem, cached: MediaRatings): MediaItem {
        val tmdbId = item.tmdbId ?: item.id.extractTmdbIdOrNull()
        val ratings = mergeRatings(item.ratings?.withoutLegacyTraktImdbFallback(), cached.withoutLegacyTraktImdbFallback())
        return if (tmdbId == item.tmdbId && ratings == item.ratings) item
        else item.copy(tmdbId = tmdbId, ratings = ratings)
    }

    fun hydrateListFromCache(items: List<MediaItem>): List<MediaItem> {
        if (items.isEmpty() || com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly) return items
        val keys = items.map(::hydrationKey)
        val saved = cacheRepo.getCachedBatch(keys.filterNotNull())
        if (saved.isEmpty()) return items
        return items.mapIndexed { index, item ->
            keys[index]?.let(saved::get)?.let { withCachedRatings(item, it) } ?: item
        }
    }

    fun clearPersistentCache() {
        cacheRepo.clearAll()
    }

    fun clearExpiredCache() {
        cacheRepo.deleteStale()
    }

    /** Check if an item has any cached ratings (for background enrichment scheduling). */
    fun hasCachedRatings(item: MediaItem): Boolean {
        if (com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly) return true
        val tmdbId = item.tmdbId ?: return false
        val cacheKey = "${item.type.name}:$tmdbId"
        return cacheRepo.getCached(cacheKey) != null
    }

    private suspend fun resolveImdbIdForTmdb(type: MediaType, tmdbId: Int): String? {
        val cacheKey = "${type.name}:$tmdbId"
        imdbCacheMutex.withLock {
            if (imdbCache.containsKey(cacheKey)) return imdbCache[cacheKey]
        }

        val imdbId = try {
            when (type) {
                MediaType.MOVIE -> {
                    tmdbApi.getMovieExternalIds(tmdbId).imdbId
                        ?: tmdbApi.getMovieDetail(tmdbId).imdbId
                }
                MediaType.SERIES -> {
                    tmdbApi.getTvExternalIds(tmdbId).imdbId
                        ?: tmdbApi.getTvDetail(tmdbId).externalIds?.imdbId
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (imdbId != null) imdbCacheMutex.withLock { imdbCache[cacheKey] = imdbId }
        return imdbId
    }

    /** A successful provider response replaces older values; omitted fields retain their fallback. */
    private fun mergeFreshRatings(existing: MediaRatings?, fresh: MediaRatings): MediaRatings =
        mergeRatings(fresh, existing ?: MediaRatings())

    private fun mergeRatings(existing: MediaRatings?, fresh: MediaRatings): MediaRatings {
        if (existing == null) return fresh
        return MediaRatings(
            imdbScore = existing.imdbScore ?: fresh.imdbScore,
            imdbVotes = existing.imdbVotes ?: fresh.imdbVotes,
            rottenTomatoesScore = existing.rottenTomatoesScore ?: fresh.rottenTomatoesScore,
            rtAudienceScore = existing.rtAudienceScore ?: fresh.rtAudienceScore,
            tmdbScore = existing.tmdbScore ?: fresh.tmdbScore,
            metacriticScore = existing.metacriticScore ?: fresh.metacriticScore,
            letterboxdScore = existing.letterboxdScore ?: fresh.letterboxdScore,
            traktScore = existing.traktScore ?: fresh.traktScore,
            mdblistScore = existing.mdblistScore ?: fresh.mdblistScore,
            malScore = existing.malScore ?: fresh.malScore,
        )
    }

    private fun String.isUsableMdbListApiKey(): Boolean =
        isNotBlank() &&
            this != MdbListApi.DEFAULT_API_KEY &&
            !contains("INSERT", ignoreCase = true)

    private fun MediaItem.needsRatingLookup(requirePrimaryProviders: Boolean): Boolean =
        needsExternalRatingEnrichment() ||
            (
                requirePrimaryProviders &&
                    hasExternalRatingLookupIdentity() &&
                    (ratings?.imdbScore == null || ratings?.rottenTomatoesScore == null)
                )

    private fun logMdbListDisabled() {
        if (loggedMdbListDisabled) return
        loggedMdbListDisabled = true
        println("TORVE_RATINGS: MDBList disabled; configure MDBLIST_API_KEY to enable MDBList aggregate, RT audience, Letterboxd, MAL, and related provider ratings.")
    }
}

internal fun MediaRatings.withoutLegacyTraktImdbFallback(): MediaRatings {
    val imdb = imdbScore ?: return this
    val trakt = traktScore ?: return this
    val isLegacyFallback = imdbVotes == null && abs(imdb - (trakt / 10f)) < 0.0001f
    return if (isLegacyFallback) copy(imdbScore = null) else this
}
