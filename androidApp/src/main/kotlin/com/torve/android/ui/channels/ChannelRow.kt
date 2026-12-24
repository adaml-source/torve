package com.torve.android.ui.channels

import com.torve.android.ui.community.parityLabel as localizedUiText

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.torve.android.ui.components.mobileGlassSurface
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.torve.android.R
import com.torve.android.ui.components.LiveDot
import com.torve.android.ui.theme.Amber
import com.torve.android.ui.theme.Coral
import com.torve.android.ui.theme.Torve
import com.torve.domain.model.EnrichedChannel
import com.torve.domain.model.supportsCatchupArchive

@Composable
fun ChannelRow(
    enriched: EnrichedChannel,
    onPlay: () -> Unit,
    onFavorite: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val channel = enriched.channel
    val displayName = channel.iptvDisplayName()
    val hasProgramme = enriched.currentProgramme != null
    // Let programme text grow past the favourite target at larger font scales.
    val logoSize = if (compact) 40.dp else 52.dp
    // The 48 dp favourite action already sets a comfortable minimum row height.
    // Keep room for programme text without stacking card margins between short stations.
    val rowStyle = if (compact) {
        Modifier.padding(horizontal = 12.dp)
    } else {
        Modifier.padding(horizontal = 12.dp, vertical = 3.dp).mobileGlassSurface(quiet = true)
    }
    val contentPadding = when {
        !compact -> 8.dp
        hasProgramme || enriched.nextProgramme != null -> 4.dp
        else -> 0.dp
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(rowStyle)
            .clickable(onClick = onPlay)
            .padding(horizontal = 12.dp, vertical = contentPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Channel logo — rounded rectangle, not circle
        Box(
            modifier = Modifier
                .size(logoSize)
                .clip(RoundedCornerShape(10.dp))
                .background(Torve.colors.inputBackground),
            contentAlignment = Alignment.Center,
        ) {
            if (channel.tvgLogo != null) {
                AsyncImage(
                    model = channel.tvgLogo,
                    contentDescription = displayName,
                    modifier = Modifier.size(logoSize),
                    contentScale = ContentScale.Fit,
                )
            } else {
                Text(
                    text = displayName.take(2).uppercase(),
                    style = MaterialTheme.typography.titleSmall,
                    color = if (compact) Torve.colors.textSecondary else MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        Spacer(Modifier.width(12.dp))

        // Channel info — name, current programme, EPG progress
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Country code badge
                channel.tvgCountry?.takeIf { it.isNotBlank() }?.let { country ->
                    Text(
                        text = country.take(3).uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = Torve.colors.textTertiary,
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = Torve.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (channel.supportsCatchupArchive) {
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.Filled.History,
                        contentDescription = localizedUiText("Timeshift available"),
                        tint = Amber,
                        modifier = Modifier.size(20.dp),
                    )
                } else if (hasProgramme) {
                    Spacer(Modifier.width(6.dp))
                    LiveDot()
                }
            }

            // Current programme
            enriched.currentProgramme?.let { prog ->
                Spacer(Modifier.height(2.dp))
                Text(
                    text = prog.title,
                    style = MaterialTheme.typography.bodySmall,
                    color = Amber.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                // EPG progress bar — shows how far through the current programme
                val now = System.currentTimeMillis()
                val total = (prog.endTime - prog.startTime).coerceAtLeast(1)
                val elapsed = (now - prog.startTime).coerceIn(0, total)
                val progress = elapsed.toFloat() / total.toFloat()

                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .clip(RoundedCornerShape(1.dp)),
                    color = Amber,
                    trackColor = Torve.colors.inputBackground,
                )
            }

            // Next programme
            enriched.nextProgramme?.let { prog ->
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.next_format, prog.title),
                    style = MaterialTheme.typography.labelSmall,
                    color = Torve.colors.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Favorite button
        IconButton(onClick = onFavorite, modifier = Modifier.size(48.dp)) {
            Icon(
                if (channel.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = stringResource(R.string.channels_favorite_cd),
                tint = if (channel.isFavorite) Coral else Torve.colors.textTertiary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

internal fun com.torve.domain.model.Channel.iptvDisplayName(): String {
    val trimmedName = name.trim()
    val separator = trimmedName.indexOf(':')
    if (separator !in 2..3) return trimmedName
    val prefix = trimmedName.substring(0, separator).trim().uppercase()
    val country = tvgCountry?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
    val unambiguousTwoLetterPrefix = separator == 2 &&
        prefix.length == 2 &&
        prefix.all { it in 'A'..'Z' }
    val matchesCountryMetadata = country != null &&
        prefix.all { it.isLetter() } &&
        (country.startsWith(prefix) || prefix.startsWith(country.take(2)))
    val isCountryPrefix = unambiguousTwoLetterPrefix || matchesCountryMetadata
    return if (isCountryPrefix) trimmedName.substring(separator + 1).trim().ifEmpty { trimmedName } else trimmedName
}
