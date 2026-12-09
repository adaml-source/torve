package com.torve.android.ui.watchlist

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.torve.android.ui.components.mobileGlassSurface

@Composable internal fun Modifier.serverLibraryGlass(focused: Boolean, enabled: Boolean = true, cornerRadius: Dp = 12.dp): Modifier =
    mobileGlassSurface(shape = RoundedCornerShape(cornerRadius), selected = focused, enabled = enabled)

@Composable internal fun ServerLibraryHeroLayout(isSeries: Boolean, background: @Composable BoxScope.() -> Unit,
    foreground: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxWidth()) { background(); Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = foreground) }
}
