@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.torve.data.channels

import com.torve.domain.model.EpgData
import com.torve.db.TorveDatabase
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import kotlinx.cinterop.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import platform.posix.fopen
import platform.posix.fwrite
import platform.posix.fclose
import platform.posix.unlink
import platform.zlib.*
import kotlin.coroutines.coroutineContext
import kotlin.time.TimeSource

internal actual object GzipSupport {
    actual suspend fun downloadToTempFile(response: HttpResponse, maxCompressedBytes: Long,
        onProgress: ((Long, Long?) -> Unit)?): EpgDownloadResult? = withContext(Dispatchers.Default) {
        val encoding = response.headers["Content-Encoding"].orEmpty().lowercase()
        val length = response.headers["Content-Length"]?.toLongOrNull()
        if (length != null && length > maxCompressedBytes) throw EpgStreamLimitException("EPG download exceeds the size limit")
        spool(response.bodyAsChannel(), maxCompressedBytes, onProgress, length, encoding)
    }

    private suspend fun spool(channel: ByteReadChannel, maxBytes: Long, progress: ((Long, Long?) -> Unit)? = null,
        length: Long? = null, encoding: String = ""): EpgDownloadResult {
        val path = NSTemporaryDirectory() + "torve-epg-" + NSUUID().UUIDString + ".xmltv"
        val file = fopen(path, "wb") ?: error("Could not create the EPG download file")
        val bytes = ByteArray(64 * 1024)
        var downloaded = 0L
        var success = false
        try {
            while (true) {
                coroutineContext.ensureActive()
                val count = channel.readAvailable(bytes, 0, bytes.size)
                if (count < 0) break
                if (count == 0) continue
                downloaded += count
                if (downloaded > maxBytes) throw EpgStreamLimitException("EPG download exceeds the size limit")
                val written = bytes.usePinned { fwrite(it.addressOf(0), 1.convert(), count.convert(), file) }
                check(written.toLong() == count.toLong()) { "Could not write the EPG download" }
                progress?.invoke(downloaded, length)
            }
            check(downloaded > 0) { "Empty EPG download" }
            success = true
            return EpgDownloadResult(path, downloaded, encoding, length)
        } finally {
            val closed = fclose(file)
            if (!success || closed != 0) deleteTempFile(path)
            check(!success || closed == 0) { "Could not finish the EPG download" }
        }
    }

    /** zlib detects actual file bytes, including plain XML already decompressed by Ktor. */
    private suspend fun <T> readExpanded(path: String, maxBytes: Long,
        consume: suspend (suspend (ByteArray) -> Int, Boolean, () -> Long) -> T): T = withContext(Dispatchers.Default) {
        val file = gzopen(path, "rb") ?: error("Could not open the EPG download")
        var read = 0L
        try {
            gzbuffer(file, 64u * 1024u)
            val compressed = gzdirect(file) == 0
            consume({ bytes ->
                coroutineContext.ensureActive()
                val count = bytes.usePinned { gzread(file, it.addressOf(0), bytes.size.toUInt()) }
                check(count >= 0) { "Corrupt gzip EPG download" }
                if (count == 0) {
                    memScoped {
                        val code = alloc<IntVar>()
                        gzerror(file, code.ptr)
                        check(code.value == Z_OK || code.value == Z_STREAM_END) { "Incomplete gzip EPG download" }
                    }
                    -1
                } else {
                    read += count
                    if (read > maxBytes) throw EpgStreamLimitException("Expanded EPG exceeds the size limit")
                    count
                }
            }, compressed, { read })
        } finally { gzclose(file) }
    }

    actual suspend fun parseXmlTvAutoFromFileToDbOrNull(tempFilePath: String, parser: EpgParser, db: TorveDatabase,
        userId: String, playlistId: String, generationId: Long, windowStartMs: Long, windowEndMs: Long,
        contentEncoding: String?, contentLength: Long?, maxUncompressedBytes: Long, channelFilter: Set<String>?,
        resolveEpgChannelKey: ((String, String?) -> String?)?, batchSize: Int, maxProgrammesPerChannel: Int,
        maxProgrammesTotal: Int, onProgress: ((EpgBatchProgress) -> Unit)?,
        channelMatcher: EpgChannelMatcher?): EpgStreamIngestResult? {
        val started = TimeSource.Monotonic.markNow()
        return readExpanded(tempFilePath, maxUncompressedBytes) { read, compressed, bytesRead ->
            val stats = parser.parseXmlTvToDbStreaming(read, db, userId, playlistId, generationId, windowStartMs,
                windowEndMs, channelFilter, resolveEpgChannelKey, batchSize, maxProgrammesPerChannel, maxProgrammesTotal, onProgress, channelMatcher)
            EpgStreamIngestResult(stats, compressed, true, contentLength ?: 0, bytesRead(), started.elapsedNow().inWholeMilliseconds)
        }
    }

    actual fun deleteTempFile(tempFilePath: String) { unlink(tempFilePath) }

    actual suspend fun parseXmlTvStreamingToDbOrNull(xmlChannel: ByteReadChannel, parser: EpgParser, db: TorveDatabase,
        userId: String, playlistId: String, generationId: Long, windowStartMs: Long, windowEndMs: Long,
        channelFilter: Set<String>?, resolveEpgChannelKey: ((String, String?) -> String?)?, batchSize: Int,
        onProgress: ((EpgBatchProgress) -> Unit)?): EpgDbParseStats? =
        parser.parseXmlTvToDbStreaming({ bytes -> xmlChannel.readAvailable(bytes, 0, bytes.size) }, db, userId, playlistId,
            generationId, windowStartMs, windowEndMs, channelFilter, resolveEpgChannelKey, batchSize, onProgress = onProgress)

    actual suspend fun parseXmlTvGzipStreamingOrNull(compressedChannel: ByteReadChannel, parser: EpgParser,
        windowStartMs: Long, windowEndMs: Long, maxChannels: Int, maxProgrammes: Int): EpgData? {
        val downloaded = spool(compressedChannel, 180L * 1024 * 1024)
        return try { readExpanded(downloaded.tempFilePath, 512L * 1024 * 1024) { read, _, _ ->
            parser.parseXmlTvStreaming(read, windowStartMs, windowEndMs, maxChannels, maxProgrammes)
        } } finally { deleteTempFile(downloaded.tempFilePath) }
    }

    actual suspend fun parseXmlTvGzipStreamingToDbOrNull(compressedChannel: ByteReadChannel, parser: EpgParser,
        db: TorveDatabase, userId: String, playlistId: String, generationId: Long, windowStartMs: Long,
        windowEndMs: Long, channelFilter: Set<String>?, resolveEpgChannelKey: ((String, String?) -> String?)?,
        batchSize: Int, onProgress: ((EpgBatchProgress) -> Unit)?): EpgDbParseStats? {
        val downloaded = spool(compressedChannel, 180L * 1024 * 1024)
        return try { readExpanded(downloaded.tempFilePath, 512L * 1024 * 1024) { read, _, _ ->
            parser.parseXmlTvToDbStreaming(read, db, userId, playlistId, generationId, windowStartMs, windowEndMs,
                channelFilter, resolveEpgChannelKey, batchSize, onProgress = onProgress)
        } } finally { deleteTempFile(downloaded.tempFilePath) }
    }
}
