package com.torve.data.replays

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.Clock
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.*

/** Only league and calendar day go to ESPN. Never request the current poll
 * for a replay. Discard all schedule fields except the two IDs and their ranks. */
internal class ReplayCollegeRanks(private val request: suspend (String) -> String) {
    private data class Day(val expires: Long, val ranks: Map<Set<String>, Map<String, Int>>)
    private val days = linkedMapOf<String, Day>()
    private val lock = Mutex()
    private val supplied = Regex("""(?i)^(?:#|no\.?\s*|\[|\()\s*\d""")
    private val women = Regex("""(?i)\b(?:women|ncaaw|wbb)\b""")

    suspend fun title(event: ReplayEvent, game: String?): String = withContext(Dispatchers.Default) {
        val title = ReplayPresentation.title(event, game)
        val sport = when (ReplayPresentation.competition(event)) {
            "NCAA Football" -> "football/college-football"
            "NCAA Basketball" -> if (women.containsMatchIn(event.title + " " + event.competition))
                "basketball/womens-college-basketball" else "basketball/mens-college-basketball"
            else -> return@withContext title
        }
        val names = title.split(" vs ")
        if (names.size != 2 || names.any { supplied.containsMatchIn(it) }) return@withContext title
        val ids = ReplayPresentation.badges(event, game).map { it.substringAfterLast('/').removeSuffix(".png") }
        if (ids.size != 2 || ids.any { id -> id.isBlank() || !id.all(Char::isDigit) }) return@withContext title
        val date = runCatching { LocalDate.parse(event.date) }.getOrNull() ?: return@withContext title
        val group = if (sport.startsWith("football/")) 80 else 50
        val url = "https://site.api.espn.com/apis/site/v2/sports/$sport/scoreboard?dates=" +
            date.toString().replace("-", "") + "&limit=500&groups=$group"
        val day = lock.withLock {
            val now = Clock.System.now().toEpochMilliseconds()
            days[url]?.takeIf { it.expires > now } ?: run {
                val ranks = try {
                    withTimeoutOrNull(4500) { parse(request(url)) }.orEmpty()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyMap()
                }
                if (days.size >= 24) days.remove(days.keys.first())
                Day(now + if (ranks.isEmpty()) 90_000L else 6 * 3600_000L, ranks).also { days[url] = it }
            }
        }
        val ranks = day.ranks[ids.toSet()] ?: return@withContext title
        names.mapIndexed { i, name -> ranks[ids[i]]?.let { "#$it $name" } ?: name }.joinToString(" vs ")
    }

    private fun parse(json: String): Map<Set<String>, Map<String, Int>> {
        val events = Json.parseToJsonElement(json).jsonObject["events"] as? JsonArray ?: return emptyMap()
        val rows = events.mapNotNull { event ->
            val match = (event.jsonObject["competitions"] as? JsonArray)?.singleOrNull() ?: return@mapNotNull null
            val teams = match.jsonObject["competitors"] as? JsonArray ?: return@mapNotNull null
            if (teams.size != 2) return@mapNotNull null
            val ranks = teams.associate { team ->
                val id = team.jsonObject["team"]?.jsonObject?.get("id")?.jsonPrimitive?.content ?: return@mapNotNull null
                val rank = (team.jsonObject["curatedRank"] as? JsonObject)?.get("current")?.jsonPrimitive?.intOrNull
                id to (rank ?: 0)
            }
            if (ranks.size == 2) ranks else null
        }
        return rows.groupBy { it.keys }.mapValues { (_, matches) ->
            matches.singleOrNull().orEmpty().filterValues { it in 1..25 }
        }
    }
}
