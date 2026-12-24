package com.torve.data.addon

/** Optional native metadata reader. Resolving or downloading a source is never part of inspection. */
interface SourceTrackInspector {
    fun cached(stream: ParsedStream): ParsedStream
    fun canInspect(stream: ParsedStream): Boolean
    suspend fun inspect(stream: ParsedStream): ParsedStream
    fun associate(stream: ParsedStream, playbackUrl: String)
}

/** Keep the initial three-file pass when it succeeds. Otherwise use the remaining inspection
 * budget within the caller's existing timeout. No matching language is inferred from hints. */
internal suspend fun SourceTrackInspector.inspectForSelection(
    streams: List<ParsedStream>,
    managed: Boolean,
    eligible: (ParsedStream) -> Boolean,
    updated: () -> Unit,
) {
    var checked = 0
    var matched = false
    for (stream in streams) {
        if (!canInspect(stream)) continue
        val cached = cached(stream)
        val candidate = if (cached.trackLanguagesVerified) cached else {
            if (checked >= 12 || managed && checked >= 3 && matched) break
            checked++
            inspect(stream).also { updated() }
        }
        if (managed && candidate.trackLanguagesVerified && eligible(candidate)) matched = true
    }
}

object SourceTrackLanguagePolicy {
    fun canRecommend(stream: ParsedStream, readable: Boolean): Boolean = !readable || stream.trackLanguagesVerified

    /** Any is an explicit picker choice. A readable file with only an unverified hint is not a match. */
    fun matchesForPicker(stream: ParsedStream, language: String, allowSubtitles: Boolean, readable: Boolean): Boolean =
        language.isBlank() || (canRecommend(stream, readable) && matchesForBrowsing(stream, language, allowSubtitles))

    /** Browsing includes explicit release hints; inspecting a file can replace, never confirm, those hints. */
    fun matchesForBrowsing(stream: ParsedStream, language: String, allowSubtitles: Boolean): Boolean =
        SourceLanguages.matchesPreference(stream, language, allowSubtitles)

    fun matches(stream: ParsedStream, language: String, allowSubtitles: Boolean, readable: Boolean): Boolean =
        language.isEmpty() || ((stream.trackLanguagesVerified || !readable) &&
            SourceLanguages.matchesPreference(stream, language, allowSubtitles))
}
