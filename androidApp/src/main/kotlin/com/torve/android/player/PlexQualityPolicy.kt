package com.torve.android.player

import com.torve.data.integrations.ServerLibraryTrack
import com.torve.domain.player.PlaybackTrackSelection
import java.net.URI

internal data class PlexTier(val height: Int, val converted: Boolean) {
    val label: String get() = if (height == 2160) "4K" else "${height}p"
}

/** One policy per authenticated movie or episode. Never rank titles from another item. */
internal class PlexQualityPolicy(val initial: Int, val tiers: List<PlexTier>) {
    var current = initial
        private set
    var manual = false
        private set
    private val failed = mutableSetOf<Int>()
    private var waitingSince: Long? = null

    fun selected(height: Int, locked: Boolean, automaticStep: Boolean = false) {
        require(tiers.any { it.height == height })
        current = height
        manual = locked
        if (!automaticStep) failed.clear()
        waitingSince = null
    }

    fun rejected(height: Int) { failed += height }

    fun lower(): Int? = if (manual) null else tiers
        .filter { it.height < current && it.height !in failed }
        .minWithOrNull(compareBy<PlexTier> { it.converted }.thenByDescending { it.height })?.height

    fun stalled(now: Long, enabled: Boolean, waiting: Boolean, started: Boolean): Int? {
        if (!enabled || manual || !waiting) {
            waitingSince = null
            return null
        }
        val since = waitingSince ?: now.also { waitingSince = it }
        return if (now - since >= (if (started) 10_000L else 18_000L)) lower() else null
    }
}

internal fun List<ServerLibraryTrack>.indexForLanguage(language: String?): Int? =
    firstOrNull { it.playbackIndex != null && !language.isNullOrBlank() &&
        PlaybackTrackSelection.languageMatches(it.language, language) }?.playbackIndex

internal fun plexSameOrigin(original: String, next: String): Boolean = runCatching {
    val from = URI(original)
    val to = URI(next)
    from.host != null && from.scheme in setOf("https", "http") &&
        to.userInfo == null && from.userInfo == null &&
        com.torve.android.files.sameWebDavOrigin(from, to)
}.getOrDefault(false)
