package com.torve.android.ui.navigation

import com.torve.domain.model.ChannelContentType
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistPlayerRouteTest {
    @Test fun explicitOnDemandTypesNeverUseLiveTransport() {
        assertEquals("movie", ChannelContentType.VOD_MOVIE.playerMediaType())
        assertEquals("series", ChannelContentType.VOD_SERIES.playerMediaType())
    }

    @Test fun unknownAndLiveKeepTheExistingTunerRoute() {
        assertEquals("live", ChannelContentType.UNKNOWN.playerMediaType())
        assertEquals("live", ChannelContentType.LIVE.playerMediaType())
    }
}
