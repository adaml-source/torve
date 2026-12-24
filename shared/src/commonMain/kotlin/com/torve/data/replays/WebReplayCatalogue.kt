package com.torve.data.replays

import com.torve.data.auth.UserIdProvider
import com.torve.data.auth.withPersonalDataScope
import com.torve.data.contentpolicy.ContentPolicyRepository
import com.torve.domain.model.*
import com.torve.domain.repository.PreferencesRepository
import com.torve.domain.repository.DeviceLocalSettingsRepository
import com.torve.presentation.contentpolicy.ContentPolicyFilter
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.*
import kotlinx.datetime.Clock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.koin.core.Koin

data class ReplayAttempt(val stream: ResolvedReplay? = null, val timedOut: Boolean = false)

/** Retained catalogue, canonical configuration and profile-scoped metadata cache. */
class WebReplayCatalogue internal constructor(
    private val prefs: PreferencesRepository, private val repository: WebReplayRepository,
    private val owner: () -> String, changes: Flow<Unit>,
    private val filter: ContentPolicyFilter = ContentPolicyFilter(),
    private val policy: () -> ContentPolicyState = { ContentPolicyState.unrestricted() },
    private val personalScope: suspend (suspend () -> Unit) -> Unit = { it() },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val local: DeviceLocalSettingsRepository? = null,
    private val profiles: suspend () -> List<UserProfile> = { emptyList() },
    private val copyConfiguration: suspend (String, ReplayConfiguration) -> Unit = { _, _ -> error("Sign in to copy websites between profiles.") },
    private val savedConfiguration: () -> Unit = {},
    private val playbackSessions: StateFlow<Set<Any>> = ReplayPlaybackActivity.sessions,
) {
    companion object {
        internal const val SETTINGS = "web_replays_v1_settings"
        internal const val CACHE = "web_replays_v1_cache"
        internal const val HISTORY = "web_replays_v1_history"
        internal fun create(koin: Koin): WebReplayCatalogue {
            val ids = koin.get<UserIdProvider>(); val filter = koin.get<ContentPolicyFilter>()
            val policy = koin.get<ContentPolicyRepository>()
            val household = koin.get<com.torve.data.profile.HouseholdSyncService>()
            val profileRepository = koin.get<com.torve.domain.repository.ProfileRepository>()
            val notifier = koin.get<com.torve.presentation.settings.SettingsRefreshNotifier>()
            val family = koin.get<com.torve.data.profile.FamilyControls>()
            return WebReplayCatalogue(koin.get(), WebReplayRepository(koin.get()), { ids.currentDataUserId() },
                merge(filter.profileOwners().map { Unit }, policy.state.map { Unit }), filter, { policy.state.value },
                personalScope = { block -> ids.withPersonalDataScope { block() } }, local = koin.get(),
                profiles = { if (ids.isSignedIn() && family.canManage()) profileRepository.getAllProfiles().filter { it.id != ids.currentProfileId() } else emptyList() },
                copyConfiguration = { target, config ->
                    family.requireParent()
                    check(ids.isSignedIn() && profileRepository.getAllProfiles().any { it.id == target }) { "Choose a profile on this account." }
                    check(household.refresh(force = true)) { "Connect to your account to copy websites." }
                    household.copyReplayWebsites(target, config)
                }, savedConfiguration = { household.requestRefresh() }).also { catalogue ->
                    catalogue.scope.launch { notifier.events.collect { catalogue.refresh() } }
                }
        }
    }
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = filter.profileState(WebReplayState())
    val state: StateFlow<WebReplayState> = _state.asStateFlow()
    private val writes = Mutex()
    private var configuration = ReplayConfiguration()
    private var loadedOwner: String? = null
    private var events = emptyList<ReplayEvent>()
    private var nextPages = mutableMapOf<String, String>()
    private val sections = mutableMapOf<String, List<String>>()
    private val visited = mutableMapOf<String, MutableSet<String>>()
    private var savedAt = 0L
    private var ticket = 0L
    private var job: Job? = null
    private var pendingRefreshTicket: Long? = null
    private var activeSignature: Triple<String, ContentPolicyState, String>? = null
    private data class DeferredRequest(val force: Boolean, val more: Boolean)
    private var deferredRequest: DeferredRequest? = null
    private fun localKey(key: String) = if (owner() == UserIdProvider.SIGNED_OUT_USER_ID) "web_replays_guest_$key" else key
    private suspend fun readLocal(key: String) = if (local != null) local.getString(localKey(key)) else prefs.getString(key)
    private suspend fun writeLocal(key: String, value: String) {
        if (local != null) local.setString(localKey(key), value) else prefs.setString(key, value)
    }
    init { scope.launch { changes.onStart { emit(Unit) }.collect {
        val signature = Triple(owner(), policy(), filter.profileOwnerKey())
        if (job?.isActive != true || activeSignature != signature) refresh()
    } } }
    init { scope.launch {
        playbackSessions.map { it.isNotEmpty() }.distinctUntilChanged().collect { active ->
            if (active) {
                if (job?.isActive == true) {
                    deferredRequest = DeferredRequest(force = true, more = false)
                    ++ticket; job?.cancel(); pendingRefreshTicket = null
                    _state.value = _state.value.copy(loading = false)
                }
            } else deferredRequest?.let { pending ->
                deferredRequest = null
                request(pending.force, pending.more)
            }
        }
    } }

    private suspend fun load(expected: String) {
        filter.awaitProfileBoundary()
        if (owner() != expected) throw CancellationException()
        if (loadedOwner == expected) {
            val incoming = readConfiguration()
            if (owner() != expected) throw CancellationException()
            if (incoming != configuration) { configuration = incoming; savedAt = 0; publish() }
            return
        }
        configuration = ReplayConfiguration(); events = emptyList(); nextPages.clear(); sections.clear(); visited.clear(); savedAt = 0
        _state.value = WebReplayState(owner = expected)
        configuration = readConfiguration()
        val cache = runCatching { json.decodeFromString<ReplayCache>(readLocal(CACHE).orEmpty()) }.getOrDefault(ReplayCache())
        if (owner() != expected) throw CancellationException()
        events = cache.events.take(400); savedAt = cache.savedAt
        nextPages = cache.nextPages.filter { (id, url) -> configuration.websites.any { it.id == id && WebReplayUrls.sameOrigin(it.url, url) } }.toMutableMap()
        for ((id, paths) in cache.sections) {
            val site = configuration.websites.firstOrNull { it.id == id } ?: continue
            sections[id] = paths.filter { WebReplayUrls.sameOrigin(it, site.url) }
        }
        loadedOwner = expected; publish()
    }
    private suspend fun readConfiguration() = runCatching { json.decodeFromString<ReplayConfiguration>(prefs.getString(SETTINGS).orEmpty()) }
            .getOrDefault(ReplayConfiguration()).let { cfg -> cfg.copy(websites = cfg.websites.filter {
                WebReplayUrls.normalize(it.url) != null }.distinctBy { it.id }.take(12)) }
    private fun allowed(event: ReplayEvent): Boolean {
        val current = policy()
        // An age-verified adult's explicitly saved websites are personal library
        // sources, rather than unverified discovery. Replay cards have no movie
        // certification metadata. Family checks and sensitive-title classification
        // still run through the same filter; unverified/minor accounts stay strict.
        val personalSource = current.isSignedIn && current.adultEligible && current.ageBand == ContentAgeBand.ADULT
        return filter.filterItems(current, ContentAccessContext.ADDON_SHELF, listOf(event.mediaItem()),
            if (personalSource) ContentSourceType.LOCAL_LIBRARY else ContentSourceType.ADDON,
            strictUnknown = current.enforcementEnabled && !personalSource).items.isNotEmpty()
    }
    private fun publish(loading: Boolean = false, error: String? = null) {
        val activeIds = configuration.websites.filter { it.enabled }.map { it.id }.toSet()
        val visible = events.filter { it.websiteId in activeIds && allowed(it) }
            .distinctBy { it.id }.sortedByDescending { it.date }
        _state.value = WebReplayState(owner(), true, configuration.enabled, configuration.websites,
            visible, loading, nextPages.keys.any { it in activeIds }, error)
    }
    fun refresh() {
        if (playbackSessions.value.isNotEmpty()) { request(); return }
        val running = job
        val signature = Triple(owner(), policy(), filter.profileOwnerKey())
        if (running?.isActive == true && activeSignature == signature) {
            // Account/settings startup notifications must not repeatedly cancel
            // the same website parse. Re-read configuration once it completes,
            // so a backend website edit still takes effect promptly.
            if (pendingRefreshTicket == ticket) return
            val waitingFor = ticket
            pendingRefreshTicket = waitingFor
            scope.launch {
                running.join()
                if (ticket == waitingFor) {
                    pendingRefreshTicket = null
                    request(force = false)
                }
            }
        } else request(force = false)
    }
    fun reload() = request(force = true)
    fun loadMore() { if (!_state.value.loading && _state.value.hasMore) request(more = true) }
    private fun request(force: Boolean = false, more: Boolean = false) {
        if (playbackSessions.value.isNotEmpty()) {
            val pending = deferredRequest
            deferredRequest = DeferredRequest(force || pending?.force == true,
                more && pending?.more != false)
            return
        }
        pendingRefreshTicket = null
        job?.cancel(); val current = ++ticket; val expected = owner()
        activeSignature = Triple(expected, policy(), filter.profileOwnerKey())
        job = scope.launch {
            try { personalScope {
                load(expected)
                fun active() = current == ticket && owner() == expected
                if (!active()) return@personalScope
                // Reopening See All while the cache is fresh must not erase a partial failure.
                publish(error = _state.value.error)
                if (!configuration.enabled) return@personalScope
                if (savedAt > 0 && !force && !more && now() - savedAt in 0..300_000) return@personalScope
                val sites = configuration.websites.filter { it.enabled && (!more || nextPages.containsKey(it.id)) }
                if (sites.isEmpty()) return@personalScope
                publish(loading = true)
                val errors = mutableListOf<String>(); val permits = Semaphore(3)
                coroutineScope {
                    sites.map { site -> async {
                        // Show the landing page immediately. Warm recent games on numbered
                        // archives, then continue older pages only on demand. A slow archive
                        // releases the shared request slot between pages.
                        var limit = if (more) 4 else 1
                        var count = 0
                        var address = if (more) nextPages.getValue(site.id) else site.url
                        while (count < limit && active()) {
                            val first = !more && count == 0
                            count++
                            try {
                                val page = permits.withPermit { repository.catalogue(site, address) }
                                ensureActive()
                                if (!active()) break
                                if (first) {
                                    visited.remove(site.id)
                                    sections[site.id] = page.sections
                                    if (page.numberedArchive) limit = 4
                                }
                                val seen = visited.getOrPut(site.id) { mutableSetOf(site.url) }
                                seen.add(address)
                                if (page.events.isNotEmpty()) {
                                    val existing = if (first && !page.numberedArchive) events.filter { it.websiteId != site.id } else events
                                    events = if (first) (page.events + existing).distinctBy { it.id }
                                        else (existing + page.events).distinctBy { it.id }
                                } else if (first) errors += site.name + ": no replay cards were found on this page."
                                val pending = sections[site.id].orEmpty()
                                val next = page.next?.takeIf { it !in seen && it != site.url }
                                // Prime the newest paginated games and other current sections
                                // before following the rest of each archive in order.
                                val queue = when {
                                    next == null -> pending
                                    !more && count == 2 && pending.isNotEmpty() -> pending.take(2) + next + pending.drop(2)
                                    page.numberedArchive && (more || count > 2) -> pending.take(2) + next + pending.drop(2)
                                    else -> listOf(next) + pending
                                }.filterNot { it in seen }.distinct()
                                sections[site.id] = queue.drop(1)
                                if (queue.isEmpty()) nextPages.remove(site.id) else nextPages[site.id] = queue.first()
                            } catch (cancelled: CancellationException) {
                                currentCoroutineContext().ensureActive()
                                if (cancelled !is TimeoutCancellationException) throw cancelled
                                errors += site.name + ": the website timed out."
                                break
                            } catch (error: Exception) {
                                if (!active()) break
                                if (first) {
                                    errors += site.name + ": " + if (error.message.orEmpty().contains("(404)"))
                                        "Page not found (404). Check the address in Websites." else friendly(error)
                                    break
                                }
                                // A retired season may be a 404. Keep working sections reachable.
                                val rest = sections[site.id].orEmpty()
                                if (rest.isEmpty() || !error.message.orEmpty().contains("(404)")) {
                                    errors += site.name + ": " + friendly(error)
                                    break
                                }
                                nextPages[site.id] = rest.first()
                                sections[site.id] = rest.drop(1)
                            }
                            if (first && active()) publish(loading = true, error = errors.takeIf { it.isNotEmpty() }?.joinToString("\n"))
                            address = nextPages[site.id] ?: break
                        }
                    } }.awaitAll()
                }
                if (!active()) return@personalScope
                savedAt = now()
                // Bound only the persistent snapshot. Never evict this week's games
                // to make room for a previous season or cap See All in memory.
                val snapshot = events.sortedByDescending { it.date }.take(400)
                val cache = if (snapshot.size == events.size) ReplayCache(snapshot, savedAt, nextPages, sections)
                    else ReplayCache(snapshot, 0)
                writeLocal(CACHE, json.encodeToString(cache))
                if (active()) publish(error = errors.takeIf { it.isNotEmpty() }?.joinToString("\n"))
            } } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { if (owner() == expected && current == ticket) publish(error = friendly(error)) }
        }
    }
    @Throws(Exception::class) suspend fun configure(enabled: Boolean) = mutate { it.copy(enabled = enabled) }
    @Throws(Exception::class) suspend fun addWebsite(url: String, name: String) {
        val normalized = WebReplayUrls.normalize(url) ?: error("Enter a public HTTP or HTTPS website address.")
        mutate { cfg ->
            check(cfg.websites.size < 12 || cfg.websites.any { it.url == normalized }) { "You can add up to 12 replay websites." }
            val id = WebReplayUrls.identity(normalized)
            cfg.copy(websites = cfg.websites.filterNot { it.id == id } + ReplayWebsite(id,
                name.trim().ifBlank { io.ktor.http.Url(normalized).host }.take(80), normalized))
        }
    }
    @Throws(Exception::class) suspend fun setWebsiteEnabled(id: String, enabled: Boolean) = mutate {
        it.copy(websites = it.websites.map { site -> if (site.id == id) site.copy(enabled = enabled) else site })
    }
    @Throws(Exception::class) suspend fun removeWebsite(id: String) = mutate { it.copy(websites = it.websites.filterNot { site -> site.id == id }) }
    private suspend fun mutate(change: (ReplayConfiguration) -> ReplayConfiguration) = writes.withLock { personalScope {
        val expected = owner(); load(expected)
        val updated = change(configuration)
        job?.cancel(); ++ticket
        prefs.setString(SETTINGS, json.encodeToString(updated))
        savedConfiguration()
        if (owner() != expected) throw CancellationException()
        configuration = updated
        val ids = updated.websites.map { it.id }.toSet()
        events = events.filter { it.websiteId in ids }; nextPages.keys.retainAll(ids); sections.keys.retainAll(ids); visited.keys.retainAll(ids)
        savedAt = 0; publish(); reload()
    } }
    @Throws(Exception::class) suspend fun event(id: String): ReplayEvent? {
        var result: ReplayEvent? = null
        personalScope {
            val expected = owner(); load(expected)
            result = events.firstOrNull { it.id == id } ?: runCatching {
                json.decodeFromString<List<ReplayEvent>>(readLocal(HISTORY).orEmpty()).firstOrNull { it.id == id }
            }.getOrNull()
            result = result?.takeIf { e -> configuration.enabled && configuration.websites.any { it.id == e.websiteId && it.enabled } && allowed(e) }
            if (owner() != expected) throw CancellationException()
        }
        return result
    }
    @Throws(Exception::class) suspend fun sources(event: ReplayEvent): List<ReplaySourceOption> {
        check(this.event(event.id) == event) { "This replay is no longer available in the active profile." }
        val expected = owner(); val options = repository.sources(event)
        if (owner() != expected || this.event(event.id) != event) throw CancellationException()
        return options
    }
    @Throws(Exception::class)
    suspend fun rankedTitle(event: ReplayEvent, game: String?): String {
        val expected = owner()
        if (this.event(event.id) != event) return ReplayPresentation.title(event, game)
        val label = repository.collegeTitle(event, game)
        if (owner() != expected) throw CancellationException()
        return label
    }

    @Throws(Exception::class) suspend fun highlights(event: ReplayEvent, game: String?): List<ReplayHighlight> {
        check(this.event(event.id) == event) { "This replay is no longer available in the active profile." }
        val expected = owner()
        val result = repository.highlights(event, game)
        if (owner() != expected || this.event(event.id) != event) throw CancellationException()
        return result
    }
    @Throws(Exception::class) suspend fun resolve(event: ReplayEvent, option: ReplaySourceOption): ResolvedReplay {
        check(this.event(event.id) == event) { "This replay is no longer available in the active profile." }
        val expected = owner(); val result = repository.resolve(option)
        if (owner() != expected || this.event(event.id) != event) throw CancellationException()
        personalScope {
            val history = runCatching { json.decodeFromString<List<ReplayEvent>>(readLocal(HISTORY).orEmpty()) }.getOrDefault(emptyList())
            writeLocal(HISTORY, json.encodeToString((listOf(event) + history.filter { it.id != event.id }).take(100)))
        }
        return result
    }
    @Throws(Exception::class)
    suspend fun resolveDownload(download: Download): ResolvedReplay? {
        if (!ReplayDownloads.isReplay(download)) return null
        val expected = owner()
        val event = event("web-replay:" + download.mediaId.removePrefix("web-replay:").substringBefore(':')) ?: return null
        val option = ReplayDownloads.match(download, sources(event)) ?: return null
        if (owner() != expected || ReplayDownloads.plan(expected, event, option).id != download.id) return null
        return resolve(event, option)
    }

    /** Try the selected host first, then alternatives, within one bounded wait. */
    @Throws(Exception::class)
    suspend fun resolveAvailable(event: ReplayEvent, preferred: ReplaySourceOption, options: List<ReplaySourceOption>): ResolvedReplay? =
        attempt(event, preferred, options).stream

    @Throws(Exception::class)
    suspend fun attempt(event: ReplayEvent, preferred: ReplaySourceOption, options: List<ReplaySourceOption>): ReplayAttempt =
        withTimeoutOrNull(30_000) {
            for (option in (listOf(preferred) + options.filter { it.gameTitle == preferred.gameTitle }).distinctBy { it.id }) {
                try { return@withTimeoutOrNull ReplayAttempt(resolve(event, option)) }
                catch (timeout: TimeoutCancellationException) { currentCoroutineContext().ensureActive() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { /* A single incompatible host does not block a replay. */ }
            }
            ReplayAttempt()
        } ?: ReplayAttempt(timedOut = true)

    @Throws(Exception::class) suspend fun copyProfiles(): List<UserProfile> = profiles()
    @Throws(Exception::class) suspend fun copyToProfile(profileId: String) = personalScope {
        val expected = owner(); load(expected)
        check(profiles().any { it.id == profileId }) { "Choose a profile on this account." }
        if (owner() != expected) throw CancellationException()
        copyConfiguration(profileId, configuration)
    }
    private fun friendly(error: Exception): String = if (error is IllegalStateException || error is IllegalArgumentException)
        error.message.orEmpty().take(240).takeUnless { it.contains("http", true) && !it.startsWith("Enter a public") }
            ?: "The website could not be read. Try again or choose another source."
        else "The website could not be read. Try again or choose another source."
    fun close() { scope.cancel(); repository.close() }
}
