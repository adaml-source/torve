package com.torve.android.ui.detail

import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.torve.android.R
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.ui.components.StorageModeSelector
import com.torve.android.ui.download.DownloadedShowDetailScreen
import com.torve.android.ui.seeall.SeeAllScreen
import com.torve.android.ui.theme.TorveTheme
import com.torve.domain.integrations.IntegrationStorageMode
import com.torve.presentation.settings.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PhoneSecondaryScreensTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()

    @Test fun deviceOnlySelectionDoesNotOfferAccountStorageToGuests() {
        var writes = 0
        compose.setContent {
            TorveTheme(ThemeMode.DARK) {
                Surface {
                    StorageModeSelector(IntegrationStorageMode.DEVICE_ONLY, { writes++ }, isSignedIn = false)
                }
            }
        }
        compose.onNodeWithText(compose.activity.getString(R.string.storage_device_only_label))
            .assertIsSelected().assertIsEnabled()
        compose.onNodeWithText(compose.activity.getString(R.string.storage_account_sign_in_required))
            .assertIsNotSelected().assertIsNotEnabled()
        compose.runOnIdle { assertEquals(0, writes) }
    }

    @Test fun signedInStorageHasOneAccessibleTargetPerOption() {
        val changes = mutableListOf<IntegrationStorageMode>()
        compose.setContent {
            var selected by remember { mutableStateOf(IntegrationStorageMode.DEVICE_ONLY) }
            TorveTheme(ThemeMode.LIGHT) {
                Surface {
                    StorageModeSelector(selected, { selected = it; changes.add(it) }, isSignedIn = true)
                }
            }
        }
        compose.onAllNodes(hasClickAction()).assertCountEquals(2)
        compose.onNodeWithText(compose.activity.getString(R.string.storage_account_recommended))
            .performClick().assertIsSelected()
        compose.onNodeWithText(compose.activity.getString(R.string.storage_device_only_label))
            .performClick().assertIsSelected()
        compose.runOnIdle {
            assertEquals(listOf(IntegrationStorageMode.ACCOUNT, IntegrationStorageMode.DEVICE_ONLY), changes)
        }
    }

    @Test fun missingDownloadHasWorkingBackWithoutStartingPlayback() {
        var backs = 0
        compose.setContent {
            TorveTheme {
                DownloadedShowDetailScreen("absent-test-item", { backs++ }, { error("Unexpected playback") })
            }
        }
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.common_back_cd))
            .assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, backs) }
    }

    @Test fun unavailableCustomSectionOffersRecoveryInsteadOfBlankGrid() {
        compose.setContent {
            TorveTheme {
                SeeAllScreen("custom:missing-test-id", {}, {})
            }
        }
        val retry = hasText(compose.activity.getString(R.string.common_retry))
        compose.waitUntil(5000) { compose.onAllNodes(retry).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(compose.activity.getString(R.string.flow_titles_empty)).assertIsDisplayed()
        compose.onNode(retry).assertIsDisplayed().performClick()
        compose.waitUntil(5000) { compose.onAllNodes(retry).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(retry).assertIsDisplayed()
    }

    @Test fun missingServerOffersSetupBeforeRetry() {
        var opens = 0
        lateinit var setupLabel: String
        lateinit var retryLabel: String
        compose.setContent {
            TorveTheme {
                setupLabel = com.torve.android.ui.community.parityLabel("Connection settings")
                retryLabel = com.torve.android.ui.community.parityLabel("Try again")
                com.torve.android.ui.watchlist.ServerLibraryScreen(
                    provider = "jellyfin", showBack = true, onPlay = { _, _, _ -> error("Unexpected playback") },
                    onSetup = { opens++ },
                )
            }
        }
        val setup = hasText(setupLabel)
        val retry = hasText(retryLabel)
        compose.waitUntil(8000) { compose.onAllNodes(setup).fetchSemanticsNodes().isNotEmpty() }
        val primary = compose.onNode(setup).assertIsDisplayed()
        val secondary = compose.onNode(retry).assertIsDisplayed()
        org.junit.Assert.assertTrue(primary.fetchSemanticsNode().boundsInRoot.bottom <= secondary.fetchSemanticsNode().boundsInRoot.top)
        primary.performClick()
        compose.runOnIdle { assertEquals(1, opens) }
    }
}
