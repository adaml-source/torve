package com.torve.android.ui.watchlist

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.torve.android.download.DownloadWorker
import com.torve.android.ui.community.parityLabel
import com.torve.data.auth.UserIdProvider
import com.torve.data.auth.withPersonalDataScope
import com.torve.data.integrations.*
import com.torve.domain.model.Download
import com.torve.domain.model.DownloadStatus
import com.torve.domain.repository.DownloadRepository
import kotlinx.coroutines.*
import org.koin.compose.koinInject
import java.io.File
import java.net.HttpURLConnection
import java.security.MessageDigest

/** Called only by the phone layout; TV detail surfaces do not expose downloads. */
@Composable
internal fun ServerLibraryDownloadControl(entry: ServerLibraryEntry, connection: ServerLibraryConnection,
    owner: String, service: ServerLibrary, users: UserIdProvider,
    episodeRow: Boolean = false, existingDownloads: List<Download>? = null,
    repo: DownloadRepository = koinInject()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var preparing by remember { mutableStateOf(false) }
    var queuing by remember { mutableStateOf(false) }
    var plan by remember { mutableStateOf<ServerDownloadPlan?>(null) }
    var missing by remember { mutableStateOf<List<Download>>(emptyList()) }
    var downloads by remember { mutableStateOf<List<Download>>(emptyList()) }
    var message by remember { mutableStateOf<String?>(null) }
    val group = ServerDownloads.mediaId(connection.provider, connection.url, entry)
    LaunchedEffect(owner, group, existingDownloads == null) {
        if (existingDownloads != null) return@LaunchedEffect
        while (isActive) {
            try { downloads = users.withPersonalDataScope { repo.getAllDownloads() } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { downloads = emptyList() }
            delay(2000)
        }
    }
    val matching = (existingDownloads ?: downloads).filter { it.mediaId == group &&
        (entry.type !in setOf("season", "episode") || it.seasonNumber == if (entry.type == "season") entry.index else entry.seasonNumber) &&
        (entry.type != "episode" || it.episodeNumber == entry.index) }
    val completed = matching.count { it.status == DownloadStatus.COMPLETED }
    val alreadyQueued = matching.any { it.status != DownloadStatus.FAILED }
    val label = parityLabel(when {
        preparing -> "Preparing download…"
        queuing -> "Adding downloads…"
        entry.type in setOf("movie", "episode") && completed > 0 -> "Downloaded"
        entry.type in setOf("movie", "episode") && alreadyQueued -> "In Downloads"
        else -> "Download"
    })
    fun prepare(target: ServerLibraryEntry) {
        menu = false; preparing = true; message = null
        scope.launch {
            try {
                users.withPersonalDataScope {
                    val existing = repo.getAllDownloads()
                    val result = withTimeout(60_000) { service.downloadPlan(connection.provider, connection.url, target, existing) }
                    if (result.downloads.isEmpty()) message = "No files are available to download from this server."
                    else { missing = result.missing(existing); plan = result }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { message = "Could not prepare downloads. Check your media server connection and try again." }
            finally { preparing = false }
        }
    }
    LaunchedEffect(message) {
        message?.let { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_LONG).show(); message = null }
    }
        Box {
            IconButton(onClick = { if (entry.type in setOf("movie", "episode")) prepare(entry) else menu = true },
                enabled = !preparing && !queuing && !(entry.type in setOf("movie", "episode") && alreadyQueued),
                modifier = Modifier.size(if (episodeRow) 44.dp else 50.dp).testTag(if (episodeRow) "library.server.episode.download.${entry.id}" else "library.server.download")) {
                if (preparing || queuing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Icon(if (completed > 0 && entry.type in setOf("movie", "episode")) Icons.Rounded.CheckCircle else Icons.Rounded.Download,
                    label, modifier = Modifier.size(if (episodeRow) 18.dp else 22.dp), tint = MaterialTheme.colorScheme.primary)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (entry.type == "episode") DropdownMenuItem(text = { Text(parityLabel("Download episode")) }, onClick = { prepare(entry) }, enabled = !alreadyQueued)
                entry.seasonEntry()?.let { season -> DropdownMenuItem(text = { Text(parityLabel("Download season")) }, onClick = { prepare(season) }) }
                entry.showEntry()?.let { show -> DropdownMenuItem(text = { Text(parityLabel("Download entire show")) }, onClick = { prepare(show) }) }
            }
        }
    plan?.let { selected ->
        val size = ServerDownloads.size(missing)
        val formattedSize = size.totalBytes?.let { android.text.format.Formatter.formatFileSize(context, it) }
            ?: if (size.knownBytes > 0) "At least ${android.text.format.Formatter.formatFileSize(context, size.knownBytes)}" else "Size unavailable"
        val insufficientSpace = size.totalBytes?.let { it > context.filesDir.usableSpace } == true
        AlertDialog(onDismissRequest = { if (!queuing) plan = null }, title = { Text(parityLabel("Download for offline playback")) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(selected.title, style = MaterialTheme.typography.titleMedium)
                Text(parityLabel("${missing.size} videos to download"))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(parityLabel("Download size")); Text(formattedSize, style = MaterialTheme.typography.titleMedium)
                }
                if (size.unknownFiles > 0) Text(parityLabel("The server did not report a size for ${size.unknownFiles} files."))
                if (selected.downloads.size > missing.size) Text(parityLabel("${selected.downloads.size - missing.size} already downloaded or in your queue. These will be kept."))
                Text(parityLabel("Original quality from your media server. Only files currently available on the server are included."))
                val available = android.text.format.Formatter.formatFileSize(context, context.filesDir.usableSpace)
                Text(parityLabel("$available available on this device"))
                if (insufficientSpace) Text(parityLabel("Not enough free space for this download."), color = MaterialTheme.colorScheme.error)
            } }, confirmButton = {
                TextButton(enabled = !queuing && missing.isNotEmpty() && !insufficientSpace, onClick = {
                    queuing = true
                    scope.launch {
                        try {
                            users.withPersonalDataScope {
                                val poster = saveOfflineServerPoster(context, selected.poster, owner + group)
                                for (download in selected.missing(repo.getAllDownloads())) {
                                    ensureActive()
                                    val saved = repo.enqueueDownload(download.copy(posterUrl = poster))
                                    DownloadWorker.enqueue(context, saved.id)
                                }
                            }
                            message = "Added to Downloads. Open Library → Downloads to watch offline."; plan = null
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { message = "Some downloads could not be added. Try again; saved and queued videos will be skipped."; plan = null }
                        finally { queuing = false }
                    }
                }) { Text(parityLabel(if (queuing) "Adding downloads…" else if (missing.isEmpty()) "Everything is in Downloads" else "Download")) }
            }, dismissButton = { TextButton(onClick = { plan = null }, enabled = !queuing) { Text(parityLabel("Cancel")) } })
    }
}

@Composable internal fun rememberServerOfflineDownloads(owner: String, repo: DownloadRepository = koinInject(), users: UserIdProvider = koinInject()): List<Download> {
    var records by remember(owner) { mutableStateOf<List<Download>>(emptyList()) }
    LaunchedEffect(owner) {
        while (isActive) {
            try { records = users.withPersonalDataScope { repo.getAllDownloads() } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { records = emptyList() }
            delay(2000)
        }
    }
    return records
}

internal suspend fun saveOfflineServerPoster(context: Context, artwork: ServerLibraryArtwork?, identity: String): String? = withContext(Dispatchers.IO) {
    if (artwork == null) return@withContext null
    val name = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray()).joinToString("") { "%02x".format(it) }
    val directory = File(context.filesDir, "offline-artwork").apply { mkdirs() }
    val file = File(directory, "$name.jpg")
    if (file.exists()) return@withContext file.toURI().toString()
    try {
        val connection = java.net.URL(artwork.url).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false; connection.useCaches = false
            connection.connectTimeout = 8000; connection.readTimeout = 10000
            artwork.requestHeaders().forEach { (key, value) -> connection.setRequestProperty(key, value) }
            check(connection.responseCode == 200)
            val bytes = connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    check(output.size() + count <= 12 * 1024 * 1024)
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            check(bytes.size <= 12 * 1024 * 1024)
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@withContext null
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            bitmap.recycle()
            file.toURI().toString()
        } finally { connection.disconnect() }
    } catch (_: Exception) { null }
}
