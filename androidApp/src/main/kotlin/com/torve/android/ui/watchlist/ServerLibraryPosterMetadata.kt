package com.torve.android.ui.watchlist

import android.util.LruCache
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.torve.android.ui.components.LocalRatingPrefs
import com.torve.android.ui.components.PreferredRatingPills
import com.torve.data.addon.SourceLanguages
import com.torve.data.addon.SourceLanguageOption
import com.torve.data.integrations.*
import com.torve.presentation.settings.SettingsViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.compose.koinInject

private object ServerPosterMetadataMemory {
    val entries = LruCache<String, Pair<Long, ServerLibraryPresentation>>(128)
    val requests = Semaphore(2)
}

/** Only visible, settled posters join the bounded queue. Authenticated artwork stays in memory. */
@Composable internal fun rememberServerLibraryPoster(item: ServerLibraryEntry, connection: ServerLibraryConnection, owner: String,
    service: ServerLibrary = koinInject(), settings: SettingsViewModel = koinInject()): ServerLibraryEntry {
    val prefs by settings.state.collectAsState()
    val key = "$owner|${connection.key}|${item.id}|${prefs.appLanguage.code}|${prefs.mdblistApiKey.hashCode()}"
    val cached = remember(key) { ServerPosterMetadataMemory.entries.get(key)?.takeIf { System.currentTimeMillis() - it.first in 0..120_000L } }
    var presentation by remember(key) { mutableStateOf(cached?.second ?: item.presentation) }
    LaunchedEffect(key) {
        if (cached != null) return@LaunchedEffect
        delay(400)
        ServerPosterMetadataMemory.requests.withPermit {
            try {
                val snapshot = service.preview(connection.provider, connection.url, item.id)
                val details = if (snapshot != null && (snapshot.audioOptions.isNotEmpty() || item.type !in setOf("movie", "episode"))) snapshot
                    else withTimeoutOrNull(7_000) { service.coreDetail(connection.provider, connection.url, item.id) } ?: snapshot
                var media = details?.mediaItem ?: presentation?.mediaItem ?: return@withPermit
                var value = ServerLibraryPresentation(media, details?.contentRating ?: presentation?.contentRating.orEmpty(),
                    details?.rating ?: presentation?.rating, details?.audienceRating ?: presentation?.audienceRating,
                    details?.logo ?: presentation?.logo,
                    details?.audioOptions?.mapNotNull { it.language }?.takeIf { it.isNotEmpty() } ?: presentation?.audioLanguages.orEmpty())
                presentation = value
                withTimeoutOrNull(8_000) { service.enrich(media, prefs.appLanguage.code) }?.let { media = it }
                value = value.copy(mediaItem = media); presentation = value
                withTimeoutOrNull(8_000) { service.enrichRatings(media, prefs.mdblistApiKey) }?.let { media = it }
                value = value.copy(mediaItem = media); presentation = value
                ServerPosterMetadataMemory.entries.put(key, System.currentTimeMillis() to value)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Source ratings and language data remain visible if enrichment fails. */ }
        }
    }
    // A cached/late enrichment must not display a different score from the one
    // which admitted this poster to the active IMDb filter.
    val filterScore = item.presentation?.filteredImdbScore
    val displayed = if (filterScore == null) presentation else presentation?.let { value ->
        value.copy(mediaItem = value.mediaItem.copy(ratings =
            (value.mediaItem.ratings ?: com.torve.domain.model.MediaRatings()).copy(imdbScore = filterScore)), filteredImdbScore = filterScore)
    }
    return item.copy(presentation = displayed)
}

internal fun serverLibraryAudioFlags(languages: List<String>): List<SourceLanguageOption> {
    val options = SourceLanguages.allOptions().associateBy { it.code }
    return languages.mapNotNull { SourceLanguages.normalize(it)?.let(options::get) }
        .filter { it.flag.isNotBlank() }.distinctBy { it.flag }.take(2)
}

@Composable internal fun BoxScope.ServerLibraryPosterBadges(item: ServerLibraryEntry, expanded: Boolean = false) {
    val flags = serverLibraryAudioFlags(item.presentation?.audioLanguages.orEmpty())
    if (flags.isNotEmpty()) Row(Modifier.align(androidx.compose.ui.Alignment.TopStart)
        .padding(start = 6.dp, top = if (item.quality == null) 6.dp else 32.dp)
        .background(Color.Black.copy(alpha = .75f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp)
        .testTag("library.server.languages.${item.id}").semantics { contentDescription = flags.joinToString(", ") { "${it.name} audio" } },
        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        flags.forEach { Text(it.flag, fontSize = 16.sp, modifier = Modifier.testTag("library.server.language.${item.id}.${it.code}")) }
    }
    val showRatings = com.torve.android.tv.settings.rememberTvPosterRatingsPreference()
    if (showRatings) item.presentation?.mediaItem?.ratings?.let { ratings ->
        val prefs = LocalRatingPrefs.current
        Box(Modifier.align(if (expanded) androidx.compose.ui.Alignment.TopEnd else androidx.compose.ui.Alignment.BottomStart)
            .padding(4.dp).testTag("library.server.posterRatings.${item.id}")) {
            PreferredRatingPills(ratings, prefs = prefs.copy(maxRatingsOnCard = prefs.maxRatingsOnCard.coerceIn(1, 2)))
        }
    }
}
