package com.torve.android.ui.setup

import org.junit.Assert.assertEquals
import org.junit.Test

class SourceSetupDestinationTest {
    @Test fun allSetupDestinationsUseTheirRegisteredScreens() {
        val targets = mapOf(
            "extensions" to "addon_catalog",
            "usenet_setup" to "usenet_setup",
            "Connections" to "integrations?service=debrid",
            "NzbDAV" to "integrations?service=nzbdav",
            "Jellyfin" to "integrations?service=jellyfin",
            "Plex" to "integrations?service=plex",
            "Emby" to "integrations?service=emby",
        )
        for ((key, target) in targets) assertEquals(target, SourceSetupRoutes.destination(key))
    }
}
