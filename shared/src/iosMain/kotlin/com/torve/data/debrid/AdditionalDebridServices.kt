package com.torve.data.debrid

import com.torve.data.addon.StreamEpisodeTarget
import com.torve.domain.model.DebridServiceType
import com.torve.domain.model.ResolvedStream
import kotlinx.serialization.json.JsonObject

internal actual suspend fun DebridClient.additionalInventory(provider: DebridServiceType, key: String): DebridCloudInventory = error("This provider is unavailable on this platform.")

internal actual suspend fun DebridClient.additionalFiles(provider: DebridServiceType, key: String, folder: String): List<DebridCloudFile> = error("This provider is unavailable on this platform.")

internal actual suspend fun DebridClient.playAdditionalFile(provider: DebridServiceType, key: String, folder: String, fileId: String): String = error("This provider is unavailable on this platform.")

internal actual suspend fun DebridClient.verifyAdditionalKey(provider: DebridServiceType, apiKey: String): DebridResult = error("This provider is unavailable on this platform.")

internal actual fun DebridServiceType.hasAdditionalDeviceAuth(): Boolean = false

internal actual suspend fun DebridClient.additionalDeviceCode(provider: DebridServiceType): DeviceCodeInfo? = error("This provider is unavailable on this platform.")

internal actual suspend fun DebridClient.pollAdditionalAuth(provider: DebridServiceType, deviceCode: String): DevicePollResult = error("This provider is unavailable on this platform.")

internal actual suspend fun DebridClient.additionalCache(provider: DebridServiceType, apiKey: String, misses: List<String>): Map<String, Boolean> = error("This provider is unavailable on this platform.")

internal actual suspend fun DebridClient.additionalItems(provider: DebridServiceType, apiKey: String): List<JsonObject> = error("This provider is unavailable on this platform.")

internal actual suspend fun DebridClient.resolveAdditional(provider: DebridServiceType, apiKey: String, normalizedHash: String, magnet: String, magnetMode: String, fileIdx: Int?, episodeTarget: StreamEpisodeTarget?): ResolvedStream = error("This provider is unavailable on this platform.")

internal actual suspend fun DebridClient.unrestrictAdditional(provider: DebridServiceType, apiKey: String, url: String): ResolvedStream = error("This provider is unavailable on this platform.")
