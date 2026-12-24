package com.torve.android.sync

import com.torve.domain.integrations.RemoteWatchState
import com.torve.domain.integrations.WatchStateRemoteSource
import com.torve.domain.integrations.WatchStateTarget

class SyncCoordinatorWatchStateRemoteSource(
    private val syncCoordinator: SyncCoordinator,
) : WatchStateRemoteSource {
    override val currentOwner get() = syncCoordinator.watchStateOwner

    override suspend fun getLatest(target: WatchStateTarget): RemoteWatchState? =
        syncCoordinator.getLatestWatchState(target)?.forTarget(target)
}
