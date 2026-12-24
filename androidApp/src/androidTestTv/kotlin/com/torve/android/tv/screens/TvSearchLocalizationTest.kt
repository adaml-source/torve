package com.torve.android.tv.screens

import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.torve.android.R
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.ui.theme.TorveTheme
import com.torve.presentation.settings.ThemeMode
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test

class TvSearchLocalizationTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()

    @Test fun germanRecoveryActionsUseTheSameLanguageAsTheMessage() {
        val config = Configuration(compose.activity.resources.configuration).apply { setLocale(Locale.GERMAN) }
        val context = compose.activity.createConfigurationContext(config)
        val retry = context.getString(R.string.common_retry)
        val edit = context.getString(R.string.ui_text_2c0de627cb35)
        assertNotEquals("Retry", retry)
        assertNotEquals("Edit search", edit)
        val calls = mutableListOf<String>()
        compose.setContent {
            CompositionLocalProvider(LocalConfiguration provides config, LocalContext provides context) {
                TorveTheme(themeMode = ThemeMode.DARK) {
                    TvSearchFeedbackState(
                        title = stringResource(R.string.tv_search_discovery_failed),
                        description = stringResource(R.string.tv_search_discovery_hint),
                        primaryLabel = "Retry", onPrimary = { calls.add("retry") },
                        secondaryLabel = "Edit search", onSecondary = { calls.add("edit") },
                        firstRequester = remember { FocusRequester() },
                        upRequester = remember { FocusRequester() }, onContentFocused = {},
                    )
                }
            }
        }
        compose.onNodeWithText(context.getString(R.string.tv_search_discovery_failed)).assertIsDisplayed()
        compose.recordTvFixture("v13-german")
        compose.onNodeWithText(retry).assertIsDisplayed().performClick()
        compose.onNodeWithText(edit).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf("retry", "edit"), calls) }
    }
}
