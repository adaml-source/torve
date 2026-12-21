package com.torve.presentation.channels

import com.torve.data.replays.whenPlaybackIdle

/** Keep account/catalog checks in the worker and share playback arbitration with Apple. */
object AndroidLiveMaintenance {
    fun enable() {
        ChannelsViewModel.systemManagesLiveLineup = true
    }

    suspend fun whenIdle(work: suspend () -> Boolean): Boolean = whenPlaybackIdle { work() }
}
