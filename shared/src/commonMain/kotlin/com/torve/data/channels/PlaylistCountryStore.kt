package com.torve.data.channels

import com.torve.db.TorveDatabase
import com.torve.domain.model.ChannelContentType
import com.torve.domain.repository.PlaylistCountry
import com.torve.domain.repository.PlaylistCountryChoice
import com.torve.presentation.channels.CategoryNameCleaner
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class ProviderGroup(val id: String, val name: String, val type: ChannelContentType) {
    val title: String get() = if (type == ChannelContentType.LIVE) name else "VOD: $name"
}

internal fun providerGroupCountry(name: String): String =
    CategoryNameCleaner.clean(name).countryCode?.takeIf(String::isNotBlank) ?: CategoryNameCleaner.otherCountryFilter

internal fun PlaylistCountryChoice.includes(groupName: String) = all || providerGroupCountry(groupName) in countries

/** The part of a choice that leaves something out, or null when the whole list is wanted. */
internal fun PlaylistCountryChoice?.limited() = this?.takeUnless { it.all }

internal fun List<ProviderGroup>.byCountry(): List<PlaylistCountry> = groupBy { providerGroupCountry(it.name) }
    .map { (code, groups) ->
        PlaylistCountry(
            code,
            channelGroups = groups.count { it.type == ChannelContentType.LIVE },
            movieGroups = groups.count { it.type == ChannelContentType.VOD_MOVIE },
            seriesGroups = groups.count { it.type == ChannelContentType.VOD_SERIES },
        )
    }.sortedBy { it.code }

/** Group names, the chosen countries and the film/series groups already opened, per profile and list. */
internal class PlaylistCountryStore(private val database: TorveDatabase) {
    private val json = Json { ignoreUnknownKeys = true }
    private inline fun <reified T> read(owner: String, key: String): T? =
        database.torveQueries.getPreference(owner, key).executeAsOneOrNull()
            ?.let { runCatching { json.decodeFromString<T>(it) }.getOrNull() }
    private inline fun <reified T> write(owner: String, key: String, value: T) =
        database.torveQueries.setPreference(owner, key, json.encodeToString(value))

    fun groups(owner: String, playlistId: String): List<ProviderGroup> = read(owner, GROUPS + playlistId) ?: emptyList()

    /** A group type that came back empty keeps its previous names, because that request may simply have failed. */
    fun saveGroups(owner: String, playlistId: String, incoming: List<ProviderGroup>) {
        val types = incoming.mapTo(mutableSetOf()) { it.type }
        val previous = groups(owner, playlistId)
        val merged = incoming + previous.filter { it.type !in types }
        if (merged != previous) write(owner, GROUPS + playlistId, merged)
    }

    fun choice(owner: String, playlistId: String): PlaylistCountryChoice? = read(owner, CHOICE + playlistId)
    fun saveChoice(owner: String, playlistId: String, choice: PlaylistCountryChoice) = write(owner, CHOICE + playlistId, choice)

    fun opened(owner: String, playlistId: String): Map<String, Long> = read(owner, OPENED + playlistId) ?: emptyMap()
    fun saveOpened(owner: String, playlistId: String, opened: Map<String, Long>) = write(owner, OPENED + playlistId, opened)
    fun openedKey(type: ChannelContentType, title: String) = "${type.name}|$title"

    fun remove(owner: String, playlistId: String) =
        listOf(GROUPS, CHOICE, OPENED).forEach { database.torveQueries.deletePreference(owner, it + playlistId) }

    private companion object {
        const val GROUPS = "channels_provider_groups_"
        const val CHOICE = "channels_import_countries_"
        const val OPENED = "channels_opened_groups_"
    }
}
