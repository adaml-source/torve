package com.torve.android.tv.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.torve.android.R
import com.torve.android.ui.theme.Emerald
import com.torve.android.ui.theme.Obsidian
import com.torve.android.ui.theme.Ruby
import com.torve.android.ui.theme.Snow
import com.torve.data.addon.SourceLanguages
import java.util.Locale

private val plexLanguageFlags by lazy { SourceLanguages.allOptions().associate { it.code to it.flag } }

@Composable
internal fun TvPlexBadge(
    available: Boolean,
    audioLanguages: List<String> = emptyList(),
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    maxFlags: Int = if (compact) 3 else 10,
    provider: String = "Plex",
) {
    val accent = if (available) Emerald else Ruby
    val shape = RoundedCornerShape(8.dp)
    val status = stringResource(when (provider) {
        "Jellyfin" -> if (available) R.string.jellyfin_available else R.string.jellyfin_unavailable
        "Emby" -> if (available) R.string.emby_available else R.string.emby_unavailable
        else -> if (available) R.string.tv_plex_available else R.string.tv_plex_unavailable
    })
    val locale = LocalConfiguration.current.locales[0]
    val languages = if (available) audioLanguages.distinct() else emptyList()
    val description = if (languages.isEmpty()) status else "$status. " + stringResource(
        R.string.tv_plex_audio_languages,
        languages.joinToString(", ") { Locale.forLanguageTag(it).getDisplayName(locale) },
    )
    Row(
        modifier = modifier.background(Obsidian.copy(alpha = .94f), shape)
            .border(1.dp, accent.copy(alpha = .62f), shape)
            .padding(horizontal = if (compact) 7.dp else 10.dp, vertical = if (compact) 4.dp else 6.dp)
            .clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (provider != "Plex") Text(provider, color = accent, style = MaterialTheme.typography.labelSmall)
        else Icon(painterResource(R.drawable.ic_plex_wordmark), contentDescription = null, tint = accent,
            modifier = Modifier.size(width = if (compact) 31.dp else 44.dp, height = if (compact) 14.dp else 20.dp))
        languages.take(maxFlags).forEach { code ->
            val flag = plexLanguageFlags[code.uppercase()] ?: SourceLanguages.normalize(code)?.let(plexLanguageFlags::get)
            if (flag != null) Text(flag, fontSize = if (compact) 14.sp else 19.sp, lineHeight = if (compact) 16.sp else 21.sp)
            else Icon(Icons.Rounded.Language, contentDescription = null, tint = Snow, modifier = Modifier.size(if (compact) 14.dp else 19.dp))
        }
        if (languages.size > maxFlags) Text("+${languages.size - maxFlags}", color = Snow, style = MaterialTheme.typography.labelSmall)
    }
}
