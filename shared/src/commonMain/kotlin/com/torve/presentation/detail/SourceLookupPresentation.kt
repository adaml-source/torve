package com.torve.presentation.detail

import com.torve.domain.model.ProviderSourceStat
import com.torve.domain.model.SourceLookupFailure

/** A picker filter can be cleared locally. A library-wide limit needs its own
 * settings route. The copy here never interpolates a transport error or URL. */
data class SourceLookupNotice(val title: String, val detail: String, val action: String, val target: String)

object SourceLookupPresentation {
    const val MISSING = "No source providers configured"
    const val LIMITED = "Sources were found. Check Cached Streams Only and Quality Limits in Playback settings."

    fun notice(returned: Int, visible: Int, loading: Boolean, hidden: Int,
        error: String?, rows: List<ProviderSourceStat>, offline: Boolean): SourceLookupNotice? {
        if (loading || visible > 0) return null
        if (returned > 0) return SourceLookupNotice("No matching sources",
            if (returned == 1) "One source is hidden by your filters." else "$returned sources are hidden by your filters.",
            "Clear filters", "clear")
        if (error == MISSING) return SourceLookupNotice("Connect a source",
            "Add a playback extension or a searchable indexer to find sources for this title.",
            "Configure sources", "connections")
        if (hidden > 0 || error == "error_streams_filtered_out" || error == StreamFilterUiText.ALL_HIDDEN_MESSAGE)
            return SourceLookupNotice("Sources hidden by playback settings",
                "Check your saved source filters, then search again.", "Review filters", "playback")
        if (rows.any { it.requiresService }) return SourceLookupNotice("Playback service required",
            "The extension returned references that need a playback service. Check the extension’s configuration.",
            "Configure sources", "extensions")
        if (error == LIMITED) return SourceLookupNotice("No usable source",
            "Check your quality limits and cached-only setting.", "Review filters", "playback")
        fun retry(title: String, detail: String) = SourceLookupNotice(title, detail, "Search again", "retry")
        if (offline) return retry("You’re offline", "Connect to the internet, then search again.")
        val failures = rows.filter { it.failed && !it.fromCache }
        val access = failures.firstOrNull { it.failure == SourceLookupFailure.ACCESS }
        if (access != null) return SourceLookupNotice("Sign-in required",
            if (access.indexer) "An indexer rejected its saved key. Check your connection settings."
            else "A provider rejected its saved credentials. Check the connected account.",
            "Reconnect", if (access.indexer) "indexers" else "extensions")
        if (error == "error_streams_search_timeout" || failures.any { it.failure == SourceLookupFailure.TIMEOUT })
            return retry("Search timed out", "A source didn’t respond in time.")
        if (failures.any { it.failure == SourceLookupFailure.NETWORK })
            return retry("Connection interrupted", "Check your connection and try again.")
        if (failures.any { it.failure == SourceLookupFailure.UNAVAILABLE })
            return retry("Service unavailable", "A provider is temporarily unavailable. Try again shortly.")
        if (rows.any { it.failed }) return retry("Search incomplete", "One or more providers couldn’t finish the search.")
        if (error == "No streams found" || error == "error_streams_none_found" ||
            (error == null && rows.isNotEmpty() && rows.all { it.found == 0 }))
            return retry("No sources returned", "No matches were found for this title.")
        return retry("No sources available", "The search didn’t return a usable source. Try again.")
    }
}
