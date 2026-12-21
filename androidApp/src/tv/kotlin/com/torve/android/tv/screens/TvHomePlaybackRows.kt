package com.torve.android.tv.screens

import com.torve.android.tv.components.TvContentRail
import com.torve.presentation.watching.ContinueWatchingEntry

/** Only feature a matching, visible title while the Home snapshot catches up with recent progress. */
internal fun tvHomeResumeEntry(
    queue: List<ContinueWatchingEntry>,
    rails: List<TvContentRail>,
): ContinueWatchingEntry? {
    val first = rails.firstOrNull { it.key == "continue_watching" }?.items?.firstOrNull() ?: return null
    return queue.firstOrNull()?.takeIf { entry ->
        entry.item.type == first.type && entry.item.id == first.id &&
            !entry.item.isContentPlaceholder && !entry.item.isStubDetail
    }
}

/** Preserve the user's configured order while keeping their first resume row
 * ahead of the automatic availability/download rows that otherwise bury it. */
internal fun mergeTvHomePlaybackRails(
    configuredRails: List<TvContentRail>,
    outcomeRails: List<TvContentRail>,
): List<TvContentRail> = if (configuredRails.firstOrNull()?.key == "continue_watching") {
    configuredRails.take(1) + outcomeRails + configuredRails.drop(1)
} else {
    outcomeRails + configuredRails
}
