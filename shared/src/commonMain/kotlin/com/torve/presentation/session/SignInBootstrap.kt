package com.torve.presentation.session

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Starts the account restore for every new sign-in, exactly once.
 *
 * Storing an account rebuilds the screens around it, which can remove the sign-in
 * screen and cancel its work. The restore therefore belongs to the application [scope].
 * A screen that is still there joins the restore that is already running.
 */
internal class SignInBootstrap<T>(
    private val scope: CoroutineScope,
    private val signIns: StateFlow<Int>,
    private val run: suspend () -> T,
) {
    private val mutex = Mutex()
    private var startedFor = signIns.value
    private var latest: Deferred<T>? = null
    private var unclaimed = false

    init {
        scope.launch {
            signIns.collect { signIn ->
                mutex.withLock {
                    if (signIn != startedFor) {
                        start(signIn)
                        unclaimed = true
                    }
                }
            }
        }
    }

    /** Joins the restore of the current sign-in. A later request runs a new one. */
    suspend fun await(): T {
        val restore = mutex.withLock {
            val running = latest?.takeIf { unclaimed && startedFor == signIns.value }
            unclaimed = false
            running ?: start(signIns.value)
        }
        return restore.await()
    }

    suspend fun cancel() = mutex.withLock {
        latest?.cancel()
        latest = null
        unclaimed = false
    }

    private fun start(signIn: Int): Deferred<T> {
        startedFor = signIn
        return scope.async { run() }.also { latest = it }
    }
}
