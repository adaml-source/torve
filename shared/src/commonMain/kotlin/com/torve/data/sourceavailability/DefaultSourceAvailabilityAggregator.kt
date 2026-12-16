package com.torve.data.sourceavailability

import com.torve.domain.model.MediaType
import com.torve.domain.sourceavailability.SourceAvailabilityAggregator
import com.torve.domain.sourceavailability.SourceAvailabilityProvider
import com.torve.domain.sourceavailability.SourceAvailabilityRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import com.torve.domain.model.SourceAccelerationRequest
import com.torve.domain.model.StartupCandidatesSnapshot
import com.torve.domain.repository.StreamRepository
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * Fans out a probe to every [SourceAvailabilityProvider] in parallel and
 * collects their non-null results. A small in-process cache (keyed by
 * `(tmdbId, mediaType)`) keeps repeated UI re-renders cheap; the cache
 * is short-lived by design (process-scoped, no TTL beyond app lifetime)
 * because the underlying services already cache where appropriate.
 */
class DefaultSourceAvailabilityAggregator(
    private val providers: List<SourceAvailabilityProvider>,
) : SourceAvailabilityAggregator {

    private data class Cache(
        val generation: Long = 0L,
        val records: Map<Pair<Int, MediaType>, SourceAvailabilityRecord> = emptyMap(),
    )
    private val cache = MutableStateFlow(Cache())

    override suspend fun lookup(tmdbId: Int, mediaType: MediaType): SourceAvailabilityRecord =
        cache.value.records[tmdbId to mediaType] ?: lookupBatch(listOf(tmdbId to mediaType)).getValue(tmdbId)

    override suspend fun lookupBatch(
        items: List<Pair<Int, MediaType>>,
    ): Map<Int, SourceAvailabilityRecord> = resolve(items, background = false)

    override suspend fun lookupForHome(
        items: List<Pair<Int, MediaType>>,
    ): Map<Int, SourceAvailabilityRecord> = resolve(items, background = true)

    private suspend fun resolve(
        items: List<Pair<Int, MediaType>>,
        background: Boolean,
    ): Map<Int, SourceAvailabilityRecord> = coroutineScope {
        val keys = items.distinct()
        val initial = cache.value
        val snapshot = initial.records
        val missing = keys.filterNot(snapshot::containsKey)
        val fresh = mutableMapOf<Pair<Int, MediaType>, SourceAvailabilityRecord>()
        if (missing.isNotEmpty()) {
            val probes = providers.map { provider -> async { safely { provider.prepareBatch() } } }
                .mapNotNull { it.await() }
            // Bound concurrent metadata lookups even for very large watchlists.
            for (batch in missing.chunked(if (background) 1 else 3)) {
                if (background) com.torve.data.replays.BrowseInput.yieldToNavigation()
                val lookups = batch.map { (id, type) ->
                    async(TitleCandidates()) {
                        val signals = probes.map { probe -> async { safely { probe(id, type) } } }
                            .mapNotNull { it.await() }
                        SourceAvailabilityRecord(id, type, signals)
                    }
                }
                batch.forEachIndexed { index, key -> fresh[key] = lookups[index].await() }
            }
            cache.update { current ->
                if (current.generation != initial.generation) current
                else current.copy(records = current.records + fresh)
            }
        }
        keys.associate { key -> key.first to (fresh[key] ?: snapshot.getValue(key)) }
    }

    private suspend fun <T> safely(block: suspend () -> T?): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /** Test-only / sign-out hook. */
    fun invalidate() {
        cache.update { Cache(generation = it.generation + 1) }
    }
}

// Add-on, debrid and Usenet badges inspect the same result. Keep it only
// within one title's child coroutines, including an empty server response.
private class TitleCandidates : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<TitleCandidates>

    private val lock = Mutex()
    private var repository: StreamRepository? = null
    private var result: StartupCandidatesSnapshot? = null

    suspend fun read(source: StreamRepository, request: SourceAccelerationRequest): StartupCandidatesSnapshot =
        lock.withLock {
            result?.takeIf { repository === source && it.request == request }
                ?: source.getStartupCandidates(request).also { repository = source; result = it }
        }
}

internal suspend fun StreamRepository.availabilityCandidates(request: SourceAccelerationRequest): StartupCandidatesSnapshot =
    coroutineContext[TitleCandidates]?.read(this, request) ?: getStartupCandidates(request)
