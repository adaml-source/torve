package com.torve.android.ui.detail

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil3.BitmapImage
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware

internal data class DetailArtworkColors(val leading: Color, val trailing: Color)

@Composable
internal fun DetailArtworkBackground(base: Color, colors: DetailArtworkColors?, modifier: Modifier = Modifier) {
    val blend = if (base.luminance() > .5f) .13f else .27f
    Box(
        modifier.background(
            Brush.linearGradient(
                listOf(lerp(base, colors?.leading ?: base, blend), base, lerp(base, colors?.trailing ?: base, blend)),
            ),
        ),
    )
}

@Composable
internal fun DetailArtwork(
    url: String?,
    modifier: Modifier = Modifier,
    widescreen: Boolean = false,
    gradualFade: Boolean = false,
    artworkLayer: GraphicsLayerScope.() -> Unit = {},
    onColors: ((DetailArtworkColors) -> Unit)? = null,
) {
    if (url.isNullOrBlank()) return
    val context = LocalContext.current
    val sampleColors = onColors != null
    val request = remember(context, url, sampleColors) {
        ImageRequest.Builder(context).data(url).allowHardware(!sampleColors).build()
    }
    Box(
        modifier.graphicsLayer {
            artworkLayer()
            compositingStrategy = CompositingStrategy.Offscreen
        }
            .drawWithCache {
                val fade = if (gradualFade) Brush.verticalGradient(
                    0f to Color.Black, .21f to Color.Black, .32f to Color.Black.copy(alpha = .94f),
                    .45f to Color.Black.copy(alpha = .77f), .58f to Color.Black.copy(alpha = .51f),
                    .70f to Color.Black.copy(alpha = .27f), .82f to Color.Black.copy(alpha = .10f),
                    .93f to Color.Black.copy(alpha = .02f), 1f to Color.Transparent,
                ) else Brush.verticalGradient(
                    0f to Color.Black, .37f to Color.Black, .72f to Color.Black.copy(alpha = .42f), 1f to Color.Transparent,
                )
                onDrawWithContent {
                    drawContent()
                    drawRect(fade, blendMode = BlendMode.DstIn)
                }
            },
    ) {
        AsyncImage(
            model = request,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
            onSuccess = { state ->
                if (onColors != null) (state.result.image as? BitmapImage)?.bitmap?.let { onColors(it.detailColors()) }
            },
        )
        if (widescreen) {
            Box(Modifier.fillMaxSize().background(
                Brush.horizontalGradient(0f to Color.Black.copy(alpha = .88f), .5f to Color.Black.copy(alpha = .35f), 1f to Color.Transparent),
            ))
        }
    }
}

internal fun phoneDetailArtworkOffset(scroll: Float, height: Float, motionEnabled: Boolean): Float =
    if (motionEnabled) scroll.coerceIn(0f, height.coerceAtLeast(0f)) * .60f else 0f

internal fun phoneDetailArtworkOpacity(scroll: Float, height: Float): Float {
    val progress = ((scroll / height.coerceAtLeast(1f) - .15f) / .85f).coerceIn(0f, 1f)
    return 1f - progress * progress * (3f - 2f * progress)
}

private fun Bitmap.detailColors(): DetailArtworkColors {
    fun sample(start: Float, end: Float): Color {
        var red = 0f
        var green = 0f
        var blue = 0f
        var total = 0f
        for (row in 1..6) {
            for (column in 1..5) {
                val x = ((width - 1) * (start + (end - start) * column / 6)).toInt()
                val y = ((height - 1) * row / 7f).toInt()
                val pixel = Color(getPixel(x, y))
                val weight = .25f + maxOf(pixel.red, pixel.green, pixel.blue) - minOf(pixel.red, pixel.green, pixel.blue)
                red += pixel.red * weight
                green += pixel.green * weight
                blue += pixel.blue * weight
                total += weight
            }
        }
        return Color((red / total).coerceIn(0f, 1f), (green / total).coerceIn(0f, 1f), (blue / total).coerceIn(0f, 1f))
    }
    return DetailArtworkColors(sample(0f, .5f), sample(.5f, 1f))
}
