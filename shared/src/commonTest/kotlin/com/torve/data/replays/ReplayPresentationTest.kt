package com.torve.data.replays

import kotlin.test.*

class ReplayPresentationTest {
    private val page = ReplayEvent("web-replay:a", "site", "NBA replays", "https://example.org",
        sport = "Basketball", date = "2026-12-21")
    private fun source(id: String, game: String?) = ReplaySourceOption(id, "F1TV 1080p - OK", "https://ok.ru/$id", page.pageUrl, game)

    @Test fun nflWeeksAndKickboxingAreSpecificAndSpoilerFree() {
        val nfl = page.copy(title = "NFL Week 13 collection", sport = "American football")
        assertEquals("NFL · Week 13", ReplayPresentation.title(nfl, null))
        assertEquals("NFL RedZone · Week 15", ReplayPresentation.title(nfl.copy(title = "NFL RedZone 2026 - Week 15 - Full Show Replay"), null))
        val game = nfl.copy(title = "New England Patriots vs. Kansas City Chiefs - Full Game Replay - NFL Week 15 - December 21, 2026")
        assertEquals(2, ReplayPresentation.badges(game, null).size)
        val fight = page.copy(title = "Glory", sport = "Other", date = "2026-12-12")
        assertEquals("GLORY Collision 10", ReplayPresentation.title(fight, null))
        assertEquals("boxing", ReplayPresentation.art(fight))
        assertEquals(2, ReplayVisuals.fight(fight, null)?.pictures?.count { it.isNotBlank() })
        assertNull(ReplayVisuals.fight(fight.copy(title = "GLORY Collision 10 prelims"), null))
        assertEquals("GLORY 109", ReplayPresentation.title(fight.copy(title = "Glory 109 - Results"), null))
        assertEquals("GLORY Kickboxing", ReplayPresentation.title(fight.copy(date = ""), null))
        assertNull(ReplayVisuals.fight(fight.copy(title = "Sports Replays"), null))
        assertEquals("Football", ReplayPresentation.sport(fight.copy(title = "Perth Glory vs Sydney FC", sport = "Football")))
    }

    @Test fun gridironAndSoccerAreDifferentEvenWithACachedFootballLabel() {
        for (title in listOf("Western Michigan Broncos vs Texas State Bobcats", "Texas Tech Red Raiders vs Miami Hurricanes",
            "Boise State Broncos vs Texas Longhorns", "Iowa Hawkeyes vs Tennessee Volunteers",
            "Indiana Hoosiers vs BYU Cougars", "Cincinnati Bearcats vs Alabama Crimson Tide", "UConn Huskies vs Florida Atlantic Owls")) {
            val football = page.copy(title = "$title – Full Game Replay – December 19, 2026", sport = "Football")
            assertEquals("gridiron", ReplayPresentation.art(football), title)
            assertEquals("NCAA Football", ReplayPresentation.competition(football), title)
            assertEquals(2, ReplayPresentation.badges(football, null).size, title)
        }
        assertEquals("soccer", ReplayPresentation.art(page.copy(sport = "Football", title = "Arsenal vs Liverpool")))
        assertEquals("American football", WebReplayParser.sport("College Football"))
        assertEquals("gridiron", ReplayPresentation.art(page.copy(sport = "Football", title = "Kansas City Chiefs vs Buffalo Bills")))
    }

    @Test fun decemberEuroLeagueMatchupsKeepBothTeamsWithoutExposingResults() {
        val euro = page.copy(title = "EuroLeague Basketball")
        for (label in listOf("Anadolu Istanbul vs Olimpia Milan", "Crvena Zvezda Belgrade vs Besiktas Istanbul",
            "Baskonia Vitoria vs Paris Basketball", "Baskonia Vitoria-Gasteiz vs Paris Basketball",
            "Olympiacos Piraeus vs Partizan Belgrade", "FC Bayern Munich vs Panathinaikos Athens", "FC Barcelona vs Virtus Bologna")) {
            assertEquals(label, ReplayPresentation.title(euro, label))
            assertEquals(2, ReplayPresentation.badges(euro, label).size, label)
        }
        assertEquals("", ReplayPresentation.matchup("Baskonia Vitoria vs Paris Basketball wins"))
        assertEquals("", ReplayPresentation.matchup("Baskonia Vitoria vs Paris Basketball 92-85"))
    }

    @Test fun rankedCollegeGamesResolveBothSidesWithoutChangingTheName() {
        val event = page.copy(title = "NCAA Basketball Replays")
        val matchup = "#6 Duke Blue Devils vs #16 Texas Tech Red Raiders"
        assertEquals(matchup, ReplayPresentation.title(event, matchup))
        assertEquals(2, ReplayPresentation.badges(event, matchup).size)
        assertEquals(2, ReplayPresentation.badges(event, "Prairie View A&M Panthers vs #2 Texas Longhorns").size)
        assertEquals(2, ReplayPresentation.badges(event, "Northern Illinois Huskies vs #11 Arizona Wildcats").size)
        assertTrue(ReplayPresentation.badges(event, "#6 Duke vs #7 Duke Blue Devils").isEmpty())
    }

    @Test fun basketballCrestsStayInTheirCompetition() {
        val college = page.copy(title = "NCAA Basketball Replays")
        val euro = page.copy(title = "EuroLeague Basketball")
        assertEquals(2, ReplayPresentation.badges(college, "Duke Blue Devils vs North Carolina Tar Heels").size)
        assertEquals(2, ReplayPresentation.badges(college, "Kansas vs Kentucky").size)
        assertEquals(2, ReplayPresentation.badges(euro, "Fenerbahçe vs Žalgiris Kaunas").size)
        assertEquals(2, ReplayPresentation.badges(euro, "Real Madrid vs Barcelona").size)
        assertTrue(ReplayPresentation.badges(college, "Real Madrid vs Barcelona").isEmpty())
        assertTrue(ReplayPresentation.badges(euro, "Monaco vs AS Monaco").isEmpty())
        assertTrue(ReplayPresentation.badges(euro, null).isEmpty())
    }

    @Test fun neutralImagesAndNoResultHeadlines() {
        val mma = page.copy(title = "UFC 300 — Main card", sport = "Other")
        assertEquals("mma", ReplayPresentation.art(mma))
        assertEquals("gridiron", ReplayPresentation.art(page.copy(title = "NFL Week 2")))
        assertEquals("soccer", ReplayPresentation.art(page.copy(title = "Premier League")))
        assertEquals("boxing", ReplayPresentation.art(page.copy(title = "Boxing")))
        assertEquals("City vs United", ReplayPresentation.title(page,"City 3:1 United"))
        assertEquals("Arsenal vs Liverpool", ReplayPresentation.title(page,"Arsenal vs Liverpool — Full match replay — Winner announced"))
        assertEquals("NBA", ReplayPresentation.title(page,"The Nuggets win 104–86!"))
        assertEquals("UFC", ReplayPresentation.title(mma,"A defeats B by knockout"))
        assertEquals("NBA", ReplayPresentation.title(page,"unknown breaking news"))
        assertEquals("",ReplayPresentation.matchup("A vs B wins by KO"))
        assertEquals("", ReplayPresentation.matchup("Arsenal vs Liverpool 4–2"))
        assertEquals("Arsenal vs Liverpool", ReplayPresentation.title(page,"Arsenal vs Liverpool 4–2"))
        assertEquals("Arsenal vs Liverpool", ReplayPresentation.title(page,"Arsenal vs Liverpool (4:2)"))
        assertEquals("English 1080p", ReplayPresentation.info(source("a", null).copy(title = "English 1080p · win 3-2")))
        assertNull(ReplayDownloads.plan("owner",page.copy(artwork = "https://example.org/result.jpg"),source("a",null)).posterUrl)
    }

    @Test fun crestsRequireTwoDistinctKnownTeamsFromTheRightSport() {
        val football = page.copy(title = "NFL: Buffalo Bills vs Kansas City Chiefs", sport = "Other")
        val crests = ReplayPresentation.badges(football, null)
        assertEquals(listOf("buf.png","kc.png"),crests.map { it.substringAfterLast('/') })
        val soccer = page.copy(competition = "Premier League", title = "Manchester City vs Manchester United")
        assertEquals(listOf("382.png","360.png"),ReplayPresentation.badges(soccer, null).map { it.substringAfterLast('/') })
        assertTrue(ReplayPresentation.badges(football, "Bills vs Buffalo Bills").isEmpty())
        assertTrue(ReplayPresentation.badges(football, "Bills vs Unknown").isEmpty())
        assertTrue(ReplayPresentation.badges(football, "Lakers vs Nuggets").isEmpty())
        assertTrue(ReplayPresentation.badges(page.copy(title = "UFC",sport = "MMA"), "Adams vs Jones").isEmpty())
    }

    @Test fun oneGamePerMatchupEvenWithInterleavedHosts() {
        val a = source("a", "Lakers vs Nuggets")
        val b = source("b", "Bulls vs Heat")
        val c = source("c", a.gameTitle)
        val games = ReplayPresentation.games(page, listOf(a,b,c,c))
        assertEquals(2, games.size)
        assertEquals(listOf(a,c), games[0].options)
        assertEquals(2, games[0].badges.size)
        assertEquals(ReplayDownloads.plan("owner",page,c).mediaId, games[0].mediaId)
        assertNotEquals(games[0].mediaId, games[1].mediaId)
        assertNotEquals(page.id, games[0].mediaId)
        assertEquals(page.id, ReplayPresentation.mediaId(page, null))
        assertEquals("F1TV 1080p", ReplayPresentation.info(a))
        assertEquals("OK.ru", ReplayPresentation.host(a))
    }

    @Test fun titleWithoutDuplicateSessionAndDate() {
        val event = page.copy(title = "RACE – F1 2026 – United States Grand Prix – Full Race Replay – October 25, 2026 – Formula 1",
            competition = "Formula 1 2026", date = "2026-10-25")
        assertEquals("United States Grand Prix", ReplayPresentation.title(event,null))
        assertEquals("Formula 1",ReplayPresentation.competition(event))
        assertEquals("Lakers vs Nuggets",ReplayPresentation.title(page,"Lakers 113-90 Nuggets"))
        assertEquals("Practice 2",ReplayPresentation.title(event,"Practice 2"))
        assertEquals("38:12",ReplayPresentation.clock(2292000))
        assertEquals("1:00:12",ReplayPresentation.clock(3612000))
        val next = event.copy(id="web-replay:b", title="Japan")
        assertEquals(listOf(next), ReplayPresentation.recordings(event,listOf(page,event,next,next)))
    }

    @Test fun otherPromotionsAndFeatureRacesUseTheirOwnArt() {
        for ((title, names) in listOf(
            "ONE Fight Night 50" to listOf("Ricardo Bravo", "Bampara Kouyate"),
            "BKFC 97: Henry vs Collard" to listOf("Bryce Henry", "Clay Collard"),
            "UFC 335: Oliveira vs Lopes" to listOf("Charles Oliveira", "Diego Lopes"),
            "Tim Tszyu vs Erislandy Lara" to listOf("Tim Tszyu", "Erislandy Lara")
        )) {
            val item = page.copy(title = title, sport = if ("Tszyu" in title) "Boxing" else "Other")
            val fight = assertNotNull(ReplayVisuals.fight(item, null))
            assertEquals(names, fight.names)
            assertTrue(fight.pictures.all { it.startsWith("https://") })
        }
        val untitled = page.copy(title = "Sports Replays", sport = "Other", pageUrl = "https://example.test/one-fight-night-50")
        assertEquals("ONE Fight Night 50", ReplayPresentation.title(untitled, null))
        assertEquals("Event details unavailable", ReplayPresentation.title(untitled.copy(pageUrl = page.pageUrl), null))
        val f2 = page.copy(title = "Formula 2 Monza - Feature Race", sport = "Other")
        assertEquals("Formula 2", ReplayPresentation.competition(f2))
        assertEquals("circuit", ReplayPresentation.art(f2))
        assertEquals("Feature race", ReplayPresentation.raceSession(f2, null))
        assertEquals("Monza", ReplayVisuals.circuit(f2)?.name)
        assertEquals("Motorsport", WebReplayParser.sport("F2 Sprint Race"))
    }

    @Test fun ranksUseBothTeamIdsAndTheGameDate() = kotlinx.coroutines.test.runTest {
        val calls = mutableListOf<String>()
        val ranks = ReplayCollegeRanks { address ->
            calls += address
            """{"events":[{"competitions":[{"competitors":[
               {"team":{"id":"349"},"curatedRank":{"current":99},"score":"61"},
               {"team":{"id":"2426"},"curatedRank":{"current":18},"score":"40"}
            ]}]}]}"""
        }
        val item = page.copy(title="Navy Midshipmen vs Army Black Knights", date="2026-12-12", sport="Football")
        assertEquals("#18 Navy Midshipmen vs Army Black Knights", ranks.title(item, null))
        assertEquals("Army Black Knights vs #18 Navy Midshipmen", ranks.title(item,"Army Black Knights vs Navy Midshipmen"))
        assertEquals("Kennesaw State Owls vs Tulsa Golden Hurricane", ranks.title(item,"Kennesaw State Owls vs Tulsa Golden Hurricane"))
        assertEquals(1, calls.size)
        assertTrue(calls.first().contains("college-football/scoreboard?dates=20261212"))
        val basketball = page.copy(title="NCAA Basketball", sport="Basketball")
        assertEquals("#6 Duke Blue Devils vs Texas Tech Red Raiders", ranks.title(basketball,"#6 Duke Blue Devils vs Texas Tech Red Raiders"))
        assertEquals(1,calls.size)
        ranks.title(basketball, "Duke Blue Devils vs Texas Tech Red Raiders")
        assertTrue(calls.last().contains("mens-college-basketball/scoreboard?dates=20261221"))
    }

    @Test fun raceSessionsStayDistinctWithoutRevealingResults() {
        val event = page.copy(title = "Formula 1 Italian Grand Prix", competition = "Formula 1",
            pageUrl = "https://example.test/f1/monza")
        for ((text, expected) in listOf(
            "FP1" to "Practice 1", "Free Practice 2" to "Practice 2", "3rd Practice" to "Practice 3",
            "Sprint Shootout" to "Sprint qualifying", "Sprint Qualifying" to "Sprint qualifying",
            "Sprint Race" to "Sprint", "Qualifying" to "Qualifying", "Race" to "Race"
        )) {
            assertEquals(expected, ReplayPresentation.raceSession(event.copy(title = "$text - F1 2026 - Italian Grand Prix - Full Race Replay"), null))
        }
        assertEquals(null, ReplayPresentation.raceSession(event, null))
        assertEquals("Practice 3", ReplayPresentation.raceSession(event.copy(pageUrl = "https://example.test/f1-monza-fp3/?result=race"), null))
        val html = "<h2>FP1</h2><video src='/a.mp4'></video><h2>FP2</h2><video src='/b.mp4'></video>"
        val sessions = ReplayPresentation.games(event, WebReplayParser.sources(html, event.pageUrl))
        assertEquals(listOf("Practice 1", "Practice 2"), sessions.map { it.label })
        assertEquals(2, sessions.map { it.mediaId }.distinct().size)
        assertEquals(null, WebReplayParser.sources(html.substringBefore("<h2>FP2"), event.pageUrl).single().gameTitle)
    }
}
