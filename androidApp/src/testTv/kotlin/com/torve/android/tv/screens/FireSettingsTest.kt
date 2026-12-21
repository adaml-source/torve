package com.torve.android.tv.screens

import com.torve.android.tv.nav.TvRoutes
import com.torve.android.tv.nav.enabledTvNavigationRoutes
import com.torve.android.ui.community.SettingsMenuEntry
import com.torve.android.ui.community.SettingsMenus
import com.torve.domain.providerhealth.*
import com.torve.domain.integrations.ConnectionProbeResult
import com.torve.presentation.providerhealth.LibraryProviderHealthChecker
import com.torve.presentation.settings.OptionalAppFeatures
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.runBlocking

class FireSettingsTest {
    private val tree = fireSettingsGroups.withFireForms()
    private fun service(key: String, kind: ProviderHealthCategory, state: ProviderHealthStatus = ProviderHealthStatus.RED) =
        ProviderHealthEntry(kind, key, key, state)

    @Test fun stableIdentitiesAndSevenSections() {
        val ids = mutableSetOf<String>()
        fun walk(rows: List<SettingsMenuEntry>) {
            for (row in rows) {
                assertTrue(row.id, ids.add(row.id))
                assertTrue(row.id, row.action != null || row.children.isNotEmpty())
                walk(row.children)
            }
        }
        walk(tree)
        assertEquals(listOf("Account", "Sources", "Live TV", "Playback", "Home & display",
            "Library & sync", "Help & app"), tree.map { it.title })
        assertEquals("appearance", SettingsMenus.parent(tree, "browsing_style")?.id)
        assertEquals("advanced", SettingsMenus.parent(tree, "tests")?.id)
        assertEquals("library", SettingsMenus.parent(tree, "tracking")?.id)
    }

    @Test fun everyServiceCanReachItsForm() {
        for (kind in ProviderHealthCategory.entries) {
            val action = tvConnectionSettingsAction(service("provider", kind), false, fire = true)
            assertNotNull(action, SettingsMenus.leafForAction(tree, action))
        }
    }

    @Test fun shortcutsUseExactServiceIdentities() {
        fun check(key: String, kind: ProviderHealthCategory, expected: String) {
            assertEquals(expected, tvConnectionSettingsAction(service(key, kind), true, fire = true))
        }
        check("panda:usenet_indexer", ProviderHealthCategory.USENET_INDEXER, "usenet_setup")
        check("panda:usenet_provider", ProviderHealthCategory.USENET_PROVIDER, "usenet_setup")
        check("panda:download_client", ProviderHealthCategory.DOWNLOAD_CLIENT, "usenet_setup")
        check("nzbdav", ProviderHealthCategory.DOWNLOAD_CLIENT, "NzbDAV")
        check("iptv:epg", ProviderHealthCategory.EPG, "epg_sources")
        check("automation:admin", ProviderHealthCategory.REQUEST_MANAGER, "automation_connections")
        for (name in listOf("Plex", "Jellyfin", "Emby"))
            check("library:" + name.lowercase(), ProviderHealthCategory.PLEX_JELLYFIN, name)
    }

    @Test fun onlyActionableProblemsLightCog() {
        val services = ProviderHealthStatus.entries.map { service(it.name, ProviderHealthCategory.ADDON, it) }
        assertEquals(listOf(ProviderHealthStatus.RED, ProviderHealthStatus.YELLOW),
            providerAttentionEntries(services).map { it.status })
        assertTrue(providerAttentionEntries(services.filterNot { it.needsTvAttention() }).isEmpty())
    }

    @Test fun liveSwitchChangesFireNavigationOnly() {
        val routes = listOf(TvRoutes.HOME, TvRoutes.JELLYFIN, TvRoutes.IPTV, TvRoutes.SETTINGS)
        val prefs = OptionalAppFeatures(channels = false, jellyfin = false)
        val visible = enabledTvNavigationRoutes(routes, prefs, loaded = true, serverConfigured = true, respectLivePreference = true)
        assertEquals(routes - TvRoutes.IPTV, visible)
        assertEquals(routes, enabledTvNavigationRoutes(routes, prefs, true, true))
        assertEquals(routes, enabledTvNavigationRoutes(routes, prefs.copy(channels = true), true, true, true))
    }

    @Test fun serverFailuresDoNotMasqueradeAsMissingSetup() = runBlocking {
        suspend fun test(result: ConnectionProbeResult?) = LibraryProviderHealthChecker("library:emby", "Emby") { result }.check()
        assertEquals(ProviderHealthStatus.UNCONFIGURED, test(null).status)
        assertEquals(ProviderHealthStatus.GREEN, test(ConnectionProbeResult.CONNECTED).status)
        assertEquals(ProviderHealthStatus.YELLOW, test(ConnectionProbeResult.SETUP_INCOMPLETE).status)
        assertEquals(ProviderHealthFailure.AUTH_REJECTED, test(ConnectionProbeResult.AUTH_REJECTED).failure)
        assertEquals(ProviderHealthStatus.RED, test(ConnectionProbeResult.UNREACHABLE).status)
    }
}
