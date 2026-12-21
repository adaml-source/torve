package com.torve.domain.integrations

actual enum class IntegrationSecretKey {
    TRAKT_TOKENS,
    TRAKT_ACCESS_TOKEN,
    TRAKT_REFRESH_TOKEN,
    TRAKT_CLIENT_SECRET,
    TRAKT_CONNECTION_SCOPE,
    DEBRID_API_KEY,              // legacy single-key (migration only)
    DEBRID_API_KEY_REAL_DEBRID,
    DEBRID_API_KEY_ALL_DEBRID,
    DEBRID_API_KEY_PREMIUMIZE,
    DEBRID_API_KEY_TORBOX,
    DEBRID_RD_REFRESH_TOKEN,
    DEBRID_RD_CLIENT_ID,
    DEBRID_RD_CLIENT_SECRET,
    SIMKL_ACCESS_TOKEN,
    /** User-supplied NAS/WebDAV credentials; device-only and profile-scoped. */
    WEBDAV_CONNECTION,
    JELLYFIN_API_KEY,
    PLEX_ACCESS_TOKEN,
    SEERR_API_KEY,
    SONARR_API_KEY,
    RADARR_API_KEY,
    PROWLARR_API_KEY,
    BAZARR_API_KEY,
    TDARR_API_KEY,
    CLAUDE_API_KEY,
    CHATGPT_API_KEY,
    GEMINI_API_KEY,
    PERPLEXITY_API_KEY,
    DEEPSEEK_API_KEY,
    MDBLIST_API_KEY,
    OMDB_API_KEY,
    OPENSUBTITLES_API_KEY,
    PANDA_TOKEN,
    /**
     * Panda per-config management token. Always persisted as DEVICE_ONLY: a
     * compromised Torve account must not leak write access to Panda configs.
     * Keyed by the server-issued `config_id` via the [IntegrationSecretStore]
     * subKey parameter so multiple Panda configs can coexist per install.
     */
    PANDA_MANAGEMENT_TOKEN,
    /**
     * Base URL of the user's NzbDAV instance, e.g. `https://nzbdav.example.com`.
     * Forwarded to the Torve backend — the app never speaks NzbDAV directly.
     */
    NZBDAV_BASE_URL,
    /**
     * API key for the user's NzbDAV instance. Forwarded to the backend on
     * save; after that the backend owns the credential and the app only
     * reads a sanitized status.
     */
    NZBDAV_API_KEY,
    /**
     * Local cache of Panda's NZB indexer API keys. Panda's read API
     * always returns indexer apiKeys as `[redacted]`, so the desktop's
     * Adult / Sports / Movies-via-Usenet tabs (which talk to the
     * Newznab indexer directly, not via Panda) lose access to the key
     * across restarts. We mirror the user-typed value here on save and
     * prefer it over the redacted server response on hydrate. SubKey is
     * `<indexerType>|<indexerUrl>` so multiple indexers coexist.
     */
    PANDA_INDEXER_API_KEY,
    /**
     * Same role as [PANDA_INDEXER_API_KEY] for the Panda download
     * client (e.g. TorBox API key). SubKey is `<downloadClientType>`.
     */
    PANDA_DOWNLOAD_CLIENT_API_KEY,
    /** Local cache of the Panda download client password (NZBget /
     *  SABnzbd self-hosted creds). SubKey is `<downloadClientType>`. */
    PANDA_DOWNLOAD_CLIENT_PASSWORD,
    /** Local cache of the Panda usenet provider password (Easynews /
     *  generic NNTP). SubKey is `<usenetProviderType>`. */
    PANDA_USENET_PASSWORD,
}
