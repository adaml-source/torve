package com.torve.data.channels

import com.torve.presentation.channels.CategoryNameCleaner

// Keep one schedule per XMLTV ID. Every matching playlist variant can point to it.
internal class EpgChannelMatcher(
    private val playlistId: String,
    private val byXmltvId: Map<String, String>,
    private val byNormalizedName: Map<String, String>,
    private val byRegionalId: Map<String, Set<String>> = emptyMap(),
    private val variants: EpgVariants = EpgVariants(),
) {
    data class Source(val id: String, val displayName: String, val iconUrl: String?)

    private enum class Priority { VARIANT_NAME, ALTERNATE_NAME, DISPLAY_NAME, REGIONAL_CASE_FOLD, REGIONAL_ID, EXACT_ID }
    private data class Candidate(val source: Source, val priority: Priority)

    private val candidates = mutableMapOf<String, MutableMap<String, Candidate>>()

    fun scheduleKey(xmltvId: String): String = xmltvSchedulePrefix(playlistId) + xmltvId

    fun register(xmltvId: String, names: List<String>, iconUrl: String?): String? {
        if (xmltvId.isBlank()) return null
        val source = Source(xmltvId, names.firstOrNull() ?: xmltvId, iconUrl)
        val exactKey = byXmltvId[xmltvId]
        if (exactKey != null) offer(exactKey, source, Priority.EXACT_ID)

        var matched = exactKey != null
        val regionalId = xmltvId.lowercase()
        byRegionalId[regionalId]?.forEach { key ->
            // Some merged guides have both CNN.us and cnn.us. Prefer the
            // literal regional ID, independently of feed order.
            offer(key, source, if (xmltvId == regionalId) Priority.REGIONAL_ID else Priority.REGIONAL_CASE_FOLD)
            matched = true
        }
        names.forEachIndexed { index, name ->
            variants.keysForDisplayName(name, xmltvId).forEach { key ->
                offer(key, source, Priority.VARIANT_NAME)
                matched = true
            }
            val key = byNormalizedName[normalizeEpgMatchKey(name)] ?: return@forEachIndexed
            if (!variants.compatibleMarket(key, xmltvId)) return@forEachIndexed
            offer(key, source, if (index == 0) Priority.DISPLAY_NAME else Priority.ALTERNATE_NAME)
            matched = true
        }
        return if (matched) scheduleKey(xmltvId) else null
    }

    fun registerProgrammeId(xmltvId: String): String? {
        val key = byXmltvId[xmltvId] ?: return if (xmltvId.lowercase() in byRegionalId) {
            register(xmltvId, emptyList(), null)
        } else null
        if (candidates[key]?.get(xmltvId)?.priority != Priority.EXACT_ID) {
            offer(key, Source(xmltvId, xmltvId, null), Priority.EXACT_ID)
        }
        return scheduleKey(xmltvId)
    }

    // A merged feed may advertise several IDs for a station. Only rank those
    // with an actual schedule in this import window. Keep ties ambiguous.
    fun matches(schedules: Set<String>? = null): Map<String, Source> = buildMap {
        val contested = mutableSetOf<String>()
        candidates.forEach { (key, options) ->
            val available = options.values.filter { schedules == null || scheduleKey(it.source.id) in schedules }
            val best = available.maxOfOrNull { it.priority }
            val winner = available.singleOrNull { it.priority == best }
            if (winner != null) put(key, winner.source)
            else if (available.isNotEmpty()) contested += key
        }
        // An opaque XMLTV ID may only be set on one of the streams. Share its
        // schedule only within a single station when all resolved IDs agree.
        variants.shareUnambiguousSchedules(this, contested)
    }

    private fun offer(key: String, source: Source, priority: Priority) {
        val options = candidates.getOrPut(key) { mutableMapOf() }
        val existing = options[source.id]
        if (existing == null || priority > existing.priority) options[source.id] = Candidate(source, priority)
    }
}

internal fun xmltvSchedulePrefix(playlistId: String): String = "$playlistId::xmltv::"

// Only remove a recognised provider label at a delimiter. A station can itself
// contain a colon or start with "Joyn" (e.g. Joyn Primetime).
private val providerPrefix = Regex("""^(?:joyn|join)\s*[:|：]\s*(?=\S)""", RegexOption.IGNORE_CASE)
// A provider label can be a short phrase or domain. A bare dash within
// a station name is never a separator.
private val labelledStation = Regex("""^([^:|：]{3,48}?)(?:\s*[:|：]\s*|\s+[–—-]\s+)(\S.*)$""")
private val countryPrefix = Regex("""^([a-zA-Z]{2})\s*[:|]\s*(.+)$""")
// Tokens must be complete trailing annotations. Numbers, +1, regional
// editions and words such as "Living" remain part of the station name.
private val qualitySuffix = Regex(
    """(?:[\s|._–—-]+[\[(]?|[\[(])\s*(?:(?:ultra|full)[\s-]*hd|[uf]?hd|sd|[48]k|raw|""" +
        """(?:360|480|540|576|720|1080|1440|2160|3840|4320)[pi]|(?:[1-9]\d|120)\s*fps|""" +
        """(?:low|high)[\s-]*bit(?:[\s-]*rate)?|hevc|[hx]\.?26[45])\s*[\])]?$""",
)
private val whitespace = Regex("""\s+""")
private val idMarket = Regex("""\.([a-zA-Z]{2})$""")

private data class Station(val market: String?, val name: String) {
    fun regionalId(): String? {
        if (market == null || name.any { it !in 'a'..'z' && it !in '0'..'9' }) return null
        return name + "." + market.lowercase()
    }
}

private fun station(raw: String, market: String? = null): Station {
    // Playlists use both "DE: JOYN: ..." and "JOYN: DE: ...".
    val value = raw.trim().replaceFirst(providerPrefix, "")
    val prefix = countryPrefix.matchEntire(value)
    var name = (prefix?.groupValues?.get(2)?.replaceFirst(providerPrefix, "") ?: value).lowercase()
        .replace('ᴿ', 'r').replace('ᴬ', 'a').replace('ᵂ', 'w')
        .replace('ᴴ', 'h').replace('ᴰ', 'd').replace('ᵁ', 'u').replace('ᶠ', 'f')
        .replace('ˢ', 's').replace('ᴷ', 'k').replace('ᵖ', 'p')
        .replace('⁴', '4').replace('⁸', '8')
        .replace(whitespace, " ")
    while (true) {
        val suffix = qualitySuffix.find(name) ?: break
        val short = name.take(suffix.range.first).trimEnd()
        if (short.isEmpty()) break
        name = short
    }
    // XMLTV display names frequently close spaces ("ZDFinfo" vs "ZDF INFO").
    // Keep punctuation, editions, +1 and numbers. Ties still require an ID.
    return Station(prefix?.groupValues?.get(1)?.uppercase() ?: market, name.replace(" ", ""))
}

/** Match "US: CNN 4K" to "cnn.us", never to a bare CNN in a different market. */
internal fun regionalEpgId(name: String): String? = station(name).regionalId()

/** Built once per playlist import, before processing any XMLTV sources. */
internal class EpgVariants {
    private val groups = mutableMapOf<Station, MutableSet<String>>()
    private val uniqueStation = mutableMapOf<String, Station?>()
    private val stationByKey = mutableMapOf<String, Station?>()
    private val groupMarkets = mutableMapOf<String, String?>()
    private val regional = mutableMapOf<String, MutableSet<String>>()
    private data class Labelled(val key: String, val original: Station, val stripped: Station)
    private val pending = mutableMapOf<Pair<String?, String>, MutableList<Labelled>>()

    // Wait until every channel has been seen. The ordering of an M3U must
    // not determine whether its provider labels can be recognised.
    val regionalIds: Map<String, Set<String>> get() {
        finishLabels()
        return regional
    }

    fun add(key: String, name: String, country: String? = null, group: String? = null, tvgName: String? = null) {
        val market = country?.takeIf { it.isNotBlank() }?.let(CategoryNameCleaner::normalizeCountryCode)
            ?.takeIf { it.length == 2 }
            ?: group?.let {
                if (it !in groupMarkets) groupMarkets[it] = CategoryNameCleaner.clean(it).countryCode
                groupMarkets[it]
            }
        val raw = name.trim()
        val literal = station(raw, market?.uppercase())
        if (literal.name.isBlank()) return
        val local = countryPrefix.matchEntire(raw)?.groupValues?.get(2) ?: raw
        val labelled = labelledStation.matchEntire(local)
        if (labelled != null) {
            val label = labelled.groupValues[1].trim().lowercase()
            val stripped = station(labelled.groupValues[2], literal.market)
            if (literal != stripped && stripped.name.isNotEmpty() &&
                (literal.market == null || literal.market == stripped.market) && label.any { it.isLetter() }) {
                val category = group.orEmpty().trim()
                val groupLabel = countryPrefix.matchEntire(category)?.groupValues?.get(2) ?: category
                val confirmed = groupLabel.trim().equals(label, ignoreCase = true) ||
                    (!tvgName.isNullOrBlank() && station(tvgName, stripped.market) == stripped)
                if (confirmed) {
                    index(key, stripped)
                } else {
                    pending.getOrPut(stripped.market to label) { mutableListOf() }
                        .add(Labelled(key, literal, stripped))
                }
                return
            }
        }
        index(key, literal)
    }

    private fun finishLabels() {
        if (pending.isEmpty()) return
        // Without matching group or tvg-name metadata, require at least two
        // distinct stations independently present in the same market. Never
        // cut a label based on repetition of a single quality variant.
        val known = groups.keys.toSet()
        for (rows in pending.values) {
            val corroborated = rows.asSequence().map { it.stripped }.filter { it in known }
                .distinct().take(2).count() == 2
            for (row in rows) {
                index(row.key, if (corroborated && row.stripped in known) row.stripped else row.original)
            }
        }
        pending.clear()
    }

    private fun index(key: String, station: Station) {
        if (key !in stationByKey) stationByKey[key] = station
        else if (stationByKey[key] != station) stationByKey[key] = null
        station.regionalId()?.let { regional.getOrPut(it) { mutableSetOf() }.add(key) }
        groups.getOrPut(station) { mutableSetOf() }.add(key)
        if (station.name !in uniqueStation) uniqueStation[station.name] = station
        else if (uniqueStation[station.name] != station) uniqueStation[station.name] = null
    }

    fun compatibleMarket(key: String, id: String): Boolean {
        val market = stationByKey[key]?.market ?: return true
        val source = idMarket.find(id)?.groupValues?.get(1) ?: return true
        return CategoryNameCleaner.normalizeCountryCode(source) == CategoryNameCleaner.normalizeCountryCode(market)
    }

    fun keysForDisplayName(name: String, id: String): Set<String> {
        finishLabels()
        if (groups.isEmpty()) return emptySet()
        val market = idMarket.find(id)?.groupValues?.get(1)?.uppercase()
        val displayed = station(name, market)
        if (market != null && displayed.market != market) return emptySet()
        if (displayed in groups && displayed.market != null) return groups.getValue(displayed)
        val unique = uniqueStation[displayed.name] ?: return emptySet()
        if (displayed.market != null && unique.market != null) return emptySet()
        return groups[unique].orEmpty()
    }

    fun shareUnambiguousSchedules(matches: MutableMap<String, EpgChannelMatcher.Source>, contested: Set<String>) {
        for (keys in groups.values) {
            if (keys.size < 2 || keys.any { it in contested || stationByKey[it] == null }) continue
            val source = keys.mapNotNull { matches[it] }.distinctBy { it.id }.singleOrNull() ?: continue
            for (key in keys) if (key !in matches) matches[key] = source
        }
    }
}

internal fun normalizeEpgMatchKey(value: String?): String = buildString {
    value.orEmpty().forEach { char ->
        when (char) {
            in 'A'..'Z' -> append(char.lowercaseChar())
            in 'a'..'z', in '0'..'9' -> append(char)
        }
    }
}
