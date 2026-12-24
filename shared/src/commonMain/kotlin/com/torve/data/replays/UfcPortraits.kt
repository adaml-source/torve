package com.torve.data.replays

/** Only expand short names when the two fighters were on a confirmed card together. */
internal object UfcPortraits {
    private val punctuation = Regex("[^a-z0-9]")
    private val rematch = Regex("""(?i)\s+(?:[2-4]|ii|iii|iv)$""")
    private val event = Regex("""(?i)\bUFC\s*#?(\d{3})\b""")
    private fun key(value: String) = buildString {
        for (c in value.lowercase()) append(when (c) {
            'á', 'ã' -> 'a'
            'ç', 'ć', 'č' -> 'c'
            'è', 'é', 'ê', 'ę' -> 'e'
            'í', 'î' -> 'i'
            'ñ' -> 'n'
            'ř' -> 'r'
            'š' -> 's'
            'ú' -> 'u'
            else -> c
        })
    }.replace(punctuation, "")

    private val names by lazy {
        ufcProfiles.lineSequence().associate { it.substringBefore('|') to it.substringAfter('|') }
    }
    private val full by lazy { names.keys.groupBy { key(names.getValue(it)) } }
    private val byName by lazy {
        val lookup = mutableMapOf<String, MutableSet<String>>()
        for ((id, name) in names) {
            val words = name.removeSuffix(" Jr.").split(' ')
            for (i in words.indices) {
                val alias = key(words.drop(i).joinToString(""))
                if (alias.isNotEmpty()) lookup.getOrPut(alias) { mutableSetOf() }.add(id)
            }
        }
        lookup
    }
    private val opponents by lazy {
        val known = mutableMapOf<String, MutableSet<String>>()
        for (pair in ufcPairings.lineSequence()) {
            val a = pair.substringBefore('|')
            val b = pair.substringAfter('|')
            known.getOrPut(a) { mutableSetOf() }.add(b)
            known.getOrPut(b) { mutableSetOf() }.add(a)
        }
        known
    }
    private fun profile(id: String): Pair<String, String> =
        names.getValue(id) to "https://a.espncdn.com/i/headshots/mma/players/full/$id.png"

    fun headline(title: String): ReplayFight? {
        val number = event.find(title)?.groupValues?.get(1) ?: return null
        val row = ufcHeadlines.lineSequence().firstOrNull { it.substringBefore('|') == number } ?: return null
        return ReplayFight(row.split('|').drop(1).map(::profile))
    }

    fun resolve(pair: List<String>, extra: Map<String, String>): ReplayFight {
        val labels = pair.map { it.trim().replace(rematch, "") }
        val keys = labels.map(::key)
        val candidates = keys.map { full[it] ?: byName[it].orEmpty() }
        val confirmed = candidates[0].flatMap { a ->
            candidates[1].filter { b -> b in opponents[a].orEmpty() }.map { b -> a to b }
        }.singleOrNull()
        if (confirmed != null) return ReplayFight(listOf(profile(confirmed.first), profile(confirmed.second)))
        // A new pairing may still contain two exact full names.
        return ReplayFight(labels.mapIndexed { i, label ->
            full[keys[i]]?.singleOrNull()?.let(::profile) ?: (label to extra[label.lowercase()])
        })
    }
}
