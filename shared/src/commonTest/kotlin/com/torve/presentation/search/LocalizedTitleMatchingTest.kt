package com.torve.presentation.search

import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalizedTitleMatchingTest {
    private fun item(title: String) = MediaItem(title, type = MediaType.MOVIE, title = title)

    @Test
    fun germanKeyboardSpellingsAndDecomposedTextFindTheSameWords() {
        for ((title, query) in listOf(
            "München" to "Muenchen", "König" to "koen", "Fähre" to "faeh",
            "Straße" to "strasse", "München" to "Mu\u0308nchen", "Mueller" to "Müller",
        )) assertTrue(item(title).matchesTitlePrefix(query), query)
    }

    @Test
    fun exactWordsOutrankAnUnrelatedPopularResult() {
        val expected = item("Die große Reise")
        val unrelated = item("The Journey").copy(voteCount = 85_000)
        assertEquals(expected, listOf(unrelated, expected).bestTitleMatches("grosse rei").first())
    }

    @Test
    fun existingPrefixesPunctuationAndNegativeTermsStillWork() {
        assertTrue(item("The Long Road").matchesTitlePrefix("roa long"))
        assertTrue(item("München").matchesTitlePrefix("Mün"))
        assertTrue(item("Night-Train").matchesTitlePrefix("night tr"))
        assertFalse(item("München").matchesTitlePrefix("Muenchen Berlin"))
        assertFalse(item("The Long Road").matchesTitlePrefix("..."))
    }
}
