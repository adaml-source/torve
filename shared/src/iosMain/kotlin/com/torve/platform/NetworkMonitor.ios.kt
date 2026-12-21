package com.torve.platform

actual class NetworkMonitor {
    actual fun currentNetworkType(): NetworkType = IosNetworkState.current
}

object IosNetworkState {
    var current: NetworkType = NetworkType.UNKNOWN
        private set
    fun update(value: String) {
        current = NetworkType.entries.firstOrNull { it.name == value.uppercase() } ?: NetworkType.UNKNOWN
    }
}
