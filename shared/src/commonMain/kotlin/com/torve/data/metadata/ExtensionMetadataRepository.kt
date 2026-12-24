package com.torve.data.metadata

import com.torve.data.addon.*
import com.torve.domain.model.*
import com.torve.domain.player.MediaIdentityFactory
import com.torve.domain.repository.*
import com.torve.presentation.apple.AppleCatalogueDetail
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.Clock

data class ExtensionGenreCatalogue(val id: String, val name: String)

/** No provider, credentials, public catalogue or enrichment fallback is built into this repository. */
class ExtensionMetadataRepository(
    private val addons: AddonRepository,
    private val client: StremioAddonClient,
    private val owner: () -> String,
    private val language: () -> String,
    private val personalTmdbImdbId: (suspend (MediaItem) -> String?)? = null,
    private val personalImdbRating: (suspend (String, MediaType) -> MediaRatings?)? = null,
) : MetadataRepository, ProgressivePersonCredits {
    private data class Entry(val item: MediaItem, val at: Long)
    private val cache = linkedMapOf<String, Entry>()
    private val identityCache = linkedMapOf<String, Entry>()
    private val lock = Mutex()
    // One title shares one bounded request. Network work never owns the cache lock,
    // so a slow extension cannot stall another page or an already cached title.
    private val requests = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val inFlight = mutableMapOf<String, Deferred<MediaItem?>>()
    private data class RatingEntry(val ratings: MediaRatings?, val at: Long)
    private val ratingCache = linkedMapOf<String, RatingEntry>()
    private val ratingRequests = mutableMapOf<String, Deferred<MediaRatings?>>()
    private data class PersonEntry(val person: CastMember, val source: String?, val scope: String)
    private val people = linkedMapOf<Int, PersonEntry>()
    private data class PersonCreditsEntry(val at: Long, val items: List<MediaItem>)
    private val personCreditsCache = linkedMapOf<String, PersonCreditsEntry>()
    private data class GenreSource(val descriptor: ExtensionGenreCatalogue, val addon: InstalledAddon,
        val catalog: AddonCatalog, val genre: String)
    private suspend fun genreSources(type: String): List<GenreSource> {
        val wanted = if (type == "tv" || type == "series") "series" else "movie"
        return context(language()).second.filter { it.policyFlags?.shelfEligible != false }.flatMap { addon ->
            AppleCataloguePolicy.browsing(addon).manifest.catalogs.filter { it.type == wanted }.flatMap { catalog ->
                AppleCataloguePolicy.genres(catalog).map { genre ->
                    GenreSource(ExtensionGenreCatalogue(MediaIdentityFactory.stableHash("${addon.manifestUrl}:${catalog.id}:$genre"), genre), addon, catalog, genre)
                }
            }
        }.sortedBy { AppleCataloguePolicy.rank(it.catalog) }.distinctBy { it.descriptor.name.lowercase() }
    }
    suspend fun genreCatalogues(type: String): List<ExtensionGenreCatalogue> = genreSources(type).map { it.descriptor }
    suspend fun genreItems(type: String, key: String): List<MediaItem> = genrePage(type, key, 0).items
    suspend fun genrePage(type: String, key: String, offset: Int): AddonShelfPage = withContext(Dispatchers.Default) {
        require(offset >= 0)
        val scope = context(language()).first
        val source = genreSources(type).firstOrNull { it.descriptor.id == key }
            ?: return@withContext AddonShelfPage(emptyList(), offset, false)
        val paged = source.catalog.extra.any { it.name == "skip" }
        val raw = withTimeoutOrNull(15_000) {
            client.fetchCatalog(source.addon.manifestUrl.removeSuffix("/manifest.json"), source.catalog.type,
                source.catalog.id, skip = offset.takeIf { paged && it > 0 }, genre = source.genre, failOnError = true).metas
        } ?: error("The genre catalogue did not respond.")
        if (context(language()).first != scope) throw CancellationException("The active profile changed")
        val rows = if (paged) raw else raw.drop(offset)
        val items = rows.map {
            it.copy(type = it.type.ifBlank { source.catalog.type }).toCatalogueMediaItem(source.addon.manifest.id)
                .copy(familySourceKey = "extension:${source.addon.manifest.id}",
                    metadataSourceKey = MediaIdentityFactory.stableHash(source.addon.manifestUrl))
        }.dedupeByStableKey()
        AddonShelfPage(items, offset + rows.size, paged && rows.isNotEmpty())
    }
    private suspend fun context(locale: String): Pair<String, List<InstalledAddon>> {
        val identity = owner()
        val installed = addons.getEnabledAddons().filter { it.isEnabled }.sortedBy { it.priority }
        return (identity + "\n" + locale + "\n" + installed.joinToString("\n") {
            "${it.manifestUrl}:${it.manifest.version}:${it.priority}"
        }) to installed
    }

    private suspend fun ratingValues(item: MediaItem, scope: String, installed: List<InstalledAddon>): MediaRatings? {
        val id = listOfNotNull(item.imdbId, item.id).firstOrNull { it.matches(Regex("tt[0-9]+")) } ?: return null
        val hasStreamRatings = installed.any { it.isEnabled && ExtensionStreamRatings.supports(it.manifest) }
        val personal = personalImdbRating?.takeIf { ExtensionRuntimePolicy.userMetadataOnly && installed.isNotEmpty() }
        // A separately installed Cinemeta can supply an exact IMDb ID even if the
        // selected TMDB extension mixes rating systems in its own response.
        val kind = if (item.type == MediaType.SERIES) "series" else "movie"
        val alternate = installed.firstOrNull { it.manifest.id == "com.linvo.cinemeta" &&
            "meta" in it.manifest.resources && (it.manifest.types.isEmpty() || kind in it.manifest.types) &&
            (it.manifest.idPrefixes.isEmpty() || it.manifest.idPrefixes.any(id::startsWith)) &&
            item.metadataSourceKey != MediaIdentityFactory.stableHash(it.manifestUrl) &&
            item.ratings?.imdbScore == null && ExtensionRuntimePolicy.userMetadataOnly }
        if (!hasStreamRatings && personal == null && alternate == null) return null
        val key = "$scope\nratings:${item.type}:$id"
        val requestContext = currentCoroutineContext().minusKey(Job)
        val pending = lock.withLock {
            ratingCache[key]?.takeIf { Clock.System.now().toEpochMilliseconds() - it.at <
                (if (it.ratings == null) 60_000 else 300_000) }?.let {
                return@withLock CompletableDeferred(it.ratings)
            }
            ratingRequests.getOrPut(key) {
                requests.async(context = requestContext) {
                    try {
                        val extension = ExtensionStreamRatings.enrich(item.copy(ratings = null), installed) { addon, type, imdb ->
                            client.fetchRatingStreams(addon.manifestUrl.removeSuffix("/manifest.json").trimEnd('/'), type, imdb)
                        }.ratings
                        val configured = extension ?: withTimeoutOrNull(3_000) {
                            try { personal?.invoke(id, item.type) }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { null }
                        }?.takeIf { it.hasValueFor(RatingSource.IMDB) && (it.imdbVotes ?: 0) > 0 }
                        val result = configured ?: alternate?.let { provider ->
                            withTimeoutOrNull(3_000) {
                                try {
                                    client.fetchMeta(provider.manifestUrl.removeSuffix("/manifest.json").trimEnd('/'), kind, id)
                                        .meta?.takeIf { it.id == id && (it.imdbId == null || it.imdbId == id) && it.type == kind }
                                        ?.toMediaItem()?.ratings?.takeIf { it.hasValueFor(RatingSource.IMDB) }
                                } catch (cancelled: CancellationException) { throw cancelled }
                                catch (_: Exception) { null }
                            }
                        }
                        lock.withLock {
                            ratingCache[key] = RatingEntry(result, Clock.System.now().toEpochMilliseconds())
                            while (ratingCache.size > 256) ratingCache.remove(ratingCache.keys.first())
                        }
                        result
                    } finally { lock.withLock { ratingRequests.remove(key) } }
                }
            }
        }
        return pending.await()
    }

    /** Consult only explicitly installed rating providers, without metadata fallback. */
    internal suspend fun installedImdbRating(item: MediaItem): MediaRatings? {
        val locale = language()
        val (scope, installed) = context(locale)
        val result = ratingValues(item, scope, installed) ?: return null
        return result.takeIf { context(locale).first == scope }
    }

    /** Visible cards with an IMDb ID need only the rating extension, not another full metadata fetch. */
    suspend fun ratings(seed: MediaItem, locale: String = language()): MediaItem = withContext(Dispatchers.Default) {
        if (seed.metadataSourceKey.isNullOrBlank() && seed.tmdbId != null && personalTmdbImdbId != null) {
            val (scope, installed) = context(locale)
            if (installed.none { it.isEnabled }) return@withContext seed
            val known = listOfNotNull(seed.imdbId, seed.id).firstOrNull { it.matches(Regex("tt[0-9]+")) }
            val imdb = known ?: withTimeoutOrNull(5_000) {
                try { personalTmdbImdbId.invoke(seed) } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { null }
            } ?: identity(seed, locale).imdbId
            if (imdb == null || !imdb.matches(Regex("tt[0-9]+")) || context(locale).first != scope) return@withContext seed
            val identified = seed.copy(imdbId = imdb)
            val value = ratingValues(identified, scope, installed) ?: resolve(identified, locale).ratings
            if (value?.imdbScore == null || context(locale).first != scope) return@withContext seed
            return@withContext identified.copy(ratings = (seed.ratings ?: MediaRatings()).copy(
                imdbScore = value.imdbScore, imdbVotes = value.imdbVotes))
        }
        if (listOfNotNull(seed.imdbId, seed.id).none { it.matches(Regex("tt[0-9]+")) }) return@withContext resolve(seed, locale)
        val (scope, installed) = context(locale)
        val value = ratingValues(seed, scope, installed) ?: return@withContext resolve(seed, locale)
        if (context(locale).first != scope) return@withContext seed
        seed.copy(ratings = (seed.ratings ?: MediaRatings()).copy(imdbScore = value.imdbScore, imdbVotes = value.imdbVotes))
    }

    /** Cross-ID lookup uses installed metadata only, without waiting for optional ratings feeds. */
    suspend fun identity(seed: MediaItem, locale: String = language()): MediaItem = withContext(Dispatchers.Default) {
        if (seed.imdbId?.matches(Regex("tt[0-9]+")) == true || seed.tmdbId == null) return@withContext seed
        val (scope, installed) = context(locale)
        val key = "$scope\nidentity:${seed.type}:${seed.tmdbId}"
        val cached = lock.withLock { identityCache[key]?.takeIf { Clock.System.now().toEpochMilliseconds() - it.at < 15 * 60_000 }?.item }
        if (cached != null) return@withContext if (context(locale).first == scope)
            AppleCatalogueDetail.fillMissing(cached, seed).copy(id = seed.id) else seed
        val value = withTimeoutOrNull(10_000) {
            AppleCatalogueDetail.resolve(seed, installed, fetchMeta = { addon, type, id ->
                client.fetchMeta(addon.manifestUrl.removeSuffix("/manifest.json").trimEnd('/'), type, id).meta
            }, enrich = { null }, extensionAuthoritative = true)
        } ?: seed
        if (context(locale).first != scope || value.type != seed.type || value.tmdbId != seed.tmdbId) return@withContext seed
        if (value.imdbId?.matches(Regex("tt[0-9]+")) == true) lock.withLock {
            identityCache[key] = Entry(value, Clock.System.now().toEpochMilliseconds())
            while (identityCache.size > 64) identityCache.remove(identityCache.keys.first())
        }
        value
    }

    suspend fun resolve(seed: MediaItem, locale: String = language(), includeRatings: Boolean = true): MediaItem = withContext(Dispatchers.Default) {
        val (scope, installed) = context(locale)
        val detailScope = scope + "\nsource=" + seed.metadataSourceKey.orEmpty() +
            if (includeRatings) "" else "\nmetadata-only"
        val key = "$detailScope\n${seed.type}:${seed.id}"
        val requestContext = currentCoroutineContext().minusKey(Job)
        val pending = lock.withLock {
            val now = Clock.System.now().toEpochMilliseconds()
            cache[key]?.takeIf { now - it.at < (if (includeRatings) 5 else 15) * 60_000 }?.let {
                return@withLock CompletableDeferred<MediaItem?>(it.item.copy(id = seed.id))
            }
            inFlight.getOrPut(key) {
                requests.async(context = requestContext) {
                    try {
                        val item = withTimeoutOrNull(30_000) {
                            val detail = AppleCatalogueDetail.resolve(seed, installed,
                                fetchMeta = { addon, type, id -> withTimeoutOrNull(10_000) {
                                    client.fetchMeta(addon.manifestUrl.removeSuffix("/manifest.json").trimEnd('/'), type, id).meta
                                } }, enrich = { null }, extensionAuthoritative = true)
                            val ratings = if (includeRatings) ratingValues(detail, scope, installed) else null
                            ratings?.let { value -> detail.copy(
                                ratings = (detail.ratings ?: MediaRatings()).copy(imdbScore = value.imdbScore, imdbVotes = value.imdbVotes)) } ?: detail
                        } ?: seed
                        if (context(locale).first != scope) return@async null
                        if (item != seed) lock.withLock {
                            val completed = Clock.System.now().toEpochMilliseconds()
                            val aliases = listOfNotNull(seed.id, item.id, item.imdbId, item.tmdbId?.toString(), item.tmdbId?.let { "tmdb:$it" })
                            for (id in aliases) cache["$detailScope\n${seed.type}:$id"] = Entry(item.copy(id = seed.id), completed)
                            while (cache.size > 64) cache.remove(cache.keys.first())
                        }
                        item.takeIf { it != seed }
                    } finally { lock.withLock { inFlight.remove(key) } }
                }
            }
        }
        val item = pending.await()
        // Revalidate even a cache hit: a profile/configuration may change while a caller waits.
        val source = item?.metadataSourceKey ?: seed.metadataSourceKey
        val legacyScore = seed.ratings?.imdbScore != null && seed.ratings.imdbVotes == null && installed.any {
            it.manifest.id == "tmdb-addon" && MediaIdentityFactory.stableHash(it.manifestUrl) == source
        }
        val fallback = if (legacyScore) seed.copy(ratings = seed.ratings?.copy(imdbScore = null)) else seed
        val resolved = if (context(locale).first == scope && item != null)
            AppleCatalogueDetail.fillMissing(item, fallback).copy(id = seed.id) else fallback
        if (context(locale).first == scope) {
            lock.withLock {
                resolved.cast.forEach { people[it.id] = PersonEntry(it, resolved.metadataSourceKey, scope) }
                while (people.size > 512) people.remove(people.keys.first())
            }
        }
        resolved
    }

    suspend fun presentation(id: String, type: String, locale: String = language()): MediaItem? {
        val mediaType = if (type in setOf("tv", "series")) MediaType.SERIES else MediaType.MOVIE
        val numeric = id.removePrefix("tmdb:").toIntOrNull()?.takeIf { it > 0 }
        val seed = MediaItem(id = id, type = mediaType, title = "", tmdbId = numeric,
            imdbId = id.takeIf { it.matches(Regex("tt[0-9]+")) })
        return resolve(seed, locale).takeIf { it.title.isNotBlank() }
    }
    suspend fun cached(ids: List<String>, type: String, locale: String): List<MediaItem> {
        val scope = context(locale).first
        val mediaType = if (type in setOf("tv", "series")) MediaType.SERIES else MediaType.MOVIE
        val now = Clock.System.now().toEpochMilliseconds()
        val items = lock.withLock { ids.mapNotNull { id -> cache["$scope\nsource=\n$mediaType:$id"]?.takeIf { now - it.at < 15 * 60_000 }?.item?.copy(id = id) } }
        return if (context(locale).first == scope) items else emptyList()
    }
    override suspend fun getDetail(type: String, id: Int): MediaItem = presentation("tmdb:$id", type)
        ?: throw IllegalStateException("Install a metadata extension that supports this title in Extensions.")
    override suspend fun getPresentation(type: String, id: Int, language: String?): MediaItem =
        presentation("tmdb:$id", type, language ?: this.language())
            ?: throw IllegalStateException("The installed extensions did not return metadata for this title.")
    override suspend fun cachedPresentations(type: String, ids: List<Int>, language: String) = cached(ids.map(Int::toString), type, language)
    override suspend fun findByImdbId(imdbId: String, preferredType: String?): MediaItem? =
        presentation(imdbId, preferredType ?: "movie") ?: if (preferredType == null) presentation(imdbId, "tv") else null
    override suspend fun getSeasonDetail(tvId: Int, seasonNumber: Int): Season =
        getDetail("tv", tvId).seasons.firstOrNull { it.seasonNumber == seasonNumber } ?: Season(seasonNumber, 0)
    override suspend fun getLogoUrl(type: String, tmdbId: Int) = presentation("tmdb:$tmdbId", type)?.logoUrl
    override suspend fun getMediaImageUrls(type: String, id: Int): List<String> = presentation("tmdb:$id", type)?.let {
        listOfNotNull(it.posterUrl, it.backdropUrl).distinct()
    }.orEmpty()

    override suspend fun searchMulti(query: String, page: Int) = searchMultiPaged(query, page).items
    override suspend fun searchMultiPaged(query: String, page: Int, type: String?): PagedResult =
        searchCatalogues(query, page, type)

    internal suspend fun searchCatalogues(query: String, page: Int, type: String?,
        onFirstBatch: (suspend (List<MediaItem>) -> Unit)? = null): PagedResult {
        if (query.trim().length < 2) return empty(page)
        val (scope, installed) = context(language())
        data class Request(val addon: InstalledAddon, val catalog: AddonCatalog, val slot: Int, val paged: Boolean)
        val requests = installed.take(8).flatMap { addon ->
            addon.manifest.catalogs.filter {
                it.extra.any { extra -> extra.name == "search" } &&
                    (type == null || it.type == if (type == "tv") "series" else type)
            }.take(2).mapIndexedNotNull { slot, catalog ->
                val paged = catalog.extra.any { it.name == "skip" }
                if (page > 1 && !paged) null else Request(addon, catalog, slot, paged)
            }
        }
        if (requests.isEmpty()) return empty(page)
        val completed = mutableMapOf<Int, List<MediaItem>>()
        var previewed = false
        val slots = Semaphore(8)
        channelFlow {
            // Give each provider a slot before its second catalogue. Include queue
            // time in the outer deadline, and merge by priority, never arrival order.
            for ((index, request) in requests.withIndex().sortedBy { it.value.slot }) launch {
                val (addon, catalog, _, paged) = request
                val rows = try {
                    withTimeoutOrNull(15_000) {
                        slots.withPermit {
                            withTimeoutOrNull(10_000) {
                                client.fetchCatalog(addon.manifestUrl.removeSuffix("/manifest.json"), catalog.type, catalog.id,
                                    search = query.trim(), skip = if (paged) (page - 1) * 100 else null,
                                    failOnError = true).metas.map {
                                    it.copy(type = it.type.ifBlank { catalog.type }).toCatalogueMediaItem(addon.manifest.id)
                                        .copy(metadataSourceKey = MediaIdentityFactory.stableHash(addon.manifestUrl))
                                }
                            }
                        }
                    }
                } catch (_: Exception) {
                    currentCoroutineContext().ensureActive()
                    null
                }
                if (rows != null) send(index to rows)
            }
        }.collect { (index, rows) ->
            completed[index] = rows
            if (!previewed && onFirstBatch != null && requests.size > 1 && rows.isNotEmpty() &&
                context(language()).first == scope) {
                previewed = true
                onFirstBatch(rows)
            }
        }
        if (context(language()).first != scope) return empty(page)
        check(completed.isNotEmpty()) { "No search catalogue responded" }
        val hasMore = completed.any { (index, rows) -> requests[index].paged && rows.isNotEmpty() }
        val items = requests.indices.flatMap { completed[it].orEmpty() }.distinctBy { it.type to it.id }
        return PagedResult(items, page, if (hasMore) page + 1 else page, items.size)
    }

    private fun empty(page: Int) = PagedResult(emptyList(), page, page, 0)
    override suspend fun getTrending(type: String, page: Int): List<MediaItem> = emptyList()
    override suspend fun getPopular(type: String, page: Int): List<MediaItem> = emptyList()
    override suspend fun getTopRated(type: String, page: Int): List<MediaItem> = emptyList()
    override suspend fun getUpcoming(page: Int): List<MediaItem> = emptyList()
    override suspend fun getNowPlaying(page: Int): List<MediaItem> = emptyList()
    override suspend fun getAiringToday(page: Int): List<MediaItem> = emptyList()
    override suspend fun getSimilar(type: String, id: Int, page: Int): List<MediaItem> = emptyList()
    override suspend fun getRecommendations(type: String, id: Int, page: Int): List<MediaItem> = emptyList()
    override suspend fun getHomeShelves(): List<CatalogShelf> = emptyList()
    private suspend fun personEntry(personId: Int): PersonEntry {
        val scope = context(language()).first
        return lock.withLock { people[personId]?.takeIf { it.scope == scope } }
            ?: throw IllegalStateException("Open the actor from a title supplied by your current metadata extension.")
    }
    override suspend fun getPersonDetail(personId: Int): TmdbPerson {
        val entry = personEntry(personId)
        return TmdbPerson(personId, name = entry.person.name, profilePath = entry.person.profileUrl)
    }
    override suspend fun getPersonCredits(personId: Int): List<MediaItem> = personCreditsUpdates(personId).last()

    override fun personCreditsUpdates(personId: Int): Flow<List<MediaItem>> = channelFlow {
        val entry = personEntry(personId)
        val (scope, installed) = context(language())
        val key = "$scope\n${entry.source}:$personId"
        val cached = lock.withLock { personCreditsCache[key]?.takeIf {
            Clock.System.now().toEpochMilliseconds() - it.at < 10 * 60_000 } }
        if (cached != null) { send(cached.items); return@channelFlow }
        val provider = installed.firstOrNull { MediaIdentityFactory.stableHash(it.manifestUrl) == entry.source }
            ?.takeIf { it.manifest.id == "tmdb-addon" }
            ?: throw UnsupportedOperationException("Your metadata extension does not provide actor filmographies.")
        val catalogs = listOf("movie", "series").mapNotNull { type ->
            provider.manifest.catalogs.firstOrNull { it.type == type && !it.id.contains("ai", true) &&
                it.extra.any { extra -> extra.name == "search" } }
        }
        check(catalogs.isNotEmpty()) { "The selected metadata extension has no actor-search catalogue." }
        val progress = Mutex()
        val results = linkedMapOf<String, List<MediaItem>>()
        var failures = 0
        kotlinx.coroutines.coroutineScope {
            catalogs.forEach { catalog -> launch {
                val page = try { withTimeoutOrNull(8_000) {
                    client.fetchCatalog(provider.manifestUrl.removeSuffix("/manifest.json"), catalog.type,
                        catalog.id, search = entry.person.name, failOnError = true).metas.map {
                        it.copy(type = it.type.ifBlank { catalog.type }).toCatalogueMediaItem(provider.manifest.id)
                            .copy(metadataSourceKey = entry.source)
                    }
                } } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
                if (context(language()).first != scope || scope != entry.scope) throw CancellationException("The active profile changed")
                progress.withLock {
                    if (page == null) failures++ else results[catalog.type] = page
                    if (results.isNotEmpty()) send(catalogs.flatMap { results[it.type].orEmpty() }.distinctBy { "${it.type}:${it.id}" })
                }
            } }
        }
        check(failures == 0) { "Some actor credits could not be loaded. Try again." }
        val items = catalogs.flatMap { results[it.type].orEmpty() }.distinctBy { "${it.type}:${it.id}" }
        lock.withLock {
            personCreditsCache[key] = PersonCreditsEntry(Clock.System.now().toEpochMilliseconds(), items)
            while (personCreditsCache.size > 48) personCreditsCache.remove(personCreditsCache.keys.first())
        }
    }
    override suspend fun getTrendingPaged(type: String, page: Int) = empty(page)
    override suspend fun getPopularPaged(type: String, page: Int) = empty(page)
    override suspend fun getTopRatedPaged(type: String, page: Int) = empty(page)
    override suspend fun searchKeywords(query: String): List<TmdbKeyword> = emptyList()
    override suspend fun getPopularPeople(page: Int): List<PersonSummary> = emptyList()
    override suspend fun searchPerson(query: String, page: Int): List<PersonSummary> = emptyList()
    override suspend fun getWatchProviderLogos(type: String, region: String): Map<Int, String> = emptyMap()
    override suspend fun discover(type: String, page: Int, sortBy: String, withGenres: String?, minRating: Float?,
        year: Int?, yearTo: Int?, runtimeGte: Int?, runtimeLte: Int?, originCountries: String?, originalLanguage: String?,
        certification: String?, certificationGte: String?, certificationLte: String?, certificationCountry: String?,
        withCast: String?, withCrew: String?, withWatchProviders: String?, watchRegion: String?, withKeywords: String?,
        withCompanies: String?) = empty(page)
}
