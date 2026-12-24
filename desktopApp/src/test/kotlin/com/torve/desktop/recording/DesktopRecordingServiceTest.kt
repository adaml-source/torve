package com.torve.desktop.recording

import com.torve.desktop.lanlibrary.DownloadFolderAllowlist
import com.torve.domain.recording.Recording
import com.torve.domain.recording.RecordingFailureReason
import com.torve.domain.recording.RecordingScheduler
import com.torve.domain.recording.RecordingStatus
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Pins the desktop recording service's storage boundary:
 *   - happy path writes into the allowlisted recordings root.
 *   - misconfigured root (outside the allowlist) refuses with
 *     OUT_OF_ALLOWLIST and never opens a file outside the boundary.
 *   - missing recordings root surfaces a usable failure copy.
 *   - empty upstream produces UPSTREAM_REJECTED, not COMPLETED.
 *
 * Pure JVM — no real network. The HTTP stream is faked via the
 * service's `openConnection` seam.
 */
class DesktopRecordingServiceTest {
    @Test
    fun manifestIsNeverCommittedEvenWithFragmentedReadsAndOpaqueUrls() = runBlocking {
        val prefixes = listOf("", "\uFEFF \r\n") + (248..257).map { " ".repeat(it) } +
            listOf(" ".repeat(254) + "\uFEFF", " ".repeat(255) + "\u2003")
        val copied = mutableListOf<Int>()
        for ((index, prefix) in prefixes.withIndex()) {
            val root = tmpDir("torve-manifest")
            val storage = tmpDir("repo")
            val repo = FileBackedRecordingRepository(storage)
            val payload = (prefix + "#EXTM3U\n#EXTINF:4,\nsegment.ts\n#EXT-X-ENDLIST\n").encodeToByteArray()
            val service = DesktopRecordingService(
                scheduler = RecordingScheduler(repo, nowMs = { 1000L }),
                repository = repo,
                allowlist = DownloadFolderAllowlist { listOf(root) },
                recordingsRootProvider = { root },
                nowMs = { 1000L },
                openConnection = {
                    object : RecordingHttpStream {
                        override val input = object : ByteArrayInputStream(payload) {
                            override fun read(dst: ByteArray, off: Int, len: Int) =
                                super.read(dst, off, minOf(1, len))
                        }
                        override fun disconnect() = Unit
                    }
                },
            )
            val rec = mkRecording("manifest-$index", 1000L, 4000L)
            repo.upsert(rec)
            if (index % 2 == 0) service.runNow(rec) else service.tick()
            val result = waitFor(repo, rec.id) { it.status in setOf(RecordingStatus.COMPLETED, RecordingStatus.FAILED) }
            if (result.status == RecordingStatus.COMPLETED) {
                copied += prefix.encodeToByteArray().size
                continue
            }
            assertEquals(RecordingStatus.FAILED, result.status)
            assertEquals(RecordingFailureReason.UPSTREAM_REJECTED, result.failureReason)
            assertTrue(result.failureMessage.orEmpty().contains("HLS"))
            assertEquals(RecordingStatus.FAILED, FileBackedRecordingRepository(storage).get(rec.id)?.status)
            assertTrue(com.torve.desktop.ui.v2.recording.recordingFailureNotification(result).contains("MPEG-TS"))
            assertTrue(root.walkTopDown().none { it.isFile && it.length() > 0 && it.extension == "ts" })
        }
        assertTrue(copied.isEmpty(), "Manifest marked completed after these padding byte counts: $copied")
    }

    @Test
    fun splitPrefixThatIsNotAManifestIsCopiedIntact() = runBlocking {
        val root = tmpDir("torve-recordings")
        val repo = FileBackedRecordingRepository(tmpDir("repo"))
        val payload = (" ".repeat(250) + "#EXTM3X").encodeToByteArray() + ByteArray(512) { it.toByte() }
        val service = DesktopRecordingService(
            scheduler = RecordingScheduler(repo, nowMs = { 1000L }),
            repository = repo,
            allowlist = DownloadFolderAllowlist { listOf(root) },
            recordingsRootProvider = { root },
            nowMs = { 1000L },
            openConnection = { fakeStream(payload) },
        )
        val rec = mkRecording("split-prefix", 1000L, 4000L)
        repo.upsert(rec)
        service.runNow(rec)
        val result = waitFor(repo, rec.id) { it.status in setOf(RecordingStatus.COMPLETED, RecordingStatus.FAILED) }
        assertEquals(RecordingStatus.COMPLETED, result.status)
        assertTrue(payload.contentEquals(File(result.filePath!!).readBytes()))
    }


    private val tempDirs: MutableList<File> = mutableListOf()

    @After
    fun cleanup() {
        tempDirs.forEach { runCatching { it.deleteRecursively() } }
        tempDirs.clear()
    }

    private fun tmpDir(prefix: String): File =
        Files.createTempDirectory(prefix).toFile().also {
            tempDirs += it
            it.deleteOnExit()
        }

    private fun fakeStream(payload: ByteArray): RecordingHttpStream = object : RecordingHttpStream {
        override val input: java.io.InputStream = ByteArrayInputStream(payload)
        override fun disconnect() {}
    }

    private fun mkRecording(
        id: String,
        startMs: Long,
        endMs: Long,
        streamUrl: String = "http://stream/x",
        title: String = "Sherlock",
        channelName: String = "BBC One",
    ): Recording = Recording(
        id = id,
        playlistId = "p1",
        channelId = "ch-1",
        channelName = channelName,
        streamUrl = streamUrl,
        programmeTitle = title,
        startMs = startMs,
        endMs = endMs,
        createdAtMs = startMs - 1000L,
    )

    @Test
    fun `runNow writes to the allowlisted recordings root and marks completed`() = runBlocking {
        val root = tmpDir("torve-recordings")
        val repo = com.torve.desktop.recording.FileBackedRecordingRepository(tmpDir("repo"))
        val scheduler = RecordingScheduler(repo, nowMs = { 1000L })
        val payload = ByteArray(4096) { (it and 0xFF).toByte() }
        val service = DesktopRecordingService(
            scheduler = scheduler,
            repository = repo,
            allowlist = DownloadFolderAllowlist { listOf(root) },
            recordingsRootProvider = { root },
            nowMs = { 1000L },
            openConnection = { fakeStream(payload) },
        )
        val rec = mkRecording("rec-ok", startMs = 1000L, endMs = 4000L)
        repo.upsert(rec)
        service.runNow(rec)
        // After kickOff returns the job has been launched — wait briefly
        // by polling the repo state.
        val final = waitFor(repo, "rec-ok") {
            it.status == RecordingStatus.COMPLETED || it.status == RecordingStatus.FAILED
        }
        assertEquals(RecordingStatus.COMPLETED, final.status)
        assertEquals(payload.size.toLong(), final.fileSizeBytes)
        // File must exist under the recordings root.
        val on = File(final.filePath!!)
        assertTrue(on.exists())
        assertTrue(on.canonicalPath.startsWith(root.canonicalPath))
        assertEquals(payload.size, on.length().toInt())
        assertTrue(payload.contentEquals(on.readBytes()))
        val sidecar = File(on.parentFile, on.nameWithoutExtension + ".json")
        assertTrue(sidecar.exists(), "recording metadata sidecar should be written")
        assertTrue(!sidecar.readText().contains(rec.streamUrl), "sidecar must not expose stream URLs")
    }

    @Test
    fun `runNow allows recordings folder under a broader allowlisted root`() = runBlocking {
        val mediaRoot = tmpDir("torve-media-root")
        val recordingsRoot = File(mediaRoot, "Recordings").apply { mkdirs() }
        val repo = com.torve.desktop.recording.FileBackedRecordingRepository(tmpDir("repo"))
        val scheduler = RecordingScheduler(repo, nowMs = { 1000L })
        val payload = ByteArray(128) { 7 }
        val service = DesktopRecordingService(
            scheduler = scheduler,
            repository = repo,
            allowlist = DownloadFolderAllowlist { listOf(mediaRoot) },
            recordingsRootProvider = { recordingsRoot },
            nowMs = { 1000L },
            openConnection = { fakeStream(payload) },
        )
        val rec = mkRecording("rec-subfolder", startMs = 1000L, endMs = 4000L)
        repo.upsert(rec)

        service.runNow(rec)

        val final = waitFor(repo, "rec-subfolder") {
            it.status == RecordingStatus.COMPLETED || it.status == RecordingStatus.FAILED
        }
        assertEquals(RecordingStatus.COMPLETED, final.status)
        assertTrue(File(final.filePath!!).canonicalPath.startsWith(recordingsRoot.canonicalPath))
    }

    @Test
    fun `runNow refuses when recordings root is outside the allowlist`() = runBlocking {
        val allowedRoot = tmpDir("torve-allowed")
        val outsideRoot = tmpDir("torve-outside")
        val repo = com.torve.desktop.recording.FileBackedRecordingRepository(tmpDir("repo"))
        val scheduler = RecordingScheduler(repo, nowMs = { 1000L })
        var openCount = 0
        val service = DesktopRecordingService(
            scheduler = scheduler,
            repository = repo,
            allowlist = DownloadFolderAllowlist { listOf(allowedRoot) },
            recordingsRootProvider = { outsideRoot },
            nowMs = { 1000L },
            openConnection = {
                openCount++
                fakeStream(ByteArray(16))
            },
        )
        val rec = mkRecording("rec-bad", startMs = 1000L, endMs = 2000L)
        repo.upsert(rec)
        service.runNow(rec)
        val final = waitFor(repo, "rec-bad") {
            it.status == RecordingStatus.FAILED || it.status == RecordingStatus.COMPLETED
        }
        assertEquals(RecordingStatus.FAILED, final.status)
        assertEquals(RecordingFailureReason.OUT_OF_ALLOWLIST, final.failureReason)
        assertEquals(0, openCount, "stream connection must not be opened when allowlist refuses")
        // File MUST NOT exist outside the allowlist.
        assertTrue(!outsideRoot.walkTopDown().any { it.isFile && it.name.endsWith(".ts") })
    }

    @Test
    fun `runNow surfaces missing recordings root with actionable copy`() = runBlocking {
        val repo = com.torve.desktop.recording.FileBackedRecordingRepository(tmpDir("repo"))
        val scheduler = RecordingScheduler(repo, nowMs = { 1000L })
        val service = DesktopRecordingService(
            scheduler = scheduler,
            repository = repo,
            allowlist = DownloadFolderAllowlist { emptyList() },
            recordingsRootProvider = { null },
            nowMs = { 1000L },
            openConnection = { error("not used") },
        )
        val rec = mkRecording("rec-noroot", startMs = 1000L, endMs = 2000L)
        repo.upsert(rec)
        service.runNow(rec)
        val final = waitFor(repo, "rec-noroot") {
            it.status == RecordingStatus.FAILED || it.status == RecordingStatus.COMPLETED
        }
        assertEquals(RecordingStatus.FAILED, final.status)
        assertEquals(RecordingFailureReason.OUT_OF_ALLOWLIST, final.failureReason)
        assertNotNull(final.failureMessage)
        assertTrue(final.failureMessage!!.contains("Settings"))
    }

    @Test
    fun `empty stream produces UPSTREAM_REJECTED, not COMPLETED`() = runBlocking {
        val root = tmpDir("torve-empty")
        val repo = com.torve.desktop.recording.FileBackedRecordingRepository(tmpDir("repo"))
        val scheduler = RecordingScheduler(repo, nowMs = { 1000L })
        val service = DesktopRecordingService(
            scheduler = scheduler,
            repository = repo,
            allowlist = DownloadFolderAllowlist { listOf(root) },
            recordingsRootProvider = { root },
            nowMs = { 1000L },
            openConnection = { fakeStream(ByteArray(0)) },
        )
        val rec = mkRecording("rec-empty", startMs = 1000L, endMs = 2000L)
        repo.upsert(rec)
        service.runNow(rec)
        val final = waitFor(repo, "rec-empty") {
            it.status == RecordingStatus.FAILED || it.status == RecordingStatus.COMPLETED
        }
        assertEquals(RecordingStatus.FAILED, final.status)
        assertEquals(RecordingFailureReason.UPSTREAM_REJECTED, final.failureReason)
    }

    @Test
    fun `stopping active recording saves partial file instead of cancelling`() = runBlocking {
        val root = tmpDir("torve-stop-partial")
        val repo = com.torve.desktop.recording.FileBackedRecordingRepository(tmpDir("repo"))
        val scheduler = RecordingScheduler(repo, nowMs = { System.currentTimeMillis() })
        val stream = object : RecordingHttpStream {
            override val input: java.io.InputStream = SlowChunkInputStream()
            override fun disconnect() {}
        }
        val service = DesktopRecordingService(
            scheduler = scheduler,
            repository = repo,
            allowlist = DownloadFolderAllowlist { listOf(root) },
            recordingsRootProvider = { root },
            nowMs = { System.currentTimeMillis() },
            openConnection = { stream },
        )
        val rec = mkRecording(
            id = "rec-stop",
            startMs = System.currentTimeMillis(),
            endMs = System.currentTimeMillis() + 60_000L,
        )
        repo.upsert(rec)

        service.runNow(rec)
        val active = waitFor(repo, "rec-stop") { row ->
            row.status == RecordingStatus.RECORDING &&
                row.filePath?.let { File(it).exists() && File(it).length() > 0L } == true
        }
        assertEquals(RecordingStatus.RECORDING, active.status)

        assertTrue(service.cancelRunning("rec-stop"))
        assertTrue(service.cancelRunning("rec-stop"), "repeated Stop should not pre-mark the row cancelled")

        val final = waitFor(repo, "rec-stop") {
            it.status == RecordingStatus.COMPLETED || it.status == RecordingStatus.CANCELLED
        }
        assertEquals(RecordingStatus.COMPLETED, final.status)
        assertTrue((final.fileSizeBytes ?: 0L) > 0L)
        assertTrue(File(final.filePath!!).exists())
    }

    /**
     * Polls the repository for up to [timeoutMs] for [predicate] to
     * pass. The recording job runs on Dispatchers.IO; we need a tiny
     * wait to see the terminal status.
     */
    private fun waitFor(
        repo: com.torve.desktop.recording.FileBackedRecordingRepository,
        id: String,
        timeoutMs: Long = 5_000L,
        predicate: (Recording) -> Boolean,
    ): Recording {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val snap = runBlocking { repo.get(id) }
            if (snap != null && predicate(snap)) return snap
            Thread.sleep(50)
        }
        error("recording $id never reached terminal status within $timeoutMs ms")
    }

    private class SlowChunkInputStream : InputStream() {
        private var remaining = 512 * 1024

        override fun read(): Int {
            val one = ByteArray(1)
            val read = read(one, 0, 1)
            return if (read < 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(buffer: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0) return -1
            Thread.sleep(20)
            val count = minOf(len, 4096, remaining)
            for (i in 0 until count) {
                buffer[off + i] = (i and 0xFF).toByte()
            }
            remaining -= count
            return count
        }
    }
}
