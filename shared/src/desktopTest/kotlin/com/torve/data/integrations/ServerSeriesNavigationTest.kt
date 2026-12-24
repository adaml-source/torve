package com.torve.data.integrations

import kotlin.test.*

class ServerSeriesNavigationTest {
    @Test fun parentContextSurvivesSparseDetailAndNeverUsesTheEpisodeAsTheShow() {
        val show = ServerLibraryEntry("show1", "The Boys", "show", 2019)
        val season = ServerLibraryEntry("season2", "Staffel 2", "season", 2020, index = 2).withParent(show)
        val episode = ServerLibraryEntry("episode3", "An episode with a long title", "episode", 2020, index = 3).withParent(season)
        val detail = ServerLibraryEntry(episode.id, episode.title, "episode", 2020).withNavigationFrom(episode)
        assertEquals("show1", detail.showEntry()?.id); assertEquals("The Boys", detail.showEntry()?.title)
        assertEquals("season2", detail.seasonEntry()?.id); assertEquals("Staffel 2", detail.seasonEntry()?.title)
        assertEquals(2, detail.seasonNumber)
        assertNull(ServerLibraryEntry("movie1", "Movie", "movie", 2026).showEntry())
        assertNull(ServerLibraryEntry("orphan", "Episode", "episode", 2026).showEntry())
        assertNull(ServerLibraryEntry("different", "Other", "episode", 2026).withNavigationFrom(episode).showId)
    }
}
