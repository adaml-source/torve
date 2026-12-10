package com.torve.android.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.view.View
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.torve.android.tv.settings.TvSubtitlePosition
import com.torve.android.tv.settings.setTvSubtitlePosition
import com.torve.android.tv.settings.supportsTvSubtitlePosition
import com.torve.android.tv.settings.tvSubtitlePosition
import com.torve.domain.player.ExternalSubtitle
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@UnstableApi
@RunWith(AndroidJUnit4::class)
class FireTvSubtitlePositionDeviceTest {
    @Test
    fun topPositionedSubtitleRendersNearBottomDuringPlayback() =
        assertSubtitlePosition(TvSubtitlePosition.BOTTOM, alignmentTag = "{\\an8}")

    @Test
    fun bottomPositionedSubtitleRendersNearTopDuringPlayback() =
        assertSubtitlePosition(TvSubtitlePosition.TOP, alignmentTag = "{\\an2}")

    private fun assertSubtitlePosition(position: TvSubtitlePosition, alignmentTag: String) = runBlocking {
        assumeTrue(supportsTvSubtitlePosition)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val previousPosition = tvSubtitlePosition(context)
        val engine = ExoPlayerEngine(context)
        val subtitle = File.createTempFile("positioned-subtitle", ".srt", context.cacheDir)
        try {
            setTvSubtitlePosition(context, position)
            subtitle.writeText("1\n00:00:01,000 --> 00:00:15,000\n$alignmentTag$DIALOGUE\n")
            instrumentation.runOnMainSync {
                engine.initialize()
                checkNotNull(engine.getExoPlayer()).volume = 0f
                engine.play(
                    "asset:///fixtures/mpv_tuning_25fps.mp4",
                    listOf(ExternalSubtitle(Uri.fromFile(subtitle).toString(), "en", "Position fixture")),
                )
            }
            val drawing = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
            var playbackStatus = "Waiting for playback"
            val rendered = withTimeoutOrNull(12_000) {
                var drawn = false
                var selectionRequested = false
                while (!drawn) {
                    var playbackError: PlaybackException? = null
                    instrumentation.runOnMainSync {
                        val player = checkNotNull(engine.getExoPlayer())
                        playbackError = player.playerError
                        val track = engine.getSubtitleTracks().singleOrNull()
                        if (track != null && !track.isSelected && !selectionRequested) {
                            engine.selectSubtitleTrack(track.id)
                            selectionRequested = true
                        }
                        playbackStatus = "state=${player.playbackState}, position=${player.currentPosition}, " +
                            "subtitleSelected=${track?.isSelected}, cues=${player.currentCues.cues.size}"
                        if (player.isPlaying && player.currentCues.cues.any { it.text?.toString() == DIALOGUE }) {
                            val view = TorvePlayerView(context).apply { this.player = player }
                            try {
                                val captions = checkNotNull(view.subtitleView)
                                captions.measure(exactly(WIDTH), exactly(HEIGHT))
                                captions.layout(0, 0, WIDTH, HEIGHT)
                                captions.draw(Canvas(drawing))
                                drawn = true
                            } finally {
                                view.player = null
                            }
                        }
                    }
                    playbackError?.let { throw it }
                    if (!drawn) delay(50)
                }
                drawn
            }
            assertTrue("Expected the fixture subtitle during playback ($playbackStatus)", rendered == true)
            val captionRows = (0 until HEIGHT).filter { row ->
                (0 until WIDTH).any { column -> Color.alpha(drawing.getPixel(column, row)) != 0 }
            }
            assertTrue("Expected the subtitle to be visible", captionRows.isNotEmpty())
            val nearSelectedEdge = when (position) {
                TvSubtitlePosition.TOP -> captionRows.last() <= HEIGHT / 4
                TvSubtitlePosition.BOTTOM -> captionRows.first() >= HEIGHT * 3 / 4
            }
            assertTrue("Expected the subtitle near $position, found rows $captionRows", nearSelectedEdge)
        } finally {
            instrumentation.runOnMainSync { engine.release() }
            subtitle.delete()
            setTvSubtitlePosition(context, previousPosition)
        }
    }

    private fun exactly(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)

    private companion object {
        const val DIALOGUE = "Fire TV caption position"
        const val WIDTH = 320
        const val HEIGHT = 180
    }
}
