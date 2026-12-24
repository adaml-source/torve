package com.torve.data.addon

/** Tags that only ever mean a copy filmed in a cinema or taken from the projector. */
private val cinemaTag = Regex(
    """(?<![a-z0-9])(?:(?:hd|hq)[ ._-]?cam(?:[ ._-]?rip)?|cam[ ._-]?rip|hd-?ts(?:[ ._-]?rip)?|ts[ ._-]?rip|hd-?tc(?:[ ._-]?rip)?|tele[ ._-]?sync|tele[ ._-]?cine|pre[ ._-]?dvd(?:[ ._-]?rip)?|pdvd(?:[ ._-]?rip)?)(?![a-z0-9])""",
    RegexOption.IGNORE_CASE,
)

/** CAM and TS are also words, group names and file types, so they count only in the release part of a name. */
private val shortCinemaTag = Regex("""(?<![A-Za-z0-9])(?:CAM|(?<!\.)TS|TS(?!\s*(?:\n|$)))(?![A-Za-z0-9])""")
private val releasePart = Regex("""(?<![A-Za-z0-9])(?:(?:19|20)\d\d|\d{3,4}[pi])(?![A-Za-z0-9])""", RegexOption.IGNORE_CASE)
private val properSource = Regex(
    """(?<![a-z])(?:blu[ ._-]?ray|b[dr][ ._-]?rip|web(?:[ ._-]?(?:dl|rip))?|remux|hdtv|dvd)(?![a-z])""",
    RegexOption.IGNORE_CASE,
)

internal fun isCinemaRecording(releaseName: String): Boolean {
    if (cinemaTag.containsMatchIn(releaseName)) return true
    val release = releasePart.find(releaseName) ?: return false
    return shortCinemaTag.containsMatchIn(releaseName.substring(release.range.last + 1)) &&
        !properSource.containsMatchIn(releaseName)
}

fun ParsedStream.isCinemaRecording(): Boolean =
    isCinemaRecording(title) || fileName?.let(::isCinemaRecording) == true

/** Any proper copy comes first. A cinema recording stays available when nothing else exists. */
internal fun List<ParsedStream>.cinemaRecordingsLast(): List<ParsedStream> {
    val (recordings, copies) = partition { it.isCinemaRecording() }
    return if (recordings.isEmpty() || copies.isEmpty()) this else copies + recordings
}
