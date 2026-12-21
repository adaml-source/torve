package com.torve.di

internal actual fun org.koin.core.module.Module.registerNativeUsenet() {
    single { com.torve.data.usenet.TorBoxUsenetClient(httpClient = get()) }
    single { com.torve.data.usenet.AccountUsenetSourceSettings(
        session = { get<com.torve.presentation.session.AccountSessionCoordinator>() }, api = get(), ids = get()) }
    single { com.torve.data.usenet.ConfiguredUsenetSources(
        newznab = get(), torbox = get(),
        readSettings = { get<com.torve.data.usenet.AccountUsenetSourceSettings>().read() },
        currentOwner = { get<com.torve.data.auth.UserIdProvider>().currentDataUserId() }) }
    single<com.torve.data.usenet.NativeUsenetSources> { get<com.torve.data.usenet.ConfiguredUsenetSources>() }
}
