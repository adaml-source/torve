package com.torve.di

import com.torve.data.addon.AddonRepositoryImpl
import com.torve.data.account.AccountAwarePreferencesRepository
import com.torve.data.account.AccountSettingsApi
import com.torve.data.account.AccountSettingsRepository
import com.torve.data.account.AccountSettingsRepositoryImpl
import com.torve.data.account.MediaFavoritesApi
import com.torve.data.account.MediaFavoritesRemoteDataSource
import com.torve.data.account.MediaFavoritesRepositoryImpl
import com.torve.data.acceleration.AccelerationApi
import com.torve.data.acceleration.AccelerationInventorySyncService
import com.torve.data.availability.AvailabilityRepositoryImpl
import com.torve.data.availability.TmdbAvailabilityProvider
import com.torve.data.addon.AddonSyncService
import com.torve.data.addon.CatalogAggregator
import com.torve.data.addon.StreamAggregator
import com.torve.data.addon.StreamContinuationSelector
import com.torve.data.addon.StreamScorer
import com.torve.data.addon.StreamSelector
import com.torve.data.addon.StremioAddonClient
import com.torve.data.addon.SubtitleAggregator
import com.torve.data.addon.StreamRepositoryImpl
import com.torve.data.auth.AuthClient
import com.torve.data.auth.UserIdProvider
import com.torve.data.ai.AiSuggestClient
import com.torve.data.ai.KeywordSearchService
import com.torve.data.billing.BillingApi
import com.torve.data.billing.KtorBillingApi
import com.torve.data.contentpolicy.AddonPolicyRepository
import com.torve.data.contentpolicy.ContentPolicyApi
import com.torve.data.contentpolicy.ContentPolicyCacheInvalidationCoordinator
import com.torve.data.contentpolicy.ContentChannelProvider
import com.torve.data.contentpolicy.ContentPolicyRepository
import com.torve.data.contentpolicy.ContentPolicyRepositoryImpl
import com.torve.data.contentpolicy.MutableContentChannelProvider
import com.torve.data.device.DeviceApi
import com.torve.data.entitlement.EntitlementApi
import com.torve.data.debrid.DebridClient
import com.torve.data.download.BulkDownloadManager
import com.torve.data.download.DownloadCatalogueBuilder
import com.torve.data.download.DownloadRepositoryImpl
import com.torve.data.integrations.CompositeLibraryOverlayService
import com.torve.data.integrations.JellyfinLibraryOverlayService
import com.torve.data.integrations.PlexLibraryOverlayService
import com.torve.data.profile.ProfileRepositoryImpl
import com.torve.data.shelf.ShelfConfigRepositoryImpl
import com.torve.data.kodi.KodiClient
import com.torve.data.pairing.PairingApi
import com.torve.data.panda.pandaProviderId
import com.torve.data.panda.readPandaDebridActivationSnapshot
import com.torve.data.channels.CatchupResolver
import com.torve.data.channels.EpgParser
import com.torve.data.channels.ChannelRepositoryImpl
import com.torve.data.channels.M3uParser
import com.torve.data.channels.XtreamClient
import com.torve.data.mdblist.MdbListApi
import com.torve.data.mdblist.MdbListRepository
import com.torve.data.mdblist.RatingsCacheRepository
import com.torve.data.mdblist.RatingsEnricher
import com.torve.data.ratings.OmdbClient
import com.torve.data.simkl.SimklClient
import com.torve.data.metadata.MetadataRepositoryImpl
import com.torve.data.metadata.TmdbApiClient
import com.torve.data.metadata.tmdbExtensionSelection
import com.torve.data.network.HttpClientFactory
import com.torve.data.progress.PreferencesRepositoryImpl
import com.torve.data.progress.WatchProgressRepositoryImpl
import com.torve.data.playback.PlaybackSegmentRepositoryImpl
import com.torve.data.stats.WatchSessionRecorder
import com.torve.data.stats.WatchStatsRepositoryImpl
import com.torve.data.subscription.RebateCodeApi
import com.torve.data.subscription.SubscriptionRepositoryImpl
import com.torve.data.history.WatchHistoryRepositoryImpl
import com.torve.data.sync.SyncRepositoryImpl
import com.torve.data.trakt.api.TraktAuthorizedApi
import com.torve.data.trakt.auth.TraktTokenStore
import com.torve.data.trakt.repo.TraktSyncRepository
import com.torve.data.trakt.repo.TraktSyncRepositoryImpl
import com.torve.data.watchlist.WatchlistRepositoryImpl
import com.torve.domain.recommendation.GetRecommendationsUseCase
import com.torve.domain.recommendation.MoodMatcher
import com.torve.data.trakt.PersistedTraktAuthScopeProvider
import com.torve.data.trakt.TraktAuthScopeProvider
import com.torve.data.trakt.TraktClient
import com.torve.domain.integrations.AvailabilityProvider
import com.torve.domain.integrations.LibraryOverlayService
import com.torve.presentation.player.TraktScrobbler
import com.torve.db.TorveDatabase
import com.torve.domain.repository.AddonRepository
import com.torve.domain.repository.AvailabilityRepository
import com.torve.domain.repository.DownloadRepository
import com.torve.domain.repository.ChannelRepository
import com.torve.domain.repository.DeviceLocalSettingsRepository
import com.torve.domain.repository.MetadataRepository
import com.torve.domain.repository.MediaFavoritesRepository
import com.torve.domain.repository.ProfileRepository
import com.torve.domain.repository.ShelfConfigRepository
import com.torve.domain.repository.PreferencesRepository
import com.torve.presentation.settings.isHealthProviderEnabled
import com.torve.domain.repository.StreamRepository
import com.torve.domain.repository.SubscriptionRepository
import com.torve.domain.repository.WatchHistoryRepository
import com.torve.domain.repository.WatchProgressRepository
import com.torve.domain.repository.PlaybackSegmentRepository
import com.torve.domain.player.PlaybackSegmentEngine
import com.torve.data.playback.IntroDbSegmentMarkerProvider
import com.torve.data.playback.SkipDbSegmentMarkerProvider
import com.torve.data.playback.TheIntroDbSegmentMarkerProvider
import com.torve.domain.repository.WatchlistRepository
import com.torve.domain.stats.WatchStatsEngine
import com.torve.domain.stats.WatchStatsRepository
import com.torve.domain.sync.SyncRepository
import com.torve.platform.DatabaseDriverFactory
import com.torve.presentation.addon.AddonViewModel
import com.torve.presentation.calendar.CalendarViewModel
import com.torve.presentation.detail.DetailViewModel
import com.torve.presentation.detail.PersonViewModel
import com.torve.presentation.download.DownloadCatalogueViewModel
import com.torve.presentation.download.DownloadViewModel
import com.torve.presentation.home.HomeViewModel
import com.torve.presentation.contentpolicy.ContentPolicyFilter
import com.torve.presentation.contentpolicy.SensitiveMaterialSettingsViewModel
import com.torve.presentation.profile.ProfileViewModel
import com.torve.presentation.channels.ChannelsViewModel
import com.torve.presentation.search.SearchViewModel
import com.torve.presentation.session.AccountSessionCoordinator
import com.torve.presentation.settings.SettingsViewModel
import com.torve.presentation.session.DeviceRegistrationNotifier
import com.torve.presentation.settings.SettingsRefreshNotifier
import com.torve.presentation.setup.SetupWizardViewModel
import com.torve.presentation.discover.DiscoverViewModel
import com.torve.presentation.mdblist.MdbListViewModel
import com.torve.presentation.mood.MoodMatcherViewModel
import com.torve.presentation.seeall.SeeAllViewModel
import com.torve.presentation.stats.StatsViewModel
import com.torve.presentation.stats.WatchStatsViewModel
import com.torve.presentation.device.DeviceGovernanceViewModel
import com.torve.presentation.subscription.SubscriptionViewModel
import com.torve.presentation.watchlist.WatchlistViewModel
import com.torve.platform.torveVerboseLog
import org.koin.core.module.dsl.factoryOf
import org.koin.core.module.dsl.singleOf
import org.koin.core.qualifier.named
import org.koin.dsl.module

val sharedModule = module {
    // Network
    single { HttpClientFactory.create() }
    single(named("tmdbHttpClient")) { HttpClientFactory.createTmdb() }
    single { HttpClientFactory.json }

    // Database
    single { get<DatabaseDriverFactory>().createDriver() }
    single { TorveDatabase(get()) }

    // TMDB
    single { com.torve.data.metadata.TmdbUserCredentials(get()) { get<com.torve.data.auth.UserIdProvider>().currentDataUserId() } }
    single {
        val localSettings = get<DeviceLocalSettingsRepository>()
        val rawLang = kotlinx.coroutines.runBlocking { localSettings.getString("app_language") }
        val initialLang = rawLang?.let { name ->
            when (name.uppercase()) {
                "GERMAN" -> "de"; "SPANISH" -> "es"; "FRENCH" -> "fr"
                "ITALIAN" -> "it"; "PORTUGUESE" -> "pt"; "TURKISH" -> "tr"
                else -> null
            }
        }
        torveVerboseLog { "TMDB_INIT rawLang=$rawLang initialLang=$initialLang" }
        val ageEndpoint = Regex("^/(movie/[1-9][0-9]*/release_dates|tv/[1-9][0-9]*/content_ratings|find/tt[0-9]+)$")
        TmdbApiClient(get(named("tmdbHttpClient")), apiKeyProvider = {
            get<com.torve.data.metadata.TmdbUserCredentials>().read() ?: com.torve.data.metadata.tmdbApiKey()
        }, requestAllowed = { endpoint ->
            (ageEndpoint.matches(endpoint) && get<com.torve.data.profile.FamilyControls>().state.value.contentRestricted) ||
                get<PreferencesRepository>().tmdbExtensionSelection().permits(endpoint)
        }).also {
            it.contentLanguage = initialLang
        }
    }
    single { com.torve.data.metadata.ExtensionMetadataRepository(get(), get(),
        owner = { get<UserIdProvider>().currentDataUserId() }, language = { get<TmdbApiClient>().resolvedContentLanguage() },
        personalTmdbImdbId = { item ->
            val id = item.tmdbId
            if (!com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly || id == null ||
                get<com.torve.data.metadata.TmdbUserCredentials>().read() == null) null
            else {
                val personal = get<TmdbApiClient>(named("personalAiTmdbApi"))
                (if (item.type == com.torve.domain.model.MediaType.MOVIE) personal.getMovieExternalIds(id)
                else personal.getTvExternalIds(id)).imdbId
            }
        }) }
    single<MetadataRepository> {
        if (com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly) get<com.torve.data.metadata.ExtensionMetadataRepository>()
        else MetadataRepositoryImpl(get(), family = get())
    }
    single { com.torve.data.metadata.LocalizedMediaRepository(get(), presentations = get<MetadataRepository>(), enrichmentAllowed = {
        get<PreferencesRepository>().tmdbExtensionSelection().enrichment
    }) }
    single<AvailabilityProvider> { TmdbAvailabilityProvider(get()) }
    single<AvailabilityRepository> { AvailabilityRepositoryImpl(get(), get(), get()) }

    // AI
    single { AiSuggestClient(get()) }
    single { KeywordSearchService(get(), get()) }
    single(named("personalAiTmdbApi")) {
        TmdbApiClient(
            HttpClientFactory.createTmdb(logRequests = false),
            apiKeyProvider = { get<com.torve.data.metadata.TmdbUserCredentials>().read().orEmpty() },
            requestAllowed = {
                com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly &&
                    get<com.torve.data.metadata.TmdbUserCredentials>().read() != null
            },
            allowPersonalCatalogueOnApple = true,
        )
    }
    single<MetadataRepository>(named("personalAiCatalogue")) {
        MetadataRepositoryImpl(get(named("personalAiTmdbApi")), family = get())
    }

    // Stremio Addons
    single { StremioAddonClient(get(), get(), family = get(),
        nativeCatalogueLanguage = { get<TmdbApiClient>().resolvedContentLanguage() }) }

    single {
        AccelerationApi(
            httpClient = get(),
            authClient = get(),
            json = get(),
            baseUrlProvider = { com.torve.data.auth.AuthClient.DEFAULT_BASE_URL },
            channelProvider = get(),
            parentGrantProvider = { get<com.torve.data.profile.FamilyControls>().parentGrant() },
        )
    }

    // Debrid
    single {
        val client = DebridClient(get(), get(), get())
        val secretStore: com.torve.domain.integrations.IntegrationSecretStore = get()
        val preferences: com.torve.domain.repository.PreferencesRepository = get()
        val settingsRefreshNotifier: com.torve.presentation.settings.SettingsRefreshNotifier = get()
        client.rdTokenRefresher = com.torve.data.debrid.RdTokenRefresher {
            if (
                "realdebrid" in preferences.readPandaDebridActivationSnapshot().disconnectedProviderIds
            ) return@RdTokenRefresher null
            val refreshToken = secretStore.get(com.torve.domain.integrations.IntegrationSecretKey.DEBRID_RD_REFRESH_TOKEN)
            val clientId = secretStore.get(com.torve.domain.integrations.IntegrationSecretKey.DEBRID_RD_CLIENT_ID)
            val clientSecret = secretStore.get(com.torve.domain.integrations.IntegrationSecretKey.DEBRID_RD_CLIENT_SECRET)
            torveVerboseLog { "TORVE_RD: refresh attempt hasRefreshToken=${refreshToken != null} hasClientId=${clientId != null} hasClientSecret=${clientSecret != null}" }
            if (refreshToken == null || clientId == null || clientSecret == null) {
                torveVerboseLog { "TORVE_RD: refresh aborted missing credentials, user must reconnect RD" }
                return@RdTokenRefresher null
            }
            try {
                val tokens = client.rdRefreshAccessToken(refreshToken, clientId, clientSecret)
                if (
                    "realdebrid" in preferences.readPandaDebridActivationSnapshot().disconnectedProviderIds
                ) return@RdTokenRefresher null
                torveVerboseLog { "TORVE_RD: refresh succeeded newTokenLength=${tokens.accessToken.length}" }
                secretStore.put(com.torve.domain.integrations.IntegrationSecretKey.DEBRID_API_KEY_REAL_DEBRID, tokens.accessToken)
                secretStore.put(com.torve.domain.integrations.IntegrationSecretKey.DEBRID_RD_REFRESH_TOKEN, tokens.refreshToken)
                settingsRefreshNotifier.notifyRefresh(kotlinx.datetime.Clock.System.now().toEpochMilliseconds())
                tokens.accessToken
            } catch (e: Exception) {
                torveVerboseLog { "TORVE_RD: refresh failed ${e.message}" }
                null
            }
        }
        client
    }

    // Library Overlay (Jellyfin + Plex → composite router)
    single { JellyfinLibraryOverlayService(get(), get(), get(), family = get()) }
    single { com.torve.data.integrations.EmbyLibrary(get(), get(), get(), get(), get()) }
    single { PlexLibraryOverlayService(get(), get(), get()) }
    single { com.torve.data.integrations.PlexAccountConnection(get(), get(), get(), get(), get(), get()) }
    single { com.torve.data.integrations.ServerLibrary(get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), plexAccount = get(), ratings = get(), ratingKeys = get()) }
    single<com.torve.data.integrations.ServerLibraryBrowser> { get<com.torve.data.integrations.ServerLibrary>() }
    single { com.torve.data.integrations.SeerrGuestRequests(get(), get(), get(), get()) }
    single<LibraryOverlayService> { CompositeLibraryOverlayService(get(), get(), get(), get()) }
    single<com.torve.domain.integrations.MediaLifecycleService> {
        com.torve.data.integrations.SeerrMediaLifecycleService(get(), get(), get())
    }
    single { com.torve.presentation.library.LibraryRequestMonitor(get(), get(), get()) }
    single<com.torve.domain.integrations.AutomationInstanceRepository> {
        com.torve.data.integrations.PrefsAutomationInstanceRepository(get(), get())
    }
    single<com.torve.data.integrations.AutomationAdminClient> {
        com.torve.data.integrations.ServarrAdminClient(get(), get())
    }
    single { com.torve.data.integrations.AutomationAccountSyncService(get(), get(), get(), userIds = get()) }

    // Trakt
    single<TraktAuthScopeProvider> { PersistedTraktAuthScopeProvider(get()) }
    single { TraktClient(get(), get(), authScopeProvider = get()) }
    single { com.torve.presentation.detail.ContentCommunity(get(), get(), get()) }
    single { com.torve.presentation.detail.CommunityModeration(get(), get(), get(), get(), get()) }
    single { TraktTokenStore(get(), get()) }
    single { com.torve.data.profile.SharedTraktConnection(get(), get(), get(), get()) }
    single { TraktAuthorizedApi(get(), get(), authScopeProvider = get(),
        personalScopeProvider = { get<UserIdProvider>().currentDataUserId() },
        calendarPreferences = get(), calendarUserIds = get(),
        accountTokens = { get<com.torve.data.profile.SharedTraktConnection>().latest() },
        publishTokens = { old, next -> get<com.torve.data.profile.SharedTraktConnection>().publish(old, next) }) }
    single<TraktSyncRepository> { TraktSyncRepositoryImpl(get(), get(), get(), get(),
        ownerScopeProvider = { get<UserIdProvider>().currentDataUserId() }) }
    factory { TraktScrobbler(get(), get()) }

    single { com.torve.data.trakt.SearchListsRepository(get(), get(), get(), get(), get(), get(), get(), get(), get()) }
    factory { com.torve.presentation.search.SearchCollectionsViewModel(get(), get(), get(), get(), get(), get(), get()) }

    // SIMKL
    single { com.torve.data.simkl.SimklMutationJournal(get(), get(), get()) }
    single { SimklClient(get(), get()) }

    // MDBList
    single { MdbListApi(get()) }
    single { MdbListRepository(get(), get(), get()) }
    single { RatingsCacheRepository(get()) }

    // OMDB + Ratings
    single { OmdbClient(get(), get(), get()) }
    single {
        com.torve.data.ratings.BackendRatingsApi(
            httpClient = get(),
            baseUrlProvider = { com.torve.data.auth.AuthClient.DEFAULT_BASE_URL },
            accessTokenProvider = { get<com.torve.data.auth.AuthClient>().getValidAccessToken() },
        )
    }
    single { com.torve.data.ratings.CinemetaImdbRatingsApi(get()) }
    single {
        val extensions = get<com.torve.data.metadata.ExtensionMetadataRepository>()
        val trakt = get<TraktClient>()
        RatingsEnricher(get(), get(), trakt, get(), get(), get(), get(),
            installedImdbRating = extensions::installedImdbRating,
            externalImdbRating = trakt::getExternalImdbRating)
    }

    // Catalog top-cache: pre-paginated top-1000 per genre (movie/tv).
    single { com.torve.data.catalog.CatalogTopCacheRepository(get(), get()) }
    // Worker default = no poster prefetch. Desktop replaces this single
    // with a prefetcher-wired version in its module so disk-image cache
    // is pre-warmed; mobile platforms without an equivalent image cache
    // get the metadata-only behavior.
    single { com.torve.data.catalog.CatalogTopCacheWorker(get(), posterPrefetcher = null) }

    // Kodi
    single { KodiClient(get()) }

    // Auth & Entitlements
    single { com.torve.data.device.DeviceActivityApi(get(), get()) }
    single {
        val baseUrlProvider = { com.torve.data.auth.AuthClient.DEFAULT_BASE_URL }
        AuthClient(
            localSettingsRepository = get(),
            secureStorage = get(),
            httpClient = get(),
            baseUrlProvider = baseUrlProvider,
            deviceRegistrationProvider = { get<com.torve.domain.device.DeviceIdProvider>().getDeviceRegistration() },
        )
    }
    single {
        EntitlementApi(
            httpClient = get(),
            baseUrlProvider = { com.torve.data.auth.AuthClient.DEFAULT_BASE_URL },
            installationIdProvider = { get<com.torve.domain.device.DeviceIdProvider>().getDeviceId() },
        )
    }
    single<BillingApi> {
        KtorBillingApi(
            httpClient = get(),
            baseUrlProvider = { com.torve.data.auth.AuthClient.DEFAULT_BASE_URL },
            installationIdProvider = { get<com.torve.domain.device.DeviceIdProvider>().getDeviceId() },
        )
    }
    single {
        DeviceApi(
            httpClient = get(),
            baseUrlProvider = { com.torve.data.auth.AuthClient.DEFAULT_BASE_URL },
            currentInstallationIdProvider = { get<com.torve.domain.device.DeviceIdProvider>().getDeviceId() },
        )
    }
    single {
        com.torve.data.security.TrustSignalsApi(
            httpClient = get(),
            baseUrlProvider = { com.torve.data.auth.AuthClient.DEFAULT_BASE_URL },
            installationIdProvider = { get<com.torve.domain.device.DeviceIdProvider>().getDeviceId() },
            integrityMonitor = com.torve.data.security.PlayIntegrityMonitor(
                httpClient = get(),
                baseUrlProvider = { com.torve.data.auth.AuthClient.DEFAULT_BASE_URL },
                preferences = get(),
            ),
        )
    }
    single {
        com.torve.data.telemetry.StreamPathTelemetryApi(
            httpClient = get(),
            baseUrlProvider = { com.torve.data.auth.AuthClient.DEFAULT_BASE_URL },
            accessTokenProvider = { get<com.torve.data.auth.AuthClient>().getValidAccessToken() },
        )
    }

    // Parsers
    single { M3uParser() }
    single { EpgParser() }
    single { CatchupResolver { from, to -> get<com.torve.data.profile.FamilyControls>().inheritPlayback(from, to) } }

    // Xtream Codes
    single { XtreamClient(get(), get()) }

    // Scoring & Aggregation
    single { StreamScorer() }
    single { StreamContinuationSelector() }
    single { StreamSelector(get(), get()) }
    single { CatalogAggregator(get()) }
    single { SubtitleAggregator(get()) }
    single { com.torve.data.subtitles.OpenSubtitlesClient(get(), get()) }
    single { com.torve.data.subtitles.OpenSubtitlesHashService(get()) }
    single { com.torve.data.subtitles.SubtitleDownloadValidator(get()) }
    single { com.torve.data.subtitles.SubtitleIntelligence() }
    single { com.torve.data.subtitles.SubtitleSearchCache() }
    single {
        com.torve.data.subtitles.SubtitleDiscoveryService(get(), get(), get(), get(), get())
    }
    single { StreamAggregator(get(), get(), get()) }

    // Stream Repository
    single<StreamRepository> {
        StreamRepositoryImpl(
            debridClient = get(),
            streamAggregator = get(),
            database = get(),
            accelerationApi = get(),
            httpClient = get(),
            telemetry = get(),
            preferencesRepository = get(),
            subscriptionRepository = get(), family = get(),
            configuredUsenet = get(),
        )
    }
    single {
        val prefs = get<com.torve.domain.repository.PreferencesRepository>()
        AccelerationInventorySyncService(get(), get(), get()) { provider ->
            prefs.readPandaDebridActivationSnapshot().isEnabled(provider.pandaProviderId())
        }
    }

    // User ID provider for DB scoping. Uses a lazy AuthClient lookup so it can be
    // wired into PreferencesRepositoryImpl without forming a circular dependency
    // (AuthClient itself depends on DeviceLocalSettingsRepository).
    single { com.torve.data.profile.ProfileReadCache(get()) }
    single {
        val profiles: com.torve.data.profile.ProfileReadCache = get()
        UserIdProvider(activeProfileIdProvider = profiles::activeProfileId, authClientProvider = { get() })
    }
    single { com.torve.data.simkl.SimklSyncService(get(), get(), get(), get(), get(), get()) }
    single {
        val metadata: MetadataRepository = get()
        val prefs: PreferencesRepository = get()
        val addons: AddonRepository = get()
        val client: StremioAddonClient = get()
        com.torve.presentation.watching.WatchingHubViewModel(get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(),
            ratingsEnricher = getOrNull(), integrationSecretStore = getOrNull(), family = get(), prepareShowMetadata = {
                val selection = prefs.tmdbExtensionSelection()
                val enabled = addons.getEnabledAddons()
                val resolve: suspend (com.torve.domain.model.MediaItem) -> com.torve.domain.model.MediaItem = { seed ->
                    com.torve.presentation.watching.resolveWatchingMetadata(seed, enabled,
                        fetchMeta = { addon, type, id -> kotlinx.coroutines.withTimeoutOrNull(12_000L) {
                            client.fetchMeta(addon.manifestUrl.removeSuffix("/manifest.json").trimEnd('/'), type, id).meta
                        } }, tmdbAllowed = selection.catalogue || selection.enrichment, fetchTmdb = { item ->
                            val id = item.tmdbId ?: item.imdbId?.let { metadata.findByImdbId(it, "tv")?.tmdbId }
                            id?.let { metadata.getDetail("tv", it) }
                        })
                }
                resolve
            })
    }
    factory { com.torve.presentation.lists.TraktListsViewModel(get(), get(), get()) }

    // Watch Progress
    single<WatchProgressRepository> { WatchProgressRepositoryImpl(get(), get(), get(), get(), get(), get(), get()) }
    single { WatchStatsEngine() }
    single<WatchStatsRepository> { WatchStatsRepositoryImpl(get(), get(), get(), get(), get()) }
    single { WatchSessionRecorder(get(), currentUserId = { get<UserIdProvider>().currentDataUserId() }) }
    single<PlaybackSegmentRepository> { PlaybackSegmentRepositoryImpl(get(), get()) }
    single { IntroDbSegmentMarkerProvider(httpClient = get()) }
    single { SkipDbSegmentMarkerProvider(httpClient = get()) }
    single { TheIntroDbSegmentMarkerProvider(httpClient = get()) }
    single {
        PlaybackSegmentEngine(
            repository = get(),
            providers = listOf(
                get<SkipDbSegmentMarkerProvider>(),
                get<IntroDbSegmentMarkerProvider>(),
                get<TheIntroDbSegmentMarkerProvider>(),
            ),
        )
    }

    single { com.torve.data.replays.WebReplayCatalogue.create(getKoin()) }
    single { com.torve.data.replays.ReplayPlaybackStore.create(getKoin()) }

    // Preferences / Settings sync
    single<DeviceLocalSettingsRepository> { PreferencesRepositoryImpl(get(), get()) }
    single { MutableContentChannelProvider() }
    single<ContentChannelProvider> { get<MutableContentChannelProvider>() }
    single {
        AccountSettingsApi(
            get(),
            baseUrlProvider = { com.torve.data.auth.AuthClient.DEFAULT_BASE_URL },
            channelProvider = get(),
            parentGrantProvider = { get<com.torve.data.profile.FamilyControls>().parentGrant() },
            profileIdProvider = { get<UserIdProvider>().currentProfileId() },
            installationIdProvider = { get<com.torve.domain.device.DeviceIdProvider>().getDeviceId() },
        )
    }
    single<AccountSettingsRepository> {
        val users = get<UserIdProvider>()
        AccountSettingsRepositoryImpl(get(), get(), get(), get(), users::currentProfileId)
    }
    single<MediaFavoritesRemoteDataSource> {
        MediaFavoritesApi(
            get(),
            baseUrlProvider = { com.torve.data.auth.AuthClient.DEFAULT_BASE_URL },
            channelProvider = get(),
            installationIdProvider = { get<com.torve.domain.device.DeviceIdProvider>().getDeviceId() },
        )
    }
    single<MediaFavoritesRepository> { MediaFavoritesRepositoryImpl(get(), get(), get(), get()) }
    single<PreferencesRepository> { AccountAwarePreferencesRepository(get(), get(), get()) }
    single { SettingsRefreshNotifier() }
    single { com.torve.data.catalog.CatalogGroupRepository(get(), get()) }
    single { DeviceRegistrationNotifier() }
    single { AddonPolicyRepository(get(), get()) }
    single {
        ContentPolicyApi(
            httpClient = get(),
            authClient = get(),
            baseUrlProvider = { com.torve.data.auth.AuthClient.DEFAULT_BASE_URL },
            channelProvider = get(),
        )
    }
    single {
        ContentPolicyCacheInvalidationCoordinator(
            database = get(),
            ratingsEnricher = get(),
            prefsRepo = get(),
            settingsRefreshNotifier = get(),
            addonPolicyRepository = get(),
        )
    }
    single<ContentPolicyRepository> {
        ContentPolicyRepositoryImpl(
            api = get(),
            authClient = get(),
            prefsRepo = get(),
            json = get(),
            channelProvider = get(),
            invalidationCoordinator = get(),
        )
    }
    single { com.torve.presentation.catalog.WatchedDiscoveryFilter(get(), get(), get(), get(), get(), get()) }
    single { ContentPolicyFilter(get(), get()) }

    // Addon Repository
    single<AddonRepository> { AddonRepositoryImpl(get(), get(), get(), get(), family = get()) }
    single {
        AddonSyncService(
            accessTokenProvider = { get<AuthClient>().getValidAccessToken() },
            addonRepo = get(),
            accountSettingsApi = get(),
            prefsRepo = get(),
            settingsRefreshNotifier = get(),
            json = get(),
            addonPolicyRepository = get(),
        )
    }

    // Channel Repository
    single { com.torve.data.channels.PlaylistGuideStore(get(), get(), get(), get()) }
    single<ChannelRepository> { com.torve.data.profile.FamilyChannelRepository(ChannelRepositoryImpl(get(), get(), get(), get(), get(), get(), get(), get(), get(), playlistGuides = get()), get()) }

    // Download Repository
    single<DownloadRepository> { DownloadRepositoryImpl(get(), get(), family = get()) }

    // Bulk Download Manager
    single { BulkDownloadManager(get(), get(), get(), get()) }

    // Download Catalogue
    single { DownloadCatalogueBuilder() }

    // Profile Repository
    single { com.torve.data.profile.HouseholdSyncService(get(), get(), get(), get(), get()) }
    single {
        val auth: com.torve.data.auth.AuthClient = get()
        val ids: com.torve.data.auth.UserIdProvider = get()
        val household: com.torve.data.profile.HouseholdSyncService = get()
        com.torve.data.profile.CloudLibraryBackups(get(), object : com.torve.data.profile.CloudBackupIdentity {
            override fun account() = ids.currentUserIdOrNull()
            override fun dataOwner() = ids.currentDataUserId()
            override suspend fun token(expectedAccount: String) = auth.getValidAccessTokenForUser(expectedAccount)
        }, object : com.torve.data.profile.CloudBackupPayloads {
            override suspend fun export(expectedAccount: String) = household.exportLibraryBackup(expectedAccount)
            override suspend fun restore(payload: String, expectedAccount: String) = household.restoreLibraryBackup(payload, expectedAccount)
        })
    }

    single<com.torve.data.profile.FamilyPolicyRemote> { com.torve.data.profile.FamilyPolicyApi(get(), get(), { AuthClient.DEFAULT_BASE_URL }, { get<com.torve.domain.device.DeviceIdProvider>().getDeviceId() }) }
    single { com.torve.data.profile.FamilyControls(get(), get(), get<UserIdProvider>(), get(), lookup = { item ->
        val proof = get<TmdbApiClient>().familyCertificationProof(item)
        proof.first?.let { get<com.torve.data.profile.FamilyControls>().rememberCanonicalIdentity(item, it) }
        proof.second
    }, profileRatingLimit = {
        val ids = get<UserIdProvider>()
        get<com.torve.data.profile.ProfileReadCache>().ratingLimit(ids.currentUserId(), ids.currentProfileId())
    }, remote = get(), verifyAccount = { email, password ->
        val auth = get<AuthClient>()
        if (auth.login(email, password).success) auth.authUserFlow.value?.id else null
    }) }
    single<ProfileRepository> { ProfileRepositoryImpl(get(), get(), get(), syncProvider = { get() }, familyProvider = { get() }, restoreConnections = { get<AccountSessionCoordinator>().onProfileChanged() }) }

    // Shelf Config Repository
    single<ShelfConfigRepository> { ShelfConfigRepositoryImpl(get(), get()) }

    // Subscription
    single { RebateCodeApi(get()) }
    single<SubscriptionRepository> { SubscriptionRepositoryImpl(get(), get(), get(), get(), get()) }

    // Watchlist Repository
    single<WatchlistRepository> { WatchlistRepositoryImpl(get(), get(), get(), get(), get(), get(), get(), get()) }

    // Watch History Repository
    single<WatchHistoryRepository> { WatchHistoryRepositoryImpl(get(), get(), get(), get(), get(), get(), get(), get()) }

    // Sync Repository
    single<SyncRepository> { SyncRepositoryImpl(get(), get(), get(), get()) }
    single {
        PairingApi(
            get(),
            baseUrlProvider = { com.torve.data.auth.AuthClient.DEFAULT_BASE_URL },
            installationIdProvider = { get<com.torve.domain.device.DeviceIdProvider>().getDeviceId() },
        )
    }

    // Cross-platform Newznab + TorBox usenet plumbing for the shared
    // Sports surface (and future Adult / NZB-Movies surfaces). Both
    // are stateless, thread-safe wrappers around the shared Ktor
    // HttpClient — single() is fine.
    single { com.torve.data.usenet.NewznabClient(httpClient = get()) }
    single { com.torve.data.usenet.TorBoxUsenetClient(httpClient = get()) }
    single { com.torve.data.usenet.AccountUsenetSourceSettings(
        session = { get<com.torve.presentation.session.AccountSessionCoordinator>() }, api = get(), ids = get()) }
    single { com.torve.data.usenet.ConfiguredUsenetSources(
        newznab = get(), torbox = get(),
        readSettings = { get<com.torve.data.usenet.AccountUsenetSourceSettings>().read() },
        currentOwner = { get<UserIdProvider>().currentDataUserId() }) }
    factory {
        com.torve.presentation.pairing.TvPairingSignInViewModel(
            pairingApi = get(),
            authClient = get(),
        )
    }
    single { AccountSessionCoordinator(get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), userIdProvider = get(), householdSyncProvider = { get() }, familyControlsProvider = { get() }, playlistGuides = get()) }

    // Provider-health primitives. Repository hydrates from prefs on first
    // load; the coordinator holds in-memory checker registrations and is
    // populated per platform (desktop/Android wire their own checkers).
    single<com.torve.domain.providerhealth.ProviderHealthRepository> {
        com.torve.data.providerhealth.PrefsBackedProviderHealthRepository(get())
    }
    single {
        val featurePrefs = get<PreferencesRepository>()
        val featureHealth = get<com.torve.domain.providerhealth.ProviderHealthRepository>()
        com.torve.presentation.providerhealth.ProviderHealthCoordinator(get(),
            isProviderEnabled = { key -> featurePrefs.isHealthProviderEnabled(key,
                featureHealth.entries.value.firstOrNull { it.providerKey == key }?.category) })
    }
    // Auto-rerun every checker when SettingsRefreshNotifier ticks
    // (Panda save success, Debrid token rotation, etc.). Both Desktop
    // and Android init launch a single long-running collector.
    single {
        com.torve.presentation.providerhealth.ProviderHealthRefreshOnSettings(
            notifier = get(),
            coordinator = get(),
        )
    }
    single { com.torve.presentation.setup.SetupIntentsViewModel(get()) }

    // â”€â”€ Credential-first setup wizard (Prompt 7B) â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
    // The four IntentValidators delegate to existing clients/state
    // singletons so the wizard's verdict matches what the rest of the
    // app sees. Validators are bound as singles so platform code can
    // resolve them individually (e.g. Debrid validator gets re-run by
    // the recovery card after a transfer-receive lands).
    single<com.torve.presentation.setup.IntentValidator>(
        qualifier = named("setup.validator.debrid"),
    ) {
        com.torve.presentation.setup.DebridIntentValidator(
            providerSource = providerSource@{
                // Pick the first debrid provider the user has a key
                // on file for. Mirrors the resolution order in
                // SettingsViewModel.connectDebrid.
                val store = get<com.torve.domain.integrations.IntegrationSecretStore>()
                val prefs = get<com.torve.domain.repository.PreferencesRepository>()
                val configured = com.torve.domain.model.DebridServiceType.entries
                    .firstOrNull { provider ->
                        val key = store.get(debridSecretKey(provider))
                        !key.isNullOrBlank()
                    }
                if (configured != null) return@providerSource configured
                // Fall back to legacy `debrid_provider` pref string when
                // a key only lives in the legacy slot.
                runCatching {
                    prefs.getString("debrid_provider")
                        ?.let { com.torve.domain.model.DebridServiceType.valueOf(it) }
                }.getOrNull()
            },
            apiKeySource = {
                val store = get<com.torve.domain.integrations.IntegrationSecretStore>()
                val prefs = get<com.torve.domain.repository.PreferencesRepository>()
                val configured = com.torve.domain.model.DebridServiceType.entries
                    .firstNotNullOfOrNull { provider ->
                        store.get(debridSecretKey(provider))?.takeIf { it.isNotBlank() }
                    }
                configured
                    ?: runCatching { prefs.getString("debrid_api_key") }.getOrNull()
            },
            debridClient = get(),
        )
    }
    single<com.torve.presentation.setup.IntentValidator>(
        qualifier = named("setup.validator.iptv"),
    ) {
        com.torve.presentation.setup.IptvIntentValidator(
            stateSource = { get<ChannelsViewModel>().state.value },
        )
    }
    single<com.torve.presentation.setup.IntentValidator>(
        qualifier = named("setup.validator.plex_jellyfin"),
    ) {
        com.torve.presentation.setup.PlexJellyfinIntentValidator(
            serverUrlSource = {
                val prefs = get<com.torve.domain.repository.PreferencesRepository>()
                val plex = runCatching { prefs.getString("plex_server_url") }.getOrNull()
                if (!plex.isNullOrBlank()) plex
                else runCatching { prefs.getString("jellyfin_server_url") }.getOrNull()
            },
            tokenSource = {
                val store = get<com.torve.domain.integrations.IntegrationSecretStore>()
                val plexToken = runCatching {
                    store.get(com.torve.domain.integrations.IntegrationSecretKey.PLEX_ACCESS_TOKEN)
                }.getOrNull()
                if (!plexToken.isNullOrBlank()) plexToken
                else runCatching {
                    store.get(com.torve.domain.integrations.IntegrationSecretKey.JELLYFIN_API_KEY)
                }.getOrNull()
            },
            service = get(),
        )
    }
    single<com.torve.presentation.setup.IntentValidator>(
        qualifier = named("setup.validator.usenet"),
    ) {
        com.torve.presentation.setup.UsenetIntentValidator(
            stateSource = { get<com.torve.presentation.panda.PandaConfigStateStore>().current },
        )
    }
    single {
        com.torve.presentation.setup.SetupWizardCoordinator(
            prefs = get(),
            validators = mapOf(
                com.torve.presentation.setup.SetupIntent.DEBRID to
                    get<com.torve.presentation.setup.IntentValidator>(
                        qualifier = named("setup.validator.debrid"),
                    ),
                com.torve.presentation.setup.SetupIntent.IPTV to
                    get<com.torve.presentation.setup.IntentValidator>(
                        qualifier = named("setup.validator.iptv"),
                    ),
                com.torve.presentation.setup.SetupIntent.PLEX_JELLYFIN to
                    get<com.torve.presentation.setup.IntentValidator>(
                        qualifier = named("setup.validator.plex_jellyfin"),
                    ),
                com.torve.presentation.setup.SetupIntent.USENET to
                    get<com.torve.presentation.setup.IntentValidator>(
                        qualifier = named("setup.validator.usenet"),
                    ),
            ),
            healthRows = get<com.torve.domain.providerhealth.ProviderHealthRepository>().entries,
        )
    }

    // Phase 3 Sub-pass 1 — credential-transfer apply path. The
    // protocol and crypto engine binding lives per-platform (desktop
    // wires JvmTransferCryptoEngine + SecretsTransferProtocol).
    single { com.torve.domain.transfer.ConsumedNonceStore(prefs = get()) }
    single<com.torve.domain.transfer.ConfigKeyAllowlist> {
        com.torve.domain.transfer.DefaultConfigKeyAllowlist()
    }
    single {
        com.torve.domain.transfer.SecretsTransferApplier(
            secretStore = get(),
            nonceStore = get(),
            prefsRepo = get(),
            configKeyAllowlist = get(),
            channelRepo = get(),
        )
    }
    // Phase 3 — backend relay client for credential transfer. Binding
    // here is platform-agnostic; if the backend lacks `/api/v1/transfer/*`,
    // the client returns Unavailable and the UI degrades to manual paste.
    single<com.torve.data.transfer.TransferRelayApi> {
        com.torve.data.transfer.KtorTransferRelayApi(
            httpClient = get(),
            baseUrlProvider = { com.torve.data.auth.AuthClient.DEFAULT_BASE_URL },
        )
    }

    // Cross-platform sender + receiver VMs for credential transfer.
    // Both delegate platform-specific X25519 keypair gen + AEAD to the
    // injected SecretsTransferProtocol (engine bound per platform).
    //
    // Diagnostics + telemetry: the singletons below are shared between
    // both VMs and the diagnostics screen so the "last attempt" pill is
    // the same value the VMs reported.
    single { com.torve.presentation.transfer.TransferAttemptTracker() }
    // Cross-platform "an import just landed" broadcast. Receiver VM
    // emits on Success; recovery surfaces observe to recompute.
    single { com.torve.presentation.transfer.TransferImportCompletionNotifier() }
    // Recovery-card state for the "Restore setup from another device"
    // card surfaced on every platform's Settings entry.
    single {
        com.torve.presentation.providerhealth.ProviderHealthRecoveryStateProvider(
            secretStore = get(),
        )
    }
    factory {
        // Platform tag — read from DeviceIdProvider so we don't need an
        // expect/actual just for a string.
        val platformTag = runCatching { get<com.torve.domain.device.DeviceIdProvider>().getPlatform() }
            .getOrElse { "unknown" }
        com.torve.presentation.transfer.SecretsTransferSenderViewModel(
            protocol = get(),
            secretStore = get(),
            deviceIdProvider = get(),
            prefsRepo = get(),
            configKeyAllowlist = get(),
            relayApi = get(),
            accessTokenProvider = { get<com.torve.data.auth.AuthClient>().getValidAccessToken() },
            telemetry = get(),
            attemptTracker = get(),
            platform = platformTag,
            channelRepo = get(),
        )
    }
    factory {
        val platformTag = runCatching { get<com.torve.domain.device.DeviceIdProvider>().getPlatform() }
            .getOrElse { "unknown" }
        com.torve.presentation.transfer.SecretsTransferReceiverViewModel(
            protocol = get(),
            applier = get(),
            nonceStore = get(),
            relayApi = get(),
            accessTokenProvider = { get<com.torve.data.auth.AuthClient>().getValidAccessToken() },
            deviceIdProvider = get(),
            telemetry = get(),
            attemptTracker = get(),
            completionNotifier = get(),
            platform = platformTag,
        )
    }
    factory {
        com.torve.presentation.transfer.TransferDiagnosticsCollector(
            cryptoEngine = getOrNull(),
            authClient = getOrNull(),
            relayApi = getOrNull(),
            tracker = get(),
        )
    }

    // Source-availability primitives — Phase 3 Slice A + Prompt 8.
    // Real providers covering every "owned" playback path the user can
    // launch from a search result. Aggregator fans out in parallel and
    // caches results in-process so re-renders stay cheap.
    single { com.torve.data.sourceavailability.LocalDownloadSourceAvailabilityProvider(get()) }
    single { com.torve.data.sourceavailability.PlexSourceAvailabilityProvider(get()) }
    single { com.torve.data.sourceavailability.JellyfinSourceAvailabilityProvider(get(), get(), get()) }
    // Shared resolver: tmdbId → imdb id. Cached per-process by
    // MetadataRepository — calls TMDB only when the imdb id isn't in
    // the local catalog. Returns null on any failure (the providers
    // treat null as UNCONFIGURED-silent).
    single<suspend (Int, com.torve.domain.model.MediaType) -> String?>(
        qualifier = named("availability.tmdb_to_imdb"),
    ) {
        val metadata = get<com.torve.domain.repository.MetadataRepository>()
        ({ tmdbId, mediaType ->
            val type = if (mediaType == com.torve.domain.model.MediaType.SERIES) "tv" else "movie"
            runCatching {
                if (metadata is MetadataRepositoryImpl) metadata.availabilityImdbId(type, tmdbId)
                else metadata.getDetail(type, tmdbId).imdbId
            }.getOrNull()
        })
    }
    single<suspend (Int, com.torve.domain.model.MediaType) -> String?>(
        qualifier = named("availability.tmdb_to_title"),
    ) {
        val metadata = get<com.torve.domain.repository.MetadataRepository>()
        ({ tmdbId, mediaType ->
            val type = if (mediaType == com.torve.domain.model.MediaType.SERIES) "tv" else "movie"
            runCatching { metadata.getDetail(type, tmdbId) }.getOrNull()?.title
        })
    }
    single {
        val prefs = get<com.torve.domain.repository.PreferencesRepository>()
        com.torve.data.sourceavailability.DebridCacheSourceAvailabilityProvider(
            streamRepository = get(),
            secretStore = get(),
            tmdbToImdbResolver = get(qualifier = named("availability.tmdb_to_imdb")),
            isProviderEnabled = { provider ->
                prefs.readPandaDebridActivationSnapshot().isEnabled(provider.pandaProviderId())
            },
        )
    }
    single {
        com.torve.data.sourceavailability.StremioAddonSourceAvailabilityProvider(
            addonRepository = get(),
            streamRepository = get(),
            tmdbToImdbResolver = get(qualifier = named("availability.tmdb_to_imdb")),
        )
    }
    single {
        com.torve.data.sourceavailability.UsenetReadySourceAvailabilityProvider(
            streamRepository = get(),
            pandaStateSource = { get<com.torve.presentation.panda.PandaConfigStateStore>().current },
            tmdbToImdbResolver = get(qualifier = named("availability.tmdb_to_imdb")),
        )
    }
    single { com.torve.presentation.channels.ChannelsStateRelay() }
    single {
        com.torve.data.sourceavailability.IptvLiveSourceAvailabilityProvider(
            channelsStateSource = {
                get<com.torve.presentation.channels.ChannelsStateRelay>().snapshot()
            },
            titleSource = get(qualifier = named("availability.tmdb_to_title")),
        )
    }
    single {
        com.torve.data.sourceavailability.WatchHistorySourceAvailabilityProvider(
            repository = get(),
        )
    }
    single<com.torve.domain.sourceavailability.SourceAvailabilityAggregator> {
        com.torve.data.sourceavailability.DefaultSourceAvailabilityAggregator(
            providers = listOf(
                get<com.torve.data.sourceavailability.LocalDownloadSourceAvailabilityProvider>(),
                get<com.torve.data.sourceavailability.PlexSourceAvailabilityProvider>(),
                get<com.torve.data.sourceavailability.JellyfinSourceAvailabilityProvider>(),
                get<com.torve.data.sourceavailability.DebridCacheSourceAvailabilityProvider>(),
                get<com.torve.data.sourceavailability.StremioAddonSourceAvailabilityProvider>(),
                get<com.torve.data.sourceavailability.UsenetReadySourceAvailabilityProvider>(),
                get<com.torve.data.sourceavailability.IptvLiveSourceAvailabilityProvider>(),
                get<com.torve.data.sourceavailability.WatchHistorySourceAvailabilityProvider>(),
            ),
        )
    }

    // â”€â”€ IPTV recording / EPG correction (Prompt 10 / 10B) â”€â”€â”€â”€â”€â”€â”€
    // Repository binding lives per-platform (desktop uses
    // FileBackedRecordingRepository); shared keeps the scheduler
    // single + presentation VMs + the EPG correction repo.
    single {
        com.torve.data.recording.EpgCorrectionRepository(prefs = get())
    }
    single<com.torve.domain.recording.SeriesPassResolver> {
        val channels = get<com.torve.domain.repository.ChannelRepository>()
        val recordings = get<com.torve.domain.recording.RecordingRepository>()
        com.torve.domain.recording.EpgSeriesPassResolver(
            programmesForChannel = { playlistId, channelId ->
                val channel = channels.getChannels(playlistId).firstOrNull {
                    it.url == channelId ||
                        it.tvgId == channelId ||
                        com.torve.domain.model.channelMatchesIdentity(it, channelId)
                }
                channels.getProgrammes(
                    channel?.let { com.torve.domain.model.stableChannelId(it) } ?: channelId,
                )
            },
            existingRecordingsForPass = { passId ->
                recordings.listAll().filter { it.seriesPassId == passId }
            },
            channelNameForId = { playlistId, channelId ->
                channels.getChannels(playlistId).firstOrNull {
                    it.url == channelId ||
                        it.tvgId == channelId ||
                        com.torve.domain.model.channelMatchesIdentity(it, channelId)
                }?.name
            },
            streamUrlForChannelId = { playlistId, channelId ->
                channels.getChannels(playlistId).firstOrNull {
                    it.url == channelId ||
                        it.tvgId == channelId ||
                        com.torve.domain.model.channelMatchesIdentity(it, channelId)
                }?.url
            },
        )
    }
    single {
        com.torve.domain.recording.RecordingScheduler(
            repository = get(),
            passResolver = get(),
        )
    }
    single {
        com.torve.data.recording.RecordingSeriesPassStore(preferences = get())
    }
    single {
        com.torve.presentation.recording.RecordingsViewModel(
            scheduler = get(),
            repository = get(),
            // Starter is platform-supplied; default no-op when no
            // RecordingStarter single is registered (e.g. on iOS
            // before recording lands there).
            starter = getOrNull()
                ?: object : com.torve.presentation.recording.RecordingStarter {},
            seriesPassStore = get(),
        )
    }
    single {
        com.torve.presentation.recording.EpgCorrectionViewModel(
            repository = get(),
        )
    }

    // â”€â”€ LAN hub registry (Prompt 9 / 9B) â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
    // Backend-assisted discovery + secret fetch. Shared between desktop
    // (publisher) and TV / mobile (consumer). Defensive: every call
    // degrades gracefully on a missing backend.
    single {
        com.torve.data.lanlibrary.LanHubRegistryApi(
            httpClient = get(),
            authClient = get<com.torve.data.auth.AuthClient>(),
        )
    }
    single {
        com.torve.presentation.lanlibrary.LanHubDiscovery(
            registry = get(),
        )
    }
    single {
        com.torve.data.lanlibrary.LanLibraryHttpClient(httpClient = get())
    }
    single {
        com.torve.presentation.lanlibrary.LanLibraryConsumer(
            registry = get(),
            httpClient = get(),
        )
    }

    // â”€â”€ TV-Home outcome aggregator + one-click router (Prompt 11B) â”€â”€
    // Consumed by the Android TV layer. Pure presentation — no Compose
    // deps so the wiring stays unit-testable.
    single {
        com.torve.presentation.tvhome.TvHomeOutcomeViewModel(
            homeViewModel = get(),
            availabilityAggregator = get(),
            lanLibraryConsumer = get(),
            providerHealthCoordinator = get(),
        )
    }
    single {
        com.torve.presentation.tvhome.TvHomePlaybackRouter(
            downloadRepository = get(),
        )
    }

    // Use Cases
    factory { GetRecommendationsUseCase(get(), get(), get(), get(), get(), get()) }
    factory { MoodMatcher(get()) }

    // ViewModels — singletons share state across screens (e.g. TvRoot â†” TvIptvScreen).
    // The database is pre-warmed on a background thread in TorveApp.onCreate so the
    // first koinInject() doesn't block the main thread with schema DDL.
    single { HomeViewModel(get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), searchLists = get()) }
    single {
        val personalCatalogue = if (com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly)
            get<MetadataRepository>(named("personalAiCatalogue")) else null
        SearchViewModel(
            metadataRepo = get(),
            prefsRepo = get(),
            contentPolicyRepository = get(),
            contentPolicyFilter = get(),
            invalidationCoordinator = get(),
            ratingsEnricher = get(),
            integrationSecretStore = get(),
            profileRepository = get(),
            aiResolver = com.torve.presentation.search.ConfiguredSearchAiResolver(
                get(), get(), get(),
                personalCatalogueSearch = personalCatalogue?.let { KeywordSearchService(get(), it) },
                personalCatalogueConfigured = {
                    val configured = get<com.torve.data.metadata.TmdbUserCredentials>().read() != null
                    if (configured) {
                        get<TmdbApiClient>(named("personalAiTmdbApi")).contentLanguage = get<TmdbApiClient>().contentLanguage
                    }
                    configured
                },
            ),
            personalAiCatalogue = personalCatalogue,
        )
    }
    factory {
        DetailViewModel(
            get(), get(), get(), get(), get(), get(), get(), get(), get(),
            get(), get(), get(), get(), get(), get(), get(), get(),
            usenetWarmCoordinator = get(),
            usenetResolveCoordinator = get(),
            usenetJobPoller = get(),
            telemetry = get(),
            watchStateRemoteSource = getOrNull(),
            sourceTrackInspector = getOrNull(),
            libraryRequestMonitor = getOrNull(),
            watchSessionRecorder = get(),
            mediaLifecycleService = getOrNull(),
            profileRepository = get(),
            extensionDetailRepository = if (!com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly) get() else null,
        ).also { vm ->
            // Every platform uses the same saved accounts and stream preferences.
            // Resolve lazily so constructing a detail screen cannot create a cycle.
            vm.setSettingsProvider { get<SettingsViewModel>() }
        }
    }
    factory { com.torve.presentation.library.ServerLibraryViewModel(get(), get(), get(), get()) }
    factory { PersonViewModel(get(), get(), get(), get(), family = get()) }
    single {
        SettingsViewModel(
            get(), get(), get(), get(), get(), get(), get(), get(), get(), get(),
            get(), get(), get(), get(), get(), get(), get(), get(), get(), get(),
            get(),
            mediaLifecycleService = getOrNull(),
            simklSyncService = get(),
            configuredUsenet = get(),
            embyLibrary = get(),
            householdSync = get(),
            plexAccount = get(),
        ).also { vm ->
            // Wire integration save callback — breaks circular dep by using lazy resolution.
            vm.onOptionalFeaturesChanged = { get<com.torve.presentation.providerhealth.ProviderHealthCoordinator>().reconcileDisabledProviders() }
            vm.onIntegrationSaved = { type, credential, label, config ->
                get<AccountSessionCoordinator>().saveIntegrationToBackend(type, credential, label, config)
            }
            vm.onIntegrationDeleted = { type ->
                get<AccountSessionCoordinator>().deleteIntegrationFromBackend(type)
            }
            // Sync app language → TMDB content language.
            val tmdb = get<TmdbApiClient>()
            vm.onLanguageChanged = { language ->
                tmdb.contentLanguage = language.code.takeIf { it != "en" }
            }
            // Initial language is set from prefs in the TmdbApiClient single{} block.
            // The SettingsViewModel init loads it async and will call onLanguageChanged.
        }
    }
    factory {
        AddonViewModel(
            get(),
            get(),
            get(),
            addonPolicyRepository = get(),
            pandaClient = get(),
            integrationSecretStore = get(),
        )
    }
    single { com.torve.data.panda.PandaApiClient(get(), get()) }
    // Singleton mirror so provider-health checkers can read the latest Panda config.
    single { com.torve.presentation.panda.PandaConfigStateStore() }
    // Keep one account-scoped activation projection so startup, mobile, TV, and
    // desktop cannot race independent cached copies of the same Panda config.
    single {
        com.torve.presentation.panda.PandaSetupViewModel(
            get(), get(), get(), get(), get(), get(), get(), get(),
            configStateStore = get(),
            userIdProvider = get(),
        )
    }
    // NzbDAV / Usenet-resolver data layer. Talks only to the Torve backend;
    // never speaks raw NzbDAV/WebDAV/SABnzbd. Settings VM + warm/resolve
    // coordinators land in later prompts and inject UsenetRepository.
    single {
        com.torve.data.usenet.UsenetApi(
            httpClient = get(),
            authClient = get(),
            baseUrlProvider = { com.torve.data.auth.AuthClient.DEFAULT_BASE_URL },
            installationIdProvider = { get<com.torve.domain.device.DeviceIdProvider>().getDeviceId() },
            parentGrantProvider = { get<com.torve.data.profile.FamilyControls>().parentGrant() },
        )
    }
    factory {
        com.torve.presentation.integrations.AutomationSettingsViewModel(get(), get(), get(), get())
    }
    factory {
        com.torve.presentation.integrations.AutomationAdministrationViewModel(get(), get())
    }
    single {
        com.torve.data.support.SupportApi(
            httpClient = get(),
            authClient = get(),
            baseUrlProvider = { com.torve.data.auth.AuthClient.DEFAULT_BASE_URL },
            installationIdProvider = { get<com.torve.domain.device.DeviceIdProvider>().getDeviceId() },
        )
    }
    single<com.torve.data.usenet.UsenetRepository> {
        com.torve.data.usenet.UsenetRepositoryImpl(
            api = get(),
            secretStore = get(),
        )
    }
    // Analytics surface. Default is a no-op sink — feature code can emit
    // safely and a real backend integration can swap this without VM or
    // coordinator changes. See com.torve.domain.telemetry.TelemetryEmitter.
    //
    // Prompt 12 hardening: every selected sink is wrapped in
    // [RedactingTelemetryEmitter] so a future production sink inherits
    // redaction without per-call-site care. The platform module overrides
    // this binding when it can read TORVE_TELEMETRY_SINK from the env;
    // otherwise we default to the wrapped NoOp.
    single<com.torve.domain.telemetry.TelemetryEmitter> {
        com.torve.domain.telemetry.RedactingTelemetryEmitter(
            com.torve.domain.telemetry.CompositeTelemetryEmitter(
                listOf(
                    com.torve.domain.telemetry.NoOpTelemetryEmitter(),
                    com.torve.data.telemetry.StreamPathBackendTelemetryEmitter(get<com.torve.data.telemetry.StreamPathTelemetryApi>()),
                ),
            ),
        )
    }
    factory {
        com.torve.presentation.usenet.NzbdavSetupViewModel(
            repository = get(),
            secretStore = get(),
        )
    }
    single { com.torve.domain.streams.UsenetWarmCoordinator(repository = get(), telemetry = get()) }
    single { com.torve.domain.streams.UsenetResolveCoordinator(repository = get(), telemetry = get()) }
    single { com.torve.domain.streams.UsenetJobPoller(repository = get(), telemetry = get()) }
    single {
        ChannelsViewModel(
            channelRepo = get(),
            prefsRepo = get(),
            localSettingsRepo = get(),
            catchupResolver = get(),
            backgroundDispatcher = com.torve.util.ioDispatcher,
            playlistBackup = get(),
            settingsRefreshNotifier = get(),
            // Prompt 10C: apply persisted EPG corrections at guide
            // build time + emit health to drive the stale banner.
            epgCorrectionRepository = get(),
            epgCorrectionViewModel = get(),
            stateRelay = get(), family = get(), playlistGuides = get(),
        )
    }
    factory {
        CalendarViewModel(
            traktApi = get(),
            tokenStore = get(),
            prefsRepo = get(), family = get(),
        )
    }
    factory { DownloadViewModel(get(), contentPolicyRepository = get(), contentPolicyFilter = get()) }
    factory { DownloadCatalogueViewModel(get(), get(), get(), get(), contentPolicyRepository = get(), contentPolicyFilter = get()) }
    factory { ProfileViewModel(profileRepo = get(), family = get()) }
    single { com.torve.data.profile.FamilySourceProvisioner(get(), get(), get(), get()) }
    single { com.torve.data.profile.ProfileConnectionCopier(get(), get(), get(), get(), get(), get()) }
    factory { com.torve.presentation.profile.FamilyControlsViewModel(get(), get(), { MetadataRepositoryImpl(get<TmdbApiClient>()) }, { get() }, { get() }, { get() }, provisionSources = { id, rules -> get<com.torve.data.profile.FamilySourceProvisioner>().provision(id, rules) }, copier = get(), syncProfiles = { get<com.torve.data.profile.HouseholdSyncService>().refresh(force = true) }) }
    // Singleton so NavGraph, PaywallScreen, and all other screens share
    // the same premium state — avoids stale locks after purchase/login.
    single {
        SubscriptionViewModel(
            subscriptionRepo = get(),
            rebateCodeApi = get(),
            deviceIdProvider = get(),
            authClient = get(),
            entitlementApi = get(),
            billingApi = get(),
            prefsRepo = get(),
            strings = get(),
            deviceRegistrationNotifier = get(),
        )
    }
    factoryOf(::DeviceGovernanceViewModel)
    factory { SetupWizardViewModel(get(), get(), get(), get(), get(), get(), get(), get(), get(), get()) }
    single { WatchlistViewModel(get(), get(), get(), get(), get()) }
    factory { DiscoverViewModel() }
    factoryOf(::MoodMatcherViewModel)
    factoryOf(::MdbListViewModel)
    factoryOf(::StatsViewModel)
    factoryOf(::WatchStatsViewModel)
    factory {
        SeeAllViewModel(
            metadataRepo = get(),
            watchHistoryRepo = get(),
            watchlistRepo = get(),
            prefsRepo = get(),
            watchProgressRepo = get(),
            contentPolicyRepository = get(),
            contentPolicyFilter = get(),
            invalidationCoordinator = get(),
            ratingsEnricher = getOrNull(),
            integrationSecretStore = getOrNull(),
            traktApi = getOrNull(), searchLists = get(),
            addonCatalogPage = { shelfId, offset ->
                get<com.torve.data.addon.CatalogAggregator>().shelfPage(
                    get<com.torve.domain.repository.AddonRepository>().getInstalledAddons(), shelfId, offset)
            },
            extensionGenrePage = { type, key, offset ->
                get<com.torve.data.metadata.ExtensionMetadataRepository>().genrePage(type, key, offset)
            },
        )
    }
    factory { SensitiveMaterialSettingsViewModel(get()) }
    // One paged library cache is shared by TV/mobile surfaces. Recreating this
    // per composition can download the same large Jellyfin library repeatedly.
    single { com.torve.presentation.jellyfin.JellyfinBrowserViewModel(get(), get(), family = get()) }
    factory {
        com.torve.presentation.library.PermanentLibraryViewModel(
            lifecycleService = get(),
            instanceRepository = get(),
            adminClient = get(),
            telemetry = get(),
            metadataRepository = get(),
            requestMonitor = get(),
            featurePreferences = get(),
        )
    }
}

/**
 * Per-provider secret key. Same mapping as DesktopProviderHealthInit /
 * AndroidProviderHealthInit; lifted here so the DebridIntentValidator
 * single can resolve a provider without pulling in either platform init.
 */
private fun debridSecretKey(
    provider: com.torve.domain.model.DebridServiceType,
): com.torve.domain.integrations.IntegrationSecretKey = when (provider) {
    com.torve.domain.model.DebridServiceType.REAL_DEBRID ->
        com.torve.domain.integrations.IntegrationSecretKey.DEBRID_API_KEY_REAL_DEBRID
    com.torve.domain.model.DebridServiceType.ALL_DEBRID ->
        com.torve.domain.integrations.IntegrationSecretKey.DEBRID_API_KEY_ALL_DEBRID
    com.torve.domain.model.DebridServiceType.PREMIUMIZE ->
        com.torve.domain.integrations.IntegrationSecretKey.DEBRID_API_KEY_PREMIUMIZE
    com.torve.domain.model.DebridServiceType.TORBOX ->
        com.torve.domain.integrations.IntegrationSecretKey.DEBRID_API_KEY_TORBOX
}
