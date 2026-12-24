package com.torve.android.di

import com.torve.platform.DatabaseDriverFactory
import com.torve.platform.NetworkMonitor
import com.torve.android.device.AndroidDeviceIdProvider
import com.torve.android.i18n.AndroidPurchaseStringResolver
import com.torve.android.premium.PremiumActionGate
import com.torve.android.security.AndroidKeystoreSecretStore
import com.torve.android.security.AndroidClientTrustSignalProvider
import com.torve.android.security.AndroidSyncPayloadEncryptor
import com.torve.android.security.AndroidTransferCryptoEngine
import com.torve.android.sync.SyncCoordinator
import com.torve.android.sync.SyncCoordinatorWatchStateRemoteSource
import com.torve.android.sync.network.TorveSyncApiClient
import com.torve.domain.device.DeviceIdProvider
import com.torve.domain.integrations.WatchStateRemoteSource
import com.torve.domain.integrations.IntegrationSecretStore
import com.torve.domain.security.SecureStorage
import com.torve.domain.security.SyncPayloadEncryptor
import com.torve.presentation.subscription.PurchaseStringResolver
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

/** The time zone names the country better than the language: many people use a device in English. */
private fun deviceCountry(): String? {
    val zone = runCatching { android.icu.util.TimeZone.getRegion(java.util.TimeZone.getDefault().id) }.getOrNull()
    return listOf(zone, java.util.Locale.getDefault().country)
        .firstOrNull { code -> code?.length == 2 && code.all(Char::isLetter) }
}

val androidAppModule = module {
    single { com.torve.presentation.channels.CountryImport(::deviceCountry) }
    single { ActiveProfileIdCache.observing(get()) }
    single {
        com.torve.data.auth.UserIdProvider(
            activeProfileIdProvider = { accountId -> get<ActiveProfileIdCache>().current(accountId) },
            authClientProvider = { get() },
        )
    }
    single { com.torve.android.player.AndroidSourceTrackInspector(androidContext(), get()) }
    single<com.torve.data.addon.SourceTrackInspector> { get<com.torve.android.player.AndroidSourceTrackInspector>() }
    single { DatabaseDriverFactory(androidContext()) }
    single { NetworkMonitor(androidContext()) }
    single { AndroidKeystoreSecretStore(androidContext()) }
    single<IntegrationSecretStore> { com.torve.domain.integrations.ProfileScopedSecretStore(get<AndroidKeystoreSecretStore>(), get<com.torve.data.auth.UserIdProvider>()) }
    single<SecureStorage> { get<AndroidKeystoreSecretStore>() }
    single<SyncPayloadEncryptor> { AndroidSyncPayloadEncryptor(get()) }
    single<DeviceIdProvider> { AndroidDeviceIdProvider(androidContext()) }
    single<com.torve.domain.security.ClientTrustSignalProvider> {
        AndroidClientTrustSignalProvider(androidContext(), get())
    }
    single<PurchaseStringResolver> { AndroidPurchaseStringResolver(androidContext()) }
    single { PremiumActionGate(get(), get(), androidContext()) }
    single { TorveSyncApiClient(httpClient = get()) }
    single { SyncCoordinator(androidContext(), get(), get(), get(), get(), get(), get(), get()) }
    single<WatchStateRemoteSource> { SyncCoordinatorWatchStateRemoteSource(get()) }

    // ── Phase 3 credential transfer (Android sender) ─────────────────
    // Crypto engine + protocol. Receiver-side bindings (SecretsTransferApplier,
    // ConsumedNonceStore) are already in SharedModule; the sender VM
    // factory is also in SharedModule and consumes this engine.
    single<com.torve.domain.transfer.TransferCryptoEngine> {
        AndroidTransferCryptoEngine()
    }
    single { com.torve.domain.transfer.SecretsTransferProtocol(engine = get()) }

    // ── Provider-health init (Android equivalent of DesktopProviderHealthInit) ──
    // Registers shared checkers whose dependencies are bound on Android.
    // Started once from TorveApp.onCreate.
    single {
        com.torve.android.providerhealth.AndroidProviderHealthInit(
            repository = get(),
            coordinator = get(),
            debridClient = get(),
            secretStore = get(),
            traktTokenStore = get(),
            prefs = get(),
            libraryService = get(),
            mediaLifecycleService = get(),
            seerrGuestRequests = get(),
            automationRepository = get(),
            automationAdminClient = get(),
            addonRepository = get(),
            stremioAddonClient = get(),
            channelsHealth = com.torve.android.providerhealth.AndroidIptvHealthSource(get(),
                savedPlaylists = { get<com.torve.domain.repository.ChannelRepository>().getPlaylists() }),
            pandaConfigStateStore = get(),
            refreshOnSettings = get(),
            context = androidContext(),
            traktClient = get(),
            traktAuthorizedApi = get(),
            simklClient = get(),
        )
    }
}
