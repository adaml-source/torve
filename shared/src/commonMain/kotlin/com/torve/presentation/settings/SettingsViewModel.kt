package com.torve.presentation.settings
import com.torve.domain.model.credentialKey
import com.torve.data.metadata.tmdbExtensionSelection

import com.torve.presentation.error.defaultMessage
import com.torve.data.auth.UserIdProvider
import com.torve.data.auth.checkPersonalScope
import com.torve.data.auth.withPersonalDataScope
import com.torve.data.ai.AiProvider
import com.torve.data.ai.AiSuggestClient
import com.torve.data.debrid.DebridClient
import com.torve.data.panda.readPandaDebridActivationSnapshot
import com.torve.data.panda.writePandaDebridActivationSnapshot
import com.torve.data.panda.enabledCredentials
import com.torve.data.panda.pandaProviderId
import com.torve.data.kodi.KodiClient
import com.torve.data.kodi.KodiHost
import com.torve.data.simkl.SimklClient
import com.torve.data.trakt.TraktClient
import com.torve.data.trakt.TraktTokens
import com.torve.data.trakt.api.TraktAuthorizedApi
import com.torve.data.trakt.auth.TraktTokenStore
import com.torve.data.trakt.repo.TraktSyncRepository
import com.torve.db.TorveDatabase
import com.torve.data.integrations.normalizeSeerrRequestSite
import com.torve.data.integrations.readSeerrRequestSites
import com.torve.data.integrations.SEERR_REQUEST_SITE_URLS_KEY
import com.torve.data.integrations.SEERR_REQUEST_SITE_NAMES_KEY
import com.torve.data.integrations.readLegacySeerrRequestSiteLinks
import com.torve.data.integrations.SyncedSeerrServerLink
import com.torve.data.integrations.SeerrServerLink
import com.torve.data.integrations.readSeerrRequestSiteLinks
import com.torve.data.integrations.readSeerrRequestSiteNames
import com.torve.domain.integrations.IntegrationSecretKey
import com.torve.domain.integrations.IntegrationSecretStore
import com.torve.domain.integrations.IntegrationStorageMode
import com.torve.domain.integrations.LibraryOverlayService
import com.torve.domain.integrations.MediaLifecycleService
import com.torve.domain.integrations.buildJellyfinAccountPayload
import com.torve.domain.model.CardOrientation
import com.torve.domain.model.CardPrefs
import com.torve.domain.model.CardStyle
import com.torve.domain.model.CardStylePreset
import com.torve.domain.model.HomeSectionConfig
import com.torve.domain.model.CodecPreference
import com.torve.domain.model.AutoSourceMode
import com.torve.domain.model.DEFAULT_STREAM_GROUPS
import com.torve.domain.model.DebridServiceType
import com.torve.domain.model.HdrMode
import com.torve.domain.model.RegexPattern
import com.torve.domain.model.StreamGroup
import com.torve.data.ratings.OmdbClient
import com.torve.domain.model.RatingDisplayPrefs
import com.torve.domain.model.RatingSource
import com.torve.domain.model.defaultTorveWeights
import com.torve.domain.diagnostics.DiagnosticsRedactor
import com.torve.domain.model.StreamPreferences
import com.torve.domain.model.StreamQuality
import com.torve.domain.model.NextEpisodeMode
import com.torve.domain.model.NextEpisodePreparationMode
import com.torve.domain.model.SourceFallbackPolicy
import com.torve.domain.model.SourceLanguageMatchMode
import com.torve.domain.model.UnknownSourceMetadataPolicy
import com.torve.domain.model.canResolveStreams
import com.torve.domain.player.DesktopPlaybackHotkeys
import com.torve.domain.player.SegmentActionMode
import com.torve.domain.repository.AddonRepository
import com.torve.domain.repository.PreferencesRepository
import com.torve.domain.repository.WatchHistoryRepository
import com.torve.domain.repository.WatchProgressRepository
import com.torve.domain.repository.WatchlistRepository
import com.torve.domain.streams.StreamFilterPreferenceKeys
import com.torve.domain.streams.StreamRulesImportResult
import com.torve.domain.streams.StreamRulesJson
import com.torve.domain.streams.StreamRulePatternValidator
import com.torve.domain.sync.SyncRepository
import com.torve.platform.NetworkMonitor
import com.torve.platform.recommendedMaxQuality
import com.torve.platform.torveVerboseLog
import com.torve.presentation.integrations.syncSharedCredential
import com.torve.presentation.settings.SettingsRefreshNotifier
import com.torve.util.ioDispatcher
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock
import kotlin.random.Random

private data class SmartPlaybackSavedSettings(
    val minSourceSizePerHourMb: Int,
    val nextEpisodeMode: NextEpisodeMode,
    val preparationMode: NextEpisodePreparationMode,
    val preloadBufferSeconds: Int,
    val preloadMaxMb: Int,
    val preloadWifiOnly: Boolean,
    val languageMatchMode: SourceLanguageMatchMode,
    val unknownSizePolicy: UnknownSourceMetadataPolicy,
    val unknownLanguagePolicy: UnknownSourceMetadataPolicy,
    val fallbackPolicy: SourceFallbackPolicy,
)

enum class OpenSubtitlesKeySaveResult { DEVICE_ONLY, SYNCED, SYNC_FAILED, REMOVED, REMOVE_SYNC_FAILED }

class SettingsViewModel(
    private val debridClient: DebridClient,
    private val traktClient: TraktClient,
    private val simklClient: SimklClient,
    private val kodiClient: KodiClient,
    private val database: TorveDatabase,
    private val prefsRepo: PreferencesRepository,
    private val syncRepo: SyncRepository,
    private val networkMonitor: NetworkMonitor,
    private val traktTokenStore: TraktTokenStore,
    private val traktAuthorizedApi: TraktAuthorizedApi,
    private val traktSyncRepo: TraktSyncRepository,
    private val watchlistRepo: WatchlistRepository,
    private val watchHistoryRepo: WatchHistoryRepository,
    private val watchProgressRepo: WatchProgressRepository,
    private val integrationSecretStore: IntegrationSecretStore,
    private val libraryOverlayService: LibraryOverlayService,
    private val omdbClient: OmdbClient,
    private val aiSuggestClient: AiSuggestClient,
    private val settingsRefreshNotifier: SettingsRefreshNotifier,
    private val addonRepo: AddonRepository,
    private val userIdProvider: UserIdProvider,
    private val mediaLifecycleService: MediaLifecycleService? = null,
    private val simklSyncService: com.torve.data.simkl.SimklSyncService? = null,
    private val configuredUsenet: com.torve.data.usenet.NativeUsenetSources? = null,
    private val embyLibrary: com.torve.data.integrations.EmbyLibrary? = null,
    private val householdSync: com.torve.data.profile.HouseholdSyncService? = null,
    private val plexAccount: com.torve.data.integrations.PlexAccountConnection? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = MutableStateFlow(SettingsUiState())
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    private var debridPollJob: Job? = null
    private var plexAccountJob: Job? = null
    private var plexAccountGeneration = 0
    private var plexDiscoveryJob: Job? = null
    private var traktAuthRequestJob: Job? = null
    private var traktPollJob: Job? = null
    private val traktSyncCoordinator = TraktSyncCoordinator(
        scope = scope,
        prepareSession = { ensureTraktSessionReady() },
        importTrakt = { initialTraktImport() },
        onStarted = { _state.update { it.copy(traktSyncing = true, traktSyncSuccess = false, traktError = null) } },
        onFinished = { success ->
            _state.update { it.copy(traktSyncing = false, traktSyncSuccess = success) }
            scope.launch { refreshTraktPendingWrites() }
        },
        onFailure = { _state.update { it.copy(traktError = com.torve.presentation.error.UserFacingError.INTEGRATION_CONNECT_FAILED.defaultMessage()) } },
    )
    private var rdStartupRefreshDone = false
    private var simklValidationRunning = false
    private var simklLastValidatedAt = 0L

    /**
     * Callback to push an integration credential to the backend.
     * Set by the DI layer after construction to avoid circular dependency.
     * Signature returns true when the encrypted account write succeeds.
     */
    var onIntegrationSaved:
        (suspend (String, Map<String, String>, String?, Map<String, String>) -> Boolean)? = null

    /**
     * Removes an account-backed integration after an explicit disconnect.
     * The local disconnect tombstone remains authoritative when this write is
     * offline; account restore retries the backend deletion on the next sync.
     */
    var onIntegrationDeleted: (suspend (String) -> Boolean)? = null

    /** Notifies the TMDB client when the user changes the app language. Set by DI. */
    var onLanguageChanged: ((AppLanguage) -> Unit)? = null
    var onOptionalFeaturesChanged: (suspend () -> Unit)? = null

    fun setOptionalAppFeature(feature: OptionalAppFeature, enabled: Boolean) {
        scope.launch(com.torve.data.auth.PersonalDataScope(userIdProvider.currentUserId(), userIdProvider.currentProfileId())) {
            prefsRepo.setString(feature.preferenceKey, enabled.toString())
            _state.update { it.copy(optionalAppFeatures = it.optionalAppFeatures.withEnabled(feature, enabled)) }
            onOptionalFeaturesChanged?.invoke()
            settingsRefreshNotifier.notifyRefresh(Clock.System.now().toEpochMilliseconds())
        }
    }

    fun setTmdbCatalogueEnabled(enabled: Boolean) = setTmdbExtensionChoice(true, enabled)
    fun setTmdbEnrichmentEnabled(enabled: Boolean) = setTmdbExtensionChoice(false, enabled)

    private fun setTmdbExtensionChoice(catalogue: Boolean, enabled: Boolean) {
        if (com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly) return
        val owner = userIdProvider.currentDataUserId()
        scope.launch(com.torve.data.auth.PersonalDataScope(userIdProvider.currentUserId(), userIdProvider.currentProfileId())) {
            val key = if (catalogue) com.torve.data.metadata.KEY_TMDB_CATALOGUE_ENABLED
                else com.torve.data.metadata.KEY_TMDB_ENRICHMENT_ENABLED
            prefsRepo.setString(key, enabled.toString())
            if (owner != userIdProvider.currentDataUserId()) return@launch
            _state.update { if (catalogue) it.copy(tmdbCatalogueEnabled = enabled)
                else it.copy(tmdbEnrichmentEnabled = enabled) }
            settingsRefreshNotifier.notifyRefresh(Clock.System.now().toEpochMilliseconds())
        }
    }

    companion object {
        const val KEY_DEBRID_PROVIDER = "debrid_provider"
        const val KEY_DEBRID_API_KEY = "debrid_api_key"
        const val KEY_DEBRID_RD_REFRESH = "debrid_rd_refresh_token"
        const val KEY_DEBRID_RD_CLIENT_ID = "debrid_rd_client_id"
        const val KEY_DEBRID_RD_CLIENT_SECRET = "debrid_rd_client_secret"
        const val KEY_DEBRID_RD_EXPIRES_AT = "debrid_rd_expires_at"
        const val KEY_TRAKT_CLIENT_ID = "trakt_client_id"
        const val KEY_TRAKT_CLIENT_SECRET = "trakt_client_secret"
        const val KEY_TRAKT_ACCESS_TOKEN = "trakt_access_token"
        const val KEY_TRAKT_REFRESH_TOKEN = "trakt_refresh_token"
        const val KEY_TRAKT_LAST_SYNC_TIME = "trakt_last_sync_time"
        const val KEY_AVAILABILITY_LAST_SYNC_TIME = "availability_last_sync_time"
        const val KEY_LIBRARY_OVERLAY_LAST_SYNC_TIME = "library_overlay_last_sync_time"
        const val KEY_MAX_QUALITY = "stream_max_quality"
        const val KEY_MIN_QUALITY = "stream_min_quality"
        const val KEY_MAX_FILE_SIZE_MB = "stream_max_file_size_mb"
        const val KEY_MIN_SOURCE_SIZE_PER_HOUR_MB = "stream_min_source_size_per_hour_mb"
        const val KEY_HIDE_WATCHED = "browse_hide_watched"
        const val KEY_EXCLUDE_SEASON_PACKS = "stream_exclude_season_packs"
        const val KEY_MATCH_FRAME_RATE = "playback_match_frame_rate"
        const val KEY_KEEP_SUBTITLES_ABOVE_CONTROLS = "playback_keep_subtitles_above_controls"
        const val KEY_CACHED_ONLY = "stream_cached_only"
        const val KEY_HDR_ENABLED = "stream_hdr_enabled"
        const val KEY_TRAKT_SCROBBLE = "trakt_scrobble_enabled"
        const val KEY_SIMKL_CLIENT_ID = "simkl_client_id"
        const val KEY_SIMKL_ACCESS_TOKEN = "simkl_access_token"
        const val KEY_KODI_HOSTS = "kodi_hosts_json"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_SHOW_REMAINING_EPISODES = "show_remaining_episodes"
        const val KEY_RAIL_SPACING_DP = "rail_spacing_dp"
        const val KEY_APP_LANGUAGE = "app_language"
        const val KEY_WATCH_NOW_QUALITY = "watch_now_quality_v1"
        const val KEY_AUTO_PLAY_ENABLED = "auto_play_enabled"
        const val KEY_CODEC_PREFERENCE = "codec_preference"
        const val KEY_HDR_MODE = "hdr_mode"
        const val KEY_AUTO_PLAY_NEXT_EPISODE = "auto_play_next_episode"
        const val KEY_NEXT_EPISODE_MODE = "next_episode_mode"
        const val KEY_NEXT_EPISODE_PREPARATION_MODE = "next_episode_preparation_mode"
        const val KEY_NEXT_EPISODE_PRELOAD_BUFFER_SECONDS = "next_episode_preload_buffer_seconds"
        const val KEY_NEXT_EPISODE_PRELOAD_MAX_MB = "next_episode_preload_max_mb"
        const val KEY_NEXT_EPISODE_PRELOAD_WIFI_ONLY = "next_episode_preload_wifi_only"
        const val KEY_SKIP_INTRO_MODE = "playback_skip_intro_mode"
        const val KEY_SKIP_RECAP_MODE = "playback_skip_recap_mode"
        const val KEY_PLAY_NEXT_CREDITS_MODE = "playback_play_next_credits_mode"
        const val KEY_PROTECT_POST_CREDIT = "playback_protect_post_credit"
        const val KEY_SMART_SEGMENT_DETECTION = "playback_smart_segment_detection"
        const val KEY_SOURCE_LANGUAGE_MATCH_MODE = "source_language_match_mode"
        const val KEY_UNKNOWN_SOURCE_SIZE_POLICY = "unknown_source_size_policy"
        const val KEY_UNKNOWN_SOURCE_LANGUAGE_POLICY = "unknown_source_language_policy"
        const val KEY_SOURCE_FALLBACK_POLICY = "source_fallback_policy"
        const val KEY_AUTO_SOURCE_MODE = "auto_source_mode"
        const val KEY_ALLOW_4K_AUTO = "allow_4k_auto"
        const val KEY_PREFER_COMPATIBLE_CODECS = "prefer_compatible_codecs"
        const val KEY_TV_TRANSPORT_SKIP_ENABLED = "tv_transport_skip_enabled"
        const val KEY_TV_PROGRESSIVE_SKIP_ENABLED = "tv_progressive_skip_enabled"
        const val KEY_TV_SKIP_RESET_WINDOW_MS = "tv_skip_reset_window_ms"
        const val KEY_TV_EXPLICIT_TIMELINE_SCRUB_ENABLED = "tv_explicit_timeline_scrub_enabled"
        const val KEY_SEEK_STEP_SECONDS = "seek_step_seconds"
        const val KEY_SUBTITLES_ENABLED_DEFAULT = "subtitles_enabled_default"
        const val KEY_PREFERRED_SUBTITLE_LANGUAGE = "preferred_subtitle_language"
        const val KEY_PREFERRED_AUDIO_LANGUAGE = "preferred_audio_language"
        const val KEY_ALLOW_SUBTITLE_LANGUAGE_FALLBACK = "allow_subtitle_language_fallback"
        const val KEY_REMEMBER_VOLUME = "remember_volume"
        const val KEY_LAST_VOLUME = "last_volume"
        const val KEY_DESKTOP_PLAYBACK_HOTKEYS = "desktop_playback_hotkeys"
        const val KEY_MOVIE_DOWNLOAD_PATH = "movie_download_path"
        const val KEY_SHOW_DOWNLOAD_PATH = "show_download_path"
        const val KEY_ADULT_DOWNLOAD_PATH = "adult_download_path"
        const val KEY_SPORTS_DOWNLOAD_PATH = "sports_download_path"
        const val KEY_DOWNLOAD_SCAN_FOLDERS = "download_scan_folders"
        const val KEY_LAST_SYNC_TIME = "last_sync_time"
        const val KEY_REGEX_PATTERNS = StreamFilterPreferenceKeys.REGEX_PATTERNS
        const val KEY_STREAM_GROUPS = StreamFilterPreferenceKeys.STREAM_GROUPS
        const val KEY_DEDUPE_RESULTS = "dedupe_results"
        // Recording preferences. See RecordingPreferences for the typed
        // wrapper. Stored as plain strings so they survive serialization.
        const val KEY_RECORDING_DEFAULT_DURATION_MIN = "recording_default_duration_min"
        const val KEY_RECORDING_PRE_ROLL_MIN = "recording_pre_roll_min"
        const val KEY_RECORDING_POST_ROLL_MIN = "recording_post_roll_min"
        const val KEY_RECORDING_MAX_CONCURRENT = "recording_max_concurrent"
        // Dedicated folder for recordings. Distinct from movie/tv download
        // paths because users frequently want recordings on a different
        // disk (often a media server NAS share). When empty, the record
        // button surfaces a "set the path first" notification rather than
        // silently failing or scribbling into the movies folder.
        const val KEY_RECORDING_DOWNLOAD_PATH = "recording_download_path"
        const val KEY_CLAUDE_API_KEY = "claude_api_key"
        const val KEY_AI_PROVIDER = "ai_provider"
        const val KEY_CHATGPT_API_KEY = "chatgpt_api_key"
        const val KEY_GEMINI_API_KEY = "gemini_api_key"
        const val KEY_PERPLEXITY_API_KEY = "perplexity_api_key"
        const val KEY_DEEPSEEK_API_KEY = "deepseek_api_key"
        const val KEY_OPENSUBTITLES_API_KEY = "opensubtitles_api_key"
        const val KEY_OMDB_API_KEY = "omdb_api_key"
        const val KEY_MDBLIST_API_KEY = "mdblist_api_key"
        const val KEY_JELLYFIN_SERVER_URL = "jellyfin_server_url"
        const val KEY_PLEX_SERVER_URL = "plex_server_url"
        const val KEY_SEERR_SERVER_URL = "seerr_server_url"
        internal const val KEY_SEERR_REQUEST_SITE_URLS = SEERR_REQUEST_SITE_URLS_KEY
        const val KEY_REGION_CODE = "content_region_code"
        const val KEY_RATING_PREFS = "rating_display_prefs"
        const val KEY_CARD_PREFS = "card_prefs"
        const val KEY_CARD_STYLE_PRESETS = "card_style_presets"
        const val KEY_CARD_DEFAULT_PRESET_ID = "card_style_default_preset_id"
        const val KEY_HOME_LAYOUT_SOURCE = "home_layout_source"
        const val KEY_MOVIES_HERO = "movies_hero_enabled"
        const val KEY_SHOWS_HERO = "shows_hero_enabled"
        const val KEY_LAN_SERVING_ENABLED = "lan_serving_enabled"
        /**
         * Prompt 9 — desktop-only. Controls bind interface when
         * [KEY_LAN_SERVING_ENABLED] is also true. Values: "loopback"
         * (default) or "lan". When "lan", the desktop's HTTP server
         * accepts connections from peer devices on the same LAN; when
         * "loopback" only the desktop talks to itself. The toggle is
         * intentionally distinct from the master enable so the user
         * can opt into LAN exposure deliberately.
         */
        const val KEY_LAN_SERVING_BIND = "lan_serving_bind"
        /**
         * Prompt 9 — mobile-only. When true (default) the LAN-stream
         * route chooser refuses to play a LAN URL while the device is
         * on cellular, falling through to the provider stream or a
         * re-download prompt. Set false to use cellular freely.
         */
        const val KEY_LAN_PLAYBACK_WIFI_ONLY = "lan_playback_wifi_only"

        /** Mask a secret value for display: show last 4 chars only. */
        fun maskSecret(value: String): String {
            if (value.isBlank()) return ""
            if (value.length <= 4) return "••••"
            return "••••" + value.takeLast(4)
        }
    }

    private val jsonParser = Json { ignoreUnknownKeys = true }
    private val seerrRequestSitesLock = Mutex()

    private fun debridSecretKey(provider: DebridServiceType): IntegrationSecretKey = provider.credentialKey

    private suspend fun buildDebridSyncCredentials(
        provider: DebridServiceType,
        apiKey: String,
    ): Map<String, String> {
        val credentials = linkedMapOf<String, String>()
        if (apiKey.isNotBlank()) {
            credentials["api_key"] = apiKey
        }
        if (provider == DebridServiceType.REAL_DEBRID) {
            integrationSecretStore.get(IntegrationSecretKey.DEBRID_RD_REFRESH_TOKEN)
                ?.takeIf { it.isNotBlank() }
                ?.let { credentials["refresh_token"] = it }
            integrationSecretStore.get(IntegrationSecretKey.DEBRID_RD_CLIENT_ID)
                ?.takeIf { it.isNotBlank() }
                ?.let { credentials["client_id"] = it }
            integrationSecretStore.get(IntegrationSecretKey.DEBRID_RD_CLIENT_SECRET)
                ?.takeIf { it.isNotBlank() }
                ?.let { credentials["client_secret"] = it }
        }
        return credentials
    }

    private var savedSettingsJob: Job? = null
    private var savedSettingsOwner: Pair<String?, String?>? = null
    private var savedSettingsRefreshPending = false

    init {
        loadSavedSettings()
        scope.launch {
            // Debounce: during startup the notifier fires multiple times in
            // quick succession (account-session init, panda config check,
            // addon sync, policy invalidate). Without a debounce every
            // downstream listener re-runs loadSavedSettings() and re-reads
            // every secure-store key. 500ms collapses the burst.
            @OptIn(kotlinx.coroutines.FlowPreview::class)
            settingsRefreshNotifier.events
                .debounce(500L)
                .collect {
                    refreshSettings()
                }
        }
    }

    /** Re-read all settings from disk/secure store. Call after sync import or logout. */
    fun refreshSettings() {
        loadSavedSettings()
    }

    /**
     * One-time migration: if a secret exists in the plaintext preferences DB
     * but not yet in the encrypted secure store, move it there and delete the pref.
     * After this, the pref key is gone — [loadSavedSettings] reads only from secure store.
     */
    private suspend fun migrateSecretPref(prefKey: String, secretKey: IntegrationSecretKey) {
        if (integrationSecretStore.get(secretKey) != null) return
        val legacy = prefsRepo.getString(prefKey)
        if (!legacy.isNullOrBlank()) {
            integrationSecretStore.put(secretKey, legacy)
            prefsRepo.remove(prefKey)
        }
    }

    private fun loadSavedSettings() {
        val owner = userIdProvider.currentUserId() to userIdProvider.currentProfileId()
        if (savedSettingsJob?.isActive == true && savedSettingsOwner == owner) {
            savedSettingsRefreshPending = true
            return
        }
        savedSettingsJob?.cancel()
        savedSettingsOwner = owner
        savedSettingsJob = scope.launch(com.torve.data.auth.PersonalDataScope(owner.first, owner.second)) {
            do {
                savedSettingsRefreshPending = false
                loadSavedSettingsSnapshot()
            } while (savedSettingsRefreshPending)
        }
    }

    suspend fun awaitPlaybackSettings() {
        check(withTimeoutOrNull(10_000L) {
            state.first { it.playbackSettingsLoaded && it.personalDataUserId == userIdProvider.currentDataUserIdOrNull() }
        } != null) { "Playback settings have not finished loading" }
    }

    // Build on a new guest state. Never reuse fields from the previous signed-in profile.
    private suspend fun fireGuestPreferences(guest: SettingsUiState): SettingsUiState {
        val values = prefsRepo.getStrings(com.torve.data.account.AccountAwarePreferencesRepository.fireGuestKeys)
        fun flag(key: String, default: Boolean) = values[key]?.toBooleanStrictOrNull() ?: default
        fun <T : Enum<T>> option(key: String, choices: List<T>, default: T) =
            choices.firstOrNull { it.name == values[key] } ?: default
        val smart = loadSmartPlaybackSettings(flag(KEY_AUTO_PLAY_NEXT_EPISODE, true))
        val ratings = values[KEY_RATING_PREFS]?.let {
            runCatching { jsonParser.decodeFromString<RatingDisplayPrefs>(it) }.getOrNull()
        }?.let(::sanitizeRatingPrefs)
        return guest.copy(
            optionalAppFeatures = OptionalAppFeature.availableEntries.fold(OptionalAppFeatures()) { result, feature ->
                result.withEnabled(feature, flag(feature.preferenceKey, true))
            },
            ratingPrefs = ratings ?: guest.ratingPrefs,
            minQuality = option(KEY_MIN_QUALITY, StreamQuality.entries, guest.minQuality),
            maxQuality = option(KEY_MAX_QUALITY, StreamQuality.entries, guest.maxQuality),
            maxFileSizeMb = values[KEY_MAX_FILE_SIZE_MB]?.toIntOrNull(),
            autoSourceMode = option(KEY_AUTO_SOURCE_MODE, AutoSourceMode.entries, guest.autoSourceMode),
            codecPreference = option(KEY_CODEC_PREFERENCE, CodecPreference.entries, guest.codecPreference),
            hdrMode = option(KEY_HDR_MODE, HdrMode.entries, guest.hdrMode),
            nextEpisodeMode = smart.nextEpisodeMode,
            autoPlayNextEpisodeEnabled = smart.nextEpisodeMode != NextEpisodeMode.OFF,
            nextEpisodePreparationMode = smart.preparationMode,
            nextEpisodePreloadBufferSeconds = smart.preloadBufferSeconds,
            nextEpisodePreloadMaxMb = smart.preloadMaxMb,
            nextEpisodePreloadWifiOnly = smart.preloadWifiOnly,
            sourceLanguageMatchMode = smart.languageMatchMode,
            unknownSourceSizePolicy = smart.unknownSizePolicy,
            unknownSourceLanguagePolicy = smart.unknownLanguagePolicy,
            sourceFallbackPolicy = smart.fallbackPolicy,
            minSourceSizePerHourMb = smart.minSourceSizePerHourMb,
            skipIntroMode = readSegmentActionMode(KEY_SKIP_INTRO_MODE, guest.skipIntroMode),
            skipRecapMode = readSegmentActionMode(KEY_SKIP_RECAP_MODE, guest.skipRecapMode),
            playNextDuringCreditsMode = readSegmentActionMode(KEY_PLAY_NEXT_CREDITS_MODE, guest.playNextDuringCreditsMode),
            preferredAudioLanguage = values[KEY_PREFERRED_AUDIO_LANGUAGE].orEmpty(),
            preferredSubtitleLanguage = values[KEY_PREFERRED_SUBTITLE_LANGUAGE].orEmpty(),
            seekStepSeconds = values[KEY_SEEK_STEP_SECONDS]?.toIntOrNull()?.coerceIn(5, 60) ?: guest.seekStepSeconds,
            allowSubtitleLanguageFallback = flag(KEY_ALLOW_SUBTITLE_LANGUAGE_FALLBACK, guest.allowSubtitleLanguageFallback),
            subtitlesEnabledByDefault = flag(KEY_SUBTITLES_ENABLED_DEFAULT, guest.subtitlesEnabledByDefault),
            keepSubtitlesAboveControls = flag(KEY_KEEP_SUBTITLES_ABOVE_CONTROLS, guest.keepSubtitlesAboveControls),
            smartSegmentDetectionEnabled = flag(KEY_SMART_SEGMENT_DETECTION, guest.smartSegmentDetectionEnabled),
            protectPostCreditScenes = flag(KEY_PROTECT_POST_CREDIT, guest.protectPostCreditScenes),
            hideWatched = flag(KEY_HIDE_WATCHED, guest.hideWatched),
            autoPlayEnabled = flag(KEY_AUTO_PLAY_ENABLED, guest.autoPlayEnabled),
            excludeSeasonPacks = flag(KEY_EXCLUDE_SEASON_PACKS, guest.excludeSeasonPacks),
            cachedOnly = flag(KEY_CACHED_ONLY, guest.cachedOnly),
            matchFrameRate = flag(KEY_MATCH_FRAME_RATE, guest.matchFrameRate),
            allow4kAuto = flag(KEY_ALLOW_4K_AUTO, guest.allow4kAuto),
            preferCompatibleCodecs = flag(KEY_PREFER_COMPATIBLE_CODECS, guest.preferCompatibleCodecs),
            tvProgressiveSkipEnabled = flag(KEY_TV_PROGRESSIVE_SKIP_ENABLED, guest.tvProgressiveSkipEnabled),
            tvTransportSkipEnabled = flag(KEY_TV_TRANSPORT_SKIP_ENABLED, guest.tvTransportSkipEnabled),
            tvExplicitTimelineScrubEnabled = flag(KEY_TV_EXPLICIT_TIMELINE_SCRUB_ENABLED, guest.tvExplicitTimelineScrubEnabled),
            moviesHeroEnabled = flag(KEY_MOVIES_HERO, guest.moviesHeroEnabled),
            showsHeroEnabled = flag(KEY_SHOWS_HERO, guest.showsHeroEnabled),
        )
    }

    private suspend fun loadSavedSettingsSnapshot() {
            val showRemainingEpisodes = prefsRepo.getString(KEY_SHOW_REMAINING_EPISODES) != "false"
            val railSpacingDp = prefsRepo.getString(KEY_RAIL_SPACING_DP)?.toIntOrNull()?.coerceIn(0, 64)
            if (!userIdProvider.isSignedIn()) {
                rdStartupRefreshDone = false
                traktSyncCoordinator.cancel()
                // Guest consent is device-local and separate from account/profile choices.
                val selection = prefsRepo.tmdbExtensionSelection()
                val guestTheme = ThemeMode.entries.firstOrNull { it.name == prefsRepo.getString(KEY_THEME_MODE) } ?: ThemeMode.SYSTEM
                val guestLanguage = AppLanguage.entries.firstOrNull { it.name == prefsRepo.getString(KEY_APP_LANGUAGE) } ?: AppLanguage.ENGLISH
                onLanguageChanged?.invoke(guestLanguage)
                val guest = SettingsUiState(hasStreamAddon = runCatching { addonRepo.getEnabledAddons().any { it.canResolveStreams() } }.getOrDefault(false), themeMode = guestTheme, appLanguage = guestLanguage, railSpacingDp = railSpacingDp, showRemainingEpisodes = showRemainingEpisodes, tmdbCatalogueEnabled = selection.catalogue,
                    tmdbEnrichmentEnabled = selection.enrichment,
                    tmdbExtensionsLoaded = true, optionalAppFeaturesLoaded = true, playbackSettingsLoaded = true,
                    themePreferenceLoaded = true)
                _state.value = if (com.torve.data.account.AccountAwarePreferencesRepository.fireTvGuestSettings)
                    fireGuestPreferences(guest) else guest
                return
            }

            val person = userIdProvider.currentDataUserId()
            if (_state.value.personalDataUserId != person) {
                traktSyncCoordinator.cancel()
                traktPollJob?.cancel()
                simklValidationRunning = false
                simklLastValidatedAt = 0L
                rdStartupRefreshDone = false
                _state.value = SettingsUiState(personalDataUserId = person)
            }
            val savedThemeName = prefsRepo.getString(KEY_THEME_MODE)
            val savedTheme = ThemeMode.entries.firstOrNull { it.name == savedThemeName } ?: ThemeMode.SYSTEM
            _state.update { it.copy(themeMode = savedTheme, themePreferenceLoaded = true) }
            val optionalFeatures = prefsRepo.readOptionalAppFeatures()
            _state.update { it.copy(optionalAppFeatures = optionalFeatures, optionalAppFeaturesLoaded = true) }
            val tmdbSelection = prefsRepo.tmdbExtensionSelection()
            _state.update { it.copy(tmdbCatalogueEnabled = tmdbSelection.catalogue,
                tmdbEnrichmentEnabled = tmdbSelection.enrichment, tmdbExtensionsLoaded = true) }
            val provider = prefsRepo.getString(KEY_DEBRID_PROVIDER)?.let {
                try { DebridServiceType.valueOf(it) } catch (_: Exception) { null }
            } ?: DebridServiceType.REAL_DEBRID

            // Load per-provider debrid API keys from secure store only.
            // Legacy plaintext fallbacks are migrated once then removed — never
            // used as ongoing fallbacks (prevents stale keys surviving logout).
            val legacyDebridApiKey = prefsRepo.getString(KEY_DEBRID_API_KEY) ?: ""
            val legacySingleKey = integrationSecretStore.get(IntegrationSecretKey.DEBRID_API_KEY)
                ?: legacyDebridApiKey
            val allDebridKeys = mutableMapOf<DebridServiceType, String>()
            for (p in DebridServiceType.entries) {
                val key = integrationSecretStore.get(debridSecretKey(p))
                if (!key.isNullOrBlank()) allDebridKeys[p] = key
            }
            if (allDebridKeys.isEmpty() && legacySingleKey.isNotBlank()) {
                allDebridKeys[provider] = legacySingleKey
                integrationSecretStore.put(debridSecretKey(provider), legacySingleKey)
                integrationSecretStore.remove(IntegrationSecretKey.DEBRID_API_KEY)
                prefsRepo.remove(KEY_DEBRID_API_KEY)
            }
            val activation = prefsRepo.readPandaDebridActivationSnapshot()
            activation.disconnectedProviderIds.forEach { providerId ->
                val disconnectedProvider = DebridServiceType.entries.firstOrNull {
                    it.pandaProviderId() == providerId
                }
                if (disconnectedProvider != null) allDebridKeys.remove(disconnectedProvider)
            }

            val apiKey = allDebridKeys[provider] ?: ""
            val enabledDebridKeys = activation.enabledCredentials(allDebridKeys)
            torveVerboseLog {
                "[SettingsLoad] Debrid provider=$provider hasCredential=${apiKey.isNotBlank()} " +
                    "configured=${allDebridKeys.keys} enabled=${enabledDebridKeys.keys}"
            }
            // Trakt: apply a complete configured OAuth app identity when one was
            // transferred or saved during setup. Incomplete pairs fall back to
            // the bundled identity so the code and token requests never use
            // different clients.
            migrateSecretPref(KEY_TRAKT_CLIENT_SECRET, IntegrationSecretKey.TRAKT_CLIENT_SECRET)
            val traktClientId = prefsRepo.getString(KEY_TRAKT_CLIENT_ID) ?: ""
            val traktClientSecret = integrationSecretStore.get(IntegrationSecretKey.TRAKT_CLIENT_SECRET) ?: ""
            traktClient.setCredentials(traktClientId, traktClientSecret)

            // Trakt tokens: secure store is authoritative. Migrate legacy pref keys once.
            val traktTokens = traktTokenStore.read()
            migrateSecretPref(KEY_TRAKT_ACCESS_TOKEN, IntegrationSecretKey.TRAKT_ACCESS_TOKEN)
            migrateSecretPref(KEY_TRAKT_REFRESH_TOKEN, IntegrationSecretKey.TRAKT_REFRESH_TOKEN)
            val traktAccessToken = traktTokens?.accessToken
                ?: integrationSecretStore.get(IntegrationSecretKey.TRAKT_ACCESS_TOKEN) ?: ""
            val traktRefreshToken = traktTokens?.refreshToken
                ?: integrationSecretStore.get(IntegrationSecretKey.TRAKT_REFRESH_TOKEN) ?: ""
            if (traktTokens == null && traktAccessToken.isNotBlank() && traktRefreshToken.isNotBlank()) {
                traktTokenStore.write(
                    TraktTokens(
                        accessToken = traktAccessToken,
                        refreshToken = traktRefreshToken,
                        expiresIn = 0,
                        createdAt = Clock.System.now().toEpochMilliseconds(),
                    ),
                )
            }

            val savedPlaybackPreferences = readSavedPlaybackPreferences()
            val maxQuality = savedPlaybackPreferences[KEY_MAX_QUALITY]?.let {
                try { StreamQuality.valueOf(it) } catch (_: Exception) { null }
            } ?: StreamQuality.REMUX_4K
            val minQuality = savedPlaybackPreferences[KEY_MIN_QUALITY]?.let {
                try { StreamQuality.valueOf(it) } catch (_: Exception) { null }
            } ?: StreamQuality.SD_480P
            val maxFileSizeMb = savedPlaybackPreferences[KEY_MAX_FILE_SIZE_MB]?.toIntOrNull()
            val hideWatched = savedPlaybackPreferences[KEY_HIDE_WATCHED]?.toBooleanStrictOrNull() ?: false
            val excludeSeasonPacks = savedPlaybackPreferences[KEY_EXCLUDE_SEASON_PACKS]?.toBooleanStrictOrNull() ?: false
            val matchFrameRate = savedPlaybackPreferences[KEY_MATCH_FRAME_RATE]?.toBooleanStrictOrNull() ?: false
            val keepSubtitlesAboveControls = savedPlaybackPreferences[KEY_KEEP_SUBTITLES_ABOVE_CONTROLS]?.toBooleanStrictOrNull() ?: true
            val cachedOnly = savedPlaybackPreferences[KEY_CACHED_ONLY]?.toBooleanStrictOrNull() ?: true
            val hdrEnabled = savedPlaybackPreferences[KEY_HDR_ENABLED]?.toBooleanStrictOrNull() ?: false
            val scrobbleEnabled = savedPlaybackPreferences[KEY_TRAKT_SCROBBLE]?.toBooleanStrictOrNull() ?: true
            val simklClientId = savedPlaybackPreferences[KEY_SIMKL_CLIENT_ID] ?: ""
            // Simkl: secure store is authoritative. Migrate legacy pref key once.
            migrateSecretPref(KEY_SIMKL_ACCESS_TOKEN, IntegrationSecretKey.SIMKL_ACCESS_TOKEN)
            val simklAccessToken = integrationSecretStore.get(IntegrationSecretKey.SIMKL_ACCESS_TOKEN) ?: ""
            if (simklClientId.isNotBlank()) simklClient.setClientId(simklClientId)

            val kodiHosts = savedPlaybackPreferences[KEY_KODI_HOSTS]?.let { json ->
                try {
                    Json.decodeFromString<List<KodiHostJson>>(json).map {
                        KodiHost(name = it.name, ip = it.ip, port = it.port)
                    }
                } catch (_: Exception) { emptyList() }
            } ?: emptyList()

            val appLanguage = savedPlaybackPreferences[KEY_APP_LANGUAGE]?.let {
                try { AppLanguage.valueOf(it) } catch (_: Exception) { null }
            } ?: AppLanguage.ENGLISH
            onLanguageChanged?.invoke(appLanguage)
            val moviesHeroEnabled = savedPlaybackPreferences[KEY_MOVIES_HERO] != "false"
            val showsHeroEnabled = savedPlaybackPreferences[KEY_SHOWS_HERO] != "false"
            val homeLayoutSource = savedPlaybackPreferences[KEY_HOME_LAYOUT_SOURCE]
                ?.takeIf { it == "DESKTOP_OWN" || it == "SHARED_WITH_MOBILE" }
                ?: "SHARED_WITH_MOBILE"
            val lanServingEnabled = savedPlaybackPreferences[KEY_LAN_SERVING_ENABLED]?.toBooleanStrictOrNull() ?: false
            val lanServingBindToLan = savedPlaybackPreferences[KEY_LAN_SERVING_BIND]?.equals("lan", ignoreCase = true) == true
            val lanPlaybackWifiOnly = savedPlaybackPreferences[KEY_LAN_PLAYBACK_WIFI_ONLY]?.toBooleanStrictOrNull() ?: true

            val autoPlayEnabled = savedPlaybackPreferences[KEY_AUTO_PLAY_ENABLED]?.toBooleanStrictOrNull() ?: true
            val autoPlayNextEpisodeEnabled = savedPlaybackPreferences[KEY_AUTO_PLAY_NEXT_EPISODE]?.toBooleanStrictOrNull() ?: true
            val smartPlayback = loadSmartPlaybackSettings(autoPlayNextEpisodeEnabled)
            val skipIntroMode = readSegmentActionMode(KEY_SKIP_INTRO_MODE, SegmentActionMode.SHOW_BUTTON)
            val skipRecapMode = readSegmentActionMode(KEY_SKIP_RECAP_MODE, SegmentActionMode.SHOW_BUTTON)
            val playNextCreditsMode = readSegmentActionMode(KEY_PLAY_NEXT_CREDITS_MODE, SegmentActionMode.SHOW_BUTTON)
            val protectPostCredit = savedPlaybackPreferences[KEY_PROTECT_POST_CREDIT]?.toBooleanStrictOrNull() ?: true
            val smartSegmentDetection = savedPlaybackPreferences[KEY_SMART_SEGMENT_DETECTION]?.toBooleanStrictOrNull() ?: true
            val autoSourceMode = savedPlaybackPreferences[KEY_AUTO_SOURCE_MODE]?.let {
                try { AutoSourceMode.valueOf(it) } catch (_: Exception) { null }
            } ?: AutoSourceMode.BALANCED
            val allow4kAuto = savedPlaybackPreferences[KEY_ALLOW_4K_AUTO]?.toBooleanStrictOrNull() ?: false
            val preferCompatibleCodecs = savedPlaybackPreferences[KEY_PREFER_COMPATIBLE_CODECS]?.toBooleanStrictOrNull() ?: true
            val tvTransportSkipEnabled =
                savedPlaybackPreferences[KEY_TV_TRANSPORT_SKIP_ENABLED]?.toBooleanStrictOrNull() ?: true
            val tvProgressiveSkipEnabled =
                savedPlaybackPreferences[KEY_TV_PROGRESSIVE_SKIP_ENABLED]?.toBooleanStrictOrNull() ?: true
            val tvSkipResetWindowMs = savedPlaybackPreferences[KEY_TV_SKIP_RESET_WINDOW_MS]
                ?.toIntOrNull()
                ?.coerceIn(600, 4_000)
                ?: 1_500
            val tvExplicitTimelineScrubEnabled =
                savedPlaybackPreferences[KEY_TV_EXPLICIT_TIMELINE_SCRUB_ENABLED]?.toBooleanStrictOrNull() ?: true
            val seekStepSeconds = savedPlaybackPreferences[KEY_SEEK_STEP_SECONDS]
                ?.toIntOrNull()?.coerceIn(5, 60) ?: 10
            val subtitlesEnabledByDefault =
                savedPlaybackPreferences[KEY_SUBTITLES_ENABLED_DEFAULT]?.toBooleanStrictOrNull() ?: false
            val preferredSubtitleLanguage =
                savedPlaybackPreferences[KEY_PREFERRED_SUBTITLE_LANGUAGE] ?: ""
            val preferredAudioLanguage =
                savedPlaybackPreferences[KEY_PREFERRED_AUDIO_LANGUAGE] ?: ""
            val allowSubtitleLanguageFallback =
                savedPlaybackPreferences[KEY_ALLOW_SUBTITLE_LANGUAGE_FALLBACK]?.toBooleanStrictOrNull() ?: false
            val rememberVolume =
                savedPlaybackPreferences[KEY_REMEMBER_VOLUME]?.toBooleanStrictOrNull() ?: true
            val lastVolume = savedPlaybackPreferences[KEY_LAST_VOLUME]
                ?.toIntOrNull()?.coerceIn(0, 100) ?: 100
            val desktopPlaybackHotkeys = savedPlaybackPreferences[KEY_DESKTOP_PLAYBACK_HOTKEYS]?.let {
                try { jsonParser.decodeFromString<DesktopPlaybackHotkeys>(it).sanitized() } catch (_: Exception) { null }
            } ?: DesktopPlaybackHotkeys()
            val movieDownloadPath = savedPlaybackPreferences[KEY_MOVIE_DOWNLOAD_PATH] ?: ""
            val showDownloadPath = savedPlaybackPreferences[KEY_SHOW_DOWNLOAD_PATH] ?: ""
            val adultDownloadPath = savedPlaybackPreferences[KEY_ADULT_DOWNLOAD_PATH] ?: ""
            val sportsDownloadPath = savedPlaybackPreferences[KEY_SPORTS_DOWNLOAD_PATH] ?: ""
            val recordingDownloadPath = savedPlaybackPreferences[KEY_RECORDING_DOWNLOAD_PATH] ?: ""
            val downloadScanFolders = savedPlaybackPreferences[KEY_DOWNLOAD_SCAN_FOLDERS]?.let {
                try { jsonParser.decodeFromString<List<String>>(it) } catch (_: Exception) { emptyList() }
            } ?: emptyList()
            val lastSyncTime = savedPlaybackPreferences[KEY_LAST_SYNC_TIME]?.toLongOrNull()
            val traktLastSyncTime = savedPlaybackPreferences[KEY_TRAKT_LAST_SYNC_TIME]?.toLongOrNull()
            val traktPendingWrites = withContext(ioDispatcher) { traktSyncRepo.pendingWriteCount() }
            val availabilityLastSyncTime = savedPlaybackPreferences[KEY_AVAILABILITY_LAST_SYNC_TIME]?.toLongOrNull()
            val libraryOverlayLastSyncTime = savedPlaybackPreferences[KEY_LIBRARY_OVERLAY_LAST_SYNC_TIME]?.toLongOrNull()
            val codecPreference = savedPlaybackPreferences[KEY_CODEC_PREFERENCE]?.let {
                try { CodecPreference.valueOf(it) } catch (_: Exception) { null }
            } ?: CodecPreference.HEVC_PREFERRED
            val hdrMode = savedPlaybackPreferences[KEY_HDR_MODE]?.let {
                try { HdrMode.valueOf(it) } catch (_: Exception) { null }
            } ?: HdrMode.AUTO

            val loadedRegexPatterns = savedPlaybackPreferences[KEY_REGEX_PATTERNS]?.let {
                try { jsonParser.decodeFromString<List<RegexPattern>>(it) } catch (_: Exception) { emptyList() }
            } ?: emptyList()
            val regexPatterns = loadedRegexPatterns.map(StreamRulePatternValidator::sanitize)
            if (regexPatterns != loadedRegexPatterns) {
                prefsRepo.setString(KEY_REGEX_PATTERNS, jsonParser.encodeToString(regexPatterns))
            }
            val loadedStreamGroups = savedPlaybackPreferences[KEY_STREAM_GROUPS]?.let {
                try { jsonParser.decodeFromString<List<StreamGroup>>(it) } catch (_: Exception) { DEFAULT_STREAM_GROUPS }
            } ?: DEFAULT_STREAM_GROUPS
            val streamGroups = loadedStreamGroups.map(StreamRulePatternValidator::sanitize)
            if (streamGroups != loadedStreamGroups) {
                prefsRepo.setString(KEY_STREAM_GROUPS, jsonParser.encodeToString(streamGroups))
            }
            val dedupeResults = savedPlaybackPreferences[KEY_DEDUPE_RESULTS]?.toBooleanStrictOrNull() ?: true

            // Derive whether any enabled addon can produce streams — the
            // "stream" resource is the Stremio-addon contract for /stream/…
            // endpoints. Empty resources list is treated as a full-service
            // addon (mirrors StreamAggregator.supportsStreamResolution).
            val hasStreamAddon = runCatching {
                addonRepo.getEnabledAddons().any { addon -> addon.canResolveStreams() } ||
                    configuredUsenet?.hasSources() == true
            }.getOrDefault(false)

            _state.update {
                it.copy(
                    personalDataUserId = person,
                    playbackSettingsLoaded = true,
                    debridProvider = provider,
                    debridApiKey = apiKey,
                    debridConnected = apiKey.isNotBlank(),
                    hasStreamAddon = hasStreamAddon,
                    configuredDebridProviders = allDebridKeys.toMap(),
                    connectedDebridProviders = enabledDebridKeys.toMap(),
                    // Clear runtime-only account-linked state that isn't re-read from stores.
                    // After logout, secrets are empty → connected=false → profiles/users gone.
                    debridUser = if (apiKey.isNotBlank()) it.debridUser else null,
                    debridLoading = false,
                    traktClientId = traktClientId,
                    traktAccessToken = traktAccessToken,
                    traktRefreshToken = traktRefreshToken,
                    traktConnected = traktAccessToken.isNotBlank(),
                    traktUser = if (traktAccessToken.isNotBlank()) it.traktUser else null,
                    traktStats = if (traktAccessToken.isNotBlank()) it.traktStats else null,
                    traktScrobbleEnabled = scrobbleEnabled,
                    traktLastSyncTime = traktLastSyncTime,
                    traktPendingWrites = traktPendingWrites,
                    availabilityLastSyncTime = availabilityLastSyncTime,
                    libraryOverlayLastSyncTime = libraryOverlayLastSyncTime,
                    simklClientId = simklClientId,
                    simklAccessToken = simklAccessToken,
                    simklConnected = simklAccessToken.isNotBlank(),
                    simklUser = if (simklAccessToken.isNotBlank()) it.simklUser else null,
                    maxQuality = maxQuality,
                    minQuality = minQuality,
                    maxFileSizeMb = maxFileSizeMb,
                    minSourceSizePerHourMb = smartPlayback.minSourceSizePerHourMb,
                    hideWatched = hideWatched,
                    excludeSeasonPacks = excludeSeasonPacks,
                    matchFrameRate = matchFrameRate,
                    keepSubtitlesAboveControls = keepSubtitlesAboveControls,
                    cachedOnly = cachedOnly,
                    hdrEnabled = hdrEnabled,
                    kodiHosts = kodiHosts,
                    railSpacingDp = railSpacingDp,
                    showRemainingEpisodes = showRemainingEpisodes,
                    appLanguage = appLanguage,
                    homeLayoutSource = homeLayoutSource,
                    moviesHeroEnabled = moviesHeroEnabled,
                    showsHeroEnabled = showsHeroEnabled,
                    lanServingEnabled = lanServingEnabled,
                    lanServingBindToLan = lanServingBindToLan,
                    lanPlaybackWifiOnly = lanPlaybackWifiOnly,
                    watchNowQuality = com.torve.domain.model.WatchNowQuality.decode(savedPlaybackPreferences[KEY_WATCH_NOW_QUALITY]),
                    autoPlayEnabled = autoPlayEnabled,
                    autoPlayNextEpisodeEnabled = autoPlayNextEpisodeEnabled,
                    nextEpisodeMode = smartPlayback.nextEpisodeMode,
                    skipIntroMode = skipIntroMode,
                    skipRecapMode = skipRecapMode,
                    playNextDuringCreditsMode = playNextCreditsMode,
                    protectPostCreditScenes = protectPostCredit,
                    smartSegmentDetectionEnabled = smartSegmentDetection,
                    nextEpisodePreparationMode = smartPlayback.preparationMode,
                    nextEpisodePreloadBufferSeconds = smartPlayback.preloadBufferSeconds,
                    nextEpisodePreloadMaxMb = smartPlayback.preloadMaxMb,
                    nextEpisodePreloadWifiOnly = smartPlayback.preloadWifiOnly,
                    sourceLanguageMatchMode = smartPlayback.languageMatchMode,
                    unknownSourceSizePolicy = smartPlayback.unknownSizePolicy,
                    unknownSourceLanguagePolicy = smartPlayback.unknownLanguagePolicy,
                    sourceFallbackPolicy = smartPlayback.fallbackPolicy,
                    autoSourceMode = autoSourceMode,
                    allow4kAuto = allow4kAuto,
                    preferCompatibleCodecs = preferCompatibleCodecs,
                    tvTransportSkipEnabled = tvTransportSkipEnabled,
                    tvProgressiveSkipEnabled = tvProgressiveSkipEnabled,
                    tvSkipResetWindowMs = tvSkipResetWindowMs,
                    tvExplicitTimelineScrubEnabled = tvExplicitTimelineScrubEnabled,
                    seekStepSeconds = seekStepSeconds,
                    subtitlesEnabledByDefault = subtitlesEnabledByDefault,
                    preferredSubtitleLanguage = preferredSubtitleLanguage,
                    preferredAudioLanguage = preferredAudioLanguage,
                    allowSubtitleLanguageFallback = allowSubtitleLanguageFallback,
                    rememberVolume = rememberVolume,
                    lastVolume = lastVolume,
                    desktopPlaybackHotkeys = desktopPlaybackHotkeys,
                    movieDownloadPath = movieDownloadPath,
                    showDownloadPath = showDownloadPath,
                    adultDownloadPath = adultDownloadPath,
                    sportsDownloadPath = sportsDownloadPath,
                    recordingDownloadPath = recordingDownloadPath,
                    downloadScanFolders = downloadScanFolders,
                    codecPreference = codecPreference,
                    hdrMode = hdrMode,
                    lastSyncTime = lastSyncTime,
                    regexPatterns = regexPatterns,
                    streamGroups = streamGroups,
                    dedupeResults = dedupeResults,
                )
            }

            refreshStartupRealDebridToken(provider, activation.disconnectedProviderIds, person)

            loadSavedIntegrationSettings()

            // Legacy migration block removed — migrateSecretPref() handles all
            // one-time imports from plaintext prefs → secure store above.

            torveVerboseLog { "[SettingsLoad] debridConnected=${apiKey.isNotBlank()} traktConnected=${traktAccessToken.isNotBlank()} simklConnected=${simklAccessToken.isNotBlank()}" }
            if (apiKey.isNotBlank()) {
                verifyDebridConnection()
            }
            if (traktAccessToken.isNotBlank()) {
                if (traktAuthRequestJob?.isActive != true && !_state.value.isPollingTrakt) {
                    traktSyncCoordinator.syncAutomatically()
                }
            } else {
                traktSyncCoordinator.cancel()
            }
            if (simklAccessToken.isNotBlank()) {
                ensureSimklSessionReady()
                simklSyncService?.sync()
            }
    }

    private suspend fun readSavedPlaybackPreferences(): Map<String, String?> =
        prefsRepo.getStrings(listOf(
            KEY_MAX_QUALITY,
            KEY_MIN_QUALITY,
            KEY_MAX_FILE_SIZE_MB,
            KEY_HIDE_WATCHED,
            KEY_EXCLUDE_SEASON_PACKS,
            KEY_MATCH_FRAME_RATE,
            KEY_KEEP_SUBTITLES_ABOVE_CONTROLS,
            KEY_CACHED_ONLY,
            KEY_HDR_ENABLED,
            KEY_TRAKT_SCROBBLE,
            KEY_SIMKL_CLIENT_ID,
            KEY_KODI_HOSTS,
            KEY_APP_LANGUAGE,
            KEY_MOVIES_HERO,
            KEY_SHOWS_HERO,
            KEY_HOME_LAYOUT_SOURCE,
            KEY_LAN_SERVING_ENABLED,
            KEY_LAN_SERVING_BIND,
            KEY_LAN_PLAYBACK_WIFI_ONLY,
            KEY_WATCH_NOW_QUALITY,
            KEY_AUTO_PLAY_ENABLED,
            KEY_AUTO_PLAY_NEXT_EPISODE,
            KEY_PROTECT_POST_CREDIT,
            KEY_SMART_SEGMENT_DETECTION,
            KEY_AUTO_SOURCE_MODE,
            KEY_ALLOW_4K_AUTO,
            KEY_PREFER_COMPATIBLE_CODECS,
            KEY_TV_TRANSPORT_SKIP_ENABLED,
            KEY_TV_PROGRESSIVE_SKIP_ENABLED,
            KEY_TV_SKIP_RESET_WINDOW_MS,
            KEY_TV_EXPLICIT_TIMELINE_SCRUB_ENABLED,
            KEY_SEEK_STEP_SECONDS,
            KEY_SUBTITLES_ENABLED_DEFAULT,
            KEY_PREFERRED_SUBTITLE_LANGUAGE,
            KEY_PREFERRED_AUDIO_LANGUAGE,
            KEY_ALLOW_SUBTITLE_LANGUAGE_FALLBACK,
            KEY_REMEMBER_VOLUME,
            KEY_LAST_VOLUME,
            KEY_DESKTOP_PLAYBACK_HOTKEYS,
            KEY_MOVIE_DOWNLOAD_PATH,
            KEY_SHOW_DOWNLOAD_PATH,
            KEY_ADULT_DOWNLOAD_PATH,
            KEY_SPORTS_DOWNLOAD_PATH,
            KEY_RECORDING_DOWNLOAD_PATH,
            KEY_DOWNLOAD_SCAN_FOLDERS,
            KEY_LAST_SYNC_TIME,
            KEY_TRAKT_LAST_SYNC_TIME,
            KEY_AVAILABILITY_LAST_SYNC_TIME,
            KEY_LIBRARY_OVERLAY_LAST_SYNC_TIME,
            KEY_CODEC_PREFERENCE,
            KEY_HDR_MODE,
            KEY_REGEX_PATTERNS,
            KEY_STREAM_GROUPS,
            KEY_DEDUPE_RESULTS,
        ))

    private suspend fun refreshStartupRealDebridToken(provider: DebridServiceType,
        disconnectedProviderIds: Set<String>, person: String) {
            // One-shot startup refresh: if we have RD OAuth credentials and haven't
            // refreshed yet this session, get a fresh access token now so the first
            // play attempt never hits a bad_token 401.
            if (
                !rdStartupRefreshDone &&
                provider == DebridServiceType.REAL_DEBRID &&
                provider.pandaProviderId() !in disconnectedProviderIds
            ) {
                rdStartupRefreshDone = true
                val refreshToken = integrationSecretStore.get(IntegrationSecretKey.DEBRID_RD_REFRESH_TOKEN)
                val clientId = integrationSecretStore.get(IntegrationSecretKey.DEBRID_RD_CLIENT_ID)
                val clientSecret = integrationSecretStore.get(IntegrationSecretKey.DEBRID_RD_CLIENT_SECRET)
                torveVerboseLog { "TORVE_RD: startup refresh check hasRefreshCredential=${refreshToken != null} hasClientId=${clientId != null} hasClientSecret=${clientSecret != null}" }
                if (refreshToken != null && clientId != null && clientSecret != null) {
                    try {
                        val tokens = debridClient.rdRefreshAccessToken(refreshToken, clientId, clientSecret)
                        val activation = prefsRepo.readPandaDebridActivationSnapshot()
                        if (userIdProvider.currentDataUserId() != person ||
                            DebridServiceType.REAL_DEBRID.pandaProviderId() in activation.disconnectedProviderIds
                        ) {
                            return
                        }
                        integrationSecretStore.put(IntegrationSecretKey.DEBRID_API_KEY_REAL_DEBRID, tokens.accessToken)
                        integrationSecretStore.put(IntegrationSecretKey.DEBRID_RD_REFRESH_TOKEN, tokens.refreshToken)
                        prefsRepo.setString(KEY_DEBRID_RD_EXPIRES_AT, tokens.expiresAt.toString())
                        _state.update { current -> current.copy(
                            debridApiKey = if (current.debridProvider == provider) tokens.accessToken else current.debridApiKey,
                            configuredDebridProviders = current.configuredDebridProviders + (provider to tokens.accessToken),
                            connectedDebridProviders = if (activation.isEnabled(provider.pandaProviderId()))
                                current.connectedDebridProviders + (provider to tokens.accessToken) else current.connectedDebridProviders,
                        ) }
                        torveVerboseLog { "TORVE_RD: startup refresh OK" }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (e: Exception) {
                        torveVerboseLog { "TORVE_RD: startup refresh failed ${e::class.simpleName} ${DiagnosticsRedactor.redact(e.message)}" }
                    }
                }
            }


    }

    fun refreshForProfile() {
        cancelPlexSignIn()
        plexDiscoveryJob?.cancel(); plexDiscoveryJob = null
        savedSettingsJob?.cancel()
        savedSettingsJob = null
        savedSettingsOwner = null
        savedSettingsRefreshPending = false
        traktSyncCoordinator.cancel()
        rdStartupRefreshDone = false
        _state.value = SettingsUiState()
        refreshSettings()
    }

    private suspend fun loadSavedIntegrationSettings() {
        // The encrypted store is authoritative. Plaintext keys are migrated
        // once and removed immediately.
        migrateSecretPref(KEY_CLAUDE_API_KEY, IntegrationSecretKey.CLAUDE_API_KEY)
        migrateSecretPref(KEY_CHATGPT_API_KEY, IntegrationSecretKey.CHATGPT_API_KEY)
        migrateSecretPref(KEY_GEMINI_API_KEY, IntegrationSecretKey.GEMINI_API_KEY)
        migrateSecretPref(KEY_PERPLEXITY_API_KEY, IntegrationSecretKey.PERPLEXITY_API_KEY)
        migrateSecretPref(KEY_DEEPSEEK_API_KEY, IntegrationSecretKey.DEEPSEEK_API_KEY)
        migrateSecretPref(KEY_OMDB_API_KEY, IntegrationSecretKey.OMDB_API_KEY)
        migrateSecretPref(KEY_MDBLIST_API_KEY, IntegrationSecretKey.MDBLIST_API_KEY)
        migrateSecretPref("jellyfin_api_key", IntegrationSecretKey.JELLYFIN_API_KEY)

        val aiProvider = prefsRepo.getString(KEY_AI_PROVIDER)?.let {
            runCatching { AiProvider.valueOf(it) }.getOrNull()
        } ?: AiProvider.CLAUDE
        val claudeApiKey = integrationSecretStore.get(IntegrationSecretKey.CLAUDE_API_KEY).orEmpty()
        val chatGptApiKey = integrationSecretStore.get(IntegrationSecretKey.CHATGPT_API_KEY).orEmpty()
        val geminiApiKey = integrationSecretStore.get(IntegrationSecretKey.GEMINI_API_KEY).orEmpty()
        val perplexityApiKey = integrationSecretStore.get(IntegrationSecretKey.PERPLEXITY_API_KEY).orEmpty()
        val deepSeekApiKey = integrationSecretStore.get(IntegrationSecretKey.DEEPSEEK_API_KEY).orEmpty()
        val opensubtitlesApiKey = integrationSecretStore.get(IntegrationSecretKey.OPENSUBTITLES_API_KEY).orEmpty()
        val opensubtitlesAccountSynced = opensubtitlesApiKey.isNotBlank() &&
            integrationSecretStore.getStorageMode(IntegrationSecretKey.OPENSUBTITLES_API_KEY) == IntegrationStorageMode.ACCOUNT
        val omdbApiKey = integrationSecretStore.get(IntegrationSecretKey.OMDB_API_KEY).orEmpty()
        val mdblistApiKey = integrationSecretStore.get(IntegrationSecretKey.MDBLIST_API_KEY).orEmpty()
        val jellyfinServerUrl = prefsRepo.getString(KEY_JELLYFIN_SERVER_URL).orEmpty()
        val embyServers = embyLibrary?.servers().orEmpty()
        val jellyfinServers = jellyfinService?.servers().orEmpty()
        val jellyfinApiKey = integrationSecretStore.get(IntegrationSecretKey.JELLYFIN_API_KEY).orEmpty()
        val plexServerUrl = prefsRepo.getString(KEY_PLEX_SERVER_URL).orEmpty()
        val plexServers = plexService?.servers().orEmpty()
        val plexAccountConnected = plexAccount?.connected() == true
        val plexAccessToken = integrationSecretStore.get(IntegrationSecretKey.PLEX_ACCESS_TOKEN).orEmpty()
        val seerrServerUrl = prefsRepo.getString(KEY_SEERR_SERVER_URL).orEmpty()
        val seerrRequestSiteUrls = prefsRepo.readSeerrRequestSites()
        val seerrRequestSiteNames = prefsRepo.readSeerrRequestSiteNames()
        val seerrRequestSiteLinks = prefsRepo.readSeerrRequestSiteLinks()
        val seerrApiKey = integrationSecretStore.get(IntegrationSecretKey.SEERR_API_KEY).orEmpty()
        val regionCode = prefsRepo.getString(KEY_REGION_CODE)?.uppercase()?.takeIf { it.length == 2 } ?: "US"
        val ratingPrefs = prefsRepo.getString(KEY_RATING_PREFS)?.let {
            runCatching { jsonParser.decodeFromString<RatingDisplayPrefs>(it) }.getOrNull()
        }?.let(::sanitizeRatingPrefs) ?: RatingDisplayPrefs()
        val legacyCardPrefs = prefsRepo.getString(KEY_CARD_PREFS)?.let {
            runCatching { jsonParser.decodeFromString<CardPrefs>(it) }.getOrNull()
        } ?: CardPrefs()
        val (cardStylePresets, globalDefaultPresetId) = loadCardStylePresets(legacyCardPrefs, ratingPrefs)

        _state.update {
            it.copy(
                aiProvider = aiProvider,
                claudeApiKey = claudeApiKey,
                chatGptApiKey = chatGptApiKey,
                geminiApiKey = geminiApiKey,
                perplexityApiKey = perplexityApiKey,
                deepSeekApiKey = deepSeekApiKey,
                opensubtitlesApiKey = opensubtitlesApiKey,
                opensubtitlesAccountSynced = opensubtitlesAccountSynced,
                omdbApiKey = omdbApiKey,
                omdbValidationResult = null,
                aiKeyValidationResult = null,
                mdblistApiKey = mdblistApiKey,
                jellyfinServerUrl = jellyfinServerUrl,
                savedJellyfinServerUrl = jellyfinServerUrl.takeIf { it.isNotBlank() && jellyfinApiKey.isNotBlank() },
                embyServers = embyServers,
                jellyfinServers = jellyfinServers,
                jellyfinServerError = null,
                embyBusy = it.embyBusy && it.personalDataUserId == userIdProvider.currentDataUserIdOrNull(),
                embyStatusMessage = it.embyStatusMessage.takeIf { _ -> it.personalDataUserId == userIdProvider.currentDataUserIdOrNull() },
                jellyfinApiKey = jellyfinApiKey,
                // Account-backed Jellyfin payloads are stored atomically only after
                // validation. A complete restored payload is therefore configured,
                // even though transient presentation messages do not survive restart.
                jellyfinConnected = jellyfinServerUrl.isNotBlank() && jellyfinApiKey.isNotBlank(),
                jellyfinSaved = jellyfinServerUrl.isNotBlank() || jellyfinApiKey.isNotBlank(),
                jellyfinProfiles = if (jellyfinApiKey.isNotBlank()) it.jellyfinProfiles else emptyList(),
                selectedJellyfinUserId = if (jellyfinApiKey.isNotBlank()) it.selectedJellyfinUserId else null,
                jellyfinStatusMessage = null,
                plexServerUrl = plexServerUrl,
                plexAccessToken = plexAccessToken,
                plexConnected = plexServers.isNotEmpty(),
                plexServers = plexServers,
                plexAccountConnected = plexAccountConnected,
                plexError = null,
                seerrServerUrl = seerrServerUrl,
                seerrRequestSiteUrls = seerrRequestSiteUrls,
                seerrRequestSiteNames = seerrRequestSiteNames,
                seerrRequestSiteLinks = seerrRequestSiteLinks,
                seerrApiKey = seerrApiKey,
                seerrConnected = seerrServerUrl.isNotBlank() && seerrApiKey.isNotBlank(),
                seerrStatusMessage = null,
                regionCode = regionCode,
                ratingPrefs = ratingPrefs,
                cardStylePresets = cardStylePresets,
                globalDefaultPresetId = globalDefaultPresetId,
            )
        }
        val legacyLinks = prefsRepo.readLegacySeerrRequestSiteLinks()
        // Refresh discovery on every client, including desktop and Apple TV,
        // without delaying the initial settings snapshot or requiring a library visit.
        if (plexAccountConnected && plexDiscoveryJob?.isActive != true) {
            plexDiscoveryJob = scope.launch(com.torve.data.auth.PersonalDataScope(userIdProvider.currentUserId(), userIdProvider.currentProfileId())) {
                withTimeoutOrNull(30_000L) { plexAccount?.refreshIfNeeded() }
            }
        }
        if (legacyLinks.isNotEmpty() && householdSync != null) {
            val choices = _state.value.seerrServerChoices.associateBy { it.link }
            householdSync.migrateSeerrSiteLinks(legacyLinks.filterKeys { it in seerrRequestSiteUrls }.mapValues { (site, link) ->
                val fallback = seerrRequestSiteNames[site] ?: "${link.provider.displayName} server"
                choices[link]?.synced(fallback) ?: SyncedSeerrServerLink(link.provider, fallback, link.serverId)
            })
            val migrated = prefsRepo.readSeerrRequestSiteLinks()
            _state.update { it.copy(seerrRequestSiteLinks = migrated) }
        }
        torveVerboseLog {
            "[SettingsLoad] ratingPrefs.enabled=${ratingPrefs.enabledProviders} " +
                "maxRatingsOnCard=${ratingPrefs.maxRatingsOnCard} pillPosition=${ratingPrefs.pillPosition}"
        }
    }

    private suspend fun loadSmartPlaybackSettings(legacyAutoPlayNext: Boolean): SmartPlaybackSavedSettings =
        SmartPlaybackSavedSettings(
            minSourceSizePerHourMb = prefsRepo.getString(KEY_MIN_SOURCE_SIZE_PER_HOUR_MB)
                ?.toIntOrNull()?.coerceIn(0, 64 * 1024) ?: 0,
            nextEpisodeMode = prefsRepo.getString(KEY_NEXT_EPISODE_MODE)?.let {
                runCatching { NextEpisodeMode.valueOf(it) }.getOrNull()
            } ?: if (legacyAutoPlayNext) NextEpisodeMode.AT_END else NextEpisodeMode.OFF,
            preparationMode = prefsRepo.getString(KEY_NEXT_EPISODE_PREPARATION_MODE)?.let {
                runCatching { NextEpisodePreparationMode.valueOf(it) }.getOrNull()
            } ?: NextEpisodePreparationMode.RESOLVE_ONLY,
            preloadBufferSeconds = prefsRepo.getString(KEY_NEXT_EPISODE_PRELOAD_BUFFER_SECONDS)
                ?.toIntOrNull()?.coerceIn(0, 120) ?: 30,
            preloadMaxMb = prefsRepo.getString(KEY_NEXT_EPISODE_PRELOAD_MAX_MB)
                ?.toIntOrNull()?.coerceIn(16, 1024) ?: 128,
            preloadWifiOnly = prefsRepo.getString(KEY_NEXT_EPISODE_PRELOAD_WIFI_ONLY)
                ?.toBooleanStrictOrNull() ?: true,
            languageMatchMode = prefsRepo.getString(KEY_SOURCE_LANGUAGE_MATCH_MODE)?.let {
                runCatching { SourceLanguageMatchMode.valueOf(it) }.getOrNull()
            } ?: SourceLanguageMatchMode.PREFER,
            unknownSizePolicy = prefsRepo.getString(KEY_UNKNOWN_SOURCE_SIZE_POLICY)?.let {
                runCatching { UnknownSourceMetadataPolicy.valueOf(it) }.getOrNull()
            } ?: UnknownSourceMetadataPolicy.ALLOW_WITH_PENALTY,
            unknownLanguagePolicy = prefsRepo.getString(KEY_UNKNOWN_SOURCE_LANGUAGE_POLICY)?.let {
                runCatching { UnknownSourceMetadataPolicy.valueOf(it) }.getOrNull()
            } ?: UnknownSourceMetadataPolicy.ALLOW_WITH_PENALTY,
            fallbackPolicy = prefsRepo.getString(KEY_SOURCE_FALLBACK_POLICY)?.let {
                runCatching { SourceFallbackPolicy.valueOf(it) }.getOrNull()
            } ?: SourceFallbackPolicy.ASK,
        )

    private suspend fun readSegmentActionMode(key: String, fallback: SegmentActionMode): SegmentActionMode =
        prefsRepo.getString(key)?.let { runCatching { SegmentActionMode.valueOf(it) }.getOrNull() } ?: fallback

    // -------------------------------------------------------------------------
    // Debrid
    // -------------------------------------------------------------------------

    fun setDebridProvider(provider: DebridServiceType) {
        debridPollJob?.cancel()
        scope.launch {
            selectDebridProvider(provider, verifyStoredKey = true)
        }
    }

    /** Select and apply a newly entered key in order, including when the provider is unchanged. */
    fun connectDebridProviderWithApiKey(provider: DebridServiceType, apiKey: String) {
        if (apiKey.isBlank()) return
        debridPollJob?.cancel()
        val person = userIdProvider.currentDataUserId()
        scope.launch(com.torve.data.auth.PersonalDataScope(userIdProvider.currentUserId(), userIdProvider.currentProfileId())) {
            selectDebridProvider(provider, verifyStoredKey = false)
            if (person != userIdProvider.currentDataUserId()) return@launch
            setDebridApiKey(apiKey)
            connectDebridWithApiKey()
        }
    }

    private suspend fun selectDebridProvider(provider: DebridServiceType, verifyStoredKey: Boolean) {
        prefsRepo.setString(KEY_DEBRID_PROVIDER, provider.name)
        val storedKey = integrationSecretStore.get(debridSecretKey(provider)) ?: ""
        _state.update {
            it.copy(debridProvider = provider, debridApiKey = storedKey, debridConnected = storedKey.isNotBlank(),
                debridUser = null, debridDeviceCode = null, isPollingDebrid = false, debridError = null)
        }
        if (verifyStoredKey && storedKey.isNotBlank()) verifyDebridConnection()
    }

    fun setDebridApiKey(apiKey: String) {
        _state.update { it.copy(debridApiKey = apiKey) }
    }

    fun connectDebridWithApiKey() {
        val apiKey = _state.value.debridApiKey
        if (apiKey.isBlank()) return
        val provider = _state.value.debridProvider
        val person = userIdProvider.currentDataUserId()

        scope.launch(com.torve.data.auth.PersonalDataScope(userIdProvider.currentUserId(), userIdProvider.currentProfileId())) {
            _state.update { it.copy(debridLoading = true, debridError = null) }
            val result = debridClient.verifyApiKey(provider, apiKey)
            if (person != userIdProvider.currentDataUserId() || provider != _state.value.debridProvider) return@launch
            if (result.success) {
                val providerId = provider.pandaProviderId()
                prefsRepo.writePandaDebridActivationSnapshot(
                    prefsRepo.readPandaDebridActivationSnapshot()
                        .withExplicitMutation(providerId, enabled = true),
                )
                integrationSecretStore.put(debridSecretKey(provider), apiKey)
                if (provider == com.torve.domain.model.sharedDownloadService) {
                    integrationSecretStore.syncSharedCredential(apiKey)
                }
                val activation = prefsRepo.readPandaDebridActivationSnapshot()
                val updated = _state.value.connectedDebridProviders.toMutableMap()
                if (activation.isEnabled(provider.pandaProviderId())) {
                    updated[provider] = apiKey
                } else {
                    updated.remove(provider)
                }
                val configured = _state.value.configuredDebridProviders.toMutableMap()
                configured[provider] = apiKey
                if (person != userIdProvider.currentDataUserId()) return@launch
                _state.update {
                    it.copy(
                        debridConnected = true,
                        debridUser = result.user,
                        debridLoading = false,
                        configuredDebridProviders = configured,
                        connectedDebridProviders = updated,
                    )
                }
                // Sync to backend
                runCatching {
                    onIntegrationSaved?.invoke(
                        "DEBRID_API_KEY_${provider.name}",
                        buildDebridSyncCredentials(provider, apiKey),
                        provider.name,
                        emptyMap(),
                    )
                }
            } else {
                _state.update {
                    it.copy(debridLoading = false, debridError = result.error)
                }
            }
        }
    }

    fun startDebridDeviceAuth() {
        val provider = _state.value.debridProvider
        if (!debridClient.supportsDeviceAuth(provider)) return

        scope.launch {
            _state.update { it.copy(debridLoading = true, debridError = null) }
            try {
                val code = debridClient.getDeviceCode(provider)
                _state.update { it.copy(debridDeviceCode = code, debridLoading = false) }
                if (code != null) pollDebridDevice(code)
            } catch (e: Exception) {
                _state.update {
                    it.copy(debridLoading = false, debridError = com.torve.presentation.error.UserFacingError.INTEGRATION_CONNECT_FAILED.defaultMessage())
                }
            }
        }
    }

    private fun pollDebridDevice(code: com.torve.data.debrid.DeviceCodeInfo) {
        debridPollJob?.cancel()
        val provider = _state.value.debridProvider
        debridPollJob = scope.launch {
            _state.update { it.copy(isPollingDebrid = true) }
            val maxAttempts = code.expiresIn / code.interval
            for (i in 0 until maxAttempts) {
                delay(code.interval * 1000L)
                val result = debridClient.pollDeviceAuth(
                    provider,
                    code.deviceCode,
                    code.userCode,
                )
                if (result.done && result.apiKey != null) {
                    val providerId = provider.pandaProviderId()
                    prefsRepo.writePandaDebridActivationSnapshot(
                        prefsRepo.readPandaDebridActivationSnapshot()
                            .withExplicitMutation(providerId, enabled = true),
                    )
                    integrationSecretStore.put(debridSecretKey(provider), result.apiKey)
                    if (provider == com.torve.domain.model.sharedDownloadService) {
                        integrationSecretStore.syncSharedCredential(result.apiKey)
                    }
                    result.oauthTokens?.let { tokens ->
                        integrationSecretStore.put(IntegrationSecretKey.DEBRID_RD_REFRESH_TOKEN, tokens.refreshToken)
                        integrationSecretStore.put(IntegrationSecretKey.DEBRID_RD_CLIENT_ID, tokens.clientId)
                        integrationSecretStore.put(IntegrationSecretKey.DEBRID_RD_CLIENT_SECRET, tokens.clientSecret)
                        prefsRepo.setString(KEY_DEBRID_RD_EXPIRES_AT, tokens.expiresAt.toString())
                    }
                    val activation = prefsRepo.readPandaDebridActivationSnapshot()
                    val updated = _state.value.connectedDebridProviders.toMutableMap()
                    if (activation.isEnabled(provider.pandaProviderId())) {
                        updated[provider] = result.apiKey
                    } else {
                        updated.remove(provider)
                    }
                    val configured = _state.value.configuredDebridProviders.toMutableMap()
                    configured[provider] = result.apiKey
                    _state.update {
                        it.copy(
                            debridApiKey = result.apiKey,
                            debridConnected = true,
                            debridDeviceCode = null,
                            isPollingDebrid = false,
                            configuredDebridProviders = configured,
                            connectedDebridProviders = updated,
                        )
                    }
                    // Sync to backend
                    runCatching {
                        onIntegrationSaved?.invoke(
                            "DEBRID_API_KEY_${provider.name}",
                            buildDebridSyncCredentials(provider, result.apiKey),
                            provider.name,
                            emptyMap(),
                        )
                    }
                    verifyDebridConnection()
                    return@launch
                }
            }
            _state.update {
                it.copy(isPollingDebrid = false, debridError = com.torve.presentation.error.UserFacingError.INTEGRATION_AUTH_TIMEOUT.defaultMessage())
            }
        }
    }

    // Debrid validation dedupe: prevent repeated API calls during restore.
    private var debridValidationRunning = false
    private var debridLastValidatedAt = 0L

    private suspend fun verifyDebridConnection() {
        val now = Clock.System.now().toEpochMilliseconds()
        if (debridValidationRunning) {
            torveVerboseLog { "[DebridInit] Validation skipped (already running)" }
            return
        }
        if (now - debridLastValidatedAt < 30_000L && _state.value.debridConnected) {
            torveVerboseLog { "[DebridInit] Validation skipped (cooldown, already connected)" }
            return
        }
        debridValidationRunning = true
        try {
            val result = debridClient.verifyApiKey(
                _state.value.debridProvider,
                _state.value.debridApiKey,
            )
            _state.update {
                it.copy(
                    debridUser = result.user,
                    debridConnected = result.success,
                    debridError = if (!result.success) result.error else null,
                )
            }
            if (result.success) debridLastValidatedAt = now
        } finally {
            debridValidationRunning = false
        }
    }

    fun disconnectDebrid() {
        debridPollJob?.cancel()
        val provider = _state.value.debridProvider
        scope.launch {
            val providerId = provider.pandaProviderId()
            // Persist intent before touching credentials. A refresh, OAuth
            // completion, or stale account restore can then no longer put the
            // provider back into the usable resolution set.
            prefsRepo.writePandaDebridActivationSnapshot(
                prefsRepo.readPandaDebridActivationSnapshot()
                    .withExplicitDisconnect(providerId),
            )
            integrationSecretStore.remove(debridSecretKey(provider))
            integrationSecretStore.remove(IntegrationSecretKey.DEBRID_API_KEY)
            prefsRepo.remove(KEY_DEBRID_API_KEY)
            if (provider == DebridServiceType.REAL_DEBRID) {
                integrationSecretStore.remove(IntegrationSecretKey.DEBRID_RD_REFRESH_TOKEN)
                integrationSecretStore.remove(IntegrationSecretKey.DEBRID_RD_CLIENT_ID)
                integrationSecretStore.remove(IntegrationSecretKey.DEBRID_RD_CLIENT_SECRET)
                prefsRepo.remove(KEY_DEBRID_RD_EXPIRES_AT)
            }
            val removedFromAccount = runCatching {
                onIntegrationDeleted?.invoke("DEBRID_API_KEY_${provider.name}") ?: true
            }.getOrDefault(false)
            if (!removedFromAccount) {
                _state.update {
                    it.copy(
                        debridError = "Disconnected on this device. Account removal will retry when Torve can sync.",
                    )
                }
            }
            settingsRefreshNotifier.notifyRefresh(Clock.System.now().toEpochMilliseconds())
        }
        val updated = _state.value.connectedDebridProviders.toMutableMap()
        updated.remove(provider)
        val configured = _state.value.configuredDebridProviders.toMutableMap()
        configured.remove(provider)
        _state.update {
            it.copy(
                debridApiKey = "",
                debridConnected = false,
                debridUser = null,
                debridDeviceCode = null,
                isPollingDebrid = false,
                configuredDebridProviders = configured,
                connectedDebridProviders = updated,
            )
        }
    }

    // -------------------------------------------------------------------------
    // Trakt
    // -------------------------------------------------------------------------

    fun startTraktDeviceAuth() {
        if (_state.value.traktLoading || _state.value.isPollingTrakt) return

        traktAuthRequestJob?.cancel()
        traktPollJob?.cancel()
        traktSyncCoordinator.cancel()
        val requestJob = scope.launch {
            _state.update {
                it.copy(
                    traktLoading = true,
                    traktSyncing = false,
                    traktSyncSuccess = false,
                    traktError = null,
                    traktDeviceCode = null,
                    isPollingTrakt = false,
                )
            }
            try {
                val code = traktClient.getDeviceCode()
                _state.update { it.copy(traktDeviceCode = code, traktLoading = false) }
                pollTraktDevice(code)
            } catch (e: Exception) {
                // Surface the actual failure so "invalid_client" vs network errors are distinguishable.
                val detail = e.message?.takeIf { it.isNotBlank() }
                    ?: com.torve.presentation.error.UserFacingError.INTEGRATION_CONNECT_FAILED.defaultMessage()
                _state.update { it.copy(traktLoading = false, traktError = "Trakt: $detail") }
            }
        }
        traktAuthRequestJob = requestJob
        requestJob.invokeOnCompletion {
            if (traktAuthRequestJob === requestJob) {
                traktAuthRequestJob = null
            }
        }
    }

    private fun pollTraktDevice(code: com.torve.data.trakt.TraktDeviceCode) {
        traktPollJob?.cancel()
        traktPollJob = scope.launch {
            _state.update { it.copy(isPollingTrakt = true) }
            var interval = code.interval.toLong()
            val maxAttempts = code.expiresIn / code.interval
            for (i in 0 until maxAttempts) {
                delay(interval * 1000L)
                when (val result = traktClient.pollDeviceToken(code.deviceCode)) {
                    is com.torve.data.trakt.TraktPollResult.Success -> {
                        traktSyncCoordinator.cancel()
                        traktAuthorizedApi.resetForAccountChange()
                        traktTokenStore.write(result.tokens)
                        traktLastValidatedAt = 0L
                        prefsRepo.remove(KEY_TRAKT_ACCESS_TOKEN)
                        prefsRepo.remove(KEY_TRAKT_REFRESH_TOKEN)
                        _state.update {
                            it.copy(
                                traktAccessToken = result.tokens.accessToken,
                                traktRefreshToken = result.tokens.refreshToken,
                                traktConnected = true,
                                traktUser = null,
                                traktStats = null,
                                traktError = null,
                                traktApiStatus = null,
                                traktSyncSuccess = false,
                                traktDeviceCode = null,
                                isPollingTrakt = false,
                            )
                        }
                        // Start Trakt imports immediately; account backup runs independently.
                        syncTraktNow()
                        scope.launch {
                            runCatching {
                                onIntegrationSaved?.invoke(
                                    "TRAKT_TOKENS",
                                    mapOf(
                                        "access_token" to result.tokens.accessToken,
                                        "refresh_token" to result.tokens.refreshToken,
                                        "expires_in" to result.tokens.expiresIn.toString(),
                                        "created_at" to result.tokens.createdAt.toString(),
                                        "client_id" to traktClient.clientId,
                                        "client_secret" to traktClient.clientSecret,
                                    ),
                                    "Trakt",
                                    emptyMap(),
                                )
                            }
                        }
                        return@launch
                    }
                    is com.torve.data.trakt.TraktPollResult.Pending -> { /* Keep polling */ }
                    is com.torve.data.trakt.TraktPollResult.SlowDown -> { interval += 1 }
                    is com.torve.data.trakt.TraktPollResult.Expired -> {
                        _state.update { it.copy(isPollingTrakt = false, traktDeviceCode = null, traktError = com.torve.presentation.error.UserFacingError.INTEGRATION_AUTH_EXPIRED.defaultMessage()) }
                        return@launch
                    }
                    is com.torve.data.trakt.TraktPollResult.Denied -> {
                        _state.update { it.copy(isPollingTrakt = false, traktDeviceCode = null, traktError = com.torve.presentation.error.UserFacingError.INTEGRATION_AUTH_DENIED.defaultMessage()) }
                        return@launch
                    }
                    is com.torve.data.trakt.TraktPollResult.AlreadyUsed -> {
                        _state.update { it.copy(isPollingTrakt = false, traktDeviceCode = null, traktError = com.torve.presentation.error.UserFacingError.INTEGRATION_AUTH_USED.defaultMessage()) }
                        return@launch
                    }
                    is com.torve.data.trakt.TraktPollResult.TransientError -> {
                        // DNS miss, timeout, 5xx — common during the auth
                        // window when the user bounces to the browser and
                        // back. Keep polling; nudge the interval up a touch
                        // so we don't hammer a flaky network. A SINGLE
                        // transient error must never terminate the flow
                        // (the bug this replaces).
                        torveVerboseLog { "[TraktPoll] Transient error, retrying: ${DiagnosticsRedactor.redact(result.message)}" }
                        interval = (interval + 1).coerceAtMost(15L)
                    }
                    is com.torve.data.trakt.TraktPollResult.Error -> {
                        // Surface the actual error so "invalid_grant",
                        // deserialization failures, or HTTP status code drift
                        // are diagnosable without a debug build. Formerly this
                        // was a generic "Could not connect to the service"
                        // message that hid every real failure.
                        torveVerboseLog { "[TraktPoll] Error result: ${DiagnosticsRedactor.redact(result.message)}" }
                        _state.update {
                            it.copy(
                                isPollingTrakt = false,
                                traktDeviceCode = null,
                                traktError = "Trakt: ${result.message}",
                            )
                        }
                        return@launch
                    }
                }
            }
            _state.update {
                it.copy(isPollingTrakt = false, traktError = com.torve.presentation.error.UserFacingError.INTEGRATION_AUTH_TIMEOUT.defaultMessage())
            }
        }
    }

    // Trakt validation dedupe: prevent multiple concurrent/repeated API calls.
    // Cooldown of 30s between validations. One validation at a time.
    private var traktValidationRunning = false
    private var traktLastValidatedAt = 0L
    private val TRAKT_VALIDATION_COOLDOWN_MS = 30_000L
    private val SIMKL_VALIDATION_COOLDOWN_MS = 30_000L

    private suspend fun ensureTraktSessionReady(): Boolean {
        val now = Clock.System.now().toEpochMilliseconds()
        if (traktValidationRunning) {
            torveVerboseLog { "[TraktInit] Validation skipped (already running)" }
            return _state.value.traktConnected
        }
        if (now - traktLastValidatedAt < TRAKT_VALIDATION_COOLDOWN_MS && _state.value.traktUser != null) {
            torveVerboseLog { "[TraktInit] Validation skipped (cooldown active, already validated)" }
            return true
        }
        traktValidationRunning = true
        torveVerboseLog { "[TraktInit] Validation started" }
        try {
            val user = traktAuthorizedApi.getUser()
            val currentTokens = traktTokenStore.read()
            val activeAccessToken = currentTokens?.accessToken.orEmpty()
            _state.update {
                it.copy(
                    traktAccessToken = activeAccessToken,
                    traktRefreshToken = currentTokens?.refreshToken.orEmpty(),
                    traktConnected = true,
                    traktUser = user,
                    traktError = null,
                    traktApiStatus = "Online",
                )
            }
            traktLastValidatedAt = now
            torveVerboseLog { "[TraktInit] Validation success" }
            loadTraktStats()
            return true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            val is429 = isRateLimitedTraktError(e)
            if (is429) {
                // Don't disconnect on rate limit — tokens are likely valid
                traktLastValidatedAt = now // prevent immediate retry
                _state.update {
                    it.copy(
                        traktConnected = true,
                        traktError = null,
                        traktApiStatus = com.torve.presentation.error.UserFacingError.INTEGRATION_RATE_LIMITED.defaultMessage(),
                    )
                }
                torveVerboseLog { "[TraktInit] Rate limited, cooldown until ${now + TRAKT_VALIDATION_COOLDOWN_MS}" }
                return true
            } else {
                val authFailure = isUnauthorizedTraktError(e)
                _state.update {
                    it.copy(
                        traktConnected = !authFailure && _state.value.traktAccessToken.isNotBlank(),
                        traktError = com.torve.presentation.error.UserFacingError.INTEGRATION_CONNECT_FAILED.defaultMessage(),
                        traktApiStatus = "Error",
                    )
                }
                torveVerboseLog { "[TraktInit] Validation failed: ${e::class.simpleName} ${DiagnosticsRedactor.redact(e.message)}" }
                return !authFailure
            }
        } finally {
            traktValidationRunning = false
        }
    }

    private fun isUnauthorizedTraktError(error: Throwable): Boolean {
        val message = error.message.orEmpty()
        return error is com.torve.data.trakt.api.TraktAuthorizationRequiredException || "401" in message || "Unauthorized" in message
    }

    private fun isRateLimitedTraktError(error: Throwable): Boolean {
        val message = error.message.orEmpty()
        return "429" in message || message.contains("rate-limit", ignoreCase = true) ||
            message.contains("rate limiting", ignoreCase = true) ||
            message.contains("rate-limiting", ignoreCase = true)
    }

    fun setTraktScrobbleEnabled(enabled: Boolean) {
        _state.update { it.copy(traktScrobbleEnabled = enabled) }
        scope.launch { prefsRepo.setString(KEY_TRAKT_SCROBBLE, enabled.toString()) }
    }

    fun checkTraktApiStatus() {
        scope.launch {
            try {
                val token = _state.value.traktAccessToken
                if (token.isBlank()) {
                    _state.update { it.copy(traktApiStatus = "Not connected") }
                    return@launch
                }
                traktAuthorizedApi.getUser()
                _state.update { it.copy(traktApiStatus = "Online") }
            } catch (e: Exception) {
                _state.update { it.copy(traktApiStatus = "Error: ${e.message}") }
            }
        }
    }

    fun loadTraktStats() {
        scope.launch {
            try {
                val token = _state.value.traktAccessToken
                if (token.isBlank()) return@launch
                val stats = traktAuthorizedApi.getStats()
                _state.update { it.copy(traktStats = stats) }
            } catch (_: Exception) {
                // Stats are optional
            }
        }
    }

    fun disconnectTrakt() {
        traktAuthRequestJob?.cancel()
        traktPollJob?.cancel()
        traktSyncCoordinator.cancel()
        val token = _state.value.traktAccessToken
        scope.launch {
            if (token.isNotBlank()) runCatching { traktClient.revokeToken(token) }
            traktTokenStore.clear()
            traktAuthorizedApi.resetForAccountChange()
            prefsRepo.remove(KEY_TRAKT_ACCESS_TOKEN)
            prefsRepo.remove(KEY_TRAKT_REFRESH_TOKEN)
            clearTraktCache()
            settingsRefreshNotifier.notifyRefresh(Clock.System.now().toEpochMilliseconds())
        }
        _state.update {
            it.copy(
                traktAccessToken = "",
                traktRefreshToken = "",
                traktConnected = false,
                traktUser = null,
                traktDeviceCode = null,
                traktLoading = false,
                traktSyncing = false,
                traktSyncSuccess = false,
                isPollingTrakt = false,
                traktError = null,
                traktApiStatus = "Not connected",
                traktPendingWrites = 0,
            )
        }
    }

    fun syncTraktNow() {
        traktSyncCoordinator.sync()
    }

    private suspend fun refreshTraktPendingWrites() {
        val userId = userIdProvider.currentUserId()
        val pending = withContext(ioDispatcher) { traktSyncRepo.pendingWriteCount() }
        if (userIdProvider.currentUserId() != userId) return
        _state.update { it.copy(traktPendingWrites = pending) }
    }

    private suspend fun initialTraktImport(): Boolean {
        val complete = withContext(ioDispatcher) {
            // Import every category, but do not report a partial sync as complete.
            listOf(
                retryTraktStartupSync("watchlist") { watchlistRepo.syncFromTrakt(); true },
                retryTraktStartupSync("progress") { watchProgressRepo.syncFromTrakt(); true },
                retryTraktStartupSync("history") { watchHistoryRepo.syncFromTrakt(); true },
                retryTraktStartupSync("ratings") { traktSyncRepo.syncRatingsFromTrakt(); true },
                retryTraktStartupSync("queue_flush") { traktSyncRepo.flushPendingWrites(); true },
            ).all { it == true }
        }
        syncTraktTokensFromStore()
        if (!complete) return false
        val now = Clock.System.now().toEpochMilliseconds()
        prefsRepo.setString(KEY_TRAKT_LAST_SYNC_TIME, now.toString())
        _state.update { it.copy(traktLastSyncTime = now) }
        settingsRefreshNotifier.notifyRefresh(now)
        return true
    }

    private suspend fun syncTraktTokensFromStore() {
        val tokens = traktTokenStore.read() ?: return
        _state.update {
            it.copy(
                traktAccessToken = tokens.accessToken,
                traktRefreshToken = tokens.refreshToken,
                traktConnected = tokens.accessToken.isNotBlank(),
            )
        }
    }

    private suspend fun <T> retryTraktStartupSync(
        label: String,
        attempts: Int = 3,
        block: suspend () -> T,
    ): T? {
        var lastError: Throwable? = null
        repeat(attempts) { attempt ->
            try {
                return block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                lastError = error
                val finalAttempt = attempt == attempts - 1
                torveVerboseLog { "[TraktInit] Startup sync failed label=$label attempt=${attempt + 1}/$attempts error=${DiagnosticsRedactor.redact(error.message)}" }
                if (!finalAttempt) {
                    delay((attempt + 1) * 1_500L)
                }
            }
        }
        if (lastError != null) {
            _state.update {
                it.copy(
                    traktError = com.torve.presentation.error.UserFacingError.INTEGRATION_CONNECT_FAILED.defaultMessage(),
                )
            }
        }
        return null
    }

    private suspend fun clearTraktCache() {
        runCatching { watchlistRepo.clear() }
        runCatching { watchProgressRepo.clearAllProgress() }
        runCatching { watchHistoryRepo.clearAll() }
        runCatching {
            database.torveQueries.deleteWatchSessionsForUserAndSource(
                userId = userIdProvider.currentUserId(),
                source = "TRAKT",
            )
        }
        runCatching { traktSyncRepo.clearLocalData() }
        prefsRepo.remove(KEY_TRAKT_LAST_SYNC_TIME)
        _state.update { it.copy(traktLastSyncTime = null, traktPendingWrites = 0) }
    }

    // -------------------------------------------------------------------------
    // SIMKL
    // -------------------------------------------------------------------------

    // -------------------------------------------------------------------------
    // AI Provider
    // -------------------------------------------------------------------------

    fun setAiProvider(provider: AiProvider) {
        _state.update { it.copy(aiProvider = provider) }
        scope.launch { prefsRepo.setString(KEY_AI_PROVIDER, provider.name) }
    }

    fun setClaudeApiKey(key: String) {
        _state.update { it.copy(claudeApiKey = key) }
        scope.launch {
            integrationSecretStore.put(IntegrationSecretKey.CLAUDE_API_KEY, key)
            prefsRepo.remove(KEY_CLAUDE_API_KEY)
        }
    }

    fun setChatGptApiKey(key: String) {
        _state.update { it.copy(chatGptApiKey = key) }
        scope.launch {
            integrationSecretStore.put(IntegrationSecretKey.CHATGPT_API_KEY, key)
            prefsRepo.remove(KEY_CHATGPT_API_KEY)
        }
    }

    fun setGeminiApiKey(key: String) {
        _state.update { it.copy(geminiApiKey = key) }
        scope.launch {
            integrationSecretStore.put(IntegrationSecretKey.GEMINI_API_KEY, key)
            prefsRepo.remove(KEY_GEMINI_API_KEY)
        }
    }

    fun setPerplexityApiKey(key: String) {
        _state.update { it.copy(perplexityApiKey = key) }
        scope.launch {
            integrationSecretStore.put(IntegrationSecretKey.PERPLEXITY_API_KEY, key)
            prefsRepo.remove(KEY_PERPLEXITY_API_KEY)
        }
    }

    fun setDeepSeekApiKey(key: String) {
        _state.update { it.copy(deepSeekApiKey = key) }
        scope.launch {
            integrationSecretStore.put(IntegrationSecretKey.DEEPSEEK_API_KEY, key)
            prefsRepo.remove(KEY_DEEPSEEK_API_KEY)
        }
    }

    fun setActiveAiApiKey(key: String) {
        _state.update { it.copy(aiKeyValidationResult = null) }
        when (_state.value.aiProvider) {
            AiProvider.CLAUDE -> setClaudeApiKey(key)
            AiProvider.CHATGPT -> setChatGptApiKey(key)
            AiProvider.GEMINI -> setGeminiApiKey(key)
            AiProvider.PERPLEXITY -> setPerplexityApiKey(key)
            AiProvider.DEEPSEEK -> setDeepSeekApiKey(key)
        }
    }

    // ── UI-only input updaters (no persistence) ─────────────────
    // These update the displayed value without writing to the secure store.
    // Persistence happens only on explicit Save/Connect/Test actions.

    /** Update AI API key input — UI state only, does NOT persist. */
    fun updateActiveAiApiKeyInput(key: String) {
        val field = when (_state.value.aiProvider) {
            AiProvider.CLAUDE -> _state.value.copy(claudeApiKey = key)
            AiProvider.CHATGPT -> _state.value.copy(chatGptApiKey = key)
            AiProvider.GEMINI -> _state.value.copy(geminiApiKey = key)
            AiProvider.PERPLEXITY -> _state.value.copy(perplexityApiKey = key)
            AiProvider.DEEPSEEK -> _state.value.copy(deepSeekApiKey = key)
        }
        _state.value = field.copy(aiKeyValidationResult = null)
    }

    /** Save AI API key to secure store, then validate. */
    fun saveAndValidateAiApiKey() {
        setActiveAiApiKey(_state.value.activeAiApiKey)
        validateAiApiKey()
    }

    /** Update OMDB API key input — UI state only, does NOT persist. */
    fun updateOmdbApiKeyInput(key: String) {
        _state.update { it.copy(omdbApiKey = key, omdbValidationResult = null) }
    }

    /** Save OMDB API key to secure store, then validate. */
    fun saveAndValidateOmdbApiKey() {
        setOmdbApiKey(_state.value.omdbApiKey)
        validateOmdbApiKey()
    }

    /** Update Jellyfin API key input — UI state only, does NOT persist. */
    fun updateJellyfinApiKeyInput(key: String) {
        _state.update { it.copy(jellyfinApiKey = key) }
    }

    /**
     * Validate first, then atomically persist the complete Jellyfin connection.
     * Account mode is the TV/desktop default so a working setup follows the user.
     */
    fun saveAndTestJellyfinConnection(
        storageMode: IntegrationStorageMode = IntegrationStorageMode.ACCOUNT,
    ) {
        if (_state.value.jellyfinBusy) return
        val service = jellyfinService
        if (service == null) {
            _state.update { it.copy(jellyfinStatusMessage = "Jellyfin service is unavailable") }
            return
        }
        val serverUrl = _state.value.jellyfinServerUrl.trim()
        val apiKey = _state.value.jellyfinApiKey.trim()
        val payload = buildJellyfinAccountPayload(
            serverUrl = serverUrl,
            apiKey = apiKey,
            selectedUserId = _state.value.selectedJellyfinUserId,
        )
        if (payload == null) {
            _state.update {
                it.copy(jellyfinStatusMessage = "Enter a valid Jellyfin URL and API key")
            }
            return
        }

        _state.update { it.copy(jellyfinBusy = true, jellyfinStatusMessage = "Testing connection...") }
        scope.launch(com.torve.data.auth.PersonalDataScope(userIdProvider.currentUserId(), userIdProvider.currentProfileId())) {
            try {
                val hadWorkingConfiguration = _state.value.jellyfinConnected
                val connected = service.testConnection(
                    serverUrl = payload.config.getValue("server_url"),
                    apiKey = payload.credentials.getValue("api_key"),
                )
                if (!connected) {
                    _state.update {
                        it.copy(
                            jellyfinConnected = hadWorkingConfiguration,
                            jellyfinStatusMessage = if (hadWorkingConfiguration) {
                                "New details failed. Your existing Jellyfin connection was kept."
                            } else {
                                "Connection failed"
                            },
                        )
                    }
                    return@launch
                }

                val normalizedUrl = payload.config.getValue("server_url")
                val normalizedApiKey = payload.credentials.getValue("api_key")
                prefsRepo.setString(KEY_JELLYFIN_SERVER_URL, normalizedUrl)
                integrationSecretStore.put(IntegrationSecretKey.JELLYFIN_API_KEY, normalizedApiKey)

                val accountSynced = if (storageMode == IntegrationStorageMode.ACCOUNT) {
                    runCatching {
                        onIntegrationSaved?.invoke(
                            "JELLYFIN_API_KEY",
                            payload.credentials,
                            "Jellyfin",
                            payload.config,
                        ) ?: false
                    }.getOrDefault(false)
                } else {
                    true
                }

                integrationSecretStore.setStorageMode(
                    IntegrationSecretKey.JELLYFIN_API_KEY,
                    if (accountSynced) storageMode else IntegrationStorageMode.DEVICE_ONLY,
                )
                val profiles = service.getUserProfiles()
                val selectedUserId = service.getSelectedUserId()
                val syncedAt = Clock.System.now().toEpochMilliseconds()
                prefsRepo.setString(KEY_LIBRARY_OVERLAY_LAST_SYNC_TIME, syncedAt.toString())
                _state.update {
                    it.copy(
                        jellyfinServerUrl = normalizedUrl,
                        savedJellyfinServerUrl = normalizedUrl,
                        jellyfinApiKey = normalizedApiKey,
                        jellyfinConnected = true,
                        jellyfinSaved = true,
                        jellyfinProfiles = profiles,
                        selectedJellyfinUserId = selectedUserId,
                        libraryOverlayLastSyncTime = syncedAt,
                        jellyfinStatusMessage = when {
                            storageMode == IntegrationStorageMode.DEVICE_ONLY ->
                                "Connection successful - saved on this device"
                            accountSynced ->
                                "Connection successful - saved to your Torve account"
                            else ->
                                "Connection successful on this device, but Torve account sync failed. Select Test connection to retry."
                        },
                    )
                }
            } finally {
                _state.update { it.copy(jellyfinBusy = false) }
            }
        }
    }

    fun disconnectJellyfin(onCompleted: () -> Unit = {}) {
        if (_state.value.jellyfinBusy || !_state.value.jellyfinSaved) return
        val owner = com.torve.data.auth.PersonalDataScope(userIdProvider.currentUserId(), userIdProvider.currentProfileId())
        _state.update { it.copy(jellyfinBusy = true) }
        scope.launch(owner) {
            try {
                if (integrationSecretStore.getStorageMode(IntegrationSecretKey.JELLYFIN_API_KEY) == IntegrationStorageMode.ACCOUNT) {
                    val deleted = onIntegrationDeleted?.invoke("JELLYFIN_API_KEY") == true &&
                        onIntegrationDeleted?.invoke("JELLYFIN") == true
                    if (!deleted) {
                        _state.update { it.copy(jellyfinStatusMessage = "Could not disconnect Jellyfin from your Torve account. Try again.") }
                        return@launch
                    }
                }
                com.torve.data.integrations.clearStoredJellyfinConnection(prefsRepo, integrationSecretStore)
                owner.check(userIdProvider)
                _state.update {
                    it.copy(
                        jellyfinServerUrl = "",
                        savedJellyfinServerUrl = null,
                        jellyfinApiKey = "",
                        jellyfinConnected = false,
                        jellyfinSaved = false,
                        jellyfinProfiles = emptyList(),
                        selectedJellyfinUserId = null,
                        jellyfinStatusMessage = "Jellyfin disconnected",
                    )
                }
                settingsRefreshNotifier.notifyRefresh(Clock.System.now().toEpochMilliseconds())
                onCompleted()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.update { it.copy(jellyfinStatusMessage = "Could not disconnect Jellyfin. Try again.") }
            } finally {
                _state.update { it.copy(jellyfinBusy = false) }
            }
        }
    }

    /** Update Plex access token input — UI state only, does NOT persist. */
    fun updatePlexAccessTokenInput(token: String) {
        _state.update { it.copy(plexAccessToken = token) }
    }

    /** Save Plex credentials to secure store, then test connection. */
    fun saveAndConnectPlex() {
        setPlexAccessToken(_state.value.plexAccessToken)
        testPlexConnection()
    }

    fun validateAiApiKey() {
        val provider = _state.value.aiProvider
        val key = _state.value.activeAiApiKey
        if (key.isBlank()) {
            _state.update { it.copy(aiKeyValidationResult = "Enter an API key first") }
            return
        }
        _state.update { it.copy(aiKeyValidating = true, aiKeyValidationResult = null) }
        scope.launch {
            try {
                aiSuggestClient.suggest(provider, key, "best sci-fi movies")
                _state.update { it.copy(aiKeyValidating = false, aiKeyValidationResult = "valid") }
            } catch (e: Exception) {
                val msg = e.message?.take(120) ?: "Validation failed"
                _state.update { it.copy(aiKeyValidating = false, aiKeyValidationResult = msg) }
            }
        }
    }

    // -------------------------------------------------------------------------
    // OpenSubtitles
    // -------------------------------------------------------------------------

    fun setOpenSubtitlesApiKey(key: String) {
        scope.launch {
            try {
                saveOpenSubtitlesApiKey(key)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The TV settings form uses the suspending API to show storage failures.
            }
        }
    }

    suspend fun saveOpenSubtitlesApiKey(key: String): OpenSubtitlesKeySaveResult =
        userIdProvider.withPersonalDataScope {
            val secret = IntegrationSecretKey.OPENSUBTITLES_API_KEY
            val value = key.trim()
            if (value.isEmpty()) {
                val synced = userIdProvider.isSignedIn() && integrationSecretStore.getStorageMode(secret) == IntegrationStorageMode.ACCOUNT
                if (synced && onIntegrationDeleted?.invoke(secret.name) != true) {
                    return@withPersonalDataScope OpenSubtitlesKeySaveResult.REMOVE_SYNC_FAILED
                }
                integrationSecretStore.remove(secret)
                check(integrationSecretStore.get(secret).isNullOrEmpty()) { "Couldn’t remove the OpenSubtitles API key." }
                integrationSecretStore.setStorageMode(secret, IntegrationStorageMode.DEVICE_ONLY)
                userIdProvider.checkPersonalScope()
                _state.update { it.copy(opensubtitlesApiKey = "", opensubtitlesAccountSynced = false) }
                return@withPersonalDataScope OpenSubtitlesKeySaveResult.REMOVED
            }

            integrationSecretStore.put(secret, value)
            check(integrationSecretStore.get(secret) == value) { "Couldn’t save the OpenSubtitles API key." }
            userIdProvider.checkPersonalScope()
            _state.update { it.copy(opensubtitlesApiKey = value, opensubtitlesAccountSynced = false) }
            if (!userIdProvider.isSignedIn()) return@withPersonalDataScope OpenSubtitlesKeySaveResult.DEVICE_ONLY

            val synced = try {
                onIntegrationSaved?.invoke(secret.name, mapOf("api_key" to value), "OpenSubtitles", emptyMap()) == true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            userIdProvider.checkPersonalScope()
            if (synced) {
                integrationSecretStore.setStorageMode(secret, IntegrationStorageMode.ACCOUNT)
                userIdProvider.checkPersonalScope()
                _state.update { it.copy(opensubtitlesAccountSynced = true) }
                OpenSubtitlesKeySaveResult.SYNCED
            } else OpenSubtitlesKeySaveResult.SYNC_FAILED
        }

    // -------------------------------------------------------------------------
    // OMDB
    // -------------------------------------------------------------------------

    fun setOmdbApiKey(key: String) {
        _state.update { it.copy(omdbApiKey = key, omdbValidationResult = null) }
        scope.launch {
            integrationSecretStore.put(IntegrationSecretKey.OMDB_API_KEY, key)
            prefsRepo.remove(KEY_OMDB_API_KEY)
            onIntegrationSaved?.invoke("OMDB_API_KEY", mapOf("api_key" to key.trim()), "OMDb",
                buildMap { prefsRepo.getString(KEY_RATING_PREFS)?.let { put(KEY_RATING_PREFS, it) } })
        }
    }

    fun validateOmdbApiKey() {
        val key = _state.value.omdbApiKey
        if (key.isBlank()) {
            _state.update { it.copy(omdbValidationResult = "Enter an API key first") }
            return
        }
        _state.update { it.copy(omdbValidating = true, omdbValidationResult = null) }
        scope.launch {
            // Test with a well-known IMDb ID (The Shawshank Redemption)
            val result = omdbClient.fetchRatings("tt0111161")
            _state.update {
                it.copy(
                    omdbValidating = false,
                    omdbValidationResult = if (result != null) "valid" else "invalid",
                )
            }
        }
    }

    // -------------------------------------------------------------------------
    // MDBList
    // -------------------------------------------------------------------------

    fun setMdblistApiKey(key: String) {
        _state.update { it.copy(mdblistApiKey = key) }
        scope.launch {
            integrationSecretStore.put(IntegrationSecretKey.MDBLIST_API_KEY, key)
            prefsRepo.remove(KEY_MDBLIST_API_KEY)
        }
    }

    /** Update the draft only. The complete connection is persisted after a successful test. */
    fun setJellyfinServerUrl(url: String) {
        _state.update { it.copy(jellyfinServerUrl = url, jellyfinStatusMessage = null) }
    }

    /** Update the draft only. The complete connection is persisted after a successful test. */
    fun setJellyfinApiKey(key: String) {
        _state.update { it.copy(jellyfinApiKey = key, jellyfinStatusMessage = null) }
    }

    private val jellyfinService: com.torve.data.integrations.JellyfinLibraryOverlayService?
        get() = (libraryOverlayService as? com.torve.data.integrations.CompositeLibraryOverlayService)?.jellyfin
            ?: (libraryOverlayService as? com.torve.data.integrations.JellyfinLibraryOverlayService)

    fun testJellyfinConnection() {
        val server = _state.value.jellyfinServerUrl
        val key = _state.value.jellyfinApiKey
        val service = jellyfinService ?: return
        scope.launch {
            val ok = service.testConnection(serverUrl = server, apiKey = key)
            _state.update {
                it.copy(
                    jellyfinConnected = ok,
                    jellyfinStatusMessage = if (ok) "Connection successful" else "Connection failed",
                )
            }
            if (ok) {
                prefsRepo.setString(KEY_LIBRARY_OVERLAY_LAST_SYNC_TIME, Clock.System.now().toEpochMilliseconds().toString())
                _state.update { s -> s.copy(libraryOverlayLastSyncTime = Clock.System.now().toEpochMilliseconds()) }
                loadJellyfinProfiles()
            }
        }
    }

    fun loadJellyfinProfiles() {
        val service = jellyfinService ?: return
        scope.launch {
            val profiles = service.getUserProfiles()
            val selectedId = service.getSelectedUserId()
            _state.update { it.copy(jellyfinProfiles = profiles, selectedJellyfinUserId = selectedId) }
        }
    }

    fun selectJellyfinProfile(userId: String?) {
        val service = jellyfinService ?: return
        _state.update { it.copy(selectedJellyfinUserId = userId) }
        scope.launch {
            service.setSelectedUserId(userId)
            if (
                integrationSecretStore.getStorageMode(IntegrationSecretKey.JELLYFIN_API_KEY) !=
                IntegrationStorageMode.ACCOUNT
            ) {
                return@launch
            }
            val payload = buildJellyfinAccountPayload(
                serverUrl = prefsRepo.getString(KEY_JELLYFIN_SERVER_URL).orEmpty(),
                apiKey = integrationSecretStore.get(IntegrationSecretKey.JELLYFIN_API_KEY).orEmpty(),
                selectedUserId = userId,
            ) ?: return@launch
            val accountSynced = runCatching {
                onIntegrationSaved?.invoke(
                    "JELLYFIN_API_KEY",
                    payload.credentials,
                    "Jellyfin",
                    payload.config,
                ) ?: false
            }.getOrDefault(false)
            if (!accountSynced) {
                _state.update {
                    it.copy(
                        jellyfinStatusMessage =
                            "Profile saved on this device, but Torve account sync failed. Select it again to retry.",
                    )
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Plex
    // -------------------------------------------------------------------------

    fun signInWithPlex() = changePlexAccount { account ->
        val attempt = account.startSignIn()
        _state.update { it.copy(plexSignIn = attempt) }
        val count = account.finishSignIn(attempt)
        if (count == 0) "Plex connected. No accessible media servers were found."
        else "Plex connected. Found $count ${if (count == 1) "server" else "servers"}."
    }

    fun refreshPlexServers() = changePlexAccount { account ->
        val count = account.refresh()
        "Found $count ${if (count == 1) "server" else "servers"} on your Plex account."
    }

    fun disconnectPlexAccount() = changePlexAccount { account -> account.disconnect(); "Plex account disconnected." }

    fun cancelPlexSignIn() {
        if (_state.value.plexSignIn == null && plexAccountJob == null) return
        plexAccountGeneration++
        _state.value.plexSignIn?.cancel()
        plexAccountJob?.cancel(); plexAccountJob = null
        _state.update { it.copy(plexSignIn = null, plexLoading = false) }
    }

    private fun changePlexAccount(change: suspend (com.torve.data.integrations.PlexAccountConnection) -> String) {
        val owner = userIdProvider.currentDataUserIdOrNull() ?: return
        val account = plexAccount ?: return
        if (_state.value.plexLoading || _state.value.personalDataUserId != owner) return
        val request = ++plexAccountGeneration
        _state.update { it.copy(plexLoading = true, plexError = null, plexAccountMessage = null) }
        plexAccountJob = scope.launch(com.torve.data.auth.PersonalDataScope(userIdProvider.currentUserId(), userIdProvider.currentProfileId())) {
            try {
                val message = change(account)
                userIdProvider.checkPersonalScope()
                val servers = plexService?.servers().orEmpty()
                val connected = account.connected()
                _state.update { it.copy(plexServers = servers, plexConnected = servers.isNotEmpty(),
                    plexAccountConnected = connected, plexAccountMessage = message, plexServerRevision = it.plexServerRevision + 1) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                if (request == plexAccountGeneration && owner == userIdProvider.currentDataUserIdOrNull()) _state.update {
                    it.copy(plexError = failure.message?.takeIf { message -> message.startsWith("Plex ") || message.startsWith("Couldn’t ") || message.startsWith("The Plex ") }
                        ?: "Couldn’t connect your Plex account. Try again.")
                }
            } finally {
                if (request == plexAccountGeneration && owner == userIdProvider.currentDataUserIdOrNull()) {
                    _state.update { it.copy(plexLoading = false, plexSignIn = null) }
                    plexAccountJob = null
                }
            }
        }
    }

    fun setPlexServerUrl(url: String) {
        _state.update { it.copy(plexServerUrl = url) }
        scope.launch { prefsRepo.setString(KEY_PLEX_SERVER_URL, url) }
    }

    fun setPlexAccessToken(token: String) {
        _state.update { it.copy(plexAccessToken = token) }
        scope.launch {
            if (token.isBlank()) {
                integrationSecretStore.remove(IntegrationSecretKey.PLEX_ACCESS_TOKEN)
            } else {
                integrationSecretStore.put(IntegrationSecretKey.PLEX_ACCESS_TOKEN, token)
            }
        }
    }

    private val plexService: com.torve.data.integrations.PlexLibraryOverlayService?
        get() = (libraryOverlayService as? com.torve.data.integrations.CompositeLibraryOverlayService)?.plex

    fun savePlexServer(serverUrl: String, name: String, accessToken: String) {
        val url = com.torve.data.integrations.normalizePlexServerUrl(serverUrl)
        val token = accessToken.trim()
        if (url == null || token.isEmpty()) {
            _state.update { it.copy(plexError = "Enter a Plex server URL and access token.") }
            return
        }
        changePlexServers("Couldn’t connect to this Plex server. Check the URL and token.") { service ->
            val connected = withTimeoutOrNull(8_000L) { service.testConnection(url, token) } == true
            check(connected)
            userIdProvider.checkPersonalScope()
            service.saveServer(url, name, token)
        }
    }

    fun removePlexServer(serverUrl: String) {
        val url = com.torve.data.integrations.normalizePlexServerUrl(serverUrl) ?: return
        changePlexServers("Couldn’t remove this Plex server.") { it.removeServer(url) }
    }

    private fun changePlexServers(errorMessage: String, change: suspend (com.torve.data.integrations.PlexLibraryOverlayService) -> Unit) {
        val owner = userIdProvider.currentDataUserIdOrNull() ?: return
        val service = plexService ?: return
        if (_state.value.plexLoading || _state.value.personalDataUserId != owner) return
        _state.update { it.copy(plexLoading = true, plexError = null) }
        scope.launch(com.torve.data.auth.PersonalDataScope(userIdProvider.currentUserId(), userIdProvider.currentProfileId())) {
            try {
                change(service)
                val servers = service.servers()
                if (owner == userIdProvider.currentDataUserIdOrNull()) _state.update {
                    it.copy(plexServers = servers, plexConnected = servers.isNotEmpty(), plexServerRevision = it.plexServerRevision + 1)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (owner == userIdProvider.currentDataUserIdOrNull()) _state.update { it.copy(plexError = errorMessage) }
            } finally {
                if (owner == userIdProvider.currentDataUserIdOrNull()) _state.update { it.copy(plexLoading = false) }
            }
        }
    }

    fun testPlexConnection() {
        val url = _state.value.plexServerUrl
        val token = _state.value.plexAccessToken
        if (url.isBlank() || token.isBlank()) {
            _state.update { it.copy(plexError = com.torve.presentation.error.UserFacingError.INTEGRATION_CONFIG_MISSING.defaultMessage()) }
            return
        }
        val service = plexService ?: run {
            _state.update { it.copy(plexError = com.torve.presentation.error.UserFacingError.INTEGRATION_SERVICE_UNAVAILABLE.defaultMessage()) }
            return
        }
        _state.update { it.copy(plexLoading = true, plexError = null) }
        scope.launch {
            val success = service.testConnection(serverUrl = url, apiKey = token)
            _state.update {
                it.copy(
                    plexLoading = false,
                    plexConnected = success,
                    plexError = if (success) null else com.torve.presentation.error.UserFacingError.INTEGRATION_CONNECT_CHECK.defaultMessage(),
                )
            }
        }
    }

    fun disconnectPlex() {
        scope.launch {
            integrationSecretStore.remove(IntegrationSecretKey.PLEX_ACCESS_TOKEN)
            prefsRepo.setString(KEY_PLEX_SERVER_URL, "")
        }
        _state.update {
            it.copy(
                plexServerUrl = "",
                plexAccessToken = "",
                plexConnected = false,
                plexError = null,
            )
        }
    }

    fun setRegionCode(value: String) {
        val normalized = value.trim().uppercase().take(2)
        _state.update { it.copy(regionCode = normalized) }
        if (normalized.length == 2) {
            scope.launch { prefsRepo.setString(KEY_REGION_CODE, normalized) }
        }
    }

    // -------------------------------------------------------------------------
    // Ratings
    // -------------------------------------------------------------------------

    fun updateRatingPrefs(prefs: RatingDisplayPrefs) {
        val sanitized = sanitizeRatingPrefs(prefs)
        _state.update { it.copy(ratingPrefs = sanitized) }
        scope.launch { prefsRepo.setString(KEY_RATING_PREFS, jsonParser.encodeToString(sanitized)) }
        val defaultId = _state.value.globalDefaultPresetId
        val defaultPreset = _state.value.cardStylePresets.firstOrNull { it.presetId == defaultId }
        if (defaultPreset != null) {
            updateCardStylePreset(defaultPreset.presetId, defaultPreset.cardStyle.copy(ratingPrefs = sanitized))
        }
    }

    // -------------------------------------------------------------------------
    // Card Style
    // -------------------------------------------------------------------------

    fun setDefaultCardStylePreset(presetId: String) {
        _state.update { it.copy(globalDefaultPresetId = presetId) }
        scope.launch { prefsRepo.setString(KEY_CARD_DEFAULT_PRESET_ID, presetId) }
    }

    fun updateCardStylePreset(presetId: String, style: CardStyle) {
        val updated = _state.value.cardStylePresets.map { preset ->
            if (preset.presetId == presetId) {
                preset.copy(cardStyle = style, updatedAt = nowMs())
            } else preset
        }
        _state.update { it.copy(cardStylePresets = updated) }
        saveCardStylePresets(updated)
    }

    fun createCardStylePreset(name: String, style: CardStyle, isBuiltIn: Boolean = false): String {
        val id = generatePresetId()
        val now = nowMs()
        val preset = CardStylePreset(
            presetId = id,
            name = name,
            cardStyle = style,
            isBuiltIn = isBuiltIn,
            createdAt = now,
            updatedAt = now,
        )
        val updated = _state.value.cardStylePresets + preset
        _state.update { it.copy(cardStylePresets = updated) }
        saveCardStylePresets(updated)
        return id
    }

    fun duplicateCardStylePreset(presetId: String): String? {
        val preset = _state.value.cardStylePresets.firstOrNull { it.presetId == presetId } ?: return null
        val name = "Copy of ${preset.name}"
        return createCardStylePreset(name, preset.cardStyle.copy())
    }

    fun renameCardStylePreset(presetId: String, name: String) {
        val updated = _state.value.cardStylePresets.map { preset ->
            if (preset.presetId == presetId) preset.copy(name = name, updatedAt = nowMs()) else preset
        }
        _state.update { it.copy(cardStylePresets = updated) }
        saveCardStylePresets(updated)
    }

    fun deleteCardStylePreset(presetId: String) {
        val current = _state.value
        val preset = current.cardStylePresets.firstOrNull { it.presetId == presetId } ?: return
        if (preset.isBuiltIn) return
        if (current.globalDefaultPresetId == presetId) return
        val updated = current.cardStylePresets.filterNot { it.presetId == presetId }
        _state.update { it.copy(cardStylePresets = updated) }
        saveCardStylePresets(updated)
        // Clean up section configs that reference the deleted preset
        scope.launch {
            val saved = try { prefsRepo.getString("home_section_configs") } catch (_: Exception) { null }
            if (saved != null) {
                try {
                    val configs = jsonParser.decodeFromString<List<HomeSectionConfig>>(saved)
                    val cleaned = configs.map { cfg ->
                        if (cfg.presetId == presetId) cfg.copy(presetId = "default") else cfg
                    }
                    prefsRepo.setString("home_section_configs", jsonParser.encodeToString(cleaned))
                } catch (_: Exception) { }
            }
        }
    }

    private fun saveCardStylePresets(presets: List<CardStylePreset>) {
        scope.launch { prefsRepo.setString(KEY_CARD_STYLE_PRESETS, jsonParser.encodeToString(presets)) }
    }

    fun resetAppearanceSettings() {
        val ratingDefaults = RatingDisplayPrefs()
        val (presets, defaultId) = builtInCardStylePresets(
            legacyCardPrefs = CardPrefs(),
            ratingPrefs = ratingDefaults,
        )
        _state.update {
            it.copy(
                ratingPrefs = ratingDefaults,
                cardStylePresets = presets,
                globalDefaultPresetId = defaultId,
            )
        }
        scope.launch {
            prefsRepo.setString(KEY_RATING_PREFS, jsonParser.encodeToString(ratingDefaults))
            prefsRepo.setString(KEY_CARD_STYLE_PRESETS, jsonParser.encodeToString(presets))
            prefsRepo.setString(KEY_CARD_DEFAULT_PRESET_ID, defaultId)
        }
    }

    // -------------------------------------------------------------------------
    // SIMKL
    // -------------------------------------------------------------------------

    fun setSimklClientId(id: String) {
        simklClient.setClientId(id)
        _state.update { it.copy(simklClientId = id) }
        scope.launch { prefsRepo.setString(KEY_SIMKL_CLIENT_ID, id) }
    }

    fun startSimklDeviceAuth() {
        scope.launch {
            _state.update { it.copy(simklLoading = true, simklError = null) }
            try {
                val code = simklClient.getDeviceCode()
                _state.update { it.copy(simklDeviceCode = code, simklLoading = false) }
                pollSimklDevice(code)
            } catch (e: Exception) {
                _state.update { it.copy(simklLoading = false, simklError = com.torve.presentation.error.UserFacingError.INTEGRATION_CONNECT_FAILED.defaultMessage()) }
            }
        }
    }

    private fun pollSimklDevice(code: com.torve.data.simkl.SimklDeviceCode) {
        scope.launch {
            _state.update { it.copy(isPollingSimkl = true) }
            val maxAttempts = code.expiresIn / code.interval
            for (i in 0 until maxAttempts) {
                delay(code.interval * 1000L)
                val tokens = simklClient.pollDeviceToken(code.userCode)
                if (tokens != null) {
                    integrationSecretStore.put(IntegrationSecretKey.SIMKL_ACCESS_TOKEN, tokens.accessToken)
                    prefsRepo.remove(KEY_SIMKL_ACCESS_TOKEN)
                    _state.update {
                        it.copy(
                            simklAccessToken = tokens.accessToken,
                            simklConnected = true,
                            simklDeviceCode = null,
                            isPollingSimkl = false,
                        )
                    }
                    // Sync to backend
                    runCatching {
                        onIntegrationSaved?.invoke(
                            "SIMKL_ACCESS_TOKEN",
                            mapOf("access_token" to tokens.accessToken),
                            "Simkl",
                            emptyMap(),
                        )
                    }
                    // Verify by fetching user
                    ensureSimklSessionReady()
                    simklSyncService?.sync(force = true)
                    return@launch
                }
            }
            _state.update { it.copy(isPollingSimkl = false, simklError = com.torve.presentation.error.UserFacingError.INTEGRATION_AUTH_TIMEOUT.defaultMessage()) }
        }
    }

    // -------------------------------------------------------------------------
    // Seerr household request gateway
    // -------------------------------------------------------------------------

    fun setSeerrServerUrl(url: String) {
        _state.update { it.copy(seerrServerUrl = url, seerrStatusMessage = null) }
    }

    fun saveJellyfinServer(serverUrl: String, name: String, apiKey: String) {
        val url = com.torve.data.integrations.normalizeLibraryServerUrl(serverUrl)
        val token = apiKey.trim()
        if (url == null || token.isEmpty()) {
            _state.update { it.copy(jellyfinServerError = "Enter a Jellyfin server URL and API key.") }
            return
        }
        updateJellyfinServers("Couldn’t connect to this Jellyfin server. Check the URL and API key.") {
            check(withTimeoutOrNull(12_000L) { it.saveServer(url, name, token) } != null)
        }
    }

    fun removeJellyfinServer(serverUrl: String) {
        updateJellyfinServers("Couldn’t remove this Jellyfin server.") { it.removeServer(serverUrl) }
    }

    private fun updateJellyfinServers(
        errorMessage: String,
        change: suspend (com.torve.data.integrations.JellyfinLibraryOverlayService) -> Unit,
    ) {
        val owner = userIdProvider.currentDataUserIdOrNull() ?: return
        val service = jellyfinService ?: return
        if (_state.value.jellyfinBusy || _state.value.personalDataUserId != owner) return
        _state.update { it.copy(jellyfinBusy = true, jellyfinServerError = null) }
        scope.launch(com.torve.data.auth.PersonalDataScope(userIdProvider.currentUserId(), userIdProvider.currentProfileId())) {
            try {
                change(service)
                val servers = service.servers()
                userIdProvider.checkPersonalScope()
                _state.update { it.copy(jellyfinServers = servers, jellyfinServerRevision = it.jellyfinServerRevision + 1) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (owner == userIdProvider.currentDataUserIdOrNull()) _state.update { it.copy(jellyfinServerError = errorMessage) }
            } finally {
                if (owner == userIdProvider.currentDataUserIdOrNull()) _state.update { it.copy(jellyfinBusy = false) }
            }
        }
    }

    fun connectEmby(serverUrl: String, username: String, password: String, name: String) {
        val library = embyLibrary ?: return
        updateEmbyConnection(library, "Connected to Emby.") {
            check(withTimeoutOrNull(12_000L) { library.connect(serverUrl, username, password, name) } != null)
        }
    }

    fun disconnectEmby(serverUrl: String) {
        val library = embyLibrary ?: return
        updateEmbyConnection(library, "Emby server removed.") { library.disconnect(serverUrl) }
    }

    private fun updateEmbyConnection(
        library: com.torve.data.integrations.EmbyLibrary,
        message: String,
        change: suspend () -> Unit,
    ) {
        val owner = userIdProvider.currentDataUserIdOrNull() ?: return
        if (_state.value.embyBusy || _state.value.personalDataUserId != owner) return
        _state.update { it.copy(embyBusy = true, embyStatusMessage = null) }
        scope.launch(com.torve.data.auth.PersonalDataScope(userIdProvider.currentUserId(), userIdProvider.currentProfileId())) {
            try {
                change()
                val servers = library.servers()
                userIdProvider.checkPersonalScope()
                _state.update {
                    it.copy(embyServers = servers, embyStatusMessage = message, embyConnectionRevision = it.embyConnectionRevision + 1)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (owner == userIdProvider.currentDataUserIdOrNull()) _state.update {
                    it.copy(embyStatusMessage = "Couldn’t update Emby. Check the server URL and your account access.")
                }
            } finally {
                if (owner == userIdProvider.currentDataUserIdOrNull()) _state.update { it.copy(embyBusy = false) }
            }
        }
    }

    fun updateSeerrRequestSite(url: String, add: Boolean) {
        changeSeerrRequestSite(url, add, null)
    }

    fun saveSeerrRequestSite(url: String, name: String) {
        changeSeerrRequestSite(url, true, name.trim().take(80))
    }

    fun setSeerrRequestSiteLink(url: String, link: SeerrServerLink?) {
        val site = normalizeSeerrRequestSite(url) ?: return
        val owner = userIdProvider.currentDataUserIdOrNull() ?: return
        scope.launch(com.torve.data.auth.PersonalDataScope(userIdProvider.currentUserId(), userIdProvider.currentProfileId())) {
            seerrRequestSitesLock.withLock {
                userIdProvider.checkPersonalScope()
                if (_state.value.personalDataUserId != owner || site !in prefsRepo.readSeerrRequestSites()) return@withLock
                val settings = _state.value
                val choice = link?.let { requested -> settings.seerrServerChoices.find { it.link == requested } ?: return@withLock }
                householdSync?.setSeerrSiteLink(site, choice?.synced(settings.seerrRequestSiteNames[site]))
                userIdProvider.checkPersonalScope()
                val updated = prefsRepo.readSeerrRequestSiteLinks()
                _state.update { it.copy(seerrRequestSiteLinks = updated) }
            }
        }
    }

    private fun changeSeerrRequestSite(url: String, add: Boolean, name: String?) {
        val site = normalizeSeerrRequestSite(url) ?: return
        val owner = userIdProvider.currentDataUserId()
        scope.launch(com.torve.data.auth.PersonalDataScope(userIdProvider.currentUserId(), userIdProvider.currentProfileId())) {
            seerrRequestSitesLock.withLock {
                val existing = prefsRepo.readSeerrRequestSites()
                val updated = if (add) (existing + site).distinct() else existing - site
                val names = prefsRepo.readSeerrRequestSiteNames()
                val updatedNames = when {
                    !add || name == "" -> names - site
                    name != null -> names + (site to name)
                    else -> names
                }
                if (updated != existing) prefsRepo.setString(KEY_SEERR_REQUEST_SITE_URLS, jsonParser.encodeToString(updated))
                if (updatedNames != names) prefsRepo.setString(SEERR_REQUEST_SITE_NAMES_KEY, jsonParser.encodeToString(updatedNames))
                if (!add) householdSync?.setSeerrSiteLink(site, null)
                val updatedLinks = prefsRepo.readSeerrRequestSiteLinks()
                if (owner == userIdProvider.currentDataUserId()) {
                    _state.update { it.copy(seerrRequestSiteUrls = updated, seerrRequestSiteNames = updatedNames, seerrRequestSiteLinks = updatedLinks) }
                    settingsRefreshNotifier.notifyRefresh(Clock.System.now().toEpochMilliseconds())
                }
            }
        }
    }

    /** UI input only. The key is persisted only when Save and test is pressed. */
    fun updateSeerrApiKeyInput(apiKey: String) {
        _state.update { it.copy(seerrApiKey = apiKey, seerrStatusMessage = null) }
    }

    fun saveAndTestSeerrConnection(
        storageMode: com.torve.domain.integrations.IntegrationStorageMode =
            com.torve.domain.integrations.IntegrationStorageMode.DEVICE_ONLY,
    ) {
        if (_state.value.seerrLoading) return
        val service = mediaLifecycleService ?: run {
            _state.update { it.copy(seerrStatusMessage = "Seerr integration is unavailable in this build") }
            return
        }
        val url = _state.value.seerrServerUrl.trim()
        val apiKey = _state.value.seerrApiKey.trim()
        if (url.isBlank() || apiKey.isBlank()) {
            _state.update { it.copy(seerrStatusMessage = "Enter the Seerr URL and API key") }
            return
        }
        _state.update { it.copy(seerrLoading = true, seerrStatusMessage = null) }
        scope.launch {
            val savedUrl = prefsRepo.getString(KEY_SEERR_SERVER_URL).orEmpty()
            val savedApiKey = integrationSecretStore.get(IntegrationSecretKey.SEERR_API_KEY).orEmpty()
            val hadWorkingConfiguration = savedUrl.isNotBlank() && savedApiKey.isNotBlank()
            val ok = service.testConnection(url, apiKey)
            var accountSynced = storageMode != com.torve.domain.integrations.IntegrationStorageMode.ACCOUNT
            if (ok) {
                val normalizedUrl = url.trimEnd('/')
                prefsRepo.setString(KEY_SEERR_SERVER_URL, normalizedUrl)
                integrationSecretStore.put(IntegrationSecretKey.SEERR_API_KEY, apiKey)
                integrationSecretStore.setStorageMode(IntegrationSecretKey.SEERR_API_KEY, storageMode)
                if (storageMode == com.torve.domain.integrations.IntegrationStorageMode.ACCOUNT) {
                    accountSynced = runCatching {
                        onIntegrationSaved?.invoke(
                            "SEERR_API_KEY",
                            mapOf("api_key" to apiKey, "server_url" to normalizedUrl),
                            "Seerr",
                            mapOf("server_url" to normalizedUrl),
                        ) ?: false
                    }.getOrDefault(false)
                }
            }
            _state.update {
                it.copy(
                    seerrLoading = false,
                    seerrConnected = ok || hadWorkingConfiguration,
                    seerrServerUrl = when {
                        ok -> url.trimEnd('/')
                        hadWorkingConfiguration -> savedUrl
                        else -> it.seerrServerUrl
                    },
                    seerrApiKey = if (!ok && hadWorkingConfiguration) savedApiKey else it.seerrApiKey,
                    seerrStatusMessage = when {
                        ok && storageMode == com.torve.domain.integrations.IntegrationStorageMode.DEVICE_ONLY ->
                            "Connection successful; stored only on this device"
                        ok && accountSynced -> "Connection successful and synced with your account"
                        ok -> "Connection successful; account sync could not finish. Save and test again to retry."
                        hadWorkingConfiguration -> "Connection failed; existing configuration kept"
                        else -> "Connection failed"
                    },
                )
            }
        }
    }

    fun disconnectSeerr() {
        scope.launch {
            integrationSecretStore.remove(IntegrationSecretKey.SEERR_API_KEY)
            prefsRepo.remove(KEY_SEERR_SERVER_URL)
            settingsRefreshNotifier.notifyRefresh(Clock.System.now().toEpochMilliseconds())
        }
        _state.update {
            it.copy(
                seerrServerUrl = "",
                seerrApiKey = "",
                seerrConnected = false,
                seerrLoading = false,
                seerrStatusMessage = null,
            )
        }
    }

    private suspend fun ensureSimklSessionReady(): Boolean {
        val now = Clock.System.now().toEpochMilliseconds()
        if (simklValidationRunning) {
            torveVerboseLog { "[SimklInit] Validation skipped (already running)" }
            return _state.value.simklUser != null
        }
        if (now - simklLastValidatedAt < SIMKL_VALIDATION_COOLDOWN_MS && _state.value.simklUser != null) {
            torveVerboseLog { "[SimklInit] Validation skipped (cooldown active, already validated)" }
            return true
        }
        simklValidationRunning = true
        try {
            val token = _state.value.simklAccessToken.takeIf { it.isNotBlank() }
                ?: integrationSecretStore.get(IntegrationSecretKey.SIMKL_ACCESS_TOKEN).orEmpty()
            if (token.isBlank()) {
                _state.update {
                    it.copy(
                        simklAccessToken = "",
                        simklConnected = false,
                        simklUser = null,
                        simklError = null,
                    )
                }
                return false
            }
            val user = simklClient.getUser(token)
            simklLastValidatedAt = now
            _state.update {
                it.copy(
                    simklAccessToken = token,
                    simklConnected = true,
                    simklUser = user,
                    simklError = null,
                )
            }
            torveVerboseLog { "[SimklInit] Validation success" }
            return true
        } catch (e: Exception) {
            _state.update {
                it.copy(
                    simklConnected = it.simklAccessToken.isNotBlank(),
                    simklUser = null,
                    simklError = com.torve.presentation.error.UserFacingError.INTEGRATION_CONNECT_FAILED.defaultMessage(),
                )
            }
            torveVerboseLog { "[SimklInit] Validation failed: ${e::class.simpleName} ${DiagnosticsRedactor.redact(e.message)}" }
            return false
        } finally {
            simklValidationRunning = false
        }
    }

    fun checkSimklConnection() {
        if (_state.value.simklLoading) return
        val person = userIdProvider.currentDataUserId()
        _state.update { it.copy(simklLoading = true, simklError = null) }
        scope.launch(com.torve.data.auth.PersonalDataScope(userIdProvider.currentUserId(), userIdProvider.currentProfileId())) {
            try {
                if (ensureSimklSessionReady() && person == userIdProvider.currentDataUserId()) simklSyncService?.sync(force = true)
            } finally {
                if (person == userIdProvider.currentDataUserId()) _state.update { it.copy(simklLoading = false) }
            }
        }
    }

    fun disconnectSimkl() {
        scope.launch {
            integrationSecretStore.remove(IntegrationSecretKey.SIMKL_ACCESS_TOKEN)
            prefsRepo.remove(KEY_SIMKL_ACCESS_TOKEN)
            prefsRepo.remove(com.torve.data.simkl.SimklSyncService.CACHE_KEY)
            integrationSecretStore.remove(IntegrationSecretKey.SIMKL_ACCESS_TOKEN, "library_sync_owner")
            settingsRefreshNotifier.notifyRefresh(Clock.System.now().toEpochMilliseconds())
        }
        _state.update {
            it.copy(
                simklAccessToken = "",
                simklConnected = false,
                simklUser = null,
                simklDeviceCode = null,
                isPollingSimkl = false,
                simklError = null,
            )
        }
    }

    // -------------------------------------------------------------------------
    // Stream Quality & Size Restrictions
    // -------------------------------------------------------------------------

    fun applyPlaybackPreset(preset: com.torve.domain.model.PlaybackPreset) {
        val current = buildStreamPreferences()
        if (preset == com.torve.domain.model.PlaybackPreset.CUSTOM || !preset.isAvailable(current)) return
        val selected = preset.apply(current)
        _state.update { it.copy(
            maxQuality = selected.maxQuality, minQuality = selected.minQuality,
            maxFileSizeMb = selected.maxFileSizeBytes?.div(1024L * 1024L)?.toInt(),
            minSourceSizePerHourMb = (selected.minSourceSizePerHourBytes / (1024L * 1024L)).toInt(),
            cachedOnly = selected.cachedOnly, codecPreference = selected.codecPreference,
            hdrMode = selected.hdrMode, autoSourceMode = selected.autoSourceMode,
            allow4kAuto = selected.allow4kAuto, preferCompatibleCodecs = selected.preferCompatibleCodecs,
            sourceLanguageMatchMode = selected.sourceLanguageMatchMode,
            unknownSourceSizePolicy = selected.unknownSourceSizePolicy,
            unknownSourceLanguagePolicy = selected.unknownSourceLanguagePolicy,
            sourceFallbackPolicy = selected.sourceFallbackPolicy,
        ) }
        scope.launch {
            val values = mapOf(
                KEY_MAX_QUALITY to selected.maxQuality.name, KEY_MIN_QUALITY to selected.minQuality.name,
                KEY_MIN_SOURCE_SIZE_PER_HOUR_MB to (selected.minSourceSizePerHourBytes / (1024L * 1024L)).toString(),
                KEY_CACHED_ONLY to selected.cachedOnly.toString(), KEY_CODEC_PREFERENCE to selected.codecPreference.name,
                KEY_HDR_MODE to selected.hdrMode.name, KEY_AUTO_SOURCE_MODE to selected.autoSourceMode.name,
                KEY_ALLOW_4K_AUTO to selected.allow4kAuto.toString(),
                KEY_PREFER_COMPATIBLE_CODECS to selected.preferCompatibleCodecs.toString(),
                KEY_SOURCE_LANGUAGE_MATCH_MODE to selected.sourceLanguageMatchMode.name,
                KEY_UNKNOWN_SOURCE_SIZE_POLICY to selected.unknownSourceSizePolicy.name,
                KEY_UNKNOWN_SOURCE_LANGUAGE_POLICY to selected.unknownSourceLanguagePolicy.name,
                KEY_SOURCE_FALLBACK_POLICY to selected.sourceFallbackPolicy.name,
            )
            values.forEach { (key, value) -> prefsRepo.setString(key, value) }
            prefsRepo.remove(KEY_MAX_FILE_SIZE_MB)
        }
    }

    fun setMaxQuality(quality: StreamQuality) {
        _state.update { it.copy(maxQuality = quality) }
        scope.launch { prefsRepo.setString(KEY_MAX_QUALITY, quality.name) }
    }

    fun setMinQuality(quality: StreamQuality) {
        _state.update { it.copy(minQuality = quality) }
        scope.launch { prefsRepo.setString(KEY_MIN_QUALITY, quality.name) }
    }

    fun setMaxFileSizeMb(sizeMb: Int?) {
        _state.update { it.copy(maxFileSizeMb = sizeMb) }
        scope.launch {
            if (sizeMb != null) {
                prefsRepo.setString(KEY_MAX_FILE_SIZE_MB, sizeMb.toString())
            } else {
                prefsRepo.remove(KEY_MAX_FILE_SIZE_MB)
            }
        }
    }

    fun setHideWatched(enabled: Boolean) {
        _state.update { it.copy(hideWatched = enabled) }
        scope.launch {
            prefsRepo.setString(KEY_HIDE_WATCHED, enabled.toString())
            settingsRefreshNotifier.notifyRefresh(kotlinx.datetime.Clock.System.now().toEpochMilliseconds())
        }
    }

    fun setExcludeSeasonPacks(enabled: Boolean) {
        _state.update { it.copy(excludeSeasonPacks = enabled) }
        scope.launch {
            prefsRepo.setString(KEY_EXCLUDE_SEASON_PACKS, enabled.toString())
            settingsRefreshNotifier.notifyRefresh(kotlinx.datetime.Clock.System.now().toEpochMilliseconds())
        }
    }

    fun setMatchFrameRate(enabled: Boolean) {
        _state.update { it.copy(matchFrameRate = enabled) }
        scope.launch {
            prefsRepo.setString(KEY_MATCH_FRAME_RATE, enabled.toString())
            settingsRefreshNotifier.notifyRefresh(kotlinx.datetime.Clock.System.now().toEpochMilliseconds())
        }
    }

    fun setKeepSubtitlesAboveControls(enabled: Boolean) {
        _state.update { it.copy(keepSubtitlesAboveControls = enabled) }
        scope.launch {
            prefsRepo.setString(KEY_KEEP_SUBTITLES_ABOVE_CONTROLS, enabled.toString())
            settingsRefreshNotifier.notifyRefresh(kotlinx.datetime.Clock.System.now().toEpochMilliseconds())
        }
    }

    fun setCachedOnly(enabled: Boolean) {
        _state.update { it.copy(cachedOnly = enabled) }
        scope.launch { prefsRepo.setString(KEY_CACHED_ONLY, enabled.toString()) }
    }

    fun setHdrEnabled(enabled: Boolean) {
        _state.update { it.copy(hdrEnabled = enabled) }
        scope.launch { prefsRepo.setString(KEY_HDR_ENABLED, enabled.toString()) }
    }

    fun setWatchNowQuality(preferred: Int, torrent: Int, minMb: Int, maxMb: Int) {
        val rules = com.torve.domain.model.WatchNowQuality(preferred, torrent, minMb, maxMb)
        val owner = userIdProvider.currentDataUserIdOrNull() ?: return
        if (!rules.valid || _state.value.personalDataUserId != owner) return
        _state.update { it.copy(watchNowQuality = rules) }
        scope.launch(com.torve.data.auth.PersonalDataScope(userIdProvider.currentUserId(), userIdProvider.currentProfileId())) {
            if (owner == userIdProvider.currentDataUserIdOrNull() && _state.value.watchNowQuality == rules) {
                prefsRepo.setString(KEY_WATCH_NOW_QUALITY, rules.encoded())
            }
        }
    }

    fun setAutoPlayEnabled(enabled: Boolean) {
        _state.update { it.copy(autoPlayEnabled = enabled) }
        scope.launch { prefsRepo.setString(KEY_AUTO_PLAY_ENABLED, enabled.toString()) }
    }

    fun setCodecPreference(pref: CodecPreference) {
        _state.update { it.copy(codecPreference = pref) }
        scope.launch { prefsRepo.setString(KEY_CODEC_PREFERENCE, pref.name) }
    }

    fun setHdrMode(mode: HdrMode) {
        _state.update { it.copy(hdrMode = mode) }
        scope.launch { prefsRepo.setString(KEY_HDR_MODE, mode.name) }
    }

    fun setAutoPlayNextEpisodeEnabled(enabled: Boolean) {
        setNextEpisodeMode(if (enabled) NextEpisodeMode.AT_END else NextEpisodeMode.OFF)
    }

    fun setNextEpisodeMode(mode: NextEpisodeMode) {
        _state.update {
            it.copy(nextEpisodeMode = mode, autoPlayNextEpisodeEnabled = mode != NextEpisodeMode.OFF)
        }
        scope.launch {
            prefsRepo.setString(KEY_NEXT_EPISODE_MODE, mode.name)
            prefsRepo.setString(KEY_AUTO_PLAY_NEXT_EPISODE, (mode != NextEpisodeMode.OFF).toString())
        }
    }

    fun setSkipIntroMode(mode: SegmentActionMode) {
        _state.update { it.copy(skipIntroMode = mode) }
        scope.launch { prefsRepo.setString(KEY_SKIP_INTRO_MODE, mode.name) }
    }

    fun setSkipRecapMode(mode: SegmentActionMode) {
        _state.update { it.copy(skipRecapMode = mode) }
        scope.launch { prefsRepo.setString(KEY_SKIP_RECAP_MODE, mode.name) }
    }

    fun setPlayNextDuringCreditsMode(mode: SegmentActionMode) {
        _state.update { it.copy(playNextDuringCreditsMode = mode) }
        scope.launch { prefsRepo.setString(KEY_PLAY_NEXT_CREDITS_MODE, mode.name) }
    }

    fun setProtectPostCreditScenes(enabled: Boolean) {
        _state.update { it.copy(protectPostCreditScenes = enabled) }
        scope.launch { prefsRepo.setString(KEY_PROTECT_POST_CREDIT, enabled.toString()) }
    }

    fun setSmartSegmentDetectionEnabled(enabled: Boolean) {
        _state.update { it.copy(smartSegmentDetectionEnabled = enabled) }
        scope.launch { prefsRepo.setString(KEY_SMART_SEGMENT_DETECTION, enabled.toString()) }
    }

    fun setNextEpisodePreparationMode(mode: NextEpisodePreparationMode) {
        _state.update { it.copy(nextEpisodePreparationMode = mode) }
        scope.launch { prefsRepo.setString(KEY_NEXT_EPISODE_PREPARATION_MODE, mode.name) }
    }

    fun setNextEpisodePreloadBufferSeconds(seconds: Int) {
        val sanitized = seconds.coerceIn(0, 120)
        _state.update { it.copy(nextEpisodePreloadBufferSeconds = sanitized) }
        scope.launch { prefsRepo.setString(KEY_NEXT_EPISODE_PRELOAD_BUFFER_SECONDS, sanitized.toString()) }
    }

    fun setNextEpisodePreloadMaxMb(sizeMb: Int) {
        val sanitized = sizeMb.coerceIn(16, 1024)
        _state.update { it.copy(nextEpisodePreloadMaxMb = sanitized) }
        scope.launch { prefsRepo.setString(KEY_NEXT_EPISODE_PRELOAD_MAX_MB, sanitized.toString()) }
    }

    fun setNextEpisodePreloadWifiOnly(enabled: Boolean) {
        _state.update { it.copy(nextEpisodePreloadWifiOnly = enabled) }
        scope.launch { prefsRepo.setString(KEY_NEXT_EPISODE_PRELOAD_WIFI_ONLY, enabled.toString()) }
    }

    fun setSourceLanguageMatchMode(mode: SourceLanguageMatchMode) {
        _state.update { it.copy(sourceLanguageMatchMode = mode) }
        scope.launch { prefsRepo.setString(KEY_SOURCE_LANGUAGE_MATCH_MODE, mode.name) }
    }

    fun setUnknownSourceSizePolicy(policy: UnknownSourceMetadataPolicy) {
        _state.update { it.copy(unknownSourceSizePolicy = policy) }
        scope.launch { prefsRepo.setString(KEY_UNKNOWN_SOURCE_SIZE_POLICY, policy.name) }
    }

    fun setUnknownSourceLanguagePolicy(policy: UnknownSourceMetadataPolicy) {
        _state.update { it.copy(unknownSourceLanguagePolicy = policy) }
        scope.launch { prefsRepo.setString(KEY_UNKNOWN_SOURCE_LANGUAGE_POLICY, policy.name) }
    }

    fun setSourceFallbackPolicy(policy: SourceFallbackPolicy) {
        _state.update { it.copy(sourceFallbackPolicy = policy) }
        scope.launch { prefsRepo.setString(KEY_SOURCE_FALLBACK_POLICY, policy.name) }
    }

    fun setAutoSourceMode(mode: AutoSourceMode) {
        _state.update { it.copy(autoSourceMode = mode) }
        scope.launch { prefsRepo.setString(KEY_AUTO_SOURCE_MODE, mode.name) }
    }

    fun setAllow4kAuto(enabled: Boolean) {
        _state.update { it.copy(allow4kAuto = enabled) }
        scope.launch { prefsRepo.setString(KEY_ALLOW_4K_AUTO, enabled.toString()) }
    }

    fun setPreferCompatibleCodecs(enabled: Boolean) {
        _state.update { it.copy(preferCompatibleCodecs = enabled) }
        scope.launch { prefsRepo.setString(KEY_PREFER_COMPATIBLE_CODECS, enabled.toString()) }
    }

    fun setTvTransportSkipEnabled(enabled: Boolean) {
        _state.update { it.copy(tvTransportSkipEnabled = enabled) }
        scope.launch { prefsRepo.setString(KEY_TV_TRANSPORT_SKIP_ENABLED, enabled.toString()) }
    }

    fun setTvProgressiveSkipEnabled(enabled: Boolean) {
        _state.update { it.copy(tvProgressiveSkipEnabled = enabled) }
        scope.launch { prefsRepo.setString(KEY_TV_PROGRESSIVE_SKIP_ENABLED, enabled.toString()) }
    }

    fun setTvSkipResetWindowMs(windowMs: Int) {
        val sanitized = windowMs.coerceIn(600, 4_000)
        _state.update { it.copy(tvSkipResetWindowMs = sanitized) }
        scope.launch { prefsRepo.setString(KEY_TV_SKIP_RESET_WINDOW_MS, sanitized.toString()) }
    }

    fun setTvExplicitTimelineScrubEnabled(enabled: Boolean) {
        _state.update { it.copy(tvExplicitTimelineScrubEnabled = enabled) }
        scope.launch { prefsRepo.setString(KEY_TV_EXPLICIT_TIMELINE_SCRUB_ENABLED, enabled.toString()) }
    }

    fun setSeekStepSeconds(seconds: Int) {
        val sanitized = seconds.coerceIn(5, 60)
        _state.update { it.copy(seekStepSeconds = sanitized) }
        scope.launch { prefsRepo.setString(KEY_SEEK_STEP_SECONDS, sanitized.toString()) }
    }

    fun setSubtitlesEnabledByDefault(enabled: Boolean) {
        _state.update { it.copy(subtitlesEnabledByDefault = enabled) }
        scope.launch { prefsRepo.setString(KEY_SUBTITLES_ENABLED_DEFAULT, enabled.toString()) }
    }

    fun setPreferredSubtitleLanguage(language: String) {
        _state.update { it.copy(preferredSubtitleLanguage = language) }
        scope.launch { prefsRepo.setString(KEY_PREFERRED_SUBTITLE_LANGUAGE, language) }
    }

    fun setPreferredAudioLanguage(language: String) {
        _state.update { it.copy(preferredAudioLanguage = language) }
        scope.launch { prefsRepo.setString(KEY_PREFERRED_AUDIO_LANGUAGE, language) }
    }

    fun setAllowSubtitleLanguageFallback(enabled: Boolean) {
        _state.update { it.copy(allowSubtitleLanguageFallback = enabled) }
        scope.launch { prefsRepo.setString(KEY_ALLOW_SUBTITLE_LANGUAGE_FALLBACK, enabled.toString()) }
    }

    fun setRememberVolume(enabled: Boolean) {
        _state.update { it.copy(rememberVolume = enabled) }
        scope.launch { prefsRepo.setString(KEY_REMEMBER_VOLUME, enabled.toString()) }
    }

    fun setLastVolume(volume: Int) {
        val sanitized = volume.coerceIn(0, 100)
        _state.update { it.copy(lastVolume = sanitized) }
        scope.launch { prefsRepo.setString(KEY_LAST_VOLUME, sanitized.toString()) }
    }

    fun updateDesktopPlaybackHotkeys(hotkeys: DesktopPlaybackHotkeys) {
        val sanitized = hotkeys.sanitized()
        _state.update { it.copy(desktopPlaybackHotkeys = sanitized) }
        scope.launch { prefsRepo.setString(KEY_DESKTOP_PLAYBACK_HOTKEYS, jsonParser.encodeToString(sanitized)) }
    }

    fun setMovieDownloadPath(path: String) {
        val sanitized = path.trim()
        _state.update { it.copy(movieDownloadPath = sanitized) }
        scope.launch { prefsRepo.setString(KEY_MOVIE_DOWNLOAD_PATH, sanitized) }
    }

    fun setRecordingDownloadPath(path: String) {
        val sanitized = path.trim()
        _state.update { it.copy(recordingDownloadPath = sanitized) }
        scope.launch { prefsRepo.setString(KEY_RECORDING_DOWNLOAD_PATH, sanitized) }
    }

    fun setShowDownloadPath(path: String) {
        val sanitized = path.trim()
        _state.update { it.copy(showDownloadPath = sanitized) }
        scope.launch { prefsRepo.setString(KEY_SHOW_DOWNLOAD_PATH, sanitized) }
    }

    fun setAdultDownloadPath(path: String) {
        val sanitized = path.trim()
        _state.update { it.copy(adultDownloadPath = sanitized) }
        scope.launch { prefsRepo.setString(KEY_ADULT_DOWNLOAD_PATH, sanitized) }
    }

    fun setSportsDownloadPath(path: String) {
        val sanitized = path.trim()
        _state.update { it.copy(sportsDownloadPath = sanitized) }
        scope.launch { prefsRepo.setString(KEY_SPORTS_DOWNLOAD_PATH, sanitized) }
    }

    fun setDownloadScanFoldersText(text: String) {
        val folders = text.lines()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
        setDownloadScanFolders(folders)
    }

    fun setDownloadScanFolders(folders: List<String>) {
        val clean = folders.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        _state.update { it.copy(downloadScanFolders = clean) }
        scope.launch {
            prefsRepo.setString(KEY_DOWNLOAD_SCAN_FOLDERS, jsonParser.encodeToString(clean))
        }
    }

    fun addDownloadScanFolder(path: String) {
        val trimmed = path.trim()
        if (trimmed.isBlank()) return
        val current = _state.value.downloadScanFolders
        if (trimmed in current) return
        setDownloadScanFolders(current + trimmed)
    }

    fun removeDownloadScanFolder(path: String) {
        setDownloadScanFolders(_state.value.downloadScanFolders - path)
    }

    fun buildStreamPreferences(): StreamPreferences {
        val s = _state.value
        // Network-aware: cap quality on cellular
        val effectiveMaxQuality = networkMonitor.recommendedMaxQuality(s.maxQuality)
        val preferences = StreamPreferences(
            watchNowQuality = s.watchNowQuality,
            preferredQuality = effectiveMaxQuality,
            maxQuality = effectiveMaxQuality,
            minQuality = s.minQuality,
            hdrEnabled = s.hdrEnabled,
            excludeSeasonPacks = s.excludeSeasonPacks,
            cachedOnly = s.cachedOnly,
            maxFileSizeBytes = s.maxFileSizeMb?.let { it.toLong() * 1024 * 1024 },
            minSourceSizePerHourBytes = s.minSourceSizePerHourMb.toLong() * 1024L * 1024L,
            autoPlayEnabled = s.autoPlayEnabled,
            autoPlayNextEpisodeEnabled = s.autoPlayNextEpisodeEnabled,
            preferredAudioLanguages = s.preferredAudioLanguage
                .split(',', ';')
                .map(String::trim)
                .filter(String::isNotBlank),
            sourceLanguageMatchMode = s.sourceLanguageMatchMode,
            unknownSourceSizePolicy = s.unknownSourceSizePolicy,
            unknownSourceLanguagePolicy = s.unknownSourceLanguagePolicy,
            sourceFallbackPolicy = s.sourceFallbackPolicy,
            nextEpisodeMode = s.nextEpisodeMode,
            nextEpisodePreparationMode = s.nextEpisodePreparationMode,
            nextEpisodePreloadBufferSeconds = s.nextEpisodePreloadBufferSeconds,
            nextEpisodePreloadMaxBytes = s.nextEpisodePreloadMaxMb.toLong() * 1024L * 1024L,
            nextEpisodePreloadWifiOnly = s.nextEpisodePreloadWifiOnly,
            codecPreference = s.codecPreference,
            hdrMode = s.hdrMode,
            autoSourceMode = s.autoSourceMode,
            allow4kAuto = s.allow4kAuto,
            preferCompatibleCodecs = s.preferCompatibleCodecs,
        )
        return com.torve.domain.player.PlaybackLanguagePolicy.sourcePreferences(preferences,
            s.preferredAudioLanguage, s.appLanguage.code, s.allowSubtitleLanguageFallback)
    }

    fun getCurrentNetworkType(): com.torve.platform.NetworkType {
        return networkMonitor.currentNetworkType()
    }

    // -------------------------------------------------------------------------
    // Getters for other ViewModels
    // -------------------------------------------------------------------------

    fun getDebridProvider(): DebridServiceType = _state.value.debridProvider
    fun getDebridApiKey(): String =
        _state.value.connectedDebridProviders[_state.value.debridProvider].orEmpty()
    fun isDebridConnected(): Boolean = _state.value.debridConnected
    fun getTraktAccessToken(): String = _state.value.traktAccessToken
    fun isTraktConnected(): Boolean = _state.value.traktConnected

    fun getDebridAccounts(): Map<DebridServiceType, String> {
        return _state.value.connectedDebridProviders.filterValues { it.isNotBlank() }
    }

    fun setMinSourceSizePerHourMb(sizeMb: Int) {
        val sanitized = sizeMb.coerceIn(0, 64 * 1024)
        _state.update { it.copy(minSourceSizePerHourMb = sanitized) }
        scope.launch { prefsRepo.setString(KEY_MIN_SOURCE_SIZE_PER_HOUR_MB, sanitized.toString()) }
    }

    // -------------------------------------------------------------------------
    // Kodi
    // -------------------------------------------------------------------------

    fun addKodiHost(name: String, ip: String, port: Int) {
        val host = KodiHost(name = name, ip = ip, port = port)
        val updated = _state.value.kodiHosts + host
        _state.update { it.copy(kodiHosts = updated) }
        saveKodiHosts(updated)
    }

    fun removeKodiHost(host: KodiHost) {
        val updated = _state.value.kodiHosts.filter { it != host }
        _state.update { it.copy(kodiHosts = updated) }
        saveKodiHosts(updated)
    }

    fun testKodiHost(host: KodiHost) {
        scope.launch {
            val key = "${host.ip}:${host.port}"
            _state.update { it.copy(kodiTestResult = it.kodiTestResult + (key to null)) }
            val result = kodiClient.ping(host)
            _state.update { it.copy(kodiTestResult = it.kodiTestResult + (key to result)) }
        }
    }

    private fun saveKodiHosts(hosts: List<KodiHost>) {
        scope.launch {
            val json = Json.encodeToString(hosts.map { KodiHostJson(it.name, it.ip, it.port) })
            prefsRepo.setString(KEY_KODI_HOSTS, json)
        }
    }

    // -------------------------------------------------------------------------
    // Theme & Language
    // -------------------------------------------------------------------------

    fun setThemeMode(mode: ThemeMode) {
        _state.update { it.copy(themeMode = mode) }
        val owner = userIdProvider.currentDataUserId()
        scope.launch(com.torve.data.auth.PersonalDataScope(userIdProvider.currentUserId(), userIdProvider.currentProfileId())) {
            prefsRepo.setString(KEY_THEME_MODE, mode.name)
            if (owner == userIdProvider.currentDataUserId()) settingsRefreshNotifier.notifyRefresh(Clock.System.now().toEpochMilliseconds())
        }
    }

    fun setShowRemainingEpisodes(enabled: Boolean) {
        _state.update { it.copy(showRemainingEpisodes = enabled) }
        val owner = userIdProvider.currentDataUserId()
        scope.launch(com.torve.data.auth.PersonalDataScope(userIdProvider.currentUserId(), userIdProvider.currentProfileId())) {
            prefsRepo.setString(KEY_SHOW_REMAINING_EPISODES, enabled.toString())
            if (owner == userIdProvider.currentDataUserId()) settingsRefreshNotifier.notifyRefresh(Clock.System.now().toEpochMilliseconds())
        }
    }

    fun setRailSpacingDp(points: Int) {
        val value = points.coerceIn(0, 64)
        _state.update { it.copy(railSpacingDp = value) }
        scope.launch(com.torve.data.auth.PersonalDataScope(userIdProvider.currentUserId(), userIdProvider.currentProfileId())) {
            prefsRepo.setString(KEY_RAIL_SPACING_DP, value.toString())
        }
    }

    fun resetRailSpacing() {
        _state.update { it.copy(railSpacingDp = null) }
        scope.launch(com.torve.data.auth.PersonalDataScope(userIdProvider.currentUserId(), userIdProvider.currentProfileId())) {
            prefsRepo.remove(KEY_RAIL_SPACING_DP)
        }
    }

    fun setAppLanguage(language: AppLanguage) {
        _state.update { it.copy(appLanguage = language) }
        onLanguageChanged?.invoke(language)
        scope.launch { prefsRepo.setString(KEY_APP_LANGUAGE, language.name) }
    }

    /**
     * Desktop-only toggle: pick whether desktop's home layout follows the
     * mobile-shared keys or its own private keys. Mobile UI never offers this
     * control; the pref is harmless when left at its default on mobile.
     *
     * After persist, fires [SettingsRefreshNotifier] so HomeViewModel reloads
     * its section configs from the new key.
     */
    /**
     * Desktop-only toggle. Off by default — when enabled, the desktop's
     * LAN library server starts on localhost (binding to a real LAN
     * address is a future explicit toggle, not this one). The
     * [SettingsRefreshNotifier] fires so the lifecycle coordinator can
     * react.
     */
    fun setLanServingEnabled(enabled: Boolean) {
        _state.update { it.copy(lanServingEnabled = enabled) }
        scope.launch {
            prefsRepo.setString(KEY_LAN_SERVING_ENABLED, enabled.toString())
            settingsRefreshNotifier.notifyRefresh(kotlinx.datetime.Clock.System.now().toEpochMilliseconds())
        }
    }

    /**
     * Desktop-only: switch the LAN server's bind interface. `true` →
     * bind to the wildcard address so peer devices on the same LAN can
     * pull the manifest and stream; `false` → loopback only.
     */
    fun setLanServingBindToLan(bindToLan: Boolean) {
        _state.update { it.copy(lanServingBindToLan = bindToLan) }
        scope.launch {
            prefsRepo.setString(KEY_LAN_SERVING_BIND, if (bindToLan) "lan" else "loopback")
            settingsRefreshNotifier.notifyRefresh(kotlinx.datetime.Clock.System.now().toEpochMilliseconds())
        }
    }

    /**
     * Mobile-only: gate LAN-stream playback on Wi-Fi. Default true so
     * accidental cellular streams don't burn data caps.
     */
    fun setLanPlaybackWifiOnly(wifiOnly: Boolean) {
        _state.update { it.copy(lanPlaybackWifiOnly = wifiOnly) }
        scope.launch {
            prefsRepo.setString(KEY_LAN_PLAYBACK_WIFI_ONLY, wifiOnly.toString())
            settingsRefreshNotifier.notifyRefresh(kotlinx.datetime.Clock.System.now().toEpochMilliseconds())
        }
    }

    fun setCatalogueHeroEnabled(mediaType: String, enabled: Boolean) {
        require(mediaType == "movie" || mediaType == "tv")
        val owner = userIdProvider.currentDataUserId()
        _state.update { if (mediaType == "movie") it.copy(moviesHeroEnabled = enabled) else it.copy(showsHeroEnabled = enabled) }
        scope.launch(com.torve.data.auth.PersonalDataScope(userIdProvider.currentUserId(), userIdProvider.currentProfileId())) {
            prefsRepo.setString(if (mediaType == "movie") KEY_MOVIES_HERO else KEY_SHOWS_HERO, enabled.toString())
            if (owner == userIdProvider.currentDataUserId()) settingsRefreshNotifier.notifyRefresh(Clock.System.now().toEpochMilliseconds())
        }
    }

    fun setHomeLayoutSource(source: String) {
        val normalized = if (source == "DESKTOP_OWN") "DESKTOP_OWN" else "SHARED_WITH_MOBILE"
        _state.update { it.copy(homeLayoutSource = normalized) }
        scope.launch {
            prefsRepo.setString(KEY_HOME_LAYOUT_SOURCE, normalized)
            settingsRefreshNotifier.notifyRefresh(kotlinx.datetime.Clock.System.now().toEpochMilliseconds())
        }
    }

    fun setDedupeResultsEnabled(enabled: Boolean) {
        _state.update { it.copy(dedupeResults = enabled) }
        scope.launch { prefsRepo.setString(KEY_DEDUPE_RESULTS, enabled.toString()) }
    }

    // -------------------------------------------------------------------------
    // Backup & Sync
    // -------------------------------------------------------------------------

    fun exportBackup(onResult: (String) -> Unit) {
        scope.launch {
            _state.update { it.copy(isSyncing = true, syncError = null, syncSuccess = null) }
            try {
                val jsonStr = syncRepo.exportToJson()
                val now = kotlinx.datetime.Clock.System.now().toEpochMilliseconds()
                prefsRepo.setString(KEY_LAST_SYNC_TIME, now.toString())
                _state.update { it.copy(isSyncing = false, lastSyncTime = now, syncSuccess = "Backup exported") }
                onResult(jsonStr)
                delay(3000)
                _state.update { it.copy(syncSuccess = null) }
            } catch (e: Exception) {
                _state.update { it.copy(isSyncing = false, syncError = e.message ?: "Export failed") }
                delay(3000)
                _state.update { it.copy(syncError = null) }
            }
        }
    }

    fun importBackup(jsonStr: String) {
        scope.launch {
            _state.update { it.copy(isSyncing = true, syncError = null, syncSuccess = null) }
            try {
                val result = syncRepo.importFromJson(jsonStr)
                val now = kotlinx.datetime.Clock.System.now().toEpochMilliseconds()
                prefsRepo.setString(KEY_LAST_SYNC_TIME, now.toString())
                val msg = buildString {
                    append("Imported: ")
                    val parts = mutableListOf<String>()
                    if (result.addonsImported > 0) parts += "${result.addonsImported} addons"
                    if (result.preferencesImported > 0) parts += "${result.preferencesImported} preferences"
                    if (result.progressImported > 0) parts += "${result.progressImported} progress entries"
                    if (result.playlistsImported > 0) parts += "${result.playlistsImported} playlists"
                    if (result.favoritesImported > 0) parts += "${result.favoritesImported} favorites"
                    if (parts.isEmpty()) append("no new data")
                    else append(parts.joinToString(", "))
                    if (result.conflicts > 0) append(" (${result.conflicts} kept local)")
                }
                _state.update { it.copy(isSyncing = false, lastSyncTime = now, syncSuccess = msg) }
                // Reload settings to pick up imported preferences
                loadSavedSettings()
                delay(5000)
                _state.update { it.copy(syncSuccess = null) }
            } catch (e: Exception) {
                _state.update { it.copy(isSyncing = false, syncError = e.message ?: "Import failed") }
                delay(3000)
                _state.update { it.copy(syncError = null) }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Clear Cache
    // -------------------------------------------------------------------------

    fun clearCache() {
        scope.launch {
            try {
                database.torveQueries.deleteAllMetadataCache()
                _state.update { it.copy(cacheCleared = true) }
                delay(2000)
                _state.update { it.copy(cacheCleared = false) }
            } catch (_: Exception) { }
        }
    }

    // -------------------------------------------------------------------------
    // Regex Patterns
    // -------------------------------------------------------------------------

    fun addRegexPattern(label: String = "", pattern: String = "") {
        val updated = _state.value.regexPatterns + StreamRulePatternValidator.sanitize(RegexPattern(label, pattern))
        _state.update { it.copy(regexPatterns = updated) }
        saveRegexPatterns(updated)
    }

    fun updateRegexPattern(index: Int, pattern: RegexPattern) {
        val updated = _state.value.regexPatterns.toMutableList().also {
            it[index] = StreamRulePatternValidator.sanitize(pattern)
        }
        _state.update { it.copy(regexPatterns = updated) }
        saveRegexPatterns(updated)
    }

    fun removeRegexPattern(index: Int) {
        val updated = _state.value.regexPatterns.toMutableList().also { it.removeAt(index) }
        _state.update { it.copy(regexPatterns = updated) }
        saveRegexPatterns(updated)
    }

    fun removeRegexPatternByValue(patternValue: String) {
        val updated = _state.value.regexPatterns.filter { it.pattern != patternValue }
        _state.update { it.copy(regexPatterns = updated) }
        saveRegexPatterns(updated)
    }

    fun toggleRegexPattern(index: Int) {
        val current = _state.value.regexPatterns[index]
        if (!StreamRulePatternValidator.canEnable(current.pattern)) {
            updateRegexPattern(index, current.copy(enabled = false))
            return
        }
        updateRegexPattern(index, current.copy(enabled = !current.enabled))
    }

    private fun saveRegexPatterns(patterns: List<RegexPattern>) {
        scope.launch {
            prefsRepo.setString(KEY_REGEX_PATTERNS, jsonParser.encodeToString(patterns))
        }
    }

    fun exportRegexPatternsJson(): String =
        StreamRulesJson.exportRegexPatterns(_state.value.regexPatterns)

    fun importRegexPatternsJson(jsonStr: String): StreamRulesImportResult<RegexPattern> {
        val result = StreamRulesJson.importRegexPatterns(jsonStr)
        val updated = mergeRegexPatterns(_state.value.regexPatterns, result.items)
        _state.update { it.copy(regexPatterns = updated) }
        saveRegexPatterns(updated)
        return result
    }

    // -------------------------------------------------------------------------
    // Stream Groups
    // -------------------------------------------------------------------------

    fun addStreamGroup(name: String = "", matchPattern: String = "", priority: Int = 99) {
        val updated = _state.value.streamGroups + StreamRulePatternValidator.sanitize(
            StreamGroup(name, matchPattern, priority),
        )
        _state.update { it.copy(streamGroups = updated) }
        saveStreamGroups(updated)
    }

    fun updateStreamGroup(index: Int, group: StreamGroup) {
        val updated = _state.value.streamGroups.toMutableList().also {
            it[index] = StreamRulePatternValidator.sanitize(group)
        }
        _state.update { it.copy(streamGroups = updated) }
        saveStreamGroups(updated)
    }

    fun removeStreamGroup(index: Int) {
        val updated = _state.value.streamGroups.toMutableList().also { it.removeAt(index) }
        _state.update { it.copy(streamGroups = updated) }
        saveStreamGroups(updated)
    }

    fun toggleStreamGroup(index: Int) {
        val current = _state.value.streamGroups[index]
        if (!StreamRulePatternValidator.canEnable(current.matchPattern)) {
            updateStreamGroup(index, current.copy(enabled = false))
            return
        }
        updateStreamGroup(index, current.copy(enabled = !current.enabled))
    }

    fun resetStreamGroups() {
        _state.update { it.copy(streamGroups = DEFAULT_STREAM_GROUPS) }
        saveStreamGroups(DEFAULT_STREAM_GROUPS)
    }

    private fun saveStreamGroups(groups: List<StreamGroup>) {
        scope.launch {
            prefsRepo.setString(KEY_STREAM_GROUPS, jsonParser.encodeToString(groups))
        }
    }

    fun exportStreamGroupsJson(): String =
        StreamRulesJson.exportStreamGroups(_state.value.streamGroups)

    fun importStreamGroupsJson(jsonStr: String): StreamRulesImportResult<StreamGroup> {
        val result = StreamRulesJson.importStreamGroups(jsonStr)
        val updated = mergeStreamGroups(_state.value.streamGroups, result.items)
        _state.update { it.copy(streamGroups = updated) }
        saveStreamGroups(updated)
        return result
    }

    private fun mergeRegexPatterns(
        existing: List<RegexPattern>,
        incoming: List<RegexPattern>,
    ): List<RegexPattern> {
        val merged = linkedMapOf<String, RegexPattern>()
        existing.forEachIndexed { index, pattern ->
            merged[regexPatternMergeKey(pattern, index)] = pattern
        }
        incoming.forEachIndexed { index, pattern ->
            merged[regexPatternMergeKey(pattern, index + existing.size)] = pattern
        }
        return merged.values.toList()
    }

    private fun regexPatternMergeKey(pattern: RegexPattern, index: Int): String {
        val normalized = pattern.pattern.trim()
        return if (normalized.isNotEmpty()) normalized else "blank:${pattern.label}:$index"
    }

    private fun mergeStreamGroups(
        existing: List<StreamGroup>,
        incoming: List<StreamGroup>,
    ): List<StreamGroup> {
        val merged = linkedMapOf<String, StreamGroup>()
        existing.forEachIndexed { index, group ->
            merged[streamGroupMergeKey(group, index)] = group
        }
        incoming.forEachIndexed { index, group ->
            merged[streamGroupMergeKey(group, index + existing.size)] = group
        }
        return merged.values.toList()
    }

    private fun streamGroupMergeKey(group: StreamGroup, index: Int): String {
        val normalized = group.matchPattern.trim()
        return if (normalized.isNotEmpty()) normalized else "blank:${group.name}:$index"
    }

    private suspend fun loadCardStylePresets(
        legacyCardPrefs: CardPrefs,
        ratingPrefs: RatingDisplayPrefs,
    ): Pair<List<CardStylePreset>, String?> {
        val storedPresets = prefsRepo.getString(KEY_CARD_STYLE_PRESETS)?.let { json ->
            try { jsonParser.decodeFromString<List<CardStylePreset>>(json) } catch (_: Exception) { null }
        }
        val storedDefaultId = prefsRepo.getString(KEY_CARD_DEFAULT_PRESET_ID)

        if (!storedPresets.isNullOrEmpty()) {
            val defaultId = storedDefaultId?.takeIf { id -> storedPresets.any { it.presetId == id } }
                ?: storedPresets.first().presetId
            return storedPresets to defaultId
        }

        val (presets, defaultId) = builtInCardStylePresets(legacyCardPrefs, ratingPrefs)
        scope.launch {
            prefsRepo.setString(KEY_CARD_STYLE_PRESETS, jsonParser.encodeToString(presets))
            prefsRepo.setString(KEY_CARD_DEFAULT_PRESET_ID, defaultId)
        }
        return presets to defaultId
    }

    /**
     * Built-in seed presets shipped on a fresh install (and re-seeded on
     * appearance reset). Two named templates so users can flip a shelf
     * between portrait posters and landscape backdrops without rebuilding
     * a custom preset every time. Portrait Default is the global default
     * because the catalog is poster-first; Continue Watching's section
     * config opts into Landscape Default in [defaultSectionConfigs].
     */
    private fun builtInCardStylePresets(
        legacyCardPrefs: CardPrefs,
        ratingPrefs: RatingDisplayPrefs,
    ): Pair<List<CardStylePreset>, String> {
        val now = nowMs()
        val baseStyle = CardStyle(
            size = legacyCardPrefs.size,
            hover = legacyCardPrefs.hover,
            watched = legacyCardPrefs.watched,
            appearance = legacyCardPrefs.appearance,
            ratingPrefs = ratingPrefs,
        )
        val portraitPreset = CardStylePreset(
            presetId = "portrait-default",
            name = "Portrait Default",
            cardStyle = baseStyle.copy(
                size = baseStyle.size.copy(orientation = CardOrientation.PORTRAIT),
            ),
            isBuiltIn = true,
            createdAt = now,
            updatedAt = now,
        )
        val landscapePreset = CardStylePreset(
            presetId = "landscape-default",
            name = "Landscape Default",
            cardStyle = baseStyle.copy(
                size = baseStyle.size.copy(orientation = CardOrientation.LANDSCAPE),
            ),
            isBuiltIn = true,
            createdAt = now,
            updatedAt = now,
        )
        return listOf(portraitPreset, landscapePreset) to portraitPreset.presetId
    }

    private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

    private fun generatePresetId(): String {
        val randomPart = Random.nextInt(1000, 9999)
        return "preset_${nowMs()}_$randomPart"
    }

    private fun sanitizeRatingPrefs(prefs: RatingDisplayPrefs): RatingDisplayPrefs {
        val allSources = RatingSource.entries
        val enabled = prefs.enabledProviders
            .filter { it in allSources }
            .distinct()
        val ordered = (prefs.providerOrder.filter { it in allSources } + allSources)
            .distinct()
        val weights = (defaultTorveWeights() + prefs.torveWeights)
            .filterKeys { it in allSources && it != RatingSource.TORVE }
            .mapValues { (_, weight) -> weight.coerceIn(0, 100) }

        return prefs.copy(
            enabledProviders = enabled,
            providerOrder = ordered,
            maxRatingsOnCard = prefs.maxRatingsOnCard.coerceIn(1, 9),
            torveWeights = weights,
        )
    }
}

@kotlinx.serialization.Serializable
private data class KodiHostJson(val name: String, val ip: String, val port: Int)
