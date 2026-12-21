package com.torve.android.files

import com.torve.data.integrations.PlexPlaybackQuality

/** One-shot handoff: credentials never appear in navigation or resume records. */
internal object PendingAuthenticatedPlayback {
    internal class Request(val headers: Map<String, String>, val tracks: ServerInitialTracks?, val quality: PlexPlaybackQuality?)
    private data class Pending(val url: String, val owner: String, val request: Request, val expiresAt: Long)
    private var pending: Pending? = null
    @Synchronized fun stage(url: String, owner: String, headers: Map<String, String>, now: Long = System.currentTimeMillis(), tracks: ServerInitialTracks? = null, quality: PlexPlaybackQuality? = null) {
        pending = Pending(url, owner, Request(headers.toMap(), tracks, quality?.takeIf { headers.containsKey("X-Plex-Token") }), now + 30_000)
    }
    @Synchronized fun consume(url: String, owner: String, now: Long = System.currentTimeMillis()): Map<String, String>? {
        return consumeRequest(url, owner, now)?.headers
    }
    @Synchronized internal fun consumeRequest(url: String, owner: String, now: Long = System.currentTimeMillis()): Request? {
        val value = pending; pending = null
        return value?.takeIf { it.url == url && it.owner == owner && now < it.expiresAt }?.request
    }
}

internal data class ServerInitialTracks(val audioIndex: Int?, val subtitleIndex: Int?, val subtitlesEnabled: Boolean?)

/** Keeps a consumed handoff available for retries within the same player, URL and profile. */
internal class PlaybackRequestAuthentication {
    private class Request(val url: String, val owner: String, val input: PendingAuthenticatedPlayback.Request)
    private var current: Request? = null

    fun headersFor(url: String, owner: String): Map<String, String>? {
        PendingAuthenticatedPlayback.consumeRequest(url, owner)?.let { request ->
            current = Request(url, owner, request)
        }
        val scoped = current?.takeIf { it.url == url && it.owner == owner }
        current = scoped
        return scoped?.input?.headers
    }

    fun initialTracksFor(url: String, owner: String): ServerInitialTracks? =
        current?.takeIf { it.url == url && it.owner == owner }?.input?.tracks

    fun qualityFor(url: String, owner: String): PlexPlaybackQuality? =
        current?.takeIf { it.url == url && it.owner == owner }?.input?.quality

    fun isPlex(url: String, owner: String): Boolean =
        current?.takeIf { it.url == url && it.owner == owner }?.input?.headers?.containsKey("X-Plex-Token") == true

    fun clear() { current = null }
}
