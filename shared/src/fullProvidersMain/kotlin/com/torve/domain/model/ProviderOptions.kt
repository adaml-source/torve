package com.torve.domain.model

import com.torve.domain.integrations.IntegrationSecretKey

internal actual val sharedDownloadService: DebridServiceType? = DebridServiceType.TORBOX
internal actual val localClientOptions: Set<String>? = null
internal actual val providerAliases = mapOf(
    "pm" to IntegrationSecretKey.DEBRID_API_KEY_PREMIUMIZE,
    "tb" to IntegrationSecretKey.DEBRID_API_KEY_TORBOX,
    "torbox_download_client" to IntegrationSecretKey.PANDA_DOWNLOAD_CLIENT_API_KEY,
    "torbox_download_client_api_key" to IntegrationSecretKey.PANDA_DOWNLOAD_CLIENT_API_KEY,
)
internal actual val additionalServiceLabels = mapOf(
    DebridServiceType.PREMIUMIZE to "Premiumize",
    DebridServiceType.TORBOX to "TorBox",
)
