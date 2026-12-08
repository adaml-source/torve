package com.torve.android.ui.watchlist

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.torve.android.ui.community.parityLabel
import com.torve.android.ui.components.getRatingValue
import com.torve.android.ui.components.ratingSourceIconRes
import com.torve.data.integrations.*
import com.torve.domain.model.*

/** Do not apply the TV shell's centre-pivot scrolling to server pages. */
@OptIn(ExperimentalFoundationApi::class)
internal object ServerLibraryEdgeScroll : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = when {
        containerSize <= 0 -> 0f
        size >= containerSize -> offset
        offset < 8 -> offset - 8
        offset + size > containerSize - 8 -> offset + size - containerSize + 8
        else -> 0f
    }
}

@Composable internal fun ServerLibraryServerBar(connection: ServerLibraryConnection?, connections: List<ServerLibraryConnection>,
    select: (ServerLibraryConnection) -> Unit, modifier: Modifier = Modifier, down: FocusRequester = FocusRequester.Default,
    onFocused: (FocusRequester) -> Unit = {}, rail: FocusRequester? = null, requester: FocusRequester? = null,
    previous: FocusRequester? = null) {
    var menu by remember { mutableStateOf(false) }
    val focus = requester ?: remember { FocusRequester() }
    val label = connection?.let { serverLibraryConnectionLabel(it, connections) } ?: parityLabel("Media servers")
    Box(modifier) {
        if (connections.size > 1) ServerLibraryAction(label, { menu = true }, true, Icons.Rounded.KeyboardArrowDown,
            modifier = Modifier.focusRequester(focus).focusProperties {
                this.down = down
                (previous ?: rail)?.let { left = it }
            }
                .onFocusChanged { if (it.isFocused) onFocused(focus) }, tag = "library.server.connection", quiet = true)
        else Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp).testTag("library.server.connectionLabel"))
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            connections.forEach { server -> DropdownMenuItem(text = { Text(serverLibraryConnectionLabel(server, connections)) },
                leadingIcon = { if (server.key == connection?.key) Icon(Icons.Rounded.CheckCircle, null) },
                onClick = { menu = false; select(server) }) }
        }
    }
}

/** Older saved connections used the host as their name; addresses belong in settings only. */
@Composable internal fun serverLibraryConnectionLabel(server: ServerLibraryConnection, connections: List<ServerLibraryConnection>): String {
    val name = server.name.trim()
    val address = runCatching { java.net.URI(server.url) }.getOrNull()
    val unnamed = name.isBlank() || name.contains("://") || name.contains(".plex.direct", true) ||
        name.equals(address?.host, true) || name.equals(address?.authority, true) || name.equals(server.url, true) ||
        name.matches(Regex("\\d{1,3}(\\.\\d{1,3}){3}(:\\d+)?"))
    val ordinal = connections.filter { it.provider == server.provider }.indexOfFirst { it.key == server.key }.coerceAtLeast(0) + 1
    return "${server.title} · " + if (unnamed) "${parityLabel("Server")} $ordinal" else name
}

@Composable internal fun ServerLibraryTitleArtwork(title: String, artwork: ServerLibraryArtwork?, publicUrl: String?, scope: String,
    modifier: Modifier = Modifier, textStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.headlineMedium) {
    val address = artwork?.url ?: publicUrl
    var failed by remember(address) { mutableStateOf(false) }
    var loaded by remember(address) { mutableStateOf(false) }
    Box(modifier, contentAlignment = Alignment.CenterStart) {
        if (!loaded || failed) Text(title, style = textStyle, color = Color.White, fontWeight = FontWeight.Bold,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (address != null && !failed) ServerArtwork(artwork, scope, Modifier.fillMaxSize(), publicUrl = publicUrl, fit = true,
            description = title, onLoaded = { loaded = it; failed = !it }, alignment = Alignment.CenterStart)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun ServerLibraryRatingLogos(ratings: MediaRatings?, prefs: RatingDisplayPrefs, fallback: String? = null) {
    val providers = prefs.providerOrder.filter { it in prefs.enabledProviders && it != RatingSource.TORVE }.ifEmpty {
        listOf(RatingSource.IMDB, RatingSource.ROTTEN_TOMATOES, RatingSource.RT_AUDIENCE, RatingSource.TMDB)
    }
    val values = ratings?.let { r -> providers.mapNotNull { p -> getRatingValue(p, r, prefs)?.let { Triple(p, it, ratingSourceIconRes(p, r)) } } }.orEmpty()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("library.server.ratings")) {
        values.forEach { (provider, value, icon) ->
            Row(Modifier.clip(RoundedCornerShape(7.dp)).background(Color.Black.copy(alpha = .55f)).padding(horizontal = 9.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) Image(painterResource(icon), provider.displayName, Modifier.size(22.dp).testTag("library.server.ratingLogo.${provider.name}"))
                Text(value, color = Color.White, style = MaterialTheme.typography.labelLarge)
            }
        }
        if (values.isEmpty() && fallback != null) Text(fallback, color = Color.White, style = MaterialTheme.typography.labelLarge)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun ServerLibraryGenreTags(genres: List<String>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.testTag("library.server.genres")) {
        genres.map(String::trim).filter(String::isNotBlank).distinctBy { it.lowercase() }.take(6).forEach {
            Text(it, style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = .94f),
                modifier = Modifier.clip(CapsuleShape).background(Color.White.copy(alpha = .13f)).padding(horizontal = 10.dp, vertical = 5.dp))
        }
    }
}
private val CapsuleShape = RoundedCornerShape(50)

@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun ServerLibraryActorTile(person: ServerLibraryPerson, publicPhoto: String?, scope: String, tv: Boolean,
    modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val visible = remember { BringIntoViewRequester() }
    LaunchedEffect(focused) { if (tv && focused) visible.bringIntoView() }
    Column(modifier.bringIntoViewRequester(visible).width(if (tv) 126.dp else 112.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(if (tv) 114.dp else 106.dp).onFocusChanged { focused = it.isFocused }.clip(CircleShape)
            .border(if (focused) 3.dp else 0.dp, if (focused) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape)
            .clickable(onClick = onClick).testTag("library.server.actor.${person.name}")) {
            ServerArtwork(person.photo, scope, Modifier.fillMaxSize(), publicUrl = publicPhoto)
            if (person.photo == null && publicPhoto == null) Icon(Icons.Rounded.Person, null, Modifier.align(Alignment.Center).size(54.dp), tint = Color.White.copy(alpha = .5f))
        }
        Text(person.name, style = MaterialTheme.typography.bodyMedium, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(person.role, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = .68f), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable internal fun ServerLibraryPrimaryAction(label: String, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val fg = Color.White
    Row(modifier.onFocusChanged { focused = it.isFocused }.serverLibraryGlass(focused, enabled)
        .clickable(enabled = enabled, onClick = onClick).heightIn(min = 46.dp).padding(horizontal = 22.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Icon(Icons.Rounded.PlayArrow, null, tint = fg.copy(alpha = if (enabled) 1f else .45f))
        Text(label, color = fg.copy(alpha = if (enabled) 1f else .45f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}
