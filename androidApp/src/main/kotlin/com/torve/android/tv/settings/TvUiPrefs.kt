package com.torve.android.tv.settings

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.torve.android.BuildConfig

private const val TV_UI_PREFS_NAME = "tv_ui_prefs"
const val TV_REDUCE_MOTION_KEY = "tv_reduce_motion"
private const val TV_HOME_CAROUSEL_KEY = "tv_home_carousel"
private const val TV_SYNOPSIS_SCROLL_KEY = "tv_synopsis_scroll"
const val TV_SHOW_POSTER_RATINGS_KEY = "tv_show_poster_ratings"
private const val TV_IPTV_AUTO_RELOAD_KEY = "tv_iptv_auto_reload"
private const val TV_SUBTITLE_POSITION_KEY = "tv_subtitle_position"
const val TV_BROWSE_LAYOUT_KEY = "tv_browse_layout"
const val TV_SEE_ALL_POSTER_COLUMNS_KEY = "tv_see_all_poster_columns"
const val TV_SEE_ALL_POSTER_COLUMNS_DEFAULT = 4
val TV_SEE_ALL_POSTER_COLUMN_OPTIONS = listOf(4, 5, 6, 7, 8)

internal val supportsTvSubtitlePosition = BuildConfig.FLAVOR_formFactor == "tv"

internal enum class TvSubtitlePosition { BOTTOM, TOP }

internal fun tvSubtitlePosition(context: Context): TvSubtitlePosition {
    val prefs = context.getSharedPreferences(TV_UI_PREFS_NAME, Context.MODE_PRIVATE)
    val savedPosition = prefs.getString(TV_SUBTITLE_POSITION_KEY, null)
    return TvSubtitlePosition.entries.firstOrNull { it.name == savedPosition } ?: TvSubtitlePosition.BOTTOM
}

internal fun setTvSubtitlePosition(context: Context, position: TvSubtitlePosition) {
    context.getSharedPreferences(TV_UI_PREFS_NAME, Context.MODE_PRIVATE).edit()
        .putString(TV_SUBTITLE_POSITION_KEY, position.name).apply()
}

private fun previewPrefix(owner: String?) = "focus_preview.v1.${owner ?: "local"}."

fun tvFocusPreviewPolicy(context: Context, owner: String?): TvFocusPreviewPolicy {
    val prefs = context.getSharedPreferences(TV_UI_PREFS_NAME, Context.MODE_PRIVATE)
    val prefix = previewPrefix(owner)
    return TvFocusPreviewPolicy(
        global = prefs.getBoolean(prefix + "global", prefs.getString(TV_BROWSE_LAYOUT_KEY, "POSTER_ONLY") == "EXPANDING"),
        choices = prefs.all.mapNotNull { (key, value) ->
            if (key.startsWith(prefix) && value is Boolean) key.removePrefix(prefix) to value else null
        }.toMap(),
    )
}

internal const val PREVIEW_TRAILERS_KEY = "inline_trailers"
internal const val PREVIEW_YOUTUBE_KEY = "inline_trailer_youtube"

fun setTvFocusPreview(context: Context, owner: String?, key: String, enabled: Boolean) {
    val prefs = context.getSharedPreferences(TV_UI_PREFS_NAME, Context.MODE_PRIVATE)
    val prefix = previewPrefix(owner)
    val edit = prefs.edit().putBoolean(prefix + key, enabled)
    // Both Settings and the poster menu use this path. Only an explicit
    // off -> on transition opts in. Keep a later manual opt-out on relaunch.
    if (key == PREVIEW_TRAILERS_KEY && enabled && !prefs.getBoolean(prefix + key, false)) {
        edit.putBoolean(prefix + PREVIEW_YOUTUBE_KEY, true)
    }
    edit.apply()
}

@Composable
fun rememberTvFocusPreviewPolicy(owner: String?): TvFocusPreviewPolicy {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences(TV_UI_PREFS_NAME, Context.MODE_PRIVATE) }
    var policy by remember(prefs, owner) { mutableStateOf(tvFocusPreviewPolicy(context, owner)) }
    DisposableEffect(prefs, owner) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == TV_BROWSE_LAYOUT_KEY || key?.startsWith(previewPrefix(owner)) == true) {
                policy = tvFocusPreviewPolicy(context, owner)
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return policy
}

fun setTvExpandingPosters(context: Context, enabled: Boolean) {
    context.getSharedPreferences(TV_UI_PREFS_NAME, Context.MODE_PRIVATE).edit()
        .putString(TV_BROWSE_LAYOUT_KEY, if (enabled) "EXPANDING" else "POSTER_ONLY").apply()
}

@Composable
fun rememberTvExpandingPostersPreference(): Boolean {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences(TV_UI_PREFS_NAME, Context.MODE_PRIVATE) }
    var enabled by remember(prefs) { mutableStateOf(prefs.getString(TV_BROWSE_LAYOUT_KEY, "POSTER_ONLY") == "EXPANDING") }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == TV_BROWSE_LAYOUT_KEY) enabled = prefs.getString(key, "POSTER_ONLY") == "EXPANDING"
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return enabled
}

fun isTvReduceMotionEnabled(context: Context): Boolean {
    return context
        .getSharedPreferences(TV_UI_PREFS_NAME, Context.MODE_PRIVATE)
        .getBoolean(TV_REDUCE_MOTION_KEY, false)
}

fun setTvReduceMotionEnabled(context: Context, enabled: Boolean) {
    context
        .getSharedPreferences(TV_UI_PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putBoolean(TV_REDUCE_MOTION_KEY, enabled)
        .apply()
}

fun setTvPosterRatingsEnabled(context: Context, enabled: Boolean) {
    context.getSharedPreferences(TV_UI_PREFS_NAME, Context.MODE_PRIVATE)
        .edit().putBoolean(TV_SHOW_POSTER_RATINGS_KEY, enabled).apply()
}

@Composable
fun rememberTvPosterRatingsPreference(): Boolean {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences(TV_UI_PREFS_NAME, Context.MODE_PRIVATE) }
    var enabled by remember(prefs) { mutableStateOf(prefs.getBoolean(TV_SHOW_POSTER_RATINGS_KEY, true)) }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == TV_SHOW_POSTER_RATINGS_KEY) {
                enabled = prefs.getBoolean(TV_SHOW_POSTER_RATINGS_KEY, true)
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return enabled
}

fun setTvIptvAutoReload(context: Context, enabled: Boolean) {
    context.getSharedPreferences(TV_UI_PREFS_NAME, Context.MODE_PRIVATE)
        .edit().putBoolean(TV_IPTV_AUTO_RELOAD_KEY, enabled).apply()
}

@Composable
fun rememberTvIptvAutoReloadPreference(): Boolean {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences(TV_UI_PREFS_NAME, Context.MODE_PRIVATE) }
    var enabled by remember(prefs) { mutableStateOf(prefs.getBoolean(TV_IPTV_AUTO_RELOAD_KEY, true)) }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == TV_IPTV_AUTO_RELOAD_KEY) enabled = prefs.getBoolean(key, true)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return enabled
}

fun tvSeeAllPosterColumns(context: Context): Int {
    val value = context
        .getSharedPreferences(TV_UI_PREFS_NAME, Context.MODE_PRIVATE)
        .getInt(TV_SEE_ALL_POSTER_COLUMNS_KEY, TV_SEE_ALL_POSTER_COLUMNS_DEFAULT)
    return value.takeIf { it in TV_SEE_ALL_POSTER_COLUMN_OPTIONS } ?: TV_SEE_ALL_POSTER_COLUMNS_DEFAULT
}

fun setTvSeeAllPosterColumns(context: Context, columns: Int) {
    val safeColumns = columns.takeIf { it in TV_SEE_ALL_POSTER_COLUMN_OPTIONS } ?: TV_SEE_ALL_POSTER_COLUMNS_DEFAULT
    context
        .getSharedPreferences(TV_UI_PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putInt(TV_SEE_ALL_POSTER_COLUMNS_KEY, safeColumns)
        .apply()
}

fun setTvHomeCarouselEnabled(context: Context, enabled: Boolean) {
    context.getSharedPreferences(TV_UI_PREFS_NAME, Context.MODE_PRIVATE).edit()
        .putBoolean(TV_HOME_CAROUSEL_KEY, enabled).apply()
}

@Composable
fun rememberTvHomeCarouselPreference(): Boolean = rememberTvBooleanPreference(TV_HOME_CAROUSEL_KEY, true)

fun setTvSynopsisScrollEnabled(context: Context, enabled: Boolean) {
    context.getSharedPreferences(TV_UI_PREFS_NAME, Context.MODE_PRIVATE).edit()
        .putBoolean(TV_SYNOPSIS_SCROLL_KEY, enabled).apply()
}

@Composable
fun rememberTvSynopsisScrollPreference(): Boolean = rememberTvBooleanPreference(TV_SYNOPSIS_SCROLL_KEY, true)

@Composable
fun rememberTvReduceMotionPreference(): Boolean = rememberTvBooleanPreference(TV_REDUCE_MOTION_KEY, false)

@Composable
private fun rememberTvBooleanPreference(key: String, default: Boolean): Boolean {
    val context = LocalContext.current
    val prefs = remember(context) {
        context.getSharedPreferences(TV_UI_PREFS_NAME, Context.MODE_PRIVATE)
    }
    var enabled by remember(prefs, key, default) { mutableStateOf(prefs.getBoolean(key, default)) }

    DisposableEffect(prefs, key, default) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
            if (changed == key || changed == null) {
                enabled = prefs.getBoolean(key, default)
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }

    return enabled
}

@Composable
fun rememberTvSeeAllPosterColumnsPreference(): Int {
    val context = LocalContext.current
    val prefs = remember(context) {
        context.getSharedPreferences(TV_UI_PREFS_NAME, Context.MODE_PRIVATE)
    }
    var columns by remember(prefs) { mutableStateOf(tvSeeAllPosterColumns(context)) }

    DisposableEffect(prefs, context) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == TV_SEE_ALL_POSTER_COLUMNS_KEY) {
                columns = tvSeeAllPosterColumns(context)
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }

    return columns
}


internal val previewDelaysMs = listOf(0, 1000, 2500, 5000, 8000, 10000)

internal fun setTvPreviewDelay(context: Context, owner: String?, value: Int) {
    if (value in previewDelaysMs) context.getSharedPreferences(TV_UI_PREFS_NAME, Context.MODE_PRIVATE)
        .edit().putInt(previewPrefix(owner) + "trailer_delay_ms", value).apply()
}

@Composable
internal fun rememberTvPreviewDelay(owner: String?): Int {
    val prefs = LocalContext.current.getSharedPreferences(TV_UI_PREFS_NAME, Context.MODE_PRIVATE)
    val key = previewPrefix(owner) + "trailer_delay_ms"
    fun read() = prefs.getInt(key, 2500).takeIf { it in previewDelaysMs } ?: 2500
    var value by remember(prefs, key) { mutableStateOf(read()) }
    DisposableEffect(prefs, key) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
            if (changed == key) value = read()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return value
}
