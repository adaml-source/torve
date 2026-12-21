package com.torve.presentation.lanlibrary

import com.torve.data.integrations.PlexPlaybackFallback
import com.torve.data.integrations.PlexPlaybackQuality
import com.torve.domain.lanlibrary.PlaybackRoute

/**
 * Process-level holder for a one-shot LAN-route handoff (Prompt 11C).
 *
 * The Compose nav graph routes the player by URL only — it has no slot
 * for HTTP headers. LAN streams need `X-Torve-Lan-Auth` attached or the
 * publisher 401s. To bridge the gap without changing the route schema:
 *
 *   1. The caller (TV-Home tile, TV-Details source picker, …) calls
 *      [stage] BEFORE navigating to the player route.
 *   2. `PlayerScreen` calls [consumeFor] right before `engine.play(url)`.
 *      If the staged headers match the URL it's about to play, they get
 *      attached via [com.torve.domain.player.PlayerEngine.setNextRequestHeaders].
 *   3. The holder clears itself on consume so headers can never leak to
 *      a later, unrelated stream.
 *
 * The URL match is on prefix (the stage URL is the LAN base URL; the
 * actual URL the player launches with may include query strings the
 * router adds). We compare the path-and-host portion to be safe.
 *
 * Concurrency: the holder is intentionally a simple var because there
 * is exactly one player launch in flight at a time. If a second
 * stage() arrives while one is pending, last-writer wins — matches the
 * "next stream" semantics ExoPlayerEngine itself uses.
 */
object PendingLanPlaybackHandoff {

    private data class StagedHeaders(val url: String, val source: LanPlaybackSource, val exactUrl: Boolean = false)

    private var staged: StagedHeaders? = null

    /** Stage [route]'s headers for the next [consumeFor] whose URL matches. */
    fun stage(route: PlaybackRoute.LanDesktopStream) {
        staged = StagedHeaders(route.url, LanPlaybackSource(route.headers))
    }

    /** Stage authenticated Jellyfin headers without exposing the API key in the URL. */
    fun stage(route: PlaybackRoute.JellyfinStream) {
        staged = StagedHeaders(route.url, LanPlaybackSource(route.headers))
    }

    internal fun stageExact(url: String, headers: Map<String, String>, nativeFallback: PlexPlaybackFallback? = null,
        isPlexUhd: Boolean = false, qualityPlan: PlexPlaybackQuality? = null) {
        staged = StagedHeaders(url, LanPlaybackSource(headers, nativeFallback, isPlexUhd, qualityPlan), exactUrl = true)
    }

    /**
     * If the staged route's URL prefix-matches [playbackUrl], return its
     * headers and clear the holder. Returns null otherwise — the player
     * proceeds with no LAN headers, which is correct for non-LAN routes.
     */
    fun consumeFor(playbackUrl: String): Map<String, String>? = consumeSource(playbackUrl)?.headers

    internal fun consumeSource(playbackUrl: String): LanPlaybackSource? {
        val pending = staged ?: return null
        if (pending.exactUrl && playbackUrl != pending.url) return null
        if (!pending.exactUrl && !playbackUrl.startsWith(pending.url)) return null
        staged = null
        return pending.source
    }

    /** Metadata inspection must leave the player's one-shot credentials intact. */
    fun peekFor(playbackUrl: String): Map<String, String>? = staged?.takeIf { it.url == playbackUrl }?.source?.headers

    /** Test-only: clear any staged route. */
    internal fun clearForTest() {
        staged = null
    }

    /** Test-only: peek without consuming. */
    internal fun peekForTest(): Pair<String, Map<String, String>>? = staged?.let { it.url to it.source.headers }
}

class LanPlaybackSource internal constructor(
    val headers: Map<String, String>,
    val nativeFallback: PlexPlaybackFallback? = null,
    // Resolution belongs to this exact selected part, independently of HDR and remux support.
    val isPlexUhd: Boolean = false,
    val qualityPlan: PlexPlaybackQuality? = null,
)
