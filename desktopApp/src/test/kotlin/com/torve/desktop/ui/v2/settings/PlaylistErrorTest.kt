package com.torve.desktop.ui.v2.settings

import com.torve.desktop.ui.l10n.DesktopStrings
import com.torve.desktop.ui.l10n.desktopStringsFor
import com.torve.presentation.error.UserFacingError
import com.torve.presentation.settings.AppLanguage
import org.junit.Test
import kotlin.test.assertEquals

class PlaylistErrorTest {
    @Test fun rejectedPlaylistUsesTheCurrentLanguage() {
        val key = UserFacingError.INTEGRATION_AUTH_DENIED.messageKey
        assertEquals("Autorisierung wurde abgelehnt.", playlistErrorDescription(key, desktopStringsFor(AppLanguage.GERMAN)))
        assertEquals("Authorization was denied.", playlistErrorDescription(key, desktopStringsFor(AppLanguage.ENGLISH)))
    }

    @Test fun invalidCredentialsAndNetworkFailuresKeepTheirOwnMessages() {
        val strings = desktopStringsFor(AppLanguage.GERMAN)
        assertEquals(
            "Ungültige Zugangsdaten. Bitte prüfen und erneut versuchen.",
            playlistErrorDescription(UserFacingError.INTEGRATION_INVALID_KEY.messageKey, strings),
        )
        assertEquals(
            "Verbindung fehlgeschlagen. Bitte prüfe deine Internetverbindung.",
            playlistErrorDescription(UserFacingError.NETWORK_FAILURE.messageKey, strings),
        )
    }

    @Test fun missingOrBlankTranslationUsesSafeSharedCopy() {
        val key = UserFacingError.TIMEOUT.messageKey
        for (strings in listOf(DesktopStrings(emptyMap()), DesktopStrings(mapOf(key to " ")))) {
            assertEquals("The request timed out. Please try again.", playlistErrorDescription(key, strings))
        }
    }

    @Test fun unexpectedInputCannotReachTheBanner() {
        val strings = desktopStringsFor(AppLanguage.GERMAN)
        for (input in listOf("error_future", "INERT_UNTRUSTED", "")) {
            assertEquals(
                "Speichern fehlgeschlagen. Prüfe Verbindung und Konto und versuche es erneut.",
                playlistErrorDescription(input, strings),
            )
        }
    }

    @Test fun channelGroupRetryRemainsSpecific() {
        val text = "Could not load this channel group. Try again."
        val strings = desktopStringsFor(AppLanguage.GERMAN)
        assertEquals(strings[text], playlistErrorDescription(text, strings))
    }
}
