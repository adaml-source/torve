package com.torve.android.tv.components

import com.torve.android.tv.components.tvSettingsLabel as localizedUiText

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import com.torve.android.tv.screens.fireSettings
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Color
import com.torve.android.ui.theme.Obsidian
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import com.torve.android.tv.tvSafeArea
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.torve.android.R
import com.torve.android.tv.nav.TvRoutes
import com.torve.android.tv.nav.TvTopDestination
import com.torve.android.tv.settings.rememberTvReduceMotionPreference
import com.torve.android.ui.theme.Amber
import com.torve.android.ui.theme.Snow
import kotlinx.coroutines.delay

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TvNavRail(
    destinations: List<TvTopDestination>,
    enabledRoutes: Set<String> = destinations.mapTo(linkedSetOf()) { it.route },
    selectedRoute: String,
    activeRoute: String = selectedRoute,
    isExpanded: Boolean,
    railFocusRequester: FocusRequester,
    preferredEntryRoute: String? = null,
    preferredEntryRequestNonce: Int = 0,
    onRailFocusChanged: (Boolean) -> Unit,
    onPreferredEntryRouteConsumed: () -> Unit = {},
    onMoveToContent: (String) -> Unit,
    onConfirm: (String) -> Unit = {},
    onHighlight: (String) -> Unit = {},
    onNavigate: (String) -> Unit,
    navigateOnFocus: Boolean = false,
    settingsNeedAttention: Boolean = false,
    isVisible: Boolean = true,
    isFocusEnabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    // Keep requesters stable by route when optional entries are removed or restored.
    val itemRequesters = remember { mutableMapOf<String, FocusRequester>() }
    destinations.forEach { dest -> itemRequesters.getOrPut(dest.route) { FocusRequester() } }
    val visibleDestinations = destinations.filter { it.route in enabledRoutes }
    val availableRoutes = visibleDestinations.map { it.route }

    fun neighborRoute(route: String, delta: Int): String? {
        val size = availableRoutes.size
        if (size <= 0) return null
        val index = availableRoutes.indexOf(route).takeIf { it >= 0 } ?: 0
        val neighborIndex = ((index + delta) % size + size) % size
        return availableRoutes[neighborIndex]
    }

    val currentActiveRoute by rememberUpdatedState(activeRoute)
    val currentSelectedRoute by rememberUpdatedState(selectedRoute)
    val currentPreferredEntryRoute by rememberUpdatedState(preferredEntryRoute)
    val currentEnabledRoutes by rememberUpdatedState(enabledRoutes)
    var railHasFocus by remember { mutableStateOf(false) }
    var lastFocusedRoute by remember { mutableStateOf(preferredEntryRoute ?: activeRoute) }
    val labelSlotRoute = (if (railHasFocus) lastFocusedRoute else selectedRoute).takeIf { it in enabledRoutes }
        ?: selectedRoute.takeIf { it in enabledRoutes }
        ?: availableRoutes.firstOrNull()
    val reduceMotion = rememberTvReduceMotionPreference()
    val menuAlpha by animateFloatAsState(
        targetValue = if (isVisible) 1f else 0f,
        animationSpec = tween(if (reduceMotion || !isFocusEnabled) 0 else 160),
        label = "mainMenuAlpha",
    )
    val safe = tvSafeArea()
    Row(
        modifier = modifier.fillMaxWidth().padding(top = safe.navigationOffset).height(52.dp).alpha(menuAlpha)
            .padding(horizontal = safe.horizontal).zIndex(4f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Image(painterResource(R.drawable.torve_wordmark), "Torve", Modifier.width(90.dp).height(28.dp))
        Row(
            modifier = Modifier.weight(1f)
                .testTag("tv_nav_rail_panel")
                .horizontalScroll(rememberScrollState())
                .focusRequester(railFocusRequester)
                .onFocusChanged {
                    railHasFocus = it.hasFocus
                    onRailFocusChanged(it.hasFocus)
                }
                .focusProperties {
                    enter = enter@{ direction ->
                        if (!isFocusEnabled || !isVisible || direction == FocusDirection.Down) return@enter FocusRequester.Cancel
                        currentPreferredEntryRoute
                            ?.takeIf { it in currentEnabledRoutes }
                            ?.let(itemRequesters::get)
                            ?: currentActiveRoute.takeIf { it in currentEnabledRoutes }?.let(itemRequesters::get)
                            ?: currentSelectedRoute.takeIf { it in currentEnabledRoutes }?.let(itemRequesters::get)
                            ?: FocusRequester.Default
                    }
                }
                .focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            visibleDestinations.forEach { destination ->
                key(destination.route) {
                    val enabled = destination.route in enabledRoutes
                    val currentRequester = itemRequesters.getValue(destination.route)
                    val previousRequester = neighborRoute(destination.route, -1)
                        ?.let { itemRequesters[it] }
                        ?: currentRequester
                    val nextRequester = neighborRoute(destination.route, 1)
                        ?.let { itemRequesters[it] }
                        ?: currentRequester
                    val isCurrentRoute = labelSlotRoute == destination.route
                    TvNavRailItem(
                        destination = destination,
                        selected = isCurrentRoute,
                        enabled = enabled,
                        needsAttention = settingsNeedAttention && destination.route == TvRoutes.SETTINGS,
                        modifier = Modifier
                            .height(38.dp)
                            .focusRequester(currentRequester)
                            .alpha(if (enabled) 1f else 0f)
                            .focusProperties {
                                canFocus = enabled && isFocusEnabled && isVisible
                                left = previousRequester
                                right = nextRequester
                                up = FocusRequester.Cancel
                            },
                        onMoveDown = { onMoveToContent(destination.route) },
                        onClick = {
                            if (fireSettings && settingsNeedAttention && destination.route == TvRoutes.SETTINGS)
                                onConfirm(destination.route)
                            else onMoveToContent(destination.route)
                        },
                        onItemFocused = {
                            if (!enabled) return@TvNavRailItem
                            lastFocusedRoute = destination.route
                            val preferredRoute = currentPreferredEntryRoute
                            if (preferredRoute != null) {
                                if (destination.route == preferredRoute) {
                                    onPreferredEntryRouteConsumed()
                                } else if (railHasFocus) {
                                    return@TvNavRailItem
                                }
                            }
                            onHighlight(destination.route)
                            if (navigateOnFocus) {
                                onNavigate(destination.route)
                            }
                        },
                    )
                }
            }
        }
        val guideDate = if (activeRoute == TvRoutes.IPTV)
            com.torve.android.tv.screens.TvIptvRailState.guideDate.value else null
        if (guideDate != null) Text(guideDate, color = Snow, fontSize = 12.sp, maxLines = 1)
        else androidx.compose.ui.viewinterop.AndroidView(
            factory = { context -> android.widget.TextClock(context).apply {
                format24Hour = "HH:mm"
                format12Hour = "h:mm a"
                textSize = 12f
                setTextColor(android.graphics.Color.WHITE)
            } },
        )
    }

    var prevRailHasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(railHasFocus) {
        if (railHasFocus && !prevRailHasFocus) {
            val preferred = currentPreferredEntryRoute
                ?.takeIf { it in currentEnabledRoutes }
                ?.let(itemRequesters::get)
                ?: currentActiveRoute.takeIf { it in currentEnabledRoutes }?.let(itemRequesters::get)
                ?: currentSelectedRoute.takeIf { it in currentEnabledRoutes }?.let(itemRequesters::get)
            val fallback = availableRoutes.firstOrNull()?.let { itemRequesters[it] }
            runCatching {
                when {
                    preferred != null -> preferred.requestFocus()
                    fallback != null -> fallback.requestFocus()
                }
            }
        }
        prevRailHasFocus = railHasFocus
    }

    LaunchedEffect(preferredEntryRoute, preferredEntryRequestNonce, isFocusEnabled) {
        if (!isFocusEnabled) return@LaunchedEffect
        val route = preferredEntryRoute ?: return@LaunchedEffect
        if (route !in enabledRoutes) return@LaunchedEffect
        val requester = itemRequesters[route] ?: return@LaunchedEffect
        // The root may already have moved focus synchronously before this
        // request was composed. A focused tab won't fire onFocusChanged again.
        repeat(3) {
            if (currentPreferredEntryRoute != route) return@LaunchedEffect
            if (railHasFocus && lastFocusedRoute == route) {
                onPreferredEntryRouteConsumed()
                return@LaunchedEffect
            }
            runCatching { requester.requestFocus() }
            androidx.compose.runtime.withFrameNanos { }
        }
    }
}

@Composable
private fun TvNavRailItem(
    destination: TvTopDestination,
    selected: Boolean,
    enabled: Boolean,
    needsAttention: Boolean = false,
    onMoveDown: () -> Unit,
    onClick: () -> Unit,
    onItemFocused: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    var keyDownReceivedHere by remember { mutableStateOf(false) }
    val label = shortNavLabel(destination)
    val color = if (focused) Obsidian else if (selected) Snow else Snow.copy(alpha = .8f)
    val alert = fireSettings && needsAttention
    val accessibleLabel = stringResource(destination.labelResId) +
        if (alert) " · " + localizedUiText("Connection tests") + " · " + localizedUiText("Needs attention") else ""
    Box(
        modifier = modifier
            .widthIn(min = if (destination.route == TvRoutes.SETTINGS) 40.dp else if (destination.route == TvRoutes.JELLYFIN) 104.dp else 82.dp)
            .zIndex(if (focused) 2f else 0f)
            .testTag("tv_nav_item_${destination.route}")
            .semantics { contentDescription = accessibleLabel }
            .onFocusChanged {
                val wasFocused = focused
                focused = it.isFocused
                if (it.isFocused && !wasFocused) keyDownReceivedHere = false
                if (it.isFocused && !wasFocused) onItemFocused()
            }
            .onPreviewKeyEvent { event ->
                if (!enabled) return@onPreviewKeyEvent false
                when {
                    event.key == Key.DirectionDown && event.type == KeyEventType.KeyDown -> {
                        onMoveDown()
                        true
                    }
                    event.key == Key.DirectionDown && event.type == KeyEventType.KeyUp -> true
                    (event.key == Key.Enter || event.key == Key.DirectionCenter) &&
                        event.type == KeyEventType.KeyDown -> {
                        keyDownReceivedHere = true
                        true
                    }
                    (event.key == Key.Enter || event.key == Key.DirectionCenter) &&
                        event.type == KeyEventType.KeyUp -> {
                        if (keyDownReceivedHere) {
                            keyDownReceivedHere = false
                            if (alert) onClick() else onMoveDown()
                        }
                        true
                    }
                    else -> false
                }
            }
            .clickable(
                enabled = enabled,
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.height(38.dp).testTag("tv_nav_bubble_${destination.route}")
            .then(if (focused) Modifier.border(2.dp, Amber, CircleShape) else Modifier)
            .padding(4.dp)
            .background(if (focused && !alert) Snow else Color.Transparent, CircleShape)
            .padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center) {
            if (destination.route == TvRoutes.SETTINGS) {
                Icon(destination.icon, null, tint = if (alert) Color(0xFFFF555B) else color, modifier = Modifier.size(21.dp))
                if (needsAttention && !fireSettings) Box(Modifier.align(Alignment.TopEnd).size(7.dp).background(Color.Red, CircleShape))
            } else {
                Text(label, color = color, fontSize = 14.sp, lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (selected && !focused) Box(Modifier.align(Alignment.BottomCenter).width(28.dp).height(2.dp).background(Amber, CircleShape))
        }
    }
}

@Composable
private fun shortNavLabel(destination: TvTopDestination): String = when (destination.route) {
    TvRoutes.HOME -> stringResource(R.string.nav_home)
    TvRoutes.SHOWS -> stringResource(R.string.tv_nav_shows_compact)
    TvRoutes.IPTV -> stringResource(R.string.nav_live_tv)
    TvRoutes.JELLYFIN -> stringResource(if (LocalDensity.current.fontScale > 1.1f)
        R.string.tv_nav_servers_short else destination.labelResId)
    TvRoutes.LIBRARY -> stringResource(R.string.tv_nav_library_compact)
    TvRoutes.SETTINGS -> stringResource(R.string.tv_nav_settings_compact)
    else -> stringResource(destination.labelResId)
}
