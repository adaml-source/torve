package com.torve.desktop.vlc

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** A native video output or even a decoded buffer can exist before a surface is drawn. */
@Composable
internal fun VlcVideoFrame(
    renderer: () -> VlcFrameRenderer?,
    pollMs: Long,
    modifier: Modifier,
) {
    var frame by remember { mutableStateOf<Pair<VlcFrameRenderer, ImageBitmap>?>(null) }
    LaunchedEffect(renderer) {
        var previous: VlcFrameRenderer? = null
        var count = 0L
        while (isActive) {
            val current = renderer()
            if (previous !== current) {
                previous = current
                frame = null
                count = 0L
            }
            val latestCount = current?.frameCount ?: 0L
            if (current != null && latestCount != count) {
                current.latestFrame()?.let {
                    frame = current to it
                    count = latestCount
                }
            }
            delay(pollMs)
        }
    }
    frame?.let { (owner, bitmap) ->
        Image(
            bitmap = bitmap,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = modifier.drawWithContent {
                if (owner === renderer() && size.width > 0 && size.height > 0) {
                    drawContent()
                    owner.frameDrawn()
                }
            },
        )
    }
}
