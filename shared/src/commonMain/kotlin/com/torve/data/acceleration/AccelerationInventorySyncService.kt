package com.torve.data.acceleration

import com.torve.domain.model.credentialKey
import com.torve.data.debrid.DebridClient
import com.torve.domain.integrations.IntegrationSecretKey
import com.torve.domain.integrations.IntegrationSecretStore
import com.torve.domain.model.DebridServiceType
import com.torve.domain.model.apiValue

class AccelerationInventorySyncService(
    private val secretStore: IntegrationSecretStore,
    private val debridClient: DebridClient,
    private val accelerationApi: AccelerationApi,
    private val isProviderEnabled: suspend (DebridServiceType) -> Boolean = { true },
) {
    suspend fun syncConnectedProviders() {
        DebridServiceType.entries.forEach { provider ->
            if (!isProviderEnabled(provider)) return@forEach
            val apiKey = secretStore.get(provider.secretKey())?.takeIf { it.isNotBlank() } ?: return@forEach
            val items = debridClient.getInventoryItems(provider, apiKey)
            if (items.isEmpty()) return@forEach
            accelerationApi.ingestInventory(provider.apiValue, items)
        }
    }
}

private fun DebridServiceType.secretKey(): IntegrationSecretKey = this.credentialKey
