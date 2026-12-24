package com.torve.data.profile

import com.torve.data.replays.BrowseInput
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class HouseholdPollTimingTest {
    @Test
    fun firstSuccessfulReadDoesNotCostAnExtraPollPeriod() = runTest {
        val state = MutableStateFlow(HouseholdSyncState())
        val pulls = mutableListOf<Long>()
        val observer = backgroundScope.launch {
            householdPollSignals(state).debounce(1_000L).collect {
                // Model the service's minimum idle interval after completing the first fetch.
                if (currentTime - 1_600L >= 30_000L) pulls += currentTime
            }
        }
        advanceTimeBy(1_600L)
        state.value = HouseholdSyncState(lastSyncedAt = 1_250L)
        advanceTimeBy(30_999L)
        assertEquals(emptyList(), pulls)
        advanceTimeBy(2L)
        assertEquals(listOf(32_600L), pulls)
        observer.cancel()
    }

    @Test
    fun aPollWaitsWhileTheRemoteIsUsedButNotForever() = runTest {
        // The last press never ages in virtual time, as if somebody kept browsing.
        BrowseInput.moved()
        try {
            val ticks = mutableListOf<Long>()
            val observer = backgroundScope.launch {
                householdPollSignals(MutableStateFlow(HouseholdSyncState())).collect { ticks += currentTime }
            }
            advanceTimeBy(149_999L)
            assertEquals(emptyList(), ticks)
            advanceTimeBy(2L)
            assertEquals(listOf(150_000L), ticks)
            BrowseInput.forget()
            advanceTimeBy(30_000L)
            assertEquals(listOf(150_000L, 180_000L), ticks)
            observer.cancel()
        } finally {
            BrowseInput.forget()
        }
    }

    @Test
    fun successfulEditMovesDeadlineButStatusAndFailureDoNotStarveRetry() = runTest {
        val state = MutableStateFlow(HouseholdSyncState(lastSyncedAt = 1L))
        val ticks = mutableListOf<Long>()
        val observer = backgroundScope.launch {
            householdPollSignals(state).collect { ticks += currentTime }
        }
        advanceTimeBy(29_900L)
        state.value = state.value.copy(lastSyncedAt = 29_800L)
        advanceTimeBy(15_000L)
        state.value = state.value.copy(syncing = true)
        advanceTimeBy(15_001L)
        assertEquals(listOf(59_900L), ticks)
        state.value = state.value.copy(syncing = false, error = "retry")
        advanceTimeBy(30_000L)
        assertEquals(listOf(59_900L, 89_900L), ticks)
        observer.cancel()
        advanceTimeBy(60_000L)
        assertEquals(2, ticks.size)
    }
}
