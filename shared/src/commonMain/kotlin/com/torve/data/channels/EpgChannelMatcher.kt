package com.torve.data.channels

// Keep one schedule per XMLTV ID. Every matching playlist variant can point to it.
internal class EpgChannelMatcher(
    private val playlistId: String,
    private val byXmltvId: Map<String, String>,
    private val byNormalizedName: Map<String, String>,
) {
    data class Source(val id: String, val displayName: String, val iconUrl: String?)

    private enum class Priority { ALTERNATE_NAME, DISPLAY_NAME, EXACT_ID }
    private data class Candidate(val source: Source, val priority: Priority, val ambiguous: Boolean = false)

    private val candidates = mutableMapOf<String, Candidate>()

    fun scheduleKey(xmltvId: String): String = xmltvSchedulePrefix(playlistId) + xmltvId

    fun register(xmltvId: String, names: List<String>, iconUrl: String?): String? {
        if (xmltvId.isBlank()) return null
        val source = Source(xmltvId, names.firstOrNull() ?: xmltvId, iconUrl)
        val exactKey = byXmltvId[xmltvId]
        if (exactKey != null) offer(exactKey, source, Priority.EXACT_ID)

        var matched = exactKey != null
        names.forEachIndexed { index, name ->
            val key = byNormalizedName[normalizeEpgMatchKey(name)] ?: return@forEachIndexed
            offer(key, source, if (index == 0) Priority.DISPLAY_NAME else Priority.ALTERNATE_NAME)
            matched = true
        }
        return if (matched) scheduleKey(xmltvId) else null
    }

    fun registerProgrammeId(xmltvId: String): String? {
        val key = byXmltvId[xmltvId] ?: return null
        if (candidates[key]?.priority != Priority.EXACT_ID) {
            offer(key, Source(xmltvId, xmltvId, null), Priority.EXACT_ID)
        }
        return scheduleKey(xmltvId)
    }

    fun matches(): Map<String, Source> = buildMap {
        candidates.forEach { (key, candidate) ->
            if (!candidate.ambiguous) put(key, candidate.source)
        }
    }

    private fun offer(key: String, source: Source, priority: Priority) {
        val existing = candidates[key]
        when {
            existing == null || priority > existing.priority -> candidates[key] = Candidate(source, priority)
            priority == existing.priority && source.id == existing.source.id && !existing.ambiguous ->
                candidates[key] = Candidate(source, priority)
            priority == existing.priority && source.id != existing.source.id && !existing.ambiguous ->
                candidates[key] = existing.copy(ambiguous = true)
        }
    }
}

internal fun xmltvSchedulePrefix(playlistId: String): String = "$playlistId::xmltv::"

internal fun normalizeEpgMatchKey(value: String?): String = buildString {
    value.orEmpty().forEach { char ->
        when (char) {
            in 'A'..'Z' -> append(char.lowercaseChar())
            in 'a'..'z', in '0'..'9' -> append(char)
        }
    }
}
