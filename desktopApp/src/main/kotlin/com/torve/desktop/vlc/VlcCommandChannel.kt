package com.torve.desktop.vlc

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Serializes all native VLC commands through a single dedicated thread.
 *
 * LibVLC is not thread-safe for control operations. All media player
 * commands (play, pause, seek, track selection, etc.) must be executed
 * from one thread. This channel provides that guarantee.
 *
 * No native control calls should be made from Compose recompositions,
 * the Swing EDT, or arbitrary coroutine dispatchers. Everything goes
 * through [execute].
 */
class VlcCommandChannel {
    @Volatile private var worker: Thread? = null

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "torve-vlc-cmd").apply { isDaemon = true; worker = this }
    }
    private val dispatcher = executor.asCoroutineDispatcher()

    @Volatile
    private var shutdown = false

    /**
     * Execute a native VLC command on the dedicated command thread.
     * Suspends until the command completes.
     */
    suspend fun <T> execute(block: () -> T): T {
        check(!shutdown) { "VlcCommandChannel is shut down" }
        return withContext(dispatcher) { block() }
    }

    /**
     * Execute a native VLC command without suspending.
     * Use only for fire-and-forget commands where the result is not needed.
     */
    @Synchronized
    fun post(block: () -> Unit) {
        if (shutdown) return
        executor.execute {
            runCatching { block() }.onFailure { e ->
                println("TORVE VLC CMD | error: ${e.message}")
            }
        }
    }

    /** Queue factory disposal behind every submitted player release, even if the wait times out. */
    fun shutdown(releaseFactory: () -> Unit = {}) {
        synchronized(this) {
            if (shutdown) return
            post(releaseFactory)
            shutdown = true
            dispatcher.close()
        }
        if (Thread.currentThread() !== worker) {
            try {
                if (!executor.awaitTermination(4, TimeUnit.SECONDS)) {
                    println("TORVE VLC CMD | native release still pending")
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }
}
