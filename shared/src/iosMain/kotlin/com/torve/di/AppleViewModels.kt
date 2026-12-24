package com.torve.di

import com.torve.data.auth.UserIdProvider
import com.torve.data.auth.withPersonalDataScope
import com.torve.domain.model.Download
import com.torve.presentation.settings.OptionalAppFeature
import com.torve.presentation.settings.isAppFeatureEnabled
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Resolve exported shared types in Kotlin so Swift never resolves implementation classes. */
object AppleViewModels {
    @OptIn(kotlin.experimental.ExperimentalNativeApi::class)
    private val isAppleTV = kotlin.native.Platform.osFamily == kotlin.native.OsFamily.TVOS
    init { com.torve.data.account.AccountAwarePreferencesRepository.tvGuestSettings = isAppleTV }
    fun enableLiveLineupMaintenance() {
        com.torve.presentation.channels.ChannelsViewModel.systemManagesLiveLineup = true
    }

    /** One sequential pass. The native expiration handler can cancel downloads and XML parsing. */
    fun refreshDueGuides(
        restoreSession: Boolean,
        lineupUpdated: (String) -> Unit,
        updated: (String) -> Unit,
        finished: (Boolean) -> Unit,
    ): Closeable {
        val job = CoroutineScope(Dispatchers.Main).launch {
            var success = false
            try {
                success = withContext(Dispatchers.Default) {
                    val koin = KoinHelper.getKoin()
                    val ids = koin.get<UserIdProvider>()
                    if (restoreSession && !ids.isSignedIn()) auth().getAuthenticatedUser()
                    if (!ids.isSignedIn()) return@withContext true
                    val prefs = koin.get<com.torve.domain.repository.PreferencesRepository>()
                    if (!prefs.isAppFeatureEnabled(OptionalAppFeature.CHANNELS)) return@withContext true
                    val repo = koin.get<com.torve.domain.repository.ChannelRepository>()
                    val family = koin.get<com.torve.data.profile.FamilyControls>()
                    family.initialize()
                    val owner = ids.currentDataUserIdOrNull() ?: return@withContext true
                    val session = family.sessionKey()
                    fun current() = ids.currentDataUserIdOrNull() == owner && family.sessionKey() == session
                    var complete = true
                    for (playlist in repo.getPlaylists()) {
                        ensureActive()
                        if (!current()) return@withContext false
                        try {
                            val changed = com.torve.data.replays.whenPlaybackIdle {
                                current() && repo.refreshLiveChannelsIfDue(playlist.id, owner)
                            }
                            if (changed) withContext(Dispatchers.Main) { if (current()) lineupUpdated(playlist.id) }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // Even when the lineup is unavailable the existing channels may have a working guide.
                            complete = false
                        }
                        if (!current()) return@withContext false
                        try {
                            val refreshed = com.torve.data.replays.whenPlaybackIdle {
                                current() && repo.refreshEpgIfDue(playlist.id, owner)
                            }
                            if (refreshed) {
                                withContext(Dispatchers.Main) { if (current()) updated(playlist.id) }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // A failed playlist must not prevent the others from refreshing.
                            complete = false
                        }
                    }
                    complete
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A locked keychain or offline launch can retry on the next activation.
            } finally {
                finished(success)
            }
        }
        return Closeable(job)
    }

    private val providerHealth by lazy { com.torve.presentation.apple.AppleProviderHealthInit(KoinHelper.getKoin(), isAppleTV) }
    @Throws(Exception::class)
    suspend fun startHealth() = providerHealth.start()
    private val playbackSessions by lazy { com.torve.presentation.apple.ApplePlaybackSessions(KoinHelper.getKoin().get(), KoinHelper.getKoin().get(), KoinHelper.getKoin().get(), KoinHelper.getKoin().get()) }
    private val webReplayCatalogue by lazy { KoinHelper.getKoin().get<com.torve.data.replays.WebReplayCatalogue>() }
    fun webReplays() = webReplayCatalogue
    private val collectionStore by lazy { com.torve.presentation.apple.AppleCollections(KoinHelper.getKoin()) }
    fun collections() = collectionStore
    fun playback() = playbackSessions
    fun defaultRatingPreferences() = com.torve.domain.model.RatingDisplayPrefs()
    fun television() = com.torve.presentation.apple.AppleTvPresenter(KoinHelper.getKoin(), ::catalog, playbackSessions)
    fun nativeFeatures() = com.torve.presentation.apple.AppleNativeFeatures(KoinHelper.getKoin())
    fun libraryBrowser() = com.torve.presentation.apple.AppleLibraryBrowser(KoinHelper.getKoin())
    fun searchCollections() = KoinHelper.getKoin().get<com.torve.presentation.search.SearchCollectionsViewModel>()
    fun familyControls() = KoinHelper.getKoin().get<com.torve.data.profile.FamilyControls>()
    fun familySettings() = KoinHelper.getKoin().get<com.torve.presentation.profile.FamilyControlsViewModel>()
    fun downloads() = KoinHelper.getKoin().get<com.torve.domain.repository.DownloadRepository>()
    @Throws(Exception::class)
    suspend fun enqueueOfflineDownload(download: Download): Download =
        KoinHelper.getKoin().get<UserIdProvider>().withPersonalDataScope { downloads().enqueueDownload(download) }

    @Throws(Exception::class)
    suspend fun completedOfflineDownloads(): List<Download> =
        KoinHelper.getKoin().get<UserIdProvider>().withPersonalDataScope { downloads().getCompletedDownloads() }

    @Throws(Exception::class)
    suspend fun replayDownloads(): List<Download> {
        val koin = KoinHelper.getKoin()
        val filter = koin.get<com.torve.presentation.contentpolicy.ContentPolicyFilter>()
        filter.awaitProfileBoundary()
        return koin.get<UserIdProvider>().withPersonalDataScope {
            val rows = downloads().getAllDownloads().filter(com.torve.data.replays.ReplayDownloads::isReplay)
            filter.filterDownloads(koin.get<com.torve.data.contentpolicy.ContentPolicyRepository>().state.value,
                com.torve.domain.model.ContentAccessContext.LIBRARY_OR_WATCHLIST, rows)
                .filterNot { it.title == com.torve.domain.model.LOCKED_CONTENT_TITLE }
        }
    }

    fun resolve(name: String): Any = when (name) {
        "AddonViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.addon.AddonViewModel>()
        "AutomationSettingsViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.integrations.AutomationSettingsViewModel>()
        "CalendarViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.calendar.CalendarViewModel>()
        "ChannelsViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.channels.ChannelsViewModel>()
        "DetailViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.detail.DetailViewModel>()
        "DeviceGovernanceViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.device.DeviceGovernanceViewModel>()
        "DiscoverViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.discover.DiscoverViewModel>()
        "DownloadCatalogueViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.download.DownloadCatalogueViewModel>()
        "DownloadViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.download.DownloadViewModel>()
        "HomeViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.home.HomeViewModel>()
        "MdbListViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.mdblist.MdbListViewModel>()
        "MoodMatcherViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.mood.MoodMatcherViewModel>()
        "NzbdavSetupViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.usenet.NzbdavSetupViewModel>()
        "PandaSetupViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.panda.PandaSetupViewModel>()
        "PersonViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.detail.PersonViewModel>()
        "ProfileViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.profile.ProfileViewModel>()
        "ProviderHealthRecoveryStateProvider" -> KoinHelper.getKoin().get<com.torve.presentation.providerhealth.ProviderHealthRecoveryStateProvider>()
        "ProviderHealthCoordinator" -> KoinHelper.getKoin().get<com.torve.presentation.providerhealth.ProviderHealthCoordinator>()
        "SearchViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.search.SearchViewModel>()
        "SecretsTransferReceiverViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.transfer.SecretsTransferReceiverViewModel>()
        "SecretsTransferSenderViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.transfer.SecretsTransferSenderViewModel>()
        "SeeAllViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.seeall.SeeAllViewModel>()
        "SettingsViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.settings.SettingsViewModel>()
        "SetupWizardCoordinator" -> KoinHelper.getKoin().get<com.torve.presentation.setup.SetupWizardCoordinator>()
        "SetupWizardViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.setup.SetupWizardViewModel>()
        "StatsViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.stats.StatsViewModel>()
        "SubscriptionViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.subscription.SubscriptionViewModel>()
        "TransferDiagnosticsCollector" -> KoinHelper.getKoin().get<com.torve.presentation.transfer.TransferDiagnosticsCollector>()
        "TransferImportCompletionNotifier" -> KoinHelper.getKoin().get<com.torve.presentation.transfer.TransferImportCompletionNotifier>()
        "WatchHistoryRepository" -> KoinHelper.getKoin().get<com.torve.domain.repository.WatchHistoryRepository>()
        "WatchProgressRepository" -> KoinHelper.getKoin().get<com.torve.domain.repository.WatchProgressRepository>()
        "WatchlistViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.watchlist.WatchlistViewModel>()
        "WatchingHubViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.watching.WatchingHubViewModel>()
        "TraktListsViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.lists.TraktListsViewModel>()
        "CatalogGroupRepository" -> KoinHelper.getKoin().get<com.torve.data.catalog.CatalogGroupRepository>()
        "ServerLibraryViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.library.ServerLibraryViewModel>()
        "ServerLibrary" -> KoinHelper.getKoin().get<com.torve.data.integrations.ServerLibrary>()
        "EmbyLibrary" -> KoinHelper.getKoin().get<com.torve.data.integrations.EmbyLibrary>()
        "JellyfinBrowserViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.jellyfin.JellyfinBrowserViewModel>()
        "MediaFavoritesRepository" -> KoinHelper.getKoin().get<com.torve.domain.repository.MediaFavoritesRepository>()
        "TvPairingSignInViewModel" -> KoinHelper.getKoin().get<com.torve.presentation.pairing.TvPairingSignInViewModel>()
        else -> error("Unknown shared view model")
    }
    fun auth() = KoinHelper.getKoin().get<com.torve.data.auth.AuthClient>()
    /** Match Android's saved scope, or its account/device default for a new Seerr setup. */
    @Throws(Exception::class)
    suspend fun seerrStorageMode(): com.torve.domain.integrations.IntegrationStorageMode {
        val secrets = KoinHelper.getKoin().get<com.torve.domain.integrations.IntegrationSecretStore>()
        val key = com.torve.domain.integrations.IntegrationSecretKey.SEERR_API_KEY
        return if (!secrets.get(key).isNullOrBlank()) secrets.getStorageMode(key)
        else if (auth().authUserFlow.value != null) com.torve.domain.integrations.IntegrationStorageMode.ACCOUNT
        else com.torve.domain.integrations.IntegrationStorageMode.DEVICE_ONLY
    }
    fun accountSession() = KoinHelper.getKoin().get<com.torve.presentation.session.AccountSessionCoordinator>()
    @Throws(Exception::class)
    suspend fun exportLibraryBackup(expectedAccount: String): String = KoinHelper.getKoin().get<com.torve.data.profile.HouseholdSyncService>().exportLibraryBackup(expectedAccount)
    @Throws(Exception::class)
    suspend fun restoreLibraryBackup(payload: String, expectedAccount: String) = KoinHelper.getKoin().get<com.torve.data.profile.HouseholdSyncService>().restoreLibraryBackup(payload, expectedAccount)
    fun keywordSearch() = KoinHelper.getKoin().get<com.torve.data.ai.KeywordSearchService>()
    fun catalog(type: String) = com.torve.presentation.catalog.CatalogViewModel(
        metadataRepo = KoinHelper.getKoin().get(), mediaType = type,
        watchProgressRepo = KoinHelper.getKoin().get(), keywordSearchService = KoinHelper.getKoin().get(),
        prefsRepo = KoinHelper.getKoin().get(), ratingsEnricher = KoinHelper.getKoin().get(),
        integrationSecretStore = KoinHelper.getKoin().get(), contentPolicyRepository = KoinHelper.getKoin().get(),
        contentPolicyFilter = KoinHelper.getKoin().get(), invalidationCoordinator = KoinHelper.getKoin().get())
    fun streamingCatalog(type: String, providerIds: List<Int>) = com.torve.presentation.catalog.CatalogViewModel(
        metadataRepo = KoinHelper.getKoin().get(), mediaType = type,
        prefsRepo = KoinHelper.getKoin().get(), ratingsEnricher = KoinHelper.getKoin().get(),
        integrationSecretStore = KoinHelper.getKoin().get(), contentPolicyRepository = KoinHelper.getKoin().get(),
        contentPolicyFilter = KoinHelper.getKoin().get(), invalidationCoordinator = KoinHelper.getKoin().get(),
        initialProviderId = -1, initialProviderName = "Favourite services",
        initialProviderGroup = com.torve.presentation.home.streamingServiceNames.filterKeys { it in providerIds })
    fun providerCatalog(type: String, providerId: Int, providerName: String) = com.torve.presentation.catalog.CatalogViewModel(
        metadataRepo = KoinHelper.getKoin().get(), mediaType = type,
        prefsRepo = KoinHelper.getKoin().get(), ratingsEnricher = KoinHelper.getKoin().get(),
        integrationSecretStore = KoinHelper.getKoin().get(), contentPolicyRepository = KoinHelper.getKoin().get(),
        contentPolicyFilter = KoinHelper.getKoin().get(), invalidationCoordinator = KoinHelper.getKoin().get(),
        initialProviderId = providerId, initialProviderName = providerName)
}
