package com.torve.android.tv.screens

import com.torve.android.BuildConfig
import com.torve.android.ui.community.SettingsMenuEntry

internal val fireSettings = BuildConfig.FLAVOR.startsWith("amazon", ignoreCase = true)

private fun link(id: String, title: String, action: String = id, value: String = "") =
    SettingsMenuEntry(id, title, value, action)
private fun group(id: String, title: String, vararg rows: SettingsMenuEntry) =
    SettingsMenuEntry(id, title, children = rows.toList())

// Each occurrence has its own focus identity, even when two paths open the same editor.
internal val fireSettingsGroups = listOf(
    group("account", "Account",
        link("account_devices", "Sign in & devices", "account"),
        link("profiles", "Profiles"),
        link("account_backup", "Cloud backup", "backup"),
        link("access", "App access", "access", if (BuildConfig.HAS_BILLING) "Account & devices" else "Free")),
    group("connections", "Sources",
        group("servers", "Media servers",
            link("plex", "Plex", "Plex"),
            link("jellyfin", "Jellyfin", "Jellyfin"),
            link("emby", "Emby", "Emby"),
            link("requests", "Requests & automation", "open_automation", "Advanced")),
        link("extensions", "Extensions", value = "Manage"),
        link("debrid", "Playback services", "Connections"),
        link("opensubtitles", "Subtitles", "OpenSubtitles", "OpenSubtitles"),
        link("replays", "Sports replays", "web_replays"),
        group("source_tools", "Advanced sources",
            link("usenet_setup", "Usenet & indexers"),
            link("nzbdav", "NzbDAV", "NzbDAV"),
            group("automation_stack", "Requests & automation",
                link("automation_connections", "Automation connections"),
                link("automation_admin", "Manage media services", "automation"),
                link("seerr", "Requests", "Seerr", "Seerr")),
            link("kodi_source", "Kodi devices", "Kodi"),
            link("omdb", "Ratings data", "OMDb", "OMDb"))),
    group("live", "Live TV",
        link("channels", "Playlists", "Channels"),
        link("epg_sources", "Programme guide", value = "Sources & refresh"),
        link("groups", "Channel groups", "channel_groups"),
        link("recovery", "Reload interrupted streams"),
        link("live_audio", "Live audio"),
        link("live_previews", "Channel previews", value = "Sound & video")),
    group("playback", "Playback",
        link("video", "Video & quality", "Playback"),
        link("advanced_playback", "Choose a source"),
        link("audio", "Audio & subtitles", "Audio & subtitles"),
        link("episodes", "Next episode & skips", "Episodes"),
        link("remote", "Remote controls"),
        link("buffers", "Buffering & downloads"),
        link("kodi", "Play on Kodi", "Kodi")),
    group("appearance", "Home & display",
        link("display", "Theme & language", "Display"),
        link("home_layout", "Home layout", "home", "Arrange rows"),
        link("browsing_style", "Previews & trailers", "Browsing"),
        link("cards", "Poster appearance"),
        link("ratings", "Ratings & badges"),
        link("background", "Background & spacing"),
        link("motion", "Motion & reading")),
    group("library", "Library & sync",
        group("tracking", "Watch history & progress",
            link("trakt", "Trakt", "Trakt"),
            link("simkl", "SIMKL", "SIMKL")),
        link("library_collections", "Saved collections", "collections"),
        link("library_mdblist", "MDBList", "MDBList"),
        link("backup", "Cloud backup"),
        link("watched", "Hide watched in discovery"),
        link("stats", "Watch statistics")),
    group("advanced", "Help & app",
        link("tests", "Connection tests"),
        link("features", "App features"),
        link("ai", "AI Search", "AI"),
        link("report", "Report a problem"),
        link("support", "Support", value = "support@torve.app"),
        link("about", "About Torve", value = BuildConfig.VERSION_NAME)),
)

// Child forms reached via other forms only. Keep the parent for breadcrumbs and Back.
internal val fireSecondaryForms = mapOf(
    "extensions" to listOf(link("addons", "Installed extensions"), link("manifest", "Add extension"),
        link("catalogue", "Built-in catalogue"), link("permissions", "Provider permissions")),
    "Browsing" to listOf(link("preview_pages", "Choose pages")),
    "ratings" to listOf(link("providers", "Rating providers")),
    "tests" to listOf(link("server_picker", "Media servers"), link("issue", "Connection details"), link("unused", "Not set up")),
    "about" to listOf(link("terms", "Terms of use"), link("legal", "Privacy & legal")),
)

internal fun List<SettingsMenuEntry>.withFireForms(): List<SettingsMenuEntry> = map { item ->
    item.copy(children = item.children.withFireForms() + fireSecondaryForms[item.action].orEmpty())
}
