package com.torve.android.ui.tv

import android.annotation.SuppressLint
import android.database.AbstractWindowedCursor
import android.database.Cursor
import android.database.CursorWrapper
import android.os.CancellationSignal
import android.os.Process
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.util.Log
import android.view.SurfaceView
import android.view.ViewGroup
import android.view.WindowManager
import androidx.media3.common.Player
import androidx.room.InvalidationTracker
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import androidx.work.impl.WorkManagerImpl
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.player.ExoPlayerEngine
import com.torve.domain.player.PlayerListener
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in, bounded pressure on the spare debug installation. No account/library writes. */
@SuppressLint("RestrictedApi")
class TvWorkManagerPressureSoakTest {
    @Test fun sustainedRoomInvalidationsWhileDecodingVideoUnderNativePressure() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("torvePressureSoak") == "true")
        val durationSeconds = args.getString("torveSoakSeconds", "900").toLong()
        require(durationSeconds in 60..1800)
        assertFalse("Run the 32-bit Fire TV regression on a 32-bit process", Process.is64Bit())
        val context = instrumentation.targetContext
        val report = File(context.getExternalFilesDir(null), "workmanager-pressure-soak.jsonl")
        report.writeText("")
        fun record(values: JSONObject) {
            report.appendText(values.toString() + "\n")
            Log.i("TorvePressureSoak", values.toString())
        }
        fun memory() = JSONObject().apply {
            File("/proc/self/status").forEachLine { line ->
                if (listOf("VmSize:", "VmRSS:", "VmPeak:", "Threads:").any(line::startsWith))
                    put(line.substringBefore(":"), line.substringAfter(":").trim())
            }
            put("fd", File("/proc/self/fd").list()!!.size)
            File("/proc/meminfo").useLines { lines ->
                put("systemMemAvailable", lines.first { it.startsWith("MemAvailable:") }.substringAfter(":").trim())
            }
        }
        fun window(cursor: Cursor): android.database.CursorWindow {
            var raw = cursor
            while (raw is CursorWrapper) raw = raw.wrappedCursor
            return (raw as AbstractWindowedCursor).window!!
        }
        // Use the existing native test host so asynchronous TV Compose installation
        // cannot replace the test's video surface during application startup.
        val scenario = ActivityScenario.launch(TorveTestHostActivity::class.java)
        val manager = WorkManager.getInstance(context) as WorkManagerImpl
        val database = manager.workDatabase
        val db = database.openHelper.writableDatabase
        val key = "torve_pressure_soak_fixture"
        val notifications = AtomicLong()
        val refreshed = Semaphore(0)
        val observer = object : InvalidationTracker.Observer("Preference") {
            override fun onInvalidated(tables: Set<String>) { notifications.incrementAndGet(); refreshed.release() }
        }
        val running = AtomicBoolean(true)
        val readCount = AtomicLong()
        val failure = AtomicReference<Throwable?>()
        val playbackFailure = AtomicReference<String?>()
        val executor = Executors.newFixedThreadPool(2)
        val heldCursors = mutableListOf<Cursor>()
        val pressure = mutableListOf<ByteBuffer>()
        var reservation = 0L
        val reservationBytes = 256L * 1024 * 1024
        var engine: ExoPlayerEngine? = null
        var transactions = 0L
        var asyncQueries = 0L
        var sample = 0L
        var lastFrames = 0
        var lastProgressAt = SystemClock.elapsedRealtime()
        var previousPosition = -1L
        var playbackProgressSamples = 0
        var fdBefore = 0
        var videoSurface: SurfaceView? = null
        database.invalidationTracker.addObserver(observer)
        try {
            scenario.onActivity { activity ->
                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                val surface = SurfaceView(activity)
                videoSurface = surface
                activity.setContentView(surface, ViewGroup.LayoutParams(960, 540))
                surface.setZOrderOnTop(true)
                engine = ExoPlayerEngine(activity).also { player ->
                    player.addListener(object : PlayerListener {
                        override fun onError(message: String) { playbackFailure.set(message.take(120)) }
                    })
                    player.initialize()
                    player.play("asset:///fixtures/mpv_tuning_25fps.mp4")
                    player.getExoPlayer()!!.apply {
                        setVideoSurfaceView(surface)
                        repeatMode = Player.REPEAT_MODE_ONE
                        volume = 0f
                    }
                }
            }
            val readyDeadline = SystemClock.elapsedRealtime() + 30_000
            var frames = 0
            while (frames < 25 && SystemClock.elapsedRealtime() < readyDeadline) {
                Thread.sleep(200)
                scenario.onActivity {
                    val counters = engine!!.getExoPlayer()!!.videoDecoderCounters
                    counters?.ensureUpdated()
                    frames = counters?.renderedOutputBufferCount ?: 0
                }
                assertNull("Playback fixture failed", playbackFailure.get())
            }
            scenario.onActivity {
                val player = engine!!.getExoPlayer()!!
                val counters = player.videoDecoderCounters
                record(JSONObject().put("phase", "decoderReadyCheck").put("renderedFrames", frames)
                    .put("positionMs", player.currentPosition).put("playbackState", player.playbackState)
                    .put("isPlaying", player.isPlaying).put("inputBuffers", counters?.queuedInputBufferCount)
                    .put("skippedOutputBuffers", counters?.skippedOutputBufferCount)
                    .put("videoWidth", player.videoSize.width).put("videoHeight", player.videoSize.height)
                    .put("surfaceAttached", videoSurface!!.isAttachedToWindow).put("surfaceShown", videoSurface!!.isShown)
                    .put("surfaceWidth", videoSurface!!.width).put("surfaceHeight", videoSurface!!.height)
                    .put("surfaceValid", videoSurface!!.holder.surface.isValid))
            }
            assertTrue("Fixture must really decode video before applying pressure", frames >= 25)
            fdBefore = File("/proc/self/fd").list()!!.size
            record(JSONObject().put("phase", "beforePressure").put("memory", memory()))
            // Reserve address space without consuming system RAM; also touch 32 MiB of real
            // direct/native buffers. This is controlled pressure, not global-memory exhaustion.
            // /dev/zero avoids MAP_ANONYMOUS, which is only a public field on API 30+.
            val zero = Os.open("/dev/zero", OsConstants.O_RDONLY, 0)
            try {
                reservation = Os.mmap(0, reservationBytes, OsConstants.PROT_NONE,
                    OsConstants.MAP_PRIVATE, zero, 0)
            } finally { Os.close(zero) }
            repeat(4) {
                pressure += ByteBuffer.allocateDirect(8 * 1024 * 1024).apply {
                    for (offset in 0 until capacity() step 4096) put(offset, 1.toByte())
                }
            }
            // 64 live, populated windows: the old default would reserve 128 MiB, versus 8 MiB.
            repeat(64) {
                val cursor = database.query(SimpleSQLiteQuery("SELECT zeroblob(100000)"))
                heldCursors += cursor
                assertTrue(cursor.moveToFirst())
                assertEquals(100000, cursor.getBlob(0).size)
                assertFalse("A library-owned query escaped the 128 KiB policy",
                    window(cursor).putBlob(ByteArray(150000), 0, 0))
            }
            repeat(2) { reader ->
                executor.submit {
                    try {
                        var index = reader
                        while (running.get()) {
                            val query = SimpleSQLiteQuery("SELECT 42")
                            val cursor = when (index++ % 4) {
                                0 -> db.query("SELECT 42")
                                1 -> db.query("SELECT ?", arrayOf(42))
                                2 -> database.query(query)
                                else -> db.query(query, CancellationSignal())
                            }
                            cursor.use { assertTrue(it.moveToFirst()); assertEquals(42, it.getInt(0)) }
                            assertTrue(cursor.isClosed)
                            readCount.incrementAndGet()
                            Thread.sleep(50)
                        }
                    } catch (problem: Throwable) { failure.compareAndSet(null, problem) }
                }
            }
            val started = SystemClock.elapsedRealtime()
            val deadline = started + durationSeconds * 1000
            var nextSample = started
            while (SystemClock.elapsedRealtime() < deadline) {
                failure.get()?.let { throw AssertionError("Concurrent database reader failed", it) }
                assertNull("Video decoder failed under pressure", playbackFailure.get())
                refreshed.drainPermits()
                database.runInTransaction {
                    db.execSQL("INSERT OR REPLACE INTO Preference (`key`, long_value) VALUES (?, ?)",
                        arrayOf<Any>(key, ++transactions))
                }
                assertTrue("Room's background invalidation reader stopped completing",
                    refreshed.tryAcquire(5, TimeUnit.SECONDS))
                database.query(SimpleSQLiteQuery("SELECT long_value FROM Preference WHERE `key` = ?", arrayOf(key))).use {
                    assertTrue(it.moveToFirst()); assertEquals(transactions, it.getLong(0))
                }
                if (transactions % 10 == 0L) {
                    assertTrue(manager.getWorkInfosByTag("torve-pressure-soak-no-jobs").get(5, TimeUnit.SECONDS).isEmpty())
                    asyncQueries++
                }
                val now = SystemClock.elapsedRealtime()
                if (now >= nextSample) {
                    var position = 0L
                    var playing = false
                    scenario.onActivity {
                        val player = engine!!.getExoPlayer()!!
                        player.videoDecoderCounters?.ensureUpdated()
                        frames = player.videoDecoderCounters?.renderedOutputBufferCount ?: 0
                        position = player.currentPosition
                        playing = player.isPlaying
                    }
                    if (frames > lastFrames && position != previousPosition && playing) {
                        lastProgressAt = now; playbackProgressSamples++
                    }
                    assertTrue("Video stopped advancing for more than 60 seconds", now - lastProgressAt < 60_000)
                    lastFrames = frames; previousPosition = position
                    pressure.forEach { buffer ->
                        for (offset in 0 until buffer.capacity() step 4096) buffer.put(offset, (sample % 100).toByte())
                    }
                    val usage = memory()
                    record(JSONObject().put("phase", "pressure").put("elapsedMs", now - started)
                        .put("sample", sample++).put("transactions", transactions).put("invalidationCallbacks", notifications.get())
                        .put("concurrentReads", readCount.get()).put("asyncWorkManagerQueries", asyncQueries)
                        .put("renderedFrames", frames).put("positionMs", position).put("isPlaying", playing)
                        .put("directNativeBytes", 32L * 1024 * 1024).put("reservedVirtualBytes", reservationBytes)
                        .put("heldBoundedCursors", heldCursors.size).put("memory", usage))
                    assertTrue("The controlled test must leave system memory headroom",
                        usage.getString("systemMemAvailable").substringBefore(" ").toLong() > 40 * 1024)
                    nextSample = now + 30_000
                }
                Thread.sleep(150)
            }
            assertTrue("Too few transactions for a sustained test", transactions >= durationSeconds * 2)
            assertTrue("Room invalidation notifications were not sustained", notifications.get() >= transactions)
            assertTrue("Concurrent reads were not sustained", readCount.get() >= durationSeconds * 10)
            assertTrue("Video did not keep advancing across the run", playbackProgressSamples >= durationSeconds / 40)
            record(JSONObject().put("phase", "workloadCompleted").put("elapsedMs", SystemClock.elapsedRealtime() - started)
                .put("transactions", transactions).put("invalidationCallbacks", notifications.get())
                .put("concurrentReads", readCount.get()).put("asyncWorkManagerQueries", asyncQueries)
                .put("renderedFrames", frames).put("playbackProgressSamples", playbackProgressSamples).put("memory", memory()))
        } finally {
            running.set(false)
            executor.shutdown()
            executor.awaitTermination(10, TimeUnit.SECONDS)
            heldCursors.forEach { it.close() }
            if (reservation != 0L) Os.munmap(reservation, reservationBytes)
            pressure.clear()
            database.invalidationTracker.removeObserver(observer)
            database.runInTransaction { db.execSQL("DELETE FROM Preference WHERE `key` = ?", arrayOf(key)) }
            scenario.onActivity { engine?.release() }
            scenario.close()
            record(JSONObject().put("phase", "cleanedUp").put("fdBefore", fdBefore).put("memory", memory()))
        }
        failure.get()?.let { throw AssertionError("Concurrent reader cleanup failed", it) }
        val fdAfter = File("/proc/self/fd").list()!!.size
        assertTrue("Descriptor count grew after releasing pressure: $fdBefore -> $fdAfter", fdAfter <= fdBefore + 32)
        record(JSONObject().put("phase", "passed").put("fdBefore", fdBefore).put("fdAfter", fdAfter))
    }
}
