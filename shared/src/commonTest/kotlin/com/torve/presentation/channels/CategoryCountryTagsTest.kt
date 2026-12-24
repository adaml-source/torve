package com.torve.presentation.channels

import com.torve.domain.model.Channel
import kotlin.test.*

class CategoryCountryTagsTest {
    @Test fun countryCodesSurviveProviderPrefixesAndCountryNames() {
        assertEquals("AL", CategoryNameCleaner.clean("AL| ALBANIA SPORT GOLD RAW").countryCode)
        assertEquals("GB", CategoryNameCleaner.clean("UK: SPORTS HD").countryCode)
        assertEquals("DE", CategoryNameCleaner.clean("Germany Documentary").countryCode)
        assertEquals("AL", CategoryNameCleaner.clean("Albania Sport").countryCode)
        assertNull(CategoryNameCleaner.clean("24/7").countryCode)
        assertNull(CategoryNameCleaner.clean("4K| UHD").countryCode)
    }
    @Test fun genericGroupsInDifferentCountriesRemainIndependent() {
        val categories = CategoryNameCleaner.processCategoryCountsOnly(listOf("DE| SPORT HD" to 2L, "DE| SPORT FHD" to 1L, "AL| SPORT HD" to 4L, "NZ| SPORT HD" to 1L))
        assertEquals(3, categories.size)
        assertEquals(3, categories.single { it.countryCode == "DE" }.channelCount)
        assertEquals(3, categories.map { it.name }.distinct().size)
        assertEquals("Deutschland Sport", CategoryNameCleaner.clean("Deutschland Sport HD").name)
    }

    @Test fun surinameAndSerbiaKeepSeparateGroupsDespiteProviderAliases() {
        val categories = CategoryNameCleaner.processCategoryCountsOnly(
            listOf("SUR | Suriname HD" to 2L, "SURINAME - FHD" to 3L, "SR | Serbia HD" to 4L, "SRB | Serbia" to 1L),
        )
        assertEquals(mapOf("Serbia" to ("RS" to 5), "Suriname" to ("SR" to 5)),
            categories.associate { it.name to (it.countryCode to it.channelCount) })

        val channel = Channel("Channel One", "https://example.test/one", groupTitle = "SR | Serbia", tvgCountry = "SR")
        assertEquals(listOf("RS"), CategoryNameCleaner.countryCodes(channel))
        assertEquals(listOf("SR"), CategoryNameCleaner.countryCodes(channel.copy(groupTitle = "Suriname: News", tvgCountry = "")))
        assertEquals(listOf("SR", "RS"), CategoryNameCleaner.countryCodes(channel.copy(groupTitle = "News", tvgCountry = "SUR;SRB")))
    }

    @Test fun adultGroupLabelsKeepTheirMeaningAfterCleaning() {
        listOf("For Adult", "XXX: Premium HD", "18+ | HD").forEach { group ->
            val cleaned = CategoryNameCleaner.clean(group)
            assertNull(cleaned.countryCode)
            assertTrue(CategoryNameCleaner.isAdultCategory(cleaned.name))
        }
    }
}
