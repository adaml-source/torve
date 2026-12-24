package com.torve.android.tv.screens

import com.torve.android.tv.components.tvSettingsLabel as localizedUiText

import com.torve.android.tv.components.tvLiquidGlass

import com.torve.android.tv.components.tvGlassControl
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.List
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.zIndex
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.torve.android.R
import com.torve.android.ui.theme.Amber
import com.torve.android.ui.theme.AmberSubtle
import com.torve.android.ui.theme.Ash
import com.torve.android.ui.theme.Badge1080p
import com.torve.android.ui.theme.Badge4K
import com.torve.android.ui.theme.Badge720p
import com.torve.android.ui.theme.BadgeSD
import com.torve.android.ui.theme.Charcoal
import com.torve.android.ui.theme.Graphite
import com.torve.android.ui.theme.Obsidian
import com.torve.android.ui.theme.Silver
import com.torve.android.ui.theme.Snow
import com.torve.android.ui.theme.Steel
import com.torve.domain.model.Channel
import com.torve.domain.model.ChannelCategory
import com.torve.presentation.channels.ChannelsFilterType
import com.torve.presentation.channels.ChannelsSortType
import com.torve.util.DisplayTextDecoder
import com.torve.android.ui.channels.channelCategoryLabel
import java.text.NumberFormat
import java.util.Calendar
import java.util.Locale

@Composable
internal fun TvIptvControlChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    Text(
        text = localizedUiText(label),
        color = if (focused) Snow else Silver,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .tvGlassControl(focused, cornerRadius = 16.dp)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

internal fun filterLabel(filter: ChannelsFilterType): String = when (filter) {
    ChannelsFilterType.ALL -> "All"
    ChannelsFilterType.HD -> "HD"
    ChannelsFilterType.FHD -> "FHD"
    ChannelsFilterType.UHD -> "UHD"
    ChannelsFilterType.FAVORITES -> "Favorites"
}

internal fun sortLabel(sort: ChannelsSortType): String = when (sort) {
    ChannelsSortType.DEFAULT -> "Default"
    ChannelsSortType.NAME_AZ -> "A-Z"
    ChannelsSortType.NAME_ZA -> "Z-A"
    ChannelsSortType.RECENTLY_ADDED -> "Recent"
}

internal fun nextFilter(filter: ChannelsFilterType): ChannelsFilterType = when (filter) {
    ChannelsFilterType.ALL -> ChannelsFilterType.HD
    ChannelsFilterType.HD -> ChannelsFilterType.FHD
    ChannelsFilterType.FHD -> ChannelsFilterType.UHD
    ChannelsFilterType.UHD -> ChannelsFilterType.FAVORITES
    ChannelsFilterType.FAVORITES -> ChannelsFilterType.ALL
}

internal fun nextSort(sort: ChannelsSortType): ChannelsSortType = when (sort) {
    ChannelsSortType.DEFAULT -> ChannelsSortType.NAME_AZ
    ChannelsSortType.NAME_AZ -> ChannelsSortType.NAME_ZA
    ChannelsSortType.NAME_ZA -> ChannelsSortType.RECENTLY_ADDED
    ChannelsSortType.RECENTLY_ADDED -> ChannelsSortType.DEFAULT
}

internal fun channelMatchesCountryFilter(
    channel: Channel,
    selectedCountries: Set<String>,
    categoryCountry: String? = null,
): Boolean = selectedCountries.isEmpty() || selectedCountries.any { tvChannelMatchesCountry(channel, it, categoryCountry) }

internal fun countryGroupKey(country: String): String {
    val first = country.trim().firstOrNull()?.uppercaseChar() ?: return "#"
    return if (first.isLetter()) first.toString() else "#"
}

internal fun countrySearchText(country: String): String {
    val normalized = country.trim()
    if (normalized.isBlank()) return ""
    val upper = normalized.uppercase()
    val resolved = resolveCountryName(normalized)?.lowercase().orEmpty()
    return "$normalized $upper $resolved".lowercase()
}

internal fun resolveCountryName(country: String): String? {
    val normalized = country.trim()
    val upper = normalized.uppercase()
    return when {
        upper.length == 2 && upper.all { it.isLetter() } -> {
            val locale = Locale("", upper)
            locale.getDisplayCountry(Locale.ENGLISH)
                .trim()
                .takeIf { it.isNotBlank() && !it.equals(upper, ignoreCase = true) }
        }

        upper.length == 3 && upper.all { it.isLetter() } -> {
            val iso2 = ISO3_TO_ISO2[upper] ?: return null
            val locale = Locale("", iso2)
            locale.getDisplayCountry(Locale.ENGLISH)
                .trim()
                .takeIf { it.isNotBlank() && !it.equals(iso2, ignoreCase = true) }
        }

        else -> null
    }
}

internal fun countryPrimaryLabel(country: String): String {
    val normalized = country.trim()
    return if (normalized.length in 2..3 && normalized.all { it.isLetter() }) {
        normalized.uppercase()
    } else {
        normalized
    }
}

internal val ISO3_TO_ISO2: Map<String, String> = Locale.getISOCountries()
    .mapNotNull { iso2 ->
        val iso3 = runCatching { Locale("", iso2).isO3Country.uppercase() }.getOrNull()
        if (iso3.isNullOrBlank()) null else (iso3 to iso2)
    }
    .toMap()

internal fun alignedHalfHour(now: Long): Long {
    val cal = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.MINUTE, if (get(Calendar.MINUTE) < 30) 0 else 30)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    return cal.timeInMillis
}

internal fun consumeSearchInput(
    event: KeyEvent,
    query: String,
    onQueryChange: (String) -> Unit,
): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    return when (event.key) {
        Key.Backspace -> {
            if (query.isNotEmpty()) {
                onQueryChange(query.dropLast(1))
                true
            } else {
                false
            }
        }

        Key.Spacebar -> {
            onQueryChange("$query ")
            true
        }

        else -> {
            val keyCode = event.key.keyCode.toInt()
            val unicode = android.view.KeyCharacterMap
                .load(android.view.KeyCharacterMap.VIRTUAL_KEYBOARD)
                .get(keyCode, 0)
            if (unicode > 0) {
                val c = unicode.toChar()
                if (!c.isISOControl()) {
                    onQueryChange("$query$c")
                    true
                } else {
                    false
                }
            } else {
                false
            }
        }
    }
}

@Composable
internal fun TvCountryFilterOverlay(
    availableCountries: List<String>,
    selectedCountries: Set<String>,
    onToggleCountry: (String) -> Unit,
    onSelectAll: () -> Unit,
    onSetCountries: (Set<String>) -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    var countrySearchQuery by rememberSaveable { mutableStateOf("") }
    val firstItemFocus = remember { FocusRequester() }
    val filteredCountries = remember(availableCountries, countrySearchQuery) {
        val query = countrySearchQuery.trim()
        if (query.isBlank()) {
            availableCountries
        } else {
            availableCountries.filter { countrySearchText(it).contains(query, ignoreCase = true) }
        }
    }
    val groupedCountries = remember(filteredCountries) {
        filteredCountries
            .groupBy { countryGroupKey(it) }
            .toSortedMap()
            .entries
            .toList()
    }
    LaunchedEffect(groupedCountries) {
        if (groupedCountries.isNotEmpty()) {
            try { firstItemFocus.requestFocus() } catch (_: IllegalStateException) { }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Obsidian.copy(alpha = 0.94f))
            .padding(horizontal = 52.dp, vertical = 34.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Charcoal.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
                .border(1.dp, Steel.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
                .onPreviewKeyEvent { event ->
                    consumeSearchInput(
                        event = event,
                        query = countrySearchQuery,
                        onQueryChange = { countrySearchQuery = it },
                    )
                }
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.tv_iptv_country_filter_title),
                style = MaterialTheme.typography.titleLarge,
                color = Snow,
                fontWeight = FontWeight.SemiBold,
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TvIptvControlChip(
                    label = stringResource(R.string.tv_iptv_country_select_all),
                    onClick = onSelectAll,
                )
                TvIptvControlChip(
                    label = stringResource(R.string.tv_iptv_country_clear_all),
                    onClick = onClearAll,
                )
                TvIptvControlChip(
                    label = stringResource(R.string.tv_iptv_country_include_visible),
                    onClick = {
                        if (filteredCountries.isNotEmpty()) {
                            onSetCountries(filteredCountries.toSet())
                        }
                    },
                )
                TvIptvControlChip(
                    label = stringResource(R.string.common_done),
                    onClick = onDismiss,
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TvIptvControlChip(
                    label = if (countrySearchQuery.isBlank()) {
                        stringResource(R.string.tv_iptv_country_search_prompt)
                    } else {
                        stringResource(R.string.tv_iptv_country_search_query, countrySearchQuery)
                    },
                    onClick = { countrySearchQuery = "" },
                )
                Text(
                    text = "${filteredCountries.size}/${availableCountries.size}",
                    color = Silver,
                    style = MaterialTheme.typography.labelMedium,
                )
            }

            if (groupedCountries.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.tv_iptv_country_no_results),
                        color = Silver,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    groupedCountries.forEachIndexed { groupIndex, (groupKey, countries) ->
                        item(key = "country_group_$groupKey") {
                            Text(
                                text = groupKey,
                                color = Ash,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                            )
                        }

                        itemsIndexed(countries, key = { _, code -> "country_${groupKey}_$code" }) { index, code ->
                            val selected = code in selectedCountries
                            var focused by remember { mutableStateOf(false) }
                            val countryBorderColor by animateColorAsState(
                                targetValue = when {
                                    focused -> Amber
                                    selected -> Amber.copy(alpha = 0.45f)
                                    else -> Color.Transparent
                                },
                                label = "countryBorder",
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (groupIndex == 0 && index == 0) {
                                            Modifier.focusRequester(firstItemFocus)
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .onFocusChanged { focused = it.isFocused }
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = { onToggleCountry(code) },
                                    )
                                    .border(
                                        2.dp,
                                        countryBorderColor,
                                        RoundedCornerShape(10.dp),
                                    )
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        when {
                                            focused -> Amber.copy(alpha = 0.2f)
                                            selected -> AmberSubtle
                                            else -> Graphite.copy(alpha = 0.5f)
                                        },
                                    )
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val countryName = resolveCountryName(code)
                                Text(
                                    text = countryPrimaryLabel(code),
                                    color = if (selected || focused) Snow else Silver,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                if (!countryName.isNullOrBlank()) {
                                    Text(
                                        text = countryName,
                                        color = Ash,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                } else {
                                    Spacer(Modifier.weight(1f))
                                }
                                Text(
                                    text = if (selected) {
                                        stringResource(R.string.tv_iptv_country_included)
                                    } else {
                                        stringResource(R.string.tv_iptv_country_filtered)
                                    },
                                    color = if (selected) Amber else Silver,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CountryBadge(code: String, size: Int = 24, color: Color = Silver) {
    Box(
        modifier = Modifier
            .size(size.dp)
            .background(color.copy(alpha = 0.12f), CircleShape)
            .border(1.dp, color.copy(alpha = 0.35f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = code,
            color = color,
            fontSize = (size / 2.5).sp,
            lineHeight = (size / 2f).sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun IptvCategoryItem(
    category: ChannelCategory,
    isSelected: Boolean,
    allChannels: Boolean,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val color = when { focused -> liveBase; isSelected -> liveGold; else -> Snow }
    Row(modifier.fillMaxWidth().height(34.dp)
        .onFocusChanged { focused = it.isFocused; if (focused) onFocused() }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .padding(vertical = 1.dp)
        .background(when { focused -> liveGold; isSelected -> liveGold.copy(alpha = .14f); else -> Color.Transparent }, RoundedCornerShape(6.dp)),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(3.dp).height(22.dp).background(if (isSelected && !focused) liveGold else Color.Transparent))
        Spacer(Modifier.width(9.dp))
        val icon = when {
            allChannels -> Icons.Default.List
            category.countryCode == "❤" -> Icons.Default.StarBorder
            category.countryCode == "⏲" -> Icons.Default.History
            else -> null
        }
        if (icon != null) {
            Icon(icon, null, Modifier.size(14.dp), color)
            Spacer(Modifier.width(6.dp))
        }
        LiveText(if (category.countryCode == "⏲") localizedUiText("Recent") else liveGroupLabel(category),
            12, color, Modifier.weight(1f), bold = isSelected || focused)
        LiveText(remember(category.channelCount) { NumberFormat.getIntegerInstance().format(category.channelCount) },
            11, if (focused || isSelected) color else liveGray, Modifier.padding(start = 4.dp, end = 10.dp))
    }
}

internal fun liveGroupLabel(category: ChannelCategory): String =
    channelCategoryLabel(DisplayTextDecoder.decode(category.name), category.countryCode)
        .trimEnd(' ', '/', '|').ifBlank { category.name }

@Composable
internal fun QualityBadge(tag: String) {
    val badgeColor = when (tag) {
        "4K", "8K" -> Badge4K
        "FHD" -> Badge1080p
        "HD" -> Badge720p
        else -> BadgeSD
    }
    Text(
        text = tag,
        color = badgeColor,
        fontSize = 9.sp,
        lineHeight = 11.sp,
        maxLines = 1,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .background(badgeColor.copy(alpha = 0.15f), RoundedCornerShape(4.dp))
            .border(0.5.dp, badgeColor.copy(alpha = 0.4f), RoundedCornerShape(4.dp))
            .padding(horizontal = 4.dp, vertical = 1.dp),
    )
}
