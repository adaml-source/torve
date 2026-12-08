package com.torve.presentation.channels

import com.torve.domain.model.Channel
import com.torve.domain.model.ChannelCategory
import com.torve.util.DisplayTextDecoder

/** Lightweight Apple group browsing uses the same category identities and filters as Android. */
object AppleChannelBrowsePolicy {
    fun countryCode(category: ChannelCategory): String? =
        CategoryNameCleaner.categoryCountryCode(category)

    /** Counts-only categories keep a large playlist out of memory until a group is opened. */
    fun visibleCategories(state: ChannelsUiState): List<ChannelCategory> {
        val countries = state.selectedCountries.map(CategoryNameCleaner::normalizeCountryCode).toSet()
        val hidden = state.hiddenCategories.map(String::lowercase).toSet()
        return state.categories.filter { category ->
            category.channelCount > 0 && category.name.lowercase() !in hidden &&
                (countries.isEmpty() || (countryCode(category) ?: CategoryNameCleaner.otherCountryFilter) in countries) &&
                (state.xxxEnabled || !CategoryNameCleaner.isAdultCategory(category.name))
        }
    }

    private val decorativeEdge = Regex("^[#*=~_\\-]{3,}|[#*=~_\\-]{3,}$")

    fun isDisplayable(channel: Channel): Boolean {
        val name = DisplayTextDecoder.decode(channel.name).filterNot { it.category == CharCategory.FORMAT }.trim()
        if (name.none(Char::isLetterOrDigit)) return false
        return !decorativeEdge.containsMatchIn(name.substringBefore('|').trim())
    }

    fun belongsToCategory(channel: Channel, categoryName: String): Boolean =
        CategoryNameCleaner.clean(channel.groupTitle.orEmpty()).name.equals(categoryName, ignoreCase = true)
}
