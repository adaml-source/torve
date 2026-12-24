package com.torve.presentation.library

import com.torve.presentation.settings.SettingsUiState
import com.torve.data.integrations.LibraryServer
import com.torve.data.integrations.PlexServer
import kotlin.test.*

class ServerLibraryAvailabilityTest {
    @Test fun anUnconfiguredProfileHasNoServerNavigationEntry() {
        assertFalse(SettingsUiState().serverLibraryConfigured); assertTrue(SettingsUiState().serverLibraries.isEmpty())
    }
    @Test fun eachConfiguredServiceIndependentlyEnablesTheSharedDestination() {
        for (state in listOf(SettingsUiState(plexServers = listOf(PlexServer("https://plex.test", "Home"))),
            SettingsUiState(jellyfinServers = listOf(LibraryServer("https://jellyfin.test", "Home"))),
            SettingsUiState(embyServers = listOf(LibraryServer("https://emby.test", "Home"))))) {
            assertTrue(state.serverLibraryConfigured); assertEquals(1, state.serverLibraries.size)
        }
    }
    @Test fun multipleServersArePreservedAndDuplicatePrimaryJellyfinConnectionsAreCollapsed() {
        val state = SettingsUiState(jellyfinConnected = true, savedJellyfinServerUrl = "https://jellyfin.test",
            jellyfinServers = listOf(LibraryServer("https://jellyfin.test", "Home"), LibraryServer("https://second.test", "Second")),
            plexServers = listOf(PlexServer("https://plex.test", "Plex")), embyServers = listOf(LibraryServer("https://emby.test", "Emby")))
        assertEquals(4, state.serverLibraries.size); assertEquals(2, state.serverLibraries.count { it.provider == "jellyfin" })
    }
}
