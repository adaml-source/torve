package com.torve.domain.model

import com.torve.domain.integrations.IntegrationSecretKey

val DebridServiceType.apiValue: String get() = name.lowercase()
internal val DebridServiceType.providerId: String get() = apiValue.replace("_", "")
internal val DebridServiceType.credentialKey: IntegrationSecretKey
    get() = IntegrationSecretKey.valueOf("DEBRID_API_KEY_$name")
internal val nativeCredentialKeys = DebridServiceType.entries.map { it.credentialKey }
internal val nativeProviders = DebridServiceType.entries.associateBy { it.providerId }
internal val additionalProviders = DebridServiceType.entries.filter {
    it != DebridServiceType.REAL_DEBRID && it != DebridServiceType.ALL_DEBRID
}
internal expect val sharedDownloadService: DebridServiceType?
internal expect val providerAliases: Map<String, IntegrationSecretKey>
internal expect val localClientOptions: Set<String>?
internal fun supportsDownloadClient(id: String): Boolean = localClientOptions?.contains(id) ?: true
internal expect val additionalServiceLabels: Map<DebridServiceType, String>
