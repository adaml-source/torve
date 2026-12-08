package com.torve.android.ui.detail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import com.torve.data.integrations.EmbyAvailability
import com.torve.data.integrations.EmbyLibrary
import com.torve.domain.model.MediaItem
import com.torve.presentation.settings.SettingsUiState
import kotlinx.coroutines.CancellationException

@Composable
internal fun rememberEmbyAvailability(library: EmbyLibrary, settings: SettingsUiState, item: MediaItem?, allowed: Boolean): EmbyAvailability? {
    if (!allowed || settings.embyServerUrl.isBlank() || item == null) return null
    return key(settings.personalDataUserId, settings.embyConnectionRevision, settings.embyServerUrl, item.id,
        item.type, item.tmdbId, item.imdbId, item.isStubDetail, item.isContentPlaceholder, item.catalogueNotice) {
        produceState<EmbyAvailability?>(null) {
            value = try {
                library.availability(item)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }.value
    }
}
