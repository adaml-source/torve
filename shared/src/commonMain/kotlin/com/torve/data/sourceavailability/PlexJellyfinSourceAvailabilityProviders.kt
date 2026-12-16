package com.torve.data.sourceavailability

import com.torve.data.integrations.JellyfinLibraryOverlayService
import com.torve.data.integrations.PlexLibraryOverlayService
import com.torve.domain.integrations.IntegrationSecretKey
import com.torve.domain.integrations.IntegrationSecretStore
import com.torve.domain.model.MediaType
import com.torve.domain.repository.PreferencesRepository
import com.torve.domain.sourceavailability.SourceAvailabilityKind
import com.torve.domain.sourceavailability.SourceAvailabilityProvider
import com.torve.domain.sourceavailability.SourceProbe
import com.torve.domain.sourceavailability.SourceAvailabilityRankBoost
import com.torve.domain.sourceavailability.SourceAvailabilitySignal

/**
 * Wraps the existing [PlexLibraryOverlayService.isInLibrary] probe.
 * UNCONFIGURED (returns null) when no Plex server URL or token is set —
 * we never call the service unless we have credentials, so we don't burn
 * a network request announcing failure.
 */
class PlexSourceAvailabilityProvider(
    private val service: PlexLibraryOverlayService,
) : SourceAvailabilityProvider {

    override val kind: SourceAvailabilityKind = SourceAvailabilityKind.PLEX

    override suspend fun prepareBatch(): SourceProbe? =
        if (service.hasLibraryConnections()) ::probe else null

    override suspend fun probe(tmdbId: Int, mediaType: MediaType): SourceAvailabilitySignal? {
        val present = service.isInLibrary(tmdbId, mediaType)
        return if (present) {
            SourceAvailabilitySignal(
                kind = SourceAvailabilityKind.PLEX,
                badge = "In Plex",
                rankBoost = SourceAvailabilityRankBoost.PLEX,
            )
        } else null
    }
}

/**
 * Wraps [JellyfinLibraryOverlayService.isInLibrary]. Same UNCONFIGURED-
 * silent rule as Plex.
 */
class JellyfinSourceAvailabilityProvider(
    private val service: JellyfinLibraryOverlayService,
    private val prefs: PreferencesRepository,
    private val secretStore: IntegrationSecretStore,
) : SourceAvailabilityProvider {

    override val kind: SourceAvailabilityKind = SourceAvailabilityKind.JELLYFIN

    override suspend fun probe(tmdbId: Int, mediaType: MediaType): SourceAvailabilitySignal? =
        runCatching { prepareBatch()?.invoke(tmdbId, mediaType) }.getOrNull()

    override suspend fun prepareBatch(): SourceProbe? {
        if (prefs.getString("jellyfin_server_url").isNullOrBlank()) return null
        if (secretStore.get(IntegrationSecretKey.JELLYFIN_API_KEY).isNullOrBlank()) return null
        return ::probeConfigured
    }

    private suspend fun probeConfigured(tmdbId: Int, mediaType: MediaType): SourceAvailabilitySignal? {
        val present = runCatching { service.isInLibrary(tmdbId, mediaType) }.getOrDefault(false)
        return if (present) {
            SourceAvailabilitySignal(
                kind = SourceAvailabilityKind.JELLYFIN,
                badge = "In Jellyfin",
                rankBoost = SourceAvailabilityRankBoost.JELLYFIN,
            )
        } else null
    }
}
