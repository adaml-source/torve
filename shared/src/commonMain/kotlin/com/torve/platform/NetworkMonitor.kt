package com.torve.platform

import com.torve.domain.model.StreamQuality

enum class NetworkType {
    WIFI,
    CELLULAR,
    ETHERNET,
    UNKNOWN,
    NONE,
}

expect class NetworkMonitor {
    fun currentNetworkType(): NetworkType
}

/**
 * Returns the recommended max quality for the current network.
 * WiFi/Ethernet: user's configured max quality (no restriction).
 * Cellular: cap at 720p to save data.
 * None: lowest quality.
 */
fun NetworkMonitor.recommendedMaxQuality(userMaxQuality: StreamQuality): StreamQuality =
    currentNetworkType().recommendedMaxQuality(userMaxQuality)

internal fun NetworkType.recommendedMaxQuality(userMaxQuality: StreamQuality): StreamQuality {
    val cap = when (this) {
        NetworkType.WIFI, NetworkType.ETHERNET -> return userMaxQuality
        NetworkType.CELLULAR -> StreamQuality.HD_720P
        NetworkType.UNKNOWN -> StreamQuality.FHD_1080P
        NetworkType.NONE -> StreamQuality.SD_480P
    }
    // Smaller rank means higher quality. UNKNOWN as a preference means unrestricted.
    return if (userMaxQuality != StreamQuality.UNKNOWN && userMaxQuality.rank >= cap.rank) userMaxQuality else cap
}
