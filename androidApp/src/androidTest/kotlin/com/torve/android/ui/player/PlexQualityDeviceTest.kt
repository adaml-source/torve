package com.torve.android.ui.player

import android.graphics.Bitmap
import android.view.KeyEvent
import android.view.TextureView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.test.platform.app.InstrumentationRegistry
import com.torve.android.files.PendingAuthenticatedPlayback
import com.torve.android.files.PlaybackRequestAuthentication
import com.torve.android.player.ExoPlayerEngine
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.ui.theme.TorveTheme
import com.torve.presentation.settings.ThemeMode
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class PlexQualityDeviceTest {
    @get:Rule val rule = createAndroidComposeRule<TorveTestHostActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun session(base: String = "https://plex.example"): PlexQualitySession {
        val plan = PlexQualityFixture.build(base)
        val input = PlexInput("$base/2160", mapOf("X-Plex-Token" to "test-only"), null, 2160, false)
        return PlexQualitySession(plan, "fixture", input, true)
    }

    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("guideScreenshots") != "true") return
        rule.waitForIdle()
        val image = instrumentation.uiAutomation.takeScreenshot()
        rule.activity.openFileOutput("$name.png", 0).use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }

    @Test fun qualityChoicesAreReachableWithTouchOrRemote() {
        val state = session()
        val tv = com.torve.android.BuildConfig.FLAVOR_formFactor == "tv"
        var choice: Pair<Int, Boolean>? = null
        rule.setContent {
            TorveTheme(ThemeMode.DARK) {
                PlexQualityDialog(state, tv, { true }, { height, lock -> choice = height to lock }, {})
            }
        }
        rule.onNodeWithText("Automatic").assertIsSelected()
        rule.onNodeWithText("1080p").assertIsDisplayed()
        if (tv) {
            rule.onNodeWithText("Automatic").assertIsFocused()
            repeat(2) { instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN); rule.waitForIdle() }
            rule.onNodeWithText("1080p").assertIsFocused()
            capture("tv-quality")
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
        } else {
            capture("phone-quality")
            rule.onNodeWithText("1080p").performClick()
        }
        rule.runOnIdle { assertEquals(1080 to true, choice) }
    }

    @Test fun planCannotFollowAnotherOwnerOrEpisode() {
        val state = session()
        val url = state.original.url
        val auth = PlaybackRequestAuthentication()
        PendingAuthenticatedPlayback.stage(url, state.owner, state.original.headers, quality = state.plan)
        auth.headersFor(url, state.owner)
        assertSame(state.plan, auth.qualityFor(url, state.owner))
        assertNull(auth.qualityFor(url + "/2", state.owner))
        assertNull(auth.qualityFor(url, "another-profile"))
        auth.clear()
        assertNull(auth.qualityFor(url, state.owner))
    }

    @Test fun failedConversionAndStaleChecksKeepTheOriginalAndRollbackRestoresPosition() {
        ServerSocket(0, 3, InetAddress.getByName("127.0.0.1")).use { socket ->
            val state = session("http://127.0.0.1:" + socket.localPort)
            val server = thread(isDaemon = true) {
                repeat(3) {
                    socket.accept().use { client ->
                        client.soTimeout = 4000
                        val reader = client.getInputStream().bufferedReader()
                        val lines = generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                        val ok = lines.any { it.equals("X-Plex-Token: test-only", true) }
                        val payload = if (ok) "test" else ""
                        client.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\n" +
                            "Content-Length: " + payload.length + "\r\nConnection: close\r\n\r\n" + payload).toByteArray())
                    }
                }
            }
            runBlocking {
                assertNull(state.prepare(720, false, true) { true }) // Invalid HLS body
                assertNull(state.prepare(1080, true, false) { false }) // Owner changed during probe
                assertSame(state.original, state.active)
                assertNotNull(state.prepare(1080, true, false) { true })
                state.startedAt(20_123L)
                assertTrue(state.switching)
                assertEquals(state.original to 20_123L, state.rollback())
                assertSame(state.original, state.active)
                assertNull(state.rollback())
            }
            server.join(5000)
            assertFalse(server.isAlive)
        }
    }

    // Optional real-decoder check. Supply two 12-second AVC clips through the test app's files directory.
    @OptIn(UnstableApi::class)
    @Test fun pausedSwitchRetainsThePositionAndResumesOnTheNewFile() {
        val files = listOf("version-a.mp4", "version-b.mp4").map { File(rule.activity.filesDir, it) }
        assumeTrue(files.all { it.isFile })
        lateinit var engine: ExoPlayerEngine
        rule.runOnUiThread { engine = ExoPlayerEngine(rule.activity).apply { initialize() } }
        try {
            rule.setContent {
                AndroidView(factory = { TextureView(it).also { target ->
                    engine.getExoPlayer()!!.setVideoTextureView(target)
                } }, modifier = Modifier.fillMaxSize())
            }
            for ((i, file) in files.withIndex()) {
                rule.runOnIdle {
                    engine.playPlexVersion(file.toURI().toString(), emptyMap(), 4_000L, false, emptyList())
                }
                rule.waitUntil(15_000) {
                    rule.runOnUiThread {
                        val player = engine.getExoPlayer()!!
                        player.playbackState == Player.STATE_READY && engine.state.isVideoReady &&
                            player.videoFormat?.width == if (i == 0) 1280 else 640
                    }
                }
                rule.runOnIdle {
                    val player = engine.getExoPlayer()!!
                    assertFalse(player.playWhenReady)
                    assertTrue(player.currentPosition in 3950L..4050L)
                }
            }
            rule.runOnIdle { engine.getExoPlayer()!!.play() }
            rule.waitUntil(7000) { rule.runOnUiThread { engine.getExoPlayer()!!.currentPosition > 4500L } }
        } finally {
            rule.runOnUiThread { engine.release() }
        }
    }
}
