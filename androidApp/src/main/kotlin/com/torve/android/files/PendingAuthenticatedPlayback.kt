package com.torve.android.files

/** One-shot handoff: credentials never appear in navigation or resume records. */
internal object PendingAuthenticatedPlayback {
    internal data class Request(val headers: Map<String, String>, val tracks: ServerInitialTracks?)
    private data class Pending(val url: String, val owner: String, val request: Request, val expiresAt: Long)
    private var pending: Pending? = null
    @Synchronized fun stage(url: String, owner: String, headers: Map<String, String>, now: Long = System.currentTimeMillis(), tracks: ServerInitialTracks? = null) {
        pending = Pending(url, owner, Request(headers.toMap(), tracks), now + 30_000)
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
    private class Request(val url: String, val owner: String, val headers: Map<String, String>, val tracks: ServerInitialTracks?)
    private var current: Request? = null

    fun headersFor(url: String, owner: String): Map<String, String>? {
        PendingAuthenticatedPlayback.consumeRequest(url, owner)?.let { request ->
            current = Request(url, owner, request.headers, request.tracks)
        }
        val scoped = current?.takeIf { it.url == url && it.owner == owner }
        current = scoped
        return scoped?.headers
    }

    fun initialTracksFor(url: String, owner: String): ServerInitialTracks? =
        current?.takeIf { it.url == url && it.owner == owner }?.tracks

    fun isPlex(url: String, owner: String): Boolean =
        current?.takeIf { it.url == url && it.owner == owner }?.headers?.containsKey("X-Plex-Token") == true

    fun clear() { current = null }
}
