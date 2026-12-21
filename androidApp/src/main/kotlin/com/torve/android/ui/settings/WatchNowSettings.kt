package com.torve.android.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.torve.presentation.settings.SettingsViewModel
import com.torve.domain.model.WatchNowQuality

internal data class WatchOrder(val mode: String = "Automatic", val sources: List<String> = defaults) {
    companion object {
        val defaults = listOf("Downloads", "Plex", "Jellyfin", "Emby", "Local network", "Streaming extensions")
        private fun preferences(context: Context) = context.getSharedPreferences("watch_order", Context.MODE_PRIVATE)
        fun read(context: Context, owner: String?): WatchOrder {
            if (owner.isNullOrBlank()) return WatchOrder()
            val parts = preferences(context).getString(owner, null)?.split('|') ?: return WatchOrder()
            return WatchOrder(parts.first(), (parts.drop(1).filter { it in defaults } + defaults).distinct())
        }
    }
    fun save(context: Context, owner: String) {
        preferences(context).edit().putString(owner, (listOf(mode) + sources).joinToString("|")).apply()
    }
    fun choose(available: Set<String>): String? = sources.firstOrNull { it in available }
}

@Composable
internal fun WatchNowSettings(viewModel: SettingsViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsState()
    val owner = state.personalDataUserId ?: return
    val context = LocalContext.current
    var order by remember(owner) { mutableStateOf(WatchOrder.read(context, owner)) }
    var opened by remember(owner) { mutableStateOf(false) }
    fun save(updated: WatchOrder) {
        if (owner == viewModel.state.value.personalDataUserId) {
            updated.save(context, owner)
            order = updated
        }
    }
    WatchButton("Watch Now priority", order.mode, modifier.fillMaxWidth()) { opened = true }
    if (!opened) return
    Dialog(onDismissRequest = { opened = false }) {
        Surface(color = Color(0xff17171b), contentColor = Color.White, shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Watch Now", style = MaterialTheme.typography.titleLarge)
                val modes = listOf("Automatic", "My order", "Ask every time")
                WatchButton("Source order", order.mode) {
                    save(order.copy(mode = modes[(modes.indexOf(order.mode) + 1) % modes.size]))
                }
                if (order.mode == "My order") {
                    Text("Select a source to move it to the top.", style = MaterialTheme.typography.bodySmall)
                    order.sources.forEachIndexed { index, source ->
                        WatchButton("${index + 1}. $source", if (index == 0) "First" else "↑") {
                            save(order.copy(sources = listOf(source) + (order.sources - source)))
                        }
                    }
                }
                val rules = state.watchNowQuality
                fun change(next: WatchNowQuality) {
                    if (viewModel.state.value.personalDataUserId == owner && next.valid)
                        viewModel.setWatchNowQuality(next.preferred, next.torrent, next.minMb, next.maxMb)
                }
                val tiers = listOf(0, 2160, 1080, 720)
                val sizes = listOf(0, 256, 512, 1024, 2048, 3072, 4096, 5120, 8192, 10240, 15360, 20480, 30720, 40960, 51200, 81920, 102400)
                fun quality(value: Int, auto: String) = when (value) { 0 -> auto; 2160 -> "4K"; else -> "${value}p" }
                fun size(mb: Int) = when { mb == 0 -> "No limit"; mb < 1024 -> "$mb MB"; else -> "${mb / 1024} GB" }
                Selection("Preferred quality", tiers, rules.preferred, { quality(it, "Automatic") }) { change(rules.copy(preferred = it)) }
                val reduction = com.torve.android.ui.player.PlexAutoReduction
                var reduce by remember(owner) { mutableStateOf(reduction.read(context, owner)) }
                WatchButton("Reduce Plex quality when buffering", if (reduce) "On" else "Off") {
                    if (viewModel.state.value.personalDataUserId == owner) {
                        reduce = !reduce
                        reduction.write(context, owner, reduce)
                    }
                }
                Text("Preferred quality sets the starting version. A choice in the player locks the quality for that video.",
                    style = MaterialTheme.typography.bodySmall)
                Text("Torrent and cached file autoplay", style = MaterialTheme.typography.titleSmall)
                Selection("Quality", tiers, rules.torrent, { quality(it, "Same as above") }) { change(rules.copy(torrent = it)) }
                Selection("Minimum size", sizes.filter { rules.maxMb == 0 || it <= rules.maxMb }, rules.minMb, ::size) { change(rules.copy(minMb = it)) }
                Selection("Maximum size", sizes.filter { it == 0 || it >= rules.minMb }, rules.maxMb, ::size) { change(rules.copy(maxMb = it)) }
                if (rules.torrent == 2160 || (rules.torrent == 0 && rules.preferred == 2160)) {
                    WatchButton("Allow 4K extension autoplay", if (state.allow4kAuto) "On" else "Off") {
                        viewModel.setAllow4kAuto(!state.allow4kAuto)
                    }
                }
                Text("Applies to this profile. With a size limit, choose files of unknown size manually. Quality and network limits still apply.", style = MaterialTheme.typography.bodySmall)
                WatchButton("Done", "") { opened = false }
            }
        }
    }
}

@Composable
private fun Selection(label: String, choices: List<Int>, value: Int, format: (Int) -> String, set: (Int) -> Unit) {
    var show by remember { mutableStateOf(false) }
    Box {
        WatchButton(label, format(value)) { show = true }
        DropdownMenu(expanded = show, onDismissRequest = { show = false }) {
            choices.forEach { option ->
                DropdownMenuItem(text = { Text(format(option)) }, onClick = { set(option); show = false })
            }
        }
    }
}

@Composable
private fun WatchButton(title: String, value: String, modifier: Modifier = Modifier, click: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val gold = Color(0xffffcc56)
    TextButton(onClick = click, modifier = modifier.fillMaxWidth().heightIn(min = 48.dp).onFocusChanged { focused = it.hasFocus },
        shape = MaterialTheme.shapes.medium, colors = ButtonDefaults.textButtonColors(
            containerColor = if (focused) gold else Color.White.copy(alpha = 0.07f),
            contentColor = if (focused) Color.Black else Color.White,
        )) {
        Text(title, modifier = Modifier.weight(1f).align(Alignment.CenterVertically))
        if (value.isNotEmpty()) Text(value, color = if (focused) Color.Black else gold)
    }
}
