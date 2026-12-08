package com.torve.android.ui.community

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.torve.android.R

// App-owned copy only; do not pass provider metadata or user input here.
@Composable
internal fun reviewedUiText(value: String): String? {
    val resource = when (value) {
        "Cancel sign-in" -> R.string.l10n_review_9effa0b74884
        "Working\u2026" -> R.string.l10n_review_5474eef8d0f1
        "Refresh servers" -> R.string.l10n_review_df6d3372456b
        "Sign in with Plex" -> R.string.l10n_review_bf7f8a232706

        "API key or access token" -> R.string.l10n_review_92aa396e819e
        "Add request site" -> R.string.l10n_review_e289be866c67
        "Add server manually" -> R.string.l10n_review_934b164829f7
        "Cast & Crew" -> R.string.l10n_review_13a13a2301f3
        "Change linked server" -> R.string.l10n_review_11c877b5b31c
        "Checking request site…" -> R.string.l10n_review_14d77867e56c
        "Choose season" -> R.string.l10n_review_9749c929ec92
        "Choose the server this Seerr site is set up for." -> R.string.l10n_review_06de76706078
        "Disconnect Plex account" -> R.string.l10n_review_38bdf780085c
        "Emby connections are available to signed-in adult profiles." -> R.string.l10n_review_d0366bcc105e
        "Emby server URL" -> R.string.l10n_review_1ba198d85169
        "Find movies, shows, channels, and addons across your sources." -> R.string.l10n_review_dfc81858cb9a
        "Find your servers, including servers shared with you." -> R.string.l10n_review_8b2163e1bd93
        "Getting a Plex sign-in code…" -> R.string.l10n_review_5076d3664a0e
        "Go to Show" -> R.string.l10n_review_13c2e69df1af
        "Hide manual setup" -> R.string.l10n_review_7797b2a58905
        "Jellyfin browsing and account connection" -> R.string.l10n_review_1e50247c9bbd
        "Jellyfin playback servers" -> R.string.l10n_review_a4bc8cc01e7d
        "Jellyfin server URL" -> R.string.l10n_review_348e7111534f
        "Link a media server" -> R.string.l10n_review_5b9e0ec3d6ce
        "Link media server" -> R.string.l10n_review_4cb059a1a998
        "Loading Plex servers…" -> R.string.l10n_review_3dcda837808f
        "Name this request site" -> R.string.l10n_review_af432b77944a
        "No items are available on this server." -> R.string.l10n_review_f18cff95a762
        "No matching titles. Try another search or filter." -> R.string.l10n_review_61e69c8741d8
        "On this server" -> R.string.l10n_review_eaed033c1ad1
        "On your phone, open plex.tv/link and enter this code." -> R.string.l10n_review_518ce55f5ec2
        "Open Plex sign-in" -> R.string.l10n_review_92b5f8495f32
        "Open Seerr setup" -> R.string.l10n_review_bd500ff2fc15
        "Open plex.tv/link and enter this code." -> R.string.l10n_review_15ccfb2ce839
        "Plex account connected" -> R.string.l10n_review_b12a5edbc1dc
        "Plex servers" -> R.string.l10n_review_5788a1be4731
        "Reconnect Plex account" -> R.string.l10n_review_b0110a33a65e
        "Remove browsing connection" -> R.string.l10n_review_95268c070530
        "Remove server" -> R.string.l10n_review_357349c91d60
        "Request from Seerr" -> R.string.l10n_review_14a5cbef0d25
        "Request sites and linked server names sync with this Torve profile. Sign in to each site on this device." -> R.string.l10n_review_71b8efbe9a47
        "Save Emby server" -> R.string.l10n_review_e6547c41aea6
        "Save Jellyfin server" -> R.string.l10n_review_5f8455d66d8c
        "Save Plex server" -> R.string.l10n_review_3bd566b253a2
        "Seasons & Episodes" -> R.string.l10n_review_f60d6615b70c
        "Seerr HTTPS URL" -> R.string.l10n_review_4c9d91117f19
        "Seerr request sites" -> R.string.l10n_review_f8130d0aaff6
        "Server name" -> R.string.l10n_review_21babfed6c38
        "Server name (optional)" -> R.string.l10n_review_d3c98458423e
        "Sign in to save Plex servers for this profile." -> R.string.l10n_review_db25688b10af
        "Sign out of this site" -> R.string.l10n_review_a705e9e54f42
        "Signing in…" -> R.string.l10n_review_8b9d3de8ae00
        "Start typing or pick a popular search" -> R.string.l10n_review_b9c2e777c9ef
        "This Plex server has been removed." -> R.string.l10n_review_730f4cfdfb83
        "Trailers & Extras" -> R.string.l10n_review_c4ec2be303e7
        "Unlink server" -> R.string.l10n_review_f1bef2e917bd
        "Updating Emby connection…" -> R.string.l10n_review_632f115f2dca
        "Waiting for Plex authorization…" -> R.string.l10n_review_426922f499f2
        "Watch trailer" -> R.string.l10n_review_606b29ebdb19
        else -> return null
    }
    return stringResource(resource)
}
