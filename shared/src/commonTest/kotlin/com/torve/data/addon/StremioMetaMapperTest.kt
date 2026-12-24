package com.torve.data.addon

import kotlinx.serialization.json.Json
import kotlin.test.*

class StremioMetaMapperTest {
    @Test fun explicitIdentitiesSupportBothWireSpellingsAndPreservePlaybackId() {
        val response = Json.decodeFromString<StremioCatalogResponse>("""{"metas":[
            {"id":"custom:a","tmdb_id":"501","imdbId":"tt1000001"},
            {"id":"custom:b","tmdbId":502,"imdb_id":"tt1000002"},
            {"id":"custom:c","tmdbId":"503","tmdb_id":503,"imdbId":"tt1000003","imdb_id":"tt1000003"}
        ]}""")
        for ((index, meta) in response.metas.withIndex()) {
            for (item in listOf(meta.toCatalogueMediaItem("custom"), meta.toExtensionDetail("custom"))) {
                assertEquals(meta.id, item.id)
                assertEquals(501 + index, item.tmdbId)
                assertEquals("tt" + (1000001 + index), item.imdbId)
                assertNull(item.ratings)
            }
        }
    }

    @Test fun numericIdsAreOpaqueUnlessTheManifestOwnsTheTmdbNamespace() {
        for (meta in listOf(StremioMeta(id = "501"), Json.decodeFromString<StremioMeta>("""{"id":501}"""))) {
            assertNull(meta.toMediaItem().tmdbId)
            assertNull(meta.toCatalogueMediaItem("custom").tmdbId)
            assertNull(meta.toExtensionDetail("tmdb-addon-copy").tmdbId)
            assertEquals(501, meta.toCatalogueMediaItem("tmdb-addon").tmdbId)
            assertEquals(501, meta.toExtensionDetail("tmdb-addon").tmdbId)
            assertEquals("501", meta.toCatalogueMediaItem("tmdb-addon").id)
        }
        assertNull(StremioMeta("external:501").toCatalogueMediaItem("tmdb-addon").tmdbId)
        assertNull(StremioMeta("tmdb:movie:501").toCatalogueMediaItem("custom").tmdbId)
    }

    @Test fun imdbTitleLinksSupplyOnlyAnIdentityAndCannotRelabelTmdbVotes() {
        for (url in listOf("https://imdb.com/title/tt1000001", "https://www.imdb.com/title/tt1000001/?ref_=abc",
                "https://m.imdb.com/title/tt1000001/#reviews")) {
            val meta = StremioMeta("tmdb:501", imdbRating = "5.1", links = listOf(StremioLink(name = "9.9", url = url)))
            val catalogue = meta.toCatalogueMediaItem("tmdb-addon")
            val detail = meta.toExtensionDetail("tmdb-addon")
            assertEquals("tt1000001", catalogue.imdbId)
            assertEquals("tt1000001", detail.imdbId)
            assertEquals(501, catalogue.tmdbId)
            assertEquals(5.1f, catalogue.ratings?.tmdbScore)
            assertNull(catalogue.ratings?.imdbScore)
            assertNull(detail.ratings)
            assertNull(detail.rating)
        }
        val links = listOf("https://www.imdb.com.example.invalid/title/tt1000001",
            "https://imdb.com@example.invalid/title/tt1000001", "https://example.invalid/?url=https://imdb.com/title/tt1000001",
            "https://www.imdb.com/name/tt1000001/", "https://imdb.com/title/tt1000001/parentalguide",
            "https://imdb.com/title/tt1000001oops", "http://imdb.com/title/tt1000001", "tt1000001")
            .map { StremioLink(name = "IMDb tt1000001 9.9", url = it) }
        val item = StremioMeta("custom:a", links = links).toCatalogueMediaItem("custom")
        assertNull(item.imdbId)
        assertNull(item.ratings)
    }

    @Test fun conflictingHintsCannotRedirectAnIdentity() {
        val links = listOf("tt1000001", "tt1000002").map { StremioLink(url = "https://imdb.com/title/$it/") }
        assertNull(StremioMeta("custom:a", links = links).toMediaItem().imdbId)
        val mismatched = StremioMeta("tmdb:501", tmdbId = 700, imdbId = "tt1000002", links = links).toMediaItem()
        assertEquals(501, mismatched.tmdbId)
        assertNull(mismatched.imdbId)
        val external = StremioMeta("tt1000001", tmdbId = 700, imdbId = "tt1000002").toExtensionDetail("custom")
        assertEquals("tt1000001", external.imdbId)
        assertNull(external.tmdbId)
        val conflicts = Json.decodeFromString<StremioMeta>("""{"id":"custom:a","tmdb_id":501,"tmdbId":502,
            "imdb_id":"tt1000001","imdbId":"tt1000002","links":[{"url":"https://imdb.com/title/tt1000001"}]}""").toMediaItem()
        assertNull(conflicts.imdbId)
        assertNull(conflicts.tmdbId)
    }

    @Test fun malformedOptionalHintsDoNotDiscardThePageOrItsValidNeighbours() {
        val response = Json.decodeFromString<StremioCatalogResponse>("""{"metas":[
            {"id":"custom:a","tmdbId":{},"tmdb_id":"-5","imdb_id":[],"imdbRating":{},"links":false},
            {"id":"custom:b","tmdb_id":2147483648,"imdbId":false,"links":[null,{},{"url":42},
                {"name":{},"url":"https://www.imdb.com/title/tt1000002/"}]},
            {"id":"custom:c","tmdbId":503,"imdb_id":"tt1000003","imdbRating":7.3}
        ]}""")
        val items = response.metas.map { it.toCatalogueMediaItem("custom") }
        assertEquals(3, items.size)
        assertNull(items[0].tmdbId)
        assertNull(items[0].imdbId)
        assertNull(items[0].ratings)
        assertNull(items[1].tmdbId)
        assertEquals("tt1000002", items[1].imdbId)
        assertEquals(503, items[2].tmdbId)
        assertEquals(7.3f, items[2].ratings?.imdbScore)
    }

    @Test fun configuredAioProviderStructuredCreditsAndImdbIdentityAreRetained() {
        val payload = """{"id":"tmdb:106379","type":"series","name":"Fallout","imdb_id":"tt12637874","app_extras":{"cast":[{"name":"Ella Purnell","character":"Lucy MacLean","photo":"https://image.tmdb.org/ella.jpg"},{"name":"Aaron Moten","character":"Maximus"}]},"cast":["Ella Purnell","Walton Goggins"]}"""
        val value = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromString<StremioMeta>(payload).toMediaItem()
        assertEquals("tt12637874", value.imdbId)
        assertEquals(listOf("Ella Purnell", "Aaron Moten", "Walton Goggins"), value.cast.map { it.name })
        assertEquals("Lucy MacLean", value.cast.first().character)
        assertEquals("https://image.tmdb.org/ella.jpg", value.cast.first().profileUrl)
        assertEquals(3, value.cast.map { it.id }.distinct().size)
    }
    @Test fun extensionCreditsAreRetainedWithoutInventingTmdbPeople() {
        val value = StremioMeta(id = "tt12637874", type = "series", name = "Fallout",
            description = "A synopsis", logo = "logo.png", runtime = "65 min",
            cast = listOf(" Ella Purnell ", "Aaron Moten", "Walton Goggins", "Ella Purnell", " ")).toMediaItem()
        assertEquals(listOf("Ella Purnell", "Aaron Moten", "Walton Goggins"), value.cast.map { it.name })
        assertTrue(value.cast.all { it.id < 0 }); assertEquals(3, value.cast.map { it.id }.distinct().size)
        assertEquals("A synopsis", value.overview); assertEquals("logo.png", value.logoUrl); assertEquals(65, value.runtime)
    }
}
