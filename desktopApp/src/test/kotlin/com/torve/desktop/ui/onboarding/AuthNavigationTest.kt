package com.torve.desktop.ui.onboarding

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import com.torve.desktop.ui.theme.TorveDesktopTheme
import org.junit.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class AuthNavigationTest {
    @Test fun tabAndEnterActivateThePanelActionOnce() {
        for (back in listOf(false, true)) {
            var clicks = 0
            val scene = ImageComposeScene(320, 100) {
                TorveDesktopTheme { ExitButton(onClick = { clicks++ }, back = back) }
            }
            try {
                scene.render().close()
                for (key in listOf(Key.Tab, Key.Enter)) {
                    scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
                    scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
                    scene.render().close()
                }
                assertEquals(1, clicks, "back=$back")
            } finally { scene.close() }
        }
    }
}
