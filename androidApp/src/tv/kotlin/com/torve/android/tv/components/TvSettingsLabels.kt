package com.torve.android.tv.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.torve.android.R
import com.torve.android.ui.community.parityLabel

private val tvSecondsValue = Regex("^(\\d+) seconds$")
private val tvRunningChecks = Regex("^(\\d+) checks running$")

/** Resolve grouped TV settings labels through the same localized resources as the rest of TV. */
@Composable
internal fun tvSettingsLabel(value: String): String {
    val browse = when (value) {
        "Choose" -> R.string.tv_browse_choose
        "Select" -> R.string.tv_browse_select
        "Lists" -> R.string.tv_browse_lists
        "Files" -> R.string.tv_browse_files
        "Cloud files" -> R.string.tv_browse_cloud_files
        "More" -> R.string.tv_browse_more
        "Requests" -> R.string.tv_browse_requests
        "Saved collections" -> R.string.tv_browse_saved_collections
        "Catalog groups" -> R.string.tv_browse_catalog_groups
        "Profiles" -> R.string.tv_browse_profiles
        "Receive connections" -> R.string.tv_browse_receive_connections
        "Trakt lists" -> R.string.tv_browse_trakt_lists
        "Search" -> R.string.tv_browse_search
        "Clear search" -> R.string.tv_browse_clear_search
        "No matching titles" -> R.string.tv_browse_no_matching_titles
        "Media servers" -> R.string.tv_browse_media_servers
        "Options" -> R.string.tv_browse_options
        "Details" -> R.string.tv_browse_details
        "Close" -> R.string.tv_browse_close
        "Continue watching" -> R.string.tv_browse_continue_watching
        "Your shows" -> R.string.tv_browse_your_shows
        "History" -> R.string.tv_browse_history
        "Toggle" -> R.string.tv_browse_toggle
        "Sources & refresh" -> R.string.tv_browse_sources_refresh
        "Sound & video" -> R.string.tv_browse_sound_video
        "Reduce motion takes priority over automatic scrolling." -> R.string.tv_browse_reduce_motion_takes_priority_over_autom
        "Preview sound is on unless you choose to mute it." -> R.string.tv_browse_preview_sound_is_on_unless_you_choose_t
        "Use a Torve account to connect devices and restore backups." -> R.string.tv_browse_use_a_torve_account_to_connect_devices
        "Search uses its own poster size." -> R.string.tv_browse_search_uses_its_own_poster_size
        "Title search and spelling suggestions work without an AI key." -> R.string.tv_browse_title_search_and_spelling_suggestions_w
        "Connected services can sync watch history and playback progress." -> R.string.tv_browse_connected_services_can_sync_watch_histo
        "Library tabs" -> R.string.tv_browse_library_tabs
        "Back" -> R.string.tv_browse_back
        "Menu" -> R.string.tv_browse_menu
        else -> null
    }
    if (browse != null) return stringResource(browse)
    tvSecondsValue.matchEntire(value)?.groupValues?.get(1)?.toIntOrNull()?.let {
        return stringResource(R.string.tv_audit_seconds, it)
    }
    tvRunningChecks.matchEntire(value)?.groupValues?.get(1)?.toIntOrNull()?.let {
        return stringResource(R.string.tv_audit_running_checks, it)
    }
    if (com.torve.android.tv.screens.fireSettings) {
        val fireLabel = when (value) {
            "Connect a service to test it here." -> R.string.tv_fire_tests_empty
            "Account setup" -> R.string.tv_fire_nzb_setup
            "Enable after setup" -> R.string.tv_fire_nzb_enable
            "Could not check status" -> R.string.tv_fire_nzb_failure
            "Remove NzbDAV?" -> R.string.tv_fire_nzb_remove
            "Test checks your details. Save applies them to your account." -> R.string.tv_fire_nzb_help
            "OMDb adds ratings and plot details when available." -> R.string.tv_fire_omdb_help
            "Automatic 4K requires both a 4K limit and permission. You can still choose a source manually." -> R.string.tv_fire_video_help
            "One connection needs attention" -> R.string.tv_fire_one_connection
            "Connections need attention" -> R.string.tv_fire_connections
            "Open tests" -> R.string.tv_fire_open_tests
            "Press Down to browse all settings." -> R.string.tv_fire_press_down
            "Home & display" -> R.string.tv_fire_home_display
            "Help & app" -> R.string.tv_fire_help_app
            "Sign in & devices" -> R.string.tv_fire_sign_in_devices
            "App access" -> R.string.tv_fire_app_access
            "Playback services" -> R.string.tv_fire_playback_services
            "Advanced sources" -> R.string.tv_fire_advanced_sources
            "Channel groups" -> R.string.tv_fire_channel_groups
            "Reload interrupted streams" -> R.string.tv_fire_reload_interrupted_streams
            "Live audio" -> R.string.tv_fire_live_audio
            "Channel previews" -> R.string.tv_fire_channel_previews
            "Mute previews" -> R.string.tv_fire_mute_previews
            "Video & quality" -> R.string.tv_fire_video_quality
            "Choose a source" -> R.string.tv_fire_choose_a_source
            "Next episode & skips" -> R.string.tv_fire_next_episode_skips
            "Remote controls" -> R.string.tv_fire_remote_controls
            "Buffering & downloads" -> R.string.tv_fire_buffering_downloads
            "Play on Kodi" -> R.string.tv_fire_play_on_kodi
            "Previews & trailers" -> R.string.tv_fire_previews_trailers
            "Poster appearance" -> R.string.tv_fire_poster_appearance
            "Ratings & badges" -> R.string.tv_fire_ratings_badges
            "Motion & reading" -> R.string.tv_fire_motion_reading
            "Watch history & progress" -> R.string.tv_fire_watch_history_progress
            "Play trailers" -> R.string.tv_fire_play_trailers
            "Start after" -> R.string.tv_fire_start_after
            "Preview sound" -> R.string.tv_fire_preview_sound
            "Allow YouTube fallback" -> R.string.tv_fire_allow_youtube_fallback
            "Expand posters everywhere" -> R.string.tv_fire_expand_posters_everywhere
            "Choose pages" -> R.string.tv_fire_choose_pages
            "Individual settings" -> R.string.tv_fire_individual_settings
            "Retry connection" -> R.string.tv_fire_retry_connection
            "Edit connection" -> R.string.tv_fire_edit_connection
            "Open connection tests" -> R.string.tv_fire_open_connection_tests
            "View status" -> R.string.tv_fire_view_status
            "Not set up" -> R.string.tv_fire_not_set_up
            "Show services" -> R.string.tv_fire_show_services
            "This Fire TV" -> R.string.tv_fire_this_fire_tv
            "1 issue" -> R.string.tv_fire_one_issue
            "issues" -> R.string.tv_fire_issues
            "About Torve" -> R.string.tv_fire_about_torve
            "Media servers are tried first. YouTube may take longer to start." -> R.string.tv_fire_media_servers_are_tried_first_youtube_may_take_longer_to_start
            "Select a service to retry or edit its connection." -> R.string.tv_fire_select_a_service_to_retry_or_edit_its_connection
            else -> null
        }
        if (fireLabel != null) return stringResource(fireLabel)
    }
    val resource = when (value) {
        "Usenet & NZB indexers" -> R.string.usenet_setup_menu
        "News server, indexers and download client" -> R.string.usenet_setup_summary
        "Account" -> R.string.tv_settings_category_account
        "Sources" -> R.string.tv_grouped_sources
        "Playback" -> R.string.tv_settings_category_playback
        "Language" -> R.string.tv_settings_language
        "Reduce motion" -> R.string.tv_settings_reduce_motion
        "On" -> R.string.common_on
        "Off" -> R.string.common_off
        "Working…" -> R.string.l10n_review_5474eef8d0f1
        "Library & sync" -> R.string.tv_grouped_library_sync
        "EPG sources" -> R.string.channels_saved_epg_sources
        "Help & advanced" -> R.string.tv_grouped_help_advanced
        "Theme & language" -> R.string.tv_grouped_theme_language
        "Hide watched titles in discovery" -> R.string.tv_grouped_hide_watched
        "Account & devices" -> R.string.tv_grouped_account_devices
        "Sign-in, profiles and devices" -> R.string.tv_grouped_account_summary
        "Playback, tracking and connected libraries" -> R.string.tv_grouped_sources_summary
        "Video, audio, subtitles and episodes" -> R.string.tv_grouped_playback_summary
        "Display, cards and Home layout" -> R.string.tv_grouped_appearance_summary
        "Lists, collections and backups" -> R.string.tv_grouped_library_summary
        "Connection tests, AI Search and support" -> R.string.tv_grouped_help_summary
        "Sign-in and paired devices" -> R.string.tv_grouped_devices_summary
        "Manage your household" -> R.string.tv_grouped_profiles_summary
        "Display mode and app language" -> R.string.tv_grouped_display_summary
        "System" -> R.string.tv_grouped_system_theme
        "Streaming & extensions" -> R.string.tv_grouped_menu_streaming_extensions
        "Sports Replays" -> R.string.tv_grouped_menu_sports_replays
        "Streaming services" -> R.string.tv_grouped_menu_streaming_services
        "Tracking accounts" -> R.string.tv_grouped_menu_tracking_accounts
        "Media servers & requests" -> R.string.tv_grouped_menu_servers_requests
        "Saved collections" -> R.string.tv_grouped_menu_saved_collections
        "App features" -> R.string.tv_grouped_menu_app_features
        "Connection tests" -> R.string.tv_grouped_menu_connection_tests
        "About & help" -> R.string.tv_grouped_menu_about_help
        "Additional sources" -> R.string.tv_grouped_menu_additional_sources
        "Kodi devices" -> R.string.tv_grouped_menu_kodi_devices
        "Video & sources" -> R.string.tv_grouped_menu_video_sources
        "Audio & subtitles" -> R.string.tv_grouped_menu_audio_subtitles
        "Advanced playback" -> R.string.tv_grouped_menu_advanced_playback
        "Background & spacing" -> R.string.tv_grouped_menu_background_spacing
        "Home & cards" -> R.string.tv_grouped_menu_home_cards
        "Browsing style" -> R.string.tv_grouped_menu_browsing_style
        "Episode badges" -> R.string.tv_grouped_menu_episode_badges
        "Profiles" -> R.string.settings_profiles
        "Episodes" -> R.string.settings_episodes
        "AI Search" -> R.string.tv_grouped_ai_search
        "Cloud backup" -> R.string.premium_cloud_backup
        else -> null
    }
    return (resource ?: auditedTvLabelResources[value])?.let { stringResource(it) }
        ?: auditedTvUiText(value) ?: parityLabel(value)
}
