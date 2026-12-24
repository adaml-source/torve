package com.torve.data.channels

import com.torve.db.TorveDatabase
import com.torve.domain.model.Channel
import com.torve.domain.model.legacyChannelId
import com.torve.domain.model.previousStableChannelId
import com.torve.domain.model.stableChannelId
import com.torve.domain.model.markLiteralM3uRoute

internal fun channelKeyVersionPreference(playlistId: String) = "channel_keys_v2_$playlistId"

/**
 * Run inside the catalog transaction. The completion marker rolls back with the
 * keys. Page by the original import ordinal so the entire VOD catalog is never
 * materialized. An overwritten stream can only return on a successful reimport.
 */
internal fun TorveDatabase.upgradeChannelKeys(owner: String, playlist: String, generation: Long) {
    val q = torveQueries
    val marker = channelKeyVersionPreference(playlist)
    if (q.getPreference(owner, marker).executeAsOneOrNull() == generation.toString()) return
    val literalPaths = q.getPlaylist(owner, playlist).executeAsOneOrNull()?.type.equals("m3u", ignoreCase = true)
    fun legacyRow(name: String, url: String, guideId: String? = null): Channel {
        val route = mutableMapOf<String, String>()
        if (literalPaths) markLiteralM3uRoute(url, route)
        return Channel(name, url, guideId, playlistId = playlist, kodiProps = route)
    }
    val favorites = q.getAllFavorites(owner).executeAsList().filter { it.playlist_id == playlist }
        .associateBy { it.channel_id }
    val selections = listOf("channels_selected_channel_$playlist", "channels_last_watched_channel_$playlist")
        .mapNotNull { key -> q.getPreference(owner, key).executeAsOneOrNull()?.let { key to it } }
    val hidden = q.getAllHiddenChannelIds().executeAsList().toSet()
    val savedHidden = q.getPreference(owner, "channels_hidden_channels").executeAsOneOrNull()
        ?.split("|||")?.toMutableSet()

    // History carries the locator itself, even when an older write overwrote
    // that channel. Never assign a different surviving stream by its guide ID.
    q.getAllRecentChannels(owner).executeAsList().filter { it.playlist_id == playlist }.forEach { row ->
        if (row.stream_url.isNotBlank()) {
            val id = stableChannelId(legacyRow(row.name, row.stream_url))
            if (id != row.channel_id) q.upgradeRecentKey(id, owner, playlist, row.channel_id)
        }
    }

    var after = -1L
    while (true) {
        val rows = q.channelIdentityPage(owner, playlist, generation, after).executeAsList()
        if (rows.isEmpty()) break
        rows.forEach { row ->
            val channel = legacyRow(row.name, row.stream_url, row.tvg_id)
            channel.kodiProps.forEach { (key, value) ->
                val field = "$key=$value"
                if (field !in row.kodi_props.lineSequence()) {
                    val updated = if (row.kodi_props.isBlank()) field else row.kodi_props + "\n" + field
                    q.restoreLiteralRoute(updated, owner, playlist, generation, row.stable_id)
                }
            }
            val id = stableChannelId(channel)
            if (id == row.stable_id) return@forEach
            q.upgradeChannelKey(id, owner, playlist, generation, row.stable_id)
            val aliases = setOf(row.stable_id, legacyChannelId(channel))
            for (key in aliases) {
                if (favorites[key]?.name == row.name) q.upgradeFavoriteKey(id, owner, playlist, key)
                selections.filter { it.second == key }.forEach { q.setPreference(owner, it.first, id) }
                if (savedHidden?.remove(key) == true) savedHidden.add(id)
            }
            if (row.stable_id in hidden) q.insertHiddenChannel(id)
        }
        after = rows.last().sort_index
    }
    if (savedHidden != null) q.setPreference(owner, "channels_hidden_channels", savedHidden.joinToString("|||"))
    q.setPreference(owner, marker, generation.toString())
}

/** Rebind only an unambiguous restored row whose label also matches the old favorite. */
internal fun TorveDatabase.recoverLegacyFavorites(owner: String, playlist: String, channels: List<Channel>) {
    val q = torveQueries
    val pending = q.getAllFavorites(owner).executeAsList()
        .filter { it.playlist_id == playlist && !it.channel_id.startsWith("$playlist::v2:") }
        .associate { it.channel_id to it.name }
    if (pending.isEmpty()) return
    val matches = mutableMapOf<String, Channel?>()
    channels.forEach { channel ->
        for (key in setOf(legacyChannelId(channel), previousStableChannelId(channel))) {
            if (pending[key] == channel.name) matches[key] = if (key in matches) null else channel
        }
    }
    matches.forEach { (key, channel) ->
        if (channel != null) q.upgradeFavoriteKey(stableChannelId(channel), owner, playlist, key)
    }
}
