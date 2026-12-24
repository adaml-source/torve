package com.torve.domain.model

import io.ktor.util.sha1

private const val CHANNEL_KEY_SEPARATOR = "::"

fun stableChannelId(channel: Channel): String {
    return stableChannelId(
        playlistId = channel.playlistId,
        channel = channel,
    )
}

fun stableChannelId(
    playlistId: String,
    channel: Channel,
): String {
    // XMLTV IDs identify schedules. Variants of one station can share a schedule.
    // An opaque lookup key keeps locators out of preferences.
    val identity = streamIdentity(channel.url, channel.kodiProps[GENERIC_ROUTE] == null).ifEmpty {
        channel.kodiProps["vod_series_id"]?.let { "series:$it" }
            ?: "unresolved:${channel.tvgId.orEmpty()}:${channel.name}"
    }
    return playlistId.trim() + CHANNEL_KEY_SEPARATOR + "v2:" + sha1(identity.encodeToByteArray()).toHexString()
}

private val accessKeys = setOf(
    "access_token", "auth_token", "token", "authorization", "auth", "username", "user", "password",
    "pass", "key", "apikey", "api_key", "signature", "sig", "expires", "expiry", "exp", "session",
    "sessionid", "session_id", "hdnts", "hdnea", "hmac", "hash", "policy", "key-pair-id", "jwt",
)

// Standard Xtream routes embed the account between the media type and provider ID.
private val xtreamPath = Regex("""/(live|movie|series)/[^/]+/[^/]+/(\d+(?:\.[^/]+)?)$""")

private const val GENERIC_ROUTE = "torve.m3u.literal-path"

// Plain M3U paths can have the same shape as provider authentication routes.
// Preserve origin across storage only for that ambiguous shape. Never store
// any part of the locator in the marker.
internal fun markLiteralM3uRoute(url: String, properties: MutableMap<String, String>) {
    if (xtreamPath.containsMatchIn(url.substringBefore('?').substringBefore('#').substringBefore('|'))) {
        properties[GENERIC_ROUTE] = "1"
    }
}

private fun streamIdentity(url: String, providerPath: Boolean): String {
    val locator = url.trim().substringBefore('#').substringBefore('|')
    val base = locator.substringBefore('?')
    if (base.isEmpty()) return ""
    val authority = base.substringAfter("://").substringBefore('/')
    val path = base.substringAfter("://").removePrefix(authority)
    val resource = if ("://" in base) {
        base.substringBefore("://").lowercase() + "://" + authority.substringAfterLast('@').lowercase() +
            (if (providerPath) path.replace(xtreamPath, "/$1/$2") else path)
    } else base
    if ('?' !in locator) return resource
    val selectors = locator.substringAfter('?').split('&')
        .filter { part ->
            val name = part.substringBefore('=').lowercase()
            name.isNotEmpty() && name !in accessKeys && !name.startsWith("x-amz-") && !name.startsWith("x-goog-")
        }
        .sortedBy { it.substringBefore('=') }
    return if (selectors.isEmpty()) resource else resource + "?" + selectors.joinToString("&")
}

// Only resolve pre-v2 persisted records inside their owning playlist.
internal fun previousStableChannelId(channel: Channel): String {
    val key = channel.tvgId?.trim()?.takeIf { it.isNotEmpty() }
        ?: channel.url.substringBefore('?').trim().lowercase().ifEmpty { normalizeStableChannelName(channel.name) }
    return channel.playlistId.trim() + CHANNEL_KEY_SEPARATOR + key
}

fun legacyChannelId(channel: Channel): String {
    return channel.tvgId?.trim()?.takeIf { it.isNotEmpty() }
        ?: "${channel.playlistId}_${channel.name}"
}

fun channelIdentityCandidates(channel: Channel): Set<String> = setOf(stableChannelId(channel))

fun channelMatchesIdentity(channel: Channel, candidate: String?): Boolean {
    if (candidate.isNullOrBlank()) return false
    return candidate == stableChannelId(channel)
}

private fun normalizeStableChannelName(value: String): String {
    val trimmed = value.trim()
    if (trimmed.isEmpty()) return "unknown"
    val out = StringBuilder(trimmed.length)
    trimmed.forEach { ch ->
        val lowered = when {
            ch in 'A'..'Z' -> (ch.code + 32).toChar()
            else -> ch
        }
        if ((lowered in 'a'..'z') || (lowered in '0'..'9')) {
            out.append(lowered)
        }
    }
    return out.toString().ifEmpty { "unknown" }
}
