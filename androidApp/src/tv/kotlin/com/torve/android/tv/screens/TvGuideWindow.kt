package com.torve.android.tv.screens

import com.torve.domain.model.EpgProgramme
import com.torve.presentation.channels.guideProgrammeSlots

internal const val IPTV_EPG_WINDOW_HOURS = 2

/** Keep the same logical selection as the playback dock appears or disappears. */
internal fun tvGuideFirstRow(selected: Int, first: Int, total: Int, capacity: Int): Int =
    first.coerceIn(selected - capacity + 1, selected).coerceIn(0, (total - capacity).coerceAtLeast(0))

internal data class EpgWindowCell(
    val startMs: Long,
    val endMs: Long,
    val programme: EpgProgramme?,
) {
    fun isCurrentAt(nowMs: Long): Boolean = programme != null && nowMs >= startMs && nowMs < endMs
}

internal fun buildWindowCells(
    programmes: List<EpgProgramme>,
    windowStartMs: Long,
    windowEndMs: Long,
): List<EpgWindowCell> {
    if (windowEndMs <= windowStartMs) {
        return listOf(EpgWindowCell(startMs = windowStartMs, endMs = windowStartMs + 1L, programme = null))
    }

    val cells = mutableListOf<EpgWindowCell>()
    var cursor = windowStartMs
    var hadVisibleProgramme = false

    // Feed entries may overlap or repeat. Lay out non-overlapping display slots, while
    // retaining original programme times for details and replay.
    guideProgrammeSlots(programmes).forEach { slot ->
        if (slot.endTime <= windowStartMs) return@forEach
        if (slot.startTime >= windowEndMs) return@forEach
        val start = slot.startTime.coerceAtLeast(windowStartMs)
        val end = slot.endTime.coerceAtMost(windowEndMs)
        if (end <= start) return@forEach
        hadVisibleProgramme = true
        if (start > cursor) {
            cells += EpgWindowCell(
                startMs = cursor,
                endMs = start,
                programme = null,
            )
        }
        cells += EpgWindowCell(
            startMs = start,
            endMs = end,
            programme = slot.programme,
        )
        cursor = end
    }

    if (!hadVisibleProgramme) {
        return listOf(EpgWindowCell(startMs = windowStartMs, endMs = windowEndMs, programme = null))
    }

    if (cursor < windowEndMs) {
        cells += EpgWindowCell(
            startMs = cursor,
            endMs = windowEndMs,
            programme = null,
        )
    }
    return if (cells.isEmpty()) {
        listOf(EpgWindowCell(startMs = windowStartMs, endMs = windowEndMs, programme = null))
    } else {
        cells
    }
}
