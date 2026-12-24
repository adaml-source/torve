package com.torve.android.ui.replays

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.torve.android.R
import com.torve.android.ui.community.parityLabel
import com.torve.data.replays.ReplayEvent
import com.torve.data.replays.ReplayPresentation
import com.torve.data.replays.ReplayVisuals

// Only identify venues from a closed list. Don't print the provider headline or use
// a video thumbnail, which can include a result, a podium, or a spoiler caption.
internal data class Circuit(val country: String, val name: String, val outline: Int)
private fun trackArt(id: String): Int? = when (id) {
    "replay_track_gb_1948" -> R.drawable.replay_track_gb_1948
    "replay_track_it_1922" -> R.drawable.replay_track_it_1922
    "replay_track_jp_1962" -> R.drawable.replay_track_jp_1962
    "replay_track_qa_2004" -> R.drawable.replay_track_qa_2004
    "replay_track_it_1914" -> R.drawable.replay_track_it_1914
    "replay_track_my_1999" -> R.drawable.replay_track_my_1999
    "replay_track_au_1953" -> R.drawable.replay_track_au_1953
    "replay_track_bh_2002" -> R.drawable.replay_track_bh_2002
    "replay_track_cn_2004" -> R.drawable.replay_track_cn_2004
    "replay_track_es_1991" -> R.drawable.replay_track_es_1991
    "replay_track_mc_1929" -> R.drawable.replay_track_mc_1929
    "replay_track_ca_1978" -> R.drawable.replay_track_ca_1978
    "replay_track_at_1969" -> R.drawable.replay_track_at_1969
    "replay_track_hu_1986" -> R.drawable.replay_track_hu_1986
    "replay_track_be_1925" -> R.drawable.replay_track_be_1925
    "replay_track_sg_2008" -> R.drawable.replay_track_sg_2008
    "replay_track_us_2012" -> R.drawable.replay_track_us_2012
    "replay_track_mx_1962" -> R.drawable.replay_track_mx_1962
    "replay_track_br_1940" -> R.drawable.replay_track_br_1940
    "replay_track_ae_2009" -> R.drawable.replay_track_ae_2009
    "replay_track_it_1953" -> R.drawable.replay_track_it_1953
    "replay_track_pt_2008" -> R.drawable.replay_track_pt_2008
    "replay_track_nl_1948" -> R.drawable.replay_track_nl_1948
    "replay_track_sa_2021" -> R.drawable.replay_track_sa_2021
    "replay_track_us_2022" -> R.drawable.replay_track_us_2022
    "replay_track_az_2016" -> R.drawable.replay_track_az_2016
    "replay_track_us_2023" -> R.drawable.replay_track_us_2023
    "replay_track_es_2026" -> R.drawable.replay_track_es_2026
    else -> null
}

internal sealed interface EventArt {
    data class League(val logo: Int, val sport: String = "") : EventArt
    data class Race(val bike: Boolean, val track: Circuit?, val session: String?) : EventArt
    data class Fight(val athletes: List<Pair<String, String?>>) : EventArt
}

internal fun replayEventArt(event: ReplayEvent, bout: String? = null): EventArt? {
    val league = ReplayPresentation.competition(event)
    if (league in setOf("Formula 1", "Formula 2", "MotoGP")) {
        val track = ReplayVisuals.circuit(event)?.let { c -> trackArt(c.outline)?.let { Circuit(c.country, c.name, it) } }
        return EventArt.Race(league == "MotoGP", track, ReplayPresentation.raceSession(event, bout))
    }
    ReplayVisuals.fight(event, bout)?.let { return EventArt.Fight(it.names.zip(it.pictures.map { url -> url.ifEmpty { null } })) }
    if (" vs " in ReplayPresentation.title(event, bout)) return null
    return when (league) {
        "NFL" -> EventArt.League(R.drawable.replay_league_nfl)
        "EuroLeague" -> EventArt.League(R.drawable.replay_league_euro)
        "NCAA Basketball", "NCAA Football" -> EventArt.League(R.drawable.replay_league_ncaa, league.substringAfter(' '))
        else -> null
    }
}

@Composable
internal fun ReplayEventArt(event: ReplayEvent, art: EventArt) {
    val league = ReplayPresentation.competition(event)
    BoxWithConstraints(Modifier.fillMaxSize().testTag("replay.art." + league), contentAlignment = Alignment.Center) {
        val heightDp = maxHeight
        val unit = (heightDp.value / 105).coerceIn(.75f, 1.32f)
        AsyncImage(replayArtwork(event), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color(0xE70B101B), Color(0x93212631)))))
        when (art) {
            is EventArt.League -> {
                if (league == "NFL") {
                    val label = ReplayPresentation.title(event, null).takeUnless { it == league }
                    Column(Modifier.fillMaxWidth(.92f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Image(painterResource(art.logo), league, Modifier.height(heightDp * if (label == null) .74f else .52f))
                        if (label != null) {
                            Spacer(Modifier.height(heightDp * .045f))
                            Text(label, color = Color.White, fontWeight = FontWeight.SemiBold,
                                fontSize = (14 * unit).sp, lineHeight = (16 * unit).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                } else if (art.sport.isEmpty()) Image(painterResource(art.logo), league, Modifier.fillMaxWidth(.77f))
                else Row(Modifier.fillMaxWidth(.91f), horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(art.logo), "NCAA", Modifier.size(heightDp * .47f))
                    Spacer(Modifier.width(8.dp))
                    Text(parityLabel(art.sport), color = Color.White, fontWeight = FontWeight.SemiBold,
                        fontSize = (17 * unit).sp, lineHeight = (19 * unit).sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            is EventArt.Race -> Row(Modifier.fillMaxWidth(.87f), verticalAlignment = Alignment.CenterVertically) {
                val track = art.track
                Column(Modifier.weight(1f), horizontalAlignment = if (track == null) Alignment.CenterHorizontally else Alignment.Start) {
                    Image(painterResource(when {
                        art.bike -> R.drawable.replay_league_moto
                        league == "Formula 2" -> R.drawable.replay_league_f2
                        else -> R.drawable.replay_league_f1
                    }), league,
                        Modifier.fillMaxWidth(if (track == null) .68f else .58f).heightIn(max = heightDp * .21f),
                        colorFilter = if (art.bike) ColorFilter.tint(Color.White) else null)
                    if (art.session != null) {
                        Spacer(Modifier.height(heightDp * .045f))
                        Text(parityLabel(art.session), color = Color(0xFFFFD05C), fontWeight = FontWeight.SemiBold,
                            fontSize = (13 * unit).sp, lineHeight = (15 * unit).sp, maxLines = 2,
                            overflow = TextOverflow.Ellipsis)
                    }
                    if (track != null) {
                        Spacer(Modifier.height(heightDp * .03f))
                        Text(parityLabel(track.country), color = Color.White, fontWeight = FontWeight.Bold,
                            fontSize = (14 * unit).sp, lineHeight = (17 * unit).sp, maxLines = 2)
                        Text(track.name, color = Color(0xFFD8DDE5), fontSize = (11 * unit).sp,
                            lineHeight = (13 * unit).sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (track != null) Image(painterResource(track.outline), null, Modifier.fillMaxWidth(.39f))
            }
            is EventArt.Fight -> {
                val description = art.athletes.joinToString(" vs ") { it.first }
                Row(Modifier.fillMaxSize().semantics(mergeDescendants = true) { contentDescription = description }) {
                    art.athletes.forEach { (name, url) ->
                        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
                            FighterPortrait(url, Modifier.fillMaxSize().padding(top = 4.dp))
                            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                                0f to Color.Transparent, .43f to Color.Transparent, .82f to Color(0xE0090C14), 1f to Color(0xFF090C14))))
                            Text(name, Modifier.fillMaxWidth(.96f).padding(bottom = 6.dp),
                                color = Color.White, fontSize = (12 * unit).sp, lineHeight = (14 * unit).sp,
                                textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Text("VS.", color = Color.White, fontSize = (10 * unit).sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

// Neutral portraits from The Ring, Queensberry, Matchroom, ESPN and PFL.
// Keep these as remote headshots so an unavailable asset falls back to the name.
