package com.torve.android.ui.files

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.torve.android.files.WebDavEntry
import com.torve.data.auth.UserIdProvider
import com.torve.domain.repository.ProfileRepository
import java.io.File
import kotlinx.coroutines.*

private fun documents(context: Context, tree: Uri, parent: String): List<WebDavEntry> {
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
    val fields = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE)
    return requireNotNull(context.contentResolver.query(children, fields, null, null, null)).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                val id = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: continue
                val mime = cursor.getString(2).orEmpty()
                val folder = mime == DocumentsContract.Document.MIME_TYPE_DIR
                if (folder || mime.startsWith("video/") || name.substringAfterLast('.').lowercase() in
                    setOf("mp4", "m4v", "mkv", "webm", "mov", "avi", "ts")) {
                    add(WebDavEntry(DocumentsContract.buildDocumentUriUsingTree(tree, id).toString(), name, folder))
                }
            }
        }.distinctBy { it.url }.sortedWith(compareByDescending<WebDavEntry> { it.folder }.thenBy { it.name.lowercase() })
    }
}

@Composable
internal fun DocumentFolders(ids: UserIdProvider, profiles: ProfileRepository, onPlay: (WebDavEntry) -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    val owner = remember { ids.currentDataUserId() }
    val scope = rememberCoroutineScope()
    val file = remember(owner) { File(context.noBackupFilesDir, "folder-" + java.util.UUID.nameUUIDFromBytes(owner.toByteArray())) }
    var roots by remember { mutableStateOf(listOf<Uri>()) }
    var tree by remember { mutableStateOf<Uri?>(null) }
    var trail by remember { mutableStateOf(listOf<WebDavEntry>()) }
    var rows by remember { mutableStateOf(listOf<WebDavEntry>()) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(true) }
    var retry by remember { mutableIntStateOf(0) }
    suspend fun allowed() = profiles.getActiveProfile()?.maxContentRating == null && owner.isNotBlank() && owner == ids.currentDataUserId()
    fun play(entry: WebDavEntry) {
        scope.launch { if (allowed()) onPlay(entry) else close() }
    }
    fun store(next: List<Uri>) {
        scope.launch {
            if (!allowed()) { close(); return@launch }
            try {
                withContext(Dispatchers.IO) { file.writeText(next.joinToString("\n")) }
                roots = next
            } catch (_: java.io.IOException) { message = "Couldn’t save this folder on this device." }
        }
    }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri?.scheme == "content" && ids.currentDataUserId() == owner) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                store((roots + uri).distinct())
                tree = uri
            } catch (_: SecurityException) { message = "This provider does not allow folder access. Open a single video." }
        }
    }
    val video = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri?.scheme == "content" && ids.currentDataUserId() == owner) {
            scope.launch {
                val name = withContext(Dispatchers.IO) {
                    runCatching { context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                        null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()
                }
                play(WebDavEntry(uri.toString(), name ?: "Video", false))
            }
        }
    }
    fun back() {
        when {
            trail.isNotEmpty() -> trail = trail.dropLast(1)
            tree != null -> tree = null
            else -> close()
        }
    }
    BackHandler { back() }
    LaunchedEffect(tree, trail, retry) {
        busy = true; message = null; rows = emptyList()
        try {
            if (!allowed()) { close(); return@LaunchedEffect }
            val root = tree
            if (root == null) {
                roots = withContext(Dispatchers.IO) {
                    if (file.exists()) file.readLines().filter(String::isNotBlank).map(Uri::parse) else emptyList()
                }
            } else {
                val parent = trail.lastOrNull()?.let { DocumentsContract.getDocumentId(Uri.parse(it.url)) }
                    ?: DocumentsContract.getTreeDocumentId(root)
                rows = withContext(Dispatchers.IO) { documents(context, root, parent) }
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { message = "Folder unavailable. Reconnect in Files or try again." }
        finally { busy = false }
    }
    Surface(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.safeDrawingPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    com.torve.android.ui.components.BackButton(::back)
                    Text(trail.lastOrNull()?.name ?: "Cloud folders", style = MaterialTheme.typography.titleLarge)
                }
            }
            message?.let { problem -> item { Text(problem); TextButton({ retry++ }) { Text("Retry") } } }
            if (busy) item { LinearProgressIndicator() }
            else if (tree == null) {
                items(roots) { uri ->
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        TextButton({ tree = uri }, Modifier.weight(1f)) {
                            Text(DocumentsContract.getTreeDocumentId(uri).substringAfterLast('/').substringAfterLast(':').ifBlank { "Folder" })
                        }
                        TextButton({ store(roots - uri) }) { Text("Forget") }
                    }
                }
                item {
                    Text("Choose Google Drive, OneDrive, Dropbox or another enabled location in Files. Some providers only allow individual videos.")
                    Button({ try { choose.launch(null) } catch (_: android.content.ActivityNotFoundException) {
                        message = "This device has no folder picker. Use WebDAV."
                    } }) { Text("Add folder") }
                    TextButton({ try { video.launch(arrayOf("video/*")) } catch (_: android.content.ActivityNotFoundException) {
                        message = "This device has no file picker. Use WebDAV."
                    } }) { Text("Open video") }
                }
            } else {
                if (rows.isEmpty() && message == null) item { Text("No videos or subfolders here.") }
                items(rows, key = { it.url }) { entry ->
                    TextButton({ if (entry.folder) trail += entry else play(entry) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Icon(if (entry.folder) Icons.Default.Folder else Icons.Default.PlayCircle, null)
                        Spacer(Modifier.width(12.dp))
                        Text(entry.name, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}
