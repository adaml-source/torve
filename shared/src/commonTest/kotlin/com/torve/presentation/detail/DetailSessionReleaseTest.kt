package com.torve.presentation.detail

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class DetailSessionReleaseTest {
    @Test
    fun evictedDestinationsReleaseCollectorsAndActiveOnesKeepReceivingEvents() = runTest {
        val events = MutableSharedFlow<Unit>()
        var count = 0
        val destinations = List(8) {
            CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[kotlinx.coroutines.Job])).also { owner ->
                owner.launch { events.collect { count++ } }
                owner.launch { events.collect() }
            }
        }
        testScheduler.runCurrent()
        destinations.take(2).forEach { it.releaseDetailSession() }
        testScheduler.runCurrent()
        events.emit(Unit)
        testScheduler.runCurrent()
        val whileRetained = count
        destinations.forEach { it.releaseDetailSession() }
        testScheduler.runCurrent()
        events.emit(Unit)
        testScheduler.runCurrent()
        assertEquals(6, whileRetained)
        assertEquals(6, count)
        assertEquals(0, events.subscriptionCount.value)
    }
}
