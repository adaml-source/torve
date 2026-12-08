package com.torve.android.ui.watchlist

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.torve.android.tv.components.tvLiquidGlass
import com.torve.android.tv.screens.TvDetailsHeroLayout

@Composable internal fun Modifier.serverLibraryGlass(focused: Boolean, enabled: Boolean = true, cornerRadius: Dp = 12.dp): Modifier =
    tvLiquidGlass(focused = focused, enabled = enabled, cornerRadius = cornerRadius, focusScale = 1.015f)

@Composable internal fun ServerLibraryHeroLayout(isSeries: Boolean, background: @Composable BoxScope.() -> Unit,
    foreground: @Composable ColumnScope.() -> Unit) = TvDetailsHeroLayout(isSeries, background, foreground)
