package com.torve.android.ui.watchlist

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.torve.data.integrations.ServerLibraryArtwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.text.Normalizer
import kotlin.coroutines.resume

private object ServerArtworkMemory {
    val images = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    val titles = LruCache<String, Boolean>(80)
    val transfers = Semaphore(6)
}

/** Authenticated artwork is memory-only, bounded and never follows a redirect with a server token. */
@Composable
internal fun ServerArtwork(artwork: ServerLibraryArtwork?, scope: String, modifier: Modifier = Modifier,
    publicUrl: String? = null, fit: Boolean = false, description: String? = null, onBitmap: ((Bitmap?) -> Unit)? = null, onLoaded: ((Boolean) -> Unit)? = null, alignment: Alignment = Alignment.Center) {
    val address = artwork?.url ?: publicUrl
    val key = "$scope|$address"
    val completed by rememberUpdatedState(onLoaded)
    val bitmap by produceState(ServerArtworkMemory.images.get(key), key) {
        value = ServerArtworkMemory.images.get(key)
        if (value != null || address == null) { completed?.invoke(value != null); return@produceState }
        val image = withContext(Dispatchers.IO) {
            ServerArtworkMemory.transfers.withPermit {
                runCatching {
                    val uri = URI(address)
                    require(uri.userInfo == null && (uri.scheme == "https" || artwork != null && uri.scheme == "http"))
                    val connection = uri.toURL().openConnection() as HttpURLConnection
                    try {
                        connection.instanceFollowRedirects = false; connection.useCaches = false
                        connection.connectTimeout = 8_000; connection.readTimeout = 10_000
                        artwork?.requestHeaders()?.forEach { (key, value) -> connection.setRequestProperty(key, value) }
                        require(connection.responseCode == 200)
                        require(connection.contentLengthLong <= 12 * 1024 * 1024)
                        val bytes = connection.inputStream.use { stream ->
                            val output = ByteArrayOutputStream(); val buffer = ByteArray(16 * 1024)
                            while (true) {
                                ensureActive()
                                val count = stream.read(buffer); if (count == -1) break
                                require(output.size() + count <= 12 * 1024 * 1024)
                                output.write(buffer, 0, count)
                            }
                            output.toByteArray()
                        }
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                        var sample = 1
                        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1280) sample *= 2
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                    } finally { connection.disconnect() }
                }.getOrNull()
            }
        }
        ensureActive()
        if (image != null) ServerArtworkMemory.images.put(key, image)
        value = image; completed?.invoke(image != null)
    }
    val callback by rememberUpdatedState(onBitmap)
    LaunchedEffect(bitmap, key) { callback?.invoke(bitmap) }
    Box(modifier.background(if (fit) androidx.compose.ui.graphics.Color.Transparent else MaterialTheme.colorScheme.surfaceVariant)) {
        bitmap?.let { Image(it.asImageBitmap(), description, Modifier.fillMaxSize(), contentScale = if (fit) ContentScale.Fit else ContentScale.Crop, alignment = alignment) }
    }
}

@Composable
internal fun rememberServerArtworkContainsTitle(bitmap: Bitmap?, title: String, scope: String): Boolean? {
    // Downloaded bitmaps are never edited. Native recognizers can change generationId
    // while reading pixels, which must not trigger another recognition on recomposition.
    val key = "$scope|$title|${bitmap?.let(System::identityHashCode)}"
    val context = LocalContext.current.applicationContext
    val result by produceState(ServerArtworkMemory.titles.get(key), key) {
        value = ServerArtworkMemory.titles.get(key)
        if (bitmap == null) { value = false; return@produceState }
        if (value != null) return@produceState
        // The Latin model is bundled, so this also runs offline without Play Services on Fire TV.
        val detected = try {
            // Phones initialize through the SDK provider; TV defers initialization.
            // MlKit.initialize is not idempotent, so only call it when no client exists.
            val recognizer = try {
                TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            } catch (_: IllegalStateException) {
                com.google.mlkit.common.MlKit.initialize(context)
                TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            }
            suspendCancellableCoroutine { continuation ->
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { text ->
                    fun normalized(value: String) = Normalizer.normalize(value, Normalizer.Form.NFD).lowercase().filter { it.isLetterOrDigit() }
                    val expected = normalized(title.substringBefore(" - ").substringBefore(": "))
                    val lines = text.textBlocks.flatMap { it.lines }.map { normalized(it.text) }
                    val found = expected.isNotEmpty() && (lines.any { it == expected || expected.length >= 4 && it.contains(expected) } ||
                        expected.length >= 4 && lines.joinToString("").contains(expected))
                    recognizer.close()
                    if (continuation.isActive) continuation.resume(found)
                }.addOnFailureListener { recognizer.close(); if (continuation.isActive) continuation.resume(false) }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) { false }
        ServerArtworkMemory.titles.put(key, detected); value = detected
    }
    return result
}
