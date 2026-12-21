package com.torve.domain.model

/** Per lookup, without configured URLs, credentials, or an active network ping. */
data class ProviderSourceStat(val provider: String, val found: Int, val cached: Int,
    val responseMs: Long, val failed: Boolean = false, val fromCache: Boolean = false,
    val requiresService: Boolean = false,
    val failure: SourceLookupFailure? = null,
    val indexer: Boolean = false) {
    // Configured hostnames and user-supplied manifest names are not safe diagnostics.
    fun displayName(number: Int): String {
        if (indexer) return "Indexer $number"
        val name = provider.trim()
        return if (name.length in 1..45 && name.all { it.isLetterOrDigit() || it in " +()-" } &&
            name.split(" ").none { it.length >= 24 }) name else "Provider $number"
    }
}

enum class SourceLookupFailure { ACCESS, TIMEOUT, UNAVAILABLE, NETWORK, OTHER }
