package com.torve.di

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * iOS bridge: collects a StateFlow and calls a Swift callback on Main dispatcher.
 * Returns a Closeable that cancels the collection job.
 */
object FlowCollectorHelper {

    /** Repository event streams are exposed as Flow rather than StateFlow. */
    fun <T> collectEvents(flow: Flow<T>, callback: (T) -> Unit): Closeable {
        val job = CoroutineScope(Dispatchers.Main).launch {
            flow.collect { callback(it) }
        }
        return Closeable(job)
    }

    /** Observe refresh events without pretending that an event stream has a current value. */
    fun <T> collectShared(
        flow: SharedFlow<T>,
        callback: (T) -> Unit,
    ): Closeable {
        val job = CoroutineScope(Dispatchers.Main).launch {
            flow.collect { callback(it) }
        }
        return Closeable(job)
    }

    fun <T> collect(
        flow: StateFlow<T>,
        callback: (T) -> Unit,
    ): Closeable {
        val job = CoroutineScope(Dispatchers.Main).launch {
            flow.collect { value ->
                callback(value)
            }
        }
        return Closeable(job)
    }
}

class Closeable(private val job: Job) {
    fun close() {
        job.cancel()
    }
}
