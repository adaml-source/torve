package com.torve.desktop.ui.onboarding

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.torve.desktop.ui.theme.TorveDesktopTheme
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class AuthShortWindowTest {
    @Test fun loginStopsAboveTheFooter() = checkCard(register = false)

    @Test fun registrationStopsAboveTheFooter() = checkCard(register = true)

    private fun checkCard(register: Boolean) {
        var bottom = 0f
        val scene = ImageComposeScene(1280, 640, Density(1f, 1.3f)) {
            Box {
                Box(
                    Modifier.wideAuthCard(0.68f, 58.dp, compact = true, register = register)
                        .onGloballyPositioned { bottom = it.boundsInRoot().bottom },
                )
            }
        }
        try {
            scene.render().close()
            assertTrue(bottom in 500f..582f, "Card bottom $bottom, footer starts at 582")
        } finally {
            scene.close()
        }
    }

    @Test fun tabAddsAContrastingInsetAndEnterSubmitsOnce() {
        var clicks = 0
        val scene = ImageComposeScene(411, 45, Density(1f, 1.3f)) {
            TorveDesktopTheme {
                GoldCtaButton("Anmelden", enabled = true, onClick = { clicks++ }, scale = 0.68f)
            }
        }
        fun press(key: Key) {
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
        }
        fun edge(time: Long): List<Float> = scene.render(time).use { frame ->
            val image = ImageIO.read(frame.encodeToData()!!.bytes.inputStream())
            List(8) { y -> Color(image.getRGB(100, y)).luminance() }
        }
        try {
            val idle = edge(0L)
            press(Key.Tab)
            scene.render(16_000_000L).close()
            val active = edge(100_000_000L)
            val changed = idle.zip(active).count { (a, b) ->
                (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f) >= 3f
            }
            assertTrue(changed >= 2, "Expected two contrasting focus pixels, got $changed")
            press(Key.Enter)
            scene.render(120_000_000L).close()
            assertEquals(1, clicks)
        } finally {
            scene.close()
        }
    }
}
