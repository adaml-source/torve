package com.torve.android.sync

import com.torve.android.sync.model.SyncWatchStateLatestResponse
import com.torve.domain.integrations.RemoteWatchState
import com.torve.domain.integrations.WatchStateTarget
import java.security.MessageDigest
import java.time.Instant

// The existing endpoint indexes an opaque content_id (255 characters) by authenticated
// account. A versioned key keeps legacy unscoped reports out of the new namespace.
internal const val WATCH_PROVIDER = "torve-v2"

internal fun WatchStateTarget.wireKey(): String {
    val identity = listOf(owner, mediaId, type.name, season.toString(), episode.toString(), durationMs.toString())
        .joinToString("") { "${it.length}:$it" }
    val digest = MessageDigest.getInstance("SHA-256").digest(identity.encodeToByteArray())
    return "watch-v2:" + digest.joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
}

internal fun SyncWatchStateLatestResponse.forTarget(target: WatchStateTarget): RemoteWatchState? {
    if (provider != WATCH_PROVIDER || contentId != target.wireKey() || positionMs !in 1..target.durationMs) return null
    val time = runCatching { Instant.parse(reportedAt).toEpochMilli() }.getOrNull() ?: return null
    return RemoteWatchState(target, positionMs, time, deviceId)
}
