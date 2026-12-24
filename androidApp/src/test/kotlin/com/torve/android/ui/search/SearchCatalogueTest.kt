package com.torve.android.ui.search

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchCatalogueTest {
    @Test
    fun alternateKeepsExactTextForConfirmationWithoutEnablingDisabledMetadata() {
        val query = "Clockwork Trial"
        assertEquals(null, extensionSearchDraft(true, false, query))
        assertEquals(query, extensionSearchDraft(true, true, query))
        assertEquals(null, extensionSearchDraft(true, false, query))
        assertEquals("", extensionSearchDraft(false, false, query))
        assertEquals("", extensionSearchDraft(false, true, query))
    }
}
