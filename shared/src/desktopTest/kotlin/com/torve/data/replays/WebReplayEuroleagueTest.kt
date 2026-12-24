package com.torve.data.replays

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class WebReplayEuroleagueTest {
    @Test fun mixedVsAndVHeadingsKeepEachNovember12SourceWithItsGame() = runBlocking {
        checkSources("12", listOf(
            "Real Madrid vs Crvena Zvezda Belgrade" to "nba-games-on-tv-today-saturday-february-8-2025",
            "Olimpia Milan v Zalgiris Kaunas" to "nba-games-on-tv-today-thursday-february-6-2025",
            "Valencia Basket v FC Bayern Munich" to "nba-games-on-tv-today-sunday-february-2-2025",
            "Maccabi Tel Aviv v Hapoel Tel Aviv" to "nba-games-on-tv-today-friday-january-31-2025",
            "Olympiacos Piraeus v Dubai Basketball" to "nba-games-on-tv-today-wednesday-february-5-2025"
        ))
    }

    @Test fun plainVHeadingsSupplyEveryNovember13GameTitle() = runBlocking {
        checkSources("13", listOf(
            "ASVEL Villeurbanne v Besiktas Istanbul" to "nba-games-on-tv-today-tuesday-march-11-2025",
            "Panathinaikos Athens v FC Barcelona" to "nba-games-on-tv-today-friday-march-7-2025",
            "Anadolu Istanbul v Virtus Bologna" to "nba-games-on-tv-today-wednesday-march-12-2025"
        ))
    }

    private suspend fun checkSources(day: String, expected: List<Pair<String, String>>) {
        val pageUrl = "https://basketball-video.com/euroleague-basketball-full-game-replays-november-$day-2026"
        val html = checkNotNull(javaClass.getResource("/replays/euroleague-2026-11-$day.html")).readText()
        val requested = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            requested += request.url.toString()
            assertEquals(pageUrl, request.url.toString())
            respond(html)
        })
        val repository = WebReplayRepository(client)
        try {
            val event = ReplayEvent("euroleague-$day", "site", "EuroLeague Basketball - Full Game Replays - November $day, 2026", pageUrl)
            val sources = repository.sources(event)
            // Intermediate host slugs refer to older dates. The page heading
            // beside each link supplies the game identity, never the URL slug.
            assertEquals(expected.map { (game, path) -> game to "https://nbaontv.com/$path" },
                sources.map { it.gameTitle to it.url })
            assertEquals(listOf(pageUrl), requested)
            assertEquals(expected.size, sources.map { it.id }.distinct().size)
            assertTrue(sources.all { it.referrer == pageUrl })
            assertEquals(List(expected.size) { "Source 1 · nbaontv.com" },
                sources.map { ReplaySourceLabels.title(it, sources) })
        } finally {
            repository.close()
            client.close()
        }
    }
}
