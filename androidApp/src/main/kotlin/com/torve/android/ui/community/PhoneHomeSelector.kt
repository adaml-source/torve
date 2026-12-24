package com.torve.android.ui.community

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.torve.android.R
import com.torve.android.ui.theme.menuPanelColor

@Composable
fun PhoneHomeSelector(selected: String, onSelect: (String) -> Unit) {
    if (selected !in setOf("movies", "tv_shows")) return
    val roomyLabels = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.15f ||
        androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 360
    if (roomyLabels) Text(stringResource(R.string.nav_browse), style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(start = 16.dp, top = 8.dp))
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
        .selectableGroup().testTag("home_content_selector"), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!roomyLabels) Text(stringResource(R.string.nav_browse), style = MaterialTheme.typography.titleLarge,
            maxLines = 1, modifier = Modifier.weight(1f))
        listOf("movies" to R.string.nav_movies, "tv_shows" to R.string.nav_tv_shows).forEach { (route, label) ->
            val active = selected == route
            Box((if (roomyLabels) Modifier.weight(1f) else Modifier).heightIn(min = 48.dp).clip(CircleShape)
                .selectable(selected = active, role = Role.Tab, onClick = { onSelect(route) })
                .testTag("home_content_$route"), contentAlignment = Alignment.Center) {
                Text(stringResource(label), style = MaterialTheme.typography.labelLarge,
                    color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.background(if (active) MaterialTheme.colorScheme.primary else menuPanelColor(), CircleShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}
