package com.torve.presentation.channels

import com.torve.domain.model.EnrichedChannel
import com.torve.domain.model.Channel
import com.torve.domain.model.ChannelCategory

/**
 * M3U/Xtream category name cleaner.
 *
 * Raw group titles from channel providers are messy:
 *   "AL| ALBANIA SPORT GOLD RAW"
 *   "AL| ALBANIA HD RAW"
 *   "AL| FILMA HD/SERIALE"
 *   "4K| UHD 33:0P"
 *   "4K| RELAX UHD 33:0P 5"
 *
 * This utility:
 * 1. Strips quality markers (4K, UHD, FHD, HD, SD) from the name
 * 2. Strips provider/format markers (RAW, GOLD, PREMIUM, etc.)
 * 3. Strips prefix codes like "AL|", "4K|", "US|", "UK|"
 * 4. Normalizes whitespace
 * 5. Extracts quality tags from both the group name and channel names
 * 6. Groups categories that become identical after cleaning (e.g.
 *    "AL| SPORT HD" and "AL| SPORT FHD" both become "ALBANIA SPORT")
 */
object CategoryNameCleaner {
    const val otherCountryFilter = "OTHER"

    // Markers to strip from category names (case-insensitive)
    private val STRIP_MARKERS = listOf(
        "GOLD RAW", "HD RAW", "SD RAW", "FHD RAW", "UHD RAW", "PREMIUM RAW",
        "RAW", "GOLD", "PREMIUM", "BACKUP", "MULTI",
    ).map { Regex("""(?i)\b$it\b""") }

    // Quality patterns to extract AND strip
    private val QUALITY_PATTERNS = listOf(
        Regex("""(?i)\b4K\b""") to "4K",
        Regex("""(?i)\bUHD\b""") to "4K",
        Regex("""(?i)\b2160[Pp]\b""") to "4K",
        Regex("""(?i)\bFHD\b""") to "FHD",
        Regex("""(?i)\b1080[Pp]\b""") to "FHD",
        Regex("""(?i)\bHD\b""") to "HD",
        Regex("""(?i)\b720[Pp]\b""") to "HD",
        Regex("""(?i)\bSD\b""") to "SD",
        Regex("""(?i)\b480[Pp]\b""") to "SD",
    )

    // Country/provider prefix pattern: "XX|" or "XX |"
    private val PREFIX_PATTERN = Regex("""(?i)^[A-Z0-9]{1,4}\s*[|:]\s*""")
    private val categorySeparators = " |:/._–—-"
    private val adultMarker = Regex("""(?i)(?:\b(?:xxx|adult|adults|porn|erotic)\b|\b18\+)""")
    private val countryNames = mapOf(
        "albania" to "AL", "germany" to "DE", "deutschland" to "DE", "austria" to "AT", "switzerland" to "CH",
        "france" to "FR", "italy" to "IT", "spain" to "ES", "portugal" to "PT", "netherlands" to "NL",
        "belgium" to "BE", "poland" to "PL", "romania" to "RO", "bulgaria" to "BG", "greece" to "GR",
        "turkey" to "TR", "croatia" to "HR", "serbia" to "RS", "bosnia" to "BA", "kosovo" to "XK",
        "hungary" to "HU", "czech" to "CZ", "slovakia" to "SK", "slovenia" to "SI", "ukraine" to "UA",
        "russia" to "RU", "denmark" to "DK", "norway" to "NO", "sweden" to "SE", "finland" to "FI",
        "ireland" to "IE", "united kingdom" to "GB", "united states" to "US", "canada" to "CA",
        "australia" to "AU", "india" to "IN", "pakistan" to "PK", "brazil" to "BR", "mexico" to "MX",
        "argentina" to "AR", "japan" to "JP", "china" to "CN", "south korea" to "KR", "south africa" to "ZA",
        "suriname" to "SR", "surinam" to "SR", "srbija" to "RS",
    )
    fun normalizeCountryCode(code: String): String = when (val value = code.trim().uppercase()) {
        "UK", "GBR" -> "GB"; "USA" -> "US"; "GER", "DEU" -> "DE"; "ALB" -> "AL"; "FRA" -> "FR"
        "SRB" -> "RS"; "SUR" -> "SR"
        else -> countryNames[value.lowercase()] ?: value
    }

    private fun startsWithCategoryWord(name: String, word: String): Boolean =
        name.startsWith(word, ignoreCase = true) &&
            (name.length == word.length || name[word.length] in categorySeparators)

    private fun namedCountry(name: String): String? = countryNames.entries.firstOrNull { (country, _) ->
        startsWithCategoryWord(name.trim { it in categorySeparators }, country)
    }?.value

    fun countryCodes(channel: Channel, categoryCountry: String? = null): List<String> {
        val group = channel.groupTitle.orEmpty().trim()
        val prefix = PREFIX_PATTERN.find(group)
        val named = namedCountry(prefix?.let { group.drop(it.value.length) } ?: group)
        if (named != null) return listOf(named)

        val declared = channel.tvgCountry.orEmpty().split(',', ';')
            .filter(String::isNotBlank).map(::normalizeCountryCode)
        return declared.ifEmpty {
            listOfNotNull(clean(group).countryCode ?: categoryCountry?.let(::normalizeCountryCode))
        }
    }

    fun categoryCountryCode(category: ChannelCategory): String? =
        (clean(category.name).countryCode ?: category.countryCode)
            ?.let(::normalizeCountryCode)?.takeIf(String::isNotBlank)

    fun isAdultCategory(name: String): Boolean = adultMarker.containsMatchIn(name.replace('_', ' '))

    fun isAdultChannel(channel: Channel): Boolean =
        isAdultCategory(channel.groupTitle.orEmpty()) || isAdultCategory(channel.name)

    // Junk patterns often seen in group titles
    private val JUNK_PATTERNS = listOf(
        Regex("""\d{2}:\d[Pp]\s*\d*"""),  // "33:0P 5", "24:0P"
        Regex("""\(\d+\)"""),               // "(123)"
        Regex("""\[\d+\]"""),               // "[123]"
        Regex("""\s*[-–—]\s*$"""),          // trailing dashes
    )

    data class CleanResult(
        val name: String,
        val qualityTags: Set<String>,
        val countryCode: String? = null,
    )

    /**
     * Clean a single category name and extract quality tags and country code from it.
     */
    fun clean(rawName: String): CleanResult {
        var name = rawName.trim()
        val extractedQualities = mutableSetOf<String>()

        // 1. Extract quality tags from the name
        for ((pattern, tag) in QUALITY_PATTERNS) {
            if (pattern.containsMatchIn(name)) {
                extractedQualities.add(tag)
                name = pattern.replace(name, " ")
            }
        }

        // 2. Strip known markers
        for (marker in STRIP_MARKERS) {
            name = marker.replace(name, " ")
        }

        // 3. Extract country code prefix before stripping it
        val prefixMatch = PREFIX_PATTERN.find(name)
        val prefixCode = prefixMatch?.value?.trim { it in categorySeparators }?.takeIf {
            it.length in 2..3 && it.all(Char::isLetter) && !isAdultCategory(it) &&
                !it.equals("VIP", ignoreCase = true) && !it.equals("VOD", ignoreCase = true)
        }?.let(::normalizeCountryCode)
        val withoutPrefix = prefixMatch?.let { name.drop(it.value.length) } ?: name
        val countryCode = namedCountry(withoutPrefix) ?: prefixCode
        if (countryCode != null) name = withoutPrefix

        // 4. Strip junk patterns
        for (pattern in JUNK_PATTERNS) {
            name = pattern.replace(name, " ")
        }

        // 5. Normalize whitespace and trim
        name = name.replace(Regex("""\s+"""), " ").trim()

        // 6. Title case if the name is ALL CAPS (most providers use ALL CAPS)
        if (name.length > 3 && name == name.uppercase() && name.any { it.isLetter() }) {
            name = name.split(" ").joinToString(" ") { word ->
                word.lowercase().replaceFirstChar { it.uppercase() }
            }
        }

        // 7. If cleaning resulted in empty string, fall back to original
        if (name.isBlank()) {
            name = rawName.trim()
        }

        // A generic "SPORT" in two countries must never become one visibility switch.
        val countryAliases = countryNames.entries.filter { it.value == countryCode }.map { it.key }
        if (countryCode != null && !startsWithCategoryWord(name, countryCode) &&
            countryAliases.none { startsWithCategoryWord(name, it) }) {
            val label = countryAliases.firstOrNull()?.split(" ")?.joinToString(" ") { it.replaceFirstChar(Char::uppercase) } ?: countryCode
            name = "$label $name"
        }
        return CleanResult(name, extractedQualities, countryCode)
    }

    /**
     * Extract quality tags from channel names within a category.
     */
    fun extractChannelQualityTags(channels: List<EnrichedChannel>): Set<String> {
        val tags = mutableSetOf<String>()
        for (ch in channels) {
            val name = ch.channel.name.uppercase()
            if ("4K" in name || "UHD" in name || "2160" in name) tags.add("4K")
            if ("FHD" in name || "1080" in name) tags.add("FHD")
            if ("HD" in name && "UHD" !in name && "FHD" !in name) tags.add("HD")
            if ("SD" in name || "480" in name) tags.add("SD")
        }
        return tags
    }

    /**
     * Lightweight version of processCategories that works with category name -> count pairs
     * without needing actual channel objects. Used for initial fast category display.
     */
    fun processCategoryCountsOnly(rawCounts: List<Pair<String, Long>>): List<ChannelCategory> {
        data class MergedCategory(
            val displayName: String,
            var totalCount: Long = 0,
            val qualityTags: MutableSet<String> = mutableSetOf(),
            var countryCode: String? = null,
        )

        val merged = LinkedHashMap<String, MergedCategory>()
        for ((rawName, count) in rawCounts) {
            val cleaned = clean(rawName)
            val key = cleaned.name.lowercase()
            val entry = merged.getOrPut(key) { MergedCategory(displayName = cleaned.name, countryCode = cleaned.countryCode) }
            entry.totalCount += count
            entry.qualityTags.addAll(cleaned.qualityTags)
        }

        return merged.values.map { data ->
            ChannelCategory(
                name = data.displayName,
                channelCount = data.totalCount.toInt(),
                channels = emptyList(),
                qualityTags = data.qualityTags,
                countryCode = data.countryCode,
            )
        }.sortedWith(
            compareBy<ChannelCategory> { it.countryCode?.lowercase() ?: "zzz" }
                .thenBy { it.name.lowercase() },
        )
    }

    /**
     * Process a list of raw categories: clean names, merge duplicates,
     * and combine quality tags from both group name and channel names.
     *
     * Categories with identical cleaned names get merged — their channels
     * and quality tags are combined. This is common when providers have
     * separate groups for different qualities:
     *   "AL| SPORT HD" + "AL| SPORT FHD" + "AL| SPORT 4K" → "Albania Sport" [HD, FHD, 4K]
     */
    fun processCategories(
        rawGrouped: Map<String, List<EnrichedChannel>>,
    ): List<ChannelCategory> {
        // First pass: clean each group name
        data class CleanedGroup(
            val cleanedName: String,
            val nameQualities: Set<String>,
            val countryCode: String?,
            val channels: List<EnrichedChannel>,
        )

        val cleaned = rawGrouped.map { (rawName, channels) ->
            val result = clean(rawName)
            CleanedGroup(result.name, result.qualityTags, result.countryCode, channels)
        }

        // Second pass: merge groups with identical cleaned names
        val merged = cleaned.groupBy { it.cleanedName.lowercase() }
            .map { (_, groups) ->
                val displayName = groups.first().cleanedName
                val allChannels = groups.flatMap { it.channels }
                val allQualities = mutableSetOf<String>()
                groups.forEach { allQualities.addAll(it.nameQualities) }
                allQualities.addAll(extractChannelQualityTags(allChannels))
                // Use first non-null country code, or derive from channel tvgCountry
                val country = groups.firstNotNullOfOrNull { it.countryCode }
                    ?: allChannels.firstNotNullOfOrNull { countryCodes(it.channel).firstOrNull() }

                ChannelCategory(
                    name = displayName,
                    channelCount = allChannels.size,
                    channels = allChannels.sortedBy { it.channel.name.lowercase() },
                    qualityTags = allQualities,
                    countryCode = country,
                )
            }
            .sortedWith(
                compareBy<ChannelCategory> { it.countryCode?.lowercase() ?: "zzz" }
                    .thenBy { it.name.lowercase() },
            )

        return merged
    }
}
