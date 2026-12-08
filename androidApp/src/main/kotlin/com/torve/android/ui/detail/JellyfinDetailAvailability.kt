package com.torve.android.ui.detail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import com.torve.data.auth.UserIdProvider
import com.torve.data.auth.withPersonalDataScope
import com.torve.data.integrations.JellyfinLibraryOverlayService
import com.torve.data.integrations.LibraryServerAvailability
import com.torve.domain.integrations.MediaLifecycleState
import com.torve.domain.model.MediaItem
import com.torve.presentation.settings.SettingsUiState
import kotlinx.coroutines.CancellationException
import org.koin.compose.koinInject

@Composable
internal fun rememberJellyfinDetailAvailability(
    library: JellyfinLibraryOverlayService,
    item: MediaItem?,
    settings: SettingsUiState,
    allowed: Boolean,
    requestStatus: MediaLifecycleState?,
): LibraryServerAvailability? {
    val users: UserIdProvider = koinInject()
    val owner = users.currentDataUserId()
    val catalogItem = item?.takeIf {
        allowed && settings.personalDataUserId == owner && settings.jellyfinConfigured
    } ?: return null
    return key(owner, settings.jellyfinServerRevision, settings.jellyfinServerUrl, settings.jellyfinApiKey, settings.selectedJellyfinUserId,
        catalogItem.id, catalogItem.tmdbId, catalogItem.imdbId, catalogItem.type, requestStatus) {
        produceState<LibraryServerAvailability?>(null) {
            value = try {
                users.withPersonalDataScope {
                    library.catalogAvailability(catalogItem)
                        .takeIf { users.currentDataUserId() == owner }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }.value
    }
}
