package com.torve.desktop.vlc

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import com.torve.desktop.playback.DesktopPlaybackEngineEvent
import com.torve.desktop.playback.DesktopPlayerMode
import com.torve.desktop.playback.PlayerEngineStartup
import com.torve.desktop.playback.createPlaybackEngineWithFallback
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VlcPresentationAndReleaseTest {
    @Test fun missingMpvRetainsRequestedAndActualModes() {
        val (engine, mode) = createPlaybackEngineWithFallback(DesktopPlayerMode.MPV) { false }
        try {
            assertEquals(DesktopPlayerMode.VLC, mode)
            assertEquals(PlayerEngineStartup.Snapshot(DesktopPlayerMode.MPV, mode), PlayerEngineStartup.state.value)
        } finally { engine.dispose() }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test fun onlyDrawingACompleteFrameReportsPresentationAndOnlyOnce() = runBlocking {
        val bridge = VlcEventBridge()
        val renderer = VlcFrameRenderer(onFirstFrameDrawn = bridge::onFirstFrameDrawn)
        val events = mutableListOf<DesktopPlaybackEngineEvent>()
        val recording = launch(start = CoroutineStart.UNDISPATCHED) { bridge.engineEvents.collect { events += it } }
        bridge.videoOutputChanged(1)
        val format = renderer.bufferFormatCallback.getBufferFormat(4, 4)
        renderer.copyFrame(ByteBuffer.allocate(4), format)
        assertNull(renderer.latestFrame())
        renderer.copyFrame(ByteBuffer.allocate(64), format)
        yield()
        assertTrue(events.isEmpty(), "Output and decoding still have no drawn image")
        val scene = ImageComposeScene(32, 32) { VlcVideoFrame({ renderer }, 16, Modifier.fillMaxSize()) }
        try {
            repeat(4) { scene.render().close(); yield() }
            assertEquals(listOf<DesktopPlaybackEngineEvent>(DesktopPlaybackEngineEvent.FirstFrame(null)), events)
            bridge.detach()
            bridge.onFirstFrameDrawn()
            bridge.videoOutputChanged(0)
            yield()
            assertEquals(1, events.size)
            assertTrue(bridge.state.value.hasVideo)
        } finally {
            scene.close()
            renderer.release()
            recording.cancelAndJoin()
        }
    }

    @Test fun shutdownDrainsPendingCommandsBeforeFactoryAndRejectsLateCalls() {
        val channel = VlcCommandChannel()
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val events = mutableListOf<String>()
        channel.post {
            entered.countDown()
            check(resume.await(3, TimeUnit.SECONDS))
            events += "player"
        }
        assertTrue(entered.await(3, TimeUnit.SECONDS))
        channel.post { events += "renderer" }
        resume.countDown()
        channel.shutdown { events += "factory" }
        channel.post { events += "late" }
        channel.shutdown { events += "duplicate" }
        assertEquals(listOf("player", "renderer", "factory"), events)
    }
}
