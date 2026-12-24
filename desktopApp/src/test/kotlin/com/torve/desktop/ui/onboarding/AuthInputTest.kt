package com.torve.desktop.ui.onboarding

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.platform.PlatformRootForTest
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.scene.ComposeSceneContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import com.torve.desktop.ui.l10n.desktopStringsFor
import com.torve.desktop.ui.theme.TorveDesktopTheme
import com.torve.presentation.settings.AppLanguage
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(InternalComposeUiApi::class)
class AuthInputTest {
    @Test fun focusedHintFitsAtLargeText() = verifyField("", 1.3f)

    @Test fun focusedAddressFitsAtLargeText() = verifyField("gypq@example.invalid", 1.5f)

    @Test fun normalTextAlsoHasRoomForDescenders() = verifyField("gypq@example.invalid", 1f)

    @Test fun germanEmailRouteUsesLocalizedActionsAndHints() {
        val strings = desktopStringsFor(AppLanguage.GERMAN)
        assertEquals("Mit E-Mail fortfahren", strings["Continue with email"])
        assertEquals("E-Mail-Adresse eingeben", strings["Enter your email"])
        assertEquals("Passwort eingeben", strings["Enter your password"])
        assertEquals("Passwort vergessen?", strings["Forgot password?"])
        assertEquals("Datenschutz", strings["Privacy policy"])
        assertEquals("Nutzungsbedingungen", strings["Terms of use"])
        assertEquals("Enter your email", desktopStringsFor(AppLanguage.ENGLISH)["Enter your email"])
    }

    private fun verifyField(value: String, fontScale: Float) {
        lateinit var owner: PlatformRootForTest
        val context = object : ComposeSceneContext {
            override val platformContext = object : PlatformContext by PlatformContext.Empty {
                override val rootForTestListener = object : PlatformContext.RootForTestListener {
                    override fun onRootForTestCreated(root: PlatformRootForTest) { owner = root }
                    override fun onRootForTestDisposed(root: PlatformRootForTest) = Unit
                }
            }
        }
        val scene = CanvasLayersComposeScene(
            density = Density(1.5f, fontScale),
            size = IntSize(617, 180),
            composeSceneContext = context,
        )
        val canvas = Canvas(ImageBitmap(617, 180))
        try {
            scene.setContent {
                TorveDesktopTheme {
                    Box {
                        AuthInput(value, {}, "E-Mail-Adresse eingeben", Icons.Filled.Email, scale = 0.68f)
                    }
                }
            }
            scene.render(canvas, 0L)
            scene.sendKeyEvent(KeyEvent(Key.Tab, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.Tab, KeyEventType.KeyUp))
            scene.render(canvas, 16_000_000L)
            val field = owner.semanticsOwner.rootSemanticsNode.children.single().config
            assertTrue(field[SemanticsProperties.Focused])
            assertEquals(value, field[SemanticsProperties.EditableText].text)
            val layouts = mutableListOf<TextLayoutResult>()
            assertTrue(field[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts))
            val line = layouts.single()
            assertFalse(line.didOverflowHeight, "fontScale=$fontScale, measured=${line.size}")
        } finally {
            scene.close()
        }
    }
}
