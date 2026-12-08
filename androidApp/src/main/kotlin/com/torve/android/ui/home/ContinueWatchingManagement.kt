package com.torve.android.ui.home

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.torve.android.R
import com.torve.data.auth.UserIdProvider
import com.torve.data.auth.withPersonalDataScope
import com.torve.domain.model.*
import com.torve.domain.repository.WatchProgressRepository
import com.torve.presentation.watching.ContinueWatchingEntry
import com.torve.presentation.watching.WatchingEpisode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/** A fresh episode target must not inherit the completed episode's resume bookmark. */
internal fun ContinueWatchingEntry.asWatchingEpisodeOrNull(): WatchingEpisode? {
    if (item.type != MediaType.SERIES) return null
    val targetSeason = season ?: return null
    val targetEpisode = episode ?: return null
    return WatchingEpisode(item, targetSeason, Episode(targetEpisode), date = null, remainingAired = remainingAired,
        resume = (positionMs ?: 0) > 0, positionMs = positionMs, progressPercent = progressPercent,
        started = true, activityAt = activityAt)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ContinueWatchingManagementSheet(item: MediaItem, hidden: Boolean, onChange: () -> Unit,
    onDismiss: () -> Unit, busy: Boolean = false, error: Boolean = false) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(item.title, style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.continue_watching_history_kept), style = MaterialTheme.typography.bodyMedium)
            if (error) Text(stringResource(R.string.tv_continue_update_failed), color = MaterialTheme.colorScheme.error)
            FilledTonalButton(onClick = onChange, enabled = !busy,
                modifier = Modifier.fillMaxWidth().testTag("continue_watching_visibility")) {
                Text(stringResource(if (hidden) R.string.tv_action_restore_continue else R.string.tv_action_remove_continue))
            }
        }
    }
}

@Composable
internal fun ContinueWatchingManager(item: MediaItem, onDismiss: () -> Unit) {
    val repo: WatchProgressRepository = koinInject()
    val ids: UserIdProvider = koinInject()
    val owner = ids.currentDataUserIdOrNull()
    var hidden by remember(owner, item.id) { mutableStateOf(false) }
    var busy by remember(owner, item.id) { mutableStateOf(true) }
    var error by remember(owner, item.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(owner, item.id) {
        try { hidden = item.isHiddenFromContinueWatching(repo.getContinueWatchingHiddenKeys()) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { error = true }
        finally { busy = false }
    }
    ContinueWatchingManagementSheet(item, hidden, onChange = {
        scope.launch {
            busy = true; error = false
            try {
                if (owner != ids.currentDataUserIdOrNull()) return@launch
                ids.withPersonalDataScope {
                    val currentHidden = item.isHiddenFromContinueWatching(repo.getContinueWatchingHiddenKeys())
                    repo.setContinueWatchingHidden(item, !currentHidden)
                }
                onDismiss()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = true }
            finally { busy = false }
        }
    }, onDismiss = onDismiss, busy = busy, error = error)
}

/** Detail/search remains a way to restore titles removed from the personal rail. */
@Composable
internal fun ContinueWatchingManagementButton(item: MediaItem) {
    val ids: UserIdProvider = koinInject()
    if (ids.currentDataUserIdOrNull() == null) return
    var open by remember(ids.currentDataUserId(), item.id) { mutableStateOf(false) }
    TextButton(onClick = { open = true }, modifier = Modifier.testTag("manage_continue_watching")) {
        Text(stringResource(R.string.continue_watching_manage))
    }
    if (open) ContinueWatchingManager(item) { open = false }
}
