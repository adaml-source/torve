package com.torve.android.tv.screens

import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import org.junit.Assert.*
import org.junit.Test

class FireTitleMatchTest {
    private fun film(name: String, votes: Int = 0) = MediaItem(id = name, title = name, type = MediaType.MOVIE, voteCount = votes)

    @Test fun exactMatchesBeatPopularSequelsAndSpellingAlternatives() {
        val titles = listOf(film("Dune Part Two", 500), film("Dunes", 400), film("Dune", 1))
        assertEquals("Dune", FireTitleMatch("Dune").ranked(titles, emptyList()).first().title)
    }

    @Test fun suggestionsTolerateTranspositionsDroppedLettersAndSubstitutions() {
        listOf("Dnue" to "Dune", "Duen" to "Dune", "Intersteller" to "Interstellar",
            "Game of thorns" to "Game of Thrones", "Hary Poter" to "Harry Potter",
            "Pulp Ficton" to "Pulp Fiction", "Spidr man" to "Spider-Man").forEach { (query, expected) ->
            assertNotNull(query, FireTitleMatch(query).rank(expected))
        }
    }

    @Test fun correctionsCanBeatLooseWordMatchesButDoNotRemoveProviderResults() {
        val raw = listOf(film("Wong Duen"), film("A translated original title"))
        val extra = listOf(film("Dune"), film("Dune"), film("Unrelated"))
        assertEquals(listOf("Dune", "Wong Duen", "A translated original title"),
            FireTitleMatch("Duen").ranked(raw, extra).map { it.title })
    }

    @Test fun normalizeSpacingAccentsAndApostrophesAndAllowPartialTerms() {
        for ((query, name) in listOf("Amelie" to "Amélie", "Dont" to "Don’t", "spider man" to "Spider-Man",
                "strasse" to "Straße", "darkknight" to "Dark Knight"))
            assertEquals(0, FireTitleMatch(query).rank(name))
        assertNotNull(FireTitleMatch("har pot").rank("Harry Potter and the Goblet of Fire"))
        assertNotNull(FireTitleMatch("Interstelr").rank("Interstellar"))
        assertNotNull(FireTitleMatch("thro gam").rank("Game of Thrones"))
    }

    @Test fun avoidOvermatchingShortQueriesNumbersAndDuplicates() {
        assertNull(FireTitleMatch("Up").rank("Us"))
        assertNull(FireTitleMatch("Alien 3").rank("Alien 4"))
        assertNull(FireTitleMatch("Alien 3").rank("Alien 30"))
        assertNull(FireTitleMatch("2").rank("3"))
        assertNull(FireTitleMatch("x x").rank("X-Men"))
        assertNull(FireTitleMatch("!!!").rank("Up"))
        assertNull(FireTitleMatch("Friends").rank("Fences"))
    }

    @Test fun honourScopeAndPreserveDifferentVersions() {
        val old = film("Dune").copy(id = "movie-1984")
        val newer = old.copy(id = "movie-2021")
        val tv = old.copy(type = MediaType.SERIES, id = "series-2000")
        assertEquals(listOf(old, newer), FireTitleMatch("dun").ranked(listOf(old), listOf(newer, tv), "movie"))
        assertEquals(listOf(tv), FireTitleMatch("dun").ranked(listOf(old), listOf(newer, tv), "tv"))
    }

    @Test fun fallbackUsesOnlyABoundedAnchor() {
        assertEquals("game of", FireTitleMatch("Game of throns").anchor())
        assertEquals("inters", FireTitleMatch("Intersteller").anchor())
        assertNull(FireTitleMatch("Up").anchor())
        assertNull(FireTitleMatch("Alien 3").anchor())
    }
}

