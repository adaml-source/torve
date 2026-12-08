package com.torve.data.addon

data class StreamEpisodeTarget(val season: Int, val episode: Int) {
    internal fun matchesFile(path: String?): Boolean? {
        val filename = path?.substringAfterLast('/')?.substringAfterLast('\\')
        val fileSeason = parseSeasonNumber(filename) ?: return null
        val fileEpisode = parseEpisodeNumber(filename) ?: return null
        return season == fileSeason && episode == fileEpisode
    }

    internal fun requireCompatibleFile(path: String?) {
        if (matchesFile(path) == false) throw unavailable()
    }

    internal fun unavailable() = IllegalStateException(
        "This source could not identify season $season, episode $episode. Try another source.",
    )
}
