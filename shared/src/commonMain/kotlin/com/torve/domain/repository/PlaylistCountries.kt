package com.torve.domain.repository

import kotlinx.serialization.Serializable

/** What to import from a provider list. No saved choice means the whole list, as before. */
@Serializable
data class PlaylistCountryChoice(val countries: Set<String> = emptySet(), val all: Boolean = false)

/** Provider groups for one country. [code] is `OTHER` for groups without a recognisable country. */
data class PlaylistCountry(val code: String, val channelGroups: Int, val movieGroups: Int, val seriesGroups: Int)

data class PlaylistCountries(
    val playlistId: String,
    val countries: List<PlaylistCountry>,
    val choice: PlaylistCountryChoice?,
    /** A new list that waits for this answer before anything is imported. */
    val needsChoice: Boolean,
)
