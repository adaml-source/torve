package com.torve.desktop.ui.v2.playback

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import com.torve.desktop.ui.theme.TorveDesktopTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalComposeUiApi::class, ExperimentalCoroutinesApi::class)
class NextEpisodeAutoplayTest {
    @Test fun disabledDoesNotAdvanceAtDeadline() = prompt(initiallyEnabled = false, expected = 0)
    @Test fun enabledAdvancesOnce() = prompt(initiallyEnabled = true, expected = 1)
    @Test fun disablingDuringCountdownCancelsTimer() = prompt(initiallyEnabled = true, expected = 0, disable = true)

    private fun prompt(initiallyEnabled: Boolean, expected: Int, disable: Boolean = false) {
        val scheduler = TestCoroutineScheduler()
        val enabled = mutableStateOf(initiallyEnabled)
        var launches = 0
        val scene = ImageComposeScene(800, 600, coroutineContext = StandardTestDispatcher(scheduler)) {
            TorveDesktopTheme {
                V2NextEpisodePrompt("Series", "S1E2", enabled.value, { launches++ }, {})
            }
        }
        try {
            for (elapsed in 0..16) {
                if (elapsed == 12 && disable) enabled.value = false
                scheduler.runCurrent()
                scene.render().close()
                assertEquals(if (elapsed < 15) 0 else expected, launches, "elapsed=$elapsed")
                scheduler.advanceTimeBy(1_000)
            }
        } finally {
            scene.close()
        }
    }
}
