package com.torve.android.tv.screens

import com.torve.domain.model.SourceFallbackPolicy
import com.torve.domain.model.SourceLanguageMatchMode
import com.torve.domain.model.UnknownSourceMetadataPolicy
import com.torve.presentation.settings.AppLanguage
import com.torve.presentation.settings.SettingsUiState
import org.junit.Assert.*
import org.junit.Test

class TvSourceLanguageRulesTest {
    private val saved = SettingsUiState(
        appLanguage = AppLanguage.GERMAN,
        sourceLanguageMatchMode = SourceLanguageMatchMode.PREFER,
        unknownSourceLanguagePolicy = UnknownSourceMetadataPolicy.ALLOW_WITH_PENALTY,
        sourceFallbackPolicy = SourceFallbackPolicy.BEST_AVAILABLE,
    )

    @Test fun appAndExplicitLanguagesShowTheEffectiveRules() {
        for ((audio, code) in listOf("" to "DE", "system" to "DE", "en" to "EN")) {
            val rules = TvSourceLanguageRules(saved.copy(preferredAudioLanguage = audio))
            assertEquals(code, rules.language)
            assertEquals(SourceLanguageMatchMode.REQUIRE, rules.matchMode)
            assertEquals(UnknownSourceMetadataPolicy.REJECT, rules.unknownPolicy)
            assertEquals(SourceFallbackPolicy.ASK, rules.fallback)
            assertEquals(listOf(SourceFallbackPolicy.ASK, SourceFallbackPolicy.DO_NOT_AUTOPLAY), rules.fallbackChoices)
        }
    }

    @Test fun matchingSubtitlesDoNotRelaxLanguageOrOverrideNoAutoplay() {
        val rules = TvSourceLanguageRules(saved.copy(
            preferredAudioLanguage = "en", allowSubtitleLanguageFallback = true,
            sourceFallbackPolicy = SourceFallbackPolicy.DO_NOT_AUTOPLAY,
        ))
        assertEquals("EN", rules.language)
        assertEquals(SourceLanguageMatchMode.REQUIRE, rules.matchMode)
        assertEquals(UnknownSourceMetadataPolicy.REJECT, rules.unknownPolicy)
        assertEquals(SourceFallbackPolicy.DO_NOT_AUTOPLAY, rules.fallback)
    }

    @Test fun anyLanguageRevealsAllSavedRules() {
        val rules = TvSourceLanguageRules(saved.copy(preferredAudioLanguage = "any"))
        assertNull(rules.language)
        assertEquals(saved.sourceLanguageMatchMode, rules.matchMode)
        assertEquals(saved.unknownSourceLanguagePolicy, rules.unknownPolicy)
        assertEquals(saved.sourceFallbackPolicy, rules.fallback)
        assertEquals(SourceFallbackPolicy.entries, rules.fallbackChoices)
    }
}
