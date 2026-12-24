package com.torve.android.ui.navigation

import com.torve.domain.model.ChannelContentType

internal fun ChannelContentType.playerMediaType(): String = when (this) {
    ChannelContentType.VOD_MOVIE -> "movie"
    ChannelContentType.VOD_SERIES -> "series"
    ChannelContentType.LIVE, ChannelContentType.UNKNOWN -> "live"
}
