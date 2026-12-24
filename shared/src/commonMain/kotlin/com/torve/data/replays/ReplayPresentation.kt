package com.torve.data.replays

/** Use the original game string for identity and source resolution. Only display labels are shortened. */
data class ReplayGame(val name: String?, val label: String, val mediaId: String,
                      val options: List<ReplaySourceOption>, val badges: List<String>)

object ReplayPresentation {
    private val date = Regex("""(?i)\b(?:January|February|March|April|May|June|July|August|September|October|November|December)\s+\d{1,2},?\s+20\d{2}\b|\b20\d{2}-\d{2}-\d{2}\b""")
    private val score = Regex("""(?<![\d-])\d{1,3}\s*[-–—:：−]\s*\d{1,3}(?![\d-])""")
    private val outcome = Regex("""(?i)\b(?:def\.?|defeats?|defeated|beats?|beaten|wins?|winner|won|loses?|loss|lost|draw|drawn|tie|tied|victor(?:y|ious)|outlasts?|thrash(?:es)?|stuns?|edges?|crush(?:es)?|routs?|tops?|upsets?|eliminates?|claims?|clinches?|champions?!|crowned|advances?|qualifies?|knocks?|knockout|t?ko|submits?|submission|decision|stoppage|overtime|penalties|pens|shootout|aet|ot|walkoff|results?|score|comeback|finish|highlights?|spoilers?|sieg\w*|gewinn\w*|gewinnt|besiegt|schlägt|verliert|gana|ganó|vence|victoria|derrota|victoire|bat|gagne|vittoria|vince|vitoria|vitória|venceu|kazandı)\b|🏆|🥇|✅""")
    private val match = Regex("""(?i)\s+(?:vs?\.?|versus|@)\s+""")
    private val knownSports = setOf("American football","Basketball","Football","Baseball","Hockey","MMA","Boxing","Motorsport")
    private val collegeBasketball = Regex("""(?i)\b(?:NCAA[BMW]|NCAA(?: Division I)? (?:men['’]s |women['’]s )?basketball|college basketball)\b""")
    private val euroLeague = Regex("""(?i)\beuro[ -]?league\b""")
    private val leagues = listOf("NBA","UFC","NFL","WNBA","NHL","MLB","Premier League","Champions League","Bundesliga","La Liga","Serie A","EuroLeague","MotoGP","NASCAR","Boxing")
        .map { it to Regex("""(?i)\b$it\b""") }
    private val metadata = Regex("""(?i)\b(?:\d{3,4}p|[48]K|HD|UHD|FHD|HDR|F1TV|Sky Sports|ESPN|DAZN|TNT Sports|English|German|Deutsch|Spanish|French|Italian|Portuguese|Turkish|Main card|Prelims|Full race|Full game|Full match)\b""")
    private val separators = Regex("""\s+(?:[-–—|·])\s+""")
    private val replay = Regex("""(?i)\b(?:full[ -]+(?:game|match|race|event)\s+)?replays?\b""")
    private val race = Regex("""(?i)^(?:race\s*[-–—:]\s*)?(?:F1|Formula 1)\s+(?:20\d\d\s*[-–—:]\s*)""")
    private val formula = Regex("""(?i)\b(?:F1|Formula[ -]?1)\b""")
    private val f2 = Regex("""(?i)\b(?:F2|Formula[ -]?2)\b""")
    private val combatEvent = Regex("""(?i)\b(ONE Fight Night|ONE Friday Fights|BKFC|UFC)\s*#?\s*(\d{1,3})\b""")
    private val extraSeries = listOf("ONE Fight Night", "ONE Friday Fights", "BKFC", "WWE", "AEW", "NXT",
        "GLORY Kickboxing", "RIZIN", "KSW", "PFL", "World Darts Championship", "Snooker", "Darts", "Cricket", "Rugby", "Tennis")
        .map { it to Regex("""(?i)\b$it\b""") }
    private val spaces = Regex("""[-_]+""")
    private fun identityText(event: ReplayEvent): String =
        (event.title + " " + event.competition).replace(spaces, " ")
    private fun slug(event: ReplayEvent) = event.pageUrl.substringBefore('?').substringBefore('#')
        .trimEnd('/').substringAfterLast('/').replace(spaces, " ")

    private val glory = Regex("""(?i)\bglory\b""")
    private val gloryId = Regex("""(?i)\bglory(?: kickboxing)?\s*[:#]?\s*(?:(collision|rivals)\s*#?\s*)?([1-9]\d{0,2})\b""")
    private val week = Regex("""(?i)\bweek\s*#?\s*(1[0-8]|[1-9])\b""")
    private val redzone = Regex("""(?i)\bred\s*zone\b""")
    private fun gloryPage(event: ReplayEvent): Boolean {
        val text = identityText(event)
        if (!glory.containsMatchIn(text) && !glory.containsMatchIn(slug(event))) return false
        // Don't confuse clubs such as Perth Glory with a kickboxing event.
        return event.sport !in setOf("Football", "Basketball", "American football", "Hockey", "Baseball") &&
            !text.contains("Perth Glory", true)
    }

    fun eventNumber(event: ReplayEvent): String {
        if (gloryPage(event)) {
            val result = gloryId.find(identityText(event)) ?: gloryId.find(slug(event))
            if (result != null) {
                val series = when (result.groupValues[1].lowercase()) {
                    "collision" -> "GLORY Collision"
                    "rivals" -> "GLORY Rivals"
                    else -> "GLORY"
                }
                return "$series " + result.groupValues[2]
            }
            // Official event calendar. Require the promotion and date together.
            if (event.date == "2026-12-12" && !identityText(event).contains("rivals", true)) return "GLORY Collision 10"
            return ""
        }
        val match = combatEvent.find(identityText(event)) ?: combatEvent.find(slug(event)) ?: return ""
        val series = (listOf("UFC") + extraSeries.map { it.first }).firstOrNull {
            it.equals(match.groupValues[1], true)
        } ?: return ""
        return series + " " + match.groupValues[2]
    }

    private val racingSeries = setOf("Formula 1", "Formula 2", "MotoGP")
    private val featureRace = Regex("""\bfeature race\b""")
    private val collegeFootball = Regex("""(?i)\b(?:ncaa(?:f|[ -](?:division i )?football)|cfb|college football|fbs|fcs)\b""")
    private val proFootball = Regex("""(?i)\b(?:NFL|Super Bowl)\b""")
    private val footballPrefix = Regex("""(?i)^(?:NFL|NCAA(?:F| Football)?|College Football|CFB|Football)\s*[:|–-]?\s+""")

    // Existing catalogues can still be tagged "Football". Don't assume that means
    // soccer when the page names a gridiron competition or two known schools.
    private fun gridiron(event: ReplayEvent, text: String): String? {
        if (proFootball.containsMatchIn(text)) return "NFL"
        if (collegeFootball.containsMatchIn(text)) return "NCAA Football"
        if (!text.contains("football", true) && event.sport !in setOf("Football", "American football")) return null
        if (text.contains("soccer", true) || text.contains("basketball", true)) return null
        for (part in event.title.replace(date, "").split(separators)) {
            val teams = matchup(part.replace(replay, "").trim(' ', '-', '–', '—', ':').replace(footballPrefix, ""))
            if (teams.isEmpty()) continue
            for (league in listOf("NCAA Football", "NFL")) {
                if (ReplayClubs.pair("American football", league, teams).size == 2) return league
            }
        }
        return null
    }

    fun sport(event: ReplayEvent): String {
        val text = event.competition + " " + event.title
        if (gridiron(event, text) != null) return "American football"
        if (gloryPage(event)) return "Kickboxing"
        return WebReplayParser.sport(text).takeUnless { it == "Other" }
            ?: WebReplayParser.sport(eventNumber(event)).takeUnless { it == "Other" }
            ?: event.sport.takeIf { it in knownSports }.orEmpty()
    }

    // A provider thumbnail can be a scoreboard or a podium. Only use bundled, pre-event art.
    fun art(event: ReplayEvent): String = when (sport(event)) {
        "American football" -> "gridiron"
        "Football" -> "soccer"
        "MMA" -> "mma"
        "Boxing", "Kickboxing" -> "boxing"
        "Basketball" -> "court"
        "Motorsport" -> if (competition(event) in racingSeries) "circuit" else "arena"
        else -> "arena"
    }

    fun competition(event: ReplayEvent): String {
        val text = event.competition + " " + event.title
        gridiron(event, text)?.let { return it }
        if (gloryPage(event)) return "GLORY Kickboxing"
        if (collegeBasketball.containsMatchIn(text) ||
            (event.sport == "Basketball" && Regex("""(?i)\bNCAA\b""").containsMatchIn(text))) return "NCAA Basketball"
        if (euroLeague.containsMatchIn(text)) return "EuroLeague"
        val identity = identityText(event)
        if (f2.containsMatchIn(identity)) return "Formula 2"
        if (formula.containsMatchIn(identity)) return "Formula 1"
        return extraSeries.firstOrNull { it.second.containsMatchIn(identity) }?.first
            ?: leagues.firstOrNull { it.second.containsMatchIn(text) }?.first
            ?: eventNumber(event).substringBeforeLast(" ").ifBlank { sport(event) }.ifBlank {
                val path = slug(event)
                (extraSeries + leagues).firstOrNull { it.second.containsMatchIn(path) }?.first.orEmpty()
            }
    }

    fun matchup(value: String): String {
        val raw = value.replace(Regex("""\s+"""), " ").trim()
        if (score.containsMatchIn(raw) || "://" in raw) return ""
        // Vitoria-Gasteiz is a city as well as a result word. Only permit the
        // exception when *both* sides resolve to distinct EuroLeague clubs.
        if (outcome.containsMatchIn(raw)) {
            val sides = match.split(raw)
            if (sides.size != 2 || ReplayClubs.pair("Basketball", "EuroLeague", sides.joinToString(" vs ")).size != 2) return ""
        }
        val parts = match.split(raw)
        if (parts.size == 2) {
            val names = parts.map { it.trim().trimEnd('!', '.', ' ') }
            if (names.all { it.length in 1..70 && it.any(Char::isLetter) && !it.any { c -> c in "()[]<>|=" } &&
                        !Regex("""(?:^|\s)\d{1,3}$""").containsMatchIn(it) }) return names.joinToString(" vs ")
        }
        return ""
    }

    // Whitelist the session, never echo a provider headline or URL.
    private val practiceNumber = Regex("""\b(?:free\s*practice|practice|fp|training)\s*(?:no\s*)?([123])\b""")
    private val numberedPractice = Regex("""\b([123])(?:st|nd|rd)?\s+(?:free\s+)?practice\b""")
    private val sprintQualifying = Regex("""\b(?:sprint\s*(?:qualifying|quali|shootout|qualification)|sq[123]?|qualifying for (?:the )?sprint)\b""")
    private val sprint = Regex("""\b(?:sprint|tissot sprint)\b""")
    private val qualifying = Regex("""\b(?:qualifying|qualifications?|quali|qualifikation|quali(?:fying)? session)\b""")
    private val practice = Regex("""\b(?:practice|training)\b""")
    private val mainRace = Regex("""\b(?:race|rennen)\b""")
    private val breaks = Regex("""[^\p{L}0-9]+""")
    internal fun sessionLabel(raw: String): String? {
        val text = raw.lowercase().replace(breaks, " ")
        val number = (practiceNumber.find(text) ?: numberedPractice.find(text))?.groupValues?.get(1)
        return when {
            number != null -> "Practice $number"
            sprintQualifying.containsMatchIn(text) -> "Sprint qualifying"
            sprint.containsMatchIn(text) -> "Sprint"
            featureRace.containsMatchIn(text) -> "Feature race"
            qualifying.containsMatchIn(text) -> "Qualifying"
            practice.containsMatchIn(text) -> "Practice"
            mainRace.containsMatchIn(text) && !text.contains("pre race") && !text.contains("post race") -> "Race"
            else -> null
        }
    }

    fun raceSession(event: ReplayEvent, game: String?): String? {
        if (competition(event) !in racingSeries) return null
        return game?.let(::sessionLabel) ?: sessionLabel(event.title)
            ?: sessionLabel(event.pageUrl.substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/'))
    }

    fun title(event: ReplayEvent, game: String?): String {
        val key = competition(event)
        if (game != null && key in racingSeries) sessionLabel(game)?.let { return it }
        val raw = game?.takeIf { it.isNotBlank() } ?: event.title
        val safe = raw.replace(date, "").trim().replace(race, "").split(separators)
            .map { it.replace(replay, "").trim(' ', '-', '–', '—', '|', '·') }
            .filter { it.isNotBlank() && !it.equals(key, true) && !it.equals(event.competition, true) }
        val number = if (game == null) eventNumber(event) else ""
        val fallback = number.ifBlank { key }.ifBlank {
            // Never show a raw site headline. A dated replay is still distinguishable
            // when the publisher has not supplied a safe matchup or competition.
            val heading = listOf("Main Card", "Prelims", "Quarterfinal", "Semifinal", "Grand Final", "Final",
                "Fight Night", "Qualifying", "Sprint Race", "Feature Race", "Practice")
                .firstOrNull { Regex("""(?i)\b$it\b""").containsMatchIn(identityText(event)) }
            heading ?: "Event details unavailable"
        }
        for (part in safe) {
            // A result can be the separator, or be appended to an existing matchup.
            val noSuffix = part.replace(Regex("""(?i)\s*[(\[][^)\]]*[)\]]\s*$"""), "")
                .replace(Regex("""(?i)\s+(?:via|by)\s+.*$"""), "")
            val stripped = noSuffix.replace(score, if (match.containsMatchIn(noSuffix)) " " else " vs ")
                .trim(' ', '-', '–', '—', ':')
            val names = stripped.replace(Regex("""(?i)^(?:NFL|NBA|NHL|MLB|WNBA|NCAA(?:[BMWF]| Basketball| Football)?|College Basketball|College Football|CFB|(?:Turkish Airlines )?Euro[ -]?League(?: Basketball)?|GLORY(?: Kickboxing)?(?: Collision| Rivals)?\s*#?\d*|UFC\s*\d*|Premier League|Boxing)\s*[:|–-]?\s+"""), "")
            matchup(names).takeIf { it.isNotEmpty() }?.let { return it }
        }
        if (game == null && key == "NFL") {
            val text = identityText(event) + " " + slug(event)
            val group = if (redzone.containsMatchIn(text)) "NFL RedZone" else "NFL"
            val number = week.find(text)?.groupValues?.get(1)
            if (number != null) return "$group · Week $number"
            if (group != key) return group
        }
        if (game == null && key in racingSeries) {
            val session = raceSession(event, null)
            if (session != null && safe.none { it.endsWith("Grand Prix", true) }) return session
        }
        // Never repeat unrecognised headlines, even when the provider supplies no separate title.
        val sessions = Regex("""(?i)^(?:game|practice|qualifying|session|part|fight|race|round|week|ufc|match|day|heat)\s*#?\d{1,4}$|^(?:main card|prelims|preliminary card|qualifying|sprint|race|full game|full match|fight night|main event|free practice|first half|second half)$""")
        return safe.firstOrNull { sessions.matches(it) || (it.endsWith("Grand Prix", true) &&
            it.length <= 60 && it.all { c -> c.isLetter() || c in " '-" } && !outcome.containsMatchIn(it)) } ?: fallback
    }

    fun mediaId(event: ReplayEvent, game: String?): String = event.id +
        (game?.trim()?.takeIf(String::isNotEmpty)?.let { ":" + WebReplayUrls.identity(it) } ?: "")

    fun games(event: ReplayEvent, options: List<ReplaySourceOption>): List<ReplayGame> =
        options.distinctBy { it.id to it.gameTitle }.groupBy { it.gameTitle }.map { (name, sources) ->
            val label = title(event, name)
            val badges = badges(event, name)
            ReplayGame(name, label, mediaId(event, name), sources, badges)
        }

    fun badges(event: ReplayEvent, game: String?): List<String> =
        competition(event).let { league ->
            val kind = if (league == "NCAA Basketball" || league == "EuroLeague") "Basketball" else sport(event)
            ReplayClubs.pair(kind, league, title(event, game))
        }
    fun crestColor(url: String) = ReplayClubs.rgb(url)

    fun recordings(event: ReplayEvent, events: List<ReplayEvent>): List<ReplayEvent> {
        val key = competition(event)
        if (key.isBlank()) return emptyList()
        return events.filter { it.id != event.id && competition(it).equals(key, true) }.distinctBy { it.id }
    }

    fun host(option: ReplaySourceOption) = ReplaySourceLabels.host(option).takeIf {
        it in setOf("OK.ru", "Dailymotion", "Filemoon", "Vidara", "Direct video")
    } ?: "Video host"
    fun info(option: ReplaySourceOption): String = metadata.findAll(option.title).map { it.value }
        .distinct().take(4).joinToString(" ")
    fun clock(ms: Long): String {
        val sec = ms.coerceAtLeast(0) / 1000
        val hours = sec / 3600
        val minutes = (sec / 60 % 60).toString()
        return (if (hours > 0) "$hours:" + minutes.padStart(2, '0') else minutes) + ":" + (sec % 60).toString().padStart(2, '0')
    }
}
