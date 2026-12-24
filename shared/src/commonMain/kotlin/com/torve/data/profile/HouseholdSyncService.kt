package com.torve.data.profile

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.torve.data.account.AccountSettingsApi
import com.torve.data.account.parseAccountSettingsResponse
import com.torve.data.auth.AuthClient
import com.torve.data.auth.UserIdProvider
import com.torve.data.auth.checkPersonalScope
import com.torve.data.integrations.LEGACY_SEERR_REQUEST_SITE_LINKS_KEY
import com.torve.data.integrations.SEERR_REQUEST_SITE_LINKS_KEY
import com.torve.data.integrations.SyncedSeerrServerLink
import com.torve.data.integrations.decodeSeerrRequestSiteLinks
import com.torve.data.integrations.normalizeSeerrRequestSite
import com.torve.data.integrations.seerrRequestSiteId
import com.torve.data.progress.readPreferenceSafely
import com.torve.data.progress.CONTINUE_WATCHING_HIDDEN_PREFIX
import com.torve.data.auth.profileDataUserId
import com.torve.db.TorveDatabase
import com.torve.presentation.settings.SettingsRefreshNotifier
import com.torve.util.ioDispatcher
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.Clock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

@Serializable
internal data class HouseholdRecord(val profile: String, val kind: String, val id: String,
    val changedAt: Long, val deleted: Boolean = false, val data: JsonObject = JsonObject(emptyMap()),
    // Older clients ignore envelope extensions but republish unfamiliar fields inside data.
    val verifiedWatched: Boolean? = null) {
    val key get() = "household_v1:$profile:$kind:$id"
}

// Older servers could store any JSON in the optional verdict. Decode only that field
// loosely on GET so it cannot hide a valid revision or turn a quoted string into proof.
@Serializable
private class RemoteHouseholdRecord(val profile: String, val kind: String, val id: String,
    val changedAt: Long, val deleted: Boolean = false, val data: JsonObject = JsonObject(emptyMap()),
    val verifiedWatched: JsonElement? = null) {
    fun toRecord() = HouseholdRecord(profile, kind, id, changedAt, deleted, data,
        verifiedWatched = (verifiedWatched as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull)
}

/** Deterministic ties make concurrent/offline edits converge even on equal clock ticks. */
internal fun compareHouseholdRecords(first: HouseholdRecord, second: HouseholdRecord): Int {
    require(first.key == second.key)
    val byTime = first.changedAt.compareTo(second.changedAt)
    if (byTime != 0) return byTime
    val byRemoval = first.deleted.compareTo(second.deleted)
    if (byRemoval != 0) return byRemoval
    // Equal records are the common case when two libraries are already in sync.
    if (first.data == second.data) return 0
    return canonicalHouseholdJson(first.data).compareTo(canonicalHouseholdJson(second.data))
}

private fun canonicalHouseholdJson(value: JsonElement): String = when (value) {
    is JsonObject -> value.entries.sortedBy { it.key }.joinToString(",", "{", "}") {
        "${JsonPrimitive(it.key)}:${canonicalHouseholdJson(it.value)}"
    }
    is JsonArray -> value.joinToString(",", "[", "]") { canonicalHouseholdJson(it) }
    else -> value.toString()
}

@Serializable
private data class HouseholdLedger(val records: Map<String, HouseholdRecord> = emptyMap(),
    val pending: Set<String> = emptySet())

data class HouseholdSyncState(val syncing: Boolean = false, val lastSyncedAt: Long? = null,
    val pendingChanges: Int = 0, val error: String? = null, val personalDataUserId: String? = null)

// Start the next interval at successful completion, when the idle-fetch guard
// starts. A free-running tick just before that deadline loses an entire period.
// Keep retrying on failure and ignore status changes during a refresh.
internal fun householdPollSignals(state: StateFlow<HouseholdSyncState>): Flow<Unit> = channelFlow {
    state.map { it.lastSyncedAt }.distinctUntilChanged().collectLatest {
        while (currentCoroutineContext().isActive) {
            delay(30_000L)
            // Reading the whole ledger takes a TV a second or two, so let someone finish browsing first.
            com.torve.data.replays.BrowseInput.awaitPause(quietMs = 4_000L, limitMs = 120_000L)
            send(Unit)
        }
    }
}

/** Per-item records make independent devices' changes merge without replacing a whole library. */
@OptIn(FlowPreview::class)
class HouseholdSyncService(private val database: TorveDatabase, private val auth: AuthClient,
    private val api: AccountSettingsApi, private val userIds: UserIdProvider,
    private val notifier: SettingsRefreshNotifier,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
    private val automatic: Boolean = true,
    private val tracksChanges: Boolean = automatic,
    private val fetchIntervalMs: Long = 30_000L) {
    private val queries get() = database.torveQueries
    private val mutex = Mutex()
    private val requestedRefresh = Mutex()
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val ledgerStore = HouseholdLedgerStore(database)
    private val _state = MutableStateFlow(HouseholdSyncState())
    val state = _state.asStateFlow()
    private var lastFetchScope: String? = null
    private var lastFetchAt = 0L
    /** Reply that this device has fully applied, and whether anything was edited here since. */
    private var appliedReply: Long? = null
    @kotlin.concurrent.Volatile private var localChanged = true

    init {
        if (automatic) scope.launch {
            retryHouseholdObservation(onFailure = {
                _state.value = _state.value.copy(syncing = false, error = "Profile sync paused and will retry.")
            }) { observeChanges() }
        }
    }

    private suspend fun observeChanges() {
            val started = kotlin.time.TimeSource.Monotonic.markNow()
            auth.authUserFlow.map { it?.id }.distinctUntilChanged().collectLatest { account ->
                if (account == null) { _state.value = HouseholdSyncState(); return@collectLatest }
                // Active selection belongs to the device, while profile definitions belong to the household.
                queries.getAllProfiles(account).asFlow().mapToList(ioDispatcher)
                    .map { rows -> rows.firstOrNull { it.is_active == 1L }?.id ?: "default" }
                    .distinctUntilChanged().collectLatest { profile ->
                        val person = profileDataUserId(account, profile)
                        if (_state.value.personalDataUserId != person) _state.value = HouseholdSyncState(personalDataUserId = person)
                        // Keep the large ledger decode outside initial rendering.
                        // The deadline belongs to the observer, so later sign-ins,
                        // profile switches and explicit refreshes have no added wait.
                        delay((6_000L - started.elapsedNow().inWholeMilliseconds).coerceAtLeast(0L))
                        // The SQLDelight flows below emit immediately. Combine their
                        // initial signals into the initial fetch, observing writes
                        // even while that request is in flight.
                        var initial = true
                        localChanged = true
                        merge(householdPollSignals(state), merge(
                            queries.getAllProgressWithCoverage(person).householdChangeSignals(),
                            queries.getAllHistory(person).householdChangeSignals(),
                            queries.getAllWatchlist(person).householdChangeSignals(),
                            queries.getAllProfiles(account).householdChangeSignals(),
                            // Observe invalidations without materializing every preference/cache value.
                            queries.matchingPreferenceKeys(person, CONTINUE_WATCHING_HIDDEN_PREFIX + "*").asFlow().debounce(250L).map { query ->
                                NAVIGATION_KEYS.associateWith { key -> queries.readPreferenceSafely(person, key) } +
                                    query.executeAsList().associateWith { "true" }
                            }.distinctUntilChanged().map { Unit },
                        ).onEach { localChanged = true }).debounce(1_000L).collect {
                            if (initial) com.torve.data.replays.BrowseInput.awaitPause(quietMs = 2_000L, limitMs = 15_000L)
                            refresh(force = initial)
                            initial = false
                        }
                    }
            }
    }

    fun requestRefresh(force: Boolean = false) {
        if (!requestedRefresh.tryLock()) return
        scope.launch { refresh(force) }.invokeOnCompletion { requestedRefresh.unlock() }
    }
    fun clear() = scope.cancel()

    // The automatic observer handles sign-in, profile changes, local edits
    // and periodic pulls. Rebuilding the UI need not replay the same sync.
    internal suspend fun refreshForLibrary(force: Boolean) {
        if (force || !automatic) refresh(force)
    }

    /** A local account reset must never be captured as household deletions. */
    suspend fun resetLocalAccountData(reset: suspend () -> Unit) = withContext(ioDispatcher) {
        mutex.withLock {
            reset()
            lastFetchScope = null
            lastFetchAt = 0L
            appliedReply = null
            localChanged = true
            _state.value = HouseholdSyncState()
        }
    }

    /** Copy only public replay website configuration, retaining target websites and its own history. */
    suspend fun copyReplayWebsites(targetProfile: String, source: com.torve.data.replays.ReplayConfiguration) = withContext(ioDispatcher) {
        mutex.withLock {
            val account = userIds.currentUserIdOrNull() ?: error("Sign in to copy websites.")
            check(queries.getProfile(account, targetProfile).executeAsOneOrNull() != null) { "Choose a profile on this account." }
            val key = "web_replays_v1_settings"
            val person = profileDataUserId(account, targetProfile)
            val previous = runCatching { json.decodeFromString<com.torve.data.replays.ReplayConfiguration>(queries.readPreferenceSafely(person, key).orEmpty()) }
                .getOrDefault(com.torve.data.replays.ReplayConfiguration())
            val websites = (previous.websites + source.websites).associateBy { it.id }.values.toList()
            check(websites.size <= 12) { "The target profile can have up to 12 replay websites." }
            val encoded = json.encodeToString(previous.copy(enabled = previous.enabled || source.enabled, websites = websites))
            val ledger = readLedger(account)
            val recordKey = "household_v1:$targetProfile:navigation:$key"
            val time = maxOf(Clock.System.now().toEpochMilliseconds(), (ledger.records[recordKey]?.changedAt ?: 0) + 1)
            val record = HouseholdRecord(targetProfile, "navigation", key, time, data = buildJsonObject { put("value", encoded) })
            database.transaction {
                queries.setPreference(person, key, encoded)
                persistLedger(account, HouseholdLedger(ledger.records + (record.key to record), ledger.pending + record.key))
            }
        }
        requestRefresh(force = true)
    }

    internal suspend fun setSeerrSiteLink(site: String, link: SyncedSeerrServerLink?) =
        updateSeerrSiteLinks(mapOf(site to link), migration = false)

    internal suspend fun migrateSeerrSiteLinks(links: Map<String, SyncedSeerrServerLink>) =
        updateSeerrSiteLinks(links, migration = true)

    private suspend fun updateSeerrSiteLinks(links: Map<String, SyncedSeerrServerLink?>, migration: Boolean): Unit =
        withContext(ioDispatcher) {
            val changed = mutex.withLock {
                userIds.checkPersonalScope()
                val account = userIds.currentUserIdOrNull() ?: return@withLock false
                val profile = userIds.currentProfileId()
                val person = profileDataUserId(account, profile)
                val ledger = readLedger(account)
                val current = decodeSeerrRequestSiteLinks(queries.readPreferenceSafely(person, SEERR_REQUEST_SITE_LINKS_KEY))
                val updated = current.toMutableMap()
                val records = links.mapNotNull { (site, link) ->
                    if (normalizeSeerrRequestSite(site) != site || link?.isValid() == false) return@mapNotNull null
                    val id = seerrRequestSiteId(site)
                    val old = ledger.records["household_v1:$profile:$SEERR_SITE_LINK_KIND:$id"]
                    if (migration && (old != null || site in current)) return@mapNotNull null
                    if (link == null) updated.remove(site) else updated[site] = link
                    val changedAt = if (migration) 0L else maxOf(Clock.System.now().toEpochMilliseconds(), (old?.changedAt ?: 0L) + 1L)
                    val data = buildJsonObject {
                        put("site", site)
                        if (link != null) put("link", json.encodeToJsonElement(link))
                    }
                    HouseholdRecord(profile, SEERR_SITE_LINK_KIND, id, changedAt, deleted = link == null, data = data)
                }.associateBy { it.key }
                database.transaction {
                    if (migration) queries.deletePreference(person, LEGACY_SEERR_REQUEST_SITE_LINKS_KEY)
                    if (records.isNotEmpty()) {
                        queries.setPreference(person, SEERR_REQUEST_SITE_LINKS_KEY, json.encodeToString(updated))
                        persistLedger(account, HouseholdLedger(ledger.records + records, ledger.pending + records.keys))
                    }
                }
                records.isNotEmpty()
            }
            if (changed) requestRefresh(force = true)
        }

    suspend fun queuePinUpdate(profileId: String) = withContext(ioDispatcher) {
        val account = userIds.currentUserIdOrNull() ?: return@withContext
        val queued = queries.getPreference(account, PIN_QUEUE).executeAsOneOrNull().orEmpty()
            .split('|').filter { it.isNotBlank() }.toSet() + profileId
        queries.setPreference(account, PIN_QUEUE, queued.joinToString("|"))
        val revisionKey = "household_profile_pin_revision_$profileId"
        val priorRevision = queries.getPreference(account, revisionKey).executeAsOneOrNull()?.toLongOrNull() ?: 0L
        queries.setPreference(account, revisionKey, maxOf(Clock.System.now().toEpochMilliseconds(), priorRevision + 1).toString())
        requestRefresh(force = true)
    }

    suspend fun refresh(force: Boolean = false): Boolean = withContext(ioDispatcher) { mutex.withLock {
        val account = userIds.currentUserIdOrNull() ?: return@withLock false
        val active = userIds.currentProfileId()
        val person = profileDataUserId(account, active)
        if (_state.value.personalDataUserId != person) _state.value = HouseholdSyncState(personalDataUserId = person)
        _state.value = _state.value.copy(syncing = true, error = null)
        var complete = false
        try {
            // Rebuilding the whole library to learn that nothing changed costs a TV over a
            // second of work. Compare the server's reply first when this device has no edits.
            var fetched: String? = null
            if (tracksChanges && !force && !localChanged && appliedReply != null && lastFetchScope == person) {
                val checkedAt = Clock.System.now().toEpochMilliseconds()
                if (checkedAt - lastFetchAt < fetchIntervalMs) { complete = true; return@withLock true }
                val token = auth.getValidAccessToken() ?: return@withLock false
                val body = api.getAccountSettingsBody(token)
                if (account != userIds.currentUserIdOrNull()) return@withLock false
                if (replyFingerprint(body) == appliedReply) {
                    lastFetchAt = checkedAt
                    if (person == userIds.currentDataUserId())
                        _state.value = HouseholdSyncState(lastSyncedAt = checkedAt, personalDataUserId = person)
                    complete = true
                    return@withLock true
                }
                fetched = body
            }
            localChanged = false
            val saved = readLedger(account)
            val knownKeys = saved.records.keys
            val ledger = captureLocal(account, saved, active)
            // Write new outbox entries before network I/O. A no-op refresh
            // must not rewrite every chunk and notify the preference observers.
            if (ledger != saved) persistLedger(account, ledger)
            val now = Clock.System.now().toEpochMilliseconds()
            if (!force && ledger.pending.isEmpty() && lastFetchScope == person && fetched == null && now - lastFetchAt < fetchIntervalMs) {
                complete = true
                return@withLock true
            }
            _state.value = _state.value.copy(pendingChanges = ledger.pending.size)
            val token = auth.getValidAccessToken() ?: return@withLock false
            if (account != userIds.currentUserIdOrNull()) return@withLock false
            flushPins(account, token)
            val snapshot = fetched ?: api.getAccountSettingsBody(token)
            val remote = parseAccountSettingsResponse(snapshot).settings.filterKeys { it.startsWith("household_v1:") }
                .mapNotNull { (key, value) -> remoteRecord(key, value) }
            if (account != userIds.currentUserIdOrNull()) return@withLock false
            val records = ledger.records.toMutableMap()
            val pending = ledger.pending.toMutableSet()
            var applied = false
            fun acceptRemote(entry: HouseholdRecord): Boolean {
                val local = records[entry.key]
                val initialDefault = entry.kind == "profile" && entry.profile == "default" && entry.key !in knownKeys &&
                    queries.getProfile(account, "default").executeAsOneOrNull()?.let { it.name == "Default" && it.pin.isNullOrBlank() } == true
                val order = local?.let { compareHouseholdRecords(entry, it) } ?: 1
                if (order < 0 && !initialDefault) {
                    pending.add(entry.key)
                    return false
                }
                pending.remove(entry.key)
                val retryPin = order == 0 && force && entry.kind == "profile" &&
                    queries.getProfile(account, entry.profile).executeAsOneOrNull()?.pin == REMOTE_PIN_REQUIRED
                // The server compares only revision, deletion and data. Its stored explicit
                // verdict wins a tie without generating another edit or upload.
                val newVerdict = entry.kind == "progress" && entry.verifiedWatched != null &&
                    entry.verifiedWatched != local?.verifiedWatched
                if (order == 0 && !initialDefault && !retryPin && !newVerdict) return false
                records[entry.key] = entry
                applied = true
                return true
            }
            // Profile application can fetch a PIN. Finish network calls before locking SQLite.
            val (progress, others) = remote.partition { it.kind == "progress" }
            val (profiles, rows) = others.partition { it.kind == "profile" }
            for (entry in profiles) if (acceptRemote(entry)) applyRemoteProfile(account, entry, token)
            // A first sign-in can bring thousands of entries. One write per entry kept the
            // database busy for minutes, while the account's connections waited behind it.
            for (batch in rows.chunked(REMOTE_ROWS_PER_TRANSACTION)) {
                if (account != userIds.currentUserIdOrNull()) return@withLock false
                database.transaction {
                    for (entry in batch) if (acceptRemote(entry)) applyRemoteRow(account, entry)
                }
                yield()
            }
            if (account != userIds.currentUserIdOrNull()) return@withLock false
            // A profile switch during GET must not cause unrelated rows from the
            // other profile to be published. Recheck only its conflicting keys.
            val conflicts = progress.filter { it.profile != active && records[it.key] != it }
            val conflictKeys = conflicts.mapTo(mutableSetOf()) { it.key }
            database.transaction {
                // Player writes bypass the sync mutex. Recheck playback and removals after
                // GET, and commit any winning remote rows and the outbox together.
                val live = mutableMapOf<String, HouseholdRecord>()
                collectProgress(account, active, live)
                for (profile in conflicts.map { it.profile }.distinct()) {
                    collectProgress(account, profile, live, conflictKeys)
                }
                captureChanges(live, records, pending) {
                    it.kind == "progress" && (it.profile == active || it.key in conflictKeys)
                }
                for (entry in progress) if (acceptRemote(entry)) applyRemoteProgress(account, entry)
                val merged = HouseholdLedger(records, pending)
                if (merged != ledger) persistLedger(account, merged)
            }
            if (person == userIds.currentDataUserId()) _state.value = _state.value.copy(pendingChanges = pending.size)
            // Send only changed items. Retain tombstones so stale/offline clients cannot revive removed items.
            for (batch in pending.toList().chunked(40)) {
                if (account != userIds.currentUserIdOrNull()) return@withLock false
                val sent = batch.associateWith { json.encodeToString(records.getValue(it)) }
                val reply = api.patchAccountSettings(token, sent)
                if (account != userIds.currentUserIdOrNull()) return@withLock false
                // PATCH returns the merged account. A concurrent rewind or deletion can win
                // despite HTTP success. Ignore unrelated keys, exact echoes and legacy omissions.
                val patchConflicts = batch.mapNotNull { key ->
                    val local = records.getValue(key)
                    if (local.kind != "progress") return@mapNotNull null
                    val raw = reply.settings[key] ?: return@mapNotNull null
                    if (raw == sent[key]) return@mapNotNull null
                    remoteRecord(key, raw)?.takeIf { it.kind == "progress" && it != local }
                }
                database.transaction {
                    pending.removeAll(sent.keys)
                    if (patchConflicts.isNotEmpty()) {
                        // Player writes bypass this mutex. Never acknowledge or replace a new
                        // local edit made while PATCH was in flight. Compare it on the next pull.
                        val keys = patchConflicts.mapTo(mutableSetOf()) { it.key }
                        val current = mutableMapOf<String, HouseholdRecord>()
                        for (profile in patchConflicts.map { it.profile }.distinct()) {
                            collectProgress(account, profile, current, keys)
                        }
                        captureChanges(current, records, pending) { it.key in keys }
                        for (entry in patchConflicts) {
                            if (entry.key !in pending && acceptRemote(entry)) applyRemoteProgress(account, entry)
                        }
                    }
                    persistLedger(account, HouseholdLedger(records, pending))
                }
            }
            lastFetchAt = Clock.System.now().toEpochMilliseconds()
            lastFetchScope = person
            appliedReply = replyFingerprint(snapshot)
            complete = true
            if (person == userIds.currentDataUserId()) _state.value = HouseholdSyncState(lastSyncedAt = now,
                pendingChanges = pending.size, personalDataUserId = person)
            if (applied) notifier.notifyRefresh(now)
            true
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (person == userIds.currentDataUserId()) _state.value = _state.value.copy(syncing = false, error = "Profile sync will retry. Check your connection.")
            false
        } finally {
            if (!complete) localChanged = true
            if (_state.value.personalDataUserId == person) {
                _state.value = if (person == userIds.currentDataUserId()) _state.value.copy(syncing = false)
                    else HouseholdSyncState(personalDataUserId = userIds.currentDataUserId())
            }
        }
    } }

    private fun replyFingerprint(body: String): Long {
        var hash = -3750763034362895579L
        for (character in body) hash = (hash xor character.code.toLong()) * 1099511628211L
        return hash
    }

    private fun remoteRecord(key: String, value: String): HouseholdRecord? =
        runCatching { json.decodeFromString<RemoteHouseholdRecord>(value).toRecord() }
            .getOrNull()?.takeIf { it.key == key && validRecord(it) && it.hasUsableProgress() }

    // An envelope without a bookmark is neither a rewind to zero nor a deletion.
    // Accept zero for unknown duration, and keep legacy optional metadata optional.
    private fun HouseholdRecord.hasUsableProgress(): Boolean {
        if (kind != "progress" || deleted) return true
        fun validNumber(field: String) = (data[field] as? JsonPrimitive)?.longOrNull?.let { it >= 0L } == true
        // A nested value in a scalar field would throw while applying the whole batch.
        return validNumber("position") && validNumber("duration") &&
            data.none { (key, value) -> key in PROGRESS_METADATA && value !is JsonPrimitive }
    }

    private fun readLedger(account: String) = ledgerStore.read(account)
        ?.let { json.decodeFromString<HouseholdLedger>(it) } ?: HouseholdLedger()
    private fun persistLedger(account: String, ledger: HouseholdLedger) = ledgerStore.write(account, json.encodeToString(ledger))

    private fun captureLocal(account: String, ledger: HouseholdLedger, active: String): HouseholdLedger {
        val records = ledger.records.toMutableMap(); val pending = ledger.pending.toMutableSet()
        val now = Clock.System.now().toEpochMilliseconds()
        val profiles = queries.getAllProfiles(account).executeAsList()
        val profileIds = profiles.map { it.id }.toSet()
        val live = mutableMapOf<String, HouseholdRecord>()
        profiles.forEach { p ->
            val data = buildJsonObject {
                put("name", p.name); put("avatar", p.avatar_index); put("createdAt", p.created_at)
                put("protected", !p.pin.isNullOrBlank())
                put("pinRevision", queries.getPreference(account, "household_profile_pin_revision_${p.id}").executeAsOneOrNull()?.toLongOrNull() ?: 0L)
                p.max_content_rating?.let { put("rating", it) }
            }
            val entry = HouseholdRecord(p.id, "profile", p.id, p.created_at, data = data)
            live[entry.key] = entry
        }
        val person = profileDataUserId(account, active)
        collectProgress(account, active, live)
        queries.getAllHistory(person).executeAsList().forEach { h ->
            val data = buildJsonObject {
                put("mediaId", h.media_id); put("mediaType", h.media_type); put("title", h.title)
                h.poster_url?.let { put("poster", it) }; h.backdrop_url?.let { put("backdrop", it) }
                put("watchedAt", h.watched_at); put("duration", h.duration_watched_ms)
                h.season_number?.let { put("season", it) }; h.episode_number?.let { put("episode", it) }
                h.show_title?.let { put("show", it) }
            }
            val entry = HouseholdRecord(active, "history", h.id, h.watched_at, data = data)
            live[entry.key] = entry
        }
        queries.getAllWatchlist(person).executeAsList().forEach { w ->
            val data = buildJsonObject {
                put("mediaType", w.media_type); put("title", w.title); put("tmdb", w.tmdb_id)
                w.imdb_id?.let { put("imdb", it) }; w.poster_url?.let { put("poster", it) }
                w.backdrop_url?.let { put("backdrop", it) }; w.rating?.let { put("rating", it) }
                w.year?.let { put("year", it) }; w.genres?.let { put("genres", it) }
                put("addedAt", w.added_at); put("order", w.sort_order)
            }
            val entry = HouseholdRecord(active, "watchlist", w.media_id, w.added_at, data = data)
            live[entry.key] = entry
        }
        NAVIGATION_KEYS.forEach { key ->
            val value = queries.readPreferenceSafely(person, key)
            if (value != null) {
                val entry = HouseholdRecord(active, "navigation", key, now, data = buildJsonObject { put("value", value) })
                live[entry.key] = entry
            }
        }
        // Removal is a separate profile preference: retain bookmarks and watched
        // episodes, and sync the decision even when another device imports progress.
        queries.matchingPreferenceKeys(person, CONTINUE_WATCHING_HIDDEN_PREFIX + "*").executeAsList()
            .forEach { key ->
                val entry = HouseholdRecord(active, CONTINUE_VISIBILITY_KIND,
                    key.removePrefix(CONTINUE_WATCHING_HIDDEN_PREFIX), now,
                    data = buildJsonObject { put("hidden", true) })
                live[entry.key] = entry
            }
        captureChanges(live, records, pending) {
            // Request links have their own durable writes and explicit unlink records.
            if (it.kind == "profile") it.profile !in profileIds
            else it.profile == active && it.kind != SEERR_SITE_LINK_KIND
        }
        return HouseholdLedger(records, pending)
    }

    private fun collectProgress(
        account: String,
        profile: String,
        live: MutableMap<String, HouseholdRecord>,
        keys: Set<String>? = null,
    ) {
        queries.getAllProgressWithCoverage(profileDataUserId(account, profile)).executeAsList().forEach { p ->
            if (keys != null && "household_v1:$profile:progress:${p.media_id}" !in keys) return@forEach
            val data = buildJsonObject {
                put("mediaType", p.media_type); put("title", p.title)
                p.poster_url?.let { put("poster", it) }; p.backdrop_url?.let { put("backdrop", it) }
                put("position", p.position_ms); put("duration", p.duration_ms); put("updatedAt", p.updated_at)
                p.season_number?.let { put("season", it) }; p.episode_number?.let { put("episode", it) }
                p.show_title?.let { put("show", it) }
            }
            val entry = HouseholdRecord(profile, "progress", p.media_id, p.updated_at, data = data,
                verifiedWatched = p.verified_completed?.let { it == 1L })
            live[entry.key] = entry
        }
    }

    private fun captureChanges(
        live: Map<String, HouseholdRecord>,
        records: MutableMap<String, HouseholdRecord>,
        pending: MutableSet<String>,
        checkRemoval: (HouseholdRecord) -> Boolean,
    ) {
        val now = Clock.System.now().toEpochMilliseconds()
        for ((key, entry) in live) {
            val old = records[key]
            // Adopting the optional field on an old ledger is not a new playback event.
            val completionChanged = old?.verifiedWatched != null && entry.verifiedWatched != null &&
                entry.verifiedWatched != old.verifiedWatched
            if (old == null || old.deleted || old.data != entry.data || completionChanged) {
                // SQL artwork backfills deliberately leave updated_at alone. Keep the
                // existing ledger (including any pending edit) until playback changes.
                if (entry.kind == "progress" && old != null && !old.deleted && !completionChanged &&
                    PROGRESS_FIELDS.all { old.data[it] == entry.data[it] }) continue
                records[key] = entry.copy(changedAt = if (old == null) entry.changedAt
                    else if (entry.kind == "progress") maxOf(entry.changedAt, old.changedAt + 1)
                    else maxOf(entry.changedAt, now, old.changedAt + 1))
                pending += key
            }
        }
        for (slot in records.entries) {
            val old = slot.value
            if (checkRemoval(old) && !old.deleted && slot.key !in live) {
                slot.setValue(old.copy(changedAt = maxOf(now, old.changedAt + 1), deleted = true,
                    data = JsonObject(emptyMap()), verifiedWatched = null))
                pending += slot.key
            }
        }
    }

    suspend fun exportLibraryBackup(expectedAccount: String): String = withContext(ioDispatcher) { mutex.withLock {
        val account = userIds.currentUserIdOrNull() ?: error("Sign in before backing up.")
        check(account.equals(expectedAccount, ignoreCase = true)) { "Account changed. Try again." }
        var captured = HouseholdLedger()
        val profiles = queries.getAllProfiles(account).executeAsList()
        profiles.forEach { captured = captureLocal(account, captured, it.id) }
        val preferences = profiles.flatMap { profile ->
            queries.getPreferenceKeys(profileDataUserId(account, profile.id)).executeAsList()
                .filter { it in com.torve.data.sync.BACKUP_PREFERENCE_KEYS }
                .mapNotNull { key ->
                    val value = queries.readPreferenceSafely(profileDataUserId(account, profile.id), key)
                    value?.takeIf { com.torve.data.sync.safeBackupPreference(key, it) }
                        ?.let { LibraryBackupPreference(profile.id, key, it) }
                }
        }
        check(account == userIds.currentUserIdOrNull()) { "Account changed. Try again." }
        json.encodeToString(LibraryBackup(exportedAt = Clock.System.now().toEpochMilliseconds(),
            records = captured.records.values.mapNotNull { it.forBackup() }, preferences = preferences).validate())
    } }

    /** Explicit restore supersedes old sync records, and keeps credentials, PINs and sources local. */
    suspend fun restoreLibraryBackup(raw: String, expectedAccount: String): Unit = withContext(ioDispatcher) { mutex.withLock {
        require(raw.length <= 2_000_000) { "Backup is too large." }
        val backup = Json { ignoreUnknownKeys = false }.decodeFromString<LibraryBackup>(raw).validate()
        val account = userIds.currentUserIdOrNull() ?: error("Sign in before restoring.")
        check(account.equals(expectedAccount, ignoreCase = true)) { "Account changed. Try again." }
        val token = auth.getValidAccessTokenForUser(account) ?: error("Sign in again before restoring.")
        check(account == userIds.currentUserIdOrNull()) { "Account changed. Try again." }
        // A backup never carries PINs. A missing protected profile must recover its
        // current account PIN before any mutation, rather than becoming inaccessible.
        val recoveredPins = mutableMapOf<String, String>()
        for (entry in backup.records.filter { it.kind == "profile" }) {
            if (entry.data["protected"]?.jsonPrimitive?.booleanOrNull == true &&
                queries.getProfile(account, entry.profile).executeAsOneOrNull() == null) {
                recoveredPins[entry.profile] = api.getIntegrationCredentials(token, "HOUSEHOLD_PIN:${entry.profile}")
                    ?.get("pin")?.takeIf { it.isNotBlank() && it != REMOTE_PIN_REQUIRED }
                    ?: error("BACKUP_PROFILE_PIN_UNAVAILABLE")
            }
        }
        check(account == userIds.currentUserIdOrNull()) { "Account changed. Try again." }
        val remotePrefs = backup.preferences.filter { com.torve.data.account.AccountSettingsSyncPolicy.isSharedKey(it.key) }
            .flatMap { pref -> com.torve.data.account.AccountSettingsSyncPolicy.outgoingRemoteSettings(
                if (pref.profile == "default") pref.key else "profilepref_v1:${pref.profile}:${pref.key}", pref.value).entries }
            .associate { it.key to it.value }
        if (remotePrefs.isNotEmpty()) api.patchAccountSettings(token, remotePrefs)
        check(account == userIds.currentUserIdOrNull()) { "Account changed. Nothing was restored on this device." }
        var ledger = readLedger(account)
        queries.getAllProfiles(account).executeAsList().forEach { ledger = captureLocal(account, ledger, it.id) }
        val records = ledger.records.toMutableMap()
        val pending = ledger.pending.toMutableSet()
        val profiles = backup.records.filter { it.kind == "profile" }.map { it.profile }.toSet()
        val savedKeys = backup.records.map { it.key }.toSet()
        val now = Clock.System.now().toEpochMilliseconds()
        val restoreRecords = backup.records.map { entry ->
            entry.copy(changedAt = maxOf(now, (records[entry.key]?.changedAt ?: 0) + 1))
        } + records.values.filter { it.profile in profiles && it.kind != "profile" && it.kind != SEERR_SITE_LINK_KIND && !it.deleted && it.key !in savedKeys }
            .map { it.copy(changedAt = maxOf(now, it.changedAt + 1), deleted = true,
                data = JsonObject(emptyMap()), verifiedWatched = null) }
        database.transaction {
            // Preserve other profiles added since the snapshot and every existing connection.
            restoreRecords.sortedBy { if (it.kind == "profile") 0 else 1 }.forEach { entry ->
                applyBackupRecord(account, entry, recoveredPins)
                records[entry.key] = entry
                pending += entry.key
            }
            for (pref in backup.preferences) queries.setPreference(profileDataUserId(account, pref.profile), pref.key, pref.value)
            persistLedger(account, HouseholdLedger(records, pending))
        }
        notifier.notifyRefresh(now)
    } }

    private fun applyBackupRecord(account: String, entry: HouseholdRecord, recoveredPins: Map<String, String>) {
        val person = profileDataUserId(account, entry.profile)
        val d = entry.data
        fun s(key: String) = d[key]?.jsonPrimitive?.contentOrNull
        fun n(key: String) = d[key]?.jsonPrimitive?.longOrNull
        when (entry.kind) {
            "profile" -> {
                val existing = queries.getProfile(account, entry.profile).executeAsOneOrNull()
                val protected = d["protected"]?.jsonPrimitive?.booleanOrNull == true
                val pin = if (existing != null) existing.pin else recoveredPins[entry.profile].takeIf { protected }
                queries.insertProfile(account, entry.profile, s("name") ?: "Profile", n("avatar") ?: 0,
                    existing?.is_active ?: if (entry.profile == "default") 1 else 0, pin,
                    if (!existing?.pin.isNullOrBlank()) existing?.max_content_rating else s("rating"), n("createdAt") ?: 0)
            }
            "progress" -> applyRemoteProgress(account, entry, restoring = true)
            "history" -> if (entry.deleted) queries.deleteHistory(person, entry.id) else
                queries.insertHistory(person, entry.id, s("mediaId") ?: error("Missing media ID"), s("mediaType") ?: "movie",
                    s("title") ?: "", null, null, n("watchedAt") ?: 0, n("duration") ?: 0, n("season"), n("episode"), s("show"))
            "watchlist" -> if (entry.deleted) queries.removeFromWatchlist(person, entry.id) else
                queries.insertWatchlistItem(person, entry.id, s("mediaType") ?: "movie", n("tmdb") ?: 0, s("imdb"), s("title") ?: "",
                    null, null, d["rating"]?.jsonPrimitive?.doubleOrNull, n("year"), s("genres"), n("addedAt") ?: 0, n("order") ?: 0)
        }
    }

    private suspend fun flushPins(account: String, token: String) {
        val queued = queries.getPreference(account, PIN_QUEUE).executeAsOneOrNull().orEmpty().split('|').filter { it.isNotBlank() }
        val sentRevisions = mutableMapOf<String, String?>()
        for (profile in queued) {
            val revision = queries.getPreference(account, "household_profile_pin_revision_$profile").executeAsOneOrNull()
            val pin = queries.getProfile(account, profile).executeAsOneOrNull()?.pin
            val type = "HOUSEHOLD_PIN:$profile"
            if (pin.isNullOrBlank()) check(api.deleteIntegration(token, type)) { "PIN removal sync failed" }
            else check(api.saveIntegration(token, type, com.torve.data.account.SaveIntegrationRequest(
                integrationType = type, storageMode = "account", credentials = mapOf("pin" to pin),
                displayIdentifier = "Profile PIN", config = mapOf("torve_profile_id" to profile),
            ))) { "PIN sync failed" }
            sentRevisions[profile] = revision
        }
        val remaining = queries.getPreference(account, PIN_QUEUE).executeAsOneOrNull().orEmpty().split('|').filter { it.isNotBlank() }
            .filter { profile -> profile !in sentRevisions || sentRevisions[profile] != queries.getPreference(account, "household_profile_pin_revision_$profile").executeAsOneOrNull() }
        if (remaining.isEmpty()) queries.deletePreference(account, PIN_QUEUE)
        else queries.setPreference(account, PIN_QUEUE, remaining.joinToString("|"))
    }

    private fun applyRemoteRow(account: String, entry: HouseholdRecord) {
        val person = profileDataUserId(account, entry.profile)
        val d = entry.data
        fun s(key: String) = d[key]?.jsonPrimitive?.contentOrNull
        fun n(key: String) = d[key]?.jsonPrimitive?.longOrNull
        when (entry.kind) {
            SEERR_SITE_LINK_KIND -> {
                val site = entry.seerrSite() ?: return
                val existing = decodeSeerrRequestSiteLinks(queries.readPreferenceSafely(person, SEERR_REQUEST_SITE_LINKS_KEY))
                val updated = if (entry.deleted) existing - site else existing + (site to (entry.seerrLink() ?: return))
                queries.setPreference(person, SEERR_REQUEST_SITE_LINKS_KEY, json.encodeToString(updated))
            }
            CONTINUE_VISIBILITY_KIND -> {
                val key = CONTINUE_WATCHING_HIDDEN_PREFIX + entry.id
                if (entry.deleted) queries.deletePreference(person, key)
                else queries.setPreference(person, key, "true")
            }
            "navigation" -> if (entry.id in NAVIGATION_KEYS) {
                if (entry.deleted) queries.deletePreference(person, entry.id)
                else s("value")?.let { queries.setPreference(person, entry.id, it) }
            }
            "history" -> if (entry.deleted) queries.deleteHistory(person, entry.id) else
                queries.insertHistory(person, entry.id, s("mediaId") ?: return, s("mediaType") ?: "movie", s("title") ?: "",
                    s("poster"), s("backdrop"), n("watchedAt") ?: 0, n("duration") ?: 0, n("season"), n("episode"), s("show"))
            "watchlist" -> if (entry.deleted) queries.removeFromWatchlist(person, entry.id) else
                queries.insertWatchlistItem(person, entry.id, s("mediaType") ?: "movie", n("tmdb") ?: return, s("imdb"),
                    s("title") ?: "", s("poster"), s("backdrop"), d["rating"]?.jsonPrimitive?.doubleOrNull, n("year"),
                    s("genres"), n("addedAt") ?: 0, n("order") ?: 0)
        }
    }

    /** Can fetch a PIN, so it must stay outside a database transaction. */
    private suspend fun applyRemoteProfile(account: String, entry: HouseholdRecord, token: String) {
        if (entry.deleted) {
            if (entry.profile != "default") queries.deleteProfile(account, entry.profile)
            return
        }
        val d = entry.data
        fun s(key: String) = d[key]?.jsonPrimitive?.contentOrNull
        fun n(key: String) = d[key]?.jsonPrimitive?.longOrNull
        val existing = queries.getProfile(account, entry.profile).executeAsOneOrNull()
        val protected = d["protected"]?.jsonPrimitive?.booleanOrNull == true
        val pin = if (protected) runCatching { api.getIntegrationCredentials(token, "HOUSEHOLD_PIN:${entry.profile}")?.get("pin") }.getOrNull()
            ?: REMOTE_PIN_REQUIRED else null
        if (account != userIds.currentUserIdOrNull()) return
        queries.insertProfile(account, entry.profile, s("name") ?: "Profile", n("avatar") ?: 0,
            existing?.is_active ?: if (entry.profile == "default") 1L else 0L, pin, s("rating"), n("createdAt") ?: 0)
        queries.setPreference(account, "household_profile_pin_revision_${entry.profile}", (n("pinRevision") ?: 0L).toString())
    }

    private fun applyRemoteProgress(account: String, entry: HouseholdRecord, restoring: Boolean = false) {
        val person = profileDataUserId(account, entry.profile)
        val prior = queries.getProgress(person, entry.id).executeAsOneOrNull()
        if (entry.deleted) {
            // A series has one current bookmark but separate evidence for each episode.
            if (prior != null) queries.deleteEpisodePlaybackCoverage(person, entry.id,
                prior.season_number ?: -1, prior.episode_number ?: -1)
            queries.deleteProgressByMediaId(person, entry.id)
            return
        }
        fun s(key: String) = entry.data[key]?.jsonPrimitive?.contentOrNull
        fun n(key: String) = entry.data[key]?.jsonPrimitive?.longOrNull
        val type = s("mediaType") ?: "movie"
        val season = n("season")
        val episode = n("episode")
        val duration = n("duration") ?: 0
        val local = queries.getPlaybackCoverage(person, entry.id, type, season ?: -1, episode ?: -1).executeAsOneOrNull()
        val compatible = local?.takeIf { kotlin.math.abs(it.duration_ms - duration) <= 2_000 }
        val completed = entry.verifiedWatched?.let { if (it) 1L else 0L }
        if (completed != null) {
            // Preserve measured ranges on normal advances and rewinds. A changed completion
            // ends the previous cycle. The remote verdict supplies no local decoder samples.
            if (compatible?.completed != completed) queries.upsertPlaybackCoverage(person, entry.id, type,
                season ?: -1, episode ?: -1, duration, compatible?.expected_runtime_ms ?: 0, "[]", completed)
        } else if (local != null && (compatible == null || local.completed == 1L || local.ranges_json == "[]")) {
            // Legacy records carry no verdict. Keep compatible unfinished local evidence only.
            queries.deleteEpisodePlaybackCoverage(person, entry.id, season ?: -1, episode ?: -1)
        }
        val artwork = prior?.takeIf { !restoring && it.media_type == type }
        queries.upsertProgress(person, entry.id, type, s("title") ?: "",
            s("poster") ?: artwork?.poster_url, s("backdrop") ?: artwork?.backdrop_url,
            n("position") ?: 0, duration, season, episode, s("show"), n("updatedAt") ?: if (restoring) 0 else entry.changedAt)
    }

    companion object {
        private val PROGRESS_METADATA = setOf("mediaType", "season", "episode", "updatedAt", "title", "poster", "backdrop", "show")
        private val PROGRESS_FIELDS = listOf("mediaType", "season", "episode", "position", "duration", "updatedAt")
        val NAVIGATION_KEYS = setOf("custom_sections", "search_saved_lists_v1", "search_home_lists_v1", "web_replays_v1_settings")
        const val LEDGER = "household_sync_ledger_v1"
        private const val PIN_QUEUE = "household_sync_pin_queue_v1"
        private const val REMOTE_ROWS_PER_TRANSACTION = 200
        const val REMOTE_PIN_REQUIRED = "__remote_pin_required__"
    }
}

internal const val SEERR_SITE_LINK_KIND = "seerr_site_link"
internal const val CONTINUE_VISIBILITY_KIND = "continue_visibility"

private fun HouseholdRecord.seerrSite(): String? {
    val site = (data["site"] as? JsonPrimitive)?.contentOrNull ?: return null
    return site.takeIf { normalizeSeerrRequestSite(it) == it && seerrRequestSiteId(it) == id }
}

private fun HouseholdRecord.seerrLink(): SyncedSeerrServerLink? = data["link"]?.let {
    runCatching { Json.decodeFromJsonElement<SyncedSeerrServerLink>(it) }.getOrNull()?.takeIf(SyncedSeerrServerLink::isValid)
}

private val householdProfilePattern = Regex("[A-Za-z0-9_-]{1,64}")

internal fun validRecord(record: HouseholdRecord): Boolean =
    record.profile.matches(householdProfilePattern) && record.id.isNotBlank() && record.id.length <= 300 &&
        record.changedAt >= 0 && when (record.kind) {
            SEERR_SITE_LINK_KIND -> record.seerrSite() != null && (record.deleted || record.seerrLink() != null)
            CONTINUE_VISIBILITY_KIND -> (record.id.startsWith("MOVIE:") || record.id.startsWith("SERIES:")) &&
                (record.deleted || (record.data["hidden"] as? JsonPrimitive)?.booleanOrNull == true)
            "profile", "progress", "history", "watchlist", "navigation" -> true
            else -> false
        }
