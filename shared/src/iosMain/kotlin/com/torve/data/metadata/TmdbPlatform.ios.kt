package com.torve.data.metadata

// Apple hosts use user-installed metadata extensions. No provider key ships.
actual fun tmdbApiKey(): String = ""

internal actual fun platformMetadataBackendBaseUrl(): String? = null

// Optional diagnostic only. URLSession/Darwin resolves the actual HTTP connection.
// A synchronous extra DNS request here would block the catalogue request queue.
internal actual fun lookupHostAddresses(host: String): List<String>? = null
