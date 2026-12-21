package com.torve.android.ui.channels

import com.torve.domain.model.EpgProgramme
import com.torve.presentation.channels.GuideProgrammeSlot
import com.torve.presentation.channels.guideProgrammeSlots

internal data class MobileGuideProgrammeSlot(
    val schedule: GuideProgrammeSlot,
    val startTime: Long,
    val endTime: Long,
) {
    val programme: EpgProgramme get() = schedule.programme
    fun isCurrentAt(now: Long): Boolean = now >= startTime && now < endTime
}

/** Clip display coordinates to the viewport; retain original times for playback. */
internal fun mobileGuideProgrammeSlots(programmes: List<EpgProgramme>, start: Long, end: Long): List<MobileGuideProgrammeSlot> {
    return guideProgrammeSlots(programmes).mapNotNull { slot ->
        val left = maxOf(start, slot.startTime)
        val right = minOf(end, slot.endTime)
        if (right <= left) null else MobileGuideProgrammeSlot(slot, left, right)
    }
}


internal const val GUIDE_HALF_HOUR = 1_800_000L

internal data class MobileGuideRange(val start: Long, val end: Long) {
    val minutes: Float get() = (end - start) / 60_000f
}

/** Use the last programme's actual end, even if it runs beyond the import horizon. */
internal fun mobileGuideRange(schedules: Collection<List<EpgProgramme>>, now: Long): MobileGuideRange {
    val week = 7 * 86_400_000L
    var first = now
    var last = now
    for (schedule in schedules) for (item in schedule) {
        if (item.endTime <= item.startTime) continue
        first = minOf(first, item.startTime)
        last = maxOf(last, item.endTime)
    }
    val start = maxOf(first, now - week) / GUIDE_HALF_HOUR * GUIDE_HALF_HOUR
    return MobileGuideRange(start, minOf(last, now + week).coerceAtLeast(start + GUIDE_HALF_HOUR))
}
