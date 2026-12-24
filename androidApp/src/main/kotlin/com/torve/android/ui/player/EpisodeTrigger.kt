package com.torve.android.ui.player

import com.torve.domain.model.NextEpisodeMode

/** Re-evaluated just before transferring player ownership after asynchronous work. */
internal enum class EpisodeTrigger {
    CREDITS, END, MANUAL;

    fun permits(
        sameItem: Boolean,
        active: Boolean,
        playing: Boolean,
        ended: Boolean,
        mode: NextEpisodeMode,
    ): Boolean = sameItem && active && when (this) {
        CREDITS -> mode == NextEpisodeMode.AT_CREDITS && (playing || ended)
        END -> mode != NextEpisodeMode.OFF && ended
        MANUAL -> true
    }
}
