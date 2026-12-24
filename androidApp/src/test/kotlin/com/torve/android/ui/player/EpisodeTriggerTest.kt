package com.torve.android.ui.player

import com.torve.domain.model.NextEpisodeMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodeTriggerTest {
    @Test fun creditsCannotInterruptPauseOrBuffering() {
        val trigger = EpisodeTrigger.CREDITS
        assertTrue(trigger.permits(true, true, true, false, NextEpisodeMode.AT_CREDITS))
        assertFalse(trigger.permits(true, true, false, false, NextEpisodeMode.AT_CREDITS))
        assertFalse(trigger.permits(true, true, true, false, NextEpisodeMode.AT_END))
        assertTrue(trigger.permits(true, true, false, true, NextEpisodeMode.AT_CREDITS))
    }

    @Test fun backExitAndOwnerOrSourceChangesInvalidatePendingWork() {
        for (trigger in EpisodeTrigger.entries) {
            assertFalse(trigger.permits(true, false, true, true, NextEpisodeMode.AT_CREDITS))
            assertFalse(trigger.permits(false, true, true, true, NextEpisodeMode.AT_CREDITS))
        }
    }

    @Test fun actualEndOrExplicitChoiceRemainIndependentFromPlayingState() {
        assertTrue(EpisodeTrigger.END.permits(true, true, false, true, NextEpisodeMode.AT_END))
        assertFalse(EpisodeTrigger.END.permits(true, true, false, false, NextEpisodeMode.AT_END))
        assertFalse(EpisodeTrigger.END.permits(true, true, false, true, NextEpisodeMode.OFF))
        assertTrue(EpisodeTrigger.MANUAL.permits(true, true, false, false, NextEpisodeMode.OFF))
    }
}
