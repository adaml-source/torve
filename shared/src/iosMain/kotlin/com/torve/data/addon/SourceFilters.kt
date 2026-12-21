package com.torve.data.addon

/** Uses the same source classification as Android's source picker. */
actual object SourceFilters {
    private val providers = listOf(
        SourceFilterOption("TORRENTIO", "Torrentio"),
        SourceFilterOption("REAL_DEBRID", "Real-Debrid"),
        SourceFilterOption("ALLDEBRID", "AllDebrid"),
        SourceFilterOption("EASYNEWS", "Easynews"),
        SourceFilterOption("PANDA", "Panda"),
    )

    actual fun options(streams: List<ParsedStream>): List<SourceFilterOption> = listOf(
        SourceFilterOption("ALL", "All sources"),
        SourceFilterOption("TORRENT", "Torrents / debrid"),
        SourceFilterOption("USENET", "Usenet / NZB"),
    ) + providers.filter { option -> streams.any { matches(it, option.key) } }

    actual fun matches(stream: ParsedStream, filter: String): Boolean {
        val provider = "${stream.addonName} ${stream.source.orEmpty()} ${stream.accelerationProviderType.orEmpty()}"
            .lowercase()
        return when (filter) {
            "ALL", "" -> true
            "USENET" -> stream.isUsenetStream()
            "TORRENT" -> stream.isTorrentOrDebridStream()
            "TORRENTIO" -> "torrentio" in provider
            "REAL_DEBRID" -> "realdebrid" in provider || "real-debrid" in provider ||
                "real_debrid" in provider || Regex("\\[rd[+ ]?]").containsMatchIn(provider)
            "ALLDEBRID" -> "alldebrid" in provider || Regex("\\[ad[+ ]?]").containsMatchIn(provider)
            "EASYNEWS" -> "easynews" in provider || stream.directUrl?.contains("/easynews/") == true
            "PANDA" -> stream.isPandaStream()
            else -> false
        }
    }

    actual fun providerLabel(stream: ParsedStream): String = if (stream.isPandaStream()) {
        stream.source?.lineSequence()?.firstOrNull()
            ?.substringBefore(" · ")?.substringBefore("💾")?.substringBefore("🗣")
            ?.substringBefore("💬")?.substringBefore("🗨")
            ?.trim()?.trimEnd('·')?.trim()?.takeIf { it.isNotBlank() } ?: stream.addonName
    } else stream.addonName
}
