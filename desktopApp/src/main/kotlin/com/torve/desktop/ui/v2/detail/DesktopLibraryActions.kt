package com.torve.desktop.ui.v2.detail

import com.torve.desktop.ui.l10n.ds

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.torve.data.auth.UserIdProvider
import com.torve.data.auth.withPersonalDataScope
import com.torve.data.integrations.EmbyAvailability
import com.torve.data.integrations.EmbyLibrary
import com.torve.data.integrations.JellyfinLibraryOverlayService
import com.torve.data.integrations.LibraryServerAvailability
import com.torve.data.integrations.LibraryServerPlayback
import com.torve.data.integrations.PlexCatalogAvailability
import com.torve.data.integrations.PlexLibraryOverlayService
import com.torve.data.integrations.PlexMediaPlayback
import com.torve.data.integrations.SeerrGuestRequests
import com.torve.data.profile.FamilyControls
import com.torve.desktop.ui.v2.settings.desktopSeerrSiteLabel
import com.torve.domain.integrations.MediaLifecycleState
import com.torve.domain.device.DeviceIdProvider
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.repository.MetadataRepository
import com.torve.presentation.settings.SettingsUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.mp.KoinPlatform

class DesktopLibraryPlayback(val url: String, val headers: Map<String, String>, val owner: String, val provider: String)

@Composable
internal fun rememberDesktopPlex(item: MediaItem, settings: SettingsUiState, season: Int, episodes: List<Int>): PlexCatalogAvailability? {
    if (settings.plexServers.isEmpty() || settings.personalDataUserId == null) return null
    val koin = KoinPlatform.getKoin()
    val family = remember { koin.get<FamilyControls>() }
    val access by family.state.collectAsState()
    if (!access.loaded || access.isKids || access.needsUnlock) return null
    val library = remember { koin.get<PlexLibraryOverlayService>() }
    val users = remember { koin.get<UserIdProvider>() }
    return key(settings.personalDataUserId, settings.plexServers, settings.plexServerRevision, settings.plexAccessToken,
        item.id, item.type, item.tmdbId, item.imdbId, item.isStubDetail, item.isContentPlaceholder, item.catalogueNotice, season, episodes) {
        produceState<PlexCatalogAvailability?>(null) {
            value = try {
                users.withPersonalDataScope { library.catalogAvailability(item, season, episodes) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
        }.value
    }
}

@Composable
internal fun rememberDesktopEmby(item: MediaItem, settings: SettingsUiState): EmbyAvailability? {
    if (settings.embyServerUrl.isBlank() || settings.personalDataUserId == null) return null
    val family = remember { KoinPlatform.getKoin().get<FamilyControls>() }
    val access by family.state.collectAsState()
    if (!access.loaded || access.isKids || access.needsUnlock) return null
    val library = remember { KoinPlatform.getKoin().get<EmbyLibrary>() }
    return key(settings.personalDataUserId, settings.embyServerUrl, settings.embyConnectionRevision,
        item.id, item.type, item.tmdbId, item.imdbId, item.isStubDetail, item.isContentPlaceholder, item.catalogueNotice) {
        produceState<EmbyAvailability?>(null) {
            value = try { library.availability(item) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
        }.value
    }
}

@Composable
internal fun rememberDesktopJellyfin(item: MediaItem, settings: SettingsUiState): LibraryServerAvailability? {
    if (!settings.jellyfinConfigured || settings.personalDataUserId == null) return null
    val koin = KoinPlatform.getKoin()
    val family = remember { koin.get<FamilyControls>() }
    val access by family.state.collectAsState()
    if (!access.loaded || access.isKids || access.needsUnlock) return null
    val library = remember { koin.get<JellyfinLibraryOverlayService>() }
    val users = remember { koin.get<UserIdProvider>() }
    return key(settings.personalDataUserId, settings.jellyfinServerRevision, settings.jellyfinServerUrl,
        settings.jellyfinApiKey, settings.selectedJellyfinUserId,
        item.id, item.type, item.tmdbId, item.imdbId, item.isStubDetail, item.isContentPlaceholder, item.catalogueNotice) {
        produceState<LibraryServerAvailability?>(null) {
            value = try { users.withPersonalDataScope { library.catalogAvailability(item) } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
        }.value
    }
}

@Composable
internal fun DesktopLibraryBadge(available: Boolean, provider: String) {
    val label = if (available) "Available on $provider" else "Unavailable on $provider"
    val tint = if (available) Color(0xFF55D79C) else Color(0xFFFF777F)
    Surface(color = Color.Black.copy(alpha = .9f), shape = RoundedCornerShape(5.dp),
        border = BorderStroke(1.dp, tint.copy(alpha = .7f)), modifier = Modifier.semantics { contentDescription = label }) {
        Text(provider, Modifier.padding(horizontal = 6.dp, vertical = 3.dp), color = tint, style = MaterialTheme.typography.labelSmall)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DesktopExternalLibraryActions(
    item: MediaItem,
    season: Int?,
    episode: Int?,
    emby: EmbyAvailability?,
    jellyfin: LibraryServerAvailability?,
    plex: PlexCatalogAvailability?,
    settings: SettingsUiState,
    onPlayLibrary: (DesktopLibraryPlayback, MediaItem, Int?, Int?) -> Unit,
) {
    val owner = settings.personalDataUserId ?: return
    if (item.isContentPlaceholder || item.isStubDetail || item.catalogueNotice != null) return
    val koin = KoinPlatform.getKoin()
    val family = remember { koin.get<FamilyControls>() }
    val access by family.state.collectAsState()
    if (!access.loaded || access.isKids || access.needsUnlock) return
    key(owner, item.id, item.type, season, episode, settings.embyConnectionRevision, settings.jellyfinServerRevision, settings.plexServerRevision, settings.plexServers) {
        val scope = rememberCoroutineScope()
        val library = remember { koin.get<EmbyLibrary>() }
        val users = remember { koin.get<UserIdProvider>() }
        val isSeries = item.type == MediaType.SERIES
        val canPlayEmby = if (isSeries) "s${season}e$episode" in emby?.episodeKeys.orEmpty() else emby?.titleAvailable == true
        val canPlayJellyfin = jellyfin?.contains(if (isSeries) "s${season}e$episode" else "movie") == true
        val canPlayPlex = if (isSeries) episode != null && plex?.episodeAvailability(episode) == true else plex?.titleAvailable == true
        val sites = settings.seerrRequestSiteUrls
        var opening by remember { mutableStateOf(false) }
        var showRequest by remember { mutableStateOf(false) }
        var playbackError by remember { mutableStateOf<String?>(null) }
        var plexOptions by remember { mutableStateOf(emptyList<PlexMediaPlayback>()) }
        fun playPlex(route: PlexMediaPlayback) {
            if (users.currentDataUserId() != owner || !library.allowed() || settings.plexServers.none { it.url == route.server.url }) return
            onPlayLibrary(DesktopLibraryPlayback(route.url, route.requestHeadersForPlayer(), owner, "plex"), item, season, episode)
        }
        var libraryOptions by remember { mutableStateOf(emptyList<LibraryServerPlayback>()) }
        fun playLibrary(route: LibraryServerPlayback) {
            if (users.currentDataUserId() != owner || !library.allowed()) return
            onPlayLibrary(DesktopLibraryPlayback(route.url, route.headers, owner, route.provider.lowercase()), item, season, episode)
        }
        fun openLibrary(provider: String) {
            opening = true
            playbackError = null
            scope.launch {
                try {
                    val routes = users.withPersonalDataScope {
                        if (provider == "Emby") library.serverPlaybackOptions(item, season, episode)
                        else koin.get<JellyfinLibraryOverlayService>().serverPlaybackOptions(item, season, episode)
                    }
                    when (routes.size) {
                        0 -> playbackError = "No $provider server can play this video right now."
                        1 -> playLibrary(routes.first())
                        else -> libraryOptions = routes
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    playbackError = "Couldn’t play this video from $provider."
                } finally {
                    opening = false
                }
            }
        }
        if (emby != null || jellyfin != null || plex != null || sites.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (plex != null) DesktopLibraryBadge(plex.titleAvailable, "Plex")
                emby?.titleStatus?.let { DesktopLibraryBadge(it, "Emby") }
                jellyfin?.titleAvailable?.let { DesktopLibraryBadge(it, "Jellyfin") }
                if (canPlayPlex) OutlinedButton(enabled = !opening, onClick = {
                    opening = true
                    playbackError = null
                    scope.launch {
                        try {
                            val routes = users.withPersonalDataScope {
                                val client = koin.get<DeviceIdProvider>().getDeviceId()
                                koin.get<PlexLibraryOverlayService>().catalogPlaybackOptions(item, null, season, episode, client)
                            }
                            when (routes.size) {
                                0 -> playbackError = "No Plex server can play this video right now."
                                1 -> playPlex(routes.first())
                                else -> plexOptions = routes
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            playbackError = "Couldn’t play this video from Plex."
                        } finally {
                            opening = false
                        }
                    }
                }) { Text(if (settings.plexServers.size > 1) ds("Choose Plex server") else ds("Watch on Plex")) }
                if (canPlayEmby) OutlinedButton(enabled = !opening, onClick = { openLibrary("Emby") }) {
                    Text(if (settings.embyServers.size > 1) ds("Choose Emby server") else ds("Watch on Emby"))
                }
                if (canPlayJellyfin) OutlinedButton(enabled = !opening, onClick = { openLibrary("Jellyfin") }) {
                    val count = settings.jellyfinServers.size + if (settings.jellyfinConnected) 1 else 0
                    Text(if (count > 1) ds("Choose Jellyfin server") else ds("Watch on Jellyfin"))
                }
                if (sites.isNotEmpty() && (!isSeries || season != null)) {
                    OutlinedButton(onClick = { showRequest = true }) { Text(ds("Request from Seerr")) }
                }
            }
            playbackError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        if (plexOptions.isNotEmpty()) {
            AlertDialog(
                onDismissRequest = { plexOptions = emptyList() },
                title = { Text(ds("Choose Plex server")) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        for (route in plexOptions) TextButton(onClick = {
                            plexOptions = emptyList()
                            playPlex(route)
                        }) { Text(route.server.name) }
                    }
                },
                confirmButton = { TextButton(onClick = { plexOptions = emptyList() }) { Text(ds("Cancel")) } },
            )
        }
        if (libraryOptions.isNotEmpty()) {
            AlertDialog(
                onDismissRequest = { libraryOptions = emptyList() },
                title = { Text("Choose ${libraryOptions.firstOrNull()?.provider.orEmpty()} server") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        for (route in libraryOptions) TextButton(onClick = {
                            libraryOptions = emptyList()
                            playLibrary(route)
                        }) { Text(route.server.name) }
                    }
                },
                confirmButton = { TextButton(onClick = { libraryOptions = emptyList() }) { Text(ds("Cancel")) } },
            )
        }
        if (showRequest && sites.isNotEmpty()) {
            DesktopSeerrDestination(item, season ?: 1, settings, onDismiss = { showRequest = false })
        }
    }
}

@Composable
private fun DesktopSeerrDestination(item: MediaItem, season: Int, settings: SettingsUiState, onDismiss: () -> Unit) {
    val koin = KoinPlatform.getKoin()
    val users = remember { koin.get<UserIdProvider>() }
    val requests = remember { koin.get<SeerrGuestRequests>() }
    val family = remember { koin.get<FamilyControls>() }
    val metadata = remember { koin.get<MetadataRepository>() }
    val scope = rememberCoroutineScope()
    val isSeries = item.type == MediaType.SERIES
    val sites = settings.seerrRequestSiteUrls
    var selected by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(ds("Request from Seerr")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (isSeries) ds("%1\$s · Season %2\$d").format(item.title, season) else item.title)
                if (!sent) for (site in sites) {
                    val label = desktopSeerrSiteLabel(site, settings.seerrRequestDestinationNames)
                    OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = !busy,
                        onClick = { selected = site; message = null }) { Text(if (site == selected) "✓ $label" else label) }
                }
                message?.let { Text(it) }
            }
        },
        confirmButton = {
            val site = selected?.takeIf { it in sites }
            if (!sent && site != null) Button(enabled = !busy, onClick = {
                busy = true
                message = null
                scope.launch {
                    try {
                        val receipt = users.withPersonalDataScope {
                            check(users.currentDataUserId() == settings.personalDataUserId &&
                                family.state.value.let { it.loaded && !it.needsUnlock && !it.isKids }) { "Seerr is unavailable for this profile." }
                            check(requests.signedIn(site)) { "Sign in to this site in Seerr settings first." }
                            val imdb = item.imdbId ?: item.id.takeIf { it.matches(Regex("tt[0-9]+")) }
                            val tmdb = item.tmdbId ?: imdb?.let { metadata.findByImdbId(it, if (isSeries) "tv" else "movie")?.tmdbId }
                            requests.submit(site, item.copy(tmdbId = tmdb), season)
                        }
                        sent = true
                        message = if (receipt.state == MediaLifecycleState.AVAILABLE) "Already available on this server."
                        else "Request sent to ${settings.seerrRequestDestinationNames[site] ?: site.removePrefix("https://")}."
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        message = failure.message?.takeIf { it.length < 170 } ?: "Couldn’t send the Seerr request."
                    } finally {
                        busy = false
                    }
                }
            }) { Text(if (busy) ds("Sending…") else ds("Send request")) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(ds("Close")) } },
    )
}
