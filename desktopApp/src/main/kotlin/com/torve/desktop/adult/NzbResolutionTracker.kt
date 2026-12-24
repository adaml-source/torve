package com.torve.desktop.adult

import androidx.compose.runtime.mutableStateMapOf

/** Main-dispatcher state; error text must never determine whether another attempt is allowed. */
internal class NzbResolutionTracker {
    private val active = mutableStateMapOf<String, Boolean>()

    fun isWorking(key: String): Boolean = active[key] == true

    fun start(key: String): Boolean {
        if (isWorking(key)) return false
        active[key] = true
        return true
    }

    suspend fun <T> run(key: String, block: suspend () -> T): T = try {
        block()
    } finally {
        active.remove(key)
    }
}
