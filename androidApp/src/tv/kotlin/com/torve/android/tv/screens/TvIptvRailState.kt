package com.torve.android.tv.screens

import androidx.compose.runtime.mutableStateOf

internal object TvIptvRailState {
    val guideDate = mutableStateOf<String?>(null)
    val hideRail = mutableStateOf(false)
}
