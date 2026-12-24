package com.torve.presentation.channels
import com.torve.presentation.settings.OptionalAppFeature
import com.torve.presentation.settings.isAppFeatureEnabled

import com.torve.domain.model.EnrichedChannel
import com.torve.domain.model.EpgData
import com.torve.domain.model.EpgProgramme
import com.torve.domain.model.ChannelCategory
import com.torve.domain.model.Channel
import com.torve.domain.model.ChannelContentType
import com.torve.domain.model.ChannelPlaylist
import com.torve.domain.model.LiveTvEpgResolver
import com.torve.domain.model.PlaylistType
import com.torve.domain.model.PlaylistGuideSelection
import com.torve.domain.repository.PlaylistCountryChoice
import com.torve.domain.repository.PlaylistEditException
import com.torve.domain.model.channelIdentityCandidates
import com.torve.domain.model.channelMatchesIdentity
import com.torve.domain.model.canonicalEpgChannelKey
import com.torve.domain.model.programmesForEpgChannel
import com.torve.domain.model.stableChannelId
import com.torve.domain.player.LiveAudioOutputMode
import com.torve.data.channels.CatchupResolver
import com.torve.data.channels.PlaylistImportException
import com.torve.presentation.error.defaultMessage
import com.torve.data.channels.XtreamAccountRejected
import com.torve.data.replays.launchWhenPlaybackIdle
import com.torve.presentation.error.UserFacingError
import com.torve.presentation.error.toUserFacingError
import com.torve.data.auth.AuthClient
import com.torve.domain.repository.ChannelRepository
import com.torve.domain.repository.DeviceLocalSettingsRepository
import com.torve.domain.repository.PreferencesRepository
import com.torve.util.ioDispatcher
import com.torve.util.mainDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock
import kotlin.time.TimeSource

private const val KEY_CHANNELS_AUDIO_PASSTHROUGH = "channels_audio_passthrough_enabled"
private const val KEY_CHANNELS_PREFER_SURROUND = "channels_prefer_surround_codecs"
private const val KEY_CHANNELS_AUDIO_OUTPUT_MODE = "channels_live_audio_output_mode"
private const val KEY_CHANNELS_SELECTED_PLAYLIST = "channels_selected_playlist"
private const val KEY_CHANNELS_SELECTED_GROUP_PREFIX = "channels_selected_group_"
private const val KEY_CHANNELS_SELECTED_CHANNEL_PREFIX = "channels_selected_channel_"
private const val KEY_CHANNELS_LAST_WATCHED_CHANNEL_PREFIX = "channels_last_watched_channel_"
private const val KEY_CHANNELS_BOOTSTRAP_SELECTED_PLAYLIST_PREFIX = "channels_bootstrap_selected_playlist_"
private const val KEY_CHANNELS_BOOTSTRAP_CATEGORIES_PREFIX = "channels_bootstrap_categories_"
// Bumped 2026-05-05: was 160, which silently truncated the EPG grid on
// playlists with hundreds of live channels. Desktop has no memory
// constraint that justifies the old phone-era cap. 1000 is generous
// while still defending against pathological 10k-channel lists.
private const val MAX_GUIDE_CHANNELS_IN_STATE = 1000
private const val MAX_FULL_PLAYLIST_LOAD_IN_STATE = 5_000L
private const val EPG_DEBUG_LOG_ENABLED = false

class ChannelsViewModel(
    private val channelRepo: ChannelRepository,
    private val prefsRepo: PreferencesRepository,
    private val localSettingsRepo: DeviceLocalSettingsRepository? = null,
    private val catchupResolver: CatchupResolver = CatchupResolver(),
    private val backgroundDispatcher: kotlinx.coroutines.CoroutineDispatcher = ioDispatcher,
    private val playlistBackup: com.torve.presentation.session.AccountSessionCoordinator? = null,
    private val settingsRefreshNotifier: com.torve.presentation.settings.SettingsRefreshNotifier? = null,
    /**
     * Optional EPG correction surfaces. When wired (default in
     * production via Koin), guide builds apply the persisted offset +
     * tvg-id remap and the live page surfaces a stale-EPG banner.
     * Null in tests / older platforms keeps the legacy code path
     * byte-equivalent.
     */
    private val epgCorrectionRepository: com.torve.data.recording.EpgCorrectionRepository? = null,
    private val epgCorrectionViewModel: com.torve.presentation.recording.EpgCorrectionViewModel? = null,
    private val stateRelay: ChannelsStateRelay? = null,
    private val family: com.torve.data.profile.FamilyControls? = null,
    private val playlistGuides: com.torve.data.channels.PlaylistGuideStore? = null,
    private val countryImport: CountryImport? = null,
) {
    /** Lists whose country question was closed; it stays available from the channel screen and Settings. */
    /** Closed first questions with their ticks, so opening one again does not start over. */
    private val postponedCountrySetups = mutableMapOf<String, Set<String>>()
    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private val _state = family?.let { com.torve.data.profile.ProfilePolicyStateFlow(it, ChannelsUiState()) } ?: MutableStateFlow(ChannelsUiState())
    val state: StateFlow<ChannelsUiState> = _state.asStateFlow()

    private val searchQueryFlow = MutableStateFlow("")
    private var guideJob: Job? = null
    private var epgRefreshJob: Job? = null
    private var startupJob: Job? = null
    private var backgroundRefreshJob: Job? = null
    private var epgRefreshRequestId: Long = 0L
    private var catalogLoadJob: Job? = null
    private var manualRefreshJob: Job? = null
    private var importJob: Job? = null
    private var hydrationJob: Job? = null
    private var selectionWriteJob: Job? = null
    private var selectionRevision = 0L
    private var accountRevision = 0L
    private var savedPlaylistSyncJob: Job? = null
    private var categoryLoadJob: Job? = null
    private var categorySelectionGeneration = 0L
    // Identifies the existing guide in state, never a second cache of programme or channel data.
    private data class GroupGuide(val playlist: String, val group: String, val generation: Long, val source: String)
    private var activeGroupGuide: GroupGuide? = null
    private var channelSelectionJob: Job? = null
    private val selectedChannelWriteMutex = Mutex()
    private var startupPhase = "idle"
    private val liveCategoryCountsMutex = Mutex()
    private val favoriteMutationMutex = Mutex()
    private var cachedLiveCategoryCountsByPlaylist: Map<String, List<Pair<String, Long>>> = emptyMap()
    private var rawLiveCategoryTitlesByPlaylist: Map<String, Map<String, List<String>>> = emptyMap()

    init {
        stateRelay?.attach(state)
        println("CHANNELS_VM_INIT: ChannelsViewModel created")
        // Unrelated settings refreshes must leave a loaded channels catalog alone.
        // ── TiviMate-style cache-first startup ──
        // Single orchestrated sequence: restore cache → load prefs → load playlists.
        // All DB/prefs IO runs on backgroundDispatcher. Only _state.update touches Main.
        startupJob = scope.launch {
            val initStartMs = Clock.System.now().toEpochMilliseconds()
            if (!prefsRepo.isAppFeatureEnabled(OptionalAppFeature.CHANNELS)) return@launch
            startupPhase = "cache_restore"

            // Phase 1: Restore cached categories from preferences (no DB, instant).
            val bootstrapUserId = withContext(backgroundDispatcher) { currentBootstrapUserId() }
            val cachedPlaylistId = withContext(backgroundDispatcher) {
                prefsRepo.getString(KEY_CHANNELS_SELECTED_PLAYLIST)
                    ?: bootstrapUserId?.let { userId ->
                        localSettingsRepo?.getString(channelsBootstrapSelectedPlaylistKey(userId))
                    }
            }
            val cachedCategoriesJson = withContext(backgroundDispatcher) {
                prefsRepo.getString(KEY_CACHED_CATEGORIES)
                    ?: bootstrapUserId?.let { userId ->
                        localSettingsRepo?.getString(channelsBootstrapCategoriesKey(userId))
                    }
            }
            val cachedCategories = parseCachedCategories(cachedCategoriesJson)
                .filterNot { isVodCategoryName(it.name) }
            val hasCachedCatalog = cachedPlaylistId != null && cachedCategories.isNotEmpty()
            if (hasCachedCatalog) {
                val restoredGroup = withContext(backgroundDispatcher) {
                    resolveRestoredGroup(cachedPlaylistId.orEmpty(), null, cachedCategories.map { it.name }.toSet(), true)
                }
                _state.update {
                    it.copy(
                        selectedPlaylistId = cachedPlaylistId,
                        categories = cachedCategories,
                        allCategories = cachedCategories,
                        selectedGroup = restoredGroup,
                        isLoading = false,
                        isLoadingChannels = false,
                    )
                }
                val cacheMs = Clock.System.now().toEpochMilliseconds() - initStartMs
                println("STARTUP[${cacheMs}ms] cache_restore: ${cachedCategories.size} categories — UI ready")
            } else {
                println("STARTUP[0ms] cache_restore: no cached categories — will query DB")
            }

            // Phase 2: Load prefs (filters, hidden items, audio settings) — serialized on IO.
            startupPhase = "prefs_load"
            withContext(backgroundDispatcher) { migrateOldPreferenceKeys() }
            loadSavedFiltersSync()
            loadHiddenItemsSync()
            loadAudioSettingsSync()
            val prefsMs = Clock.System.now().toEpochMilliseconds() - initStartMs
            println("STARTUP[${prefsMs}ms] prefs_load: complete")

            // Phase 3: Load playlist metadata from DB (fast — single row).
            startupPhase = "playlist_load"
            val playlists = withContext(backgroundDispatcher) { channelRepo.getPlaylists() }
            val selectedPlaylistId = withContext(backgroundDispatcher) { resolvePreferredPlaylistId(playlists) }
            // On cache-first startup, mark EPG as a quiet loaded state so neither
            // the "not configured" nor "loading" banners appear. The EPG grid
            // loads channel data on-demand per category — no full guide build needed.
            val selectedPlaylist = playlists.firstOrNull { it.id == selectedPlaylistId }
            val epgSourceUrl = selectedPlaylist.resolveEpgSourceUrl().orEmpty()
            val derivedEpgState = if (epgSourceUrl.isBlank()) {
                EpgState.NotConfigured
            } else {
                EpgState.Loaded(sourceUrl = epgSourceUrl, sourceChannelCount = 0, sourceProgrammeCount = 0, matchedChannelCount = 0, unmatchedChannelCount = 0)
            }
            _state.update {
                val current = if (cachedPlaylistId != selectedPlaylistId) it.withoutCatalog() else it
                current.copy(
                    playlists = playlists,
                    isLoading = false,
                    selectedPlaylistId = selectedPlaylistId,
                    epgState = if (it.epgState == EpgState.NotConfigured) derivedEpgState else it.epgState,
                )
            }
            if (selectedPlaylistId != null) {
                withContext(backgroundDispatcher) {
                    persistSelectedPlaylistId(selectedPlaylistId)
                }
            }
            val playlistMs = Clock.System.now().toEpochMilliseconds() - initStartMs
            println("STARTUP[${playlistMs}ms] playlist_load: ${playlists.size} playlists")

            // Phase 4: If cache was shown, we're done for blocking startup.
            // Kick off deferred DB category verification (non-blocking).
            // If no cache, do the DB category query now.
            val targetPlaylistId = selectedPlaylistId
            if (targetPlaylistId != null) {
                if (hasCachedCatalog && targetPlaylistId == cachedPlaylistId) {
                    // Cache hit — startup is complete. Defer DB verification.
                    startupPhase = "interactive"
                    println("STARTUP[${Clock.System.now().toEpochMilliseconds() - initStartMs}ms] interactive: cache-first startup complete")
                    // Deferred: silently verify categories from DB (won't block UI).
                    // EPG loading happens lazily when the user opens the channels screen
                    // (via TvIptvScreen's LaunchedEffect calling `ensureEpgLoaded`), not
                    // here — calling it here cascades into `buildGuideChannels` ->
                    // `ensureFullPlaylistLoaded` which loads tens of thousands of channels
                    // into memory and hangs the home screen on launch.
                    hydrateInitialCategorySelection(
                        playlistId = targetPlaylistId,
                        previousPlaylistId = null,
                        categories = cachedCategories,
                        restoreSavedState = true,
                    )
                    deferredCategoryVerification(targetPlaylistId)
                } else {
                    // Cache miss or playlist changed — must query DB for categories.
                    startupPhase = "db_category_load"
                    loadPlaylistCatalog(
                        playlistId = targetPlaylistId,
                        restoreSavedState = true,
                        triggerBackgroundRefresh = true,
                        showLoadingUntilRefresh = false,
                    )
                    println("STARTUP[${Clock.System.now().toEpochMilliseconds() - initStartMs}ms] db_category_load: triggered")
                }
            }

            // Phase 5: Load favorites and recent (non-blocking, fire-and-forget)
            loadFavoritesAsync()
            loadRecentlyViewedAsync()
        }
        observeSearch()
        observeAccountSession()
        observeAccountCatalogChanges()
    }

    /**
     * Deferred category verification: after cache-first startup, silently
     * compare cached categories with DB. If different, update state + cache.
     * Runs fully on IO, only touches Main for the final _state.update.
     */
    private fun deferredCategoryVerification(playlistId: String) {
        val revision = selectionRevision
        scope.launchWhenPlaybackIdle launch@{
            val verifyStart = Clock.System.now().toEpochMilliseconds()
            val (visibleDbCategories, allDbCategories) = withContext(backgroundDispatcher) {
                val counts = liveCategoryCounts(playlistId)
                if (counts.isEmpty()) return@withContext emptyList<ChannelCategory>() to emptyList()
                val allCats = CategoryNameCleaner.processCategoryCountsOnly(counts)
                val hiddenLower = _state.value.hiddenCategories.map { it.lowercase() }.toSet()
                allCats.filter { it.name.lowercase() !in hiddenLower } to allCats
            }
            if (revision != selectionRevision || _state.value.selectedPlaylistId != playlistId) return@launch
            val verifyMs = Clock.System.now().toEpochMilliseconds() - verifyStart
            val currentCategories = _state.value.categories
            if (allDbCategories.isNotEmpty() && (visibleDbCategories != currentCategories || allDbCategories != _state.value.allCategories)) {
                _state.update { current ->
                    if (current.selectedPlaylistId != playlistId) current else current.copy(
                        categories = retainLoadedCategoryChannels(current, visibleDbCategories),
                        allCategories = retainLoadedCategoryChannels(current, allDbCategories))
                }
                withContext(backgroundDispatcher) { persistCachedCategoriesNow(allDbCategories) }
                println("STARTUP_DEFERRED[${verifyMs}ms] category_verify: updated visible ${currentCategories.size} -> ${visibleDbCategories.size}, all=${allDbCategories.size}")
            } else {
                println("STARTUP_DEFERRED[${verifyMs}ms] category_verify: cache matches DB (${currentCategories.size} categories)")
            }

            val playlist = _state.value.playlists.firstOrNull { it.id == playlistId }
            val lastUpdated = playlist?.lastUpdated ?: 0L
            val ageMs = Clock.System.now().toEpochMilliseconds() - lastUpdated
            val shouldRefresh = !systemManagesLiveLineup && playlist != null && ageMs > STALE_THRESHOLD_MS
            println("REFRESH_GATE: lastUpdated=$lastUpdated ageMs=$ageMs ageSec=${ageMs / 1000} decision=${if (shouldRefresh) "REFRESH" else "SKIP"}")
            if (shouldRefresh) {
                refreshPlaylistInBackground(
                    playlistId = playlistId,
                    preserveVisibleCatalog = true,
                    restoreSavedState = true,
                    includeEpg = false,
                )
            }
        }
    }

    private fun parseCachedCategories(json: String?): List<ChannelCategory> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            json.split("\n").filter { it.isNotBlank() }.map { line ->
                val parts = line.split("\t")
                ChannelCategory(
                    name = parts[0],
                    channelCount = parts.getOrNull(1)?.toIntOrNull() ?: 0,
                    countryCode = parts.getOrNull(2)?.takeIf { it != "null" },
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private suspend fun persistCachedCategoriesNow(categories: List<ChannelCategory>) {
        val serialized = categories.joinToString("\n") { "${it.name}\t${it.channelCount}\t${it.countryCode}" }
        prefsRepo.setString(KEY_CACHED_CATEGORIES, serialized)
        currentBootstrapUserId()?.let { userId ->
            localSettingsRepo?.setString(channelsBootstrapCategoriesKey(userId), serialized)
        }
    }

    private suspend fun currentBootstrapUserId(): String? {
        return localSettingsRepo
            ?.getString(AuthClient.KEY_AUTH_USER_ID)
            ?.takeIf { it.isNotBlank() }
    }

    private suspend fun persistSelectedPlaylistId(playlistId: String) {
        prefsRepo.setString(KEY_CHANNELS_SELECTED_PLAYLIST, playlistId)
        currentBootstrapUserId()?.let { userId ->
            localSettingsRepo?.setString(channelsBootstrapSelectedPlaylistKey(userId), playlistId)
        }
    }

    private suspend fun removeSelectedPlaylistId() {
        prefsRepo.remove(KEY_CHANNELS_SELECTED_PLAYLIST)
        currentBootstrapUserId()?.let { userId ->
            localSettingsRepo?.remove(channelsBootstrapSelectedPlaylistKey(userId))
            localSettingsRepo?.remove(channelsBootstrapCategoriesKey(userId))
        }
    }

    private fun channelsBootstrapSelectedPlaylistKey(userId: String): String {
        return "$KEY_CHANNELS_BOOTSTRAP_SELECTED_PLAYLIST_PREFIX$userId"
    }

    private fun channelsBootstrapCategoriesKey(userId: String): String {
        return "$KEY_CHANNELS_BOOTSTRAP_CATEGORIES_PREFIX$userId"
    }

    // Synchronous versions of init loaders — called within the serialized init launch.
    // No separate scope.launch; run sequentially on the init coroutine.

    private suspend fun loadSavedFiltersSync() {
        val (countries, xxx) = withContext(backgroundDispatcher) {
            prefsRepo.getString("channels_country_filter") to
                prefsRepo.getString("channels_xxx_enabled")
        }
        _state.update {
            it.copy(
                selectedCountries = countries?.split(",")?.filter { c -> c.isNotBlank() }?.toSet() ?: emptySet(),
                xxxEnabled = xxx == "true",
            )
        }
    }

    private suspend fun loadHiddenItemsSync() {
        val (cats, chs) = withContext(backgroundDispatcher) {
            prefsRepo.getString("channels_hidden_categories") to
                prefsRepo.getString("channels_hidden_channels")
        }
        val rawHiddenChannels = chs?.split("|||")?.filter { c -> c.isNotBlank() }?.toSet() ?: emptySet()
        withContext(backgroundDispatcher) {
            channelRepo.syncHiddenChannelsToDb(rawHiddenChannels)
        }
        val migratedSet = withContext(backgroundDispatcher) {
            channelRepo.getHiddenChannelIds()
        }
        _state.update {
            val hidden = cats?.split("|||")?.filter { c -> c.isNotBlank() }?.toSet() ?: emptySet()
            val hiddenLower = hidden.map { it.lowercase() }.toSet()
            it.copy(
                hiddenCategories = hidden,
                hiddenChannels = migratedSet,
                categories = it.allCategories.filter { category -> category.name.lowercase() !in hiddenLower },
            )
        }
        if (migratedSet != rawHiddenChannels && migratedSet.isNotEmpty()) {
            withContext(backgroundDispatcher) {
                prefsRepo.setString("channels_hidden_channels", migratedSet.joinToString("|||"))
            }
        }
    }

    private suspend fun loadAudioSettingsSync() {
        val (passthrough, preferSurround, outputMode) = withContext(backgroundDispatcher) {
            Triple(
                prefsRepo.getString(KEY_CHANNELS_AUDIO_PASSTHROUGH)
                    ?.toBooleanStrictOrNull() ?: false,
                prefsRepo.getString(KEY_CHANNELS_PREFER_SURROUND)
                    ?.toBooleanStrictOrNull() ?: true,
                LiveAudioOutputMode.fromStorage(
                    prefsRepo.getString(KEY_CHANNELS_AUDIO_OUTPUT_MODE),
                ),
            )
        }
        _state.update {
            it.copy(
                audioPassthroughEnabled = passthrough,
                preferSurroundCodecs = preferSurround,
                liveAudioOutputMode = outputMode,
            )
        }
    }

    private fun loadFavoritesAsync() {
        val account = accountRevision
        scope.launch {
            try {
                val favs = withContext(backgroundDispatcher) { channelRepo.getFavorites() }
                if (account == accountRevision) _state.update { it.copy(favorites = favs) }
            } catch (_: Exception) { }
        }
    }

    private fun loadRecentlyViewedAsync() {
        val account = accountRevision
        scope.launch {
            try {
                val recent = withContext(backgroundDispatcher) { channelRepo.getRecentlyViewedChannels(20) }
                if (account == accountRevision) _state.update { it.copy(recentlyViewedChannels = recent) }
            } catch (_: Exception) { }
        }
    }

    companion object {
        // Set once at iOS app startup. tvOS and Android keep their own refresh policies.
        internal var systemManagesLiveLineup = false
        private const val KEY_CACHED_CATEGORIES = "channels_cached_categories"
        private const val STALE_THRESHOLD_MS = 15 * 60 * 1000L
    }

    private fun ChannelsUiState.hasUsableCatalogFor(playlistId: String): Boolean {
        val storedCount = playlists.firstOrNull { it.id == playlistId }?.channelCount ?: 0
        return selectedPlaylistId == playlistId &&
            (channels.isNotEmpty() || categories.isNotEmpty() || groupedChannels.isNotEmpty() || storedCount > 0)
    }

    private suspend fun migrateOldPreferenceKeys() {
        val oldKeys = listOf(
            "iptv_country_filter" to "channels_country_filter",
            "iptv_xxx_enabled" to "channels_xxx_enabled",
            "iptv_hidden_categories" to "channels_hidden_categories",
            "iptv_hidden_channels" to "channels_hidden_channels",
        )
        for ((oldKey, newKey) in oldKeys) {
            prefsRepo.getString(oldKey)?.let { value ->
                prefsRepo.setString(newKey, value)
                prefsRepo.remove(oldKey)
            }
        }
    }

    fun loadPlaylists(recoverEmptyCatalog: Boolean = true) {
        scope.launch { reloadPlaylists(recoverEmptyCatalog) }
    }

    fun syncSavedPlaylists(onFailure: () -> Unit) {
        if (savedPlaylistSyncJob?.isActive == true) return
        savedPlaylistSyncJob = scope.launch {
            if (!prefsRepo.isAppFeatureEnabled(OptionalAppFeature.CHANNELS)) return@launch
            _state.update { it.copy(isSyncingSavedPlaylists = true) }
            try {
                val synced = try {
                    playlistBackup?.syncSavedChannelSources() == true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
                reloadPlaylists(recoverEmptyCatalog = true)
                loadSavedEpgSources()
                loadFavoritesAsync()
                if (!synced) onFailure()
            } finally {
                _state.update { it.copy(isSyncingSavedPlaylists = false) }
            }
        }
    }

    fun loadSavedEpgSources() {
        val guides = playlistGuides ?: return
        scope.launch {
            val saved = withContext(backgroundDispatcher) {
                if (family?.state?.value?.isKids == true) com.torve.domain.model.SavedPlaylistGuides()
                else guides.snapshot()
            }
            _state.update { it.copy(savedPlaylistGuides = saved) }
        }
    }

    fun saveEpgSource(sourceId: String?, name: String, url: String) =
        updatePlaylistGuides { saveSource(sourceId, name, url) }

    fun removeEpgSource(sourceId: String) = updatePlaylistGuides { removeSource(sourceId) }

    fun savePlaylistGuide(playlistId: String, useDefault: Boolean, sourceIds: List<String>) =
        updatePlaylistGuides { saveGuide(playlistId, PlaylistGuideSelection(useDefault, sourceIds)) }

    private fun updatePlaylistGuides(change: suspend com.torve.data.channels.PlaylistGuideStore.() -> Set<String>) {
        val store = playlistGuides ?: return
        if (_state.value.isSavingPlaylistGuides || family?.state?.value?.isKids == true) return
        _state.update { it.copy(isSavingPlaylistGuides = true, playlistGuideError = null) }
        val profile = family?.contentSessionKey()
        scope.launch {
            try {
                val changed = withContext(backgroundDispatcher) { store.change() }
                val (guides, playlists) = withContext(backgroundDispatcher) {
                    store.snapshot() to channelRepo.getPlaylists()
                }
                if (profile != family?.contentSessionKey()) return@launch
                _state.update { it.copy(savedPlaylistGuides = guides, playlists = playlists) }
                val active = _state.value.selectedPlaylistId
                if (active != null && active in changed) {
                    if (playlists.any { it.id == active && it.hasEpgSource }) {
                        ensureEpgLoaded(active, forceRefresh = true)
                    } else {
                        epgRefreshRequestId++
                        epgRefreshJob?.cancel()
                        _state.update { it.copy(epgState = EpgState.NotConfigured, guideProgrammes = emptyMap(), guideError = null) }
                        withContext(backgroundDispatcher) { channelRepo.refreshEpg(active, _state.value.hiddenChannels) }
                        refreshSelectedCategoryChannels(active)
                    }
                }
                withContext(backgroundDispatcher) {
                    for (id in changed - setOfNotNull(active)) {
                        if (profile != family?.contentSessionKey()) break
                        if (playlists.any { it.id == id }) channelRepo.refreshEpg(id, _state.value.hiddenChannels)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.update { it.copy(playlistGuideError = "Could not save your EPG settings. Check your connection and account, then try again.") }
            } finally {
                _state.update { it.copy(isSavingPlaylistGuides = false) }
            }
        }
    }

    private suspend fun reloadPlaylists(recoverEmptyCatalog: Boolean) {
        val revision = selectionRevision
        if (!prefsRepo.isAppFeatureEnabled(OptionalAppFeature.CHANNELS)) return
        _state.update { it.copy(isLoading = it.categories.isEmpty(), error = null) }
        try {
            val playlists = withContext(backgroundDispatcher) { channelRepo.getPlaylists() }
            val selectedPlaylistId = withContext(backgroundDispatcher) { resolvePreferredPlaylistId(playlists) }
            if (selectionRevision != revision) return
            _state.update { it.copy(playlists = playlists, isLoading = false) }
            if (selectedPlaylistId != null) {
                withContext(backgroundDispatcher) { persistSelectedPlaylistId(selectedPlaylistId) }
                if (selectionRevision != revision) return
                loadPlaylistCatalog(
                    playlistId = selectedPlaylistId,
                    restoreSavedState = true,
                    triggerBackgroundRefresh = true,
                    showLoadingUntilRefresh = false,
                    recoverEmptyCatalog = recoverEmptyCatalog,
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (selectionRevision == revision) _state.update { it.copy(isLoading = false, error = UserFacingError.CHANNEL_LOAD_FAILED.messageKey) }
        }
    }

    fun stopBackgroundUpdates() {
        activeGroupGuide = null
        startupJob?.cancel()
        savedPlaylistSyncJob?.cancel()
        backgroundRefreshJob?.cancel()
        guideJob?.cancel()
        epgRefreshJob?.cancel()
        catalogLoadJob?.cancel()
        categoryLoadJob?.cancel()
        manualRefreshJob?.cancel()
        hydrationJob?.cancel()
        ensureFullLoadJob?.cancel()
        _state.update { it.copy(isLoading = false, isLoadingChannels = false) }
    }

    fun selectPlaylist(playlistId: String) {
        if (_state.value.selectedPlaylistId != playlistId) {
            startupJob?.cancel()
            selectionWriteJob?.cancel()
        }
        selectionWriteJob = scope.launch { withContext(backgroundDispatcher) { persistSelectedPlaylistId(playlistId) } }
        loadPlaylistCatalog(
            playlistId = playlistId,
            restoreSavedState = true,
            triggerBackgroundRefresh = true,
            showLoadingUntilRefresh = false,
        )
        // Prompt 10C: union the persisted EPG-correction hidden-
        // categories into state.hiddenCategories so the existing
        // filters drop them from the rendered channel list. The
        // correction repo is the source of truth for the user's
        // toggles in Settings → EPG Correction; this bridge keeps the
        // two stores aligned without invasive filter rewires.
        epgCorrectionRepository?.let { repo ->
            scope.launch {
                val correction = runCatching { repo.get(playlistId) }.getOrNull() ?: return@launch
                if (correction.hiddenCategories.isEmpty() || _state.value.selectedPlaylistId != playlistId) return@launch
                val hiddenLower = correction.hiddenCategories.map { it.lowercase() }.toSet()
                val current = _state.value.hiddenCategories
                val toAdd = correction.hiddenCategories.filter { it.lowercase() !in current.map { c -> c.lowercase() } }
                if (toAdd.isEmpty()) return@launch
                val merged = current + toAdd
                val visible = _state.value.allCategories
                    .filter { it.name.lowercase() !in hiddenLower && it.name.lowercase() !in current.map { c -> c.lowercase() } }
                _state.update {
                    it.copy(
                        hiddenCategories = merged,
                        categories = visible,
                    )
                }
            }
        }
    }

    fun selectGroup(group: String?) {
        categoryLoadJob?.cancel()
        categorySelectionGeneration++
        if (_state.value.selectedSubTab == ChannelsSubTab.GUIDE) {
            guideJob?.cancel()
            _state.update { it.copy(guideChannels = emptyList(), isLoadingGuide = false) }
        }
        _state.update { it.copy(selectedGroup = group, isLoadingChannels = false,
            categoryChannels = if (it.selectedGroup == group) it.categoryChannels else emptyList()) }
        val playlistId = _state.value.selectedPlaylistId ?: return
        scope.launch { withContext(backgroundDispatcher) { persistSelectedGroup(playlistId, group) } }
    }

    fun getDisplayChannels(): List<EnrichedChannel> {
        val st = _state.value
        val group = st.selectedGroup
        val base = if (group != null) {
            st.categoryChannels.ifEmpty { st.categories.firstOrNull { it.name == group }?.channels.orEmpty().ifEmpty { st.groupedChannels[group].orEmpty() } }
        } else {
            st.channels
        }
        return applyFilters(base)
    }

    private fun applyFilters(channels: List<EnrichedChannel>): List<EnrichedChannel> {
        val st = _state.value
        var result = channels

        val hiddenGroups = st.hiddenCategories.map { it.lowercase() }.toSet()
        result = result.filter { enriched ->
            CategoryNameCleaner.clean(enriched.channel.groupTitle.orEmpty()).name.lowercase() !in hiddenGroups &&
                channelIdentityCandidates(enriched.channel).none(st.hiddenChannels::contains)
        }

        // Country filter
        if (st.selectedCountries.isNotEmpty()) {
            val selectedCountries = st.selectedCountries.map(CategoryNameCleaner::normalizeCountryCode).toSet()
            val includeOther = CategoryNameCleaner.otherCountryFilter in selectedCountries
            val namedCountries = selectedCountries - CategoryNameCleaner.otherCountryFilter
            val groupsWithCountries = if (includeOther) {
                st.allCategories.filter { CategoryNameCleaner.categoryCountryCode(it) != null }
                    .map { it.name.lowercase() }.toSet()
            } else emptySet()
            result = result.filter { (channel) ->
                if (includeOther) {
                    val group = CategoryNameCleaner.clean(channel.groupTitle ?: "Ungrouped")
                    if (group.countryCode == null && group.name.lowercase() !in groupsWithCountries) return@filter true
                }
                namedCountries.isNotEmpty() && CategoryNameCleaner.countryCodes(channel).any { it in namedCountries }
            }
        }

        // XXX filter — hide adult content unless explicitly enabled
        if (!st.xxxEnabled) {
            result = result.filterNot { CategoryNameCleaner.isAdultChannel(it.channel) }
        }

        // Quality filter
        when (st.activeFilter) {
            ChannelsFilterType.HD -> result = result.filter { matchesQuality(it.channel.name, "hd") }
            ChannelsFilterType.FHD -> result = result.filter { matchesQuality(it.channel.name, "fhd") }
            ChannelsFilterType.UHD -> result = result.filter { matchesQuality(it.channel.name, "4k", "uhd") }
            ChannelsFilterType.FAVORITES -> {
                val favIds = st.favorites.flatMap(::channelIdentityCandidates).toSet()
                result = result.filter { enriched ->
                    channelIdentityCandidates(enriched.channel).any(favIds::contains)
                }
            }
            ChannelsFilterType.ALL -> { /* no additional filter */ }
        }

        // Sort
        result = when (st.activeSort) {
            ChannelsSortType.NAME_AZ -> result.sortedBy { it.channel.name.lowercase() }
            ChannelsSortType.NAME_ZA -> result.sortedByDescending { it.channel.name.lowercase() }
            ChannelsSortType.RECENTLY_ADDED -> result.reversed()
            ChannelsSortType.DEFAULT -> result
        }

        return result
    }

    private fun isVodUrl(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return path.contains("/movie/") || path.contains("/series/") ||
            path.contains("/vod/") ||
            path.endsWith(".mkv") || path.endsWith(".mp4") || path.endsWith(".avi") ||
            path.endsWith(".m4v") || path.endsWith(".mov") || path.endsWith(".wmv") ||
            path.endsWith(".webm")
    }

    private fun isVodCategoryName(name: String): Boolean {
        return name.startsWith("VOD:", ignoreCase = true) || name.equals("VOD", ignoreCase = true)
    }

    private fun isLiveBrowseChannel(channel: Channel): Boolean {
        return (channel.contentType == ChannelContentType.LIVE || channel.contentType == ChannelContentType.UNKNOWN) &&
            !isVodCategoryName(channel.groupTitle.orEmpty()) &&
            !isVodUrl(channel.url)
    }

    private fun isVodBrowseChannel(channel: Channel): Boolean {
        return channel.contentType == ChannelContentType.VOD_MOVIE ||
            channel.contentType == ChannelContentType.VOD_SERIES ||
            isVodCategoryName(channel.groupTitle.orEmpty()) ||
            isVodUrl(channel.url)
    }

    private suspend fun liveCategoryCounts(playlistId: String): List<Pair<String, Long>> {
        return liveCategoryCountsMutex.withLock {
            cachedLiveCategoryCountsByPlaylist[playlistId]?.let { return@withLock it }
            val account = accountRevision
            channelRepo.getLiveCategoryCounts(playlistId)
                .filterNot { (name, _) -> isVodCategoryName(name) }
                .also { counts ->
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    if (account != accountRevision) throw CancellationException("The active profile changed")
                    val rawTitlesByCleanedName = counts
                        .map { (rawTitle, _) -> CategoryNameCleaner.clean(rawTitle).name.lowercase() to rawTitle }
                        .groupBy(keySelector = { it.first }, valueTransform = { it.second })
                    if (counts.isNotEmpty()) {
                        cachedLiveCategoryCountsByPlaylist = cachedLiveCategoryCountsByPlaylist + (playlistId to counts)
                    }
                    rawLiveCategoryTitlesByPlaylist = rawLiveCategoryTitlesByPlaylist +
                        (playlistId to rawTitlesByCleanedName)
                }
        }
    }

    private suspend fun invalidateLiveCategoryCounts(playlistId: String) {
        liveCategoryCountsMutex.withLock {
            cachedLiveCategoryCountsByPlaylist = cachedLiveCategoryCountsByPlaylist - playlistId
            rawLiveCategoryTitlesByPlaylist = rawLiveCategoryTitlesByPlaylist - playlistId
        }
    }

    private fun ChannelsUiState.hasGuideData(): Boolean {
        return guideProgrammes.isNotEmpty() ||
            guideChannels.isNotEmpty() ||
            epgState is EpgState.Loaded
    }

    private fun matchesQuality(name: String, vararg tags: String): Boolean {
        val lower = name.lowercase()
        return tags.any { tag ->
            lower.contains(tag) ||
                lower.contains("[$tag]") ||
                lower.contains("($tag)") ||
                lower.contains("|$tag|")
        }
    }

    // --- Sub-tab management ---

    private fun ChannelsUiState.groupGuide(): GroupGuide? {
        val playlist = selectedPlaylistId ?: return null
        val group = selectedGroup ?: return null
        if (categoryChannels.isEmpty() || isLoadingChannels || searchQuery.isNotBlank() ||
            selectedSubTab == ChannelsSubTab.FAVOURITES || activeFilter == ChannelsFilterType.FAVORITES) return null
        val source = playlists.firstOrNull { it.id == playlist }.resolveEpgSourceUrl().orEmpty()
        return GroupGuide(playlist, group, categorySelectionGeneration, source)
    }

    fun selectSubTab(tab: ChannelsSubTab) {
        val previous = _state.value.selectedSubTab
        _state.update { it.copy(selectedSubTab = tab) }
        val current = _state.value
        // Channels and Guide are presentations of the same group. Switching between
        // them must neither restart an in-flight lookup nor re-read the local EPG.
        // Category loads, filter changes and explicit refreshes build independently.
        val switchingViews = (previous == ChannelsSubTab.GUIDE || previous == ChannelsSubTab.LIVE) &&
            (tab == ChannelsSubTab.GUIDE || tab == ChannelsSubTab.LIVE)
        val reuse = switchingViews && activeGroupGuide != null && activeGroupGuide == current.groupGuide() &&
            (current.isLoadingGuide || current.epgState is EpgState.Loaded || current.epgState is EpgState.NotConfigured)
        if (!reuse && (tab == ChannelsSubTab.GUIDE || current.hasGuideData())) {
            buildGuideChannels()
        }
        if (tab == ChannelsSubTab.MOVIES && _state.value.vodCategories.isEmpty()) {
            buildMoviesCategories()
        }
    }

    fun toggleVodCategoryExpanded(categoryName: String) {
        var shouldLoad = false
        _state.update {
            val expanded = it.expandedVodCategories.toMutableSet()
            if (categoryName in expanded) {
                expanded.remove(categoryName)
            } else {
                expanded.add(categoryName)
                shouldLoad = it.vodCategories
                    .firstOrNull { c -> c.name == categoryName }
                    ?.channels?.isEmpty() != false
            }
            it.copy(expandedVodCategories = expanded)
        }
        if (shouldLoad) {
            loadVodCategoryChannels(categoryName)
        }
    }

    private fun loadVodCategoryChannels(categoryName: String) {
        val playlistId = _state.value.selectedPlaylistId ?: return
        scope.launch {
            val channels = try {
                withContext(backgroundDispatcher) {
                    channelRepo.getChannelsForCategory(playlistId, categoryName).filter(::isVodBrowseChannel)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            if (channels.isEmpty()) {
                // Close the group again instead of leaving a spinner; opening it retries.
                _state.update { it.copy(expandedVodCategories = it.expandedVodCategories - categoryName) }
                return@launch
            }
            _state.update { st ->
                st.copy(
                    vodCategories = st.vodCategories.map { cat ->
                        if (cat.name == categoryName) cat.copy(channels = channels.map { EnrichedChannel(it) })
                        else cat
                    },
                )
            }
        }
    }

    private fun buildMoviesCategories() {
        val playlistId = _state.value.selectedPlaylistId ?: return
        scope.launch {
            // Tier 1: SQL-based VOD (XTREAM or M3U with proper content_type / "VOD:" prefix)
            val sqlCounts = withContext(backgroundDispatcher) {
                runCatching { channelRepo.getVodCategoryCounts(playlistId) }.getOrDefault(emptyList())
            }
            val sqlNames = sqlCounts.map { it.first }.toSet()

            // Tier 2: URL-detected VOD from the in-memory channel list — covers M3U playlists
            // where channels arrive as UNKNOWN but have XTREAM-style /movie/ or /series/ paths
            // or video file extensions. Pre-populate channels so no lazy SQL fetch is needed.
            val urlDetected = withContext(backgroundDispatcher) {
                channelRepo.getEnrichedChannels(playlistId)
                    .filter { ch ->
                        ch.channel.contentType == ChannelContentType.UNKNOWN &&
                            isVodUrl(ch.channel.url) &&
                            (ch.channel.groupTitle ?: "") !in sqlNames
                    }
                    .groupBy { it.channel.groupTitle ?: "VOD" }
                    .map { (name, chs) ->
                        ChannelCategory(name = name, channelCount = chs.size, channels = chs)
                    }
            }

            val merged = (sqlCounts.map { (name, count) -> ChannelCategory(name = name, channelCount = count.toInt()) } +
                urlDetected).sortedBy { it.name }
            _state.update { it.copy(vodCategories = merged) }
        }
    }

    fun toggleViewMode() {
        _state.update {
            it.copy(viewMode = if (it.viewMode == ChannelsViewMode.LIST) ChannelsViewMode.GRID else ChannelsViewMode.LIST)
        }
    }

    // --- Category management ---

    fun toggleCategoryExpanded(categoryName: String) {
        var shouldLoadChannels = false
        _state.update {
            val expanded = it.expandedCategories.toMutableSet()
            if (categoryName in expanded) {
                expanded.remove(categoryName)
            } else {
                expanded.add(categoryName)
                shouldLoadChannels = it.categories
                    .firstOrNull { category -> category.name == categoryName }
                    ?.channels
                    ?.isEmpty() != false
            }
            it.copy(expandedCategories = expanded)
        }
        if (shouldLoadChannels) {
            loadCategoryChannels(categoryName)
        }
    }

    private fun retainLoadedCategoryChannels(current: ChannelsUiState, counts: List<ChannelCategory>): List<ChannelCategory> {
        val loaded = (current.allCategories + current.categories)
            .filter { it.channels.isNotEmpty() }.associateBy { it.name }
        return counts.map { category ->
            loaded[category.name]?.let { old -> category.copy(channels = old.channels.filter { enriched ->
                channelIdentityCandidates(enriched.channel).none(current.hiddenChannels::contains)
            }) } ?: category
        }
    }

    private fun buildLiveCategories() {
        val revision = selectionRevision
        val st = _state.value
        val playlistId = st.selectedPlaylistId ?: return
        scope.launch {
            val catStartMs = Clock.System.now().toEpochMilliseconds()
            if (st.channels.isEmpty()) {
                // Full dataset not loaded — rebuild from lightweight DB category counts.
                // This is the normal browse path — no full playlist materialization needed.
                val categoryCounts = withContext(backgroundDispatcher) { liveCategoryCounts(playlistId) }
                val (visibleCategories, allCategories) = withContext(backgroundDispatcher) {
                    val allCats = CategoryNameCleaner.processCategoryCountsOnly(categoryCounts)
                    val hiddenLower = st.hiddenCategories.map { it.lowercase() }.toSet()
                    val visibleCats = allCats.filter { it.name.lowercase() !in hiddenLower }
                    visibleCats to allCats
                }
                if (revision != selectionRevision || _state.value.selectedPlaylistId != playlistId) return@launch
                val catMs = Clock.System.now().toEpochMilliseconds() - catStartMs
                println("STARTUP_METRIC: buildLiveCategories(lightweight)=${catMs}ms visible=${visibleCategories.size} all=${allCategories.size}")
                _state.update { current ->
                    if (current.selectedPlaylistId != playlistId) current else current.copy(
                        categories = retainLoadedCategoryChannels(current, visibleCategories),
                        allCategories = retainLoadedCategoryChannels(current, allCategories))
                }
                withContext(backgroundDispatcher) { persistCachedCategoriesNow(allCategories) }
            } else {
                // Full dataset available — use the rich path with channel-level filtering.
                val (visibleCategories, allCategories) = withContext(backgroundDispatcher) {
                    val filtered = applyFilters(st.channels).filter {
                        isLiveBrowseChannel(it.channel)
                    }.filter {
                        channelIdentityCandidates(it.channel).none(st.hiddenChannels::contains)
                    }
                    val grouped = filtered.groupBy { it.channel.groupTitle ?: "Ungrouped" }
                    val allCats = CategoryNameCleaner.processCategories(grouped)
                    val hiddenLower = st.hiddenCategories.map { it.lowercase() }.toSet()
                    val visibleCats = allCats.filter { it.name.lowercase() !in hiddenLower }
                    visibleCats to allCats
                }
                if (revision != selectionRevision || _state.value.selectedPlaylistId != playlistId) return@launch
                val catMs = Clock.System.now().toEpochMilliseconds() - catStartMs
                println("STARTUP_METRIC: buildLiveCategories(full)=${catMs}ms visible=${visibleCategories.size} all=${allCategories.size} channels=${st.channels.size}")
                _state.update { it.copy(categories = visibleCategories, allCategories = allCategories, isLoadingChannels = false) }
                withContext(backgroundDispatcher) { persistCachedCategoriesNow(allCategories) }
            }
        }
    }

    /** Replace a visible lineup without toggling loading state or resetting the current player. */
    fun backgroundLineupReady(playlistId: String) {
        if (_state.value.selectedPlaylistId != playlistId) return
        scope.launch {
            try {
                val counts = withContext(backgroundDispatcher) {
                    invalidateLiveCategoryCounts(playlistId)
                    CategoryNameCleaner.processCategoryCountsOnly(liveCategoryCounts(playlistId))
                }
                val initial = _state.value
                if (initial.selectedPlaylistId != playlistId) return@launch
                val hidden = initial.hiddenCategories.map { it.lowercase() }.toSet()
                val visible = counts.filter { it.name.lowercase() !in hidden }
                val group = initial.selectedGroup?.let { old ->
                    visible.firstOrNull { it.name == old }?.name ?: visible.firstOrNull()?.name
                }
                val selection = categorySelectionGeneration
                val rows = withContext(backgroundDispatcher) {
                    group?.let { getChannelsForCategoryDirect(playlistId, it) }.orEmpty()
                }
                if (_state.value.selectedPlaylistId != playlistId) return@launch
                val sameSelection = selection == categorySelectionGeneration && _state.value.selectedGroup == initial.selectedGroup
                _state.update { current ->
                    val refreshed = current.copy(categories = visible, allCategories = counts,
                        channels = emptyList(), groupedChannels = emptyMap())
                    if (!sameSelection) refreshed else refreshed.copy(
                        selectedGroup = group, categoryChannels = rows, guideChannels = rows,
                        guideProgrammes = if (rows.isEmpty()) emptyMap() else current.guideProgrammes,
                    )
                }
                if (sameSelection && rows.isNotEmpty()) buildGuideChannels(silent = true)
                withContext(backgroundDispatcher) { persistCachedCategoriesNow(counts) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A background update should leave the last rendered group usable.
            }
        }
    }

    /** Re-read just the visible category after a committed background generation. */
    fun backgroundGuideReady(playlistId: String) {
        val current = _state.value
        if (current.selectedPlaylistId != playlistId || current.categoryChannels.isEmpty()) return
        if (current.epgRefreshProgress != null) return
        buildGuideChannels(silent = true)
    }

    private fun buildGuideChannels(forceRefreshEpg: Boolean = false, silent: Boolean = false) {
        val st = _state.value
        activeGroupGuide = st.groupGuide()
        val playlistId = st.selectedPlaylistId ?: return
        // Guide requires enriched channels (with EPG data). If not loaded yet,
        // trigger the full load — guide is an explicit feature activation, not normal browse.
        if (st.channels.isEmpty() && st.categoryChannels.isEmpty()) {
            // Phone Guide uses on-demand groups too. Never materialize an entire large
            // playlist just because Guide was opened; initial/category hydration rebuilds it.
            if (st.selectedSubTab == ChannelsSubTab.GUIDE) {
                if (st.selectedGroup == null && !st.isLoadingChannels) {
                    st.categories.firstOrNull()?.let { loadCategoryChannels(it.name) }
                }
                return
            }
            ensureFullPlaylistLoaded()
            return // Will be called again after applyLoadedPlaylist via rebuildGuide
        }
        // Invariant: guideProgrammes is keyed ONLY by canonical epg_channel_key.
        // No alias keys, no fuzzy matching, no entry scans.
        //
        // Resolve rows from the active live browsing scope instead of the
        // previous guide viewport. Empty EPG rows are kept so a category with
        // many channels does not collapse to the few channels that currently
        // have matched programme entries.
        val guideSource = LiveTvGuideSourceResolver.resolve(st)
        val guide = prioritizeGuideChannels(
            channels = guideSource,
            selectedGroup = st.selectedGroup,
            groupedChannels = st.groupedChannels,
        )

        val selectedPlaylist = st.playlists.firstOrNull { it.id == playlistId }
        val epgSourceUrl = selectedPlaylist.resolveEpgSourceUrl().orEmpty()

        if (epgSourceUrl.isBlank()) {
            println("ChannelsEPG: not configured source=none")
            _state.update {
                it.copy(
                    guideChannels = guide,
                    guideProgrammes = emptyMap(),
                    isLoadingGuide = false,
                    guideError = null,
                    epgState = EpgState.NotConfigured,
                )
            }
            return
        }

        // Load programme data for guide timeline — local-first, never block on network.
        // Cancel any previous guide build to avoid overlapping state updates.
        // Keep the import independent from guide search/filter/category jobs.
        // Those jobs are intentionally cancellable; the import must still
        // reach a success, error, or cancelled terminal state.
        if (forceRefreshEpg) {
            _state.update {
                it.copy(
                    guideChannels = guide,
                    isLoadingGuide = true,
                    guideError = null,
                    epgState = EpgState.Loading,
                )
            }
            ensureEpgLoaded(playlistId, forceRefresh = true)
            return
        }

        guideJob?.cancel()
        if (!silent) _state.update { it.copy(guideChannels = guide, isLoadingGuide = true, guideError = null) }
        guideJob = scope.launch {
            val buildStartedAt = Clock.System.now().toEpochMilliseconds()
            try {
                println(
                    "ChannelsEPG: load start sourceConfigured=${epgSourceUrl.isNotBlank()} forceRefresh=$forceRefreshEpg",
                )

                // Force refresh requested (manual retry) — fetch from network first.
                // Load EPG from local cache/DB — this is fast and never hits network.
                val epgData = withContext(backgroundDispatcher) { channelRepo.getEpg(playlistId) }
                val epgLoadError = withContext(backgroundDispatcher) { channelRepo.getEpgLoadError(playlistId) }

                // If we have local EPG data, render it immediately — even if stale.
                if (epgData.programmesByChannelKey.isNotEmpty()) {
                    val buildResult = buildEpgGuideResult(guide, playlistId, epgData)
                    println(
                        "ChannelsEPG: local-first render generation=${epgData.generationId ?: -1} " +
                            "guideChannels=${guide.size} matched=${buildResult.matchedChannels} " +
                            "unmatched=${buildResult.unmatchedChannels} " +
                            "buildMs=${Clock.System.now().toEpochMilliseconds() - buildStartedAt}",
                    )
                    _state.update {
                        it.copy(
                            guideChannels = guide,
                            guideProgrammes = buildResult.programmesByKey,
                            isLoadingGuide = false,
                            guideError = epgLoadError,
                            epgState = EpgState.Loaded(
                                sourceUrl = epgSourceUrl,
                                sourceChannelCount = epgData.channels.size,
                                sourceProgrammeCount = epgData.programmes.size,
                                matchedChannelCount = buildResult.matchedChannels,
                                unmatchedChannelCount = buildResult.unmatchedChannels,
                            ),
                        )
                    }
                    // Cached EPG is the foreground contract. Provider downloads are
                    // intentionally left to the worker or an explicit user refresh.
                    return@launch
                }

                // No local EPG at all — show loading and fetch from network.
                _state.update {
                    it.copy(
                        guideChannels = guide,
                        isLoadingGuide = true,
                        guideError = null,
                        epgState = EpgState.Loading,
                    )
                }

                if (silent) {
                    _state.update { it.copy(isLoadingGuide = false) }
                    return@launch
                }
                println("ChannelsEPG: no local EPG, starting independent refresh")
                ensureEpgLoaded(playlistId, forceRefresh = false)
                return@launch
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                val message = e.message ?: "Failed to load EPG"
                println("ChannelsEPG: load failed sourceConfigured=${epgSourceUrl.isNotBlank()}")
                _state.update {
                    it.copy(
                        guideChannels = guide,
                        guideProgrammes = emptyMap(),
                        isLoadingGuide = false,
                        guideError = message,
                        epgState = EpgState.Error(message),
                    )
                }
            } catch (throwable: Throwable) {
                if (throwable.isOutOfMemory()) {
                    val message = "EPG is too large for device memory. Reduce provider EPG days and retry."
                    println("ChannelsEPG: load failed sourceConfigured=${epgSourceUrl.isNotBlank()}")
                    _state.update {
                        it.copy(
                            guideChannels = guide,
                            guideProgrammes = emptyMap(),
                            isLoadingGuide = false,
                            guideError = message,
                            epgState = EpgState.Error(message),
                        )
                    }
                } else {
                    throw throwable
                }
            }
        }
    }

    private fun Throwable.isOutOfMemory(): Boolean =
        toString().contains("OutOfMemory", ignoreCase = true)

    private data class GuideBuildResult(
        val programmesByKey: Map<String, List<EpgProgramme>>,
        val matchedChannels: Int,
        val unmatchedChannels: Int,
    )

    private suspend fun buildEpgGuideResult(
        guide: List<EnrichedChannel>,
        playlistId: String,
        epgData: EpgData,
    ): GuideBuildResult = withContext(backgroundDispatcher) {
        val schedules = resolveSchedules(playlistId, guide, epgData.programmesByChannelKey)
        val matched = guide.count { canonicalEpgChannelKey(playlistId, it.channel) in schedules }
        val missing = guide.size - matched
        epgCorrectionViewModel?.updateHealth(
            matchedChannelCount = matched,
            unmatchedChannelCount = missing,
            programmes = schedules.values.flatten(),
        )
        GuideBuildResult(schedules, matched, missing)
    }

    private suspend fun resolveSchedules(
        playlistId: String,
        channels: List<EnrichedChannel>,
        snapshot: Map<String, List<EpgProgramme>> = emptyMap(),
    ): Map<String, List<EpgProgramme>> {
        val correction = try {
            epgCorrectionRepository?.get(playlistId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { null }
        return com.torve.data.recording.EpgCorrectionApplier.resolveSchedules(
            playlistId, channels, correction,
        ) { key ->
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            snapshot[key]?.takeIf { it.isNotEmpty() } ?: try {
                channelRepo.getProgrammes(key)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) { emptyList() }
        }
    }

    fun retryGuideLoad() {
        buildGuideChannels(forceRefreshEpg = true)
    }

    /** Resolve the same playlist-scoped schedule for native phone and TV guide cells. */
    fun guideProgrammesForChannel(channel: Channel): List<EpgProgramme> =
        programmesForGuideChannel(_state.value, channel)

    /** Player overlays may arrive before the full guide, or from a different group.
     * Resolve only the requested station, without changing the guide's selection. */
    suspend fun playbackSchedule(channel: Channel): List<EpgProgramme> {
        val state = _state.value
        val list = state.selectedPlaylistId ?: return emptyList()
        if (channel.playlistId.isNotBlank() && channel.playlistId != list) return emptyList()
        val cached = programmesForGuideChannel(state,channel)
        val now = Clock.System.now().toEpochMilliseconds()
        val extra = if (cached.any { now in it.startTime until it.endTime } && cached.any { it.startTime > now }) {
            emptyList()
        } else {
            val result = getProgrammesForChannelsDirect(list,listOf(EnrichedChannel(channel)))
            programmesForEpgChannel(result, list, channel)
        }
        if (_state.value.selectedPlaylistId != list) return emptyList()
        return (extra + cached).filter { it.endTime > it.startTime }
            .distinctBy { it.startTime }.sortedBy { it.startTime }
    }

    suspend fun playbackSlots(channel: Channel): List<GuideProgrammeSlot> =
        withContext(backgroundDispatcher) { guideProgrammeSlots(playbackSchedule(channel)) }

    fun guideProgrammeSlotsForChannel(channel: Channel): List<GuideProgrammeSlot> =
        guideProgrammeSlots(guideProgrammesForChannel(channel))

    /** Update the EPG guide search query (filters channel list by name). */
    fun setGuideSearchQuery(query: String) {
        _state.update { it.copy(guideSearchQuery = query) }
    }

    /** Update the EPG guide sort mode (NUMBER / NAME / EPG_FIRST). */
    fun setGuideSortMode(mode: GuideSortMode) {
        _state.update { it.copy(guideSortMode = mode) }
    }

    /**
     * Trigger a guide build without forcing a network refresh of the EPG XML.
     * Surface that lets the desktop shell resync [ChannelsUiState.guideChannels]
     * when the user opens the Guide tab or changes the active browse scope.
     */
    fun requestGuideBuild() {
        buildGuideChannels(forceRefreshEpg = false)
    }

    // --- Hidden categories/channels management ---

    private fun loadHiddenItems() {
        scope.launch { loadHiddenItemsSync() }
    }

    fun toggleHiddenCategory(categoryName: String) {
        val current = _state.value.hiddenCategories
        val updated = if (categoryName in current) current - categoryName else current + categoryName
        val currentAllCats = _state.value.allCategories
        val hiddenLower = updated.map { it.lowercase() }.toSet()
        val visibleCategories = currentAllCats.filter { it.name.lowercase() !in hiddenLower }
        if (_state.value.selectedGroup?.lowercase() in hiddenLower) selectGroup(null)
        _state.update {
            it.copy(
                hiddenCategories = updated,
                categories = visibleCategories,
                selectedGroup = if (it.selectedGroup?.lowercase() in hiddenLower) null else it.selectedGroup,
                categoryChannels = if (it.selectedGroup?.lowercase() in hiddenLower) emptyList() else it.categoryChannels,
            )
        }
        scope.launch { withContext(backgroundDispatcher) { prefsRepo.setString("channels_hidden_categories", updated.joinToString("|||")) } }
    }

    fun toggleHiddenChannel(channelId: String) {
        val current = _state.value.hiddenChannels
        val updated = if (channelId in current) current - channelId else current + channelId
        _state.update { it.copy(hiddenChannels = updated) }
        scope.launch {
            withContext(backgroundDispatcher) {
                channelRepo.syncHiddenChannelsToDb(updated)
                _state.value.selectedPlaylistId?.let { invalidateLiveCategoryCounts(it) }
                prefsRepo.setString("channels_hidden_channels", updated.joinToString("|||"))
            }
            buildLiveCategories()
        }
    }

    fun getAllCategoryNames(): List<String> {
        return _state.value.allCategories.map { it.name }
    }

    fun hideAllCategories() {
        val allNames = _state.value.allCategories.map { it.name }.toSet()
        selectGroup(null)
        _state.update { it.copy(hiddenCategories = allNames, categories = emptyList(), selectedGroup = null, categoryChannels = emptyList()) }
        scope.launch { withContext(backgroundDispatcher) { prefsRepo.setString("channels_hidden_categories", allNames.joinToString("|||")) } }
        buildLiveCategories()
    }

    fun showAllCategories() {
        val currentAllCategories = _state.value.allCategories
        _state.update { it.copy(hiddenCategories = emptySet(), categories = currentAllCategories, isLoadingChannels = currentAllCategories.isEmpty()) }
        scope.launch { withContext(backgroundDispatcher) { prefsRepo.setString("channels_hidden_categories", "") } }
        buildLiveCategories()
    }

    fun hideCountryCategories(countryCode: String) {
        val matching = _state.value.allCategories
            .filter { it.countryCode?.equals(countryCode, ignoreCase = true) == true }
            .map { it.name }
            .toSet()
        val updated = _state.value.hiddenCategories + matching
        if (_state.value.selectedGroup in matching) selectGroup(null)
        _state.update { it.copy(hiddenCategories = updated, categories = it.allCategories.filter { category -> category.name !in updated },
            selectedGroup = if (it.selectedGroup in updated) null else it.selectedGroup,
            categoryChannels = if (it.selectedGroup in updated) emptyList() else it.categoryChannels) }
        scope.launch { withContext(backgroundDispatcher) { prefsRepo.setString("channels_hidden_categories", updated.joinToString("|||")) } }
        buildLiveCategories()
    }

    fun showCountryCategories(countryCode: String) {
        val matching = _state.value.allCategories
            .filter { it.countryCode?.equals(countryCode, ignoreCase = true) == true }
            .map { it.name.lowercase() }
            .toSet()
        val updated = _state.value.hiddenCategories.filter { it.lowercase() !in matching }.toSet()
        _state.update { it.copy(hiddenCategories = updated) }
        scope.launch { withContext(backgroundDispatcher) { prefsRepo.setString("channels_hidden_categories", updated.joinToString("|||")) } }
        buildLiveCategories()
    }

    // --- Recently viewed ---

    fun recordChannelViewed(channel: Channel) {
        scope.launch {
            try {
                withContext(backgroundDispatcher) {
                    channelRepo.recordChannelViewed(channel)
                    persistLastWatchedChannel(channel)
                }
                loadRecentlyViewed()
            } catch (_: Exception) { }
        }
    }

    private fun loadRecentlyViewed() {
        loadRecentlyViewedAsync()
    }

    // --- Filter & sort ---

    fun setFilter(filter: ChannelsFilterType) {
        // Merged: set filter + rebuild in one emission.
        _state.update { it.copy(activeFilter = filter) }
        buildLiveCategories()
        if (_state.value.hasGuideData()) {
            buildGuideChannels()
        }
    }

    fun setSort(sort: ChannelsSortType) {
        // Merged: set sort + rebuild in one emission.
        _state.update { it.copy(activeSort = sort) }
        buildLiveCategories()
        if (_state.value.hasGuideData()) {
            buildGuideChannels()
        }
    }

    fun toggleFilterSheet() {
        _state.update { it.copy(showFilterSheet = !it.showFilterSheet) }
    }

    fun setFilterSheetVisible(visible: Boolean) { _state.update { it.copy(showFilterSheet = visible) } }

    fun setCategoryManagerVisible(visible: Boolean) { _state.update { it.copy(showCategoryManager = visible) } }

    fun filterVisibleLiveChannels(channels: List<EnrichedChannel>): List<EnrichedChannel> = applyFilters(channels)

    @Throws(Exception::class)
    suspend fun getCategoryBrowseChannels(playlistId: String, categoryName: String): List<EnrichedChannel> =
        withContext(backgroundDispatcher) { applyFilters(getChannelsForCategoryDirect(playlistId, categoryName)) }

    fun toggleCategoryManager() {
        _state.update { it.copy(showCategoryManager = !it.showCategoryManager) }
    }

    // --- Add playlist ---

    // Desktop submits inline without opening the dialog, so remember when the banner belongs to an add.
    private var draftErrorKey: String? = null
    private val ChannelsUiState.ownsAddError: Boolean
        get() = showAddPlaylist || (error != null && error == draftErrorKey)

    private fun reportAddFailure(failure: Exception) {
        val key = playlistImportError(failure).messageKey
        draftErrorKey = key
        _state.update { it.copy(isAddingPlaylist = false, addPlaylistProgress = null, error = key) }
    }

    fun showAddPlaylistDialog() {
        draftErrorKey = null
        _state.update { it.copy(showAddPlaylist = true, error = null) }
    }

    fun dismissAddPlaylistDialog() {
        draftErrorKey = null
        importJob?.cancel()
        importJob = null
        _state.update {
            it.copy(
                showAddPlaylist = false,
                newPlaylistName = "",
                newPlaylistUrl = "",
                newPlaylistEpgUrl = "",
                newPlaylistType = "m3u",
                newXtreamServer = "",
                newXtreamUsername = "",
                newXtreamPassword = "",
                isAddingPlaylist = false,
                addPlaylistProgress = null,
                isCheckingEpg = false,
                epgCheckMessage = null,
                epgCheckSuccess = null,
                error = null,
            )
        }
    }

    fun setNewPlaylistName(name: String) {
        _state.update { it.copy(newPlaylistName = name) }
    }

    fun setNewPlaylistUrl(url: String) {
        _state.update { it.copy(newPlaylistUrl = url) }
    }

    fun setNewPlaylistEpgUrl(url: String) {
        _state.update {
            it.copy(
                newPlaylistEpgUrl = url,
                epgCheckMessage = null,
                epgCheckSuccess = null,
            )
        }
    }

    fun checkNewPlaylistEpgUrl() {
        checkEpgUrl(_state.value.newPlaylistEpgUrl)
    }

    fun checkEpgUrl(epgUrl: String) {
        val normalizedUrl = epgUrl.trim()
        if (normalizedUrl.isBlank()) {
            _state.update {
                it.copy(
                    isCheckingEpg = false,
                    epgCheckMessage = "Enter an EPG URL to check.",
                    epgCheckSuccess = false,
                )
            }
            return
        }

        scope.launch {
            _state.update {
                it.copy(
                    isCheckingEpg = true,
                    epgCheckMessage = null,
                    epgCheckSuccess = null,
                )
            }
            val result = withContext(backgroundDispatcher) {
                playlistBackup?.validatePlaylistEpgUrl(normalizedUrl)
                    ?: com.torve.data.account.EpgValidationResponse(
                        success = false,
                        status = "unavailable",
                        message = "Sign in to check EPG URLs.",
                    )
            }
            _state.update {
                it.copy(
                    isCheckingEpg = false,
                    epgCheckMessage = result.displayMessage(),
                    epgCheckSuccess = result.success,
                )
            }
        }
    }

    suspend fun editPlaylist(id: String, name: String, address: String, username: String?, newPassword: String?) {
        val result = withContext(backgroundDispatcher) {
            channelRepo.editPlaylist(id, name, address, username, newPassword)
        }
        val playlist = result.playlist
        _state.update { current ->
            current.copy(playlists = current.playlists.map { if (it.id == id) playlist else it })
        }
        if (result.sourceChanged && playlist.type == PlaylistType.M3U) {
            // The edit already downloaded and committed this exact feed.
            invalidateLiveCategoryCounts(id)
            if (_state.value.selectedPlaylistId == id) {
                loadPlaylistCatalog(id, restoreSavedState = true, triggerBackgroundRefresh = false,
                    showLoadingUntilRefresh = false, forceReload = true, rebuildGuideAfterLoad = true)
            }
        } else if (result.sourceChanged) {
            refreshPlaylistInBackground(id, preserveVisibleCatalog = true, restoreSavedState = true)
        }
        try {
            playlistBackup?.savePlaylistToBackend(
                playlistId = id,
                name = playlist.name,
                url = playlist.url.takeIf { playlist.type == PlaylistType.M3U },
                epgUrl = playlist.epgUrl,
                playlistType = playlist.type.name.lowercase(),
                server = playlist.server,
                username = playlist.username,
                password = playlist.password,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            println("[PlaylistSync] Backend edit failed")
        }
    }

    fun playlistEditErrorMessage(error: Exception): String =
        if (error is PlaylistEditException) error.message.orEmpty()
        else playlistErrorMessage(playlistImportError(error).messageKey, "Could not save playlist changes. Try again.").orEmpty()

    suspend fun savePlaylistEdits(id: String, name: String, address: String, username: String?, newPassword: String?): String? =
        try {
            editPlaylist(id, name, address, username, newPassword)
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            playlistEditErrorMessage(error)
        }

    fun updatePlaylistEpgUrl(playlistId: String, epgUrl: String) {
        scope.launch {
            try {
                val normalizedUrl = epgUrl.trim().takeIf { it.isNotEmpty() }
                val playlists = withContext(backgroundDispatcher) {
                    channelRepo.updatePlaylistEpgUrl(playlistId, normalizedUrl)
                    channelRepo.getPlaylists()
                }
                _state.update { it.copy(playlists = playlists) }
                val updatedPlaylist = playlists.firstOrNull { it.id == playlistId }
                if (updatedPlaylist != null) {
                    runCatching {
                        playlistBackup?.savePlaylistToBackend(
                            playlistId = updatedPlaylist.id,
                            name = updatedPlaylist.name,
                            url = if (updatedPlaylist.type == PlaylistType.M3U) updatedPlaylist.url else null,
                            epgUrl = normalizedUrl,
                            playlistType = updatedPlaylist.type.name.lowercase(),
                            server = updatedPlaylist.server,
                            username = updatedPlaylist.username,
                            password = if (updatedPlaylist.type == PlaylistType.XTREAM) updatedPlaylist.password else null,
                        )
                    }.onFailure { e ->
                        println("[PlaylistSync] Backend EPG update failed")
                    }
                }
                if (_state.value.selectedPlaylistId == playlistId) {
                    buildGuideChannels(forceRefreshEpg = true)
                }
            } catch (e: Exception) {
                val message = e.message ?: "Failed to update EPG URL"
                _state.update {
                    it.copy(
                        guideError = message,
                        epgState = EpgState.Error(message),
                    )
                }
            }
        }
    }

    fun setNewPlaylistType(type: String) {
        _state.update {
            it.copy(
                newPlaylistType = type,
                epgCheckMessage = null,
                epgCheckSuccess = null,
            )
        }
    }

    fun setNewXtreamServer(server: String) {
        _state.update { it.copy(newXtreamServer = server) }
    }

    fun setNewXtreamUsername(username: String) {
        _state.update { it.copy(newXtreamUsername = username) }
    }

    fun setNewXtreamPassword(password: String) {
        _state.update { it.copy(newXtreamPassword = password) }
    }

    fun addPlaylist() {
        val st = _state.value
        if (st.isAddingPlaylist) return
        if (st.newPlaylistType == "xtream") {
            addXtreamPlaylist()
        } else {
            addM3uPlaylist()
        }
    }

    private fun addM3uPlaylist() {
        val st = _state.value
        if (st.newPlaylistName.isBlank() || st.newPlaylistUrl.isBlank()) return

        // Publish synchronously so repeated Add presses cannot queue duplicate imports.
        draftErrorKey = null
        _state.update { it.copy(isAddingPlaylist = true, addPlaylistProgress = null, error = null) }
        importJob = scope.launch {
            try {
                val epg = st.newPlaylistEpgUrl.trim().takeIf { it.isNotEmpty() }
                val playlist = withContext(backgroundDispatcher) {
                    channelRepo.addPlaylist(
                        name = st.newPlaylistName,
                        url = st.newPlaylistUrl,
                        epgUrl = epg,
                        onProgress = { progress ->
                            _state.update { it.copy(addPlaylistProgress = progress) }
                        },
                    )
                }
                ensureActive()
                // Backup to backend for cross-device restore
                val backendOk = runCatching {
                    playlistBackup?.savePlaylistToBackend(
                        playlistId = playlist.id,
                        name = st.newPlaylistName,
                        url = st.newPlaylistUrl,
                        epgUrl = epg,
                        playlistType = "m3u",
                    ) ?: false
                }.getOrElse { e ->
                    println("[PlaylistSync] Backend save FAILED for M3U")
                    false
                }
                if (backendOk) println("[PlaylistSync] Backend save OK for M3U")
                else println("[PlaylistSync] Backend save failed for M3U")
                ensureActive()
                importJob = null
                dismissAddPlaylistDialog()
                selectNewlyAddedPlaylist(playlist.id)
            } catch (cancelled: CancellationException) {
                if (kotlinx.coroutines.currentCoroutineContext()[Job] == importJob) dismissAddPlaylistDialog()
                throw cancelled
            } catch (e: Exception) {
                ensureActive()
                reportAddFailure(e)
            }
        }
    }

    private fun addXtreamPlaylist() {
        val st = _state.value
        if (st.newPlaylistName.isBlank() || st.newXtreamServer.isBlank() ||
            st.newXtreamUsername.isBlank() || st.newXtreamPassword.isBlank()
        ) return

        draftErrorKey = null
        _state.update { it.copy(isAddingPlaylist = true, addPlaylistProgress = null, error = null) }
        importJob = scope.launch {
            try {
                val playlist = withContext(backgroundDispatcher) {
                    channelRepo.addXtreamPlaylist(
                        name = st.newPlaylistName,
                        server = st.newXtreamServer,
                        username = st.newXtreamUsername,
                        password = st.newXtreamPassword,
                        epgUrl = st.newPlaylistEpgUrl.trim().takeIf { it.isNotEmpty() },
                    )
                }
                ensureActive()
                // Backup to backend for cross-device restore
                val backendOk = runCatching {
                    playlistBackup?.savePlaylistToBackend(
                        playlistId = playlist.id,
                        name = st.newPlaylistName,
                        playlistType = "xtream",
                        server = st.newXtreamServer,
                        epgUrl = st.newPlaylistEpgUrl.trim().takeIf { it.isNotEmpty() },
                        username = st.newXtreamUsername,
                        password = st.newXtreamPassword,
                    ) ?: false
                }.getOrElse { e ->
                    println("[PlaylistSync] Backend save FAILED for Xtream")
                    false
                }
                if (backendOk) println("[PlaylistSync] Backend save OK for Xtream")
                else println("[PlaylistSync] Backend save failed for Xtream")
                ensureActive()
                importJob = null
                dismissAddPlaylistDialog()
                selectNewlyAddedPlaylist(playlist.id)
            } catch (cancelled: CancellationException) {
                if (kotlinx.coroutines.currentCoroutineContext()[Job] == importJob) dismissAddPlaylistDialog()
                throw cancelled
            } catch (e: Exception) {
                ensureActive()
                reportAddFailure(e)
            }
        }
    }

    /** Safe playlist-specific copy for native clients; never return raw network exceptions. */
    fun playlistImportErrorMessage(): String? = playlistErrorMessage(
        _state.value.error,
        "Could not import this playlist. Check the address and credentials, then try again.",
    )

    private fun playlistErrorMessage(key: String?, fallback: String): String? = when (key) {
        null -> null
        UserFacingError.PLAYLIST_TOO_LARGE.messageKey -> UserFacingError.PLAYLIST_TOO_LARGE.defaultMessage()
        UserFacingError.PLAYLIST_INVALID.messageKey -> UserFacingError.PLAYLIST_INVALID.defaultMessage()
        UserFacingError.INTEGRATION_INVALID_KEY.messageKey -> "Playlist sign-in failed. Check the server, username and password."
        UserFacingError.INTEGRATION_AUTH_DENIED.messageKey -> "The provider reports that this playlist account is inactive. Check its expiry and account status."
        UserFacingError.TIMEOUT.messageKey -> "The playlist server timed out. Try again."
        UserFacingError.NETWORK_FAILURE.messageKey -> "Could not reach the playlist server. Check the address and your internet connection."
        else -> fallback
    }

    private fun playlistImportError(error: Exception): UserFacingError {
        if (error is CancellationException) throw error
        if (error is PlaylistImportException) {
            return if (error.tooLarge) UserFacingError.PLAYLIST_TOO_LARGE else UserFacingError.PLAYLIST_INVALID
        }
        if (error is XtreamAccountRejected) {
            return if (error.inactive) UserFacingError.INTEGRATION_AUTH_DENIED else UserFacingError.INTEGRATION_INVALID_KEY
        }
        return when (val safe = error.toUserFacingError()) {
            UserFacingError.UNAUTHORIZED -> UserFacingError.INTEGRATION_INVALID_KEY
            UserFacingError.UNKNOWN -> UserFacingError.CHANNEL_LOAD_FAILED
            else -> safe
        }
    }

    // --- Countries to import ---

    /** Shows the question when [userRequested], or when this list waits for its first answer. */
    private suspend fun offerCountrySetup(playlistId: String, userRequested: Boolean): Boolean {
        val import = countryImport ?: return false
        val offer = withContext(backgroundDispatcher) { channelRepo.getPlaylistCountries(playlistId) } ?: return false
        if (_state.value.selectedPlaylistId != playlistId || (!userRequested && !offer.needsChoice)) return false
        val codes = offer.countries.map { it.code }.toSet()
        val choice = offer.choice
        val selected = when {
            choice?.all == true -> codes
            choice != null -> choice.countries intersect codes
            playlistId in postponedCountrySetups -> postponedCountrySetups.getValue(playlistId) intersect codes
            else -> _state.value.selectedCountries.map(CategoryNameCleaner::normalizeCountryCode).toSet().intersect(codes)
                .ifEmpty { setOfNotNull(import.deviceCountry()?.let(CategoryNameCleaner::normalizeCountryCode)).intersect(codes) }
        }
        _state.update { it.copy(countrySetupPending = offer.needsChoice, isLoadingChannels = it.isLoadingChannels && !offer.needsChoice) }
        if (userRequested || playlistId !in postponedCountrySetups) {
            import.open.value = PlaylistCountrySetup(playlistId, offer.countries, selected, offer.needsChoice)
        }
        return true
    }

    /**
     * For a refresh that covers more than this list: asks for the countries and returns the list, whose import then
     * follows the answer. Null means nothing was asked and the caller refreshes the list as usual.
     */
    suspend fun askCountriesBeforeRefresh(): String? {
        val playlistId = _state.value.selectedPlaylistId ?: return null
        return try {
            playlistId.takeIf { offerCountrySetup(it, userRequested = true) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    private fun refreshAfterAsking(includeEpg: Boolean) {
        if (countryImport == null) return refreshCurrentPlaylist(includeEpg)
        scope.launch { if (askCountriesBeforeRefresh() == null) refreshCurrentPlaylist(includeEpg) }
    }

    fun openCountrySetup() {
        val playlistId = _state.value.selectedPlaylistId ?: return
        scope.launch {
            try {
                offerCountrySetup(playlistId, userRequested = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                val failure = playlistImportError(e)
                _state.update { it.copy(error = failure.messageKey) }
            }
        }
    }

    fun toggleSetupCountry(code: String) {
        countryImport?.open?.update { it?.copy(selected = if (code in it.selected) it.selected - code else it.selected + code) }
    }

    fun dismissCountrySetup() {
        val setup = countryImport?.open?.value ?: return
        if (setup.firstImport) postponedCountrySetups[setup.playlistId] = setup.selected
        countryImport.open.value = null
    }

    fun confirmCountrySetup(everything: Boolean = false) {
        val setup = countryImport?.open?.value ?: return
        val all = everything || setup.selected.size == setup.countries.size
        if (!all && setup.selected.isEmpty()) return
        countryImport.open.value = null
        if (_state.value.selectedPlaylistId != setup.playlistId) return
        // The import now leaves out the other countries; an older view filter could hide the chosen ones.
        if (_state.value.selectedCountries.isNotEmpty()) clearCountryFilter()
        _state.update {
            it.copy(countrySetupPending = false, isLoadingChannels = true, vodCategories = emptyList(), expandedVodCategories = emptySet())
        }
        scope.launch {
            try {
                withContext(backgroundDispatcher) {
                    channelRepo.choosePlaylistCountries(setup.playlistId, PlaylistCountryChoice(if (all) emptySet() else setup.selected, all))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                val failure = playlistImportError(e)
                _state.update { it.copy(isLoadingChannels = false, error = failure.messageKey) }
                return@launch
            }
            if (_state.value.selectedPlaylistId != setup.playlistId) return@launch
            // Channels first; the much larger guide follows once they can be watched.
            refreshCurrentPlaylist(includeEpg = false)
            manualRefreshJob?.join()
            val current = _state.value
            if (current.selectedPlaylistId != setup.playlistId || current.error != null) return@launch
            ensureEpgLoaded(setup.playlistId, forceRefresh = true)
            if (current.selectedSubTab == ChannelsSubTab.MOVIES) buildMoviesCategories()
        }
    }

    // --- Country filter ---

    fun toggleCountryFilter() {
        _state.update { it.copy(showCountryFilter = !it.showCountryFilter) }
    }

    fun setCountryFilterVisible(visible: Boolean) {
        _state.update { it.copy(showCountryFilter = visible) }
    }

    fun toggleCountry(country: String) {
        val normalized = country.trim()
        if (normalized.isBlank()) return
        val current = _state.value.selectedCountries
        val updated = if (normalized in current) current - normalized else current + normalized
        setCountryFilter(updated)
    }

    fun clearCountryFilter() {
        setCountryFilter(emptySet())
    }

    fun setCountryFilter(countries: Set<String>) {
        val normalized = countries
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toSet()
        _state.update { it.copy(selectedCountries = normalized) }
        scope.launch {
            withContext(backgroundDispatcher) {
                if (normalized.isEmpty()) {
                    prefsRepo.remove("channels_country_filter")
                } else {
                    prefsRepo.setString("channels_country_filter", normalized.joinToString(","))
                }
            }
        }
        buildLiveCategories()
    }

    fun setXxxEnabled(enabled: Boolean) {
        _state.update { it.copy(xxxEnabled = enabled) }
        scope.launch { withContext(backgroundDispatcher) { prefsRepo.setString("channels_xxx_enabled", enabled.toString()) } }
        buildLiveCategories()
    }

    private fun loadAudioSettings() {
        scope.launch { loadAudioSettingsSync() }
    }

    fun clearRecentlyViewed() {
        scope.launch {
            try {
                withContext(backgroundDispatcher) { channelRepo.clearRecentlyViewedChannels() }
                _state.update { it.copy(recentlyViewedChannels = emptyList()) }
            } catch (_: Exception) { }
        }
    }

    fun setAudioPassthroughEnabled(enabled: Boolean) {
        _state.update { it.copy(audioPassthroughEnabled = enabled) }
        scope.launch { withContext(backgroundDispatcher) { prefsRepo.setString(KEY_CHANNELS_AUDIO_PASSTHROUGH, enabled.toString()) } }
    }

    fun setPreferSurroundCodecs(enabled: Boolean) {
        _state.update { it.copy(preferSurroundCodecs = enabled) }
        scope.launch { withContext(backgroundDispatcher) { prefsRepo.setString(KEY_CHANNELS_PREFER_SURROUND, enabled.toString()) } }
    }

    fun setLiveAudioOutputMode(mode: LiveAudioOutputMode) {
        _state.update { it.copy(liveAudioOutputMode = mode) }
        scope.launch { withContext(backgroundDispatcher) { prefsRepo.setString(KEY_CHANNELS_AUDIO_OUTPUT_MODE, mode.storageValue) } }
    }

    fun removePlaylist(playlistId: String) {
        val account = accountRevision
        if (_state.value.selectedPlaylistId == playlistId) {
            manualRefreshJob?.cancel()
            backgroundRefreshJob?.cancel()
            catalogLoadJob?.cancel()
            categoryLoadJob?.cancel()
            hydrationJob?.cancel()
            epgRefreshRequestId++
            epgRefreshJob?.cancel()
        }
        scope.launch {
            try {
                withContext(backgroundDispatcher) {
                    channelRepo.removePlaylist(playlistId)
                }
                if (account != accountRevision) return@launch
                _state.update { current ->
                    val retained = current.copy(
                        playlists = current.playlists.filterNot { it.id == playlistId },
                        favorites = current.favorites.filterNot { it.playlistId == playlistId },
                        recentlyViewedChannels = current.recentlyViewedChannels.filterNot { it.playlistId == playlistId },
                        searchResults = current.searchResults.filterNot { it.playlistId == playlistId },
                    )
                    if (current.selectedPlaylistId == playlistId) retained.withoutCatalog().copy(selectedPlaylistId = null)
                    else retained
                }
                withContext(backgroundDispatcher) {
                    invalidateLiveCategoryCounts(playlistId)
                    if (_state.value.selectedPlaylistId == null) removeSelectedPlaylistId()
                }
                if (account != accountRevision) return@launch
                runCatching { playlistBackup?.deletePlaylistFromBackend(playlistId) }
                if (account != accountRevision) return@launch
                loadPlaylists()
            } catch (e: Exception) {
                _state.update { it.copy(error = com.torve.presentation.error.UserFacingError.CHANNEL_LOAD_FAILED.messageKey) }
            }
        }
    }

    /** Refreshes the user starts ask for the countries first; background refreshes reuse the last answer. */
    fun refreshPlaylist() = refreshAfterAsking(includeEpg = true)

    fun refreshChannelsCatalog() = refreshAfterAsking(includeEpg = false)

    /** Repeats a failed refresh without asking again. */
    fun retryRefresh() = refreshCurrentPlaylist(includeEpg = true)

    private fun refreshCurrentPlaylist(includeEpg: Boolean) {
        val playlistId = _state.value.selectedPlaylistId ?: return
        val revision = selectionRevision
        manualRefreshJob?.cancel()
        backgroundRefreshJob?.cancel()
        manualRefreshJob = scope.launch {
            _state.update { it.copy(isLoadingChannels = true, error = if (it.ownsAddError) it.error else null) }
            try {
                withContext(backgroundDispatcher) {
                    if (includeEpg) channelRepo.refreshPlaylist(playlistId)
                    else channelRepo.refreshPlaylistCatalog(playlistId)
                    invalidateLiveCategoryCounts(playlistId)
                }
                val playlists = withContext(backgroundDispatcher) { channelRepo.getPlaylists() }
                ensureActive()
                if (selectionRevision != revision || _state.value.selectedPlaylistId != playlistId) return@launch
                _state.update { it.copy(playlists = playlists) }
                loadFavoritesAsync()
                loadRecentlyViewedAsync()
                loadPlaylistCatalog(
                    playlistId = playlistId,
                    restoreSavedState = true,
                    triggerBackgroundRefresh = false,
                    showLoadingUntilRefresh = false,
                    forceReload = true,
                    rebuildGuideAfterLoad = includeEpg,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                ensureActive()
                _state.update { current ->
                    if (selectionRevision != revision || current.selectedPlaylistId != playlistId) return@update current
                    current.copy(
                        isLoadingChannels = false,
                        // The open Add sheet uses the same error field for its own submission.
                        error = if (current.ownsAddError) current.error else playlistImportError(e).messageKey,
                    )
                }
            }
        }
    }

    fun deletePlaylist(id: String) = removePlaylist(id)

    private fun selectNewlyAddedPlaylist(playlistId: String) {
        val revision = selectionRevision
        scope.launch {
            val playlists = withContext(backgroundDispatcher) { channelRepo.getPlaylists() }
            if (selectionRevision != revision) return@launch
            withContext(backgroundDispatcher) { persistSelectedPlaylistId(playlistId) }
            if (selectionRevision != revision) return@launch
            _state.update {
                it.copy(
                    playlists = playlists,
                    isAddingPlaylist = false,
                    addPlaylistProgress = null,
                    isLoading = false,
                    error = null,
                )
            }
            loadPlaylistCatalog(
                playlistId = playlistId,
                restoreSavedState = true,
                triggerBackgroundRefresh = false,
                showLoadingUntilRefresh = false,
                forceReload = true,
                rebuildGuideAfterLoad = true,
            )
        }
    }

    // --- Favorites ---

    fun loadFavorites() {
        val account = accountRevision
        scope.launch {
            try {
                val favs = withContext(backgroundDispatcher) { channelRepo.getFavorites() }
                if (account == accountRevision) _state.update { it.copy(favorites = favs) }
            } catch (_: Exception) { }
        }
    }

    fun toggleFavorite(channel: Channel) {
        val candidateIds = channelIdentityCandidates(channel)
        scope.launch {
            try {
                favoriteMutationMutex.withLock {
                val favorites = withContext(backgroundDispatcher) {
                    val existingId = candidateIds.firstOrNull { channelRepo.isFavorite(it) }
                    if (existingId != null) channelRepo.removeFavorite(existingId)
                    else channelRepo.addFavorite(channel)
                    channelRepo.getFavorites()
                }
                val favoriteIds = favorites.flatMap(::channelIdentityCandidates).toSet()
                fun markFavorite(value: Channel) = value.copy(
                    isFavorite = channelIdentityCandidates(value).any(favoriteIds::contains),
                )
                fun markEnriched(values: List<EnrichedChannel>) = values.map { it.copy(channel = markFavorite(it.channel)) }
                // A favorite mutation changes local metadata, not the playlist.
                // Keep the selection and EPG intact instead of starting another
                // provider refresh and rebuilding the whole browser.
                _state.update { current ->
                    current.copy(
                        favorites = favorites,
                        channels = markEnriched(current.channels),
                        categoryChannels = markEnriched(current.categoryChannels),
                        guideChannels = markEnriched(current.guideChannels),
                        groupedChannels = current.groupedChannels.mapValues { markEnriched(it.value) },
                        categories = current.categories.map { it.copy(channels = markEnriched(it.channels)) },
                        allCategories = current.allCategories.map { it.copy(channels = markEnriched(it.channels)) },
                        recentlyViewedChannels = current.recentlyViewedChannels.map(::markFavorite),
                        selectedChannel = current.selectedChannel?.let(::markFavorite),
                        searchResults = current.searchResults.map(::markFavorite),
                    )
                }
                if (_state.value.activeFilter == ChannelsFilterType.FAVORITES) buildLiveCategories()
                }
            } catch (_: Exception) { }
        }
    }

    // --- Search ---

    fun updateSearchQuery(query: String) {
        _state.update { current ->
            current.copy(
                searchQuery = query,
                // Results belong to the previous debounced query until the
                // repository responds. Do not briefly render those rows under
                // a new query (particularly visible with a TV remote).
                searchResults = if (current.searchQuery == query) current.searchResults else emptyList(),
            )
        }
        searchQueryFlow.value = query
        if (query.trim().length < 2 && _state.value.hasGuideData()) {
            buildGuideChannels()
        }
    }

    suspend fun searchLiveChannels(playlistId: String, query: String): List<Channel> =
        withContext(backgroundDispatcher) { channelRepo.searchLiveChannels(playlistId, query) }

    @OptIn(FlowPreview::class)
    private fun observeSearch() {
        scope.launch {
            searchQueryFlow
                .debounce(300)
                .distinctUntilChanged()
                .filter { it.length >= 2 }
                .collect { query ->
                    try {
                        val results = withContext(backgroundDispatcher) { channelRepo.searchChannels(query) }
                        if (_state.value.searchQuery != query) return@collect
                        _state.update { it.copy(searchResults = results) }
                        if (_state.value.hasGuideData()) {
                            buildGuideChannels()
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) { }
                }
        }
    }

    fun clearSearch() {
        _state.update { it.copy(searchQuery = "", searchResults = emptyList()) }
        searchQueryFlow.value = ""
        if (_state.value.hasGuideData()) {
            buildGuideChannels()
        }
    }

    private fun observeAccountSession() {
        val coordinator = playlistBackup ?: return
        scope.launch {
            coordinator.state
                .map { it.isSigningOut }
                .distinctUntilChanged()
                .collect { isSigningOut ->
                    if (isSigningOut) {
                        clearInMemoryCatalogForAccountTransition()
                    }
                }
        }
    }

    private fun observeAccountCatalogChanges() {
        val notifier = settingsRefreshNotifier ?: return
        scope.launch {
            startupJob?.join()
            notifier.events.collect {
                if (playlistBackup?.state?.value?.isSigningOut == true || _state.value.isSyncingSavedPlaylists) return@collect
                val hasPlaylists = try {
                    withContext(backgroundDispatcher) { channelRepo.getPlaylists().isNotEmpty() }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return@collect
                }
                if (!hasPlaylists && _state.value.hasAccountScopedCatalog()) {
                    clearInMemoryCatalogForAccountTransition()
                } else if (hasPlaylists && _state.value.playlists.isEmpty()) {
                    reloadPlaylists(recoverEmptyCatalog = true)
                }
            }
        }
    }

    private fun ChannelsUiState.hasAccountScopedCatalog(): Boolean {
        return playlists.isNotEmpty() ||
            selectedPlaylistId != null ||
            channels.isNotEmpty() ||
            groupedChannels.isNotEmpty() ||
            categoryChannels.isNotEmpty() ||
            categories.isNotEmpty() ||
            allCategories.isNotEmpty() ||
            guideChannels.isNotEmpty() ||
            guideProgrammes.isNotEmpty() ||
            programmes.isNotEmpty() ||
            selectedChannel != null
    }

    internal fun clearInMemoryCatalogForAccountTransition() {
        draftErrorKey = null
        accountRevision++
        epgRefreshRequestId++
        selectionRevision++
        categorySelectionGeneration++
        startupJob?.cancel()
        selectionWriteJob?.cancel()
        backgroundRefreshJob?.cancel()
        manualRefreshJob?.cancel()
        hydrationJob?.cancel()
        importJob?.cancel()
        categoryLoadJob?.cancel()
        ensureFullLoadJob?.cancel()
        cachedLiveCategoryCountsByPlaylist = emptyMap()
        rawLiveCategoryTitlesByPlaylist = emptyMap()
        activeGroupGuide = null
        channelSelectionJob?.cancel()
        savedPlaylistSyncJob?.cancel()
        guideJob?.cancel()
        epgRefreshJob?.cancel()
        catalogLoadJob?.cancel()
        startupPhase = "signed_out"
        searchQueryFlow.value = ""
        val current = _state.value
        _state.value = ChannelsUiState(
            audioPassthroughEnabled = current.audioPassthroughEnabled,
            preferSurroundCodecs = current.preferSurroundCodecs,
            liveAudioOutputMode = current.liveAudioOutputMode,
        )
    }

    // --- Channel detail / EPG ---

    private fun Channel?.sameStreamAs(other: Channel): Boolean =
        this != null && playlistId == other.playlistId && url == other.url && tvgId == other.tvgId

    fun selectChannel(channel: Channel) {
        val sameStream = _state.value.selectedChannel.sameStreamAs(channel)
        _state.update { it.copy(selectedChannel = channel, programmes = if (sameStream) it.programmes else emptyList()) }
        if (sameStream && channelSelectionJob?.isActive == true) return
        channelSelectionJob?.cancel()
        val selectedPlaylistId = _state.value.selectedPlaylistId ?: channel.playlistId
        channelSelectionJob = scope.launch {
            // Navigation advances immediately. Only load and save a settled selection.
            delay(120)
            if (!_state.value.selectedChannel.sameStreamAs(channel)) return@launch
            launch(backgroundDispatcher) { persistSelectedChannel(selectedPlaylistId, channel) }
            try {
                val programmes = withContext(backgroundDispatcher) {
                    LiveTvEpgResolver.lookupKeys(selectedPlaylistId, channel)
                        .firstNotNullOfOrNull { key ->
                            ensureActive()
                            channelRepo.getProgrammes(key).takeIf { it.isNotEmpty() }
                        }
                        .orEmpty()
                        .let { LiveTvEpgResolver.applyPlaylistShift(channel, it) }
                }
                ensureActive()
                _state.update {
                    if (it.selectedChannel.sameStreamAs(channel) &&
                        (it.selectedPlaylistId ?: channel.playlistId) == selectedPlaylistId
                    ) it.copy(programmes = programmes) else it
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) { }
        }
    }

    fun selectAdjacentChannel(direction: Int): Channel? {
        if (direction == 0) return null
        val channels = currentChannelSelection()
        if (channels.isEmpty()) return null

        // Different streams (for example HD and SD) can share a guide ID.
        val currentIndex = _state.value.selectedChannel?.let { selected ->
            channels.indexOfFirst { it.sameStreamAs(selected) }.takeIf { it >= 0 } ?: run {
                val identity = stableChannelId(selected)
                channels.indexOfFirst { channelMatchesIdentity(it, identity) }.takeIf { it >= 0 }
            }
        }

        val nextIndex = when {
            currentIndex == null -> if (direction > 0) 0 else channels.lastIndex
            channels.size == 1 -> currentIndex
            else -> {
                val rawIndex = currentIndex + direction
                ((rawIndex % channels.size) + channels.size) % channels.size
            }
        }
        if (currentIndex == nextIndex) return null

        val channel = channels[nextIndex]
        selectChannel(channel)
        return channel
    }

    fun clearSelectedChannel() {
        channelSelectionJob?.cancel()
        _state.update { it.copy(selectedChannel = null, programmes = emptyList()) }
    }

    // --- Catchup / Timeshift ---

    fun canCatchup(channel: Channel): Boolean {
        return catchupResolver.canCatchup(channel)
    }

    fun resolveCatchupUrl(channel: Channel, programme: EpgProgramme): String? {
        return catchupResolver.resolve(channel, programme)
    }

    private fun hydrateInitialCategorySelection(
        playlistId: String,
        previousPlaylistId: String?,
        categories: List<ChannelCategory>,
        restoreSavedState: Boolean,
    ) {
        if (categories.isEmpty()) return
        val selectionGeneration = categorySelectionGeneration
        hydrationJob?.cancel()
        hydrationJob = scope.launch {
            val hydrateStartedAt = TimeSource.Monotonic.markNow()
            val categoryNames = categories.map { it.name }.toSet()
            val categoryName = withContext(backgroundDispatcher) {
                resolveRestoredGroup(
                    playlistId = playlistId,
                    previousPlaylistId = previousPlaylistId,
                    availableGroups = categoryNames,
                    restoreSavedState = restoreSavedState,
                ) ?: categories.firstOrNull()?.name
            } ?: return@launch

            val categoryChannels = withContext(backgroundDispatcher) {
                getChannelsForCategoryDirect(playlistId, categoryName)
            }
            val categoryChannelsMs = hydrateStartedAt.elapsedNow().inWholeMilliseconds
            val restoredChannel = withContext(backgroundDispatcher) {
                resolveRestoredChannel(
                    playlistId = playlistId,
                    previousPlaylistId = previousPlaylistId,
                    enriched = categoryChannels,
                    restoreSavedState = restoreSavedState,
                )
            } ?: categoryChannels.firstOrNull()?.channel

            _state.update { current ->
                if (current.selectedPlaylistId != playlistId ||
                    (categorySelectionGeneration != selectionGeneration && current.selectedGroup != categoryName)) return@update current

                fun mergeChannels(source: List<ChannelCategory>): List<ChannelCategory> =
                    source.map { category ->
                        if (category.name == categoryName) category.copy(channels = categoryChannels)
                        else category
                    }

                current.copy(
                    selectedGroup = categoryName,
                    categoryChannels = categoryChannels,
                    selectedChannel = restoredChannel,
                    categories = mergeChannels(current.categories),
                    allCategories = mergeChannels(current.allCategories),
                )
            }

            if (_state.value.selectedPlaylistId != playlistId || _state.value.selectedGroup != categoryName) return@launch
            withContext(backgroundDispatcher) {
                persistSelectedGroup(playlistId, categoryName)
                restoredChannel?.let { persistSelectedChannel(playlistId, it) }
            }
            if (_state.value.epgState is EpgState.Loaded || _state.value.selectedSubTab == ChannelsSubTab.GUIDE) {
                buildGuideChannels()
            }
            println(
                "CATALOG_LOAD: initial category hydrated " +
                    "channels=${categoryChannels.size} categoryQueryMs=$categoryChannelsMs " +
                    "totalMs=${hydrateStartedAt.elapsedNow().inWholeMilliseconds}",
            )
        }
    }

    private fun ChannelsUiState.withoutCatalog() = copy(
        categories = emptyList(), allCategories = emptyList(), channels = emptyList(),
        groupedChannels = emptyMap(), categoryChannels = emptyList(), selectedGroup = null,
        selectedChannel = null, programmes = emptyList(), availableCountries = emptyList(),
        vodCategories = emptyList(), expandedVodCategories = emptySet(), expandedCategories = emptySet(),
        guideChannels = emptyList(), guideProgrammes = emptyMap(), isLoadingGuide = false,
        guideError = null, epgState = EpgState.NotConfigured, epgRefreshProgress = null,
        isLoading = false, isLoadingChannels = false, searchResults = emptyList(), searchQuery = "",
        countrySetupPending = false,
    )

    private fun loadPlaylistCatalog(
        playlistId: String,
        restoreSavedState: Boolean,
        triggerBackgroundRefresh: Boolean,
        showLoadingUntilRefresh: Boolean,
        recoverEmptyCatalog: Boolean = true,
        forceReload: Boolean = false,
        rebuildGuideAfterLoad: Boolean = false,
    ) {
        println("CATALOG_LOAD: triggerRefresh=$triggerBackgroundRefresh")
        // Cache-first: if the requested playlist is already loaded with categories,
        // do nothing. The user is on the same playlist and we already have data.
        if (!forceReload && _state.value.selectedPlaylistId == playlistId && _state.value.categories.isNotEmpty()) {
            println("CATALOG_LOAD: skipped — already loaded (${_state.value.categories.size} categories)")
            return
        }
        val previousPlaylistId = _state.value.selectedPlaylistId
        if (!forceReload && previousPlaylistId == playlistId && catalogLoadJob?.isActive == true) return
        if (previousPlaylistId != playlistId) {
            selectionRevision++
            categorySelectionGeneration++
            epgRefreshRequestId++
            activeGroupGuide = null
            guideJob?.cancel()
            epgRefreshJob?.cancel()
            categoryLoadJob?.cancel()
            channelSelectionJob?.cancel()
            ensureFullLoadJob?.cancel()
            backgroundRefreshJob?.cancel()
            manualRefreshJob?.cancel()
            searchQueryFlow.value = ""
        }
        catalogLoadJob?.cancel()
        hydrationJob?.cancel()
        val hasCachedCategories = _state.value.categories.isNotEmpty() &&
            _state.value.selectedPlaylistId == playlistId
        _state.update { current ->
            val base = if (previousPlaylistId == playlistId) current else current.withoutCatalog()
            base.copy(
                selectedPlaylistId = playlistId,
                countrySetupPending = false,
                isLoadingChannels = !hasCachedCategories,
                error = if (base.ownsAddError) base.error else null,
            )
        }
        catalogLoadJob = scope.launch {
            try {
                var recoveryRefreshStarted = false
                if (hasCachedCategories && !forceReload) {
                    // Cache is already displayed — remove loading indicator immediately,
                    // then refresh from DB in background to pick up any count changes
                    // (e.g. VOD filter now applied where it wasn't before).
                    println("CATALOG_LOAD: cache hit — ${_state.value.categories.size} categories already shown")
                    _state.update { it.copy(isLoadingChannels = false) }
                    hydrateInitialCategorySelection(
                        playlistId = playlistId,
                        previousPlaylistId = previousPlaylistId,
                        categories = _state.value.categories,
                        restoreSavedState = restoreSavedState,
                    )
                    buildLiveCategories()
                } else {
                    // No cache — query DB for category counts (lightweight GROUP BY) then
                    // strip VOD groups in memory (XTREAM names them "VOD: …").
                    val loadStartedAt = TimeSource.Monotonic.markNow()
                    val categoryQueryStartedAt = TimeSource.Monotonic.markNow()
                    val categoryCounts = withContext(backgroundDispatcher) {
                        liveCategoryCounts(playlistId)
                    }
                    val categoryQueryMs = categoryQueryStartedAt.elapsedNow().inWholeMilliseconds
                    if (categoryCounts.isNotEmpty()) {
                        val cleaningStartedAt = TimeSource.Monotonic.markNow()
                        val (lightweightCategories, allLightweightCategories) = withContext(backgroundDispatcher) {
                            val st = _state.value
                            val allCats = CategoryNameCleaner.processCategoryCountsOnly(categoryCounts)
                            val hiddenLower = st.hiddenCategories.map { it.lowercase() }.toSet()
                            allCats.filter { it.name.lowercase() !in hiddenLower } to allCats
                        }
                        val cleaningMs = cleaningStartedAt.elapsedNow().inWholeMilliseconds
                        val selectedPlaylist = _state.value.playlists.firstOrNull { it.id == playlistId }
                        val epgSourceUrl = selectedPlaylist.resolveEpgSourceUrl().orEmpty()
                        // Publish the saved group together with the first category
                        // counts; channel hydration may finish several frames later.
                        val restoredGroup = withContext(backgroundDispatcher) {
                            resolveRestoredGroup(playlistId, previousPlaylistId,
                                lightweightCategories.map { it.name }.toSet(), restoreSavedState)
                                ?: lightweightCategories.firstOrNull()?.name
                        }
                        _state.update { current ->
                            current.copy(
                                selectedPlaylistId = playlistId,
                                categories = retainLoadedCategoryChannels(current, lightweightCategories),
                                allCategories = retainLoadedCategoryChannels(current, allLightweightCategories),
                                selectedGroup = restoredGroup,
                                isLoadingChannels = false,
                                channels = emptyList(),
                                groupedChannels = emptyMap(),
                                epgState = when {
                                    epgSourceUrl.isBlank() -> EpgState.NotConfigured
                                    current.epgState is EpgState.Loaded -> current.epgState
                                    else -> EpgState.Loading
                                },
                            )
                        }
                        val cacheStartedAt = TimeSource.Monotonic.markNow()
                        withContext(backgroundDispatcher) { persistCachedCategoriesNow(allLightweightCategories) }
                        val cacheMs = cacheStartedAt.elapsedNow().inWholeMilliseconds
                        hydrateInitialCategorySelection(
                            playlistId = playlistId,
                            previousPlaylistId = previousPlaylistId,
                            categories = lightweightCategories,
                            restoreSavedState = restoreSavedState,
                        )
                        val loadMs = loadStartedAt.elapsedNow().inWholeMilliseconds
                        println(
                            "CATALOG_LOAD: category stages queryMs=$categoryQueryMs " +
                                "cleanMs=$cleaningMs cacheMs=$cacheMs totalMs=$loadMs",
                        )
                        println("CATALOG_LOAD: DB categories loaded in ${loadMs}ms — ${lightweightCategories.size} categories")
                        if (rebuildGuideAfterLoad) {
                            buildGuideChannels()
                        }
                    } else {
                        // Fallback: no category counts — full channel load required.
                        val rowCount = withContext(backgroundDispatcher) {
                            channelRepo.getTotalChannelCount(playlistId)
                        }
                        if (rowCount > 0 && _state.value.selectedPlaylistId == playlistId &&
                            _state.value.allCategories.isNotEmpty()) {
                            // A transient empty live query is not an empty playlist.
                            _state.update { it.copy(isLoadingChannels = false) }
                            return@launch
                        }
                        applyLoadedPlaylist(
                            playlistId = playlistId,
                            previousPlaylistId = previousPlaylistId,
                            enriched = emptyList(),
                            restoreSavedState = restoreSavedState,
                            keepLoading = false,
                            guideErrorOverride = null,
                            epgStateOverride = null,
                        )
                        val loadMs = loadStartedAt.elapsedNow().inWholeMilliseconds
                        println("CATALOG_LOAD: no live category counts in ${loadMs}ms totalRows=$rowCount; skipping full channel load")
                        if (rebuildGuideAfterLoad) {
                            buildGuideChannels()
                        }
                        // Empty DB recovery: if we found neither category counts
                        // nor enriched rows, the playlist hasn't been ingested
                        // on this device yet (or the rows were dropped during
                        // a generation bump). Refresh from the source URL so
                        // the user isn't stuck behind the "Syncing IPTV
                        // playlist" overlay forever — refresh either populates
                        // categories/channels (clearing the overlay) or sets
                        // an error (also clearing the overlay).
                        val waitsForCountries = rowCount == 0L && try {
                            offerCountrySetup(playlistId, userRequested = false)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            false
                        }
                        if (waitsForCountries) {
                            recoveryRefreshStarted = true
                            println("CATALOG_LOAD: waiting for the countries to import")
                        } else if (rowCount == 0L && recoverEmptyCatalog) {
                            recoveryRefreshStarted = true
                            println("CATALOG_LOAD: empty DB — kicking off source refresh to recover")
                            refreshPlaylistInBackground(
                                playlistId = playlistId,
                                preserveVisibleCatalog = false,
                                restoreSavedState = restoreSavedState,
                            )
                        } else if (rowCount == 0L) {
                            println("CATALOG_LOAD: empty DB - staged import is waiting for background catalog warmup")
                        } else {
                            println("CATALOG_LOAD: has $rowCount rows but no live category counts; keeping DB-only state")
                        }
                    }
                }

                // Background refresh — only if explicitly requested and playlist is stale.
                if (triggerBackgroundRefresh && !recoveryRefreshStarted && !systemManagesLiveLineup) {
                    val playlist = _state.value.playlists.firstOrNull { it.id == playlistId }
                    val lastUpdated = playlist?.lastUpdated ?: 0L
                    val nowMs = Clock.System.now().toEpochMilliseconds()
                    val ageMs = nowMs - lastUpdated
                    println("REFRESH_GATE: ageSec=${ageMs / 1000} thresholdSec=${STALE_THRESHOLD_MS / 1000} decision=${if (ageMs > STALE_THRESHOLD_MS) "REFRESH" else "SKIP"}")
                    if (ageMs > STALE_THRESHOLD_MS) {
                        refreshPlaylistInBackground(
                            playlistId = playlistId,
                            preserveVisibleCatalog = true,
                            restoreSavedState = true,
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _state.update { current ->
                    if (current.selectedPlaylistId != playlistId) return@update current
                    current.copy(
                        isLoadingChannels = false,
                        error = when {
                            current.ownsAddError -> current.error
                            current.hasUsableCatalogFor(playlistId) -> null
                            else -> UserFacingError.CHANNEL_LOAD_FAILED.messageKey
                        },
                    )
                }
            }
        }
    }

    /**
     * Load channels for a specific category on demand.
     * Always queries from DB — never depends on a full in-memory playlist.
     * Hidden channels are excluded at the SQL level (via iptv_hidden_channel table).
     */
    fun loadCategoryChannels(categoryName: String) {
        val playlistId = _state.value.selectedPlaylistId ?: return
        selectGroup(categoryName)
        val selectionGeneration = categorySelectionGeneration
        _state.update { it.copy(isLoadingChannels = true, error = if (it.ownsAddError) it.error else null) }
        categoryLoadJob = scope.launch {
            try {
            val categoryChannels = withContext(backgroundDispatcher) {
                getChannelsForCategoryDirect(playlistId, categoryName)
            }
            _state.update { current ->
                if (current.selectedPlaylistId != playlistId || current.selectedGroup != categoryName ||
                    categorySelectionGeneration != selectionGeneration) return@update current
                fun mergeChannels(categories: List<ChannelCategory>): List<ChannelCategory> =
                    categories.map { category ->
                        if (category.name == categoryName) category.copy(channels = categoryChannels)
                        else category
                    }

                current.copy(
                    isLoadingChannels = false,
                    selectedGroup = categoryName,
                    categoryChannels = categoryChannels,
                    categories = mergeChannels(current.categories),
                    allCategories = mergeChannels(current.allCategories),
                )
            }
            if (_state.value.selectedPlaylistId == playlistId &&
                categorySelectionGeneration == selectionGeneration &&
                _state.value.selectedSubTab == ChannelsSubTab.GUIDE) {
                buildGuideChannels()
            }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _state.update { current ->
                    if (current.selectedPlaylistId != playlistId || categorySelectionGeneration != selectionGeneration) current
                    else current.copy(
                        isLoadingChannels = false,
                        error = if (current.ownsAddError) current.error else "Could not load this channel group. Try again.",
                    )
                }
            }
        }
    }

    /**
     * Direct category channel query for on-demand loading in the TV IPTV screen.
     * CategoryNameCleaner merges multiple raw group_titles into one display name
     * (e.g. "AL| SPORT HD" + "AL| SPORT FHD" → "Albania Sport"). This function
     * resolves the cleaned display name back to raw DB group_titles and queries
     * channels for all matching raw groups.
     */
    suspend fun getChannelsForCategoryDirect(
        playlistId: String,
        cleanedCategoryName: String,
        includeAdult: Boolean = _state.value.xxxEnabled,
    ): List<EnrichedChannel> {
        val cleanedKey = cleanedCategoryName.lowercase()
        if (rawLiveCategoryTitlesByPlaylist[playlistId] == null) liveCategoryCounts(playlistId)
        val matchingRawTitles = rawLiveCategoryTitlesByPlaylist[playlistId]?.get(cleanedKey)
            ?: listOf(cleanedCategoryName)
        val allChannels = matchingRawTitles.flatMap { rawTitle ->
            channelRepo.getChannelsForCategory(playlistId, rawTitle)
        }.filter(::isLiveBrowseChannel)
        val filtered = if (includeAdult) allChannels else allChannels.filterNot(CategoryNameCleaner::isAdultChannel)
        val favoriteIds = runCatching {
            channelRepo.getFavorites()
                .flatMap(::channelIdentityCandidates)
                .toSet()
        }.getOrDefault(emptySet())
        val favoriteAware = if (favoriteIds.isEmpty()) {
            filtered
        } else {
            filtered.map { channel ->
                if (channelIdentityCandidates(channel).any(favoriteIds::contains)) {
                    channel.copy(isFavorite = true)
                } else {
                    channel
                }
            }
        }
        return favoriteAware.map { channel -> EnrichedChannel(channel = channel) }
    }

    suspend fun getAllLiveChannelsForBrowse(playlistId: String): List<EnrichedChannel> =
        withContext(backgroundDispatcher) {
            val types = listOf(ChannelContentType.LIVE, ChannelContentType.UNKNOWN)
            types.flatMap { channelRepo.getChannelsByContentType(playlistId, it) }
                .filter { isLiveBrowseChannel(it.channel) }
        }

    suspend fun getAllLiveChannelsForBrowse(
        playlistId: String,
        visibleGroups: List<String>,
    ): List<EnrichedChannel> = withContext(backgroundDispatcher) {
        if (rawLiveCategoryTitlesByPlaylist[playlistId] == null) liveCategoryCounts(playlistId)
        val titles = rawLiveCategoryTitlesByPlaylist[playlistId].orEmpty()
        val groups = visibleGroups.flatMap { titles[it.lowercase()] ?: listOf(it) }
        channelRepo.getLiveChannelsForGroups(playlistId, groups)
            .filter { ensureActive(); isLiveBrowseChannel(it) }
            .map { EnrichedChannel(channel = it) }
    }

    /** The counts-only catalogue has no full list. Only hydrate the visible groups on explicit selection. */
    fun loadTvChannelList() {
        val playlistId = _state.value.selectedPlaylistId ?: return
        val names = AppleChannelBrowsePolicy.visibleCategories(_state.value).map { it.name }
        selectGroup(null)
        val generation = categorySelectionGeneration
        _state.update { it.copy(isLoadingChannels = true, error = null, categoryChannels = emptyList()) }
        categoryLoadJob = scope.launch {
            try {
                val rows = getAllLiveChannelsForBrowse(playlistId, names)
                ensureActive()
                if (generation != categorySelectionGeneration || _state.value.selectedPlaylistId != playlistId) return@launch
                _state.update { it.copy(categoryChannels = rows, isLoadingChannels = false) }
                if (rows.isNotEmpty()) requestGuideBuild()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (generation == categorySelectionGeneration && _state.value.selectedPlaylistId == playlistId) {
                    _state.update { it.copy(isLoadingChannels = false, error = "Could not load channels. Try again.") }
                }
            }
        }
    }

    /**
     * Load EPG programmes from local DB for a set of channels.
     * Returns a map of epg_channel_key → programme list.
     * Must be called from a background dispatcher.
     */
    suspend fun getProgrammesForChannelsDirect(
        playlistId: String,
        channels: List<EnrichedChannel>,
    ): Map<String, List<EpgProgramme>> = withContext(backgroundDispatcher) {
        resolveSchedules(playlistId, channels)
    }

    private fun currentChannelSelection(): List<Channel> {
        val state = _state.value
        return when {
            state.searchQuery.length >= 2 -> state.searchResults
            state.selectedGroup != null && state.categoryChannels.isNotEmpty() ->
                state.categoryChannels.map(EnrichedChannel::channel)
            else -> getDisplayChannels().map(EnrichedChannel::channel)
        }
    }

    private fun refreshSelectedCategoryChannels(playlistId: String) {
        val selectedGroup = _state.value.selectedGroup ?: return
        if (_state.value.selectedPlaylistId != playlistId) return
        loadCategoryChannels(selectedGroup)
    }

    /**
     * Explicitly load the full playlist into memory. Only called when a feature
     * that truly needs all channels is activated (search, EPG guide, advanced filters).
     * Not called during normal category browsing.
     *
     * Two guards:
     *  - [ensureFullLoadJob] tracks an in-flight load so concurrent
     *    callers don't spawn parallel coroutines.
     *  - When the DB returns 0 enriched channels we deliberately do NOT
     *    call [applyLoadedPlaylist] — that would re-fire
     *    [buildGuideChannels] which re-calls this function, looping
     *    forever when the playlist has a generation pointer but no
     *    channel rows backing it (stale DB state, partial sync, etc.).
     */
    private var ensureFullLoadJob: kotlinx.coroutines.Job? = null
    fun ensureFullPlaylistLoaded() {
        val playlistId = _state.value.selectedPlaylistId ?: return
        if (_state.value.channels.isNotEmpty()) return // already loaded
        if (ensureFullLoadJob?.isActive == true) return // load in flight
        ensureFullLoadJob = scope.launch {
            try {
                val totalRows = withContext(backgroundDispatcher) {
                    channelRepo.getTotalChannelCount(playlistId)
                }
                if (totalRows > MAX_FULL_PLAYLIST_LOAD_IN_STATE) {
                    println(
                        "ensureFullPlaylistLoaded: skipped totalRows=$totalRows " +
                            "limit=$MAX_FULL_PLAYLIST_LOAD_IN_STATE to avoid Fire TV OOM",
                    )
                    _state.update { it.copy(isLoadingChannels = false, isLoadingGuide = false) }
                    return@launch
                }
                val enriched = withContext(backgroundDispatcher) {
                    channelRepo.getEnrichedChannels(playlistId)
                }
                if (enriched.isEmpty()) {
                    println("ensureFullPlaylistLoaded: DB returned 0 channels — stale generation? Skipping applyLoadedPlaylist to avoid buildGuideChannels recursion loop.")
                    _state.update { it.copy(isLoadingChannels = false) }
                    return@launch
                }
                applyLoadedPlaylist(
                    playlistId = playlistId,
                    previousPlaylistId = playlistId,
                    enriched = enriched,
                    restoreSavedState = true,
                    keepLoading = false,
                    guideErrorOverride = null,
                    epgStateOverride = null,
                )
            } catch (e: Exception) {
                println("ensureFullPlaylistLoaded failed")
            }
        }
    }

    fun ensureEpgLoaded(forceRefresh: Boolean = false) {
        val playlistId = _state.value.selectedPlaylistId ?: return
        ensureEpgLoaded(playlistId, forceRefresh)
    }

    /**
     * TV local-first path: hydrate guideProgrammes from the persisted EPG table
     * without starting a network refresh. Background workers own EPG refreshes;
     * foreground TV navigation should only read already-cached data.
     */
    fun hydrateCachedEpgOnly() {
        val playlistId = _state.value.selectedPlaylistId ?: return
        val playlist = _state.value.playlists.firstOrNull { it.id == playlistId }
        val epgSourceUrl = playlist.resolveEpgSourceUrl().orEmpty()
        if (epgSourceUrl.isBlank()) {
            _state.update { it.copy(epgState = EpgState.NotConfigured) }
            println("ChannelsEPG: cached-only skipped reason=no_epg_source")
            return
        }
        if (epgRefreshJob?.isActive == true) {
            println("ChannelsEPG: cached-only skipped reason=epg_job_active")
            return
        }

        epgRefreshJob = scope.launch {
            val cachedEpg = withContext(backgroundDispatcher) { channelRepo.getEpg(playlistId) }
            if (cachedEpg.programmesByChannelKey.isEmpty()) {
                println("ChannelsEPG: cached-only miss")
                return@launch
            }

            println(
                "ChannelsEPG: cached-only hit " +
                    "channels=${cachedEpg.channels.size} programmes=${cachedEpg.programmes.size} " +
                    "keys=${cachedEpg.programmesByChannelKey.size}",
            )
            _state.update {
                it.copy(
                    epgState = EpgState.Loaded(
                        sourceUrl = epgSourceUrl,
                        sourceChannelCount = cachedEpg.channels.size,
                        sourceProgrammeCount = cachedEpg.programmes.size,
                        matchedChannelCount = (it.epgState as? EpgState.Loaded)?.matchedChannelCount ?: 0,
                        unmatchedChannelCount = (it.epgState as? EpgState.Loaded)?.unmatchedChannelCount ?: 0,
                    ),
                    guideProgrammes = cachedEpg.programmesByChannelKey,
                    guideError = null,
                )
            }
            refreshSelectedCategoryChannels(playlistId)
        }
    }

    private fun ensureEpgLoaded(playlistId: String, forceRefresh: Boolean = false) {
        val playlist = _state.value.playlists.firstOrNull { it.id == playlistId }
        val epgSourceUrl = playlist.resolveEpgSourceUrl().orEmpty()
        if (epgSourceUrl.isBlank()) {
            _state.update { it.copy(epgState = EpgState.NotConfigured) }
            return
        }
        if (epgRefreshJob?.isActive == true && !forceRefresh) {
            return
        }
        if (forceRefresh) epgRefreshJob?.cancel()
        val requestId = ++epgRefreshRequestId

        epgRefreshJob = scope.launch {
            val cachedEpg = withContext(backgroundDispatcher) { channelRepo.getEpg(playlistId) }
            if (!forceRefresh && cachedEpg.programmesByChannelKey.isNotEmpty()) {
                // Stuff the programme map straight into state.guideProgrammes. Avoid
                // `buildGuideChannels()` here — that cascades into `ensureFullPlaylistLoaded`
                // which materialises all 70k+ channels into memory and OOMs the Fire TV.
                // Per-channel programme lookup happens lazily by canonical EPG key when
                // each channel row renders, so no global guide build is needed.
                _state.update {
                    it.copy(
                        epgState = EpgState.Loaded(
                            sourceUrl = epgSourceUrl,
                            sourceChannelCount = cachedEpg.channels.size,
                            sourceProgrammeCount = cachedEpg.programmes.size,
                            matchedChannelCount = (it.epgState as? EpgState.Loaded)?.matchedChannelCount ?: 0,
                            unmatchedChannelCount = (it.epgState as? EpgState.Loaded)?.unmatchedChannelCount ?: 0,
                        ),
                        guideProgrammes = cachedEpg.programmesByChannelKey,
                        guideError = null,
                        isLoadingGuide = false,
                        epgRefreshProgress = null,
                    )
                }
                refreshSelectedCategoryChannels(playlistId)
                return@launch
            }

            _state.update {
                it.copy(
                    epgState = EpgState.Loading,
                    guideError = null,
                    epgRefreshProgress = com.torve.domain.repository.EpgRefreshProgress(
                        phase = com.torve.domain.repository.EpgRefreshProgress.Phase.DOWNLOADING,
                    ),
                )
            }
            try {
                withContext(backgroundDispatcher) {
                    channelRepo.refreshEpg(playlistId, _state.value.hiddenChannels) { progress ->
                        if (requestId == epgRefreshRequestId && _state.value.selectedPlaylistId == playlistId) {
                            _state.update { it.copy(epgRefreshProgress = progress) }
                        }
                    }
                }
                val epg = withContext(backgroundDispatcher) { channelRepo.getEpg(playlistId) }
                if (requestId != epgRefreshRequestId || _state.value.selectedPlaylistId != playlistId) return@launch
                val refreshError = withContext(backgroundDispatcher) { channelRepo.getEpgLoadError(playlistId) }
                if (epg.programmesByChannelKey.isNotEmpty()) {
                    _state.update {
                        it.copy(
                            epgState = EpgState.Loaded(
                                sourceUrl = epgSourceUrl,
                                sourceChannelCount = epg.channels.size,
                                sourceProgrammeCount = epg.programmes.size,
                                matchedChannelCount = (it.epgState as? EpgState.Loaded)?.matchedChannelCount ?: 0,
                                unmatchedChannelCount = (it.epgState as? EpgState.Loaded)?.unmatchedChannelCount ?: 0,
                            ),
                            // The general cache only contains the first 160 schedules. Keep the
                            // visible group intact until its indexed lookups finish below.
                            guideProgrammes = if (it.selectedSubTab == ChannelsSubTab.GUIDE) it.guideProgrammes else epg.programmesByChannelKey,
                            guideError = refreshError,
                            isLoadingGuide = false,
                            epgRefreshProgress = null,
                        )
                    }
                    if (_state.value.selectedSubTab == ChannelsSubTab.GUIDE && _state.value.categoryChannels.isNotEmpty()) {
                        buildGuideChannels()
                    } else {
                        refreshSelectedCategoryChannels(playlistId)
                    }
                } else {
                    val message = refreshError ?: "EPG did not return any programme data."
                    _state.update {
                        it.copy(
                            epgState = EpgState.Error(message),
                            guideError = message,
                            isLoadingGuide = false,
                            epgRefreshProgress = null,
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                if (requestId == epgRefreshRequestId) {
                    _state.update {
                        it.copy(
                            epgState = EpgState.Error("EPG refresh cancelled."),
                            guideError = "EPG refresh cancelled.",
                            isLoadingGuide = false,
                            epgRefreshProgress = null,
                        )
                    }
                }
                throw cancelled
            } catch (error: Throwable) {
                if (requestId != epgRefreshRequestId) return@launch
                val message = error.message
                    ?: withContext(backgroundDispatcher) { channelRepo.getEpgLoadError(playlistId) }
                    ?: "Failed to load EPG"
                _state.update {
                    it.copy(
                        epgState = EpgState.Error(message),
                        guideError = message,
                        isLoadingGuide = false,
                        epgRefreshProgress = null,
                    )
                }
            }
        }
    }

    private suspend fun applyLoadedPlaylist(
        playlistId: String,
        previousPlaylistId: String?,
        enriched: List<EnrichedChannel>,
        restoreSavedState: Boolean,
        keepLoading: Boolean,
        guideErrorOverride: String?,
        epgStateOverride: EpgState?,
        rebuildGuide: Boolean = true,
    ) {
        // Heavy list operations (groupBy, mapNotNull, flatMap, distinct, sort)
        // over 76K+ items — run on IO to avoid main-thread starvation.
        data class CatalogPrep(
            val grouped: Map<String, List<EnrichedChannel>>,
            val countries: List<String>,
            val restoredGroup: String?,
            val restoredChannel: Channel?,
            val favoritesBound: Int,
        )

        val prepStartMs = Clock.System.now().toEpochMilliseconds()
        val liveEnriched = withContext(backgroundDispatcher) {
            enriched.filter { isLiveBrowseChannel(it.channel) }
        }
        val prep = withContext(backgroundDispatcher) {
            val grouped = liveEnriched.groupBy { it.channel.groupTitle ?: "Ungrouped" }
            val countries = liveEnriched.mapNotNull { it.channel.tvgCountry }
                .flatMap { it.split(",", ";").map(String::trim) }
                .filter { it.isNotBlank() }
                .distinct()
                .sorted()
            val restoredGroup = resolveRestoredGroup(playlistId, previousPlaylistId, grouped.keys, restoreSavedState)
            val restoredChannel = resolveRestoredChannel(playlistId, previousPlaylistId, liveEnriched, restoreSavedState)
            val favoritesBound = liveEnriched.count { it.channel.isFavorite }
            CatalogPrep(grouped, countries, restoredGroup, restoredChannel, favoritesBound)
        }
        val prepMs = Clock.System.now().toEpochMilliseconds() - prepStartMs
        println("STARTUP_METRIC: catalogPrep=${prepMs}ms groups=${prep.grouped.size} countries=${prep.countries.size}")

        println(
            "StartupRecovery: first render liveChannels=${liveEnriched.size}/${enriched.size} groups=${prep.grouped.size} " +
                "favoritesRebound=${prep.favoritesBound} restoredGroup=${prep.restoredGroup != null} " +
                "restoredChannel=${prep.restoredChannel != null} keepLoading=$keepLoading",
        )

        if (_state.value.selectedPlaylistId != playlistId) return
        _state.update { current ->
            if (current.selectedPlaylistId != playlistId) return@update current
            // Belt-and-braces: a successful applyLoadedPlaylist with a
            // non-empty `enriched` list proves the playlist parsed and
            // populated. Clear any stale `error` flag set by an
            // earlier transient failure so other UI surfaces (Settings
            // → Sources, provider-health rows, banners) don't keep
            // reporting "load failed" against a working catalogue.
            val clearedError = if (liveEnriched.isNotEmpty() && !current.ownsAddError) null else current.error
            // On a same-playlist refresh (background reload, EPG
            // catch-up), preserve the user's CURRENT selection instead
            // of restoring from prefs. Without this, a click on a new
            // category gets clobbered ~300ms later by the next refresh
            // cycle, producing a visible flicker between the user's
            // pick and the saved value (caught live in user recording
            // 2026-05-02 181744.mp4: HULU <-> DISNEY+ ping-pong every
            // 0.3s after clicking DISNEY+).
            val sameLoad = previousPlaylistId == playlistId
            val keptGroup = if (sameLoad && current.selectedGroup != null) {
                current.selectedGroup
            } else {
                prep.restoredGroup
            }
            val keptChannel = if (sameLoad && current.selectedChannel != null) {
                current.selectedChannel
            } else {
                prep.restoredChannel
            }
            current.copy(
                selectedPlaylistId = playlistId,
                channels = liveEnriched,
                groupedChannels = prep.grouped,
                isLoadingChannels = keepLoading,
                selectedGroup = keptGroup,
                selectedChannel = keptChannel,
                availableCountries = prep.countries,
                guideError = guideErrorOverride ?: current.guideError,
                epgState = epgStateOverride ?: current.epgState,
                error = clearedError,
            )
        }

        // Persist the actually-applied selection (which on a same-load
        // refresh is the user's current pick, not prep.restoredGroup) —
        // otherwise the pref would drift back to the stale restored
        // value and the next cold start would land on the wrong group.
        val appliedGroup = _state.value.selectedGroup
        val appliedChannel = _state.value.selectedChannel
        withContext(backgroundDispatcher) {
            persistSelectedGroup(playlistId, appliedGroup)
            appliedChannel?.let { persistSelectedChannel(playlistId, it) }
        }

        buildLiveCategories()
        if (rebuildGuide) {
            buildGuideChannels()
        }
    }

    private fun refreshPlaylistInBackground(
        playlistId: String,
        preserveVisibleCatalog: Boolean,
        restoreSavedState: Boolean,
        includeEpg: Boolean = false,
    ) {
        if (_state.value.selectedPlaylistId != playlistId) return
        val revision = selectionRevision
        backgroundRefreshJob?.cancel()
        backgroundRefreshJob = scope.launchWhenPlaybackIdle launch@{
            if (revision != selectionRevision || !prefsRepo.isAppFeatureEnabled(OptionalAppFeature.CHANNELS)) return@launch
            try {
                println(
                    "StartupRecovery: background refresh start " +
                        "preserveVisibleCatalog=$preserveVisibleCatalog includeEpg=$includeEpg",
                )
                if (!preserveVisibleCatalog) _state.update { it.copy(isLoadingChannels = true) }
                withContext(backgroundDispatcher) {
                    if (includeEpg) {
                        channelRepo.refreshPlaylist(playlistId)
                    } else {
                        channelRepo.refreshPlaylistCatalog(playlistId)
                    }
                    invalidateLiveCategoryCounts(playlistId)
                }
                if (revision != selectionRevision || _state.value.selectedPlaylistId != playlistId) return@launch
                loadFavoritesAsync()
                loadRecentlyViewedAsync()
                val refreshedLiveCounts = withContext(backgroundDispatcher) { liveCategoryCounts(playlistId) }
                if (refreshedLiveCounts.isNotEmpty()) {
                    val allCats = withContext(backgroundDispatcher) {
                        CategoryNameCleaner.processCategoryCountsOnly(refreshedLiveCounts)
                    }
                    val hiddenLower = _state.value.hiddenCategories.map { it.lowercase() }.toSet()
                    val visibleCats = allCats.filter { it.name.lowercase() !in hiddenLower }
                    _state.update { current ->
                        current.copy(
                            categories = retainLoadedCategoryChannels(current, visibleCats),
                            allCategories = retainLoadedCategoryChannels(current, allCats),
                            channels = emptyList(),
                            groupedChannels = emptyMap(),
                            isLoadingChannels = false,
                            error = if (current.ownsAddError) current.error else null,
                        )
                    }
                    withContext(backgroundDispatcher) { persistCachedCategoriesNow(allCats) }
                    hydrateInitialCategorySelection(
                        playlistId = playlistId,
                        previousPlaylistId = playlistId,
                        categories = visibleCats,
                        restoreSavedState = restoreSavedState,
                    )
                    refreshSelectedCategoryChannels(playlistId)
                    println(
                        "StartupRecovery: background refresh complete liveCategories=${visibleCats.size}",
                    )
                    return@launch
                }
                val refreshed = withContext(backgroundDispatcher) { channelRepo.getEnrichedChannels(playlistId) }
                // Update channels/categories but skip guide rebuild — the initial
                // buildGuideChannels() already rendered EPG and kicked off a
                // background refresh. Rebuilding here would cause a redundant EPG
                // network fetch and heavy recomposition with the large guideProgrammes map.
                applyLoadedPlaylist(
                    playlistId = playlistId,
                    previousPlaylistId = playlistId,
                    enriched = refreshed,
                    restoreSavedState = restoreSavedState,
                    keepLoading = false,
                    guideErrorOverride = null,
                    epgStateOverride = null,
                    rebuildGuide = false,
                )
                println(
                    "StartupRecovery: background refresh complete refreshedChannels=${refreshed.size}",
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                if (revision != selectionRevision || _state.value.selectedPlaylistId != playlistId) return@launch
                _state.update { current ->
                    current.copy(
                        isLoadingChannels = false,
                        error = when {
                            current.ownsAddError -> current.error
                            preserveVisibleCatalog && current.hasUsableCatalogFor(playlistId) -> null
                            else -> UserFacingError.CHANNEL_LOAD_FAILED.messageKey
                        },
                    )
                }
            }
        }
    }

    private suspend fun resolvePreferredPlaylistId(playlists: List<ChannelPlaylist>): String? {
        if (playlists.isEmpty()) return null
        val currentSelected = _state.value.selectedPlaylistId
        if (currentSelected != null && playlists.any { it.id == currentSelected }) {
            return currentSelected
        }
        val saved = prefsRepo.getString(KEY_CHANNELS_SELECTED_PLAYLIST)
            ?: currentBootstrapUserId()?.let { userId ->
                localSettingsRepo?.getString(channelsBootstrapSelectedPlaylistKey(userId))
            }
        if (saved != null && playlists.any { it.id == saved }) {
            return saved
        }
        return playlists.first().id
    }

    private suspend fun resolveRestoredGroup(
        playlistId: String,
        previousPlaylistId: String?,
        availableGroups: Set<String>,
        restoreSavedState: Boolean,
    ): String? {
        val currentGroup = _state.value.selectedGroup
        if (previousPlaylistId == playlistId && currentGroup in availableGroups) {
            return currentGroup
        }
        if (!restoreSavedState) return null
        val savedGroup = prefsRepo.getString(selectedGroupKey(playlistId))
        return savedGroup?.takeIf { it in availableGroups }
    }

    private suspend fun resolveRestoredChannel(
        playlistId: String,
        previousPlaylistId: String?,
        enriched: List<EnrichedChannel>,
        restoreSavedState: Boolean,
    ): Channel? {
        val currentChannel = _state.value.selectedChannel
        if (currentChannel != null &&
            previousPlaylistId == playlistId &&
            enriched.any { candidate -> channelMatchesIdentity(candidate.channel, stableChannelId(currentChannel)) }
        ) {
            return enriched.first { candidate -> channelMatchesIdentity(candidate.channel, stableChannelId(currentChannel)) }.channel
        }
        if (!restoreSavedState) return null

        val savedChannelId = prefsRepo.getString(selectedChannelKey(playlistId))
            ?: prefsRepo.getString(lastWatchedChannelKey(playlistId))
            ?: return null
        val restored = enriched.firstOrNull { channelMatchesIdentity(it.channel, savedChannelId) }?.channel
        println(
            "StartupRecovery: restored channel lookup success=${restored != null}",
        )
        return restored
    }

    private suspend fun persistSelectedGroup(
        playlistId: String,
        group: String?,
    ) {
        if (group.isNullOrBlank()) {
            prefsRepo.remove(selectedGroupKey(playlistId))
        } else {
            prefsRepo.setString(selectedGroupKey(playlistId), group)
        }
    }

    private suspend fun persistSelectedChannel(
        playlistId: String,
        channel: Channel,
    ) {
        // A database write already in progress may not stop on cancellation.
        // Serialize it with newer writes so the last selection wins.
        selectedChannelWriteMutex.withLock {
            val current = _state.value
            if (!current.selectedChannel.sameStreamAs(channel) ||
                (current.selectedPlaylistId ?: channel.playlistId) != playlistId
            ) return@withLock
            try {
                prefsRepo.setString(selectedChannelKey(playlistId), stableChannelId(channel))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A failed preference write must not interrupt live playback.
            }
        }
    }

    private suspend fun persistLastWatchedChannel(channel: Channel) {
        prefsRepo.setString(lastWatchedChannelKey(channel.playlistId), stableChannelId(channel))
    }

    private fun selectedGroupKey(playlistId: String): String = "$KEY_CHANNELS_SELECTED_GROUP_PREFIX$playlistId"

    private fun selectedChannelKey(playlistId: String): String = "$KEY_CHANNELS_SELECTED_CHANNEL_PREFIX$playlistId"

    private fun lastWatchedChannelKey(playlistId: String): String = "$KEY_CHANNELS_LAST_WATCHED_CHANNEL_PREFIX$playlistId"

    private fun debugLog(message: String) {
        if (EPG_DEBUG_LOG_ENABLED) {
            println(message)
        }
    }

    private fun prioritizeGuideChannels(
        channels: List<EnrichedChannel>,
        selectedGroup: String?,
        groupedChannels: Map<String, List<EnrichedChannel>>,
    ): List<EnrichedChannel> {
        if (channels.size <= MAX_GUIDE_CHANNELS_IN_STATE) return channels
        val prioritized = LinkedHashMap<String, EnrichedChannel>(MAX_GUIDE_CHANNELS_IN_STATE)
        selectedGroup
            ?.let(groupedChannels::get)
            .orEmpty()
            .forEach { enriched ->
                prioritized[stableChannelId(enriched.channel)] = enriched
            }
        channels.forEach { enriched ->
            val stableId = stableChannelId(enriched.channel)
            if (stableId !in prioritized) {
                prioritized[stableId] = enriched
            }
            if (prioritized.size >= MAX_GUIDE_CHANNELS_IN_STATE) {
                return prioritized.values.toList()
            }
        }
        return prioritized.values.toList()
    }

    private fun ChannelPlaylist?.resolveEpgSourceUrl(): String? {
        val playlist = this ?: return null
        if (playlist.hasAdditionalEpg) return "Saved EPG sources"
        if (!playlist.useDefaultEpg) return null
        val explicit = playlist.epgUrl?.trim()?.takeIf { it.isNotEmpty() }
        if (explicit != null) return explicit
        if (playlist.type != PlaylistType.XTREAM) return null
        val server = playlist.server?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: return null
        val username = playlist.username?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val password = playlist.password?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return "$server/xmltv.php?username=$username&password=$password"
    }
}
