package com.torve.di

import com.torve.domain.device.DeviceIdProvider
import com.torve.domain.integrations.*
import com.torve.domain.security.SecureStorage
import com.torve.domain.transfer.TransferCryptoEngine
import com.torve.platform.DatabaseDriverFactory
import org.koin.dsl.module

/** Synchronous Keychain access keeps Kotlin suspend protocol implementation in Kotlin. */
interface IosKeyValueStorage {
    fun getValue(key: String): String?
    fun putValue(key: String, value: String)
    fun removeValue(key: String)
    fun allKeys(): List<String>
}
interface IosDeviceInfo {
    fun deviceId(): String
    fun stableDeviceId(): String?
    fun deviceName(): String
    fun deviceType(): String
    fun appVersion(): String?
}
private class IosSecureStorage(private val storage: IosKeyValueStorage) : SecureStorage {
    override suspend fun getString(key: String) = storage.getValue(key)
    override suspend fun putString(key: String, value: String) = storage.putValue(key, value)
    override suspend fun remove(key: String) = storage.removeValue(key)
    override suspend fun removeByPrefix(prefix: String) { storage.allKeys().filter { it.startsWith(prefix) }.forEach(storage::removeValue) }
}
private class IosIntegrationStorage(private val storage: IosKeyValueStorage) : IntegrationSecretStore {
    private fun name(key: IntegrationSecretKey, subKey: String?) = "integration:${key.name}:${subKey ?: "primary"}"
    override suspend fun put(key: IntegrationSecretKey, value: String, subKey: String?) = storage.putValue(name(key, subKey), value)
    override suspend fun get(key: IntegrationSecretKey, subKey: String?): String? = storage.getValue(name(key, subKey))
        ?: if (subKey == null) storage.getValue(key.name) else null
    override suspend fun remove(key: IntegrationSecretKey, subKey: String?) {
        storage.removeValue(name(key, subKey)); if (subKey == null) storage.removeValue(key.name)
    }
    override suspend fun setStorageMode(key: IntegrationSecretKey, mode: IntegrationStorageMode) = put(key, mode.name, "storage_mode")
    override suspend fun getStorageMode(key: IntegrationSecretKey) = get(key, "storage_mode")?.let { runCatching { IntegrationStorageMode.valueOf(it) }.getOrNull() } ?: IntegrationStorageMode.DEVICE_ONLY
    override suspend fun getSubKeys(key: IntegrationSecretKey) = storage.allKeys().filter { it.startsWith("integration:${key.name}:") }
        .map { it.removePrefix("integration:${key.name}:") }.filterNot { it in setOf("primary", "storage_mode") }
    override suspend fun clearAllSecrets() {
        storage.allKeys().filter { it.startsWith("integration:") || IntegrationSecretKey.entries.any { key -> it == key.name || it.startsWith("${key.name}:") } }.forEach(storage::removeValue)
    }
}
fun buildIosPlatformModule(storage: IosKeyValueStorage, deviceInfo: IosDeviceInfo) = module {
    single { DatabaseDriverFactory() }
    single { com.torve.platform.NetworkMonitor() }
    single<SecureStorage> { IosSecureStorage(storage) }
    single<IntegrationSecretStore> { ProfileScopedSecretStore(IosIntegrationStorage(storage), get<com.torve.data.auth.UserIdProvider>()) }
    single<DeviceIdProvider> { object : DeviceIdProvider {
        override fun getDeviceId() = deviceInfo.deviceId()
        override fun getStableDeviceId() = deviceInfo.stableDeviceId()
        override fun getDeviceName() = deviceInfo.deviceName()
        override fun getDeviceType() = deviceInfo.deviceType()
        override fun getPlatform() = if (deviceInfo.deviceType() == "tv") "tvos" else "ios"
        override fun getAppVersion() = deviceInfo.appVersion()
    } }
}
fun initializeIosApp(storage: IosKeyValueStorage, deviceInfo: IosDeviceInfo, transferEngine: TransferCryptoEngine) {
    com.torve.data.addon.ExtensionRuntimePolicy.restorePandaFromAccount = false
    com.torve.data.ai.AppleAiConsent.required = true
    initKoin(buildIosPlatformModule(storage, deviceInfo), buildIosTransferModule(transferEngine))
}
