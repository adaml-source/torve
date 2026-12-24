package com.torve.presentation.channels

import com.torve.domain.repository.PlaylistCountry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The open country question for one provider list. */
data class PlaylistCountrySetup(
    val playlistId: String,
    val countries: List<PlaylistCountry>,
    val selected: Set<String>,
    /** Nothing has been imported yet, so closing the question leaves the list empty for now. */
    val firstImport: Boolean,
)

/**
 * Registered only by apps that can ask which countries to load. Without it every list is imported in full.
 * It holds the open question so the app frame can show it without creating the channel screen first.
 */
class CountryImport(val deviceCountry: () -> String?) {
    internal val open = MutableStateFlow<PlaylistCountrySetup?>(null)
    val setup: StateFlow<PlaylistCountrySetup?> = open
}
