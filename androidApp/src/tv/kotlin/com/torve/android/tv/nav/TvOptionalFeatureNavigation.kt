package com.torve.android.tv.nav

import com.torve.presentation.settings.OptionalAppFeature
import com.torve.presentation.settings.OptionalAppFeatures

internal fun optionalFeatureForTvRoute(route: String): OptionalAppFeature? = when (route) {
    TvRoutes.SPORTS -> OptionalAppFeature.SPORTS
    TvRoutes.IPTV -> OptionalAppFeature.CHANNELS
    else -> null
}

internal fun enabledTvNavigationRoutes(
    allRoutes: List<String>,
    features: OptionalAppFeatures,
    loaded: Boolean,
    serverConfigured: Boolean = false,
    respectLivePreference: Boolean = false,
): List<String> = allRoutes.filter { route ->
    when (route) {
        TvRoutes.SPORTS -> false
        TvRoutes.IPTV -> !respectLivePreference || !loaded || features.channels
        TvRoutes.JELLYFIN -> loaded && serverConfigured
        else -> true
    }
}
