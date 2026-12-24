package com.torve.presentation.apple

import com.torve.domain.model.*
import com.torve.presentation.home.AppleHomeLayoutRow
import com.torve.presentation.settings.SettingsUiState
import kotlin.test.*

class AppleDetailRatingsPrefsTest {
    private val item = MediaItem(id = "42", tmdbId = 42, type = MediaType.MOVIE, title = "New release", rating = 9.1,
        ratings = MediaRatings(imdbScore = 9.3f, imdbVotes = 17097, tmdbScore = 9.1f, rottenTomatoesScore = 98))

    @Test fun detailUsesRatingsSettingsWhileCardsRetainTheirPreset() {
        val selected = RatingDisplayPrefs(enabledProviders = listOf(RatingSource.IMDB, RatingSource.ROTTEN_TOMATOES),
            showTorveScoreOnDetailPage = false)
        val preset = CardStyle(ratingPrefs = RatingDisplayPrefs(enabledProviders = listOf(RatingSource.TMDB)))
        val state = SettingsUiState(ratingPrefs = selected,
            cardStylePresets = listOf(CardStylePreset("preset", "Card preset", preset)), globalDefaultPresetId = "preset")
        assertEquals(listOf("IMDB", "ROTTEN_TOMATOES"), displayAppleRatings(item, appleRatingPreferences(state, true), true).map { it.provider })
        assertEquals(listOf("TMDB"), displayAppleRatings(item, appleRatingPreferences(state, false), false).map { it.provider })
    }

    @Test fun restoredBuiltInsUseCurrentProvidersAndKeepTheirLayout() {
        val selected = RatingDisplayPrefs(enabledProviders = listOf(RatingSource.IMDB, RatingSource.TMDB),
            providerOrder = listOf(RatingSource.IMDB, RatingSource.TMDB))
        val old = CardStyle(size = CardSizePrefs(orientation = CardOrientation.LANDSCAPE),
            ratingPrefs = RatingDisplayPrefs(enabledProviders = listOf(RatingSource.TMDB),
                providerOrder = listOf(RatingSource.TMDB), maxRatingsOnCard = 1,
                allowRatingsOnLandscapeCards = true, pillPosition = RatingPillPosition.OUTSIDE))
        val saved = listOf(CardStylePreset("landscape-default", "Old built-in", old),
            CardStylePreset("restored", "Built-in", old, isBuiltIn = true))
        val state = SettingsUiState(ratingPrefs = selected, cardStylePresets = saved, globalDefaultPresetId = "restored")
        val expected = old.copy(ratingPrefs = old.ratingPrefs.copy(
            enabledProviders = selected.enabledProviders, providerOrder = selected.providerOrder))
        assertEquals(expected, resolveAppleCardStyle(state))
        assertEquals(expected, resolveAppleCardStyle(state, "landscape-default"))
        assertEquals(expected.ratingPrefs, appleRatingPreferences(state, false))
        assertEquals(listOf("IMDB"), displayAppleRatings(item, expected.ratingPrefs, false).map { it.provider })
        assertEquals(listOf(RatingSource.TMDB), saved.first().cardStyle.ratingPrefs.enabledProviders)
    }

    @Test fun disabledImdbAndHiddenBadgesStayDisabledAfterRestoringPresets() {
        val selected = RatingDisplayPrefs(enabledProviders = listOf(RatingSource.TMDB))
        val presets = listOf(CardStylePreset("portrait-default", "Portrait", CardStyle(), isBuiltIn = true),
            CardStylePreset("hidden", "Hidden", CardStyle(ratingPrefs = RatingDisplayPrefs(maxRatingsOnCard = 0)), isBuiltIn = true),
            CardStylePreset("custom", "Custom", CardStyle()))
        val state = SettingsUiState(ratingPrefs = selected, cardStylePresets = presets, globalDefaultPresetId = "portrait-default")
        assertEquals(selected.enabledProviders, resolveAppleCardStyle(state).ratingPrefs.enabledProviders)
        assertFalse(RatingSource.IMDB in resolveAppleCardStyle(state, "custom").ratingPrefs.enabledProviders)
        assertEquals(selected, resolveAppleCardStyle(SettingsUiState(ratingPrefs = selected)).ratingPrefs)
        val hidden = resolveAppleCardStyle(state.copy(ratingPrefs = RatingDisplayPrefs()), "hidden").ratingPrefs
        assertEquals(0, hidden.maxRatingsOnCard)
        assertTrue(displayAppleRatings(item, hidden, false).isEmpty())
    }

    @Test fun tvShelvesRespectEachPresetProviderSelection() {
        val old = CardStyle(ratingPrefs = RatingDisplayPrefs(enabledProviders = listOf(RatingSource.TMDB)))
        val state = SettingsUiState(cardStylePresets = listOf(
            CardStylePreset("portrait-default", "Default", old, isBuiltIn = true),
            CardStylePreset("custom", "Custom", old)), globalDefaultPresetId = "portrait-default")
        val rows = listOf(AppleHomeLayoutRow("one", "Built-in", items = listOf(item)),
            AppleHomeLayoutRow("two", "Custom", items = listOf(item), presetId = "custom"))
        val shelves = AppleTvHomeLayout.shelvesByPreset(rows, emptyMap(), false) { seed, preset ->
            val prefs = resolveAppleCardStyle(state, preset).ratingPrefs
            AppleTvRow(seed.id, seed.title, ratings = displayAppleRatings(seed, prefs, false))
        }
        assertEquals(listOf("IMDB", "TMDB"), shelves.map { it.items.single().ratings.first().provider })
    }

    @Test fun disabledTorveProviderStaysHiddenEvenWithDetailScoreSwitchOn() {
        val prefs = RatingDisplayPrefs(enabledProviders = listOf(RatingSource.IMDB, RatingSource.ROTTEN_TOMATOES),
            showTorveScoreOnDetailPage = true)
        assertEquals(listOf("IMDB", "ROTTEN_TOMATOES"), displayAppleRatings(item, prefs, true).map { it.provider })
        assertTrue(displayAppleRatings(item, prefs.copy(enabledProviders = prefs.enabledProviders + RatingSource.TORVE), true).any { it.provider == "TORVE" })
        assertFalse(displayAppleRatings(item, prefs.copy(enabledProviders = prefs.enabledProviders + RatingSource.TORVE,
            showTorveScoreOnDetailPage = false), true).any { it.provider == "TORVE" })
    }

    @Test fun selectingNoProvidersDoesNotInventATmdbDetailRating() {
        assertTrue(displayAppleRatings(item, RatingDisplayPrefs(enabledProviders = emptyList()), true).isEmpty())
    }

    @Test fun detailFollowsSavedProviderOrderAndMasterVisibility() {
        val prefs = RatingDisplayPrefs(enabledProviders = listOf(RatingSource.IMDB, RatingSource.ROTTEN_TOMATOES),
            providerOrder = listOf(RatingSource.ROTTEN_TOMATOES, RatingSource.IMDB), showTorveScoreOnDetailPage = false)
        assertEquals(listOf("ROTTEN_TOMATOES", "IMDB"), displayAppleRatings(item, prefs, true).map { it.provider })
        assertTrue(displayAppleRatings(item, prefs.copy(showRatingsOnDetailPage = false), true).isEmpty())
    }
}
