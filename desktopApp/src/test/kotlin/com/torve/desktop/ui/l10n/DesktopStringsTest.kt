package com.torve.desktop.ui.l10n

import com.torve.presentation.settings.AppLanguage
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class DesktopStringsTest {
    @Test fun germanActionsAndNewConnectionsUseReviewedCopy() {
        val strings = desktopStringsFor(AppLanguage.GERMAN)
        assertEquals("Starten", strings["Watch"])
        assertEquals("Stabiler Stream", strings["Stable Stream"])
        assertEquals("Anpassen", strings["Fit"])
        assertEquals("Anmeldefehler", strings["Authentication error"])
        assertEquals("Bitte warten…", strings["Working..."])
        assertEquals("Fortsetzen", strings["Resume"])
        assertEquals("Plex-Konto trennen", strings["Disconnect Plex account"])
        assertEquals("Serie zur Watchlist hinzufügen", strings["Add show to watchlist"])
        assertEquals("Wiedergabestatistik wird geladen", strings["Loading watch stats"])
    }

    @Test fun typedArgumentsPreserveMediaTitlesAndUserValues() {
        val strings = desktopStringsFor(AppLanguage.GERMAN)
        assertEquals("Home · Staffel 2", strings["%1\$s · Season %2\$d"].format("Home", 2))
        assertEquals("A provider-supplied title", strings["A provider-supplied title"])
    }

    @Test fun localeSwitchesHaveSeparateCatalogs() {
        assertEquals("Watch", desktopStringsFor(AppLanguage.ENGLISH)["Watch"])
        assertEquals("Starten", desktopStringsFor(AppLanguage.GERMAN)["Watch"])
        for (language in AppLanguage.entries.filter { it != AppLanguage.ENGLISH }) {
            assertNotEquals("Settings", desktopStringsFor(language)["Settings"])
        }
    }

    @Test fun completeDynamicSentencesKeepArgumentOrderAndLiteralPercentages() {
        val strings = DesktopStrings(mapOf(
            "%2\$s checked %1\$03d items" to "%1\$d Einträge von %2\$s geprüft",
            "Buffering %1\$d%%" to "Wird gepuffert: %1\$d%%",
        ))
        assertEquals("7 Einträge von Home geprüft", strings["Home checked 007 items"])
        assertEquals("Wird gepuffert: 50%", strings["Buffering 50%"])
        assertEquals("An unrelated title", strings["An unrelated title"])
    }
}
