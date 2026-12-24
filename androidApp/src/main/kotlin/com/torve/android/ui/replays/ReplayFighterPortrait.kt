package com.torve.android.ui.replays

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.transformations
import coil3.size.Scale
import coil3.size.Size
import coil3.transform.Transformation
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** The same bounded Coil request is reused by Home, the grid, a bout and its hero. */
@Composable
internal fun FighterPortrait(url: String?, modifier: Modifier) {
    if (url == null) return
    val context = LocalContext.current
    val request = remember(context, url) {
        ImageRequest.Builder(context).data(url)
            .size(640, 1050).scale(Scale.FIT).allowHardware(false)
            .transformations(FighterCutout(url.startsWith("https://queensberry.co.uk/cdn/shop/files/"),
                url.startsWith("https://content.premierboxingchampions.com/images/")))
            .build()
    }
    AsyncImage(request, null, modifier, alignment = Alignment.TopCenter, contentScale = ContentScale.Fit)
}

@Composable
internal fun FightHero(fight: EventArt.Fight, modifier: Modifier) {
    Row(modifier.testTag("replay.fighters"), horizontalArrangement = Arrangement.Center) {
        fight.athletes.forEach { (_, url) ->
            if (url != null) FighterPortrait(url, Modifier.weight(1f, fill = false).fillMaxHeight().widthIn(max = 360.dp)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithCache {
                    val fade = Brush.verticalGradient(.56f to Color.White, .98f to Color.Transparent,
                        endY = minOf(size.height, size.width * 1.15f))
                    onDrawWithContent {
                        drawContent()
                        drawRect(fade, blendMode = BlendMode.DstIn)
                    }
                })
        }
    }
}

private class FighterCutout(private val blueStudio: Boolean, private val greyStudio: Boolean) : Transformation() {
    override val cacheKey = "replay-headshot-v2-$blueStudio-$greyStudio"
    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val width = input.width
        val height = input.height
        if (width < 2 || height < 2) return input
        val pixels = IntArray(width * height)
        input.getPixels(pixels, 0, width, 0, 0, width, height)
        if (blueStudio || greyStudio) removeStudioMatte(pixels, width, height, greyStudio)
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        for (i in pixels.indices) {
            if ((pixels[i] ushr 24) < 20) continue
            val x = i % width
            val y = i / width
            left = min(left, x)
            right = max(right, x)
            top = min(top, y)
            bottom = max(bottom, y)
        }
        // Never paint a replacement banner, error image or opaque rectangular photo.
        if (right <= left || bottom <= top || listOf(0, width - 1, pixels.size - width, pixels.lastIndex)
                .all { pixels[it] ushr 24 > 230 }) {
            return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        }
        val visibleWidth = right - left + 1
        // Full-body profiles share the upper-body framing of the headshot feeds.
        val visibleHeight = min(bottom - top + 1, (visibleWidth * 1.24f).toInt())
        return Bitmap.createBitmap(pixels, top * width + left, width, visibleWidth, visibleHeight, Bitmap.Config.ARGB_8888)
    }
}

/** Only key the known #183246 studio backdrop connected to the outside edge.
 * An isolated area of similarly coloured clothing is left intact. */
internal fun removeStudioMatte(pixels: IntArray, width: Int, height: Int, grey: Boolean = false) {
    val pending = IntArray(pixels.size)
    val seen = BooleanArray(pixels.size)
    var count = 0
    fun include(i: Int) {
        if (seen[i]) return
        seen[i] = true
        val color = pixels[i]
        val alpha = color ushr 24
        val background = if (grey) pixels[(i / width) * width] else 0xff183246.toInt()
        fun difference(shift: Int) = abs((color shr shift and 255) - (background shr shift and 255))
        val distance = maxOf(difference(16), difference(8), difference(0)) * if (grey) 3 else 1
        if (alpha != 0 && distance >= 32) return
        val opacity = alpha * (distance - 8).coerceIn(0, 24) / 24
        pixels[i] = (opacity shl 24) or (color and 0xFFFFFF)
        pending[count++] = i
    }
    for (x in 0 until width) { include(x); include(pixels.size - width + x) }
    for (y in 0 until height) { include(y * width); include(y * width + width - 1) }
    while (count > 0) {
        val i = pending[--count]
        if (i % width != 0) include(i - 1)
        if (i % width != width - 1) include(i + 1)
        if (i >= width) include(i - width)
        if (i < pixels.size - width) include(i + width)
    }
}

