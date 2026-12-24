package com.torve.android.sync

import com.torve.android.sync.model.SyncWatchStateLatestResponse
import com.torve.domain.integrations.WatchStateTarget
import com.torve.domain.model.MediaType
import com.torve.domain.model.WatchProgress
import org.junit.Assert.*
import org.junit.Test

class WatchStateIdentityTest {
    private val local = WatchProgress("fixture", MediaType.SERIES, "Fixture", positionMs = 50000,
        durationMs = 180000, seasonNumber = 1, episodeNumber = 2, updatedAt = 100)
    private val target = WatchStateTarget.from("alice", local)!!
    private val dto = SyncWatchStateLatestResponse(target.wireKey(), WATCH_PROVIDER, 10000, "2026-01-01T10:00:00Z")

    @Test fun matchingReportAllowsRewind() {
        assertTrue(dto.forTarget(target)!!.matches("alice", local))
        assertTrue(dto.copy(deviceId = "device").forTarget(target)!!.matches("alice", local))
        assertFalse(dto.forTarget(target)!!.matches("alice", local.copy(updatedAt = Long.MAX_VALUE)))
        assertFalse(dto.forTarget(target)!!.matches("alice", local.copy(verifiedWatched = true)))
    }

    @Test fun rejectMismatchedReportEvenWhenAttributed() {
        for (different in listOf(
            WatchStateTarget.from("bob", local),
            WatchStateTarget.from("alice::profile:child", local),
            WatchStateTarget.from("alice", local.copy(seasonNumber = 2)),
            WatchStateTarget.from("alice", local.copy(episodeNumber = 3)),
            WatchStateTarget.from("alice", local.copy(mediaId = "different")),
            WatchStateTarget.from("alice", local.copy(durationMs = 230000)),
            WatchStateTarget.from("alice", local.copy(mediaType = MediaType.MOVIE, seasonNumber = null, episodeNumber = null)),
        )) assertNull(dto.copy(deviceId = "device").forTarget(checkNotNull(different)))
        assertFalse(dto.forTarget(target)!!.matches(null, local))
        assertFalse(dto.forTarget(target)!!.matches("alice::profile:child", local))
    }

    @Test fun legacyAndInvalidRepliesFallBack() {
        assertNull(dto.copy(contentId = "fixture", deviceId = "device").forTarget(target))
        assertNull(dto.copy(provider = "legacy").forTarget(target))
        assertNull(dto.copy(positionMs = -1).forTarget(target))
        assertNull(dto.copy(positionMs = 180001).forTarget(target))
        assertNull(dto.copy(reportedAt = "unknown").forTarget(target))
        assertNull(WatchStateTarget.from(null, local))
        assertNull(WatchStateTarget.from("alice", null))
        assertNull(WatchStateTarget.from("alice", local.copy(seasonNumber = null)))
        assertNull(WatchStateTarget.from("alice", local.copy(durationMs = 0)))
    }
}
