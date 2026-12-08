package com.torve.android.ui.detail

import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.torve.android.R
import com.torve.android.download.DownloadWorker
import com.torve.android.ui.watchlist.saveOfflineServerPoster
import com.torve.data.auth.UserIdProvider
import com.torve.data.auth.withPersonalDataScope
import com.torve.data.integrations.PlexCatalogMatch
import com.torve.data.integrations.ServerDownloadPlan
import com.torve.data.integrations.ServerDownloads
import com.torve.data.integrations.ServerLibrary
import com.torve.data.integrations.ServerLibraryEntry
import com.torve.data.integrations.ServerLibraryQuery
import com.torve.data.integrations.ServerLibraryTitle
import com.torve.domain.model.Download
import com.torve.domain.model.InstalledAddon
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.repository.DownloadRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.compose.koinInject

/** No season or episode selects the entire title. A season without an episode selects that season. */
internal data class DetailDownloadTarget(val season: Int? = null, val episode: Int? = null)

@Composable
internal fun DetailDownloadScopeDialog(
    season: Int?, episode: Int?, selectedSeason: Int, onSelect: (DetailDownloadTarget) -> Unit, onDismiss: () -> Unit,
) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.action_download)) },
        text = { Column {
            if (season != null && episode != null) {
                TextButton(onClick = { onSelect(DetailDownloadTarget(season, episode)) }) {
                    Text(stringResource(R.string.detail_download_episode, season, episode))
                }
            }
            if (selectedSeason > 0) TextButton(onClick = { onSelect(DetailDownloadTarget(selectedSeason)) }) {
                Text(stringResource(R.string.detail_download_season, selectedSeason))
            }
            TextButton(onClick = { onSelect(DetailDownloadTarget()) }) { Text(stringResource(R.string.detail_download_show)) }
        } }, confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } })
}

@Composable
internal fun DetailDownloadSourceDialog(
    item: MediaItem, target: DetailDownloadTarget, match: PlexCatalogMatch?, owner: String,
    addons: List<InstalledAddon>, canBrowseSources: Boolean, bulkActive: Boolean,
    onBrowseSources: () -> Unit, onQueueAddon: (InstalledAddon) -> Unit, onDismiss: () -> Unit,
    library: ServerLibrary = koinInject(), repo: DownloadRepository = koinInject(), users: UserIdProvider = koinInject(),
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val servers by produceState<List<ServerLibraryTitle>?>(null, item.id, target, match, owner) {
        value = try {
            withTimeoutOrNull(12_000L) {
                library.catalogueDetails(item, match, target.season.takeIf { target.episode != null }, target.episode)
            }.orEmpty().filter { title ->
                val entry = title.detail.entry
                when {
                    item.type == MediaType.MOVIE -> entry.type == "movie"
                    target.episode != null -> entry.type == "episode" && entry.seasonNumber == target.season && entry.index == target.episode
                    else -> entry.type == "show"
                }
            }.distinctBy { it.key }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { emptyList() }
    }
    val bulk = item.type == MediaType.SERIES && target.episode == null
    var preparing by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf(false) }
    var selectedServer by remember { mutableStateOf<ServerLibraryTitle?>(null) }
    var selectedAddon by remember { mutableStateOf<InstalledAddon?>(null) }
    var plan by remember { mutableStateOf<ServerDownloadPlan?>(null) }
    var missing by remember { mutableStateOf<List<Download>>(emptyList()) }
    fun prepare(server: ServerLibraryTitle) {
        preparing = true
        problem = false
        scope.launch {
            try {
                users.withPersonalDataScope {
                    val connection = server.connection
                    val root = server.detail.entry
                    val result = withTimeoutOrNull(90_000L) {
                        val entry = if (bulk && target.season != null) {
                            library.findDownloadSeason(server, target.season)
                        } else root
                        if (entry == null) return@withTimeoutOrNull null
                        val existing = repo.getAllDownloads()
                        library.downloadPlan(connection.provider, connection.url, entry, existing).also { missing = it.missing(existing) }
                    }
                    if (result == null || result.downloads.isEmpty()) problem = true
                    else { selectedServer = server; plan = result }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { problem = true }
            finally { preparing = false }
        }
    }

    val currentPlan = plan
    val addon = selectedAddon
    if (currentPlan == null && addon == null) {
        AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.detail_download_source)) },
            text = { Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                if (preparing || servers == null) CircularProgressIndicator(Modifier.align(androidx.compose.ui.Alignment.CenterHorizontally))
                if (problem) Text(stringResource(R.string.error_download_failed), color = MaterialTheme.colorScheme.error)
                servers.orEmpty().forEach { source ->
                    TextButton(onClick = { prepare(source) }, enabled = !preparing, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth()) {
                            Text("${source.connection.title} · ${source.connection.name}")
                            source.detail.video?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
                if (bulk) addons.forEach { row ->
                    TextButton(onClick = { selectedAddon = row }, enabled = !bulkActive && !preparing) { Text(row.manifest.name) }
                } else if (canBrowseSources) TextButton(onClick = onBrowseSources, enabled = !preparing) {
                    Text(stringResource(R.string.detail_download_browse_sources))
                }
                if (servers?.isEmpty() == true && (if (bulk) addons.isEmpty() else !canBrowseSources)) {
                    Text(stringResource(R.string.detail_download_no_sources))
                }
            } }, confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } })
    } else {
        val size = currentPlan?.let { ServerDownloads.size(missing) }
        val free = context.filesDir.usableSpace
        val tooLarge = size?.totalBytes?.let { it > free } == true
        AlertDialog(onDismissRequest = { if (!preparing) { plan = null; selectedAddon = null } },
            title = { Text(stringResource(R.string.action_download)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(item.title)
                if (currentPlan != null) {
                    Text(stringResource(R.string.download_items_count, missing.size))
                    size?.totalBytes?.let { Text(Formatter.formatFileSize(context, it)) }
                    if (tooLarge) Text(stringResource(R.string.detail_download_insufficient_space), color = MaterialTheme.colorScheme.error)
                    if (missing.isEmpty()) Text(stringResource(R.string.detail_download_already_saved))
                } else if (addon != null) {
                    Text(addon.manifest.name)
                    Text(stringResource(R.string.detail_download_batch_scope))
                }
                if (problem) Text(stringResource(R.string.error_download_failed), color = MaterialTheme.colorScheme.error)
            } }, confirmButton = {
                TextButton(enabled = !preparing && !tooLarge && (currentPlan == null || missing.isNotEmpty()), onClick = {
                    if (addon != null) { onQueueAddon(addon); return@TextButton }
                    val ready = currentPlan ?: return@TextButton
                    val server = selectedServer ?: return@TextButton
                    preparing = true
                    problem = false
                    scope.launch {
                        try {
                            users.withPersonalDataScope {
                                check(library.allowed() && owner == users.currentDataUserId())
                                val poster = saveOfflineServerPoster(context, ready.poster, owner + server.key)
                                for (download in ready.missing(repo.getAllDownloads())) {
                                    ensureActive()
                                    check(library.allowed())
                                    val saved = repo.enqueueDownload(download.copy(posterUrl = poster))
                                    DownloadWorker.enqueue(context, saved.id)
                                }
                            }
                            Toast.makeText(context, R.string.action_download_queued, Toast.LENGTH_SHORT).show()
                            onDismiss()
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { problem = true }
                        finally { preparing = false }
                    }
                }) { Text(stringResource(R.string.action_download)) }
            }, dismissButton = { TextButton(enabled = !preparing, onClick = { plan = null; selectedAddon = null }) {
                Text(stringResource(R.string.common_cancel))
            } })
    }
}

private suspend fun ServerLibrary.findDownloadSeason(source: ServerLibraryTitle, season: Int): ServerLibraryEntry? {
    val connection = source.connection
    val show = source.detail.entry
    var offset = 0
    while (true) {
        val page = page(connection.provider, connection.url, null, show.id, offset, ServerLibraryQuery()) ?: return null
        page.entries.firstOrNull { it.type == "season" && it.index == season }?.let { return it.withParent(show) }
        offset = page.nextOffset?.takeIf { it > offset } ?: return null
    }
}
