package com.torve.data.account

import com.torve.data.auth.UserIdProvider
import com.torve.data.auth.withPersonalDataScope
import com.torve.domain.repository.DeviceLocalSettingsRepository
import com.torve.domain.repository.PreferencesRepository

class AccountAwarePreferencesRepository(
    private val localSettingsRepository: DeviceLocalSettingsRepository,
    private val accountSettingsRepository: AccountSettingsRepository,
    private val userIdProvider: UserIdProvider,
) : PreferencesRepository {
    companion object {
        // Opt in from the Fire TV application only. Never copy guest choices into an account.
        var fireTvGuestSettings = false
        internal val fireGuestKeys = com.torve.presentation.settings.OptionalAppFeature.availableEntries
            .map { it.preferenceKey }.toSet() + with(com.torve.presentation.settings.SettingsViewModel) {
                setOf(
                    KEY_MAX_QUALITY, KEY_MIN_QUALITY,
                    KEY_MAX_FILE_SIZE_MB, KEY_MIN_SOURCE_SIZE_PER_HOUR_MB,
                    KEY_HIDE_WATCHED, KEY_EXCLUDE_SEASON_PACKS,
                    KEY_MATCH_FRAME_RATE, KEY_KEEP_SUBTITLES_ABOVE_CONTROLS,
                    KEY_CACHED_ONLY, KEY_AUTO_PLAY_ENABLED,
                    KEY_CODEC_PREFERENCE, KEY_HDR_MODE,
                    KEY_AUTO_PLAY_NEXT_EPISODE, KEY_NEXT_EPISODE_MODE,
                    KEY_NEXT_EPISODE_PREPARATION_MODE, KEY_NEXT_EPISODE_PRELOAD_BUFFER_SECONDS,
                    KEY_NEXT_EPISODE_PRELOAD_MAX_MB, KEY_NEXT_EPISODE_PRELOAD_WIFI_ONLY,
                    KEY_SKIP_INTRO_MODE, KEY_SKIP_RECAP_MODE,
                    KEY_PLAY_NEXT_CREDITS_MODE, KEY_PROTECT_POST_CREDIT,
                    KEY_SMART_SEGMENT_DETECTION, KEY_SOURCE_LANGUAGE_MATCH_MODE,
                    KEY_UNKNOWN_SOURCE_SIZE_POLICY, KEY_UNKNOWN_SOURCE_LANGUAGE_POLICY,
                    KEY_SOURCE_FALLBACK_POLICY, KEY_AUTO_SOURCE_MODE,
                    KEY_ALLOW_4K_AUTO, KEY_PREFER_COMPATIBLE_CODECS,
                    KEY_TV_TRANSPORT_SKIP_ENABLED, KEY_TV_PROGRESSIVE_SKIP_ENABLED,
                    KEY_TV_SKIP_RESET_WINDOW_MS, KEY_TV_EXPLICIT_TIMELINE_SCRUB_ENABLED,
                    KEY_SEEK_STEP_SECONDS, KEY_SUBTITLES_ENABLED_DEFAULT,
                    KEY_PREFERRED_SUBTITLE_LANGUAGE, KEY_PREFERRED_AUDIO_LANGUAGE,
                    KEY_ALLOW_SUBTITLE_LANGUAGE_FALLBACK, KEY_RATING_PREFS,
                    KEY_RAIL_SPACING_DP, KEY_MOVIES_HERO, KEY_SHOWS_HERO,
                )
            }
    }

    // Public choices work before sign-in, but never become an account's
    // consent or expose that account's settings after signing out.
    private fun guestMetadataKey(key: String): String? = when (key) {
        com.torve.presentation.settings.SettingsViewModel.KEY_SHOW_REMAINING_EPISODES -> GUEST_EPISODE_BADGE_KEY
        com.torve.presentation.settings.SettingsViewModel.KEY_THEME_MODE -> GUEST_THEME_MODE_KEY
        com.torve.presentation.settings.SettingsViewModel.KEY_APP_LANGUAGE -> GUEST_APP_LANGUAGE_KEY
        com.torve.data.metadata.KEY_TMDB_CATALOGUE_ENABLED,
        com.torve.data.metadata.KEY_TMDB_ENRICHMENT_ENABLED -> "metadata_guest_$key"
        "web_replays_v1_settings", "web_replays_v1_cache", "web_replays_v1_history", "web_replays_v1_progress" -> "web_replays_guest_$key"
        in fireGuestKeys -> if (fireTvGuestSettings) "fire_guest_$key" else null
        else -> null
    }

    override suspend fun getString(key: String): String? {
        if (!userIdProvider.isSignedIn()) return guestMetadataKey(key)?.let { localSettingsRepository.getString(it) }
        return localSettingsRepository.getString(key)
    }

    override suspend fun getStrings(keys: Collection<String>): Map<String, String?> =
        if (userIdProvider.isSignedIn()) localSettingsRepository.getStrings(keys)
        else if (fireTvGuestSettings) {
            val mapped = keys.associateWith(::guestMetadataKey)
            val values = localSettingsRepository.getStrings(mapped.values.filterNotNull())
            mapped.mapValues { (_, key) -> key?.let(values::get) }
        } else keys.associateWith { getString(it) }

    override suspend fun setString(key: String, value: String) {
        if (!userIdProvider.isSignedIn()) {
            guestMetadataKey(key)?.let { localSettingsRepository.setString(it, value) }
            return
        }
        if (AccountSettingsSyncPolicy.isSharedKey(key)) saveShared(key, value)
        else localSettingsRepository.setString(key, value)
    }

    override suspend fun remove(key: String) {
        if (!userIdProvider.isSignedIn()) {
            guestMetadataKey(key)?.let { localSettingsRepository.remove(it) }
            return
        }
        if (AccountSettingsSyncPolicy.isSharedKey(key)) saveShared(key, null)
        else localSettingsRepository.remove(key)
    }

    private suspend fun saveShared(key: String, value: String?) {
        userIdProvider.withPersonalDataScope {
            val account = userIdProvider.currentUserIdOrNull() ?: return@withPersonalDataScope
            val profile = userIdProvider.currentProfileId()
            val remoteKey = if (profile == "default") key else "profilepref_v1:$profile:$key"
            accountSettingsRepository.saveSharedSetting(account, remoteKey, value)
        }
    }
}

internal const val GUEST_EPISODE_BADGE_KEY = "appearance_guest_show_remaining_episodes"

internal const val GUEST_THEME_MODE_KEY = "appearance_guest_theme_mode"
internal const val GUEST_APP_LANGUAGE_KEY = "appearance_guest_app_language"
