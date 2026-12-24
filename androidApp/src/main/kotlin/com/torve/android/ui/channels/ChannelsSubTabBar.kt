package com.torve.android.ui.channels

import com.torve.android.ui.community.parityLabel as localizedUiText

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.torve.presentation.channels.ChannelsSubTab

private val tabs = listOf(
    ChannelsSubTab.LIVE to "LIVE",
    ChannelsSubTab.MOVIES to "VOD",
    ChannelsSubTab.FAVOURITES to "SAVED",
    ChannelsSubTab.GUIDE to "GUIDE",
)

@Composable
fun ChannelsSubTabBar(
    selectedTab: ChannelsSubTab,
    onTabSelected: (ChannelsSubTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { (tab, label) ->
            val selected = tab == selectedTab
            val textColor by animateColorAsState(
                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                animationSpec = tween(200),
                label = "tab_text",
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .selectable(
                        selected = selected, role = Role.Tab,
                        onClick = { onTabSelected(tab) },
                    )
                    .heightIn(min = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = localizedUiText(label),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = textColor,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
                Spacer(Modifier.size(24.dp, 2.dp).background(if (selected) textColor else Color.Transparent))
            }
        }
    }
}
