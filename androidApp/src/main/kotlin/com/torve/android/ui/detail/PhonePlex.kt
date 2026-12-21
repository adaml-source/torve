package com.torve.android.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.torve.android.R
import com.torve.android.files.PendingAuthenticatedPlayback
import com.torve.android.files.ServerInitialTracks
import com.torve.android.ui.community.parityLabel
import com.torve.android.ui.theme.Emerald
import com.torve.android.ui.theme.Ruby
import com.torve.data.addon.SourceLanguages
import com.torve.data.auth.UserIdProvider
import com.torve.data.auth.withPersonalDataScope
import com.torve.data.integrations.PlexCatalogMatch
import com.torve.data.integrations.PlexLibraryOverlayService
import com.torve.data.integrations.PlexMediaPlayback
import com.torve.data.profile.FamilyControls
import com.torve.domain.device.DeviceIdProvider
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.model.Season
import com.torve.presentation.settings.SettingsViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.compose.koinInject
import java.util.Locale

internal class PhonePlexConnection(
    private val owner: String,
    private val server: String,
    private val token: String,
    private val servers: List<com.torve.data.integrations.PlexServer>,
    private val revision: Int,
    private val settings: SettingsViewModel,
    private val family: FamilyControls,
    private val users: UserIdProvider,
    private val device: DeviceIdProvider,
    private val library: PlexLibraryOverlayService,
) {
    fun isCurrent(): Boolean = owner == users.currentDataUserId() &&
        settings.state.value.let { it.personalDataUserId == owner && it.plexConnected &&
            it.plexServerUrl == server && it.plexAccessToken == token && it.plexServers == servers && it.plexServerRevision == revision } &&
        family.state.value.let { it.loaded && !it.needsUnlock && !it.isKids }

    suspend fun <T> query(read: suspend PlexLibraryOverlayService.() -> T): Result<T>? = try {
        withTimeoutOrNull(8_000L) {
            users.withPersonalDataScope {
                if (!isCurrent()) return@withPersonalDataScope null
                Result.success(library.read()).takeIf { isCurrent() }
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    suspend fun catalogPlayback(item: MediaItem, match: PlexCatalogMatch?, season: Int?, episode: Int?) =
        query { catalogPlayback(item, match, season, episode, device.getDeviceId()) }?.getOrNull()

    suspend fun playbackOptions(item: MediaItem, match: PlexCatalogMatch?, season: Int?, episode: Int?) =
        query { catalogPlaybackOptions(item, match, season, episode, device.getDeviceId()) }?.getOrNull().orEmpty()

    suspend fun playbackWithTracks(choice: PlexPlaybackChoice): PlexMediaPlayback? {
        if (choice.audioId == null && choice.subtitleId == null) return choice.source.takeIf { isCurrent() }
        return query { catalogPlaybackWithTracks(choice.source, device.getDeviceId(), choice.audioId, choice.subtitleId) }?.getOrNull()
    }

    suspend fun playLibraryItem(id: String, serverUrl: String) =
        query { libraryPlayback(id, device.getDeviceId(), serverUrl) }?.getOrNull()

    fun stage(route: PlexMediaPlayback): Boolean {
        if (!isCurrent() || servers.none { it.url == route.server.url }) return false
        PendingAuthenticatedPlayback.stage(route.url, owner, route.requestHeadersForPlayer(), quality = route.qualityPlan, tracks = route.initialTracks())
        return true
    }
}

internal fun PlexMediaPlayback.initialTracks(): ServerInitialTracks? =
    ServerInitialTracks(initialAudioIndex, initialSubtitleIndex, subtitlesEnabled)
        .takeIf { it.audioIndex != null || it.subtitleIndex != null || it.subtitlesEnabled != null }

@Composable
internal fun rememberPhonePlexConnection(settings: SettingsViewModel): PhonePlexConnection? {
    val family: FamilyControls = koinInject()
    val users: UserIdProvider = koinInject()
    val device: DeviceIdProvider = koinInject()
    val library: PlexLibraryOverlayService = koinInject()
    val settingsState by settings.state.collectAsState()
    val profile by family.state.collectAsState()
    val owner = users.currentDataUserId()
    val server = settingsState.plexServerUrl
    val allowed = settingsState.personalDataUserId == owner && settingsState.plexConnected &&
        profile.loaded && !profile.needsUnlock && !profile.isKids
    val token = settingsState.plexAccessToken
    val servers = settingsState.plexServers
    val revision = settingsState.plexServerRevision
    return remember(owner, server, allowed, token, servers, revision) {
        if (allowed) PhonePlexConnection(owner, server, token, servers, revision, settings, family, users, device, library) else null
    }
}

internal data class PhonePlexAvailability(val audio: List<String>?) {
    val available: Boolean get() = audio != null
}

internal data class PhonePlexDetail(
    val match: PlexCatalogMatch?,
    val title: PhonePlexAvailability?,
    val episodes: Map<Int, PhonePlexAvailability>,
)

@Composable
internal fun rememberPhonePlexDetail(
    connection: PhonePlexConnection?,
    item: MediaItem?,
    season: Int,
    seasonDetail: Season?,
): PhonePlexDetail {
    val catalogItem = item?.takeIf {
        !it.isContentPlaceholder && !it.isStubDetail && it.catalogueNotice == null &&
            ((it.tmdbId ?: 0) > 0 || (it.imdbId ?: it.id).matches(Regex("tt[0-9]+")))
    }
    val matchResult by key(connection, catalogItem?.id, catalogItem?.tmdbId, catalogItem?.imdbId,
        catalogItem?.type, catalogItem?.title, catalogItem?.year) {
        produceState<Result<PlexCatalogMatch?>?>(null) {
            if (connection != null && catalogItem != null) value = connection.query { catalogMatch(catalogItem) }
        }
    }
    val match = matchResult?.getOrNull()
    val episodeNumbers = seasonDetail?.takeIf { it.seasonNumber == season }?.episodes.orEmpty().map { it.episodeNumber }.toSet()
    val episodes by key(connection, catalogItem?.id, matchResult, season, episodeNumbers) {
        produceState<Map<Int, PhonePlexAvailability>>(emptyMap()) {
            if (connection == null || catalogItem?.type != MediaType.SERIES || episodeNumbers.isEmpty()) return@produceState
            value = when {
                match != null -> connection.query { catalogSeasonAudioLanguages(catalogItem, match, season, episodeNumbers) }
                    ?.getOrNull().orEmpty().mapValues { PhonePlexAvailability(it.value) }
                matchResult?.isSuccess == true -> episodeNumbers.associateWith { PhonePlexAvailability(null) }
                else -> emptyMap()
            }
        }
    }
    val title by key(connection, catalogItem?.id, matchResult) {
        produceState<PhonePlexAvailability?>(null) {
            value = when {
                connection == null || matchResult?.isSuccess != true -> null
                match == null -> PhonePlexAvailability(null)
                catalogItem?.type == MediaType.SERIES -> PhonePlexAvailability(emptyList())
                catalogItem != null -> connection.query { catalogAudioLanguages(catalogItem, match, null, null) }
                    ?.fold({ PhonePlexAvailability(it) }, { null })
                else -> null
            }
        }
    }
    return PhonePlexDetail(match, title, episodes)
}

private val plexLanguageFlags by lazy { SourceLanguages.allOptions().associate { it.code to it.flag } }

@Composable
internal fun PhonePlexBadge(status: PhonePlexAvailability, modifier: Modifier = Modifier) {
    PhoneLibraryProviderBadge(status, "Plex", modifier)
}

@Composable
internal fun PhoneJellyfinBadge(available: Boolean, modifier: Modifier = Modifier) {
    PhoneLibraryProviderBadge(PhonePlexAvailability(if (available) emptyList() else null), "Jellyfin", modifier)
}

@Composable
internal fun PhoneEmbyBadge(available: Boolean, modifier: Modifier = Modifier) {
    PhoneLibraryProviderBadge(PhonePlexAvailability(if (available) emptyList() else null), "Emby", modifier)
}

@Composable
private fun PhoneLibraryProviderBadge(status: PhonePlexAvailability, provider: String, modifier: Modifier) {
    val accent = if (status.available) Emerald else Ruby
    val message = when (provider) {
        "Jellyfin" -> androidx.compose.ui.res.stringResource(if (status.available) R.string.jellyfin_available else R.string.jellyfin_unavailable)
        "Emby" -> androidx.compose.ui.res.stringResource(if (status.available) R.string.emby_available else R.string.emby_unavailable)
        else -> parityLabel(if (status.available) "Available on Plex" else "Unavailable on Plex")
    }
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    val languages = status.audio.orEmpty().distinct()
    val description = if (languages.isEmpty()) message else "$message. " +
        languages.joinToString(", ") { Locale.forLanguageTag(it).getDisplayName(locale) }
    val shape = RoundedCornerShape(5.dp)
    Row(
        modifier.testTag("detail.${provider.lowercase()}.${if (status.available) "available" else "unavailable"}")
            .background(Color.Black.copy(alpha = 0.9f), shape)
            .border(1.dp, accent.copy(alpha = 0.7f), shape)
            .padding(horizontal = 5.dp, vertical = 3.dp)
            .clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (provider != "Plex") Text(provider, fontSize = 10.sp, lineHeight = 12.sp, color = accent)
        else Icon(painterResource(R.drawable.ic_plex_wordmark), null, Modifier.size(25.dp, 12.dp), tint = accent)
        languages.take(3).forEach { code ->
            val flag = SourceLanguages.normalize(code)?.let(plexLanguageFlags::get)
            if (flag != null) Text(flag, fontSize = 10.sp, lineHeight = 12.sp)
            else Icon(Icons.Rounded.Language, null, Modifier.size(10.dp), tint = Color.White)
        }
        if (languages.size > 3) Text("+${languages.size - 3}", color = Color.White, style = MaterialTheme.typography.labelSmall)
    }
}
