package com.torve.desktop.ui.v2.nav

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.torve.desktop.ui.l10n.ds
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.torve.desktop.ui.theme.TorveDesktopThemeTokens

@Composable
fun V2NavRail(
    currentDestination: V2Destination,
    onSelectDestination: (V2Destination) -> Unit,
    onOpenSettings: () -> Unit,
    expanded: Boolean = false,
    onSources: () -> Unit = onOpenSettings,
    account: @Composable () -> Unit = {},
    isSettingsActive: Boolean = false,
    adultModeEnabled: Boolean = false,
    optionalFeatures: com.torve.presentation.settings.OptionalAppFeatures = com.torve.presentation.settings.OptionalAppFeatures(),
    modifier: Modifier = Modifier,
) {
    val colors = TorveDesktopThemeTokens.colors
    val appIcon = remember { loadAppIcon() }
    val destinations = listOf(
        V2Destination.HOME, V2Destination.SEARCH, V2Destination.MOVIES, V2Destination.TV_SHOWS,
        V2Destination.LIVE_TV, V2Destination.REPLAYS, V2Destination.LIBRARY, V2Destination.RECORDINGS, V2Destination.ADULT,
    ).filter { it != V2Destination.ADULT || adultModeEnabled }
        .filter { optionalFeatures.channels || (it != V2Destination.LIVE_TV && it != V2Destination.RECORDINGS) }
    if (expanded) {
        Column(
            modifier.width(184.dp).fillMaxHeight().background(colors.shellBackground)
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 22.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.padding(start = 10.dp, bottom = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                    appIcon?.let { Image(it, null, Modifier.size(29.dp)) }
                    Text("  T O R V E", color = colors.textPrimary, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.weight(1f))
                }
                destinations.forEach { dest ->
                    if (dest == V2Destination.LIBRARY) Spacer(Modifier.height(16.dp))
                    RailButton(dest.icon, ds(if (dest == V2Destination.LIVE_TV) "Live TV" else dest.label),
                        currentDestination == dest && !isSettingsActive) { onSelectDestination(dest) }
                }
                Spacer(Modifier.height(24.dp))
                RailButton(Icons.Filled.Storage, ds("Sources"), false, onSources)
                RailButton(Icons.Filled.Settings, ds("Settings"), isSettingsActive, onOpenSettings)
            }
            Box(Modifier.padding(top = 8.dp, bottom = 16.dp)) { account() }
        }
        return
    }

    Box(modifier.width(52.dp).fillMaxHeight().background(colors.shellBackground)) {
        Column(
            modifier = Modifier.fillMaxHeight().padding(start = 7.dp, bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Box(contentAlignment = Alignment.Center) {
                    if (appIcon != null) {
                        Image(appIcon, "Torve", Modifier.size(30.dp).clip(CircleShape), contentScale = ContentScale.Crop)
                    } else {
                        Surface(Modifier.size(30.dp), color = colors.accent, shape = CircleShape) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("T", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Black, color = Color.Black)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                destinations.forEach { dest ->
                    NavIcon(dest.icon, ds(if (dest == V2Destination.LIVE_TV) "Live TV" else dest.label),
                        dest == currentDestination && !isSettingsActive) { onSelectDestination(dest) }
                    Spacer(Modifier.height(2.dp))
                }
                Spacer(Modifier.height(12.dp))
                NavIcon(Icons.Filled.Storage, ds("Sources"), false, onSources)
                NavIcon(Icons.Filled.Settings, ds("Settings"), isSettingsActive, onOpenSettings)
            }
            Spacer(Modifier.height(8.dp))
            account()
        }
    }
}

@Composable
private fun RailButton(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = TorveDesktopThemeTokens.colors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val tint = if (selected) colors.accent else colors.textPrimary.copy(alpha = if (hovered) 1f else .82f)
    Row(
        Modifier.width(160.dp).clip(RoundedCornerShape(8.dp))
            .background(tint.copy(alpha = if (selected) .13f else if (hovered) .08f else 0f))
            .hoverable(interaction).clickable(onClick = onClick).padding(horizontal = 13.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, null, Modifier.size(19.dp), tint = tint)
        Text(label, color = tint, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun NavIcon(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = TorveDesktopThemeTokens.colors
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val containerAlpha by animateFloatAsState(
        targetValue = when {
            selected -> .85f
            hovered -> 0.18f
            else -> 0f
        },
        animationSpec = tween(durationMillis = 140),
        label = "navHoverAlpha",
    )
    val borderAlpha by animateFloatAsState(
        targetValue = if (hovered || selected) 1f else 0f,
        animationSpec = tween(durationMillis = 140),
        label = "navBorderAlpha",
    )
    Surface(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .hoverable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
        color = if (selected) colors.accent.copy(alpha = .14f) else colors.fieldSurface.copy(alpha = containerAlpha),
        shape = CircleShape,
        border = androidx.compose.foundation.BorderStroke(
            if (hovered) 1.5.dp else 1.dp,
            colors.accent.copy(alpha = borderAlpha),
        ),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                icon, label, Modifier.size(18.dp),
                tint = if (selected) colors.accent else colors.textPrimary.copy(alpha = .8f),
            )
        }
    }
}

private fun loadAppIcon(): ImageBitmap? = runCatching {
    Thread.currentThread().contextClassLoader.getResourceAsStream("torve_icon.png")?.readBytes()
        ?.let { org.jetbrains.skia.Image.makeFromEncoded(it).toComposeImageBitmap() }
}.getOrNull()
