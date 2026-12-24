package com.torve.android.ui.community

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.ui.theme.TorveTheme
import com.torve.domain.model.AddonCatalog
import com.torve.domain.model.AddonExtra
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PhoneCatalogueSetupTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()

    @Test fun onlyExplicitCatalogueActionOptsIn() {
        var optIns = 0
        var manage = 0
        compose.setContent {
            TorveTheme {
                PhoneCatalogueSetup(hasSearch = true, onEnable = { optIns++ }, onManage = { manage++ })
            }
        }
        compose.onNodeWithTag("extensions.search.hint").assertIsDisplayed()
        compose.onNodeWithTag("extensions.manage").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, manage); assertEquals(0, optIns) }
        compose.onNodeWithTag("extensions.enable.catalogue").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, optIns) }
    }

    @Test fun absenceOfOptionalCatalogueDoesNotOfferInactiveControls() {
        compose.setContent {
            TorveTheme { PhoneCatalogueSetup(hasSearch = false, onEnable = null, onManage = {}) }
        }
        compose.onNodeWithTag("extensions.enable.catalogue").assertDoesNotExist()
        compose.onNodeWithTag("extensions.search.hint").assertDoesNotExist()
        compose.onNodeWithTag("extensions.manage").assertIsDisplayed()
    }

    @Test fun extensionSearchHasAlignedSubmitAndRejectsShortInput() {
        var submitted = ""
        compose.setContent {
            TorveTheme {
                var query by remember { mutableStateOf("") }
                PhoneCatalogueSearch(query, { query = it }, false) { submitted = it }
            }
        }
        val field = compose.onNodeWithTag("extensions.query")
        val submit = compose.onNodeWithTag("extensions.submit")
        field.performTextInput(" A")
        submit.assertIsNotEnabled()
        field.performTextInput("B ")
        submit.assertIsEnabled()
        val dy = field.fetchSemanticsNode().boundsInRoot.center.y - submit.fetchSemanticsNode().boundsInRoot.center.y
        assertTrue("Search controls differ by $dy px", kotlin.math.abs(dy) <= 1f)
        submit.performClick()
        compose.runOnIdle { assertEquals("AB", submitted) }
    }

    @Test fun searchSupportMatchesTheActiveMediaType() {
        val optional = AddonCatalog("movie", "sample", extra = listOf(AddonExtra("search")))
        val required = AddonCatalog("series", "series", extra = listOf(AddonExtra("search", isRequired = true)))
        assertTrue(optional.supportsPhoneSearch("movie"))
        assertFalse(optional.supportsPhoneSearch("tv"))
        assertTrue(required.supportsPhoneSearch("tv"))
        assertTrue(required.supportsPhoneSearch("all"))
        assertFalse(optional.copy(extra = emptyList()).supportsPhoneSearch("movie"))
    }
}
